package app.airvault.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PrintableTest {
    @Test
    fun aCharacterAReaderCanSeeAndALineBreakAreFine() {
        assertTrue(isPrintableCodePoint('a'.code))
        assertTrue(isPrintableCodePoint(0x1F600)) // grinning face, a supplementary character a reader can see
        assertTrue(isPrintableCodePoint('\n'.code))
        assertTrue(isPrintableCodePoint('\r'.code))
        assertTrue(isPrintableCodePoint('\t'.code))
    }

    @Test
    fun controlFormatPrivateUseUnassignedAndUnpairedSurrogateCodePointsAreNot() {
        assertFalse(isPrintableCodePoint(0x07)) // bell, a control
        assertFalse(isPrintableCodePoint(0x202E)) // right-to-left override, a format character
        assertFalse(isPrintableCodePoint(0xE0001)) // language tag, a format character
        assertFalse(isPrintableCodePoint(0xE0041)) // tag latin capital letter a, a format character
        assertFalse(isPrintableCodePoint(0xE0002)) // unassigned
        assertFalse(isPrintableCodePoint(0xF0000)) // private use
        assertFalse(isPrintableCodePoint(0xD800)) // an unpaired high surrogate
    }

    @Test
    fun printableTextRefusesAnInvisibleSupplementaryCharacterThatTheCharacterCheckMissed() {
        val emoji = String(Character.toChars(0x1F600))
        val tag = String(Character.toChars(0xE0041))
        assertEquals("Sign in$emoji", printableText("Sign in$emoji".toByteArray(Charsets.UTF_8)))
        assertNull(printableText("Sign in$tag".toByteArray(Charsets.UTF_8)))
    }

    /**
     * Every character of the fixed list in Printable.kt that draws nothing or draws only blank space, one entry per line: a text holding one
     * can look the same as a text without it, so it is not printable, alone or inside Latin text.
     */
    @Test
    fun aCharacterThatDrawsNothingOrOnlyBlankSpaceIsNotPrintable() {
        val refused = listOf(
            0x00A0..0x00A0, // no-break space
            0x034F..0x034F, // combining grapheme joiner
            0x115F..0x1160, // Hangul choseong and jungseong fillers
            0x1680..0x1680, // Ogham space mark
            0x17B4..0x17B5, // Khmer inherent vowels
            0x180B..0x180D, // Mongolian free variation selectors one to three
            0x180F..0x180F, // Mongolian free variation selector four
            0x2000..0x200A, // en quad to hair space
            0x202F..0x202F, // narrow no-break space
            0x205F..0x205F, // medium mathematical space
            0x2800..0x2800, // Braille pattern blank
            0x3000..0x3000, // ideographic space
            0x3164..0x3164, // Hangul filler
            0xFE00..0xFE0F, // variation selectors 1 to 16
            0xFFA0..0xFFA0, // halfwidth Hangul filler
            0x16FE4..0x16FE4, // Khitan small script filler
            0x1BC9D..0x1BC9D, // Duployan thick letter selector
            0x1D159..0x1D159, // musical symbol null notehead
            0xE0100..0xE01EF, // variation selectors 17 to 256
        )
        for (codePoint in refused.flatten()) {
            val character = String(Character.toChars(codePoint))
            val name = "U+" + codePoint.toString(16).uppercase()
            assertFalse(isPrintableCodePoint(codePoint), name)
            for (text in listOf(character, "Sign" + character + "in", "Pay Alice" + character)) {
                assertFalse(isPrintableText(text), name)
                assertNull(printableEscaped(text), name)
                assertNull(printableText(text.toByteArray(Charsets.UTF_8)), name)
            }
        }
        assertTrue(isPrintableText("Pay Alice 5"), "the ordinary space stays printable")
    }

    /** Visible writing in many scripts, and a symbol that has ink, stays printable: the list refuses no letter, mark or symbol that draws. */
    @Test
    fun visibleWritingOfManyScriptsStaysPrintable() {
        val texts = listOf(
            "Crème brûlée à Ærøskøbing", // accented Latin
            "Привет, мир", // Cyrillic
            "Γειά σου κόσμε", // Greek
            "مرحبا بالعالم", // Arabic
            "नमस्ते दुनिया", // Devanagari with marks
            "안녕하세요 세계", // Hangul syllables
            "你好，世界", // CJK
            "€ ✓ ★ → ©", // symbols that have ink
            "Pay\tAlice\n5 ETH", // a tab and a line break
        )
        for (text in texts) {
            assertTrue(isPrintableText(text), text)
            assertEquals(text, printableText(text.toByteArray(Charsets.UTF_8)))
        }
    }

    @Test
    fun aSingleLineTextRefusesEveryCharacterThatCanStartARow() {
        assertTrue(isSingleLinePrintable("app.example"))
        for (breaker in listOf("\n", "\r", "\t", "\u0085", "\u2028", "\u2029")) {
            assertFalse(isSingleLinePrintable("a${breaker}b"), "U+" + breaker.codePointAt(0).toString(16))
        }
    }

    @Test
    fun aTextWithLongStacksOfCombiningMarksIsNotPrintable() {
        val stacked = "o" + "\u0332".repeat(20)
        assertFalse(isSingleLinePrintable(stacked))
        assertFalse(isPrintableText(stacked))
        assertNull(printableText(stacked.toByteArray(Charsets.UTF_8)))
        assertFalse(isSingleLinePrintable(("o" + "\u0332".repeat(20)).repeat(12)))
        assertFalse(isSingleLinePrintable("o" + "\u030D\u0329".repeat(10)))
        // The stack is counted from the first mark on, so a mark of an enclosing kind counts too, and a letter between two stacks resets it.
        assertFalse(isPrintableText("o" + "\u20DD".repeat(5)))
        assertTrue(isPrintableText("o" + "\u0332".repeat(4) + "o" + "\u0332".repeat(4)))
        assertFalse(isPrintableText("o" + "\u0332".repeat(5)))
        assertFalse(isPrintableText("\u0332".repeat(5)))
    }

    @Test
    fun latinOnlyTextIsNotOutsideBasicLatin() {
        assertFalse(outsideBasicLatin("Hello, world 1.0"))
        assertFalse(outsideBasicLatin("line one\nline two\r\n\tindented"))
        assertFalse(outsideBasicLatin(" ~")) // U+0020 and U+007E, the two ends of the range
    }

    @Test
    fun aCombiningMarkOrANonLatinLetterIsOutsideBasicLatin() {
        assertTrue(outsideBasicLatin("e\u0301")) // e and a combining acute accent
        assertTrue(outsideBasicLatin("p\u0430y")) // "pay" with the Cyrillic a, U+0430
        assertTrue(outsideBasicLatin("\u00e9")) // e with an acute accent, precomposed
        // U+007F is outside the range too, but it is not printable, so a row shows its bytes and never reaches this note.
        assertFalse(isPrintableText("\u007F"))
    }

    @Test
    fun theOutsideBasicLatinNoteHasItsWording() {
        assertEquals("Has letters or marks outside basic Latin. Other text can look the same.", OUTSIDE_BASIC_LATIN_NOTE)
    }

    @Test
    fun realWritingWithAccentsAndStackedMarksIsStillPrintable() {
        val texts = listOf(
            "caf\u00e9 na\u00efve",
            "e\u0301 a\u0308", // decomposed accents
            "Ti\u1ebfng Vi\u1ec7t", // Vietnamese, precomposed
            "Tie\u0302\u0301ng Vie\u0323\u0302t", // Vietnamese, decomposed: a circumflex and an acute, a dot below and a circumflex
            "\u0928\u092E\u0938\u094D\u0924\u0947", // Devanagari: namaste
            "\u0915\u093C\u094D\u0937", // Devanagari: ka with a nukta, a virama, then ssa
            "\u05E9\u05C1\u05B0\u05BC\u05B8", // Hebrew: shin with a dot, a sheva, a dagesh and a qamats
            "\u0645\u064F\u062D\u064E\u0645\u0651\u064E\u062F", // Arabic with a shadda and vowels
            "\u0e17\u0e35\u0e48", // Thai: a vowel and a tone mark on one consonant
        )
        for (text in texts) {
            assertTrue(isSingleLinePrintable(text), text)
            assertTrue(isPrintableText(text), text)
            assertEquals(text, printableText(text.toByteArray(Charsets.UTF_8)))
        }
    }
}
