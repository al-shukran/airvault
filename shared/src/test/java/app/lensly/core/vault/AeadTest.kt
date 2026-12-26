package app.lensly.core.vault

import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import org.junit.Test

class AeadTest {
    private val key = ByteArray(32) { 7 }
    private val otherKey = ByteArray(32) { 8 }
    private val aad = "wallet-1".toByteArray()
    private val plaintext = "seed material".toByteArray()

    @Test
    fun roundTripsAndAddsIvAndTagOverhead() {
        val blob = Aead.seal(key, aad, plaintext)
        assertEquals(Aead.IV_BYTES + plaintext.size + 16, blob.size)
        assertContentEquals(plaintext, Aead.open(key, aad, blob))
    }

    @Test
    fun wrongKeyOrAadFailsAuthentication() {
        val blob = Aead.seal(key, aad, plaintext)
        assertFailsWith<AEADBadTagException> { Aead.open(otherKey, aad, blob) }
        assertFailsWith<AEADBadTagException> { Aead.open(key, "wallet-2".toByteArray(), blob) }
    }

    @Test
    fun tamperedBlobFailsAuthentication() {
        val blob = Aead.seal(key, aad, plaintext)
        blob[blob.size - 1] = (blob[blob.size - 1].toInt() xor 1).toByte()
        assertFailsWith<AEADBadTagException> { Aead.open(key, aad, blob) }
    }

    @Test
    fun everySealUsesAFreshIv() {
        val first = Aead.seal(key, aad, plaintext)
        val second = Aead.seal(key, aad, plaintext)
        assertFalse(first.copyOf(Aead.IV_BYTES).contentEquals(second.copyOf(Aead.IV_BYTES)))
    }

    @Test
    fun refusesARepeatedIvUnderOneKey() {
        val fixed = fixedRandom(0x42)
        val sealedKey = ByteArray(32) { 0x21 }
        val first = Aead.seal(sealedKey, aad, plaintext, fixed)
        assertFailsWith<NonceReuseException> { Aead.seal(sealedKey, aad, plaintext, fixed) }

        // Another key may use the same IV.
        val other = ByteArray(32) { 0x22 }
        val blob = Aead.seal(other, aad, plaintext, fixed)
        assertContentEquals(first.copyOf(Aead.IV_BYTES), blob.copyOf(Aead.IV_BYTES))
        assertContentEquals(plaintext, Aead.open(other, aad, blob))
    }

    @Test
    fun refusesARepeatedIvWithAKeystoreKey() {
        val keystoreKey = SecretKeySpec(ByteArray(32) { 0x31 }, "AES")
        val iv = ByteArray(Aead.IV_BYTES) { 0x5a }
        fun cipher(): Cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, keystoreKey, GCMParameterSpec(128, iv))
        }

        val blob = Aead.sealWithInitializedCipher(keystoreKey, aad, plaintext, cipher())
        assertContentEquals(plaintext, Aead.openWithKeystore(keystoreKey, aad, blob))
        assertFailsWith<NonceReuseException> { Aead.sealWithInitializedCipher(keystoreKey, aad, plaintext, cipher()) }
    }

    private fun fixedRandom(value: Int): SecureRandom = object : SecureRandom() {
        override fun nextBytes(bytes: ByteArray) = bytes.fill(value.toByte())
    }
}
