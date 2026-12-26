package app.lensly.core.vault

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import java.io.File
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.ProviderException
import javax.crypto.Cipher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/** What [BiometricUnlock.unlock] found. */
sealed interface BiometricOutcome {
    /** The owner passed the check, and the real vault opened in [session]. The caller keeps the session or closes it. */
    class Unlocked(val session: VaultSession) : BiometricOutcome

    /** The owner did not pass the check, or cancelled it. Nothing changed, and the password is still the way in. */
    data object Declined : BiometricOutcome

    /** Biometric unlock failed, so it is now off and its key and sealed Vault Key are deleted. The password is the way in. */
    data object TurnedOff : BiometricOutcome

    /** The Keystore refused a key because the device counts as locked. Nothing changed, and biometric unlock stays on. */
    data object DeviceLocked : BiometricOutcome

    /** The Keystore threw a transient exception. Nothing changed, biometric unlock stays on, and the owner can try again. */
    data object KeystoreUnavailable : BiometricOutcome
}

/** The Vault Key sealed under the biometric key: the IV (empty for RSA, the GCM IV for the Lumio 1.1.0 form), then the ciphertext. */
class WrappedKey(val iv: ByteArray, val ciphertext: ByteArray)

/**
 * The Keystore and prompt steps of [BiometricUnlock]. The app uses [AndroidBiometricCrypto]. Unit tests use a fake, because the Android
 * Keystore is not on the JVM.
 */
interface BiometricCrypto {
    /** True when the device has a strong biometric enrolled, so the key can be used. */
    fun available(): Boolean

    /** Replaces the biometric key. False when the Keystore refuses a key that is not hardware-backed. */
    fun createKey(): Boolean

    /** Seals [plain] under the biometric key's public half. No prompt. Throws if the key is missing. */
    fun wrap(plain: ByteArray): WrappedKey

    /**
     * Asks for the owner's biometric, then unwraps [wrapped]. Null when the owner does not pass. Throws if the key is missing or invalidated.
     */
    suspend fun unwrap(wrapped: WrappedKey): ByteArray?

    /** Deletes the biometric key in both forms, the current one and Lumio 1.1.0's, whichever there is. */
    fun deleteKey()

    /**
     * Asks for the owner's biometric, then unwraps [wrapped], sealed in the Lumio 1.1.0 form under Lumio 1.1.0's key. Null when the owner
     * does not pass. Throws if that key is missing or invalidated.
     */
    suspend fun unwrapReleased(wrapped: WrappedKey): ByteArray? = throw VaultException("There is no Lumio 1.1.0 biometric key.")

    /** Deletes Lumio 1.1.0's biometric key, if there is one. The current key stays. */
    fun deleteReleasedKey() {}
}

/**
 * Lumio's opt-in biometric unlock. The real Vault Key is sealed under the public half of a Keystore key pair, and its private half needs a
 * strong biometric for every use. Only the ciphertext is kept, in [BLOB_FILE_NAME] in the vault's folder. That file exists exactly while
 * biometric unlock is on. It is written in three places: by [enable], once the owner's biometric has opened the seal; by [unlock], when it
 * seals again in the current form a Vault Key that the owner's biometric opened from the Lumio 1.1.0 form; and by the Duress promotion,
 * which seals the promoted Vault Key without a prompt. It is deleted when the setting goes off, when the key is invalidated, or when the
 * vault is wiped. The password always works, and it is never replaced.
 *
 * Lumio 1.1.0 sealed the same value under an AES key of its own (see [VaultKeystore]), and kept the GCM IV, then the ciphertext. The form
 * of the file is read from its length alone (see [isReleasedForm]), never from which key the Keystore holds: a file of that form opens
 * with the 1.1.0 key, any other with the current key. The first biometric unlock opens a 1.1.0 file with the prompt, seals the Vault Key
 * again in the current form, and only after the new file is written deletes the 1.1.0 key if the Keystore lets it. Every writer of the
 * current form deletes that key the same way, and a key the Keystore keeps opens nothing.
 *
 * The Vault Key is the secret the password opens. It is copied only to seal it and to unlock, and each copy is zeroed after use. A Duress
 * Password unlock promotes the Decoy Vault and seals the promoted Vault Key in the file again, so biometric unlock stays on for it when
 * the real vault had it on (see `Vault.promoteLocked`). A stop before that seal leaves the promotion marker, and then the next password unlock
 * seals it again or deletes it, and a biometric unlock deletes it unopened.
 */
