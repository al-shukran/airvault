package app.lumio.ui.kit

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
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
import kotlin.math.abs
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * A keyboard focus draws the spark ring on a lumioPress control (#4253): the focus fill of the Clear Air design system, #F2A14A. The pixels are
 * compared, because a semantics flag would not show the drawing.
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
     * Captures the control unfocused, then switches to keyboard input and focuses it, as a hardware keyboard does, and captures it again. The
     * focus must change pixels to the spark colour.
     */
    private fun assertFocusDrawsASparkRing() {
        compose.onNode(hasClickAction()).assert(isNotFocused())
        val unfocused = compose.onNode(hasClickAction()).captureToImage().toPixelMap()
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        compose.onNode(hasClickAction()).requestFocus()
        compose.waitForIdle()
        compose.onNode(hasClickAction()).assert(isFocused())
        val focused = compose.onNode(hasClickAction()).captureToImage().toPixelMap()
        val spark = sparkPixels(unfocused, focused)
        assertTrue("a keyboard focus drew no spark ring ($spark pixels)", spark > 0)
    }

    @Test
    fun primaryButtonDrawsASparkRingWhenFocused() {
        setKeyboardContent { ClearAirPrimaryButton(text = "Review", onClick = {}) }
        assertFocusDrawsASparkRing()
    }

    @Test
    fun textActionDrawsASparkRingWhenFocused() {
        setKeyboardContent { ClearAirTextAction(text = "Undo", onClick = {}) }
        assertFocusDrawsASparkRing()
    }

    @Test
    fun rowDrawsASparkRingWhenFocused() {
        setKeyboardContent { ClearAirRow(title = "Demo wallet", onClick = {}) }
        assertFocusDrawsASparkRing()
    }

    /** The pixels that the focus changed to the spark colour. */
    private fun sparkPixels(unfocused: PixelMap, focused: PixelMap): Int {
        var count = 0
        for (x in 0 until unfocused.width) for (y in 0 until unfocused.height) {
            if (unfocused[x, y] != focused[x, y] && focused[x, y].isSpark()) count++
        }
        return count
    }

    private fun Color.isSpark(): Boolean =
        abs(red - SPARK.red) < TOLERANCE && abs(green - SPARK.green) < TOLERANCE && abs(blue - SPARK.blue) < TOLERANCE

    private companion object {
        /** The spark of the Clear Air palette, the focus fill of the design system. */
        val SPARK = Color(0xFFF2A14A)
        const val TOLERANCE = 0.01f
    }
}
