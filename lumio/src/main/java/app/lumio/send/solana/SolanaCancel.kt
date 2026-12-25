package app.lumio.send.solana

import app.lensly.app.AddressNotes
import app.lensly.core.solana.SolanaNonce
import app.lensly.core.solana.SolanaPriorityFee
import app.lensly.core.solana.SolanaTransaction
import app.lensly.core.ur.SolSignature
import app.lensly.core.wallet.Ed25519Signer
import app.lensly.core.wallet.toHex
import app.lumio.data.net.NetworkId
import app.lumio.data.provider.NativeBalance
import app.lumio.data.provider.NotSent
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.SolanaAccountRead
import app.lumio.data.rpc.JsonRpc
import app.lumio.data.sched.Priority
import app.lumio.data.sched.Scheduler
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.PresignedCancel
import app.lumio.data.tx.SendAttempt
import app.lumio.groupedAmount
import app.lumio.nameDropped
import app.lumio.notesName
import app.lumio.send.FAILED_AFTER_UNKNOWN
import app.lumio.send.NO_LONGER_SENDABLE
import app.lumio.send.SendAccountName
import app.lumio.send.SubmitFailure
import app.lumio.send.cancel.ReplacementFee
import app.lumio.send.cancel.othersStopped
import app.lumio.send.causes
import app.lumio.ui.send.EvmCancelCopy
import app.lumio.ui.send.SolanaCancelCopy
import app.lumio.ui.send.clockOf
import com.sparrowwallet.hummingbird.UR
import fr.acinq.bitcoin.Base58
import java.math.BigInteger
import org.web3j.utils.Numeric

/**
 * The cancel of a pending Solana send (#2805 T3): Advance Nonce of the account's own nonce account at the send's nonce value, then 0 SOL from the account
 * to itself ([SolanaNonce.cancelMessage]), the shape Lensly reads as a cancel. Both name the same nonce value, so only one of the send and its cancel can
 * land. Solana has no replacement minimum; the cancel starts with the Priority Fee switch on ([ReplacementFee.solanaCancelPriority]). It is planned under
 * the send's ID, so its broadcast is stored as the next attempt of the send, of kind CANCEL.
 */
object SolanaCancel {
    /**
     * The refusal of a cancel whose send's nonce has moved. A durable transaction that lands advances the nonce, so the send, or another transaction with
     * its nonce, has landed, and nothing is left to cancel. While the nonce has not moved, no attempt of the send has landed.
     */
    internal const val NONCE_USED = EvmCancelCopy.USED_BODY

    /**
     * How to start over after a final failure that no Try Again can change (Decision 2026-12-10): a cancel planned again would be the same bytes, which
     * Lumio never asks Lensly to sign as new ([retryAfter]). New text (coordinator-written, 2026-12-10).
     */
    internal const val OPEN_CANCEL_AGAIN = "Open Cancel on your send again to sign a new cancel on Lensly."

    /** What the owner reads when the cancel's fee and the rent reserve are more than the account holds: the words a send's plan gives. */
    internal const val LOW_BALANCE = "This account does not hold enough SOL for the fee and the rent reserve."

    /**
     * The attempt the cancel takes the place of: the last of [attempts] that is not a cancel. A send placed in a pending send's nonce is stored as that
     * send's REPLACE attempt, so after a replacement the review shows the replacement, not the first send (#3253). Null when there is none.
     */
    fun sendOf(attempts: List<SendAttempt>): SendAttempt? = attempts.filter { it.kind != AttemptKind.CANCEL }.maxByOrNull { it.sentAtMs }

