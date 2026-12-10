package app.lumio.send.solana

import app.lensly.core.solana.SolanaNonce
import app.lensly.core.wallet.toHex
import app.lumio.data.net.NetworkId
import app.lumio.data.provider.NativeBalance
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.SolanaAccountRead
import app.lumio.data.rpc.JsonRpc
import app.lumio.data.sched.Priority
import app.lumio.data.sched.Scheduler
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.SendAttempt
import app.lumio.groupedAmount
import app.lumio.send.FAILED_AFTER_UNKNOWN
import app.lumio.send.NO_LONGER_SENDABLE
import app.lumio.send.SendAccountName
import app.lumio.send.SubmitFailure
import app.lumio.send.cancel.ReplacementFee
import app.lumio.ui.send.EvmCancelCopy
import app.lumio.ui.send.SolanaCancelCopy
import fr.acinq.bitcoin.Base58
import java.math.BigInteger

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

    /** What the owner reads when the cancel's fee and the rent reserve are more than the account holds: the words a send's plan gives. */
    internal const val LOW_BALANCE = "This account does not hold enough SOL for the fee and the rent reserve."

    /**
     * The attempt the cancel takes the place of: the last of [attempts] that is not a cancel. A send placed in a pending send's nonce is stored as that
     * send's REPLACE attempt, so after a replacement the review shows the replacement, not the first send (#3253). Null when there is none.
     */
    fun sendOf(attempts: List<SendAttempt>): SendAttempt? = attempts.filter { it.kind != AttemptKind.CANCEL }.maxByOrNull { it.sentAtMs }

    /**
     * The cancel of the send whose broadcasts are [attempts], from [account] on [network], with [balance] in the account, while its nonce account holds
     * [heldNonce]. [priority] is the Priority Fee switch. Throws IllegalArgumentException with the owner's words when the nonce has moved from the
     * send's ([NONCE_USED]), when the balance does not cover the fee and the rent reserve, or when the attempts are not of one send.
     */
    fun plan(
        network: NetworkId,
        account: SolanaSendAccount,
        attempts: List<SendAttempt>,
        balance: BigInteger,
        heldNonce: ByteArray,
        priority: Boolean,
        requestId: ByteArray,
    ): SolanaSendPlan {
        val send = requireNotNull(sendOf(attempts)) { "The send does not hold its attempt." }
        val sendId = requireNotNull(send.sendId) { "The send does not hold its ID." }
        require(attempts.all { it.sendId == sendId }) { "These attempts are not this send's." }
        val nonceValue = requireNotNull((send.slot as? AttemptSlot.Solana)?.nonceValue) { "The send does not hold its nonce." }
        require(nonceValue == heldNonce.toHex()) { NONCE_USED }
        val priorityFee = if (priority) ReplacementFee.solanaCancelPriority() else 0L
        require(balance >= BigInteger.valueOf(SOLANA_FEE_LAMPORTS + priorityFee + SOLANA_RENT_RESERVE_LAMPORTS)) { LOW_BALANCE }
        return SolanaSendPlan(
            network = network,
            account = account,
            recipient = account.key,
            lamports = 0L,
            feeLamports = SOLANA_FEE_LAMPORTS,
            priorityFeeLamports = priorityFee,
            blockhash = heldNonce.copyOf(),
            requestId = requestId,
            message = SolanaNonce.cancelMessage(account.key, heldNonce, priority),
            sendId = sendId,
        )
    }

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
     * and fee, the nonce account, and the cancel's fee. [own] names the sending account, [recipientName] the recipient, null when nothing names it, and
     * [network] the network. Throws IllegalArgumentException when the send's attempt does not hold what the review shows.
     */
    internal fun copyOf(cancel: SolanaSendPlan, attempts: List<SendAttempt>, own: SendAccountName, recipientName: String?, network: String): SolanaCancelCopy {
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
            recipientName = recipientName,
            ownName = own.label,
            ownAddress = cancel.recipientAddress,
            nonceAccount = Base58.encode(SolanaNonce.accountOf(cancel.account.key)),
            cancelFee = solText(BigInteger.valueOf(cancelFee)),
            priorityFee = cancel.priorityFeeLamports.takeIf { it > 0 }?.let { solText(BigInteger.valueOf(it)) },
            // Lensly says "up to" for a fee that rests on the default compute limit, which a priority fee with no limit does.
            lenslyMaxFee = (if (cancel.priorityFeeLamports > 0) "up to " else "") + "$cancelFee lamports",
            network = network,
        )
    }

    private fun solText(lamports: BigInteger): String = "${SolanaSendInput.format(lamports)} SOL"
}
