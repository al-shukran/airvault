package app.lensly.app.sign

import app.airvault.chains.algorand.algorandManifest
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
import app.airvault.chains.solana.solanaManifest
import app.airvault.core.model.ChainId
import app.airvault.core.model.Review
import app.airvault.core.signer.AppRequest
import app.airvault.core.signer.RequestHeader
import app.airvault.core.signer.RequestKind
import app.airvault.core.signer.SignerRef
import app.lensly.app.SOLANA_FAMILY
import app.lensly.app.SigningAccount
import app.lensly.app.export.partsOf
import app.lensly.core.parse.InProcessParser
import app.lensly.core.solana.SolanaAccount
import app.lensly.core.ur.PathStep
import app.lensly.core.ur.SolSignRequestEncoder
import app.lensly.core.ur.UrScanner
import app.lensly.ui.shippedRegistry
import app.airvault.chains.algorand.signer.toReview as algorandReview
import app.airvault.chains.solana.signer.toReview as solanaReview
import fr.acinq.bitcoin.Base58
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Review Records of one send on each chain app, each built from the review the real review builder made, as the sign flow builds it. The
 * History tests and goldens read them (#3536).
 */

/** The EVM account that signs. */
internal const val SEND_EVM_OWNER = "0x0bf93ea5a1fa4ce3dd22c7ffd314462d3869777f"

/** The recipient of every EVM send, in mixed case, as the review checksums it. */
internal const val SEND_EVM_RECIPIENT = "0x9858EfFD232B4033E47d90003D41EC34EcaEda94"

/** USDC on Ethereum, which the shipped registry names. */
internal const val SEND_EVM_USDC = "0xA0b86991c6218b36c1d19D4a2e9Eb0cE3606eB48"

/** The Algorand receiver of [SEND_ALGORAND_PAYMENT]. */
internal const val SEND_ALGORAND_RECEIVER = "YEO767URJECB5BKVVIH4ZOBCN5EHGHLU5RCQPRBSCPQ3OBPVMFOYGSM47U"

/** The calldata of an ERC-20 `transfer` of [amount] base units to [SEND_EVM_RECIPIENT], in hex. */
internal fun transferCalldata(amount: Long): String = "a9059cbb" + "00".repeat(12) + SEND_EVM_RECIPIENT.removePrefix("0x").lowercase() + "%064x".format(amount)

/**
 * The Review Record of a legacy Ethereum transaction to [to] that sends [value] wei with [calldata] in hex, reviewed by the real builder and
 * recorded with [outcome].
 */
internal fun evmSendRecord(
    to: String,
    value: BigInteger,
    calldata: String = "",
    outcome: ReviewOutcome = ReviewOutcome.SIGNED,
    refusal: String? = null,
    atMs: Long = 1L,
): ReviewRecord {
    val tx = UnsignedTx(
        type = TxType.LEGACY_EIP155,
        chainId = BigInteger.ONE,
        nonce = BigInteger.valueOf(7),
        to = to,
        value = value,
        data = "0x$calldata",
        gasLimit = BigInteger.valueOf(60_000),
        gasPrice = BigInteger.valueOf(2_000_000_000),
        maxPriorityFeePerGas = null,
        maxFeePerGas = null,
    )
    val request = EthSignRequest(
        requestId = SEND_REQUEST_ID,
        signData = checkNotNull(tx.encode()),
        dataType = DataType.TRANSACTION,
        chainId = 1,
        derivationPath = EVM_PATH,
        sourceFingerprint = 0x1234_5678,
        address = null,
        origin = null,
    )
    val result = EvmReviewBuilder(shippedRegistry(), InProcessParser::decodeCall).review(EvmRequestParser.parsedOf(request), SEND_EVM_OWNER)
    val review = (result as EvmReviewResult.Ok).review
    val appRequest = appRequestOf(request)
    val reviewed = AppPrepared.Ready(
        walletId = SEND_WALLET,
        request = appRequest,
        review = review,
        accountIndex = 0,
        signer = SigningAccount(name = "Test 0", walletName = "Test", address = SEND_EVM_OWNER),
        addressChain = ChainId("eip155:1"),
        counterparties = emptyList(),
        addressNotes = emptyMap(),
        acceptance = acceptedRequest(),
    )
    return appReviewRecordOf(AppReviewEntry(SEND_WALLET, outcome, appRequest, reviewed, emptyList(), refusal), atMs, null, "00", "Ethereum")
}

/**
 * The Review Record of the SDK's `pay_basic` Algorand payment, 1.5 ALGO to [SEND_ALGORAND_RECEIVER], recorded with [outcome]. The owner saw
 * its review as [shown] makes it.
 */
internal fun algorandPaymentRecord(
    outcome: ReviewOutcome = ReviewOutcome.SIGNED,
    atMs: Long = 1L,
    shown: (Review) -> Review = { it },
): ReviewRecord {
    val checked = (AlgorandRequestCheck.check(PAY_BASIC, ALGORAND_PATH, SEND_REQUEST_ID, listOf(ALGORAND_SENDER_KEY)) as AlgorandRequestCheck.Result.Ok).review
    val header = RequestHeader(
        app = algorandManifest.id,
        chain = algorandManifest.networks.first { it.testnet }.chainId,
        kind = RequestKind.TRANSACTION,
        signers = listOf(SignerRef(null, ALGORAND_PATH)),
        requestId = SEND_REQUEST_ID,
    )
    val appRequest = AppRequest(header, PAY_BASIC)
    val reviewed = AppPrepared.Ready(
        walletId = SEND_WALLET,
        request = appRequest,
        review = shown(checked.algorandReview()),
        accountIndex = checked.accountIndex,
        signer = SigningAccount(name = "Test 0", walletName = "Test", address = checked.signerAddress),
        addressChain = algorandManifest.networks.first { !it.testnet }.chainId,
        counterparties = emptyList(),
        addressNotes = emptyMap(),
        acceptance = acceptedRequest(),
    )
    return appReviewRecordOf(AppReviewEntry(SEND_WALLET, outcome, appRequest, reviewed, emptyList(), null), atMs, null, "00", "Algorand")
}

/** The Solana account of key [seed], a key of 32 bytes of [seed]. Key 1 signs. */
internal fun solanaAddressOf(seed: Int): String = SolanaAccount.addressOf(solanaKey(seed))

/** The Review Record of a legacy Solana message with one System transfer of [lamports] from key 1 to key 9, recorded with [outcome]. */
internal fun solTransferRecord(lamports: Long, outcome: ReviewOutcome = ReviewOutcome.SIGNED, atMs: Long = 1L): ReviewRecord {
    val transfer = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).putInt(2).putLong(lamports).array()
    val message = ByteArrayOutputStream().apply {
        write(byteArrayOf(1, 0, 1)) // one signer, no read-only signer, one read-only key: the System Program
        write(3)
        write(solanaKey(1))
        write(solanaKey(9))
        write(Base58.decode("11111111111111111111111111111111"))
        write(ByteArray(32) { 7 }) // the recent blockhash
        write(1)
        write(byteArrayOf(2, 2, 0, 1, transfer.size.toByte()))
        write(transfer)
    }.toByteArray()
    val sol = SolSignRequest(
        requestId = SEND_REQUEST_ID,
        signData = message,
        derivationPath = listOf(PathStep(44, true), PathStep(501, true), PathStep(0, true)),
        sourceFingerprint = 1,
        address = null,
        origin = null,
        signType = SolSignType.TRANSACTION,
        cluster = null,
    )
    val checked = (SolanaRequestCheck.check(sol, listOf(solanaKey(1))) as SolanaRequestCheck.Result.Ok).review
    val scanner = UrScanner()
    partsOf(SolSignRequestEncoder.encode(sol)).forEach { check(scanner.receive(it)) }
    val header = RequestHeader(
        app = solanaManifest.id,
        chain = solanaManifest.networks.first { !it.testnet }.chainId,
        kind = RequestKind.TRANSACTION,
        signers = listOf(SignerRef(sol.sourceFingerprint, sol.derivationPath)),
        requestId = sol.requestId,
    )
    val appRequest = AppRequest(header, checkNotNull(scanner.result()).cborBytes)
    val reviewed = AppPrepared.Ready(
        walletId = SEND_WALLET,
        request = appRequest,
        review = checked.solanaReview(),
        accountIndex = checked.accountIndex,
        signer = SigningAccount(name = "Test 1", walletName = "Test", address = checked.signerAddress),
        addressChain = SOLANA_FAMILY,
        counterparties = emptyList(),
        addressNotes = emptyMap(),
        acceptance = acceptedRequest(),
    )
    return appReviewRecordOf(AppReviewEntry(SEND_WALLET, outcome, appRequest, reviewed, emptyList(), null), atMs, null, "00", solanaManifest.displayName)
}

