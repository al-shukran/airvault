package app.lumio.evm

import app.airvault.chains.evm.signer.DataType
import app.airvault.chains.evm.signer.EvmSigned
import app.airvault.chains.evm.signer.TxType
import app.airvault.chains.evm.signer.UnsignedTx
import app.airvault.chains.evm.signer.signedFields
import app.lensly.core.evm.EvmFixtures
import app.lensly.core.evm.TxSigner
import app.lensly.core.wallet.toHex
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxStore
import app.lumio.send.cancel.EvmFee
import app.lumio.send.cancel.ReplacementFee
import java.math.BigInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import org.junit.Test

/** The cancel of a pending EVM send (#2805): 0 to the sending account itself, no data, in the send's nonce, at the cancel's fee, under the send's ID. */
class EvmCancelTest {
    private val sepolia = EvmChain(11_155_111L, "Sepolia", "ETH", 18, true, null)
    private val from = "0x9858EfFD232B4033E47d90003D41EC34EcaEda94"
    private val to = "0x9f8F72aA9304c8B593d555F12eF6589cC3A579A2"
    private val usdc = TxAsset(contract = "0x1c7d4b196cb0c7b01d743fbc6116a902379c7238", symbol = "USDC", name = "USD Coin", decimals = 6)
    private val fast = EvmFee(BigInteger.valueOf(14_000_000_000L), BigInteger.valueOf(2_000_000_000L))

    private fun attempt(
        nonce: Long = 41,
        chain: String = TxStore.networkKey(NetworkId(Networks.evm(sepolia.chainId), testnet = true)),
        sendId: String = SEND,
        asset: TxAsset? = TxAsset(contract = null, symbol = "ETH", name = "Sepolia", decimals = 18),
        index: Int = 0,
    ): SendAttempt = SendAttempt(
        index = index,
        kind = AttemptKind.SEND,
        txid = "0x" + "9".repeat(64),
        plannedFee = BigInteger.valueOf(21_000L * 2_400_000_000L),
        sentAtMs = 0L,
        status = AttemptStatus.PENDING,
        chain = chain,
        slot = AttemptSlot.Evm(nonce),
        amount = BigInteger("4850000000000000000"),
        asset = asset,
        recipient = to,
        feeDetail = AttemptFeeDetail.Evm(BigInteger.valueOf(1_000_000_000L), BigInteger.valueOf(21_000), legacy = false),
        maxFeePerGas = BigInteger.valueOf(2_400_000_000L),
        sendId = sendId,
    )

    private fun cancelOf(vararg attempts: SendAttempt): PreparedSend =
        EvmCancel.build(sepolia, 0, from, SEND, attempts.toList(), emptyList(), fast, BigInteger.valueOf(21_000), BigInteger.TEN.pow(18))

    /** The transaction the cancel asks Lensly to sign, read back from its payload. */
    private fun signed(cancel: PreparedSend): UnsignedTx = assertIs<UnsignedTx.Result.Ok>(UnsignedTx.decode(cancel.payload, DataType.TYPED_TRANSACTION)).tx

    @Test
    fun theCancelSendsNothingToTheSenderInTheSendsNonce() {
        val cancel = cancelOf(attempt())
        val tx = signed(cancel)

        assertEquals(from.lowercase(), tx.to?.lowercase())
        assertEquals(BigInteger.ZERO, tx.value)
        assertEquals(0, org.web3j.utils.Numeric.hexStringToByteArray(tx.data).size)
        assertEquals(BigInteger.valueOf(41), tx.nonce)
        assertEquals(BigInteger.valueOf(sepolia.chainId), tx.chainId)
        assertEquals(TxType.EIP1559, tx.type)
        assertEquals(SEND, cancel.sendId)
    }

    @Test
    fun theCancelPaysTheReplacementFee() {
        val tx = signed(cancelOf(attempt()))
        val fee = ReplacementFee.evmCancelFee(fast, listOf(attempt()))

        assertEquals(fee.maxFeePerGas, tx.maxFeePerGas)
        assertEquals(fee.maxPriorityFeePerGas, tx.maxPriorityFeePerGas)
        assertEquals(BigInteger.valueOf(21_000), tx.gasLimit)
    }

