package app.lumio.btc

import app.lensly.core.btc.BtcCoin
import app.lensly.core.btc.BtcFeeRate
import app.lensly.core.btc.BtcNetwork
import app.airvault.chains.bitcoin.signer.BtcPsbt
import app.airvault.core.islands.Islands
import app.airvault.core.islands.PairedSignature
import app.airvault.core.islands.Verdict
import app.lensly.core.btc.BtcUnsignedPsbt
import app.lensly.core.btc.BtcWatchOnlyAccount
import app.lumio.data.cache.CachePolicy
import app.lumio.data.cache.CacheUse
import app.lumio.data.cache.DEFAULT_SHORT_TTL_MS
import app.lumio.data.cache.jsonCodec
import app.lumio.data.provider.AddressStats
import app.lumio.data.provider.AddressTxs
import app.lumio.data.provider.AddressUtxos
import app.lumio.data.provider.BlockHashAt
import app.lumio.data.provider.Broadcast
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.RawTx
import app.lumio.data.provider.SHAPE_MESSAGE
import app.lumio.data.provider.Utxo
import app.lumio.data.sched.Priority
import app.lumio.data.sched.Scheduler
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.SendAttempt
import app.lumio.send.cancel.ReplacementFee
import com.sparrowwallet.hummingbird.UR
import fr.acinq.bitcoin.Bitcoin
import fr.acinq.bitcoin.Satoshi
import fr.acinq.bitcoin.Script
import fr.acinq.bitcoin.Transaction
import fr.acinq.bitcoin.TxOut
import fr.acinq.bitcoin.psbt.Psbt
import fr.acinq.bitcoin.utils.Either
import java.math.BigDecimal
import java.math.BigInteger
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentMap
import kotlin.math.ceil
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout

/** The smallest output Lumio builds. A node will not relay a smaller one, so a remainder below it goes to the fee instead of a change output. */
internal const val DUST_SATS = 546L

/** The refusal of an output below [DUST_SATS]. */
internal const val BELOW_DUST_WORDS = "The amount is below the dust limit of $DUST_SATS sat."

/** Satoshis per bitcoin, as decimal places: a BTC amount has at most this many. */
private const val SAT_DECIMALS = 8

/** The branch of a receive address, and of a change address, in a request's derivation. */
private const val RECEIVE_BRANCH = 0
private const val CHANGE_BRANCH = 1

/** The confirmation target whose estimate the form starts from, in blocks: about 30 minutes. */
private const val SUGGESTED_TARGET_BLOCKS = 3

/** The longest target, in blocks (about an hour), whose estimate a send may start from. */
private const val LONGEST_SUGGESTED_TARGET_BLOCKS = 6

/**
 * The fee rate a send starts at when the server gives no usable estimate: 2 sat/vB. It is shown to the owner as the fallback, and the owner may
 * change it. Testnet4 blocks come slowly, so the same rate serves both networks.
 */
const val FALLBACK_FEE_RATE_SAT_PER_VB = 2.0

/** The lowest fee rate a request pays, in sat/vB, and the highest that the form accepts. */
internal const val MIN_FEE_RATE = 1.0
internal const val MAX_FEE_RATE = 1000.0

/**
 * The words of the fee rate range from [min] to [MAX_FEE_RATE], as the fee sheet and its refusal show it: "1 to 1,000". A minimum with decimals is rounded
 * up, so the words never name a whole number the check refuses.
 */
internal fun feeRateRangeWords(min: Double): String = String.format(Locale.ROOT, "%,d to %,d", ceil(min).toLong(), MAX_FEE_RATE.toLong())

/** The network reads of a send, each named in the words that an error shows. */
enum class BtcReadStep(val words: String) {
    ADDRESS_HISTORY("reading the address history of the account"),
    UNSPENT_OUTPUTS("listing the unspent outputs"),
    ACCOUNT_TRANSACTIONS("reading the transactions of the account"),
    PREVIOUS_TRANSACTIONS("reading the transactions that the send spends"),
    FEE_ESTIMATE("reading the fee estimate"),
    BROADCAST("sending the transaction"),
}

/** A network read of a send that failed. [step] names what Lumio was reading; [failure] is the server's answer, which the owner never sees. */
class BtcReadException(val step: BtcReadStep, val failure: ProviderError) :
    IllegalStateException("The Bitcoin network could not be read while ${step.words}: ${reasonOf(failure)}. Try again.", failure)

/** The reason a failed read gives, in the owner's words. */
private fun reasonOf(cause: ProviderError): String = when (cause) {
    is ProviderError.RateLimited -> "the servers are rate limiting Lumio"
    is ProviderError.Transient -> "the server did not answer in time"
    is ProviderError.NotFound -> "the server has no answer for it"
    is ProviderError.Unsupported -> "no server serves this network"
    is ProviderError.Fatal -> cause.message?.trimEnd('.') ?: "the server refused the request"
}

/**
 * How long one network read of a send may take, before it is cut short and tried again once. It is the scheduler's own deadline for a foreground
 * call, so a read is never cut short while the scheduler still serves it: a provider that hangs until its HTTP call timeout (15 s) is followed by
 * the next provider inside this budget. A shorter budget ended each such failover at its first step, and two cut-offs failed the read.
 */
internal val READ_TIMEOUT_MS: Long = Priority.FOREGROUND.deadlineMs

/** The wait before the one retry of a send's network read. */
internal const val RETRY_DELAY_MS = 1_000L

/**
 * One network read of a send, with [READ_TIMEOUT_MS] for each attempt. A read that times out or fails transiently is tried once more after
 * [RETRY_DELAY_MS]: the scheduler then moves the retry to the next server, which is the fallback. A failure names [step]. [retry] is false for a
 * read that must not be sent twice.
 */
internal suspend fun <T> readStep(step: BtcReadStep, retry: Boolean = true, read: suspend () -> T): T {
    try {
        return attempt(read)
    } catch (e: ProviderError.Transient) {
        if (!retry) throw BtcReadException(step, e)
    } catch (e: ProviderError) {
        throw BtcReadException(step, e)
    }
    delay(RETRY_DELAY_MS)
    try {
        return attempt(read)
    } catch (e: ProviderError) {
        throw BtcReadException(step, e)
    }
}

private suspend fun <T> attempt(read: suspend () -> T): T = try {
    withTimeout(READ_TIMEOUT_MS) { read() }
} catch (e: TimeoutCancellationException) {
    throw ProviderError.Transient(e)
}

