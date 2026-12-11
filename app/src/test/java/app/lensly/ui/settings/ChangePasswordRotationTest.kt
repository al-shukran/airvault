package app.lensly.ui.settings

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
 * A configuration change (rotation) while the current-password check or the password change runs recreates the screen, which still shows
 * that the work runs, and shows or routes its outcome when it ends (#3596). StateRestorationTester recreates the composition as a rotation
 * does, with the same back stack entry and its view models.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w720dp-h1600dp-port-mdpi")
class ChangePasswordRotationTest {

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
    private lateinit var restoration: StateRestorationTester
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
    fun aRotationDuringTheChangeStillShowsItsConfirmation() {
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

        rotate()
        assertEquals(CHANGE, route())
        assertEquals(true, showing(ChangeCopy.APP_PASSWORD.savingLabel), "the recreated screen shows that the change still runs")

        release.complete(Unit)
        awaitUntil { showing(COMPLETE) }
        assertEquals(true, showing(COMPLETE), "the confirmation of the change is shown after the rotation")
        assertEquals(CHANGE, route())
        assertEquals(emptyList(), routed)
    }

    @Test
    fun aRotationDuringTheChangeStillRoutesItsOutcome() {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        show(change = { password ->
            withContext(NonCancellable) {
                password.fill(Char(0))
                started.complete(Unit)
                release.await()
                ChangeOutcome.Locked
            }
        })
        reachConfirm()
        type(NEW)
        compose.onNodeWithContentDescription("Done").performClick()
        awaitUntil { started.isCompleted }

        rotate()
        release.complete(Unit)
        awaitUntil { routed.isNotEmpty() }
        assertEquals(listOf("locked"), routed, "the outcome of the change is routed after the rotation")
        assertEquals(HOME, route())
    }

    @Test
    fun aRotationOnTheConfirmationKeepsTheFirstNewPassword() {
        val received = CompletableDeferred<String>()
        show(change = { password ->
            received.complete(String(password))
            password.fill(Char(0))
            ChangeOutcome.Changed
        })
        reachConfirm()

        rotate()
        assertEquals(true, onStep(3), "the recreated screen stays on the confirmation of the new password")

        type(NEW)
        compose.onNodeWithContentDescription("Done").performClick()
        awaitUntil { showing(COMPLETE) }
        assertEquals(true, showing(COMPLETE), "the new password typed before the rotation is confirmed after it")
        assertEquals(NEW, runBlocking { received.await() }, "the change gets the new password typed before the rotation")
        assertEquals(emptyList(), routed)
    }

    @Test
    fun aRotationDuringTheCheckStillOpensTheNextStep() {
        show(change = { error("no change runs") })
        val latch = CountDownLatch(1)
        hold = latch
        type(APP)
        compose.onNodeWithContentDescription("Done").performClick()
        settle()
        assertEquals(true, showing(CHECKING), "the current password is being checked")

        rotate()
        assertEquals(true, showing(CHECKING), "the recreated screen shows that the check still runs")

        latch.countDown()
        awaitUntil { onStep(2) }
        assertEquals(true, onStep(2), "the accepted password still opens step 2 after the rotation")
        assertEquals(emptyList(), routed)
    }

    @Test
    fun aRotationDuringTheLastWrongCheckStillRoutesTheVaultErase() {
        runBlocking { assertEquals(FailureCapResult.Saved, gate.saveFailureLimits(APP.toCharArray(), null, FailureDelay.MIN_WIPE_AFTER)) }
        show(change = { error("no change runs") })
        repeat(FailureDelay.MIN_WIPE_AFTER - 1) {
            clock.advance(FailureDelay.MAX_CAP_MS + 1)
            type(WRONG)
            compose.onNodeWithContentDescription("Done").performClick()
            awaitUntil { !showing(CHECKING) }
        }
        assertEquals(emptyList(), routed, "a wrong try that erases nothing stays silent")

        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        val latch = CountDownLatch(1)
        hold = latch
        type(WRONG)
        compose.onNodeWithContentDescription("Done").performClick()
        settle()
        assertEquals(true, showing(CHECKING), "the last wrong try is being checked")

        rotate()
        latch.countDown()
        awaitUntil { routed.isNotEmpty() }
        assertEquals(listOf("erased"), routed, "the erase by the last wrong try is routed after the rotation")
        assertFalse(vault.exists(), "the vault was erased")
    }

    /** Opens the flow above a settings screen. Each exit records its name and returns to that screen. */
    private fun show(change: suspend (CharArray) -> ChangeOutcome) {
        restoration = StateRestorationTester(compose)
        restoration.setContent {
            LumenTheme {
                val controller = rememberNavController()
                nav = controller
                // Each exit uses the controller of the composition that made it, as the app's routes do.
                CompositionLocalProvider(LocalVaultLock provides { leave(controller, "lock") }) {
                    NavHost(navController = controller, startDestination = HOME) {
                        composable(HOME) {}
                        composable(CHANGE) {
                            ChangePasswordFlow(
                                gate = gate,
                                copy = ChangeCopy.APP_PASSWORD,
                                change = change,
                                onLeave = { leave(controller, "leave") },
                                onLocked = { leave(controller, "locked") },
                                onUnavailable = { leave(controller, "unavailable") },
                                onErased = { leave(controller, "erased") },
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

    /** Recreates the composition from its saved state, as a rotation recreates the activity. */
    private fun rotate() {
        restoration.emulateSavedInstanceStateRestore()
        settle()
        assertEquals(CHANGE, route(), "the rotation keeps the screen")
    }

    private fun leave(controller: NavHostController, exit: String) {
        routed += exit
        controller.popBackStack(HOME, inclusive = false)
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
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
