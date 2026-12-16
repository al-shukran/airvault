package app.lumio.ui.kit

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import app.lensly.ui.theme.ClearAirTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** A keyboard user focuses a Clear Air control that is built on lumioPress, then presses Enter: its click runs once (#4106). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ClearAirKeyboardActivationTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun primaryButtonActivatesOnEnter() {
        var taps = 0
        compose.setContent { ClearAirTheme { ClearAirPrimaryButton(text = "Review", onClick = { taps++ }) } }
        compose.onNode(hasClickAction()).requestFocus()
        compose.onNode(hasClickAction()).performKeyInput { pressKey(Key.Enter) }
        assertEquals(1, taps)
    }

    @Test
    fun textActionActivatesOnEnter() {
        var taps = 0
        compose.setContent { ClearAirTheme { ClearAirTextAction(text = "Undo", onClick = { taps++ }) } }
        compose.onNode(hasClickAction()).requestFocus()
        compose.onNode(hasClickAction()).performKeyInput { pressKey(Key.Enter) }
        assertEquals(1, taps)
    }

    @Test
    fun rowActivatesOnEnter() {
        var taps = 0
        compose.setContent { ClearAirTheme { ClearAirRow(title = "Demo wallet", onClick = { taps++ }) } }
        compose.onNode(hasClickAction()).requestFocus()
        compose.onNode(hasClickAction()).performKeyInput { pressKey(Key.Enter) }
        assertEquals(1, taps)
    }
}
