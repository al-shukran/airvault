package app.lumio.ui.asset

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.data.price.ChartFrame
import app.lumio.data.price.PricePoint
import app.lumio.data.price.PriceSeries
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Asset page against the approved Ethereum frame: its elements in the frame's order, one filled Send capsule with Receive as a text action, the range
 * row with the chosen range marked, the "Your ETH" and "Activity" sections, and the frame's own measures. The named exceptions are tested too: a price-only
 * page keeps no holdings or actions, a page that no account can send from has Receive as its capsule, and a coin nobody holds does the same.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1080dp-h2400dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AssetFrameTest {
    @get:Rule
    val compose = createComposeRule()

    private val page = DpSize(360.dp, 780.dp)
    private val logoSizes = mutableListOf<Dp>()
    private var paper = Color.Unspecified
    private var primary = Color.Unspecified
    private var allTaps = 0

    private fun show(
        held: CoinHeld? = HELD,
        priceOnly: Boolean = false,
        senders: Boolean = true,
        range: ChartFrame = ChartFrame.D1,
        priceText: String? = "$4,285.70",
        density: Float = 3f,
        fontScale: Float = 1f,
        name: String = "Ethereum",
    ) {
        logoSizes.clear()
        allTaps = 0
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
                ClearAirTheme {
                    val palette = LocalClearAirPalette.current
                    paper = palette.background
                    primary = palette.primary
                    Box(Modifier.requiredSize(page.width, page.height).background(palette.background)) {
                        Page(held, priceOnly, senders, range, priceText, name)
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    @Composable
    private fun Page(held: CoinHeld?, priceOnly: Boolean, senders: Boolean, range: ChartFrame, priceText: String?, name: String) {
        AssetPage(
            name = name,
            symbol = "ETH",
            icon = { size ->
                logoSizes += size
                Spacer(Modifier.size(size))
            },
            priceText = priceText,
            change = PriceChange(text = "▼ 2.41% · −$105.82 Today", rising = false),
            series = PriceSeries(List(64) { i -> PricePoint(timeMs = i * HOUR_MS, usd = 4_200.0 + (i * 37 % 11) * 12.5 - i * 4.0) }),
            range = range,
            onRange = {},
            watched = true,
            onWatch = {},
            priceOnly = priceOnly,
            held = held,
            onHoldings = {},
            accounts = listOf(CoinAccount("Savings", "Air 1 #0", "0x1020304050607080901011121314151617181920", "4 ETH", onSend = if (senders) ({}) else null, onReceive = {})),
            onBack = {},
            onLock = {},
            onAllActivity = { allTaps++ },
            activity = { Text("No activity yet.") },
        )
    }

    private fun top(matcher: SemanticsMatcher): Float = compose.onNode(matcher).fetchSemanticsNode().boundsInRoot.top / 3f

    private fun boundsOf(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot

    @Test
    fun theElementsAreInTheFramesOrder() {
        show()

        val order = listOf(
            "back" to top(hasContentDescription("Back")),
            "eyebrow" to top(hasText("ETHEREUM · ETH")),
            "price" to top(hasText("4,285", substring = true)),
            "change" to top(hasText("2.41%", substring = true)),
            "chart" to compose.onNodeWithTag(CHART_TAG).fetchSemanticsNode().boundsInRoot.top / 3f,
            "range" to top(hasText("5m")),
            "send" to top(hasText("Send ETH")),
            "your" to top(hasText("YOUR ETH")),
            "held" to top(hasText("22.23 ETH")),
            "activity" to top(hasText("ACTIVITY")),
            "empty" to top(hasText("No activity yet.")),
        )
        assertEquals(order.map { it.first }, order.sortedBy { it.second }.map { it.first }, order.toString())
        assertTrue(top(hasContentDescription("Remove Ethereum from the watchlist")) < top(hasText("ETHEREUM · ETH")))
        assertTrue(top(hasContentDescription("Lock")) < top(hasText("ETHEREUM · ETH")))
        compose.onNodeWithText("Ethereum").assertExists()
        compose.onNodeWithText("All").assertExists()
    }

    @Test
    fun theFrameHasTheMeasuresOfTheApprovedFrame() {
        show()

        // The logo disc is 48 dp with a 28 dp logo, and the holdings row's disc is 36 dp with a 21 dp logo.
        assertEquals(listOf(28.dp, 21.dp), logoSizes.distinct())
        // The chart is 120 dp high with the page gutter at each side.
        val chart = compose.onNodeWithTag(CHART_TAG).fetchSemanticsNode().boundsInRoot
        assertEquals(120f, chart.height / 3f, 0.5f)
        assertEquals(20f, chart.left / 3f, 0.5f)
        assertEquals(340f, chart.right / 3f, 0.5f)
        // The Send capsule is 52 dp high, and the frame puts its top 400.8 dp under the top bar's top.
        val send = compose.onNode(hasText("Send ETH")).fetchSemanticsNode().boundsInRoot
        assertEquals(52f, send.height / 3f, 0.5f)
        assertEquals(400.8f, send.top / 3f, 1f)
        // Send and Receive sit side by side, the capsule first, 18 dp apart less the text action's own 6 dp.
        val receive = boundsOf("Receive")
        assertTrue(receive.left > send.right)
        assertEquals(36f, send.left / 3f, 1f)
    }

    @Test
    fun theSectionsKeepTheFramesTopsAtThePhonesDensity() {
        // At 1.75 px per dp, 2 dp is 3.5 px: a column that rounds each height on its own drifts a few dp by the activity, which the whole-pixel densities hide.
        show(density = 1.75f)
        val send = compose.onNode(hasText("Send ETH")).fetchSemanticsNode().boundsInRoot
        assertEquals(400.8f, send.top / 1.75f, 1f)
        val yours = compose.onNodeWithText("YOUR ETH").fetchSemanticsNode().boundsInRoot
        assertEquals(477.5f, yours.top / 1.75f, 1f)
    }

    /** The distance in dp from the change arrow's right edge to the first digit at [fontScale]; asserts the line starts inside the page's gutter. */
    private fun changeArrowGap(fontScale: Float): Float {
        show(density = 1.75f, fontScale = fontScale)
        val node = compose.onNodeWithTag(CHANGE_TAG, useUnmergedTree = true).fetchSemanticsNode()
        val digit = node.boundsInRoot.left + node.textLayout().getBoundingBox(2).left
        val arrowRight = compose.onNodeWithTag(ARROW_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.right
        assertTrue(node.boundsInRoot.left >= 20f * 1.75f - 1f, "the line starts outside the page's gutter")
        return (digit - arrowRight) / 1.75f
    }

    @Test
    fun theChangeArrowStaysBesideItsWordsAtANormalFontSize() {
        val gap = changeArrowGap(1f)
        assertTrue(gap in 0f..FRAME_ARROW_GAP + 1f, "the arrow is $gap dp from its words")
    }

    @Test
    fun theChangeArrowStaysBesideItsWordsAtALargeFontSize() {
        val gap = changeArrowGap(2f)
        assertTrue(gap <= 2 * FRAME_ARROW_GAP + 1f, "the arrow is $gap dp from its words at font 2.0")
    }

    @Test
    fun receiveIsNotCutOffAtALargeFontSize() {
        show(density = 1.75f, fontScale = 2f)
        val receive = compose.onNode(hasText("Receive"), useUnmergedTree = true).fetchSemanticsNode()
        val layout = receive.textLayout()
        assertTrue(layout.layoutInput.constraints.maxWidth >= layout.multiParagraph.maxIntrinsicWidth, "Receive is given less width than its text, and is cut off")
        assertTrue(receive.boundsInRoot.right <= 360f * 1.75f, "Receive reaches past the page")
    }

    @Test
    fun sendIsTheOneFilledCapsuleAndReceiveIsATextAction() {
        show()

        compose.onAllNodesWithText("Send ETH").assertCountEquals(1)
        compose.onAllNodesWithText("Receive").assertCountEquals(1)
        assertEquals(primary, pixelOf("Send ETH", dx = 10f, dy = 26f))
        assertEquals(paper, pixelOf("Receive", dx = 4f, dy = 24f))
    }

    @Test
    fun theRangeRowMarksTheChosenRange() {
        show(range = ChartFrame.H4)

        val chosen = compose.onAllNodes(SemanticsMatcher("selected tab") { it.config.getOrNull(SemanticsProperties.Selected) == true }).fetchSemanticsNodes()
        assertEquals(1, chosen.size)
        compose.onNode(SemanticsMatcher("selected tab") { it.config.getOrNull(SemanticsProperties.Selected) == true }).assertTextIs("4h")
        for (frame in ChartFrame.entries) compose.onNodeWithText(frame.label).assertExists()
    }

    @Test
    fun aPageWithNoPriceYetShowsTheDashInsteadOfCrashingOnItsEmptyFigures() {
        show(priceText = null)

        compose.onNodeWithText("—", substring = true).assertExists()
        compose.onNodeWithText("ETHEREUM · ETH").assertExists()
    }

    @Test
    fun aPriceOnlyPageKeepsThePriceChartAndRangesAndNothingElse() {
        show(held = null, priceOnly = true)

        compose.onNodeWithTag(CHART_TAG).assertExists()
        compose.onNodeWithText("5m").assertExists()
        for (gone in listOf("Send ETH", "Receive", "YOUR ETH", "ACTIVITY", "All", "22.23 ETH")) compose.onAllNodesWithText(gone).assertCountEquals(0)
    }

    @Test
    fun whenNoAccountCanSendReceiveIsTheCapsuleAndSendIsHidden() {
        show(senders = false)

        compose.onAllNodesWithText("Send ETH").assertCountEquals(0)
        assertEquals(52f, boundsOf("Receive").height / 3f, 0.5f)
        assertEquals(primary, pixelOf("Receive", dx = 10f, dy = 26f))
    }

    @Test
    fun aCoinNobodyHoldsHasReceiveAsTheCapsuleAndNoHoldingsRow() {
        show(held = null)

        compose.onAllNodesWithText("YOUR ETH").assertCountEquals(0)
        assertEquals(primary, pixelOf("Receive", dx = 10f, dy = 26f))
        // A coin that an account can send is still offered as the text action beside it.
        compose.onNodeWithText("Send ETH").assertExists()
        compose.onNodeWithText("ACTIVITY").assertExists()
    }

    @Test
    fun theReceiveActionSitsOneDpAboveTheCapsulesCentreLine() {
        show()

        val send = compose.onNode(hasText("Send ETH")).fetchSemanticsNode().boundsInRoot
        val receive = boundsOf("Receive")
        val lift = ((send.top + send.bottom) - (receive.top + receive.bottom)) / 2f / 3f
        assertEquals(1f, lift, 0.3f, "Receive is $lift dp above the capsule's centre")
    }

    @Test
    fun theAllActionKeepsItsTouchTargetAndTheFramesLine() {
        show()

        val all = compose.onNode(hasText("All").and(hasClickAction()))
        val box = all.fetchSemanticsNode().boundsInRoot
        assertTrue(box.width / 3f >= 48f && box.height / 3f >= 48f, "the target is ${box.width / 3f} x ${box.height / 3f} dp")
        // The row stays the frame's 21 dp line, not the 48 dp target: the activity content starts under the eyebrow's line, 4 dp below it.
        val gap = top(hasText("No activity yet.")) - top(hasText("ACTIVITY"))
        assertTrue(gap < 30f, "the activity row is $gap dp under the eyebrow")
        // A press 2 dp inside the target's top edge, above the 21 dp line the page lays out, reaches the action.
        all.performTouchInput { click(Offset(width / 2f, 6f)) }
        compose.waitForIdle()
        assertEquals(1, allTaps)
    }

    @Test
    fun aLongAmountWrapsInsteadOfClippingAndALongSummaryWrapsWithoutAnEllipsis() {
        val amount = "123,456,789,012,345.123456789012 ETH"
        show(held = CoinHeld(amount = amount, summary = "Savings, Spending, Vault, Travel, Joint and 5 more accounts · 3 chains", value = "$95,271.11"))

        val title = compose.onNode(hasText(amount), useUnmergedTree = true).fetchSemanticsNode()
        assertEquals(amount, title.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text })
        val layout = title.textLayout()
        assertTrue(!layout.didOverflowWidth && !layout.didOverflowHeight, "the amount is clipped")
        val summary = compose.onNode(hasText("Savings", substring = true), useUnmergedTree = true).fetchSemanticsNode().textLayout()
        assertNoEllipsis(summary, "the summary")
        assertTrue(summary.breaksOnlyAtWords(), "the summary breaks inside a word")
    }

    @Test
    fun theSummaryWrapsAtWordBreaksAtAFontOf1Point3() = assertSummaryWraps(1.3f)

    @Test
    fun theSummaryWrapsAtWordBreaksAtAFontOf2Point0() = assertSummaryWraps(2f)

    private fun assertSummaryWraps(fontScale: Float) {
        show(fontScale = fontScale)
        val summary = compose.onNode(hasText("5 accounts", substring = true), useUnmergedTree = true).fetchSemanticsNode().textLayout()
        assertFalse(summary.didOverflowHeight, "the summary is cut at font $fontScale")
        assertNoEllipsis(summary, "the summary at font $fontScale")
        assertTrue(summary.breaksOnlyAtWords(), "the summary breaks inside a word at font $fontScale")
    }

    @Test
    fun aBalanceStaysWithItsUnitAtAFontOf2Point0() {
        show(fontScale = 2f)
        val amount = compose.onNode(hasText("22.23", substring = true), useUnmergedTree = true).fetchSemanticsNode().textLayout()
        assertEquals(1, amount.lineCount, "the balance wraps at font 2.0")
    }

    @Test
    fun theValueMovesUnderTheNamesAtAFontOf2Point0() {
        show(fontScale = 2f)
        val title = compose.onNode(hasText("22.23", substring = true), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val summary = compose.onNode(hasText("5 accounts", substring = true), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val value = compose.onNodeWithText("\$95,271.11", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue(value.top >= summary.bottom - 1f, "the value is not under the summary")
        assertEquals(title.left / 3f, value.left / 3f, 1f, "the value is not start-aligned with the name")
    }

    @Test
    fun aLongNameWrapsInTheTopBarAtAFontOf2Point0() {
        show(fontScale = 2f, name = "Wrapped Wallet Asset Name")
        val title = compose.onNode(hasText("Wrapped Wallet Asset Name"), useUnmergedTree = true).fetchSemanticsNode().textLayout()
        assertFalse(title.didOverflowHeight, "the name is cut in the top bar")
        assertNoEllipsis(title, "the top bar name")
        assertTrue(title.lineCount > 1, "the name does not wrap in the top bar")
        assertTrue(title.breaksOnlyAtWords(), "the top bar name breaks inside a word")
    }

    private fun SemanticsNode.textLayout(): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        return results.single()
    }

    private fun assertNoEllipsis(layout: TextLayoutResult, what: String) {
        assertTrue((0 until layout.lineCount).none { layout.isLineEllipsized(it) }, "$what ends in an ellipsis")
    }

    /** Whether every line of [this] ends at a word break: a space on one side of the break, never a break inside a word. */
    private fun TextLayoutResult.breaksOnlyAtWords(): Boolean {
        val text = layoutInput.text.text
        return (0 until lineCount - 1).all { line ->
            val end = getLineEnd(line)
            text[end - 1].isWhitespace() || text[end].isWhitespace()
        }
    }

    /** The colour of the pixel [dx], [dy] dp inside the top left corner of the node with [text]. */
    private fun pixelOf(text: String, dx: Float, dy: Float): Color {
        val image = compose.onNodeWithText(text).captureToImage().asAndroidBitmap()
        return Color(image.getPixel((dx * 3f).toInt(), (dy * 3f).toInt()))
    }

    private fun SemanticsNodeInteraction.assertTextIs(expected: String) {
        assertEquals(expected, fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text })
    }

    private companion object {
        const val HOUR_MS = 3_600_000L
        val HELD = CoinHeld(amount = "22.23 ETH", summary = "5 accounts · 3 chains", value = "$95,271.11")
    }
}

/** The gap in dp between the change arrow and the first digit at the normal font size, read from the page as built to the frame. */
private const val FRAME_ARROW_GAP = 6f
