package app.lumio.transactions

import app.lumio.transactions.PendingSendFrames.CANCEL_MS
import app.lumio.transactions.PendingSendFrames.cancel
import app.lumio.transactions.PendingSendFrames.cancellingEth
import app.lumio.transactions.PendingSendFrames.pendEth
import app.lumio.transactions.PendingSendFrames.pendUsdc
import app.lumio.transactions.PendingSendFrames.send
import app.lumio.transactions.PendingSendFrames.view
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.TxStatus
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import app.lumio.ui.send.namedWithAddress
import org.junit.Test

/** The words of Pending Send of an EVM send, word for word as the approved frames pend-eth, pend-usdc and cancelling-eth write them (#2764 T1, #2805 T6). */
class PendingSendTest {
    private val from = namedWithAddress("PulsarNova", PendingSendFrames.ME)

    private val noBreak = Char(0xA0)

    private fun short(row: PendingAttemptRow) = row.shortTxid.replace(noBreak, ' ')

    @Test
    fun anEthSendReadsAsFramePendEth() {
        val view = pendEth()
        assertEquals("Sending 4.85 ETH", view.heading)
        assertEquals("Not confirmed · sent 14:02, 9 min ago", view.status)
        assertEquals(PendingSendFrames.FRIEND, view.recipient)
        assertNull(view.recipientName)
        assertEquals(
            PendingNote(PendingNoteMark.CLOCK, "Its max fee, 2.4 gwei, is below what blocks take now, about 6.8 gwei, so it can wait for a long time."),
            view.note,
        )
        val row = view.attempts.single()
        assertEquals("Attempt 1", row.title)
        assertNull(row.kind)
        assertEquals("Max fee 0.0000504 ETH · 2.4 gwei", row.fee)
        assertEquals("14:02", row.sent)
        assertEquals("0x9c68 9365 … dba9 957f", short(row))
        assertEquals("Waiting for a block.", row.line)
        assertEquals("Pending", row.tag)
        assertEquals(false, view.cancelling)
        assertEquals("Attempts, Oldest First · 1", EvmPendingSend.eyebrow(view.attempts.size))
    }

    @Test
    fun aTokenSendReadsAsFramePendUsdc() {
        val view = pendUsdc()
        assertEquals("Sending 25,000 USDC", view.heading)
        assertEquals("Max fee 0.000156 ETH · 2.4 gwei", view.attempts.single().fee)
        assertEquals("0x5432 a4af … ca93 2845", short(view.attempts.single()))
    }

    @Test
    fun aSendWithItsCancelOutReadsAsFrameCancellingEth() {
        val view = cancellingEth()
        assertEquals("Cancelling Your Send", view.heading)
        assertEquals("Not confirmed · cancel sent 14:11", view.status)
        assertEquals(
            PendingNote(
                PendingNoteMark.INFO,
                "Both are signed and use nonce 41, so only one can confirm. If the cancel confirms first, your 4.85 ETH stays in $from.",
                ownAddress = PendingSendFrames.ME,
            ),
            view.note,
        )
        val (first, second) = view.attempts
        assertEquals(listOf("Attempt 1", "Your send"), listOf(first.title, first.kind))
        assertEquals(listOf("Attempt 2", "Cancel"), listOf(second.title, second.kind))
        assertEquals("Max fee 0.000294 ETH · 14 gwei", second.fee)
        assertEquals("14:11", second.sent)
        assertEquals("0x3fd4 6b7f … 468c d017", short(second))
        assertEquals(List(2) { "Can confirm until an attempt uses nonce 41." }, view.attempts.map { it.line })
        assertEquals(true, view.cancelling)
    }

    @Test
    fun theFeeNoteShowsOnlyWhileBlocksTakeMoreThanEveryAttemptsCap() {
        assertNull(view(listOf(send()), blocksTake = BigInteger.valueOf(2_400_000_000L)).note)
        assertNull(view(listOf(send()), blocksTake = BigInteger.valueOf(1_000_000_000L)).note)
        assertNull(view(listOf(send()), blocksTake = null).note)
        val replaced = send().copy(index = 1, kind = AttemptKind.REPLACE, maxFeePerGas = BigInteger.valueOf(9_000_000_000L), sentAtMs = PendingSendFrames.CANCEL_MS)
        assertNull(view(listOf(send(), replaced)).note)
    }

