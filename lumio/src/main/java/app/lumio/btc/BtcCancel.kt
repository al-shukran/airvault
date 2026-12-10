package app.lumio.btc

import app.lensly.core.btc.BtcCoin
import app.lensly.core.btc.BtcFeeRate
import app.lensly.core.btc.BtcUnsignedPsbt
import app.lensly.core.btc.BtcWatchOnlyAccount
import app.lumio.btcFailure
import app.lumio.coinsRowText
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.SendAttempt
import app.lumio.send.SendAccountName
import app.lumio.send.SubmitFailure
import app.lumio.send.algorand.AlgorandCancel
import app.lumio.send.cancel.ReplacementFee
import app.lumio.ui.send.BtcCancelCopy
import app.airvault.core.islands.PairedSignature
import fr.acinq.bitcoin.Satoshi
import fr.acinq.bitcoin.TxOut
import java.util.concurrent.ConcurrentMap
import kotlin.coroutines.cancellation.CancellationException
import app.airvault.chains.bitcoin.signer.btcText as lenslyBtcText

/**
 * The cancel of a pending Bitcoin send (#2805 T4): a transaction that spends every coin of the send's attempt that is pending now, in its order, to one
 * output, the account's next unused change address, for the coins' total less the fee. Its fee is at least the replacement minimum over the attempts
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

    /** The coins of [attempt], which must pass [BtcSend.canReplace], in the attempt's order. */
    private fun coinsOf(spendable: BtcSpendable, attempt: SendAttempt): List<BtcCoin> {
        val byOutpoint = spendable.pendingCoins.getValue(attempt.txid).associateBy(::outpointOf)
        return (attempt.slot as AttemptSlot.Bitcoin).inputs.map(byOutpoint::getValue)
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
     * words when no attempt's coins are pending ([pendingAttempt]), when the attempts are not of one send, or when the coins less the fee are below the
     * dust limit, the refusal a send's plan gives.
     */
    fun plan(account: BtcWatchOnlyAccount, spendable: BtcSpendable, attempts: List<SendAttempt>, feeRateSatPerVb: Double): BtcSendPlan {
        val attempt = requireNotNull(pendingAttempt(spendable, attempts)) { "No attempt of this send is pending." }
        val sendId = requireNotNull(attempt.sendId) { "The send does not hold its ID." }
        require(attempts.all { it.sendId == sendId }) { "These attempts are not this send's." }
        val coins = coinsOf(spendable, attempt)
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
     * The words of a cancel whose send has no attempt pending ([pendingAttempt] null): [CONFIRMED] when [confirmed] reads that an attempt of the send
     * confirmed, else [notPending], since the send may only have left the pool. A read of [confirmed] that fails says [notPending].
     */
    internal suspend fun notPendingWords(confirmed: suspend () -> Boolean, notPending: String): String =
        if (readsConfirmed(confirmed)) CONFIRMED else notPending

    /**
     * The attempt the review of [cancel] shows as the send: the attempt whose coins it spends ([BtcSendPlan.replacing]), unless that is a cancel sent
     * before; then the last of [attempts] that is not a cancel. Null when there is none.
     */
    internal fun sendOf(cancel: BtcSendPlan, attempts: List<SendAttempt>): SendAttempt? =
        cancel.replacing?.takeIf { it.kind != AttemptKind.CANCEL } ?: attempts.filter { it.kind != AttemptKind.CANCEL }.maxByOrNull { it.sentAtMs }

    /**
     * Broadcasts [signed], a signed cancel, through [broadcast], and marks its output address used in [memo] when the network took it or may have, so
     * the next send within the TTL pays its change to another address. A refusal by the server marks nothing.
     */
    suspend fun send(signed: PairedSignature<BtcSignedSend>, memo: ConcurrentMap<String, MemoStats>, broadcast: suspend () -> String): String {
        val reserve = { memo[signed.value.plan.recipient] = MemoStats(AddressReading(used = true, confirmedSats = 0L, unconfirmedSats = 0L), System.currentTimeMillis()) }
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
     * and fee, the cancel's amount, coins and fee against the send's, and the Coins row of its held coins. [own] names the sending account, [recipientName] the recipient, null when nothing names it, and
     * [network] the network. Throws IllegalArgumentException when the send's attempt does not hold what the review shows.
     */
    internal fun copyOf(cancel: BtcSendPlan, attempts: List<SendAttempt>, own: SendAccountName, recipientName: String?, network: String): BtcCancelCopy {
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
            recipientName = recipientName,
            ownName = own.label,
            lenslyName = own.lenslyName,
            coins = cancel.coins.size,
            cancelAmount = btcText(cancel.amountSats),
            cancelFee = btcText(cancel.feeSats),
            cancelRate = rateText(cancel.feeSats, cancel.vsize),
            above = attempts.all { cancel.feeSats.toBigInteger() > it.plannedFee },
            lenslyAmount = lenslyBtcText(cancel.amountSats),
            lenslyFee = lenslyBtcText(cancel.feeSats),
            network = network,
            coinsRow = coinsRowText(cancel.heldSpent),
        )
    }

    /** The fee rate of [feeSats] over [vsize] vbytes, rounded up to tenths of a sat/vB and written without ".0", as "3" or "12.1". */
    private fun rateText(feeSats: Long, vsize: Long): String {
        val tenths = effectiveRateTenths(feeSats, vsize)
        return "${tenths / 10}" + if (tenths % 10 == 0L) "" else ".${tenths % 10}"
    }
}
