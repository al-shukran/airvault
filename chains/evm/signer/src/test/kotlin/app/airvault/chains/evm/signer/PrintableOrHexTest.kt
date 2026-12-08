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
    fun aPrintableTextThatEndsInANoteIsShownAsBytesAndNotCalledNotPrintable() {
        val endsInNotPrintable = "0x01 (not printable)"
        val endsInShownAsBytes = "0x01 (shown as bytes)"

        assertEquals(utf8Hex(endsInNotPrintable) + " (shown as bytes)", printableOrHex(endsInNotPrintable))
        assertEquals(utf8Hex(endsInShownAsBytes) + " (shown as bytes)", printableOrHex(endsInShownAsBytes))
        assertNotEquals(printableOrHex("\u0001"), printableOrHex(endsInNotPrintable))
    }

    @Test
    fun noTwoTextsAreShownTheSame() {
        // Not printable, printable ending in a note, and other printable text; then every shown text fed back in as an input.
        val inputs = listOf(
            "\u0001", "\u0001 (not printable)", "\u0001 (shown as bytes)", "o" + "\u0332".repeat(20),
            "0x01 (not printable)", "0x01 (shown as bytes)", " (not printable)", " (shown as bytes)",
            "0x01", "plain text", "(not printable)", "0x01 (not printable) ", "",
        )
        val all = (inputs + inputs.map(::printableOrHex)).distinct()
        val shown = all.map(::printableOrHex)

        assertEquals(all.size, shown.toSet().size, "two inputs show the same text: " + all.zip(shown))
    }
}
