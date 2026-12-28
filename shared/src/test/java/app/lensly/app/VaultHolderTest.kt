package app.lensly.app

import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import androidx.compose.runtime.snapshots.Snapshot
import app.lensly.core.vault.VaultSession
import app.lensly.ui.navigation.LockPolicy
import app.lensly.ui.navigation.PickerStop
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A lock, and the replacement of a session by [VaultHolder.adopt], wipe the attachment while its session is still open, then close the session. */
class VaultHolderTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val keys = MemoryKeystore()

    private fun open(seed: Int): VaultSession = VaultSession(VaultLayout(tmp.root), keys, ByteArray(32) { (it * 7 + seed).toByte() })

    private fun isOpen(session: VaultSession): Boolean = runCatching { session.deriveKey("probe").fill(0) }.isSuccess

    /** An attachment that notes, when it is wiped, whether its session was still open. */
    private class Probe(private val session: VaultSession, private val events: MutableList<String>, private val open: (VaultSession) -> Boolean) :
        SessionAttachment {
        override fun wipe() {
            events += if (open(session)) "wiped while open" else "wiped after close"
        }
    }

    @Test
    fun lockWipesTheAttachmentBeforeItClosesTheSession() {
        val events = mutableListOf<String>()
        val holder = VaultHolder(clock = FakeClock()) { Probe(it, events, ::isOpen) }
        val session = open(3)
        holder.adopt(session, holder.unlockEpoch())

        holder.lock()

        assertEquals(listOf("wiped while open"), events)
        assertFailsWith<IllegalStateException>("The session is closed when lock returns.") { session.deriveKey("probe") }
        assertNull(holder.openSession())
        assertNull(holder.sessionAttachment())
    }

    @Test
    fun adoptWipesTheOldAttachmentBeforeItClosesTheOldSession() {
        val events = mutableListOf<String>()
        val holder = VaultHolder(clock = FakeClock()) { Probe(it, events, ::isOpen) }
        val old = open(3)
        holder.adopt(old, holder.unlockEpoch())
        val oldAttachment = holder.sessionAttachment()
        val next = open(5)

        holder.adopt(next, holder.unlockEpoch())

        assertEquals(listOf("wiped while open"), events)
        assertFailsWith<IllegalStateException>("The old session is closed.") { old.deriveKey("probe") }
        assertSame(next, holder.openSession())
        assertEquals(true, isOpen(next))
        assertEquals(false, holder.sessionAttachment() === oldAttachment, "The new session has its own attachment.")
    }

    @Test
    fun aLockWhoseWipeFailsStillClosesTheSession() {
        val holder = VaultHolder(clock = FakeClock()) {
            object : SessionAttachment {
                override fun wipe() = error("wipe failed")
            }
        }
        val session = open(3)
        holder.adopt(session, holder.unlockEpoch())

        assertFailsWith<IllegalStateException> { holder.lock() }

        assertFailsWith<IllegalStateException>("The Vault Key is zeroed even when the wipe fails.") { session.deriveKey("probe") }
        assertNull(holder.openSession())
    }

    /** The need for the App Password belongs to one open session: a lock and a new session end it, and a locked vault never has it. */
    @Test
    fun theConfirmationEndsWithItsSession() {
        val holder = VaultHolder(clock = FakeClock())
        assertFalse(holder.requireConfirm(), "a locked vault has nothing to confirm")
        assertFalse(holder.confirmDue())

        holder.adopt(open(3), holder.unlockEpoch())
        assertTrue(holder.requireConfirm())
        assertTrue(holder.confirmDue())
        assertTrue(holder.confirmed())
        assertFalse(holder.confirmDue())

        holder.requireConfirm()
        holder.lock()
        assertFalse(holder.confirmDue())
        assertFalse(holder.confirmed(), "a password accepted after a lock confirms nothing")

        holder.adopt(open(5), holder.unlockEpoch())
        holder.requireConfirm()
        holder.adopt(open(7), holder.unlockEpoch())
        assertFalse(holder.confirmDue(), "a new session was just unlocked")
    }

    /** No open session is kept with the wiped attachment of the one it replaced: an adopt whose attach fails leaves the vault locked. */
    @Test
    fun anAdoptWhoseAttachFailsLeavesTheVaultLocked() {
        val events = mutableListOf<String>()
        var fails = false
        val holder = VaultHolder(clock = FakeClock()) { if (fails) error("attach failed") else Probe(it, events, ::isOpen) }
        val old = open(3)
        holder.adopt(old, holder.unlockEpoch())
        val next = open(5)
        fails = true

        assertFailsWith<IllegalStateException> { holder.adopt(next, holder.unlockEpoch()) }

        assertEquals(listOf("wiped while open"), events)
        assertNull(holder.openSession(), "The vault is locked.")
        assertNull(holder.sessionAttachment(), "The wiped attachment is not kept.")
        assertEquals(false, isOpen(old))
        assertEquals(false, isOpen(next), "The session that could not be attached is closed.")
    }

    /**
     * An unlocked session that an adopt does not keep because its attach failed goes to the refused handler, as one refused by a lock does,
     * so the app's purge still runs on it (the purge of a Duress Password unlock, #3723).
     */
    @Test
    fun anAdoptWhoseAttachFailsHandsTheSessionToTheRefusedHandler() {
        val holder = VaultHolder(clock = FakeClock()) { error("attach failed") }
        val next = open(5)
        val refused = mutableListOf<VaultSession>()

        assertFailsWith<IllegalStateException> { holder.adopt(next, holder.unlockEpoch(), refused = { refused += it; it.close() }) }

        assertEquals(listOf(next), refused, "The session that could not be attached goes to the refused handler.")
        assertEquals(false, isOpen(next))
        assertNull(holder.openSession(), "The vault is locked.")
    }

    /**
     * #3665: [VaultHolder.openSession] and [VaultHolder.sessionAttachment] are snapshot reads, and [VaultHolder.adopt] and [VaultHolder.lock] write
     * what they read, so a composable that reads either one recomposes on the change.
     */
    @Test
    fun anAdoptAndALockReachEveryReaderOfTheSession() {
        val holder = VaultHolder(clock = FakeClock()) { object : SessionAttachment {} }
        val readers = mapOf<String, () -> Any?>("openSession" to holder::openSession, "sessionAttachment" to holder::sessionAttachment)
        val changes = mapOf("adopt" to { holder.adopt(open(3), holder.unlockEpoch()); Unit }, "lock" to holder::lock)
        val written = mutableSetOf<Any>()
        val observer = Snapshot.registerApplyObserver { changed, _ -> written.addAll(changed) }
        try {
            for ((change, run) in changes) {
                val reads = readers.mapValues { (_, read) -> mutableSetOf<Any>().also { seen -> Snapshot.observe(readObserver = { seen += it }) { read() } } }
                written.clear()
                run()
                Snapshot.sendApplyNotifications()
                for ((reader, seen) in reads) assertTrue(seen.any { it in written }, "A reader of $reader hears of the $change.")
            }
        } finally {
            observer.dispose()
        }
    }

    /** #4325: the acceptance case. The clock moves past the idle timeout without the cover's timer running; the next read finds no session. */
    @Test
    fun aSessionPastTheIdleDeadlineIsLockedOnItsNextRead() {
        val clock = FakeClock()
        val events = mutableListOf<String>()
        val holder = VaultHolder(idlePolicy = { LockPolicy.LENSLY }, clock = clock, attach = { Probe(it, events, ::isOpen) })
        val session = open(3)
        assertTrue(holder.adopt(session, holder.unlockEpoch()))

        clock.advance(LockPolicy.LENSLY.idleTimeoutMs + 1L)

        assertNull(holder.openSession(), "the idle deadline passed without the timer running")
        assertFailsWith<IllegalStateException>("the Vault Key is zeroed") { session.deriveKey("probe") }
        assertNull(holder.sessionAttachment(), "the attachment is gone too")
        assertEquals(listOf("wiped while open"), events, "the attachment is wiped once, while the session is still open")
        holder.lock()
        assertEquals(listOf("wiped while open"), events, "a second lock does nothing")
    }

    /** #4325: [VaultHolder.sessionAttachment] is also a reader that checks the idle deadline. */
    @Test
    fun sessionAttachmentPastTheIdleDeadlineIsNullAndLocksTheSession() {
        val clock = FakeClock()
        val events = mutableListOf<String>()
        val holder = VaultHolder(idlePolicy = { LockPolicy.LENSLY }, clock = clock, attach = { Probe(it, events, ::isOpen) })
        val session = open(3)
        holder.adopt(session, holder.unlockEpoch())

        clock.advance(LockPolicy.LENSLY.idleTimeoutMs + 1L)

        assertNull(holder.sessionAttachment(), "the attachment is not handed out after the idle deadline")
        assertNull(holder.openSession())
        assertFalse(isOpen(session))
        assertEquals(listOf("wiped while open"), events)
    }

    /** A touch reported by the cover restarts the same countdown that the cover's timer runs. */
    @Test
    fun aTouchRestartsTheIdleDeadline() {
        val clock = FakeClock()
        val holder = VaultHolder(idlePolicy = { LockPolicy.LENSLY }, clock = clock)
        val session = open(3)
        holder.adopt(session, holder.unlockEpoch())

        clock.advance(LockPolicy.LENSLY.idleTimeoutMs - 1_000L)
        holder.noteActivity(clock.elapsedMillis())
        clock.advance(LockPolicy.LENSLY.idleTimeoutMs - 1L)
        assertSame(session, holder.openSession(), "the touch restarted the countdown")

        clock.advance(1L)
        assertNull(holder.openSession(), "a full idle timeout after the last touch locks")
    }

    /** Activity at or after the deadline does not revive the session: the deadline is checked before it restarts the countdown. */
    @Test
    fun aTouchAfterTheIdleDeadlineDoesNotReviveTheSession() {
        val clock = FakeClock()
        val holder = VaultHolder(idlePolicy = { LockPolicy.LENSLY }, clock = clock)
        val session = open(3)
        holder.adopt(session, holder.unlockEpoch())

        clock.advance(LockPolicy.LENSLY.idleTimeoutMs + 1L)
        holder.noteActivity(clock.elapsedMillis())

        assertNull(holder.openSession(), "the deadline passed before the touch")
        assertFalse(isOpen(session))
    }

    /** Reading the session is not activity: a caller that polls it must not keep it open forever. */
    @Test
    fun readingTheSessionDoesNotRestartItsIdleDeadline() {
        val clock = FakeClock()
        val attachment = object : SessionAttachment {}
        val holder = VaultHolder(idlePolicy = { LockPolicy.LENSLY }, clock = clock, attach = { attachment })
        val session = open(3)
        holder.adopt(session, holder.unlockEpoch())

        clock.advance(LockPolicy.LENSLY.idleTimeoutMs - 1L)
        assertSame(session, holder.openSession())
        assertSame(attachment, holder.sessionAttachment())

        clock.advance(1L)
        assertNull(holder.openSession())
        assertNull(holder.sessionAttachment())
    }

    /** The deadline reads the app's policy each time, so a changed Auto-Lock choice applies to the session already open. */
    @Test
    fun theIdleDeadlineUsesThePolicyItIsGiven() {
        val clock = FakeClock()
        var policy = LockPolicy(idleTimeoutMs = 30 * 60_000L, lockWhenBackgrounded = false, ownLaunchesKeepUnlocked = false)
        val holder = VaultHolder(idlePolicy = { policy }, clock = clock)
        val session = open(3)
        holder.adopt(session, holder.unlockEpoch())

        clock.advance(2 * 60_000L)
        assertSame(session, holder.openSession(), "before the thirty minute deadline")

        policy = policy.copy(idleTimeoutMs = 60_000L)
        assertNull(holder.openSession(), "the shorter choice applies at once")
    }

    /** Under Lumio's policy the deadline runs while an own launch is open. */
    @Test
    fun aLaunchOpenPastTheLumioDeadlineLocks() = withLumioSession { holder, session, clock ->
        PickerStop.arm()
        clock.advance(30 * 60_000L - 1L)
        assertSame(session, holder.openSession())

        clock.advance(1L)
        assertNull(holder.openSession(), "the thirty minutes ran while the launch was open")
        assertFalse(isOpen(session))
    }

    @Test
    fun aLaunchReturnedWithinTheLumioDeadlineCountsAsActivity() = withLumioSession { holder, session, clock ->
        PickerStop.arm()
        clock.advance(20 * 60_000L)
        PickerStop.disarm(clock.elapsedMillis())

        clock.advance(30 * 60_000L - 1L)
        assertSame(session, holder.openSession(), "the return restarted the thirty minutes")

        clock.advance(1L)
        assertNull(holder.openSession())
    }

    /** Nothing reads the session until the launch is over, so the first read decides on the recorded return alone. */
    @Test
    fun aLaunchThatEndsAfterTheLumioDeadlineDoesNotReviveTheSession() {
        val ends = listOf<(Long) -> Unit>({ PickerStop.disarm(it) }, { PickerStop.endAll(it) })
        for (end in ends) {
            withLumioSession { holder, session, clock ->
                PickerStop.arm()
                clock.advance(40 * 60_000L)
                end(clock.elapsedMillis())

                assertTrue(holder.noteActivity(clock.elapsedMillis()), "a touch after the late return finds the deadline passed")
                assertNull(holder.openSession())
                assertFalse(isOpen(session))
            }
        }
    }

    private fun withLumioSession(check: (VaultHolder, VaultSession, FakeClock) -> Unit) {
        PickerStop.reset()
        try {
            val clock = FakeClock()
            val policy = LockPolicy(idleTimeoutMs = 30 * 60_000L, lockWhenBackgrounded = false, ownLaunchesKeepUnlocked = true)
            val holder = VaultHolder(idlePolicy = { policy }, clock = clock)
            val session = open(3)
            holder.adopt(session, holder.unlockEpoch())
            check(holder, session, clock)
        } finally {
            PickerStop.reset()
        }
    }

    /** The lock a read finds at the idle deadline is a normal lock, so snapshot readers of the session hear of it. */
    @Test
    fun anIdleExpiryReachesEveryReaderOfTheSession() {
        val clock = FakeClock()
        val holder = VaultHolder(idlePolicy = { LockPolicy.LENSLY }, clock = clock, attach = { object : SessionAttachment {} })
        holder.adopt(open(3), holder.unlockEpoch())
        clock.advance(LockPolicy.LENSLY.idleTimeoutMs + 1L)
        val written = mutableSetOf<Any>()
        val observer = Snapshot.registerApplyObserver { changed, _ -> written.addAll(changed) }
        try {
            val reads = mutableSetOf<Any>()
            Snapshot.observe(readObserver = { reads += it }) { assertNull(holder.openSession()) }
            Snapshot.sendApplyNotifications()
            assertTrue(reads.any { it in written }, "the lock that the read found is applied as a change to the session state")
        } finally {
            observer.dispose()
        }
    }

    /** A read can come from a snapshot that takes no writes. The lock it finds is still made, and heard of outside that snapshot. */
    @Test
    fun anIdleExpiryFoundInAReadOnlySnapshotStillLocks() {
        val clock = FakeClock()
        val holder = VaultHolder(clock = clock)
        val session = open(3)
        holder.adopt(session, holder.unlockEpoch())
        clock.advance(LockPolicy.LENSLY.idleTimeoutMs)

        val snapshot = Snapshot.takeSnapshot()
        try {
            assertNull(snapshot.enter { holder.openSession() })
        } finally {
            snapshot.dispose()
        }

        assertFalse(isOpen(session))
        assertNull(holder.openSession())
    }

    /** The idle time of a new session counts from its adopt, also for an attach that reads the session while it is made. */
    @Test
    fun anAttachThatReadsTheNewSessionFindsItOpen() {
        val clock = FakeClock()
        lateinit var holder: VaultHolder
        val seen = mutableListOf<VaultSession?>()
        holder = VaultHolder(clock = clock) {
            seen += holder.openSession()
            null
        }
        val old = open(3)
        holder.adopt(old, holder.unlockEpoch())
        clock.advance(LockPolicy.LENSLY.idleTimeoutMs)
        val next = open(5)

        assertTrue(holder.adopt(next, holder.unlockEpoch()))

        assertEquals(listOf<VaultSession?>(old, next), seen)
        assertSame(next, holder.openSession())
    }
}
