package app.lensly.core.wallet

import java.text.Normalizer
import kotlin.random.Random
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.web3j.crypto.MnemonicUtils

/**
 * The seed derivation Lensly runs itself, over bytes and character arrays. It must give the same bytes as the web3j
 * call it replaced for any word count and any passphrase, because a different seed would change every address.
 * Robolectric: a non-ASCII passphrase is normalized with android.icu (#3066).
 */
@RunWith(RobolectricTestRunner::class)
class Bip39DerivationTest {

    private val artWords = List(23) { "abandon" } + "art"

    @Test
    fun theCharArrayPathGivesTheSeedOfTheStringPath() {
        val expected = Mnemonic.toSeed(artWords, "TREZOR")

        val seed = Mnemonic.ofChars(artWords.map { it.toCharArray() }).use { it.deriveSeed("TREZOR".toCharArray()) }

        assertContentEquals(expected, seed)
    }

    @Test
    fun ofCharsRefusesWhatOfRefuses() {
        assertTrue(Mnemonic.isValid(artWords))
        val badChecksum = List(24) { "abandon" }
        assertFailsWith<IllegalArgumentException> { Mnemonic.of(badChecksum) }
        assertFailsWith<IllegalArgumentException> { Mnemonic.ofChars(badChecksum.map { it.toCharArray() }) }
        // An element with a space in it is not one word, even though the joined text would read as two.
        val spaced = List(23) { "abandon" } + "abandon art"
        assertFailsWith<IllegalArgumentException> { Mnemonic.ofChars(spaced.map { it.toCharArray() }) }
    }

    @Test
    fun seedsMatchWeb3jForSeededRandomMnemonicsAndPassphrases() {
        val wordList = MnemonicUtils.getWords()
        var nonNormalized = 0
        for (case in 0 until CASES) {
            val random = Random(case)
            // Even cases use 12 words and odd cases 24. The checksum is not checked here, so any words will do.
            val words = List(if (case % 2 == 0) 12 else 24) { wordList[random.nextInt(wordList.size)] }
            val passphrase = randomPassphrase(random, case)
            val normalized = Normalizer.normalize(passphrase, Normalizer.Form.NFKD)
            if (normalized != passphrase) nonNormalized++

            val expected = MnemonicUtils.generateSeed(words.joinToString(" "), normalized)
            val actual = Mnemonic.seedOf(words.joinToString(" ").toCharArray(), passphrase.toCharArray())

            assertContentEquals(expected, actual, "case $case")
        }
        assertTrue(nonNormalized > 0, "no passphrase changed under NFKD, so that path was never exercised")
    }

    /** No passphrase, then ASCII, then non-ASCII, then both: each case index picks one. */
    private fun randomPassphrase(random: Random, case: Int): String {
        if (case % 4 == 0) return ""
        val pool = when (case % 4) {
            1 -> ASCII
            2 -> NON_ASCII
            else -> ASCII + NON_ASCII
        }
        val text = StringBuilder()
        repeat(1 + random.nextInt(12)) { text.appendCodePoint(pool[random.nextInt(pool.size)]) }
        return text.toString()
    }

    private companion object {
        const val CASES = 1000

        /** Printable ASCII, which NFKD leaves unchanged. */
        val ASCII = (0x20..0x7e).toList()

        /**
         * Code points that NFKD changes (precomposed letters, compatibility forms, Hangul, a ligature, a halfwidth
         * form) and two it keeps (a CJK ideograph and an emoji, which is a surrogate pair).
         */
        val NON_ASCII = listOf(
            0x00e9, 0x00d6, 0x0301, 0x0344, 0x0132, 0x00bd, 0x2460, 0x3392, 0x338d, 0x1e9b, 0xfb01,
            0xff21, 0xff66, 0xac00, 0x4e00, 0x1f600,
        )
    }
}
