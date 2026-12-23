package app.lumio.ui.portfolio

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import app.lumio.ui.kit.TESTNET_HATCH_TAG
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.portfolio.PortfolioFilter
import app.lumio.ui.screenshot.PortfolioEmpty
import app.lumio.ui.screenshot.PortfolioSample
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * At 1.75 px per dp the Portfolio's blocks sit where they sit at 1 px per dp, within half a dp: the frames are 1 px per dp, and each block that rounds its
 * own half pixel up (the hero's 66 dp, the change line's 17, a padding of 14) moved everything under it, 2.6 dp by the first row and 1.6 dp by the empty
 * side's Receive capsule. The page is drawn at both densities in the frame's 360 dp width, and each text's top is compared in dp.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w720dp-h1600dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PortfolioDensityTest {
    @get:Rule
    val compose = createComposeRule()

    private fun drift(texts: List<String>, content: @Composable () -> Unit): Map<String, Float> {
        val density = mutableFloatStateOf(1f)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density.floatValue)) {
                ClearAirTheme { Box(Modifier.requiredSize(360.dp, 740.dp)) { content() } }
            }
        }
        fun tops(scale: Float): Map<String, Float> {
            compose.runOnIdle { density.floatValue = scale }
            compose.waitForIdle()
            return texts.associateWith { text ->
                val node = compose.onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes().first()
                node.layoutInfo.coordinates.positionInRoot().y / scale
            }
        }
        val frame = tops(1f)
        val fractional = tops(1.75f)
        return texts.associateWith { fractional.getValue(it) - frame.getValue(it) }
    }

    @Test
    fun theBalancesSitWithinHalfADpOfTheFrameAtAFractionalDensity() {
        val drift = drift(listOf("Today", "Showing", "Ethereum", "WETH", "ACTIVITY")) { PortfolioSample(PortfolioFilter()) }

        drift.forEach { (text, dp) -> assertEquals("'$text' at 1.75 px per dp, in dp from its place at 1", 0f, dp, 0.5f) }
    }

    @Test
    fun theEmptySideSitsWithinHalfADpOfTheFrameAtAFractionalDensity() {
        val drift = drift(listOf("Nothing on", "has no mainnet", "TESTNET", "Receive on")) { PortfolioEmpty() }

        drift.forEach { (text, dp) -> assertEquals("'$text' at 1.75 px per dp, in dp from its place at 1", 0f, dp, 0.5f) }
    }

    /**
     * The other side's card is the frame's box: a 1 dp border around the testnet band and a 62 dp row, 88 dp in all, so the band starts at 377 and the Receive
     * capsule at 488 (p1-25). Drawn over its border and in a 65 dp row, the band sat a dp high and the capsule a dp low.
     */
    @Test
    fun theReceiveCapsuleSits111DpUnderTheTestnetBandAtTheFramesDensity() {
        compose.setContent { ClearAirTheme { Box(Modifier.requiredSize(360.dp, 740.dp)) { PortfolioEmpty() } } }

        val band = compose.onNodeWithTag(TESTNET_HATCH_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
        val capsule = compose.onNodeWithText("Receive on Mainnet").fetchSemanticsNode().boundsInRoot.top

        assertEquals(111f, capsule - band, 0.01f)
    }
}
