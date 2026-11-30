package app.lensly.core.wallet

import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.Normalizer
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import org.web3j.crypto.MnemonicUtils
import org.web3j.utils.Numeric

/**
 * BIP39 mnemonics as Lensly uses them: 24 English words encoding 256 bits of entropy.
 *
 * The words, their entropy and the derived seed live in buffers this instance owns, and [wipe] zeroes every one of
 * them. Create one for a single operation and use it with `use { }`, so it is wiped afterwards. A wiped instance is an
 * empty list to a screen that still holds it: [size] is 0, [get] throws [IndexOutOfBoundsException], and [iterator] is
 * empty, so the screen can recompose without reading zeroed words. [equals] and [hashCode] compare by identity. [text]
 * and [deriveSeed] throw [IllegalStateException].
 *
 * The [List] view lets screens and records read the words one at a time. Each [get] decodes a word from the buffer
 * into a short-lived String. [text] returns a wipeable copy for callers that can handle one.
 */
class Mnemonic private constructor(
    /** The 24 words joined by single spaces, as lowercase ASCII characters. */
    private val wordChars: CharArray,
    /** The 32 bytes of entropy the words encode. */
    private val entropy: ByteArray,
) : AbstractList<String>(), AutoCloseable {

    /** The 64-byte BIP39 seed, filled by [deriveSeed] and zeroed by [wipe]. */
    private val seed = ByteArray(SEED_BYTES)

    /** Read by the screen that holds the instance and written by [wipe], which may run on another thread. */
    @Volatile
    private var wiped = false

    override val size: Int
        get() = if (wiped) 0 else WORD_COUNT

    override fun get(index: Int): String {
        val count = size
        if (index < 0 || index >= count) throw IndexOutOfBoundsException("index $index, size $count")
        var start = 0
        var word = 0
        while (word < index) {
            while (wordChars[start] != WORD_SEPARATOR) start++
            start++
            word++
        }
        var end = start
        while (end < wordChars.size && wordChars[end] != WORD_SEPARATOR) end++
        return String(wordChars, start, end - start)
    }

    /** A fresh copy of the 24 words joined by spaces, for display. The caller must wipe the returned array. */
    fun text(): CharArray {
        checkLive()
        return wordChars.copyOf()
    }

    /**
     * The 64-byte BIP39 seed for this mnemonic and [passphrase]. A fresh copy is returned; the caller must wipe it. The
     * passphrase is NFKD-normalized as BIP39 requires. The caller keeps ownership of [passphrase] and must wipe it.
     */
    fun deriveSeed(passphrase: CharArray): ByteArray {
        checkLive()
        val derived = seedOf(wordChars, passphrase)
        derived.copyInto(seed)
        return derived
    }

    /** [deriveSeed] for a passphrase held as a String. The copy made here is zeroed; the String is the caller's. */
    fun deriveSeed(passphrase: String = ""): ByteArray {
        val chars = passphrase.toCharArray()
        try {
            return deriveSeed(chars)
        } finally {
            chars.fill('\u0000')
        }
    }

    /** Zeroes every buffer this instance owns. Safe to call more than once. */
    fun wipe() {
        wordChars.fill('\u0000')
        entropy.fill(0)
        seed.fill(0)
        wiped = true
    }

    override fun close() = wipe()

    /** Redacted. [AbstractList] would print every word, so a log line or a string template would leak them. */
    override fun toString(): String = "Mnemonic(redacted)"

    /**
     * A wiped instance compares by identity, because its contents are gone. A screen that recomposes with a reference
     * to it therefore compares safely instead of reading zeroed buffers.
     */
    override fun equals(other: Any?): Boolean = if (wiped) this === other else super.equals(other)

    /** The identity hash of a wiped instance, since a content hash would read the zeroed buffers. */
    override fun hashCode(): Int = if (wiped) System.identityHashCode(this) else super.hashCode()

    /** A wiped instance has no words left to iterate, so it iterates as empty rather than throwing. */
    override fun iterator(): Iterator<String> = if (wiped) emptyList<String>().iterator() else super.iterator()

    private fun checkLive() {
        check(!wiped) { "Mnemonic has been wiped" }
    }

    companion object {
        const val WORD_COUNT = 24
        const val ENTROPY_BYTES = 32

        private const val SEED_BYTES = 64
        private const val BITS_PER_WORD = 11
        private const val CHECKSUM_BITS = 8 // ENT / 32 for 256-bit entropy
        private const val WORD_SEPARATOR = ' '
        private const val HMAC_SHA512 = "HmacSHA512"
        private const val PBKDF2_ROUNDS = 2048

        /** A word compared by its characters, so a lookup needs no String. */
        private class WordKey(private val chars: CharArray) {
            override fun equals(other: Any?): Boolean = other is WordKey && chars.contentEquals(other.chars)
            override fun hashCode(): Int = chars.contentHashCode()
        }

        private val wordIndex: Map<WordKey, Int> by lazy {
            MnemonicUtils.getWords().withIndex().associate { (index, word) -> WordKey(word.toCharArray()) to index }
        }

        /** Generates 24 words from 256 bits read from [random]. */
        fun generate(random: SecureRandom = SecureRandom()): Mnemonic {
            val entropy = ByteArray(ENTROPY_BYTES)
            try {
                random.nextBytes(entropy)
                return fromEntropy(entropy)
            } finally {
                entropy.fill(0)
            }
        }

        /** Encodes exactly 32 bytes of entropy as 24 words. The caller keeps ownership of [entropy]. */
        fun fromEntropy(entropy: ByteArray): Mnemonic {
            require(entropy.size == ENTROPY_BYTES) { "entropy must be $ENTROPY_BYTES bytes" }
            val words = MnemonicUtils.generateMnemonic(entropy)
            return Mnemonic(words.toCharArray(), entropy.copyOf())
        }

        /** Takes exactly 24 lowercase English BIP39 words whose checksum matches. */
        fun of(words: List<String>): Mnemonic {
            val chars = words.map { it.toCharArray() }
            try {
                return ofChars(chars)
            } finally {
                chars.forEach { it.fill('\u0000') }
            }
        }

        /**
         * Takes exactly 24 lowercase English BIP39 words whose checksum matches, each as its own character array. The
         * instance copies the words, so the caller keeps [words] and must wipe them.
         */
        fun ofChars(words: List<CharArray>): Mnemonic {
            val entropy = entropyOf(words) ?: throw IllegalArgumentException("not a valid 24-word BIP39 mnemonic")
            return Mnemonic(joined(words), entropy)
        }

        /** True only for exactly 24 lowercase English BIP39 words whose checksum matches. */
        fun isValid(words: List<String>): Boolean = try {
            of(words).close()
            true
        } catch (e: IllegalArgumentException) {
            false
        }

        /**
         * The 64-byte BIP39 seed. Throws [IllegalArgumentException] unless [words] pass [isValid]. A [Mnemonic]
         * instance derives the seed from its own buffers; a plain list is wrapped for the call and wiped after it.
         */
        fun toSeed(words: List<String>, passphrase: String = ""): ByteArray {
            if (words is Mnemonic) return words.deriveSeed(passphrase)
            return of(words).use { it.deriveSeed(passphrase) }
        }

        /**
         * The 64-byte BIP39 seed of the space-joined ASCII [joinedWords] and [passphrase]: PBKDF2-HMAC-SHA512 with 2048
         * rounds, the password being the words and the salt "mnemonic" followed by the NFKD-normalized passphrase. The
         * words are not checked here. The caller zeroes the result.
         */
        internal fun seedOf(joinedWords: CharArray, passphrase: CharArray): ByteArray {
            // Lowercase ASCII words, so each character is one UTF-8 byte.
            val password = ByteArray(joinedWords.size) { joinedWords[it].code.toByte() }
            val salt = saltOf(passphrase)
            try {
                return pbkdf2HmacSha512(password, salt)
            } finally {
                password.fill(0)
                salt.fill(0)
            }
        }

        /**
         * "mnemonic" followed by the NFKD form of [passphrase] as UTF-8, in a new array the caller zeroes. ASCII is
         * unchanged by NFKD and never leaves the array. Any other passphrase is copied to a String by
         * java.text.Normalizer, which copies its input both to check it and to normalize it; those Strings cannot be
         * zeroed.
         */
        private fun saltOf(passphrase: CharArray): ByteArray {
            val text = CharBuffer.wrap(passphrase)
            val nfkd: CharSequence = when {
                passphrase.all { it < '\u0080' } -> text
                Normalizer.isNormalized(text, Normalizer.Form.NFKD) -> text
                else -> Normalizer.normalize(text, Normalizer.Form.NFKD)
            }
            val encoded = utf8Of(nfkd)
            try {
                return "mnemonic".toByteArray(Charsets.UTF_8) + encoded
            } finally {
                encoded.fill(0)
            }
        }

        /**
         * The UTF-8 bytes of [text], with unmappable characters replaced as String.getBytes does. The caller
         * zeroes them.
         */
        private fun utf8Of(text: CharSequence): ByteArray {
            val encoder = Charsets.UTF_8.newEncoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE)
            // UTF-8 takes at most 3 bytes per UTF-16 unit, so the buffer cannot overflow.
            val out = ByteBuffer.allocate(text.length * 3)
            try {
                encoder.encode(CharBuffer.wrap(text), out, true)
                encoder.flush(out)
                out.flip()
                val bytes = ByteArray(out.remaining())
                out.get(bytes)
                return bytes
            } finally {
                out.array().fill(0)
            }
        }

        /**
         * PBKDF2 with HMAC-SHA512 for the one 64-byte block BIP39 needs, at 2048 rounds (RFC 8018). The caller zeroes
         * [password] and [salt]. The JCE keeps its own copy of the key, which this cannot zero.
         */
        private fun pbkdf2HmacSha512(password: ByteArray, salt: ByteArray): ByteArray {
            val mac = Mac.getInstance(HMAC_SHA512)
            mac.init(SecretKeySpec(password, HMAC_SHA512))
            mac.update(salt)
            mac.update(byteArrayOf(0, 0, 0, 1)) // INT(1), big-endian
            var u = mac.doFinal() // U1 = PRF(password, salt || INT(1))
            val result = u.copyOf() // T1 starts as U1 and is XORed with each later U
            var done = false
            try {
                repeat(PBKDF2_ROUNDS - 1) {
                    val next = mac.doFinal(u) // Uj = PRF(password, U(j-1))
                    u.fill(0)
                    u = next
                    for (i in result.indices) result[i] = (result[i].toInt() xor u[i].toInt()).toByte()
                }
                done = true
                return result
            } finally {
                u.fill(0)
                if (!done) result.fill(0)
            }
        }

        /** Copies [words] into one space-separated character buffer. */
        private fun joined(words: List<CharArray>): CharArray {
            val chars = CharArray(words.sumOf { it.size } + words.size - 1)
            var at = 0
            for ((index, word) in words.withIndex()) {
                if (index > 0) chars[at++] = WORD_SEPARATOR
                word.copyInto(chars, at)
                at += word.size
            }
            return chars
        }

        /**
         * The 32 bytes of entropy [words] encode, or null when they are not exactly 24 valid words. The caller owns the
         * returned array and must wipe it.
         */
        private fun entropyOf(words: List<CharArray>): ByteArray? {
            if (words.size != WORD_COUNT) return null
            var bits = BigInteger.ZERO
            for (word in words) {
                val index = wordIndex[WordKey(word)] ?: return null
                bits = bits.shiftLeft(BITS_PER_WORD).or(BigInteger.valueOf(index.toLong()))
            }
            // 264 bits: 256 bits of entropy followed by the first 8 bits of SHA-256(entropy).
            val entropy = Numeric.toBytesPadded(bits.shiftRight(CHECKSUM_BITS), ENTROPY_BYTES)
            val checksum = bits.toInt() and 0xff
            val expected = MessageDigest.getInstance("SHA-256").digest(entropy)[0].toInt() and 0xff
            if (checksum == expected) return entropy
            entropy.fill(0)
            return null
        }
    }
}
