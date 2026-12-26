package app.lensly.core.vault

import android.app.KeyguardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import android.security.keystore.UserNotAuthenticatedException
import app.lensly.shared.BuildConfig
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.Key
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.PrivateKey
import java.security.ProviderException
import java.security.spec.MGF1ParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Collections
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource

/**
 * Keystore keys used by the vault. All of them are non-exportable.
 *
 * - [HARDWARE_KEY_ALIAS]: AES-256-GCM. It is the hardware layer that wraps the vault key. It is StrongBox
 *   when available, otherwise TEE. Its use needs the screen lock or a strong biometric within
 *   [HARDWARE_KEY_AUTH_SECONDS] of the last authentication. Removing or changing the screen lock invalidates
 *   it for good, so the vault must then be restored from its seed phrase.
 * - `k13`: AES-256-GCM, made as [HARDWARE_KEY_ALIAS] is, with the same authenticators and a shorter window,
 *   [DEVICE_CHECK_AUTH_SECONDS]. It protects nothing. The cover gallery's gate uses it once before it looks at a password or at the
 *   vault, so the gate asks for a device authentication whenever the hardware key would, with a vault and with none, and an
 *   authentication that passes the gate still covers the hardware step of the same try (see [useDeviceCheckKey]). Made on first use, and
 *   deleted with the vault.
 * - `k2`: HMAC-SHA256, StrongBox when available, otherwise TEE. The software key of every slot is bound to it, so
 *   each password guess needs this device (see [Vault]).
 * - `k3`: HMAC-SHA256, StrongBox when available, otherwise TEE. It MACs `header.bin`, which is checked before any
 *   password, so a changed header erases the vault (see [VaultHeader]).
 * - `k7.<seq>`: HMAC-SHA256, one for each Delay State write. It authenticates the failure-delay state
 *   with that sequence number. The keys of earlier writes are deleted, so an older state no longer verifies (see [FailureStore]).
 * - `k9.<seq>`: HMAC-SHA256, one for each accepted registry package. It authenticates the registry seal with that floor. Only the
 *   newest is kept, so a seal that was copied back no longer verifies (see [app.lensly.core.registry.update.RegistrySeal]). Not a
 *   vault key: [deleteAll] leaves it, so erasing the vault does not reset the registry's rollback floor.
 * - `k10.<id>`: HMAC-SHA256, one for each registry signing key whose revocation this device accepted, named by the key's ID. The key
 *   is only a marker: file access cannot delete it, so the revocation outlives the registry's files (see
 *   [app.lensly.core.registry.update.RegistryUpdate]). Never deleted, and [deleteAll] leaves it.
 * - `k8.<id>`: AES-256-GCM, one for each wallet folder, wallet or unused slot alike. The id is random and kept in
 *   the folder's key file (see [WalletFolder]). Deleting the key makes that folder's key file unreadable, even with the Vault Key.
 * - `k2`, `k3` and `k7.<seq>` work only while the device is unlocked (see [hmacKeySpec]); a refusal on a locked device is a
 *   [VaultDeviceLockedException] (see [refusingWhileLocked]).
 * - `k5`: AES-256-GCM. It wraps the private photo key of photos taken before the first setup
 *   (see [PendingPhotoKey]). The vault takes that key over when it is created, and the key is deleted with it.
 * - `k12`: HMAC-SHA256, TEE-backed and not StrongBox, with no user auth. It tags the photo key files, so the cover, which has no
 *   session, seals only to a key file the app wrote (see [PhotoKeyFile]). A wipe deletes it with the photo folder.
 * - `k11`: RSA-2048 key pair. It seals the Vault Key for Lumio's biometric unlock (see [BiometricUnlock]). Sealing uses the public
 *   half in software, so it needs no prompt. Unsealing uses the private half, and each use needs a strong biometric. A new
 *   enrollment invalidates the key.
 * - `k6`: AES-256-GCM, the biometric unlock key of Lumio 1.1.0. Each use needs a strong biometric, and a new enrollment invalidates
 *   it. Nothing creates it any more: it is only read, to open a sealed Vault Key of the 1.1.0 form, and deleted once that key is sealed
 *   under `k11` (see [BiometricUnlock]).
 *
 * It is declared in :vault, so only :vault and :vault-gate can name it: no :shared or :app code can name [deleteAll] or another call that
 * deletes or replaces a vault key (FS-655 property 3).
 */