    @Test
    fun aTokenSendsCancelCallsNoToken() {
        val tx = signed(cancelOf(attempt(asset = usdc)))

        assertEquals(from.lowercase(), tx.to?.lowercase())
        assertEquals(BigInteger.ZERO, tx.value)
        assertEquals(0, org.web3j.utils.Numeric.hexStringToByteArray(tx.data).size)
    }

    @Test
    fun attemptsOfAnotherChainOrSendOrNonceAreRefused() {
        assertFailsWith<IllegalArgumentException> { cancelOf(attempt(chain = "EVM:1")) }
        assertFailsWith<IllegalArgumentException> { cancelOf(attempt(sendId = "another")) }
        assertFailsWith<IllegalArgumentException> { cancelOf(attempt(), attempt(nonce = 42, index = 1)) }
        assertFailsWith<IllegalArgumentException> { cancelOf() }
    }

    @Test
    fun aFeeEditKeepsTheCancelInTheSendsSlot() {
        val cancel = cancelOf(attempt())
        val edited = cancel.withFees(nonce = 99, gasLimit = BigInteger.valueOf(30_000), maxFeePerGas = BigInteger.valueOf(20_000_000_000L), maxPriorityFeePerGas = BigInteger.valueOf(3_000_000_000L))
        val applied = EvmCancel.withFees(cancel, edited)
        val tx = signed(applied)

        assertEquals(BigInteger.valueOf(41), tx.nonce)
        assertEquals(SEND, applied.sendId)
        assertEquals(from.lowercase(), tx.to?.lowercase())
        assertEquals(BigInteger.ZERO, tx.value)
        assertEquals(BigInteger.valueOf(30_000), tx.gasLimit)
        assertEquals(BigInteger.valueOf(20_000_000_000L), tx.maxFeePerGas)
        assertEquals(BigInteger.valueOf(3_000_000_000L), tx.maxPriorityFeePerGas)
    }

    /** #3049: the cancel is refused while the balance does not cover what it can cost at its fees, and only then. */
    @Test
    fun aCancelTheBalanceCannotPayHasARefusal() {
        val cost = cancelOf(attempt()).maxCostWei
        fun at(balance: BigInteger) =
            EvmCancel.refusal(EvmCancel.build(sepolia, 0, from, SEND, listOf(attempt()), emptyList(), fast, BigInteger.valueOf(21_000), balance))

        assertEquals(BigInteger.valueOf(294_000_000_000_000L), cost)
        assertEquals(null, at(cost))
        assertEquals(null, at(BigInteger.TEN.pow(18)))
        assertEquals("The balance is 0.00005 ETH, but this cancel can cost up to 0.000294 ETH at these fees.", at(BigInteger.valueOf(50_000_000_000_000L)))
        assertEquals("The balance is 0.000293999999999999 ETH, but this cancel can cost up to 0.000294 ETH at these fees.", at(cost - BigInteger.ONE))
    }

    @Test
    fun aPlainTransferKeepsItsExactGasAndAnythingElseGetsTheSendsMargin() {
        assertEquals(BigInteger.valueOf(21_000), EvmCancel.gasLimitOf(BigInteger.valueOf(21_000)))
        assertEquals(BigInteger.valueOf(45_000), EvmCancel.gasLimitOf(BigInteger.valueOf(30_000)))
    }

    /**
     * #3069: the cancel takes the endpoint's estimate up to the send's ceiling (EvmSend.MAX_TRANSFER_ESTIMATE, 1,000,000), and above it builds no
     * cancel, with words the cancel page shows.
     */
    @Test
    fun anEstimateAboveAMillionBuildsNoCancel() {
        val estimate = AtomicLong()
        val server = mainnetServer { estimate.get() }
        try {
            val attempts = listOf(attempt(chain = MAINNET_KEY))
            fun prepareAt(gas: Long): PreparedSend {
                estimate.set(gas)
                return runBlocking { EvmCancel.load(readsOf(server), mainnet, from, 0, SEND, attempts, emptyList()).fresh }
            }

            assertEquals(BigInteger.valueOf(1_500_000L), prepareAt(1_000_000L).gasLimit)
            val refused = assertFailsWith<RpcFailure> { prepareAt(1_000_001L) }
            assertEquals(
                "The endpoint estimated more than 1,000,000 gas for this cancel, far more than a plain transfer costs. Lumio did not build the cancel.",
                refused.message,
            )
        } finally {
            server.close()
        }
    }

