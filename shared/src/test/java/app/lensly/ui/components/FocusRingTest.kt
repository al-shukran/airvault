package app.lensly.ui.components

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.requestFocus
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lensly.ui.theme.LumenTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A keyboard focus on a control with indication null draws its ring: PillButton and ListRow (#4122). */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
class FocusRingTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var inputMode: InputModeManager

    /** Sets the content, then switches to keyboard input, so that requestFocus takes focus as it does with a hardware keyboard. */
    private fun setKeyboardContent(content: @Composable () -> Unit) {
        compose.setContent {
            inputMode = LocalInputModeManager.current
            content()
        }
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
    }

    @Test
    fun pillButtonDrawsItsRingWhenFocused() {
        setKeyboardContent {
            LumenTheme { PillButton(text = "Continue", onClick = {}, modifier = Modifier.testTag(TAG)) }
        }
        compose.onNodeWithTag(TAG).requestFocus()
        compose.onNodeWithTag(TAG).assert(SemanticsMatcher.keyIsDefined(FocusRingShownKey))
    }

    @Test
    fun listRowDrawsItsRingWhenFocused() {
        setKeyboardContent {
            LumenTheme { ListRow(onClick = {}, modifier = Modifier.testTag(TAG)) { Text("Row") } }
        }
        compose.onNodeWithTag(TAG).requestFocus()
        compose.onNodeWithTag(TAG).assert(SemanticsMatcher.keyIsDefined(FocusRingShownKey))
    }

    private companion object {
        const val TAG = "focusable"
    }
}