/**
 * The unspent outputs of one account that a send may spend, and the change index a send pays its change to: the first unused change address.
 * [heldByPendingSend] is true when a confirmed output was left out, because an unconfirmed transaction of the account already spends it.
 * [pendingCoins] holds those left-out outputs, keyed by the txid of the unconfirmed transaction that spends them. A new send spends them only
 * to replace that transaction ([BtcSend.canReplace]).
 * [states] holds the [OrdState] of each coin, keyed by transaction id and output index; see [stateOf].
 */
class BtcSpendable(
    val coins: List<BtcCoin>,
    val nextChangeIndex: Int,
    val heldByPendingSend: Boolean = false,
    val pendingCoins: Map<String, List<BtcCoin>> = emptyMap(),
    private val states: Map<Pair<String, Int>, OrdState> = emptyMap(),
) {
    init {
        // Coins that add up past the coin supply are not real, so they are never shown as an available total (#2276). [BtcSend.spendable]
        // reads such a listing as an unreadable answer before it gets here.
        require(sumSats((coins + pendingCoins.values.flatten()).map { it.valueSats }) != null) { "The coins add up past the coin supply." }
    }

    /** The total of [coins] in satoshis. */
    val availableSats: Long get() = checkNotNull(sumSats(coins.map { it.valueSats }))

    /**
     * The total in satoshis that a send replacing [replacing] may spend: [coins] and the pending coins of [replacing], which such a send spends
     * first ([BtcSend.plan]). [availableSats] when [replacing] is null, for a send of new coins.
     */
    fun availableSats(replacing: SendAttempt?): Long =
        checkNotNull(sumSats((coins + replacing?.let { pendingCoins[it.txid] }.orEmpty()).map { it.valueSats }))

    /** The [OrdState] of [coin]. A coin with no recorded state is never plain: it is marked when it carries the mark, else unchecked. */
    fun stateOf(coin: BtcCoin): OrdState = states[coin.previous.txid.toString() to coin.vout] ?: unrecordedState(coin)

    /** The coins that are plain: the only coins Use Max counts (issue #1924). */
    val plainCoins: List<BtcCoin> get() = coins.filter { stateOf(it) == OrdState.PLAIN }

    /** The held coins, marked or unchecked, that Use Max leaves out, counted with their total (issue #1924). */
    val heldLeftOut: HeldCoins get() = HeldCoins.of(coins, ::stateOf)
}

/**
 * Held coins: coins that are marked, so they carry an inscription or a rune, or unchecked, so the ordinals check failed, timed out or could not
 * be read. [marked] and [unchecked] count them, and [sats] is their total. A send that spends one needs the owner's tick on the review, and Use
 * Max never counts one (issue #1924).
 */
data class HeldCoins(val marked: Int, val unchecked: Int, val sats: Long) {
    /** True when no coin is held. */
    fun isEmpty(): Boolean = marked == 0 && unchecked == 0

    companion object {
        /** No held coin. */
        val NONE = HeldCoins(0, 0, 0L)

        /** The held coins among [coins], as [stateOf] gives each coin's state. */
        fun of(coins: List<BtcCoin>, stateOf: (BtcCoin) -> OrdState): HeldCoins {
            val marked = coins.filter { stateOf(it) == OrdState.MARKED }
            val unchecked = coins.filter { stateOf(it) == OrdState.UNCHECKED }
            return HeldCoins(marked.size, unchecked.size, (marked + unchecked).sumOf { it.valueSats })
        }
    }
}

/** The state of a coin that no indexer answer was recorded for: marked when it carries the mark, else unchecked, never plain. */
internal fun unrecordedState(coin: BtcCoin): OrdState = if (coin.riskMarked) OrdState.MARKED else OrdState.UNCHECKED

/** The refusal when the coins that are left cannot pay a send, because an unconfirmed send of the account already spends the others. */
internal const val PENDING_SPEND_WORDS = "A send that hasn't confirmed yet is using these coins. Wait for it, or replace or cancel it in Pending Send."

/**
 * A send from one account, as far as Lumio can build it without a key: the coins it spends, the fee and the change, and the unsigned PSBT
 * that Lensly signs. [changeIndex] is null when the remainder is too small to pay out and goes to the fee.
 */
class BtcSendPlan(
    val network: BtcNetwork,
    val account: BtcWatchOnlyAccount,
    val recipient: String,
    val amountSats: Long,
    val feeRateSatPerVb: Double,
    val coins: List<BtcCoin>,
    val changeIndex: Int?,
    val changeSats: Long,
    val feeSats: Long,
    val vsize: Long,
    val psbt: Psbt,
    /** The ID of the send, made when the send is prepared. Its broadcast attempts are stored under it. */
    val sendId: String = UUID.randomUUID().toString(),
    /** The held coins, marked or unchecked, among [coins]. When there is one, the review shows a Coins row and needs the owner's tick. */
    val heldSpent: HeldCoins = HeldCoins.NONE,
    /**
     * The remainder too small to pay out as change, which the send adds to its fee: the fee less the fee the send needs (the rate times the vsize,
     * rounded up, and for a replacement at least [BtcSend.replacementMinFee]). 0 when the change is kept or there is no remainder. When it is
     * above 0, the review shows the effective fee rate (issue #1925).
     */
    val droppedChangeSats: Long = 0L,
    /** The pending attempt this send replaces by spending its coins ([BtcSend.plan] with a replaced attempt), or null for a send of new coins. */
    val replacing: SendAttempt? = null,
) {
    /** The fee rate the send pays, in tenths of a sat/vB: the fee times 10 divided by the vsize, rounded up, so it is never below the real one. */
    val effectiveRateTenths: Long get() = effectiveRateTenths(feeSats, vsize)

    /**
     * True when the fee is above the rate times the vsize, rounded up: a remainder went to the fee, or a replacement pays up to
     * [BtcSend.replacementMinFee] (#3127). The review then shows the effective fee rate.
     */
    val feeAboveRate: Boolean get() = droppedChangeSats > 0 || feeSats > feeFor(vsize, feeRateSatPerVb)

    /** The unsigned transaction. A signed request must carry it unchanged. */
    val tx: Transaction get() = psbt.global.tx

    /** The total of the coins the send spends, in satoshis. */
    val inputSats: Long get() = checkNotNull(sumSats(coins.map { it.valueSats })) { "A plan's coins add up past the coin supply." }

    /** The sign request as the frames of a `ur:crypto-psbt`: one QR code, or the frames of an animated one. */
    fun parts(): List<String> = BtcPsbt.encodeUrParts(psbt)
}

