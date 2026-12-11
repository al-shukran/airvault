package app.lensly.app

import app.lensly.core.vault.KeystoreBackend
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultRecordNames
import app.lensly.core.vault.VaultSession

/**
 * A session over [layout] whose settings record exists, as in a vault that [app.lensly.core.vault.Vault] creates: the vault starts with a
 * record that holds no value, so [SettingsStore] reads the defaults until a test saves settings. A bare folder has no record file, which
 * [SettingsStore] reads as a deleted record. A record already in the folder is kept, so a test can reopen the vault.
 */
fun openVaultSession(layout: VaultLayout, vaultKey: ByteArray, keys: KeystoreBackend = MemoryKeystore()): VaultSession {
    val session = VaultSession(layout, keys, vaultKey.copyOf())
    val file = session.vaultRecordFileForTesting(SETTINGS_RECORD)
    if (!file.isFile) {
        file.parentFile?.mkdirs()
        file.writeBytes(VaultRecordNames.sealedUnset(vaultKey, SETTINGS_RECORD))
    }
    return session
}

private const val SETTINGS_RECORD = "settings"
