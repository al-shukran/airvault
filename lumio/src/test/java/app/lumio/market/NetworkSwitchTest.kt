package app.lumio.market

import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lumio.LumioApp
import app.lumio.LumioVault
import app.lumio.data.db.LumioDatabase
import app.lumio.evm.EvmCatalog
import app.lumio.evm.EvmSettings
import app.lumio.evm.EvmSettingsStore
import app.lumio.market.provider.EvmProvider
import app.lumio.market.provider.PageChannel
import app.lumio.market.provider.PageMessage
import app.lumio.market.provider.SiteAccount
import app.lumio.market.provider.SiteAnswer
import app.lumio.market.provider.SiteNetwork
import app.lumio.market.provider.SiteOrigin
import app.lumio.market.provider.SiteRequest
import app.lumio.market.provider.SiteWallet
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** `wallet_switchEthereumChain` and `wallet_addEthereumChain` with Lumio's own catalogue of networks. */
@RunWith(RobolectricTestRunner::class)
class NetworkSwitchTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val address = "0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266"
    private val site = "https://app.uniswap.org"
    private val origin = SiteOrigin.of(site)!!
    private val base = 8453L

    private lateinit var database: LumioDatabase
    private lateinit var session: VaultSession
    private lateinit var connections: ConnectionStore

    private var wallet: SiteWallet? = SiteWallet("w1", listOf(SiteAccount("Demo 0", address)))
    private var url: String? = "$site/swap"
    private var answer: suspend (SiteRequest) -> SiteAnswer = { SiteAnswer.Switched }
    private val asked = mutableListOf<SiteRequest>()
    private val reads = mutableListOf<Long>()
    private val sent = mutableListOf<JsonObject>()
    private var nextId = 0

    private val provider by lazy {
        val registry = (RuntimeEnvironment.getApplication() as LumioApp).registry
        EvmProvider(
            connections = connections,
            wallet = { wallet },
            chainId = { FIRST_CHAIN_ID },
            pageUrl = { url },
            reads = { chain, _, _ -> reads.add(chain).let { JsonPrimitive("0x0") } },
            networkName = { id -> EvmCatalog.chains(registry, EvmSettingsStore.read(session)).firstOrNull { it.chainId == id }?.name },
            handler = { request -> asked.add(request).let { answer(request) } },
        )
    }

    private val channel = PageChannel { sent.add(Json.parseToJsonElement(it).jsonObject) }

    @Before
    fun open() {
        database = LumioDatabase.open(RuntimeEnvironment.getApplication(), File(tmp.root, "switch.db"))
        session = VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { it.toByte() })
        connections = ConnectionStore(LumioVault(session, database).cache)
    }

    @After
    fun close() = database.close()

    private fun connect() = runBlocking { connections.connect("w1", origin, address) }

    private suspend fun call(method: String, params: String? = null): JsonObject {
        val id = (++nextId).toString()
        val tail = params?.let { ",\"params\":$it" }.orEmpty()
        provider.onMessage(PageMessage("{\"id\":\"$id\",\"method\":\"$method\"$tail}", site, true), channel)
        return sent.last { it["id"]?.jsonPrimitive?.content == id }
    }

    private suspend fun switch(chainId: String, method: String = "wallet_switchEthereumChain") = call(method, "[{\"chainId\":\"$chainId\"}]")

    private fun JsonObject.code(): Int? = get("error")?.jsonObject?.getValue("code")?.jsonPrimitive?.int

    private fun events() = sent.mapNotNull { reply -> reply["event"]?.let { it.jsonPrimitive.content to reply.getValue("data") } }

    private fun stored() = runBlocking { connections.get("w1", origin) }

    private suspend fun chainOfPage() = call("eth_chainId").getValue("result").jsonPrimitive.content

    @Test
    fun switchingAsksThenMovesTheSiteAndTellsThePage() = runBlocking {
        connect()

        assertEquals(JsonNull, switch("0x2105").getValue("result"))

        val request = asked.single() as SiteRequest.SwitchNetwork
        assertEquals(SiteNetwork(FIRST_CHAIN_ID, "Ethereum"), request.from)
        assertEquals(SiteNetwork(base, "Base"), request.to)
        assertEquals(SiteAccount("Demo 0", address), request.account)
        assertEquals(listOf("chainChanged" to JsonPrimitive("0x2105")), events())
        assertEquals("0x2105", chainOfPage())
        call("eth_getBalance", "[\"$address\",\"latest\"]")
        assertEquals(listOf(base), reads)
    }

    @Test
    fun aSigningRequestCarriesTheChainTheSiteWasSwitchedTo() = runBlocking {
        connect()
        switch("0x2105")

        answer = { SiteAnswer.Rejected }
        call("eth_sendTransaction", "[{\"from\":\"$address\"}]")

        assertEquals(base, (asked.last() as SiteRequest.SendTransaction).chainId)
    }

    @Test
    fun theOwnerIsAskedOnEveryRequestAlsoARepeat() = runBlocking {
        connect()
        answer = { SiteAnswer.Rejected }
        switch("0x2105")
        switch("0x2105")
        answer = { SiteAnswer.Switched }
        switch("0x2105")
        switch("0x1")
        switch("0x2105", "wallet_addEthereumChain")

        assertEquals(5, asked.size)
    }

    @Test
    fun theNetworkTheSiteIsOnNeedsNoSwitch() = runBlocking {
        connect()

        assertEquals(JsonNull, switch("0x1").getValue("result"))

        assertEquals(emptyList(), asked)
        assertEquals(emptyList(), events())
    }

    @Test
    fun stayAnswersRejectedAndChangesNothing() = runBlocking {
        connect()
        answer = { SiteAnswer.Rejected }

        assertEquals(4001, switch("0x2105").code())

        assertNull(stored()?.chainId)
        assertEquals("0x1", chainOfPage())
        assertEquals(emptyList(), events())
    }

    @Test
    fun anUnknownNetworkIsRefusedAndNoSettingChanges() = runBlocking {
        connect()
        // Whatever the handler answers, nothing is added.
        answer = { SiteAnswer.Switched }

        listOf("wallet_switchEthereumChain", "wallet_addEthereumChain").forEach { method ->
            val params = "[{\"chainId\":\"0x7a69\",\"chainName\":\"Mine\",\"rpcUrls\":[\"https://rpc.example\"]}]"
            assertEquals(4001, call(method, params).code(), method)
        }

        assertEquals(listOf(31337L, 31337L), asked.map { (it as SiteRequest.UnknownNetwork).chainId })
        assertNull(stored()?.chainId)
        assertNull(session.getVaultRecord(EvmSettings.RECORD))
    }

    @Test
    fun aKnownNetworkThatIsOffIsNotSwitchedOn() = runBlocking {
        connect()

        switch("0x2105", "wallet_addEthereumChain")

        assertEquals(false, base in EvmSettingsStore.read(session).enabled)
        assertNull(session.getVaultRecord(EvmSettings.RECORD))
    }

    @Test
    fun aSiteThatIsNotConnectedIsNotAskedAboutAndGetsNoPermission() = runBlocking {
        assertEquals(4100, switch("0x2105").code())

        assertEquals(emptyList(), asked)
        assertNull(stored())
    }

    @Test
    fun aMalformedChainIdAsksNothing() = runBlocking {
        connect()

        listOf("8453", "0x", "0x0", "0x-1", "0x10000000000000000", "").forEach { assertEquals(-32602, switch(it).code(), it) }
        assertEquals(-32602, call("wallet_switchEthereumChain").code())

        assertEquals(emptyList(), asked)
    }

    @Test
    fun nothingIsStoredWhenTheWalletOrThePageChangedWhileTheOwnerDecided() = runBlocking {
        connect()
        answer = {
            wallet = SiteWallet("w2", listOf(SiteAccount("Other", address)))
            SiteAnswer.Switched
        }
        assertEquals(4001, switch("0x2105").code())
        assertNull(stored()?.chainId)

        wallet = SiteWallet("w1", listOf(SiteAccount("Demo 0", address)))
        answer = {
            url = "https://other.example/"
            SiteAnswer.Switched
        }
        provider.onMessage(PageMessage("{\"id\":\"x\",\"method\":\"wallet_switchEthereumChain\",\"params\":[{\"chainId\":\"0x2105\"}]}", site, true), channel)
        assertNull(stored()?.chainId)
    }

    @Test
    fun nothingIsStoredWhenTheSitesAccountChangedWhileTheOwnerDecided() = runBlocking {
        val other = "0x70997970C51812dc3A010C7d01b50e0d17dc79C8"
        wallet = SiteWallet("w1", listOf(SiteAccount("Demo 0", address), SiteAccount("Demo 1", other)))
        connect()
        answer = {
            connections.connect("w1", origin, other)
            SiteAnswer.Switched
        }

        assertEquals(4001, switch("0x2105").code())

        assertNull(stored()?.chainId)
    }

    @Test
    fun disconnectingTellsThePageItIsBackOnEthereum() = runBlocking {
        connect()
        switch("0x2105")
        sent.clear()

        connections.disconnect("w1", origin)
        provider.refresh()

        assertEquals(listOf("chainChanged", "accountsChanged"), events().map { it.first })
        assertEquals("0x1", chainOfPage())
    }
}
