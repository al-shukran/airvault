package app.lensly.core.vault

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.Provider
import java.security.SecureRandom
import java.security.Security
import java.security.spec.AlgorithmParameterSpec
import javax.crypto.KeyGeneratorSpi
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The specs that the production key creation hands to the Keystore for the hardware key and for the device check key. Both need a device
 * authentication of the same kinds and are not invalidated by a new biometric enrollment; the device check key's window is the shorter
 * one. A check key made without the rule, or with the hardware key's window, fails here.
 */
@RunWith(RobolectricTestRunner::class)
class HardwareAuthKeySpecTest {

    @Before
    fun capture() {
        AesCapturingKeystore.specs.clear()
        Security.insertProviderAt(AesCapturingKeystore(), 1)
    }

    @After
    fun restore() {
        Security.removeProvider("AndroidKeyStore")
    }

    @Test
    fun bothKeysNeedADeviceAuthenticationOfTheSameKindsAndTheCheckKeysWindowIsShorter() {
        VaultKeystore.createHardwareKey(userAuth = true)
        VaultKeystore.useDeviceCheckKey(userAuth = true)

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
        VaultKeystore.createHardwareKey(userAuth = false)
        VaultKeystore.useDeviceCheckKey(userAuth = false)

        assertEquals(listOf("k1" to false, "k13" to false), AesCapturingKeystore.specs.map { it.keystoreAlias to it.isUserAuthenticationRequired })
    }

    /** Stands in as the AndroidKeyStore provider for AES keys, and keeps every spec a key is made with. It holds no key. */
    class AesCapturingKeystore : Provider("AndroidKeyStore", 1.0, "test") {
        init {
            put("KeyStore.AndroidKeyStore", VaultLockedDeviceTest.CapturingKeystore.EmptyStore::class.java.name)
            put("KeyGenerator.AES", Generator::class.java.name)
        }

        class Generator : KeyGeneratorSpi() {
            override fun engineInit(random: SecureRandom?) = Unit
            override fun engineInit(params: AlgorithmParameterSpec?, random: SecureRandom?) {
                specs += params as KeyGenParameterSpec
            }
            override fun engineInit(keysize: Int, random: SecureRandom?) = Unit
            override fun engineGenerateKey(): SecretKey = SecretKeySpec(ByteArray(32), "AES")
        }

        companion object {
            val specs = mutableListOf<KeyGenParameterSpec>()
        }
    }
}
