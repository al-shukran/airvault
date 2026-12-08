package app.airvault.core.model

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/** The most nonspacing or enclosing marks (Mn, Me) that may follow one another. */
private const val MAX_STACKED_MARKS = 4

/** The message as text, when it is UTF-8 that [isPrintableText] accepts. Null for any other bytes. */
fun printableText(bytes: ByteArray): String? = try {
    val text = StandardCharsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes))
        .toString()
    text.takeIf { it.isNotEmpty() && isPrintableText(text) }
} catch (e: CharacterCodingException) {
    null
}

/**
 * The code points, beyond the categories [isPrintableCodePoint] refuses, that draw nothing or draw only blank space, as sorted inclusive
 * ranges: every blank space other than the ordinary space U+0020, fillers that draw nothing, and marks that draw nothing or only choose how
 * the character before them is drawn. A text with one of them can look the same as a text without it.
 */
private val DRAWS_NOTHING: List<IntRange> = listOf(
    0x00A0..0x00A0, // no-break space
    0x034F..0x034F, // combining grapheme joiner
    0x115F..0x1160, // Hangul choseong and jungseong fillers
    0x1680..0x1680, // Ogham space mark
    0x17B4..0x17B5, // Khmer inherent vowels, which draw nothing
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

/**
 * True for a code point a reader can check by eye. Line breaks and tabs are fine. Controls, invisible format characters such as a
 * right-to-left override or a tag character, private-use and unassigned characters, and an unpaired surrogate are not, so the text shows
 * its bytes. Nor is a character of [DRAWS_NOTHING]: a blank space other than the ordinary space, a filler, or a mark that draws nothing.
 * Text is checked code point by code point, so a character outside the Basic Multilingual Plane is classified as one character.
 */
fun isPrintableCodePoint(codePoint: Int): Boolean = when (codePoint) {
    '\n'.code, '\r'.code, '\t'.code -> true
    else -> when (Character.getType(codePoint)) {
        Character.CONTROL.toInt(),
        Character.FORMAT.toInt(),
        Character.PRIVATE_USE.toInt(),
        Character.UNASSIGNED.toInt(),
        Character.SURROGATE.toInt(),
        -> false
        else -> DRAWS_NOTHING.none { codePoint in it }
    }
}

/**
 * True when every code point of [text] is [isPrintableCodePoint] and no more than four nonspacing or enclosing marks (Mn, Me) follow one
 * another. Real scripts stack at most that many (Hebrew with a point, a vowel and a cantillation mark, Arabic with a shadda and its vowels,
 * Vietnamese with two), and a longer stack is a text made to draw outside its row, so it is not printable and the text shows its bytes.
 */
fun isPrintableText(text: String): Boolean {
    var marks = 0
    return text.codePoints().allMatch {
        val type = Character.getType(it)
        marks = if (type == Character.NON_SPACING_MARK.toInt() || type == Character.ENCLOSING_MARK.toInt()) marks + 1 else 0
        marks <= MAX_STACKED_MARKS && isPrintableCodePoint(it)
    }
}

/** The note a row carries when its text is shown as hex, because a character of the text is not printable. */
const val NOT_PRINTABLE_NOTE = "Not printable"

/**
 * The note a row carries when the signed text it shows holds a character [outsideBasicLatin]: a letter or mark that can look like another, so
 * other text can look the same on screen.
 */
const val OUTSIDE_BASIC_LATIN_NOTE = "Has letters or marks outside basic Latin. Other text can look the same."

/** True when [text] holds a code point outside U+0020 to U+007E other than a line feed, a carriage return or a tab. */
fun outsideBasicLatin(text: String): Boolean = text.codePoints().anyMatch {
    it !in 0x20..0x7E && it != '\n'.code && it != '\r'.code && it != '\t'.code
}

/** [text]'s UTF-8 bytes as hex with a 0x prefix: how a review shows text that is not printable. */
fun utf8Hex(text: String): String = "0x" + hexText(text.toByteArray(StandardCharsets.UTF_8))

/** [text] with its backslash, line break, tab and Unicode line and paragraph separators escaped, or null when a character is not printable. */
fun printableEscaped(text: String): String? =
    if (isPrintableText(text)) {
        text.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")
            .replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")
    } else {
        null
    }

/**
 * True when every code point of [text] is one [isPrintableText] accepts and none is a control character (which covers the line break, the
 * tab and the next-line character U+0085) or a line or paragraph separator (U+2028, U+2029), so nothing can start a row. Each code point is
 * checked as one character, so a character outside the Basic Multilingual Plane is not hidden in two units.
 */
fun isSingleLinePrintable(text: String): Boolean = isPrintableText(text) && text.codePoints().allMatch {
    when (Character.getType(it)) {
        Character.CONTROL.toInt(), Character.LINE_SEPARATOR.toInt(), Character.PARAGRAPH_SEPARATOR.toInt() -> false
        else -> true
    }
}
