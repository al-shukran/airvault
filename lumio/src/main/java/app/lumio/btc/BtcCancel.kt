package app.lumio.btc

import app.airvault.chains.bitcoin.signer.BtcCancelShape
import app.airvault.chains.bitcoin.signer.BtcPsbt
import app.lensly.app.AddressNotes
import app.lensly.core.btc.BtcCoin
import app.lensly.core.btc.BtcFeeRate
import app.lensly.core.btc.BtcUnsignedPsbt
import app.lensly.core.btc.BtcWatchOnlyAccount
import app.lensly.core.wallet.toHex
import app.lumio.btcFailure
import app.lumio.coinsRowText
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.provider.ProviderError
import app.lumio.data.tx.PresignedCancel
import app.lumio.data.tx.SendAttempt
import app.lumio.nameDropped
import app.lumio.notesName
import app.lumio.send.SendAccountName
import app.lumio.send.SubmitFailure
import app.lumio.send.algorand.AlgorandCancel
import app.lumio.send.cancel.ReplacementFee
import app.lumio.send.cancel.othersStopped
import app.lumio.ui.send.BtcCancelCopy
import app.lumio.ui.send.FeeStop
import app.lumio.ui.send.clockOf
import app.lumio.ui.send.stopRate
import com.sparrowwallet.hummingbird.UR
import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.Satoshi
import fr.acinq.bitcoin.ScriptWitness
import fr.acinq.bitcoin.Transaction
import fr.acinq.bitcoin.TxOut
import fr.acinq.bitcoin.psbt.DataEntry
import fr.acinq.bitcoin.psbt.Psbt
import java.math.BigInteger
import java.util.concurrent.ConcurrentMap
import kotlin.math.roundToLong
import kotlin.coroutines.cancellation.CancellationException
import app.airvault.chains.bitcoin.signer.btcText as lenslyBtcText

/**
 * The cancel of a pending Bitcoin send (#2805 T4): a transaction that spends every coin of the send's attempt that is pending now, in its order, to one
 * output, the account's next unused change address, for the coins' total less the fee. While no attempt is pending and every attempt's coins are still
 * unspent coins of the account, the send may have left every pool and can still confirm: the cancel then spends every coin of every attempt ([coinsOf], #3457). Its fee is at least the replacement minimum over the attempts
 * of the send ([ReplacementFee.bitcoinMinimumFee], BIP125 rules 3 and 4), so only one of the send and its cancel can confirm. Lensly signs only this
 * shape as a cancel: exactly one output, to a change address of the signing account, all the send's inputs, and a higher fee. The cancel is planned
 * under the send's ID, so its broadcast is stored as the next attempt of the send, of kind CANCEL.
 */
object BtcCancel {
    /** The refusal of a cancel when an attempt of the send has confirmed: the send, or a transaction stored in its place. */
    internal const val CONFIRMED = AlgorandCancel.CONFIRMED

    /**
     * The attempt of the send whose coins are pending now: among [attempts], the one that an unconfirmed transaction of the account spends exactly the
     * coins of ([BtcSend.canReplace]); the one sent last when there are several. Null when no attempt's coins are pending: it confirmed, or left the pool.
     */
    fun pendingAttempt(spendable: BtcSpendable, attempts: List<SendAttempt>): SendAttempt? =
        attempts.filter { BtcSend.canReplace(spendable, it) }.maxByOrNull { it.sentAtMs }

    /** The coins a cancel spends, and the attempt of the send it takes the place of ([BtcSendPlan.replacing]). */
    internal class CancelCoins(val attempt: SendAttempt, val coins: List<BtcCoin>)

