package app.lumio.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.PasswordChange
import kotlin.test.assertEquals
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private const val HOME = "test-settings"
private const val CHANGE = "test-change"
private const val BACK = "Back to Settings"
private const val LOCK = "Lock"

/**
 * Back or the lock icon while Change Password or Duress Password checks the current password or makes the change does not leave the page, and
 * the outcome is shown or routed when it ends (#3593). Back and the lock icon work as before once the outcome is in.
 */
@RunWith(RobolectricTestRunner::class)
class ChangePasswordBackTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var nav: NavHostController
    private val routed = mutableListOf<String>()

    @Test
    fun backInTheFrameTheChangeStartsStillRoutesItsOutcome() {
        show { withContext(NonCancellable) { PasswordChange.Locked } }
        fill()
        val submit = clickOf(compose.onNode(hasText(PasswordFormCopy.Change.button) and hasClickAction()).fetchSemanticsNode().config)
        val back = clickOf(compose.onNodeWithContentDescription(BACK).fetchSemanticsNode().config)
        submit()
        back()
        settle()

        awaitUntil { routed.isNotEmpty() }
        assertEquals(listOf("locked"), routed, "the outcome of the change is routed, not dropped by Back")
    }

    @Test
    fun systemBackInTheFrameTheChangeStartsStillRoutesItsOutcome() {
        show { withContext(NonCancellable) { PasswordChange.Locked } }
        fill()
        val submit = clickOf(compose.onNode(hasText(PasswordFormCopy.Change.button) and hasClickAction()).fetchSemanticsNode().config)
        submit()
        compose.activity.onBackPressedDispatcher.onBackPressed()
        assertEquals(CHANGE, route(), "system Back in the frame the change starts does not leave")
        settle()

        awaitUntil { routed.isNotEmpty() }
        assertEquals(listOf("locked"), routed, "the outcome of the change is routed, not dropped by the system Back")
    }

    @Test
    fun lockInTheFrameTheChangeStartsStillRoutesItsOutcome() {
        show { withContext(NonCancellable) { PasswordChange.Locked } }
        fill()
        val submit = clickOf(compose.onNode(hasText(PasswordFormCopy.Change.button) and hasClickAction()).fetchSemanticsNode().config)
        val lock = clickOf(compose.onNodeWithContentDescription(LOCK).fetchSemanticsNode().config)
        submit()
        lock()
        settle()

        awaitUntil { routed.isNotEmpty() }
        assertEquals(listOf("locked"), routed, "the outcome of the change is routed, not dropped by the lock icon")
    }

    @Test
    fun lockLocksOnceTheCheckHasEnded() {
        show { PasswordChange.WrongCurrent }
        fill()
        compose.onNode(hasText(PasswordFormCopy.Change.button) and hasClickAction()).performClick()
        awaitUntil { showing(WRONG_CURRENT_PASSWORD) }

        compose.onNodeWithContentDescription(LOCK).performClick()
        settle()
        assertEquals(HOME, route(), "the lock icon leaves once the check has ended")
        assertEquals(listOf("lock"), routed)
    }

    @Test
    fun backDuringTheChangeStillRoutesTheErase() {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        show {
            // As changeLumioPassword's change does, the work runs to its end even when its caller is cancelled.
            withContext(NonCancellable) {
                started.complete(Unit)
                release.await()
                PasswordChange.Erased
            }
        }
        fill()
        submitAndPressEveryExit(started)

        release.complete(Unit)
        awaitUntil { routed.isNotEmpty() }
        assertEquals(listOf("erased"), routed, "the erase is still routed")
    }

    @Test
    fun backDuringTheCheckKeepsItsErrorAndBackLeavesAfterIt() {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        show {
            withContext(NonCancellable) {
                started.complete(Unit)
                release.await()
                PasswordChange.WrongCurrent
            }
        }
        fill()
        submitAndPressEveryExit(started)

        release.complete(Unit)
        awaitUntil { showing(WRONG_CURRENT_PASSWORD) }
        assertEquals(CHANGE, route())
        assertEquals(true, showing(WRONG_CURRENT_PASSWORD), "the wrong current password is shown")
        assertEquals(emptyList(), routed)

        compose.activity.onBackPressedDispatcher.onBackPressed()
        settle()
        assertEquals(HOME, route(), "Back leaves once the check has ended")
        assertEquals(listOf("back"), routed)
    }

    /** Opens the page above a settings screen. Each exit records its name and returns to that screen. */
    private fun show(onSubmit: suspend () -> PasswordChange) {
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    nav = rememberNavController()
                    val controller = remember { nav }
                    NavHost(navController = controller, startDestination = HOME) {
                        composable(HOME) {}
                        composable(CHANGE) {
                            ChangePasswordSettingsPage(
                                offline = null,
                                onSubmit = { _, _, _ -> onSubmit() },
                                onChanged = { leave("changed") },
                                onLocked = { leave("locked") },
                                onUnavailable = { leave("unavailable") },
                                onErased = { leave("erased") },
                                onBack = { leave("back") },
                                onLock = { leave("lock") },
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

    private fun fill() {
        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].performTextInput("the current password")
        fields[1].performTextInput("Vk8#Rw2!Lq6Zn4Tp9Xb")
        fields[2].performTextInput("Vk8#Rw2!Lq6Zn4Tp9Xb")
    }

    /** Submits, waits until the work runs, then presses the system Back, the top-bar Back and the lock icon; none leaves. */
    private fun submitAndPressEveryExit(started: CompletableDeferred<Unit>) {
        compose.onNode(hasText(PasswordFormCopy.Change.button) and hasClickAction()).performClick()
        awaitUntil { started.isCompleted }
        settle()
        compose.activity.onBackPressedDispatcher.onBackPressed()
        settle()
        assertEquals(CHANGE, route(), "system Back does not leave while the work runs")
        compose.onNodeWithContentDescription(BACK).performClick()
        settle()
        assertEquals(CHANGE, route(), "the top-bar Back does not leave while the work runs")
        compose.onNodeWithContentDescription(LOCK).performClick()
        settle()
        assertEquals(CHANGE, route(), "the lock icon does not leave while the work runs")
        assertEquals(emptyList(), routed)
    }

    private fun clickOf(config: androidx.compose.ui.semantics.SemanticsConfiguration): () -> Boolean =
        checkNotNull(config[SemanticsActions.OnClick].action)

    private fun route(): String? = nav.currentBackStackEntry?.destination?.route

    private fun showing(text: String): Boolean =
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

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
}
