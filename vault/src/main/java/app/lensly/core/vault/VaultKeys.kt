package app.lensly.core.vault

import android.content.Context
import javax.crypto.SecretKey

/**
 * The Keystore operations a [Vault] needs: the storage part of [KeystoreBackend], and the calls on the vault's own keys, among them
 * [deleteAll], which destroys the vault. It is declared in :vault, so only :vault and :vault-gate can name these calls: the storage in
 * :shared gets the [KeystoreBackend] part only (FS-655 property 3). The app uses [AndroidKeystoreBackend]. Unit tests use an in-memory
 * backend, because the Android Keystore is not available on the JVM.
 */
interface VaultKeys : KeystoreBackend {
    /** Replaces the hardware wrapping key and returns it. */
    fun createHardwareKey(): SecretKey

    /** The hardware wrapping key. Throws [VaultException] if it has been removed. */
    fun hardwareKey(): SecretKey

    /**
     * Uses the device check key once, and makes it first when the Keystore holds none. The key protects nothing: it stands in for the
     * hardware key where no vault may be looked at, with the hardware key's authenticators and a shorter window, so the Keystore refuses
     * it for want of a device authentication whenever it would refuse the hardware key, and a little sooner (see
     * [VaultKeystore.DEVICE_CHECK_AUTH_SECONDS]). That refusal is a [VaultAuthRequiredException], or the
     * Keystore's own exception for it. Any other exception means the key cannot be made or used on this device. It is a vault key, so
     * [deleteAll] removes it.
     */
    fun useDeviceCheckKey()

    /** Creates the slot key, the HMAC key that binds every slot's software key to this device, replacing any key under that name. */
    fun createSlotKey()

    /**
     * True while the device is locked, which is when the Keystore refuses the slot key, the header key and the Delay State keys. A failed
     * use of one of them is then a [VaultDeviceLockedException], whatever the Keystore answered (see [refusingWhileLocked]). A backend
     * that cannot tell answers false.
     */
    fun deviceLocked(): Boolean = false

    /** HMAC-SHA256 of [message] under the slot key. Throws [VaultException] if the key has been removed. */
    fun slotMac(message: ByteArray): ByteArray

    /** Creates the header key, the HMAC key that MACs the vault header, replacing any key under that name. */
    fun createHeaderKey()

    /** HMAC-SHA256 of [message] under the header key. Throws [VaultException] if the key has been removed. */
    fun headerMac(message: ByteArray): ByteArray

    /** Creates the Delay State MAC key for [seq], replacing any key under that number, and returns it. */
    fun createFailureMacKey(seq: Long): SecretKey

    /** The Delay State MAC key for [seq], or null once it has been deleted. */
    fun failureMacKey(seq: Long): SecretKey?

    /** Deletes every Delay State MAC key except the one for [keepSeq]. A null [keepSeq] deletes them all. */
    fun deleteFailureMacKeysExcept(keepSeq: Long?)

    /** Deletes the Delay State MAC key for [seq], if there is one. */
    fun deleteFailureMacKey(seq: Long)

    /** The sequence numbers of the Delay State MAC keys the Keystore holds. Throws if the Keystore cannot list them. */
    fun failureMacKeySeqs(): List<Long>

    /** Removes every key the vault uses on this device. Registry keys are not vault keys, and it leaves them. */
    fun deleteAll()

    /** Removes every key the vault uses but the pending photo key, which opens the photos taken before the first setup. For a failed create. */
    fun deleteAllButPendingPhotoKey()

    /**
     * Deletes the key that seals the Vault Key for biometric unlock, in both forms (the current one and Lumio 1.1.0's), if there is one. A
     * backend without one has nothing to delete.
     */
    fun deleteBiometricKey() {}

    /** Creates the current key that seals the Vault Key for biometric unlock, replacing any key under its name. */
    fun createBiometricKey()

    /** Deletes Lumio 1.1.0's biometric unlock key, if there is one. The current key stays. */
    fun deleteReleasedBiometricKey() {}

    /**
     * The bytes that the biometric unlock file holds for [plain], sealed under the biometric key without a prompt. Null when there is no
     * biometric key.
     */
    fun biometricSeal(plain: ByteArray): ByteArray?

