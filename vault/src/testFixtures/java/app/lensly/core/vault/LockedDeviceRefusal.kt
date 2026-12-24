package app.lensly.core.vault

import java.security.InvalidKeyException
import java.security.ProviderException

/**
 * What AndroidKeyStore throws on a locked device for a key that needs an unlocked one (`setUnlockedDeviceRequired`), made by the
 * platform's own classes. Their constructors are hidden, so they are reached by reflection. A test that uses it runs on Robolectric, which
 * has those classes.
 */
object LockedDeviceRefusal {
    /** `KeymasterDefs.KM_ERROR_DEVICE_LOCKED`. */
    const val DEVICE_LOCKED = -72

    /** What keystore2 adds to the refusal from Android 13 on, as an Android 16 emulator gave it. */
    private const val SERVICE_MESSAGE =
        "system/security/keystore2/src/security_level.rs:328 Caused by: 0: system/security/keystore2/src/enforce"

    /** `android.security.KeyStoreException` for [code], as `KeyStore2.getKeyStoreException` makes it on Android 13 and later. */
    fun keyStoreException(code: Int = DEVICE_LOCKED): Exception {
        val make = Class.forName("android.security.KeyStore2").declaredMethods
            .single { it.name == "getKeyStoreException" && it.parameterCount == 2 }
        make.isAccessible = true
        return make.invoke(null, code, SERVICE_MESSAGE) as Exception
    }

    /** The same on Android 12, whose exception holds the code and the Keymaster message for it, and nothing else. */
    fun keyStoreExceptionOfAndroid12(code: Int = DEVICE_LOCKED): Exception {
        val message = Class.forName("android.security.keymaster.KeymasterDefs")
            .getMethod("getErrorMessage", Int::class.javaPrimitiveType).invoke(null, code) as String
        return Class.forName("android.security.KeyStoreException")
            .getConstructor(Int::class.javaPrimitiveType, String::class.java).newInstance(code, message) as Exception
    }

    /** What `Mac.init` throws for [error]: the framework's own `KeyStoreCryptoOperationUtils.getInvalidKeyException`. */
    fun atInit(error: Exception = keyStoreException()): InvalidKeyException =
        Class.forName("android.security.keystore2.KeyStoreCryptoOperationUtils").methods
            .single { it.name == "getInvalidKeyException" }
            .invoke(null, null, error) as InvalidKeyException

    /** What `Mac.doFinal` throws for [error], when the operation fails after it started. */
    fun atFinish(error: Exception = keyStoreException()): ProviderException = ProviderException("Keystore operation failed", error)

    /** Every form of the refusal, by name: at the start and at the end of the operation, on Android 13 and later and on Android 12. */
    fun all(): Map<String, () -> Exception> = mapOf(
        "init, Android 13 and later" to { atInit() },
        "init, Android 12" to { atInit(keyStoreExceptionOfAndroid12()) },
        "finish, Android 13 and later" to { atFinish() },
        "finish, Android 12" to { atFinish(keyStoreExceptionOfAndroid12()) },
    )
}