object VaultKeystore {
    const val HARDWARE_KEY_ALIAS = "k1"

    /** How long one device authentication lets the hardware key be used. A later use asks for one again. */
    const val HARDWARE_KEY_AUTH_SECONDS = 30

    /**
     * How long one device authentication lets the device check key be used. Shorter than [HARDWARE_KEY_AUTH_SECONDS] by
     * [DEVICE_CHECK_MARGIN_SECONDS], so an authentication that the device check accepts cannot expire for the hardware key before the
     * same try reaches its hardware step.
     */
    const val DEVICE_CHECK_AUTH_SECONDS = 20

    /** The time a try may take from its device check to its hardware step: far more than its password stretches. */
    const val DEVICE_CHECK_MARGIN_SECONDS = HARDWARE_KEY_AUTH_SECONDS - DEVICE_CHECK_AUTH_SECONDS

    /** Every Delay State MAC key alias starts with this. */
    private const val FAILURE_MAC_PREFIX = "k7"

    /** Every registry floor key alias starts with this. */
    private const val REGISTRY_MAC_PREFIX = "k9"

    /** Every registry revocation marker alias starts with this. */
    private const val REGISTRY_REVOKED_PREFIX = "k10."

    /** Every wallet folder key alias starts with this. */
    private const val FOLDER_KEY_PREFIX = "k8."

    private const val SLOT_KEY_ALIAS = "k2"
    private const val HEADER_KEY_ALIAS = "k3"
    private const val PENDING_PHOTO_ALIAS = "k5"
    private const val PROBE_ALIAS = "k4"
    private const val BIOMETRIC_KEY_ALIAS = "k11"
    private const val PHOTO_KEY_FILE_TAG_ALIAS = "k12"
    private const val DEVICE_CHECK_ALIAS = "k13"
    private const val DEVICE_CHECK_TRANSFORMATION = "AES/GCM/NoPadding"

    /** The biometric unlock key of Lumio 1.1.0. Read only: see [releasedBiometricCipher]. */
    private const val RELEASED_BIOMETRIC_KEY_ALIAS = "k6"

    /** The cipher of Lumio 1.1.0's biometric unlock, and its GCM tag length, as `AndroidBiometricCrypto` of lumio-v1.1.0 used them. */
    private const val RELEASED_BIOMETRIC_TRANSFORMATION = "AES/GCM/NoPadding"
    private const val RELEASED_BIOMETRIC_TAG_BITS = 128
    private const val PROVIDER = "AndroidKeyStore"
    private const val BIOMETRIC_TRANSFORMATION = "RSA/ECB/OAEPWithSHA-256AndMGF1Padding"

