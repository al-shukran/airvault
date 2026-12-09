package app.lensly.core.vault

import android.icu.text.Normalizer
import android.icu.text.Normalizer2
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
 * and never grew, so no copy of the password is left in it (#1961); no step makes a String of the password (#2913), nor of a BIP39
 * passphrase normalised to NFKD (#3066).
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
            assertEquals(oldOrNull(text, JavaNormalizer.Form.NFKD)?.toList(), PasswordForm.nfkdOrNull(password)?.toList(), "NFKD of ${codePoints(text)}")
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
     * No check or normalisation makes a String of the password (#2913): java.text.Normalizer.isNormalized and every other path that calls
     * toString() on the text fail this test.
     */
    @Test
    fun noFormCheckCallsToStringOnThePassword() {
        val calls = IntArray(1)
        for (text in FIXED_LIST + "q\u0301") {
            for ((form, normalizer) in listOf(
                JavaNormalizer.Form.NFC to Normalizer2.getNFCInstance(),
                JavaNormalizer.Form.NFD to Normalizer2.getNFDInstance(),
                JavaNormalizer.Form.NFKD to Normalizer2.getNFKDInstance(),
            )) {
                val result = PasswordForm.formOrNull(ToStringSpy(text.toCharArray(), calls), normalizer)
                assertEquals(oldOrNull(text, form)?.toList(), result?.toList(), "$form of ${codePoints(text)}")
            }
        }
        assertEquals(0, calls[0], "toString() was called on the password")
    }

    @Test
    fun aTextAlreadyInTheFormThatQuickCheckCannotClearLeavesOnlyAZeroedBuffer() {
        watchBuffers()
        // U+0301 after q composes with nothing, so the text is NFC, but ICU's quick check answers MAYBE for it.
        assertEquals(Normalizer.MAYBE, Normalizer2.getNFCInstance().quickCheck("q\u0301"))

        assertNull(PasswordForm.nfcOrNull("q\u0301".toCharArray()))
        assertTrue(PasswordForm.isNfc("q\u0301".toCharArray()))

        assertEquals(2, seen.size)
        for (buffer in seen) assertZeroedAndUngrown(buffer, passwordSize = 2, expectedLength = 2)
    }

    private class ToStringSpy(private val chars: CharArray, private val calls: IntArray) : CharSequence {
        override val length get() = chars.size
        override fun get(index: Int) = chars[index]
        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = ToStringSpy(chars.copyOfRange(startIndex, endIndex), calls)
        override fun toString(): String {
            calls[0]++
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

    /** NFKD of U+FDFA is 18 characters, the largest growth of any form (UAX #15): a BIP39 passphrase of it fits too (#3066). */
    @Test
    fun theLongestNfkdExpansionFitsThePreSizedBuffer() {
        watchBuffers()
        val text = "\uFDFA".repeat(1024)
        val passphrase = text.toCharArray()

        val nfkd = PasswordForm.nfkdOrNull(passphrase)

        assertEquals(oldOrNull(text, JavaNormalizer.Form.NFKD)?.toList(), nfkd?.toList())
        assertEquals(18 * 1024, nfkd?.size)
        assertEquals(1, seen.size)
        assertZeroedAndUngrown(seen[0], passphrase.size, expectedLength = 18 * 1024)
    }

    private fun assertZeroedAndUngrown(buffer: StringBuilder, passwordSize: Int, expectedLength: Int) {
        assertEquals(18 * passwordSize + 16, buffer.capacity(), "the buffer kept the capacity it was created with")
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