class BiometricUnlock internal constructor(
    private val file: File,
    private val crypto: BiometricCrypto,
) {
    constructor(context: Context) : this(
        File(VaultLayout.of(context).root, BLOB_FILE_NAME),
        AndroidBiometricCrypto(context.applicationContext),
    )

    /** True while biometric unlock is on for the real vault. */
    fun isOn(): Boolean = file.isFile

    /** True when the device has a strong biometric enrolled, so biometric unlock can be turned on. */
    fun canEnable(): Boolean = crypto.available()

    /**
     * Turns biometric unlock on for the real vault that [session] has open. The Vault Key and the session's side (see [VaultSession.side]) are
     * sealed, and then the owner's biometric must open the seal, which proves the sensor and the key work. Nothing is written unless it does.
     * Returns false, and leaves it off, when the device has no strong biometric or the owner does not pass. A Lumio 1.1.0 key left over (a
     * 1.1.0 enable stopped during its prompt, or a delete the Keystore refused) is deleted first if the Keystore lets it; one it keeps does
     * not change the result.
     */
    suspend fun enable(session: VaultSession): Boolean {
        if (!crypto.available()) return false
        if (isOn()) return true
        var plain: ByteArray? = null
        try {
            // Built inside the lock from the session's own key, so no separate copy of the Vault Key exists to be left behind.
            plain = session.withKeyLocked { key -> key.copyOf(key.size + 1).also { it[key.size] = session.side.toByte() } }
            // With no file, a Lumio 1.1.0 key is left over and opens nothing. It is deleted if the Keystore lets it; either way the form of
            // the file is read from its length (see isReleasedForm), so what happens to that key decides nothing here.
            withContext(Dispatchers.IO) { deleteReleasedKeyQuietly() }
            if (!withContext(Dispatchers.IO) { crypto.createKey() }) return false
            val wrapped = withContext(Dispatchers.IO) { crypto.wrap(plain) }
            // The owner's biometric must open the seal before anything is written. The opened copy is zeroed whatever it holds.
            val opened = crypto.unwrap(wrapped)
            val proved = try {
                opened != null && MessageDigest.isEqual(opened, plain)
            } finally {
                opened?.fill(0)
            }
            if (!proved) {
                discardKey()
                return false
            }
            withContext(Dispatchers.IO) { writeAtomically(file, wrapped.iv + wrapped.ciphertext) }
            return true
        } catch (e: CancellationException) {
            discardKey()
            throw e
        } catch (e: Exception) {
            discardKey()
            return false
        } finally {
            plain?.fill(0)
        }
    }

    /** Deletes Lumio 1.1.0's key if the Keystore lets it. A key it keeps, or any failure, is left: it decides nothing. */
    private fun deleteReleasedKeyQuietly() {
        try {
            crypto.deleteReleasedKey()
        } catch (e: Exception) {
            // Left: see above.
        }
    }

    /**
     * Turns biometric unlock off: the sealed Vault Key and the biometric key are deleted.
     */
    suspend fun disable() {
        deleteSealedKey()
    }

    private suspend fun deleteSealedKey() = withContext(NonCancellable + Dispatchers.IO) {
        // Overwritten in place before the delete, so the sealed Vault Key does not stay in freed storage (#3669).
        shredFile(file)
        crypto.deleteKey()
    }

    /**
     * Opens the real vault with the owner's biometric, when biometric unlock is on. A cancel is [BiometricOutcome.Declined]. A Keystore key that a locked device refuses is
     * [BiometricOutcome.DeviceLocked], and biometric unlock stays on. A failure,
     * such as a key that Android invalidated after a new enrollment, or a sealed key that does not name this vault, turns biometric unlock
     * off and is [BiometricOutcome.TurnedOff]. So does a promotion marker that a stop left (see [Vault.promotionMarkerPresent]): the sealed key
     * may be the one of the vault from before the promotion, so it is deleted without being opened, and the password is the way in.
     * A sealed key of the Lumio 1.1.0 form that opens the vault is sealed again in the current form (see [moveToCurrentForm]).
     */
    suspend fun unlock(vault: Vault): BiometricOutcome {
        if (!isOn()) return BiometricOutcome.Declined
        val promotionMarked = try {
            vault.promotionMarkerPresent()
        } catch (e: CancellationException) {
            throw e
        } catch (e: VaultDeviceLockedException) {
            // A locked device says nothing about the sealed key, so biometric unlock stays on.
            return BiometricOutcome.DeviceLocked
        } catch (e: VaultKeystoreUnavailableException) {
            // A transient Keystore fault says nothing about the sealed key either: keep it and let the owner try again.
            return BiometricOutcome.KeystoreUnavailable
        } catch (e: Exception) {
            true
        }
        if (promotionMarked) {
            deleteSealedKey()
            return BiometricOutcome.TurnedOff
        }
        var released = false
        val plain = try {
            val bytes = withContext(Dispatchers.IO) { file.readBytes() }
            released = isReleasedForm(bytes.size.toLong())
            (if (released) crypto.unwrapReleased(releasedWrapped(bytes)) else crypto.unwrap(currentWrapped(bytes)))
                ?: return BiometricOutcome.Declined
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            deleteSealedKey()
            return BiometricOutcome.TurnedOff
        }
        // The Vault Key, then its side. A sealed value of another shape is not this vault's, and turns biometric unlock off.
        val key = plain.copyOf(minOf(plain.size, KEY_BYTES))
        val side = plain.getOrNull(KEY_BYTES)?.toInt()
        plain.fill(0)
        try {
            val session = try {
                if (key.size != KEY_BYTES || (side != 0 && side != 1)) null else vault.unlockWithVaultKey(key, side)
            } catch (e: CancellationException) {
                throw e
            } catch (e: VaultDeviceLockedException) {
                return BiometricOutcome.DeviceLocked
            } catch (e: VaultKeystoreUnavailableException) {
                return BiometricOutcome.KeystoreUnavailable
            } catch (e: Exception) {
                null
            }
            if (session == null) {
                deleteSealedKey()
                return BiometricOutcome.TurnedOff
            }
            if (released) moveToCurrentForm(key, side!!)
            return BiometricOutcome.Unlocked(session)
        } finally {
            key.fill(0)
        }
    }

    /**
     * Seals [key] and its [side] again in the current form, after the owner's biometric opened them from the Lumio 1.1.0 form and they
     * opened the vault. The new file is written atomically, with the 1.1.0 file overwritten in place before the rename, and only then is the
     * 1.1.0 key deleted. If the key, the seal or the write of the new bytes fails, the 1.1.0 file and key stay as they were, so this unlock
     * still opens the vault and the next one tries again. A rename that fails after the overwrite leaves random bytes, which the next
     * biometric unlock cannot open, so it turns biometric unlock off and the password opens the vault. If the Keystore
     * keeps the 1.1.0 key, or the process stops between the write and that delete, the key is left and opens nothing: the next unlock reads
     * the file by its length as the current form. It runs to its end once started, so the session that the caller gets back is never
     * dropped.
     */
    private suspend fun moveToCurrentForm(key: ByteArray, side: Int) {
        val plain = key.copyOf(KEY_BYTES + 1).also { it[KEY_BYTES] = side.toByte() }
        try {
            withContext(NonCancellable + Dispatchers.IO) {
                if (crypto.createKey()) {
                    val wrapped = crypto.wrap(plain)
                    // The 1.1.0 file is overwritten in place, since a 1.1.0 key the Keystore keeps still opens it (#3669).
                    replaceOverwritingOld(file, wrapped.iv + wrapped.ciphertext)
                    deleteReleasedKeyQuietly()
                }
            }
        } catch (e: Exception) {
            // The 1.1.0 file and key are left as they were: see above.
        } finally {
            plain.fill(0)
        }
    }

    /** Deletes the biometric key after a seal that did not finish, so nothing is left that a later unlock could use. */
    private suspend fun discardKey() = withContext(NonCancellable + Dispatchers.IO) { crypto.deleteKey() }

    companion object {
        /** The sealed Vault Key, in the vault's folder: the RSA ciphertext, or in the Lumio 1.1.0 form the GCM IV, then the ciphertext. */
        const val BLOB_FILE_NAME = "aux.bin"

        /** The length of the GCM IV that the Keystore cipher of Lumio 1.1.0 generated, and that starts a file of that form. */
        private const val RELEASED_IV_BYTES = 12

        /** The length of every file of the Lumio 1.1.0 form: the 12-byte IV, the Vault Key and its side (33 bytes), the 16-byte GCM tag. */
        private const val RELEASED_FILE_BYTES = 61L

        /** True when a file of [size] bytes is in the Lumio 1.1.0 form. The current form (RSA-2048) is always 256 bytes long. */
        internal fun isReleasedForm(size: Long): Boolean = size == RELEASED_FILE_BYTES

        private const val KEY_BYTES = VaultKeyFile.KEY_BYTES

        /** The current form of the file: the RSA ciphertext alone. */
        internal fun currentWrapped(bytes: ByteArray): WrappedKey {
            require(bytes.isNotEmpty()) { "The sealed Vault Key is damaged." }
            return WrappedKey(ByteArray(0), bytes)
        }

        /** The Lumio 1.1.0 form of the file, as lumio-v1.1.0 wrote it: the GCM IV, then the ciphertext with its tag. */
        internal fun releasedWrapped(bytes: ByteArray): WrappedKey {
            require(bytes.size > RELEASED_IV_BYTES) { "The sealed Vault Key is damaged." }
            return WrappedKey(bytes.copyOf(RELEASED_IV_BYTES), bytes.copyOfRange(RELEASED_IV_BYTES, bytes.size))
        }
    }
}