    /** The `KeyInfo.securityLevel` that the Keystore reports for [key]. */
    fun securityLevel(key: SecretKey): Int

    /** True when the device has a StrongBox. */
    fun strongBox(): Boolean

    /** The device's Keystore capabilities, probed without a vault. */
    fun probe(): DeviceSecurity
}

/**
 * The app's backend: the non-exportable keys in the Android Keystore, through [VaultKeystore]. [hardwareKeyUserAuth] is true in the
 * app; only [app.lensly.core.vault.instrumentedVault] passes false.
 */
class AndroidKeystoreBackend(
    private val context: Context,
    private val hardwareKeyUserAuth: Boolean = true,
) : VaultKeys {
    override fun createHardwareKey(): SecretKey = VaultKeystore.createHardwareKey(userAuth = hardwareKeyUserAuth)

    override fun hardwareKey(): SecretKey = VaultKeystore.hardwareKey()

    override fun useDeviceCheckKey() = VaultKeystore.useDeviceCheckKey(userAuth = hardwareKeyUserAuth)

    override fun createSlotKey() = VaultKeystore.createSlotKey()

    override fun deviceLocked(): Boolean = VaultKeystore.isDeviceLocked(context)

    override fun slotMac(message: ByteArray): ByteArray = VaultKeystore.slotMac(message, ::deviceLocked)

    override fun createHeaderKey() = VaultKeystore.createHeaderKey()

    override fun headerMac(message: ByteArray): ByteArray = VaultKeystore.headerMac(message, ::deviceLocked)

    override fun createFailureMacKey(seq: Long): SecretKey = VaultKeystore.createFailureMacKey(seq, ::deviceLocked)

    override fun failureMacKey(seq: Long): SecretKey? = VaultKeystore.failureMacKey(seq)

    override fun deleteFailureMacKeysExcept(keepSeq: Long?) = VaultKeystore.deleteFailureMacKeysExcept(keepSeq)

    override fun deleteFailureMacKey(seq: Long) = VaultKeystore.deleteFailureMacKey(seq)

    override fun failureMacKeySeqs(): List<Long> = VaultKeystore.failureMacKeySeqs()

    override fun createFolderKey(keyId: String): SecretKey = VaultKeystore.createFolderKey(keyId)

    override fun folderKey(keyId: String): SecretKey? = VaultKeystore.folderKey(keyId)

    override fun deleteFolderKey(keyId: String) = VaultKeystore.deleteFolderKey(keyId)

    override fun folderKeyIds(): List<String> = VaultKeystore.folderKeyIds()

    override fun createPendingPhotoKey(): SecretKey = VaultKeystore.createPendingPhotoKey()

    override fun pendingPhotoKey(): SecretKey? = VaultKeystore.pendingPhotoKey()

    override fun deletePendingPhotoKey() = VaultKeystore.deletePendingPhotoKey()

    override fun createPhotoKeyFileTagKey(): SecretKey = VaultKeystore.createPhotoKeyFileTagKey()

    override fun photoKeyFileTagKey(): SecretKey? = VaultKeystore.photoKeyFileTagKey()

    override fun deleteAll() = VaultKeystore.deleteAll()

    override fun deleteAllButPendingPhotoKey() = VaultKeystore.deleteAll(keepPendingPhotoKey = true)

    override fun deleteBiometricKey() = VaultKeystore.deleteBiometricKey()

    override fun createBiometricKey() = VaultKeystore.createBiometricKey()

    override fun deleteReleasedBiometricKey() = VaultKeystore.deleteReleasedBiometricKey()

    override fun biometricSeal(plain: ByteArray): ByteArray? = VaultKeystore.sealBiometric(plain)

    override fun securityLevel(key: SecretKey): Int = VaultKeystore.securityLevel(key)

    override fun strongBox(): Boolean = VaultKeystore.strongBoxFeature(context)

    override fun probe(): DeviceSecurity = VaultKeystore.probe(context)
}

/** [PendingPhotoKey.ensure] for the app's vault folder and Keystore. The camera calls it on its sealing thread, before a shot is saved. */
fun ensurePendingPhotoKey(context: Context) {
    PendingPhotoKey.ensure(VaultLayout.of(context), AndroidKeystoreBackend(context.applicationContext))
}