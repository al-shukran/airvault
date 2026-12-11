package app.lensly.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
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
import app.lensly.ui.components.LocalVaultLock
import app.lensly.ui.theme.LumenTheme
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val HOME = "test-settings"
private const val CHANGE = "test-change"

/**
 * Back while the current-password check or the password change runs does not leave the screen, and the outcome is shown or routed
 * when it ends (#3590). The lock icon is held the same way (#3595). Back and the lock icon work as before once the outcome is in.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w720dp-h1600dp-port-mdpi")
class ChangePasswordBackTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val clock = FakeClock()

    // While set, every password stretch waits for it, so a check stays running until the test releases it.
    @Volatile
    private var hold: CountDownLatch? = null
    private lateinit var vault: Vault
    private lateinit var gate: VaultGate
    private lateinit var nav: NavHostController
    private val routed = mutableListOf<String>()

    @Before
    fun setUp() {
        vault = Vault(VaultLayout(File(tmp.root, "vault")), MemoryKeystore(), clock, KDF, argon2 = { password, salt, params ->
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
    fun backInTheFrameTheCheckStartsDoesNotLeave() {
        show(change = { error("no change runs") })
        type(APP)
        pressDoneThenInOneFrame("Back")

        awaitUntil { onStep(2) }
        assertEquals(CHANGE, route(), "Back pressed as the check started does not leave")
        assertEquals(emptyList(), routed)
        assertEquals(true, onStep(2), "the accepted password still opens step 2")
    }

    @Test
    fun backDuringTheCheckStillRoutesAVaultErase() {
        runBlocking { assertEquals(FailureCapResult.Saved, gate.saveFailureLimits(APP.toCharArray(), null, FailureDelay.MIN_WIPE_AFTER)) }
        show(change = { error("no change runs") })
        repeat(FailureDelay.MIN_WIPE_AFTER - 1) {
            clock.advance(FailureDelay.MAX_CAP_MS + 1)
            type(WRONG)
            compose.onNodeWithContentDescription("Done").performClick()
            awaitUntil { !showing(CHECKING) }
            settle()
        }
        assertEquals(emptyList(), routed, "a wrong try that erases nothing stays silent")

        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        val latch = CountDownLatch(1)
        hold = latch
        type(WRONG)
        compose.onNodeWithContentDescription("Done").performClick()
        settle()
        assertEquals(true, showing(CHECKING), "the last wrong try is being checked")

        pressAllBacks()
        assertEquals(CHANGE, route(), "Back does not leave during the check")

        latch.countDown()
        awaitUntil { routed.isNotEmpty() }
        assertEquals(listOf("erased"), routed, "the erase by the last wrong try is still routed")
        assertFalse(vault.exists(), "the vault was erased")
    }

    @Test
    fun backDuringTheChangeStillShowsItsConfirmationAndBackLeavesAfterIt() {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        show(change = { password ->
            // As changeAppPassword does, the change runs to its end even when its caller is cancelled.
            withContext(NonCancellable) {
                password.fill(Char(0))
                started.complete(Unit)
                release.await()
                ChangeOutcome.Changed
            }
        })
        reachConfirm()
        type(NEW)
        compose.onNodeWithContentDescription("Done").performClick()
        awaitUntil { started.isCompleted }
        settle()

        pressAllBacks()
        assertEquals(CHANGE, route(), "Back does not leave during the change")

        release.complete(Unit)
        awaitUntil { showing(COMPLETE) }
        assertEquals(CHANGE, route())
        assertEquals(true, showing(COMPLETE), "the confirmation of the change is shown")
        assertEquals(emptyList(), routed)

        compose.activity.onBackPressedDispatcher.onBackPressed()
        settle()
        assertEquals(HOME, route(), "Back leaves once the change has ended")
        assertEquals(listOf("leave"), routed)
    }

    @Test
    fun backInTheFrameTheChangeStartsStillRoutesItsOutcome() {
        show(change = { password ->
            withContext(NonCancellable) {
                password.fill(Char(0))
                ChangeOutcome.Locked
            }
        })
        reachConfirm()
        type(NEW)
        pressDoneThenInOneFrame("Back")

        awaitUntil { routed.isNotEmpty() }
        assertEquals(listOf("locked"), routed, "the outcome of the change is routed, not dropped by Back")
    }

    @Test
    fun lockDuringTheCheckDoesNotLeaveAndTheNextStepOpens() {
        show(change = { error("no change runs") })
        val latch = CountDownLatch(1)
        hold = latch
        type(APP)
        compose.onNodeWithContentDescription("Done").performClick()
        settle()
        assertEquals(true, showing(CHECKING), "the current password is being checked")

        compose.onNodeWithContentDescription(LOCK).performClick()
        settle()
        assertEquals(CHANGE, route(), "the lock icon does not leave during the check")

        latch.countDown()
        awaitUntil { onStep(2) }
        assertEquals(true, onStep(2), "the accepted password still opens step 2")
        assertEquals(emptyList(), routed)
    }

    @Test
    fun lockDuringTheChangeStillShowsItsConfirmationAndLocksAfterIt() {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        show(change = { password ->
            withContext(NonCancellable) {
                password.fill(Char(0))
                started.complete(Unit)
                release.await()
                ChangeOutcome.Changed
            }
        })
        reachConfirm()
        type(NEW)
        compose.onNodeWithContentDescription("Done").performClick()
        awaitUntil { started.isCompleted }
        settle()

        compose.onNodeWithContentDescription(LOCK).performClick()
        settle()
        assertEquals(CHANGE, route(), "the lock icon does not leave during the change")

        release.complete(Unit)
        awaitUntil { showing(COMPLETE) }
        assertEquals(true, showing(COMPLETE), "the confirmation of the change is shown")
        assertEquals(emptyList(), routed)

        compose.onNodeWithContentDescription(LOCK).performClick()
        settle()
        assertEquals(listOf("lock"), routed, "the lock icon locks once the change has ended")
    }

    @Test
    fun lockInTheFrameTheChangeStartsStillRoutesItsOutcome() {
        show(change = { password ->
            withContext(NonCancellable) {
                password.fill(Char(0))
                ChangeOutcome.Locked
            }
        })
        reachConfirm()
        type(NEW)
        pressDoneThenInOneFrame(LOCK)

        awaitUntil { routed.isNotEmpty() }
        assertEquals(listOf("locked"), routed, "the outcome of the change is routed, not dropped by the lock icon")
    }

    @Test
    fun backLeavesTheFirstStepWhenNothingRuns() {
        show(change = { error("no change runs") })
        repeat(2) {
            compose.activity.onBackPressedDispatcher.onBackPressed()
            settle()
        }
        assertEquals(HOME, route(), "system Back leaves once the keyboard is hidden")
        assertEquals(listOf("leave"), routed)
    }

    /** Opens the flow above a settings screen. Each exit, the lock icon too, records its name and returns to that screen. */
    private fun show(change: suspend (CharArray) -> ChangeOutcome) {
        compose.setContent {
            LumenTheme {
                nav = rememberNavController()
                val controller = remember { nav }
                CompositionLocalProvider(LocalVaultLock provides { leave("lock") }) {
                    NavHost(navController = controller, startDestination = HOME) {
                        composable(HOME) {}
                        composable(CHANGE) {
                            ChangePasswordFlow(
                                gate = gate,
                                copy = ChangeCopy.APP_PASSWORD,
                                change = change,
                                onLeave = { leave("leave") },
                                onLocked = { leave("locked") },
                                onUnavailable = { leave("unavailable") },
                                onErased = { leave("erased") },
                            )
                        }
                    }
                }
            }
        }
        compose.runOnIdle { nav.navigate(CHANGE) }
        compose.waitForIdle()
        assertEquals(CHANGE, route())
    }

    private fun leave(exit: String) {
        routed += exit
        nav.popBackStack(HOME, inclusive = false)
    }

    /** Enters the current password and the new one, which leaves the flow on step 3, the confirmation of the new password. */
    private fun reachConfirm() {
        type(APP)
        compose.onNodeWithContentDescription("Done").performClick()
        awaitUntil { onStep(2) }
        type(NEW)
        compose.onNodeWithContentDescription("Done").performClick()
        awaitUntil { onStep(3) }
    }

    /**
     * Presses Done and then the top-bar button named [description] (Back or the lock icon) on the main thread before any recomposition,
     * so the press comes in the frame the work starts. A system Back in that frame goes to the in-app keyboard, which is up whenever Done
     * can be pressed, and only hides it.
     */
    private fun pressDoneThenInOneFrame(description: String) {
        val done = clickOf("Done")
        val press = clickOf(description)
        done()
        press()
        settle()
    }

    private fun clickOf(description: String): () -> Boolean =
        checkNotNull(compose.onNodeWithContentDescription(description).fetchSemanticsNode().config[SemanticsActions.OnClick].action)

    /** System Back twice (the first hides the keyboard), then the top-bar Back. */
    private fun pressAllBacks() {
        repeat(2) {
            compose.activity.onBackPressedDispatcher.onBackPressed()
            settle()
        }
        assertEquals(CHANGE, route(), "system Back does not leave while the work runs")
        compose.onNodeWithContentDescription("Back").performClick()
        settle()
    }

    private fun type(text: String) {
        text.forEach { compose.onNodeWithContentDescription(it.toString()).performClick() }
    }

    private fun route(): String? = nav.currentBackStackEntry?.destination?.route

    private fun showing(text: String): Boolean =
        compose.onAllNodesWithText(text, substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty()

    private fun onStep(n: Int): Boolean = showing("Step $n of 3")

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
        const val NEW = "w9bx4vgs2ntq7e"
        const val WRONG = "wrong"
        const val CHECKING = "Checking the Password"
        const val COMPLETE = "Complete"
        const val LOCK = "Lock the vault"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
