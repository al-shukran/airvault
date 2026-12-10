package app.lumio.transactions

import app.lensly.ui.components.groupAddress
import app.lumio.btc.BtcCancel
import app.lumio.btc.btcText
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.SendAttempt

/**
 * Replace Send of a pending Bitcoin send (#2764 T4; frames redit-btc, rreview-btc): the replacement spends every coin of the send's attempt that is
 * pending ([app.lumio.btc.BtcSend.plan] with the replaced attempt), so only one of them can confirm. The pages and their words are those of an EVM
 * replacement ([EvmReplace]); the coins take the place of the nonce.
 */
object BtcReplace {
    const val SAME_COINS = "Same Coins"

    /** The coins row's label when the replacement spends more coins than the attempt it starts from: the review's "Coins" row. */
    const val COINS = "Coins"

    /**
     * The place among [attempts], a send's broadcasts oldest first, of the attempt a replacement starts from: its last attempt that is not a cancel.
     * Throws IllegalArgumentException when the attempts are not one Bitcoin send's, or when that attempt does not hold what it moved and its coins.
     */
    fun baseOf(attempts: List<SendAttempt>): Int {
        require(attempts.isNotEmpty() && attempts.first().kind == AttemptKind.SEND) { "This send has no attempt." }
        require(attempts.all { it.sendId == attempts.first().sendId && it.slot is AttemptSlot.Bitcoin }) { "These attempts are not one Bitcoin send's." }
        val place = attempts.indexOfLast { it.kind != AttemptKind.CANCEL }
        val base = attempts[place]
        require(base.amount != null && base.recipient != null && base.feeDetail is AttemptFeeDetail.Bitcoin) { "The send does not hold what it moved." }
        return place
    }

    /**
     * The page of the replacement [plan] of the send whose broadcasts are [attempts] on [network]: the edit page (redit-btc), or with [review] the review
     * (rreview-btc). [fast] says whether the fee rate is the one the page started with. [recipientName] and [recipientLine] name [plan]'s recipient, null
     * when nothing does, and [attemptRows] are the attempts as Pending Send lists them. Throws IllegalArgumentException as [baseOf] does.
     */
    fun viewOf(
        attempts: List<SendAttempt>,
        plan: Replacement,
        network: String,
        fast: Boolean,
        review: Boolean,
        recipientName: String?,
        recipientLine: String?,
        attemptRows: List<PendingAttemptRow>,
    ): ReplaceView {
        val place = baseOf(attempts)
        val base = attempts[place]
        val number = place + 1
        val baseSats = base.amount!!.longValueExact()
        val baseRecipient = base.recipient!!
        val baseCoins = (base.slot as AttemptSlot.Bitcoin).inputs.size
        val amount = btcText(plan.amountSats)
        val sameRecipient = plan.recipient == baseRecipient
        val rate = "${BtcCancel.rateText(plan.feeSats, plan.vsize)} sat/vB · was ${BtcCancel.rateText(base.plannedFee.longValueExact(), (base.feeDetail as AttemptFeeDetail.Bitcoin).vsize)} sat/vB"
        val alone = attempts.size == 1
        val coins = if (baseCoins == 1) "the same coin" else "the same $baseCoins coins"
        return ReplaceView(
            heading = if (review) "Replace Your Send with $amount to " else "Replace Your ${btcText(baseSats)} Send",
            intro = when {
                review -> null
                alone -> "The replacement spends $coins as your send, so only one of the two can confirm. Change what you need."
                else -> "The replacement spends $coins as your send, so only one of the attempts can confirm. Change what you need."
            },
            recipient = plan.recipient,
            recipientName = recipientName,
            recipientLine = recipientLine,
            changedLine = if (review && !sameRecipient) "Changed · attempt $number goes to ${groupAddress(baseRecipient)}" else null,
            changedTo = if (review && !sameRecipient) baseRecipient else null,
            amount = amount,
            amountDetail = if (plan.amountSats == baseSats) "Same as attempt $number" else "Changed · attempt $number sends ${btcText(baseSats)}",
            fee = btcText(plan.feeSats),
            feeDetail = if (review) rate else (if (fast) "Fast" else "Set by you") + " · " + rate,
            nonce = coinsText(plan.coins),
            nonceDetail = when {
                !review -> EvmReplace.FIXED
                plan.coins == baseCoins -> "Same as attempt $number"
                else -> "Changed · attempt $number spends ${coinsText(baseCoins).lowercase()}"
            },
            network = if (review) network else null,
            note = when {
                !review -> null
                alone -> "Both are signed. Only one can confirm. If attempt 1 confirms first, this replacement is refused and costs nothing, and " +
                    "${btcText(baseSats)} reaches ${groupAddress(baseRecipient)}."
                else -> "All ${attempts.size + 1} are signed. Only one can confirm. If an earlier attempt confirms first, this replacement is refused and costs nothing."
            },
            noteAddress = if (review && alone) baseRecipient else null,
            attempts = attemptRows,
            // A replacement whose fee needs more coins spends the send's coins and others ([app.lumio.btc.BtcSend.plan]): they are not the same coins.
            slotLabel = if (plan.coins == baseCoins) SAME_COINS else COINS,
        )
    }

    /** What a replacement's pages show of its plan: its [recipient], [amountSats], [feeSats], its virtual size [vsize] and the number of [coins] it spends. */
    class Replacement(val recipient: String, val amountSats: Long, val feeSats: Long, val vsize: Long, val coins: Int)

    /** A count of coins as the slot row shows it: "1 Coin", "2 Coins". */
    private fun coinsText(count: Int): String = if (count == 1) "1 Coin" else "$count Coins"
}
