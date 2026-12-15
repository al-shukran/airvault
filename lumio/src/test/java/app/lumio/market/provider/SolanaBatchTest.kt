package app.lumio.market.provider

import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lumio.LumioVault
import app.lumio.data.db.LumioDatabase
import app.lumio.market.ConnectionStore
import app.lumio.market.solanaSiteWallet
import app.lumio.pair.PairedWallet
import fr.acinq.bitcoin.Base58
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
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

/**
 * #3878: no timing of two scans on real phones exists, so a Solana request with several transactions is refused (the issue's own rule) and
 * nothing of it reaches a sheet, Lensly or the network.
 */
@RunWith(RobolectricTestRunner::class)
class SolanaBatchTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val key = ByteArray(32) { (it + 1).toByte() }
    private val paired = PairedWallet(id = "w1", name = "Demo", fingerprint = 1, createdAtMs = 0, bitcoin = emptyList(), evmAccounts = emptyList(), solana = listOf(key))
    private val account = Base58.encode(key)
    private val site = "https://jup.ag"

    private lateinit var database: LumioDatabase
    private lateinit var connections: ConnectionStore
    private val asked = mutableListOf<SiteRequest>()
    private val sent = mutableListOf<JsonObject>()

    private val provider by lazy {
        SolanaProvider(
            connections = connections,
            wallet = { paired.solanaSiteWallet() },
            pageUrl = { "$site/swap" },
            handler = { request -> asked.add(request).let { SiteAnswer.Connected(account) } },
        )
    }
    private val channel = PageChannel { sent.add(Json.parseToJsonElement(it).jsonObject) }

    @Before
    fun open() {
        database = LumioDatabase.open(RuntimeEnvironment.getApplication(), File(tmp.root, "batch.db"))
        val session = VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { it.toByte() })
        connections = ConnectionStore(LumioVault(session, database).cache)
    }

    @After
    fun close() = database.close()

    private suspend fun send(method: String, params: String? = null) {
        val tail = params?.let { ",\"params\":$it" }.orEmpty()
        provider.onMessage(PageMessage("{\"id\":\"1\",\"method\":\"$method\"$tail}", site, true), channel)
    }

    private fun error(): Int = sent.last()["error"]!!.jsonObject["code"]!!.jsonPrimitive.int

    private fun input(account: String) = """{"account":"$account","chain":"solana:mainnet","transaction":"AH+A/w=="}"""

    private fun inputs(count: Int, account: String = this.account): String {
        val list = List(count) { input(account) }.joinToString(",")
        return """{"inputs":[$list]}"""
    }

    @Test
    fun severalTransactionsAreRefusedAndNothingIsAsked() = runBlocking<Unit> {
        send("connect")
        val connected = asked.size

        for (method in listOf("signTransaction", "signAndSendTransaction")) {
            for (count in 2..3) {
                send(method, inputs(count))
                assertEquals(PageProvider.UNSUPPORTED, error(), "$method with $count")
            }
        }

        assertEquals(connected, asked.size)
    }

    @Test
    fun severalTransactionsAreRefusedBeforeTheAccountIsLookedAt() = runBlocking<Unit> {
        // Not connected, and naming another account: still no sheet, and the refusal is the same for every batch.
        send("signTransaction", inputs(2, account = "other"))
        assertEquals(PageProvider.UNSUPPORTED, error())
        send("connect")
        send("signTransaction", inputs(2, account = "other"))
        assertEquals(PageProvider.UNSUPPORTED, error())
        assertEquals(1, asked.size)
    }

    @Test
    fun oneTransactionStillReachesTheSheet() = runBlocking<Unit> {
        send("connect")

        send("signTransaction", inputs(1))

        assertEquals(2, asked.size)
        assertIs<SiteRequest.SignSolanaTransaction>(asked.last())
    }
}
