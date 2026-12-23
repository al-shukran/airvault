package app.lensly.ui.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import app.lensly.ui.camera.EntryGesture
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lensly.ui.theme.LocalReducedMotion
import app.lensly.ui.theme.LumenTheme
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The gesture demo loops while reduced motion is off, and shows its still frame while it is on (WCAG 2.2.2). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
class GestureDemoMotionTest {

    @get:Rule
    val compose = createComposeRule()

    private val gesture = EntryGesture.DOUBLE_TAP_HOLD

    @Test
    fun theDemoLoopsWhenReducedMotionIsOff() {
        showDemo(reduced = false)

        assertTrue(changedPixelsAfterAWhile() > 0, "the demo did not move")
    }

    @Test
    fun theDemoStandsStillWhenReducedMotionIsOn() {
        showDemo(reduced = true)

        assertEquals(0, changedPixelsAfterAWhile(), "the demo moved while reduced motion is on")
    }

    private fun showDemo(reduced: Boolean) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            LumenTheme {
                CompositionLocalProvider(LocalReducedMotion provides reduced) {
                    GestureDemo(gesture = gesture, modifier = Modifier)
                }
            }
        }
        // The demo starts its loop once it is laid out and on screen, one frame after composition.
        compose.mainClock.advanceTimeBy(100)
    }

    /** Counts the pixels that differ between the demo now and 700 ms later; the finger moves across the frame in that time. */
    private fun changedPixelsAfterAWhile(): Int {
        val first = demoPixels()
        compose.mainClock.advanceTimeBy(700)
        val second = demoPixels()
        return (0 until first.width).sumOf { x -> (0 until first.height).count { y -> first[x, y] != second[x, y] } }
    }

    private fun demoPixels(): PixelMap = compose.onNodeWithTag("gesture-demo-${gesture.storedId}").captureToImage().toPixelMap()
}