/** A transaction that the island accepted as [plan]'s, signed. The broadcast uses [plan]'s network, so no network or plan is passed beside it. */
class BtcSignedSend(val plan: BtcSendPlan, val tx: Transaction)

/**
 * The coins a send spends, the fee they pay, and the change that comes back (0 when there is none). [droppedChangeSats] is the remainder too small to
 * pay out, added to the fee (0 when there is none).
 */
internal class CoinPick(val coins: List<BtcCoin>, val feeSats: Long, val changeSats: Long, val droppedChangeSats: Long = 0L)

/**
 * A send of one account, built from public data only. Lumio reads the account's coins, picks the ones to spend, builds the unsigned PSBT,
 * checks Lensly's signature against it, and broadcasts the result.
 */
object BtcSend {
    /**
     * The confirmed unspent outputs of [account], each with the derivation of its key, and the first change index that has never been used.
     * It reads the same chains as the scan, with the gap limit, and never a balance that the scan would not reach. Unconfirmed outputs are
     * left out, so a send never spends an output that a node may not yet relay. An output or a transaction is confirmed only when the provider reports
     * the block the server lists for it as the block at its height (#3063), as the History checks (#2931); a server's height alone leaves it
     * unconfirmed. A block read that fails fails the send's read, as any other read does: it is never taken as a coin that is not confirmed, which
     * would show as no confirmed balance. Each block is read once per call. Confirmed outputs that an unconfirmed transaction of the account
     * already spends are left out of the coins too, and kept in [BtcSpendable.pendingCoins] by that transaction, so a send replaces one that is
     * still pending only when it is planned to ([BtcSend.plan] with a replaced attempt). With an [indexer], each coin gets the [OrdState] that
     * the indexer's answer gives its output, and a marked coin carries the risk mark (spec 5.5); an unchecked coin does not carry it, as the request
     * has no third state, and Lensly shows its caution for an input that is not marked. Without an indexer, every coin is plain and none is marked.
     *
     * Trust: an output that the indexer answers is plain is a plain bitcoin coin for the send, so an indexer that answers wrongly can make the send
     * spend an inscribed or rune coin. See [OrdIndexer] for the trust placed in its answers (issue #1898).
     */
    suspend fun spendable(
        account: BtcWatchOnlyAccount,
        scheduler: Scheduler,
        memo: ConcurrentMap<String, MemoStats> = ConcurrentHashMap(),
        nowMs: Long = System.currentTimeMillis(),
        indexer: OrdIndexer? = null,
    ): BtcSpendable {
        val net = account.network.networkId()
        // A read that may be answered from the scheduler's cache, which the session's scan fills, or one that always asks the server.
        fun statsOf(cached: Boolean): suspend (String) -> EsploraAddressStats = { address ->
            readStep(BtcReadStep.ADDRESS_HISTORY) {
                val cache: CacheUse<EsploraAddressStats>? = if (cached) CacheUse(CachePolicy.ShortTtl(DEFAULT_SHORT_TTL_MS), "stats/${net.chain}/$address", jsonCodec()) else null
                scheduler.run(AddressStats(net, address), Priority.FOREGROUND, cache)
            }
        }
        // The walk trusts what the session's scan read within the TTL, so a send right after a scan asks the server for little or nothing. The two
        // chains are walked at once, so the send takes as long as the longer chain, not the two added together. Each chain asks one address at a
        // time: the budget of a read counts its wait in the scheduler's queue, so reads of a window would be cut short behind each other, and a
        // read past the stop would be a request the scan did not need.
        val (receive, change) = coroutineScope {
            val receive = async { scanChain(account::receiveAddress, statsOf(cached = true), memo, nowMs, trustWithinTtl = true, window = 1) }
            val change = async { scanChain(account::changeAddress, statsOf(cached = true), memo, nowMs, trustWithinTtl = true, window = 1) }
            receive.await() to change.await()
        }
        val funded = receive.used.map { RECEIVE_BRANCH to it } + change.used.map { CHANGE_BRANCH to it }
        val holders = funded.filter { it.second.reading.balance != 0L }
        val checked = HashMap<Pair<Long, String>, Boolean>()
        // An answer decides: the listed block at the height, another block, or none there. A read that fails is a failed read of [step].
        suspend fun inItsBlock(height: Long?, hash: String?, step: BtcReadStep): Boolean {
            if (height == null || hash == null) return false
            return checked.getOrPut(height to hash.lowercase()) {
                readStep(step) {
                    try {
                        scheduler.run(BlockHashAt(net, height), Priority.FOREGROUND).equals(hash, ignoreCase = true)
                    } catch (e: ProviderError.NotFound) {
                        false
                    }
                }
            }
        }
        val confirmed = holders.flatMap { (branch, hit) ->
            readStep(BtcReadStep.UNSPENT_OUTPUTS) { scheduler.run(AddressUtxos(net, hit.address), Priority.FOREGROUND) }
                .filter { inItsBlock(it.blockHeight, it.blockHash, BtcReadStep.UNSPENT_OUTPUTS) }
                .map { Triple(branch, hit.index, it) }
        }
        // The server may still list an output that an unconfirmed send of the account spends, so the account's transactions are asked of the
        // server afresh, not from a reading that may be a minute old. Each holding address is asked once.
        // Each listed coin that an unconfirmed transaction spends, with the txid of that transaction. Only a transaction that spends a listed coin has
        // its block checked, so a send reads no block for the rest of the account's history.
        val listedCoins = confirmed.mapTo(HashSet()) { (_, _, utxo) -> utxo.txid to utxo.vout }
        val spentPending = holders.flatMap { (_, hit) ->
            readStep(BtcReadStep.ACCOUNT_TRANSACTIONS) { scheduler.run(AddressTxs(net, hit.address), Priority.FOREGROUND) }
        }.flatMap { tx -> tx.inputs.mapNotNull { input -> input.txid?.let { txid -> input.vout?.let { (txid to it) to tx } } } }
            .filter { (coin, tx) -> coin in listedCoins && !inItsBlock(tx.blockHeight, tx.blockHash, BtcReadStep.ACCOUNT_TRANSACTIONS) }
            .associate { (coin, tx) -> coin to tx.txid }
        val (held, listed) = confirmed.partition { (_, _, utxo) -> (utxo.txid to utxo.vout) in spentPending }
        val previous = (listed + held).map { it.third.txid }.distinct().associateWith { txid ->
            val raw = readStep(BtcReadStep.PREVIOUS_TRANSACTIONS) { scheduler.run(RawTx(net, txid), Priority.FOREGROUND) }
            val tx = Transaction.read(raw)
            require(tx.txid.toString() == txid) { "The server's transaction does not match the id it was asked for." }
            tx
        }
        // A coin's value is taken from the server's raw transaction, so the output it spends must be an amount and equal the listed value, which the
        // listing's parse already checked against the coin supply (issue #2275). Any other answer is an unreadable one. This holds for the coins
        // a pending send holds too, since a replacement spends them.
        for ((_, _, utxo) in listed + held) {
            val value = previous.getValue(utxo.txid).txOut.getOrNull(utxo.vout)?.amount?.sat
            if (value == null || value !in 0..MAX_SATS || value != utxo.valueSats) {
                throw BtcReadException(BtcReadStep.PREVIOUS_TRANSACTIONS, ProviderError.Unreadable(SHAPE_MESSAGE))
            }
        }
        // Each listed value is an amount, but the coins of several addresses may still add up past the coin supply. Such a listing is an
        // unreadable answer, never a total of 0 available (decision 2026-12-08, #2276).
        if (sumSats((listed + held).map { it.third.valueSats }) == null) {
            throw BtcReadException(BtcReadStep.UNSPENT_OUTPUTS, ProviderError.Unreadable(SHAPE_MESSAGE))
        }
        val outputs = (listed + held).map { it.third.txid to it.third.vout }
        // No indexer for the network means no check was configured, so none failed: every coin is plain (issue #1898, Decision 1).
        val states = indexer?.states(outputs) ?: outputs.associateWith { OrdState.PLAIN }
        fun coinOf(found: Triple<Int, Int, Utxo>): BtcCoin {
            val (branch, index, utxo) = found
            return BtcCoin(previous.getValue(utxo.txid), utxo.vout, branch, index, riskMarked = states[utxo.txid to utxo.vout] == OrdState.MARKED)
        }
        val coins = listed.map(::coinOf)
        val pendingCoins = held.groupBy({ (_, _, utxo) -> spentPending.getValue(utxo.txid to utxo.vout) }, ::coinOf)
        // The walk above may trust a reading a minute old, so the address that the change goes to is asked of the server itself, as other wallets
        // do at send time: a send that another send or another wallet has just paid change to must not pay change there again.
        val usedChange = change.used.map { it.index }.toSet()
        val fresh = statsOf(cached = false)
        // The search stops at the same limit as the walks: a server that answers used for every change address fails the send here.
        val nextChangeIndex = (0..BtcUsed.MAX_INDEX).firstOrNull { it !in usedChange && !fresh(account.changeAddress(it)).used } ?: throw pastLimit()
        return BtcSpendable(coins, nextChangeIndex, heldByPendingSend = held.isNotEmpty(), pendingCoins = pendingCoins, states = states)
    }

