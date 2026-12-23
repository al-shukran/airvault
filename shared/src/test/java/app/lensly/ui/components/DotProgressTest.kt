package app.lensly.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import app.lensly.ui.theme.LocalReducedMotion
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** The unlock progress dots move while reduced motion is off, and stand still while it is on (WCAG 2.2.2). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DotProgressTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theDotsMoveWhenReducedMotionIsOff() {
        showDots(reduced = false)

        assertTrue(changedPixelsAfterAWhile() > 0, "the dots did not move")
    }

    @Test
    fun theDotsStandStillWhenReducedMotionIsOn() {
        showDots(reduced = true)

        assertEquals(0, changedPixelsAfterAWhile(), "the dots moved while reduced motion is on")
    }

    private fun showDots(reduced: Boolean) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalReducedMotion provides reduced) {
                Box { DotProgress(description = "Unlocking") }
            }
        }
    }

    /** Counts the pixels that differ between the dots now and the dots 700 ms later; the highlight crosses several dots in that time. */
    private fun changedPixelsAfterAWhile(): Int {
        val first = dotPixels()
        compose.mainClock.advanceTimeBy(700)
        val second = dotPixels()
        return (0 until first.width).sumOf { x -> (0 until first.height).count { y -> first[x, y] != second[x, y] } }
    }

    private fun dotPixels(): PixelMap = compose.onNodeWithContentDescription("Unlocking").captureToImage().toPixelMap()
}
