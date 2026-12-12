package app.lensly.ui.navigation

import androidx.activity.ComponentActivity
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navigation
import app.lensly.app.VaultGate
import app.lensly.app.WalletStore
import app.lensly.app.testVaultGate
import app.lensly.core.vault.Argon2Kdf
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FailureCapResult
import app.lensly.core.vault.FailureDelay
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.theme.LumenTheme
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A configuration change (rotation) while Show Secret checks the App Password does not drop the outcome: the recreated screen still shows
 * that the check runs, and the outcome is shown or routed when it ends (#3608). StateRestorationTester recreates the composition as a rotation
 * does, with the same back stack entries and their view models. The check runs off the main thread and is held by the test.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w720dp-h1600dp-port-mdpi")
class ShowSecretRotationTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val clock = FakeClock()

    // While set, every password stretch waits for it, so the check stays running until the test releases it.
    @Volatile
    private var hold: CountDownLatch? = null
    private val stretches = AtomicInteger()
    private lateinit var vault: Vault
    private lateinit var gate: VaultGate
    private lateinit var walletId: String
    private lateinit var nav: NavHostController
    private lateinit var restoration: StateRestorationTester

    @Before
    fun setUp() {
        vault = Vault(VaultLayout(File(tmp.root, "vault")), MemoryKeystore(), clock, KDF, argon2 = { password, salt, params ->
            stretches.incrementAndGet()
            hold?.await(10, TimeUnit.SECONDS)
            Argon2Kdf.derive(password, salt, params)
        })
        gate = testVaultGate(vault)
        runBlocking {
            assertEquals(CreateResult.Created, vault.create(APP.toCharArray()))
            val session = (vault.unlock(APP.toCharArray()) as UnlockResult.Unlocked).session
            walletId = WalletStore(session).create(name = "Seed", deviceGenerated = false, words = WORDS, passphrase = null, nowMs = 1L)
            gate.adopt(session, gate.unlockEpoch())
        }
    }

    @Test
    fun aRotationDuringTheLastWrongTryStillLeavesAfterTheErase() {
        oneTryLeft()
        show()

        submitHeld(WRONG)
        rotate()
        assertTrue(showing(CHECKING), "the recreated screen shows that the check still runs")

        release()
        awaitUntil { route() == CAMERA }
        assertEquals(CAMERA, route(), "the erase by the last wrong try leaves the hidden area after the rotation")
        assertFalse(vault.exists(), "the vault was erased")
    }

    /** Without a rotation too, the erase leaves for the camera as every erase does, and not for the gate of the closed session. */
    @Test
    fun theLastWrongTryLeavesForTheCamera() {
        oneTryLeft()
        show()

        submitHeld(WRONG)
        release()
        awaitUntil { route() == CAMERA }
        assertEquals(CAMERA, route(), "the erase by the last wrong try leaves the hidden area")
        assertFalse(vault.exists(), "the vault was erased")
    }

    @Test
    fun aRotationDuringARightTryStillOpensTheWarning() {
        show()

        submitHeld(APP)
        rotate()
        assertTrue(showing(CHECKING), "the recreated screen shows that the check still runs")

        release()
        awaitUntil { showing(WARNING) }
        assertTrue(showing(WARNING), "the password typed before the rotation opens the warning after it")
        assertEquals(SHOW, route())
    }

    /** A rotation still clears a secret on screen, as before (#3608): the recreated screen asks for the App Password again. */
    @Test
    fun aRotationWithTheSecretOnScreenClearsItAndAsksForThePasswordAgain() {
        show()
        submitHeld(APP)
        release()
        awaitUntil { showing(WARNING) }
        compose.onNodeWithText("Show").performClick()
        awaitUntil { showing(SHOWN) }
        assertTrue(showing(SHOWN), "the secret is on screen")

        rotate()
        assertFalse(showing(SHOWN), "the rotation clears the secret")
        assertTrue(showing(PROMPT), "the recreated screen asks for the App Password again")
    }

    /** Sets the fewest wrong tries before the erase, and makes all of them but the last. */
    private fun oneTryLeft() = runBlocking {
        assertEquals(FailureCapResult.Saved, gate.saveFailureLimits(APP.toCharArray(), null, FailureDelay.MIN_WIPE_AFTER))
        repeat(FailureDelay.MIN_WIPE_AFTER - 1) {
            clock.advance(FailureDelay.MAX_CAP_MS + 1)
            assertEquals(UnlockResult.Rejected, vault.verify(WRONG.toCharArray()))
        }
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
    }

    /** Opens Show Secret in a hidden graph above the camera. The route navigates with the controller of the composition that made it. */
    private fun show() {
        restoration = StateRestorationTester(compose)
        restoration.setContent {
            LumenTheme {
                val controller = rememberNavController()
                nav = controller
                NavHost(navController = controller, startDestination = CAMERA) {
                    composable(CAMERA) {}
                    navigation(startDestination = HiddenRoute.GATE, route = LenslyRoute.HIDDEN) {
                        composable(HiddenRoute.GATE) {}
                        composable(HiddenRoute.UNAVAILABLE) {}
                        composable(SHOW) { ShowSecretRoute(controller, gate, walletId) }
                    }
                }
            }
        }
        compose.runOnIdle {
            nav.navigate(LenslyRoute.HIDDEN)
            nav.navigate(SHOW)
        }
        settle()
        assertEquals(SHOW, route())
    }

    /** Types [password] and presses Done, with every stretch held, and waits until the check is held in a stretch. */
    private fun submitHeld(password: String) {
        password.forEach { compose.onNodeWithContentDescription(it.toString()).performClick() }
        val started = stretches.get()
        hold = CountDownLatch(1)
        compose.onNodeWithContentDescription("Done").performClick()
        awaitUntil { stretches.get() > started }
        assertTrue(showing(CHECKING), "the password is being checked")
    }

    private fun release() {
        hold?.countDown()
        hold = null
    }

    /** Recreates the composition from its saved state, as a rotation recreates the activity. */
    private fun rotate() {
        restoration.emulateSavedInstanceStateRestore()
        settle()
        assertEquals(SHOW, route(), "the rotation keeps the screen")
    }

    private fun route(): String? = nav.currentBackStackEntry?.destination?.route

    private fun showing(text: String): Boolean =
        compose.onAllNodesWithText(text, substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty()

    private fun settle() {
        Snapshot.sendApplyNotifications()
        compose.waitForIdle()
    }

    /** Idles the UI until [done] holds; gives up quietly after 10 s, so the assertion after it names the failure. */
    private fun awaitUntil(done: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            settle()
            if (done()) return
            Thread.sleep(5)
        }
    }

    private companion object {
        const val CAMERA = LenslyRoute.CAMERA
        const val SHOW = "test-show-secret"
        const val APP = "q7zk2mxv9pw4tb"
        const val WRONG = "wrong"
        const val CHECKING = "Checking"
        const val WARNING = "Keep It Private"
        const val PROMPT = "Enter your Application Password to show the secret."
        const val SHOWN = "Hides in"
        val WORDS = List(23) { "abandon" } + "art"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