    /**
     * The cancel of the send whose broadcasts are [attempts], from [account] on [network], with [balance] in the account, while its nonce account holds
     * [heldNonce]. [priority] is the Priority Fee switch, and [price] its price in micro-lamports per compute unit. Throws IllegalArgumentException with
     * the owner's words when the nonce has moved from the send's ([NONCE_USED]), when the balance does not cover the fee and the rent reserve, or when the
     * attempts are not of one send.
     */
    fun plan(
        network: NetworkId,
        account: SolanaSendAccount,
        attempts: List<SendAttempt>,
        balance: BigInteger,
        heldNonce: ByteArray,
        priority: Boolean,
        requestId: ByteArray,
        price: Long = SolanaPriorityFee.MICRO_LAMPORTS_PER_UNIT,
    ): SolanaSendPlan {
        val send = requireNotNull(sendOf(attempts)) { "The send does not hold its attempt." }
        val sendId = requireNotNull(send.sendId) { "The send does not hold its ID." }
        require(attempts.all { it.sendId == sendId }) { "These attempts are not this send's." }
        val nonceValue = requireNotNull((send.slot as? AttemptSlot.Solana)?.nonceValue) { "The send does not hold its nonce." }
        require(nonceValue == heldNonce.toHex()) { NONCE_USED }
        val priorityFee = if (priority) priorityFee(price) else 0L
        require(balance >= BigInteger.valueOf(SOLANA_FEE_LAMPORTS + priorityFee + SOLANA_RENT_RESERVE_LAMPORTS)) { LOW_BALANCE }
        return cancelPlan(network, account, heldNonce, priority, requestId, sendId, price)
    }

    /**
     * The priority fee of a cancel at [price] micro-lamports per compute unit, in lamports: its three builtin instructions at their default units, as
     * [ReplacementFee.solanaCancelPriority] counts them at [SolanaPriorityFee.MICRO_LAMPORTS_PER_UNIT].
     */
    internal fun priorityFee(price: Long): Long = SolanaPriorityFee.lamports(3 * SolanaPriorityFee.SYSTEM_UNITS, price)

    /**
     * The cancel of the send [sendId] from [account] on [network], at [nonceValue], the send's nonce value, under [requestId], with the Priority Fee at
     * [price] micro-lamports per compute unit when [priority] is set.
     */
    private fun cancelPlan(
        network: NetworkId,
        account: SolanaSendAccount,
        nonceValue: ByteArray,
        priority: Boolean,
        requestId: ByteArray,
        sendId: String,
        price: Long = SolanaPriorityFee.MICRO_LAMPORTS_PER_UNIT,
    ): SolanaSendPlan = SolanaSendPlan(
        network = network,
        account = account,
        recipient = account.key,
        lamports = 0L,
        feeLamports = SOLANA_FEE_LAMPORTS,
        priorityFeeLamports = if (priority) priorityFee(price) else 0L,
        blockhash = nonceValue.copyOf(),
        requestId = requestId,
        message = SolanaNonce.cancelMessage(account.key, nonceValue, priority, price),
        sendId = sendId,
    )

    /**
     * The cancel that Lensly signs together with [send] (#2806), or null when Lumio asks for none: [signsCancel] is false (the paired Lensly did not
     * announce in its pairing that it signs one, and Lensly 1.3.0 refuses a request that carries one), [send] is the one-time setup, which names no nonce,
     * or [replacing] is true, as for a send placed in a pending send's nonce (its cancel would never be used: Cancel uses the stored cancel only for a send
     * with one attempt). It is the cancel flow A builds ([plan]), taken at send time: the advance of the send's nonce at its value, then 0 SOL from the
     * account to itself, with the Priority Fee switch on, under the send's request ID and send ID.
     */
    fun presigned(send: SolanaSendPlan, signsCancel: Boolean, replacing: Boolean): SolanaSendPlan? {
        if (!signsCancel || replacing || send.window != null) return null
        return cancelPlan(send.network, send.account, send.blockhash, priority = true, requestId = send.requestId, sendId = send.sendId)
    }

    /**
     * The signed cancel that Lensly's answer [ur] carries for [cancel] (#2806), read at [nowMs], or null when there is none to keep: [cancel] is null, the
     * answer carries no cancel signature (key 3), or it is not the account's signature of [cancel]'s message under its request ID. A null keeps no cancel;
     * the send itself still goes out, as [SolanaSend.signed] accepted it. [allowUnknownKeys] is true only when the paired Lensly announced in its
     * pairing that its signature responses may add keys (pairing feature 2); an answer with an unknown map key reads as no cancel otherwise.
     */
    fun signedCancel(cancel: SolanaSendPlan?, ur: UR, nowMs: Long, allowUnknownKeys: Boolean = false): SolanaSignedCancel? {
        cancel ?: return null
        val answer = (SolSignature.decode(ur, allowUnknownKeys) as? SolSignature.Result.Ok)?.signature ?: return null
        val signature = answer.cancelSignature ?: return null
        if (!answer.requestId.contentEquals(cancel.requestId)) return null
        if (!runCatching { Ed25519Signer.verify(cancel.account.key, cancel.message, signature) }.getOrDefault(false)) return null
        return SolanaSignedCancel(SolanaSignedSend(cancel, SolanaTransaction.signed(listOf(signature), cancel.message), Base58.encode(signature)), nowMs)
    }

