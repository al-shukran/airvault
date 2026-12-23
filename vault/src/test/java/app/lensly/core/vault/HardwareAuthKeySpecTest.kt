package app.lensly.core.vault

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.security.AlgorithmParameters
import java.security.Key
import java.security.Provider
import java.security.SecureRandom
import java.security.Security
import java.security.spec.AlgorithmParameterSpec
import javax.crypto.CipherSpi
import javax.crypto.KeyGeneratorSpi
import javax.crypto.SecretKey
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The specs that the production key creation hands to the Keystore for the hardware key and for the device check key, through the app's
 * [AndroidKeystoreBackend]. Both need a device authentication of the same kinds and are not invalidated by a new biometric enrollment;
 * the device check key's window is the shorter one. A key made without the rule, or a check key with the hardware key's window, fails here.
 */
@RunWith(RobolectricTestRunner::class)
class HardwareAuthKeySpecTest {

    @Before
    fun capture() {
        AesCapturingKeystore.specs.clear()
        AesCapturingKeystore.invalidatedUses = 0
        Security.insertProviderAt(AesCapturingKeystore(), 1)
    }

    @After
    fun restore() {
        Security.removeProvider("AndroidKeyStore")
    }

    @Test
    fun bothKeysNeedADeviceAuthenticationOfTheSameKindsAndTheCheckKeysWindowIsShorter() {
        val backend = backend(hardwareKeyUserAuth = true)
        backend.createHardwareKey()
        backend.useDeviceCheckKey()

        val (hardware, check) = AesCapturingKeystore.specs
        assertEquals(listOf("k1", "k13"), listOf(hardware.keystoreAlias, check.keystoreAlias))
        for (spec in listOf(hardware, check)) {
            assertTrue(spec.isUserAuthenticationRequired, spec.keystoreAlias)
            assertEquals(
                KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL,
                spec.userAuthenticationType,
                spec.keystoreAlias,
            )
            assertFalse(spec.isInvalidatedByBiometricEnrollment, spec.keystoreAlias)
        }
        assertEquals(30, hardware.userAuthenticationValidityDurationSeconds)
        assertEquals(20, check.userAuthenticationValidityDurationSeconds)
    }

    @Test
    fun theCheckKeyFollowsAHardwareKeyMadeWithoutTheRule() {
        val backend = backend(hardwareKeyUserAuth = false)
        backend.createHardwareKey()
        backend.useDeviceCheckKey()

        assertEquals(listOf("k1" to false, "k13" to false), AesCapturingKeystore.specs.map { it.keystoreAlias to it.isUserAuthenticationRequired })
    }

    @Test
    fun anInvalidatedCheckKeyIsMadeAgainUnderTheSameRule() {
        AesCapturingKeystore.invalidatedUses = 1

        backend(hardwareKeyUserAuth = true).useDeviceCheckKey()

        assertEquals(listOf("k13" to true, "k13" to true), AesCapturingKeystore.specs.map { it.keystoreAlias to it.isUserAuthenticationRequired })
    }

    private fun backend(hardwareKeyUserAuth: Boolean) = AndroidKeystoreBackend(RuntimeEnvironment.getApplication(), hardwareKeyUserAuth)

    /**
     * Stands in as the AndroidKeyStore provider for AES keys, and keeps every spec a key is made with. It holds no key. Its cipher refuses
     * the first [invalidatedUses] uses as Android refuses an invalidated key, and encrypts nothing.
     */
    class AesCapturingKeystore : Provider("AndroidKeyStore", 1.0, "test") {
        init {
            put("KeyStore.AndroidKeyStore", VaultLockedDeviceTest.CapturingKeystore.EmptyStore::class.java.name)
            put("KeyGenerator.AES", Generator::class.java.name)
            put("Cipher.AES/GCM/NoPadding", KeystoreCipher::class.java.name)
        }

        class Generator : KeyGeneratorSpi() {
            override fun engineInit(random: SecureRandom?) = Unit
            override fun engineInit(params: AlgorithmParameterSpec?, random: SecureRandom?) {
                specs += params as KeyGenParameterSpec
            }
            override fun engineInit(keysize: Int, random: SecureRandom?) = Unit
            override fun engineGenerateKey(): SecretKey = KeystoreKey()
        }

        /** A key with no key material to read, as a Keystore key is, so no other provider's cipher takes it. */
        class KeystoreKey : SecretKey {
            override fun getAlgorithm(): String = "AES"
            override fun getFormat(): String? = null
            override fun getEncoded(): ByteArray? = null
        }

        class KeystoreCipher : CipherSpi() {
            private fun use() {
                if (invalidatedUses > 0) {
                    invalidatedUses--
                    throw KeyPermanentlyInvalidatedException()
                }
            }

            override fun engineInit(opmode: Int, key: Key?, random: SecureRandom?) = use()
            override fun engineInit(opmode: Int, key: Key?, params: AlgorithmParameterSpec?, random: SecureRandom?) = use()
            override fun engineInit(opmode: Int, key: Key?, params: AlgorithmParameters?, random: SecureRandom?) = use()
            override fun engineSetMode(mode: String?) = Unit
            override fun engineSetPadding(padding: String?) = Unit
            override fun engineGetBlockSize(): Int = 16
            override fun engineGetOutputSize(inputLen: Int): Int = inputLen
            override fun engineGetIV(): ByteArray? = null
            override fun engineGetParameters(): AlgorithmParameters? = null
            override fun engineUpdate(input: ByteArray?, offset: Int, len: Int): ByteArray = ByteArray(len)
            override fun engineUpdate(input: ByteArray?, offset: Int, len: Int, output: ByteArray?, outputOffset: Int): Int = len
            override fun engineDoFinal(input: ByteArray?, offset: Int, len: Int): ByteArray = ByteArray(len)
            override fun engineDoFinal(input: ByteArray?, offset: Int, len: Int, output: ByteArray?, outputOffset: Int): Int = len
        }

        companion object {
            val specs = mutableListOf<KeyGenParameterSpec>()
            var invalidatedUses = 0
        }
    }
}
