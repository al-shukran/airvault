package app.airvault.core.islands

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The UTF-8 rule of the CBOR check, through the shipped island: a text string is accepted only when it is well-formed UTF-8 (the
 * Unicode Standard, table 3-7). The Kotlin reader checks the text again, so only a direct call shows what the island decides.
 */
class CborCheckUtf8Test {
    /** The island's answer for a CBOR text string of these bytes, at the limits of a sign request. */
    private fun check(text: ByteArray): Int = Islands.cborCheck(byteArrayOf((0x60 + text.size).toByte()) + text, 8, 256, true)

    private fun assertAnswer(expected: Int, vararg texts: String) =
        texts.forEach { assertEquals(expected, check(it.hexToByteArray()), it) }

    @Test
    fun wellFormedTextOfOneToFourBytesIsAccepted() {
        assertAnswer(Islands.CBOR_OK, "00", "41", "7f")
        assertAnswer(Islands.CBOR_OK, "c280", "c3a9", "dfbf")
        assertAnswer(Islands.CBOR_OK, "e0a080", "e282ac", "efbfbf")
        // The last code point below the surrogates, and the first above them.
        assertAnswer(Islands.CBOR_OK, "ed9fbf", "ee8080")
        assertAnswer(Islands.CBOR_OK, "f0908080", "f09f9880", "f48fbfbf")
    }

    @Test
    fun overlongTextIsRefused() = assertAnswer(Islands.CBOR_BAD_UTF8, "c080", "c1bf", "e08080", "e09fbf", "f0808080", "f08fbfbf")

    @Test
    fun surrogatesAreRefused() = assertAnswer(Islands.CBOR_BAD_UTF8, "eda080", "edafbf", "edb080", "edbfbf")

    @Test
    fun codePointsAboveTheLastOneAreRefused() = assertAnswer(Islands.CBOR_BAD_UTF8, "f4908080", "f4bfbfbf")

    @Test
    fun truncatedTextIsRefused() = assertAnswer(Islands.CBOR_BAD_UTF8, "c2", "e2", "e282", "f0", "f09f", "f09f98", "c241", "e28241", "f09f9841")

    @Test
    fun badLeadBytesAreRefused() = assertAnswer(Islands.CBOR_BAD_UTF8, "80", "bf", "f5808080", "f8", "fe", "ff", "4180")
}
