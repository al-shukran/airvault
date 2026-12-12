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
 * Every Lensly route draws the approved Lensly look (#3517, #3606): each route of the hidden graph, opened for real, draws its page in the Lensly
 * Clear ink colour of the dark theme. A route that leaves out LenslyClearTheme draws the Lumen night page (#0A0C10) and its screen keeps the earlier look.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h640dp-port-night-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HiddenRoutesThemeTest {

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

    /**
     * Every route of [HiddenRoute], found by reflection so that a route added later is checked too. A route that needs an argument gets a sample one.
     * Each is opened in turn and the failures are listed together, so one run names every route that misses the theme.
     */
    @Test fun everyHiddenRouteDrawsTheClearPage() {
        val routes = HiddenRoute::class.java.declaredFields
            .filter { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == String::class.java && it.name !in NOT_PAGES }
            .map { it.isAccessible = true; it.get(null) as String }
            .sorted()
        assertTrue(routes.size > 40, "only ${routes.size} routes found")
        lateinit var nav: NavHostController
        compose.setContent {
            nav = rememberNavController()
            val controller = remember { nav }
            NavHost(navController = controller, startDestination = LenslyRoute.CAMERA) {
                composable(LenslyRoute.CAMERA) {}
                hiddenGraph(controller, gate)
            }
        }
        val failures = routes.mapNotNull { pattern ->
            val route = sample(pattern)
            compose.runOnUiThread { nav.navigate(route) }
            compose.waitUntil(timeoutMillis = 5_000) { nav.currentBackStackEntry?.destination?.route == pattern }
            compose.waitForIdle()
            val pixels = compose.onRoot().captureToImage().toPixelMap()
            val page = pixels[1, pixels.height / 2]
            if (close(page, CLEAR_INK)) null else "$pattern draws its page in #${Integer.toHexString(page.toArgb())}"
        }
        assertTrue(failures.isEmpty(), "These routes do not draw the Lensly Clear ink colour (#151317):\n" + failures.joinToString("\n"))
    }

    /** [pattern] with a sample value for each argument. */
    private fun sample(pattern: String): String = pattern
        .replace("{walletId}", "00000000-0000-4000-8000-000000000001")
        .replace("{app}", "ethereum")
        .replace("{index}", "0")
        .replace("{indices}", "0")
        .replace("{entryId}", "e1")
        .replace("{address}", "")
        .replace("{gestureId}", EntryGesture.entries.last { it != EntryGesture.DEFAULT }.storedId.toString())

    private fun close(a: Color, b: Color): Boolean =
        abs(a.red - b.red) < TOLERANCE && abs(a.green - b.green) < TOLERANCE && abs(a.blue - b.blue) < TOLERANCE

    private companion object {
        /** The page colour of the dark Lensly Clear theme (ClearAirInkPalette.background); Lumen night draws #0A0C10. */
        val CLEAR_INK = Color(0xFF151317)
        const val TOLERANCE = 2f / 255f

        /** Constants of HiddenRoute that are not pages: the argument names, the notice key and the gate routes the hidden area draws itself. */
        val NOT_PAGES = setOf("GATE", "CREATE_PASSWORD", "UNLOCK", "UNAVAILABLE", "NOTICE", "WALLET_ID_ARG", "ACCOUNT_INDEX_ARG", "ACCOUNT_INDICES_ARG", "APP_ARG", "ADDRESS_ARG", "ENTRY_ID_ARG", "GESTURE_ID_ARG", "INSTANCE")
    }
}
