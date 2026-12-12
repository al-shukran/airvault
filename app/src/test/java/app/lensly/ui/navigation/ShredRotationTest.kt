package app.lensly.ui.navigation

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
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
import app.lensly.app.VaultGate
import app.lensly.app.testVaultGate
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.components.LocalVaultLock
import app.lensly.ui.flow.PasswordAccepted
import app.lensly.ui.flow.ShredCheck
import app.lensly.ui.flow.ShredFlow
import app.lensly.ui.flow.ShredOutcome
import app.lensly.ui.flow.ShredPorts
import app.lensly.ui.flow.passwordAcceptedForTest
import app.lensly.ui.theme.LumenTheme
import app.lensly.ui.wallet.ShredCopy
import java.io.File
import kotlin.test.assertEquals
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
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
 * A configuration change (rotation) while the password check or the erase of Wipe, Delete Wallet or Remove Duress Password runs does not
 * drop its outcome: the recreated screen still shows the running step, and the outcome is routed when the erase ends (#3596). The flow
 * is made by the route, as the real routes make theirs, and StateRestorationTester recreates the composition as a rotation does.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h914dp-port-mdpi")
class ShredRotationTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var nav: NavHostController
    private lateinit var restoration: StateRestorationTester
    private var routed: ShredOutcome? = null

    @Test
    fun aRotationDuringTheEraseStillRoutesItsOutcome() {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        show(
            object : ShredPorts {
                override suspend fun checkPassword(password: CharArray): ShredCheck = passwordAcceptedForTest()

                // As VaultShredPorts does, the erase runs to its end even when its caller is cancelled.
                override suspend fun erase(accepted: PasswordAccepted): ShredOutcome = withContext(NonCancellable) {
                    started.complete(Unit)
                    release.await()
                    ShredOutcome.ERASED_KEY_PENDING
                }
            },
        )
        submitPassword()
        awaitUntil { showing(COPY.action) }
        compose.onNodeWithText(COPY.action, ignoreCase = true).performClick()
        awaitUntil { started.isCompleted }

        rotate()
        assertEquals(true, showing(COPY.warning), "the recreated screen stays on the erase, not on the password")

        release.complete(Unit)
        awaitUntil { routed != null }
        assertEquals(ShredOutcome.ERASED_KEY_PENDING, routed, "the outcome is routed after the rotation")
        assertEquals(HOME, nav.currentBackStackEntry?.destination?.route)
    }

    @Test
    fun aRotationDuringThePasswordCheckStillRoutesAVaultErase() {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        show(
            object : ShredPorts {
                // As the gate's check does, the check runs to its end even when its caller is cancelled.
                override suspend fun checkPassword(password: CharArray): ShredCheck = withContext(NonCancellable) {
                    started.complete(Unit)
                    release.await()
                    ShredCheck.Erased
                }

                override suspend fun erase(accepted: PasswordAccepted): ShredOutcome = error("not confirmed")
            },
        )
        submitPassword()
        awaitUntil { started.isCompleted }

        rotate()
        release.complete(Unit)
        awaitUntil { nav.currentBackStackEntry?.destination?.route == LenslyRoute.CAMERA }
        assertEquals(LenslyRoute.CAMERA, nav.currentBackStackEntry?.destination?.route, "a vault erase still leaves to the camera")
    }

    /** Opens a shred screen whose route makes its flow from [ports], above a home screen that its erased outcome returns to. */
    private fun show(ports: ShredPorts) {
        val gate = gate()
        restoration = StateRestorationTester(compose)
        restoration.setContent {
            LumenTheme {
                val controller = rememberNavController()
                nav = controller
                CompositionLocalProvider(LocalVaultLock provides { leaveHidden(controller, gate) }) {
                    NavHost(navController = controller, startDestination = LenslyRoute.CAMERA) {
                        composable(LenslyRoute.CAMERA) {}
                        composable(HOME) {}
                        composable(SHRED) {
                            ShredRoute(
                                navController = controller,
                                gate = gate,
                                newFlow = { ShredFlow(ports) },
                                copy = COPY,
                                onErased = { outcome ->
                                    routed = outcome
                                    controller.popBackStack(HOME, inclusive = false)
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

    /** Types a password on the in-app keyboard and presses Done. */
    private fun submitPassword() {
        "pw".forEach { compose.onNodeWithContentDescription(it.toString()).performClick() }
        compose.onNodeWithContentDescription("Done").performClick()
        settle()
    }

    /** Recreates the composition from its saved state, as a rotation recreates the activity. */
    private fun rotate() {
        restoration.emulateSavedInstanceStateRestore()
        settle()
        assertEquals(SHRED, nav.currentBackStackEntry?.destination?.route, "the rotation keeps the screen")
    }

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

    private fun gate(): VaultGate = testVaultGate(
        Vault(
            VaultLayout(File(tmp.root, "vault")),
            MemoryKeystore(),
            FakeClock(),
            KdfParams(memoryKiB = 8 * 1024, iterations = 1),
        ),
    )
}
