package app.lumio.evm

import app.airvault.chains.evm.signer.DataType
import app.airvault.chains.evm.signer.Permit2Revoke
import app.airvault.chains.evm.signer.TxType
import app.airvault.chains.evm.signer.UnsignedTx
import app.lensly.core.wallet.toHex
import app.lumio.tokens.Token
import java.math.BigInteger
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.web3j.utils.Numeric

/** The revoke of an ERC-20 approval (#2762 T3): approve(spender, 0) to the token contract, of value 0, with nothing else in it. */
class EvmRevokeTest {
    private val mainnet = EvmChain(1L, "Ethereum", "ETH", 18, testnet = false, explorerUrl = null)
    private val usdc = Token(1L, "0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48", "USDC", "USD Coin", 6)
    private val from = "0x9858EfFD232B4033E47d90003D41EC34EcaEda94"
    private val spender = "0x1111111111111111111111111111111111111111"
    private val server = MockWebServer()
    private val estimate = AtomicLong(46_000L)
    private val bodies = CopyOnWriteArrayList<String>()

    @Before
    fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body?.utf8().orEmpty()
                bodies += body
                val result = when (Regex("\"method\":\"([^\"]+)\"").find(body)?.groupValues?.get(1)) {
                    "eth_chainId" -> "\"0x1\""
                    "eth_getBalance" -> "\"0x" + BigInteger.TEN.pow(18).toString(16) + "\""
                    "eth_getTransactionCount" -> if (body.contains("\"latest\"")) "\"0x5\"" else "\"0x7\""
                    "eth_feeHistory" -> "{\"baseFeePerGas\":[\"0x3b9aca00\",\"0x3b9aca00\"]}"
                    "eth_maxPriorityFeePerGas" -> "\"0x3b9aca00\""
                    "eth_estimateGas" -> if (estimate.get() == RATE_LIMITED) {
                        return MockResponse.Builder().code(429).build()
                    } else if (estimate.get() < 0) {
                        return MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"error":{"code":3,"message":"execution reverted"}}""").build()
                    } else {
                        "\"0x" + estimate.get().toString(16) + "\""
                    }
                    else -> return MockResponse.Builder().code(400).build()
                }
                return MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"result":$result}""").build()
            }
        }
        server.start()
    }

    @After
    fun stop() {
        server.close()
    }

    private fun reads(): EvmReads = testReads(EvmSettings(rpc = mapOf(1L to rpcInUse(server.url("/").toString()))))

    private fun prepare(token: Token = usdc, to: String = spender): PreparedSend = runBlocking { EvmRevoke.prepare(reads(), mainnet, from, 0, token, to) }

    private fun revoke(to: String = spender, value: BigInteger = BigInteger.ZERO, token: Token? = usdc): PreparedSend = PreparedSend(
        chain = mainnet,
        index = 0,
        from = from,
        to = to,
        valueWei = value,
        nonce = 7,
        gasLimit = BigInteger.valueOf(69_000),
        maxFeePerGas = BigInteger.valueOf(3_000_000_000L),
        maxPriorityFeePerGas = BigInteger.valueOf(1_000_000_000L),
        balanceWei = BigInteger.TEN.pow(18),
        token = token,
        kind = SendKind.REVOKE,
    )

    /** The transaction Lensly is asked to sign, read back from the payload. */
    private fun signed(send: PreparedSend): UnsignedTx = assertIs<UnsignedTx.Result.Ok>(UnsignedTx.decode(send.payload, DataType.TYPED_TRANSACTION)).tx

    @Test
    fun aRevokeCallsTheTokenWithApproveOfZeroAndNoValue() {
        val send = revoke()
        val tx = signed(send)

        assertEquals(USDC_CHECKSUM, tx.to)
        assertEquals(BigInteger.ZERO, tx.value)
        assertEquals(REVOKE_CALLDATA, tx.data)
        assertEquals(TxType.EIP1559, tx.type)
        assertEquals(BigInteger.ONE, tx.chainId)
        assertEquals(send.maxFeeWei, send.maxCostWei)
        // The exact bytes Lensly's EvmReviewTest reads as "Approves 0x1111…1111 to spend 0 USDC." with no warning.
        assertEquals(REVOKE_PAYLOAD, "0x" + send.payload.toHex())
    }

    @Test
    fun aFeeEditKeepsTheRevoke() {
        val edited = revoke().withFees(9, BigInteger.valueOf(80_000), BigInteger.valueOf(4_000_000_000L), BigInteger.valueOf(2_000_000_000L))
        val tx = signed(edited)

        assertEquals(SendKind.REVOKE, edited.kind)
        assertEquals(USDC_CHECKSUM, tx.to)
        assertEquals(BigInteger.ZERO, tx.value)
        assertEquals(REVOKE_CALLDATA, tx.data)
        assertEquals(BigInteger.valueOf(9), tx.nonce)
        assertEquals(BigInteger.valueOf(80_000), tx.gasLimit)
    }

    @Test
    fun aRevokeWithAnAmountOrWithoutATokenIsRefused() {
        assertFailsWith<IllegalArgumentException> { revoke(value = BigInteger.ONE) }
        assertFailsWith<IllegalArgumentException> { revoke(token = null) }
    }

    @Test
    fun theZeroSpenderAndMalformedAddressesAreRefused() {
        val refused = listOf(
            "0x" + "0".repeat(40),
            "0x" + "1".repeat(39),
            "0x" + "1".repeat(41),
            "1".repeat(42),
            "0x" + "g".repeat(40),
            // Mixed capitals that do not match the EIP-55 checksum (the checksum form is 0xA0b86991c6218b36c1d19D4a2e9Eb0cE3606eB48).
            "0xa0B86991c6218b36c1d19D4a2e9Eb0cE3606eB48",
        )
        for (address in refused) {
            assertFailsWith<IllegalArgumentException>(address) { revoke(to = address) }
            assertFailsWith<IllegalArgumentException>(address) { revoke(token = usdc.copy(contract = address)) }
        }
        // The checksum form and the lower-case form of the same address are each taken.
        assertEquals(REVOKE_CALLDATA_USDC_SPENDER, signed(revoke(to = USDC_CHECKSUM)).data)
        assertEquals(REVOKE_CALLDATA_USDC_SPENDER, signed(revoke(to = usdc.contract)).data)
    }

    @Test
    fun aRevokeIsPreparedFromThePendingNonceTheFeesAndTheEstimateOfItsOwnCall() {
        val send = prepare()
        val tx = signed(send)

        assertEquals(SendKind.REVOKE, send.kind)
        assertEquals(7L, send.nonce)
        assertEquals(5L, send.confirmedNonce)
        assertEquals(BigInteger.valueOf(3_000_000_000L), send.maxFeePerGas)
        assertEquals(BigInteger.valueOf(1_000_000_000L), send.maxPriorityFeePerGas)
        assertEquals(BigInteger.valueOf(69_000), send.gasLimit)
        assertEquals(USDC_CHECKSUM, tx.to)
        assertEquals(BigInteger.ZERO, tx.value)
        assertEquals(REVOKE_CALLDATA, tx.data)
        val estimated = paramsOf("eth_estimateGas")
        assertEquals(from, estimated["from"])
        assertEquals(USDC_CHECKSUM, estimated["to"])
        assertEquals("0x0", estimated["value"])
        assertEquals(REVOKE_CALLDATA, estimated["data"])
    }

    /** #3341: the revoke of an allowance held inside Permit2 calls Permit2 with approve(token, spender, 0, 0), and its estimate is of that call. */
    @Test
    fun aPermit2RevokeCallsPermit2WithApproveOfTheTokenTheSpenderAndZero() {
        val send = runBlocking { EvmRevoke.prepare(reads(), mainnet, from, 0, usdc, spender, permit2 = true) }
        val tx = signed(send)

        assertEquals(SendKind.PERMIT2_REVOKE, send.kind)
        assertEquals(PERMIT2, tx.to)
        assertEquals(BigInteger.ZERO, tx.value)
        assertEquals(PERMIT2_REVOKE_CALLDATA, tx.data)
        // #3407: Lensly reads this exact transaction as Permit2's revoke of the token for the spender, not as an unknown call.
        val read = assertNotNull(Permit2Revoke.of(checkNotNull(tx.to), tx.value, Numeric.hexStringToByteArray(tx.data)))
        assertEquals(usdc.contract, read.token)
        assertEquals(spender, read.spender)
        assertEquals(send.maxFeeWei, send.maxCostWei)
        val estimated = paramsOf("eth_estimateGas")
        assertEquals(PERMIT2, estimated["to"])
        assertEquals("0x0", estimated["value"])
        assertEquals(PERMIT2_REVOKE_CALLDATA, estimated["data"])
    }

    /** As a cancel (#3069): the estimate is taken up to EvmSend.MAX_TRANSFER_ESTIMATE (1,000,000), and above it no revoke is built. */
    @Test
    fun anEstimateAboveAMillionBuildsNoRevoke() {
        estimate.set(1_000_000L)
        assertEquals(BigInteger.valueOf(1_500_000L), prepare().gasLimit)

        estimate.set(1_000_001L)
        val refused = assertFailsWith<EvmRevoke.NoEstimate> { prepare() }
        assertEquals(
            "The endpoint estimated more than 1,000,000 gas for this revoke, far more than an approval costs. Lumio did not build the revoke.",
            refused.words,
        )
    }

    /**
     * Decision 2026-12-10 (#2762 D5(a)): a revoke whose gas estimate fails is refused. The endpoint's refusal of the estimate builds no revoke and is
     * told apart from a failed read of what the revoke needs, which is an RpcFailure, so the review can say which one happened.
     */
    @Test
    fun anEstimateTheEndpointRefusesBuildsNoRevoke() {
        estimate.set(-1L)
        val refused = assertFailsWith<EvmRevoke.NoEstimate> { prepare() }
        assertEquals(null, refused.words)
        assertIs<RpcFailure>(refused.cause)
    }

    /**
     * Decision 2026-12-10: only an estimate the endpoint answers with an error, or with an answer that does not read, is no estimate. A rate-limited or
     * unanswered estimate is a failed read, so the review says Lumio could not read what the revoke needs, not that the revoke could fail (lane a and
     * lane b of the #3332 review).
     */
    @Test
    fun aRateLimitedEstimateIsAFailedReadAndNotARefusal() {
        estimate.set(RATE_LIMITED)
        val failed = assertFailsWith<RpcFailure> { prepare() }
        assertEquals(RpcFailure.Reason.UNREACHABLE, failed.reason)
    }

    @Test
    fun aRevokeOfTheZeroSpenderOrOfAnotherChainsTokenIsRefusedBeforeAnyRead() {
        assertFailsWith<IllegalArgumentException> { prepare(to = "0x" + "0".repeat(40)) }
        assertFailsWith<IllegalArgumentException> { prepare(to = "0x1234") }
        assertFailsWith<IllegalArgumentException> { prepare(token = usdc.copy(chainId = 10L)) }
        assertTrue(bodies.isEmpty(), "no read: $bodies")
    }

    /** The first parameter object of the recorded [method] call, as its string fields. */
    private fun paramsOf(method: String): Map<String, String> {
        val body = bodies.first { it.contains("\"method\":\"$method\"") }
        val first = Json.parseToJsonElement(body).jsonObject["params"]!!.jsonArray[0].jsonObject
        return first.mapValues { it.value.jsonPrimitive.content }
    }

    private companion object {
        /** The estimate value that makes the endpoint answer 429. */
        const val RATE_LIMITED = -2L

        const val USDC_CHECKSUM = "0xA0b86991c6218b36c1d19D4a2e9Eb0cE3606eB48"

        const val PERMIT2 = "0x000000000022D473030F116dDEE9F6B43aC78BA3"

        /** approve(USDC, 0x1111…1111, 0, 0) of Permit2, as `cast calldata "approve(address,address,uint160,uint48)"` writes it. */
        const val PERMIT2_REVOKE_CALLDATA = "0x87517c45" + "000000000000000000000000a0b86991c6218b36c1d19d4a2e9eb0ce3606eb48" +
            "0000000000000000000000001111111111111111111111111111111111111111" +
            "0000000000000000000000000000000000000000000000000000000000000000" + "0000000000000000000000000000000000000000000000000000000000000000"

        /** approve(0x1111…1111, 0), byte for byte: the selector 0x095ea7b3, the spender as one word, then 0 as one word. */
        const val REVOKE_CALLDATA = "0x095ea7b3" + "000000000000000000000000" + "1111111111111111111111111111111111111111" +
            "0000000000000000000000000000000000000000000000000000000000000000"

        /** approve(USDC's own address, 0): the spender word is the lower-case address, whichever case was given. */
        const val REVOKE_CALLDATA_USDC_SPENDER = "0x095ea7b3" + "000000000000000000000000" + "a0b86991c6218b36c1d19d4a2e9eb0ce3606eb48" +
            "0000000000000000000000000000000000000000000000000000000000000000"

        /** The signed payload of [revoke] (nonce 7, gas 69,000, fee cap 3 gwei, priority 1 gwei), pinned in Lensly's EvmReviewTest too. */
        const val REVOKE_PAYLOAD = "0x02f86d0107843b9aca0084b2d05e0083010d8894a0b86991c6218b36c1d19d4a2e9eb0ce3606eb4880b844" +
            "095ea7b3000000000000000000000000111111111111111111111111111111111111111100000000000000000000000000000000000000000000000000000000" +
            "00000000c0"
    }
}
