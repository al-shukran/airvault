package app.lumio.send.solana

import app.lensly.app.AddressBookEntry
import app.lensly.app.AddressNotes
import app.lensly.app.isolated
import app.lensly.core.wallet.toHex
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxAsset
import java.math.BigInteger
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import org.junit.Test

/**
 * The pending send that a new Solana send reuses the nonce of (#2810): an attempt of the account whose durable nonce value equals the value the new send
 * names. The fee sheet's Nonce section shows exactly then, and its line names the pending send.
 */
class SolanaSendNonceReusedTest {
    private val nonce = ByteArray(32) { 9 }
    private val otherNonce = ByteArray(32) { 8 }

    private fun attempt(
        nonceValue: ByteArray = nonce,
        sentAtMs: Long = 1_000L,
        slot: AttemptSlot = AttemptSlot.Solana(nonceValue.toHex()),
        amount: BigInteger? = BigInteger.valueOf(12_500_000_000L),
        asset: TxAsset? = SOL,
        recipient: String? = RECIPIENT,
    ) = SendAttempt(
        index = 0,
        kind = AttemptKind.SEND,
        txid = "sig-$sentAtMs",
        plannedFee = BigInteger.valueOf(5_000L),
        sentAtMs = sentAtMs,
        status = AttemptStatus.PENDING,
        chain = "solana",
        slot = slot,
        amount = amount,
        asset = asset,
        recipient = recipient,
        sendId = "send-$sentAtMs",
    )

    @Test
    fun anAttemptWithTheSameNonceValueIsTheReusedOne() {
        val pending = attempt()
        assertSame(pending, reusedNonceAttempt(listOf(pending), nonce))
    }

    @Test
    fun anAttemptWithAnotherNonceValueIsNotReused() {
        assertNull(reusedNonceAttempt(listOf(attempt(nonceValue = otherNonce)), nonce))
    }

    @Test
    fun aSetupSendNamesNoNonceAndReusesNothing() {
        assertNull(reusedNonceAttempt(listOf(attempt()), null))
    }

    @Test
    fun anAttemptOfAnotherChainIsNotReused() {
        assertNull(reusedNonceAttempt(listOf(attempt(slot = AttemptSlot.Evm(9))), nonce))
    }

    @Test
    fun ofSeveralAttemptsWithTheSameNonceTheLastSentIsShown() {
        val first = attempt(sentAtMs = 1_000L)
        val last = attempt(sentAtMs = 2_000L)
        assertSame(last, reusedNonceAttempt(listOf(first, last, attempt(nonceValue = otherNonce, sentAtMs = 3_000L)), nonce))
    }

    @Test
    fun theLineNamesTheAmountTheRecipientAndTheTimeSent() {
        // 14:02 UTC on 21 Nov 2026.
        val sentAt = 1_795_788_120_000L
        val line = pendingNonceLine(attempt(sentAtMs = sentAt), AddressNotes(null, AddressBookEntry("lena", RECIPIENT, "Lena Park", null)), ZoneOffset.UTC)
        assertEquals("12.5 SOL to ${isolated("Lena Park")} · sent 14:02", line)
    }

    @Test
    fun anUnnamedRecipientIsItsShortAddress() {
        val line = pendingNonceLine(attempt(sentAtMs = 1_795_788_120_000L), null, ZoneOffset.UTC)
        assertEquals("12.5 SOL to 7tark5…c5xr · sent 14:02", line)
    }

    @Test
    fun anAttemptStoredBeforeItKeptItsTermsShowsOnlyTheTimeSent() {
        val line = pendingNonceLine(attempt(sentAtMs = 1_795_788_120_000L, amount = null, asset = null, recipient = null), null, ZoneOffset.UTC)
        assertEquals("sent 14:02", line)
    }

    private companion object {
        const val RECIPIENT = "7tark5iZaRrMfGKtKy1aqpGuRgoxbE6ec7Z5Qa4Jc5xr"
        val SOL = TxAsset(contract = null, symbol = "SOL", name = "Solana", decimals = 9)
    }
}
