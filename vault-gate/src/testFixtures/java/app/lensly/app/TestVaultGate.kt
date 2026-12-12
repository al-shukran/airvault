package app.lensly.app

import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultSession

/** A [VaultGate] around [vault], for a test that builds its own vault (a temp layout, a memory Keystore, a fake clock). */
fun testVaultGate(
    vault: Vault,
    purge: (suspend (VaultSession) -> Unit)? = null,
    // Last, so a trailing lambda is the attach.
    attach: (VaultSession) -> SessionAttachment? = { null },
): VaultGate = VaultGate(vault, purge = purge, attach = attach)