    /**
     * [signed] as the send's attempt stores it (#2806): the signed transaction and its priority fee. When it is used, [stored] takes its fees from the flow
     * A cancel whose message equals its bytes, not from this record.
     */
    fun presignedCancelOf(signed: SolanaSignedCancel): PresignedCancel = PresignedCancel(
        raw = signed.send.raw.toHex(),
        maxFeePerGas = null,
        feeDetail = AttemptFeeDetail.Solana(signed.send.plan.priorityFeeLamports),
        signedAtMs = signed.signedAtMs,
    )

    /**
     * The cancel Lensly signed with the send whose broadcasts are [attempts] (#2806), from [account] on [network], ready to send as it is, or null when
     * Lumio does not use it and Cancel runs flow A instead (Decision 2026-12-07): the send has more than its first attempt, its attempt holds no cancel,
     * its nonce account holds a value other than the send's ([heldNonce]), or the stored bytes are not the cancel of the send: one signature, the account's,
     * over the cancel message flow A builds at the send's nonce value, with the Priority Fee switch on or off at [SolanaPriorityFee.MICRO_LAMPORTS_PER_UNIT].
     * Its fees are those of that rebuilt cancel, whose message is those bytes byte for byte, so the fees the review shows are the ones the bytes pay; the
     * priority fee stored with it is not read. A stored cancel signed at another price is not used, and Cancel runs flow A.
     */
    fun stored(network: NetworkId, account: SolanaSendAccount, attempts: List<SendAttempt>, heldNonce: ByteArray): SolanaSignedCancel? {
        val send = attempts.singleOrNull()?.takeIf { it.kind == AttemptKind.SEND } ?: return null
        val kept = send.presignedCancel ?: return null
        if (kept.feeDetail !is AttemptFeeDetail.Solana) return null
        val sendId = send.sendId ?: return null
        val nonceValue = (send.slot as? AttemptSlot.Solana)?.nonceValue ?: return null
        if (nonceValue != heldNonce.toHex()) return null
        val raw = runCatching { Numeric.hexStringToByteArray(kept.raw) }.getOrNull() ?: return null
        // A signed transaction with one signature: its count (1), the 64-byte signature, then the message.
        if (raw.size <= 1 + SIGNATURE_BYTES || raw[0] != 1.toByte()) return null
        val signature = raw.copyOfRange(1, 1 + SIGNATURE_BYTES)
        val message = raw.copyOfRange(1 + SIGNATURE_BYTES, raw.size)
        val plan = listOf(true, false).map { cancelPlan(network, account, heldNonce, it, SolanaSend.newRequestId(), sendId) }
            .firstOrNull { it.message.contentEquals(message) } ?: return null
        if (!runCatching { Ed25519Signer.verify(account.key, message, signature) }.getOrDefault(false)) return null
        return SolanaSignedCancel(SolanaSignedSend(plan, raw, Base58.encode(signature)), kept.signedAtMs)
    }

    /**
     * The words of a failed send of the cancel Lensly signed with the send (#2806): those of [failure]. Only the node's own refusal of these bytes is final
     * for them: a JSON-RPC error answered to their broadcast ([ProviderError.JsonRpcError]), with no unknown outcome before it and no failed read marked
     * [NotSent]. The node refuses the same bytes again, so Lumio drops them and Try Again opens a new cancel signed on Lensly ([retryAfter]). Every other
     * failure keeps Try Again on the same bytes, as for EVM ([app.lumio.storedCancelFailure]); a moved nonce keeps the final words of [failure].
     */
    internal fun storedFailure(error: Throwable, unknown: Boolean): SubmitFailure {
        val words = failure(error, unknown)
        return if (words.retryable && nodeRefused(error, unknown)) SubmitFailure(words.message, retryable = false) else words
    }

