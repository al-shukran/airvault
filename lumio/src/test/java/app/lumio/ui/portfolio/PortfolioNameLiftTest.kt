package app.lumio.ui.portfolio

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.ui.kit.ClearAirRow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A Portfolio row's name is lifted by the Portfolio's title lift (1 dp), which at two pixels per dp moves it two pixels up its line box. The approved frames
 * need that lift: the name's ink sits 1.25 dp low at density 2 without it. The test sets the lift on a name in a row and reads where the name is drawn before
 * and after, so it fails while the row ignores the lift.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp-mdpi")
class PortfolioNameLiftTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theLiftMovesTheNameUpOneDipAtTwoPixelsPerDp() {
        val lift = mutableStateOf(0.dp)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f)) {
                ClearAirTheme {
                    ClearAirRow(
                        title = "Ethereum",
                        description = "22.23 ETH · 3 chains",
                        lineBox = true,
                        titleLift = lift.value,
                        modifier = Modifier.testTag(ROW),
                    )
                }
            }
        }
        val before = compose.onNodeWithText("Ethereum").fetchSemanticsNode().positionInRoot.y

        compose.runOnIdle { lift.value = 1.dp }
        compose.waitForIdle()
        val after = compose.onNodeWithText("Ethereum").fetchSemanticsNode().positionInRoot.y

        assertEquals("the name moves 2 px up at density 2", 2f, before - after, 0.01f)
    }

    private companion object {
        const val ROW = "portfolio-name-row"
    }
}