    /**
     * True when a new send may spend the coins of [attempt] to replace it: [attempt] is the unconfirmed transaction that holds coins of
     * [spendable], it spends exactly those coins, and it keeps its virtual size, which the fee rate it must beat is read from. Coins held by an
     * unconfirmed transaction that no attempt matches (one Lumio did not send) are never offered.
     */
    fun canReplace(spendable: BtcSpendable, attempt: SendAttempt): Boolean {
        val slot = attempt.slot as? AttemptSlot.Bitcoin ?: return false
        if (attempt.feeDetail !is AttemptFeeDetail.Bitcoin) return false
        val held = spendable.pendingCoins[attempt.txid] ?: return false
        return held.size == slot.inputs.size && held.map(::outpointOf).toSet() == slot.inputs.toSet()
    }

    /**
     * The pending send among [attempts] whose coins the fee sheet offers to a new send: an attempt that passes [canReplace] and keeps the ID of its send,
     * under which the new send is stored as its next attempt; the one sent last when there are several. Null when there is none.
     */
    fun replaceableAttempt(spendable: BtcSpendable, attempts: List<SendAttempt>): SendAttempt? =
        attempts.filter { it.sendId != null && canReplace(spendable, it) }.maxByOrNull { it.sentAtMs }

    /**
     * The least fee a send of [vsize] vbytes pays to replace [replacing] ([ReplacementFee.bitcoinMinimumFee], BIP125 rules 3 and 4, Bitcoin Core's rate
     * rule): the fee of [replacing] plus 1 sat for each of its own vbytes, and a fee rate above the rate of [replacing]. [replacing] must pass [canReplace].
     */
    fun replacementMinFee(replacing: SendAttempt, vsize: Long): Long = ReplacementFee.bitcoinMinimumFee(listOf(replacing), vsize)

    /**
     * The smallest whole fee rate, from 1 to 1,000 sat/vB, at which the send of [amountSats] to [recipient] that replaces [replacing] pays at least
     * [replacementMinFee] for its own size, before [plan] raises a fee to it; null when no rate in that range does (#3133), so the fee sheet does not
     * raise the field to a rate that does not meet it. Throws as [plan] does when the coins do not cover a rate it tries.
     */
    fun replacementRate(
        account: BtcWatchOnlyAccount,
        spendable: BtcSpendable,
        recipient: String,
        amountSats: Long,
        replacing: SendAttempt,
        chosen: List<BtcCoin>? = null,
    ): Double? {
        var rate = MIN_FEE_RATE
        while (true) {
            val plan = plan(account, spendable, recipient, amountSats, rate, chosen, replacing, meetReplacementMinimum = false)
            val need = replacementMinFee(replacing, plan.vsize)
            if (plan.feeSats >= need) return rate
            if (rate >= MAX_FEE_RATE) return null
            // A higher rate can add a coin, which makes the send larger, so the rate is checked again against its new size.
            rate = minOf(MAX_FEE_RATE, maxOf(rate + 1, ceil(need.toDouble() / plan.vsize)))
        }
    }

    /**
     * Marks the change address of [plan] as used in [memo], once the send has been broadcast, so the next send within the TTL pays its change to
     * another address even when the server has not yet listed the transaction. A plan with no change output reserves nothing. [memo] is the
     * session's in memory memo, so nothing is stored.
     */
    fun reserveChange(plan: BtcSendPlan, memo: ConcurrentMap<String, MemoStats>, nowMs: Long = System.currentTimeMillis()) {
        val index = plan.changeIndex ?: return
        memo[plan.account.changeAddress(index)] = MemoStats(AddressReading(used = true, confirmedSats = 0L, unconfirmedSats = 0L), nowMs)
    }

