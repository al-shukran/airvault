package app.lumio.transactions

import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.transactions.AlgorandPendingFrames.cancel
import app.lumio.transactions.AlgorandPendingFrames.replacement
import app.lumio.transactions.AlgorandPendingFrames.send
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import org.junit.Test

/** The words of Replace Send of an Algorand send, word for word as the approved frames redit-algo and rreview-algo write them (#2764 T6). */
class AlgorandReplaceTest {
    private val friend = "MXQ4 3KBN 63OX X7N3 4XFV XRWA HZMO XMEC CLRR 3WY5 QRY5 BOO4 K3CQ EIKK EQ"

    @Test
    fun theReplacementAsItStartsReadsAsFrameReditAlgo() {
        val view = AlgorandPendingFrames.reditAlgo()
        assertEquals("Replace Your 18,000 ALGO Send", view.heading)
        assertEquals("The replacement uses your send's lease and rounds, so only one of the two can confirm. Change what you need.", view.intro)
        assertEquals(AlgorandPendingFrames.FRIEND, view.recipient)
        assertEquals("18,000 ALGO", view.amount)
        assertEquals("Same as attempt 1", view.amountDetail)
        assertEquals("0.01 ALGO", view.fee)
        assertEquals("Was 0.001 ALGO", view.feeDetail)
        assertEquals("Same Lease", view.slotLabel)
        assertEquals("K7f2 Qm9x …", view.nonce)
        assertEquals("Fixed: this is what makes it a replacement", view.nonceDetail)
        assertNull(view.network)
        assertNull(view.note)
        assertEquals(listOf("Can confirm until round 47,812,340."), view.attempts.map { it.line })
    }

    @Test
    fun theReviewOfAReplacementToLenaReadsAsFrameRreviewAlgo() {
        val view = AlgorandPendingFrames.rreviewAlgo()
        assertEquals("Replace Your Send with 18,000 ALGO to ", view.heading)
        assertNull(view.intro)
        assertEquals("Lena Park", view.recipientName)
        assertEquals("Address book", view.recipientLine)
        assertEquals("Changed · attempt 1 goes to $friend", view.changedLine)
        assertEquals("Same as attempt 1", view.amountDetail)
        assertEquals("0.01 ALGO", view.fee)
        assertEquals("Was 0.001 ALGO", view.feeDetail)
        assertEquals("K7f2 Qm9x …", view.nonce)
        assertEquals("Same as attempt 1", view.nonceDetail)
        assertEquals("Algorand Mainnet", view.network)
        assertEquals(
            "Both are signed. Only one can confirm. If attempt 1 confirms first, this replacement is refused and costs nothing, and 18,000 ALGO reaches $friend.",
            view.note,
        )
    }

    @Test
    fun aReplacementStartsFromTheLastAttemptThatIsNotACancel() {
        val second = AlgorandPendingFrames.attempt(AttemptKind.REPLACE, 1, "R".repeat(52), 4L, 10_000L, micro = 17_000_000_000L)
        val third = cancel().copy(index = 2)
        assertEquals(1, AlgorandReplace.baseOf(listOf(send(), second, third)))
        val view = AlgorandReplace.viewOf(
            listOf(send(), second, third), replacement(), "Algorand Mainnet", review = true, null, null, emptyList(),
        )
        assertEquals("Changed · attempt 2 sends 17,000 ALGO", view.amountDetail)
        assertEquals(
            "All 4 are signed. Only one can confirm. If an earlier attempt confirms first, this replacement is refused and costs nothing.",
            view.note,
        )
    }

    /** #3780: the review of a replacement carries the Base Units row its plan gives; the edit page shows none. */
    @Test
    fun theReviewOfAReplacementCarriesItsBaseUnits() {
        val base = replacement()
        val withUnits = AlgorandReplace.Replacement(
            recipient = base.recipient,
            amount = base.amount,
            symbol = base.symbol,
            decimals = base.decimals,
            assetId = base.assetId,
            fee = base.fee,
            slot = base.slot,
            baseUnits = "18000000000 base units",
        )
        val attempts = listOf(send())
        assertEquals("18000000000 base units", AlgorandReplace.viewOf(attempts, withUnits, "Algorand Mainnet", review = true, null, null, emptyList()).baseUnits)
        assertNull(AlgorandReplace.viewOf(attempts, withUnits, "Algorand Mainnet", review = false, null, null, emptyList()).baseUnits)
        assertNull(AlgorandPendingFrames.rreviewAlgo().baseUnits)
    }

    /** #4208: a symbol does not identify an asset, so the review of its replacement names it by its ID, as the first send's review does (#4179). */
    @Test
    fun theReviewOfAnAssetReplacementShowsTheAssetId() {
        val base = replacement()
        val asset = AlgorandReplace.Replacement(base.recipient, base.amount, "USDC", 6, "10458941", base.fee, base.slot)
        fun rows(review: Boolean, plan: AlgorandReplace.Replacement) =
            AlgorandReplace.viewOf(listOf(send()), plan, "Algorand Mainnet", review, null, null, emptyList()).tokenRows.map { it.label to it.value }

        assertEquals(listOf("Asset ID" to "10458941"), rows(true, asset))
        assertEquals(emptyList(), rows(false, asset))
        assertEquals(emptyList(), rows(true, base))
    }

    /** The page never calls a send with a new lease, or with other rounds, the same lease. */
    @Test
    fun aReplacementOutsideTheSendsLeaseOrRoundsIsRefused() {
        val attempts = listOf(send())
        val otherLease = AlgorandReplace.Replacement(
            AlgorandPendingFrames.FRIEND, replacement().amount, "ALGO", 6, null, replacement().fee,
            AttemptSlot.Algorand("11".repeat(32), AlgorandPendingFrames.FIRST_VALID, AlgorandPendingFrames.LAST_VALID),
        )
        assertFailsWith<IllegalArgumentException> { AlgorandReplace.viewOf(attempts, otherLease, "Algorand Mainnet", true, null, null, emptyList()) }
        val otherRounds = AlgorandReplace.Replacement(
            AlgorandPendingFrames.FRIEND, replacement().amount, "ALGO", 6, null, replacement().fee,
            AttemptSlot.Algorand(AlgorandPendingFrames.LEASE, AlgorandPendingFrames.FIRST_VALID + 1, AlgorandPendingFrames.LAST_VALID + 1),
        )
        assertFailsWith<IllegalArgumentException> { AlgorandReplace.viewOf(attempts, otherRounds, "Algorand Mainnet", true, null, null, emptyList()) }
    }

    @Test
    fun aSendWithNoLeaseHasNoReplacement() {
        assertFailsWith<IllegalArgumentException> { AlgorandReplace.baseOf(listOf(send(lease = null))) }
    }
}
