package app.airvault.chains.evm.signer

import app.airvault.core.model.utf8Hex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class PrintableOrHexTest {
    @Test
    fun aLineBreakOrTabInASignedStringIsShownEscapedOnOneLine() {
        assertEquals("first\\nsecond\\r\\tthird", printableOrHex("first\nsecond\r\tthird"))
    }

    @Test
    fun aPrintableStringIsShownAsItIs() {
        assertEquals("plain text", printableOrHex("plain text"))
    }

    @Test
    fun aLineBreakAndABackslashFollowedByNShowDifferently() {
        assertEquals("a\\nb", printableOrHex("a\nb"))
        assertEquals("a\\\\nb", printableOrHex("a\\nb"))
    }

    @Test
    fun aLineOrParagraphSeparatorIsEscapedAndNeverShownRaw() {
        val shown = printableOrHex("a\u2028b\u2029c")

        assertEquals("a\\u2028b\\u2029c", shown)
        assertTrue(shown.none { it == '\u2028' || it == '\u2029' })
        // A backslash followed by "u2028" is another string, so it shows differently.
        assertNotEquals(shown, printableOrHex("a\\u2028b\\u2029c"))
    }

    @Test
    fun aStringWithAStackOfCombiningMarksIsShownAsItsBytes() {
        val stacked = "o" + "\u0332".repeat(20)

        assertTrue(printableOrHex(stacked).endsWith(" (not printable)"))
        assertTrue(printableOrHex(stacked).startsWith("0x6f"))
    }

    @Test
    fun aPrintableTextThatEndsInTheNotPrintableNoteIsShownAsHexSoItCannotLookLikeAnotherText() {
        val text = "0x01 (not printable)"

        assertEquals(utf8Hex(text) + " (not printable)", printableOrHex(text))
        assertNotEquals(printableOrHex("\u0001"), printableOrHex(text))
    }
}
