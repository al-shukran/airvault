package app.lumio.ui.market

import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.core.app.ActivityOptionsCompat
import app.lumio.ui.scan.CAMERA_DENIED_TEXT
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import app.airvault.chains.evm.signer.TxType
import app.airvault.chains.evm.signer.UnsignedTx
import app.lensly.core.registry.RegistryLoader
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.evm.EvmChain
import app.lumio.market.ConnectedSite
import app.lumio.market.MarketApps
import app.lumio.market.MarketChainFamily
import app.lumio.market.positions.PositionState
import app.lumio.market.provider.SiteOrigin
import app.lumio.ui.home.AssetIconSpec
import app.lumio.market.sign.SolanaSheet
import app.lumio.market.sign.approval.ApprovalFixture
import app.lumio.market.sign.transaction.SiteTransactionResult
import app.lumio.market.sign.transaction.SiteTransactions
import java.io.File
import java.math.BigInteger
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val LONG_NAME = "Family savings for the long term"
private const val ACCOUNT = "0x70997970C51812dc3A010C7d01b50e0d17dc79C8"
private const val COMPACT_CARD_WIDTH = 196.0
private const val COMPACT_CARD_HEIGHT = 166.0

/** The marketplace's pages at 200% font on a short phone (#3889): nothing hides behind a button that the approved frames show. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h600dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LargeFontLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private fun show(content: @Composable () -> Unit) = compose.setContent {
        CompositionLocalProvider(LocalDensity provides Density(2f, 2f)) { LumenTheme { ClearAirTheme { content() } } }
    }

    private fun bounds(text: String, unmerged: Boolean = false) = compose.onNodeWithText(text, useUnmergedTree = unmerged).getUnclippedBoundsInRoot()

    private fun layout(text: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        return results.single()
    }

    @Test
    fun theWholeCodeShowsAboveTheButtons() {
        show { SiteShowPage(parts = listOf("ur:bytes/1-1/aeadaolazmjendeoti"), expires = true, onNext = {}, onCancel = {}, onBack = {}, onLock = {}) }

        val words = bounds("This code moves. Hold steady until Lensly shows the details.")
        val button = bounds("Next: Scan Lensly's Reply")
        assertTrue("the code ends at ${words.top}, the button starts at ${button.top}", words.top <= button.top)
    }

    @Test
    fun theScanTitleShowsAboveTheNote() {
        show { SiteScanPage(reading = null, notice = null, onText = {}, onBack = {}, onLock = {}) }

        val title = bounds("Point at Lensly's Reply")
        val note = bounds("Lensly showed something you didn't expect? Reject it there.")
        assertTrue("the title ends at ${title.bottom}, the note starts at ${note.top}", title.bottom <= note.top)
    }

    /** #4247: with the camera refused, the note takes the compact card's size at 200% font, so the title stays above the reject line and the words fit the note. */
    @Test
    fun theDeniedNoteOfTheSiteScanTakesTheCompactCardSize() {
        val camera = RefusedCamera()
        val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        show { CompositionLocalProvider(LocalActivityResultRegistryOwner provides camera) { SiteScanPage(reading = null, notice = null, onText = {}, onBack = {}, onLock = {}) } }
        compose.runOnUiThread { camera.refuse() }
        compose.waitForIdle()

        val note = compose.onNode(polite and hasAnyDescendant(hasText(CAMERA_DENIED_TEXT)), useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals(COMPACT_CARD_WIDTH, (note.right - note.left).value.toDouble(), 0.5)
        assertEquals(COMPACT_CARD_HEIGHT, (note.bottom - note.top).value.toDouble(), 0.5)
        val title = bounds("Point at Lensly's Reply")
        val reject = bounds("Lensly showed something you didn't expect? Reject it there.")
        assertTrue("the title ends at ${title.bottom}, the reject line starts at ${reject.top}", title.bottom <= reject.top)
        val words = bounds("Allow Camera in Settings, then come back here.")
        assertTrue("the words end at ${words.bottom}, the note ends at ${note.bottom}", words.bottom <= note.bottom)
        val open = bounds("Open Settings")
        assertTrue("the button ends at ${open.bottom}, the note ends at ${note.bottom}", open.bottom <= note.bottom)
    }

    /** The camera prompt, refused by the test. */
    private class RefusedCamera : ActivityResultRegistryOwner {
        private val asked = mutableListOf<Int>()
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                asked += requestCode
            }
        }

        fun refuse() {
            assertTrue("the camera was not asked for", activityResultRegistry.dispatchResult(asked.single(), false))
        }
    }

    @Test
    fun thePositionNoteStartsItsLine() {
        val aave = MarketApps.ALL.first { it.name == "Aave" }
        show { PositionDetailScreen(aave, PositionState.None, hidden = false, offline = false, reading = false, nowMs = 0, onRetry = {}) }

        assertEquals(TextAlign.Start, layout("Changes happen on app.aave.com. Signing happens on Lensly.").layoutInput.style.textAlign)
    }

    @Test
    fun theQuestionMarkStaysWithTheHost() {
        val site = ConnectedSite(SiteOrigin.of("https://app.aave.com")!!, MarketChainFamily.ETHEREUM, "Aave", "Ethereum", "Demo 0")
        show { ConnectedSitesPage(listOf(site), offline = null, onBack = {}, onLock = {}, onDisconnect = {}) }

        compose.onNodeWithText("app.aave.com").performSemanticsAction(SemanticsActions.OnClick)

        val title = layout("Disconnect app.aave.com?")
        val last = title.lineCount - 1
        assertTrue("the last line holds the mark alone", title.getLineEnd(last) - title.getLineStart(last) > 1)
    }

    @Test
    fun aShortValueKeepsItsNamesLine() {
        val draft = ApprovalFixture.draft(BigInteger.valueOf(100_000_000))
        show { ApprovalSheet(draft, ApprovalFixture.facts(draft.approval), {}, {}) }

        val name = bounds("Account", unmerged = true)
        val value = bounds("Demo 0", unmerged = true)
        assertTrue("$name and $value are on two lines", name.top < value.bottom && value.top < name.bottom)
        val warning = bounds("This spender can move up to 100 USDC, now and later.", unmerged = true)
        assertTrue("the warning is not before the rows", warning.bottom <= name.top)
    }

    /** A line of a title or caption ends after a space, a dot or a hyphen, never inside a label of the host. Zero-width breaks are not drawn. */
    private fun assertBreaksOnlyBetweenLabels(text: String) {
        val result = layout(text)
        for (line in 0 until result.lineCount - 1) {
            val kept = result.layoutInput.text.text.substring(result.getLineStart(line), result.getLineEnd(line)).replace(Char(0x200B).toString(), "")
            assertTrue("line ${line + 1} of \"$text\" ends inside a label: \"$kept\"", kept.endsWith(" ") || kept.endsWith(".") || kept.endsWith("-"))
        }
    }

    private fun assertLastLineHoldsMoreThanItsMark(text: String) {
        val result = layout(text)
        val last = result.lineCount - 1
        assertTrue("the last line of \"$text\" holds only the mark", result.getLineEnd(last) - result.getLineStart(last) > 1)
    }

    private fun showSolanaSign(host: String) = show {
        SolanaSignSheet(host, LONG_NAME, ACCOUNT, SolanaSheet(emptyList(), emptyList(), "0.000005 SOL", emptyList()), {}, {})
    }

    private fun assertSolanaTitleOf(host: String) {
        showSolanaSign(host)
        val title = "Sign a Request from $host?"
        assertBreaksOnlyBetweenLabels(title)
        assertLastLineHoldsMoreThanItsMark(title)
    }

    @Test
    fun aSolanaTitleOf12CharsKeepsItsMarkWithTheHost() = assertSolanaTitleOf("app.aave.com")

    @Test
    fun aSolanaTitleOf14CharsKeepsItsMarkWithTheHost() = assertSolanaTitleOf("app.kamino.xyz")

    @Test
    fun aSolanaTitleOf16CharsKeepsItsMarkWithTheHost() = assertSolanaTitleOf("app.marginfi.com")

    @Test
    fun aSolanaTitleOf20CharsKeepsItsMarkWithTheHost() = assertSolanaTitleOf("app.jupiter.exchange")

    @Test
    fun aConnectedSiteRowBreaksOnlyBetweenLabels() {
        val site = ConnectedSite(SiteOrigin.of("https://app.some-long-marketplace.example")!!, MarketChainFamily.ETHEREUM, "Aave", "Ethereum", "Demo 0")
        show { ConnectedSitesPage(listOf(site), offline = null, onBack = {}, onLock = {}, onDisconnect = {}) }

        assertBreaksOnlyBetweenLabels("app.some-long-marketplace.example")
    }

    @Test
    fun anApprovalCaptionBreaksOnlyBetweenLabels() {
        val host = "app.some-long-marketplace.example"
        val draft = ApprovalFixture.draft(BigInteger.valueOf(100_000_000))
        val facts = approvalFactsOf(draft.approval, host, LONG_NAME, ACCOUNT, "Ethereum", emptyList(), AssetIconSpec.Letter("U"), ZoneOffset.UTC)
        show { ApprovalSheet(draft, facts, {}, {}) }

        assertBreaksOnlyBetweenLabels("Requested by $host")
    }

    @Test
    fun anExpiredRequestButtonBreaksOnlyBetweenLabels() {
        val host = "app.some-long-marketplace.example"
        show { RequestExpiredPage(host, onDone = {}, onLock = {}) }

        assertBreaksOnlyBetweenLabels("Back to $host")
    }

    private fun assertUnderItsName(value: String) {
        val name = bounds("Account", unmerged = true)
        val shown = bounds(value, unmerged = true)
        assertTrue("$shown is beside $name, not under it", shown.top >= name.bottom)
    }

    @Test
    fun aLongValueOfAnApprovalGoesUnderItsName() {
        val draft = ApprovalFixture.draft(BigInteger.valueOf(100_000_000))
        val facts = approvalFactsOf(draft.approval, "app.aave.com", LONG_NAME, ACCOUNT, "Ethereum", emptyList(), AssetIconSpec.Letter("U"), ZoneOffset.UTC)
        show { ApprovalSheet(draft, facts, {}, {}) }

        assertUnderItsName(LONG_NAME)
    }

    @Test
    fun aLongValueOfASolanaSheetGoesUnderItsName() {
        show { SolanaSignSheet("jup.ag", LONG_NAME, ACCOUNT, SolanaSheet(emptyList(), emptyList(), "0.000005 SOL", emptyList()), {}, {}) }

        assertUnderItsName(LONG_NAME)
    }

    @Test
    fun aLongValueOfATransactionSheetGoesUnderItsName() {
        val gwei = BigInteger.TEN.pow(9)
        val tx = UnsignedTx(
            type = TxType.EIP1559, chainId = BigInteger.ONE, nonce = BigInteger.ONE, maxPriorityFeePerGas = gwei, maxFeePerGas = gwei, gasPrice = null,
            gasLimit = BigInteger.valueOf(40_000), to = "0x70997970C51812dc3A010C7d01b50e0d17dc79C8", value = BigInteger.ONE, data = "0x",
        )
        val chain = EvmChain(1L, "Ethereum", "ETH", 18, testnet = false, explorerUrl = null)
        val registry = RegistryLoader.load { path -> File("../shared/src/main/assets/$path").takeIf { it.isFile }?.readText() }
        val read = SiteTransactions.read(registry, chain, "0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266", "app.aave.com", 0, 1L, tx, 1L, BigInteger.TEN.pow(18))
        val transaction = (read as SiteTransactionResult.Ready).transaction
        show { SiteTransactionSheet("app.aave.com", LONG_NAME, ACCOUNT, transaction, null, null, {}, {}) }

        assertUnderItsName(LONG_NAME)
    }
}
