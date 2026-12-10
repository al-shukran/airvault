package app.lumio.transactions

import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.TxStatus
import app.lumio.transactions.BtcPendingFrames.historyBtc
import app.lumio.transactions.BtcPendingFrames.historyCancel
import app.lumio.transactions.BtcPendingFrames.lateBtc
import app.lumio.transactions.BtcPendingFrames.lateCancel
import app.lumio.transactions.BtcPendingFrames.outcome
import app.lumio.transactions.BtcPendingFrames.pendBtc
import app.lumio.transactions.BtcPendingFrames.replace
import app.lumio.transactions.BtcPendingFrames.rowOf
import app.lumio.transactions.BtcPendingFrames.send
import app.lumio.transactions.BtcPendingFrames.view
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test

/** The words of Pending Send of a Bitcoin send, word for word as the approved frames pend-btc, history-btc and late-btc write them (#2764 T4). */
class BtcPendingSendTest {
    private val noBreak = Char(0xA0)

    private fun short(row: PendingAttemptRow) = row.shortTxid.replace(noBreak, ' ')

    @Test
    fun aBitcoinSendReadsAsFramePendBtc() {
        val view = pendBtc()
        assertEquals("Pending Send", view.title)
        assertEquals("Sending 0.73 BTC", view.heading)
        assertEquals("Not confirmed · sent 14:02, 38 min ago", view.status)
        assertEquals(BtcPendingFrames.FRIEND, view.recipient)
        assertEquals(
            PendingNote(PendingNoteMark.CLOCK, "Its fee, 3 sat/vB, is below what blocks take now, about 18 sat/vB, so it can wait for hours or days."),
            view.note,
        )
        val row = view.attempts.single()
        assertEquals("Attempt 1", row.title)
        assertNull(row.kind)
        assertEquals("Fee 0.00000627 BTC · 3 sat/vB", row.fee)
        assertEquals("14:02", row.sent)
        assertEquals("3741 a8ce … b41b 1957", short(row))
        assertEquals("Waiting for a block.", row.line)
        assertEquals("Pending", row.tag)
        assertEquals(false, view.cancelling)
    }

    @Test
    fun theFeeNoteShowsOnlyWhileEveryAttemptPaysLessThanBlocksTake() {
        assertNull(view(listOf(send()), blocksRate = null).note, "A note with no read of what blocks take.")
        assertNull(view(listOf(send()), blocksRate = 3.0).note, "A note says 3 sat/vB is below about 3 sat/vB.")
        // The replacement pays 9 sat/vB: the note names the highest rate, and leaves once blocks take no more than it.
        assertEquals(
            "Its highest fee, 9 sat/vB, is below what blocks take now, about 18 sat/vB, so it can wait for hours or days.",
            view(listOf(send(), replace())).note?.text,
        )
        assertNull(view(listOf(send(), replace()), blocksRate = 8.5).note, "A note says the replacement's 9 sat/vB is below 8.5 sat/vB.")
    }

    @Test
    fun theFeeNoteNeverNamesTwoRatesThatReadTheSame() {
        // 3.04 sat/vB reads "about 3 sat/vB": a note would say the send's 3 sat/vB is below about 3 sat/vB.
        assertNull(BtcPendingSend.feeNote(listOf(send()), 3.04), "A note says 3 sat/vB is below about 3 sat/vB.")
        assertNull(view(listOf(send()), blocksRate = 3.04).note, "Pending Send says 3 sat/vB is below about 3 sat/vB.")
        assertEquals(
            "Its fee, 3 sat/vB, is below what blocks take now, about 3.1 sat/vB, so it can wait for hours or days.",
            BtcPendingSend.feeNote(listOf(send()), 3.05)?.text,
        )
    }

    @Test
    fun aSendWithItsCancelOutSaysTheCoinsComeBackLessTheCancelsFee() {
        val view = view(listOf(send(), lateCancel()))
        assertEquals("Cancelling Your Send", view.heading)
        assertEquals("Not confirmed · cancel sent 14:11", view.status)
        assertTrue(view.cancelling)
        assertEquals(
            "Both are signed and spend the same coins, so only one can confirm. If the cancel confirms first, the coins come back to Savings, less the " +
                "cancel's fee.",
            view.note?.text,
        )
        assertEquals(listOf("Your send", "Cancel"), view.attempts.map { it.kind })
        assertTrue(view.attempts.all { it.line == "Can confirm until an attempt uses the coins." && it.tag == "Pending" })
    }

