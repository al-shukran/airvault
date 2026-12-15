package app.lumio.evm

import app.lensly.core.wallet.toHex
import app.airvault.core.islands.PairedSignature
import app.lumio.BroadcastRecorder
import app.lumio.acceptedSignature
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.provider.EvmReceipt
import app.lumio.send.Landing
import app.lumio.send.outcomeUnknown
import app.lumio.tokens.Erc20
import app.lumio.tokens.Token
import java.math.BigInteger
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.web3j.crypto.Hash
import org.web3j.crypto.Keys

/** A send reads its balance, nonce, fees and gas through the scheduler, and a broadcast is checked against the signed transaction's hash. */
class EvmSendRpcTest {
    private val server = MockWebServer()
    private val chain = EvmChain(1L, "Ethereum", "ETH", 18, testnet = false, explorerUrl = null)
    private val OPTIMISM = EvmChain(10L, "OP Mainnet", "ETH", 18, testnet = false, explorerUrl = null)
    private val from = "0x" + "11".repeat(20)
    private val to = "0x" + "22".repeat(20)
    private val HASH = "0x" + "ab".repeat(32)
    private val oneCent = BigInteger.TEN.pow(16)
    private val answers = HashMap<String, String>()
    private var failing = HashSet<String>()
    private val unavailable = HashSet<String>()
    private var failureMessage = "nope"
    private val usdc = Token(1L, "0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48", "USDC", "USD Coin", 6)
    /** A token the owner added, stored with 18 decimals. It is not in the bundled list. */
    private val custom = Token(1L, "0x" + "33".repeat(20), "TKN", "Token", 18)
    private val bodies = CopyOnWriteArrayList<String>()

    /** A signature of the EIP-1559 shape (r, s, yParity 0). It does not have to verify: a broadcast reads only the bytes it makes. */
    private val SIGNATURE = ByteArray(64) { 1 } + byteArrayOf(0)

