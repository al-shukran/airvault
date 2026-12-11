package app.lensly.ui.navigation

import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.lensly.app.SessionReads
import app.lensly.app.VaultGate
import app.lensly.app.testVaultGate
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.ui.camera.EntryGesture
import kotlin.math.abs
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The settings, password and entry gesture routes draw the approved Lensly look (#3517): each one, opened in the real hidden graph, draws its page
 * in the Lensly Clear ink colour of the dark theme. A route that leaves out LenslyClearTheme draws the Lumen night page instead, and its screen keeps the earlier look.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h640dp-port-night-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsRoutesThemeTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private val keys = MemoryKeystore()
    private val key = ByteArray(32) { (it + 5).toByte() }
    private lateinit var gate: VaultGate

    @Before
    fun openVault() {
        val session = VaultSession(VaultLayout(tmp.root), keys, key.copyOf())
        gate = testVaultGate(Vault(VaultLayout(tmp.root), keys, FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))) { SessionReads(it) }
        assertTrue(gate.adopt(session, gate.unlockEpoch()))
    }

    @After
    fun lockVault() {
        gate.lock()
    }

    @Test fun settings() = assertClearPage(HiddenRoute.SETTINGS)

    @Test fun changePassword() = assertClearPage(HiddenRoute.CHANGE_PASSWORD)

    @Test fun duressPassword() = assertClearPage(HiddenRoute.DURESS)

    @Test fun removeDuress() = assertClearPage(HiddenRoute.DURESS_REMOVE)

    @Test fun failureCap() = assertClearPage(HiddenRoute.FAILURE_CAP)

    @Test fun hideDelay() = assertClearPage(HiddenRoute.HIDE_DELAY)

    @Test fun entryGesture() = assertClearPage(HiddenRoute.ENTRY_GESTURE)

    @Test fun entryGestureChange() = assertClearPage(HiddenRoute.entryGestureChange(EntryGesture.entries.last { it != EntryGesture.DEFAULT }))

    /** Opens [route] over the camera and reads the page colour at the left edge, half way down, where every one of these pages shows its page. */
    private fun assertClearPage(route: String) {
        lateinit var nav: NavHostController
        compose.setContent {
            nav = rememberNavController()
            val controller = remember { nav }
            NavHost(navController = controller, startDestination = LenslyRoute.CAMERA) {
                composable(LenslyRoute.CAMERA) {}
                hiddenGraph(controller, gate)
            }
        }
        compose.runOnUiThread { nav.navigate(route) }
        compose.waitUntil(timeoutMillis = 5_000) { nav.currentBackStackEntry?.destination?.route?.let { route.startsWith(it.substringBefore('{')) } == true }
        compose.waitForIdle()
        val pixels = compose.onRoot().captureToImage().toPixelMap()
        val page = pixels[1, pixels.height / 2]
        assertTrue(close(page, CLEAR_INK), "$route draws its page in #${Integer.toHexString(page.toArgb())}, not the Lensly Clear ink colour")
    }

    private fun close(a: Color, b: Color): Boolean =
        abs(a.red - b.red) < TOLERANCE && abs(a.green - b.green) < TOLERANCE && abs(a.blue - b.blue) < TOLERANCE

    private companion object {
        /** The page colour of the dark Lensly Clear theme (ClearAirInkPalette.background); Lumen night draws #0A0C10. */
        val CLEAR_INK = Color(0xFF151317)
        const val TOLERANCE = 2f / 255f
    }
}