    @Test
    fun aReplacementIsNamedAndTheStatusCountsFromTheFirstSend() {
        val replaced = send().copy(index = 1, kind = AttemptKind.REPLACE, txid = "0xab", sentAtMs = PendingSendFrames.CANCEL_MS)
        val view = view(listOf(send(), replaced))
        assertEquals("Sending 4.85 ETH", view.heading)
        assertEquals("Not confirmed · first sent 14:02, 9 min ago", view.status)
        assertEquals(listOf("Your send", "Replace"), view.attempts.map { it.kind })
    }

    /**
     * #3773: Replace Send can change the amount and the recipient, so the hero describes the newest attempt that carries the send's terms, not the first;
     * a cancel or a revoke after it does not take its place.
     */
    @Test
    fun afterAReplacementTheHeroDescribesTheReplacement() {
        val replaced = send().copy(
            index = 1, kind = AttemptKind.REPLACE, txid = "0xab", amount = BigInteger.TEN.pow(17), recipient = PendingSendFrames.ME, sentAtMs = CANCEL_MS,
        )
        val view = view(listOf(send(), replaced))
        assertEquals("Sending 0.1 ETH", view.heading)
        assertEquals(PendingSendFrames.ME, view.recipient)
        assertEquals(
            "3 attempts are signed and use nonce 41, so only one can confirm. If a cancel confirms first, your 0.1 ETH stays in $from.",
            view(listOf(send(), replaced, cancel().copy(index = 2, txid = "0xcd"))).note?.text,
        )
        val revoke = replaced.copy(index = 2, kind = AttemptKind.REVOKE, txid = "0xef", amount = BigInteger.ZERO, recipient = PendingSendFrames.FRIEND)
        assertEquals(PendingSendFrames.ME, view(listOf(send(), replaced, revoke)).recipient)
    }

    @Test
    fun moreThanTwoAttemptsWithACancelAreCounted() {
        val second = cancel().copy(index = 2, txid = "0xcd")
        assertEquals(
            "3 attempts are signed and use nonce 41, so only one can confirm. If a cancel confirms first, your 4.85 ETH stays in $from.",
            view(listOf(send(), cancel(), second)).note?.text,
        )
    }

    @Test
    fun attemptsThatAreNotOneSendInOneNonceAreRefused() {
        assertFailsWith<IllegalArgumentException> { view(emptyList()) }
        assertFailsWith<IllegalArgumentException> { view(listOf(cancel())) }
        assertFailsWith<IllegalArgumentException> { view(listOf(send(), cancel().copy(slot = AttemptSlot.Evm(42)))) }
        assertFailsWith<IllegalArgumentException> { view(listOf(send(), cancel().copy(sendId = "other"))) }
        assertFailsWith<IllegalArgumentException> { view(listOf(send().copy(amount = null))) }
    }

    @Test
    fun theFeeNoteNeverNamesTwoFeesThatReadTheSame() {
        // The send's max fee is 2.4 gwei; 2.44 gwei reads "about 2.4 gwei", so a note would say 2.4 gwei is below about 2.4 gwei.
        assertNull(EvmPendingSend.feeNote(listOf(send()), BigInteger.valueOf(2_440_000_000L)), "A note says 2.4 gwei is below about 2.4 gwei.")
        assertEquals(
            "Its max fee, 2.4 gwei, is below what blocks take now, about 2.5 gwei, so it can wait for a long time.",
            EvmPendingSend.feeNote(listOf(send()), BigInteger.valueOf(2_450_000_000L))?.text,
        )
    }

    @Test
    fun ageAndAboutGweiRead() {
        assertEquals("less than 1 min ago", EvmPendingSend.ageOf(59_000L))
        assertEquals("9 min ago", EvmPendingSend.ageOf(9 * 60_000L))
        assertEquals("2 h ago", EvmPendingSend.ageOf(120 * 60_000L))
        assertEquals("1 h 51 min ago", EvmPendingSend.ageOf(111 * 60_000L))
        assertEquals("less than 1 min ago", EvmPendingSend.ageOf(-5_000L))
        assertEquals("6.8", EvmPendingSend.aboutGwei(BigInteger.valueOf(6_812_345_678L)))
        assertEquals("14", EvmPendingSend.aboutGwei(BigInteger.valueOf(14_300_000_000L)))
        assertEquals("140", EvmPendingSend.aboutGwei(BigInteger.valueOf(140_000_000_000L)))
        assertEquals("0.012", EvmPendingSend.aboutGwei(BigInteger.valueOf(12_300_000L)))
    }

