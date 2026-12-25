package app.lensly.app

import androidx.compose.runtime.mutableIntStateOf
import app.lensly.core.vault.VaultSession

/**
 * Holds the one open [VaultSession], and the [SessionAttachment] kept for it. [lock] first wipes the attachment, which cancels the
 * background work kept for the session, and then closes the session, which zeroes the Vault Key. It does not wait for that work: work
 * that was already running and reaches the session afterwards finds it closed, and reads nothing through it.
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
    private val attach: (VaultSession) -> SessionAttachment? = { null },
) {
    private var session: VaultSession? = null
    private var attachment: SessionAttachment? = null
    private var epoch = 0L
    private var confirmDue = false

    /** Counts the changes of [session] and of [confirmDue]. Reading it in composition makes the reader recompose on the next change. */
    private val changes = mutableIntStateOf(0)

    /** The open session, or null while the vault is locked. */
    @Synchronized
    fun openSession(): VaultSession? {
        changes.intValue
        return session
    }

    /** The attachment kept for the open session, or null while the vault is locked or the app keeps none. */
    @Synchronized
    fun sessionAttachment(): SessionAttachment? {
        changes.intValue
        return attachment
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
    fun lock() {
        epoch++
        try {
            attachment?.wipe()
        } finally {
            attachment = null
            session?.close()
            session = null
            confirmDue = false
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