private const val SEND_WALLET = "send-wallet"
private val SEND_REQUEST_ID = ByteArray(16) { 0x11 }
private val EVM_PATH = listOf(PathStep(44, true), PathStep(60, true), PathStep(0, true), PathStep(0, false), PathStep(0, false))
private val ALGORAND_PATH = listOf(PathStep(44, true), PathStep(283, true), PathStep(0, true), PathStep(0, false), PathStep(0, false))
private val ALGORAND_SENDER_KEY = hexBytes("7491ae7345271b581e36e46aba59dd0179b9bd1467c72e3c660fc8c2bd2c6538")

/** The `pay_basic` vector of the SDK: 1.5 ALGO from [ALGORAND_SENDER_KEY] to [SEND_ALGORAND_RECEIVER] on testnet-v1.0. */
private val PAY_BASIC = hexBytes(
    "89a3616d74ce0016e360a3666565cd03e8a26676ce02faf080a367656eac746573746e65742d76312e30a26768c4204863b5" +
        "18a4b3c84ec810f22d4f1081cb0f71f059a7ac20dec62f7f70e5093a22a26c76ce02faf468a3726376c420c11dff7e914904" +
        "1e8555aa0fccb8226f48731d74ec4507c43213e1b705f5615da3736e64c4207491ae7345271b581e36e46aba59dd0179b9bd" +
        "1467c72e3c660fc8c2bd2c6538a474797065a3706179",
)

private fun solanaKey(seed: Int): ByteArray = ByteArray(32) { seed.toByte() }

private fun hexBytes(text: String): ByteArray = ByteArray(text.length / 2) { text.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
