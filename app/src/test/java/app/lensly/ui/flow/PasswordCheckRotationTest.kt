package app.lensly.ui.flow

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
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
import app.lensly.app.WalletKind
import app.lensly.app.WalletMeta
import app.lensly.core.wallet.AccountXpub
import app.lensly.ui.gate.DEVICE_CHECK_NOTICE
import app.lensly.ui.gate.REFUSED_ANNOUNCEMENT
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
        showPairingPassword(checkPassword = heldCheck(PasswordCheck.Erased))
        assertRoutedAfterARotation("erased")
    }

    /** Opens the pairing wizard and goes on to its password step. */
    private fun showPairingPassword(checkPassword: suspend (CharArray) -> PasswordCheck) {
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
                lumioParts = { error("no try was accepted") },
                checkPassword = checkPassword,
                onUnavailable = { leave(it, "unavailable") },
                onErased = { leave(it, "erased") },
                onUnreadable = { leave(it, "unreadable") },
                waitRemainingMs = { 38_000L },
            )
        }
        compose.onNodeWithText("LUMIO (AIRVAULT COMPANION)").performClick()
        settle()
        compose.onNodeWithText("Show Code", ignoreCase = true).performClick()
        settle()
    }

    /** What the last try left on the step is still there after a rotation, which stops the app too (#4339). */
    @Test
    fun aRotationKeepsWhatTheLastExportTryLeft() {
        show {
            AccountExportGate(
                count = 1,
                checkPassword = { ended },
                load = { error("no try was accepted") },
                onUnavailable = { leave(it, "unavailable") },
                onErased = { leave(it, "erased") },
                onDone = { leave(it, "done") },
                onBack = { leave(it, "back") },
                waitRemainingMs = { 38_000L },
            )
        }
        assertKeptOverARotation()
    }

    @Test
    fun aRotationKeepsWhatTheLastPairingTryLeft() {
        showPairingPassword(checkPassword = { ended })
        assertKeptOverARotation()
    }

    private var ended = PasswordCheck.Cancelled

    private fun assertKeptOverARotation() {
        for ((check, shown) in listOf(PasswordCheck.Cancelled to DEVICE_CHECK_NOTICE, PasswordCheck.Delayed to "Next try in 38 s")) {
            ended = check
            typeAndSubmit()
            awaitUntil { showing(shown) }
            assertTrue(showing(shown), "the step shows \"$shown\"")
            rotate()
            awaitUntil { showing(shown) }
            assertTrue(showing(shown), "the recreated step still shows \"$shown\"")
        }
        ended = PasswordCheck.Rejected
        typeAndSubmit()
        awaitUntil { spoken(REFUSED_ANNOUNCEMENT) }
        rotate()
        awaitUntil { spoken(REFUSED_ANNOUNCEMENT) }
        assertTrue(spoken(REFUSED_ANNOUNCEMENT), "the refusal is kept too")
    }

    /** The activity stops, and the composition is recreated with the same view models, as on a rotation. */
    private fun rotate() {
        moveActivity(Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP)
        moveActivity(Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME)
        restoration.emulateSavedInstanceStateRestore()
        settle()
    }

    private fun moveActivity(vararg events: Lifecycle.Event) {
        compose.runOnIdle {
            val lifecycle = compose.activity.lifecycle as LifecycleRegistry
            events.forEach { lifecycle.handleLifecycleEvent(it) }
        }
    }

    private fun typeAndSubmit() {
        "pw".forEach { compose.onNodeWithContentDescription(it.toString()).performClick() }
        compose.onNodeWithContentDescription("Done").performClick()
        settle()
    }

    /** Types a password, presses Done, rotates while the check runs, then lets the check end. */
    private fun assertRoutedAfterARotation(exit: String) {
        "pw".forEach { compose.onNodeWithContentDescription(it.toString()).performClick() }
        compose.onNodeWithContentDescription("Done").performClick()
        awaitUntil { started.isCompleted }
        assertTrue(showing(CHECKING), "the password is being checked")

        restoration.emulateSavedInstanceStateRestore()
        settle()
        assertEquals(SCREEN, route(), "the rotation keeps the screen")
        assertTrue(showing(CHECKING), "the recreated screen shows that the check still runs")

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

    private fun spoken(text: String): Boolean = compose.onAllNodesWithContentDescription(text).fetchSemanticsNodes().isNotEmpty()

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
