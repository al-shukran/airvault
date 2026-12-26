package app.lumio.ui.gate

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
import app.lensly.core.vault.DuressResult
import app.lensly.core.vault.FailureCapResult
import app.lensly.core.vault.FailureDelay
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.gate.DEVICE_CHECK_NOTICE
import app.lensly.ui.navigation.LenslyRoute
import app.lensly.ui.navigation.hiddenArea
import java.io.File
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

/**
 * At Lumio's unlock page a declined screen lock prompt says that the try counts, for a wrong, an App and a Duress Password alike, and
 * the warning of the last try says what a cancel does (#4338).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w720dp-h1600dp-port-mdpi")
class LumioUnlockDeclinedPromptTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val clock = FakeClock()
    private val keys = MemoryKeystore()
    private lateinit var nav: NavHostController

    @Test
    fun aDeclinedPromptForAWrongPasswordSaysThatTheTryCounts() = assertTheDeclinedTrySaysSo(WRONG)

    @Test
    fun aDeclinedPromptForTheAppPasswordSaysThatTheTryCounts() = assertTheDeclinedTrySaysSo(APP)

    @Test
    fun aDeclinedPromptForTheDuressPasswordSaysThatTheTryCounts() = assertTheDeclinedTrySaysSo(DURESS)

    private fun assertTheDeclinedTrySaysSo(password: String) {
        val vault = Vault(VaultLayout(File(tmp.root, "vault")), keys, clock, KDF, authorize = { false })
        runBlocking {
            assertEquals(CreateResult.Created, vault.create(APP.toCharArray()))
            val session = (vault.unlock(APP.toCharArray()) as UnlockResult.Unlocked).session
            assertEquals(DuressResult.Enabled, vault.setDuress(session, DURESS.toCharArray()) { it.createWallet() })
            session.close()
            assertEquals(FailureCapResult.Saved, vault.setFailureLimits(APP.toCharArray(), null, FailureDelay.MIN_WIPE_AFTER))
            assertEquals(UnlockResult.Rejected, vault.unlock(WRONG.toCharArray()))
        }
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        val gate = testVaultGate(vault)
        compose.setContent {
            val controller = rememberNavController()
            nav = controller
            NavHost(navController = controller, startDestination = LenslyRoute.CAMERA) {
                composable(LenslyRoute.CAMERA) {}
                hiddenArea(controller, gate, home = HOME, appName = "Lumio", gateLook = ClearAirGateLook) { composable(HOME) {} }
            }
        }
        compose.runOnIdle { nav.navigate(LenslyRoute.HIDDEN) }
        awaitUntil { showing(TWO_TRIES) }
        assertTrue(showing(TWO_TRIES), "one wrong try was made before the page opened")
        keys.hardwareAuthRequired = true

        password.forEach { compose.onNodeWithContentDescription(it.toString()).performClick() }
        compose.onNodeWithContentDescription("Done").performClick()
        awaitUntil { showing(DEVICE_CHECK_NOTICE) && showing(WAITING) }

        assertTrue(showing(DEVICE_CHECK_NOTICE), "the page says that the screen lock was not confirmed and that the try counts")
        // The counted try starts a Failure Delay, whose countdown takes the warning's place until it ends.
        ShadowSystemClock.advanceBy(Duration.ofMillis(FailureDelay.MAX_CAP_MS))
        compose.mainClock.advanceTimeBy(2_000)
        awaitUntil { showing(LAST_TRY) }
        assertTrue(showing(LAST_TRY), "the declined prompt left the try counted, and the warning says so")
        assertTrue(showing(CANCEL_ERASES), "the warning of the last try says what a cancel does")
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
        const val HOME = "test-home"
        const val APP = "q7zk2mxv9pw4tb"
        const val DURESS = "m4rd8ykq2nv6hx"
        const val WRONG = "wrong"
        const val TWO_TRIES = "2 tries left before Lumio is erased"
        const val LAST_TRY = "1 try left before Lumio is erased"
        const val WAITING = "Next try in"
        const val CANCEL_ERASES = "Cancelling the screen lock erases it too."
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
