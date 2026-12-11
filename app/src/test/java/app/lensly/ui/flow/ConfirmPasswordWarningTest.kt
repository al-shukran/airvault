package app.lensly.ui.flow

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.lensly.ui.gate.eraseWarning
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lensly.ui.theme.CoverTheme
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
}
