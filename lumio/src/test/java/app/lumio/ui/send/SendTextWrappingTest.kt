package app.lumio.ui.send

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import app.lensly.core.wallet.AccountAddresses
import app.lensly.core.wallet.HdWallet
import app.lensly.ui.components.groupAddress
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.evm.EvmChain
import app.lumio.evm.PreparedSend
import app.lumio.pair.PairFixtures
import java.math.BigInteger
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
 * The send screens at a font scale of 1.3 (#1972). At 360 dp the fee sheet's title breaks only between words and its last line is inside the
 * compose root. At 360 dp and 412 dp each group of the recipient address stays on one line and the next line starts under the first. Other
 * widths and font scales are not measured here.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SendTextWrappingTest {

    @get:Rule
    val compose = createComposeRule()

    private val chain = EvmChain(10143L, "Monad Testnet", "MON", 18, true, "https://testnet.monadexplorer.com")
    private val from = AccountAddresses.addressAt(HdWallet(PairFixtures.seed).accountXpub(), 0)
    private val to = "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed"

    private val send = PreparedSend(
        chain = chain,
        index = 0,
        from = from,
        to = to,
        valueWei = BigInteger.TEN.pow(16),
        nonce = 7,
        gasLimit = BigInteger.valueOf(21_000),
        maxFeePerGas = BigInteger.valueOf(100_000_000_000L),
        maxPriorityFeePerGas = BigInteger.valueOf(2_000_000_000L),
        balanceWei = BigInteger.TEN.pow(18),
    )

    @Test
    @Config(qualifiers = "w360dp-h740dp-xhdpi")
    fun theFeeSheetTitleBreaksOnlyBetweenWords() {
        setAtFontScale { feeSheet() }

        assertLinesAreWholeWords("Network Fee")
    }

    @Test
    @Config(qualifiers = "w360dp-h740dp-xhdpi")
    fun theFeeSheetTitleStaysWholeWhenTheFeeIsLong() {
        setAtFontScale { feeSheet(longFee()) }

        assertLinesAreWholeWords("Network Fee")
    }

    @Test
    @Config(qualifiers = "w360dp-h740dp-xhdpi")
    fun theFeeSheetLastLineIsInsideTheSheet() {
        setAtFontScale { feeSheet() }

        val line = compose.onNodeWithText("Changes apply when you close this sheet.", useUnmergedTree = true).fetchSemanticsNode()
        val sheet = compose.onRoot(useUnmergedTree = true).fetchSemanticsNode()
        assertTrue(line.boundsInRoot.bottom <= sheet.boundsInRoot.bottom, "the last line of the sheet is cut off")
    }

    @Test
    @Config(qualifiers = "w360dp-h740dp-xhdpi")
    fun theRecipientGroupsEachStayOnOneLineAt360() = assertRecipientGroupsStayWhole()

    @Test
    @Config(qualifiers = "w412dp-h740dp-xhdpi")
    fun theRecipientGroupsEachStayOnOneLineAt412() = assertRecipientGroupsStayWhole()

    private fun assertRecipientGroupsStayWhole() {
        setAtFontScale { Review(rows = listOf(SummaryRow("Amount", "0.01 MON"))) }

        val groups = to.removePrefix("0x").chunked(4)
        val nodes = textNodes(compose.onRoot(useUnmergedTree = true).fetchSemanticsNode()).filter { it.first in groups }
        assertEquals(groups.size, nodes.size, "not every group of the recipient address is on the review")
        nodes.forEach { (group, node) ->
            val layout = layoutOf(node)
            assertEquals(1, layout.lineCount, "the group \"$group\" is split over ${layout.lineCount} lines")
            assertFitsItsBox(node, layout, "the group \"$group\"")
        }
        val first = nodes.first { it.first == groups.first() }.second
        val secondLine = nodes.map { it.second }
            .filter { it.positionInRoot.y > first.positionInRoot.y + 1f }
            .minWith(compareBy({ it.positionInRoot.y }, { it.positionInRoot.x }))
        assertEquals(first.positionInRoot.x, secondLine.positionInRoot.x, 0.5f, "the second line does not start under the first line")
    }

    /** A send whose fee cap is far above any fee a person pays, so the fee amount on the sheet is long. */
    private fun longFee() = PreparedSend(
        chain = chain,
        index = 0,
        from = from,
        to = to,
        valueWei = BigInteger.TEN.pow(16),
        nonce = 7,
        gasLimit = BigInteger.valueOf(21_000),
        maxFeePerGas = BigInteger.TEN.pow(24),
        maxPriorityFeePerGas = BigInteger.valueOf(2_000_000_000L),
        balanceWei = BigInteger.TEN.pow(40),
    )

    @Composable
    private fun feeSheet(fee: PreparedSend = send) {
        SendFeeSheet(
            visible = true,
            suggested = fee,
            current = fee,
            timing = "Arrives in about 1 second on Monad Testnet",
            onApply = {},
            onClose = {},
        )
    }

    @Composable
    private fun Review(rows: List<SummaryRow>) {
        SendReviewPage(
            heading = "Send 0.01 MON from PulsarNova to FelixStone?",
            toTitle = "FelixStone",
            toDetail = "Your account",
            toAddress = to,
            validLine = "Address is valid on Monad Testnet",
            firstTime = null,
            rows = rows,
            warnings = emptyList(),
            notice = null,
            onShow = {},
            onEdit = {},
            backLabel = "Amount",
            offline = null,
            onBack = {},
            onLock = {},
        )
    }

    private fun setAtFontScale(content: @Composable () -> Unit) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, 1.3f)) {
                ClearAirTheme { content() }
            }
        }
    }

    /** Every line of the text is whole words: the lines, joined by one space, are the text. */
    private fun assertLinesAreWholeWords(text: String) {
        val node = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
        val layout = layoutOf(node)
        assertFitsItsBox(node, layout, "\"$text\"")
        assertEquals(text, layout.lines().joinToString(" "), "\"$text\" breaks inside a word")
    }

    /** No line of the text is wider than its box, so no part of it is cut off. */
    private fun assertFitsItsBox(node: SemanticsNode, layout: TextLayoutResult, what: String) {
        val widest = (0 until layout.lineCount).maxOf { layout.getLineRight(it) - layout.getLineLeft(it) }
        assertTrue(widest <= node.size.width + 0.5f, "$what is clipped: a line is $widest px wide in a ${node.size.width} px box")
    }

    private fun layoutOf(node: SemanticsNode): TextLayoutResult {
        val out = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(out)
        return out.single()
    }

    private fun TextLayoutResult.lines(): List<String> {
        val text = layoutInput.text.text
        return (0 until lineCount).map { text.substring(getLineStart(it), getLineEnd(it)).trim() }
    }

    /** Every text in the tree under [node], with its node. */
    private fun textNodes(node: SemanticsNode): List<Pair<String, SemanticsNode>> =
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text to node } + node.children.flatMap(::textNodes)
}
