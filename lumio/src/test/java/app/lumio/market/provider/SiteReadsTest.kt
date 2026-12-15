package app.lumio.market.provider

import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.provider.ChainAnswer
import app.lumio.data.provider.ChainRead
import app.lumio.data.provider.ProviderError
import app.lumio.data.rpc.EvmCalls
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Test

/** A passed read on the wire: the answer as it is, a revert with its data, and every other error a failure of the endpoint. */
class SiteReadsTest {

    private val net = NetworkId(Networks.evm(1L), false)

    private fun read(body: String): ChainAnswer = MockWebServer().use { server ->
        server.enqueue(MockResponse(body = body))
        server.start()
        val url = server.url("/").newBuilder().host("localhost").build().toString()
        EvmCalls.execute(OkHttpClient(), url, true, ChainRead(net, "eth_call", JsonArray(emptyList())))
    }

    @Test
    fun aResultIsPassedAsItIs() {
        assertEquals(ChainAnswer.Result(JsonPrimitive("0x01")), read("""{"jsonrpc":"2.0","id":1,"result":"0x01"}"""))
    }

    @Test
    fun aRevertCarriesItsData() {
        val body = """{"jsonrpc":"2.0","id":1,"error":{"code":3,"message":"execution reverted","data":"0x08c379a0"}}"""
        assertEquals(ChainAnswer.Reverted(JsonPrimitive("0x08c379a0")), read(body))
    }

    @Test
    fun aRevertUnderAnotherCodeIsARevertWhenTheNodeSaysItRan() {
        val body = """{"jsonrpc":"2.0","id":1,"error":{"code":-32000,"message":"execution reverted","data":"0xdeadbeef"}}"""
        assertEquals(ChainAnswer.Reverted(JsonPrimitive("0xdeadbeef")), read(body))
    }

    @Test
    fun aRevertWithoutDataUnderAnotherCodeIsARevert() {
        assertEquals(ChainAnswer.Reverted(null), read("""{"jsonrpc":"2.0","id":1,"error":{"code":-32000,"message":"invalid opcode: INVALID"}}"""))
    }

    @Test
    fun aRevertWhoseReasonUsesAFilterWordIsStillARevert() {
        for (reason in listOf("not supported", "insufficient balance", "rate limit exceeded", "already processed", "blockhash not found")) {
            val body = """{"jsonrpc":"2.0","id":1,"error":{"code":-32000,"message":"execution reverted: $reason","data":"0xdeadbeef"}}"""
            assertEquals(ChainAnswer.Reverted(JsonPrimitive("0xdeadbeef")), read(body), reason)
        }
    }

    @Test
    fun anyOtherErrorIsTheEndpointsFailure() {
        assertFailsWith<ProviderError.JsonRpcError> { read("""{"jsonrpc":"2.0","id":1,"error":{"code":-32000,"message":"boom"}}""") }
    }

    @Test
    fun aSendingMethodIsNoRead() {
        assertFailsWith<IllegalArgumentException> { ChainRead(net, "eth_sendRawTransaction", JsonArray(emptyList())) }
    }
}
