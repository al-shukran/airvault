package app.lensly.app

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.snapshots.Snapshot
import app.lensly.core.vault.Clock
import app.lensly.core.vault.RealClock
import app.lensly.core.vault.VaultSession
import app.lensly.ui.navigation.LockPolicy
import app.lensly.ui.navigation.LockRules
import app.lensly.ui.navigation.PickerStop

/**
 * Holds the one open [VaultSession], and the [SessionAttachment] kept for it. [lock] first wipes the attachment, which cancels the
 * background work kept for the session, and then closes the session, which zeroes the Vault Key. It does not wait for that work: work
 * that was already running and reaches the session afterwards finds it closed, and reads nothing through it.
 *
 * The open session has an idle deadline, checked by [openSession] and [sessionAttachment] before they return (#4325). A process that
 * Android froze does not run the cover's lock timer, so a caller that reaches the session after the deadline must still find it locked.
 * The deadline uses the same monotonic [clock] and [LockPolicy] as the cover's `InactivityLock`: [idlePolicy] is Lensly's policy by
 * default and Lumio's saved Auto-Lock choice with its own gate. The idle time counts from the session's [adopt], restarts when the cover
 * reports a touch ([noteActivity]), pauses while an own launch is open under a policy that keeps launches unlocked, and counts that
 * launch's return as activity. A read never counts as activity. At or after the deadline a read locks as [lock] does: it wipes the
 * attachment, closes the session, ends any unlock still running, and increments the snapshot state so every reader hears of the lock.
 * The check and the lock run under the holder's monitor, as every other change does, so the cover and another thread cannot race.
 *
 * An unlock takes [unlockEpoch] before it starts and hands it to [adopt] when it finishes. If the vault was locked
 * in between, the late session is closed and never kept, so a lock always wins.
 *
 * [attach] makes the state that an app keeps for each open session. The shared cover keeps none, so it defaults to nothing.
 *
 * [openSession] and [sessionAttachment] are observable: a composable that reads either one recomposes when [adopt] or [lock] changes the
 * session, so a screen that needs the vault open reacts to a lock at once, not at its next recomposition (#3665).
 */
