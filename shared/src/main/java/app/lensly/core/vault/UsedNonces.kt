package app.lensly.core.vault

import java.security.MessageDigest
import javax.crypto.SecretKey

/** Thrown when sealing would reuse a nonce under a key. With AES-GCM a repeated nonce leaks plaintext and allows tag forgery. */
class NonceReuseException : IllegalStateException("Refusing to seal: this key has already used this nonce.")

/**
 * Remembers the recent nonces used under each key, so a repeated random draw is refused before [Aead] or [MediaEnvelope]
 * writes a blob. Each key keeps its last [MAX_NONCES_PER_KEY] nonces and the registry keeps its last [MAX_KEYS] keys, both
 * in least-recently-used order, so its memory stays bounded.
 *
 * A byte-array key is named by the SHA-256 of its bytes. A Keystore key's bytes cannot be read (reading them may itself be a
 * Keystore operation), so all Keystore keys share one bucket: a collision between two different keys can only refuse a seal
 * when the random source is already broken.
 */
internal object UsedNonces {
    const val MAX_KEYS = 64
    const val MAX_NONCES_PER_KEY = 4096

    private class KeyId(private val digest: ByteArray?) {
        override fun equals(other: Any?): Boolean = when {
            other !is KeyId -> false
            digest == null -> other.digest == null
            other.digest == null -> false
            else -> digest.contentEquals(other.digest)
        }

        override fun hashCode(): Int = digest?.contentHashCode() ?: 0

        companion object {
            fun of(key: ByteArray): KeyId = KeyId(MessageDigest.getInstance("SHA-256").digest(key))
        }
    }

    private class Nonce(private val bytes: ByteArray) {
        override fun equals(other: Any?): Boolean = other is Nonce && bytes.contentEquals(other.bytes)
        override fun hashCode(): Int = bytes.contentHashCode()
    }

    /** All Keystore keys share this one id. */
    private val keystoreKey = KeyId(null)

    private val lock = Any()

    private val keys = object : LinkedHashMap<KeyId, LinkedHashMap<Nonce, Boolean>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<KeyId, LinkedHashMap<Nonce, Boolean>>): Boolean =
            size > MAX_KEYS
    }

    /** Records [nonce] under software [key], throwing [NonceReuseException] when the pair was seen before. */
    fun claim(key: ByteArray, nonce: ByteArray) = claim(KeyId.of(key), nonce)

    /** Records [nonce] under the shared Keystore bucket, throwing [NonceReuseException] when it was seen before. */
    fun claim(@Suppress("UNUSED_PARAMETER") key: SecretKey, nonce: ByteArray) = claim(keystoreKey, nonce)

    private fun claim(key: KeyId, nonce: ByteArray) {
        val entry = Nonce(nonce.copyOf())
        synchronized(lock) {
            val used = keys.getOrPut(key) {
                object : LinkedHashMap<Nonce, Boolean>(16, 0.75f, true) {
                    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Nonce, Boolean>): Boolean =
                        size > MAX_NONCES_PER_KEY
                }
            }
            if (used.containsKey(entry)) throw NonceReuseException()
            used[entry] = true
        }
    }
}
