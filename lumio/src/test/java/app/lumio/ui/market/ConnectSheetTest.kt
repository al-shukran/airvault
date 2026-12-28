package app.lumio.ui.market

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LocalReducedMotion
import app.lumio.market.provider.PageProvider
import app.lumio.market.provider.ProviderFailure
import app.lumio.market.provider.SiteAccount
import app.lumio.market.provider.SiteAnswer
import app.lumio.market.provider.SiteOrigin
import app.lumio.market.provider.SiteRequest
import app.lumio.market.siteWallet
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairedWallet
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h780dp-xhdpi")
class ConnectSheetTest {

    @get:Rule
    val compose = createComposeRule()

    private val accounts = listOf(
        SiteAccount("Demo 0", "0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266"),
        SiteAccount("Demo 1", "0x70997970C51812dc3A010C7d01b50e0d17dc79C8"),
    )
    private val connected = mutableListOf<String>()
    private var declined = 0

    private fun show(listed: Boolean, host: String = "app.aave.com", fontScale: Float = 1f, offered: List<SiteAccount> = accounts) = compose.setContent {
        CompositionLocalProvider(LocalReducedMotion provides true, LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            ClearAirTheme {
                ConnectSheet(
                    visible = true,
                    host = host,
                    network = "Ethereum",
                    accounts = offered,
                    listed = listed,
                    onConnect = { connected.add(it) },
                    onDecline = { declined++ },
                )
            }
        }
    }

