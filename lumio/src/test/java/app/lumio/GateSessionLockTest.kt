package app.lumio

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import app.lensly.app.testVaultGate
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.ui.navigation.GateRoutes
import app.lensly.ui.navigation.LenslyRoute
import java.io.File
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private const val SCREEN = "test-open-screen"

/**
 * #3665: a lock made outside the screen, as a second task of a running process makes in MainActivity, opens the gate at once. The open session is
 * observed state, so the screen behind [rememberGateSession] reacts to the lock without a touch or another recomposition.
 */
@RunWith(RobolectricTestRunner::class)
class GateSessionLockTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun aLockOpensTheGateWithoutAnotherRecomposition() {
        val vault = Vault(VaultLayout(File(tmp.root, "vault")), MemoryKeystore(), FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))
        val gate = testVaultGate(vault)
        val session = VaultSession(VaultLayout(File(tmp.root, "session").apply { mkdirs() }), MemoryKeystore(), ByteArray(32) { (it * 3 + 1).toByte() })
        gate.adopt(session, gate.unlockEpoch())
        lateinit var nav: NavHostController
        compose.setContent {
            val controller = rememberNavController()
            nav = controller
            NavHost(navController = controller, startDestination = LenslyRoute.HIDDEN) {
                navigation(startDestination = SCREEN, route = LenslyRoute.HIDDEN) {
                    composable(SCREEN) { if (rememberGateSession(controller, gate)) Text("Open") }
                    composable(GateRoutes.GATE) { Text("Gate") }
                }
            }
        }
        compose.waitForIdle()
        assertEquals(SCREEN, nav.currentBackStackEntry?.destination?.route)

        compose.runOnIdle { gate.lock() }
        Snapshot.sendApplyNotifications()
        compose.waitForIdle()

        assertEquals(GateRoutes.GATE, nav.currentBackStackEntry?.destination?.route, "the lock opens the gate without a touch")
    }
}