    /** The OAEP parameters of biometric unlock. MGF1 is SHA-1, the Keystore's default, so the spec names it for both directions. */
    private val BIOMETRIC_OAEP = OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT)

    /**
     * Replaces the hardware wrapping key. Tries StrongBox first and falls back to the TEE. With [userAuth] it needs a screen lock
     * ([isDeviceSecure]). Only [app.lensly.core.vault.instrumentedVault] asks for a key without it.
     */
    fun createHardwareKey(userAuth: Boolean): SecretKey {
        delete(HARDWARE_KEY_ALIAS)
        return generateAes(HARDWARE_KEY_ALIAS) { if (userAuth) requireHardwareUserAuth() }
    }

    /**
     * Uses the device check key once: one encryption of a fixed byte, whose result is dropped. The key is made first when the Keystore
     * holds none, as [createHardwareKey] makes the hardware key, but with the window [DEVICE_CHECK_AUTH_SECONDS], so it needs a device
     * authentication whenever the hardware key does, and [DEVICE_CHECK_MARGIN_SECONDS] sooner. A key that
     * Android invalidated, as it does the hardware key when the screen lock is removed, is made again and used. Throws a
     * [UserNotAuthenticatedException] when the key needs a device authentication, and another exception when the key cannot be made or
     * used, as on a device without a screen lock.
     */
    fun useDeviceCheckKey(userAuth: Boolean) {
        try {
            useOnce(get(DEVICE_CHECK_ALIAS) ?: createDeviceCheckKey(userAuth))
        } catch (e: KeyPermanentlyInvalidatedException) {
            useOnce(createDeviceCheckKey(userAuth))
        }
    }

    private fun createDeviceCheckKey(userAuth: Boolean): SecretKey {
        delete(DEVICE_CHECK_ALIAS)
        return generateAes(DEVICE_CHECK_ALIAS) { if (userAuth) requireHardwareUserAuth(DEVICE_CHECK_AUTH_SECONDS) }
    }

    private fun useOnce(key: SecretKey) {
        Cipher.getInstance(DEVICE_CHECK_TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key) }.doFinal(ByteArray(1))
    }

    /** True when the device has a screen lock (a PIN, pattern or password). The hardware key cannot be made without one. */
    fun isDeviceSecure(context: Context): Boolean = context.getSystemService(KeyguardManager::class.java).isDeviceSecure

    /**
     * True while the device is locked, which is when the Keystore refuses the keys that need an unlocked device (see [hmacKeySpec]). A
     * state that cannot be read is not a locked device.
     */
    fun isDeviceLocked(context: Context): Boolean = try {
        context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked == true
    } catch (e: RuntimeException) {
        false
    }

    /**
     * Creates the key of wallet folder [keyId], replacing any key under that id. It is TEE-backed and not StrongBox: every folder has
     * a key, and StrongBox holds few keys and is slow. As for the other keys, a key that is not hardware-backed is refused in a
     * release build.
     */
    fun createFolderKey(keyId: String): SecretKey = createAesKey(folderAlias(keyId), "wallet folder key")

    /** The key of wallet folder [keyId], or null once it has been deleted. */
    fun folderKey(keyId: String): SecretKey? = get(folderAlias(keyId))

    /** Deletes the key of wallet folder [keyId], if the Keystore holds one. */
    fun deleteFolderKey(keyId: String) = delete(folderAlias(keyId))

    /** The ids of the wallet folder keys the Keystore holds. Throws a GeneralSecurityException if it cannot list them. */
    fun folderKeyIds(): List<String> = Collections.list(keyStore().aliases())
        .filter { it.startsWith(FOLDER_KEY_PREFIX) }
        .map { it.removePrefix(FOLDER_KEY_PREFIX) }

    /** Creates the key that wraps the private photo key of photos taken before the first setup, replacing any key there. */
    fun createPendingPhotoKey(): SecretKey = createAesKey(PENDING_PHOTO_ALIAS, "pending photo key")

    /** The key that wraps the private photo key of photos taken before the first setup, or null once it has been deleted. */
    fun pendingPhotoKey(): SecretKey? = get(PENDING_PHOTO_ALIAS)

    /** Deletes the key that wraps the private photo key of photos taken before the first setup, if the Keystore holds one. */
    fun deletePendingPhotoKey() = delete(PENDING_PHOTO_ALIAS)

    /**
     * Creates the key that tags the photo key files, replacing any key there. It is TEE-backed and not StrongBox, because the cover checks
     * two tags for each shot, and StrongBox is slow.
     */
    fun createPhotoKeyFileTagKey(): SecretKey = createHmacKey(PHOTO_KEY_FILE_TAG_ALIAS, "photo key file tag key", tryStrongBox = false)

    /** The key that tags the photo key files, or null once it has been deleted. */
    fun photoKeyFileTagKey(): SecretKey? = get(PHOTO_KEY_FILE_TAG_ALIAS)

    /** The existing hardware wrapping key. Throws [VaultKeyInvalidatedException] if it has been removed, which no vault survives. */
    fun hardwareKey(): SecretKey =
        get(HARDWARE_KEY_ALIAS) ?: throw VaultKeyInvalidatedException("The vault's hardware key is missing from the Keystore.")

    /**
     * Creates the RSA key pair that seals the Vault Key for biometric unlock, replacing any key there. Sealing uses the public half and
     * needs no prompt. Each unseal needs a strong biometric, and a new enrollment invalidates the key. It is TEE-backed, like the other keys
     * that are not the hardware key.
     */
    fun createBiometricKey() {
        delete(BIOMETRIC_KEY_ALIAS)
        val pair = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, PROVIDER).apply {
            initialize(
                KeyGenParameterSpec.Builder(BIOMETRIC_KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setKeySize(2048)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP)
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .setIsStrongBoxBacked(false)
                    .setUserAuthenticationRequired(true)
                    .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
                    .setInvalidatedByBiometricEnrollment(true)
                    .build(),
            )
        }.generateKeyPair()
        val level = KeyFactory.getInstance(pair.private.algorithm, PROVIDER).getKeySpec(pair.private, KeyInfo::class.java).securityLevel
        if (KeystorePolicy.verdict(isHardwareBacked(level), BuildConfig.DEBUG, deviceIsEmulator()) == KeystoreVerdict.Refused) {
            delete(BIOMETRIC_KEY_ALIAS)
            throw GeneralSecurityException("The biometric unlock key is not hardware-backed.")
        }
    }

    /**
     * The bytes that the biometric unlock file holds for [plain]: [plain] under the public half of the biometric key, in software, so no
     * prompt is needed. Null when there is no biometric key.
     */
    fun sealBiometric(plain: ByteArray): ByteArray? {
        val certificate = keyStore().getCertificate(BIOMETRIC_KEY_ALIAS) ?: return null
        val publicKey = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(certificate.publicKey.encoded))
        return biometricCipher(Cipher.ENCRYPT_MODE, publicKey).doFinal(plain)
    }

    /** The cipher that seals and unseals biometric unlock. It is initialized for [mode] with [key]. */
    fun biometricCipher(mode: Int, key: Key): Cipher =
        Cipher.getInstance(BIOMETRIC_TRANSFORMATION).apply { init(mode, key, BIOMETRIC_OAEP) }

    /** The private half of the biometric key, which unseals the file. Throws if it has been removed. */
    fun biometricPrivateKey(): PrivateKey = keyStore().getKey(BIOMETRIC_KEY_ALIAS, null) as? PrivateKey
        ?: throw VaultException("The biometric unlock key is missing from the Keystore.")

    /**
     * Deletes the biometric unlock key in both forms, the current one and Lumio 1.1.0's, whichever the Keystore holds. Each one is tried even
     * after the other is refused, and the first refusal is rethrown at the end.
     */
    fun deleteBiometricKey() = forEachKeepingFirstFailure(BIOMETRIC_KEY_ALIASES) { delete(it) }

    /** The aliases [deleteBiometricKey] deletes: the current biometric key, then Lumio 1.1.0's. */
    internal val BIOMETRIC_KEY_ALIASES = listOf(BIOMETRIC_KEY_ALIAS, RELEASED_BIOMETRIC_KEY_ALIAS)

    /**
     * The cipher that opens a sealed Vault Key of the Lumio 1.1.0 form with [iv], under Lumio 1.1.0's biometric key. Throws if that key is
     * missing or is not an AES key.
     */
    fun releasedBiometricCipher(iv: ByteArray): Cipher = releasedBiometricDecryptCipher(
        get(RELEASED_BIOMETRIC_KEY_ALIAS) ?: throw VaultException("The Lumio 1.1.0 biometric unlock key is missing from the Keystore."),
        iv,
    )

    /** The Lumio 1.1.0 cipher, initialized to open with [key] and [iv]. Separate from the Keystore, so a unit test can run it. */
    internal fun releasedBiometricDecryptCipher(key: SecretKey, iv: ByteArray): Cipher =
        Cipher.getInstance(RELEASED_BIOMETRIC_TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(RELEASED_BIOMETRIC_TAG_BITS, iv))
        }

    /** Deletes Lumio 1.1.0's biometric unlock key, if the Keystore holds one. The current key stays. */
    fun deleteReleasedBiometricKey() = delete(RELEASED_BIOMETRIC_KEY_ALIAS)

    /**
     * Creates the Delay State MAC key for [seq], replacing any key under that number. It is StrongBox when the device has one,
     * and the TEE otherwise. As for the vault key, a key that is not hardware-backed is refused in a release build. The key is made while
     * a vault is in use, so a failure while [deviceLocked] is a [VaultDeviceLockedException] (see [refusingWhileLocked]).
     */
    fun createFailureMacKey(seq: Long, deviceLocked: () -> Boolean = { false }): SecretKey =
        refusingWhileLocked(deviceLocked) { createHmacKey(failureMacAlias(seq), "Delay State MAC key") }

    /** Creates the registry floor key for [seq], replacing any key under that number. Hardware-backed, as the Delay State MAC key is. */
    fun createRegistryMacKey(seq: Long): SecretKey = createHmacKey(registryMacAlias(seq), "registry floor key")

    /** The registry floor key for [seq], or null once it has been deleted. */
    fun registryMacKey(seq: Long): SecretKey? = get(registryMacAlias(seq))

    /**
     * Deletes every registry floor key except the one for [keepSeq], lowest first, so a failure part-way leaves the highest key and
     * the seal it verifies. With a [keepSeq], that key is never deleted, so a failure cannot leave the Keystore with none. A null
     * [keepSeq] deletes them all.
     */
    fun deleteRegistryMacKeysExcept(keepSeq: Long?) {
        val store = keyStore()
        registryAliasesToDelete(Collections.list(store.aliases()), keepSeq).forEach { store.deleteEntry(it) }
    }

    /**
     * The registry floor key aliases among [aliases] to delete, all but the one for [keepSeq], in the order to delete them: lowest
     * sequence first, so a delete that stops part-way leaves the highest key. An alias with no sequence number comes first.
     */
    internal fun registryAliasesToDelete(aliases: List<String>, keepSeq: Long?): List<String> {
        val keep = keepSeq?.let { registryMacAlias(it) }
        return aliases
            .filter { it.startsWith("$REGISTRY_MAC_PREFIX.") && it != keep }
            .sortedBy { it.removePrefix("$REGISTRY_MAC_PREFIX.").toLongOrNull() ?: Long.MIN_VALUE }
    }

    /** The sequence numbers of the registry floor keys the Keystore holds. Throws a GeneralSecurityException if it cannot list them. */
    fun registryMacKeySeqs(): List<Long> = Collections.list(keyStore().aliases())
        .filter { it.startsWith("$REGISTRY_MAC_PREFIX.") }
        .mapNotNull { it.removePrefix("$REGISTRY_MAC_PREFIX.").toLongOrNull() }

    /** Makes the marker key of a revoked registry signing key, unless there is one. Hardware-backed, as the registry floor key is. */
    fun anchorRegistryRevocation(keyId: String) {
        val alias = REGISTRY_REVOKED_PREFIX + keyId
        if (!keyStore().containsAlias(alias)) createHmacKey(alias, "registry revocation key")
    }

    /** The IDs of the registry signing keys with a marker key. Throws a GeneralSecurityException if the Keystore cannot list them. */
    fun registryRevokedKeyIds(): List<String> = Collections.list(keyStore().aliases())
        .filter { it.startsWith(REGISTRY_REVOKED_PREFIX) }
        .map { it.removePrefix(REGISTRY_REVOKED_PREFIX) }

    /**
     * Creates the slot key, the HMAC key that binds every slot's software key to this device, replacing any key under that name. It is
     * StrongBox when the device has one, and the TEE otherwise. A key that is not hardware-backed is refused in a release build.
     */
    fun createSlotKey() {
        createHmacKey(SLOT_KEY_ALIAS, "vault slot key")
    }

    /**
     * Creates the header key, the HMAC key that MACs the vault header, replacing any key under that name. It is StrongBox when the device
     * has one, and the TEE otherwise. As for the slot key, a key that is not hardware-backed is refused in a release build.
     */
    fun createHeaderKey() {
        createHmacKey(HEADER_KEY_ALIAS, "vault header key")
    }

    /**
     * HMAC-SHA256 of [message] under the slot key. Throws [VaultKeyInvalidatedException] if the key has been removed, which no vault
     * survives, [VaultDeviceLockedException] if the device is locked (see [refusingWhileLocked], which takes [deviceLocked]), or another
     * exception if the Keystore refuses the operation.
     */
    fun slotMac(message: ByteArray, deviceLocked: () -> Boolean = { false }): ByteArray =
        macUnder(SLOT_KEY_ALIAS, "slot", message, deviceLocked)

    /** HMAC-SHA256 of [message] under the header key. It throws as [slotMac] does. */
    fun headerMac(message: ByteArray, deviceLocked: () -> Boolean = { false }): ByteArray =
        macUnder(HEADER_KEY_ALIAS, "header", message, deviceLocked)

    private fun macUnder(alias: String, what: String, message: ByteArray, deviceLocked: () -> Boolean): ByteArray {
        val key = get(alias) ?: throw VaultKeyInvalidatedException("The vault's $what key is missing from the Keystore.")
        return refusingWhileLocked(deviceLocked) { Mac.getInstance("HmacSHA256").apply { init(key) }.doFinal(message) }
    }

    /** The Delay State MAC key for [seq], or null once it has been deleted. */
    fun failureMacKey(seq: Long): SecretKey? = get(failureMacAlias(seq))

    /** Deletes every Delay State MAC key except the one for [keepSeq]. A null [keepSeq] deletes them all. */
    fun deleteFailureMacKeysExcept(keepSeq: Long?) {
        val store = keyStore()
        val keep = keepSeq?.let { failureMacAlias(it) }
        Collections.list(store.aliases())
            .filter { it.startsWith(FAILURE_MAC_PREFIX) && it != keep }
            .forEach { store.deleteEntry(it) }
    }

    /** Deletes the Delay State MAC key for [seq], if the Keystore holds one. */
    fun deleteFailureMacKey(seq: Long) = delete(failureMacAlias(seq))

    /** The sequence numbers of the Delay State MAC keys the Keystore holds. Throws a GeneralSecurityException if it cannot list them. */
    fun failureMacKeySeqs(): List<Long> = Collections.list(keyStore().aliases())
        .filter { it.startsWith("$FAILURE_MAC_PREFIX.") }
        .mapNotNull { it.removePrefix("$FAILURE_MAC_PREFIX.").toLongOrNull() }

    /**
     * Removes every key the vault uses on this device, but the pending photo key when [keepPendingPhotoKey]. Each one is tried even after
     * another is refused, and the first refusal is rethrown at the end, so the erase still sees that it failed. A Keystore error becomes a
     * [VaultException].
     */
    fun deleteAll(keepPendingPhotoKey: Boolean = false) {
        keystoreCall {
            val store = keyStore()
            val vaultAliases = Collections.list(store.aliases())
                .filter { isVaultAlias(it) && !(keepPendingPhotoKey && it == PENDING_PHOTO_ALIAS) }
            forEachKeepingFirstFailure(vaultAliases) { store.deleteEntry(it) }
        }
    }

    /** The `KeyInfo.securityLevel` that the Keystore reports for [key]. */
    fun securityLevel(key: SecretKey): Int {
        val info = SecretKeyFactory.getInstance(key.algorithm, PROVIDER)
            .getKeySpec(key, KeyInfo::class.java) as KeyInfo
        return info.securityLevel
    }

    fun isHardwareBacked(securityLevel: Int): Boolean =
        securityLevel == KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT ||
            securityLevel == KeyProperties.SECURITY_LEVEL_STRONGBOX

    fun strongBoxFeature(context: Context): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)

    /** Reports the device's keystore capabilities by creating and removing a temporary key. */
    fun probe(context: Context): DeviceSecurity {
        val strongBox = strongBoxFeature(context)
        return try {
            probed(strongBox) {
                delete(PROBE_ALIAS)
                isHardwareBacked(securityLevel(generateAes(PROBE_ALIAS)))
            }
        } finally {
            delete(PROBE_ALIAS)
        }
    }

    /** The probe's answer from [hardwareBacked], which reads the Keystore. A Keystore error gives [DeviceSecurity.probeFailed]. */
    internal fun probed(strongBox: Boolean, hardwareBacked: () -> Boolean): DeviceSecurity = try {
        DeviceSecurity(strongBox = strongBox, hardwareBacked = hardwareBacked())
    } catch (e: GeneralSecurityException) {
        DeviceSecurity(strongBox = strongBox, hardwareBacked = false, probeFailed = true)
    } catch (e: ProviderException) {
        DeviceSecurity(strongBox = strongBox, hardwareBacked = false, probeFailed = true)
    }

    /**
     * Creates an AES key under [alias], replacing any key there. It is TEE-backed and not StrongBox: StrongBox holds few keys and is slow.
     * A key that is not hardware-backed is refused in a release build, and [what] names it in that error.
     */
    private fun createAesKey(alias: String, what: String, auth: KeyGenParameterSpec.Builder.() -> Unit = {}): SecretKey {
        delete(alias)
        val key = generateAes(alias, strongBox = false, auth = auth)
        val verdict = KeystorePolicy.verdict(isHardwareBacked(securityLevel(key)), BuildConfig.DEBUG, deviceIsEmulator())
        if (verdict == KeystoreVerdict.Refused) {
            delete(alias)
            throw GeneralSecurityException("The $what is not hardware-backed.")
        }
        return key
    }

    /**
     * True for every alias the vault uses: the hardware key, the slot key, the probe, the pending photo key, the photo key file tag key, the
     * device check key, the biometric key in both forms, and every other folder or MAC key.
     */
    internal fun isVaultAlias(alias: String): Boolean =
        alias == HARDWARE_KEY_ALIAS || alias == SLOT_KEY_ALIAS || alias == HEADER_KEY_ALIAS || alias == PROBE_ALIAS ||
            alias == PENDING_PHOTO_ALIAS || alias == BIOMETRIC_KEY_ALIAS || alias == RELEASED_BIOMETRIC_KEY_ALIAS ||
            alias == PHOTO_KEY_FILE_TAG_ALIAS || alias == DEVICE_CHECK_ALIAS ||
            alias.startsWith(FAILURE_MAC_PREFIX) ||
            alias.startsWith(FOLDER_KEY_PREFIX)

    private fun failureMacAlias(seq: Long): String = "$FAILURE_MAC_PREFIX.$seq"

    private fun registryMacAlias(seq: Long): String = "$REGISTRY_MAC_PREFIX.$seq"

    private fun folderAlias(keyId: String): String = FOLDER_KEY_PREFIX + keyId

    private fun keyStore(): KeyStore = KeyStore.getInstance(PROVIDER).apply {
        try {
            load(null)
        } catch (e: IOException) {
            // Reported as a Keystore error, like the others, so no caller sees a bare IOException.
            throw KeyStoreException("The Android Keystore could not be opened.", e)
        }
    }

    private fun get(alias: String): SecretKey? = keyStore().getKey(alias, null) as? SecretKey

    private fun delete(alias: String) {
        val store = keyStore()
        if (store.containsAlias(alias)) store.deleteEntry(alias)
    }

    /** An AES key, in StrongBox when the device has one and in the TEE otherwise. [auth] sets the key's user-auth rules. */
    private fun generateAes(alias: String, auth: KeyGenParameterSpec.Builder.() -> Unit = {}): SecretKey = try {
        generateAes(alias, strongBox = true, auth = auth)
    } catch (e: StrongBoxUnavailableException) {
        generateAes(alias, strongBox = false, auth = auth)
    } catch (e: ProviderException) {
        if (e.cause is StrongBoxUnavailableException) generateAes(alias, strongBox = false, auth = auth) else throw e
    }

    private fun generateAes(alias: String, strongBox: Boolean, auth: KeyGenParameterSpec.Builder.() -> Unit): SecretKey {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setIsStrongBoxBacked(strongBox)
            .apply(auth)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
            .apply { init(spec) }
            .generateKey()
    }

    /**
     * The hardware key's user auth: each use needs a device authentication within [seconds], [HARDWARE_KEY_AUTH_SECONDS] for the hardware
     * key. The key is not invalidated by a new fingerprint, so only removing or changing the screen lock costs the vault its key.
     */
    private fun KeyGenParameterSpec.Builder.requireHardwareUserAuth(seconds: Int = HARDWARE_KEY_AUTH_SECONDS) {
        setUserAuthenticationRequired(true)
        setUserAuthenticationParameters(
            seconds,
            KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL,
        )
        setInvalidatedByBiometricEnrollment(false)
    }

    /**
     * Creates an HMAC key under [alias], replacing any key there. It is StrongBox when the device has one and [tryStrongBox], and the TEE
     * otherwise. A key that is not hardware-backed is refused in a release build, and [what] names it in that error.
     */
    private fun createHmacKey(alias: String, what: String, tryStrongBox: Boolean = true): SecretKey {
        delete(alias)
        val key = try {
            generateHmac(alias, strongBox = tryStrongBox)
        } catch (e: StrongBoxUnavailableException) {
            generateHmac(alias, strongBox = false)
        } catch (e: ProviderException) {
            if (e.cause is StrongBoxUnavailableException) generateHmac(alias, strongBox = false) else throw e
        }
        if (KeystorePolicy.verdict(isHardwareBacked(securityLevel(key)), BuildConfig.DEBUG, deviceIsEmulator()) == KeystoreVerdict.Refused) {
            delete(alias)
            throw GeneralSecurityException("The $what is not hardware-backed.")
        }
        return key
    }

    private fun generateHmac(alias: String, strongBox: Boolean): SecretKey =
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, PROVIDER)
            .apply { init(hmacKeySpec(alias, strongBox)) }
            .generateKey()

    /**
     * The spec of the HMAC key [alias]. The slot key, the header key and the Delay State keys work only while the device is unlocked, so
     * a locked phone gives no way to test a password outside the failure count (#3812). The other HMAC keys are not part of a password
     * check, and the photo key file tag key is used by the cover, so they are not bound. A key made without the rule, such as the slot
     * key of a Lumio 1.1.0 vault, stays as it is.
     */
    internal fun hmacKeySpec(alias: String, strongBox: Boolean): KeyGenParameterSpec =
        KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
            .setKeySize(256)
            .setDigests(KeyProperties.DIGEST_SHA256)
            .setIsStrongBoxBacked(strongBox)
            .setUnlockedDeviceRequired(
                alias == SLOT_KEY_ALIAS || alias == HEADER_KEY_ALIAS || alias.startsWith("$FAILURE_MAC_PREFIX."),
            )
            .build()
}

