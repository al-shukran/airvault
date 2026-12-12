package app.lensly.ui.settings

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.lensly.app.EntryGestureHolder
import app.lensly.app.EntryGestureStore
import app.lensly.app.VaultGate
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
import app.lensly.ui.camera.EntryGesture
import app.lensly.ui.components.LocalVaultLock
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

private const val SETTINGS = "test-settings"
private const val CHANGE = "test-gesture-change"

/**
 * A configuration change (rotation) while the change of the Hidden Entry Gesture checks the App Password does not drop the outcome: the
 * recreated screen still shows that the check runs, and the outcome is shown or routed when it ends (#3608). StateRestorationTester recreates
 * the composition as a rotation does, with the same back stack entry and its view models. The check runs off the main thread and is held by
 * the test.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w720dp-h1600dp-port-mdpi")
class EntryGestureRotationTest {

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
    private lateinit var nav: NavHostController
    private lateinit var restoration: StateRestorationTester
    private val routed = mutableListOf<String>()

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
            gate.adopt((vault.unlock(APP.toCharArray()) as UnlockResult.Unlocked).session, gate.unlockEpoch())
        }
    }

    @Test
    fun aRotationDuringTheLastWrongCheckStillRoutesTheVaultErase() {
        oneTryLeft()
        show()

        submitHeld(WRONG)
        rotate()
        assertTrue(showing(CHECKING), "the recreated screen shows that the check still runs")

        release()
        awaitUntil { routed.isNotEmpty() }
        assertEquals(listOf("erased"), routed, "the erase by the last wrong try is routed after the rotation")
        assertEquals(SETTINGS, route())
        assertFalse(vault.exists(), "the vault was erased")
    }

    @Test
    fun aRotationDuringARightCheckStillOpensThePractice() {
        show()

        submitHeld(APP)
        rotate()
        release()
        awaitUntil { showing(PRACTICE) }
        assertTrue(showing(PRACTICE), "the password typed before the rotation opens the practice after it")
        assertEquals(emptyList(), routed)
    }

    /**
     * Back and the lock icon during the last allowed wrong check do not leave, so the erase is still routed (#3627). Before, Back
     * popped the screen, the check erased the vault, and its outcome was dropped.
     */
    @Test
    fun backAndTheLockDuringTheLastWrongCheckDoNotLeaveAndTheEraseIsRouted() {
        oneTryLeft()
        show()

        submitHeld(WRONG)
        // The first system Back hides the keyboard, so the second one would leave; then the top-bar Back and the lock icon.
        repeat(2) {
            compose.activity.onBackPressedDispatcher.onBackPressed()
            settle()
        }
        compose.onNodeWithContentDescription("Back").performClick()
        settle()
        compose.onNodeWithContentDescription("Lock the vault").performClick()
        settle()
        assertEquals(CHANGE, route(), "Back and the lock icon do not leave during the check")
        assertEquals(emptyList(), routed)

        release()
        awaitUntil { routed.isNotEmpty() }
        assertEquals(listOf("erased"), routed, "the erase by the last wrong try is routed")
        assertFalse(vault.exists(), "the vault was erased")
    }

    @Test
    fun backBeforeTheCheckLeaves() {
        show()
        compose.onNodeWithContentDescription("Back").performClick()
        settle()
        assertEquals(listOf("back"), routed)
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

    /** Opens the change above a settings screen. Each exit records its name and returns, with the controller of its own composition. */
    private fun show() {
        val gestures = EntryGestureHolder(
            EntryGestureStore(compose.activity.getSharedPreferences("test-gestures", Context.MODE_PRIVATE)),
        )
        restoration = StateRestorationTester(compose)
        restoration.setContent {
            val controller = rememberNavController()
            nav = controller
            NavHost(navController = controller, startDestination = SETTINGS) {
                composable(SETTINGS) {}
                composable(CHANGE) {
                    CompositionLocalProvider(LocalVaultLock provides { leave(controller, "lock") }) {
                        EntryGestureChangeScreen(
                            gate = gate,
                            gestures = gestures,
                            target = EntryGesture.PINCH_TRIPLE_TAP,
                            onSaved = { leave(controller, "saved") },
                            onUnavailable = { leave(controller, "unavailable") },
                            onErased = { leave(controller, "erased") },
                            onBack = { leave(controller, "back") },
                        )
                    }
                }
            }
        }
        compose.runOnIdle { nav.navigate(CHANGE) }
        settle()
        assertEquals(CHANGE, route())
    }

    private fun leave(controller: NavHostController, exit: String) {
        routed += exit
        controller.popBackStack(SETTINGS, inclusive = false)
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
        assertEquals(CHANGE, route(), "the rotation keeps the screen")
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
        const val APP = "q7zk2mxv9pw4tb"
        const val WRONG = "wrong"
        const val CHECKING = "Checking"
        const val PRACTICE = "Practice"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