    /**
     * The send of [amountSats] to [recipient] at [feeRateSatPerVb]. The recipient must be an address of the account's network. Throws
     * IllegalArgumentException, with the owner's words, when the coins do not cover the amount and the fee.
     *
     * With [replacing], an attempt that passes [canReplace], the send spends every coin of that attempt first, in its order, and then other coins
     * ([chosen], else the confirmed coins) only when the amount and the fee need them. Its fee is the fee rate's, raised when that is less to
     * [replacementMinFee] for the send's own size, so the network never refuses it for its fee (#3127); the raise is never paid back as change.
     * [replacementRate] gives the least rate that meets [replacementMinFee] without the raise.
     */
    fun plan(
        account: BtcWatchOnlyAccount,
        spendable: BtcSpendable,
        recipient: String,
        amountSats: Long,
        feeRateSatPerVb: Double,
        chosen: List<BtcCoin>? = null,
        replacing: SendAttempt? = null,
    ): BtcSendPlan = plan(account, spendable, recipient, amountSats, feeRateSatPerVb, chosen, replacing, meetReplacementMinimum = true)

    /** [plan], whose fee for a replacement is raised to [replacementMinFee] only when [meetReplacementMinimum] is true. */
    private fun plan(
        account: BtcWatchOnlyAccount,
        spendable: BtcSpendable,
        recipient: String,
        amountSats: Long,
        feeRateSatPerVb: Double,
        chosen: List<BtcCoin>?,
        replacing: SendAttempt?,
        meetReplacementMinimum: Boolean,
    ): BtcSendPlan {
        require(amountSats >= DUST_SATS) { BELOW_DUST_WORDS }
        val network = account.network
        val recipientScript = scriptOf(network, recipient)
        val changeScript = scriptOf(network, account.changeAddress(spendable.nextChangeIndex))
        fun outputs(change: Long?): List<TxOut> = listOfNotNull(
            TxOut(Satoshi(amountSats), recipientScript),
            change?.let { TxOut(Satoshi(it), changeScript) },
        )
        fun vsizeOf(coins: List<BtcCoin>, withChange: Boolean): Long =
            BtcFeeRate.estimatedVsize(BtcUnsignedPsbt.transaction(coins, outputs(if (withChange) 0L else null)), account.scriptType)
        // The automatic choice, or the owner's own coins picked by the same rule of fee and change, so the Review plan and the amount page agree.
        val pick = if (replacing != null) {
            check(canReplace(spendable, replacing)) { "A replacing send is planned only for an attempt whose coins are pending." }
            val byOutpoint = spendable.pendingCoins.getValue(replacing.txid).associateBy(::outpointOf)
            val held = (replacing.slot as AttemptSlot.Bitcoin).inputs.map(byOutpoint::getValue)
            val others = (chosen ?: spendable.coins).filter { outpointOf(it) !in byOutpoint }.sortedWith(coinOrder(spendable::stateOf))
            val minFee: (Long) -> Long = if (meetReplacementMinimum) { vsize -> replacementMinFee(replacing, vsize) } else { _ -> 0L }
            (0..others.size).firstNotNullOfOrNull { payWith(held + others.take(it), amountSats, feeRateSatPerVb, ::vsizeOf, minFee) }
                ?: throw IllegalArgumentException(if (chosen == null) BALANCE_SHORT_WORDS else SHORT_CHOICE_WORDS)
        } else if (chosen == null) {
            try {
                chooseCoins(spendable.coins, amountSats, feeRateSatPerVb, ::vsizeOf, spendable::stateOf)
            } catch (e: IllegalArgumentException) {
                throw CoinChoiceShort(if (spendable.heldByPendingSend) PENDING_SPEND_WORDS else e.message, e)
            }
        } else {
            payWith(chosen.sortedWith(coinOrder(spendable::stateOf)), amountSats, feeRateSatPerVb, ::vsizeOf) ?: throw IllegalArgumentException(SHORT_CHOICE_WORDS)
        }
        val withChange = pick.changeSats > 0
        val psbt = BtcUnsignedPsbt.build(account, pick.coins, outputs(if (withChange) pick.changeSats else null))
        return BtcSendPlan(
            network = network,
            account = account,
            recipient = recipient,
            amountSats = amountSats,
            feeRateSatPerVb = feeRateSatPerVb,
            coins = pick.coins,
            changeIndex = if (withChange) spendable.nextChangeIndex else null,
            changeSats = pick.changeSats,
            feeSats = pick.feeSats,
            vsize = BtcFeeRate.estimatedVsize(psbt.global.tx, account.scriptType),
            psbt = psbt,
            heldSpent = HeldCoins.of(pick.coins, spendable::stateOf),
            droppedChangeSats = pick.droppedChangeSats,
            replacing = replacing,
        )
    }

    /**
     * The signed transaction that [ur] carries for [plan], accepted by the island of FS-661. The answer must be a `ur:crypto-psbt` for the
     * plan's transaction: the same inputs and outputs, and for every input the same previous output (script and amount) as the coin the plan
     * spends from the account. Those previous outputs are checked before the signatures, because a signature verifies under the previous
     * outputs the answer itself carries. Every input must then carry Lensly's signature. Throws IllegalArgumentException, with the owner's
     * words, for any other answer.
     */
    fun signed(plan: BtcSendPlan, ur: UR): PairedSignature<BtcSignedSend> {
        val psbt = try {
            BtcPsbt.fromUr(ur)
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("This code is not a signed request from Lensly.", e)
        }
        val planned = BtcPsbt.spentOutputs(plan.psbt)
        val carried = BtcPsbt.spentOutputs(psbt)
        val answers = psbt.global.tx.txid == plan.tx.txid &&
            psbt.global.tx.txIn.map { it.outPoint } == plan.tx.txIn.map { it.outPoint } &&
            psbt.global.tx.txOut == plan.tx.txOut &&
            carried == planned
        // The plan's coins are the stored account's, so an answer whose previous outputs carry their scripts spends the account's coins.
        val spendsAccountCoins = carried.size == planned.size &&
            carried.indices.all { carried[it]?.publicKeyScript == planned[it]?.publicKeyScript }
        val finalized = runCatching { BtcPsbt.finalizeAndExtract(psbt) }
        val signed = when (val verdict = PairedSignature.decide(
            answersThisRequest = answers,
            signatureVerifies = finalized.isSuccess,
            signerIsPairedAccount = spendsAccountCoins,
        ) { BtcSignedSend(plan, finalized.getOrThrow()) }) {
            is Verdict.Accepted -> verdict.acceptance
            is Verdict.Refused -> {
                if ((verdict.reasons and (Islands.OTHER_REQUEST or Islands.NOT_PAIRED_ACCOUNT)) != 0) {
                    throw IllegalArgumentException("This signature is for a different transaction.")
                }
                // A signature that does not verify keeps the words that finalizing it gives.
                throw checkNotNull(finalized.exceptionOrNull()) {
                    "A refusal that is not for another transaction is a signature that does not verify"
                }
            }
        }
        val tx = signed.value.tx
        require(tx.txOut == plan.tx.txOut && tx.txIn.map { it.outPoint } == plan.tx.txIn.map { it.outPoint }) {
            "The signed transaction does not pay the outputs that you made."
        }
        return signed
    }

