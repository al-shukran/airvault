package app.lensly.ui.navigation

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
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
import app.lensly.core.vault.Vault
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The two automatic locks in the navigation host. The test clock drives the inactivity countdown, and synthetic touches
 * restart it. A lifecycle stop must lock at once, with no clock time at all.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
class AutoLockTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var nav: NavHostController
    private lateinit var gate: VaultGate

    private fun showNavHost() {
        PickerStop.disarm()
        compose.mainClock.autoAdvance = false
        compose.setContent {
            val context = LocalContext.current
            val controller = rememberNavController()
            nav = controller
            val vaultGate = remember { testVaultGate(Vault(context)) }
            gate = vaultGate
            ReturnToCameraWhenBackgrounded(controller, vaultGate)
            val touchModifier = InactivityLock(controller, vaultGate)
            Box(modifier = Modifier.fillMaxSize().then(touchModifier).testTag(ROOT)) {
                NavHost(navController = controller, startDestination = LenslyRoute.CAMERA) {
                    composable(LenslyRoute.CAMERA) {}
                    composable(LenslyRoute.HIDDEN) {}
                }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { nav.navigate(LenslyRoute.HIDDEN) { launchSingleTop = true } }
        compose.mainClock.advanceTimeByFrame()
    }

    @Test
    fun twoMinutesWithoutInputLocksTheVault() {
        showNavHost()

        compose.mainClock.advanceTimeBy(INACTIVITY_LOCK_MS + 1L)
        compose.mainClock.advanceTimeByFrame()

        assertEquals(LenslyRoute.CAMERA, nav.currentBackStackEntry?.destination?.route)
        assertEquals(1L, gate.unlockEpoch(), "leaving the hidden area must lock the vault")
    }

    @Test
    fun inputBeforeTwoMinutesRestartsTheTimer() {
        showNavHost()

        compose.mainClock.advanceTimeBy(INACTIVITY_LOCK_MS - 10_000L)
        compose.onNodeWithTag(ROOT).performTouchInput { down(center) }
        compose.onNodeWithTag(ROOT).performTouchInput { up() }
        compose.mainClock.advanceTimeByFrame()

        // 220 s since entering, but only 110 s since the touch.
        compose.mainClock.advanceTimeBy(INACTIVITY_LOCK_MS - 10_000L)
        assertEquals(LenslyRoute.HIDDEN, nav.currentBackStackEntry?.destination?.route)
        assertEquals(0L, gate.unlockEpoch())

        // 20 s later (130 s since the touch) the touch's own two minutes are up.
        compose.mainClock.advanceTimeBy(20_000L)
        compose.mainClock.advanceTimeByFrame()
        assertEquals(LenslyRoute.CAMERA, nav.currentBackStackEntry?.destination?.route)
        assertEquals(1L, gate.unlockEpoch())
    }

    @Test
    fun backgroundingLocksTheVaultImmediately() {
        showNavHost()

        compose.runOnIdle {
            (compose.activity.lifecycle as LifecycleRegistry).handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        }
        compose.mainClock.advanceTimeByFrame()

        assertEquals(LenslyRoute.CAMERA, nav.currentBackStackEntry?.destination?.route)
        assertEquals(1L, gate.unlockEpoch(), "a stop must not wait for the inactivity timer")
    }

    @Test
    fun recreatingTheActivityKeepsTheElapsedIdleTime() {
        PickerStop.disarm()
        compose.mainClock.autoAdvance = false
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            val context = LocalContext.current
            val controller = rememberNavController()
            nav = controller
            val vaultGate = remember { testVaultGate(Vault(context)) }
            gate = vaultGate
            // The activity clock is the test clock, so advancing the compose clock moves the time the countdown reads.
            InactivityLock(controller, vaultGate, clock = { compose.mainClock.currentTime })
            NavHost(navController = controller, startDestination = LenslyRoute.CAMERA) {
                composable(LenslyRoute.CAMERA) {}
                composable(LenslyRoute.HIDDEN) {}
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { nav.navigate(LenslyRoute.HIDDEN) { launchSingleTop = true } }
        compose.mainClock.advanceTimeByFrame()

        compose.mainClock.advanceTimeBy(100_000L)
        // A rotation recreates the activity. The countdown carries on from the entry to the hidden area.
        compose.mainClock.autoAdvance = true
        restoration.emulateSavedInstanceStateRestore()
        compose.mainClock.autoAdvance = false
        assertEquals(LenslyRoute.HIDDEN, nav.currentBackStackEntry?.destination?.route)

        compose.mainClock.advanceTimeBy(30_000L)
        compose.mainClock.advanceTimeByFrame()
        assertEquals(LenslyRoute.CAMERA, nav.currentBackStackEntry?.destination?.route)
    }

    private fun showRestorableHost(restoration: StateRestorationTester) {
        PickerStop.disarm()
        compose.mainClock.autoAdvance = false
        restoration.setContent {
            val context = LocalContext.current
            val controller = rememberNavController()
            nav = controller
            val vaultGate = remember { testVaultGate(Vault(context)) }
            gate = vaultGate
            InactivityLock(controller, vaultGate, clock = { compose.mainClock.currentTime })
            NavHost(navController = controller, startDestination = LenslyRoute.CAMERA) {
                composable(LenslyRoute.CAMERA) {}
                composable(LenslyRoute.HIDDEN) {}
            }
        }
        compose.waitForIdle()
    }

    private fun enterHidden() {
        compose.runOnIdle { nav.navigate(LenslyRoute.HIDDEN) { launchSingleTop = true } }
        compose.mainClock.advanceTimeByFrame()
    }

    private fun recreate(restoration: StateRestorationTester) {
        compose.mainClock.autoAdvance = true
        restoration.emulateSavedInstanceStateRestore()
        compose.mainClock.autoAdvance = false
    }

    @Test
    fun theCountdownStillFiresAfterAnotherEntryFollowingARecreation() {
        val restoration = StateRestorationTester(compose)
        showRestorableHost(restoration)
        enterHidden()
        compose.mainClock.advanceTimeBy(60_000L)
        recreate(restoration)
        compose.mainClock.advanceTimeBy(INACTIVITY_LOCK_MS)
        compose.mainClock.advanceTimeByFrame()
        assertEquals(LenslyRoute.CAMERA, nav.currentBackStackEntry?.destination?.route)

        // A second visit gets its own full countdown, neither skipped nor stale.
        enterHidden()
        compose.mainClock.advanceTimeBy(INACTIVITY_LOCK_MS - 10_000L)
        assertEquals(LenslyRoute.HIDDEN, nav.currentBackStackEntry?.destination?.route)
        compose.mainClock.advanceTimeBy(20_000L)
        compose.mainClock.advanceTimeByFrame()
        assertEquals(LenslyRoute.CAMERA, nav.currentBackStackEntry?.destination?.route)
    }

    @Test
    fun aRecreationOutsideTheHiddenAreaStartsTheNextVisitAtItsEntry() {
        val restoration = StateRestorationTester(compose)
        showRestorableHost(restoration)
        compose.mainClock.advanceTimeBy(300_000L)
        recreate(restoration)
        enterHidden()
        compose.mainClock.advanceTimeBy(INACTIVITY_LOCK_MS - 10_000L)
        assertEquals(LenslyRoute.HIDDEN, nav.currentBackStackEntry?.destination?.route)
        compose.mainClock.advanceTimeBy(20_000L)
        compose.mainClock.advanceTimeByFrame()
        assertEquals(LenslyRoute.CAMERA, nav.currentBackStackEntry?.destination?.route)
    }

    private companion object {
        const val ROOT = "auto-lock-root"
    }
}
