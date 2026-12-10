package app.lumio.transactions

import app.airvault.core.model.AddressGroups
import app.lensly.ui.components.groupAddress
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.SendAttempt
import app.lumio.groupedAmount
import java.math.BigInteger

/**
 * Replace Send of a pending Solana send (#2764 T5; frames redit-sol, rreview-sol): the replacement names the send's durable nonce value, so only one of
 * them can land. The pages and their words are those of an EVM replacement ([EvmReplace]); the nonce account takes the place of the nonce number, and a
 * Solana send "lands".
 */
object SolanaReplace {
    /**
     * The place among [attempts], a send's broadcasts oldest first, of the attempt a replacement starts from: its last attempt that is not a cancel.
     * Throws IllegalArgumentException when the attempts are not one Solana send's at one nonce value, or when that attempt does not hold what it moved.
     */
    fun baseOf(attempts: List<SendAttempt>): Int {
        require(attempts.isNotEmpty() && attempts.first().kind == AttemptKind.SEND) { "This send has no attempt." }
        require(attempts.all { it.sendId == attempts.first().sendId }) { "These attempts are not one send's." }
        SolanaPendingSend.nonceOf(attempts)
        val place = attempts.indexOfLast { it.kind != AttemptKind.CANCEL }
        val base = attempts[place]
        require(base.asset != null && base.amount != null && base.recipient != null && base.feeDetail is AttemptFeeDetail.Solana) {
            "The send does not hold what it moved."
        }
        return place
    }

    /**
     * The page of the replacement [plan] of the send whose broadcasts are [attempts] on [network]: the edit page (redit-sol), or with [review] the review
     * (rreview-sol). [recipientName] and [recipientLine] name [plan]'s recipient, null when nothing does, and [attemptRows] are the attempts as Pending
     * Send lists them. Throws IllegalArgumentException as [baseOf] does, and when [plan] does not name the send's nonce value, so the page never calls a
     * send at another nonce the same nonce.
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
        require(plan.nonceValue == SolanaPendingSend.nonceOf(attempts)) { "The replacement does not use the send's nonce." }
        val base = attempts[place]
        val number = place + 1
        val baseAsset = base.asset!!
        val baseAmount = "${groupedAmount(base.amount!!, baseAsset.decimals)} ${baseAsset.symbol}"
        val baseRecipient = base.recipient!!
        val amount = "${groupedAmount(plan.amount, plan.decimals)} ${plan.symbol}"
        val sameAmount = plan.amount == base.amount && plan.mint == baseAsset.contract
        val sameRecipient = plan.recipient == baseRecipient
        val priority = "Priority fee ${SolanaPendingSend.solText(BigInteger.valueOf(plan.priorityLamports))}"
        val alone = attempts.size == 1
        return ReplaceView(
            heading = if (review) "Replace Your Send with $amount to " else "Replace Your $baseAmount Send",
            intro = when {
                review -> null
                alone -> "The replacement uses the same nonce as your send, so only one of the two can land. Change what you need."
                else -> "The replacement uses the same nonce as your send, so only one of the attempts can land. Change what you need."
            },
            recipient = plan.recipient,
            recipientName = recipientName,
            recipientLine = recipientLine,
            changedLine = if (review && !sameRecipient) "Changed · attempt $number goes to ${groupAddress(baseRecipient)}" else null,
            changedTo = if (review && !sameRecipient) baseRecipient else null,
            amount = amount,
            amountDetail = if (sameAmount) "Same as attempt $number" else "Changed · attempt $number sends $baseAmount",
            fee = SolanaPendingSend.solText(BigInteger.valueOf(plan.feeLamports + plan.priorityLamports)),
            feeDetail = if (review) priority else "$priority · was ${SolanaPendingSend.solText(BigInteger.valueOf(SolanaPendingSend.priorityOf(base)))}",
            nonce = AddressGroups.ends(plan.nonceAccount),
            nonceDetail = if (review) "Same as attempt $number" else EvmReplace.FIXED,
            network = if (review) network else null,
            note = when {
                !review -> null
                alone -> "Both are signed. Only one can land. If attempt 1 lands first, this replacement is refused and costs nothing, and " +
                    "$baseAmount reaches ${groupAddress(baseRecipient)}."
                else -> "All ${attempts.size + 1} are signed. Only one can land. If an earlier attempt lands first, this replacement is refused and costs nothing."
            },
            noteAddress = if (review && alone) baseRecipient else null,
            attempts = attemptRows,
        )
    }

    /**
     * What a replacement's pages show of its plan: its [recipient], its [amount] in base units of the coin [symbol] with [decimals] (a token's [mint], or
     * null for SOL), its network fee [feeLamports] and priority fee [priorityLamports], the [nonceAccount] it uses, and the [nonceValue] (hex) it names.
     */
    class Replacement(
        val recipient: String,
        val amount: BigInteger,
        val symbol: String,
        val decimals: Int,
        val mint: String?,
        val feeLamports: Long,
        val priorityLamports: Long,
        val nonceAccount: String,
        val nonceValue: String,
    )
}
