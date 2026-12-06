package app.lumio.ui.receive

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.receive.ReceiveAccount
import app.lumio.receive.ReceiveAnswers
import app.lumio.receive.ReceiveCoin
import app.lumio.receive.ReceiveNetwork
import app.lumio.ui.home.AssetIconSpec
import kotlin.math.abs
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
 * The header of a Receive step at large text (#1744). The label is one line while all of it fits beside the back arrow. Otherwise "step 3 of 3" moves
 * to a line of its own without the dot, and the back arrow is centred on the label's first line. TalkBack reads the same label in both forms.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp-port-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReceiveStepHeaderTest {
    @get:Rule
    val compose = createComposeRule()

    private val pulsar = ReceiveAccount(name = "PulsarNova", label = "Trading", group = "DeFi", address = "0x1020304050607080901122b", index = 5)
    private val felix = ReceiveAccount(name = "FelixStone", label = "Savings", group = "Core", address = "0x1020304050607080901122c", index = 0)
    private val ethereum = ReceiveNetwork(name = "Ethereum", icon = AssetIconSpec.Letter("E"), accounts = listOf(pulsar))
    private val base = ReceiveNetwork(name = "Base L2 on Ethereum", icon = AssetIconSpec.Letter("B"), accounts = listOf(pulsar, felix), label = "Base")
    private val algoTestnet = ReceiveNetwork(name = "Algorand Testnet", icon = AssetIconSpec.Letter("A"), accounts = listOf(pulsar, felix))
    private val algoMainnet = ReceiveNetwork(name = "Algorand Mainnet", icon = AssetIconSpec.Letter("A"), accounts = listOf(pulsar))
    private val algo = ReceiveCoin(
        symbol = "ALGO",
        name = "Algorand",
        subtitle = "",
        held = true,
        icon = AssetIconSpec.Letter("A"),
        networks = listOf(algoTestnet, algoMainnet),
    )
    private val usdc = ReceiveCoin(
        symbol = "USDC",
        name = "USD Coin",
        subtitle = "",
        held = true,
        icon = AssetIconSpec.Letter("U"),
        networks = listOf(ethereum, base),
    )
    private val mon = ReceiveCoin(
        symbol = "MON",
        name = "Monad",
        subtitle = "",
        held = true,
        icon = AssetIconSpec.Letter("M"),
        networks = listOf(ReceiveNetwork(name = "Monad Testnet", icon = AssetIconSpec.Letter("M"), accounts = listOf(pulsar))),
    )

    /**
     * Opens the Receive at the account step of [Header], as a global Receive reaches it: the asset, then the network, then the account. [Header.USDC]
     * fits one line at 100% text, [Header.ALGO] (the longest label) does not.
     */
    private fun showAccountStep(fontScale: Float, header: Header) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(DENSITY, fontScale)) {
                ClearAirTheme {
                    ReceiveFlowSheet(visible = true, opening = 0, start = ReceiveAnswers(), assets = listOf(usdc, mon, algo), onClose = {})
                }
            }
        }
        pick(header.coin, header.network)
    }

    private fun pick(vararg rows: String) {
        compose.mainClock.autoAdvance = true
        rows.forEach { row ->
            compose.onNodeWithText(row).performTouchInput { click() }
            compose.waitForIdle()
        }
    }

    /** The label's text node: the eyebrow with the visible text. */
    private fun label(header: Header): SemanticsNodeInteraction = compose.onNodeWithText(header.shown, substring = true, useUnmergedTree = true)

    private fun layoutOf(node: SemanticsNodeInteraction): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        return layouts.single()
    }

    @Test
    fun theLabelStaysOnOneLineAtNormalText() {
        showAccountStep(fontScale = 1f, Header.USDC)

        assertEquals(1, layoutOf(label(Header.USDC)).lineCount)
    }

    @Test
    fun theLabelWithTheLongestNameSplitsAtNormalText() = assertStepOnItsOwnLine(fontScale = 1f)

    @Test
    fun theLabelHasItsTalkBackTextAtNormalText() {
        showAccountStep(fontScale = 1f, Header.USDC)

        compose.onNodeWithContentDescription(Header.USDC.spoken).fetchSemanticsNode()
    }

    @Test
    fun theLabelHasItsTalkBackTextAtLargestText() {
        showAccountStep(fontScale = 2f, Header.ALGO)

        compose.onNodeWithContentDescription(Header.ALGO.spoken).fetchSemanticsNode()
    }

    @Test
    fun theBackArrowIsCentredOnTheFirstLineAtNormalText() = assertArrowCentredOnFirstLine(fontScale = 1f, Header.USDC)

    @Test
    fun theBackArrowIsCentredOnTheFirstLineAtLargerText() = assertArrowCentredOnFirstLine(fontScale = 1.3f, Header.ALGO)

    @Test
    fun theBackArrowIsCentredOnTheFirstLineAtLargestText() = assertArrowCentredOnFirstLine(fontScale = 2f, Header.ALGO)

    @Test
    fun theStepMovesToItsOwnLineAtLargerText() = assertStepOnItsOwnLine(fontScale = 1.3f)

    @Test
    fun theStepMovesToItsOwnLineAtLargestText() = assertStepOnItsOwnLine(fontScale = 2f)

    private fun assertArrowCentredOnFirstLine(fontScale: Float, header: Header) {
        showAccountStep(fontScale, header)

        val label = label(header)
        val layout = layoutOf(label)
        val firstLineCentre = label.fetchSemanticsNode().boundsInRoot.top + (layout.getLineTop(0) + layout.getLineBottom(0)) / 2
        val arrowCentre = compose.onNodeWithContentDescription("Back").fetchSemanticsNode().boundsInRoot.center.y

        assertTrue(
            abs(arrowCentre - firstLineCentre) <= DENSITY,
            "the back arrow centre is $arrowCentre px and the first line centre is $firstLineCentre px at font scale $fontScale",
        )
    }

    @Test
    fun theBackArrowLinesUpWithTheHeadingAtNormalText() = assertArrowLinesUpWithHeading(fontScale = 1f, Header.USDC)

    @Test
    fun theBackArrowLinesUpWithTheHeadingWhenTheLabelSplitsAtNormalText() = assertArrowLinesUpWithHeading(fontScale = 1f, Header.ALGO)

    @Test
    fun theBackArrowLinesUpWithTheHeadingAtLargerText() = assertArrowLinesUpWithHeading(fontScale = 1.3f, Header.ALGO)

    @Test
    fun theBackArrowLinesUpWithTheHeadingAtLargestText() = assertArrowLinesUpWithHeading(fontScale = 2f, Header.ALGO)

    /**
     * The arrow's glyph is centred in its target, and its drawn stroke starts [ARROW_INK] dp into the glyph's box. The ink of the arrow must sit within 1 dp
     * of the heading's left edge, as the approved frame draws it.
     */
    private fun assertArrowLinesUpWithHeading(fontScale: Float, header: Header) {
        showAccountStep(fontScale, header)

        val heading = compose.onNodeWithText("Into Which Account?").fetchSemanticsNode().boundsInRoot.left
        val arrowInk = compose.onNodeWithContentDescription("Back").fetchSemanticsNode().boundsInRoot.center.x + (ARROW_INK - ARROW_GLYPH / 2) * DENSITY

        assertTrue(
            abs(arrowInk - heading) <= DENSITY,
            "the back arrow's left edge is $arrowInk px and the heading's is $heading px at font scale $fontScale",
        )
    }

    private fun assertStepOnItsOwnLine(fontScale: Float, header: Header = Header.ALGO) {
        showAccountStep(fontScale, header)

        val label = label(header)
        val layout = layoutOf(label)
        val text = label.fetchSemanticsNode().config[SemanticsProperties.Text].single().text
        val last = layout.lineCount - 1

        assertTrue(layout.lineCount >= 2, "the label is one line at font scale $fontScale")
        assertEquals("STEP\u00A03\u00A0OF\u00A03", text.substring(layout.getLineStart(last)).trim(), "the last line at font scale $fontScale")
        assertFalse(text.contains("\u00B7"), "the dot stays in the label at font scale $fontScale")
    }

    /** The label of one Receive: the coin and network picked, the text it shows and what TalkBack reads for it. */
    private enum class Header(val coin: String, val network: String, val shown: String, val spoken: String) {
        USDC("USD Coin", "Base", "RECEIVE USDC ON BASE", "Receive USDC on Base, step 3 of 3"),
        ALGO("Algorand", "Algorand Testnet", "RECEIVE ALGO ON ALGORAND TESTNET", "Receive ALGO on Algorand Testnet, step 3 of 3"),
    }

    private companion object {
        /** A 360 dp phone at 420 dpi, the density the Lumio frames are drawn at. */
        const val DENSITY = 2.625f

        /** The back arrow's glyph box, in dp: the path's tip is at 4 of its 24 units, so the stroke starts 4/24 of the glyph in. */
        const val ARROW_GLYPH = 22f
        const val ARROW_INK = 22f * 4f / 24f
    }
}
