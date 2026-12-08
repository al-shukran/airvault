package app.lensly.app

import android.content.Context
import app.lensly.core.vault.DeviceSecurity
import app.lensly.core.vault.DuressResult
import app.lensly.core.vault.FailureCapResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultSession

/**
 * The app's vault, with the [VaultHolder] that keeps its open session. Screens reach the vault and its session only through this gate,
 * so the two are wired in one place. The session members delegate to the holder, so a caller's calls to the session read as before.
 *
 * The vault is `internal`, and `:vault` is not on the compile classpath of a module that depends on this one, so `:app` calls the vault
 * only through the members below (FS-655 property 3). None of them wipes the vault: the wipe is `WipeVaultPorts`, which runs only after
 * its own App Password check, and the erase that the vault runs by itself on its owner's last allowed wrong try.
 */
class VaultGate private constructor(
    internal val vault: Vault,
    private val holder: VaultHolder,
) {
    /**
     * A gate around [vault]. Only a module that has `:vault` on its compile classpath can name a [Vault]: tests (through `testVaultGate`)
     * and `:lumio-gate`, which keeps the vault for Reset Lumio. `:app` builds its gate from a context.
     */
    constructor(vault: Vault, attach: (VaultSession) -> SessionAttachment? = { null }) : this(vault, VaultHolder(attach))

    /** The app's gate. */
    constructor(context: Context, onErased: () -> Unit, attach: (VaultSession) -> SessionAttachment? = { null }) :
        this(Vault(context, onErased = onErased), attach)

    /** The tries left before erase to warn with, as [Vault.triesBeforeErase] says. */
    suspend fun triesBeforeErase(): Int? = vault.triesBeforeErase()

    /**
     * Saves the Failure Delay cap and the erase count behind the App Password, as [Vault.setFailureLimits] does: a wrong password counts as
     * a wrong try, and the last allowed one erases the vault.
     */
    suspend fun saveFailureLimits(password: CharArray, capMs: Long?, wipeAfter: Int?): FailureCapResult =
        vault.setFailureLimits(password, capMs, wipeAfter)

    /** The saved Failure Delay cap, as [Vault.failureDelayCapMs] says. */
    suspend fun failureDelayCapMs(): Long? = vault.failureDelayCapMs()

    /** The saved erase count, as [Vault.failureEraseAfter] says. */
    suspend fun failureEraseAfter(): Int = vault.failureEraseAfter()

    /** Sets the Duress Password and makes its Decoy Vault, as [Vault.setDuress] does. */
    suspend fun setDuress(
        session: VaultSession,
        duressPassword: CharArray,
        populate: (VaultSession) -> Unit,
        fillRecords: (VaultSession) -> Unit,
    ): DuressResult = vault.setDuress(session, duressPassword, populate, fillRecords)

    /** Sets the Duress Password and makes its Decoy Vault with no record written into it, as [Vault.setDuress] does. */
    suspend fun setDuress(session: VaultSession, duressPassword: CharArray, populate: (VaultSession) -> Unit): DuressResult =
        vault.setDuress(session, duressPassword, populate)

    /** Removes the Duress Password and its Decoy Vault, as [Vault.removeDuress] does. The real vault's files are never touched. */
    suspend fun removeDuress(session: VaultSession) = vault.removeDuress(session)

    /** The Keystore capabilities of the vault, as [Vault.deviceSecurity] says. */
    fun deviceSecurity(): DeviceSecurity = vault.deviceSecurity()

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