class VaultHolder(
    private val idlePolicy: () -> LockPolicy = { LockPolicy.LENSLY },
    private val clock: Clock = RealClock,
    // Last, so a trailing lambda is the attach, as before the idle guard was added.
    private val attach: (VaultSession) -> SessionAttachment? = { null },
) {
    private var session: VaultSession? = null
    private var attachment: SessionAttachment? = null
    private var epoch = 0L
    private var confirmDue = false
    private var lastActivityMs = 0L

    /** Counts the changes of [session] and of [confirmDue]. Reading it in composition makes the reader recompose on the next change. */
    private val changes = mutableIntStateOf(0)

    /** The open session, or null while the vault is locked or its idle deadline has passed. */
    @Synchronized
    fun openSession(): VaultSession? {
        changes.intValue
        expireIdleLocked()
        return session
    }

    /** The attachment kept for the open session, or null while the vault is locked, its idle deadline has passed, or the app keeps none. */
    @Synchronized
    fun sessionAttachment(): SessionAttachment? {
        changes.intValue
        expireIdleLocked()
        return attachment
    }

    /**
     * Records an interaction at [nowMs] on the idle clock. The cover calls it for each touch with the same clock's reading. A reading
     * older than the latest activity does not shorten the deadline, and a call while the vault is locked is ignored. A reading at or
     * after the deadline locks instead of restarting it, so a touch or other activity after the deadline cannot revive the session.
     * Returns true when this call locked the session, so the cover can follow at once.
     */
    @Synchronized
    fun noteActivity(nowMs: Long): Boolean {
        if (session == null) return false
        expireIdleLocked(nowMs)
        if (session == null) return true
        if (nowMs > lastActivityMs) lastActivityMs = nowMs
        return false
    }

    /** True while the App Password must be given again before a screen may use the open session. Observable, as [openSession] is. */
    @Synchronized
    fun confirmDue(): Boolean {
        changes.intValue
        return confirmDue
    }

    /** Asks for the App Password again before a screen may use the open session. Returns false, and asks nothing, while the vault is locked. */
    @Synchronized
    fun requireConfirm(): Boolean {
        if (session == null) return false
        confirmDue = true
        changes.intValue++
        return true
    }

    /** The App Password was right. Returns false when nothing was due any more, because a lock came first. */
    @Synchronized
    fun confirmed(): Boolean {
        if (!confirmDue) return false
        confirmDue = false
        changes.intValue++
        return true
    }

    /** Marks the start of an unlock. Pass the value to [adopt]. */
    @Synchronized
    fun unlockEpoch(): Long = epoch

    /**
     * Keeps [opened] as the open session. Returns false, and hands [opened] to [refused], which closes it, if the vault was locked after
     * [epoch] was read. A session that [opened] replaces goes as in [lock]: its attachment is wiped first, then it is closed. If that wipe or
     * [attach] fails, [opened] goes to [refused] too and the vault stays locked, so no session is kept with the wiped attachment of another.
     * Readers hear of the change once the new attachment is in place.
     */
    @Synchronized
    fun adopt(opened: VaultSession, epoch: Long, refused: (VaultSession) -> Unit = VaultSession::close): Boolean {
        if (epoch != this.epoch) {
            refused(opened)
            return false
        }
        try {
            try {
                attachment?.wipe()
            } finally {
                attachment = null
                session?.close()
                session = opened
                confirmDue = false
                // Before the attach, so an attach that reads the session does not measure it against an older time.
                lastActivityMs = clock.elapsedMillis()
            }
            attachment = attach(opened)
        } catch (e: Throwable) {
            session = null
            refused(opened)
            throw e
        } finally {
            changes.intValue++
        }
        return true
    }

    /**
     * Wipes and drops the attachment, then closes the open session and zeroes its Vault Key, even when the wipe fails. Any unlock still
     * running will not keep its session.
     */
    @Synchronized
    fun lock() = lockLocked()

    /**
     * Locks the open session when the idle deadline has passed at [nowMs], which defaults to the clock's reading. Runs under the
     * holder's monitor. An open own launch pauses the countdown under a policy that keeps launches unlocked, as it does for
     * [LockRules.idlePaused].
     *
     * It runs in the global snapshot, because a read can come from a composition or a read-only snapshot. The launch count is then the
     * current one, and the lock is a change that every reader hears of and that no snapshot can refuse.
     */
    private fun expireIdleLocked(nowMs: Long = clock.elapsedMillis()) {
        if (session == null) return
        Snapshot.global {
            val policy = idlePolicy()
            if (!LockRules.idlePaused(policy, PickerStop.openCount > 0)) {
                val remaining = LockRules.idleRemainingMs(
                    policy = policy,
                    enteredAt = lastActivityMs,
                    lastTouch = lastActivityMs,
                    launchReturnedAt = PickerStop.lastReturnMs,
                    now = nowMs,
                )
                if (remaining <= 0) lockLocked()
            }
        }
    }

    /** The body of [lock], for a caller that already holds the monitor. */
    private fun lockLocked() {
        epoch++
        try {
            attachment?.wipe()
        } finally {
            attachment = null
            session?.close()
            session = null
            confirmDue = false
            lastActivityMs = 0L
            changes.intValue++
        }
    }
}

/**
 * State that an app keeps for one open session, such as Lensly's reads of its wallets. [VaultHolder] wipes it and drops it on lock, and
 * when a new session replaces the one it was kept for.
 */
interface SessionAttachment {
    /**
     * Drops everything kept for the session and cancels its background work. Called once, by [VaultHolder], while the session is still
     * open and before it is closed.
     */
    fun wipe() {}
}
