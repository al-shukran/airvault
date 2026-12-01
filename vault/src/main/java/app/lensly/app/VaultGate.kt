package app.lensly.app

import android.content.Context
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultSession

/**
 * The app's vault, with the [VaultHolder] that keeps its open session. Screens reach the vault and its session only through this gate,
 * so the two are wired in one place. The session members delegate to the holder, so a caller's calls to the session read as before.
 */
class VaultGate internal constructor(
    val vault: Vault,
    private val holder: VaultHolder,
) {
    /** The app's gate. A gate around a vault that a test builds comes from `testVaultGate`, in this module's test fixtures. */
    constructor(context: Context, onErased: () -> Unit, attach: (VaultSession) -> SessionAttachment? = { null }) :
        this(Vault(context, onErased = onErased), VaultHolder(attach))

    /** The tries left before erase to warn with, as [Vault.triesBeforeErase] says. */
    suspend fun triesBeforeErase(): Int? = vault.triesBeforeErase()

    /** The open session, or null while the vault is locked. */
    fun openSession(): VaultSession? = holder.openSession()

    /** The attachment kept for the open session, or null while the vault is locked or the app keeps none. */
    fun sessionAttachment(): SessionAttachment? = holder.sessionAttachment()

    /** Marks the start of an unlock. Pass the value to [adopt]. */
    fun unlockEpoch(): Long = holder.unlockEpoch()

    /** Keeps [opened] as the open session, as [VaultHolder.adopt] does. */
    fun adopt(opened: VaultSession, epoch: Long): Boolean = holder.adopt(opened, epoch)

    /** Closes the open session, as [VaultHolder.lock] does. */
    fun lock() = holder.lock()
}
