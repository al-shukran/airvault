package app.lumio

import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.ui.navigation.PickerStop
import app.lumio.data.config.AutoLock
import app.lumio.data.config.LockSettings
import app.lumio.data.config.LockSettingsStore
import app.lumio.gate.LumioGate
import java.io.File
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

/**
 * #4325: Lumio's session idle deadline is the saved Auto-Lock choice, the same policy the cover's timer uses. A change to the choice
 * applies to the session already open, and a frozen process with no timer still locks at the next read of the session.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class)
class IdleLockPolicyTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val app: LumioApp get() = RuntimeEnvironment.getApplication() as LumioApp
    private val keys = MemoryKeystore()
    private val layout by lazy { VaultLayout(File(tmp.root, "lumio-vault")) }
    private val vault by lazy { Vault(layout, keys, FakeClock(), KDF) }

    @Before
    fun clearLaunches() {
        PickerStop.reset()
    }

    @After
    fun clearLaunchesAfter() {
        PickerStop.reset()
    }

    @Test
    fun lumioAppReadsTheSavedAutoLockChoiceForItsGatesDeadline() {
        app.lockSettings.save(LockSettings(AutoLock.AFTER_ONE_MINUTE))
        assertEquals(60_000L, app.idlePolicy().idleTimeoutMs)
        assertEquals(true, app.idlePolicy().ownLaunchesKeepUnlocked)

        app.lockSettings.save(LockSettings(AutoLock.AFTER_ONE_HOUR))
        assertEquals(60 * 60_000L, app.idlePolicy().idleTimeoutMs)
        app.lockSettings.erase()
    }

    /** The app's own gate on the system clock: five minutes keep the session past Lensly's two, and a change to one minute locks it. */
    @Test
    fun theAppsGateFollowsTheSavedChoiceAndItsChanges() {
        app.lockSettings.save(LockSettings(AutoLock.AFTER_FIVE_MINUTES))
        try {
            assertTrue(app.vaultGate.adopt(VaultSession(layout, keys, ByteArray(32) { (it + 7).toByte() }), app.vaultGate.unlockEpoch()))

            ShadowSystemClock.advanceBy(Duration.ofMinutes(3))
            assertNotNull(app.vaultGate.openSession(), "three minutes are within the chosen five")

            app.lockSettings.save(LockSettings(AutoLock.AFTER_ONE_MINUTE))
            assertNull(app.vaultGate.openSession(), "the shorter choice applies to the open session")
        } finally {
            app.vaultGate.lock()
            app.lockSettings.erase()
        }
    }

    @Test
    fun theGatesDeadlineIsTheSavedAutoLockChoice() {
        val clock = FakeClock()
        val store = LockSettingsStore.open(app)
        store.save(LockSettings(AutoLock.AFTER_ONE_MINUTE))
        val gate = LumioGate(vault, idlePolicy = { store.load().policy }, clock = clock).gate
        val session = VaultSession(layout, keys, ByteArray(32) { (it + 11).toByte() })
        assertTrue(gate.adopt(session, gate.unlockEpoch()))

        clock.advance(60_000L + 1L)

        assertNull(gate.openSession(), "one idle minute locks the session without the timer running")
        assertNull(gate.sessionAttachment())
        store.erase()
    }

    private companion object {
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