    @Test
    fun aCancelThatConfirmedReadsAsFrameCancelledEth() {
        val view = PendingSendFrames.cancelledEth()
        assertEquals("Cancelled Send", view.title)
        assertEquals(PendingOutcome.CANCELLED, view.outcome)
        assertEquals("Send Cancelled", view.heading)
        assertEquals("Cancel confirmed · 14:12", view.status)
        assertNull(view.note)
        assertEquals(
            listOf(
                PendingNote(
                    PendingNoteMark.CONFIRMED,
                    "Your cancel confirmed at 14:12, so your send to 0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2 can no longer confirm. " +
                        "The 4.85 ETH is still in $from. The cancel cost 0.000189 ETH.",
                    ownAddress = PendingSendFrames.ME,
                ),
            ),
            view.notes.map { it.copy(text = it.text.replace(noBreak, ' ')) },
        )
        val (sent, cancelled) = view.attempts
        assertEquals(listOf("Attempt 1", "Your send", "Max fee 0.0000504 ETH · 2.4 gwei", "14:02"), listOf(sent.title, sent.kind, sent.fee, sent.sent))
        assertEquals("0x9c68 9365 … dba9 957f", short(sent))
        assertEquals("The cancel used nonce 41. It can no longer confirm.", sent.line)
        assertEquals("Replaced", sent.tag)
        assertEquals(AttemptMark.ENDED, sent.mark)
        assertEquals(listOf("Attempt 2", "Cancel", "Max fee 0.000294 ETH · 14 gwei", "14:11"), listOf(cancelled.title, cancelled.kind, cancelled.fee, cancelled.sent))
        assertEquals("0x3fd4 6b7f … 468c d017", short(cancelled))
        assertEquals("In block 21,404,117 at 14:12. This one won.", cancelled.line)
        assertEquals("Confirmed", cancelled.tag)
        assertEquals(AttemptMark.WON_WANTED, cancelled.mark)
        assertEquals(cancel().txid, view.outcomeTxid)
        assertFalse(view.cancelling)
    }

