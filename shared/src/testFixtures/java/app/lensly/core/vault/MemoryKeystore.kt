package app.lensly.core.vault

import java.security.KeyStoreException
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey

/**
 * A [VaultKeys] and [RegistryKeys] whose keys live in JVM memory. The Android Keystore is not available to unit tests, so the vault's
 * logic runs against these keys, and the device-only parts are covered by the instrumented tests.
 */
class MemoryKeystore : VaultKeys, RegistryKeys {
    /** When false, [biometricSeal] returns null, as a Keystore with no biometric key does. */
    var biometricKeyPresent = true

    private var hardware: SecretKey? = null
    private var slotKey: SecretKey? = null
    private var headerKey: SecretKey? = null
    private val failureMacs = mutableMapOf<Long, SecretKey>()
    private val registryMacs = mutableMapOf<Long, SecretKey>()
    private val registryRevoked = mutableSetOf<String>()
    /** Concurrent, since the promotion cleanup changes it while an open session reads it. */
    private val folderKeys = ConcurrentHashMap<String, SecretKey>()
    private var pendingPhoto: SecretKey? = null
    private var photoKeyFileTag: SecretKey? = null

    /** When true, deleting a folder key fails, as a Keystore error would. The key stays where it was. */
    var failFolderKeyDeletes = false

    /** When true, [deleteAll] fails before it removes anything, as a Keystore error would. */
    var failDeleteAll = false

    /** When true, using the hardware key needs a device authentication first, as a user-auth Keystore key does. */
    var hardwareAuthRequired = false

    /** When true, the device check key can be neither made nor used, as on a device without a screen lock. */
    var deviceCheckKeyRefused = false

    /** True while the Keystore holds the device check key. */
    var deviceCheckKeyPresent = false
        private set

    /** When true, the device check key alone needs a device authentication: its window has passed, and the hardware key's has not. */
    var deviceCheckAuthRequired = false

    /** How many times the device check key was used, refused uses included. */
    var deviceCheckKeyUses = 0
        private set

    /** How many times the hardware key was asked for, refused uses included. */
    var hardwareKeyUses = 0
        private set

    /** The device check key needs a device authentication whenever the hardware key does, and when its own shorter window has passed. */
    override fun useDeviceCheckKey() {
        deviceCheckKeyUses++
        if (deviceCheckKeyRefused) throw VaultException("The Keystore refused the device check key.")
        deviceCheckKeyPresent = true
        if (hardwareAuthRequired || deviceCheckAuthRequired) throw VaultAuthRequiredException("The device check key needs a device authentication.")
    }

    /** When true, the hardware key is gone for good, as after the screen lock was removed. */
    var hardwareKeyInvalidated = false

    /** True once [deleteBiometricKey] has run. */
    var biometricKeyDeleted = false
        private set

    override fun deleteBiometricKey() {
        biometricKeyDeleted = true
    }

    override fun biometricSeal(plain: ByteArray): ByteArray? = if (biometricKeyPresent) FakeBiometricSeal.seal(plain) else null

    override fun createBiometricKey() {
        biometricKeyPresent = true
    }

    override fun createHardwareKey(): SecretKey = newAesKey().also { hardware = it }

    override fun hardwareKey(): SecretKey {
        hardwareKeyUses++
        if (hardwareKeyInvalidated) throw VaultKeyInvalidatedException("The hardware key was invalidated.")
        if (hardwareAuthRequired) throw VaultAuthRequiredException("The hardware key needs a device authentication.")
        return hardware ?: throw VaultKeyInvalidatedException("The vault's hardware key is missing from the Keystore.")
    }

    /** Replaces the slot key. A vault sealed under the old key no longer opens, which is how a test shows the binding. */
    override fun createSlotKey() {
        slotKey = newHmacKey()
    }

    /** Removes the slot key, as a Keystore that lost it would. */
    fun removeSlotKey() {
        slotKey = null
    }

    override fun slotMac(message: ByteArray): ByteArray = macWith(slotKey, "slot", message)

    /** Replaces the header key. A header MACed under the old key no longer verifies, so the vault is unverifiable. */
    override fun createHeaderKey() {
        headerKey = newHmacKey()
    }

    override fun headerMac(message: ByteArray): ByteArray = macWith(headerKey, "header", message)

    private fun macWith(key: SecretKey?, what: String, message: ByteArray): ByteArray {
        val usable = key ?: throw VaultKeyInvalidatedException("The vault's $what key is missing from the Keystore.")
        return Mac.getInstance("HmacSHA256").apply { init(usable) }.doFinal(message)
    }

