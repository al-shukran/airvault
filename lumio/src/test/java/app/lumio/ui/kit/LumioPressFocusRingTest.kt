package app.lumio.ui.kit

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isNotFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.requestFocus
import app.lensly.ui.theme.ClearAirTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * A keyboard focus draws a ring on a lumioPress control (#4253). The control's pixels differ once it holds focus. A semantics flag would not show
 * the drawing, so the pixels are compared.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LumioPressFocusRingTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var inputMode: InputModeManager

    /** Sets the content; the keyboard input mode is switched on only when the focus is taken, so the unfocused capture is taken first. */
    private fun setKeyboardContent(content: @Composable () -> Unit) {
        compose.setContent {
            inputMode = LocalInputModeManager.current
            ClearAirTheme { content() }
        }
    }

    /**
     * Captures the control unfocused, then switches to keyboard input and focuses it, as a hardware keyboard does, and captures it again: a drawn
     * ring changes at least one pixel.
     */
    private fun assertFocusDrawsARing() {
        compose.onNode(hasClickAction()).assert(isNotFocused())
        val unfocused = compose.onNode(hasClickAction()).captureToImage().toPixelMap()
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        compose.onNode(hasClickAction()).requestFocus()
        compose.waitForIdle()
        compose.onNode(hasClickAction()).assert(isFocused())
        val focused = compose.onNode(hasClickAction()).captureToImage().toPixelMap()
        val changed = differingPixels(unfocused, focused)
        assertTrue("a keyboard focus drew no ring ($changed pixels changed)", changed > 0)
    }

    @Test
    fun primaryButtonDrawsARingWhenFocused() {
        setKeyboardContent { ClearAirPrimaryButton(text = "Review", onClick = {}) }
        assertFocusDrawsARing()
    }

    @Test
    fun textActionDrawsARingWhenFocused() {
        setKeyboardContent { ClearAirTextAction(text = "Undo", onClick = {}) }
        assertFocusDrawsARing()
    }

    @Test
    fun rowDrawsARingWhenFocused() {
        setKeyboardContent { ClearAirRow(title = "Demo wallet", onClick = {}) }
        assertFocusDrawsARing()
    }

    private fun differingPixels(a: PixelMap, b: PixelMap): Int {
        var count = 0
        for (x in 0 until a.width) for (y in 0 until a.height) if (a[x, y] != b[x, y]) count++
        return count
    }
}
