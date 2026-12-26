package app.lensly.app

import android.content.Context
import app.lensly.core.vault.Clock
import app.lensly.core.vault.DeviceSecurity
import app.lensly.core.vault.DuressResult
import app.lensly.core.vault.FailureCapResult
import app.lensly.core.vault.RealClock
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultSession
import app.lensly.ui.navigation.LockPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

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
    private val purge: (suspend (VaultSession) -> Unit)?,
) {
    /**
     * A gate around [vault]. Only a module that has `:vault` on its compile classpath can name a [Vault]: tests (through `testVaultGate`)
     * and `:lumio-gate`, which keeps the vault for Reset Lumio. `:app` builds its gate from a context.
     *
     * [purge] removes the app's data that the vault of a session cannot read, such as what a Duress Password unlock left of the vault it
     * erased. [attach] runs it for a session the gate keeps, and [release] for one it does not keep, so every unlock runs it (#3723).
     *
     * [idlePolicy] and [clock] set the idle deadline that every read of the session checks (#4325), as [VaultHolder] says. The defaults
     * are Lensly's policy and the elapsed real time; Lumio passes its saved Auto-Lock policy, and tests pass their own clock and policy.
     */
    constructor(
        vault: Vault,
        purge: (suspend (VaultSession) -> Unit)? = null,
        idlePolicy: () -> LockPolicy = { LockPolicy.LENSLY },
        clock: Clock = RealClock,
        // Last, so a trailing lambda is the attach, as before the idle guard was added.
        attach: (VaultSession) -> SessionAttachment? = { null },
    ) : this(vault, VaultHolder(idlePolicy = idlePolicy, clock = clock, attach = attach), purge)

    /** The app's gate. */
    constructor(
        context: Context,
        onErased: () -> Unit,
        idlePolicy: () -> LockPolicy = { LockPolicy.LENSLY },
        clock: Clock = RealClock,
        attach: (VaultSession) -> SessionAttachment? = { null },
    ) : this(Vault(context, onErased = onErased), attach = attach, idlePolicy = idlePolicy, clock = clock)

    /** Runs [purge] for the sessions that [release] closes. */
    private val releases = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The tries left before erase to warn with, as [Vault.triesBeforeErase] says. */
    suspend fun triesBeforeErase(): Int? = vault.triesBeforeErase()

    /** The Failure Delay still to run, or 0 when none runs, as [Vault.waitRemainingMs] says. It counts no try and changes nothing. */
    suspend fun waitRemainingMs(): Long = vault.waitRemainingMs()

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

    /** Whether the Duress Password may be set by a setup that a lock cut short, as [Vault.duressUnfinished] says. */
    val duressUnfinished: Boolean get() = vault.duressUnfinished

    /** Drops [duressUnfinished] once the owner has read it. */
    fun dismissDuressUnfinished() = vault.dismissDuressUnfinished()

    /** The Keystore capabilities of the vault, as [Vault.deviceSecurity] says. */
    fun deviceSecurity(): DeviceSecurity = vault.deviceSecurity()

    /** The open session, or null while the vault is locked or its idle deadline has passed (#4325). */
    fun openSession(): VaultSession? = holder.openSession()

    /** The attachment kept for the open session, or null while the vault is locked, its idle deadline has passed, or the app keeps none. */
    fun sessionAttachment(): SessionAttachment? = holder.sessionAttachment()

    /** Records an interaction at [nowMs] on the idle clock, as [VaultHolder.noteActivity] says. The cover calls it for each touch. */
    fun noteActivity(nowMs: Long) = holder.noteActivity(nowMs)

    /** Whether the App Password must be given again before a screen may use the open session, as [VaultHolder.confirmDue] says. */
    fun confirmDue(): Boolean = holder.confirmDue()

    /** Asks for the App Password again, as [VaultHolder.requireConfirm] does. False while the vault is locked. */
    internal fun requireConfirm(): Boolean = holder.requireConfirm()

    /** Ends what [requireConfirm] asked for, after an accepted App Password. False when a lock came first. */
    internal fun confirmed(): Boolean = holder.confirmed()

    /** Marks the start of an unlock. Pass the value to [adopt]. */
    fun unlockEpoch(): Long = holder.unlockEpoch()

    /**
     * Keeps [opened] as the open session, as [VaultHolder.adopt] does. A session that is not kept, because the vault was locked meanwhile, goes
     * to [release], so the purge that its unlock owes still runs.
     */
    fun adopt(opened: VaultSession, epoch: Long): Boolean = holder.adopt(opened, epoch, refused = ::release)

    /**
     * Closes [session], an unlocked session that the gate does not keep, such as the cover gallery's or one that [adopt] refused. The app's
     * purge runs on it first, in the background, so a Duress Password unlock on any path leaves nothing of the erased vault (#3723); a purge
     * that fails is run again by the next unlock. The session is then closed once the vault's own cleanup is done with it, as
     * [Vault.closeAfterCleanup] says. With no purge, it goes to [Vault.closeAfterCleanup] at once. Returns before the purge ends.
     */
    fun release(session: VaultSession) {
        val purge = purge ?: return vault.closeAfterCleanup(session)
        releases.launch {
            try {
                purge(session)
            } catch (e: Exception) {
                // The purge runs again at the next unlock.
            } finally {
                vault.closeAfterCleanup(session)
            }
        }
    }

    /** Closes the open session, as [VaultHolder.lock] does. */
    fun lock() = holder.lock()
}
