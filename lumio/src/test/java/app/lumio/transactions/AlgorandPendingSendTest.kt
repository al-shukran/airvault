package app.lumio.transactions

import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.TxStatus
import app.lumio.transactions.AlgorandPendingFrames.cancel
import app.lumio.transactions.AlgorandPendingFrames.cancelledAlgo
import app.lumio.transactions.AlgorandPendingFrames.lateAlgo
import app.lumio.transactions.AlgorandPendingFrames.outcome
import app.lumio.transactions.AlgorandPendingFrames.pendAlgo
import app.lumio.transactions.AlgorandPendingFrames.pendAlgoNoLease
import app.lumio.transactions.AlgorandPendingFrames.rowOf
import app.lumio.transactions.AlgorandPendingFrames.send
import app.lumio.transactions.AlgorandPendingFrames.view
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import app.lumio.ui.send.namedWithAddress
import org.junit.Test

/**
 * The words of Pending Send of an Algorand send, word for word as the approved frames pend-algo, pend-algo-nolease, cancelled-algo and late-algo write
 * them (#2764 T6).
 */
class AlgorandPendingSendTest {
    private val from = namedWithAddress("Algo 0", AlgorandPendingFrames.ME)

    private val noBreak = Char(0xA0)
    private val friend = "MXQ4 3KBN 63OX X7N3 4XFV XRWA HZMO XMEC CLRR 3WY5 QRY5 BOO4 K3CQ EIKK EQ"

    private fun short(row: PendingAttemptRow) = row.shortTxid.replace(noBreak, ' ')

    @Test
    fun anAlgorandSendReadsAsFramePendAlgo() {
        val view = pendAlgo()
        assertEquals("Pending Send", view.title)
        assertEquals("Sending 18,000 ALGO", view.heading)
        assertEquals("Not confirmed · sent 14:02, 16 min ago", view.status)
        assertEquals(AlgorandPendingFrames.FRIEND, view.recipient)
        assertEquals(
            PendingNote(PendingNoteMark.CLOCK, "It can confirm until round 47,812,340, about 31 min from now. After that round it can never confirm."),
            view.note,
        )
        val row = view.attempts.single()
        assertEquals("Attempt 1", row.title)
        assertNull(row.kind)
        assertEquals("Fee 0.001 ALGO", row.fee)
        assertEquals("14:02", row.sent)
        assertEquals("OTF4 BGPR … 7YFY NXWF", short(row))
        assertEquals("Can confirm until round 47,812,340.", row.line)
        assertEquals("Pending", row.tag)
        assertEquals(false, view.cancelling)
    }

    @Test
    fun aSendWithNoLeaseReadsAsFramePendAlgoNoLease() {
        val view = pendAlgoNoLease()
        assertEquals("Sending 18,000 ALGO", view.heading)
        assertEquals(
            "This send was made before Lumio added a lease to its Algorand sends, so it cannot be cancelled or replaced. It can confirm until round " +
                "47,812,340, about 31 min from now. After that round it can never confirm.",
            view.note?.text,
        )
        assertEquals("Can confirm until round 47,812,340.", view.attempts.single().line)
    }

    @Test
    fun theMinutesLeftAreAtLeastOne() {
        val view = AlgorandPendingSend.viewOf(listOf(send()), "Algo 0", null, null, AlgorandPendingFrames.SENT_MS, AlgorandPendingFrames.LAST_VALID - 1L)
        assertTrue(view.note!!.text.contains("about 1 min from now"), view.note!!.text)
    }

    @Test
    fun aSendWithItsCancelOutSaysOnlyOneCanConfirmAndTheAmountStays() {
        val view = view(listOf(send(), cancel()))
        assertEquals("Cancelling Your Send", view.heading)
        assertEquals("Not confirmed · cancel sent 14:11", view.status)
        assertTrue(view.cancelling)
        assertEquals(
            "Both are signed and use the same lease, so only one can confirm, until round 47,812,340. If the cancel confirms first, your 18,000 ALGO " +
                "stays in $from.",
            view.note?.text,
        )
        assertEquals(listOf("Your send", "Cancel"), view.attempts.map { it.kind })
        assertEquals(listOf("Fee 0.001 ALGO", "Fee 0.01 ALGO"), view.attempts.map { it.fee })
        assertTrue(view.attempts.all { it.line == "Can confirm until round 47,812,340." && it.tag == "Pending" })
    }

    @Test
    fun aSendWithAReplacementSaysOnlyOneOfTheAttemptsCanConfirm() {
        val replacement = AlgorandPendingFrames.attempt(AttemptKind.REPLACE, 1, AlgorandPendingFrames.CANCEL_TXID, 5L, 10_000L)
        val view = view(listOf(send(), replacement))
        assertEquals("Not confirmed · first sent 14:02, 16 min ago", view.status)
        assertEquals(
            "Only one of these attempts can confirm, until round 47,812,340, about 31 min from now. After that round none of them can confirm.",
            view.note?.text,
        )
        assertEquals(listOf("Your send", "Replace"), view.attempts.map { it.kind })
    }

