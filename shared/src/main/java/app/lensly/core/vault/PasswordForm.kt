package app.lensly.core.vault

import android.icu.text.Normalizer2
import java.nio.CharBuffer
import java.text.Normalizer

/**
 * The Unicode form of a password. A password is stored (derived) from its NFC form, so the same visible text derives one key whichever
 * form the keyboard emits. A vault made before this rule derived from the raw text, so an unlock also tries the typed text as it came.
 */
object PasswordForm {
    /** Test seam: receives the buffer a normalisation used, after it was wiped. */
    internal var bufferSeen: ((StringBuilder) -> Unit)? = null

    /**
     * True when [password] is NFC already. Limit (#2913): java.text.Normalizer.isNormalized copies its argument into a String, so this
     * check, and the NFD check in [nfdOrNull], leave a String copy of the password that is not wiped.
     */
    fun isNfc(password: CharArray): Boolean = Normalizer.isNormalized(CharBuffer.wrap(password), Normalizer.Form.NFC)

    /** The NFC form of [password] as a new array, or null when [password] is NFC already. The caller zeroes the result. */
    fun nfcOrNull(password: CharArray): CharArray? {
        if (isNfc(password)) return null
        return normalised(password, Normalizer2.getNFCInstance())
    }

    /** The NFD form of [password] as a new array, or null when [password] is NFD already. The caller zeroes the result. */
    fun nfdOrNull(password: CharArray): CharArray? {
        if (Normalizer.isNormalized(CharBuffer.wrap(password), Normalizer.Form.NFD)) return null
        return normalised(password, Normalizer2.getNFDInstance())
    }

    /**
     * The [normalizer] form of [password] as a new array. ICU writes into a buffer pre-sized to four times the input plus 16 (the largest
     * NFD growth in 16-bit units), so it never re-allocates; the buffer and its whole capacity are overwritten with zeros before it is
     * dropped. This step makes no String of the password; the form checks before it do (#2913).
     */
    private fun normalised(password: CharArray, normalizer: Normalizer2): CharArray {
        val buffer = StringBuilder(4 * password.size + 16)
        // A builder that stores Latin-1 text compactly switches to 16-bit storage here, not when the first wide password character arrives.
        buffer.append('\u0100')
        buffer.setLength(0)
        try {
            normalizer.normalize(CharBuffer.wrap(password), buffer)
            val result = CharArray(buffer.length)
            buffer.getChars(0, buffer.length, result, 0)
            return result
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
