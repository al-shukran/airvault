package app.lumio.market.provider

import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lumio.LumioVault
import app.lumio.data.db.LumioDatabase
import app.lumio.market.ConnectionStore
import app.lumio.ui.market.SheetRequestHandler
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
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

@RunWith(RobolectricTestRunner::class)
class EvmProviderTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val first = "0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266"
    private val second = "0x70997970C51812dc3A010C7d01b50e0d17dc79C8"
    private val site = "https://app.aave.com"

    private lateinit var database: LumioDatabase
    private lateinit var connections: ConnectionStore

    private var wallet: SiteWallet? = SiteWallet("w1", listOf(SiteAccount("Demo 0", first), SiteAccount("Demo 1", second)))
    private var url: String? = "$site/markets?x=1"
    private var chain = 1L
    private var answer: suspend (SiteRequest) -> SiteAnswer = { SiteAnswer.Connected(first) }
    private val asked = mutableListOf<SiteRequest>()
    private val read = mutableListOf<String>()
    private val sent = mutableListOf<JsonObject>()
    private var nextId = 0

    private val provider by lazy {
        EvmProvider(
            connections = connections,
            wallet = { wallet },
            chainId = { chain },
            pageUrl = { url },
            reads = { _, method, _ -> read.add(method).let { JsonPrimitive("0x2a") } },
            handler = { request -> asked.add(request).let { answer(request) } },
        )
    }

    private val channel = PageChannel { sent.add(Json.parseToJsonElement(it).jsonObject) }

    @Before
    fun open() {
        database = LumioDatabase.open(RuntimeEnvironment.getApplication(), File(tmp.root, "provider.db"))
        val session = VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { it.toByte() })
        connections = ConnectionStore(LumioVault(session, database).cache)
    }

    @After
    fun close() = database.close()

    private fun message(method: String, params: String? = null, from: String = site, mainFrame: Boolean = true): PageMessage {
        val tail = params?.let { ",\"params\":$it" }.orEmpty()
        return PageMessage("{\"id\":\"${++nextId}\",\"method\":\"$method\"$tail}", from, mainFrame)
    }

    /** Sends [method] and returns the one reply to it. */
    private suspend fun call(method: String, params: String? = null): JsonObject {
        provider.onMessage(message(method, params), channel)
        return sent.last { it["id"]?.jsonPrimitive?.content == nextId.toString() }
    }

    private fun JsonObject.result(): JsonElement = getValue("result")

    private fun JsonObject.code(): Int = getValue("error").jsonObject.getValue("code").jsonPrimitive.int

    private fun addresses(vararg held: String) = JsonArray(held.map(::JsonPrimitive))

    @Test
    fun nothingAboutTheWalletReachesThePageBeforeApproval() = runBlocking {
        assertEquals(addresses(), call("eth_accounts").result())
        assertEquals(JsonPrimitive("0x1"), call("eth_chainId").result())
        SiteReads.METHODS.forEach { assertEquals(4100, call(it, "[]").code(), it) }

        assertEquals(emptyList(), read)
        assertEquals(emptyList(), asked)
        assertTrue(sent.none { reply -> listOf(first, second).any { reply.toString().contains(it, ignoreCase = true) } })
    }

    @Test
    fun aMessageOverTheSizeCapIsAnsweredAndNotServed() = runBlocking {
        call("eth_requestAccounts")
        sent.clear()

        val data = "0".repeat(512 * 1024)
        assertEquals(-32005, call("eth_call", "[\"$data\"]").code())
        provider.onMessage(PageMessage("{\"method\":\"eth_call\",\"params\":[\"$data\"],\"id\":\"x\"}", site, true), channel)

        assertEquals(1, sent.size)
        assertEquals(emptyList(), read)
    }

    @Test
    fun aMessageThatIsNotServedStillMovesEventsToItsChannel() = runBlocking {
        call("eth_requestAccounts")
        val later = mutableListOf<String>()
        val data = "0".repeat(512 * 1024)
        provider.onMessage(PageMessage("{\"id\":\"x\",\"params\":\"$data\"}", site, true), PageChannel { later.add(it) })
        sent.clear()
        later.clear()

        connections.disconnect("w1", SiteOrigin.of(site)!!)
        provider.refresh()

        assertEquals(emptyList(), sent)
        assertTrue("accountsChanged" in later.single())
    }

    @Test
    fun aCancelledRequestIsStillAnswered() = runBlocking {
        answer = { awaitCancellation() }
        val open = launch(start = CoroutineStart.UNDISPATCHED) { provider.onMessage(message("eth_requestAccounts"), channel) }

        open.cancelAndJoin()

        assertEquals(-32603, sent.single().code())
        assertEquals(emptyList(), connections.list("w1"))
    }

    @Test
    fun aCancelledRequestOfAPageThatMovedOnIsNotAnswered() = runBlocking {
        answer = { awaitCancellation() }
        val open = launch(start = CoroutineStart.UNDISPATCHED) { provider.onMessage(message("eth_requestAccounts"), channel) }

        url = "https://evil.example/"
        open.cancelAndJoin()

        assertEquals(emptyList(), sent)
    }

    @Test
    fun aConnectRequestOfAnotherPageWhileTheSheetIsOpenIsAnsweredAsPending() = runBlocking {
        val sheet = SheetRequestHandler()
        answer = { sheet.handle(it) }
        val first = provider
        val other = EvmProvider(connections, { wallet }, { chain }, { url }, { _, _, _ -> JsonPrimitive("0x2a") }) { sheet.handle(it) }
        val open = launch(start = CoroutineStart.UNDISPATCHED) { first.onMessage(message("eth_requestAccounts"), channel) }
        try {
            withTimeout(5_000) {
                while (sheet.pending == null) yield()
                other.onMessage(message("eth_requestAccounts"), channel)
                assertEquals(-32002, sent.single().code())
                sheet.decline()
                open.join()
            }
        } finally {
            open.cancel()
        }
    }

    @Test
    fun aSigningRequestForAnotherAccountNeverReachesTheHandler() = runBlocking {
        call("eth_requestAccounts")
        asked.clear()

        listOf(
            "eth_signTransaction" to "[{\"from\":\"$second\"}]",
            "eth_sendTransaction" to "[{\"from\":\"$second\"}]",
            "eth_sendTransaction" to "[{\"from\":1}]",
            "personal_sign" to "[\"0x00\",\"$second\"]",
            "eth_signTypedData_v4" to "[\"$second\",\"{}\"]",
            // Swapped params: the second one is the message, even when the first is the connected account.
            "personal_sign" to "[\"$first\",\"0x00\"]",
        ).forEach { (method, params) -> assertEquals(4100, call(method, params).code(), "$method $params") }
        assertEquals(emptyList(), asked)

        answer = { SiteAnswer.Rejected }
        val own = first.lowercase()
        listOf(
            "eth_sendTransaction" to "[{\"from\":\"$own\"}]",
            "eth_sendTransaction" to "[{}]",
            "personal_sign" to "[\"0x00\",\"$own\"]",
            "eth_signTypedData_v4" to "[\"$own\",\"{}\"]",
        ).forEach { (method, params) -> assertEquals(4001, call(method, params).code(), "$method $params") }
    }

    @Test
    fun refreshPostsOnTheChannelOfTheNewestMessage() = runBlocking {
        call("eth_requestAccounts")
        val later = mutableListOf<String>()
        provider.onMessage(message("eth_accounts"), PageChannel { later.add(it) })
        sent.clear()
        later.clear()

        connections.disconnect("w1", SiteOrigin.of(site)!!)
        provider.refresh()

        assertEquals(emptyList(), sent)
        assertTrue("accountsChanged" in later.single())
    }

    @Test
    fun anIframeAnHttpPageAndAWrongOriginAreDropped() = runBlocking {
        provider.onMessage(message("eth_requestAccounts", mainFrame = false), channel)
        provider.onMessage(message("eth_requestAccounts", from = "https://evil.example"), channel)
        provider.onMessage(message("eth_requestAccounts", from = "null"), channel)
        url = "http://app.aave.com/"
        provider.onMessage(message("eth_requestAccounts", from = "http://app.aave.com"), channel)
        url = null
        provider.onMessage(message("eth_requestAccounts"), channel)

        assertEquals(emptyList(), sent)
        assertEquals(emptyList(), asked)
    }

    @Test
    fun aMessageThatIsNotACallIsDropped() = runBlocking {
        listOf("x", "[]", "{}", "{\"id\":1,\"method\":\"eth_accounts\"}").forEach {
            provider.onMessage(PageMessage(it, site, true), channel)
        }
        assertEquals(emptyList(), sent)
    }

    @Test
    fun aCallWithParamsThatAreNotAListIsAnsweredAndNeverLeftOpen() = runBlocking {
        assertEquals(4200, call("wallet_watchAsset", "{\"type\":\"ERC20\"}").code())
        assertEquals(addresses(), call("eth_accounts", "{}").result())
        call("eth_requestAccounts")
        assertEquals(-32602, call("eth_call", "{}").code())
        assertEquals(-32602, call("personal_sign", "\"0x00\"").code())

        assertEquals(emptyList(), read)
        assertEquals(1, asked.size)
    }

    @Test
    fun aWalletWithNoEthereumAccountIsNeverAsked() = runBlocking {
        wallet = SiteWallet("w1", emptyList())

        assertEquals(4100, call("eth_requestAccounts").code())

        assertEquals(emptyList(), asked)
    }

    @Test
    fun decliningOnTheSheetAnswersThePageWith4001() = runBlocking {
        val sheet = SheetRequestHandler()
        answer = { sheet.handle(it) }
        val open = launch(start = CoroutineStart.UNDISPATCHED) { provider.onMessage(message("eth_requestAccounts"), channel) }
        try {
            withTimeout(5_000) {
                while (sheet.pending == null) yield()
                sheet.decline()
                open.join()
            }
        } finally {
            open.cancel()
        }

        assertEquals(4001, sent.single().code())
        assertEquals(emptyList(), connections.list("w1"))
    }

    @Test
    fun dontConnectAnswers4001AndStoresNothing() = runBlocking {
        answer = { SiteAnswer.Rejected }

        assertEquals(4001, call("eth_requestAccounts").code())

        assertEquals(emptyList(), connections.list("w1"))
        assertEquals(addresses(), call("eth_accounts").result())
    }

    @Test
    fun connectIsAskedOnceAndTellsThePage() = runBlocking {
        answer = { SiteAnswer.Connected(second.lowercase()) }

        assertEquals(addresses(second), call("eth_requestAccounts").result())
        assertEquals(addresses(second), call("eth_requestAccounts").result())
        assertEquals(addresses(second), call("eth_accounts").result())

        assertEquals(listOf<SiteRequest>(SiteRequest.Connect(SiteOrigin.of(site)!!, 1)), asked)
        assertEquals(listOf<JsonElement>(addresses(second)), sent.filter { it["event"] == JsonPrimitive("accountsChanged") }.map { it.getValue("data") })
    }

    @Test
    fun permissionNeverPassesToAnotherOrigin() = runBlocking {
        call("eth_requestAccounts")
        listOf("https://evil.example", "https://app.aave.com:8443", "https://app.aave.com.evil.example").forEach { other ->
            url = "$other/"
            provider.onMessage(message("eth_accounts", from = other), channel)
            assertEquals(addresses(), sent.last().result(), other)
        }
    }

    @Test
    fun aSecondRequestWhileOneIsOpenIsRefused() = runBlocking {
        val decision = CompletableDeferred<SiteAnswer>()
        answer = { decision.await() }
        val open = launch(start = CoroutineStart.UNDISPATCHED) { provider.onMessage(message("eth_requestAccounts"), channel) }
        while (asked.isEmpty()) yield()

        assertEquals(-32002, call("eth_requestAccounts").code())
        decision.complete(SiteAnswer.Rejected)
        open.join()

        assertEquals(1, asked.size)
    }

    @Test
    fun aPageThatMovedOnWhileTheSheetWasOpenGetsNoPermissionAndNoAnswer() = runBlocking {
        answer = {
            url = "https://evil.example/"
            SiteAnswer.Connected(first)
        }

        provider.onMessage(message("eth_requestAccounts"), channel)

        assertEquals(emptyList(), connections.list("w1"))
        assertEquals(emptyList(), sent)
    }

    @Test
    fun aWalletSwitchedOrAnAccountOfNoWalletStoresNothing() = runBlocking {
        answer = {
            wallet = SiteWallet("w2", listOf(SiteAccount("Other 0", first)))
            SiteAnswer.Connected(first)
        }
        assertEquals(4001, call("eth_requestAccounts").code())

        answer = { SiteAnswer.Connected("0x000000000000000000000000000000000000dEaD") }
        assertEquals(4001, call("eth_requestAccounts").code())

        assertTrue(connections.list("w1").isEmpty() && connections.list("w2").isEmpty())
    }

    @Test
    fun noWalletCannotConnect() = runBlocking {
        wallet = null
        assertEquals(4100, call("eth_requestAccounts").code())
        assertEquals(emptyList(), asked)
    }

    @Test
    fun anAccountThatLeftTheWalletIsNotConnected() = runBlocking {
        call("eth_requestAccounts")
        wallet = SiteWallet("w1", listOf(SiteAccount("Demo 1", second)))

        assertEquals(addresses(), call("eth_accounts").result())
    }

    @Test
    fun everyReadMethodIsPassedOnAfterConnect() = runBlocking {
        call("eth_requestAccounts")

        SiteReads.METHODS.forEach { assertEquals(JsonPrimitive("0x2a"), call(it, "[]").result(), it) }

        assertEquals(SiteReads.METHODS.toList(), read)
    }

    @Test
    fun signingAnswers4200AndOnlyAConnectedOriginReachesTheHandler() = runBlocking {
        val signing = listOf("eth_signTransaction", "eth_sendTransaction", "personal_sign", "eth_signTypedData_v4")
        signing.forEach { assertEquals(4200, call(it, "[]").code(), it) }
        assertEquals(emptyList(), asked)

        call("eth_requestAccounts")
        asked.clear()
        answer = { SiteAnswer.Unsupported }
        signing.forEach { assertEquals(4200, call(it, "[\"$first\",\"$first\"]").code(), it) }

        val origin = SiteOrigin.of(site)!!
        val params = addresses(first, first)
        assertEquals(
            listOf<SiteRequest>(
                SiteRequest.SignTransaction(origin, 1, first, params),
                SiteRequest.SendTransaction(origin, 1, first, params),
                SiteRequest.PersonalSign(origin, 1, first, params),
                SiteRequest.TypedData(origin, 1, first, params),
            ),
            asked,
        )
    }

    @Test
    fun everyOtherMethodAnswers4200EvenWhenConnected() = runBlocking {
        call("eth_requestAccounts")
        listOf(
            "eth_sign", "eth_signTypedData", "eth_signTypedData_v3", "eth_sendRawTransaction", "wallet_switchEthereumChain",
            "wallet_addEthereumChain", "wallet_requestPermissions", "wallet_sendCalls", "eth_subscribe", "net_version",
        ).forEach { assertEquals(4200, call(it, "[]").code(), it) }
        assertEquals(emptyList(), read)
    }

    @Test
    fun refreshTellsOnlyTheCurrentPageWhatChanged() = runBlocking {
        call("eth_requestAccounts")
        sent.clear()
        provider.refresh()
        assertEquals(emptyList(), sent)

        chain = 10
        connections.disconnect("w1", SiteOrigin.of(site)!!)
        provider.refresh()
        assertEquals(listOf<JsonElement?>(JsonPrimitive("chainChanged"), JsonPrimitive("accountsChanged")), sent.map { it["event"] })
        assertEquals(listOf<JsonElement?>(JsonPrimitive("0xa"), addresses()), sent.map { it["data"] })

        sent.clear()
        url = "https://evil.example/"
        chain = 1
        provider.refresh()
        assertEquals(emptyList(), sent)
    }

    @Test
    fun aFailureInsideLumioIsAnInternalErrorThatCarriesNothing() = runBlocking {
        answer = { throw IllegalStateException("secret detail") }

        val reply = call("eth_requestAccounts")

        assertEquals(-32603, reply.code())
        assertTrue("secret" !in reply.toString())
        answer = { SiteAnswer.Connected(first) }
        assertEquals(addresses(first), call("eth_requestAccounts").result())
    }

    @Test
    fun theScriptRunsOnlyInTheTopFrameOfAnHttpsPageAndAnnouncesItself() {
        val script = ProviderScript.source
        assertTrue("if (window !== window.top || location.protocol !== 'https:') return;" in script)
        assertTrue("window.${ProviderScript.BRIDGE_NAME}" in script)
        assertTrue("eip6963:announceProvider" in script && "eip6963:requestProvider" in script)
        assertTrue("BRIDGE_NAME" !in script && "'ICON'" !in script)
    }

    @Test
    fun anOriginIsAnHttpsSchemeHostAndPort() {
        assertEquals("https://app.aave.com", SiteOrigin.of("https://APP.Aave.com:443/path#x")?.value)
        assertEquals("https://app.aave.com:8443", SiteOrigin.of("https://app.aave.com:8443")?.value)
        assertEquals("evil.example", SiteOrigin.of("https://app.aave.com@evil.example/")?.host)
        // The first letter is Cyrillic, so the host must not read as aave.com.
        assertTrue(SiteOrigin.of("https://аave.com/")!!.host.startsWith("xn--"))
        listOf(null, "", "null", "http://app.aave.com", "file:///x", "data:text/html,x", "blob:https://app.aave.com/1", "about:blank")
            .forEach { assertNull(SiteOrigin.of(it), it) }
    }
}
