package app.lumio.data.rpc

import app.lumio.data.provider.ProviderError
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The shared JSON-RPC client, against a local MockWebServer: its answers, its failures, and the address rules every call applies. */
class JsonRpcTest {
    private val server = MockWebServer()
    private val client = JsonRpc.newHttp(timeoutMs = 2_000L).client

    @Before
    fun start() {
        server.start()
    }

    @After
    fun stop() {
        server.close()
    }

    private fun call(vararg responses: MockResponse): JsonElement {
        responses.forEach { server.enqueue(it) }
        return JsonRpc.call(client, server.url("/").toString(), "eth_chainId", JsonArray(emptyList()), allowLocalHttp = true)
    }

    private fun refusal(vararg responses: MockResponse): ProviderError =
        assertThrows(ProviderError::class.java) { call(*responses) }

    private fun answer(result: String) = MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"result":$result}""").build()

    @Test
    fun aResultIsReturnedFromTheAnswer() {
        assertEquals("\"0x1\"", call(answer("\"0x1\"")).toString())
    }

    @Test
    fun theCallIsASingleJsonRpcPostWithItsMethodAndParams() {
        call(answer("\"0x1\""))

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/", request.target)
        val body = request.body?.utf8().orEmpty()
        assertTrue(body.contains("\"method\":\"eth_chainId\""))
        assertTrue(body.contains("\"params\":[]"))
    }

    @Test
    fun aTooManyRequestsAnswerIsRateLimitedWithItsRetryAfter() {
        val failure = refusal(MockResponse.Builder().code(429).addHeader("Retry-After", "7").build())

        assertEquals(7_000L, (failure as ProviderError.RateLimited).retryAfterMs)
    }

    @Test
    fun aJsonRpcLimitErrorIsRateLimited() {
        val failure = refusal(MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"error":{"code":-32005,"message":"limit"}}""").build())

        assertTrue(failure is ProviderError.RateLimited)
    }

    @Test
    fun aJsonRpcErrorThatNamesARateLimitIsRateLimited() {
        val failure = refusal(MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"error":{"code":30,"message":"You reached rate limit"}}""").build())

        assertTrue(failure is ProviderError.RateLimited)
    }

    @Test
    fun aServerErrorIsTransient() {
        assertTrue(refusal(MockResponse.Builder().code(503).build()) is ProviderError.Transient)
    }

    @Test
    fun aRefusedKeyIsFatal() {
        assertTrue(refusal(MockResponse.Builder().code(401).build()) is ProviderError.Fatal)
    }

    @Test
    fun aRedirectIsNotFollowed() {
        server.enqueue(MockResponse.Builder().code(302).addHeader("Location", server.url("/moved").toString()).build())
        server.enqueue(answer("\"0x1\""))

        val failure = assertThrows(ProviderError::class.java) {
            JsonRpc.call(client, server.url("/").toString(), "eth_chainId", JsonArray(emptyList()), allowLocalHttp = true)
        }

        assertTrue(failure is ProviderError.Fatal)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun aJsonRpcErrorIsFatal() {
        val failure = refusal(MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"error":{"code":-32000,"message":"nope"}}""").build())
        assertTrue(failure is ProviderError.Fatal)
        // #2806 T5: only this kind, the node's own refusal, is final for a stored cancel's bytes.
        assertTrue(failure is ProviderError.JsonRpcError)
    }

    @Test
    fun onlyARevertSaysThatTheContractFailedTheCall() {
        fun reverted(code: Int, message: String): Boolean {
            val body = """{"jsonrpc":"2.0","id":1,"error":{"code":$code,"message":"$message"}}"""
            return (refusal(MockResponse.Builder().body(body).build()) as ProviderError.JsonRpcError).reverted
        }
        assertTrue(reverted(3, "no words"))
        for (message in listOf("execution reverted", "VM Exception: revert", "invalid opcode: INVALID", "invalid jump destination", "VM execution error.")) {
            assertTrue(message, reverted(-32000, message))
        }
        for (message in listOf("missing trie node", "header not found", "internal error")) assertFalse(message, reverted(-32000, message))
    }

    @Test
    fun aRevertWhoseReasonUsesAFilterWordIsStillARevert() {
        fun refusalOf(code: Int, message: String) = refusal(MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"error":{"code":$code,"message":"$message"}}""").build())
        for ((code, message) in listOf(
            -32000 to "execution reverted: not supported",
            3 to "not supported",
            -32000 to "execution reverted: insufficient balance",
            -32000 to "execution reverted: rate limit exceeded",
            -32000 to "execution reverted: already processed",
            -32000 to "execution reverted: blockhash not found",
        )) {
            val error = refusalOf(code, message)
            assertTrue("$code $message", error is ProviderError.JsonRpcError && error.reverted)
        }
    }

    @Test
    fun aRefusalForTheBalanceSaysSo() {
        for (message in listOf("insufficient funds for gas * price + value: balance 0", "Signer had insufficient balance")) {
            val failure = refusal(MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"error":{"code":-32000,"message":"$message"}}""").build())
            assertTrue(failure is ProviderError.Fatal)
            assertTrue(failure !is ProviderError.JsonRpcError)
            assertEquals(JsonRpc.INSUFFICIENT_FUNDS_MESSAGE, failure.message)
        }
    }

    @Test
    fun anAnswerThatIsNotJsonIsUnreadable() {
        assertTrue(refusal(MockResponse.Builder().body("<html>").build()) is ProviderError.Unreadable)
    }

    @Test
    fun aMissingOrNullResultIsUnreadable() {
        assertTrue(refusal(MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1}""").build()) is ProviderError.Unreadable)
        assertTrue(refusal(MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"result":null}""").build()) is ProviderError.Unreadable)
    }

    @Test
    fun anAnswerLargerThanTheLimitIsUnreadable() {
        val large = "{\"result\":\"" + "a".repeat(65_600) + "\"}"

        assertTrue(refusal(MockResponse.Builder().body(large).build()) is ProviderError.Unreadable)
    }

    @Test
    fun aValidAnswerNestedTooDeepIsUnreadable() {
        // Valid JSON within the answer limit, with 32,000 levels of arrays in the result.
        val nested = "[".repeat(32_000) + "]".repeat(32_000)

        assertTrue(refusal(MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"result":$nested}""").build()) is ProviderError.Unreadable)
    }

    @Test
    fun anEndpointThatDoesNotAnswerIsTransient() {
        server.close()

        assertTrue(refusal() is ProviderError.Transient)
    }

    @Test
    fun plainHttpIsRefusedOutsideADebugBuild() {
        assertThrows(IllegalArgumentException::class.java) { RpcUrl.validate("http://localhost:8545", allowLocalHttp = false) }
        assertThrows(IllegalArgumentException::class.java) { RpcUrl.validate("http://rpc.example.org", allowLocalHttp = true) }
        assertEquals("http://localhost:8545/", RpcUrl.validate("http://localhost:8545", allowLocalHttp = true))
    }

    @Test
    fun anAddressIsTrimmedAndKeepsItsPathOverHttps() {
        assertEquals("https://rpc.example.org/x", RpcUrl.validate("  https://rpc.example.org/x  ", allowLocalHttp = false))
    }

    @Test
    fun anAddressWithACredentialOrANonWebSchemeIsRefusedWithoutEchoingTheSecret() {
        val credential = assertThrows(IllegalArgumentException::class.java) {
            RpcUrl.validate("https://user:secret@rpc.example.org", allowLocalHttp = false)
        }
        assertFalse(credential.message.orEmpty().contains("secret"))
        assertThrows(IllegalArgumentException::class.java) { RpcUrl.validate("ftp://rpc.example.org", allowLocalHttp = false) }
        assertThrows(IllegalArgumentException::class.java) { RpcUrl.validate("not a url", allowLocalHttp = false) }
    }

    @Test
    fun anAddressLongerThanTheLimitIsRefused() {
        assertThrows(IllegalArgumentException::class.java) {
            RpcUrl.validate("https://" + "a".repeat(600) + ".example.org", allowLocalHttp = false)
        }
    }

    @Test
    fun aRetryAfterIsCappedAtTheOneCapEveryProviderShares() {
        val failure = refusal(MockResponse.Builder().code(429).addHeader("Retry-After", "7200").build())

        assertEquals(3_600_000L, (failure as ProviderError.RateLimited).retryAfterMs)
    }

    @Test
    fun anErrorThatSaysTheChainIsNotServedOnThePlanIsUnsupportedNotFatal() {
        val planRefusal = """{"jsonrpc":"2.0","id":1,"error":{"code":35,"message":"chain is not available on free plan, please upgrade to paid plan"}}"""
        val noSuchMethod = """{"jsonrpc":"2.0","id":1,"error":{"code":-32601,"message":"the method does not exist"}}"""

        assertTrue(refusal(MockResponse.Builder().body(planRefusal).build()) is ProviderError.Unsupported)
        assertTrue(refusal(MockResponse.Builder().body(noSuchMethod).build()) is ProviderError.Unsupported)
        assertTrue(refusal(MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"error":{"code":-32000,"message":"nope"}}""").build()) is ProviderError.Fatal)
    }
}
