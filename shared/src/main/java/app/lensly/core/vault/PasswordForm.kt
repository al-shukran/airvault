package app.lensly.core.vault

import android.icu.text.Normalizer
import android.icu.text.Normalizer2
import java.nio.CharBuffer

/**
 * The Unicode form of a password. A password is stored and tried (derived) from its NFC form only, so the same visible text derives one
 * key whichever form is typed.
 * A BIP39 passphrase is salted in its NFKD form ([nfkdOrNull]).
 */
object PasswordForm {
    /** Test seam: receives the buffer a normalisation used, after it was wiped. */
    internal var bufferSeen: ((StringBuilder) -> Unit)? = null

    /** The NFC form of [password] as a new array, or null when [password] is NFC already. The caller zeroes the result. */
    fun nfcOrNull(password: CharArray): CharArray? =
        if (isAscii(password)) null else formOrNull(CharBuffer.wrap(password), Normalizer2.getNFCInstance())

    /** The NFKD form of a BIP39 [passphrase] as a new array, or null when it is NFKD already (#3066). The caller zeroes the result. */
    fun nfkdOrNull(passphrase: CharArray): CharArray? =
        if (isAscii(passphrase)) null else formOrNull(CharBuffer.wrap(passphrase), Normalizer2.getNFKDInstance())

    /** ASCII text is in every Unicode form, so an ASCII password needs no ICU call (and plain JVM tests, without android.icu, unlock). */
    private fun isAscii(password: CharArray): Boolean = password.all { it < '\u0080' }

    /**
     * The [normalizer] form of [text] as a new array, or null when [text] is in that form already. No String of [text] is made (#2913):
     * ICU's quickCheck reads the characters in place, and a text it does not clear as YES is normalised into the wiped buffer and compared
     * with [text]. Normalizer.isNormalized is not used: java.text's calls toString(), and ICU's NFC one copies into a buffer it never wipes.
     */
    internal fun formOrNull(text: CharSequence, normalizer: Normalizer2): CharArray? {
        if (normalizer.quickCheck(text) == Normalizer.YES) return null
        val result = normalised(text, normalizer)
        if (result.size != text.length || result.indices.any { result[it] != text[it] }) return result
        result.fill('\u0000')
        return null
    }

    /**
     * The [normalizer] form of [text] as a new array. ICU writes into a buffer pre-sized to eighteen times the input plus 16 (the largest
     * growth of any form in 16-bit units: NFKD of U+FDFA, UAX #15), so it never re-allocates; the buffer and its whole capacity are
     * overwritten with zeros before it is dropped. This step makes no String of the password.
     */
    private fun normalised(text: CharSequence, normalizer: Normalizer2): CharArray {
        val buffer = StringBuilder(18 * text.length + 16)
        // A builder that stores Latin-1 text compactly switches to 16-bit storage here, not when the first wide password character arrives.
        buffer.append('\u0100')
        buffer.setLength(0)
        try {
            normalizer.normalize(text, buffer)
            // Copied char by char: StringBuilder.getChars fails lint's NewApi check.
            return CharArray(buffer.length) { buffer[it] }
        } finally {
            // A composing step can shorten the text and leave characters past its end, so the wipe covers the whole capacity.
            val used = buffer.length
            buffer.setLength(buffer.capacity())
            for (i in 0 until buffer.length) buffer.setCharAt(i, '\u0000')
            buffer.setLength(used)
            bufferSeen?.invoke(buffer)
        }
    }

    /** True when [first] and [second] are the same text up to Unicode form. */
    fun sameText(first: CharArray, second: CharArray): Boolean {
        val a = nfcOrNull(first)
        val b = nfcOrNull(second)
        try {
            return (a ?: first).contentEquals(b ?: second)
        } finally {
            a?.fill('\u0000')
            b?.fill('\u0000')
        }
    }
}
