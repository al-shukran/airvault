package app.lumio.transactions

import app.lensly.ui.components.groupAddress
import app.lumio.tokens.Token
import app.lumio.evm.PreparedSend
import app.lumio.EvmAmountFee
import app.lumio.data.tx.AttemptKind
import app.lumio.evm.SendPreparation
import app.lumio.send.cancel.EvmFee
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test

/** Replace Send of an EVM send (#2764 T3): the words of frames redit-eth and rreview-eth, the attempt it starts from, and the slot every send takes. */
class EvmReplaceTest {
    private val gwei = BigInteger.valueOf(1_000_000_000L)

    @Test
    fun theEditPageReadsAsFrameReditEth() {
        val view = ReplaceFrames.reditEth()
        assertEquals("Replace Your 4.85 ETH Send", view.heading)
        assertEquals("The replacement uses your send's nonce, 41, so only one of the two can confirm. Change what you need.", view.intro)
        assertEquals(PendingSendFrames.FRIEND, view.recipient)
        assertNull(view.recipientName)
        assertNull(view.changedLine)
        assertEquals("4.85 ETH", view.amount)
        assertEquals("Same as attempt 1", view.amountDetail)
        assertEquals("0.000294 ETH", view.fee)
        assertEquals("Fast · 14 gwei · was 2.4 gwei", view.feeDetail)
        assertEquals("Nonce 41", view.nonce)
        assertEquals("Fixed: this is what makes it a replacement", view.nonceDetail)
        assertNull(view.note)
        assertEquals("Already Sent · 1", EvmReplace.eyebrow(view.attempts.size))
        assertEquals(listOf("Attempt 1"), view.attempts.map { it.title })
        assertEquals("Waiting for a block.", view.attempts.single().line)
    }

    @Test
    fun theReviewReadsAsFrameRreviewEth() {
        val view = ReplaceFrames.rreviewEth()
        assertEquals("Replace Your Send with 4.85 ETH to ", view.heading)
        assertNull(view.intro)
        assertEquals("Lena Park", view.recipientName)
        assertEquals("Address book", view.recipientLine)
        assertEquals("Changed · attempt 1 goes to 0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2", view.changedLine)
        assertEquals("Same as attempt 1", view.amountDetail)
        assertEquals("At most · 14 gwei · was 2.4 gwei", view.feeDetail)
        assertEquals("Same as attempt 1", view.nonceDetail)
        assertEquals("Ethereum", view.network)
        assertEquals(
            "Both are signed. Only one can confirm. If attempt 1 confirms first, this replacement is refused and costs nothing, and 4.85 ETH reaches " +
                "0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2.",
            view.note,
        )
        assertEquals("Lensly shows this same address, amount and fee next.", EvmReplace.NEXT)
    }

    /** The review of a replacement names a custom token by its contract, as the first send's review does; a bundled token needs no row. */
    @Test
    fun theReviewOfAReplacementOfACustomTokenShowsItsContract() {
        val token = Token(1L, "0x6982508145454ce325ddbe47a25d4ec3d2311933", "PEPE", "Pepe", 18)
        val attempts = listOf(PendingSendFrames.send())
        val base = EvmReplace.baseOf(attempts)
        val send = ReplaceFrames.replacement().let {
            PreparedSend(
                it.chain, it.index, it.from, it.to, it.valueWei, it.nonce, it.gasLimit, it.maxFeePerGas, it.maxPriorityFeePerGas, it.balanceWei,
                token = token, sendId = it.sendId,
            )
        }
        fun viewOf(review: Boolean, bundled: List<Token>) =
            EvmReplace.viewOf(base, send, PendingSendFrames.ethereum, false, review, null, null, emptyList(), bundled)

        val rows = viewOf(review = true, bundled = emptyList()).tokenRows
        assertEquals(listOf("Token", "Contract", "Base Units"), rows.map { it.label })
        assertEquals(groupAddress(token.contract), rows[1].value)
        assertTrue(viewOf(review = false, bundled = emptyList()).tokenRows.isEmpty())
        assertTrue(viewOf(review = true, bundled = listOf(token)).tokenRows.isEmpty())
    }

    @Test
    fun aReplacementOfASendWithItsCancelOutStartsFromTheSendAndNamesNoTwo() {
        val attempts = listOf(PendingSendFrames.send(), PendingSendFrames.cancel())
        val base = EvmReplace.baseOf(attempts)
        assertEquals(0, base.place)
        val edit = EvmReplace.viewOf(base, ReplaceFrames.replacement(), PendingSendFrames.ethereum, true, false, null, null, emptyList())
        assertEquals("The replacement uses your send's nonce, 41, so only one of the attempts can confirm. Change what you need.", edit.intro)
        val review = EvmReplace.viewOf(base, ReplaceFrames.replacement(), PendingSendFrames.ethereum, false, true, null, null, emptyList())
        assertEquals("All 3 are signed. Only one can confirm. If an earlier attempt confirms first, this replacement is refused and costs nothing.", review.note)
        assertNull(review.noteAddress)
    }