    /**
     * The cancel Try Again opens after a final failure of [refused], planned at [price] micro-lamports per compute unit, such as the node's refusal of the
     * stored cancel (Decision 2026-12-10). Lensly's Ed25519 signature of the same message is the same, so the same message would be the refused
     * transaction again: the new cancel has the Priority Fee 1 micro-lamport per unit above [price], through [planAt] (the switch, the price). Null when
     * [refused] has no priority fee, or no cancel that differs from it can be planned: the failure page then offers no Try Again.
     */
    internal fun retryAfter(refused: SolanaSendPlan, price: Long, planAt: (Boolean, Long) -> SolanaSendPlan): SolanaSendPlan? {
        if (refused.priorityFeeLamports <= 0L) return null
        val next = runCatching { planAt(true, price + 1) }.getOrNull() ?: return null
        return next.takeUnless { it.message.contentEquals(refused.message) }
    }

    /**
     * The Priority Fee price, in micro-lamports per compute unit, that the cancel of a send starts at (#3294): [SolanaPriorityFee.MICRO_LAMPORTS_PER_UNIT],
     * raised 1 micro-lamport per unit while the cancel at that price, through [planAt] (the switch, the price), has one of the messages [refused], those
     * of the cancels of the send the node refused ([messageOf]). Lensly's Ed25519 signature of the same message is the same, so that cancel would be a
     * refused transaction again.
     */
    internal fun startPrice(refused: List<ByteArray>, planAt: (Boolean, Long) -> SolanaSendPlan): Long {
        var price = SolanaPriorityFee.MICRO_LAMPORTS_PER_UNIT
        while (refused.isNotEmpty() && planAt(true, price).message.let { message -> refused.any { it.contentEquals(message) } }) price += 1
        return price
    }

    /** The message of [raw], a signed transaction with one signature: its count (1), the 64-byte signature, then the message. Null for other bytes. */
    internal fun messageOf(raw: ByteArray): ByteArray? =
        raw.takeIf { it.size > 1 + SIGNATURE_BYTES && it[0] == 1.toByte() }?.copyOfRange(1 + SIGNATURE_BYTES, raw.size)

    /** True when [error] is the node's own refusal of the broadcast bytes, with no unknown outcome before it ([storedFailure]). */
    internal fun nodeRefused(error: Throwable, unknown: Boolean): Boolean =
        !unknown && causes(error).takeWhile { it !is NotSent }.any { it is ProviderError.JsonRpcError }

    /** True when [message] is a final failure of [failure]: the send's nonce has moved, so the send is no longer pending. */
    internal fun noLongerPending(message: String): Boolean = message == NONCE_USED || message == NO_LONGER_SENDABLE

    /**
     * What a cancel of [account] on [network] reads before it is planned: the balance and the nonce value its nonce account holds now, through
     * [scheduler]. Throws IllegalArgumentException with the owner's words when the account has no nonce account it can use. It reads the network, so the
     * caller runs it off the main thread.
     */
    suspend fun read(scheduler: Scheduler, network: NetworkId, account: SolanaSendAccount): Pair<BigInteger, ByteArray> {
        val balance = scheduler.run(NativeBalance(network, account.address), Priority.FOREGROUND)
        val state = scheduler.run(SolanaAccountRead(network, Base58.encode(SolanaNonce.accountOf(account.key))), Priority.FOREGROUND)
        val path = SolanaSend.noncePath(state, account.key) as? SolanaNoncePath.Durable ?: throw IllegalArgumentException(NONCE_UNUSABLE)
        return balance to path.nonceValue
    }

    /**
     * The words of a failed cancel broadcast: as a send's ([solanaFailure]), except that the network's refusal of the nonce value, which has moved, is
     * final. With no unknown outcome before it, the cancel never landed, so the send or another transaction with its nonce did ([NONCE_USED]). After an
     * unknown outcome the cancel itself may be what landed, so the words say only that it can no longer be sent.
     */
    internal fun failure(error: Throwable, unknown: Boolean): SubmitFailure {
        val moved = error is ProviderError.Fatal && error.message == JsonRpc.BLOCKHASH_REFUSED_MESSAGE
        return when {
            moved && !unknown -> SubmitFailure(NONCE_USED, retryable = false)
            moved -> SubmitFailure(NO_LONGER_SENDABLE, retryable = false)
            else -> solanaFailure(error, setup = false, unknown = unknown)
        }
    }

