package app.lumio.market.provider

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test

class SolanaTransactionVersionTest {

    /** A message with one signer, a program and one instruction. */
    private val legacy: ByteArray =
        byteArrayOf(1, 0, 1, 2) + ByteArray(32) { 1 } + ByteArray(32) { 2 } + ByteArray(32) { 3 } + byteArrayOf(1, 1, 0, 0)

    /** The same message as version 0, with no lookup table. */
    private val v0: ByteArray = byteArrayOf(0x80.toByte()) + legacy + byteArrayOf(0)

    private fun transaction(message: ByteArray, signatures: Int = 1) = byteArrayOf(signatures.toByte()) + ByteArray(64 * signatures) + message

    @Test
    fun theSigningFeaturesDeclareLegacyAndZeroAndNothingElse() {
        val source = SolanaProviderScript.source
        val declared = Regex("""supportedTransactionVersions: (\w+)""").findAll(source).map { it.groupValues[1] }.toList()
        val signing = Regex("""'(solana:\w+)': Object\.freeze""").findAll(source).map { it.groupValues[1] }.toList()

        assertEquals(listOf("solana:signTransaction", "solana:signAndSendTransaction", "solana:signMessage"), signing)
        assertEquals(listOf("VERSIONS", "VERSIONS"), declared)
        assertTrue("var VERSIONS = Object.freeze(['legacy', 0]);" in source)
        // No legacy provider object, which would be one more interface to declare versions.
        assertFalse("window.solana" in source)
    }

    @Test
    fun aLegacyAndAVersionZeroMessageAreAccepted() {
        assertTrue(isSignableSolanaTransaction(transaction(legacy)))
        assertTrue(isSignableSolanaTransaction(transaction(v0)))
    }

    @Test
    fun aMessageOfAnotherVersionIsRefused() {
        for (prefix in listOf(0x81, 0x82, 0xFF)) {
            assertFalse(isSignableSolanaTransaction(transaction(byteArrayOf(prefix.toByte()) + v0.copyOfRange(1, v0.size))))
        }
        // Version 1 puts the message before the signatures.
        assertFalse(isSignableSolanaTransaction(byteArrayOf(0x81.toByte()) + legacy + ByteArray(64)))
    }

    @Test
    fun anUnreadableTransactionIsRefused() {
        val whole = transaction(v0)

        assertFalse(isSignableSolanaTransaction(ByteArray(0)))
        assertFalse(isSignableSolanaTransaction(legacy))
        assertFalse(isSignableSolanaTransaction(transaction(ByteArray(0))))
        assertFalse(isSignableSolanaTransaction(whole.copyOf(whole.size - 1)))
        assertFalse(isSignableSolanaTransaction(whole + byteArrayOf(0)))
        assertFalse(isSignableSolanaTransaction(transaction(legacy, signatures = 0)))
        assertFalse(isSignableSolanaTransaction(transaction(legacy, signatures = 2)))
    }
}