    @Before
    fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body?.utf8().orEmpty()
                bodies += body
                val method = Regex("\"method\":\"([^\"]+)\"").find(body)?.groupValues?.get(1).orEmpty()
                // The latest count is answered under its own key when a test sets one, so the pending and latest counts can differ. A decimals() call
                // likewise has its own key, so a token's decimals and its balance can be answered apart.
                val key = when {
                    method == "eth_getTransactionCount" && body.contains("\"latest\"") -> "eth_getTransactionCount latest"
                    method == "eth_call" && body.contains(Erc20.DECIMALS) -> "eth_call decimals"
                    else -> method
                }
                if (method in unavailable || key in unavailable) return MockResponse.Builder().code(503).build()
                if (method in failing || key in failing) return MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"error":{"code":-32000,"message":"$failureMessage"}}""").build()
                val result = answers[key] ?: answers[method] ?: return MockResponse.Builder().code(400).build()
                return MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"result":$result}""").build()
            }
        }
        server.start()
        answers["eth_getBalance"] = "\"0x" + BigInteger.TEN.pow(18).toString(16) + "\""
        answers["eth_getTransactionCount"] = "\"0x7\""
        answers["eth_feeHistory"] = "{\"baseFeePerGas\":[\"0x3b9aca00\",\"0x3b9aca00\"]}"
        answers["eth_maxPriorityFeePerGas"] = "\"0x3b9aca00\""
        answers["eth_estimateGas"] = "\"0x5208\""
        // The owner's address is checked for its chain before its first read.
        answers["eth_chainId"] = "\"0x1\""
    }

    @After
    fun stop() {
        server.close()
    }

    private fun reads(): EvmReads = testReads(EvmSettings(rpc = mapOf(1L to rpcInUse(server.url("/").toString()))))

    /** The answer to a balanceOf read: one word, in the token's base units. */
    private fun balanceAnswer(units: BigInteger): String = "\"0x" + units.toString(16).padStart(64, '0') + "\""

    /** The first parameter object of the recorded [method] call, as its string fields. */
    private fun paramsOf(method: String): Map<String, String> {
        val body = bodies.first { it.contains("\"method\":\"$method\"") }
        val first = Json.parseToJsonElement(body).jsonObject["params"]!!.jsonArray[0].jsonObject
        return first.mapValues { it.value.jsonPrimitive.content }
    }

    /** The send of a preparation that must be ready. */
    private fun SendPreparation.ready(): PreparedSend = (this as SendPreparation.Ready).send

    private fun methodsCalled(): List<String> = bodies.map { Regex("\"method\":\"([^\"]+)\"").find(it)?.groupValues?.get(1).orEmpty() }

    @Test
    fun aSendIsPreparedFromThePendingNonceTheFeesAndTheEstimate() {
        val send = runBlocking { EvmSend.prepare(reads(), chain, from, 0, to, oneCent) }.ready()

        assertEquals(7L, send.nonce)
        assertEquals(BigInteger.valueOf(1_000_000_000L), send.maxPriorityFeePerGas)
        assertEquals(BigInteger.valueOf(3_000_000_000L), send.maxFeePerGas)
        assertEquals(BigInteger.valueOf(31_500L), send.gasLimit)
        assertEquals(BigInteger.TEN.pow(18), send.balanceWei)
    }

    @Test
    fun aSendWhosePendingNonceIsBelowTheConfirmedOneIsRefusedBeforeItsGasIsRead() {
        answers["eth_getTransactionCount latest"] = "\"0x9\""

        val failure = assertThrows(RpcFailure::class.java) { runBlocking { EvmSend.prepare(reads(), chain, from, 0, to, oneCent) } }

        assertEquals(RpcFailure.Reason.ERROR, failure.reason)
        assertEquals("The network gave an account count lower than its confirmed one. Try again or switch provider.", failure.message)
        assertEquals(false, methodsCalled().contains("eth_estimateGas"))
    }

    @Test
    fun aSendWhosePendingNonceIsAboveTheConfirmedOneIsPreparedFromThePendingCount() {
        answers["eth_getTransactionCount latest"] = "\"0x5\""

        assertEquals(7L, runBlocking { EvmSend.prepare(reads(), chain, from, 0, to, oneCent) }.ready().nonce)
    }

    @Test
    fun aPreparedSendCarriesTheConfirmedCountReadWithThePendingOne() {
        answers["eth_getTransactionCount latest"] = "\"0x5\""

        val send = runBlocking { EvmSend.prepare(reads(), chain, from, 0, to, oneCent) }.ready()

        assertEquals(5L, send.confirmedNonce)
        assertEquals("a fee edit keeps it", 5L, send.withFees(9L, send.gasLimit, send.maxFeePerGas, send.maxPriorityFeePerGas).confirmedNonce)
        assertEquals("no read beyond the latest and the pending count", 2, methodsCalled().count { it == "eth_getTransactionCount" })
    }

    @Test
    fun theGasLimitIsTheEstimateTimesOneAndAHalfRoundedUp() {
        answers["eth_estimateGas"] = "\"0x" + 21_000L.toString(16) + "\""
        assertEquals(BigInteger.valueOf(31_500L), runBlocking { EvmSend.prepare(reads(), chain, from, 0, to, oneCent) }.ready().gasLimit)

        answers["eth_call"] = balanceAnswer(BigInteger.valueOf(100_000_000L))
        answers["eth_estimateGas"] = "\"0x" + 52_001L.toString(16) + "\""
        assertEquals(BigInteger.valueOf(78_002L), runBlocking { EvmSend.prepare(reads(), chain, from, 0, to, BigInteger.valueOf(12_500_000L), usdc, listed = true) }.ready().gasLimit)
    }

    /** An estimate of 1,000,000 gas is taken, times 1.5 (#1895). */
    @Test
    fun anEstimateOfAMillionIsUsed() {
        answers["eth_estimateGas"] = "\"0x" + 1_000_000L.toString(16) + "\""

        assertEquals(BigInteger.valueOf(1_500_000L), runBlocking { EvmSend.prepare(reads(), chain, from, 0, to, oneCent) }.ready().gasLimit)
    }

    /** An estimate above 1,000,000 gas for a transfer or a token transfer is handled as no estimate: the owner sets the gas limit (#1895, #1927). */
    @Test
    fun anEstimateAboveAMillionIsHandledAsNoEstimate() {
        answers["eth_estimateGas"] = "\"0x" + 1_000_001L.toString(16) + "\""
        val native = runBlocking { EvmSend.prepare(reads(), chain, from, 0, to, oneCent) }

        answers["eth_call"] = balanceAnswer(BigInteger.valueOf(100_000_000L))
        val token = runBlocking { EvmSend.prepare(reads(), chain, from, 0, to, BigInteger.valueOf(12_500_000L), usdc, listed = true) }

        assertEquals(BigInteger.valueOf(100_000L), (native as SendPreparation.NeedsGasLimit).suggestedGas)
        assertEquals(BigInteger.valueOf(300_000L), (token as SendPreparation.NeedsGasLimit).suggestedGas)
    }

    /** A refused estimate (an error, or an answer that does not read) prepares no send: the owner sets the gas limit, starting from 100,000 (#1927). */
    @Test
    fun aRefusedEstimateOfANativeSendSuggests100000AndPreparesNothingSilently() {
        failing.add("eth_estimateGas")
        val refused = runBlocking { EvmSend.prepare(reads(), chain, from, 0, to, oneCent) }

        failing.clear()
        answers["eth_estimateGas"] = "\"not a number\""
        val unreadable = runBlocking { EvmSend.prepare(reads(), chain, from, 0, to, oneCent) }

        for (preparation in listOf(refused, unreadable)) {
            assertTrue(preparation is SendPreparation.NeedsGasLimit)
            assertEquals(BigInteger.valueOf(100_000L), (preparation as SendPreparation.NeedsGasLimit).suggestedGas)
        }
    }

    @Test
    fun anEstimateThatFailsForAnotherReasonIsStillAFailure() {
        unavailable.add("eth_estimateGas")

        val failure = assertThrows(RpcFailure::class.java) { runBlocking { EvmSend.prepare(reads(), chain, from, 0, to, oneCent) } }

        assertEquals(RpcFailure.Reason.UNREACHABLE, failure.reason)
    }

    @Test
    fun theGasLimitTheOwnerSetsIsTheSendsGasLimitAtTheFeesThatWereRead() {
        failing.add("eth_estimateGas")
        val needs = runBlocking { EvmSend.prepare(reads(), chain, from, 0, to, oneCent) } as SendPreparation.NeedsGasLimit

        val send = EvmSend.withGasLimit(needs, BigInteger.valueOf(45_000L))

        assertEquals(BigInteger.valueOf(45_000L), send.gasLimit)
        assertEquals(7L, send.nonce)
        assertEquals(BigInteger.valueOf(3_000_000_000L), send.maxFeePerGas)
        assertEquals(BigInteger.valueOf(1_000_000_000L), send.maxPriorityFeePerGas)
    }

    @Test
    fun aBalanceThatCannotCoverTheSendIsRefusedWithItsCost() {
        answers["eth_getBalance"] = "\"0x1\""

        val failure = assertThrows(IllegalArgumentException::class.java) {
            runBlocking { EvmSend.prepare(reads(), chain, from, 0, to, oneCent) }
        }
        assertEquals(true, failure.message?.startsWith("More than your available "))
    }

    @Test
    fun aFeeHistoryWithoutABaseFeeIsRefused() {
        answers["eth_feeHistory"] = "{}"

        val failure = assertThrows(RpcFailure::class.java) { runBlocking { EvmSend.prepare(reads(), chain, from, 0, to, oneCent) } }
        assertEquals(RpcFailure.Reason.ERROR, failure.reason)
    }

    @Test
    fun aBroadcastReturnsTheHashWhenItIsTheHashOfTheSignedTransaction() {
        val accepted = accepted()
        val expected = "0x" + Hash.sha3(accepted.value.raw).toHex()
        answers["eth_sendRawTransaction"] = "\"$expected\""

        assertEquals(expected, runBlocking { EvmSend.broadcast(reads(), accepted) })
    }

    /** An accepted value that holds the send of chain B with the signed bytes of the send of chain A is never sent: nothing reaches the network. */
    @Test
    fun aSignedSendOfAnotherPlanIsNeverSent() = runBlocking {
        val signedA = accepted(plainSend(chain)).value
        val planBWithBytesOfA = acceptedSignature(EvmSignedSend(plainSend(OPTIMISM), signedA.signature, signedA.raw))
        val recorder = BroadcastRecorder { "0x" + Hash.sha3(signedA.raw).toHex() }

        assertThrows(IllegalStateException::class.java) { runBlocking { EvmSend.broadcast(recordingReads(recorder, this), planBWithBytesOfA) } }

        assertEquals(0, recorder.sent.size)
    }

    /** The broadcast goes to the chain of the send the signature was accepted for, here OP Mainnet. */
    @Test
    fun theBroadcastUsesTheNetworkOfItsPlan() = runBlocking {
        val accepted = accepted(plainSend(OPTIMISM))
        val recorder = BroadcastRecorder { "0x" + Hash.sha3(accepted.value.raw).toHex() }

        EvmSend.broadcast(recordingReads(recorder, this), accepted)

        assertEquals(NetworkId(Networks.evm(OPTIMISM.chainId), testnet = false), recorder.sent.single().net)
    }

    /** A native send of one cent on [on], from the test account. */
    private fun plainSend(on: EvmChain): PreparedSend =
        PreparedSend(on, 0, from, to, oneCent, 7L, BigInteger.valueOf(21_000L), BigInteger.TEN, BigInteger.ONE, BigInteger.TEN.pow(18))

    /** [send] signed with [SIGNATURE], with the island's acceptance. */
    private fun accepted(send: PreparedSend = plainSend(chain)): PairedSignature<EvmSignedSend> =
        acceptedSignature(EvmSignedSend(send, SIGNATURE, checkNotNull(send.tx.encodeSigned(SIGNATURE))))

    /** Reads whose only provider is [recorder], with no address of the owner's, so every chain is served by it. */
    private fun recordingReads(recorder: BroadcastRecorder, scope: CoroutineScope): EvmReads =
        EvmReads(pool = recorder.scheduler(scope), newOwner = { error("No chain has an address of the owner's.") }, settings = { EvmSettings() })

    @Test
    fun aBroadcastThatReportsAnotherHashIsRefused() {
        answers["eth_sendRawTransaction"] = "\"0x" + "ab".repeat(32) + "\""

        val failure = assertThrows(RpcFailure::class.java) { runBlocking { EvmSend.broadcast(reads(), accepted()) } }
        assertEquals(RpcFailure.Reason.MALFORMED, failure.reason)
        assertTrue(outcomeUnknown(failure))
    }

    @Test
    fun aBroadcastThatTheEndpointRefusesIsAnRpcError() {
        failing.add("eth_sendRawTransaction")

        val failure = assertThrows(RpcFailure::class.java) { runBlocking { EvmSend.broadcast(reads(), accepted()) } }
        assertEquals(RpcFailure.Reason.ERROR, failure.reason)
        assertFalse(outcomeUnknown(failure))
    }

    @Test
    fun aBroadcastThatTheNodeAlreadyHoldsIsSentWithTheHashOfTheSignedTransaction() {
        val accepted = accepted()
        failing.add("eth_sendRawTransaction")
        for (wording in listOf("already known", "ALREADY KNOWN", "known transaction", "already imported", "AlreadyKnown")) {
            failureMessage = wording
            assertEquals(wording, "0x" + Hash.sha3(accepted.value.raw).toHex(), runBlocking { EvmSend.broadcast(reads(), accepted) })
        }
        assertEquals(5, bodies.count { it.contains("eth_sendRawTransaction") })
    }

    @Test
    fun aBroadcastThatTheNodeRefusesAsARevertIsARefusalNotAHash() {
        failing.add("eth_sendRawTransaction")
        failureMessage = "execution reverted: already processed"

        val failure = assertThrows(RpcFailure::class.java) { runBlocking { EvmSend.broadcast(reads(), accepted()) } }
        assertEquals(RpcFailure.Reason.ERROR, failure.reason)
    }

    @Test
    fun aReplacementOrAStaleNonceIsStillARefusal() {
        failing.add("eth_sendRawTransaction")
        for (wording in listOf("replacement transaction underpriced", "nonce too low")) {
            failureMessage = wording
            val failure = assertThrows(RpcFailure::class.java) { runBlocking { EvmSend.broadcast(reads(), accepted()) } }
            assertEquals(wording, RpcFailure.Reason.ERROR, failure.reason)
        }
    }

    @Test
    fun anUnknownTransactionIsStillARefusal() {
        failing.add("eth_sendRawTransaction")
        failureMessage = "unknown transaction"

        val failure = assertThrows(RpcFailure::class.java) { runBlocking { EvmSend.broadcast(reads(), accepted()) } }
        assertEquals(RpcFailure.Reason.ERROR, failure.reason)
    }

    @Test
    fun aBroadcastAnswerThatIsNotAHashIsRefused() {
        answers["eth_sendRawTransaction"] = "\"0x1234\""

        val failure = assertThrows(RpcFailure::class.java) { runBlocking { EvmSend.broadcast(reads(), accepted()) } }
        assertEquals(RpcFailure.Reason.ERROR, failure.reason)
    }

    @Test
    fun aTokenSendReadsTheTokenBalanceAndEstimatesTheTransferToTheContract() {
        answers["eth_call"] = balanceAnswer(BigInteger.valueOf(100_000_000L))

        val send = runBlocking { EvmSend.prepare(reads(), chain, from, 0, to, BigInteger.valueOf(12_500_000L), usdc, listed = true) }.ready()

        assertEquals(BigInteger.valueOf(100_000_000L), send.tokenBalance)
        assertEquals(Keys.toChecksumAddress(usdc.contract), send.tx.to)
        val estimate = paramsOf("eth_estimateGas")
        assertEquals(from, estimate["from"])
        assertEquals(Keys.toChecksumAddress(usdc.contract), estimate["to"])
        assertEquals("0x0", estimate["value"])
        assertEquals(Erc20.transfer(to, BigInteger.valueOf(12_500_000L)), estimate["data"])
        assertEquals(usdc.contract, paramsOf("eth_call")["to"])
        assertEquals(Erc20.balanceOf(from), paramsOf("eth_call")["data"])
    }

    @Test
    fun aRefusedEstimateOfATokenSendSuggests300000() {
        answers["eth_call"] = balanceAnswer(BigInteger.valueOf(100_000_000L))
        failing.add("eth_estimateGas")

        val preparation = runBlocking { EvmSend.prepare(reads(), chain, from, 0, to, BigInteger.valueOf(12_500_000L), usdc, listed = true) }

        assertTrue(preparation is SendPreparation.NeedsGasLimit)
        assertEquals(BigInteger.valueOf(300_000L), (preparation as SendPreparation.NeedsGasLimit).suggestedGas)
    }

    @Test
    fun aTokenBalanceBelowTheAmountIsRefusedBeforeTheGasIsRead() {
        answers["eth_call"] = balanceAnswer(BigInteger.valueOf(10_000_000L))

        val failure = assertThrows(IllegalArgumentException::class.java) {
            runBlocking { EvmSend.prepare(reads(), chain, from, 0, to, BigInteger.valueOf(12_500_000L), usdc, listed = true) }
        }

        assertEquals("More than your available 10 USDC", failure.message)
        assertEquals(false, methodsCalled().contains("eth_estimateGas"))
    }

    @Test
    fun theNativeBalanceMustCoverTheGasOfATokenSend() {
        answers["eth_call"] = balanceAnswer(BigInteger.valueOf(100_000_000L))
        answers["eth_getBalance"] = "\"0x1\""

        val failure = assertThrows(IllegalArgumentException::class.java) {
            runBlocking { EvmSend.prepare(reads(), chain, from, 0, to, BigInteger.valueOf(12_500_000L), usdc, listed = true) }
        }

        assertEquals(true, failure.message?.startsWith("The balance is "))
        assertEquals(true, failure.message?.contains("but the gas for this send can cost up to"))
    }

    @Test
    fun aTokenBalanceThatDoesNotDecodeIsARefusedRead() {
        answers["eth_call"] = "\"0x\""

        val failure = assertThrows(RpcFailure::class.java) {
            runBlocking { EvmSend.prepare(reads(), chain, from, 0, to, BigInteger.valueOf(12_500_000L), usdc, listed = true) }
        }

        assertEquals(RpcFailure.Reason.MALFORMED, failure.reason)
        assertEquals("The token balance could not be read. Try again.", failure.message)
    }

    @Test
    fun aSentTransactionIsPendingWhileItsNonceIsFree() {
        val send = runBlocking { EvmSend.prepare(reads(), chain, from, 0, to, oneCent) }.ready()
        answers["eth_getTransactionReceipt"] = "null"

        assertEquals(Landing.PENDING, runBlocking { EvmSendLanding(reads(), send).landing(HASH) })
    }

    @Test
    fun aDroppedTransactionIsRefusedOnlyOnTheSecondPollThatSeesIt() {
        val send = runBlocking { EvmSend.prepare(reads(), chain, from, 0, to, oneCent) }.ready()
        val watch = EvmSendLanding(reads(), send)
        answers["eth_getTransactionReceipt"] = "null"
        answers["eth_getTransactionCount"] = "\"0x8\""

        assertEquals(Landing.PENDING, runBlocking { watch.landing(HASH) })
        assertEquals(Landing.DROPPED, runBlocking { watch.landing(HASH) })
    }

    /**
     * PR #3392 review (lane B): one read that watches several transactions, as Pending Send's watch of every attempt of a send, keeps the two-poll guard
     * of each, so no transaction is refused on its first poll that sees the nonce used.
     */
    @Test
    fun oneReadOfSeveralTransactionsRefusesEachOnlyOnItsOwnSecondPollThatSeesTheNonceUsed() {
        val send = runBlocking { EvmSend.prepare(reads(), chain, from, 0, to, oneCent) }.ready()
        val other = "0x" + "cd".repeat(32)
        val watch = EvmSendLanding(reads(), send)
        answers["eth_getTransactionReceipt"] = "null"
        answers["eth_getTransactionCount"] = "\"0x8\""

        assertEquals(Landing.PENDING, runBlocking { watch.landing(HASH) })
        assertEquals(Landing.PENDING, runBlocking { watch.landing(other) })
        assertEquals(Landing.DROPPED, runBlocking { watch.landing(HASH) })
        assertEquals(Landing.DROPPED, runBlocking { watch.landing(other) })
    }

    @Test
    fun aLaggingReceiptDoesNotRefuseASentTransaction() {
        val send = runBlocking { EvmSend.prepare(reads(), chain, from, 0, to, oneCent) }.ready()
        val watch = EvmSendLanding(reads(), send)
        answers["eth_getTransactionReceipt"] = "null"
        answers["eth_getTransactionCount"] = "\"0x8\""

        assertEquals(Landing.PENDING, runBlocking { watch.landing(HASH) })

        answers["eth_getTransactionReceipt"] = "{\"status\":\"0x1\"}"
        assertEquals(Landing.LANDED, runBlocking { watch.landing(HASH) })
    }

    @Test
    fun aReceiptDecidesTheSentTransaction() {
        val send = runBlocking { EvmSend.prepare(reads(), chain, from, 0, to, oneCent) }.ready()
        val watch = EvmSendLanding(reads(), send)
        answers["eth_getTransactionCount"] = "\"0x8\""

        answers["eth_getTransactionReceipt"] = "{\"status\":\"0x1\"}"
        assertEquals(Landing.LANDED, runBlocking { watch.landing(HASH) })

        answers["eth_getTransactionReceipt"] = "{\"status\":\"0x0\"}"
        assertEquals(Landing.REFUSED, runBlocking { watch.landing(HASH) })
    }

    @Test
    fun eachReceiptAPollReadsIsHandedOnSoItEndsThePendingRow() {
        val send = runBlocking { EvmSend.prepare(reads(), chain, from, 0, to, oneCent) }.ready()
        val seen = CopyOnWriteArrayList<Pair<String, EvmReceipt>>()
        val dropped = CopyOnWriteArrayList<String>()
        val watch = EvmSendLanding(reads(), send, onReceipt = { hash, receipt -> seen += hash to receipt }, onDropped = { dropped += it })
        answers["eth_getTransactionReceipt"] = "null"

        assertEquals(Landing.PENDING, runBlocking { watch.landing(HASH) })
        assertEquals(emptyList<Pair<String, EvmReceipt>>(), seen.toList())

        answers["eth_getTransactionReceipt"] = "{\"status\":\"0x0\"}"
        assertEquals(Landing.REFUSED, runBlocking { watch.landing(HASH) })
        assertEquals(listOf(HASH to EvmReceipt(success = false)), seen.toList())
        // A reverted receipt is a refusal, not a dropped transaction.
        assertEquals(emptyList<String>(), dropped.toList())
    }

    @Test
    fun aDroppedTransactionIsHandedOnOnlyWhenItIsRefusedAsDropped() {
        val send = runBlocking { EvmSend.prepare(reads(), chain, from, 0, to, oneCent) }.ready()
        val dropped = CopyOnWriteArrayList<String>()
        val watch = EvmSendLanding(reads(), send, onDropped = { dropped += it })
        answers["eth_getTransactionReceipt"] = "null"
        answers["eth_getTransactionCount"] = "\"0x8\""

        assertEquals(Landing.PENDING, runBlocking { watch.landing(HASH) })
        assertEquals(emptyList<String>(), dropped.toList())
        assertEquals(Landing.DROPPED, runBlocking { watch.landing(HASH) })
        assertEquals(listOf(HASH), dropped.toList())
    }

    @Test
    fun theConfirmedNonceIsReadBeforeTheReceipt() {
        val send = runBlocking { EvmSend.prepare(reads(), chain, from, 0, to, oneCent) }.ready()
        answers["eth_getTransactionReceipt"] = "null"
        bodies.clear()

        runBlocking { EvmSendLanding(reads(), send).landing(HASH) }

        assertEquals(listOf("eth_chainId", "eth_getTransactionCount", "eth_getTransactionReceipt"), methodsCalled())
        assertEquals(true, bodies.first { it.contains("eth_getTransactionCount") }.contains("\"latest\""))
    }

    /** Prepares a send of one whole [custom] token, the owner's balance of it being 100. */
    private fun prepareCustom(): SendPreparation {
        answers["eth_call"] = balanceAnswer(BigInteger.TEN.pow(20))
        return runBlocking { EvmSend.prepare(reads(), chain, from, 0, to, BigInteger.TEN.pow(18), custom) }
    }

    @Test
    fun aCustomTokenWhoseDecimalsAreUnchangedIsPrepared() {
        answers["eth_call decimals"] = balanceAnswer(BigInteger.valueOf(18L))

        val send = prepareCustom().ready()

        assertEquals(BigInteger.TEN.pow(18), send.valueWei)
        assertEquals("decimals() is read before anything else", Erc20.DECIMALS, paramsOf("eth_call")["data"])
        assertEquals(custom.contract, paramsOf("eth_call")["to"])
    }

    @Test
    fun aCustomTokenWhoseDecimalsChangedIsNotPrepared() {
        answers["eth_call decimals"] = balanceAnswer(BigInteger.valueOf(6L))

        val failure = assertThrows(IllegalArgumentException::class.java) { prepareCustom() }

        assertEquals(
            "This token now reports 6 decimals, not 18. Lumio did not build the send. Remove the token and add it again if this is right.",
            failure.message,
        )
        assertEquals("nothing is read after decimals()", listOf("eth_chainId", "eth_call"), methodsCalled().distinct())
    }

    @Test
    fun aCustomTokenThatNoLongerReportsDecimalsIsNotPrepared() {
        val unreadable = mapOf(
            "a revert" to null,
            "an empty reply" to "\"0x\"",
            "a word above 36" to balanceAnswer(BigInteger.valueOf(37L)),
            "a reply that is not a word" to "\"0x12\"",
        )
        for ((case, answer) in unreadable) {
            bodies.clear()
            failing.remove("eth_call decimals")
            if (answer == null) failing.add("eth_call decimals") else answers["eth_call decimals"] = answer

            val failure = assertThrows(case, IllegalArgumentException::class.java) { prepareCustom() }

            assertEquals(case, "This token no longer reports its decimals. Lumio did not build the send.", failure.message)
            assertFalse(case, methodsCalled().contains("eth_estimateGas"))
        }
    }

    @Test
    fun anEndpointFailureOnTheDecimalsReadIsStillAFailure() {
        unavailable.add("eth_call decimals")

        val failure = assertThrows(RpcFailure::class.java) { prepareCustom() }

        assertEquals(RpcFailure.Reason.UNREACHABLE, failure.reason)
        assertFalse(methodsCalled().contains("eth_estimateGas"))
    }

    @Test
    fun aBundledTokenIsNotAskedForItsDecimals() {
        // A decimals() answer that would refuse the send, so a read of it could not pass unseen.
        answers["eth_call decimals"] = balanceAnswer(BigInteger.valueOf(18L))
        answers["eth_call"] = balanceAnswer(BigInteger.valueOf(100_000_000L))

        runBlocking { EvmSend.prepare(reads(), chain, from, 0, to, BigInteger.valueOf(12_500_000L), usdc, listed = true) }.ready()
        runBlocking { EvmSend.prepare(reads(), chain, from, 0, to, oneCent) }.ready()

        assertFalse("no decimals() call", bodies.any { it.contains(Erc20.DECIMALS) })
    }
}
