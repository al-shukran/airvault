package app.lensly.app

import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.RealClock
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.ui.navigation.LockPolicy
import app.lensly.ui.navigation.PickerStop
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowSystemClock

/**
 * #4325: every read of the open session through the gate checks its idle deadline. A test clock stands in for elapsed real time, and the
 * cover's timer never runs in these cases.
 */
@RunWith(RobolectricTestRunner::class)
class VaultGateIdleLockTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val keys = MemoryKeystore()
    private val vault by lazy { Vault(VaultLayout(tmp.root), keys, FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1)) }

    @Before
    fun clearLaunches() {
        PickerStop.reset()
    }

    @After
    fun clearLaunchesAfter() {
        PickerStop.reset()
    }

    private fun open(seed: Int): VaultSession = VaultSession(VaultLayout(tmp.root), keys, ByteArray(32) { (it + seed).toByte() })

    /**
     * The acceptance case on the production clock: open a session, move the system's elapsed real time past the idle timeout without the
     * timer running, then read the open session and get none. Before the fix the same check, built only from master's APIs
     * (`testVaultGate(vault)`), compiled and failed because `openSession()` returned the session.
     */
    @Test
    fun aReadAfterTheIdleDeadlineOnTheSystemClockFindsNoSession() {
        val gate = testVaultGate(vault, clock = RealClock)
        val session = open(13)
        assertTrue(gate.adopt(session, gate.unlockEpoch()))

        ShadowSystemClock.advanceBy(Duration.ofMillis(LockPolicy.LENSLY.idleTimeoutMs + 1L))

        assertNull(gate.openSession(), "the idle deadline passed without the timer running")
        assertNull(gate.sessionAttachment())
        assertFailsWith<IllegalStateException>("the session is closed when the idle deadline passes") { session.deriveKey("probe") }
    }

    /** The acceptance case at the gate: open a session, move the clock past the idle timeout, read the open session, get none. */
    @Test
    fun aReadAfterTheIdleDeadlineWithoutTheTimerFindsNoSession() {
        val clock = FakeClock()
        val wiped = mutableListOf<String>()
        val gate = testVaultGate(vault, clock = clock) {
            object : SessionAttachment {
                override fun wipe() {
                    wiped += "wiped"
                }
            }
        }
        val session = open(5)
        assertTrue(gate.adopt(session, gate.unlockEpoch()))

        clock.advance(LockPolicy.LENSLY.idleTimeoutMs + 1L)

        assertNull(gate.openSession(), "the idle deadline passed without the timer running")
        assertNull(gate.sessionAttachment(), "the attachment is gone too")
        assertFailsWith<IllegalStateException>("the session is closed when the idle deadline passes") { session.deriveKey("probe") }
        assertEquals(listOf("wiped"), wiped)
    }

    /** A touch reported through the gate is activity on the same clock. */
    @Test
    fun aTouchDuringTheIdleTimeRestartsTheGateDeadline() {
        val clock = FakeClock()
        val gate = testVaultGate(vault, clock = clock)
        val session = open(7)
        assertTrue(gate.adopt(session, gate.unlockEpoch()))

        clock.advance(LockPolicy.LENSLY.idleTimeoutMs - 1_000L)
        gate.noteActivity(clock.elapsedMillis())
        clock.advance(LockPolicy.LENSLY.idleTimeoutMs - 1L)
        assertSame(session, gate.openSession(), "the touch restarted the countdown")

        clock.advance(1L)
        assertNull(gate.openSession())
    }

    /** Lumio passes its saved Auto-Lock policy; a change to the choice applies to the session already open. */
    @Test
    fun theGateFollowsThePolicyItIsGivenAndItsChanges() {
        val clock = FakeClock()
        var policy = LockPolicy(idleTimeoutMs = 30 * 60_000L, lockWhenBackgrounded = false, ownLaunchesKeepUnlocked = true)
        val gate = testVaultGate(vault, idlePolicy = { policy }, clock = clock)
        val session = open(9)
        assertTrue(gate.adopt(session, gate.unlockEpoch()))

        clock.advance(2 * 60_000L)
        assertSame(session, gate.openSession(), "before the thirty minute deadline")

        policy = policy.copy(idleTimeoutMs = 60_000L)
        assertNull(gate.openSession(), "the shorter saved choice applies at once")
    }
}
