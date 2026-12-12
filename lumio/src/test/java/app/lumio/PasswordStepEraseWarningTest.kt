package app.lumio

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import app.lensly.app.testVaultGate
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FailureCapResult
import app.lensly.core.vault.FailureDelay
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.camera.EntryGesture
import app.lensly.ui.navigation.LenslyRoute
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.ui.kit.lumioComposable
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The other Settings steps that check the App Password, Device Protection and the Hidden Entry Gesture change, count a wrong try toward the erase
 * too, so they warn of the tries left in the gate's words, as Change Password does (#3657).
 */
@RunWith(RobolectricTestRunner::class)
class PasswordStepEraseWarningTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    // Lazy, because the rule creates the temporary folder only after the test instance is built.
    private val vault by lazy { Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), clock, KdfParams(memoryKiB = 8 * 1024, iterations = 1)) }
    private val gate by lazy { testVaultGate(vault) }
    private lateinit var nav: NavHostController

    @Test
    fun deviceProtectionWarnsOfTheLastTry() {
        oneTryLeft()
        show(LumioRoute.DEVICE_PROTECTION_ENABLE)
        assertWarned()
    }

    @Test
    fun theEntryGestureChangeWarnsOfTheLastTry() {
        oneTryLeft()
        show(LumioRoute.entryGestureChange(EntryGesture.PINCH_TRIPLE_TAP))
        assertWarned()
    }

    private fun assertWarned() {
        awaitUntil { showing(LAST_TRY) }
        assertTrue(showing(LAST_TRY), "the step warns that the next wrong try erases Lumio")
    }

    /** Opens the vault, sets the fewest wrong tries before the erase, and makes all of them but the last. */
    private fun oneTryLeft() = runBlocking {
        assertEquals(CreateResult.Created, vault.create(APP.toCharArray()))
        gate.adopt((vault.unlock(APP.toCharArray()) as UnlockResult.Unlocked).session, gate.unlockEpoch())
        assertEquals(FailureCapResult.Saved, gate.saveFailureLimits(APP.toCharArray(), null, FailureDelay.MIN_WIPE_AFTER))
        repeat(FailureDelay.MIN_WIPE_AFTER - 1) {
            clock.advance(FailureDelay.MAX_CAP_MS + 1)
            assertEquals(UnlockResult.Rejected, vault.verify(WRONG.toCharArray()))
        }
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
    }

    /** Opens [route] above a home screen in Lumio's real Settings routes. */
    private fun show(route: String) {
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    nav = rememberNavController()
                    NavHost(navController = nav, startDestination = LenslyRoute.HIDDEN) {
                        navigation(startDestination = HOME, route = LenslyRoute.HIDDEN) {
                            lumioComposable(HOME) { Text("Home") }
                            deviceProtectionRoutes(nav, gate, NetworkSelection())
                            entryGestureRoutes(nav, gate, NetworkSelection())
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { nav.navigate(route) }
        compose.waitForIdle()
    }

    private fun showing(text: String): Boolean = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    /** Idles the UI until [done] holds; gives up quietly after 10 s, so the assertion after it names the failure. */
    private fun awaitUntil(done: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            Snapshot.sendApplyNotifications()
            compose.waitForIdle()
            if (done()) return
            Thread.sleep(5)
        }
    }

    private companion object {
        const val HOME = "home"
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val WRONG = "wrong"
        const val LAST_TRY = "1 try left before Lumio is erased"
    }
}
