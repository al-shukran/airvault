package app.lensly.ui.navigation

import androidx.activity.ComponentActivity
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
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
import app.lensly.ui.gate.REFUSED_ANNOUNCEMENT
import app.lensly.ui.gate.eraseWarning
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A device authentication the owner declines at the unlock page leaves the try counted, for every password. The page then reads the
 * tries left again, so its erase warning says what the next try faces, and it announces no refused password.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w720dp-h1600dp-port-mdpi")
class UnlockDeclinedPromptTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val clock = FakeClock()
    private val keys = MemoryKeystore()
    private var asked = 0
    private lateinit var nav: NavHostController

    @Test
    fun aDeclinedPromptShowsTheTriesLeftAfterTheCountedTry() {
        val vault = Vault(VaultLayout(File(tmp.root, "vault")), keys, clock, KDF, authorize = {
            asked++
            false
        })
        runBlocking {
            assertEquals(CreateResult.Created, vault.create(APP.toCharArray()))
            assertEquals(FailureCapResult.Saved, vault.setFailureLimits(APP.toCharArray(), null, FailureDelay.MIN_WIPE_AFTER))
            assertEquals(UnlockResult.Rejected, vault.unlock(WRONG.toCharArray()))
        }
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        val gate = testVaultGate(vault)
        compose.setContent {
            val controller = rememberNavController()
            nav = controller
            NavHost(navController = controller, startDestination = CAMERA) {
                composable(CAMERA) {}
                hiddenArea(controller, gate, home = HOME, appName = "Test") { composable(HOME) {} }
            }
        }
        compose.runOnIdle { nav.navigate(LenslyRoute.HIDDEN) }
        val before = eraseWarning(FailureDelay.MIN_WIPE_AFTER - 1)
        val after = eraseWarning(FailureDelay.MIN_WIPE_AFTER - 2)
        awaitUntil { showing(before) }
        assertTrue(showing(before), "one wrong try was made before the page opened")
        keys.hardwareAuthRequired = true

        APP.forEach { compose.onNodeWithContentDescription(it.toString()).performClick() }
        compose.onNodeWithContentDescription("Done").performClick()
        awaitUntil { showing(after) }

        assertEquals(1, asked)
        assertTrue(showing(after), "the declined prompt left the try counted, and the warning says so")
        assertFalse(showing(before))
        assertTrue(
            compose.onAllNodesWithContentDescription(REFUSED_ANNOUNCEMENT).fetchSemanticsNodes().isEmpty(),
            "a declined prompt is no refused password",
        )
        assertEquals(GateRoutes.UNLOCK, nav.currentBackStackEntry?.destination?.route)
        assertTrue(vault.exists())
    }

    private fun showing(text: String): Boolean =
        compose.onAllNodesWithText(text, substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty()

    /** Idles the UI until [done] holds; gives up quietly after 30 s, so the assertion after it names the failure. */
    private fun awaitUntil(done: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < deadline) {
            Snapshot.sendApplyNotifications()
            compose.waitForIdle()
            if (done()) return
            Thread.sleep(5)
        }
    }

    private companion object {
        const val CAMERA = LenslyRoute.CAMERA
        const val HOME = "test-home"
        const val APP = "q7zk2mxv9pw4tb"
        const val WRONG = "wrong"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