    /**
     * The coins a cancel of the send whose broadcasts are [attempts] spends: those of [pendingAttempt], in its order. While no attempt's coins are
     * pending (a send no provider holds, which can still confirm while its coins are unspent, #3457), every coin an attempt spends, the newest attempt's
     * first, each attempt's in its order, when every one is still an unspent coin of [spendable] that no pending transaction spends; the cancel then
     * takes the newest attempt's place and conflicts with every attempt. Null when neither holds: an attempt confirmed, a coin is spent or held by
     * another transaction, or an attempt holds no coins.
     */
    internal fun coinsOf(spendable: BtcSpendable, attempts: List<SendAttempt>): CancelCoins? {
        pendingAttempt(spendable, attempts)?.let { attempt ->
            val byOutpoint = spendable.pendingCoins.getValue(attempt.txid).associateBy(::outpointOf)
            return CancelCoins(attempt, (attempt.slot as AttemptSlot.Bitcoin).inputs.map(byOutpoint::getValue))
        }
        val newestFirst = attempts.sortedByDescending { it.sentAtMs }
        val inputs = newestFirst.map { attempt -> (attempt.slot as? AttemptSlot.Bitcoin)?.inputs?.takeIf { it.isNotEmpty() } ?: return null }
        val unspent = spendable.coins.associateBy(::outpointOf)
        return CancelCoins(newestFirst.firstOrNull() ?: return null, inputs.flatten().distinct().map { unspent[it] ?: return null })
    }

    /**
     * The least whole fee rate, in sat/vB, at which [cancel] pays the replacement minimum over the send's [attempts] for its own size: the range minimum
     * of the cancel's fee sheet (Decision 2026-12-10, #2805 OPEN-2).
     */
    fun leastRate(cancel: BtcSendPlan, attempts: List<SendAttempt>): Double {
        val least = ReplacementFee.bitcoinMinimumFee(attempts, cancel.vsize)
        return ((least + cancel.vsize - 1) / cancel.vsize).toDouble()
    }

    /**
     * The cancel of the send whose broadcasts are [attempts], from [account] with the coins of [spendable], at [feeRateSatPerVb]. Its fee is the rate's,
     * raised when that is less to the replacement minimum over [attempts] for the cancel's own size. Throws IllegalArgumentException with the owner's
     * words when the send's coins are neither pending nor unspent ([coinsOf]), when the attempts are not of one send, or when the coins less the fee are below the
     * dust limit, the refusal a send's plan gives.
     */
    fun plan(account: BtcWatchOnlyAccount, spendable: BtcSpendable, attempts: List<SendAttempt>, feeRateSatPerVb: Double): BtcSendPlan {
        val held = requireNotNull(coinsOf(spendable, attempts)) { "No attempt of this send is pending." }
        val attempt = held.attempt
        val sendId = requireNotNull(attempt.sendId) { "The send does not hold its ID." }
        require(attempts.all { it.sendId == sendId }) { "These attempts are not this send's." }
        val coins = held.coins
        val total = checkNotNull(sumSats(coins.map { it.valueSats })) { "A send's coins add up past the coin supply." }
        val network = account.network
        val address = account.changeAddress(spendable.nextChangeIndex)
        val script = scriptOf(network, address)
        val vsize = BtcFeeRate.estimatedVsize(BtcUnsignedPsbt.transaction(coins, listOf(TxOut(Satoshi(total), script))), account.scriptType)
        val fee = maxOf(feeFor(vsize, feeRateSatPerVb), ReplacementFee.bitcoinMinimumFee(attempts, vsize))
        val amount = total - fee
        require(amount >= DUST_SATS) { BELOW_DUST_WORDS }
        val psbt = BtcUnsignedPsbt.build(account, coins, listOf(TxOut(Satoshi(amount), script)))
        return BtcSendPlan(
            network = network,
            account = account,
            recipient = address,
            amountSats = amount,
            feeRateSatPerVb = feeRateSatPerVb,
            coins = coins,
            changeIndex = null,
            changeSats = 0L,
            feeSats = fee,
            vsize = BtcFeeRate.estimatedVsize(psbt.global.tx, account.scriptType),
            psbt = psbt,
            sendId = sendId,
            // The coins the send spent, which the owner confirmed for it: the review shows their Coins row, with no new tick (Decision 2026-12-10).
            heldSpent = HeldCoins.of(coins, spendable::stateOf),
            replacing = attempt,
        )
    }

