package app.lensly.ui.home

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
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

/** The collage's rows drift while reduced motion is off, and stand still while it is on (WCAG 2.2.2). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
class HomeCollageMotionTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theRowsDriftWhenReducedMotionIsOff() {
        showCollage(reduced = false)

        assertTrue(changedPixelsAfterAWhile() > 0, "the collage did not move")
    }

    @Test
    fun theRowsStandStillWhenReducedMotionIsOn() {
        showCollage(reduced = true)

        assertEquals(0, changedPixelsAfterAWhile(), "the collage moved while reduced motion is on")
    }

    private fun showCollage(reduced: Boolean) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            LumenTheme {
                CompositionLocalProvider(LocalReducedMotion provides reduced) {
                    LogoCollageSection(networkCount = 8, tokenCount = 12, onNetworks = {})
                }
            }
        }
        // The logos are composed one frame after the rest of Home.
        compose.mainClock.advanceTimeBy(100)
    }

    /** Counts the pixels that differ between the collage now and 700 ms later; a row moves several logos in that time. */
    private fun changedPixelsAfterAWhile(): Int {
        val first = collagePixels()
        compose.mainClock.advanceTimeBy(700)
        val second = collagePixels()
        return (0 until first.width).sumOf { x -> (0 until first.height).count { y -> first[x, y] != second[x, y] } }
    }

    private fun collagePixels(): PixelMap = compose.onNodeWithTag(HOME_COLLAGE_TAG).captureToImage().toPixelMap()
}
