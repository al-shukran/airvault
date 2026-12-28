package app.lumio

import androidx.activity.ComponentActivity
import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.lensly.app.VaultGate
import app.lensly.app.testVaultGate
import app.lensly.ui.camera.FrameSource
import app.lensly.ui.camera.FrameSourceHandle
import app.lensly.core.vault.Clock
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.ui.navigation.GateRoutes
import app.lensly.ui.navigation.InactivityLock
import app.lensly.ui.navigation.LenslyRoute
import app.lensly.ui.navigation.LockPolicy
import app.lensly.ui.navigation.PickerStop
import app.lensly.ui.navigation.ReturnToCameraWhenBackgrounded
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lumio.data.config.AutoLock
import app.lumio.data.config.LockSettings
import app.lumio.ui.scan.rememberCameraAccess
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

/**
 * The automatic locks of Lumio's cover, with the policy the owner can set. The test clock drives the idle countdown, and synthetic
 * touches restart it. Each case builds the same navigation host as the cover, with the policy under test. Lumio's launches of its own
 * (the export picker, the camera permission prompt) are the [PickerStop] calls that the app makes around them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
class CoverLockTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var nav: NavHostController
    private lateinit var gate: VaultGate

    @Before
    fun clearLaunches() {
        PickerStop.reset()
    }

    /**
     * A thirty-minute idle timeout with no lock on a leave, the timing the cases below count in. Lumio's own choices are checked in LockSettingsTest,
     * and the cover's mechanics do not depend on which choice is made.
     */
    private val defaults: LockPolicy = LockPolicy(idleTimeoutMs = 30 * MINUTE, lockWhenBackgrounded = false, ownLaunchesKeepUnlocked = true)
    private val immediately: LockPolicy = LockSettings(AutoLock.IMMEDIATELY).policy

    /** Time that passed while the process was frozen: the clock moved, and no timer ran. */
    private var frozenMs = 0L

    /** The session's idle deadline runs on the same clock as the cover's countdown, as in the app. */
    private val sessionClock = object : Clock {
        override fun wallMillis(): Long = elapsedMillis()

        override fun elapsedMillis(): Long = compose.mainClock.currentTime + frozenMs
    }

    private fun showHiddenArea(policy: LockPolicy, hidden: @Composable () -> Unit = {}) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            val context = LocalContext.current
            val controller = rememberNavController()
            nav = controller
            val vaultGate = remember { testVaultGate(Vault(context), idlePolicy = { policy }, clock = sessionClock) }
            gate = vaultGate
            ReturnToCameraWhenBackgrounded(controller, vaultGate, policy)
            val touchModifier = InactivityLock(controller, vaultGate, policy) { sessionClock.elapsedMillis() }
            Box(modifier = Modifier.fillMaxSize().then(touchModifier).testTag(ROOT)) {
                NavHost(navController = controller, startDestination = LenslyRoute.CAMERA) {
                    composable(LenslyRoute.CAMERA) {}
                    composable(LenslyRoute.HIDDEN) { hidden() }
                    composable(GateRoutes.CONFIRM_PASSWORD) {}
                }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { nav.navigate(LenslyRoute.HIDDEN) { launchSingleTop = true } }
        compose.mainClock.advanceTimeByFrame()
    }

    private fun route(): String? = nav.currentBackStackEntry?.destination?.route

    private fun lifecycle(event: Lifecycle.Event) {
        compose.runOnIdle { (compose.activity.lifecycle as LifecycleRegistry).handleLifecycleEvent(event) }
        compose.mainClock.advanceTimeByFrame()
    }

    private fun touch() {
        compose.onNodeWithTag(ROOT).performTouchInput { down(center) }
        compose.onNodeWithTag(ROOT).performTouchInput { up() }
        compose.mainClock.advanceTimeByFrame()
    }

    /**
     * Runs a [PickerStop] call on the UI thread, then lets the composition see it. The idle countdown reads the launch count in
     * composition, so the change must reach the composition before the next step of time.
     */
    private fun onUi(change: () -> Unit) {
        compose.runOnIdle(change)
        compose.waitForIdle()
        compose.mainClock.advanceTimeByFrame()
    }

    /** Builds the cover's lock host inside a [StateRestorationTester], so a recreation of the activity can be emulated. */
    private fun showRestorableHiddenArea(restoration: StateRestorationTester, policy: LockPolicy) {
        compose.mainClock.autoAdvance = false
        restoration.setContent {
            val context = LocalContext.current
            val controller = rememberNavController()
            nav = controller
            val vaultGate = remember { testVaultGate(Vault(context)) }
            gate = vaultGate
            InactivityLock(controller, vaultGate, policy) { compose.mainClock.currentTime }
            NavHost(navController = controller, startDestination = LenslyRoute.CAMERA) {
                composable(LenslyRoute.CAMERA) {}
                composable(LenslyRoute.HIDDEN) {}
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { nav.navigate(LenslyRoute.HIDDEN) { launchSingleTop = true } }
        compose.mainClock.advanceTimeByFrame()
    }

    /** A rotation: the activity is recreated and its saved state restored. */
    private fun recreate(restoration: StateRestorationTester) {
        compose.mainClock.autoAdvance = true
        restoration.emulateSavedInstanceStateRestore()
        compose.mainClock.autoAdvance = false
    }

    @Test
    fun defaults_aRotationKeepsTheElapsedIdleTime() {
        val restoration = StateRestorationTester(compose)
        showRestorableHiddenArea(restoration, defaults)
        compose.mainClock.advanceTimeBy(20 * MINUTE)
        recreate(restoration)
        assertEquals(LenslyRoute.HIDDEN, route())
        compose.mainClock.advanceTimeBy(9 * MINUTE)
        assertEquals(LenslyRoute.HIDDEN, route())
        compose.mainClock.advanceTimeBy(2 * MINUTE)
        assertEquals(LenslyRoute.CAMERA, route(), "the thirty minutes ran through the rotation, not from it")
        assertEquals(1L, gate.unlockEpoch())
    }

    @Test
    fun defaults_aDeviceThatKeepsRotatingStillLocks() {
        val restoration = StateRestorationTester(compose)
        showRestorableHiddenArea(restoration, defaults)
        repeat(4) {
            compose.mainClock.advanceTimeBy(7 * MINUTE)
            recreate(restoration)
        }
        compose.mainClock.advanceTimeBy(3 * MINUTE)
        assertEquals(LenslyRoute.CAMERA, route(), "rotating every seven minutes must not hold the vault open")
        assertEquals(1L, gate.unlockEpoch())
    }

    @Test
    fun defaults_switchingAwayKeepsTheVaultOpen() {
        showHiddenArea(defaults)
        lifecycle(Lifecycle.Event.ON_STOP)
        lifecycle(Lifecycle.Event.ON_START)
        assertEquals(LenslyRoute.HIDDEN, route())
        assertEquals(0L, gate.unlockEpoch(), "switching apps must not lock with the switch off")
    }

    @Test
    fun defaults_thirtyMinutesWithoutATouchLocks() {
        showHiddenArea(defaults)
        compose.mainClock.advanceTimeBy(29 * MINUTE)
        assertEquals(LenslyRoute.HIDDEN, route())
        compose.mainClock.advanceTimeBy(2 * MINUTE)
        assertEquals(LenslyRoute.CAMERA, route())
        assertEquals(1L, gate.unlockEpoch())
    }

    @Test
    fun oneMonth_staysOpenForTwentyNineDaysAndLocksAfterThirty() {
        val day = 24 * 60 * MINUTE
        showHiddenArea(LockSettings(AutoLock.AFTER_ONE_MONTH).policy)
        lifecycle(Lifecycle.Event.ON_STOP)
        compose.mainClock.advanceTimeBy(29 * day)
        assertEquals(LenslyRoute.HIDDEN, route())
        compose.mainClock.advanceTimeBy(2 * day)
        assertEquals(LenslyRoute.CAMERA, route())
    }

    @Test
    fun defaults_timeAwayInTheBackgroundCountsTowardTheTimeout() {
        showHiddenArea(defaults)
        compose.mainClock.advanceTimeBy(10 * MINUTE)
        lifecycle(Lifecycle.Event.ON_STOP)
        compose.mainClock.advanceTimeBy(19 * MINUTE)
        assertEquals(LenslyRoute.HIDDEN, route())
        compose.mainClock.advanceTimeBy(2 * MINUTE)
        assertEquals(LenslyRoute.CAMERA, route(), "the countdown ran through the stop")
        assertEquals(1L, gate.unlockEpoch())
    }

    @Test
    fun defaults_aTouchRestartsTheCountdown() {
        showHiddenArea(defaults)
        compose.mainClock.advanceTimeBy(20 * MINUTE)
        touch()
        compose.mainClock.advanceTimeBy(29 * MINUTE)
        assertEquals(LenslyRoute.HIDDEN, route())
        compose.mainClock.advanceTimeBy(2 * MINUTE)
        assertEquals(LenslyRoute.CAMERA, route())
    }

    /** #4325: the cover reports each touch to the open session, so its own idle deadline moves with the cover's countdown. */
    @Test
    fun defaults_aTouchOnTheCoverRestartsTheSessionsOwnDeadline() {
        showHiddenArea(defaults)
        onUi { assertTrue(gate.adopt(VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { it.toByte() }), gate.unlockEpoch())) }
        compose.mainClock.advanceTimeBy(20 * MINUTE)
        touch()
        compose.mainClock.advanceTimeBy(29 * MINUTE)
        assertNotNull(gate.openSession(), "the touch restarted the thirty minutes of the session")
        assertEquals(LenslyRoute.HIDDEN, route())
        compose.mainClock.advanceTimeBy(2 * MINUTE)
        assertNull(gate.openSession())
        assertEquals(LenslyRoute.CAMERA, route())
    }

    /** #4365: a touch after the deadline locks the session, and the cover follows at once instead of starting its countdown again. */
    @Test
    fun defaults_aTouchAfterTheDeadlineGoesToTheCameraAtOnce() {
        showHiddenArea(defaults)
        onUi { assertTrue(gate.adopt(VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { it.toByte() }), gate.unlockEpoch())) }
        frozenMs = 31 * MINUTE
        assertEquals(LenslyRoute.HIDDEN, route(), "the timer did not run")
        touch()
        assertEquals(LenslyRoute.CAMERA, route(), "the camera cover follows the lock at once")
        assertNull(gate.openSession())
    }

    @Test
    fun immediately_aStopLocksAtOnce() {
        showHiddenArea(immediately)
        lifecycle(Lifecycle.Event.ON_STOP)
        assertEquals(LenslyRoute.CAMERA, route())
        assertEquals(1L, gate.unlockEpoch())
    }

    @Test
    fun immediately_aPickersOwnStopAsksForTheAppPasswordAndNeverLocks() {
        showHiddenArea(immediately)
        onUi { assertTrue(gate.adopt(VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { it.toByte() }), gate.unlockEpoch())) }
        onUi { PickerStop.arm() }
        lifecycle(Lifecycle.Event.ON_STOP)
        assertEquals(GateRoutes.CONFIRM_PASSWORD, route(), "the App Password stands before the hidden area")
        assertEquals(0L, gate.unlockEpoch(), "the picker's own stop must not lock")

        lifecycle(Lifecycle.Event.ON_START)
        assertEquals(0, PickerStop.openCount, "the launch is over once the app shows again")
        lifecycle(Lifecycle.Event.ON_STOP)
        assertEquals(LenslyRoute.CAMERA, route(), "a stop after the picker returned locks as usual")
        assertEquals(1L, gate.unlockEpoch())
    }

    @Test
    fun defaults_aPickersOwnStopAsksForNothing() {
        showHiddenArea(defaults)
        onUi { PickerStop.arm() }
        lifecycle(Lifecycle.Event.ON_STOP)
        lifecycle(Lifecycle.Event.ON_START)
        assertEquals(LenslyRoute.HIDDEN, route())
        assertEquals(0L, gate.unlockEpoch())
    }

    @Test
    fun ownPickerOpenPastTheTimeoutLocks() {
        showHiddenArea(defaults)
        compose.mainClock.advanceTimeBy(10 * MINUTE)
        onUi { PickerStop.arm() }
        compose.mainClock.advanceTimeBy(19 * MINUTE)
        assertEquals(LenslyRoute.HIDDEN, route())
        compose.mainClock.advanceTimeBy(2 * MINUTE)
        assertEquals(LenslyRoute.CAMERA, route(), "the thirty minutes ran while the picker was open")
        assertEquals(1L, gate.unlockEpoch())
    }

    /** The timer did not run while the process was frozen, so the return to the foreground finds the time over. */
    @Test
    fun ownPickerThatEndsAfterTheTimeoutLocksOnceTheAppShows() {
        showHiddenArea(defaults)
        onUi { PickerStop.arm() }
        lifecycle(Lifecycle.Event.ON_STOP)
        frozenMs = 40 * MINUTE
        ShadowSystemClock.advanceBy(Duration.ofMillis(frozenMs))
        assertEquals(LenslyRoute.HIDDEN, route(), "the timer did not run")
        lifecycle(Lifecycle.Event.ON_START)
        assertEquals(LenslyRoute.CAMERA, route(), "the end of the launch does not restart the thirty minutes")
        assertEquals(1L, gate.unlockEpoch())
    }

    @Test
    fun ownPickerReturnCountsAsActivity() {
        showHiddenArea(defaults)
        compose.mainClock.advanceTimeBy(10 * MINUTE)
        onUi { PickerStop.arm() }
        compose.mainClock.advanceTimeBy(15 * MINUTE)
        onUi { PickerStop.disarm(compose.mainClock.currentTime) }

        compose.mainClock.advanceTimeBy(29 * MINUTE)
        assertEquals(LenslyRoute.HIDDEN, route(), "the return restarts the thirty minutes")
        compose.mainClock.advanceTimeBy(2 * MINUTE)
        assertEquals(LenslyRoute.CAMERA, route())
        assertEquals(1L, gate.unlockEpoch())
    }

    /** #3656: a scanner screen is a Lumio screen, so the chosen Auto-Lock time runs on it. The test's frames need no camera and no prompt. */
    @Test
    fun defaults_aScannerOnScreenLocksAfterTheChosenTime() {
        showHiddenArea(defaults) { rememberCameraAccess(FrameSource { FrameSourceHandle {} }) }
        compose.mainClock.advanceTimeBy(29 * MINUTE)
        assertEquals(LenslyRoute.HIDDEN, route())
        compose.mainClock.advanceTimeBy(2 * MINUTE)
        assertEquals(LenslyRoute.CAMERA, route(), "a scanner left on screen locks after the chosen time")
        assertEquals(1L, gate.unlockEpoch())
    }

    /** The camera permission prompt is an outside launch. Its answer ends it, and the chosen time runs while it is open. */
    @Test
    fun defaults_theCameraPromptEndsWithItsAnswerAndTheChosenTimeRunsThroughIt() {
        showHiddenArea(defaults) { rememberCameraAccess() }
        compose.waitForIdle()
        compose.mainClock.advanceTimeByFrame()
        val asked = shadowOf(compose.activity).lastRequestedPermission
        assertEquals(listOf(Manifest.permission.CAMERA), asked?.requestedPermissions?.toList(), "the scanner asks for the camera")
        assertEquals(1, PickerStop.openCount, "the prompt is open")
        compose.mainClock.advanceTimeBy(20 * MINUTE)
        assertEquals(LenslyRoute.HIDDEN, route())

        onUi {
            @Suppress("DEPRECATION")
            compose.activity.onRequestPermissionsResult(asked!!.requestCode, arrayOf(Manifest.permission.CAMERA), intArrayOf(PackageManager.PERMISSION_DENIED))
        }
        assertEquals(0, PickerStop.openCount, "the answer ends the launch")
        // The answer is stamped on the system clock, which this test's clock does not drive, so it does not restart the time here.
        compose.mainClock.advanceTimeBy(11 * MINUTE)
        assertEquals(LenslyRoute.CAMERA, route(), "the chosen time ran while the prompt was open")
    }

    @Test
    fun defaults_aCameraPromptOpenPastTheChosenTimeLocks() {
        showHiddenArea(defaults) { rememberCameraAccess() }
        compose.waitForIdle()
        compose.mainClock.advanceTimeByFrame()
        assertEquals(1, PickerStop.openCount, "the prompt is open")
        compose.mainClock.advanceTimeBy(31 * MINUTE)
        assertEquals(LenslyRoute.CAMERA, route())
        assertEquals(1L, gate.unlockEpoch())
    }

    /** #4365: a prompt whose answer never arrives is over once the app shows again, and the chosen time runs. */
    @Test
    fun defaults_aCameraPromptWithoutAnAnswerLocksOnceTheAppShows() {
        showHiddenArea(defaults) { rememberCameraAccess() }
        compose.waitForIdle()
        compose.mainClock.advanceTimeByFrame()
        assertEquals(1, PickerStop.openCount, "the prompt is open")
        lifecycle(Lifecycle.Event.ON_STOP)
        lifecycle(Lifecycle.Event.ON_START)
        compose.mainClock.advanceTimeBy(29 * MINUTE)
        assertEquals(LenslyRoute.HIDDEN, route())
        compose.mainClock.advanceTimeBy(2 * MINUTE)
        assertEquals(LenslyRoute.CAMERA, route(), "the chosen time runs once the app shows again")
        assertEquals(1L, gate.unlockEpoch())
    }

    @Test
    fun lensly_twoMinutesWithoutInputStillLocks() {
        showHiddenArea(LockPolicy.LENSLY)
        compose.mainClock.advanceTimeBy(INACTIVITY_TWO_MINUTES + 1L)
        assertEquals(LenslyRoute.CAMERA, route())
        assertEquals(1L, gate.unlockEpoch())
    }

    @Test
    fun lensly_aLaunchDoesNotPauseItsIdleLock() {
        showHiddenArea(LockPolicy.LENSLY)
        onUi { PickerStop.arm() }
        compose.mainClock.advanceTimeBy(INACTIVITY_TWO_MINUTES + 1L)
        assertEquals(LenslyRoute.CAMERA, route(), "Lensly's idle lock has always run through its own pickers")
    }

    private companion object {
        const val ROOT = "cover-lock-root"
        const val MINUTE = 60_000L
        const val INACTIVITY_TWO_MINUTES = 2 * MINUTE
    }
}
