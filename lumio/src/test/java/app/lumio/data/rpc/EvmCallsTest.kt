package app.lumio.data.rpc

import app.lumio.data.ETH
import app.lumio.data.provider.BlockHashAt
import app.lumio.data.provider.EvmLog
import app.lumio.data.provider.HeadBlock
import app.lumio.data.provider.Broadcast
import app.lumio.data.provider.EstimateGas
import app.lumio.data.provider.EvmReceipt
import app.lumio.data.provider.EvmTx
import app.lumio.data.provider.GasFees
import app.lumio.data.provider.NativeBalance
import app.lumio.data.provider.Nonce
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.TipHeight
import app.lumio.data.provider.TxByHash
import app.lumio.data.provider.TxReceipt
import java.math.BigInteger
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The EVM request mapping: each request's JSON-RPC method, its parameters, and how its answer is read. */
class EvmCallsTest {
    private val server = MockWebServer()
    private val client = JsonRpc.newHttp(timeoutMs = 2_000L).client
    private val bodies = ArrayList<String>()
    private val address = "0x" + "ab".repeat(20)
    private val hash = "0x" + "cd".repeat(32)

    @Before
    fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body?.utf8().orEmpty()
                bodies.add(body)
                val method = Regex("\"method\":\"([^\"]+)\"").find(body)?.groupValues?.get(1).orEmpty()
                // The latest count is answered under its own key when a test sets one, so the pending and latest counts can differ.
                val key = if (method == "eth_getTransactionCount" && body.contains("\"latest\"")) LATEST_COUNT else method
                val result = answers[key] ?: answers[method] ?: return MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"error":{"code":-32000,"message":"nope"}}""").build()
                return MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"result":$result}""").build()
            }
        }
        server.start()
    }

    private val answers = HashMap<String, String>()

    private companion object {
        const val LATEST_COUNT = "eth_getTransactionCount latest"
        const val REFUSAL = "The network gave an account count lower than its confirmed one. Try again or switch provider."
    }

    @After
    fun stop() {
        server.close()
    }

    private fun <T> run(req: app.lumio.data.provider.Request<T>): T =
        EvmCalls.execute(client, server.url("/").toString(), allowLocalHttp = true, req = req)

    @Test
    fun aBalanceIsTheWeiAtTheLatestBlock() {
        answers["eth_getBalance"] = "\"0xde0b6b3a7640000\""

        assertEquals(BigInteger.TEN.pow(18), run(NativeBalance(ETH, address)))
        assertTrue(bodies.single().contains("\"params\":[\"$address\",\"latest\"]"))
    }

    @Test
    fun aReceiptIsNullUntilTheNetworkIncludesTheTransaction() {
        answers["eth_getTransactionReceipt"] = "null"

        assertNull(run(TxReceipt(ETH, hash)))
        assertTrue(bodies.single().contains("\"params\":[\"$hash\"]"))
    }

    @Test
    fun aReceiptReadsWhetherTheTransferSucceeded() {
        answers["eth_getTransactionReceipt"] = "{\"status\":\"0x1\",\"blockNumber\":\"0x10\"}"
        assertEquals(EvmReceipt(success = true, blockNumber = 16L), run(TxReceipt(ETH, hash)))

        answers["eth_getTransactionReceipt"] = "{\"status\":\"0x0\",\"blockNumber\":\"0x10\"}"
        assertEquals(EvmReceipt(success = false, blockNumber = 16L), run(TxReceipt(ETH, hash)))
    }

    @Test
    fun aReceiptReadsTheFeeItPaidAndItsBlock() {
        answers["eth_getTransactionReceipt"] = "{\"status\":\"0x0\",\"blockNumber\":\"0x10\",\"gasUsed\":\"0x5208\",\"effectiveGasPrice\":\"0x3b9aca00\"}"
        assertEquals(EvmReceipt(success = false, feeWei = BigInteger.valueOf(21_000L * 1_000_000_000L), blockNumber = 16L), run(TxReceipt(ETH, hash)))

        // Without an effective gas price the fee is left out, not guessed.
        answers["eth_getTransactionReceipt"] = "{\"status\":\"0x1\",\"gasUsed\":\"0x5208\"}"
        assertEquals(EvmReceipt(success = true), run(TxReceipt(ETH, hash)))
    }

    @Test
    fun aBlockHashIsTheHashOfTheBlockAtThatNumberInLowerCase() {
        answers["eth_getBlockByNumber"] = """{"number":"0x112a880","hash":"0x${"CD".repeat(32)}"}"""

        assertEquals(hash, run(BlockHashAt(ETH, 18_000_000L)))
        assertTrue(bodies.single().contains("\"params\":[\"0x112a880\",false]"))
    }

    @Test
    fun aBlockNumberWithNoBlockYetIsNotFoundAndABlockWithoutAHashIsMalformed() {
        answers["eth_getBlockByNumber"] = "null"
        assertThrows(ProviderError.NotFound::class.java) { run(BlockHashAt(ETH, 18_000_000L)) }

        answers["eth_getBlockByNumber"] = """{"number":"0x112a880"}"""
        assertThrows(ProviderError.Fatal::class.java) { run(BlockHashAt(ETH, 18_000_000L)) }
    }

    /** #3071: the history compares a receipt's block hash with the explorer row's, and its logs with a token transfer row. */
    @Test
    fun aReceiptReadsItsBlockHashAndItsLogsInLowerCase() {
        val topic = "0x" + "AB".repeat(32)
        val contract = "0x" + "EE".repeat(20)
        answers["eth_getTransactionReceipt"] = """{"status":"0x1","blockNumber":"0x10","blockHash":"0xCDCDCDCDCDCDCDCDCDCDCDCDCDCDCDCDCDCDCDCDCDCDCDCDCDCDCDCDCDCDCDCD","logs":[
            {"address":"$contract","topics":["$topic"],"data":"0x0F"},
            {"address":"$contract","topics":["$topic"],"data":"0x01","removed":true},
            {"address":"not an address","topics":[],"data":"0x"},
            {"address":"$contract","topics":["0x12"],"data":"0x"}
        ]}"""

        val receipt = run(TxReceipt(ETH, hash))
        assertEquals(hash, receipt?.blockHash)
        assertEquals(listOf(EvmLog(contract.lowercase(), listOf(topic.lowercase()), "0x0f")), receipt?.logs)

        // A block hash that is not a hash is left out, not guessed.
        answers["eth_getTransactionReceipt"] = """{"status":"0x1","blockHash":"0x12"}"""
        assertEquals(EvmReceipt(success = true), run(TxReceipt(ETH, hash)))
    }

    /** #3108: the history compares a normal row's sender, recipient and value with the endpoint's transaction of its hash. */
    @Test
    fun aTransactionIsReadWithEthGetTransactionByHashInLowerCase() {
        val from = "0x" + "AB".repeat(20)
        val to = "0x" + "CD".repeat(20)
        answers["eth_getTransactionByHash"] = """{"hash":"${hash.uppercase().replace("0X", "0x")}","from":"$from","to":"$to","value":"0xde0b6b3a7640000"}"""

        assertEquals(EvmTx(from.lowercase(), to.lowercase(), BigInteger.TEN.pow(18)), run(TxByHash(ETH, hash)))
        assertTrue(bodies.single().contains("\"method\":\"eth_getTransactionByHash\",\"params\":[\"$hash\"]"))

        // A contract creation has no recipient; an unknown transaction is null.
        answers["eth_getTransactionByHash"] = """{"hash":"$hash","from":"$from","to":null,"value":"0x0"}"""
        assertEquals(EvmTx(from.lowercase(), null, BigInteger.ZERO), run(TxByHash(ETH, hash)))
        answers["eth_getTransactionByHash"] = "null"
        assertNull(run(TxByHash(ETH, hash)))
    }

    /** #3108: an answer for another hash, or one without a readable sender, recipient or value, is malformed: the row it would show stays pending. */
    @Test
    fun aTransactionThatDoesNotReadIsMalformed() {
        val from = "0x" + "ab".repeat(20)
        val malformed = listOf(
            """{"hash":"0x${"ef".repeat(32)}","from":"$from","to":"$from","value":"0x1"}""",
            """{"from":"$from","to":"$from","value":"0x1"}""",
            """{"hash":"$hash","from":"0x12","to":"$from","value":"0x1"}""",
            """{"hash":"$hash","from":"$from","to":"0x12","value":"0x1"}""",
            """{"hash":"$hash","from":"$from","to":"$from"}""",
            """{"hash":"$hash","from":"$from","to":"$from","value":"1"}""",
        )
        for (answer in malformed) {
            answers["eth_getTransactionByHash"] = answer
            assertThrows(answer, ProviderError.Fatal::class.java) { run(TxByHash(ETH, hash)) }
        }
    }

    /** #3108: a creation's receipt names the contract it made, in lower case. */
    @Test
    fun aReceiptReadsTheContractACreationMade() {
        val contract = "0x" + "C0".repeat(20)
        answers["eth_getTransactionReceipt"] = """{"status":"0x1","contractAddress":"$contract"}"""
        assertEquals(contract.lowercase(), run(TxReceipt(ETH, hash))?.contractAddress)
        answers["eth_getTransactionReceipt"] = """{"status":"0x1","contractAddress":null}"""
        assertNull(run(TxReceipt(ETH, hash))?.contractAddress)
    }

    @Test
    fun theHeadBlockIsReadWithEthBlockNumber() {
        answers["eth_blockNumber"] = "\"0x112a880\""

        assertEquals(18_000_000L, run(HeadBlock(ETH)))
        assertTrue(bodies.single().contains("\"method\":\"eth_blockNumber\""))
    }

    @Test
    fun aReceiptWithoutAStatusIsMalformed() {
        answers["eth_getTransactionReceipt"] = "{}"

        assertThrows(ProviderError.Fatal::class.java) { run(TxReceipt(ETH, hash)) }
    }

    /** #3071 review: a status other than 0x0 or 0x1 says neither success nor revert, so the receipt is malformed, not a failed transaction. */
    @Test
    fun aReceiptWithAStatusOtherThanZeroOrOneIsMalformed() {
        answers["eth_getTransactionReceipt"] = """{"status":"0x2"}"""

        assertThrows(ProviderError.Fatal::class.java) { run(TxReceipt(ETH, hash)) }
    }

    @Test
    fun aPendingNonceAsksForThePendingCount() {
        answers["eth_getTransactionCount"] = "\"0x5\""

        assertEquals(5L, run(Nonce(ETH, address, pending = true)))
        assertTrue(bodies.any { it.contains("\"params\":[\"$address\",\"pending\"]") })
    }

    @Test
    fun aPendingNonceBelowTheLatestOneIsRefused() {
        answers[LATEST_COUNT] = "\"0x5\""
        answers["eth_getTransactionCount"] = "\"0x4\""

        val failure = assertThrows(ProviderError.Fatal::class.java) { run(Nonce(ETH, address, pending = true)) }
        assertEquals(REFUSAL, failure.message)
    }

    @Test
    fun aPendingNonceEqualToTheLatestOneIsAccepted() {
        answers[LATEST_COUNT] = "\"0x5\""
        answers["eth_getTransactionCount"] = "\"0x5\""

        assertEquals(5L, run(Nonce(ETH, address, pending = true)))
    }

    @Test
    fun aPendingNonceAboveTheLatestOneIsAcceptedAndTheLatestCountIsReadFirst() {
        answers[LATEST_COUNT] = "\"0x5\""
        answers["eth_getTransactionCount"] = "\"0x7\""

        assertEquals(7L, run(Nonce(ETH, address, pending = true)))
        assertEquals(2, bodies.size)
        assertTrue(bodies[0].contains("\"latest\""))
        assertTrue(bodies[1].contains("\"pending\""))
    }

    @Test
    fun aLatestCountThatIsNotAQuantityFailsThePendingNonce() {
        answers[LATEST_COUNT] = "\"nope\""
        answers["eth_getTransactionCount"] = "\"0x7\""

        assertThrows(ProviderError.Fatal::class.java) { run(Nonce(ETH, address, pending = true)) }
    }

    @Test
    fun aLatestNonceAsksForTheLatestCount() {
        answers["eth_getTransactionCount"] = "\"0x2\""

        assertEquals(2L, run(Nonce(ETH, address, pending = false)))
        assertTrue(bodies.single().contains("\"latest\""))
    }

    @Test
    fun anAddressThatIsNotAnEvmAddressIsRefusedBeforeAnyCall() {
        assertThrows(IllegalArgumentException::class.java) { run(NativeBalance(ETH, "0x123")) }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun theFeesAreTheNewestBaseFeeAndTheSuggestedPriorityFee() {
        answers["eth_feeHistory"] = "{\"baseFeePerGas\":[\"0x1\",\"0x2\"]}"
        answers["eth_maxPriorityFeePerGas"] = "\"0x3b9aca00\""

        val quote = run(GasFees(ETH))

        assertEquals(BigInteger.TWO, quote.baseFee)
        assertEquals(BigInteger.valueOf(1_000_000_000L), quote.priorityFee)
    }

    @Test
    fun aBaseFeeOrTipThatDoesNotFitA63BitWordIsFatal() {
        answers["eth_feeHistory"] = "{\"baseFeePerGas\":[\"0x8000000000000000\"]}"
        answers["eth_maxPriorityFeePerGas"] = "\"0x1\""
        assertTrue(assertThrows(ProviderError::class.java) { run(GasFees(ETH)) } is ProviderError.Fatal)

        answers["eth_feeHistory"] = "{\"baseFeePerGas\":[\"0x1\"]}"
        answers["eth_maxPriorityFeePerGas"] = "\"0x8000000000000000\""
        assertTrue(assertThrows(ProviderError::class.java) { run(GasFees(ETH)) } is ProviderError.Fatal)
    }

    @Test
    fun aFeeHistoryWithoutABaseFeeIsFatal() {
        answers["eth_feeHistory"] = "{}"

        assertTrue(assertThrows(ProviderError::class.java) { run(GasFees(ETH)) } is ProviderError.Fatal)
    }

    @Test
    fun theGasEstimateSendsTheTransferAsAHexValue() {
        answers["eth_estimateGas"] = "\"0x5208\""

        assertEquals(BigInteger.valueOf(21_000L), run(EstimateGas(ETH, address, address, BigInteger.TEN.pow(16))))
        assertTrue(bodies.single().contains("\"value\":\"0x2386f26fc10000\""))
    }

    @Test
    fun aBroadcastReturnsTheHashInLowercase() {
        val hash = "0x" + "AB".repeat(32)
        answers["eth_sendRawTransaction"] = "\"$hash\""

        assertEquals(hash.lowercase(), run(Broadcast(ETH, byteArrayOf(0x02, 0x0a))))
        assertTrue(bodies.single().contains("\"params\":[\"0x020a\"]"))
    }

    @Test
    fun aBroadcastAnswerThatIsNotAHashIsUnreadable() {
        answers["eth_sendRawTransaction"] = "\"0x1234\""

        assertTrue(assertThrows(ProviderError::class.java) { run(Broadcast(ETH, byteArrayOf(0x02))) } is ProviderError.Unreadable)
    }

    @Test
    fun aQuantityThatIsNotHexadecimalIsFatal() {
        assertEquals(BigInteger.ZERO, parseQuantity("0x0"))
        assertEquals(BigInteger.valueOf(255), parseQuantity("0xFF"))
        assertTrue(assertThrows(ProviderError::class.java) { parseQuantity("10") } is ProviderError.Fatal)
    }

    @Test
    fun aRequestThatIsNotAnEvmCallIsUnsupported() {
        assertTrue(assertThrows(ProviderError::class.java) { run(TipHeight(ETH)) } is ProviderError.Unsupported)
    }

    @Test
    fun theChainIdIsReadWithTheChainIdMethod() {
        answers["eth_chainId"] = "\"0xaa36a7\""

        assertEquals(11155111L, EvmCalls.chainId(client, server.url("/").toString(), allowLocalHttp = true))
    }
}
