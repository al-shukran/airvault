package app.lumio.send.algorand

import app.lumio.data.net.NetworkId
import app.lumio.data.provider.ProviderError
import app.lumio.data.sched.Scheduler
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.SendAttempt
import app.lumio.groupedAmount
import app.lumio.send.Landing
import app.lumio.send.SendAccountName
import app.lumio.send.SubmitFailure
import app.lumio.send.algorand.AlgorandSlot.AttemptLanding
import app.lumio.send.cancel.ReplacementFee
import app.lumio.ui.send.AlgorandCancelCopy
import java.util.Base64
import kotlin.coroutines.cancellation.CancellationException

/**
 * The cancel of a pending Algorand send (#2797): a payment of 0 ALGO from the sending account to itself in the send's lease and rounds
 * ([AlgorandSlot.cancelOf]), at [ReplacementFee.algorandCancelFee], raised to the network's fee per byte of the cancel ([AlgorandSlot.cancelFeeOf], #3154). Only one of the send and its cancel can confirm. The cancel is planned under the
 * send's ID, so its broadcast is stored as the next attempt of the send, of kind CANCEL.
 */
object AlgorandCancel {
    /** The refusal of a cancel when an attempt of the send has confirmed: the send, or an earlier cancel. */
    internal const val CONFIRMED = "One attempt of this send has confirmed, so nothing can take its place."

    /**
     * What a cancel's failure page says when the network can no longer accept the signed cancel. The same sentence is true whether or not an earlier try
     * reached the network, so an unknown broadcast is never followed by words saying the network did not receive it (#3135, #3141).
     */
    internal const val NO_LONGER_SENDABLE = app.lumio.send.NO_LONGER_SENDABLE

    /**
     * The page's line for a cancel past its last valid round, which is the send's: true whether the send, the cancel or neither confirmed, and whether or
     * not an earlier try reached the network (Decision 2026-12-10, #3157).
     */
    internal const val ROUND_PASSED = "Your send's last valid round has passed, so neither your send nor this cancel can confirm from now on."

    /** What the owner can do after a cancel past its last valid round: the send may or may not have confirmed (Decision 2026-12-10, #3157). */
    internal const val CHECK_ACTIVITY = "Check the account's activity to see whether your send confirmed before you send again."

    /**
     * The cancel of the send whose broadcasts are [attempts], from [account], with the network at [funds]. [reads] says where one transaction ID
     * stands. Throws IllegalArgumentException with the words why when an attempt has confirmed, which is checked first, or when [AlgorandSlot.cancelOf]
     * refuses it. The landing is read with no claim that every broadcast was stored, so it never marks the send as expired (#3135).
     */
    suspend fun build(attempts: List<SendAttempt>, account: AlgorandSlot.Account, funds: AlgorandFunds, reads: suspend (String) -> Landing): AlgorandPaymentPlan {
        // The landing is read first: a send that confirmed has often left too little ALGO, or its window has passed, and the owner is told it confirmed.
        val landing = AlgorandSlot.landingOf(attempts, funds.params.lastRound, everyBroadcastStored = false, reads)
        require(AttemptLanding.CONFIRMED !in landing.values) { CONFIRMED }
        val start = ReplacementFee.algorandCancelFee(funds.params.minFee, attempts)
        return AlgorandSlot.cancelOf(attempts, account, funds, AlgorandSlot.cancelFeeOf(attempts, account, funds, start))
    }

    /**
     * Reads the account's funds and where each attempt stands through [scheduler], and builds the cancel ([build]). A transaction the pool no longer
     * holds and the indexer does not know is read as pending: nothing shows it confirmed. It reads the network, so the caller runs it off the main thread.
     */
    suspend fun prepare(scheduler: Scheduler, account: AlgorandSlot.Account, attempts: List<SendAttempt>): AlgorandPaymentPlan {
        val funds = AlgorandSend.funds(scheduler, account.network, account.address)
        return build(attempts, account, funds, landingReads(scheduler, account.network, attempts))
    }

    /**
     * Where one of [attempts] stands on [network], read through [scheduler]. A transaction the pool no longer holds and the indexer does not know is read
     * as pending: nothing shows it confirmed. It reads the network, so the caller runs it off the main thread.
     */
    internal fun landingReads(scheduler: Scheduler, network: NetworkId, attempts: List<SendAttempt>): suspend (String) -> Landing = { txid ->
        val lastValid = (attempts.first { it.txid == txid }.slot as AttemptSlot.Algorand).lastValid.toULong()
        try {
            AlgorandSend.landing(scheduler, network, txid, lastValid)
        } catch (e: ProviderError.NotFound) {
            Landing.PENDING
        }
    }

