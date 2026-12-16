package app.lensly.ui.navigation

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelProvider
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.lensly.app.SaveState
import app.lensly.app.VaultGate
import app.lensly.app.SessionReads
import app.lensly.app.WalletDraftViewModel
import app.lensly.app.testVaultGate
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.Vault
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.ui.components.LocalVaultLock
import app.lensly.ui.theme.CoverTheme
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** Every lock of Lensly's hidden area ends on the camera cover, never on the gate (#3813). Each case runs the app's own navigation graph. */
@RunWith(RobolectricTestRunner::class)
class LockToCoverTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var nav: NavHostController
    private lateinit var gate: VaultGate

    @Before
    fun unlockOnHome() {
        PickerStop.reset()
        val keys = MemoryKeystore()
        val layout = VaultLayout(tmp.root)
        gate = testVaultGate(Vault(layout, keys, FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))) { SessionReads(it) }
        compose.setContent {
            CoverTheme {
                val controller = rememberNavController()
                nav = controller
                val holder = gate
                // The wiring of CoverNavHost around the app's own hidden graph. The camera is empty: its preview needs a device's Keystore.
                ReturnToCameraWhenBackgrounded(controller, holder)
                UndoStaleHiddenMoves(controller, holder)
                val touches = InactivityLock(controller, holder)
                Box(Modifier.fillMaxSize().then(touches)) {
                    CompositionLocalProvider(LocalVaultLock provides { leaveHidden(controller, holder) }) {
                        NavHost(navController = controller, startDestination = LenslyRoute.CAMERA) {
                            composable(LenslyRoute.CAMERA) {}
                            hiddenGraph(controller, holder)
                        }
                    }
                }
            }
        }
        val session = VaultSession(layout, keys, ByteArray(32) { (it + 5).toByte() })
        compose.runOnIdle {
            assertTrue(gate.adopt(session, gate.unlockEpoch()))
            nav.navigate(LenslyRoute.HIDDEN)
        }
        compose.waitUntil(WAIT_MS) { route() == HiddenRoute.HOME }
        compose.waitForIdle()
    }

    @Test
    fun aStopOfTheAppEndsOnTheCamera() {
        lifecycle(Lifecycle.Event.ON_STOP)
        lifecycle(Lifecycle.Event.ON_START)
        lifecycle(Lifecycle.Event.ON_RESUME)
        assertLockedOnTheCamera()
    }

    @Test
    fun theLockIconEndsOnTheCamera() {
        compose.onNodeWithContentDescription("Lock the vault").performClick()
        assertLockedOnTheCamera()
    }

    @Test
    fun theIdleLockEndsOnTheCamera() {
        compose.mainClock.advanceTimeBy(LockPolicy.LENSLY.idleTimeoutMs + 1_000)
        assertLockedOnTheCamera()
    }

    /** A wallet save that ends after the lock must not open its wallet, which would end on the gate (#3813). */
    @Test
    fun aSaveThatEndsAfterALockStaysOnTheCamera() {
        val written = CompletableDeferred<String>()
        compose.runOnIdle { nav.navigate(HiddenRoute.WALLET_START) }
        compose.waitForIdle()
        val model = ViewModelProvider(nav.getBackStackEntry(LenslyRoute.HIDDEN))[WalletDraftViewModel::class.java]
        compose.runOnIdle {
            model.draft.setTypedWords(List(23) { "abandon" } + "art")
            nav.navigate(HiddenRoute.NAME)
        }
        compose.waitForIdle()
        compose.runOnIdle { model.save("WALLET") { _, _, _, _ -> written.await() } }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Lock the vault").performClick()
        compose.mainClock.advanceTimeByFrame()
        written.complete("wallet-1")
        // The write resumes on its own thread. No frame passes while the test waits, so the left screen is still animating out.
        val deadline = System.currentTimeMillis() + WAIT_MS
        while (model.saveState.value == SaveState.Saving && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
            shadowOf(Looper.getMainLooper()).idle()
        }
        assertEquals(SaveState.Saved("wallet-1"), model.saveState.value)
        repeat(3) { compose.mainClock.advanceTimeByFrame() }
        compose.mainClock.autoAdvance = true
        assertLockedOnTheCamera()
    }

    /** The gate page's background checks can end after a lock. They must not bring a gate page back (#3813). */
    @Test
    fun gateChecksThatEndAfterALockStayOnTheCamera() {
        compose.runOnIdle { leaveHidden(nav, gate) }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { nav.navigate(LenslyRoute.HIDDEN) }
        compose.mainClock.advanceTimeByFrame()
        assertEquals(GateRoutes.GATE, route())
        compose.runOnIdle { leaveHidden(nav, gate) }
        compose.mainClock.autoAdvance = true
        assertLockedOnTheCamera()
    }

    private fun route(): String? = nav.currentBackStackEntry?.destination?.route

    private fun lifecycle(event: Lifecycle.Event) {
        compose.runOnIdle { (compose.activity.lifecycle as LifecycleRegistry).handleLifecycleEvent(event) }
    }

    /** The left screen stays composed for its exit transition, so the route is read once that has run. */
    private fun assertLockedOnTheCamera() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        assertNull(gate.openSession())
        assertEquals(LenslyRoute.CAMERA, route())
    }

    private companion object {
        const val WAIT_MS = 5_000L
    }
}