    /**
     * What the cancel's pages show for [error], a cancel that could not be planned: the words of a refusal the owner can read ([NONCE_USED], [LOW_BALANCE],
     * [NONCE_UNUSABLE]), else [fallback]. No other message reaches the owner, such as that of a stored attempt that lacks a part the cancel needs.
     */
    internal fun notice(error: Throwable, fallback: String): String =
        error.message?.takeIf { error is IllegalArgumentException && it in OWNER_WORDS } ?: fallback

    private val OWNER_WORDS = setOf(NONCE_USED, LOW_BALANCE, NONCE_UNUSABLE)

    /** The line under a final failure's body ([failure]): the signed cancel can no longer be sent, or, after an unknown outcome, may have reached it. */
    internal fun whatHappened(message: String): String = if (message == NONCE_USED) NO_LONGER_SENDABLE else FAILED_AFTER_UNKNOWN

    /**
     * The words of [cancel], the cancel of the send whose broadcasts are [attempts]: the attempt it takes the place of ([sendOf]), its amount, recipient
     * and fee, the nonce account, and the cancel's fee. [own] names the sending account, [recipientNotes] what the device and the Address Book say of the recipient ([app.lumio.notesName], [app.lumio.nameDropped]), null when nothing names it, and
     * [network] the network. [signedAtMs] is when Lumio read Lensly's reply for the cancel Lensly signed with the send (#2806), else null. Throws
     * IllegalArgumentException when the send's attempt does not hold what the review shows.
     */
    internal fun copyOf(
        cancel: SolanaSendPlan,
        attempts: List<SendAttempt>,
        own: SendAccountName,
        recipientNotes: AddressNotes?,
        network: String,
        signedAtMs: Long? = null,
    ): SolanaCancelCopy {
        val send = requireNotNull(sendOf(attempts)) { "The send does not hold its attempt." }
        val asset = requireNotNull(send.asset) { "The send does not hold its asset." }
        val amount = requireNotNull(send.amount) { "The send does not hold its amount." }
        val sendPriority = (send.feeDetail as? AttemptFeeDetail.Solana)?.priorityLamports ?: 0L
        val cancelFee = cancel.feeLamports + cancel.priorityFeeLamports
        return SolanaCancelCopy(
            amount = "${groupedAmount(amount, asset.decimals)} ${asset.symbol}",
            token = asset.contract?.let { asset.symbol },
            attempt = send.index + 1,
            sendFeeText = solText(send.plannedFee + BigInteger.valueOf(sendPriority)),
            recipient = requireNotNull(send.recipient) { "The send does not hold its recipient." },
            recipientName = recipientNotes?.let(::notesName)?.takeIf { it.isNotEmpty() },
            ownName = own.label,
            ownAddress = cancel.recipientAddress,
            nonceAccount = Base58.encode(SolanaNonce.accountOf(cancel.account.key)),
            cancelFee = solText(BigInteger.valueOf(cancelFee)),
            priorityFee = cancel.priorityFeeLamports.takeIf { it > 0 }?.let { solText(BigInteger.valueOf(it)) },
            // Lensly says "up to" for a fee that rests on the default compute limit, which a priority fee with no limit does.
            lenslyMaxFee = (if (cancel.priorityFeeLamports > 0) "up to " else "") + "$cancelFee lamports",
            network = network,
            signedAt = signedAtMs?.let { clockOf(it) },
            othersStopped = othersStopped(attempts),
            pending = attempts.size,
            nameDropped = nameDropped(recipientNotes),
        )
    }

    private const val SIGNATURE_BYTES = 64

    private fun solText(lamports: BigInteger): String = "${SolanaSendInput.format(lamports)} SOL"
}

/** A cancel Lensly signed together with a send (#2806): [send] is the cancel and its signed bytes, and [signedAtMs] the time Lumio read Lensly's reply. */
class SolanaSignedCancel(val send: SolanaSignedSend, val signedAtMs: Long)
