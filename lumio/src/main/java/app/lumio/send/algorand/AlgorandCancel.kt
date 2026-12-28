package app.lumio.send.algorand

import app.airvault.chains.algorand.signer.AlgoTxnDecoder
import app.lensly.app.AddressNotes
import app.lensly.core.algorand.AlgoSignedTxn
import app.lensly.core.ur.AlgoSignature
import app.lensly.core.wallet.toHex
import app.lumio.data.net.NetworkId
import app.lumio.data.provider.NotSent
import app.lumio.data.provider.ProviderError
import app.lumio.data.sched.Scheduler
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.PresignedCancel
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxStore
import app.lumio.groupedAmount
import app.lumio.nameDropped
import app.lumio.notesName
import app.lumio.send.Landing
import app.lumio.send.SendAccountName
import app.lumio.send.SubmitFailure
import app.lumio.send.algorand.AlgorandSlot.AttemptLanding
import app.lumio.send.cancel.ReplacementFee
import app.lumio.send.cancel.othersStopped
import app.lumio.send.causes
import app.lumio.send.solana.SolanaCancel
import app.lumio.ui.send.AlgorandCancelCopy
import app.lumio.ui.send.clockOf
import com.sparrowwallet.hummingbird.UR
import java.math.BigInteger
import java.util.Base64
import kotlin.coroutines.cancellation.CancellationException
import org.web3j.utils.Numeric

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
     * How to start over after the node refused the cancel Lensly signed with the send when no cancel with other bytes can be planned now ([retryAfter]):
     * Lumio never asks Lensly to sign the refused bytes as new. The words the Solana cancel uses for the same case (Decision 2026-12-10).
     */
    internal const val OPEN_CANCEL_AGAIN = SolanaCancel.OPEN_CANCEL_AGAIN

    /**
     * The cancel of the send whose broadcasts are [attempts], from [account], with the network at [funds]. [reads] says where one transaction ID
     * stands. Throws IllegalArgumentException with the words why when an attempt has confirmed, which is checked first, or when [AlgorandSlot.cancelOf]
     * refuses it. The landing is read with no claim that every broadcast was stored, so it never marks the send as expired (#3135).
     */
    suspend fun build(attempts: List<SendAttempt>, account: AlgorandSlot.Account, funds: AlgorandFunds, reads: suspend (String) -> Landing): AlgorandPaymentPlan {
        // The landing is read first: a send that confirmed has often left too little ALGO, or its window has passed, and the owner is told it confirmed.
        val landing = AlgorandSlot.landingOf(attempts, funds.params.lastRound, everyBroadcastStored = false, reads)
        require(AttemptLanding.CONFIRMED !in landing.values) { CONFIRMED }
        return planOf(attempts, account, funds)
    }

    /**
     * The cancel of the send whose broadcasts are [attempts], from [account], with the network at [funds]: at [ReplacementFee.algorandCancelFee], or at
     * [least] in microAlgos when that is higher, raised to the network's fee per byte of the cancel ([AlgorandSlot.cancelFeeOf]). Throws
     * IllegalArgumentException as [AlgorandSlot.cancelOf] does.
     */
    internal fun planOf(
        attempts: List<SendAttempt>,
        account: AlgorandSlot.Account,
        funds: AlgorandFunds,
        least: BigInteger = BigInteger.ZERO,
    ): AlgorandPaymentPlan {
        val start = ReplacementFee.algorandCancelFee(funds.params.minFee, attempts).max(least)
        return AlgorandSlot.cancelOf(attempts, account, funds, AlgorandSlot.cancelFeeOf(attempts, account, funds, start))
    }

    /**
     * The cancel that Lensly signs together with [send] (#2806), or null when Lumio asks for none: [signsCancel] is false (the paired Lensly did not
     * announce in its pairing that it signs one, and Lensly 1.3.0 refuses a request that carries one), [send] is an opt-in, which has no Cancel This Send
     * ([algorandCancelRouteOf]), or no cancel of it can be planned at [funds], the read its plan used, such as a balance that cannot pay the cancel's fee
     * and keep the minimum; the send itself then goes out without one. It is the cancel flow A builds ([build]) of the send's one attempt, taken at send
     * time: 0 ALGO from the account to itself in the send's lease and rounds, under the send's ID.
     */
    fun presigned(send: AlgorandSendPlan, funds: AlgorandFunds, signsCancel: Boolean): AlgorandPaymentPlan? {
        if (!signsCancel || (send is AsaSendPlan && send.isOptIn)) return null
        val account = AlgorandSlot.Account(send.network, send.fromAddress, send.signer, send.fingerprint, send.accountIndex)
        return runCatching { planOf(listOf(attemptOf(send)), account, funds) }.getOrNull()
    }

    /** [send] as its first attempt is stored once the network takes it ([recordAlgorandBroadcast]): what a cancel of it reads. */
    private fun attemptOf(send: AlgorandSendPlan) = SendAttempt(
        index = 0,
        kind = AttemptKind.SEND,
        txid = AlgoSignedTxn.txid(send.txnBytes),
        plannedFee = send.fee,
        sentAtMs = 0L,
        status = AttemptStatus.PENDING,
        chain = TxStore.networkKey(send.network),
        slot = AlgorandSend.attemptSlot(send),
        sendId = send.sendId,
        account = send.fromAddress,
    )

    /**
     * The signed cancel that Lensly's answer [ur] to the request [requestId] carries for [cancel] (#2806), read at [nowMs], or null when there is none to
     * keep: [cancel] is null, the answer carries no cancel signature (key 4), answers another request, names another account, or its key 4 is not the
     * account's signature of [cancel]. A null keeps no cancel; the send itself still goes out, as [AlgorandSend.signed] accepted it. [allowUnknownKeys]
     * is true only when the paired Lensly announced in its pairing that its signature responses may add keys (pairing feature 2).
     */
    fun signedCancel(cancel: AlgorandPaymentPlan?, requestId: ByteArray, ur: UR, nowMs: Long, allowUnknownKeys: Boolean = false): AlgorandSignedCancel? {
        cancel ?: return null
        val answer = (AlgoSignature.decode(ur, allowUnknownKeys) as? AlgoSignature.Result.Ok)?.signature ?: return null
        val signature = answer.cancelSignature ?: return null
        if (!answer.requestId.contentEquals(requestId) || answer.publicKey?.contentEquals(cancel.signer) == false) return null
        if (!AlgoSignedTxn.verify(cancel.signer, cancel.txnBytes, signature)) return null
        return AlgorandSignedCancel(cancel, signature, nowMs)
    }

    /** [signed] as the send's attempt stores it (#2806): the signed transaction that algod takes. Its fee is in its bytes. */
    fun presignedCancelOf(signed: AlgorandSignedCancel): PresignedCancel = PresignedCancel(
        raw = AlgoSignedTxn.assemble(signed.plan.txnBytes, signed.signature).toHex(),
        maxFeePerGas = null,
        feeDetail = AttemptFeeDetail.Algorand,
        signedAtMs = signed.signedAtMs,
    )

    /**
     * The cancel Lensly signed with the send whose broadcasts are [attempts] (#2806), from [account] with the network at [funds], ready to send as it is,
     * or null when Lumio does not use it and Cancel runs flow A instead (Decision 2026-12-07): the send has more than its first attempt, its attempt holds
     * no cancel, or the stored bytes are not the account's signed cancel of the send: one signature, the account's, over the cancel flow A builds in the
     * send's lease and rounds ([AlgorandSlot.cancelOf]) at the fee those bytes name. That cancel must still pass every check of flow A's at [funds]: a fee
     * above every attempt's and at least the network's fee per byte, a balance that pays it and keeps the minimum, and a last valid round still ahead.
     */
    fun stored(attempts: List<SendAttempt>, account: AlgorandSlot.Account, funds: AlgorandFunds): AlgorandSignedCancel? {
        val send = attempts.singleOrNull()?.takeIf { it.kind == AttemptKind.SEND } ?: return null
        val kept = send.presignedCancel ?: return null
        if (kept.feeDetail != AttemptFeeDetail.Algorand) return null
        val raw = runCatching { Numeric.hexStringToByteArray(kept.raw) }.getOrNull() ?: return null
        if (raw.size <= TXN_AT) return null
        val signature = raw.copyOfRange(SIGNATURE_AT, SIGNATURE_AT + AlgoSignedTxn.SIGNATURE_BYTES)
        val txn = raw.copyOfRange(TXN_AT, raw.size)
        val fee = runCatching { AlgoTxnDecoder.decode(txn).fee }.getOrNull() ?: return null
        val plan = runCatching { AlgorandSlot.cancelOf(attempts, account, funds, BigInteger(fee.toString())) }.getOrNull() ?: return null
        if (!plan.txnBytes.contentEquals(txn) || !AlgoSignedTxn.verify(account.signer, txn, signature)) return null
        if (!runCatching { AlgoSignedTxn.assemble(txn, signature) }.getOrNull().contentEquals(raw)) return null
        return AlgorandSignedCancel(plan, signature, kept.signedAtMs)
    }

    /**
     * The words of a failed send of the cancel Lensly signed with the send (#2806): those of [failure]. Only the node's own refusal of these bytes is final
     * for them ([nodeRefused]). The node refuses the same bytes again, so Lumio drops them and Try Again opens a new cancel signed on Lensly
     * ([retryAfter]). Every other failure keeps Try Again on the same bytes, as for EVM ([app.lumio.storedCancelFailure]); a cancel past its last valid
     * round, or refused after an attempt confirmed, keeps the final words of [failure].
     */
    internal fun storedFailure(error: Throwable, unknown: Boolean): SubmitFailure {
        val words = failure(error, unknown)
        return if (refusedByNode(error, unknown)) SubmitFailure(words.message, retryable = false) else words
    }

    /**
     * True when [error], a failed cancel broadcast, is the node's own refusal of the bytes ([nodeRefused]) with no [unknown] outcome before it, and not a
     * final failure of [failure], such as a refusal after an attempt confirmed.
     */
    internal fun refusedByNode(error: Throwable, unknown: Boolean): Boolean = failure(error, unknown).retryable && nodeRefused(error, unknown)

    /**
     * True when [error] is the node's own refusal of the broadcast bytes ([ProviderError.BroadcastRefused], algod's refusal through its transaction pool),
     * with no unknown outcome before it and no failed read marked [NotSent].
     */
    internal fun nodeRefused(error: Throwable, unknown: Boolean): Boolean =
        !unknown && causes(error).takeWhile { it !is NotSent }.any { it is ProviderError.BroadcastRefused }

    /**
     * The cancel Try Again opens after the node refused [refused], the cancel Lensly signed with the send (Decision 2026-12-10): Lensly's Ed25519
     * signature of the same bytes is the same, so the same bytes would be the refused transaction again. The new cancel's fee is at least 1 microAlgo above
     * [refused]'s, through [planAbove] (the least fee, [planOf]). Null when no cancel that differs from it can be planned: the failure page then offers no
     * Try Again.
     */
    internal fun retryAfter(refused: AlgorandPaymentPlan, planAbove: (BigInteger) -> AlgorandPaymentPlan): AlgorandPaymentPlan? =
        runCatching { planAbove(refused.fee + BigInteger.ONE) }.getOrNull()?.takeUnless { it.txnBytes.contentEquals(refused.txnBytes) }

    /**
     * [cancel], or, while its transaction is that of one of [refused], the signed bytes of the cancels of the send the node refused (#3294), the cancel
     * planned through [planAbove] at a fee at least 1 microAlgo above its own, each time. Lensly's Ed25519 signature of the same transaction is the same,
     * so it would be the refused bytes again. Throws as [planAbove] does when no such cancel can be planned, such as a balance that cannot pay its fee.
     */
    internal fun unlike(cancel: AlgorandPaymentPlan, refused: List<ByteArray>, planAbove: (BigInteger) -> AlgorandPaymentPlan): AlgorandPaymentPlan {
        val txns = refused.mapNotNull { raw -> raw.takeIf { it.size > TXN_AT }?.copyOfRange(TXN_AT, raw.size) }
        var now = cancel
        while (txns.any { it.contentEquals(now.txnBytes) }) now = planAbove(now.fee + BigInteger.ONE)
        return now
    }

    /** True when [message] is a final failure of [failure]: an attempt of the send confirmed, or its last valid round passed. */
    internal fun noLongerPending(message: String): Boolean = message == CONFIRMED || message == NO_LONGER_SENDABLE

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
     * The attempt a cancel of the send whose broadcasts are [attempts] takes the place of: the newest that is not a cancel. A send placed in the send's
     * lease is stored as its REPLACE attempt, so after one the review shows that send, not the first (#3360, as #3253 decided). Null when there is none.
     */
    internal fun sendOf(attempts: List<SendAttempt>): SendAttempt? = attempts.filter { it.kind != AttemptKind.CANCEL }.maxByOrNull { it.index }

    /**
     * The words of [cancel], the cancel of the send whose broadcasts are [attempts]: the attempt it takes the place of ([sendOf]), its amount, recipient and fee, and the
     * cancel's fee against the highest fee of the attempts, and whether other attempts that are not cancels share the lease the cancel takes. [own] names the sending account ([app.lumio.send.sendAccountNameOf]), [recipientNotes] what the device and the Address Book say of the recipient ([app.lumio.notesName], [app.lumio.nameDropped]), null when nothing names it,
     * and [network] the network. [signedAtMs] is when Lumio read Lensly's reply for the cancel Lensly signed with the send (#2806), else null. Throws
     * IllegalArgumentException when the send's attempt does not hold what the review shows.
     */
    internal fun copyOf(
        cancel: AlgorandPaymentPlan,
        attempts: List<SendAttempt>,
        own: SendAccountName,
        recipientNotes: AddressNotes?,
        network: String,
        signedAtMs: Long? = null,
    ): AlgorandCancelCopy {
        val send = requireNotNull(sendOf(attempts)) { "The send does not hold its attempt." }
        val asset = requireNotNull(send.asset) { "The send does not hold its asset." }
        val amount = requireNotNull(send.amount) { "The send does not hold its amount." }
        val lease = requireNotNull(cancel.txn.lease) { "The cancel holds no lease." }
        return AlgorandCancelCopy(
            amount = "${groupedAmount(amount, asset.decimals)} ${asset.symbol}",
            token = asset.contract?.let { asset.symbol },
            attempt = send.index + 1,
            sendFeeText = algoOf(send.plannedFee),
            recipient = requireNotNull(send.recipient) { "The send does not hold its recipient." },
            recipientName = recipientNotes?.let(::notesName)?.takeIf { it.isNotEmpty() },
            ownName = own.label,
            ownAddress = cancel.fromAddress,
            leaseStart = leaseStartOf(lease),
            lastValid = cancel.lastValid.toLong(),
            cancelFee = algoOf(cancel.fee),
            above = attempts.all { cancel.fee > it.plannedFee },
            network = network,
            signedAt = signedAtMs?.let { clockOf(it) },
            othersStopped = othersStopped(attempts),
            pending = attempts.size,
            nameDropped = nameDropped(recipientNotes),
        )
    }

    private fun algoOf(micro: java.math.BigInteger): String = "${AlgorandSend.algoText(micro)} ALGO"

    /** The first eight characters of [lease] in base64, in two groups of four, as the cancel review shows it. */
    internal fun leaseStartOf(lease: ByteArray): String = Base64.getEncoder().encodeToString(lease).take(LEASE_SHOWN).chunked(LEASE_GROUP).joinToString(" ")

    private const val LEASE_SHOWN = 8
    private const val LEASE_GROUP = 4

    // The bytes AlgoSignedTxn.assemble writes before the signature (the map header, the key "sig" and the header of 64 bytes), and before the
    // transaction (the signature, then the key "txn"). stored() checks the whole layout by assembling the parts again.
    private const val SIGNATURE_AT = 1 + 4 + 2
    private const val TXN_AT = SIGNATURE_AT + AlgoSignedTxn.SIGNATURE_BYTES + 4
}

/**
 * A cancel Lensly signed together with a send (#2806): [plan] is the cancel, [signature] the account's over it, and [signedAtMs] the time Lumio read
 * Lensly's reply.
 */
class AlgorandSignedCancel(val plan: AlgorandPaymentPlan, val signature: ByteArray, val signedAtMs: Long) {
    /** The cancel and its signature, as a broadcast takes them. */
    val send: AlgorandSignedSend get() = AlgorandSignedSend(plan, signature)
}