/**
 * Runs a use of a key that needs the device unlocked and no user authentication (see [VaultKeystore.hmacKeySpec]). A failure becomes a
 * [VaultDeviceLockedException] when it is the Keystore's refusal on a locked device (see [isLockedDeviceRefusal]), or when
 * [deviceLocked] says that the device is locked now: a locked device gives no verdict on the key, the vault's files or the password,
 * whatever the failure looks like. Any other failure is thrown as it is. [deviceLocked] is asked only after a failure.
 */
internal inline fun <T> refusingWhileLocked(deviceLocked: () -> Boolean, block: () -> T): T = try {
    block()
} catch (e: Exception) {
    if (e is VaultDeviceLockedException || !(isLockedDeviceRefusal(e) || deviceLocked())) throw e
    throw VaultDeviceLockedException(e)
}

/**
 * True when [e], or one of its causes, is the Keystore's refusal of a key that needs an unlocked device. JCA hands the refusal over as
 * the cause of its own exception. Such a key needs no user authentication, so a refusal for want of one can mean nothing but the lock:
 * - a [UserNotAuthenticatedException];
 * - the platform's `android.security.KeyStoreException` for `KM_ERROR_DEVICE_LOCKED` (-72). On Android 12 to 16 the framework maps
 *   that code to no exception of its own: it arrives as the cause of an `InvalidKeyException` or a `ProviderException`, both with the
 *   message "Keystore operation failed". Its message starts with "Device locked" on every one of those versions. The class is public only
 *   from Android 13, where its public code for the refusal is `ERROR_USER_AUTHENTICATION_REQUIRED`, so it is named by its class name.
 */