    @Test
    fun aConfirmedCancelAfterAReplacementReadsAsFrameHistoryBtc() {
        val view = historyBtc()
        assertEquals("Cancelled Send", view.title)
        assertEquals("Send Cancelled", view.heading)
        assertEquals("Cancel confirmed · 15:06", view.status)
        assertEquals(PendingOutcome.CANCELLED, view.outcome)
        assertEquals(
            listOf(
                PendingNote(
                    PendingNoteMark.CONFIRMED,
                    "The cancel, attempt 3, confirmed at 15:06. Attempts 1 and 2 can no longer confirm, and their fees were never paid. 0.74995728 BTC is " +
                        "back in Savings: both coins, less the cancel's fee of 0.00004272 BTC.",
                ),
            ),
            view.notes,
        )
        assertEquals(listOf("Your send", "Replace", "Cancel"), view.attempts.map { it.kind })
        assertEquals(
            listOf("Fee 0.00000627 BTC · 3 sat/vB", "Fee 0.00001881 BTC · 9 sat/vB", "Fee 0.00004272 BTC · 24 sat/vB"),
            view.attempts.map { it.fee },
        )
        assertEquals(listOf("14:02", "14:31", "14:48"), view.attempts.map { it.sent })
        assertEquals(listOf("3741 a8ce … b41b 1957", "7af6 4153 … aa17 4e87", "9e35 f2cc … d399 14f3"), view.attempts.map(::short))
        assertEquals(
            listOf("Attempt 2 took its place.", "Attempt 3 took its place.", "In block 874,302 at 15:06. This one won."),
            view.attempts.map { it.line },
        )
        assertEquals(listOf("Replaced", "Replaced", "Confirmed"), view.attempts.map { it.tag })
        assertEquals(listOf(AttemptMark.ENDED, AttemptMark.ENDED, AttemptMark.WON_WANTED), view.attempts.map { it.mark })
        assertEquals(historyCancel().txid, view.outcomeTxid)
    }

    @Test
    fun aSendThatConfirmedBeforeItsCancelReadsAsFrameLateBtc() {
        val view = lateBtc()
        assertEquals("Confirmed Send", view.title)
        assertEquals("Sent 0.73 BTC", view.heading)
        assertEquals("Confirmed · 14:11", view.status)
        assertEquals(
            listOf(
                PendingNote(
                    PendingNoteMark.TOO_LATE,
                    "Your send confirmed at 14:11, just before the cancel. The cancel was refused and cost nothing. A confirmed send cannot be reversed.",
                    title = "The Cancel Came Too Late",
                ),
                PendingNote(
                    PendingNoteMark.HAND,
                    "Only whoever holds bc1q xy2k gdyg jrsq tzq2 n0yr f249 3p83 kkfj hx0w lh can send the BTC back. If you know who that is, or it is an " +
                        "exchange's deposit address, contact them and give them the transaction ID.",
                    title = "What You Can Do Now",
                ),
            ),
            view.notes,
        )
        assertEquals(listOf("Fee 0.00000627 BTC · 3 sat/vB", "Fee 0.00003916 BTC · 22 sat/vB"), view.attempts.map { it.fee })
        assertEquals(
            listOf("In block 874,302 at 14:11. This one won.", "Your send used the coins first. The cancel can no longer confirm."),
            view.attempts.map { it.line },
        )
        assertEquals(listOf("Confirmed", "Dropped"), view.attempts.map { it.tag })
        assertEquals(listOf(AttemptMark.WON_UNWANTED, AttemptMark.ENDED_UNWANTED), view.attempts.map { it.mark })
        assertEquals(send().txid, view.outcomeTxid)
    }

    @Test
    fun aCancelAfterTheSendAloneNamesTheOneAttemptAndItsFee() {
        val note = outcome(listOf(send(), lateCancel()), rowOf(lateCancel(), 10L))?.notes?.single()?.text
        assertEquals(
            "The cancel, attempt 2, confirmed at 14:12. Attempt 1 can no longer confirm, and its fee was never paid. 0.74996084 BTC is back in Savings: " +
                "both coins, less the cancel's fee of 0.00003916 BTC.",
            note,
        )
    }

    @Test
    fun noFrameDrawsAReplacementThatConfirmedOrARowNotConfirmed() {
        assertNull(outcome(listOf(send(), replace()), rowOf(replace(), 40L)), "A confirmed replacement shows an outcome no frame draws.")
        assertNull(outcome(listOf(send(), replace()), rowOf(send(), 40L)), "A send confirmed with no cancel out shows the too-late outcome.")
        assertNull(outcome(listOf(send(), lateCancel()), rowOf(lateCancel(), 10L, TxStatus.FAILED)), "A row not confirmed shows an outcome.")
        assertNull(outcome(listOf(send()), rowOf(replace(), 40L)), "A row of another transaction shows an outcome.")
    }

    @Test
    fun attemptsOfAnotherSendOrChainAreRefused() {
        assertFailsWith<IllegalArgumentException> { view(listOf(replace())) }
        assertFailsWith<IllegalArgumentException> { view(listOf(send(), replace().copy(sendId = "another-send"))) }
        assertFailsWith<IllegalArgumentException> { view(listOf(send().copy(kind = AttemptKind.SEND, slot = app.lumio.data.tx.AttemptSlot.Evm(41)))) }
    }

    @Test
    fun hiddenAmountsAreMasked() {
        val view = BtcPendingSend.viewOf(listOf(send()), "Savings", null, null, null, BtcPendingFrames.SENT_MS, PendingSendFrames.utc, hidden = true)
        assertEquals("Sending •••••• BTC", view.heading)
    }
}
