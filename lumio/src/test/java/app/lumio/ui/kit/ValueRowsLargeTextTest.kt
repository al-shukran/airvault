package app.lumio.ui.kit

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.airvault.core.model.AccountId
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.portfolio.PortfolioFilter
import app.lumio.ui.asset.AccountHolding
import app.lumio.ui.asset.ChainHolding
import app.lumio.ui.asset.HoldingsPage
import app.lumio.ui.screenshot.PortfolioSample
import app.lumio.ui.send.SendAmountPage
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The value rows of Portfolio, Holdings and Send at large text (#1795). A name never breaks inside a word, an amount stays on one line, and the separator
 * of a Portfolio description stays with the amount before it. Each test draws its screen in a 360 dp window, as the goldens do.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h740dp-mdpi")
class ValueRowsLargeTextTest {

    @get:Rule
    val compose = createComposeRule()

    /** Decides the join of the separator (#1795): a line never ends at a no-break space, so the words on either side of it stay together. */
    @Test
    fun aNoBreakSpaceKeepsTwoWordsOnOneLine() {
        val text = "Ethereum" + "\u00A0" + "Mainnet"
        show(fontScale = 1f) { Text(text = text, style = TextStyle(fontSize = 20.sp), modifier = Modifier.widthIn(max = 130.dp)) }

        val layout = nodeReading("Ethereum", substring = true).layout()

        assertNotEquals(text.indexOf('\u00A0'), layout.getLineEnd(0, visibleEnd = true), "a line breaks at the no-break space")
    }

    @Test
    fun portfolioNamesDoNotBreakInsideAWordAtOnePointThree() = portfolioNames(fontScale = 1.3f)

    @Test
    fun portfolioNamesDoNotBreakInsideAWordAtDoubleText() = portfolioNames(fontScale = 2f)

    @Test
    fun portfolioSeparatorStaysWithItsAmountAtDoubleText() {
        show(fontScale = 2f) { PortfolioSample(PortfolioFilter()) }

        val descriptions = compose.onAllNodes(hasText("\u00B7", substring = true), useUnmergedTree = true).fetchSemanticsNodes()
            .map { it.layout() }
            .filter { it.layoutInput.text.text.first().isDigit() }
        assertTrue(descriptions.isNotEmpty(), "no amount description with a separator is on the screen")
        for (layout in descriptions) {
            val text = layout.layoutInput.text.text
            for (line in 1 until layout.lineCount) {
                assertFalse(text[layout.getLineStart(line)] == '\u00B7', "line $line of \"$text\" starts with the separator")
            }
        }
    }

    @Test
    fun holdingNamesDoNotBreakInsideAWordAtOnePointThree() = holdingNames(fontScale = 1.3f)

    @Test
    fun holdingNamesDoNotBreakInsideAWordAtDoubleText() = holdingNames(fontScale = 2f)

    @Test
    fun sendToNameDoesNotBreakInsideAWordAtOnePointThree() = sendToName(fontScale = 1.3f)

    @Test
    fun sendToNameDoesNotBreakInsideAWordAtDoubleText() = sendToName(fontScale = 2f)

    private fun portfolioNames(fontScale: Float) {
        show(fontScale) { PortfolioSample(PortfolioFilter()) }

        val titles = listOf("Ethereum", "Bitcoin", "USD Coin", "Solana", "WETH", "Base")
            .flatMap { name -> compose.onAllNodes(hasText(name), useUnmergedTree = true).fetchSemanticsNodes() }
        assertTrue(titles.size >= 2, "the Portfolio rows are not on the screen")
        titles.forEach { assertNoMidWordBreak(it) }
    }

    private fun holdingNames(fontScale: Float) {
        show(fontScale) {
            HoldingsPage(title = "Your ETH", symbol = "ETH", chains = listOf(ethereumHoldings()), showBalance = true, onAccount = {}, onBack = {}, onLock = {})
        }

        assertNoMidWordBreak(nodeReading(LONG_NAME))
        assertNoMidWordBreak(nodeReading("Cold Storage"))
        assertEquals(1, nodeReading("7.25", substring = true).layout().lineCount, "the amount of the long name's account is split over lines")
    }

    private fun sendToName(fontScale: Float) {
        show(fontScale) { SendToPage() }

        assertNoMidWordBreak(nodeReading(LONG_NAME, substring = true))
    }

    @Composable
    private fun SendToPage() {
        SendAmountPage(
            symbol = "MON",
            toTitle = LONG_NAME,
            toDetail = "Your account",
            toAddress = "0x1020304050607080901011121314151617181920",
            toIndex = "#1",
            fromTitle = "PulsarNova",
            fromIndex = "#5",
            fromDetail = "12.5 MON available",
            asset = null,
            onAsset = null,
            amount = "0.25",
            onAmount = {},
            amountError = null,
            leaves = "Leaves 12.2479 MON after the fee",
            onUseMax = {},
            networkName = "Monad Testnet",
            feeText = "0.0001 MON",
            onFee = {},
            note = null,
            canReview = true,
            onReview = {},
            onChangeRecipient = {},
            backLabel = "Recipient",
            offline = null,
            onBack = {},
            onLock = {},
        )
    }

    private fun show(fontScale: Float, content: @Composable () -> Unit) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
                ClearAirTheme { Box(Modifier.requiredSize(360.dp, 740.dp)) { content() } }
            }
        }
    }

    /** The first node that reads [text] in the unmerged tree: a row's name sits inside its clickable, merged node. */
    private fun nodeReading(text: String, substring: Boolean = false): SemanticsNode {
        val nodes = compose.onAllNodes(hasText(text, substring = substring), useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue(nodes.isNotEmpty(), "no node reads \"$text\"")
        return nodes.first()
    }

    private fun SemanticsNode.layout(): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        return layouts.single()
    }

    /** No line of [node] ends inside a word: a break falls only between two words. */
    private fun assertNoMidWordBreak(node: SemanticsNode) {
        val layout = node.layout()
        val text = layout.layoutInput.text.text
        for (line in 0 until layout.lineCount - 1) {
            val end = layout.getLineEnd(line, visibleEnd = true)
            assertFalse(text[end - 1].isLetterOrDigit() && text[end].isLetterOrDigit(), "line $line breaks inside a word of \"$text\"")
        }
    }

    private fun ethereumHoldings() = ChainHolding(
        chain = "Ethereum",
        network = NetworkId(Networks.evm(1L), testnet = false),
        total = BigDecimal("7.75"),
        accounts = listOf(holding(LONG_NAME, BigDecimal("7.25")), holding("Cold Storage", BigDecimal("0.5"))),
    )

    private fun holding(name: String, amount: BigDecimal) = AccountHolding(
        walletId = "wallet",
        accountId = AccountId.of(Networks.evm(1L), "0x" + "a1".repeat(20)),
        chain = "Ethereum",
        name = name,
        detail = "Air 1 #0",
        address = "0x1020304050607080901011121314151617181920",
        amount = amount,
    )

    private companion object {
        /** The longest name a wallet or account can have (32 characters), with no break in its first word. */
        const val LONG_NAME = "Family Savings and Travel Wallet"
    }
}
