package app.lumio.data.provider.explorer

import app.lumio.data.ETH
import app.lumio.data.config.ProviderConfig
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.provider.ApprovalLog
import app.lumio.data.provider.Http
import app.lumio.data.provider.IndexedApprovalLogs
import app.lumio.data.provider.Ops
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.blockscout.BlockscoutProvider
import app.lumio.data.provider.etherscan.EtherscanProvider
import app.lumio.data.provider.routescan.RoutescanProvider
import app.lumio.tokens.Erc20
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * The indexed Approval events of #2762 D1: the Etherscan-compatible `module=logs&action=getLogs` of Etherscan V2, Blockscout and Routescan, against a
 * local MockWebServer in the shape the Blockscout logs docs give, with the JSON null padding of the topics that a live Blockscout answer of 2026-12-10
 * showed. No test reaches a network.
 */
class IndexedApprovalLogsTest {
    private val server = MockWebServer()
    private val http = Http(OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS).build())
    private val owner = "0x" + "ab".repeat(20)
    private val ownerWord = "0x" + "00".repeat(12) + "ab".repeat(20)
    private val spender = "0x" + "cd".repeat(20)
    private val token = "0x" + "ee".repeat(20)
    private val req = IndexedApprovalLogs(ETH, owner, toBlock = 20_000_000L)

    @Before
    fun start() {
        server.start()
    }

    @After
    fun stop() {
        server.close()
    }

    private fun word(address: String) = "0x" + "00".repeat(12) + address.removePrefix("0x")

    /** One log row as the logs API writes it: hex block number, the topics as given (a null among them is a JSON null). */
    private fun logRow(topics: List<String?>, address: String = token, block: String = "0x179531"): String {
        val list = topics.joinToString(",") { if (it == null) "null" else "\"$it\"" }
        return """{"address":"$address","blockNumber":"$block","data":"0x${"00".repeat(31)}01","gasPrice":"0x4a817c800","gasUsed":"0xb1d3","logIndex":"0x0","timeStamp":"0x573d9db0","topics":[$list],"transactionHash":"0x${"1a".repeat(32)}","transactionIndex":"0x2"}"""
    }

    private fun approval(owner: String = ownerWord, spenderWord: String = word(spender)) = listOf(Erc20.APPROVAL_TOPIC, owner, spenderWord, null)

    private fun blockscout(cfg: ProviderConfig = ProviderConfig()) = runBlocking {
        BlockscoutProvider(bases = mapOf("1" to server.url("/").toString())).execute(req, cfg, http)
    }

    private fun answer(vararg rows: String) = server.enqueue(MockResponse.Builder().body(explorerAnswer("1", "OK", "[${rows.joinToString(",")}]")).build())

    @Test
    fun oneCallAsksForTheOwnersApprovalEventsOverTheWholeHistory() {
        answer(logRow(approval()))

        assertEquals(listOf(ApprovalLog(token = token, owner = owner, spender = spender, blockNumber = 0x179531)), blockscout())
        val url = server.takeRequest().url
        assertEquals("/api", url.encodedPath)
        assertEquals("logs", url.queryParameter("module"))
        assertEquals("getLogs", url.queryParameter("action"))
        assertEquals("0", url.queryParameter("fromBlock"))
        assertEquals("20000000", url.queryParameter("toBlock"))
        assertEquals(Erc20.APPROVAL_TOPIC, url.queryParameter("topic0"))
        assertEquals(ownerWord, url.queryParameter("topic1"))
        assertEquals("and", url.queryParameter("topic0_1_opr"))
        assertEquals("1", url.queryParameter("page"))
        assertEquals("1000", url.queryParameter("offset"))
        assertEquals(null, url.queryParameter("address"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun anErc721ApprovalOfTheSameSignatureIsLeftOut() {
        answer(logRow(listOf(Erc20.APPROVAL_TOPIC, ownerWord, word(spender), "0x" + "00".repeat(31) + "07")), logRow(approval()))

        assertEquals(1, blockscout().size)
    }

    @Test
    fun anOwnerWithNoEventHasNone() {
        server.enqueue(MockResponse.Builder().body(explorerAnswer("0", "No records found", "[]")).build())

        assertEquals(emptyList(), blockscout())
    }

    @Test
    fun anAnswerThatIsNotTheOwnersApprovalsFailsTheWholeRead() {
        val stranger = word("0x" + "77".repeat(20))
        val wrong = listOf(
            logRow(approval(owner = stranger)),
            logRow(listOf("0xddf252ad1be2c89b69c2b068fc378daa952ba7f163c4a11628f55a4df523b3ef", ownerWord, word(spender), null)),
            logRow(approval(spenderWord = "0x" + "11".repeat(32))),
            logRow(listOf(Erc20.APPROVAL_TOPIC, ownerWord)),
            logRow(approval(), block = "0x" + 20_000_001L.toString(16)),
            logRow(approval(), block = "1544497"),
            logRow(approval(), address = "not an address"),
        )
        for (row in wrong) {
            answer(logRow(approval()), row)
            assertFailsWith<ProviderError> { blockscout() }
        }
    }

    @Test
    fun aRefusalIsAFailureNotAnEmptyList() {
        // Routescan's answer of 2026-12-10 to the whole history of a busy address.
        server.enqueue(MockResponse.Builder().body("""{"status":"0","message":"Timeout reached, please use a narrower block range","result":null}""").build())

        assertFailsWith<ProviderError.Fatal> { blockscout() }
    }

    @Test
    fun etherscanAsksTheV2ApiOfTheChainWithItsKey() {
        answer(logRow(approval()))

        val logs = runBlocking { EtherscanProvider().execute(req, ProviderConfig(baseUrl = server.url("/").toString(), apiKey = "k1"), http) }

        assertEquals(1, logs.size)
        val url = server.takeRequest().url
        assertEquals("/v2/api", url.encodedPath)
        assertEquals("1", url.queryParameter("chainid"))
        assertEquals("getLogs", url.queryParameter("action"))
        assertEquals(ownerWord, url.queryParameter("topic1"))
        assertEquals("k1", url.queryParameter("apikey"))
    }

    @Test
    fun routescanAsksItsEtherscanApiWithTheKeyInTheHeader() {
        answer(logRow(approval()))

        val logs = runBlocking { RoutescanProvider().execute(req, ProviderConfig(baseUrl = server.url("/").toString(), apiKey = "k2"), http) }

        assertEquals(1, logs.size)
        val recorded = server.takeRequest()
        assertEquals("/v2/network/mainnet/evm/1/etherscan/api", recorded.url.encodedPath)
        assertEquals("getLogs", recorded.url.queryParameter("action"))
        assertEquals("k2", recorded.headers["apikey"])
        assertEquals(null, recorded.url.queryParameter("apikey"))
    }

    @Test
    fun eachExplorerServesTheReadWhereItServesTheHistory() {
        val base = NetworkId(Networks.evm(8453), testnet = false)
        val testnet = NetworkId(Networks.evm(1), testnet = true)
        val providers = listOf(EtherscanProvider() to ProviderConfig(apiKey = "k"), BlockscoutProvider() to ProviderConfig(), RoutescanProvider() to ProviderConfig())
        for ((provider, cfg) in providers) {
            assertTrue(provider.supports(ETH, Ops.EVM_INDEXED_LOGS, cfg), provider.id)
            assertEquals(provider.supports(base, Ops.EVM_TX_HISTORY, cfg), provider.supports(base, Ops.EVM_INDEXED_LOGS, cfg), provider.id)
            assertFalse(provider.supports(testnet, Ops.EVM_INDEXED_LOGS, cfg), provider.id)
        }
        // Etherscan without a key serves nothing.
        assertFalse(EtherscanProvider().supports(ETH, Ops.EVM_INDEXED_LOGS, ProviderConfig()))
    }
}
