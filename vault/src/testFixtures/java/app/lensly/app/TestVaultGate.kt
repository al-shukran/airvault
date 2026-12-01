package app.lensly.app

import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultSession

/**
 * A [VaultGate] around [vault], for a test that builds its own vault (a temp layout, a memory Keystore, a fake clock). It is a test
 * fixture, so no shipped code can build a gate around a vault of its own: the app's gate is `VaultGate(context, onErased, attach)`.
 */
fun testVaultGate(vault: Vault, attach: (VaultSession) -> SessionAttachment? = { null }): VaultGate = VaultGate(vault, VaultHolder(attach))
