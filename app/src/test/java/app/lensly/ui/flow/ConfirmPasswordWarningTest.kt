package app.lensly.ui.flow

import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import app.lensly.ui.gate.REFUSED_ANNOUNCEMENT
import app.lensly.ui.gate.eraseWarning
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lensly.ui.theme.CoverTheme
import app.lensly.ui.wallet.PasswordStep
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The App Password check before a signature says how many tries are left before the erase, and the progress row takes its place while busy. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
class ConfirmPasswordWarningTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theTriesLeftShowUntilThePasswordIsChecked() {
        var busy by mutableStateOf(false)
        compose.setContent {
            CoverTheme {
                ConfirmPasswordScreen(length = 0, busy = busy, onKey = {}, onBackspace = {}, onSubmit = {}, warning = eraseWarning(2))
            }
        }

        compose.onNodeWithText("2 tries left before this vault is erased", useUnmergedTree = true).assertExists()

        busy = true
        compose.waitForIdle()

        compose.onNodeWithText("2 tries left before this vault is erased", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("Checking", useUnmergedTree = true).assertExists()
    }

    /** The notice of a cancelled device check never hides how many tries are left (#4324). */
    @Test
    fun aCancelledDeviceCheckShowsItsNoticeWithTheTriesLeft() {
        compose.setContent {
            CoverTheme {
                ConfirmPasswordScreen(length = 0, busy = false, onKey = {}, onBackspace = {}, onSubmit = {}, warning = eraseWarning(1), cancelled = true)
            }
        }

        compose.onNodeWithText("Screen lock not confirmed. This try counts.", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(
            "1 try left before this vault is erased. Cancelling the screen lock erases it too.",
            useUnmergedTree = true,
        ).assertIsDisplayed()
    }

    @Test
    fun aRefusedTryIsInTheAccessibilityTreeOfTheSignPage() = assertAnnounced {
        ConfirmPasswordScreen(length = 0, busy = false, onKey = {}, onBackspace = {}, onSubmit = {}, refused = true)
    }

    @Test
    fun aRefusedTryIsInTheAccessibilityTreeOfThePasswordStep() = assertAnnounced {
        PasswordStep(
            busy = false,
            length = 0,
            onKey = {},
            onBackspace = {},
            onSubmit = {},
            onBack = {},
            modifier = Modifier,
            title = "Show Secret",
            prompt = "Enter your Application Password.",
            stepCount = 2,
            refused = true,
        )
    }

    /** A screen reader reads the platform's accessibility tree, which leaves out a node with empty bounds. */
    private fun assertAnnounced(page: @Composable () -> Unit) {
        lateinit var view: View
        compose.setContent {
            view = LocalView.current
            CoverTheme(page)
        }
        val id = compose.onNodeWithContentDescription(REFUSED_ANNOUNCEMENT).fetchSemanticsNode().id

        val info = compose.runOnIdle { view.accessibilityNodeProvider.createAccessibilityNodeInfo(id) }

        assertEquals(REFUSED_ANNOUNCEMENT, info?.contentDescription?.toString())
    }
}
