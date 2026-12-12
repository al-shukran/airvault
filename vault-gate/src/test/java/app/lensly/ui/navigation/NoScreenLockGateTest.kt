package app.lensly.ui.navigation

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.lensly.app.testVaultGate
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The gate's no-screen-lock page (#3640). A device without a screen lock cannot create a vault, so the gate says why on the
 * unavailable page, with the approved sentence, before the owner types a password for nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h640dp-port-mdpi")
class NoScreenLockGateTest {

    // The v2 rule resumes the gate's coroutines on the main thread, as the app does.
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var nav: NavHostController

    @Test
    fun aDeviceWithoutAScreenLockShowsTheApprovedSentence() {
        val vault = Vault(
            VaultLayout(File(tmp.root, "vault"), File(tmp.root, "photos")),
            MemoryKeystore(),
            FakeClock(),
            KdfParams(memoryKiB = 8 * 1024, iterations = 1),
        )
        val gate = testVaultGate(vault)

        compose.setContent {
            nav = rememberNavController()
            NavHost(navController = nav, startDestination = LenslyRoute.CAMERA) {
                composable(LenslyRoute.CAMERA) {}
                hiddenArea(nav, gate, home = HOME, appName = "Test") { composable(HOME) {} }
            }
        }
        compose.runOnUiThread { nav.navigate(LenslyRoute.HIDDEN) { launchSingleTop = true } }

        compose.waitUntil(timeoutMillis = 5_000) { nav.currentBackStackEntry?.destination?.route == GateRoutes.NO_SCREEN_LOCK }
        compose.waitForIdle()
        compose.onNodeWithText(
            "Set a screen lock first. The vault is tied to it, so the vault cannot be created without one.",
        ).assertExists()
    }

    private companion object {
        const val HOME = "home"
    }
}