    /**
     * #2805 T5 (Decision 2026-12-10): the minimum the cancel's fee sheet enforces is taken over every pending attempt of the send. After a cancel at 14
     * gwei (priority fee 2 gwei) that did not land, the send at 2.4 gwei (1 gwei) no longer sets it: a new cancel pays at least 15.4 gwei (2.2 gwei).
     */
    @Test
    fun theCancelsMinimumIsTakenOverEveryPendingAttempt() {
        val send = attempt(chain = MAINNET_KEY)
        val earlierCancel = send.copy(
            index = 1,
            kind = AttemptKind.CANCEL,
            txid = "0x" + "8".repeat(64),
            maxFeePerGas = BigInteger.valueOf(14_000_000_000L),
            feeDetail = AttemptFeeDetail.Evm(BigInteger.valueOf(2_000_000_000L), BigInteger.valueOf(21_000), legacy = false),
        )
        val server = mainnetServer { 21_000L }
        try {
            val loaded = runBlocking { EvmCancel.load(readsOf(server), mainnet, from, 0, SEND, listOf(send, earlierCancel), emptyList()) }

            assertEquals(EvmFee(BigInteger.valueOf(15_400_000_000L), BigInteger.valueOf(2_200_000_000L)), loaded.least)
            assertEquals(loaded.least.maxFeePerGas, loaded.fresh.maxFeePerGas)
            assertEquals(loaded.least.maxPriorityFeePerGas, loaded.fresh.maxPriorityFeePerGas)
        } finally {
            server.close()
        }
    }

    /**
     * #3398: the cancel's least fee covers every pending attempt of the account at the send's nonce, as Replace Send takes them (Decision 2026-12-10).
     * Another send placed in nonce 41 at 20 gwei (priority fee 3 gwei) sets it at 22 gwei (3.3 gwei), above the send's own 2.64 gwei; attempts at
     * another nonce or on another network do not count.
     */
    @Test
    fun theCancelsMinimumCoversAnotherSendAtTheNonce() {
        val send = attempt(chain = MAINNET_KEY)
        val otherSend = send.copy(
            txid = "0x" + "7".repeat(64),
            sendId = "another-send",
            maxFeePerGas = BigInteger.valueOf(20_000_000_000L),
            feeDetail = AttemptFeeDetail.Evm(BigInteger.valueOf(3_000_000_000L), BigInteger.valueOf(21_000), legacy = false),
        )
        val elsewhere = listOf(
            otherSend.copy(txid = "0x" + "6".repeat(64), slot = AttemptSlot.Evm(42), maxFeePerGas = BigInteger.valueOf(90_000_000_000L)),
            otherSend.copy(txid = "0x" + "5".repeat(64), chain = TxStore.networkKey(NetworkId(Networks.evm(sepolia.chainId), testnet = true)),
                maxFeePerGas = BigInteger.valueOf(90_000_000_000L)),
        )
        val server = mainnetServer { 21_000L }
        try {
            val loaded = runBlocking { EvmCancel.load(readsOf(server), mainnet, from, 0, SEND, listOf(send), listOf(send, otherSend) + elsewhere) }

            assertEquals(EvmFee(BigInteger.valueOf(22_000_000_000L), BigInteger.valueOf(3_300_000_000L)), loaded.least)
            assertEquals(loaded.least, EvmFee(loaded.fresh.maxFeePerGas, loaded.fresh.maxPriorityFeePerGas))
            assertEquals(SEND, loaded.fresh.sendId)
            assertEquals(listOf(send, otherSend), EvmCancel.atNonce(listOf(send), listOf(send, otherSend) + elsewhere))
        } finally {
            server.close()
        }
    }

