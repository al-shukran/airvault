package app.lumio.gate

import android.content.Context
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultSession
import app.lensly.core.vault.debugEmulatorVault

/**
 * Debug-only: the demo vault of an emulator (see [debugEmulatorVault]), which Lumio's demo seed creates and opens with its own App Password.
 * It creates and unlocks only; it never wipes.
 *
 * This file lives in the debug source set only, so release and benchmark builds have no way to make this vault.
 */
class DebugDemoVault private constructor(private val vault: Vault) {
    /** Creates the vault with [password] when none exists. False when there is none and it was not created. */
    suspend fun createIfMissing(password: CharArray): Boolean = vault.exists() || vault.create(password) == CreateResult.Created

    /** The session that [password] opens, or null when it does not open the vault. */
    suspend fun unlock(password: CharArray): VaultSession? = (vault.unlock(password) as? UnlockResult.Unlocked)?.session

    companion object {
        /** The demo vault of this emulator, or null on any other device. */
        fun of(context: Context): DebugDemoVault? = debugEmulatorVault(context)?.let { DebugDemoVault(it) }
    }
}
