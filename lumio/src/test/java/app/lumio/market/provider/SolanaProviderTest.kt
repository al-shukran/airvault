package app.lumio.market.provider

import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lumio.LumioVault
import app.lumio.data.db.LumioDatabase
import app.lumio.market.ConnectionStore
import app.lumio.market.solanaSiteWallet
import app.lumio.pair.PairedAccount
import app.lumio.pair.PairedWallet
import fr.acinq.bitcoin.Base58
import java.io.File
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class SolanaProviderTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val key = ByteArray(32) { (it + 1).toByte() }
    private val paired = PairedWallet(
        id = "w1",
        name = "Demo",
        fingerprint = 1,
        createdAtMs = 0,
        bitcoin = emptyList(),
        evmAccounts = listOf(PairedAccount(0, "0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266", null, null, null)),
        solana = listOf(key, ByteArray(32) { (it + 40).toByte() }),
    )
    private val first = Base58.encode(key)
    private val second = Base58.encode(paired.solana[1])
    private val site = "https://jup.ag"
    private val origin = SiteOrigin.of(site)!!

    private lateinit var database: LumioDatabase
    private lateinit var connections: ConnectionStore

    private var wallet: SiteWallet? = paired.solanaSiteWallet()
    private var url: String? = "$site/swap"
    private var answer: suspend (SiteRequest) -> SiteAnswer = { SiteAnswer.Connected(first) }
    private val asked = mutableListOf<SiteRequest>()
    private val sent = mutableListOf<JsonObject>()

    private val provider by lazy {
        SolanaProvider(
            connections = connections,
            wallet = { wallet },
            pageUrl = { url },
            handler = { request -> asked.add(request).let { answer(request) } },
        )
    }

    private val channel = PageChannel { sent.add(Json.parseToJsonElement(it).jsonObject) }

    @Before
    fun open() {
        database = LumioDatabase.open(RuntimeEnvironment.getApplication(), File(tmp.root, "solana.db"))
        val session = VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { it.toByte() })
        connections = ConnectionStore(LumioVault(session, database).cache)
    }

    @After
    fun close() = database.close()

    private suspend fun send(method: String, params: String? = null, from: String = site, mainFrame: Boolean = true) {
        val tail = params?.let { ",\"params\":$it" }.orEmpty()
        provider.onMessage(PageMessage("{\"id\":\"1\",\"method\":\"$method\"$tail}", from, mainFrame), channel)
    }

    private fun accounts(): List<String> =
        sent.last()["result"]!!.jsonObject["accounts"]!!.jsonArray.map { it.jsonObject["address"]!!.jsonPrimitive.content }

    private fun error(): Int = sent.last()["error"]!!.jsonObject["code"]!!.jsonPrimitive.int

    private suspend fun stored() = connections.get("w1", origin)

    @Test
    fun nothingOfTheWalletIsGivenBeforeApproval() = runBlocking<Unit> {
        send("connect", """{"silent":true}""")
        assertEquals(emptyList(), accounts())
        assertEquals(emptyList(), asked)

        answer = { SiteAnswer.Rejected }
        send("connect", """{"silent":false}""")
        assertEquals(PageProvider.REJECTED, error())
        assertNull(stored())
        assertTrue(sent.none { first in it.toString() })
    }

    @Test
    fun anApprovedSiteGetsTheAccountAndItsPublicKey() = runBlocking<Unit> {
        send("connect")

        assertEquals(listOf<SiteRequest>(SiteRequest.Connect(origin, null)), asked)
        assertEquals(listOf(first), accounts())
        val publicKey = sent.last()["result"]!!.jsonObject["accounts"]!!.jsonArray[0].jsonObject["publicKey"]!!.jsonArray
        assertEquals(key.map { it.toInt() and 0xFF }, publicKey.map { it.jsonPrimitive.int })
        send("connect", """{"silent":true}""")
        assertEquals(listOf(first), accounts())
        assertEquals(1, asked.size)
    }

    @Test
    fun aFrameAnHttpPageAndAnotherOriginAreNotAnswered() = runBlocking<Unit> {
        send("connect", mainFrame = false)
        send("connect", from = "http://jup.ag")
        send("connect", from = "https://raydium.io")

        assertEquals(emptyList<JsonObject>(), sent)
        assertEquals(emptyList(), asked)
    }

    @Test
    fun aDisconnectIsToldToTheOpenPage() = runBlocking<Unit> {
        send("connect")
        sent.clear()
        provider.refresh()
        assertEquals(emptyList(), sent)

        connections.disconnect("w1", origin)
        provider.refresh()

        assertEquals(listOf("disconnect"), sent.map { it["event"]!!.jsonPrimitive.content })
    }

    @Test
    fun aPermissionDoesNotCarryToAnotherOrigin() = runBlocking<Unit> {
        send("connect")
        url = "https://raydium.io/"

        send("connect", """{"silent":true}""", from = "https://raydium.io")

        assertEquals(emptyList(), accounts())
    }

    @Test
    fun nothingIsStoredWhenThePageMovedOnDuringTheQuestion() = runBlocking<Unit> {
        answer = {
            url = "https://raydium.io/"
            SiteAnswer.Connected(first)
        }

        send("connect")

        assertEquals(emptyList<JsonObject>(), sent)
        assertNull(stored())
    }

    @Test
    fun onlySolanaAccountsAreOfferedAndConnected() = runBlocking<Unit> {
        assertEquals(paired.solana.map(Base58::encode), paired.solanaSiteWallet().accounts.map { it.address })

        for (other in listOf(paired.evmAccounts[0].address, first.lowercase())) {
            answer = { SiteAnswer.Connected(other) }
            send("connect")
            assertEquals(PageProvider.REJECTED, error())
            assertNull(stored())
        }

        // An Ethereum permission of the same origin gives no Solana account.
        connections.connect("w1", origin, paired.evmAccounts[0].address)
        send("connect", """{"silent":true}""")
        assertEquals(emptyList(), accounts())
    }

    @Test
    fun aWalletWithoutSolanaAccountsAsksNothing() = runBlocking<Unit> {
        wallet = paired.copy(solana = emptyList()).solanaSiteWallet()

        send("connect")

        assertEquals(PageProvider.UNAUTHORIZED, error())
        assertEquals(emptyList(), asked)
    }

    @Test
    fun everySigningMethodIsUnsupported() = runBlocking<Unit> {
        send("connect")

        for (method in listOf("signTransaction", "signAndSendTransaction", "signIn")) {
            send(method)
            assertEquals(PageProvider.UNSUPPORTED, error())
        }
        assertEquals(1, asked.size)
    }

    @Test
    fun aMessageOfTheConnectedAccountIsAskedAboutWithItsBytes() = runBlocking<Unit> {
        send("connect")
        val signed = buildJsonObject { put("signature", "c2ln") }
        answer = { SiteAnswer.Signed(signed) }

        send("signMessage", """{"account":"$first","message":"aGk="}""")

        val request = assertIs<SiteRequest.SolanaMessage>(asked.last())
        assertEquals(first, request.account)
        assertContentEquals("hi".toByteArray(), request.message)
        assertEquals(signed, sent.last()["result"])
    }

    @Test
    fun aMessageForAnotherAccountOrWithoutBytesIsNotAsked() = runBlocking<Unit> {
        send("signMessage", """{"account":"$first","message":"aGk="}""")
        assertEquals(PageProvider.UNAUTHORIZED, error())
        send("connect")

        send("signMessage", """{"account":"$second","message":"aGk="}""")
        assertEquals(PageProvider.UNAUTHORIZED, error())
        send("signMessage", """{"account":"$first","message":"not base64!"}""")
        assertEquals(PageProvider.INVALID_PARAMS, error())
        send("signMessage")
        assertEquals(PageProvider.UNAUTHORIZED, error())

        assertEquals(1, asked.size)
    }
}
