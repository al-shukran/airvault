package app.lensly.ui.navigation

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.lensly.app.VaultGate
import app.lensly.app.testVaultGate
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.flow.PasswordAccepted
import app.lensly.ui.flow.ShredCheck
import app.lensly.ui.flow.ShredFlow
import app.lensly.ui.flow.ShredOutcome
import app.lensly.ui.flow.ShredPorts
import app.lensly.ui.flow.ShredStep
import app.lensly.ui.components.LocalVaultLock
import app.lensly.ui.flow.passwordAcceptedForTest
import app.lensly.ui.theme.LumenTheme
import app.lensly.ui.wallet.ShredCopy
import java.io.File
import kotlin.test.assertEquals
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

private const val HOME = "test-home"
private const val SHRED = "test-shred"

private val COPY = ShredCopy(
    title = "Test Erase",
    prompt = "Enter the password.",
    warningTitle = "Cannot Be Recovered",
    warning = "Erased.",
    action = "Confirm Erase",
)

/**
 * Back or the lock icon while a destructive action runs (Wipe, Delete Wallet, Remove Duress Password) does not drop its outcome:
 * the screen stays until the erase ends, and the outcome is routed as without the press (#3574).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h914dp-port-mdpi")
class ShredBackTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var nav: NavHostController
    private var routed: ShredOutcome? = null

    @Test
    fun systemBackDuringTheEraseStillRoutesItsOutcome() {
        backDuringTheEraseStillRoutesItsOutcome { compose.activity.onBackPressedDispatcher.onBackPressed() }
    }

    @Test
    fun topBarBackDuringTheEraseStillRoutesItsOutcome() {
        backDuringTheEraseStillRoutesItsOutcome { compose.onNodeWithContentDescription("Back").performClick() }
    }

    @Test
    fun lockIconDuringTheEraseStillRoutesItsOutcome() {
        backDuringTheEraseStillRoutesItsOutcome { compose.onNodeWithContentDescription("Lock the vault").performClick() }
    }

    /** Between the end of the erase and its routing, Back still does not leave. Here the routing does not move, to hold that frame. */
    @Test
    fun backAfterTheEraseEndedDoesNotLeaveBeforeTheRouting() {
        val flow = ShredFlow(
            object : ShredPorts {
                override suspend fun checkPassword(password: CharArray): ShredCheck = passwordAcceptedForTest()

                override suspend fun erase(accepted: PasswordAccepted): ShredOutcome = ShredOutcome.ERASED
            },
        )
        runBlocking { flow.submitPassword("password".toCharArray()) }
        show(flow, route = false)
        compose.onNodeWithText(COPY.action, ignoreCase = true).performClick()
        awaitStep(flow) { it is ShredStep.Ended }
        settle()
        assertEquals(ShredOutcome.ERASED, routed, "the outcome reached the routing")

        compose.activity.onBackPressedDispatcher.onBackPressed()
        settle()
        assertEquals(SHRED, nav.currentBackStackEntry?.destination?.route, "Back does not leave once the erase has ended")
    }

    @Test
    fun backDuringThePasswordCheckStillRoutesAVaultErase() {
        val checked = CompletableDeferred<Unit>()
        val flow = ShredFlow(
            object : ShredPorts {
                override suspend fun checkPassword(password: CharArray): ShredCheck {
                    checked.await()
                    return ShredCheck.Erased
                }

                override suspend fun erase(accepted: PasswordAccepted): ShredOutcome = error("not confirmed")
            },
        )
        show(flow)
        CoroutineScope(Dispatchers.Default).launch { flow.submitPassword("password".toCharArray()) }
        awaitStep(flow) { it == ShredStep.Password(busy = true) }

        // The first system Back hides the keyboard, so the second one would leave; then the top-bar Back.
        repeat(2) {
            compose.activity.onBackPressedDispatcher.onBackPressed()
            settle()
        }
        assertEquals(SHRED, nav.currentBackStackEntry?.destination?.route, "system Back does not leave during the check")
        compose.onNodeWithContentDescription("Back").performClick()
        settle()
        assertEquals(SHRED, nav.currentBackStackEntry?.destination?.route, "Back does not leave during the check")
        compose.onNodeWithContentDescription("Lock the vault").performClick()
        settle()
        assertEquals(SHRED, nav.currentBackStackEntry?.destination?.route, "the lock icon does not leave during the check")

        checked.complete(Unit)
        awaitStep(flow) { it is ShredStep.Ended }
        settle()
        assertEquals(LenslyRoute.CAMERA, nav.currentBackStackEntry?.destination?.route, "a vault erase still leaves to the camera")
    }

    private fun backDuringTheEraseStillRoutesItsOutcome(pressBack: () -> Unit) {
        val release = CompletableDeferred<Unit>()
        val flow = ShredFlow(
            object : ShredPorts {
                override suspend fun checkPassword(password: CharArray): ShredCheck = passwordAcceptedForTest()

                // As VaultShredPorts does, the erase runs to its end even when its caller is cancelled.
                override suspend fun erase(accepted: PasswordAccepted): ShredOutcome = withContext(NonCancellable) {
                    release.await()
                    ShredOutcome.ERASED_KEY_PENDING
                }
            },
        )
        runBlocking { flow.submitPassword("password".toCharArray()) }
        show(flow)
        compose.onNodeWithText(COPY.action, ignoreCase = true).performClick()
        awaitStep(flow) { it == ShredStep.Confirm(busy = true) }

        pressBack()
        settle()
        assertEquals(SHRED, nav.currentBackStackEntry?.destination?.route, "Back does not leave during the erase")

        release.complete(Unit)
        awaitStep(flow) { it is ShredStep.Ended }
        settle()
        assertEquals(ShredOutcome.ERASED_KEY_PENDING, routed, "the outcome is routed after the erase ends")
        assertEquals(HOME, nav.currentBackStackEntry?.destination?.route)
    }

    /**
     * Opens [flow] on the shred screen, above a home screen that its erased outcome returns to unless [route] is false. The lock
     * icon locks the vault and returns to the camera, as in the hidden area.
     */
    private fun show(flow: ShredFlow, route: Boolean = true) {
        val gate = gate()
        compose.setContent {
            LumenTheme {
                nav = rememberNavController()
                val controller = remember { nav }
                CompositionLocalProvider(LocalVaultLock provides { leaveHidden(controller, gate) }) {
                    NavHost(navController = controller, startDestination = LenslyRoute.CAMERA) {
                        composable(LenslyRoute.CAMERA) {}
                        composable(HOME) {}
                        composable(SHRED) {
                            ShredRoute(
                                navController = controller,
                                gate = gate,
                                newFlow = { flow },
                                copy = COPY,
                                onErased = { outcome ->
                                    routed = outcome
                                    if (route) controller.popBackStack(HOME, inclusive = false)
                                },
                            )
                        }
                    }
                }
            }
        }
        compose.runOnIdle {
            nav.navigate(HOME)
            nav.navigate(SHRED)
        }
        compose.waitForIdle()
        assertEquals(SHRED, nav.currentBackStackEntry?.destination?.route)
    }

    private fun settle() {
        Snapshot.sendApplyNotifications()
        compose.waitForIdle()
    }

    /** Waits, idling the main looper, until the flow's step is one [done] accepts; gives up quietly after 5 s. */
    private fun awaitStep(flow: ShredFlow, done: (ShredStep) -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!done(flow.state.value) && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    private fun gate(): VaultGate = testVaultGate(
        Vault(
            VaultLayout(File(tmp.root, "vault")),
            MemoryKeystore(),
            FakeClock(),
            KdfParams(memoryKiB = 8 * 1024, iterations = 1),
        ),
    )
}
