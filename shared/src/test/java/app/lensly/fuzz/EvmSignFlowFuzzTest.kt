package app.lensly.fuzz

import app.airvault.chains.evm.signer.CancelShape
import app.airvault.chains.evm.signer.DataType
import app.airvault.chains.evm.signer.EthSignRequest
import app.airvault.chains.evm.signer.EvmReviewBuilder
import app.airvault.chains.evm.signer.EvmReviewResult
import app.airvault.chains.evm.signer.EvmSigner
import app.airvault.chains.evm.signer.UnsignedTx
import app.lensly.core.parse.InProcessParser
import app.lensly.core.ur.EthSignRequestEncoder
import app.lensly.core.ur.PathStep
import app.lensly.core.wallet.EvmKey
import app.lensly.core.wallet.HdWallet
import app.lensly.core.wallet.toHex
import app.lensly.ui.shippedRegistry
import com.code_intelligence.jazzer.junit.FuzzTest
import com.sparrowwallet.hummingbird.URDecoder
import java.math.BigInteger
import kotlin.test.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.provider.MethodSource
import org.web3j.crypto.RawTransaction
import org.web3j.crypto.TransactionEncoder
import org.web3j.utils.Numeric

/**
 * A scanned `ur:eth-sign-request` through the sandbox scan, the EVM decode, the review builder, the approval and the signature. The input is
 * the request's CBOR. Only the refusals the sign flow shows are caught, so any other exception fails the run.
 */
class EvmSignFlowFuzzTest {

    @MethodSource("seeds")  // Jazzer requires @FuzzTest to be the last annotation on the method.
    @FuzzTest(maxDuration = "15m")
    fun ethSignRequestIsScannedReviewedAndSigned(bytes: ByteArray) {
        run(bytes)
    }

    @Test
    fun everySeedIsSigned() {
        seeds().forEachIndexed { index, seed -> assertEquals(Reach.SIGNED, run(seed), "seed $index") }
    }

    companion object {
        private val registry = shippedRegistry()
        private val reviews = EvmReviewBuilder(registry, InProcessParser::decodeCall)
        private val wallet = HdWallet(PipelineFuzz.seed)

        private fun run(cbor: ByteArray): Reach {
            val request = PipelineFuzz.request(EthSignRequest.UR_TYPE, cbor) ?: return Reach.REFUSED
            if (EvmSigner.refusalBeforeRouting(request) != null) return Reach.PARSED
            val decoded = EvmSigner.decode(request)
            val sent = decoded.parsed.request
            // The checks the app makes before the review (SignPipeline): the wallet, the path and the named address.
            if (sent.sourceFingerprint != PipelineFuzz.masterFingerprint) return Reach.PARSED
            val key = EvmKey.of(sent.derivationPath, PipelineFuzz.ACCOUNTS) ?: return Reach.PARSED
            val address = wallet.address(key.account, key.index)
            val named = sent.address
            if (named != null && !address.equals("0x" + named.toHex(), ignoreCase = true)) return Reach.PARSED
            val built = (reviews.review(decoded.parsed, address, key.path) as? EvmReviewResult.Ok)?.review ?: return Reach.PARSED
            val cancel = sent.cancelSignData?.let { signData ->
                val send = (decoded.parsed.tx as? UnsignedTx.Result.Ok)?.tx ?: return Reach.PARSED
                CancelShape.decode(signData, sent.dataType)?.let { CancelShape.of(send, it, address) } ?: return Reach.PARSED
            }
            val review = cancel?.let { CancelShape.shownIn(built, it, "Account", registry.network(it.chainId.longValueExact())) } ?: built
            val approval = PipelineFuzz.approve(review, request, key.accountIndex) ?: return Reach.REVIEWED
            return try {
                EvmSigner.sign(decoded, approval, PipelineFuzz.keys(EvmSigner))
                Reach.SIGNED
            } catch (e: IllegalArgumentException) {
                Reach.REVIEWED
            }
        }

        private const val MAINNET = 1L
        private const val RECIPIENT = "0x1111111111111111111111111111111111111111"
        private const val USDC = "0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48"
        private val GWEI: BigInteger = BigInteger.TEN.pow(9)
        private val NONCE: BigInteger = BigInteger.valueOf(7)
        private val GAS: BigInteger = BigInteger.valueOf(21_000)

        private const val TYPED_DATA = """{"types":{"EIP712Domain":[{"name":"name","type":"string"},{"name":"chainId","type":"uint256"}],""" +
            """"Mail":[{"name":"contents","type":"string"}]},"primaryType":"Mail",""" +
            """"domain":{"name":"Lensly","chainId":1},"message":{"contents":"hello"}}"""

        private fun eip1559(to: String, value: BigInteger, data: String, gas: BigInteger, tip: Long, max: Long): ByteArray =
            TransactionEncoder.encode(
                RawTransaction.createTransaction(MAINNET, NONCE, gas, to, value, data, GWEI * tip.toBigInteger(), GWEI * max.toBigInteger()),
            )

        private fun legacy(): ByteArray = TransactionEncoder.encode(
            RawTransaction.createTransaction(NONCE, GWEI * BigInteger.TEN, GAS, RECIPIENT, BigInteger.ONE, ""),
            MAINNET,
        )

        private fun request(signData: ByteArray, type: DataType, cancel: ByteArray? = null): ByteArray {
            val path = listOf(PathStep(44, true), PathStep(60, true), PathStep(0, true), PathStep(0, false), PathStep(0, false))
            val frames = EthSignRequestEncoder.encode(
                EthSignRequest(
                    requestId = ByteArray(16) { 0x11 },
                    signData = signData,
                    dataType = type,
                    chainId = MAINNET,
                    derivationPath = path,
                    sourceFingerprint = PipelineFuzz.masterFingerprint,
                    address = null,
                    origin = "Lumio",
                    cancelSignData = cancel,
                ),
                maxFragment = 4096,
            )
            return URDecoder.decode(frames.first()).cborBytes
        }

        @JvmStatic
        fun seeds(): List<ByteArray> {
            val word = { hex: String -> Numeric.cleanHexPrefix(hex).padStart(64, '0') }
            val usdcTransfer = "0xa9059cbb" + word(RECIPIENT) + word("f4240")
            val account = wallet.address(0, 0)
            return listOf(
                request(eip1559(RECIPIENT, BigInteger.ONE, "", GAS, tip = 1, max = 20), DataType.TYPED_TRANSACTION),
                request(legacy(), DataType.TRANSACTION),
                request(eip1559(USDC, BigInteger.ZERO, usdcTransfer, BigInteger.valueOf(65_000), tip = 1, max = 20), DataType.TYPED_TRANSACTION),
                request("hello".toByteArray(), DataType.PERSONAL_MESSAGE),
                request(TYPED_DATA.toByteArray(), DataType.TYPED_DATA),
                request(
                    eip1559(RECIPIENT, BigInteger.ONE, "", GAS, tip = 1, max = 20),
                    DataType.TYPED_TRANSACTION,
                    cancel = eip1559(account, BigInteger.ZERO, "", GAS, tip = 2, max = 40),
                ),
            )
        }
    }
}
