package app.lumio.transactions

import app.lumio.data.tx.AttemptKind
import app.lumio.transactions.SolanaPendingFrames.cancel
import app.lumio.transactions.SolanaPendingFrames.reditSol
import app.lumio.transactions.SolanaPendingFrames.replacement
import app.lumio.transactions.SolanaPendingFrames.rreviewSol
import app.lumio.transactions.SolanaPendingFrames.send
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import org.junit.Test

/** The words of Replace Send of a Solana send, word for word as the approved frames redit-sol and rreview-sol write them (#2764 T5). */
class SolanaReplaceTest {
    @Test
    fun theReplacementReadsAsFrameReditSol() {
        val view = reditSol()
        assertEquals("Replace Your 2,400 SOL Send", view.heading)
        assertEquals("The replacement uses the same nonce as your send, so only one of the two can land. Change what you need.", view.intro)
        assertEquals(SolanaPendingFrames.FRIEND, view.recipient)
        assertEquals("2,400 SOL", view.amount)
        assertEquals("Same as attempt 1", view.amountDetail)
        assertEquals("0.000105 SOL", view.fee)
        assertEquals("Priority fee 0.0001 SOL · was 0.0000009 SOL", view.feeDetail)
        assertEquals("Same Nonce", view.slotLabel)
        assertEquals("HnS1 8W5o … mQwT 3pZr", view.nonce)
        assertEquals("Fixed: this is what makes it a replacement", view.nonceDetail)
        assertNull(view.network)
        assertNull(view.note)
        assertEquals("Already Sent · 1", EvmReplace.eyebrow(view.attempts.size))
        assertEquals("Fee 0.0000059 SOL", view.attempts.single().fee)
        assertEquals("Can land until an attempt uses the nonce.", view.attempts.single().line)
    }

    @Test
    fun theReviewOfAReplacementToANewRecipientReadsAsFrameRreviewSol() {
        val view = rreviewSol()
        assertEquals("Replace Your Send with 2,400 SOL to ", view.heading)
        assertNull(view.intro)
        assertEquals("Lena Park", view.recipientName)
        assertEquals("Changed · attempt 1 goes to 4Nd1 aNST VAdH GB5B WaTN zFS8 oQ8z BiBN ggZY 6CEG DB4T", view.changedLine)
        assertEquals(SolanaPendingFrames.FRIEND, view.changedTo)
        assertEquals("Same as attempt 1", view.amountDetail)
        assertEquals("0.000105 SOL", view.fee)
        assertEquals("Priority fee 0.0001 SOL", view.feeDetail)
        assertEquals("HnS1 8W5o … mQwT 3pZr", view.nonce)
        assertEquals("Same as attempt 1", view.nonceDetail)
        assertEquals("Solana Mainnet", view.network)
        assertEquals(
            "Both are signed. Only one can land. If attempt 1 lands first, this replacement is refused and costs nothing, and 2,400 SOL reaches " +
                "4Nd1 aNST VAdH GB5B WaTN zFS8 oQ8z BiBN ggZY 6CEG DB4T.",
            view.note,
        )
        assertEquals(SolanaPendingFrames.FRIEND, view.noteAddress)
    }

    @Test
    fun aChangedAmountSaysWhatAttemptOneSentAndTheSameRecipientIsNotCalledChanged() {
        val attempts = listOf(send())
        val more = SolanaReplace.Replacement(
            SolanaPendingFrames.FRIEND, BigInteger.valueOf(2_500_000_000_000L), "SOL", 9, null, 5_000L, 0L,
            SolanaPendingFrames.NONCE_ACCOUNT, SolanaPendingFrames.NONCE,
        )
        val edit = SolanaReplace.viewOf(attempts, more, "Solana Mainnet", review = false, null, null, emptyList())
        assertEquals("Changed · attempt 1 sends 2,400 SOL", edit.amountDetail)
        assertEquals("Priority fee 0 SOL · was 0.0000009 SOL", edit.feeDetail)
        val review = SolanaReplace.viewOf(attempts, more, "Solana Mainnet", review = true, null, null, emptyList())
        assertNull(review.changedLine, "The review says the recipient changed when it did not.")
        // A token of the same amount in base units is not the same amount.
        val token = SolanaReplace.Replacement(
            SolanaPendingFrames.FRIEND, BigInteger.valueOf(2_400_000_000_000L), "USDC", 9, "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v", 5_000L, 0L,
            SolanaPendingFrames.NONCE_ACCOUNT, SolanaPendingFrames.NONCE,
        )
        assertEquals("Changed · attempt 1 sends 2,400 SOL", SolanaReplace.viewOf(attempts, token, "Solana Mainnet", false, null, null, emptyList()).amountDetail)
    }

    @Test
    fun aReplacementAtAnotherNonceIsNeverShownAsTheSameNonce() {
        val elsewhere = SolanaReplace.Replacement(
            SolanaPendingFrames.FRIEND, BigInteger.valueOf(2_400_000_000_000L), "SOL", 9, null, 5_000L, 100_000L,
            SolanaPendingFrames.NONCE_ACCOUNT, "cd".repeat(32),
        )
        assertFailsWith<IllegalArgumentException> { SolanaReplace.viewOf(listOf(send()), elsewhere, "Solana Mainnet", false, null, null, emptyList()) }
    }

    @Test
    fun aReplacementStartsFromTheLastAttemptThatIsNotACancelAndNamesEveryAttempt() {
        val replace = SolanaPendingFrames.attempt(AttemptKind.REPLACE, 1, "R".repeat(88), 5L, 100_000L, lamports = 2_000_000_000_000L)
        val attempts = listOf(send(), replace, cancel())
        assertEquals(1, SolanaReplace.baseOf(attempts))
        val view = SolanaReplace.viewOf(attempts, replacement(), "Solana Mainnet", review = true, null, null, emptyList())
        assertEquals("Changed · attempt 2 sends 2,000 SOL", view.amountDetail)
        assertEquals("Same as attempt 2", view.nonceDetail)
        assertEquals("All 4 are signed. Only one can land. If an earlier attempt lands first, this replacement is refused and costs nothing.", view.note)
        assertNull(view.noteAddress)
        val edit = SolanaReplace.viewOf(attempts, replacement(), "Solana Mainnet", review = false, null, null, emptyList())
        assertEquals("The replacement uses the same nonce as your send, so only one of the attempts can land. Change what you need.", edit.intro)
        assertEquals("Replace Your 2,000 SOL Send", edit.heading)
    }
}