    /**
     * [cancel], or, while it is the transaction of one of [refused], the signed bytes of the cancels the node refused (#3294), [cancel] with its fee 1 sat
     * higher, the smallest fee step, taken from its one output, each time. Lensly's signatures are deterministic, so the same transaction signed again
     * would be the refused bytes, which the node refuses again. [cancel] is the transaction of refused bytes when its version, lock time, inputs with
     * their sequences, and outputs are theirs. Throws IllegalArgumentException with [BELOW_DUST_WORDS] when the output less 1 sat is below the dust limit.
     */
    fun unlike(cancel: BtcSendPlan, refused: List<ByteArray>): BtcSendPlan {
        val txs = refused.mapNotNull { runCatching { Transaction.read(it) }.getOrNull() }
        var now = cancel
        while (txs.any { tx -> sameTransaction(tx, now.tx) }) {
            val output = now.tx.txOut.single()
            val amount = now.amountSats - 1
            require(amount >= DUST_SATS) { BELOW_DUST_WORDS }
            now = BtcSendPlan(
                network = now.network,
                account = now.account,
                recipient = now.recipient,
                amountSats = amount,
                feeRateSatPerVb = now.feeRateSatPerVb,
                coins = now.coins,
                changeIndex = null,
                changeSats = 0L,
                feeSats = now.feeSats + 1,
                vsize = now.vsize,
                psbt = BtcUnsignedPsbt.build(now.account, now.coins, listOf(TxOut(Satoshi(amount), output.publicKeyScript))),
                sendId = now.sendId,
                heldSpent = now.heldSpent,
                replacing = now.replacing,
            )
        }
        return now
    }

    /** True when [a] and [b] are one transaction once signed: the same version, lock time, inputs with their sequences, and outputs. */
    private fun sameTransaction(a: Transaction, b: Transaction): Boolean =
        a.version == b.version && a.lockTime == b.lockTime && a.txOut == b.txOut && a.txIn.map { it.outPoint to it.sequence } == b.txIn.map { it.outPoint to it.sequence }

    /**
     * The words of a cancel whose send has no attempt pending ([pendingAttempt] null): [CONFIRMED] when [confirmed] reads that an attempt of the send
     * confirmed, else [notPending], since the send may only have left the pool. A read of [confirmed] that fails says [notPending].
     */
    internal suspend fun notPendingWords(confirmed: suspend () -> Boolean, notPending: String): String =
        if (readsConfirmed(confirmed)) CONFIRMED else notPending

    /**
     * What the cancel's page shows for [error], a cancel that could not be planned: the owner's words of a refusal the cancel's own checks give
     * ([CONFIRMED], [BELOW_DUST_WORDS]), else [fallback]. No other message reaches the owner, such as that of a stored attempt that lacks a part the
     * cancel needs.
     */
    internal fun notice(error: Throwable, fallback: String): String =
        error.message?.takeIf { error is IllegalArgumentException && it in OWNER_WORDS } ?: fallback

    private val OWNER_WORDS = setOf(CONFIRMED, BELOW_DUST_WORDS)

    /**
     * The attempt the review of [cancel] shows as the send: the attempt whose coins it spends ([BtcSendPlan.replacing]), unless that is a cancel sent
     * before; then the last of [attempts] that is not a cancel. Null when there is none.
     */
    internal fun sendOf(cancel: BtcSendPlan, attempts: List<SendAttempt>): SendAttempt? =
        cancel.replacing?.takeIf { it.kind != AttemptKind.CANCEL } ?: attempts.filter { it.kind != AttemptKind.CANCEL }.maxByOrNull { it.sentAtMs }

