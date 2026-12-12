package app.lumio.data.rpc

import app.lumio.data.config.ProviderConfig
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.provider.Http
import app.lumio.data.provider.NativeBalance
import app.lumio.data.provider.ProviderError
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmSettings
import app.lumio.evm.RpcFailure
import app.lumio.evm.rpcInUse
import app.lumio.evm.testReads
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Test

/** The owner's RPC address is checked for its chain before its first read, and an address on another chain is refused before anything is read from it. */
class CustomRpcChainTest {
    private val server = MockWebServer()
    private val net = NetworkId(Networks.evm(1), testnet = false)
    private val address = "0x1111111111111111111111111111111111111111"
    private val http = Http(OkHttpClient())

    @Before
    fun start() {
        server.start()
    }

    @After
    fun stop() {
        server.close()
    }

    private fun answer(result: String) = MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"result":"$result"}""").build()

    private fun config() = ProviderConfig().copy(chainUrls = mapOf("1" to server.url("/").toString()))

    @Test
    fun anEndpointThatAnswersAnotherChainOnFirstUseIsRefusedBeforeAnyRead() = runBlocking {
        server.enqueue(answer("0x5"))

        val failure = assertFailsWith<ProviderError.Fatal> { CustomRpc(allowLocalHttp = true).execute(NativeBalance(net, address), config(), http) }

        assertEquals("The endpoint reports chain 5, not 1.", failure.message)
        assertEquals(1, server.requestCount, "only eth_chainId is asked, so no balance is read from the endpoint")
    }

    @Test
    fun aMatchingChainIsCheckedOnceAndLaterReadsGoStraightToTheEndpoint() = runBlocking {
        server.enqueue(answer("0x1"))
        server.enqueue(answer("0x2a"))
        server.enqueue(answer("0x7"))
        val provider = CustomRpc(allowLocalHttp = true)

        assertEquals(BigInteger.valueOf(42), provider.execute(NativeBalance(net, address), config(), http))
        assertEquals(BigInteger.valueOf(7), provider.execute(NativeBalance(net, address), config(), http))
        assertEquals(3, server.requestCount, "eth_chainId once, then one eth_getBalance per read")
    }

    @Test
    fun aMatchOnOneChainDoesNotCoverAnotherChainSavedWithTheSameEndpoint() = runBlocking {
        val other = NetworkId(Networks.evm(10), testnet = false)
        val url = server.url("/").toString()
        val shared = ProviderConfig().copy(chainUrls = mapOf("1" to url, "10" to url))
        server.enqueue(answer("0x1"))
        server.enqueue(answer("0x2a"))
        server.enqueue(answer("0x1"))
        val provider = CustomRpc(allowLocalHttp = true)

        assertEquals(BigInteger.valueOf(42), provider.execute(NativeBalance(net, address), shared, http))
        val failure = assertFailsWith<ProviderError.Fatal> { provider.execute(NativeBalance(other, address), shared, http) }

        assertEquals("The endpoint reports chain 1, not 10.", failure.message)
        assertEquals(3, server.requestCount, "chain 10 asks eth_chainId itself, so no balance is read for it from a chain 1 endpoint")
    }

    /**
     * The shipped reads (EvmReads) give each chain its own CustomRpc, so one URL saved for two chains is checked for each chain there as well: the
     * chain 10 read is refused and no balance is read for it.
     */
    @Test
    fun theShippedReadsCheckAnEndpointSavedForTwoChainsOnEachChain() = runBlocking {
        val methods = java.util.concurrent.CopyOnWriteArrayList<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val method = Regex("\"method\":\"([^\"]+)\"").find(request.body?.utf8().orEmpty())?.groupValues?.get(1).orEmpty()
                methods += method
                return answer(if (method == "eth_chainId") "0x1" else "0x2a")
            }
        }
        val url = server.url("/").toString()
        val ethereum = EvmChain(1L, "Ethereum", "ETH", 18, testnet = false, explorerUrl = null)
        val optimism = EvmChain(10L, "OP Mainnet", "ETH", 18, testnet = false, explorerUrl = null)
        val reads = testReads(EvmSettings(enabled = setOf(1L, 10L), rpc = mapOf(1L to rpcInUse(url), 10L to rpcInUse(url))))

        assertEquals(BigInteger.valueOf(42), reads.balance(ethereum, address))
        assertFailsWith<RpcFailure> { reads.balance(optimism, address) }

        assertEquals(1, methods.count { it == "eth_getBalance" }, "no balance is read for chain 10 from a chain 1 endpoint")
        assertTrue(methods.count { it == "eth_chainId" } >= 2, "each chain asks eth_chainId itself")
    }
}
