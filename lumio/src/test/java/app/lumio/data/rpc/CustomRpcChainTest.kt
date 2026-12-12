package app.lumio.data.rpc

import app.lumio.data.config.ProviderConfig
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.provider.Http
import app.lumio.data.provider.NativeBalance
import app.lumio.data.provider.ProviderError
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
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
}
