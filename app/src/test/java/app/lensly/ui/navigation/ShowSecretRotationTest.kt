package app.lensly.ui.navigation

import androidx.activity.ComponentActivity
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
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
import app.lensly.core.vault.VaultSession
import app.lensly.ui.theme.LumenTheme
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/**
 * A configuration change (rotation) while Show Secret checks the App Password does not drop the outcome: the recreated screen still shows
 * that the check runs, and the outcome is shown or routed when it ends (#3608). StateRestorationTester recreates the composition as a rotation
 * does, with the same back stack entries and their view models, after the activity stops while it changes configuration. The check runs off
 * the main thread and is held by the test.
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
    private lateinit var session: VaultSession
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
            session = (vault.unlock(APP.toCharArray()) as UnlockResult.Unlocked).session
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

    /** A rotation at the warning drops the accepted App Password, as before (#3608): the recreated screen asks for it again. */
    @Test
    fun aRotationAtTheWarningAsksForThePasswordAgain() {
        show()
        submitHeld(APP)
        release()
        awaitUntil { showing(WARNING) }

        rotate()
        assertFalse(showing(WARNING), "the rotation drops the accepted password")
        assertTrue(showing(PROMPT), "the recreated screen asks for the App Password again")
    }

    /** SHOW pressed before a rotation still shows the secret after it: the read runs on (#3608). */
    @Test
    fun aRotationDuringTheReadStillShowsTheSecret() {
        warning()
        val held = holdSession()
        compose.onNodeWithText("Show").performClick()
        rotate()
        assertTrue(showing(WARNING), "the recreated screen waits for the read")

        held.countDown()
        awaitUntil { showing(SHOWN) }
        assertTrue(showing(SHOWN), "the read started before the rotation shows the secret after it")
    }

    /** Done on the last page, pressed before a rotation, still records the backup and leaves after it (#3608). */
    @Test
    fun aRotationDuringTheLastPageDoneStillLeaves() {
        warning()
        compose.onNodeWithText("Show").performClick()
        awaitUntil { showing(SHOWN) }
        repeat(WORDS.size - 1) { compose.onNodeWithText("Next").performClick() }
        val held = holdSession()
        compose.onNodeWithText("Done").performClick()
        rotate()

        held.countDown()
        awaitUntil { route() != SHOW }
        assertEquals(HiddenRoute.GATE, route(), "Done pressed before the rotation leaves the screen after it")
        assertTrue(WalletStore(session).meta(walletId)?.seedBackedUp == true, "the wallet is marked backed up")
    }

    /** A stop that leaves the foreground, not a rotation, ends a running check: its outcome is not shown. */
    @Test
    fun aStopDuringARightTryDoesNotOpenTheWarning() {
        show()
        submitHeld(APP)
        moveActivity(Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP)
        release()
        moveActivity(Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME)
        awaitUntil(timeoutMs = 2_000) { showing(WARNING) }
        assertFalse(showing(WARNING), "a check that ends after the app left the foreground opens nothing")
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

    /** Opens Show Secret and enters the right App Password, so the warning is shown. */
    private fun warning() {
        show()
        submitHeld(APP)
        release()
        awaitUntil { showing(WARNING) }
    }

    /**
     * Holds the open session's lock on another thread until the returned latch is counted down, so a read or write of the wallet waits.
     */
    private fun holdSession(): CountDownLatch {
        val held = CountDownLatch(1)
        val locked = CountDownLatch(1)
        thread(isDaemon = true) {
            synchronized(session) {
                locked.countDown()
                held.await(10, TimeUnit.SECONDS)
            }
        }
        assertTrue(locked.await(10, TimeUnit.SECONDS))
        return held
    }

    /**
     * Rotates as a device does: the activity stops while it changes configuration, and the composition is recreated from its saved state.
     * The test starts the activity again before the recreation, since its nodes can be read only while it is started.
     */
    private fun rotate() {
        compose.runOnIdle { ReflectionHelpers.setField(compose.activity, "mChangingConfigurations", true) }
        moveActivity(Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP)
        compose.runOnIdle { ReflectionHelpers.setField(compose.activity, "mChangingConfigurations", false) }
        moveActivity(Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME)
        restoration.emulateSavedInstanceStateRestore()
        settle()
        assertEquals(SHOW, route(), "the rotation keeps the screen")
    }

    private fun moveActivity(vararg events: Lifecycle.Event) {
        compose.runOnIdle {
            val lifecycle = compose.activity.lifecycle as LifecycleRegistry
            events.forEach { lifecycle.handleLifecycleEvent(it) }
        }
        compose.waitForIdle()
    }

    private fun route(): String? = nav.currentBackStackEntry?.destination?.route

    private fun showing(text: String): Boolean =
        compose.onAllNodesWithText(text, substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty()

    private fun settle() {
        Snapshot.sendApplyNotifications()
        compose.waitForIdle()
    }

    /** Idles the UI until [done] holds; gives up quietly after [timeoutMs], so the assertion after it names the failure. */
    private fun awaitUntil(timeoutMs: Long = 10_000, done: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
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
