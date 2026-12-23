package app.lumio.ui.portfolio

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.portfolio.PortfolioFilter
import app.lumio.ui.home.CHAIN_DOTS_TAG
import app.lumio.ui.screenshot.PortfolioSample
import app.lumio.ui.screenshot.SAMPLE_NOW_MS
import app.lumio.ui.screenshot.sampleStaleHoldings
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A Portfolio row's description stays on its line in the frame's 360 dp, and its chain dots follow its last word. The stale prices once set "▲ 1.82% · as
 * of 09:41" beside the value, which squeezed Bitcoin's "0.2104 BTC · 2 accounts" onto two lines; at font 1.3 a description broke between a count and its
 * word, and the dots stayed beside the first line, far from the word they follow.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PortfolioDescriptionLineTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(fontScale: Float, content: @Composable () -> Unit) = compose.setContent {
        CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
            ClearAirTheme { Box(Modifier.requiredSize(360.dp, 740.dp)) { content() } }
        }
    }

    /** The one description that starts with [start]; the word joiner that keeps an amount with its coin (#1795) is left out of the match. */
    private fun description(start: String): SemanticsNode = compose.onAllNodes(
        SemanticsMatcher("a description starting with $start") { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text.filterNot { it.code == 0x2060 }.startsWith(start) } == true
        },
        useUnmergedTree = true,
    ).fetchSemanticsNodes().single()

    private fun SemanticsNode.layout(): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        return results.single()
    }

    @Test
    fun everyDescriptionOfTheStalePricesKeepsItsLineAtFont1() {
        show(fontScale = 1f) { PortfolioSample(PortfolioFilter(), sampleStaleHoldings(), nowMs = SAMPLE_NOW_MS) }

        for (start in DESCRIPTIONS) {
            assertEquals("'$start…' lays out on one line at font 1.0, 360 dp", 1, description(start).layout().lineCount)
        }
    }

    @Test
    fun theChainDotsFollowTheDescriptionsLastWordAtFont13() {
        show(fontScale = 1.3f) { PortfolioSample(PortfolioFilter()) }

        val dots = compose.onAllNodesWithTag(CHAIN_DOTS_TAG, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }
        for (start in MERGED) {
            val node = description(start)
            val layout = node.layout()
            val last = layout.layoutInput.text.text.trimEnd('⁠', '�').lastIndex
            val glyph = layout.getBoundingBox(last).translate(node.layoutInfo.coordinates.positionInRoot())
            val near = dots.minBy { abs(it.left - glyph.right) + abs(it.center.y - glyph.center.y) }
            assertEquals("'$start…': the dots' left edge from the last glyph, in dp", glyph.right, near.left, 4f)
            assertTrue("'$start…': the dots sit on the last word's line", near.center.y in glyph.top..glyph.bottom)
        }
    }

    private companion object {
        /** The start of each listed row's description: ETH on three chains, Bitcoin in two accounts, USD Coin on two chains, Solana and WETH. */
        val DESCRIPTIONS = listOf("22.23 ETH", "0.2104 BTC", "20,100 USDC", "31.5 SOL", "0.85 WETH")

        /** The rows whose description the chain dots follow. */
        val MERGED = listOf("22.23 ETH", "20,100 USDC")
    }
}