    private fun top(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().positionInRoot.y

    /** #4136: the warning's "!" mark and its disc are decorative, so TalkBack does not speak them; the warning text stays. */
    @Test
    fun theUnlistedWarningSpeaksNoExclamationMark() {
        show(listed = false)
        compose.onAllNodesWithText("!", useUnmergedTree = true).assertCountEquals(0)
        compose.onNodeWithText("Lumio does not know this site.", substring = true).assertExists()
    }

    @Test
    fun anUnlistedSiteIsWarnedAboutBeforeTheRows() {
        show(listed = false)

        compose.onNodeWithTag(CONNECT_WARNING_TAG).assertIsDisplayed()
        val warning = top("Lumio does not know this site. A look-alike address can ask you to sign away your funds. Check it letter by letter.")
        assertTrue(warning < top("Account"))
        assertTrue(warning < top("Network"))
        compose.onNodeWithText("app.aave.com can see this address and its public balances, and can ask you to sign.").assertDoesNotExist()
        compose.onNodeWithText("Connecting alone cannot move funds. Signing happens on Lensly.").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h600dp-xhdpi")
    fun atLargeTextALongHostNeverPushesTheWarningOffTheSheet() {
        show(listed = false, host = "app.governance-and-rewards-portal-for-long-term-holders.example-of-a-very-long-domain-name.finance", fontScale = 2f)

        // The bounds are clipped to what the sheet shows, so the whole warning is on screen only when they are as tall as it is.
        val warning = compose.onNodeWithTag(CONNECT_WARNING_TAG).fetchSemanticsNode()
        assertEquals(warning.size.height.toFloat(), warning.boundsInRoot.height, 1f)
    }

    @Test
    @Config(qualifiers = "w360dp-h600dp-xhdpi")
    fun atLargeTextTheQuestionBreaksAfterADotAndKeepsItsMarkWithTheHost() {
        show(listed = true, fontScale = 2f)

        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("Connect to app.aave.com?").performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        assertBreaksOnlyAfterHostMarks(layout)
        assertTrue(layout.layoutInput.text.text.substring(layout.getLineStart(layout.lineCount - 1)).endsWith("com?"))
    }

    @Test
    fun aListedSiteSaysWhatItSeesAndHasNoWarning() {
        show(listed = true)

        compose.onNodeWithTag(CONNECT_WARNING_TAG).assertDoesNotExist()
        compose.onNodeWithText("Connect to app.aave.com?").assertIsDisplayed()
        compose.onNodeWithText("app.aave.com can see this address and its public balances, and can ask you to sign.").assertIsDisplayed()
        compose.onNodeWithTag(CONNECT_ADDRESS_TAG).assertIsDisplayed()
        compose.onNodeWithContentDescription("address 0xf39F, d6e5", substring = true).assertExists()
    }

    @Test
    fun changeListsTheAccountsOfTheChainAndChoosingOneReturnsToConnect() {
        show(listed = true)

        compose.onNodeWithText("Change").performClick()
        compose.onNodeWithText("Which Account?").assertIsDisplayed()
        compose.onNodeWithText("Only accounts that can use Ethereum are listed.").assertIsDisplayed()
        compose.onNodeWithText("Demo 1").performClick()

        compose.onNodeWithText("Which Account?").assertDoesNotExist()
        compose.onNodeWithText("Connect").performClick()
        assertEquals(listOf(accounts[1].address), connected)
    }

    @Test
    fun dontConnectDeclines() {
        show(listed = true)

        compose.onNodeWithText("Don't Connect").performClick()

        assertEquals(1, declined)
        assertEquals(emptyList(), connected)
    }

    /** #4237: the chosen account row is a selected radio, and another account's row is not selected. */
    @Test
    fun theChosenAccountRowIsASelectedRadioAndTheOthersAreNot() {
        show(listed = true)

        compose.onNodeWithText("Change").performClick()
        compose.onNodeWithText("Demo 0").assertIsSelected().assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
        compose.onNodeWithText("Demo 1").assertIsNotSelected()
    }

    @Test
    fun theAccountInitialsKeepBothLettersAtFontScaleTwo() {
        // "MW" is about the widest pair of initials there is.
        show(listed = true, fontScale = 2f, offered = listOf(SiteAccount("Mara Wolfe", accounts[0].address)))

        compose.onNodeWithText("Change").performClick()

        val node = compose.onNodeWithText("MW", useUnmergedTree = true).fetchSemanticsNode()
        val layout = mutableListOf<TextLayoutResult>().also { node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(it) }.single()
        assertEquals(1, layout.lineCount, "the initials are one line")
        assertEquals(2, layout.getLineEnd(0, visibleEnd = false), "both letters are on the line, none cut or broken off at font scale 2")
    }

    @Test
    fun onlyTheAccountsOfTheEthereumFamilyAreOffered() {
        val wallet = PairedWallet(
            id = "w1",
            name = "Demo",
            fingerprint = 1L,
            createdAtMs = 1L,
            bitcoin = emptyList(),
            evmAccounts = PairFixtures.evmAccounts(2),
            solana = listOf(ByteArray(32) { 1 }),
            algorand = listOf(ByteArray(32) { 2 }),
        )

        assertEquals(wallet.evmAddresses, wallet.siteWallet().accounts.map { it.address })
    }

    @Test
    fun theHandlerShowsTheRequestAndAnswersIt() = runBlocking {
        val handler = SheetRequestHandler()
        val request = SiteRequest.Connect(SiteOrigin.of("https://app.aave.com")!!, 1)

        val answer = async(start = CoroutineStart.UNDISPATCHED) { handler.handle(request) }
        assertEquals(request, handler.pending)
        assertEquals(PageProvider.PENDING, assertFailsWith<ProviderFailure> { handler.handle(request.copy(chainId = 2)) }.code)
        handler.connect(accounts[0].address)

        assertEquals(SiteAnswer.Connected(accounts[0].address), answer.await())
        assertNull(handler.pending)
    }

    @Test
    fun aDroppedRequestLeavesTheScreen() = runBlocking {
        val handler = SheetRequestHandler()
        val answer = async(start = CoroutineStart.UNDISPATCHED) { handler.handle(SiteRequest.Connect(SiteOrigin.of("https://jup.ag")!!, 1)) }

        answer.cancelAndJoin()

        assertNull(handler.pending)
        handler.decline()
    }
}
