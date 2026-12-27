package app.lensly.app.sign

import app.airvault.chains.algorand.signer.AlgorandRequestCheck
import app.airvault.chains.evm.signer.DataType
import app.airvault.chains.evm.signer.EthSignRequest
import app.airvault.chains.evm.signer.EvmRequestParser
import app.airvault.chains.evm.signer.EvmReviewBuilder
import app.airvault.chains.evm.signer.EvmReviewResult
import app.airvault.chains.evm.signer.TxType
import app.airvault.chains.evm.signer.UnsignedTx
import app.airvault.chains.solana.signer.SolSignRequest
import app.airvault.chains.solana.signer.SolSignType
import app.airvault.chains.solana.signer.SolanaRequestCheck
import app.airvault.core.model.DisplayValue
import app.airvault.core.model.Review
import app.lensly.core.parse.InProcessParser
import app.lensly.core.ur.PathStep
import app.lensly.ui.shippedRegistry
import app.airvault.chains.algorand.signer.toReview as algorandReview
import app.airvault.chains.solana.signer.toReview as solanaReview
import fr.acinq.bitcoin.Base58
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.assertEquals
import org.junit.Test

/** The row of the origin a request names is the request's word, so each chain app shows it below the recipient and the amount. */
class ReviewOriginRowOrderTest {

    @Test
    fun theOriginRowComesAfterTheRecipientAndAmountRowsOnEveryChain() {
        val recipientThenAmount = listOf("recipient", "amount", "origin")

        assertEquals(
            // A Solana transfer shows its amount above its recipient.
            mapOf("Ethereum" to recipientThenAmount, "Algorand" to recipientThenAmount, "Solana" to listOf("amount", "recipient", "origin")),
            mapOf(
                "Ethereum" to rowOrder(tokenTransferReview(), SEND_EVM_RECIPIENT),
                "Algorand" to rowOrder(algorandPaymentReview(), SEND_ALGORAND_RECEIVER),
                "Solana" to rowOrder(solTransferReview(), solanaAddressOf(9)),
            ),
        )
    }

    /** The recipient, amount and origin rows of [review], in the order the screen shows them. */
    private fun rowOrder(review: Review, recipient: String): List<String> = review.sections.flatMap { it.rows }.mapNotNull { row ->
        when {
            row.label == "Claimed by Request (Not Verified)" -> "origin"
            (row.value as? DisplayValue.Address)?.address == recipient -> "recipient"
            row.label in setOf("value", "Amount", "SOL Transfer") -> "amount"
            else -> null
        }
    }
}

/** An ERC-20 transfer, whose recipient and amount are rows of the call's arguments. */
private fun tokenTransferReview(): Review {
    val tx = UnsignedTx(
        type = TxType.LEGACY_EIP155,
        chainId = BigInteger.ONE,
        nonce = BigInteger.valueOf(7),
        to = SEND_EVM_USDC,
        value = BigInteger.ZERO,
        data = "0x" + transferCalldata(1_500_000),
        gasLimit = BigInteger.valueOf(60_000),
        gasPrice = BigInteger.valueOf(2_000_000_000),
        maxPriorityFeePerGas = null,
        maxFeePerGas = null,
    )
    val request = EthSignRequest(
        requestId = null,
        signData = checkNotNull(tx.encode()),
        dataType = DataType.TRANSACTION,
        chainId = 1,
        derivationPath = listOf(PathStep(44, true), PathStep(60, true), PathStep(0, true), PathStep(0, false), PathStep(0, false)),
        sourceFingerprint = null,
        address = null,
        origin = ORIGIN,
    )
    val result = EvmReviewBuilder(shippedRegistry(), InProcessParser::decodeCall).review(EvmRequestParser.parsedOf(request), SEND_EVM_OWNER)
    return (result as EvmReviewResult.Ok).review
}

/** The SDK's `pay_basic` payment of 1.5 ALGO. */
private fun algorandPaymentReview(): Review {
    val path = listOf(PathStep(44, true), PathStep(283, true), PathStep(0, true), PathStep(0, false), PathStep(0, false))
    val sender = hexBytes("7491ae7345271b581e36e46aba59dd0179b9bd1467c72e3c660fc8c2bd2c6538")
    val result = AlgorandRequestCheck.check(PAY_BASIC, path, null, listOf(sender), origin = ORIGIN)
    return (result as AlgorandRequestCheck.Result.Ok).review.algorandReview()
}

/** A legacy message with one System transfer of 1.5 SOL from key 1 to key 9. */
private fun solTransferReview(): Review {
    val signer = ByteArray(32) { 1 }
    val transfer = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).putInt(2).putLong(1_500_000_000).array()
    val message = ByteArrayOutputStream().apply {
        write(byteArrayOf(1, 0, 1))
        write(3)
        write(signer)
        write(ByteArray(32) { 9 })
        write(Base58.decode("11111111111111111111111111111111"))
        write(ByteArray(32) { 7 })
        write(1)
        write(byteArrayOf(2, 2, 0, 1, transfer.size.toByte()))
        write(transfer)
    }.toByteArray()
    val request = SolSignRequest(
        requestId = null,
        signData = message,
        derivationPath = listOf(PathStep(44, true), PathStep(501, true), PathStep(0, true)),
        sourceFingerprint = null,
        address = null,
        origin = ORIGIN,
        signType = SolSignType.TRANSACTION,
        cluster = null,
    )
    return (SolanaRequestCheck.check(request, listOf(signer)) as SolanaRequestCheck.Result.Ok).review.solanaReview()
}

private const val ORIGIN = "app.example"

/** The `pay_basic` vector of the SDK, to [SEND_ALGORAND_RECEIVER] on testnet-v1.0. */
private val PAY_BASIC = hexBytes(
    "89a3616d74ce0016e360a3666565cd03e8a26676ce02faf080a367656eac746573746e65742d76312e30a26768c4204863b5" +
        "18a4b3c84ec810f22d4f1081cb0f71f059a7ac20dec62f7f70e5093a22a26c76ce02faf468a3726376c420c11dff7e914904" +
        "1e8555aa0fccb8226f48731d74ec4507c43213e1b705f5615da3736e64c4207491ae7345271b581e36e46aba59dd0179b9bd" +
        "1467c72e3c660fc8c2bd2c6538a474797065a3706179",
)

private fun hexBytes(text: String): ByteArray = ByteArray(text.length / 2) { text.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