    /**
     * Broadcasts [signed] on its plan's network and returns its id. Before any call, the transaction must be the plan's: the same version, lock
     * time, inputs (outpoint and sequence, in order) and outputs; otherwise nothing is sent. The server must report the id of its transaction, so
     * the owner is never sent to a transaction that Lumio did not sign. The broadcast is routed by the scheduler, as every Bitcoin call is.
     */
    suspend fun broadcast(scheduler: Scheduler, signed: PairedSignature<BtcSignedSend>): String {
        val plan = signed.value.plan
        val tx = signed.value.tx
        val unsigned = plan.tx
        check(
            tx.version == unsigned.version && tx.lockTime == unsigned.lockTime &&
                tx.txIn.map { it.outPoint to it.sequence } == unsigned.txIn.map { it.outPoint to it.sequence } && tx.txOut == unsigned.txOut,
        ) { "A broadcast sends only the transaction of its own plan." }
        return broadcastTx(scheduler, plan.network, tx)
    }

    /**
     * Broadcasts [tx], a signed transaction, on [network] and returns its id, through the scheduler. The server must report the id of [tx], so the owner
     * is never sent to a transaction that Lumio did not send. [broadcast] checks a plan's transaction first; the cancel Lensly signed with a send (#2806)
     * is checked when it is read ([BtcCancel.stored]).
     */
    suspend fun broadcastTx(scheduler: Scheduler, network: BtcNetwork, tx: Transaction): String {
        val expected = tx.txid.toString()
        val reported = readStep(BtcReadStep.BROADCAST, retry = false) {
            scheduler.run(Broadcast(network.networkId(), Transaction.write(tx)), Priority.FOREGROUND)
        }
        if (reported != expected) {
            // The server accepted the broadcast, so the transaction may be on the network: the cause marks the outcome unknown.
            val words = "The server reported a different transaction id. Check the explorer before you send again."
            throw IllegalArgumentException(words, ProviderError.Unreadable(words))
        }
        return reported
    }

    /**
     * Broadcasts [signed] and returns its id. The change address of its plan is reserved in [memo] when the
     * broadcast succeeds, and also when its outcome is unknown, because the transaction may have reached the network. A refusal by the
     * server reserves nothing.
     */
    suspend fun broadcastPlan(
        scheduler: Scheduler,
        signed: PairedSignature<BtcSignedSend>,
        memo: ConcurrentMap<String, MemoStats>,
        nowMs: Long = System.currentTimeMillis(),
    ): String {
        val plan = signed.value.plan
        val reported = try {
            broadcast(scheduler, signed)
        } catch (e: Exception) {
            if (mayHaveBroadcast(e)) reserveChange(plan, memo, nowMs)
            throw e
        }
        reserveChange(plan, memo, nowMs)
        return reported
    }

    /**
     * True unless [error] is the server's refusal of a transaction. A timeout, an answer that cannot be read, or an error with no server answer
     * behind it may still have broadcast the transaction.
     */
    internal fun mayHaveBroadcast(error: Throwable): Boolean {
        val failure = generateSequence(error) { it.cause }.firstNotNullOfOrNull { it as? ProviderError } ?: return true
        return failure is ProviderError.Transient || failure is ProviderError.Unreadable
    }

    /**
     * Where the fee rate of a send starts. It is the server's estimate for the target that is about 30 minutes (three blocks). Without that
     * target, it is the next longer target within an hour, else the next shorter one. The rate is rounded up and kept from 1 to 1000 sat/vB, the
     * range the fee field accepts. When the server gives no estimate within an hour, the rate is [FALLBACK_FEE_RATE_SAT_PER_VB], and
     * [FeeSuggestion.fromEstimate] is false.
     */
    fun feeSuggestion(estimates: Map<Int, Double>?): FeeSuggestion {
        val within = estimates.orEmpty().filterKeys { it in 1..LONGEST_SUGGESTED_TARGET_BLOCKS }
        val target = within.keys.filter { it >= SUGGESTED_TARGET_BLOCKS }.minOrNull() ?: within.keys.maxOrNull()
            ?: return FeeSuggestion(FALLBACK_FEE_RATE_SAT_PER_VB, fromEstimate = false)
        return FeeSuggestion(ceil(within.getValue(target).coerceIn(MIN_FEE_RATE, MAX_FEE_RATE)), fromEstimate = true)
    }

    /**
     * The text the fee field shows: a whole rate as a whole number of sat/vB, and a rate typed with decimals as typed, so a sheet that opens again and
     * closes with no edit applies the same rate (#1925).
     */
    fun formatFeeRate(satPerVb: Double): String = BigDecimal.valueOf(satPerVb).stripTrailingZeros().toPlainString()

    /** The text the amount field shows for [sats]: BTC with no trailing zeros, which [BtcSendInput.amountSats] reads back. */
    fun formatAmount(sats: Long): String = BigDecimal.valueOf(sats, SAT_DECIMALS).stripTrailingZeros().toPlainString()

