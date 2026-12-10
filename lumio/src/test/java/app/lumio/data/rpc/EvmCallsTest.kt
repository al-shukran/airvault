package app.lumio.data.rpc

import app.lumio.data.ETH
import app.lumio.data.config.ProviderConfig
import app.lumio.data.provider.ApprovalLog
import app.lumio.data.provider.ApprovalLogs
import app.lumio.data.provider.BlockHashAt
import app.lumio.data.provider.BlockTimeAt
import app.lumio.data.provider.Permit2Logs
import app.lumio.data.provider.ContractCall
import app.lumio.data.provider.EvmLog
import app.lumio.data.provider.HeadBlock
import app.lumio.data.provider.Broadcast
import app.lumio.data.provider.EstimateGas
import app.lumio.data.provider.EvmReceipt
import app.lumio.data.provider.EvmTx
import app.lumio.data.provider.GasFees
import app.lumio.data.provider.NativeBalance
import app.lumio.data.provider.Ops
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
                val result = (if (method == "eth_blockNumber") heads.poll() else null) ?: answers[key] ?: answers[method] ?: return MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"error":{"code":-32000,"message":"nope"}}""").build()
                return MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"result":$result}""").build()
            }
        }
        server.start()
    }

    private val answers = HashMap<String, String>()

    /** eth_blockNumber answers taken in turn before [answers] is asked, so a head can change between two reads. */
    private val heads = java.util.concurrent.ConcurrentLinkedQueue<String>()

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
    fun aReceiptBlockNumberOverSixtyThreeBitsIsLeftOut() {
        // 2^64 + 16 would read as block 16 if it were cut to a Long.
        answers["eth_getTransactionReceipt"] = "{\"status\":\"0x1\",\"blockNumber\":\"0x10000000000000010\"}"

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
    fun aTransactionCountOverSixtyThreeBitsIsFatal() {
        // 2^64 + 5 and 2^64 + 7 would read as counts 5 and 7 if they were cut to a Long: a wrong nonce for the next send.
        answers["eth_getTransactionCount"] = "\"0x10000000000000005\""
        assertThrows(ProviderError.Fatal::class.java) { run(Nonce(ETH, address, pending = false)) }

        answers[LATEST_COUNT] = "\"0x5\""
        answers["eth_getTransactionCount"] = "\"0x10000000000000007\""
        assertThrows(ProviderError.Fatal::class.java) { run(Nonce(ETH, address, pending = true)) }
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

    @Test
    fun aChainIdOverSixtyThreeBitsIsFatal() {
        // 2^64 + 1 would read as chain 1 if it were cut to a Long.
        answers["eth_chainId"] = "\"0x10000000000000001\""

        assertThrows(ProviderError.Fatal::class.java) { EvmCalls.chainId(client, server.url("/").toString(), allowLocalHttp = true) }
    }

    private val usdc = "0xA0b86991c6218b36c1d19D4a2e9Eb0cE3606eB48"
    private val dai = "0x6B175474E89094C44Da98b954EedeAC495271d0F"
    private val owner = "0x" + "1A".repeat(20)
    private val otherOwner = "0x" + "2b".repeat(20)
    private val permit2 = "0x000000000022D473030F116dDEE9F6B43aC78BA3"
    private val spender = "0x" + "3c".repeat(20)
    private val approvalTopic = "0x8c5be1e5ebec7d5bd14f71427d1e84f3dd0314c0f7b2291e5b200ac8c7c3b925"
    private val transferTopic = "0xddf252ad1be2c89b69c2b068fc378daa952ba7f163c4a11628f55a4df523b3ef"
    private fun word(address: String) = "0x" + "0".repeat(24) + address.removePrefix("0x")
    private val approvals = ApprovalLogs(ETH, listOf(usdc, dai), listOf(owner, otherOwner), fromBlock = 0x10, toBlock = 1_234_567L)

    /** The head of an endpoint that holds every asked block. */
    private val heldHead = "\"0x12d687\""

    /** One eth_getLogs entry as an endpoint writes it. */
    private fun logJson(
        address: String = usdc,
        topics: List<String> = listOf(approvalTopic, word(owner), word(permit2)),
        block: String? = "\"0x10\"",
        removed: String? = "false",
    ): String {
        val fields = listOfNotNull(
            "\"address\":\"$address\"",
            "\"topics\":[" + topics.joinToString(",") { "\"$it\"" } + "]",
            "\"data\":\"0x" + "ff".repeat(32) + "\"",
            block?.let { "\"blockNumber\":$it" },
            removed?.let { "\"removed\":$it" },
        )
        return fields.joinToString(",", "{", "}")
    }

    /** #2762 T2: the Approval events of the asked owners on the asked tokens are read with one eth_getLogs, in lower case; a removed log is left out. */
    @Test
    fun approvalEventsAreReadWithEthGetLogsForTheAskedTokensAndOwners() {
        answers["eth_blockNumber"] = heldHead
        answers["eth_getLogs"] = "[" + listOf(
            logJson(address = usdc.uppercase().replace("0X", "0x"), topics = listOf(approvalTopic.uppercase().replace("0X", "0x"), word(owner), word(permit2).uppercase().replace("0X", "0x"))),
            logJson(address = dai, topics = listOf(approvalTopic, word(owner), word(spender)), removed = "true"),
            logJson(address = dai, topics = listOf(approvalTopic, word(otherOwner), word(spender)), block = "\"0x12d687\"", removed = null),
        ).joinToString(",") + "]"

        assertEquals(
            listOf(
                ApprovalLog(token = usdc.lowercase(), owner = owner.lowercase(), spender = permit2.lowercase(), blockNumber = 0x10),
                ApprovalLog(token = dai.lowercase(), owner = otherOwner.lowercase(), spender = spender, blockNumber = 1_234_567L),
            ),
            run(approvals),
        )
        val filter = "{\"fromBlock\":\"0x10\",\"toBlock\":\"0x12d687\"," +
            "\"address\":[\"${usdc.lowercase()}\",\"${dai.lowercase()}\"]," +
            "\"topics\":[\"$approvalTopic\",[\"${word(owner.lowercase())}\",\"${word(otherOwner)}\"]]}"
        val logsBody = bodies.single { it.contains("eth_getLogs") }
        assertTrue(logsBody, logsBody.contains("\"method\":\"eth_getLogs\",\"params\":[$filter]"))
        // The endpoint's head is read before and after the events (#3168).
        assertEquals(listOf("eth_blockNumber", "eth_getLogs", "eth_blockNumber"), bodies.map { Regex("\"method\":\"([^\"]+)\"").find(it)!!.groupValues[1] })

        // No event at all is an empty list.
        answers["eth_getLogs"] = "[]"
        assertEquals(emptyList<ApprovalLog>(), run(approvals))
    }

    /**
     * #2762 T2: an answer that is not only Approval events of the asked tokens and owners in the asked blocks is malformed as a whole, so a wrong
     * answer never reads as fewer approvals.
     */
    @Test
    fun anApprovalAnswerThatIsNotOnlyApprovalsOfTheAskedTokensAndOwnersIsMalformed() {
        answers["eth_blockNumber"] = heldHead
        val malformed = mapOf(
            "not a list" to "{}",
            "an event that is not an object" to "[1]",
            "a Transfer event" to "[" + logJson(topics = listOf(transferTopic, word(owner), word(permit2))) + "]",
            "two topics" to "[" + logJson(topics = listOf(approvalTopic, word(owner))) + "]",
            "four topics (an ERC-721 Approval)" to "[" + logJson(topics = listOf(approvalTopic, word(owner), word(permit2), "0x" + "00".repeat(31) + "07")) + "]",
            "an owner not asked for" to "[" + logJson(topics = listOf(approvalTopic, word(spender), word(permit2))) + "]",
            "an owner topic that is not an address word" to "[" + logJson(topics = listOf(approvalTopic, "0x" + "ff".repeat(12) + owner.removePrefix("0x"), word(permit2))) + "]",
            "a spender topic that is not an address word" to "[" + logJson(topics = listOf(approvalTopic, word(owner), "0x" + "01" + "00".repeat(11) + permit2.removePrefix("0x"))) + "]",
            "a topic that is not a hash" to "[" + logJson(topics = listOf(approvalTopic, word(owner), "0x12")) + "]",
            "a contract not asked for" to "[" + logJson(address = "0x" + "dd".repeat(20)) + "]",
            "no contract" to "[" + logJson(address = "not an address") + "]",
            "a block after the range" to "[" + logJson(block = "\"0x12d688\"") + "]",
            "a block before the range" to "[" + logJson(block = "\"0xf\"") + "]",
            "no block" to "[" + logJson(block = null) + "]",
            "a block number over 63 bits that wraps into the range" to "[" + logJson(block = "\"0x10000000000000010\"") + "]",
            "a removed mark that does not read" to "[" + logJson(removed = "\"yes\"") + "]",
            "one good event and one Transfer" to "[" + logJson() + "," + logJson(topics = listOf(transferTopic, word(owner), word(permit2))) + "]",
        )
        for ((case, answer) in malformed) {
            answers["eth_getLogs"] = answer
            assertThrows(case, ProviderError.Fatal::class.java) { run(approvals) }
        }
    }

    /** #2762 T2: an answer over the 64 KiB cap is refused, not cut to the events that fit. */
    @Test
    fun anApprovalAnswerTooLargeToReadIsRefused() {
        answers["eth_blockNumber"] = heldHead
        answers["eth_getLogs"] = "[" + List(200) { logJson() }.joinToString(",") + "]"
        assertTrue(answers.getValue("eth_getLogs").length > 64 * 1024)

        assertThrows(ProviderError.Fatal::class.java) { run(approvals) }
    }

    /**
     * #3168: an endpoint whose head is below the asked last block holds only part of the range, so its answer could lack events. Its read fails, as does
     * one whose head went back during the read (another node behind the same address), so a lagging node never reads as fewer approvals.
     */
    @Test
    fun anApprovalReadFromAnEndpointBehindTheAskedBlocksFails() {
        answers["eth_getLogs"] = "[" + logJson() + "]"

        // One block behind before the read.
        answers["eth_blockNumber"] = "\"0x12d686\""
        assertThrows(ProviderError.Fatal::class.java) { run(approvals) }

        // At the asked block before the read, one block lower after it.
        heads.addAll(listOf(heldHead, "\"0x12d686\""))
        assertThrows(ProviderError.Fatal::class.java) { run(approvals) }

        // Ahead before the read and not lower after it: read.
        heads.addAll(listOf("\"0x12d690\"", "\"0x12d690\""))
        assertEquals(1, run(approvals).size)
        heads.addAll(listOf(heldHead, "\"0x12d690\""))
        assertEquals(1, run(approvals).size)
    }

    /**
     * #3179: a call with a minimum block, as the approvals scan reads an allowance, is answered only by an endpoint that holds that block, its head read
     * before and after the call, as for the events (#3168). A call without one reads the latest block alone, as before.
     */
    @Test
    fun aContractCallWithAMinimumBlockFailsOnAnEndpointBehindIt() {
        fun methods() = bodies.map { Regex("\"method\":\"([^\"]+)\"").find(it)!!.groupValues[1] }
        val word = "0x" + "00".repeat(31) + "07"
        answers["eth_call"] = "\"$word\""
        // Any head read past the queued ones is well ahead.
        answers["eth_blockNumber"] = "\"0x12d690\""
        val held = ContractCall(ETH, usdc, "0xdd62ed3e", minBlock = 1_234_567L)

        // One block behind before the call.
        heads.add("\"0x12d686\"")
        assertThrows(ProviderError.Fatal::class.java) { run(held) }

        // At the block before the call, one block lower after it.
        heads.addAll(listOf(heldHead, "\"0x12d686\""))
        assertThrows(ProviderError.Fatal::class.java) { run(held) }

        // At the block before the call and not lower after it: read at the latest block.
        bodies.clear()
        heads.addAll(listOf(heldHead, heldHead))
        assertEquals(word, run(held))
        assertEquals(listOf("eth_blockNumber", "eth_call", "eth_blockNumber"), methods())
        assertTrue(bodies[1], bodies[1].contains("\"latest\""))

        bodies.clear()
        assertEquals(word, run(ContractCall(ETH, usdc, "0xdd62ed3e")))
        assertEquals(listOf("eth_call"), methods())

        assertThrows(IllegalArgumentException::class.java) { ContractCall(ETH, usdc, "0x", minBlock = -1L) }
    }

    /** #2762 T2: the read names at least one token and one owner, each an address, and a block range that is not reversed. */
    @Test
    fun anApprovalReadNamesAddressesAndABlockRange() {
        val refused = listOf(
            { ApprovalLogs(ETH, emptyList(), listOf(owner), 0, 1) },
            { ApprovalLogs(ETH, listOf(usdc), emptyList(), 0, 1) },
            { ApprovalLogs(ETH, listOf("0x12"), listOf(owner), 0, 1) },
            { ApprovalLogs(ETH, listOf(usdc), listOf("not an address"), 0, 1) },
            { ApprovalLogs(ETH, listOf(usdc), listOf(owner), 2, 1) },
            { ApprovalLogs(ETH, listOf(usdc), listOf(owner), -1, 1) },
        )
        for (build in refused) assertThrows(IllegalArgumentException::class.java) { build() }
        assertTrue(bodies.isEmpty())
    }

    /** #2762 T2: every EVM RPC plugin that serves receipts on a network also serves the Approval event read there. */
    @Test
    fun everyEvmRpcPluginServesTheApprovalRead() {
        val rpcs = RpcPlugins.pool().filterIsInstance<EvmRpcProvider>()
        assertTrue(rpcs.isNotEmpty())
        for (p in rpcs) assertEquals(p.id, p.supports(ETH, Ops.EVM_RECEIPT, ProviderConfig()), p.supports(ETH, Ops.EVM_LOGS, ProviderConfig()))
        assertTrue(rpcs.any { it.supports(ETH, Ops.EVM_LOGS, ProviderConfig()) })
    }
    private val permit2ApprovalTopic = "0xda9fa7c1b00402c17d0161b249b1ab8bbec047c5a52207b9c112deffd817036b"
    private val permit2PermitTopic = "0xc6a377bfc4eb120024a8ac08eef205be16b817020812c73223e81d1bdb9708ec"
    private val permit2Logs = Permit2Logs(ETH, listOf(owner, otherOwner), fromBlock = 0x10, toBlock = 1_234_567L)

    /** #3341: Permit2's Approval and Permit events of the asked owners are read with one eth_getLogs of Permit2; the token is topic 2, the spender topic 3. */
    @Test
    fun permit2EventsAreReadWithEthGetLogsOfPermit2ForTheAskedOwners() {
        answers["eth_blockNumber"] = heldHead
        answers["eth_getLogs"] = "[" + listOf(
            logJson(address = permit2, topics = listOf(permit2PermitTopic, word(owner), word(usdc), word(spender))),
            logJson(address = permit2.lowercase(), topics = listOf(permit2ApprovalTopic, word(otherOwner), word(dai), word(spender)), block = "\"0x12d687\""),
            logJson(address = permit2, topics = listOf(permit2ApprovalTopic, word(owner), word(dai), word(spender)), removed = "true"),
        ).joinToString(",") + "]"

        assertEquals(
            listOf(
                ApprovalLog(token = usdc.lowercase(), owner = owner.lowercase(), spender = spender, blockNumber = 0x10, permit2 = true),
                ApprovalLog(token = dai.lowercase(), owner = otherOwner, spender = spender, blockNumber = 1_234_567L, permit2 = true),
            ),
            run(permit2Logs),
        )
        val filter = "{\"fromBlock\":\"0x10\",\"toBlock\":\"0x12d687\",\"address\":\"${permit2.lowercase()}\"," +
            "\"topics\":[[\"$permit2ApprovalTopic\",\"$permit2PermitTopic\"],[\"${word(owner.lowercase())}\",\"${word(otherOwner)}\"]]}"
        val logsBody = bodies.single { it.contains("eth_getLogs") }
        assertTrue(logsBody, logsBody.contains("\"method\":\"eth_getLogs\",\"params\":[$filter]"))
        assertEquals(listOf("eth_blockNumber", "eth_getLogs", "eth_blockNumber"), bodies.map { Regex("\"method\":\"([^\"]+)\"").find(it)!!.groupValues[1] })
    }

    /** #3341: an answer that is not only Permit2 approvals of the asked owners in the asked blocks is malformed as a whole. */
    @Test
    fun aPermit2AnswerThatIsNotOnlyPermit2ApprovalsOfTheAskedOwnersIsMalformed() {
        answers["eth_blockNumber"] = heldHead
        val good = listOf(permit2ApprovalTopic, word(owner), word(usdc), word(spender))
        val malformed = mapOf(
            "not a list" to "{}",
            "another contract" to "[" + logJson(address = usdc, topics = good) + "]",
            "an ERC-20 Approval" to "[" + logJson(address = permit2, topics = listOf(approvalTopic, word(owner), word(usdc), word(spender))) + "]",
            "a Lockdown" to "[" + logJson(address = permit2, topics = listOf("0x89b1add15eff56b3dfe299ad94e01f2b52fbcb80ae1a3baea6ae8c04cb2b98a4", word(owner), word(usdc), word(spender))) + "]",
            "three topics" to "[" + logJson(address = permit2, topics = good.take(3)) + "]",
            "an owner not asked for" to "[" + logJson(address = permit2, topics = listOf(permit2ApprovalTopic, word(spender), word(usdc), word(spender))) + "]",
            "a token that is not an address word" to "[" + logJson(address = permit2, topics = listOf(permit2ApprovalTopic, word(owner), "0x" + "ff".repeat(32), word(spender))) + "]",
            "a spender that is not an address word" to "[" + logJson(address = permit2, topics = listOf(permit2ApprovalTopic, word(owner), word(usdc), "0x" + "ff".repeat(32))) + "]",
            "a block after the range" to "[" + logJson(address = permit2, topics = good, block = "\"0x12d688\"") + "]",
            "no block" to "[" + logJson(address = permit2, topics = good, block = null) + "]",
        )
        for ((case, answer) in malformed) {
            answers["eth_getLogs"] = answer
            assertThrows(case, ProviderError.Fatal::class.java) { run(permit2Logs) }
        }
        // An endpoint behind the asked blocks is refused before its events are read (#3168).
        answers["eth_blockNumber"] = "\"0x12d686\""
        answers["eth_getLogs"] = "[]"
        assertThrows(ProviderError.Fatal::class.java) { run(permit2Logs) }
    }

    /**
     * #3341: a block's time is its timestamp in seconds, read from an endpoint that holds the block. An endpoint behind it, or one that answers no block
     * at a height it holds (another node behind the same address), is refused, so the scheduler asks another endpoint instead of ending the read as not
     * found. A block without a time is malformed.
     */
    @Test
    fun aBlockTimeIsTheTimestampOfTheBlockAtThatNumberFromAnEndpointThatHoldsIt() {
        answers["eth_blockNumber"] = "\"0x112a880\""
        answers["eth_getBlockByNumber"] = """{"number":"0x112a880","timestamp":"0x6b1b23c7"}"""
        assertEquals(0x6b1b23c7L, run(BlockTimeAt(ETH, 18_000_000L)))
        assertTrue(bodies.single { it.contains("eth_getBlockByNumber") }.contains("\"params\":[\"0x112a880\",false]"))

        answers["eth_getBlockByNumber"] = "null"
        assertThrows(ProviderError.Fatal::class.java) { run(BlockTimeAt(ETH, 18_000_000L)) }
        answers["eth_getBlockByNumber"] = """{"number":"0x112a880"}"""
        assertThrows(ProviderError.Fatal::class.java) { run(BlockTimeAt(ETH, 18_000_000L)) }
        // An endpoint behind the block is refused before the block is read.
        answers["eth_blockNumber"] = "\"0x112a87f\""
        answers["eth_getBlockByNumber"] = """{"number":"0x112a880","timestamp":"0x6b1b23c7"}"""
        assertThrows(ProviderError.Fatal::class.java) { run(BlockTimeAt(ETH, 18_000_000L)) }
    }
}