    /**
     * #3294: with Lensly's deterministic (RFC 6979) signature, a cancel planned after the node refused the stored cancel, on a chain whose fee suggestion
     * has not moved, would be the refused transaction again. The refused bytes stay with the send's attempt, and the cancel loaded again has a fee cap
     * 1 wei higher.
     */
    @Test
    fun aCancelLoadedAfterTheNodeRefusedTheStoredOneIsNeverTheRefusedBytes() {
        val server = mainnetServer { 21_000L }
        try {
            val send = attempt(chain = MAINNET_KEY)
            val first = runBlocking { EvmCancel.load(readsOf(server), mainnet, from, 0, SEND, listOf(send), emptyList()) }.fresh
            val signature = TxSigner.signatureOf(first.payload, EvmSigned(first.tx.signedFields()), EvmFixtures.singleKeySigner(EvmFixtures.artKey))
            val refused = checkNotNull(first.tx.encodeSigned(signature))

            val loaded = runBlocking { EvmCancel.load(readsOf(server), mainnet, from, 0, SEND, listOf(send.copy(refusedCancels = listOf(refused.toHex()))), emptyList()) }
            assertContentEquals(refused, loaded.refused.single())
            // The review opens with the cancel unlike every refused one (EvmCancelFlow).
            val shown = EvmCancel.unlike(loaded.fresh, loaded.refused)
            assertFalse(shown.tx.encodeSigned(signature).contentEquals(refused), "Lensly is never asked for the refused transaction again")
            assertEquals(first.maxFeePerGas + BigInteger.ONE, shown.maxFeePerGas)
            assertEquals(first.maxPriorityFeePerGas, shown.maxPriorityFeePerGas)
            assertEquals(first.nonce, shown.nonce)
            assertSame(shown, EvmCancel.unlike(shown, loaded.refused), "a fee the sheet applies is raised only when it would be a refused one")

            // PR #3301 review (lanes A and B, finding 1): the node refused the cancel 1 wei higher too; neither refused cancel is planned again.
            val secondSignature = TxSigner.signatureOf(shown.payload, EvmSigned(shown.tx.signedFields()), EvmFixtures.singleKeySigner(EvmFixtures.artKey))
            val second = checkNotNull(shown.tx.encodeSigned(secondSignature))
            val twice = runBlocking {
                EvmCancel.load(readsOf(server), mainnet, from, 0, SEND, listOf(send.copy(refusedCancels = listOf(refused.toHex(), second.toHex()))), emptyList())
            }
            assertEquals(first.maxFeePerGas + BigInteger.TWO, EvmCancel.unlike(twice.fresh, twice.refused).maxFeePerGas)
        } finally {
            server.close()
        }
    }

    private val mainnet = EvmChain(1L, "Ethereum", "ETH", 18, testnet = false, explorerUrl = null)

    private fun readsOf(server: MockWebServer): EvmReads = testReads(EvmSettings(rpc = mapOf(1L to rpcInUse(server.url("/").toString()))))

    /** A started Ethereum mainnet endpoint: a balance of 1 ETH, a base fee and a priority fee of 1 gwei each, and [estimate] gas for a transfer. */
    private fun mainnetServer(estimate: () -> Long): MockWebServer = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val result = when (Regex("\"method\":\"([^\"]+)\"").find(request.body?.utf8().orEmpty())?.groupValues?.get(1)) {
                    "eth_chainId" -> "\"0x1\""
                    "eth_getBalance" -> "\"0x" + BigInteger.TEN.pow(18).toString(16) + "\""
                    "eth_feeHistory" -> "{\"baseFeePerGas\":[\"0x3b9aca00\",\"0x3b9aca00\"]}"
                    "eth_maxPriorityFeePerGas" -> "\"0x3b9aca00\""
                    "eth_estimateGas" -> "\"0x" + estimate().toString(16) + "\""
                    else -> return MockResponse.Builder().code(400).build()
                }
                return MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"result":$result}""").build()
            }
        }
        start()
    }

    private companion object {
        val MAINNET_KEY = TxStore.networkKey(NetworkId(Networks.evm(1L), testnet = false))

        const val SEND = "6f1c2c0e-2805-4c1a-9d1e-000000000001"
    }
}
