package app.lumio.ui.explore

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.settings.ProviderRow
import app.lumio.ui.settings.ProviderStatus
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Explore keeps its text whole at a large font (#1794). A section heading's row was a fixed 14 dp, so at a font of 2 its text ran past the row and into the
 * rows under it: each heading's text must end above the first row of its section. A provider's description is squeezed beside its status at a font of 2, so
 * it must sit under the status there, and stay beside it at 130%.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h1400dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExploreLargeFontTest {
    @get:Rule
    val compose = createComposeRule()

    private val chainTitles = List(3) { "Chain $it" }

    @Test
    fun theSectionHeadingsEndAboveTheirRowsAtFontTwo() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, fontScale = 2f)) {
                ClearAirTheme {
                    ExploreScreen(
                        chains = chainTitles.map { ChainRow(it, "Layer 1", AssetIconSpec.Bitcoin) },
                        networks = chainTitles.size,
                        providers = emptyList(),
                        providerCount = 0,
                        onChains = {},
                        onProviders = {},
                        onProvider = {},
                        onArticle = {},
                    )
                }
            }
        }

        assertWholeAbove("Chains and L2s", chainTitles.first())
        assertWholeAbove("Learn AirVault", LearnArticles.ALL.first().title)
    }

    @Test
    fun theProviderDescriptionGoesUnderItsStatusAtFontTwo() {
        val (status, description) = blockscoutStatusAndDescription(fontScale = 2f)
        assertTrue(description.top >= status.bottom, "the Blockscout description is at ${description.top} px, beside its status that ends at ${status.bottom} px")
    }

    @Test
    fun theProviderDescriptionStaysBesideItsStatusAtFontOneThirty() {
        val (status, description) = blockscoutStatusAndDescription(fontScale = 1.3f)
        assertTrue(description.top < status.bottom, "the Blockscout description is at ${description.top} px, under its status that ends at ${status.bottom} px")
    }

    /** The bounds of the Blockscout status word and of its description on Explore at [fontScale]. */
    private fun blockscoutStatusAndDescription(fontScale: Float): Pair<Rect, Rect> {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, fontScale = fontScale)) {
                ClearAirTheme {
                    ExploreScreen(
                        chains = emptyList(),
                        networks = 0,
                        providers = listOf(ProviderRow("blockscout", true, true, null, ProviderStatus.Ready)),
                        providerCount = 1,
                        onChains = {},
                        onProviders = {},
                        onProvider = {},
                        onArticle = {},
                    )
                }
            }
        }

        val status = compose.onNodeWithText("Working", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val description = compose.onNodeWithText("· EVM balances and history", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        return status to description
    }

    /** The heading's text is drawn whole in its box, and the box ends above the first row under it. */
    private fun assertWholeAbove(heading: String, nextRow: String) {
        val node = compose.onNodeWithText(heading, ignoreCase = true, useUnmergedTree = true).fetchSemanticsNode()
        val laid = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(laid)
        val text = laid.single()
        val textBottom = text.getLineBottom(text.lineCount - 1)
        assertTrue(textBottom <= node.size.height, "$heading is drawn to ${textBottom} px in a box of ${node.size.height} px, in ${text.lineCount} lines")
        val rowTop = compose.onNodeWithText(nextRow, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
        assertTrue(node.boundsInRoot.bottom <= rowTop, "$heading ends at ${node.boundsInRoot.bottom} px, under its row at ${rowTop} px")
    }
}