    /**
     * Broadcasts a signed cancel that pays [recipient] through [broadcast], and marks that address used in [memo] when the network took it or may have,
     * so the next send within the TTL pays its change to another address. A refusal by the server marks nothing.
     */
    suspend fun send(recipient: String, memo: ConcurrentMap<String, MemoStats>, broadcast: suspend () -> String): String {
        val reserve = { memo[recipient] = MemoStats(AddressReading(used = true, confirmedSats = 0L, unconfirmedSats = 0L), System.currentTimeMillis()) }
        val txid = try {
            broadcast()
        } catch (e: Exception) {
            if (BtcSend.mayHaveBroadcast(e)) reserve()
            throw e
        }
        reserve()
        return txid
    }

    /** A cancel the server refused while an attempt of the send reads as confirmed: the cancel cannot take that attempt's place, so it is not sent again. */
    internal class SendConfirmed(refusal: Throwable) : Exception(CONFIRMED, refusal)

    /**
     * One broadcast of the cancel through [send]. When the server refuses it, [confirmed] reads whether an attempt of the send has confirmed since the
     * cancel was built, as it can while the cancel is signed; then the refusal is [SendConfirmed], which [failure] makes final. An answer that may still
     * have broadcast it ([BtcSend.mayHaveBroadcast]) is no refusal, and a read of [confirmed] that fails leaves the refusal as it is.
     */
    internal suspend fun broadcast(confirmed: suspend () -> Boolean, send: suspend () -> String): String =
        try {
            send()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!BtcSend.mayHaveBroadcast(e) && readsConfirmed(confirmed)) throw SendConfirmed(e)
            throw e
        }

    private suspend fun readsConfirmed(confirmed: suspend () -> Boolean): Boolean =
        try {
            confirmed()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }

    /** The words of a failed cancel broadcast: as a send's ([btcFailure]), except that a refusal after an attempt confirmed ([SendConfirmed]) is final. */
    internal fun failure(error: Throwable, unknown: Boolean): SubmitFailure =
        if (error is SendConfirmed) SubmitFailure(CONFIRMED, retryable = false) else btcFailure(error, unknown)

    /**
     * The words of [cancel], the cancel of the send whose broadcasts are [attempts]: the attempt it takes the place of ([sendOf]), its amount, recipient
     * and fee, the cancel's amount, coins and fee against the send's, and the Coins row of its held coins. [own] names the sending account, [recipientNotes] what the device and the Address Book say of the recipient ([app.lumio.notesName], [app.lumio.nameDropped]), null when nothing names it, and
     * [network] the network. Throws IllegalArgumentException when the send's attempt does not hold what the review shows.
     */
    internal fun copyOf(
        cancel: BtcSendPlan,
        attempts: List<SendAttempt>,
        own: SendAccountName,
        recipientNotes: AddressNotes?,
        network: String,
        signedAtMs: Long? = null,
        blocksRate: Double? = null,
    ): BtcCancelCopy {
        val send = requireNotNull(sendOf(cancel, attempts)) { "The send does not hold its attempt." }
        val amount = requireNotNull(send.amount) { "The send does not hold its amount." }
        val sendVsize = requireNotNull((send.feeDetail as? AttemptFeeDetail.Bitcoin)?.vsize) { "The send does not hold its size." }
        val sendFee = send.plannedFee.longValueExact()
        return BtcCancelCopy(
            amount = btcText(amount.longValueExact()),
            attempt = send.index + 1,
            sendFeeText = btcText(sendFee),
            sendRate = rateText(sendFee, sendVsize),
            recipient = requireNotNull(send.recipient) { "The send does not hold its recipient." },
            recipientName = recipientNotes?.let(::notesName)?.takeIf { it.isNotEmpty() },
            ownName = own.label,
            backTo = cancel.recipient,
            coins = cancel.coins.size,
            cancelAmount = btcText(cancel.amountSats),
            cancelFee = btcText(cancel.feeSats),
            cancelRate = rateText(cancel.feeSats, cancel.vsize),
            above = attempts.all { cancel.feeSats.toBigInteger() > it.plannedFee },
            lenslyAmount = lenslyBtcText(cancel.amountSats),
            lenslyFee = lenslyBtcText(cancel.feeSats),
            network = network,
            coinsRow = coinsRowText(cancel.heldSpent),
            signedAt = signedAtMs?.let { clockOf(it) },
            blocksRate = blocksRate?.takeIf { signedAtMs != null && isLow(cancel, it) }?.let { "${it.roundToLong()}" },
            othersStopped = othersStopped(attempts),
            pending = attempts.size,
            nameDropped = nameDropped(recipientNotes),
        )
    }

    /**
     * The cancel that Lensly signs together with [send] (#2806), or null when Lumio asks for none: [signsCancel] is false (the paired Lensly did not
     * announce in its pairing that it signs one, and Lensly 1.3.0 refuses a request that carries one), [send] replaces a pending send (its cancel would
     * never be used: Cancel uses the stored cancel only for a send with one attempt), or no cancel can be built. It is the cancel flow A builds
     * ([plan]), taken at send time: every coin of [send], in its order, to one output, the account's change address [changeIndex], for the coins'
     * total less the fee; its fee is the Fast stop of [shownRate], the rate the send's review shows (#3810), raised to the replacement minimum over the send
     * itself ([ReplacementFee.bitcoinCancelRate]). When that fee would leave less than the dust limit, the cancel pays what leaves the dust limit. A cancel whose
     * replacement minimum is above the fee field's range, or cannot be paid above the dust limit, is not built, and the send goes out without one.
     */
    fun presigned(send: BtcSendPlan, changeIndex: Int, shownRate: Double, signsCancel: Boolean): BtcSendPlan? {
        if (!signsCancel || send.replacing != null) return null
        // The send as its attempt is stored once it is broadcast (recordBtcBroadcast): the minimum is the one Cancel checks the stored cancel against.
        val attempts = listOf(
            SendAttempt(
                index = 0, kind = AttemptKind.SEND, txid = send.tx.txid.toString(), plannedFee = BigInteger.valueOf(send.feeSats), sentAtMs = 0L,
                status = AttemptStatus.PENDING, chain = "", slot = AttemptSlot.Bitcoin(send.coins.map(::outpointOf)),
                feeDetail = AttemptFeeDetail.Bitcoin(send.vsize),
            ),
        )
        val account = send.account
        val address = account.changeAddress(changeIndex)
        val script = scriptOf(send.network, address)
        val total = send.inputSats
        val vsize = BtcFeeRate.estimatedVsize(BtcUnsignedPsbt.transaction(send.coins, listOf(TxOut(Satoshi(total), script))), account.scriptType)
        val rate = ReplacementFee.bitcoinCancelRate(stopRate(shownRate, FeeStop.Fast), attempts, vsize) ?: return null
        val least = ReplacementFee.bitcoinMinimumFee(attempts, vsize)
        val wanted = maxOf(feeFor(vsize, rate), least)
        // Coins that cannot pay that fee pay what leaves the dust limit, while it still replaces the send: a fee edit never takes the cancel away (#3810).
        val fee = minOf(wanted, total - DUST_SATS)
        if (fee < least) return null
        val amount = total - fee
        val psbt = BtcUnsignedPsbt.build(account, send.coins, listOf(TxOut(Satoshi(amount), script)))
        return BtcSendPlan(
            network = send.network,
            account = account,
            recipient = address,
            amountSats = amount,
            feeRateSatPerVb = if (fee < wanted) fee.toDouble() / vsize else rate,
            coins = send.coins,
            changeIndex = null,
            changeSats = 0L,
            feeSats = fee,
            vsize = BtcFeeRate.estimatedVsize(psbt.global.tx, account.scriptType),
            psbt = psbt,
            sendId = send.sendId,
            heldSpent = send.heldSpent,
        )
    }

    /**
     * The sign request of [send]: its PSBT, carrying [cancel]'s unsigned transaction alone under Lensly's cancel key ([BtcCancelShape.KEY]) when there is
     * one (#2806). With none it is the send's PSBT, byte for byte the request Lensly 1.3.0 reads.
     */
    fun requestOf(send: BtcSendPlan, cancel: BtcSendPlan?): Psbt {
        cancel ?: return send.psbt
        val global = send.psbt.global
        return send.psbt.copy(global = global.copy(unknown = global.unknown + DataEntry(BtcCancelShape.KEY, ByteVector(Transaction.write(cancel.tx)))))
    }

    /**
     * The signed cancel that Lensly's answer [ur] carries for [cancel] (#2806), read at [nowMs], or null when there is no cancel to read: [cancel] is
     * null, the answer carries none, or what it carries is not [cancel] signed. It must be [cancel]'s transaction (version, lock time, inputs with their
     * sequences, and outputs) with every input passing the script interpreter against the coins it spends. A null keeps no cancel; the send itself still
     * goes out, as [BtcSend.signed] accepted it.
     */
    fun signedCancel(cancel: BtcSendPlan?, ur: UR, nowMs: Long): BtcSignedCancel? {
        cancel ?: return null
        val answer = runCatching { BtcPsbt.fromUr(ur) }.getOrNull() ?: return null
        val bytes = answer.global.unknown.singleOrNull { it.key == BtcCancelShape.KEY }?.value?.toByteArray() ?: return null
        val tx = runCatching { Transaction.read(bytes) }.getOrNull() ?: return null
        val unsigned = cancel.tx
        val same = tx.version == unsigned.version && tx.lockTime == unsigned.lockTime && tx.txOut == unsigned.txOut &&
            tx.txIn.map { it.outPoint to it.sequence } == unsigned.txIn.map { it.outPoint to it.sequence }
        val prevouts = BtcPsbt.spentOutputs(cancel.psbt).filterNotNull()
        if (!same || prevouts.size != tx.txIn.size || !BtcPsbt.verifies(tx, prevouts)) return null
        return BtcSignedCancel(cancel, tx, nowMs)
    }

    /** [signed] as the send's attempt stores it (#2806): the signed transaction and its size. Its fee is read from its coins when it is used ([stored]). */
    fun presignedCancelOf(signed: BtcSignedCancel): PresignedCancel = PresignedCancel(
        raw = Transaction.write(signed.tx).toHex(),
        maxFeePerGas = null,
        feeDetail = AttemptFeeDetail.Bitcoin(signed.plan.vsize),
        signedAtMs = signed.signedAtMs,
    )

    /**
     * The cancel Lensly signed with the send whose broadcasts are [attempts] (#2806), from [account] with the coins of [spendable], ready to send as it
     * is, or null when Lumio does not use it and Cancel runs flow A instead (Decision 2026-12-07): the send has more than its first attempt, its attempt
     * holds no cancel, its coins are neither pending nor unspent now ([coinsOf]), or the stored bytes are not a cancel of the send: every coin of the attempt in its order, one
     * output to a change address of [account], every input passing the script interpreter, and a fee at or above the replacement minimum over the send.
     */
    fun stored(account: BtcWatchOnlyAccount, spendable: BtcSpendable, attempts: List<SendAttempt>): BtcSignedCancel? {
        val send = attempts.singleOrNull()?.takeIf { it.kind == AttemptKind.SEND } ?: return null
        val kept = send.presignedCancel ?: return null
        val detail = kept.feeDetail as? AttemptFeeDetail.Bitcoin ?: return null
        val sendId = send.sendId ?: return null
        val coins = coinsOf(spendable, attempts)?.takeIf { it.attempt == send }?.coins ?: return null
        val tx = runCatching { Transaction.read(kept.raw) }.getOrNull() ?: return null
        val output = tx.txOut.singleOrNull() ?: return null
        val network = account.network
        val recipient = (0..spendable.nextChangeIndex).asSequence().map(account::changeAddress)
            .firstOrNull { scriptOf(network, it).contentEquals(output.publicKeyScript.toByteArray()) } ?: return null
        if (tx.txIn.map { "${it.outPoint.txid}:${it.outPoint.index}" } != coins.map(::outpointOf)) return null
        if (!BtcPsbt.verifies(tx, coins.map { it.previous.txOut[it.vout] })) return null
        val total = sumSats(coins.map { it.valueSats }) ?: return null
        val fee = total - output.amount.sat
        // The larger of the size it was planned at and its signed size, so the minimum is never taken for less than the network counts.
        val vsize = maxOf(detail.vsize, (tx.weight().toLong() + 3) / 4)
        val least = runCatching { ReplacementFee.bitcoinMinimumFee(attempts, vsize) }.getOrNull() ?: return null
        if (fee < least) return null
        val unsigned = tx.copy(txIn = tx.txIn.map { it.copy(signatureScript = ByteVector.empty, witness = ScriptWitness.empty) })
        val plan = BtcSendPlan(
            network = network,
            account = account,
            recipient = recipient,
            amountSats = output.amount.sat,
            feeRateSatPerVb = fee.toDouble() / vsize,
            coins = coins,
            changeIndex = null,
            changeSats = 0L,
            feeSats = fee,
            vsize = vsize,
            psbt = Psbt(unsigned),
            sendId = sendId,
            heldSpent = HeldCoins.of(coins, spendable::stateOf),
            replacing = send,
        )
        return BtcSignedCancel(plan, tx, kept.signedAtMs)
    }

    /**
     * Whether the fee of [stored] is low now (#2806, Decision 2026-12-07): [normalRate], the suggested rate at the fee sheet's Normal stop, is above its
     * rate, so it can wait too. The cancel review then offers a new cancel signed on Lensly first. Both rates are compared as the low-fee sentence prints
     * them, the Normal stop rounded to a whole sat/vB and the cancel's rate rounded up to tenths ([rateText]), so the sentence's "above" is true whenever
     * it shows (Decision 2026-12-10).
     */
    fun isLow(stored: BtcSendPlan, normalRate: Double): Boolean = normalRate.roundToLong() * 10 > effectiveRateTenths(stored.feeSats, stored.vsize)

    /**
     * True when [error] holds the node's own refusal of the broadcast bytes ([ProviderError.BroadcastRefused]). Only that refusal is final for the cancel
     * Lensly signed with the send: the node refuses the same bytes again, so Lumio drops them and Try Again opens a new cancel signed on Lensly (#2806).
     */
    internal fun nodeRefused(error: Throwable): Boolean = generateSequence(error) { it.cause }.any { it is ProviderError.BroadcastRefused }

    /**
     * The words of a failed send of the cancel Lensly signed with the send: those of [failure], except that the node's own refusal ([nodeRefused]), with
     * no unknown outcome before it, keeps no Try Again on the bytes it refused.
     */
    internal fun storedFailure(error: Throwable, unknown: Boolean): SubmitFailure {
        val words = failure(error, unknown)
        return if (refusedByNode(error, unknown)) SubmitFailure(words.message, retryable = false) else words
    }

    /**
     * True when [error], a failed cancel broadcast, is the node's own refusal of the bytes ([nodeRefused]) with no [unknown] outcome before it, and no
     * attempt of the send confirmed meanwhile ([SendConfirmed]).
     */
    internal fun refusedByNode(error: Throwable, unknown: Boolean): Boolean = failure(error, unknown).retryable && !unknown && nodeRefused(error)

    /** The fee rate of [feeSats] over [vsize] vbytes, rounded up to tenths of a sat/vB and written without ".0", as "3" or "12.1". */
    internal fun rateText(feeSats: Long, vsize: Long): String {
        val tenths = effectiveRateTenths(feeSats, vsize)
        return "${tenths / 10}" + if (tenths % 10 == 0L) "" else ".${tenths % 10}"
    }
}

/**
 * A cancel Lensly signed together with a send (#2806): [plan] is the cancel as Lumio built it ([BtcCancel.presigned]) or read it back from the send's
 * attempt ([BtcCancel.stored]), [tx] its transaction with every input signed, and [signedAtMs] the time Lumio read Lensly's reply.
 */
class BtcSignedCancel internal constructor(val plan: BtcSendPlan, val tx: Transaction, val signedAtMs: Long)