/**
 * The app's [BiometricCrypto]: the biometric key in the Android Keystore (see [VaultKeystore]), and the system biometric prompt. The prompt
 * unlocks the key's cipher for one use, and only a strong biometric can do that.
 */
internal class AndroidBiometricCrypto(private val context: Context) : BiometricCrypto {
    override fun available(): Boolean =
        context.getSystemService(BiometricManager::class.java)
            .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS

    override fun createKey(): Boolean = try {
        VaultKeystore.createBiometricKey()
        true
    } catch (e: GeneralSecurityException) {
        false
    } catch (e: ProviderException) {
        false
    }

    override fun wrap(plain: ByteArray): WrappedKey = WrappedKey(
        ByteArray(0),
        VaultKeystore.sealBiometric(plain) ?: throw VaultException("The biometric unlock key is missing from the Keystore."),
    )

    override suspend fun unwrap(wrapped: WrappedKey): ByteArray? {
        val cipher = withContext(Dispatchers.IO) { VaultKeystore.biometricCipher(Cipher.DECRYPT_MODE, VaultKeystore.biometricPrivateKey()) }
        val authorized = authorize(cipher) ?: return null
        return authorized.doFinal(wrapped.ciphertext)
    }

    override fun deleteKey() {
        // A key the Keystore cannot delete is left. Without its sealed Vault Key it opens nothing, and the next enable replaces it.
        try {
            VaultKeystore.deleteBiometricKey()
        } catch (e: GeneralSecurityException) {
            // See above.
        } catch (e: ProviderException) {
            // See above.
        }
    }

