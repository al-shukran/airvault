package app.lumio.transactions

import app.lumio.ui.send.SummaryRow
import app.lensly.ui.components.groupAddress
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.SendAttempt
import app.lumio.groupedAmount
import app.lumio.send.algorand.AlgorandCancel
import java.math.BigInteger

/**
 * Replace Send of a pending Algorand send (#2764 T6; frames redit-algo, rreview-algo): the replacement takes the send's lease and valid rounds, so only
 * one of them can confirm. The pages and their words are those of an EVM replacement ([EvmReplace]); the lease takes the place of the nonce, and the fee
 * is the one the cancel pays (Decision 2026-12-10, #2797), which no sheet changes.
 */
object AlgorandReplace {
    const val SAME_LEASE = "Same Lease"

    /**
     * The place among [attempts], a send's broadcasts oldest first, of the attempt a replacement starts from: its last attempt that is not a cancel.
     * Throws IllegalArgumentException when the attempts are not one Algorand send's in one lease and pair of valid rounds, when they hold no lease, or
     * when that attempt does not hold what it moved.
     */
    fun baseOf(attempts: List<SendAttempt>): Int {
        require(attempts.isNotEmpty() && attempts.first().kind == AttemptKind.SEND) { "This send has no attempt." }
        require(attempts.all { it.sendId == attempts.first().sendId }) { "These attempts are not one send's." }
        requireNotNull(AlgorandPendingSend.slotOf(attempts).lease) { "This send has no lease, so nothing can take its place." }
        val place = attempts.indexOfLast { it.kind != AttemptKind.CANCEL }
        val base = attempts[place]
        require(base.asset != null && base.amount != null && base.recipient != null) { "The send does not hold what it moved." }
        return place
    }

    /**
     * The page of the replacement [plan] of the send whose broadcasts are [attempts] on [network]: the edit page (redit-algo), or with [review] the
     * review (rreview-algo). [recipientName] and [recipientLine] name [plan]'s recipient, null when nothing does, and [attemptRows] are the attempts as
     * Pending Send lists them. Throws IllegalArgumentException as [baseOf] does, and when [plan] does not hold the send's lease and valid rounds, so the
     * page never calls a send with a new lease the same lease.
     */
    fun viewOf(
        attempts: List<SendAttempt>,
        plan: Replacement,
        network: String,
        review: Boolean,
        recipientName: String?,
        recipientLine: String?,
        attemptRows: List<PendingAttemptRow>,
    ): ReplaceView {
        val place = baseOf(attempts)
        val slot = AlgorandPendingSend.slotOf(attempts)
        require(plan.slot == slot) { "The replacement does not use the send's lease and rounds." }
        val lease = checkNotNull(slot.lease).chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val base = attempts[place]
        val number = place + 1
        val baseAsset = base.asset!!
        val baseAmount = "${groupedAmount(base.amount!!, baseAsset.decimals)} ${baseAsset.symbol}"
        val baseRecipient = base.recipient!!
        val amount = "${groupedAmount(plan.amount, plan.decimals)} ${plan.symbol}"
        val sameAmount = plan.amount == base.amount && plan.assetId == baseAsset.contract
        val sameRecipient = plan.recipient == baseRecipient
        val alone = attempts.size == 1
        return ReplaceView(
            heading = if (review) "Replace Your Send with $amount to " else "Replace Your $baseAmount Send",
            intro = when {
                review -> null
                alone -> "The replacement uses your send's lease and rounds, so only one of the two can confirm. Change what you need."
                else -> "The replacement uses your send's lease and rounds, so only one of the attempts can confirm. Change what you need."
            },
            recipient = plan.recipient,
            recipientName = recipientName,
            recipientLine = recipientLine,
            changedLine = if (review && !sameRecipient) "Changed · attempt $number goes to ${groupAddress(baseRecipient)}" else null,
            changedTo = if (review && !sameRecipient) baseRecipient else null,
            amount = amount,
            amountDetail = if (sameAmount) "Same as attempt $number" else "Changed · attempt $number sends $baseAmount",
            fee = AlgorandPendingSend.algoText(plan.fee),
            feeDetail = "Was ${AlgorandPendingSend.algoText(base.plannedFee)}",
            nonce = "${AlgorandCancel.leaseStartOf(lease)} …",
            nonceDetail = if (review) "Same as attempt $number" else EvmReplace.FIXED,
            network = if (review) network else null,
            note = when {
                !review -> null
                alone -> "Both are signed. Only one can confirm. If attempt $number confirms first, this replacement is refused and costs nothing, and " +
                    "$baseAmount reaches ${groupAddress(baseRecipient)}."
                else -> "All ${attempts.size + 1} are signed. Only one can confirm. If an earlier attempt confirms first, this replacement is refused and costs nothing."
            },
            noteAddress = if (review && alone) baseRecipient else null,
            attempts = attemptRows,
            slotLabel = SAME_LEASE,
            baseUnits = if (review) plan.baseUnits else null,
            tokenRows = listOfNotNull(plan.assetId?.takeIf { review }?.let { SummaryRow("Asset ID", it) }),
        )
    }

    /**
     * What a replacement's pages show of its plan: its [recipient], its [amount] in base units of the coin [symbol] with [decimals] (an asset's ID as
     * [assetId], or null for ALGO), its [fee] in microAlgos, the lease and valid rounds it holds ([slot]), and the review's Base Units row
     * ([baseUnits], null when the review shows none: `AlgorandAssets.baseUnitsText`, #3780).
     */
    class Replacement(
        val recipient: String,
        val amount: BigInteger,
        val symbol: String,
        val decimals: Int,
        val assetId: String?,
        val fee: BigInteger,
        val slot: AttemptSlot.Algorand,
        val baseUnits: String? = null,
    )
}
