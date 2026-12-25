package app.lensly.core.wallet

import app.lensly.core.vault.PasswordForm
import java.io.File
import java.security.SecureRandom
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Robolectric: a non-ASCII passphrase reaches android.icu in [PasswordForm], which a plain JVM test does not have (#3066). */
@RunWith(RobolectricTestRunner::class)
class MnemonicTest {

    // BIP39 vector for 256 zero bits of entropy.
    private val artMnemonic = List(23) { "abandon" } + "art"

    @Test
    fun zeroEntropyEncodesToBip39Vector() {
        assertEquals(artMnemonic, Mnemonic.fromEntropy(ByteArray(32)))
    }

    @Test
    fun seedMatchesBip39VectorWithTrezorPassphrase() {
        // Source: trezor/python-mnemonic vectors.json, english entry for 32 zero bytes.
        assertEquals(
            "bda85446c68413707090a52022edd26a1c9462295029f2e60cd7c4f2bbd3097" +
                "170af7a4d73245cafa9c3cca8d561a7c3de6f5d4a10be8ed2a5e608d68f92fcc8",
            Mnemonic.toSeed(artMnemonic, "TREZOR").toHex(),
        )
    }

    @Test
    fun passphraseIsNfkdNormalizedBeforeSeeding() {
        // BIP39 normalization vector (Japanese passphrase). Independent check: Python
        // hashlib.pbkdf2_hmac('sha512', mnemonic, 'mnemonic' + NFKD(passphrase), 2048, 64).
        // Without NFKD, web3j gives 90e02c4d... instead.
        val passphrase = "㎍ガバヴァぱばぐゃょぢ"
        assertEquals(
            "07dab8e26c69b6dc92c2371a3cd8d653f9f896578c5eb2b18515398605c43ed1" +
                "19c6c8188b80689dbd2abbe937445c6cdd8ede7ae13b34d293c186467ce3312f",
            Mnemonic.toSeed(artMnemonic, passphrase).toHex(),
        )
    }

    /**
     * A non-ASCII passphrase is normalized only in [PasswordForm]'s buffer, which is zeroed and never grew (#3066). java.text.Normalizer,
     * used before, copied the passphrase into Strings that cannot be zeroed and used no such buffer.
     */
    @Test
    fun aNonAsciiPassphraseIsNormalizedOnlyInAWipedBuffer() {
        val seen = mutableListOf<StringBuilder>()
        PasswordForm.bufferSeen = { seen += it }
        val passphrase = "㎍ガバヴァぱばぐゃょぢ".toCharArray()
        val seed = try {
            Mnemonic.seedOf(artMnemonic.joinToString(" ").toCharArray(), passphrase)
        } finally {
            PasswordForm.bufferSeen = null
        }

        assertEquals(
            "07dab8e26c69b6dc92c2371a3cd8d653f9f896578c5eb2b18515398605c43ed1" +
                "19c6c8188b80689dbd2abbe937445c6cdd8ede7ae13b34d293c186467ce3312f",
            seed.toHex(),
        )
        assertEquals(1, seen.size, "the passphrase was not normalized in PasswordForm's wiped buffer")
        val buffer = seen.single()
        assertEquals(18 * passphrase.size + 16, buffer.capacity(), "the buffer kept the capacity it was created with")
        for (i in 0 until buffer.length) assertEquals('\u0000', buffer[i], "character $i of the buffer is zeroed")
    }

    @Test
    fun generateTakesEntropyFromSuppliedRandom() {
        val zeros = object : SecureRandom() {
            override fun nextBytes(bytes: ByteArray) = bytes.fill(0)
        }
        assertEquals(artMnemonic, Mnemonic.generate(zeros))
    }

    @Test
    fun generatedMnemonicsAreValid24Words() {
        repeat(20) {
            val words = Mnemonic.generate()
            assertEquals(24, words.size)
            assertTrue(Mnemonic.isValid(words))
        }
    }

    @Test
    fun generatedMnemonicsDiffer() {
        assertNotEquals(Mnemonic.generate(), Mnemonic.generate())
    }

    @Test
    fun acceptsValidMnemonic() {
        assertTrue(Mnemonic.isValid(artMnemonic))
    }

    @Test
    fun rejectsBadChecksum() {
        // 24 x "abandon" is all-zero entropy, whose checksum is 0x66, not 0x00.
        assertFalse(Mnemonic.isValid(List(24) { "abandon" }))
        // Changing the last word breaks the checksum.
        assertFalse(Mnemonic.isValid(artMnemonic.dropLast(1) + "abandon"))
        // Changing the first word changes the entropy without fixing the checksum.
        assertFalse(Mnemonic.isValid(listOf("ability") + artMnemonic.drop(1)))
    }

    @Test
    fun rejectsTwelveWords() {
        val twelve = artMnemonic.take(12)
        assertFalse(Mnemonic.isValid(twelve))
        assertFailsWith<IllegalArgumentException> { Mnemonic.toSeed(twelve) }
    }

    @Test
    fun rejectsUnknownWord() {
        assertFalse(Mnemonic.isValid(listOf("notaword") + artMnemonic.drop(1)))
    }

    @Test
    fun toSeedRejectsBadChecksum() {
        assertFailsWith<IllegalArgumentException> {
            Mnemonic.toSeed(artMnemonic.dropLast(1) + "abandon")
        }
    }

    @Test
    fun fromEntropyRejectsWrongLength() {
        assertFailsWith<IllegalArgumentException> { Mnemonic.fromEntropy(ByteArray(16)) }
    }

    @Test
    fun toStringDoesNotPrintTheWords() {
        val mnemonic = Mnemonic.of(artMnemonic)
        try {
            assertEquals("Mnemonic(redacted)", mnemonic.toString())
            assertEquals("Mnemonic(redacted)", "$mnemonic")
        } finally {
            mnemonic.wipe()
        }
    }

    /**
     * The path from the word and passphrase arrays to the seed builds no String of them and never reads the word list, whose get makes
     * one (#1916). WalletStoreSecretWipeTest scans the store's side of the path.
     */
    @Test
    fun theCharArrayPathBuildsNoString() {
        val file = File(MNEMONIC)
        assertTrue(file.isFile, "$MNEMONIC is not found from ${File("").absolutePath}")

        assertEquals(
            emptyList(),
            SecretStringScan.findings(file.readText(), CHAR_ARRAY_PATH, SecretStringScan.stringCopies + SecretStringScan.insideMnemonic),
            "$MNEMONIC builds a String on the CharArray path",
        )
    }

    /**
     * Encoding entropy into words builds the character array directly and never calls web3j's [MnemonicUtils.generateMnemonic],
     * whose result is a String of all 24 words that cannot be zeroed and outlives [Mnemonic.wipe].
     */
    @Test
    fun theEntropyPathBuildsNoString() {
        val file = File(MNEMONIC)
        assertTrue(file.isFile, "$MNEMONIC is not found from ${File("").absolutePath}")

        assertEquals(
            emptyList(),
            SecretStringScan.findings(file.readText(), ENTROPY_PATH, SecretStringScan.stringCopies + SecretStringScan.insideMnemonic),
            "$MNEMONIC builds a String from the entropy",
        )
    }

    @Test
    fun theStringScanFlagsAPlantedCopy() {
        val clean = """
            class Store {
                fun use(words: CharArray, out: java.nio.CharBuffer) {
                    // String(words) in a comment is not a call
                    check(words.isNotEmpty()) { "String(words) in a message is not a call" }
                    out.get(words)
                    words.fill(' ')
                }

                fun other(words: CharArray) = String(words)
            }
        """.trimIndent()
        val use = listOf("fun use(")
        val all = SecretStringScan.stringCopies + SecretStringScan.insideMnemonic
        assertEquals(emptyList(), SecretStringScan.findings(clean, use, all), "comments, literals, other functions and out.get are not flagged")

        val planted = listOf(
            "val copy = String(words)" to "String(",
            "val copy = String.valueOf(words)" to "String.valueOf(",
            "val copy = words.toString()" to ".toString(",
            "val copy = words.joinToString()" to "joinToString",
            "val copy = words.concatToString()" to "concatToString",
            "val copy = StringBuilder().append(words)" to "StringBuilder",
            "val copy = Mnemonic.of(listOf())" to "Mnemonic.of(",
            "val copy = Mnemonic.toSeed(listOf())" to "Mnemonic.toSeed(",
            "val copy = MnemonicUtils.generateMnemonic(entropy)" to "MnemonicUtils.generateMnemonic(",
            "val copy = mnemonic.deriveSeed()" to "deriveSeed( with a String",
            "val copy = mnemonic.deriveSeed(\"\")" to "deriveSeed( with a String",
            "val copy = mnemonic.deriveSeed(passphrase.orEmpty())" to "deriveSeed( with a String",
            "val copy = get(0)" to "get(",
            "val copy = this[0]" to "get(",
            "val copy = of(listOf())" to "of(",
            "val copy = toSeed(listOf())" to "toSeed(",
        )
        for ((call, label) in planted) {
            val source = clean.replace("words.fill(' ')", call)
            assertEquals(listOf("line 6: $label"), SecretStringScan.findings(source, use, all), call)
        }
        assertEquals(emptyList(), SecretStringScan.findings(clean.replace("words.fill(' ')", "mnemonic.deriveSeed(words)"), use, all))
        assertFailsWith<IllegalStateException> { SecretStringScan.findings(clean, listOf("fun gone(")) }
    }

    private companion object {
        const val MNEMONIC = "src/main/java/app/lensly/core/wallet/Mnemonic.kt"

        /** The declarations that turn entropy into the words. */
        val ENTROPY_PATH = listOf(
            "fun generate(random: SecureRandom",
            "fun fromEntropy(entropy: ByteArray)",
            "fun encodeWords(entropy: ByteArray)",
        )

        /** The declarations of the functions that carry the word and passphrase arrays to the seed. */
        val CHAR_ARRAY_PATH = listOf(
            "fun ofChars(words: List<CharArray>)",
            "fun deriveSeed(passphrase: CharArray)",
            "fun text(): CharArray",
            "fun wipe()",
            "fun checkLive()",
            "fun seedOf(joinedWords: CharArray, passphrase: CharArray)",
            "fun saltOf(passphrase: CharArray)",
            "fun utf8Of(text: CharSequence)",
            "fun pbkdf2HmacSha512(password: ByteArray, salt: ByteArray)",
            "fun joined(words: List<CharArray>)",
            "fun entropyOf(words: List<CharArray>)",
        )
    }
}
