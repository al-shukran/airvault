package app.lumio.transactions

import app.lumio.customTokenRows
import app.lumio.tokens.Token
import app.lumio.ui.send.SummaryRow
import app.lumio.data.tx.AttemptKind
import app.lumio.groupedAmount
import app.lensly.ui.components.groupAddress
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.SendAttempt
import app.lumio.evm.EvmAdvanced
import app.lumio.evm.EvmCancel
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmFormat
import app.lumio.evm.PreparedSend
import app.lumio.send.cancel.EvmFee
import app.lumio.send.cancel.ReplacementFee
import java.math.BigInteger

/**
 * The attempt a replacement of a pending EVM send starts from (#2764 T3): the send's last attempt that is not a cancel, at [place] among [attempts]
 * (the send's broadcasts, oldest first), and the send's [nonce], which the replacement keeps. [atNonce] are every attempt of the account at that nonce
 * on the send's network, the send's and any other send's, which a replacement must all pay more than (Decision 2026-12-10).
 */
class ReplaceBase(val attempts: List<SendAttempt>, val place: Int, val nonce: Long, val atNonce: List<SendAttempt> = attempts) {
    val attempt: SendAttempt get() = attempts[place]

    /** The asset, the amount and the recipient of [attempt]. */
    val amount: BigInteger get() = requireNotNull(attempt.amount)
    val recipient: String get() = requireNotNull(attempt.recipient)
}

/**
 * One page of the replacement (frames redit-eth and rreview-eth): the [heading], the [intro] under it (none on the review), the [recipient] with its
 * [recipientName] and [recipientLine], and [changedLine], which names [changedTo], the address the base attempt goes to, when the replacement goes
 * elsewhere. The facts: [amount] and [amountDetail], [fee] and [feeDetail], [nonce] and [nonceDetail] under [slotLabel], the slot the replacement
 * keeps ("Same Nonce", Bitcoin's "Same Coins"), the [network] (review only). The [note] (review only) names [noteAddress] when it holds one. [attempts]
 * are the attempts already sent, oldest first.
 */
data class ReplaceView(
    val heading: String,
    val intro: String?,
    val recipient: String,
    val recipientName: String?,
    val recipientLine: String?,
    val changedLine: String?,
    val changedTo: String?,
    val amount: String,
    val amountDetail: String,
    val fee: String,
    val feeDetail: String,
    val nonce: String,
    val nonceDetail: String,
    val network: String?,
    val note: String?,
    val noteAddress: String?,
    val attempts: List<PendingAttemptRow>,
    val slotLabel: String = EvmReplace.SAME_NONCE,
    /** The base units the review shows under the amount, for an Algorand asset Lumio's verified list does not hold (#3780); null for no row. */
    val baseUnits: String? = null,
    /** The rows of the review that name the token: an Algorand Asset ID, or a custom EVM token's contract, as the first send's review has them. */
    val tokenRows: List<SummaryRow> = emptyList(),
)

/** The words and the rules of Replace Send of an EVM send (#2764 T3; frames redit-eth, rreview-eth). */
object EvmReplace {
    const val TITLE = "Replace Send"
    const val REVIEW_TITLE = "Review"
    const val REVIEW = "Review Replacement"
    const val SHOW = "Show to Lensly"
    const val CHANGE = "Change"
    const val CHANGE_RECIPIENT = "Change Recipient"
    const val AMOUNT = "Amount"
    const val FEE = "Fee"
    const val SAME_NONCE = "Same Nonce"
    const val NETWORK = "Network"
    const val BASE_UNITS = "Base Units"
    const val FIXED = "Fixed: this is what makes it a replacement"
    const val NEXT = "Lensly shows this same address, amount and fee next."

    /** The eyebrow of the attempts already sent: "Already Sent · 1". */
    fun eyebrow(count: Int): String = "Already Sent · $count"

    /**
     * The attempt a replacement of the send whose broadcasts are [attempts] starts from: its last attempt that is neither a cancel nor a revoke (#2764). [account] are the
     * account's attempts; those on the send's network at its nonce join the send's in [ReplaceBase.atNonce]. Throws IllegalArgumentException when the
     * attempts are not one EVM send's in one nonce, or when that attempt does not hold its asset, amount and recipient.
     */
    fun baseOf(attempts: List<SendAttempt>, account: List<SendAttempt> = emptyList()): ReplaceBase {
        require(attempts.isNotEmpty() && attempts.first().kind == AttemptKind.SEND) { "This send has no attempt." }
        require(attempts.all { it.sendId == attempts.first().sendId }) { "These attempts are not one send's." }
        val nonce = requireNotNull(attempts.map { (it.slot as? AttemptSlot.Evm)?.nonce }.toSet().singleOrNull()) { "The attempts do not share one nonce." }
        val place = attempts.indexOfLast { it.kind != AttemptKind.CANCEL && it.kind != AttemptKind.REVOKE }
        val base = attempts[place]
        require(base.asset != null && base.amount != null && base.recipient != null) { "The send does not hold what it moved." }
        return ReplaceBase(attempts, place, nonce, EvmCancel.atNonce(attempts, account))
    }

