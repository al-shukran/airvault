package app.lumio.evm

import app.airvault.chains.evm.signer.DataType
import app.airvault.chains.evm.signer.TxType
import app.airvault.chains.evm.signer.UnsignedTx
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
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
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
        EvmCancel.build(sepolia, 0, from, SEND, attempts.toList(), fast, BigInteger.valueOf(21_000), BigInteger.TEN.pow(18))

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
        fun at(balance: BigInteger) = EvmCancel.refusal(EvmCancel.build(sepolia, 0, from, SEND, listOf(attempt()), fast, BigInteger.valueOf(21_000), balance))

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

    private companion object {
        const val SEND = "6f1c2c0e-2805-4c1a-9d1e-000000000001"
    }
}
