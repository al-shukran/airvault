package app.lensly.core.wallet

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.text.Normalizer
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.web3j.crypto.MnemonicUtils
import org.web3j.utils.Numeric

/**
 * The seed derivation on the Android runtime, where Conscrypt provides HmacSHA512 rather than the desktop JVM's
 * provider. The published BIP39 vectors and a seeded differential against web3j must match byte for byte.
 */
@RunWith(AndroidJUnit4::class)
class Bip39DeviceTest {

    @Test
    fun theBip39VectorsFileGivesItsSeedsOnDevice() {
        val text = InstrumentationRegistry.getInstrumentation().context.assets.open("bip39/vectors.txt")
            .bufferedReader().use { it.readText() }
        // The same layout PublishedWalletVectors reads: entropy, mnemonic, seed and passphrase, separated by tabs.
        val rows = text.lineSequence()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.split('\t') }
            .toList()
        assertTrue("the vectors file has ${rows.size} rows", rows.size >= 8)
        for (row in rows) {
            require(row.size == 4) { "row ${row[0]} has ${row.size} columns" }
            val seed = Mnemonic.ofChars(row[1].split(' ').map { it.toCharArray() })
                .use { it.deriveSeed(row[3].toCharArray()) }
            assertArrayEquals("vector ${row[0]}", Numeric.hexStringToByteArray(row[2]), seed)
        }
    }

    @Test
    fun aNonAsciiPassphraseIsNormalizedBeforeSeedingOnDevice() {
        // The passphrase and seed MnemonicTest checks on the JVM. NFKD changes the passphrase, so the seed depends
        // on it.
        val expected = Numeric.hexStringToByteArray(
            "07dab8e26c69b6dc92c2371a3cd8d653f9f896578c5eb2b18515398605c43ed1" +
                "19c6c8188b80689dbd2abbe937445c6cdd8ede7ae13b34d293c186467ce3312f",
        )
        val words = (List(23) { "abandon" } + "art").map { it.toCharArray() }
        val seed = Mnemonic.ofChars(words).use { it.deriveSeed("㎍ガバヴァぱばぐゃょぢ".toCharArray()) }
        assertArrayEquals(expected, seed)
    }

    @Test
    fun seedsMatchWeb3jByteForByteOverSeededMnemonics() {
        var asciiCases = 0
        var nonAsciiCases = 0
        for (case in 0 until CASES) {
            val random = Random(case)
            val phrase = MnemonicUtils.generateMnemonic(random.nextBytes(Mnemonic.ENTROPY_BYTES))
            val passphrase = randomPassphrase(random, case)
            if (passphrase.any { it.code >= 0x80 }) nonAsciiCases++ else if (passphrase.isNotEmpty()) asciiCases++

            val expected = MnemonicUtils.generateSeed(phrase, Normalizer.normalize(passphrase, Normalizer.Form.NFKD))
            val actual = Mnemonic.ofChars(phrase.split(' ').map { it.toCharArray() })
                .use { it.deriveSeed(passphrase.toCharArray()) }

            assertArrayEquals("case $case", expected, actual)
        }
        assertTrue(
            "ASCII cases $asciiCases, non-ASCII cases $nonAsciiCases",
            asciiCases > 0 && nonAsciiCases > 0,
        )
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
        const val CASES = 256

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