    /**
     * The fee a replacement starts with: the network's Fast fee for [suggested], what it suggests now, raised where needed to the least a replacement of
     * the pending [attempts] pays (a send's [ReplaceBase.atNonce]), as the cancel takes it (Decision 2026-12-07, [ReplacementFee.evmCancelFee]).
     */
    fun prefill(suggested: EvmFee, attempts: List<SendAttempt>): EvmFee = ReplacementFee.evmCancelFee(ReplacementFee.evmFast(suggested), attempts)

    /**
     * The page of the replacement [send] of [base] on [chain]: the edit page (redit-eth), or with [review] the review (rreview-eth). [fast] says whether
     * the fee is the one the page started with. [recipientName] and [recipientLine] name [send]'s recipient, null when nothing does.
     */
    fun viewOf(
        base: ReplaceBase,
        send: PreparedSend,
        chain: EvmChain,
        fast: Boolean,
        review: Boolean,
        recipientName: String?,
        recipientLine: String?,
        attemptRows: List<PendingAttemptRow>,
        bundled: List<Token> = emptyList(),
    ): ReplaceView {
        val number = base.place + 1
        val symbol = send.token?.symbol ?: chain.symbol
        val decimals = send.token?.decimals ?: chain.decimals
        val amount = "${groupedAmount(send.valueWei, decimals)} $symbol"
        val baseAsset = requireNotNull(base.attempt.asset)
        val baseAmount = "${groupedAmount(base.amount, baseAsset.decimals)} ${baseAsset.symbol}"
        val sameAmount = send.valueWei == base.amount && (send.token?.contract?.lowercase() ?: "") == (baseAsset.contract?.lowercase() ?: "")
        val sameRecipient = send.to.equals(base.recipient, ignoreCase = true)
        val gwei = EvmAdvanced.gwei(send.maxFeePerGas)
        val was = base.attempt.maxFeePerGas?.let { " · was ${EvmAdvanced.gwei(it)} gwei" }.orEmpty()
        // Every signed transaction at the nonce counts, another send's included (PR #3403 review), as the cancel counts them (EvmCancelCopy.pending).
        val alone = base.atNonce.size == 1
        return ReplaceView(
            heading = if (review) "Replace Your Send with $amount to " else "Replace Your $baseAmount Send",
            intro = if (review) {
                null
            } else if (alone) {
                "The replacement uses your send's nonce, ${base.nonce}, so only one of the two can confirm. Change what you need."
            } else {
                "The replacement uses your send's nonce, ${base.nonce}, so only one of the attempts can confirm. Change what you need."
            },
            recipient = send.to,
            recipientName = recipientName,
            recipientLine = recipientLine,
            changedLine = if (review && !sameRecipient) "Changed · attempt $number goes to ${groupAddress(base.recipient)}" else null,
            changedTo = if (review && !sameRecipient) base.recipient else null,
            amount = amount,
            amountDetail = if (sameAmount) "Same as attempt $number" else "Changed · attempt $number sends $baseAmount",
            fee = EvmFormat.amount(send.maxFeeWei, chain.decimals, chain.symbol),
            feeDetail = (if (review) "At most" else if (fast) "Fast" else "Set by you") + " · $gwei gwei" + was,
            nonce = "Nonce ${base.nonce}",
            nonceDetail = if (review) "Same as attempt $number" else FIXED,
            network = if (review) chain.name else null,
            note = if (!review) {
                null
            } else if (alone) {
                "Both are signed. Only one can confirm. If attempt 1 confirms first, this replacement is refused and costs nothing, and $baseAmount reaches ${groupAddress(base.recipient)}."
            } else {
                "All ${base.atNonce.size + 1} are signed. Only one can confirm. If an earlier attempt confirms first, this replacement is refused and costs nothing."
            },
            noteAddress = if (review && alone) base.recipient else null,
            attempts = attemptRows,
            tokenRows = if (review) customTokenRows(send, bundled) else emptyList(),
        )
    }
}
