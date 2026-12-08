package app.lensly.core.vault

import java.nio.CharBuffer
import java.text.Normalizer as JavaNormalizer
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * [PasswordForm] normalises in arrays: the result equals the old String-based one, and the buffer the normaliser wrote into is zeroed
 * and never grew, so no copy of the password is left in it (#1961).
 */
@RunWith(RobolectricTestRunner::class)
class PasswordFormTest {

    private val seen = mutableListOf<StringBuilder>()

    @After
    fun resetSeam() {
        PasswordForm.bufferSeen = null
    }

    private fun watchBuffers() {
        PasswordForm.bufferSeen = { seen += it }
    }

    @Test
    fun nfcAndNfdResultsEqualTheOldOnesForTheFixedList() {
        for (text in FIXED_LIST) {
            val password = text.toCharArray()
            assertEquals(oldOrNull(text, JavaNormalizer.Form.NFC)?.toList(), PasswordForm.nfcOrNull(password)?.toList(), "NFC of ${codePoints(text)}")
            assertEquals(oldOrNull(text, JavaNormalizer.Form.NFD)?.toList(), PasswordForm.nfdOrNull(password)?.toList(), "NFD of ${codePoints(text)}")
            assertContentEquals(text.toCharArray(), password, "the input is left as it was")
        }
    }

    @Test
    fun theBufferIsZeroedAndNeverGrows() {
        watchBuffers()
        val changesUnderNfc = "caf\u0065\u0301".toCharArray()
        val changesUnderNfd = "caf\u00E9".toCharArray()

        assertContentEquals("caf\u00E9".toCharArray(), PasswordForm.nfcOrNull(changesUnderNfc))
        assertContentEquals("caf\u0065\u0301".toCharArray(), PasswordForm.nfdOrNull(changesUnderNfd))

        assertEquals(2, seen.size, "one buffer for each call")
        assertZeroedAndUngrown(seen[0], changesUnderNfc.size, expectedLength = 4)
        assertZeroedAndUngrown(seen[1], changesUnderNfd.size, expectedLength = 5)
    }

    @Test
    fun noCharacterIsLeftPastTheLengthEither() {
        watchBuffers()
        // NFC of "cafe" + U+0301 composes to 4 characters in place and leaves U+0301 in slot 4, past the final length.
        PasswordForm.nfcOrNull("cafe\u0301".toCharArray())
        PasswordForm.nfcOrNull("e\u0301\u0301".toCharArray())

        assertEquals(2, seen.size)
        val value = Class.forName("java.lang.AbstractStringBuilder").getDeclaredField("value").apply { isAccessible = true }
        for ((n, buffer) in seen.withIndex()) {
            val backing = value.get(buffer)
            val nonZero = when (backing) {
                is ByteArray -> backing.indices.filter { backing[it].toInt() != 0 }
                is CharArray -> backing.indices.filter { backing[it] != '\u0000' }
                else -> error("unexpected backing array ${backing?.javaClass}")
            }
            assertTrue(nonZero.isEmpty(), "buffer $n (length ${buffer.length}, capacity ${buffer.capacity()}) keeps non-zero slots $nonZero")
        }
    }

    /**
     * The known limit (#2913): the "already in this form" check, java.text.Normalizer.isNormalized, copies its argument into a String.
     * The KDoc and changelog name this copy; when #2913 removes it, this test fails and that text must change with it.
     */
    @Test
    fun theFormCheckStillCopiesThePasswordIntoAString() {
        val spy = ToStringSpy("password".toCharArray())

        JavaNormalizer.isNormalized(spy, JavaNormalizer.Form.NFC)

        assertTrue(spy.toStringCalls > 0, "isNormalized no longer makes a String: update PasswordForm's KDoc, the changelog and #2913")
    }

    private class ToStringSpy(private val chars: CharArray) : CharSequence {
        var toStringCalls = 0
        override val length get() = chars.size
        override fun get(index: Int) = chars[index]
        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = CharBuffer.wrap(chars, startIndex, endIndex - startIndex)
        override fun toString(): String {
            toStringCalls++
            return String(chars)
        }
    }

    @Test
    fun aTextAlreadyInTheFormMakesNoCopy() {
        watchBuffers()

        assertNull(PasswordForm.nfcOrNull("caf\u00E9".toCharArray()))
        assertNull(PasswordForm.nfdOrNull("caf\u0065\u0301".toCharArray()))
        assertNull(PasswordForm.nfcOrNull("password".toCharArray()))
        assertNull(PasswordForm.nfdOrNull("password".toCharArray()))

        assertTrue(seen.isEmpty(), "no buffer is created for a text already in the form")
    }

    @Test
    fun theLongestExpansionFitsThePreSizedBuffer() {
        watchBuffers()
        val text = "\u0390".repeat(1024)
        val password = text.toCharArray()

        val nfd = PasswordForm.nfdOrNull(password)

        assertEquals(oldOrNull(text, JavaNormalizer.Form.NFD)?.toList(), nfd?.toList())
        assertEquals(3 * 1024, nfd?.size)
        assertEquals(1, seen.size)
        assertZeroedAndUngrown(seen[0], password.size, expectedLength = 3 * 1024)
    }

    private fun assertZeroedAndUngrown(buffer: StringBuilder, passwordSize: Int, expectedLength: Int) {
        assertEquals(4 * passwordSize + 16, buffer.capacity(), "the buffer kept the capacity it was created with")
        assertEquals(expectedLength, buffer.length, "the wipe keeps the length")
        for (i in 0 until buffer.length) assertEquals('\u0000', buffer[i], "character $i of the buffer is zeroed")
    }

    private fun oldOrNull(text: String, form: JavaNormalizer.Form): CharArray? =
        if (JavaNormalizer.isNormalized(text, form)) null else JavaNormalizer.normalize(text, form).toCharArray()

    private fun codePoints(text: String): String = text.codePoints().toArray().joinToString(" ") { "U+%04X".format(it) }

    private companion object {
        val FIXED_LIST = listOf(
            "password",
            "caf\u00E9",
            "caf\u0065\u0301",
            "\u00C5ngstr\u00F6m",
            "A\u030Angstro\u0308m",
            "\u1E9B\u0323",
            "\uD55C\uAE00",
            "\u1112\u1161\u11AB",
            "\u03D3",
            "\uFB01",
            "\u0344",
            "\u0958",
            "\uD834\uDD5E",
            "q\u0307\u0323",
            "q\u0323\u0307",
            "\u1FAF",
            "\u0390",
            "e\u0301\u0301\u0301",
            "\uD83D\uDE00\u0301",
            "",
        )
    }
}
