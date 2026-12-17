package app.lumio.ui.market

import android.net.Uri
import android.webkit.WebView
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.webkit.WebMessageCompat
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LocalReducedMotion
import app.lumio.LumioApp
import app.lumio.LumioVault
import app.lumio.data.db.LumioDatabase
import app.lumio.data.provider.ProviderError
import app.lumio.evm.EvmSettings
import app.lumio.evm.EvmSettingsStore
import app.lumio.market.BrowserVisit
import app.lumio.market.ConnectionStore
import app.lumio.market.ListedOrigins
import app.lumio.market.MarketChainFamily
import app.lumio.market.provider.PageChannel
import app.lumio.market.provider.PageMessage
import app.lumio.market.provider.ProviderFailure
import app.lumio.market.provider.SiteAccount
import app.lumio.market.provider.SiteOrigin
import app.lumio.market.provider.SiteReads
import app.lumio.market.provider.SiteWallet
import app.lumio.market.sign.SiteBroadcast
import app.lumio.send.SubmitState
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.kit.breakableHost
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.plus
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The provider as the browser hosts it: the Connect sheet over the page, the account in the bar, and what ends an open request. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h780dp-xhdpi")
class SiteSessionTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private val address = "0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266"
    private val origin = SiteOrigin.of("https://app.aave.com")!!
    private val visit = BrowserVisit("https://app.aave.com/") { it == "app.aave.com" }
    private var url = "https://app.aave.com/"
    private val sent = mutableListOf<String>()

    private lateinit var database: LumioDatabase
    private lateinit var session: VaultSession
    private lateinit var vault: LumioVault
    private lateinit var connections: ConnectionStore
    private lateinit var site: SiteSession

    @Before
    fun open() {
        database = LumioDatabase.open(RuntimeEnvironment.getApplication(), File(tmp.root, "site.db"))
        session = VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { it.toByte() })
        vault = LumioVault(session, database)
        connections = ConnectionStore(vault.cache)
    }

    @After
    fun close() = database.close()

    private fun show(solana: String = "") = compose.setContent {
        val scope = rememberCoroutineScope()
        if (!this::site.isInitialized) {
            site = SiteSession(
                connections = connections,
                readWallet = { SiteWallet("w1", listOf(SiteAccount("Demo 0", if (it == MarketChainFamily.SOLANA) solana else address))) },
                pageUrl = { url },
                reads = SiteReads { _, _, _ -> JsonPrimitive("0x0") },
                scope = scope,
                blockhashValid = { true },
                networkName = { mapOf(1L to "Ethereum", 8453L to "Base")[it] },
            )
        }
        CompositionLocalProvider(LocalReducedMotion provides true) {
            ClearAirTheme {
                BrowserScreen(
                    visit = visit,
                    network = site.networkOn(visit.host)?.name ?: ListedOrigins.familyOf(visit.host).siteNetwork,
                    networkIcon = AssetIconSpec.Chain(null),
                    onClose = {},
                    onLock = {},
                    onOpenLink = {},
                    account = site.accountOn(visit.host),
                    sheet = {
                        SiteConnectSheet(site, visit)
                        SiteNetworkSheet(site, visit) { AssetIconSpec.Letter(it.name.take(1)) }
                    },
                ) { Box(it) }
            }
        }
    }

    private fun ask(from: String = origin.value) = compose.runOnIdle {
        site.receive(PageMessage("{\"id\":\"1\",\"method\":\"eth_requestAccounts\"}", from, true), PageChannel { sent.add(it) })
    }

    private fun shows(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun await(condition: () -> Boolean) = compose.waitUntil(5_000) { condition() }

    private fun goTo(page: String) = compose.runOnIdle {
        url = page
        visit.back(page)
        visit.committed(page)
        site.pageShown()
    }

    private fun stored() = runBlocking { connections.get("w1", origin) }

    private fun send(message: String) = compose.runOnIdle {
        site.receive(PageMessage(message, origin.value, true), PageChannel { sent.add(it) })
    }

    private fun askSwitch(chainId: String) = send("{\"id\":\"9\",\"method\":\"wallet_switchEthereumChain\",\"params\":[{\"chainId\":\"$chainId\"}]}")

    private fun connectFirst() {
        runBlocking { connections.connect("w1", origin, address) }
        show()
        send("{\"id\":\"0\",\"method\":\"eth_accounts\"}")
        await { shows("Ethereum · Demo 0") }
        sent.clear()
    }

    @Test
    fun aSwitchRequestOpensItsSheetAndTheBarThenNamesTheNewNetwork() {
        connectFirst()
        askSwitch("0x2105")
        await { shows("Switch to Base?") }
        assertEquals(true, shows("Requested by app.aave.com"))
        assertEquals(true, shows("Your address is the same on both networks. Switching moves no funds."))

        compose.onNodeWithText("Switch to Base").performClick()

        await { shows("Base · Demo 0") }
        await { !shows("Switch to Base?") }
        assertEquals(8453L, stored()?.chainId)
        assertEquals(true, sent.any { "chainChanged" in it && "0x2105" in it })
    }

    @Test
    fun stayClosesTheSwitchSheetAndRejects() {
        connectFirst()
        askSwitch("0x2105")
        await { shows("Switch to Base?") }

        compose.onNodeWithText("Stay on Ethereum").performClick()

        await { !shows("Switch to Base?") && sent.any { "4001" in it } }
        assertNull(stored()?.chainId)
    }

    @Test
    fun anUnknownNetworkShowsItsSheetAndTheSiteGetsAnError() {
        connectFirst()
        askSwitch("0x7a69")
        await { shows("Network Not in Lumio") }
        assertEquals(true, shows("asked to use a network with chain ID 31337, which Lumio does not have."))

        compose.onNodeWithText("Back to app.aave.com".breakableHost()).performClick()

        await { !shows("Network Not in Lumio") && sent.any { "4001" in it } }
        assertNull(stored()?.chainId)
    }

    @Test
    fun anotherSiteInTheViewDeclinesTheSwitch() {
        connectFirst()
        askSwitch("0x2105")
        await { shows("Switch to Base?") }

        goTo("https://beefy.finance/")

        await { !shows("Switch to Base?") }
        compose.runOnIdle { assertNull(site.requests.networks.pending) }
        assertNull(stored()?.chainId)
    }

    @Test
    fun aNetworkSheetAndAConnectSheetAreNeverOpenTogether() {
        show()
        ask()
        await { shows("Connect to app.aave.com?") }

        askSwitch("0x7a69")

        await { sent.any { "-32002" in it } }
        compose.runOnIdle { assertNull(site.requests.networks.pending) }
    }

    @Test
    fun aSiteDisconnectedWhileItsPageIsOpenIsTold() {
        connectFirst()

        runBlocking { connections.disconnect("w1", origin) }

        await { sent.any { "accountsChanged" in it && "[]" in it } }
        await { shows("Ethereum · Not Connected") }
    }

    @Test
    fun aSolanaAppReachedFromAnEthereumVisitConnectsItsSolanaAccountThroughTheSameSheet() {
        val solana = "4BZp4ci5rhNYqbayj1uppeTas1osK2Q4b74x7UENC5Hd"
        val jupiter = SiteOrigin.of("https://jup.ag")!!
        show(solana)
        goTo("https://jup.ag/")
        compose.runOnIdle { site.receive(PageMessage("{\"id\":\"1\",\"method\":\"connect\"}", jupiter.value, true), PageChannel { sent.add(it) }) }
        await { shows("Connect to jup.ag?") }
        assertEquals(true, shows("Solana · Not Connected"))

        compose.onNodeWithText("Connect").performClick()

        await { shows("Solana · Demo 0") }
        assertEquals(solana, runBlocking { connections.get("w1", jupiter) }?.address)
    }

    @Test
    fun anEthereumSiteReachedFromASolanaAppIsServedByTheEthereumProvider() {
        url = "https://jup.ag/"
        show("4BZp4ci5rhNYqbayj1uppeTas1osK2Q4b74x7UENC5Hd")
        goTo("https://app.aave.com/")
        ask()

        await { shows("Connect to app.aave.com?") }
        compose.onNodeWithText("Connect").performClick()

        await { shows("Ethereum · Demo 0") }
        assertEquals(address, stored()?.address)
    }

    @Test
    fun aConnectRequestOpensTheSheetAndTheBarThenNamesTheAccount() {
        show()
        ask()
        await { shows("Connect to app.aave.com?") }
        assertEquals(true, shows("Ethereum · Not Connected"))
        compose.onNodeWithTag(CONNECT_MARK_TAG, useUnmergedTree = true).assertExists()

        compose.onNodeWithText("Connect").performClick()

        await { shows("Ethereum · Demo 0") }
        await { !shows("Connect to app.aave.com?") }
        assertEquals(address, stored()?.address)
        assertEquals(listOf("accountsChanged" in sent[0], address in sent[1]), listOf(true, true))
    }

    @Test
    fun anotherSiteInTheViewDeclinesTheRequestAndShowsNoAccount() {
        show()
        ask()
        await { shows("Connect to app.aave.com?") }

        goTo("https://beefy.finance/")

        await { !shows("Connect to app.aave.com?") }
        compose.runOnIdle { assertNull(site.requests.pending) }
        assertNull(stored())
    }

    @Test
    fun theLeaveSheetIsNeverUnderTheConnectSheet() {
        show()
        ask()
        await { shows("Connect to app.aave.com?") }

        compose.runOnIdle { visit.link("https://beefy.finance/") }

        await { shows("Leave app.aave.com?") && !shows("Connect to app.aave.com?") }
        compose.runOnIdle { visit.stay() }
        await { shows("Connect to app.aave.com?") }
    }

    @Test
    fun openingTheHeldLinkDeclinesTheRequestBeforeTheNextPageShows() {
        show()
        ask()
        await { shows("Connect to app.aave.com?") }
        compose.runOnIdle { visit.link("https://beefy.finance/") }
        await { shows("Leave app.aave.com?") }

        compose.runOnIdle { visit.open() }
        compose.waitForIdle()

        compose.runOnIdle { assertNull(site.requests.pending) }
        await { !shows("Connect to app.aave.com?") }
        assertNull(stored())
    }

    @Test
    fun anUnlistedSiteIsWarnedAbout() {
        show()
        goTo("https://beefy.finance/")
        ask("https://beefy.finance")

        await { shows("Connect to beefy.finance?") }
        compose.onNodeWithTag(CONNECT_WARNING_TAG).assertExists()
    }

    @Test
    fun theBarNamesAnAccountOnlyOnTheConnectedSite() {
        runBlocking { connections.connect("w1", origin, address) }
        show()

        compose.runOnIdle { site.pageShown() }
        await { shows("Ethereum · Demo 0") }

        // The bar's host changes before the permission is read again.
        compose.runOnIdle { visit.committed("https://beefy.finance/") }
        await { shows("Ethereum · Not Connected") }

        goTo("https://beefy.finance/")
        await { shows("Ethereum · Not Connected") }
    }

    @Test
    fun theViewReportsEveryPageItShows() {
        var shown = 0
        val web = WebView(RuntimeEnvironment.getApplication()).apply { browse(visit, onGone = {}, onShown = { shown++ }) }

        shadowOf(web).webViewClient.doUpdateVisitedHistory(web, "https://app.aave.com/markets", false)

        assertEquals(1, shown)
    }

    @Test
    fun aMessageThatIsNotTextIsDropped() {
        val from = Uri.parse("https://app.aave.com")

        assertNull(pageMessage(WebMessageCompat(byteArrayOf(1)), from, true))
        assertEquals(PageMessage("{}", "https://app.aave.com", false), pageMessage(WebMessageCompat("{}"), from, false))
    }

    @Test
    fun aSwitchedOffEthereumSendsNoRead() {
        val app = RuntimeEnvironment.getApplication() as LumioApp
        EvmSettingsStore.write(session, EvmSettings(enabled = emptySet()))

        val failure = assertFailsWith<ProviderFailure> { runBlocking { siteReads(app, vault).read(1, "eth_blockNumber", JsonArray(emptyList())) } }

        assertEquals(4901, failure.code)
    }

    /** A document change while the page of a send that may have reached the network is open gives the send up as Back does (#3974). */
    @Test
    fun aDocumentChangeGivesUpAnUnknownOutcomeSendAsBackDoes() = runBlocking {
        val scope = this + SupervisorJob()
        try {
            val site = SiteSession(
                connections = connections,
                readWallet = { SiteWallet("w1", listOf(SiteAccount("Demo 0", address))) },
                pageUrl = { url },
                reads = SiteReads { _, _, _ -> JsonPrimitive("0x0") },
                scope = scope,
                blockhashValid = { true },
            )
            val answer = async { runCatching { site.sends.send(origin.shown, SiteBroadcast("Ethereum") { throw ProviderError.Unreadable("The endpoint reported another hash.") }) } }
            withTimeout(5_000) { while (site.sends.sending?.machine?.state?.value !is SubmitState.Failed) delay(10) }
            assertEquals(true, (site.sends.sending!!.machine.state.value as SubmitState.Failed).unknown)

            site.documentLeft()

            assertNull(site.sends.sending)
            assertFalse(site.sends.busy)
            val failure = withTimeout(5_000) { answer.await() }.exceptionOrNull() as ProviderFailure
            assertEquals("Lumio could not confirm that the transaction was sent. It may have reached Ethereum.", failure.message)
        } finally {
            scope.cancel()
        }
    }
}
