package app.lensly.ui.flow

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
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
import app.lensly.app.WalletKind
import app.lensly.app.WalletMeta
import app.lensly.core.wallet.AccountXpub
import app.lensly.ui.theme.LumenTheme
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val HOME = "test-home"
private const val SCREEN = "test-screen"

/**
 * A configuration change (rotation) while Export Account or Pair Wallet checks the App Password does not drop an outcome that leaves: the
 * recreated screen still shows that the check runs, and the erase or the unavailable vault is routed when the check ends (#3608).
 * StateRestorationTester recreates the composition as a rotation does, with the same back stack entry and its view models. The check runs on
 * Dispatchers.Default and, as the gate's check does, to its end even when its caller is cancelled.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w720dp-h1600dp-port-mdpi")
class PasswordCheckRotationTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var nav: NavHostController
    private lateinit var restoration: StateRestorationTester
    private val routed = mutableListOf<String>()
    private val started = CompletableDeferred<Unit>()
    private val release = CompletableDeferred<Unit>()

    private fun heldCheck(outcome: PasswordCheck): suspend (CharArray) -> PasswordCheck = {
        withContext(NonCancellable + Dispatchers.Default) {
            started.complete(Unit)
            release.await()
            outcome
        }
    }

    @Test
    fun aRotationDuringTheExportCheckStillRoutesTheVaultErase() {
        show {
            AccountExportGate(
                count = 1,
                checkPassword = heldCheck(PasswordCheck.Erased),
                load = { error("an erased vault loads nothing") },
                onUnavailable = { leave(it, "unavailable") },
                onErased = { leave(it, "erased") },
                onDone = { leave(it, "done") },
                onBack = { leave(it, "back") },
            )
        }
        assertRoutedAfterARotation("erased")
    }

    @Test
    fun aRotationDuringTheExportCheckStillRoutesAnUnavailableVault() {
        show {
            AccountExportGate(
                count = 1,
                checkPassword = heldCheck(PasswordCheck.Unavailable),
                load = { error("an unavailable vault loads nothing") },
                onUnavailable = { leave(it, "unavailable") },
                onErased = { leave(it, "erased") },
                onDone = { leave(it, "done") },
                onBack = { leave(it, "back") },
            )
        }
        assertRoutedAfterARotation("unavailable")
    }

    @Test
    fun aRotationDuringThePairingCheckStillRoutesTheVaultErase() {
        val wallet = WalletMeta(
            id = "w1",
            name = "Seed wallet",
            createdAtMs = 0L,
            deviceGenerated = true,
            accountCount = 1,
            masterFingerprintHex = "1a2b3c4d",
            accountKeys = listOf(AccountXpub(publicKey = ByteArray(33), chainCode = ByteArray(32), parentFingerprint = 0)),
            kind = WalletKind.MNEMONIC,
            autoNameBase = "Seed wallet",
        )
        show {
            PairWizard(
                wallets = listOf(wallet),
                profiles = emptyMap(),
                preselected = wallet,
                onDone = { leave(it, "done") },
                onLeave = { leave(it, "back") },
                lumioParts = { error("an erased vault builds no code") },
                checkPassword = heldCheck(PasswordCheck.Erased),
                onUnavailable = { leave(it, "unavailable") },
                onErased = { leave(it, "erased") },
                onUnreadable = { leave(it, "unreadable") },
            )
        }
        compose.onNodeWithText("LUMIO (AIRVAULT COMPANION)").performClick()
        settle()
        compose.onNodeWithText("Show Code", ignoreCase = true).performClick()
        settle()
        assertRoutedAfterARotation("erased", showsCheck = false)
    }

    /**
     * Types a password, presses Done, rotates while the check runs, then lets the check end. The pairing wizard keeps its steps in the
     * composition, so the recreated wizard starts again from its first step, without the password step; [showsCheck] is false there.
     */
    private fun assertRoutedAfterARotation(exit: String, showsCheck: Boolean = true) {
        "pw".forEach { compose.onNodeWithContentDescription(it.toString()).performClick() }
        compose.onNodeWithContentDescription("Done").performClick()
        awaitUntil { started.isCompleted }
        assertTrue(showing(CHECKING), "the password is being checked")

        restoration.emulateSavedInstanceStateRestore()
        settle()
        assertEquals(SCREEN, route(), "the rotation keeps the screen")
        if (showsCheck) assertTrue(showing(CHECKING), "the recreated screen shows that the check still runs")

        release.complete(Unit)
        awaitUntil { routed.isNotEmpty() }
        assertEquals(listOf(exit), routed, "the outcome of the check is routed after the rotation")
        assertEquals(HOME, route())
    }

    /** Opens [screen] above a home screen. Its exits are made by the composition that shows it, as the app's routes do. */
    private fun show(screen: @Composable (NavHostController) -> Unit) {
        restoration = StateRestorationTester(compose)
        restoration.setContent {
            LumenTheme {
                val controller = rememberNavController()
                nav = controller
                NavHost(navController = controller, startDestination = HOME) {
                    composable(HOME) {}
                    composable(SCREEN) { screen(controller) }
                }
            }
        }
        compose.runOnIdle { nav.navigate(SCREEN) }
        settle()
        assertEquals(SCREEN, route())
    }

    private fun leave(controller: NavHostController, exit: String) {
        routed += exit
        controller.popBackStack(HOME, inclusive = false)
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
        const val CHECKING = "Checking"
    }
}
