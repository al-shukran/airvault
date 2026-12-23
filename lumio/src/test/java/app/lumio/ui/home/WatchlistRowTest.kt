package app.lumio.ui.home

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextLayoutResult
import app.airvault.core.model.ChainId
import app.lensly.ui.theme.ClearAirPalette
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.data.net.NetworkId
import app.lumio.ui.kit.TEXT_ACTION_ICON_TAG
import app.lumio.watchlist.WatchedAsset
import app.lumio.watchlist.WatchlistSort
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The owner's rules for a watchlist row, on Home at the 360 dp width where they bite: whole names, whole prices, no repeated ticker, and the add. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h4000dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WatchlistRowTest {
    @get:Rule
    val compose = createComposeRule()

    private var added = 0
    private var restored = 0

    private fun home(rows: List<WatchlistRow>?, footnote: String? = null, fontScale: Float = 1f, density: Float? = null) = compose.setContent {
        CompositionLocalProvider(LocalDensity provides Density(density ?: LocalDensity.current.density, fontScale)) {
        ClearAirTheme {
            Column(modifier = Modifier.testTag("home")) {
                HomeScreen(
                    rows = rows,
                    sort = WatchlistSort.MARKET_CAP,
                    testnet = false,
                    footnote = footnote,
                    onSend = {},
                    onReceive = {},
                    onSort = {},
                    onAdd = { added++ },
                    onRestore = { restored++ },
                    onOpen = {},
                )
            }
        }
        }
    }

    private fun row(name: String, ticker: String, price: String = "$1.0000", change: Double = 0.0, index: Int = 0) = WatchlistRow(
        asset = WatchedAsset(NetworkId(ChainId("eip155:1"), testnet = false), contract = "0x$index"),
        name = name,
        ticker = ticker,
        icon = AssetIconSpec.Bitcoin,
        priceUsd = price,
        change24hPct = change,
    )

    private fun SemanticsNodeInteraction.layout(): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
        return results.single()
    }

    @Test
    fun aLongNameWrapsInFullAndIsNeverCut() {
        val name = "Invesco Short Duration US Government Securities Fund"
        home(listOf(row(name, "USTB")))
        val layout = compose.onNodeWithText(name, useUnmergedTree = true).layout()
        assertTrue("the name wraps", layout.lineCount > 1)
        assertFalse("the name is not clipped", layout.hasVisualOverflow)
        assertFalse("the name has no ellipsis", (0 until layout.lineCount).any { layout.isLineEllipsized(it) })
    }

    @Test
    fun theTickerLineIsLeftOutWhenItIsTheName() {
        home(listOf(row("BNB", "BNB"), row("Bitcoin", "BTC", index = 1)))
        compose.onAllNodesWithText("BNB").assertCountEquals(1)
        compose.onAllNodesWithText("BTC").assertCountEquals(1)
    }

    @Test
    fun aPriceWiderThanTheColumnIsNeverCut() {
        val wide = "$1,108,420.35"
        home(listOf(row("Bitcoin", "BTC", price = wide, change = 1.82), row("Tether", "USDT", price = "$0.9990", index = 1)))
        val price = compose.onNodeWithText(wide, useUnmergedTree = true).layout()
        assertEquals("the price stays on one line", 1, price.lineCount)
        assertFalse("the price is not cut", price.multiParagraph.didExceedMaxLines)
        assertTrue("the price fits its box", price.getLineRight(0) <= price.size.width + 0.5f)
    }

    @Test
    fun theChangeLineCarriesItsArrowOnlyWhenThePriceMoved() {
        home(listOf(row("Bitcoin", "BTC", change = 3.36), row("Ethereum", "ETH", change = -2.41, index = 1), row("BlackRock", "BUIDL", change = 0.0, index = 2)))
        compose.onNodeWithText("▲ 3.36%").fetchSemanticsNode()
        compose.onNodeWithText("▼ 2.41%").fetchSemanticsNode()
        compose.onNodeWithText("0.00%").fetchSemanticsNode()
    }

    @Test
    fun aRiseIsGainGreenAFallIsTheKitsRedAndNoChangeIsGrey() {
        var colours: List<Color> = emptyList()
        var palette: ClearAirPalette? = null
        compose.setContent {
            ClearAirTheme {
                palette = LocalClearAirPalette.current
                colours = ChangeTone.entries.map { changeColor(it) }
            }
        }
        compose.waitForIdle()
        val p = checkNotNull(palette)
        assertEquals(listOf(p.gain, p.rose, p.ink2), colours)
    }

    @Test
    fun anEmptyWatchlistSaysSoAndRestoresTheTopCoins() {
        home(emptyList())
        compose.onNodeWithText("Your Watchlist Is Empty").fetchSemanticsNode()
        compose.onNodeWithText("Add to Watchlist").performClick()
        compose.onNodeWithText("Restore Top Coins").performClick()
        assertEquals(1, added)
        assertEquals(1, restored)
    }

    @Test
    fun aWatchlistNotYetReadShowsNeitherTheEmptyStateNorTheHeader() {
        home(null)
        compose.onNodeWithText("Send").fetchSemanticsNode()
        compose.onAllNodesWithText("Your Watchlist Is Empty").assertCountEquals(0)
        compose.onAllNodesWithText("WATCHLIST · 0").assertCountEquals(0)
    }

    @Test
    fun theHeaderAddAndTheDashedRowBothOpenTheAdd() {
        home(listOf(row("Bitcoin", "BTC")))
        compose.onNodeWithText("Add").performClick()
        compose.onNodeWithText("Add to Watchlist").performClick()
        assertEquals(2, added)
    }

    @Test
    fun aHyphenInANameLetsTheLineBreakAfterIt() {
        home(listOf(row("Ondo Short-Term U.S. Government Bond Fund", "OUSG")))
        val layout = compose.onNodeWithText("Ondo", substring = true, useUnmergedTree = true).layout()
        val text = layout.layoutInput.text.text
        val first = text.substring(layout.getLineStart(0), layout.getLineEnd(0)).replace("\u200B", "").trim()
        assertEquals("the first line ends after the hyphen, as the mock's does", "Ondo Short-", first)
    }

    @Test
    fun sendIsSetInTheCapsuleLabelSize() {
        home(null)
        assertEquals(15.5.sp, compose.onNodeWithText("Send", useUnmergedTree = true).layout().layoutInput.style.fontSize)
    }

    @Test
    fun theFootnoteKeepsThirtyTwoDpBelowIt() {
        val footnote = "Prices from CoinGecko at 12:30, change over 24 hours."
        home(listOf(row("Bitcoin", "BTC")), footnote = footnote)
        val below = compose.onNodeWithTag("home").getUnclippedBoundsInRoot().bottom - compose.onNodeWithText(footnote).getUnclippedBoundsInRoot().bottom
        assertEquals("the space under the footnote, as the mock's end frame has it", 32f, below.value, 0.5f)
    }

    @Test
    fun theEmptyStateActionsStartNineteenDpUnderItsText() {
        home(emptyList())
        val body = compose.onNodeWithText("Add any coin, token or fund", substring = true).getUnclippedBoundsInRoot()
        // The label, not the action: the action's press area reaches 3 dp above its drawn 45 dp.
        val add = compose.onNodeWithText("Add to Watchlist", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals("the space between the body and the middle of the first action", 19f + 45f / 2, ((add.top + add.bottom) / 2 - body.bottom).value, 0.5f)
    }

    @Test
    fun theChartIsCentredOnTheRowsTwoLines() {
        home(listOf(row("Bitcoin", "BTC")))
        val name = compose.onNodeWithText("Bitcoin", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val ticker = compose.onNodeWithText("BTC", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val chart = compose.onNodeWithTag(CHART_TAG, useUnmergedTree = true).getUnclippedBoundsInRoot()
        val lines = (name.top + ticker.bottom) / 2
        val centre = (chart.top + chart.bottom) / 2
        assertEquals("the chart's centre is the row's centre, as the mock's is, not above it", lines.value, centre.value, 0.6f)
    }

    @Config(qualifiers = "w630dp-h4000dp")
    @Test
    fun theWatchlistStartsOnItsDesignAtThePhonesDensity() {
        // Send's band is 74 dp and the header 43 dp, so the first row starts at 117 dp and its centre is 148 dp. At 1.75 px a dp a header that
        // rounds its own height starts the row 0.6 dp lower.
        home(listOf(row("Bitcoin", "BTC")), density = 1.75f)
        val chart = compose.onNodeWithTag(CHART_TAG, useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals("the first row's centre", 148f, ((chart.top + chart.bottom) / 2).value, 0.3f)
    }

    @Test
    fun theEmptyStatePlusSitsOneDpLowerThanTheKitCentresIt() {
        home(emptyList())
        val label = compose.onNodeWithText("Add to Watchlist", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val plus = compose.onNode(hasTestTag(TEXT_ACTION_ICON_TAG) and hasAnySibling(hasText("Add to Watchlist")), useUnmergedTree = true).getUnclippedBoundsInRoot()
        val drop = (plus.top + plus.bottom) / 2 - (label.top + label.bottom) / 2
        assertEquals("the plus sits 1 dp lower than the label's centre, as the mock's empty frame has it", 1f, drop.value, 0.4f)
    }

    /**
     * Home at the mock's 411 dp at [density] px a dp, which a test changes to draw the same Home at another density. The names and the empty state's title
     * wrap the same at 1 and at 1.75 px a dp at this width; at 360 dp the title takes two lines at one and one at the other.
     */
    private fun homeAt(density: MutableFloatState, rows: List<WatchlistRow>, footnote: String? = null) = compose.setContent {
        CompositionLocalProvider(LocalDensity provides Density(density.floatValue)) {
            ClearAirTheme {
                Column(modifier = Modifier.requiredWidth(411.dp)) {
                    HomeScreen(rows, WatchlistSort.MARKET_CAP, false, footnote, {}, {}, {}, {}, {}, {})
                }
            }
        }
    }

    /** The middle of [interaction] in dp from the top, as drawn at [density]. */
    private fun middle(interaction: SemanticsNodeInteraction, density: Float) = interaction.fetchSemanticsNode().boundsInRoot.center.y / density

    /** Where [parts] sit at 1 px a dp, the mock's own scale, and at the phone's 1.75, in dp. */
    private fun atOneAndThePhones(density: MutableFloatState, parts: () -> List<SemanticsNodeInteraction>): Pair<List<Float>, List<Float>> {
        val one = parts().map { middle(it, 1f) }
        density.floatValue = 1.75f
        compose.waitForIdle()
        return one to parts().map { middle(it, 1.75f) }
    }

    @Config(qualifiers = "w720dp-h4000dp")
    @Test
    fun longNamesAndTheFootnoteStayOnTheirDesignAtThePhonesDensity() {
        // A three-line name over its ticker is 93 dp, 162.75 px at 1.75 px a dp. A row as tall as its rounded lines is 163 px and puts each row under it 0.14 dp
        // lower, and a footnote as tall as its rounded lines another half pixel, so after eight such rows the footnote sits more than 1 dp low.
        val names = listOf(
            "Spiko Amundi Overnight Swap Fund", "BlackRock USD Institutional Digital Liquidity Fund", "Janus Henderson Anemoy AAA CLO Fund",
            "Ondo Short-Term U.S. Government Bond Fund", "Tradable APAC Diversified Financial Fund",
        )
        val rows = List(8) { row(names[it % names.size], "T$it", index = it) }
        val footnote = "Prices from CoinGecko at 12:30, change over 24 hours."
        val density = mutableFloatStateOf(1f)
        homeAt(density, rows, footnote)
        val (one, phone) = atOneAndThePhones(density) {
            listOf(compose.onAllNodesWithTag(CHART_TAG, useUnmergedTree = true)[7], compose.onNodeWithText(footnote, useUnmergedTree = true))
        }
        listOf("the last row", "the footnote").forEachIndexed { index, part -> assertEquals(part, one[index], phone[index], 0.6f) }
    }

    @Config(qualifiers = "w720dp-h4000dp")
    @Test
    fun theEmptyStateStaysOnItsDesignAtThePhonesDensity() {
        // The parts of the empty state each round to whole pixels at 1.75 px a dp; stacked one under another they put Restore Top Coins 1 dp low.
        val density = mutableFloatStateOf(1f)
        homeAt(density, emptyList())
        val (one, phone) = atOneAndThePhones(density) { listOf(compose.onNodeWithText("Restore Top Coins", useUnmergedTree = true)) }
        assertEquals("Restore Top Coins", one.single(), phone.single(), 0.5f)
    }

    /** Send, the header's words and a row's change must be whole, on one line, at large text: Send's capsule grows, and the others are moved a fraction of a dp to sit where the mock's do. */
    private fun assertHeaderAndChangeWholeAt(fontScale: Float) {
        home(listOf(row("Bitcoin", "BTC", change = 3.36)), fontScale = fontScale)
        for (text in listOf("Send", "Market Cap", "Add", "▲ 3.36%")) {
            val layout = compose.onNodeWithText(text, useUnmergedTree = true).layout()
            assertEquals("$text stays on one line at $fontScale", 1, layout.lineCount)
            assertFalse("$text is not cut at $fontScale", layout.multiParagraph.didExceedMaxLines)
            assertTrue("$text starts inside its box at $fontScale", layout.getLineLeft(0) >= -0.5f)
            assertTrue("$text ends inside its box at $fontScale", layout.getLineRight(0) <= layout.layoutInput.constraints.maxWidth + 0.5f)
        }
    }

    @Test
    fun theHeaderActionsAndTheChangeStayWholeAtLargeText() = assertHeaderAndChangeWholeAt(1.3f)

    @Test
    fun theHeaderActionsAndTheChangeStayWholeAtTheLargestText() = assertHeaderAndChangeWholeAt(2.0f)

    @Test
    fun aLargeNameStacksEachRowsPriceAndChangeUnderItsTickerAndKeepsTheChartAtTheEnd() {
        home(listOf(row("Bitcoin", "BTC", price = "\$108,420.35", change = 1.82)), fontScale = 2f)
        val name = compose.onNodeWithText("Bitcoin", useUnmergedTree = true)
        assertEquals("the name stays whole at large text", 1, name.layout().lineCount)
        val nameBox = name.getUnclippedBoundsInRoot()
        val ticker = compose.onNodeWithText("BTC", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val price = compose.onNodeWithText("\$108,420.35", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val change = compose.onNodeWithText("▲ 1.82%", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val chart = compose.onNodeWithTag(CHART_TAG, useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue("the price sits under the ticker", price.top >= ticker.bottom - 0.5.dp)
        assertEquals("the price starts where the name does", nameBox.left.value, price.left.value, 0.5f)
        assertTrue("the change sits under the price", change.top >= price.bottom - 0.5.dp)
        assertTrue("the chart stays at the end of the row, past the name", chart.left > nameBox.right)
        assertEquals(
            "the chart is centred on the row's stacked lines",
            ((nameBox.top + change.bottom) / 2).value,
            ((chart.top + chart.bottom) / 2).value,
            1f,
        )
    }

    @Test
    fun aLargeLabelMovesTheHeaderActionsToASecondLineAtTheEnd() {
        home(listOf(row("Bitcoin", "BTC")), fontScale = 2f)
        val label = compose.onNodeWithText("WATCHLIST · 1", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val sort = compose.onNodeWithText("Market Cap", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val add = compose.onNodeWithText("Add", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue("the actions sit under the label, not beside it", sort.top >= label.bottom - 0.5.dp)
        assertEquals("the add action ends at the gutter", 340f, add.right.value, 1f)
    }

    @Test
    fun aRowKeepsItsPriceBesideItsNameAtTheDesignSize() {
        home(listOf(row("Bitcoin", "BTC", price = "\$108,420.35", change = 1.82)))
        val name = compose.onNodeWithText("Bitcoin", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val price = compose.onNodeWithText("\$108,420.35", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue("the price stays beside the name at the design size", price.left > name.right)
    }

    @Test
    fun theHeaderKeepsItsLabelBesideItsActionsAtTheDesignSize() {
        home(listOf(row("Bitcoin", "BTC")))
        val label = compose.onNodeWithText("WATCHLIST · 1", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val sort = compose.onNodeWithText("Market Cap", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue("the label and the sort action share a line at the design size", sort.top < label.bottom)
    }
}
