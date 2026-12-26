package app.lensly.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.theme.LocalReducedMotion
import app.lensly.ui.theme.LumenTheme
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Reduced motion (the system "Remove animations" setting) stops three motions: the press scale of [pressFeedback], the press scale of
 * [lumioPress] and the slide of the in-app keyboard slot [BottomSlot]. A press still shows, so a pressed control is checked by its size.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReducedMotionComponentsTest {

    @get:Rule
    val compose = createComposeRule()

    private var slotVisible by mutableStateOf(false)

    @Test
    fun pressFeedbackHoldsItsScaleWhenReduced() {
        showPressFeedback(reduced = true)
        val rest = widthInRoot()
        pressAndSettle()
        assertEquals(rest, widthInRoot(), "the press shrank the control while reduced motion is on")
    }

    @Test
    fun pressFeedbackShrinksWithoutReducedMotion() {
        showPressFeedback(reduced = false)
        val rest = widthInRoot()
        pressAndSettle()
        assertTrue(widthInRoot() < rest, "the press did not shrink the control")
    }

    @Test
    fun lumioPressHoldsItsScaleWhenReduced() {
        showLumioPress(reduced = true)
        val rest = widthInRoot()
        pressAndSettle()
        assertEquals(rest, widthInRoot(), "the press snapped the control while reduced motion is on")
    }

    @Test
    fun lumioPressSnapsWithoutReducedMotion() {
        showLumioPress(reduced = false)
        val rest = widthInRoot()
        pressAndSettle()
        assertTrue(widthInRoot() < rest, "the press did not shrink the control")
    }

    @Test
    fun keyboardSlotDoesNotSlideWhenReduced() {
        val (shown, settled) = slotTopsAfterShowing(reduced = true)
        assertEquals(settled, shown, "the keyboard slot slid in while reduced motion is on")
    }

    @Test
    fun keyboardSlotSlidesWithoutReducedMotion() {
        val (shown, settled) = slotTopsAfterShowing(reduced = false)
        assertNotEquals(settled, shown, "the keyboard slot did not slide in")
    }

    @Test
    fun keyboardSlotLeavesAtOnceWhenReduced() {
        assertEquals(0, slotNodesAfterHiding(reduced = true), "the keyboard slot animated out while reduced motion is on")
    }

    @Test
    fun keyboardSlotAnimatesOutWithoutReducedMotion() {
        assertEquals(1, slotNodesAfterHiding(reduced = false), "the keyboard slot did not animate out")
    }

    /** Under the Clear Air look a press shows only as scale, so with the scale held the control must dim. */
    @Test
    fun aClearAirPressDimsWhenReduced() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            LenslyClearTheme {
                CompositionLocalProvider(LocalReducedMotion provides true) {
                    val source = remember { MutableInteractionSource() }
                    Box(Modifier.background(Color.White)) {
                        Box(
                            Modifier.size(PRESS_SIZE).testTag(TAG)
                                .pressFeedback(source, enabled = true)
                                .background(Color.Black)
                                .clickable(interactionSource = source, indication = null) {},
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        val rest = centreRed()
        pressAndSettle()
        assertTrue(centreRed() > rest, "the press did not dim the control")
    }

    private fun centreRed(): Float {
        val pixels = compose.onNodeWithTag(TAG).captureToImage().toPixelMap()
        return pixels[pixels.width / 2, pixels.height / 2].red
    }

    /** How many slot nodes are left a few frames after the shown slot is hidden. */
    private fun slotNodesAfterHiding(reduced: Boolean): Int {
        slotTopsAfterShowing(reduced)
        compose.runOnIdle { slotVisible = false }
        compose.waitForIdle()
        repeat(FRAMES_INTO_EXIT) { compose.mainClock.advanceTimeByFrame() }
        return compose.onAllNodesWithTag(TAG).fetchSemanticsNodes().size
    }

    private fun showPressFeedback(reduced: Boolean) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            LumenTheme {
                CompositionLocalProvider(LocalReducedMotion provides reduced) {
                    val source = remember { MutableInteractionSource() }
                    Box(
                        Modifier.size(PRESS_SIZE).testTag(TAG)
                            .pressFeedback(source, enabled = true)
                            .clickable(interactionSource = source, indication = null) {},
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun showLumioPress(reduced: Boolean) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            LumenTheme {
                CompositionLocalProvider(LocalReducedMotion provides reduced) {
                    Box(Modifier.size(PRESS_SIZE).testTag(TAG).lumioPress(scale = PRESS_SCALE, onClick = {}))
                }
            }
        }
        compose.waitForIdle()
    }

    /** Holds a finger on the control until the press has settled. */
    private fun pressAndSettle() {
        compose.onNodeWithTag(TAG).performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(SETTLE_MS)
    }

    private fun widthInRoot(): Float = compose.onNodeWithTag(TAG).fetchSemanticsNode().boundsInRoot.width

    /** The top edge of the keyboard slot's content, on the first frame after it is shown and once it has settled. */
    private fun slotTopsAfterShowing(reduced: Boolean): Pair<Float, Float> {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            LumenTheme {
                CompositionLocalProvider(LocalReducedMotion provides reduced) {
                    Column(Modifier.fillMaxSize()) {
                        BottomSlot(visible = slotVisible) {
                            Box(Modifier.size(SLOT_SIZE).testTag(TAG))
                        }
                    }
                }
            }
        }
        compose.runOnIdle { slotVisible = true }
        compose.waitForIdle()
        compose.mainClock.advanceTimeByFrame()
        val shown = compose.onNodeWithTag(TAG).fetchSemanticsNode().boundsInRoot.top
        compose.mainClock.advanceTimeBy(SETTLE_MS)
        val settled = compose.onNodeWithTag(TAG).fetchSemanticsNode().boundsInRoot.top
        return shown to settled
    }

    private companion object {
        const val TAG = "motion-target"
        const val PRESS_SCALE = 0.5f
        const val SETTLE_MS = 1_000L
        const val FRAMES_INTO_EXIT = 3
        val PRESS_SIZE: Dp = 100.dp
        val SLOT_SIZE: Dp = 40.dp
    }
}
