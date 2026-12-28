package app.lumio.transactions

import app.lumio.data.tx.AttemptKind
import app.lumio.transactions.SolanaPendingFrames.cancel
import app.lumio.transactions.SolanaPendingFrames.cancelledSol
import app.lumio.transactions.SolanaPendingFrames.lateSol
import app.lumio.transactions.SolanaPendingFrames.outcome
import app.lumio.transactions.SolanaPendingFrames.pendSol
import app.lumio.transactions.SolanaPendingFrames.rowOf
import app.lumio.transactions.SolanaPendingFrames.send
import app.lumio.transactions.SolanaPendingFrames.view
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import app.lumio.ui.send.namedWithAddress
import org.junit.Test

/** The words of Pending Send of a Solana send, word for word as the approved frames pend-sol, cancelled-sol and late-sol write them (#2764 T5). */
class SolanaPendingSendTest {
    private val from = namedWithAddress("Sol 0", SolanaPendingFrames.ME)

    private val noBreak = Char(0xA0)

    private fun short(row: PendingAttemptRow) = row.shortTxid.replace(noBreak, ' ')

    @Test
    fun aSolanaSendReadsAsFramePendSol() {
        val view = pendSol()
        assertEquals("Pending Send", view.title)
        assertEquals("Sending 2,400 SOL", view.heading)
        assertEquals("Not confirmed · sent 14:02, 2 min ago", view.status)
        assertEquals(SolanaPendingFrames.FRIEND, view.recipient)
        assertEquals(PendingNote(PendingNoteMark.CLOCK, "Sends from your nonce account do not expire, so this one can still land at any time."), view.note)
        val row = view.attempts.single()
        assertEquals("Attempt 1", row.title)
        assertNull(row.kind)
        assertEquals("Fee 0.0000059 SOL", row.fee)
        assertEquals("14:02", row.sent)
        assertEquals("5hJJ g5cg … 5wTG CZMj", short(row))
        assertEquals("Can land until an attempt uses the nonce.", row.line)
        assertEquals("Pending", row.tag)
        assertEquals(false, view.cancelling)
    }

    @Test
    fun aSendWithItsCancelOutSaysOnlyOneCanLandAndTheAmountStays() {
        val view = view(listOf(send(), cancel()))
        assertEquals("Cancelling Your Send", view.heading)
        assertEquals("Not confirmed · cancel sent 14:11", view.status)
        assertTrue(view.cancelling)
        assertEquals(
            "Both are signed and use the same nonce, so only one can land. If the cancel lands first, your 2,400 SOL stays in $from.",
            view.note?.text,
        )
        assertEquals(listOf("Your send", "Cancel"), view.attempts.map { it.kind })
        assertEquals(listOf("Fee 0.0000059 SOL", "Fee 0.000105 SOL"), view.attempts.map { it.fee })
        assertTrue(view.attempts.all { it.line == "Can land until an attempt uses the nonce." && it.tag == "Pending" })
    }

    @Test
    fun aLandedCancelReadsAsFrameCancelledSol() {
        val view = cancelledSol()
        assertEquals("Cancelled Send", view.title)
        assertEquals("Send Cancelled", view.heading)
        assertEquals("Cancel landed · 14:12", view.status)
        assertEquals(PendingOutcome.CANCELLED, view.outcome)
        assertEquals(
            listOf(
                PendingNote(
                    PendingNoteMark.CONFIRMED,
                    "Your cancel landed at 14:12, so your send to 4Nd1 aNST VAdH GB5B WaTN zFS8 oQ8z BiBN ggZY 6CEG DB4T can no longer land. The 2,400 SOL " +
                        "is still in $from. The cancel cost 0.000105 SOL.",
                    ownAddress = SolanaPendingFrames.ME,
                ),
            ),
            view.notes,
        )
        assertEquals(listOf("Your send", "Cancel"), view.attempts.map { it.kind })
        assertEquals(listOf("Fee 0.0000059 SOL", "Fee 0.000105 SOL"), view.attempts.map { it.fee })
        assertEquals(listOf("14:02", "14:11"), view.attempts.map { it.sent })
        assertEquals(listOf("5hJJ g5cg … 5wTG CZMj", "Xneu gZFN … NGxm gWJt"), view.attempts.map(::short))
        assertEquals(
            listOf("The cancel used the nonce. It can no longer land.", "In slot 301,447,912 at 14:12. This one won."),
            view.attempts.map { it.line },
        )
        assertEquals(listOf("Dropped", "Confirmed"), view.attempts.map { it.tag })
        assertEquals(listOf(AttemptMark.ENDED, AttemptMark.WON_WANTED), view.attempts.map { it.mark })
        assertEquals(cancel().txid, view.outcomeTxid)
    }

    @Test
    fun theCancelsCostIsWhatTheChainSaysItPaidAndUnsaidWhenItDoesNotSay() {
        // The cost comes from the landed transaction, never from the fee planned for it.
        val paid = outcome(listOf(send(), cancel()), rowOf(cancel(), 10L, fee = 5_000L))
        assertTrue(paid!!.notes.single().text.endsWith("The cancel cost 0.000005 SOL."))
        val unknown = outcome(listOf(send(), cancel()), rowOf(cancel(), 10L, fee = null))
        assertTrue(unknown!!.notes.single().text.endsWith("is still in $from."), "A cost is named that the chain did not give.")
    }

