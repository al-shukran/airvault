package app.lumio.transactions

import app.lumio.transactions.PendingSendFrames.cancel
import app.lumio.transactions.PendingSendFrames.cancellingEth
import app.lumio.transactions.PendingSendFrames.pendEth
import app.lumio.transactions.PendingSendFrames.pendUsdc
import app.lumio.transactions.PendingSendFrames.send
import app.lumio.transactions.PendingSendFrames.view
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import org.junit.Test

/** The words of Pending Send of an EVM send, word for word as the approved frames pend-eth, pend-usdc and cancelling-eth write them (#2764 T1, #2805 T6). */
class PendingSendTest {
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
                "Both are signed and use nonce 41, so only one can confirm. If the cancel confirms first, your 4.85 ETH stays in PulsarNova.",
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

    @Test
    fun moreThanTwoAttemptsWithACancelAreCounted() {
        val second = cancel().copy(index = 2, txid = "0xcd")
        assertEquals(
            "3 attempts are signed and use nonce 41, so only one can confirm. If a cancel confirms first, your 4.85 ETH stays in PulsarNova.",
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
}