    /**
     * The most a send of the plain coins of [spendable] to [recipient] at [feeRateSatPerVb] can pay: every plain coin among [chosen] (else among all
     * coins), no change, less the fee of that request, so Review plans the filled amount on the owner's ticked coins. A held coin, marked or unchecked,
     * is never counted (issue #1924), so the result is null when no such coin is plain. Throws IllegalArgumentException, with the owner's words, when
     * the fee takes all of it: [SHORT_CHOICE_WORDS] for ticked coins. Otherwise those words name Pending Send only when one of [attempts] is the
     * pending send that holds the other coins ([replaceableAttempt]), since Pending Send can replace or cancel only a send Lumio has an attempt for (#3117).
     * With [replacing], the send replaces that pending send, and the result is [maxReplacingSats] on the coins [chosen] or else all coins.
     */
    fun maxAmountSats(
        account: BtcWatchOnlyAccount,
        spendable: BtcSpendable,
        recipient: String,
        feeRateSatPerVb: Double,
        attempts: List<SendAttempt> = emptyList(),
        replacing: SendAttempt? = null,
        chosen: List<BtcCoin>? = null,
    ): Long? {
        if (replacing != null) return maxReplacingSats(account, spendable, recipient, feeRateSatPerVb, replacing, chosen)
        val coins = chosen?.filter { spendable.stateOf(it) == OrdState.PLAIN } ?: spendable.plainCoins
        val recipientScript = scriptOf(account.network, recipient)
        if (coins.isEmpty()) return null
        val total = coins.sumOf { it.valueSats }
        val outputs = listOf(TxOut(Satoshi(total), recipientScript))
        val vsize = BtcFeeRate.estimatedVsize(BtcUnsignedPsbt.transaction(coins, outputs), account.scriptType)
        val max = total - feeFor(vsize, feeRateSatPerVb)
        require(max >= DUST_SATS) {
            when {
                chosen != null -> SHORT_CHOICE_WORDS
                !spendable.heldByPendingSend -> "The confirmed balance does not cover the fee."
                replaceableAttempt(spendable, attempts) != null -> PENDING_SPEND_WORDS
                else -> AUTO_CHOICE_SHORT_WORDS
            }
        }
        return max
    }

    /**
     * The most a send that replaces [replacing] can pay (#3121): every coin of [replacing], which a replacement spends whatever their state, and the
     * plain coins among [chosen] (else among all coins), no change, less the fee at [feeRateSatPerVb] and at least [replacementMinFee]. A held coin
     * outside [replacing] is never counted (issue #1924). The plain coins count in the order [plan] adds them, and only as far as they raise the
     * amount: a coin worth less than the fee it adds is left out, so the plan of the filled amount pays no change (#3127). The amount is then planned
     * as Review plans it ([plan] with the same coins and [replacing]), so Review accepts what Use Max fills. Throws IllegalArgumentException with [AUTO_CHOICE_SHORT_WORDS] when the fee takes all of it.
     */
    private fun maxReplacingSats(
        account: BtcWatchOnlyAccount,
        spendable: BtcSpendable,
        recipient: String,
        feeRateSatPerVb: Double,
        replacing: SendAttempt,
        chosen: List<BtcCoin>?,
    ): Long {
        check(canReplace(spendable, replacing)) { "A replacing send is planned only for an attempt whose coins are pending." }
        val held = spendable.pendingCoins.getValue(replacing.txid)
        val heldOutpoints = held.map(::outpointOf).toSet()
        val others = (chosen ?: spendable.coins).filter { outpointOf(it) !in heldOutpoints && spendable.stateOf(it) == OrdState.PLAIN }
            .sortedWith(coinOrder(spendable::stateOf))
        val recipientScript = scriptOf(account.network, recipient)
        val max = (0..others.size).maxOf { count ->
            val coins = held + others.take(count)
            val total = checkNotNull(sumSats(coins.map { it.valueSats }))
            val vsize = BtcFeeRate.estimatedVsize(BtcUnsignedPsbt.transaction(coins, listOf(TxOut(Satoshi(total), recipientScript))), account.scriptType)
            total - maxOf(feeFor(vsize, feeRateSatPerVb), replacementMinFee(replacing, vsize))
        }
        require(max >= DUST_SATS) { AUTO_CHOICE_SHORT_WORDS }
        return plan(account, spendable, recipient, max, feeRateSatPerVb, chosen, replacing).amountSats
    }

    /**
     * What the fee field shows when a [suggestion] arrives. An owner's own text is never replaced, even when it is blank.
     */
    fun fieldAfterSuggestion(current: String, edited: Boolean, suggestion: Double): String =
        if (edited) current else formatFeeRate(suggestion)
}

/** A send's starting fee rate, and whether the server's estimate gave it. [satPerVb] is what the form starts at. */
class FeeSuggestion(val satPerVb: Double, val fromEstimate: Boolean)

/**
 * The order a send takes coins in, given each coin's state: plain first, then unchecked, then marked, and largest first within each state, so a
 * coin the indexer marked is spent only when the others do not cover it.
 */
private fun coinOrder(stateOf: (BtcCoin) -> OrdState): Comparator<BtcCoin> = compareBy<BtcCoin> {
    when (stateOf(it)) {
        OrdState.PLAIN -> 0
        OrdState.UNCHECKED -> 1
        OrdState.MARKED -> 2
    }
}.thenByDescending { it.valueSats }

/** The words for confirmed coins that cannot pay the amount and the fee. */
private const val BALANCE_SHORT_WORDS = "The confirmed balance does not cover this amount and its fee."

/** The words for a coin choice that cannot pay the amount and the fee. */
internal const val SHORT_CHOICE_WORDS = "These coins don't cover the amount and the fee."

/**
 * The words the Amount page shows when the automatic coin choice cannot pay the amount and its fee (#3102). They say what can happen, so they are true
 * both when the balance is short and when coins are held by a pending send that Lumio has no attempt for.
 */
internal const val AUTO_CHOICE_SHORT_WORDS =
    "These coins cannot cover this amount and its fee right now. Some coins may be held by a send that has not confirmed."

/** The automatic coin choice of [BtcSend.plan] cannot pay the amount and its fee; [message] is the plan's own words, as before. */
internal class CoinChoiceShort(message: String?, cause: Throwable) : IllegalArgumentException(message, cause)

/**
 * Plain coins first, then unchecked ones, then marked ones, largest first within each, as [stateOf] gives each coin's state; so a coin the
 * indexer marked is spent only when the others do not cover the amount and the fee.
 * Coins are added in that order until they cover the amount and the fee, which is the fee rate times the estimated vsize of the request,
 * rounded up. Change is paid out only when it is at least [DUST_SATS]. A smaller remainder goes to the fee.
 * [vsizeOf] gives the vsize of a request that spends the coins it is given, with or without its change output.
 */
