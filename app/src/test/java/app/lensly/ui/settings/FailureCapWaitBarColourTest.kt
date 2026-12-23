package app.lensly.ui.settings

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.theme.lenslyClearPalette
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The spark marks a wait that reaches the longest wait chosen, and no other, as the approved frames draw the wait bars. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FailureCapWaitBarColourTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun noBarIsInTheSparkWhenNoWaitShownReachesTheLongestWait() {
        assertEquals(listOf(false, false, false, false, false), sparkBars(FailureCapChoice.ONE_HOUR))
    }

    @Test
    fun theBarsAtTheLongestWaitAreInTheSpark() {
        assertEquals(listOf(false, false, false, true, true), sparkBars(FailureCapChoice.ONE_MINUTE))
    }

    /** Whether each wait bar is filled with the spark under [choice]. */
    private fun sparkBars(choice: FailureCapChoice): List<Boolean> {
        var spark = Color.Unspecified
        compose.setContent {
            LenslyClearTheme {
                spark = lenslyClearPalette().spark
                FailureCapScreen(
                    step = FailureCapStep.Choose,
                    saved = choice,
                    selected = choice,
                    savedErase = 10,
                    selectedErase = null,
                    passwordLength = 0,
                    onSelect = {},
                    onSelectErase = {},
                    onContinue = {},
                    onKey = {},
                    onBackspace = {},
                    onSubmit = {},
                    onBack = {},
                )
            }
        }
        val bars = compose.onAllNodesWithTag(WAIT_BAR_TAG, useUnmergedTree = true)
        return List(bars.fetchSemanticsNodes().size) { index ->
            val pixels = bars[index].captureToImage().toPixelMap()
            pixels[pixels.width / 2, pixels.height / 2] == spark
        }
    }
}
