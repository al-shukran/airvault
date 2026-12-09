package app.lumio.ui.send

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import app.lensly.ui.theme.ClearAirTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Bitcoin Network Fee sheet's place (#2967): it starts 112 dp below the screen's top and runs to the bottom, as the approved frame us-sheet-btc
 * draws it, and on a short screen its closing line is reached by scrolling.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h740dp-xhdpi")
class FeeRateSheetLayoutTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun show(rate: Double) {
        compose.setContent {
            ClearAirTheme {
                SendFeeRateSheet(
                    visible = true,
                    suggestedRate = 2.0,
                    rate = rate,
                    networkFee = "0.00012 BTC",
                    timing = "Usually 10–60 minutes for the first confirmation",
                    onApply = {},
                    onClose = {},
                )
            }
        }
        compose.waitForIdle()
    }

    /** The approved frame us-sheet-btc starts the sheet 112 dp below the screen's top, runs it to the bottom, and sets the title 26 dp below its top edge. */
    @Test
    fun theSheetSpansFromTheFramesTopToTheBottom() {
        show(rate = 2.0)

        val sheet = compose.onNodeWithTag("clearAirSheet").getUnclippedBoundsInRoot()
        assertEquals(112f, sheet.top.value, 0.5f)
        assertEquals(740f, sheet.bottom.value, 0.5f)
        val title = compose.onNodeWithText("Network Fee").getUnclippedBoundsInRoot()
        assertEquals(sheet.top.value + 26f, title.top.value, 0.5f)
    }

    /** On a 360x400 dp screen the sheet is shorter than its content, with a fee warning shown; the closing line is reached by scrolling. */
    @Test
    @Config(qualifiers = "w360dp-h400dp-xhdpi")
    fun theClosingLineIsReachableByScrollingOnAShortScreen() {
        show(rate = 9.0)

        compose.onNodeWithText("The fee rate is more than", substring = true).assertExists()
        compose.onNodeWithText("Changes apply when you close this sheet.").performScrollTo().assertIsDisplayed()
    }
}