internal fun chooseCoins(
    coins: List<BtcCoin>,
    amountSats: Long,
    feeRateSatPerVb: Double,
    vsizeOf: (List<BtcCoin>, Boolean) -> Long,
    stateOf: (BtcCoin) -> OrdState,
): CoinPick {
    require(coins.isNotEmpty()) { "This account has no confirmed balance to send." }
    val chosen = mutableListOf<BtcCoin>()
    for (coin in coins.sortedWith(coinOrder(stateOf))) {
        chosen += coin
        payWith(chosen, amountSats, feeRateSatPerVb, vsizeOf)?.let { return it }
    }
    BtcSendInput.overBalance(amountSats, sumSats(coins.map { it.valueSats }) ?: 0L)?.let { throw IllegalArgumentException(it) }
    throw IllegalArgumentException(BALANCE_SHORT_WORDS)
}

/**
 * The pick of exactly [coins], with the fee and change of its request, or null when they do not cover [amountSats] and the fee. The fee is the
 * rate's, or [minFee] of the request's vsize when that is more. Change is paid out only when it is at least [DUST_SATS]; a smaller remainder goes
 * to the fee. [chooseCoins] and a coin choice both pick with this.
 */
internal fun payWith(
    coins: List<BtcCoin>,
    amountSats: Long,
    feeRateSatPerVb: Double,
    vsizeOf: (List<BtcCoin>, Boolean) -> Long,
    minFee: (Long) -> Long = { 0L },
): CoinPick? {
    if (coins.isEmpty()) return null
    val total = sumSats(coins.map { it.valueSats }) ?: return null
    fun feeOf(vsize: Long): Long = maxOf(feeFor(vsize, feeRateSatPerVb), minFee(vsize))
    val feeWithChange = feeOf(vsizeOf(coins, true))
    val change = total - amountSats - feeWithChange
    if (change >= DUST_SATS) return CoinPick(coins.toList(), feeWithChange, change)
    val feeWithout = feeOf(vsizeOf(coins, false))
    val remainder = total - amountSats - feeWithout
    return if (remainder >= 0) CoinPick(coins.toList(), total - amountSats, 0L, droppedChangeSats = remainder) else null
}

/** The fee rate of [feeSats] over [vsize] vbytes in tenths of a sat/vB, rounded up. Integer arithmetic only, so the shown rate is never below the real one. */
internal fun effectiveRateTenths(feeSats: Long, vsize: Long): Long {
    require(feeSats >= 0 && vsize > 0) { "A fee rate needs a fee of 0 or more and a vsize above 0." }
    val tenths = Math.multiplyExact(feeSats, 10L)
    return tenths / vsize + if (tenths % vsize == 0L) 0L else 1L
}

/** The outpoint of [coin] as an attempt's slot names it: txid and vout joined by a colon. */
internal fun outpointOf(coin: BtcCoin): String = "${coin.previous.txid}:${coin.vout}"

/** The address that holds [coin] of [account]: a receive or a change address, by the coin's branch. */
internal fun coinAddress(account: BtcWatchOnlyAccount, coin: BtcCoin): String =
    if (coin.branch == CHANGE_BRANCH) account.changeAddress(coin.index) else account.receiveAddress(coin.index)

/** The fee of a request of [vsize] vbytes at [feeRateSatPerVb], rounded up to a whole satoshi. */
internal fun feeFor(vsize: Long, feeRateSatPerVb: Double): Long = ceil(vsize * feeRateSatPerVb).toLong()

/** The output script of [address] on [network]. Throws IllegalArgumentException when [address] is not one of that network. */
internal fun scriptOf(network: BtcNetwork, address: String): ByteArray =
    when (val script = Bitcoin.addressToPublicKeyScript(network.chain.chainHash, address)) {
        is Either.Left -> throw IllegalArgumentException("This is not a valid ${if (network == BtcNetwork.MAINNET) "mainnet" else "testnet4"} address.")
        is Either.Right -> Script.write(script.value)
    }

/** The owner's inputs for a send, checked. Each check throws IllegalArgumentException with the words the form shows. */
object BtcSendInput {
    private const val MAX_AMOUNT_CHARS = 20
    private val MAX_BTC = BigDecimal("21000000")
    private val DECIMAL = Regex("\\d+(\\.\\d+)?")

    /** The recipient, trimmed, when it is an address of [network]. */
    fun recipient(text: String, network: BtcNetwork): String {
        val address = text.trim()
        require(address.isNotEmpty()) { "Enter the recipient address." }
        try {
            scriptOf(network, address)
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("Enter a ${if (network == BtcNetwork.MAINNET) "mainnet" else "testnet4"} address.", e)
        }
        return address
    }

    /** The amount of [text] in BTC, in satoshis. It has at most 8 decimal places, is more than the dust limit, and is at most all bitcoin. */
    fun amountSats(text: String): Long {
        val amount = text.trim()
        require(amount.length <= MAX_AMOUNT_CHARS && DECIMAL.matches(amount)) { "Enter an amount in BTC, such as 0.001." }
        val value = BigDecimal(amount)
        require(value.signum() > 0) { "Enter an amount above 0" }
        require(value <= MAX_BTC) { "The amount is more than all the bitcoin there is." }
        require(value.stripTrailingZeros().scale() <= SAT_DECIMALS) { "Use at most 8 decimal places for BTC." }
        val sats = value.movePointRight(SAT_DECIMALS).toBigIntegerExact().toLong()
        require(sats >= DUST_SATS) { "The amount must be at least $DUST_SATS sat, the dust limit." }
        return sats
    }

    /**
     * The reason [typed] cannot be sent from coins worth [total] sats: what it is, or the words that it is more than the coins hold. Null when it can be
     * sent, or when nothing is typed yet.
     */
    fun amountError(typed: String, total: Long?): String? {
        if (typed.isBlank()) return null
        val sats = runCatching { amountSats(typed) }.getOrElse { return it.message }
        return total?.let { overBalance(sats, it) }
    }

    /** The words for [sats] more than [total] sats of coins, or null when they are not more. */
    fun overBalance(sats: Long, total: Long): String? = if (sats > total) "More than your available ${btcText(total)}" else null

    /** The fee rate of [text] in sat/vB, from [min] to 1000: 1, or the replacement minimum while a pending send's coins are picked. */
    fun feeRate(text: String, min: Double = MIN_FEE_RATE): Double {
        val rate = text.trim()
        require(rate.length <= 8 && DECIMAL.matches(rate)) { "Enter a fee rate in sat/vB, such as 2." }
        val value = rate.toDouble()
        require(value >= min && value <= MAX_FEE_RATE) { "The fee rate must be from ${feeRateRangeWords(min)} sat/vB." }
        return value
    }
}
