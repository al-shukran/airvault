package app.lensly.core.vault

import javax.crypto.SecretKey

/**
 * The registry store's keys in the Android Keystore, for the app's registry outside the vault. It implements [RegistryKeys] and nothing
 * else, so a holder can reach no vault key through it, not even by a cast: [VaultKeystore], which makes the keys, is declared in :vault,
 * which :app cannot name (FS-655 property 3).
 */
object AndroidRegistryKeys : RegistryKeys {
    override fun createRegistryMacKey(seq: Long): SecretKey = VaultKeystore.createRegistryMacKey(seq)

    override fun registryMacKey(seq: Long): SecretKey? = VaultKeystore.registryMacKey(seq)

    override fun deleteRegistryMacKeysExcept(keepSeq: Long?) = VaultKeystore.deleteRegistryMacKeysExcept(keepSeq)

    override fun registryMacKeySeqs(): List<Long> = VaultKeystore.registryMacKeySeqs()

    override fun anchorRegistryRevocation(keyId: String) = VaultKeystore.anchorRegistryRevocation(keyId)

    override fun registryRevokedKeyIds(): List<String> = VaultKeystore.registryRevokedKeyIds()
}