    @Test
    fun aConfirmedCancelReadsAsFrameCancelledAlgo() {
        val view = cancelledAlgo()
        assertEquals("Cancelled Send", view.title)
        assertEquals("Send Cancelled", view.heading)
        assertEquals("Cancel confirmed · 14:12", view.status)
        assertEquals(PendingOutcome.CANCELLED, view.outcome)
        assertEquals(
            listOf(
                PendingNote(
                    PendingNoteMark.CONFIRMED,
                    "Your cancel confirmed at 14:12, so your send to $friend can no longer confirm. The 18,000 ALGO is still in $from. The cancel cost 0.01 ALGO.",
                    ownAddress = AlgorandPendingFrames.ME,
                ),
            ),
            view.notes,
        )
        assertEquals(listOf("Your send", "Cancel"), view.attempts.map { it.kind })
        assertEquals(listOf("Fee 0.001 ALGO", "Fee 0.01 ALGO"), view.attempts.map { it.fee })
        assertEquals(listOf("14:02", "14:11"), view.attempts.map { it.sent })
        assertEquals(listOf("OTF4 BGPR … 7YFY NXWF", "2KIN D6F5 … N47Z 7LKL"), view.attempts.map(::short))
        assertEquals(
            listOf("The cancel used the lease. It can no longer confirm.", "In round 47,811,766 at 14:12. This one won."),
            view.attempts.map { it.line },
        )
        assertEquals(listOf("Replaced", "Confirmed"), view.attempts.map { it.tag })
        assertEquals(listOf(AttemptMark.ENDED, AttemptMark.WON_WANTED), view.attempts.map { it.mark })
        assertEquals(cancel().txid, view.outcomeTxid)
    }

    @Test
    fun aSendThatConfirmedBeforeItsCancelReadsAsFrameLateAlgo() {
        val view = lateAlgo()
        assertEquals("Confirmed Send", view.title)
        assertEquals("Sent 18,000 ALGO", view.heading)
        assertEquals("Confirmed · 14:11", view.status)
        assertEquals(PendingOutcome.LATE, view.outcome)
        assertEquals(
            listOf("In round 47,811,766 at 14:11. This one won.", "Your send used the lease first. The cancel can no longer confirm."),
            view.attempts.map { it.line },
        )
        assertEquals(listOf("Confirmed", "Dropped"), view.attempts.map { it.tag })
        assertEquals(listOf(AttemptMark.WON_UNWANTED, AttemptMark.ENDED_UNWANTED), view.attempts.map { it.mark })
        assertEquals(listOf("Fee 0.001 ALGO", "Fee 0.01 ALGO"), view.attempts.map { it.fee })
        assertEquals("The Cancel Came Too Late", view.notes.first().title)
        assertTrue(view.notes.last().text.contains("can send the ALGO back"), view.notes.last().text)
    }

    /** The attempt that confirmed states the fee the history says it paid, the cost its note names, never a second figure from the plan. */
    @Test
    fun theAttemptThatConfirmedStatesTheFeeTheHistorySaysItPaid() {
        val paid = outcome(listOf(send(), cancel()), rowOf(cancel(), 10L, fee = 2_000L))!!
        assertEquals(listOf("Fee 0.001 ALGO", "Fee 0.002 ALGO"), paid.attempts.map { it.fee })
        assertTrue(paid.notes.single().text.endsWith("The cancel cost 0.002 ALGO."))
        val unknown = outcome(listOf(send(), cancel()), rowOf(cancel(), 10L, fee = null))!!
        assertEquals(listOf("Fee 0.001 ALGO", "Fee 0.01 ALGO"), unknown.attempts.map { it.fee })
        assertTrue(unknown.notes.single().text.endsWith("is still in $from."), "A cost is named that the history did not give.")
    }

    /** No frame draws these, so the transaction's own page opens in their place: never an outcome read from a row that does not say it. */
    @Test
    fun noOutcomeIsReadFromARowThatIsNotAConfirmedAttemptInARound() {
        val attempts = listOf(send(), cancel())
        assertNull(outcome(attempts, rowOf(cancel(), 10L, round = null)), "A row with no round is read as confirmed in one.")
        assertNull(outcome(attempts, rowOf(cancel(), 10L, status = TxStatus.PENDING)), "A pending row is read as an outcome.")
        assertNull(outcome(attempts, rowOf(cancel(), 10L).copy(hash = "OTHER")), "Another transaction is read as an attempt of the send.")
        assertNull(outcome(listOf(send()), rowOf(send(), 9L)), "A send that confirmed with no cancel out is drawn as an outcome.")
    }

    @Test
    fun attemptsThatAreNotOneSendInOneLeaseAreRefused() {
        assertFailsWith<IllegalArgumentException> { view(emptyList()) }
        assertFailsWith<IllegalArgumentException> { view(listOf(cancel())) }
        val other = AlgorandPendingFrames.attempt(AttemptKind.CANCEL, 1, AlgorandPendingFrames.CANCEL_TXID, 9L, 10_000L, lease = "11".repeat(32))
        assertFailsWith<IllegalArgumentException> { view(listOf(send(), other)) }
        assertFailsWith<IllegalArgumentException> { view(listOf(send(), cancel().copy(sendId = "another"))) }
    }
}
