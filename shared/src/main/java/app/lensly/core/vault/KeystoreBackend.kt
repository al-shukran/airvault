package app.lensly.core.vault

import java.io.IOException
import java.security.GeneralSecurityException
import java.security.ProviderException
import javax.crypto.SecretKey

/**
 * The Keystore operations that the vault's storage in :shared needs: the wallet folder keys, the pending photo key and the key that tags
 * the photo key files. The vault itself holds a `VaultKeys`, declared in :vault with the calls that delete or replace the vault's own
 * keys, and hands its storage this part only. No :shared or :app code can name those calls or the app's backend that makes them (FS-655
 * property 3). Unit tests use an in-memory backend, because the Android Keystore is not available on the JVM.
 */
interface KeystoreBackend {
    /** Creates the key of wallet folder [keyId], replacing any key under that id, and returns it. */
    fun createFolderKey(keyId: String): SecretKey

    /** The key of wallet folder [keyId], or null once it has been deleted. */
    fun folderKey(keyId: String): SecretKey?

    /** Deletes the key of wallet folder [keyId], if there is one. */
    fun deleteFolderKey(keyId: String)

    /** The ids of the wallet folder keys the Keystore holds. Throws if the Keystore cannot list them. */
    fun folderKeyIds(): List<String>

    /** Creates the key that wraps the private photo key of photos taken before the first setup, replacing any key there, and returns it. */
    fun createPendingPhotoKey(): SecretKey

    /** The key that wraps the private photo key of photos taken before the first setup, or null once it has been deleted. */
    fun pendingPhotoKey(): SecretKey?

    /** Deletes the key that wraps the private photo key of photos taken before the first setup, if there is one. */
    fun deletePendingPhotoKey()

    /**
     * Creates the HMAC-SHA256 key that tags the photo key files (see [PhotoKeyFile]), replacing any key there, and returns it. Its use
     * needs no unlock, so the cover can check a key file before it seals to it.
     */
    fun createPhotoKeyFileTagKey(): SecretKey

    /** The key that tags the photo key files, or null when there is none. */
    fun photoKeyFileTagKey(): SecretKey?
}

/**
 * The Keystore operations of the registry store. Registry keys are not vault keys: erasing the vault leaves them, and none of these calls
 * reaches a vault key. The app's implementation is `AndroidRegistryKeys` in :vault-gate.
 */
interface RegistryKeys {
    /**
     * Creates the registry floor key for [seq], replacing any key under that number, and returns it. The registry's seal (see
     * [app.lensly.core.registry.update.RegistrySeal]) is MACed under the key of its floor, and a floor is only ever replaced by a higher
     * one, so a key's number is the highest sequence this device has accepted.
     */
    fun createRegistryMacKey(seq: Long): SecretKey

    /** The registry floor key for [seq], or null once it has been deleted. */
    fun registryMacKey(seq: Long): SecretKey?

    /**
     * Deletes every registry floor key except the one for [keepSeq], lowest first, and stops at the first failure. A failure part-way
     * therefore leaves the highest key, which still verifies the seal of that floor, or only [keepSeq]'s key, which is never
     * deleted. A null [keepSeq] deletes them all.
     */
    fun deleteRegistryMacKeysExcept(keepSeq: Long?)

    /** The sequence numbers of the registry floor keys the Keystore holds. Throws if the Keystore cannot list them. */
    fun registryMacKeySeqs(): List<Long>

    /**
     * Anchors the revocation of the registry signing key [keyId] by making a Keystore key under it, unless one is there. File access
     * cannot delete a Keystore key, so a revocation held here outlives the registry's files. A revocation is permanent: nothing removes
     * these keys, and erasing the vault leaves them.
     */
    fun anchorRegistryRevocation(keyId: String)

    /** The IDs of the registry signing keys whose revocation is anchored. Throws if the Keystore cannot list them. */
    fun registryRevokedKeyIds(): List<String>
}

/**
 * Runs a Keystore call. A Keystore error becomes a [VaultException], so a caller reports it and does not crash, and it is never
 * taken for a key that does not exist. Used by :vault as well.
 */
inline fun <T> keystoreCall(block: () -> T): T = try {
    block()
} catch (e: GeneralSecurityException) {
    throw VaultException("The Keystore could not complete a key operation.", e)
} catch (e: ProviderException) {
    throw VaultException("The Keystore could not complete a key operation.", e)
}

/** Runs a Keystore call on a path that must not fail: a Keystore error gives null. Used by :vault. */
inline fun <T> keystoreOrNull(block: () -> T): T? = try {
    block()
} catch (e: VaultDeviceLockedException) {
    // Not a key or a copy that cannot be read: a locked device is no verdict, so it reaches the caller.
    throw e
} catch (e: GeneralSecurityException) {
    null
} catch (e: ProviderException) {
    null
} catch (e: IOException) {
    null
} catch (e: VaultException) {
    null
}