internal fun isLockedDeviceRefusal(e: Throwable): Boolean =
    generateSequence(e) { it.cause }.any { it is UserNotAuthenticatedException || isDeviceLockedError(it) }

private fun isDeviceLockedError(e: Throwable): Boolean {
    if (e.javaClass.name != PLATFORM_KEYSTORE_EXCEPTION) return false
    if (e.message?.startsWith(DEVICE_LOCKED_MESSAGE) == true) return true
    return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        (e as android.security.KeyStoreException).numericErrorCode == android.security.KeyStoreException.ERROR_USER_AUTHENTICATION_REQUIRED
}

private const val PLATFORM_KEYSTORE_EXCEPTION = "android.security.KeyStoreException"

/** What `KeymasterDefs.getErrorMessage` gives for `KM_ERROR_DEVICE_LOCKED`, which starts the exception's message on Android 12 to 16. */
private const val DEVICE_LOCKED_MESSAGE = "Device locked"

/**
 * Runs [action] on every item, even after one of them throws. The first exception is rethrown at the end, and later ones are added to it
 * as suppressed.
 */
internal fun <T> forEachKeepingFirstFailure(items: Iterable<T>, action: (T) -> Unit) {
    var first: Exception? = null
    for (item in items) {
        try {
            action(item)
        } catch (e: Exception) {
            val earlier = first
            if (earlier == null) first = e else earlier.addSuppressed(e)
        }
    }
    first?.let { throw it }
}
