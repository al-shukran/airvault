package app.lensly.app

import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import androidx.compose.runtime.snapshots.Snapshot
import app.lensly.core.vault.VaultSession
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
        val holder = VaultHolder { Probe(it, events, ::isOpen) }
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
        val holder = VaultHolder { Probe(it, events, ::isOpen) }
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
        val holder = VaultHolder {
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
        val holder = VaultHolder()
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
        val holder = VaultHolder { if (fails) error("attach failed") else Probe(it, events, ::isOpen) }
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
        val holder = VaultHolder { error("attach failed") }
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
        val holder = VaultHolder { object : SessionAttachment {} }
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
}