    override fun createFailureMacKey(seq: Long): SecretKey = newHmacKey().also { failureMacs[seq] = it }

    override fun failureMacKey(seq: Long): SecretKey? = failureMacs[seq]

    override fun deleteFailureMacKeysExcept(keepSeq: Long?) {
        failureMacs.keys.removeAll { it != keepSeq }
    }

    override fun deleteFailureMacKey(seq: Long) {
        failureMacs.remove(seq)
    }

    override fun failureMacKeySeqs(): List<Long> = failureMacs.keys.toList()

    override fun createRegistryMacKey(seq: Long): SecretKey = newHmacKey().also { registryMacs[seq] = it }

    override fun registryMacKey(seq: Long): SecretKey? = registryMacs[seq]

    /** How many registry keys deletes may still remove, in all, before one throws a [KeyStoreException]. Null means no limit. */
    var registryDeletesLeft: Int? = null

    override fun deleteRegistryMacKeysExcept(keepSeq: Long?) {
        for (seq in registryMacs.keys.filter { it != keepSeq }.sorted()) {
            val left = registryDeletesLeft
            if (left != null) {
                if (left == 0) throw KeyStoreException("busy")
                registryDeletesLeft = left - 1
            }
            registryMacs.remove(seq)
        }
    }

    override fun registryMacKeySeqs(): List<Long> = registryMacs.keys.toList()

    override fun anchorRegistryRevocation(keyId: String) {
        registryRevoked += keyId
    }

    override fun registryRevokedKeyIds(): List<String> = registryRevoked.toList()

    /** Forgets every anchored revocation, as a store sealed before revocations were anchored holds none. */
    fun forgetRegistryRevocations() {
        registryRevoked.clear()
    }

    override fun createFolderKey(keyId: String): SecretKey = newAesKey().also { folderKeys[keyId] = it }

    override fun folderKey(keyId: String): SecretKey? = folderKeys[keyId]

    override fun deleteFolderKey(keyId: String) {
        if (failFolderKeyDeletes) throw VaultException("The Keystore refused to delete the key.")
        folderKeys.remove(keyId)
    }

    override fun folderKeyIds(): List<String> = folderKeys.keys.toList()

    override fun createPendingPhotoKey(): SecretKey = newAesKey().also { pendingPhoto = it }

    override fun pendingPhotoKey(): SecretKey? = pendingPhoto

    override fun deletePendingPhotoKey() {
        pendingPhoto = null
    }

    override fun createPhotoKeyFileTagKey(): SecretKey = newHmacKey().also { photoKeyFileTag = it }

    override fun photoKeyFileTagKey(): SecretKey? = photoKeyFileTag

    /** How many Delay State MAC keys exist. */
    fun failureMacKeyCount(): Int = failureMacs.size

    /** Puts [key] back under [keyId], as if the Keystore had never deleted it. For a test of what a deleted key would have opened. */
    fun restoreFolderKey(keyId: String, key: SecretKey) {
        folderKeys[keyId] = key
    }

    override fun deleteAll() {
        deleteAllButPendingPhotoKey()
        pendingPhoto = null
    }

    override fun deleteAllButPendingPhotoKey() {
        if (failDeleteAll) throw VaultException("The Keystore refused to delete the keys.")
        hardware = null
        deviceCheckKeyPresent = false
        slotKey = null
        headerKey = null
        failureMacs.clear()
        folderKeys.clear()
        photoKeyFileTag = null
    }

    override fun securityLevel(key: SecretKey): Int = TRUSTED_ENVIRONMENT

    override fun strongBox(): Boolean = false

    override fun probe(): DeviceSecurity = DeviceSecurity(strongBox = false, hardwareBacked = true)

    private fun newAesKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private fun newHmacKey(): SecretKey = KeyGenerator.getInstance("HmacSHA256").generateKey()

    private companion object {
        /** `KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT`, so the vault treats the test key as hardware-backed. */
        const val TRUSTED_ENVIRONMENT = 1
    }
}

/**
 * The stand-in for the biometric seal of [VaultKeystore.sealBiometric]: a fixed pad, which is reversible, so a test can open a sealed file and
 * see which key it holds. Shared by [MemoryKeystore] and the fake biometric crypto.
 */
object FakeBiometricSeal {
    private val pad = ByteArray(64) { (it * 37 + 11).toByte() }

    fun seal(plain: ByteArray): ByteArray = xor(plain)

    fun open(sealed: ByteArray): ByteArray = xor(sealed)

    private fun xor(bytes: ByteArray): ByteArray = ByteArray(bytes.size) { (bytes[it].toInt() xor pad[it].toInt()).toByte() }
}
