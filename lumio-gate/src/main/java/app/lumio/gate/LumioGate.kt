package app.lumio.gate

import android.content.Context
import app.lensly.app.SessionAttachment
import app.lensly.app.VaultGate
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultSession

/**
 * Lumio's vault and its [gate]. Every call reaches the vault through [gate], except Reset Lumio ([reset]), which wipes it with no password.
 *
 * Only :lumio may depend on this module (FS-655 property 3, checked in the root build.gradle.kts), so :app cannot name [reset], and the
 * public API of :vault-gate keeps no password-free wipe.
 */
class LumioGate(
    private val vault: Vault,
    purge: (suspend (VaultSession) -> Unit)? = null,
    attach: (VaultSession) -> SessionAttachment? = { null },
) {
    /**
     * Lumio's gate around its vault, which [onErased] follows after the vault erased itself. [beforeOpen] is the vault's: it runs in every
     * unlock by password before the vault opens. [purge] is the gate's, see [VaultGate].
     */
    constructor(
        context: Context,
        onErased: () -> Unit,
        beforeOpen: () -> Int = { 0 },
        purge: (suspend (VaultSession) -> Unit)? = null,
        attach: (VaultSession) -> SessionAttachment? = { null },
    ) : this(Vault(context, onErased = onErased, readsLumio110 = true, beforeOpen = beforeOpen), purge = purge, attach = attach)

    /** The gate that every call but [reset] goes through. */
    val gate: VaultGate = VaultGate(vault, purge = purge, attach = attach)

    /**
     * Reset Lumio: wipes the vault with its Keystore keys, which the owner confirmed on the Reset screen. The gate locks first, so its keys
     * are zeroed before any file goes. A vault file that cannot be deleted throws [app.lensly.core.vault.VaultException], and the erase is
     * finished the next time the gate opens (see [Vault.finishPendingWipe]).
     */
    suspend fun reset() {
        gate.lock()
        vault.wipe()
    }
}
