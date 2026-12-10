package app.lumio.ui.send

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.printToLog
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import app.airvault.chains.evm.signer.DataType
import app.airvault.chains.evm.signer.UnsignedTx
import app.lensly.core.wallet.AccountAddresses
import app.lensly.core.wallet.HdWallet
import app.lensly.ui.components.groupAddress
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.btc.EsploraServers
import app.lumio.evm.EvmChain
import app.lumio.evm.PreparedSend
import app.lumio.pair.PairFixtures
import app.lumio.ui.settings.BitcoinServersSettings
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
 * compose root. At 360 dp and 412 dp each group of the recipient address stays on one line and the next line starts under the first. The
 * recipient is the one the signed payload names, read back from it; a Bitcoin address is measured at 360 dp as well. Each status mark ("! ..."),
 * on the Review, amount, Coin control and Bitcoin fee pages and under the Bitcoin servers in Settings, is shown whole over as many lines as it
 * takes (#2934). Other widths and font scales are not measured here.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SendTextWrappingTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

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

        assertLinesAreWholeWords("Fee and Nonce")
    }

    @Test
    @Config(qualifiers = "w360dp-h740dp-xhdpi")
    fun theFeeSheetTitleStaysWholeWhenTheFeeIsLong() {
        setAtFontScale { feeSheet(longFee()) }

        assertLinesAreWholeWords("Fee and Nonce")
    }

    @Test
    @Config(qualifiers = "w360dp-h740dp-xhdpi")
    fun theFeeSheetLastLineClearsTheNavigationBar() {
        setAtFontScale(bottomBar = BAR_PX) { feeSheet() }

        assertLastLineClearsTheBar()
    }

    @Test
    @Config(qualifiers = "w360dp-h400dp-xhdpi")
    fun theFeeSheetLastLineClearsTheNavigationBarWhenTheAdvancedFieldsMakeItTaller() {
        setAtFontScale(bottomBar = BAR_PX) { feeSheet() }
        compose.onNodeWithText("Advanced").performScrollTo()
        compose.onNodeWithText("Advanced").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Priority Fee", substring = true, useUnmergedTree = true).assertExists("the advanced fields are shown")
        compose.onNodeWithText("Changes apply when you close this sheet.", useUnmergedTree = true).performScrollTo()

        assertLastLineClearsTheBar()
    }

    @Test
    @Config(qualifiers = "w360dp-h740dp-xhdpi")
    fun theAmountPageFeeStaysOnOneLineAt360AndLargeText() {
        setAtFontScale { amountPage() }

        assertAmountsAreOneLine(" ETH")
    }

    @Test
    @Config(qualifiers = "w360dp-h740dp-xhdpi")
    fun theFeeSheetAmountsStayOnOneLineWhenTheFeeIsLong() {
        setAtFontScale { feeSheet(longFee()) }

        assertAmountsAreOneLine(" MON")
    }

    /** Every amount in ETH on the screen is one line: it moves whole to a line of its own and no digit or unit breaks away from it (#2287). */
    private fun assertAmountsAreOneLine(suffix: String) {
        val amounts = textNodes(compose.onRoot(useUnmergedTree = true).fetchSemanticsNode()).filter { it.first.endsWith(suffix) }
        assertTrue(amounts.isNotEmpty(), "no amount ending in \"$suffix\" is on the screen")
        amounts.forEach { (text, node) ->
            val layout = layoutOf(node)
            assertEquals(1, layout.lineCount, "\"$text\" is split over ${layout.lineCount} lines")
            assertFitsItsBox(node, layout, "\"$text\"")
        }
    }

    @Composable
    private fun amountPage(amountError: String? = null) {
        SendAmountPage(
            symbol = "ETH",
            toTitle = "Long Term Savings for the Family",
            toDetail = "Your account",
            toAddress = to,
            fromTitle = "PulsarNova",
            fromDetail = "12.5 ETH available",
            asset = null,
            onAsset = null,
            amount = "0.25",
            onAmount = {},
            amountError = amountError,
            leaves = "Leaves 12.2466001 ETH after the fee",
            onUseMax = {},
            networkName = "Ethereum",
            feeText = "Up to 0.0033999 ETH",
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

    /** The last line is inside the sheet and above the navigation bar: its bottom is at or above the sheet's bottom less the bar. */
    private fun assertLastLineClearsTheBar() {
        val line = compose.onNodeWithText("Changes apply when you close this sheet.", useUnmergedTree = true).fetchSemanticsNode()
        val sheet = compose.onNodeWithTag("clearAirSheet", useUnmergedTree = true).fetchSemanticsNode()
        assertTrue(
            line.boundsInRoot.bottom <= sheet.boundsInRoot.bottom - BAR_PX,
            "the last line ends at ${line.boundsInRoot.bottom}px, under the navigation bar or past the sheet at ${sheet.boundsInRoot.bottom}px",
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h740dp-xhdpi")
    fun theRecipientGroupsEachStayOnOneLineAt360() = assertRecipientGroupsStayWhole(signedRecipient(), perLine = listOf(4, 4, 2))

    @Test
    @Config(qualifiers = "w412dp-h740dp-xhdpi")
    fun theRecipientGroupsEachStayOnOneLineAt412() = assertRecipientGroupsStayWhole(signedRecipient(), perLine = listOf(5, 5))

    @Test
    @Config(qualifiers = "w360dp-h740dp-xhdpi")
    fun theBitcoinRecipientGroupsEachStayOnOneLineAt360() = assertRecipientGroupsStayWhole(BITCOIN, perLine = listOf(5, 5, 1))

    /** The recipient that the signed payload names, read back from the payload the wallet signs. */
    private fun signedRecipient(): String {
        val read = UnsignedTx.decode(send.payload, DataType.TYPED_TRANSACTION) as UnsignedTx.Result.Ok
        return read.tx.to ?: error("the signed payload names no recipient")
    }

    /** [address] is shown in full; [perLine] is the number of groups on each line of it, top to bottom. */
    private fun assertRecipientGroupsStayWhole(address: String, perLine: List<Int>) {
        setAtFontScale { Review(rows = listOf(SummaryRow("Amount", "0.01 MON")), toAddress = address) }

        // The address as groupAddress writes it: the 0x in a cell of its own, then the groups of four, in this order.
        val groups = address.removePrefix("0x").chunked(4)
        val expected = groupAddress(address).split(' ').flatMap { if (it.startsWith("0x")) listOf("0x", it.removePrefix("0x")) else listOf(it) }
        val nodes = textNodes(compose.onRoot(useUnmergedTree = true).fetchSemanticsNode()).filter { it.first in expected }
        // A later line starts with a transparent 0x of the same width (AddressGrid), so only the first line's 0x is shown text.
        val shown = nodes
            .sortedWith(compareBy({ it.second.positionInRoot.y }, { it.second.positionInRoot.x }))
            .filterIndexed { index, (text) -> text != "0x" || index == 0 }
        assertEquals(expected, shown.map { it.first }, "the recipient address is not on the review in order, with its 0x prefix")
        nodes.forEach { (group, node) ->
            val layout = layoutOf(node)
            assertEquals(1, layout.lineCount, "the group \"$group\" is split over ${layout.lineCount} lines")
            assertFitsItsBox(node, layout, "the group \"$group\"")
        }
        val groupsPerLine = nodes.filter { it.first != "0x" }
            .groupBy { it.second.positionInRoot.y }.toSortedMap().values.map { it.size }
        assertEquals(perLine, groupsPerLine, "the groups of the address are not on the lines they should be")
        val first = nodes.first { it.first == groups.first() }.second
        val secondLine = shown.map { it.second }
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

    /**
     * Each warning on the Review page is shown whole (#2934): its last line ends at the end of the warning, no line is wider than its box and no
     * line is cut off at the bottom. The warnings are the nonce warning of EvmAdvanced and a lookalike warning that ends in a grouped address.
     */
    @Test
    @Config(qualifiers = "w360dp-h740dp-xhdpi")
    fun eachReviewWarningIsShownWhole() {
        val warnings = listOf(
            "Nonce 5 belongs to a transaction that is still pending. This send can replace it if it pays a higher fee.",
            "Looks like FelixStone but differs. FelixStone is saved as ${groupAddress(BOOK_ADDRESS)}.",
        )
        setAtFontScale { Review(rows = listOf(SummaryRow("Amount", "0.01 MON")), toAddress = to, warnings = warnings) }

        warnings.forEach(::assertStatusShownWhole)
    }

    /** The first-time line and the notice of the Review page are shown whole, as its warnings are (#2934). */
    @Test
    @Config(qualifiers = "w360dp-h740dp-xhdpi")
    fun theReviewFirstTimeLineAndNoticeAreShownWhole() {
        val firstTime = "First time sending here. Compare every group with where you got it."
        val notice = "The sign request could not be made. Try again."
        setAtFontScale { Review(rows = listOf(SummaryRow("Amount", "0.01 MON")), toAddress = to, firstTime = firstTime, notice = notice) }

        assertStatusShownWhole(firstTime)
        assertStatusShownWhole(notice)
    }

    /** The amount error under the amount is shown whole (#2934). */
    @Test
    @Config(qualifiers = "w360dp-h740dp-xhdpi")
    fun theAmountErrorIsShownWhole() {
        val error = "A send that hasn't confirmed yet is using these coins. Wait for it, or replace or cancel it in Pending Send."
        setAtFontScale { amountPage(amountError = error) }

        assertStatusShownWhole(error, glyph = "")
    }

    /** The fee rate warning of the Bitcoin fee sheet is shown whole (#2934). */
    @Test
    @Config(qualifiers = "w360dp-h740dp-xhdpi")
    fun theBitcoinFeeRateWarningIsShownWhole() {
        setAtFontScale {
            SendFeeRateSheet(
                visible = true,
                suggestedRate = 2.0,
                rate = 10.0,
                networkFee = "0.0000141 BTC",
                timing = "Arrives in about 10 minutes",
                onApply = {},
                onClose = {},
            )
        }

        assertStatusShownWhole("The fee rate is more than 3 times the suggested rate.")
    }

    /** The refusal on the Coin control page is shown whole (#2934). */
    @Test
    @Config(qualifiers = "w360dp-h740dp-xhdpi")
    fun theCoinControlRefusalIsShownWhole() {
        val refusal = "A send that hasn't confirmed yet is using these coins. Wait for it, or replace or cancel it in Pending Send."
        setAtFontScale {
            SendCoinControlPage(
                amount = "0.001 BTC",
                coins = listOf(SendCoin(value = "0.0005 BTC", address = BITCOIN, ticked = true)),
                onToggle = {},
                change = "0 BTC",
                fee = "0.0000141 BTC",
                refusal = refusal,
                canReview = false,
                onReview = {},
                backLabel = "Amount",
                offline = null,
                onBack = {},
                onLock = {},
            )
        }

        assertStatusShownWhole(refusal)
    }

    /** An error under the Bitcoin servers in Settings is shown whole (#2934). */
    @Test
    @Config(qualifiers = "w360dp-h740dp-xhdpi")
    fun aSettingsErrorIsShownWhole() {
        val error = "The Bitcoin servers could not be saved. Check the addresses and try again."
        setAtFontScale {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                BitcoinServersSettings(
                    mainnet = EsploraServers.MAINNET_DEFAULT,
                    testnet4 = EsploraServers.TESTNET4_DEFAULT,
                    indexer = "",
                    error = error,
                    onApply = { _, _ -> },
                    onIndexer = {},
                    onReset = {},
                )
            }
        }

        assertStatusShownWhole(error)
    }

    /**
     * The status mark "! [text]" is shown whole: its last line ends at the end of the text, no line is cut off at the bottom or wider than its box,
     * and it takes more than one line, so the check shows the wrapping.
     */
    private fun assertStatusShownWhole(text: String, glyph: String = "! ") {
        val shown = "$glyph$text"
        val node = compose.onNodeWithText(shown, useUnmergedTree = true).fetchSemanticsNode()
        val layout = layoutOf(node)
        assertEquals(shown.length, layout.getLineEnd(layout.lineCount - 1), "the status is cut after \"${shown.take(layout.getLineEnd(layout.lineCount - 1))}\"")
        assertFalse(layout.didOverflowHeight, "the last line of \"$text\" is cut off at the bottom")
        assertFitsItsBox(node, layout, "\"$text\"")
        assertTrue(layout.lineCount > 1, "\"$text\" fits on one line, so this test shows nothing about wrapping")
    }

    @Composable
    private fun Review(
        rows: List<SummaryRow>,
        toAddress: String,
        warnings: List<String> = emptyList(),
        firstTime: String? = null,
        notice: String? = null,
    ) {
        SendReviewPage(
            heading = AnnotatedString("Send 0.01 MON from PulsarNova to FelixStone?"),
            toTitle = "FelixStone",
            toDetail = "Your account",
            toAddress = toAddress,
            validLine = "Address is valid on Monad Testnet",
            firstTime = firstTime,
            rows = rows,
            warnings = warnings,
            notice = notice,
            onShow = {},
            onEdit = {},
            backLabel = "Amount",
            offline = null,
            onBack = {},
            onLock = {},
        )
    }

    private fun setAtFontScale(bottomBar: Int = 0, content: @Composable () -> Unit) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, 1.3f)) {
                ClearAirTheme { content() }
            }
        }
        if (bottomBar > 0) {
            compose.runOnUiThread {
                WindowCompat.setDecorFitsSystemWindows(compose.activity.window, false)
                val insets = WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, bottomBar)).build()
                ViewCompat.dispatchApplyWindowInsets(compose.activity.window.decorView, insets)
            }
            compose.waitForIdle()
        }
    }

    private companion object {
        /** A navigation bar's height in pixels, as the window reports it to the test. */
        const val BAR_PX = 96

        /** A testnet Bitcoin address, which has no 0x prefix. */
        const val BITCOIN = "tb1qw508d6qejxtdg4y5r3zarvary0c5xw7kxpjzsx"

        /** The address book's address for the name the recipient looks like. */
        const val BOOK_ADDRESS = "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeA00"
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
