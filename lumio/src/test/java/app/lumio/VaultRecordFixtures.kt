package app.lumio

import app.lensly.core.vault.VaultRecordNames
import app.lensly.core.vault.VaultSession

/**
 * Gives [this] session the file of record [name] that holds no value, as a vault that [app.lensly.core.vault.Vault] creates starts with, so a store
 * reads it as never saved. A bare folder has no record file, which a store that reads a missing file as a deleted one reads as damage. A file
 * already in the folder is kept, so a test can reopen the vault.
 */
fun VaultSession.withEmptyRecord(vaultKey: ByteArray, name: String): VaultSession = apply {
    val file = vaultRecordFileForTesting(name)
    if (!file.isFile) {
        file.parentFile?.mkdirs()
        file.writeBytes(VaultRecordNames.sealedUnset(vaultKey, name))
    }
}

/** Flips the last byte of the file of record [name], which must exist, so the record fails authentication, as a file changed on disk does. */
fun VaultSession.failAuthentication(name: String) {
    val file = vaultRecordFileForTesting(name)
    file.writeBytes(file.readBytes().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() })
}