    /** True when one of [attempts] reads as confirmed through [reads]: the send, or an earlier cancel, holds the lease, so no cancel can take its place. */
    internal suspend fun anyConfirmed(attempts: List<SendAttempt>, reads: suspend (String) -> Landing): Boolean = attempts.any { reads(it.txid) == Landing.LANDED }

    /** A cancel the node refused while an attempt of the send reads as confirmed: the cancel cannot take that attempt's place, so it is not sent again (#3193). */
    internal class SendConfirmed(refusal: Throwable) : Exception(CONFIRMED, refusal)

    /**
     * One broadcast of the cancel through [send]. When the node refuses it, [confirmed] reads whether an attempt of the send has confirmed since the cancel
     * was built, as it can while the cancel is signed; then the refusal is [SendConfirmed], which [failure] makes final (#3193). An answer that cannot be
     * read is no refusal, and a read of [confirmed] that fails leaves the refusal as it is.
     */
    internal suspend fun broadcast(confirmed: suspend () -> Boolean, send: suspend () -> String): String =
        try {
            send()
        } catch (e: ProviderError.Fatal) {
            if (e !is ProviderError.Unreadable && readsConfirmed(confirmed)) throw SendConfirmed(e)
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

    /**
     * The words of a failed cancel broadcast: as a send's ([algorandFailure], with [unknown] true after an unknown outcome), except that a cancel past its
     * last valid round always says [NO_LONGER_SENDABLE], and a refusal after an attempt confirmed ([SendConfirmed]) says [CONFIRMED]. Both are final.
     */
    internal fun failure(error: Throwable, unknown: Boolean): SubmitFailure = when (error) {
        is AlgorandSendExpired -> SubmitFailure(NO_LONGER_SENDABLE, retryable = false)
        is SendConfirmed -> SubmitFailure(CONFIRMED, retryable = false)
        else -> algorandFailure(error, unknown)
    }

    /**
     * What the cancel's page shows for [error], a cancel that could not be prepared: the owner's words of a refusal the cancel's own checks give
     * ([CONFIRMED], [AsaSend.NOT_ENOUGH_ALGO], [AlgorandSlot.SEND_EXPIRED_WORDS]), else [fallback]. No other message reaches the owner, such as that of a
     * stored attempt that lacks a part the cancel needs.
     */
    internal fun notice(error: Throwable, fallback: String): String =
        error.message?.takeIf { error is IllegalArgumentException && it in OWNER_WORDS } ?: fallback

    private val OWNER_WORDS = setOf(CONFIRMED, AsaSend.NOT_ENOUGH_ALGO, AlgorandSlot.SEND_EXPIRED_WORDS)

    /**
     * The words of [cancel], the cancel of the send whose broadcasts are [attempts]: the send's first attempt, its amount, recipient and fee, and the
     * cancel's fee against the highest fee of the attempts. [own] names the sending account ([app.lumio.send.sendAccountNameOf]), [recipientName] the recipient, null when nothing names it,
     * and [network] the network. Throws IllegalArgumentException when the send's attempt does not hold what the review shows.
     */
    internal fun copyOf(cancel: AlgorandPaymentPlan, attempts: List<SendAttempt>, own: SendAccountName, recipientName: String?, network: String): AlgorandCancelCopy {
        val send = requireNotNull(attempts.firstOrNull { it.kind == AttemptKind.SEND }) { "The send does not hold its first attempt." }
        val asset = requireNotNull(send.asset) { "The send does not hold its asset." }
        val amount = requireNotNull(send.amount) { "The send does not hold its amount." }
        val lease = requireNotNull(cancel.txn.lease) { "The cancel holds no lease." }
        return AlgorandCancelCopy(
            amount = "${groupedAmount(amount, asset.decimals)} ${asset.symbol}",
            token = asset.contract?.let { asset.symbol },
            attempt = send.index + 1,
            sendFeeText = algoOf(send.plannedFee),
            recipient = requireNotNull(send.recipient) { "The send does not hold its recipient." },
            recipientName = recipientName,
            ownName = own.label,
            leaseStart = leaseStartOf(lease),
            lastValid = cancel.lastValid.toLong(),
            cancelFee = algoOf(cancel.fee),
            above = attempts.all { cancel.fee > it.plannedFee },
            network = network,
        )
    }

    private fun algoOf(micro: java.math.BigInteger): String = "${AlgorandSend.algoText(micro)} ALGO"

    /** The first eight characters of [lease] in base64, in two groups of four, as the cancel review shows it. */
    internal fun leaseStartOf(lease: ByteArray): String = Base64.getEncoder().encodeToString(lease).take(LEASE_SHOWN).chunked(LEASE_GROUP).joinToString(" ")

    private const val LEASE_SHOWN = 8
    private const val LEASE_GROUP = 4
}