    override suspend fun unwrapReleased(wrapped: WrappedKey): ByteArray? {
        val cipher = withContext(Dispatchers.IO) { VaultKeystore.releasedBiometricCipher(wrapped.iv) }
        val authorized = authorize(cipher) ?: return null
        return authorized.doFinal(wrapped.ciphertext)
    }

    override fun deleteReleasedKey() {
        // Left as deleteKey leaves a key it cannot delete. It opens nothing: unlock reads the form of the file from its length.
        try {
            VaultKeystore.deleteReleasedBiometricKey()
        } catch (e: GeneralSecurityException) {
            // See above.
        } catch (e: ProviderException) {
            // See above.
        }
    }

    /**
     * Shows the system biometric prompt for [cipher]. Returns the cipher that the owner's biometric unlocked, or null when the owner does
     * not pass or cancels. Only a strong biometric is accepted, because the key needs one.
     */
    @SuppressLint("MissingPermission") // USE_BIOMETRIC is declared by the hosting apps, as for confirmDeviceCredential.
    private suspend fun authorize(cipher: Cipher): Cipher? = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine<Cipher?> { continuation ->
            val signal = CancellationSignal()
            continuation.invokeOnCancellation { signal.cancel() }
            val prompt = BiometricPrompt.Builder(context)
                .setTitle("Unlock")
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                .setNegativeButton("Cancel", context.mainExecutor) { _, _ -> if (continuation.isActive) continuation.resume(null, null) }
                .build()
            prompt.authenticate(
                BiometricPrompt.CryptoObject(cipher),
                signal,
                context.mainExecutor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        if (continuation.isActive) continuation.resume(result.cryptoObject?.cipher, null)
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        if (continuation.isActive) continuation.resume(null, null)
                    }
                },
            )
        }
    }

}