    /**
     * PR #3403 review (lane B): another send of the account at the send's nonce is one more signed transaction there, so Replace Send names the attempts
     * and counts it, as the cancel does, and does not say "the two".
     */
    @Test
    fun anotherSendAtTheNonceMakesTheReplacementNameTheAttempts() {
        val own = PendingSendFrames.send()
        val other = own.copy(txid = "0x" + "cd".repeat(32), sendId = "other-send")
        val base = EvmReplace.baseOf(listOf(own), listOf(own, other))
        val edit = EvmReplace.viewOf(base, ReplaceFrames.replacement(), PendingSendFrames.ethereum, true, false, null, null, emptyList())
        assertEquals("The replacement uses your send's nonce, 41, so only one of the attempts can confirm. Change what you need.", edit.intro)
        val review = EvmReplace.viewOf(base, ReplaceFrames.replacement(), PendingSendFrames.ethereum, false, true, null, null, emptyList())
        assertEquals("All 3 are signed. Only one can confirm. If an earlier attempt confirms first, this replacement is refused and costs nothing.", review.note)
        assertNull(review.noteAddress)
    }

    @Test
    fun aReplacementStartsFromTheLastAttemptThatIsNotACancel() {
        val replaced = PendingSendFrames.send(txid = "0x" + "ab".repeat(32)).copy(index = 1, kind = AttemptKind.REPLACE, amount = BigInteger.TEN.pow(18))
        val base = EvmReplace.baseOf(listOf(PendingSendFrames.send(), replaced, PendingSendFrames.cancel()))
        assertEquals(1, base.place)
        val edit = EvmReplace.viewOf(base, ReplaceFrames.replacement(), PendingSendFrames.ethereum, false, false, null, null, emptyList())
        assertEquals("Replace Your 1 ETH Send", edit.heading)
        assertEquals("Changed · attempt 2 sends 1 ETH", edit.amountDetail)
        assertEquals("Set by you · 14 gwei · was 2.4 gwei", edit.feeDetail)
    }

    @Test
    fun attemptsThatAreNotOneSendInOneNonceAreRefused() {
        assertFailsWith<IllegalArgumentException> { EvmReplace.baseOf(emptyList()) }
        assertFailsWith<IllegalArgumentException> { EvmReplace.baseOf(listOf(PendingSendFrames.cancel())) }
        val other = PendingSendFrames.cancel().copy(slot = app.lumio.data.tx.AttemptSlot.Evm(42))
        assertFailsWith<IllegalArgumentException> { EvmReplace.baseOf(listOf(PendingSendFrames.send(), other)) }
    }

    /** PR #3392 review (lane A): a replacement pays more than every attempt of the account at the send's nonce on its network, and no other. */
    @Test
    fun aReplacementPaysMoreThanEveryAttemptOfTheAccountAtTheSendsNonce() {
        val own = PendingSendFrames.send()
        val other = own.copy(txid = "0x" + "cd".repeat(32), sendId = "other-send", maxFeePerGas = gwei * BigInteger.valueOf(30))
        val later = other.copy(txid = "0x" + "ce".repeat(32), slot = app.lumio.data.tx.AttemptSlot.Evm(42), maxFeePerGas = gwei * BigInteger.valueOf(90))
        val elsewhere = other.copy(txid = "0x" + "cf".repeat(32), chain = own.chain + "-other", maxFeePerGas = gwei * BigInteger.valueOf(90))
        val base = EvmReplace.baseOf(listOf(own), listOf(own, other, later, elsewhere))
        assertEquals(listOf(own, other), base.atNonce)
        assertEquals(BigInteger.valueOf(33_000_000_000L), EvmReplace.prefill(EvmFee(gwei, gwei), base.atNonce).maxFeePerGas)
    }

    @Test
    fun theFeeStartsAtFastRaisedToWhatAReplacementMustPay() {
        val attempts = listOf(PendingSendFrames.send())
        // Fast is above the least: it stands.
        assertEquals(EvmFee(gwei * BigInteger.valueOf(4), gwei * BigInteger.TWO), EvmReplace.prefill(EvmFee(gwei * BigInteger.valueOf(3), gwei), attempts))
        // Fast is below the least over the send (2.4 gwei and 1 gwei, each raised by a tenth): it is raised to it.
        val low = EvmReplace.prefill(EvmFee(gwei, BigInteger.valueOf(100_000_000L)), attempts)
        assertEquals(EvmFee(BigInteger.valueOf(2_640_000_000L), BigInteger.valueOf(1_100_000_000L)), low)
    }

    @Test
    fun everySendOfAReplacementTakesTheSendsNonceAndIdAndKeepsTheFeeTheOwnerApplies() {
        val fee = EvmAmountFee()
        fee.replacing = "frame-send" to EvmReplace.baseOf(listOf(PendingSendFrames.send()))
        val prepared = ReplaceFrames.replacement().withFees(50, BigInteger.valueOf(21_000L), gwei * BigInteger.valueOf(3), gwei)
        fee.onPrepared(SendPreparation.Ready(prepared))
        val started = checkNotNull(fee.edited)
        assertEquals(41, started.nonce)
        assertEquals("frame-send", started.sendId)
        assertEquals(gwei * BigInteger.valueOf(4), started.maxFeePerGas)
        assertTrue(fee.fast)

        fee.apply(started.withFees(50, started.gasLimit, gwei * BigInteger.valueOf(20), gwei * BigInteger.valueOf(3)))
        val applied = checkNotNull(fee.edited)
        assertEquals(41, applied.nonce)
        assertEquals("frame-send", applied.sendId)
        assertEquals(gwei * BigInteger.valueOf(20), applied.maxFeePerGas)
        assertFalse(fee.fast)
    }
}
