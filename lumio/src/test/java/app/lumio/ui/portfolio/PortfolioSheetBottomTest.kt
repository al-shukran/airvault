package app.lumio.ui.portfolio

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.portfolio.PortfolioFilter
import app.lumio.portfolio.SentencePicker
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.screenshot.sampleHoldings
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Each Portfolio sheet ends under its last row as its frame draws it: 65 dp from the chain sheet's last row to the screen's bottom edge (p2-05), and 67 dp
 * from the grouping sheet's (p2-06). With one space for both, the chain sheet's rows sat a dp high and the grouping sheet's a dp low.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp-mdpi")
// At 1.75 px a dp the test draws the sheet in a 630 x 1295 px root, the frame's 360 x 740 dp.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PortfolioSheetBottomTest {
    @get:Rule
    val compose = createComposeRule()

    private fun spaceUnderTheLastRow(picker: SentencePicker): Float {
        compose.setContent {
            ClearAirTheme {
                PortfolioSheet(
                    picker = picker,
                    onClose = {},
                    holdings = sampleHoldings(),
                    filter = PortfolioFilter(),
                    onFilter = {},
                    accounts = emptyMap(),
                    showBalance = true,
                    familyIcon = { AssetIconSpec.Letter("C") },
                )
            }
        }
        compose.waitForIdle()
        val rows = compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)).fetchSemanticsNodes()
        return compose.onRoot().getBoundsInRoot().bottom.value - rows.maxOf { it.boundsInRoot.bottom }
    }

    @Test
    fun theChainSheetEnds65DpUnderItsLastRow() = assertEquals(65f, spaceUnderTheLastRow(SentencePicker.CHAIN), 0.01f)

    @Test
    fun theGroupingSheetEnds67DpUnderItsLastRow() = assertEquals(67f, spaceUnderTheLastRow(SentencePicker.GROUPING), 0.01f)

    /**
     * At 1.75 px a dp the chain sheet's first row is as far over the screen's bottom edge as at 1 px a dp, within half a dp. The sheet is anchored at the bottom,
     * and five 62 dp rows of 108.5 px each drawn as 109 px made it 2 dp taller, which lifted its title and its rows.
     */
    @Test
    @Config(qualifiers = "w630dp-h1295dp-mdpi")
    fun theChainSheetsRowsHoldTheirPlaceAtAFractionalDensity() {
        val density = mutableFloatStateOf(1f)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density.floatValue)) {
                ClearAirTheme {
                    PortfolioSheet(
                        picker = SentencePicker.CHAIN,
                        onClose = {},
                        holdings = sampleHoldings(),
                        filter = PortfolioFilter(),
                        onFilter = {},
                        accounts = emptyMap(),
                        showBalance = true,
                        familyIcon = { AssetIconSpec.Letter("C") },
                    )
                }
            }
        }
        fun overTheBottom(scale: Float): Float {
            compose.runOnIdle { density.floatValue = scale }
            compose.waitForIdle()
            val bottom = compose.onRoot().getBoundsInRoot().bottom.value
            return (bottom - compose.onNodeWithText("All Chains").fetchSemanticsNode().boundsInRoot.top) / scale
        }
        // The root is 1295 px tall, so at 1 px a dp the sheet sits over 1295 dp and at 1.75 over 740 dp: the distance to the bottom is what is compared.
        val frame = overTheBottom(1f)

        assertEquals(frame, overTheBottom(1.75f), 0.5f)
    }
}
