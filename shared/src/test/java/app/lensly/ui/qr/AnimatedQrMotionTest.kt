package app.lensly.ui.qr

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import app.lensly.ui.theme.LocalReducedMotion
import app.lensly.ui.theme.LumenTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * The signing and pairing QR cycles its parts for a scanner. The cycling carries the payload, so it goes on under reduced motion, and the
 * image keeps one label for the whole code instead of naming a new part every frame.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AnimatedQrMotionTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun reducedMotionKeepsThePartsCycling() {
        show(reduced = true)
        advanceFrames(2)
        compose.onNodeWithText("Part 3 of 3", ignoreCase = true).assertExists()
    }

    @Test
    fun withoutReducedMotionThePartsCycle() {
        show(reduced = false)
        advanceFrames(2)
        compose.onNodeWithText("Part 3 of 3", ignoreCase = true).assertExists()
    }

    @Test
    fun theImageKeepsOneLabelWhileThePartsChange() {
        show(reduced = false)
        compose.onNodeWithContentDescription(LABEL).assertExists()
        advanceFrames(1)
        compose.onNodeWithContentDescription(LABEL).assertExists()
    }

    private fun show(reduced: Boolean) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            LumenTheme {
                CompositionLocalProvider(LocalReducedMotion provides reduced) {
                    AnimatedQr(parts = PARTS)
                }
            }
        }
        compose.waitForIdle()
    }

    /**
     * Moves the clock past [frames] frame periods. The part timer fires at each period, and a timer that ends exactly on the target
     * time has not run yet.
     */
    private fun advanceFrames(frames: Int) {
        compose.mainClock.advanceTimeBy(FRAME_MS * frames + 1)
    }

    private companion object {
        const val FRAME_MS = 200L
        const val LABEL = "QR code in 3 parts"
        val PARTS = listOf("signing request, part one", "part two", "part three")
    }
}
