package app.lumio.ui.market

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.ui.camera.EntryGesture
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LocalReducedMotion
import app.lumio.LumioVault
import app.lumio.data.config.DisplaySettings
import app.lumio.data.config.FinishSetup
import app.lumio.data.config.TransactionSettings
import app.lumio.data.db.LumioDatabase
import app.lumio.market.ConnectedSite
import app.lumio.market.ConnectionStore
import app.lumio.market.MarketChainFamily
import app.lumio.market.connectedSites
import app.lumio.market.provider.EvmProvider
import app.lumio.market.provider.PageChannel
import app.lumio.market.provider.PageMessage
import app.lumio.market.provider.SiteAccount
import app.lumio.market.provider.SiteAnswer
import app.lumio.market.provider.SiteOrigin
import app.lumio.market.provider.SiteRequest
import app.lumio.market.provider.SiteWallet
import app.lumio.ui.settings.SettingsFacts
import app.lumio.ui.settings.SettingsPage
import app.lumio.ui.settings.settingsRows
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Connected Sites row of Settings and its page: the count, the order, Disconnect and the empty page. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h780dp-xhdpi")
class ConnectedSitesTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private val address = "0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266"
    private val solana = "4BZp4ci5rhNYqbayj1uppeTas1osK2Q4b74x7UENC5Hd"
    private val aave = SiteOrigin.of("https://app.aave.com")!!
    private val jupiter = SiteOrigin.of("https://jup.ag")!!
    private val beefy = SiteOrigin.of("https://beefy.finance")!!
    private var clock = 0L
    private var sites: List<ConnectedSite> by mutableStateOf(emptyList())

    private lateinit var database: LumioDatabase
    private lateinit var connections: ConnectionStore

    @Before
    fun open() {
        database = LumioDatabase.open(RuntimeEnvironment.getApplication(), File(tmp.root, "sites.db"))
        val session = VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { it.toByte() })
        connections = ConnectionStore(LumioVault(session, database).cache) { ++clock }
    }

    @After
    fun close() = database.close()

    private fun read(): List<ConnectedSite> = runBlocking {
        connectedSites(
            connections.list("w1"),
            SiteWallet("w1", listOf(SiteAccount("Demo 0", address))),
            SiteWallet("w1", listOf(SiteAccount("Demo 0", solana))),
        ) { mapOf(1L to "Ethereum", 8453L to "Base")[it] }
    }

    private fun show() {
        sites = read()
        compose.setContent {
            CompositionLocalProvider(LocalReducedMotion provides true) {
                ClearAirTheme {
                    ConnectedSitesPage(sites, offline = null, onBack = {}, onLock = {}) { origin ->
                        runBlocking { connections.disconnect("w1", origin) }
                        sites = read()
                    }
                }
            }
        }
    }

    private fun shows(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun theSettingsRowCountsTheSites() {
        val facts = SettingsFacts(DisplaySettings(), TransactionSettings(), 3, false, 9, 11, 1, 2, FinishSetup())
        fun row(sites: Int?) = settingsRows(facts, EntryGesture.DEFAULT, "0.1.0", sites)
        fun summary(sites: Int) = row(sites).single { it.page == SettingsPage.CONNECTED_SITES }.summary

        assertEquals("No site is connected", summary(0))
        assertEquals("1 site can ask you to sign", summary(1))
        assertEquals("3 sites can ask you to sign", summary(3))
        assertEquals(SettingsPage.APPROVALS, row(0)[row(0).indexOfFirst { it.page == SettingsPage.CONNECTED_SITES } - 1].page)
        assertEquals(emptyList(), row(null).filter { it.page == SettingsPage.CONNECTED_SITES })
    }

    @Test
    fun sitesAreListedNewestFirstWithTheirAppNetworkAndAccount() = runBlocking<Unit> {
        connections.connect("w1", beefy, address)
        connections.connect("w1", jupiter, solana)
        connections.connect("w1", aave, address)
        connections.setChain("w1", aave, 8453L)

        val listed = read()

        assertEquals(listOf(aave, jupiter, beefy), listed.map { it.origin })
        assertEquals(listOf("Aave", "Jupiter", null), listed.map { it.app })
        assertEquals(listOf("Base", "Solana", "Ethereum"), listed.map { it.network })
        assertEquals(listOf("Demo 0", "Demo 0", "Demo 0"), listed.map { it.account })
    }

    @Test
    fun aListedSiteKeepsItsNameAndLogoWithOrWithoutWww() = runBlocking<Unit> {
        connections.connect("w1", SiteOrigin.of("https://asterdex.com")!!, address)
        connections.connect("w1", SiteOrigin.of("https://www.app.aave.com")!!, address)
        connections.connect("w1", SiteOrigin.of("https://www.jup.ag")!!, solana)
        connections.connect("w1", SiteOrigin.of("https://app.aave.com:8443")!!, address)

        assertEquals(listOf(null, "Jupiter", "Aave", "Aster"), read().map { it.app })
        assertNotNull(markOf("asterdex.com"))
        assertNotNull(markOf("www.app.aave.com"))
        assertNotNull(markOf("www.jup.ag", MarketChainFamily.SOLANA))
        assertNull(markOf("app.aave.com:8443"))
    }

    @Test
    fun aDisconnectedSiteHasToAskAgain() {
        runBlocking { connections.connect("w1", aave, address) }
        show()

        compose.onNodeWithText("app.aave.com").performClick()
        assertEquals(true, shows("Disconnect app.aave.com?"))
        assertEquals(true, shows("app.aave.com has to ask again before Lumio gives it this address."))
        assertEquals(true, shows("Disconnecting does not revoke token approvals or trading keys that you signed."))
        compose.onNodeWithText("Disconnect").performClick()
        compose.waitForIdle()

        assertNull(runBlocking { connections.get("w1", aave) })
        assertEquals(true, shows("No Connected Sites"))
        val asked = mutableListOf<SiteRequest>()
        val replies = mutableListOf<String>()
        val provider = EvmProvider(
            connections = connections,
            wallet = { SiteWallet("w1", listOf(SiteAccount("Demo 0", address))) },
            chainId = { 1L },
            pageUrl = { "https://app.aave.com/" },
            reads = { _, _, _ -> JsonPrimitive("0x0") },
            handler = { request -> asked.add(request).let { SiteAnswer.Rejected } },
        )
        runBlocking {
            listOf("eth_accounts", "eth_requestAccounts").forEach { method ->
                provider.onMessage(PageMessage("{\"id\":\"1\",\"method\":\"$method\"}", aave.value, true), PageChannel { replies.add(it) })
            }
        }
        assertEquals(true, "\"result\":[]" in replies.first())
        assertEquals(listOf<SiteRequest>(SiteRequest.Connect(aave, 1L)), asked)
    }

    @Test
    fun keepConnectedRemovesNothing() {
        runBlocking { connections.connect("w1", aave, address) }
        show()

        compose.onNodeWithText("app.aave.com").performClick()
        compose.onNodeWithText("Keep Connected").performClick()
        compose.waitForIdle()

        assertEquals(address, runBlocking { connections.get("w1", aave) }?.address)
        assertEquals(false, shows("Disconnect app.aave.com?"))
    }

    @Test
    fun withNoSiteThePageSaysSo() {
        show()

        assertEquals(true, shows("No Connected Sites"))
        assertEquals(true, shows("A site shows here after you connect to it."))
    }
}