    @Test
    fun aSendThatConfirmedBeforeItsCancelReadsAsFrameLateEth() {
        val view = PendingSendFrames.lateEth()
        assertEquals("Confirmed Send", view.title)
        assertEquals(PendingOutcome.LATE, view.outcome)
        assertEquals("Sent 4.85 ETH", view.heading)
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
                    "Only whoever holds 0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2 can send the ETH back. If you know who that is, or it is an " +
                        "exchange's deposit address, contact them and give them the transaction ID.",
                    title = "What You Can Do Now",
                ),
            ),
            view.notes.map { it.copy(text = it.text.replace(noBreak, ' ')) },
        )
        val (sent, cancelled) = view.attempts
        assertEquals("In block 21,404,117 at 14:11. This one won.", sent.line)
        assertEquals("Confirmed", sent.tag)
        assertEquals(AttemptMark.WON_UNWANTED, sent.mark)
        assertEquals("Your send used nonce 41 first. The cancel can no longer confirm.", cancelled.line)
        assertEquals("Dropped", cancelled.tag)
        assertEquals(AttemptMark.ENDED_UNWANTED, cancelled.mark)
        assertEquals(send().txid, view.outcomeTxid)
    }

    @Test
    fun aCaseNoFrameDrawsHasNoOutcomeSoTheTransactionPageOpens() {
        val sendAndCancel = listOf(send(), cancel())
        // A failed transaction, a send with no cancel out, a replacement, and a row that is no attempt of the send.
        assertNull(PendingSendFrames.outcome(sendAndCancel, PendingSendFrames.rowOf(cancel(), CANCEL_MS, status = TxStatus.FAILED)))
        assertNull(PendingSendFrames.outcome(listOf(send()), PendingSendFrames.rowOf(send(), CANCEL_MS)))
        val replace = cancel().copy(kind = AttemptKind.REPLACE)
        assertNull(PendingSendFrames.outcome(listOf(send(), replace), PendingSendFrames.rowOf(replace, CANCEL_MS)))
        assertNull(PendingSendFrames.outcome(sendAndCancel, PendingSendFrames.rowOf(send().copy(txid = "0x" + "77".repeat(32)), CANCEL_MS)))
    }

    @Test
    fun withNoFeeOrBlockOnFileTheOutcomeStatesNeither() {
        val view = assertNotNull(PendingSendFrames.outcome(listOf(send(), cancel()), PendingSendFrames.rowOf(cancel(), CANCEL_MS, fee = null, block = null)))
        assertEquals(
            "Your cancel confirmed at 14:11, so your send to 0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2 can no longer confirm. " +
                "The 4.85 ETH is still in $from.",
            view.notes.single().text.replace(noBreak, ' '),
        )
        assertEquals("Confirmed at 14:11. This one won.", view.attempts[1].line)
    }

    @Test
    fun withTwoCancelsTheLinesNameAttemptsByNumber() {
        val second = cancel().copy(index = 2, txid = "0x" + "44".repeat(32))
        val attempts = listOf(send(), cancel(), second)
        val cancelled = assertNotNull(PendingSendFrames.outcome(attempts, PendingSendFrames.rowOf(second, CANCEL_MS)))
        assertEquals(listOf("Attempt 3 used nonce 41. It can no longer confirm.", "Attempt 3 used nonce 41. It can no longer confirm."), cancelled.attempts.take(2).map { it.line })
        assertEquals(listOf("Replaced", "Replaced", "Confirmed"), cancelled.attempts.map { it.tag })
        val late = assertNotNull(PendingSendFrames.outcome(attempts, PendingSendFrames.rowOf(send(), CANCEL_MS)))
        assertEquals(
            listOf("Your send used nonce 41 first. Attempt 2 can no longer confirm.", "Your send used nonce 41 first. Attempt 3 can no longer confirm."),
            late.attempts.drop(1).map { it.line },
        )
        assertEquals(listOf("Confirmed", "Dropped", "Dropped"), late.attempts.map { it.tag })
    }

    @Test
    fun whileTheWalletHidesAmountsEveryPageMasksTheSendsAmount() {
        val mask = "••••••"
        val pending = EvmPendingSend.viewOf(listOf(send(), cancel()), PendingSendFrames.ethereum, "PulsarNova", null, null, null, CANCEL_MS, PendingSendFrames.utc, hidden = true)
        assertEquals("Cancelling Your Send", pending.heading)
        assertEquals(
            "Both are signed and use nonce 41, so only one can confirm. If the cancel confirms first, your $mask ETH stays in $from.",
            pending.note?.text,
        )
        assertEquals("Sending $mask ETH", EvmPendingSend.viewOf(listOf(send()), PendingSendFrames.ethereum, "PulsarNova", null, null, null, CANCEL_MS, hidden = true).heading)
        val late = assertNotNull(
            EvmPendingSend.outcomeOf(listOf(send(), cancel()), PendingSendFrames.rowOf(send(), CANCEL_MS), PendingSendFrames.ethereum, "PulsarNova", null, null, hidden = true),
        )
        assertEquals("Sent $mask ETH", late.heading)
        val cancelled = assertNotNull(
            EvmPendingSend.outcomeOf(listOf(send(), cancel()), PendingSendFrames.rowOf(cancel(), CANCEL_MS), PendingSendFrames.ethereum, "PulsarNova", null, null, hidden = true),
        )
        assertTrue(cancelled.notes.single().text.contains("The $mask ETH is still in $from."))
        assertFalse(listOf(pending, late, cancelled).any { view -> (listOf(view.heading) + view.notes.map { it.text } + listOfNotNull(view.note?.text)).any { "4.85" in it } })
    }

    @Test
    fun theDollarValueShowsOnlyForASendThatConfirmedFirstOnAMainnetWithAPrice() {
        val row = PendingSendFrames.rowOf(send(), CANCEL_MS)
        assertEquals(9.7, assertNotNull(EvmPendingSend.usdOf(PendingSendFrames.lateEth(), row, testnet = false, price = 2.0)), 1e-9)
        assertNull(EvmPendingSend.usdOf(PendingSendFrames.lateEth(), row, testnet = true, price = 2.0))
        assertNull(EvmPendingSend.usdOf(PendingSendFrames.lateEth(), row, testnet = false, price = null))
        assertNull(EvmPendingSend.usdOf(PendingSendFrames.cancelledEth(), row, testnet = false, price = 2.0))
        assertNull(EvmPendingSend.usdOf(pendEth(), row, testnet = false, price = 2.0))
    }
}
