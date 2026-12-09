package app.lumio.send.algorand

import app.lensly.app.autoAccountName
import app.lumio.data.provider.ProviderError
import app.lumio.data.sched.Scheduler
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.SendAttempt
import app.lumio.groupedAmount
import app.lumio.pair.PairedWallet
import app.lumio.send.Landing
import app.lumio.send.SubmitFailure
import app.lumio.send.algorand.AlgorandSlot.AttemptLanding
import app.lumio.send.cancel.ReplacementFee
import app.lumio.ui.send.AlgorandCancelCopy
import java.util.Base64

/**
 * The cancel of a pending Algorand send (#2797): a payment of 0 ALGO from the sending account to itself in the send's lease and rounds
 * ([AlgorandSlot.cancelOf]), at [ReplacementFee.algorandCancelFee]. Only one of the send and its cancel can confirm. The cancel is planned under the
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
     * The cancel of the send whose broadcasts are [attempts], from [account], with the network at [funds]. [reads] says where one transaction ID
     * stands. Throws IllegalArgumentException with the words why when an attempt has confirmed, which is checked first, or when [AlgorandSlot.cancelOf]
     * refuses it. The landing is read with no claim that every broadcast was stored, so it never marks the send as expired (#3135).
     */
    suspend fun build(attempts: List<SendAttempt>, account: AlgorandSlot.Account, funds: AlgorandFunds, reads: suspend (String) -> Landing): AlgorandPaymentPlan {
        // The landing is read first: a send that confirmed has often left too little ALGO, or its window has passed, and the owner is told it confirmed.
        val landing = AlgorandSlot.landingOf(attempts, funds.params.lastRound, everyBroadcastStored = false, reads)
        require(AttemptLanding.CONFIRMED !in landing.values) { CONFIRMED }
        return AlgorandSlot.cancelOf(attempts, account, funds, ReplacementFee.algorandCancelFee(funds.params.minFee, attempts))
    }

    /**
     * Reads the account's funds and where each attempt stands through [scheduler], and builds the cancel ([build]). A transaction the pool no longer
     * holds and the indexer does not know is read as pending: nothing shows it confirmed. It reads the network, so the caller runs it off the main thread.
     */
    suspend fun prepare(scheduler: Scheduler, account: AlgorandSlot.Account, attempts: List<SendAttempt>): AlgorandPaymentPlan {
        val funds = AlgorandSend.funds(scheduler, account.network, account.address)
        return build(attempts, account, funds) { txid ->
            val lastValid = (attempts.first { it.txid == txid }.slot as AttemptSlot.Algorand).lastValid.toULong()
            try {
                AlgorandSend.landing(scheduler, account.network, txid, lastValid)
            } catch (e: ProviderError.NotFound) {
                Landing.PENDING
            }
        }
    }

    /**
     * The words of a failed cancel broadcast: as a send's ([algorandFailure], with [unknown] true after an unknown outcome), except that a cancel past its
     * last valid round always says [NO_LONGER_SENDABLE].
     */
    internal fun failure(error: Throwable, unknown: Boolean): SubmitFailure =
        if (error is AlgorandSendExpired) SubmitFailure(NO_LONGER_SENDABLE, retryable = false) else algorandFailure(error, unknown)

    /**
     * The words of [cancel], the cancel of the send whose broadcasts are [attempts]: the send's first attempt, its amount, recipient and fee, and the
     * cancel's fee against the highest fee of the attempts. [ownName] names the sending account, [recipientName] the recipient, null when nothing names it,
     * and [network] the network. Throws IllegalArgumentException when the send's attempt does not hold what the review shows.
     */
    internal fun copyOf(cancel: AlgorandPaymentPlan, attempts: List<SendAttempt>, ownName: String, recipientName: String?, network: String): AlgorandCancelCopy {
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
            ownName = ownName,
            leaseStart = leaseStartOf(lease),
            lastValid = cancel.lastValid.toLong(),
            cancelFee = algoOf(cancel.fee),
            above = attempts.all { cancel.fee > it.plannedFee },
            network = network,
        )
    }

    /**
     * The name of Algorand account [index] of [wallet] on the cancel's pages: the name the pairing gives it, as Lumio's account list shows it, else its
     * Auto-Name, which Lensly's review shows for an account with no name. The code page says "Lensly shows: send 0 ALGO to" this name, so it is never
     * "Account N", which Lensly does not show.
     */
    internal fun ownNameOf(wallet: PairedWallet, index: Int): String = wallet.algorandNameAt(index) ?: autoAccountName(wallet.autoNameBase, index)

    private fun algoOf(micro: java.math.BigInteger): String = "${AlgorandSend.algoText(micro)} ALGO"

    /** The first eight characters of [lease] in base64, in two groups of four, as the cancel review shows it. */
    internal fun leaseStartOf(lease: ByteArray): String = Base64.getEncoder().encodeToString(lease).take(LEASE_SHOWN).chunked(LEASE_GROUP).joinToString(" ")

    private const val LEASE_SHOWN = 8
    private const val LEASE_GROUP = 4
}
