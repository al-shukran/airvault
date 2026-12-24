package app.lensly.ui.navigation

import androidx.activity.ComponentActivity
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.lensly.app.VaultGate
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
import app.lensly.core.vault.VaultKeys
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.gate.DEVICE_CHECK_NOTICE
import app.lensly.ui.gate.REFUSED_ANNOUNCEMENT
import java.io.File
import javax.crypto.SecretKey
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
 * A device authentication the owner declines at the unlock page leaves the try counted, for a wrong, an App and a Duress Password alike.
 * The page says so, its erase warning says what the next try faces, and it announces no refused password. A try that counted nothing
 * gets no such notice (#4338).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w720dp-h1600dp-port-mdpi")
class UnlockDeclinedPromptTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val clock = FakeClock()
    private val memory = MemoryKeystore()
    private var lockOnTheNextKey = false
    private val keys = object : VaultKeys by memory {
        override fun hardwareKey(): SecretKey {
            // The vault is locked while the unlock runs, as a lock after the app went to the background does.
            if (lockOnTheNextKey) gate.lock()
            return memory.hardwareKey()
        }
    }
    private var asked = 0
    private val vault by lazy {
        Vault(VaultLayout(File(tmp.root, "vault")), keys, clock, KDF, authorize = {
            asked++
            false
        })
    }
    private val gate: VaultGate by lazy { testVaultGate(vault) }
    private lateinit var nav: NavHostController
    private val restoration = StateRestorationTester(compose)

    @Test
    fun aDeclinedPromptForAWrongPasswordSaysThatTheTryCounts() = assertTheDeclinedTrySaysSo(WRONG)

    @Test
    fun aDeclinedPromptForTheAppPasswordSaysThatTheTryCounts() = assertTheDeclinedTrySaysSo(APP)

    @Test
    fun aDeclinedPromptForTheDuressPasswordSaysThatTheTryCounts() = assertTheDeclinedTrySaysSo(DURESS)

    @Test
    fun theNextTryClearsTheNotice() {
        setUpVault()
        open()
        memory.hardwareAuthRequired = true
        submit(WRONG)
        awaitUntil { showing(DEVICE_CHECK_NOTICE) }
        assertTrue(showing(DEVICE_CHECK_NOTICE))

        memory.hardwareAuthRequired = false
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        submit(WRONG)
        awaitUntil { refusalAnnounced() }

        assertTrue(refusalAnnounced(), "the second try was checked and refused")
        assertFalse(showing(DEVICE_CHECK_NOTICE))
    }

    /** The rotation recreates the composition, with the view models of the same back stack entries (#4339). */
    @Test
    fun aRotationKeepsTheNotice() {
        setUpVault()
        open()
        memory.hardwareAuthRequired = true
        submit(APP)
        awaitUntil { showing(DEVICE_CHECK_NOTICE) }

        restoration.emulateSavedInstanceStateRestore()
        awaitUntil { showing(DEVICE_CHECK_NOTICE) }

        assertEquals(GateRoutes.UNLOCK, nav.currentBackStackEntry?.destination?.route)
        assertTrue(showing(DEVICE_CHECK_NOTICE), "the recreated page still says that the try counts")
    }

    @Test
    fun aTryThatALockDroppedCountsNothingAndShowsNoNotice() {
        setUpVault()
        open()
        lockOnTheNextKey = true

        submit(APP)
        awaitUntil { !showing("Unlocking") }

        assertEquals(GateRoutes.UNLOCK, nav.currentBackStackEntry?.destination?.route)
        assertFalse(showing(DEVICE_CHECK_NOTICE))
    }

    private fun assertTheDeclinedTrySaysSo(password: String) {
        setUpVault()
        runBlocking {
            assertEquals(FailureCapResult.Saved, vault.setFailureLimits(APP.toCharArray(), null, FailureDelay.MIN_WIPE_AFTER))
            assertEquals(UnlockResult.Rejected, vault.unlock(WRONG.toCharArray()))
        }
        open()
        awaitUntil { showing(TWO_TRIES) }
        assertTrue(showing(TWO_TRIES), "one wrong try was made before the page opened")
        assertFalse(showing(CANCEL_ERASES))
        memory.hardwareAuthRequired = true

        submit(password)
        awaitUntil { showing(DEVICE_CHECK_NOTICE) && showing(LAST_TRY) }

        assertEquals(1, asked)
        assertTrue(showing(DEVICE_CHECK_NOTICE), "the page says that the screen lock was not confirmed and that the try counts")
        assertTrue(showing(LAST_TRY), "the declined prompt left the try counted, and the warning says so")
        assertTrue(showing(CANCEL_ERASES), "the warning of the last try says what a cancel does")
        assertFalse(showing(TWO_TRIES))
        assertFalse(refusalAnnounced(), "a declined prompt is no refused password")
        assertEquals(GateRoutes.UNLOCK, nav.currentBackStackEntry?.destination?.route)
        assertTrue(vault.exists())
    }

    /** A vault with a Duress Password, made before the hardware key asks for any authentication. */
    private fun setUpVault() = runBlocking {
        assertEquals(CreateResult.Created, vault.create(APP.toCharArray()))
        val session = (vault.unlock(APP.toCharArray()) as UnlockResult.Unlocked).session
        assertEquals(DuressResult.Enabled, vault.setDuress(session, DURESS.toCharArray()) { it.createWallet() })
        session.close()
    }

    private fun open() {
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        restoration.setContent {
            val controller = rememberNavController()
            nav = controller
            NavHost(navController = controller, startDestination = CAMERA) {
                composable(CAMERA) {}
                hiddenArea(controller, gate, home = HOME, appName = "Test") { composable(HOME) {} }
            }
        }
        compose.runOnIdle { nav.navigate(LenslyRoute.HIDDEN) }
        awaitUntil { compose.onAllNodesWithContentDescription("Done").fetchSemanticsNodes().isNotEmpty() }
    }

    private fun submit(password: String) {
        // The keyboard shows one layer at a time, so a password is typed in the letters and digits of the first layer.
        password.forEach { compose.onNodeWithContentDescription(it.toString()).performClick() }
        compose.onNodeWithContentDescription("Done").performClick()
    }

    private fun refusalAnnounced(): Boolean =
        compose.onAllNodesWithContentDescription(REFUSED_ANNOUNCEMENT).fetchSemanticsNodes().isNotEmpty()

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
        const val DURESS = "m4rd8ykq2nv6hx"
        const val WRONG = "wrong"
        const val TWO_TRIES = "2 tries left before this vault is erased"
        const val LAST_TRY = "1 try left before this vault is erased"
        const val CANCEL_ERASES = "Cancelling the screen lock erases it too."
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
