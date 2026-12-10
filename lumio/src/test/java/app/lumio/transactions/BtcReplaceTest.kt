package app.lumio.transactions

import app.lumio.transactions.BtcPendingFrames.reditBtc
import app.lumio.transactions.BtcPendingFrames.replace
import app.lumio.transactions.BtcPendingFrames.rreviewBtc
import app.lumio.transactions.BtcPendingFrames.send
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Test

/** The words of Replace Send of a Bitcoin send, word for word as the approved frames redit-btc and rreview-btc write them (#2764 T4). */
class BtcReplaceTest {
    @Test
    fun theReplacementReadsAsFrameReditBtc() {
        val view = reditBtc()
        assertEquals("Replace Your 0.73 BTC Send", view.heading)
        assertEquals("The replacement spends the same 2 coins as your send, so only one of the two can confirm. Change what you need.", view.intro)
        assertEquals(BtcPendingFrames.FRIEND, view.recipient)
        assertEquals("0.73 BTC", view.amount)
        assertEquals("Same as attempt 1", view.amountDetail)
        assertEquals("0.00003916 BTC", view.fee)
        assertEquals("Fast · 22 sat/vB · was 3 sat/vB", view.feeDetail)
        assertEquals("Same Coins", view.slotLabel)
        assertEquals("2 Coins", view.nonce)
        assertEquals("Fixed: this is what makes it a replacement", view.nonceDetail)
        assertNull(view.network)
        assertNull(view.note)
        assertEquals("Already Sent · 1", EvmReplace.eyebrow(view.attempts.size))
        assertEquals("Fee 0.00000627 BTC · 3 sat/vB", view.attempts.single().fee)
    }

    @Test
    fun theReviewOfAReplacementToANewRecipientReadsAsFrameRreviewBtc() {
        val view = rreviewBtc()
        assertEquals("Replace Your Send with 0.73 BTC to ", view.heading)
        assertNull(view.intro)
        assertEquals("Lena Park", view.recipientName)
        assertEquals("Changed · attempt 1 goes to bc1q xy2k gdyg jrsq tzq2 n0yr f249 3p83 kkfj hx0w lh", view.changedLine)
        assertEquals(BtcPendingFrames.FRIEND, view.changedTo)
        assertEquals("Same as attempt 1", view.amountDetail)
        assertEquals("22 sat/vB · was 3 sat/vB", view.feeDetail)
        assertEquals("2 Coins", view.nonce)
        assertEquals("Same as attempt 1", view.nonceDetail)
        assertEquals("Bitcoin Mainnet", view.network)
        assertEquals(
            "Both are signed. Only one can confirm. If attempt 1 confirms first, this replacement is refused and costs nothing, and 0.73 BTC reaches " +
                "bc1q xy2k gdyg jrsq tzq2 n0yr f249 3p83 kkfj hx0w lh.",
            view.note,
        )
        assertEquals(BtcPendingFrames.FRIEND, view.noteAddress)
    }

    @Test
    fun aChangedAmountFeeOrCoinCountSaysWhatAttemptOneDid() {
        val attempts = listOf(send())
        val more = BtcReplace.Replacement(BtcPendingFrames.FRIEND, 80_000_000L, 4_500L, 250L, 3)
        val edit = BtcReplace.viewOf(attempts, more, "Bitcoin Mainnet", fast = false, review = false, null, null, emptyList())
        assertEquals("Changed · attempt 1 sends 0.73 BTC", edit.amountDetail)
        assertEquals("Set by you · 18 sat/vB · was 3 sat/vB", edit.feeDetail)
        assertEquals("3 Coins", edit.nonce)
        // The replacement spends a coin the send does not: the row never calls them the same coins.
        assertEquals("Coins", edit.slotLabel, "The edit page calls 3 coins the same as the send's 2.")
        val review = BtcReplace.viewOf(attempts, more, "Bitcoin Mainnet", fast = false, review = true, null, null, emptyList())
        assertEquals("Changed · attempt 1 spends 2 coins", review.nonceDetail)
        assertEquals("Coins", review.slotLabel, "The review calls 3 coins the same as the send's 2.")
        assertNull(review.changedLine, "The review says the recipient changed when it did not.")
    }

    @Test
    fun aSecondReplacementStartsFromTheLastAttemptAndNamesEveryAttempt() {
        val attempts = listOf(send(), replace())
        val view = BtcReplace.viewOf(attempts, BtcPendingFrames.replacement(), "Bitcoin Mainnet", fast = true, review = true, null, null, emptyList())
        assertEquals("Same as attempt 2", view.amountDetail)
        assertEquals("22 sat/vB · was 9 sat/vB", view.feeDetail)
        assertEquals("All 3 are signed. Only one can confirm. If an earlier attempt confirms first, this replacement is refused and costs nothing.", view.note)
        assertNull(view.noteAddress)
    }
}
