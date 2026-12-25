package app.lensly.core.vault

import java.security.MessageDigest
import javax.crypto.SecretKey

/** Thrown when sealing would reuse a nonce under a key. With AES-GCM a repeated nonce leaks plaintext and allows tag forgery. */
class NonceReuseException : IllegalStateException("Refusing to seal: this key has already used this nonce.")

/**
 * Remembers the recent nonces used under each key of one registry, so a repeated random draw is refused before a blob is
 * written. Each key keeps its last [maxNoncesPerKey] nonces in first-in-first-out order, and the registry keeps at most
 * [maxKeys] keys, evicting the least recently used key, so its memory stays bounded.
 *
 * A byte-array key is named by the SHA-256 of its bytes, so the key itself is not retained. Keystore keys share one bucket:
 * their bytes cannot be read (reading them may itself be a Keystore operation), so a collision between two different keys
 * can only refuse a seal when the random source is already broken.
 */
internal class NonceRegistry(private val maxKeys: Int, private val maxNoncesPerKey: Int) {
    init {
        require(maxKeys > 0) { "maxKeys must be positive" }
        require(maxNoncesPerKey > 0) { "maxNoncesPerKey must be positive" }
    }

    private class KeyId(val digest: ByteArray?) {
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
            size > maxKeys
    }

    /** Records [nonce] under byte-array [key], throwing [NonceReuseException] when the pair was seen before. */
    fun claim(key: ByteArray, nonce: ByteArray) = claim(KeyId.of(key), nonce)

    /** Records [nonce] under the shared Keystore bucket, throwing [NonceReuseException] when it was seen before. */
    fun claimKeystore(nonce: ByteArray) = claim(keystoreKey, nonce)

    private fun claim(key: KeyId, nonce: ByteArray) {
        val entry = Nonce(nonce.copyOf())
        synchronized(lock) {
            val used = keys.getOrPut(key) { LinkedHashMap(16, 0.75f) }
            if (used.containsKey(entry)) throw NonceReuseException()
            used[entry] = true
            if (used.size > maxNoncesPerKey) {
                val oldest = used.entries.iterator()
                oldest.next()
                oldest.remove()
            }
        }
    }

    /** How many keys the registry holds. */
    fun keyCount(): Int = synchronized(lock) { keys.size }

    /** How many nonces the registry holds for byte-array [key]. */
    fun nonceCount(key: ByteArray): Int = synchronized(lock) { keys[KeyId.of(key)]?.size ?: 0 }

    /** Retained key digests and nonce entries with a fixed per-entry overhead, in bytes. Used by tests to check the bound. */
    fun retainedBytes(): Long = synchronized(lock) {
        keys.entries.sumOf { (key, used) -> (key.digest?.size ?: 0).toLong() + used.size.toLong() * NONCE_ENTRY_BYTES }
    }

    private companion object {
        /** A 12-byte nonce copy plus its map node, Nonce object and byte-array header, rounded up. */
        const val NONCE_ENTRY_BYTES = 12L + 64L
    }
}

/**
 * The registry of [Aead]'s long-lived keys. Each keeps its last [MAX_NONCES_PER_KEY] nonces, and at most [MAX_KEYS] keys
 * are kept in least-recently-used order. A byte-array key is named by the SHA-256 of its bytes; all Keystore keys share
 * one bucket because their bytes cannot be read (reading them may itself be a Keystore operation).
 */
internal object UsedNonces {
    const val MAX_KEYS = 64
    const val MAX_NONCES_PER_KEY = 4096

    private val registry = NonceRegistry(MAX_KEYS, MAX_NONCES_PER_KEY)

    /** Records [nonce] under software [key], throwing [NonceReuseException] when the pair was seen before. */
    fun claim(key: ByteArray, nonce: ByteArray) = registry.claim(key, nonce)

    /** Records [nonce] under the shared Keystore bucket, throwing [NonceReuseException] when it was seen before. */
    fun claim(@Suppress("UNUSED_PARAMETER") key: SecretKey, nonce: ByteArray) = registry.claimKeystore(nonce)
}

/**
 * The separate registry of [MediaEnvelope]'s one-use file keys, with the same bounds as [UsedNonces]. It is kept apart so
 * ordinary photo saves do not evict long-lived vault, wallet, pad or Lumio keys from [UsedNonces].
 */
internal object UsedMediaNonces {
    private val registry = NonceRegistry(UsedNonces.MAX_KEYS, UsedNonces.MAX_NONCES_PER_KEY)

    /** Records [nonce] under media file [key], throwing [NonceReuseException] when the pair was seen before. */
    fun claim(key: ByteArray, nonce: ByteArray) = registry.claim(key, nonce)
}