    /** The attempt that landed states the fee the chain says it paid, the cost its note names, never a second figure from the plan. */
    @Test
    fun theAttemptThatLandedStatesTheFeeTheChainSaysItPaid() {
        val paid = outcome(listOf(send(), cancel()), rowOf(cancel(), 10L, fee = 5_000L))!!
        assertEquals(listOf("Fee 0.0000059 SOL", "Fee 0.000005 SOL"), paid.attempts.map { it.fee })
        assertTrue(paid.notes.single().text.endsWith("The cancel cost 0.000005 SOL."))
        val late = outcome(listOf(send(), cancel()), rowOf(send(), 9L, fee = 6_000L))!!
        assertEquals(listOf("Fee 0.000006 SOL", "Fee 0.000105 SOL"), late.attempts.map { it.fee })
        // When the chain does not say, the row keeps the planned fee.
        val unknown = outcome(listOf(send(), cancel()), rowOf(cancel(), 10L, fee = null))!!
        assertEquals(listOf("Fee 0.0000059 SOL", "Fee 0.000105 SOL"), unknown.attempts.map { it.fee })
    }

    @Test
    fun aSendThatLandedBeforeItsCancelReadsAsFrameLateSol() {
        val view = lateSol()
        assertEquals("Confirmed Send", view.title)
        assertEquals("Sent 2,400 SOL", view.heading)
        assertEquals("Landed · 14:11", view.status)
        assertEquals(PendingOutcome.LATE, view.outcome)
        assertEquals(
            listOf(
                PendingNote(
                    PendingNoteMark.TOO_LATE,
                    "Your send landed at 14:11, just before the cancel. The cancel was refused and cost nothing. A landed send cannot be reversed.",
                    title = "The Cancel Came Too Late",
                ),
                PendingNote(
                    PendingNoteMark.HAND,
                    "Only whoever holds 4Nd1 aNST VAdH GB5B WaTN zFS8 oQ8z BiBN ggZY 6CEG DB4T can send the SOL back. If you know who that is, or it is an " +
                        "exchange's deposit address, contact them and give them the transaction ID.",
                    title = "What You Can Do Now",
                ),
            ),
            view.notes,
        )
        assertEquals(
            listOf("In slot 301,447,912 at 14:11. This one won.", "Your send used the nonce first. The cancel can no longer land."),
            view.attempts.map { it.line },
        )
        assertEquals(listOf("Confirmed", "Dropped"), view.attempts.map { it.tag })
        assertEquals(listOf(AttemptMark.WON_UNWANTED, AttemptMark.ENDED_UNWANTED), view.attempts.map { it.mark })
        assertEquals(send().txid, view.outcomeTxid)
    }

    @Test
    fun noOutcomeIsDrawnThatNoFrameDraws() {
        val attempts = listOf(send(), cancel())
        // Another transaction used the nonce (#3359): Pending Send says only that the send is no longer pending.
        assertNull(outcome(attempts, rowOf(send(), 9L).copy(signature = "other")), "An outcome for a transaction that is not an attempt.")
        assertNull(outcome(attempts, rowOf(cancel(), 10L, failed = true)), "A failed cancel shown as landed.")
        assertNull(outcome(attempts, rowOf(cancel(), 10L).copy(blockTimeS = null)), "A landing time made up.")
        // The send landed with no cancel out: no cancel came too late, so no frame says so.
        assertNull(outcome(listOf(send()), rowOf(send(), 9L)), "The cancel came too late, with no cancel.")
        // A replacement landed: no frame draws it.
        val replace = SolanaPendingFrames.attempt(AttemptKind.REPLACE, 1, "R".repeat(88), 5L, 100_000L)
        assertNull(outcome(listOf(send(), replace, cancel()), rowOf(replace, 9L)), "A landed replacement drawn as another outcome.")
    }

    @Test
    fun attemptsAtTwoNoncesAreRefused() {
        val other = SolanaPendingFrames.attempt(AttemptKind.CANCEL, 1, "C".repeat(88), 9L, 100_000L, nonce = "cd".repeat(32))
        assertFailsWith<IllegalArgumentException> { view(listOf(send(), other)) }
        assertFailsWith<IllegalArgumentException> { view(listOf(cancel())) }
    }

    /** #3678: a block time that cannot be held in milliseconds reads as the observed time, not as a time wrapped into 1969. */
    @Test
    fun aBlockTimeThatCannotBeInMillisecondsReadsAsTheObservedTime() {
        val observed = java.time.Instant.parse("2026-12-12T14:12:00Z").toEpochMilli()
        val view = requireNotNull(
            SolanaPendingSend.outcomeOf(
                listOf(send(), cancel()), rowOf(cancel(), 10L).copy(blockTimeS = Long.MAX_VALUE), ownName = "Sol 0", recipientName = null,
                recipientLine = null, zone = PendingSendFrames.utc, observedMs = observed,
            ),
        )
        assertEquals(PendingOutcome.CANCELLED, view.outcome)
        assertEquals("Cancel landed · 14:12", view.status)
    }
}
