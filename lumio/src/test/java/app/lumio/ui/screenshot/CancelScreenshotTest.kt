package app.lumio.ui.screenshot

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lensly.app.export.partsOf
import app.lensly.core.ur.EthSignRequestEncoder
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxAsset
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmSend
import app.lumio.evm.PreparedSend
import app.lumio.evmCancelCopyOf
import app.lumio.transactions.AlgorandPendingFrames
import app.lumio.ui.scan.ReplyReading
import app.lumio.ui.send.AlgorandCancelCopy
import app.lumio.ui.send.CANCEL_SCAN_BODY
import app.lumio.ui.send.CANCEL_STEPS
import app.lumio.ui.send.CANCEL_STEP_SIGN
import app.lumio.ui.send.CancelCopy
import app.lumio.ui.send.CancelReviewPage
import app.lumio.ui.send.CancelSentPage
import app.lumio.ui.send.EvmCancelCopy
import app.lumio.ui.send.GO_BACK
import app.lumio.ui.send.SendShowPage
import app.lumio.ui.send.SignatureScanScreen
import app.lumio.ui.send.SolanaCancelCopy
import java.math.BigInteger
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The goldens of the EVM cancel flow (#2805), with the approved frames' sample data, at 411 dp and 100 % and at 360 dp and 130 %, in the dark theme
 * and the light one: the cancel review of an ETH send and of a USDC send (cancel-eth, cancel-usdc), Show This Cancel to Lensly (cancel-qr), the scan
 * of Lensly's reply (cancel-scan) and Your Cancel Is on Its Way (csent-eth); the review of the cancel Lensly signed with the send, as it is and
 * with its fee low now (presign-cancel, presign-low, #2806); and the Algorand cancel review and sent page (cancel-algo, csent-algo, #2797), which
 * have no Change Fee; and the Solana cancel review and sent page (cancel-sol, csent-sol, #2805 T3). Recorded with `record-goldens.yml`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CancelScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val ethereum = EvmChain(1L, "Ethereum", "ETH", 18, false, "https://etherscan.io")
    private val me = "0x9858EfFD232B4033E47d90003D41EC34EcaEda94"
    private val friend = "0x9f8F72aA9304c8B593d555F12eF6589cC3A579A2"

    /** The frames' 360 dp phone, at 130 % font. */
    private val SMALL = DpSize(360.dp, 800.dp)

    private val cancel = PreparedSend(
        ethereum, 4, me, me, BigInteger.ZERO, 41, BigInteger.valueOf(21_000), BigInteger.valueOf(14_000_000_000L), BigInteger.valueOf(2_000_000_000L),
        BigInteger.TEN.pow(18), sendId = "golden-send",
    )

    private fun send(asset: TxAsset, amount: BigInteger): SendAttempt = SendAttempt(
        index = 0,
        kind = AttemptKind.SEND,
        txid = "0x9c689365" + "0".repeat(48) + "dba9957f",
        plannedFee = BigInteger.valueOf(21_000L * 2_400_000_000L),
        sentAtMs = GOLDEN_CLOCK_MS,
        status = AttemptStatus.PENDING,
        chain = "EVM:1",
        slot = AttemptSlot.Evm(41),
        amount = amount,
        asset = asset,
        recipient = friend,
        feeDetail = AttemptFeeDetail.Evm(BigInteger.valueOf(1_000_000_000L), BigInteger.valueOf(21_000), legacy = false),
        maxFeePerGas = BigInteger.valueOf(2_400_000_000L),
        sendId = "golden-send",
    )

    private fun eth(): EvmCancelCopy =
        evmCancelCopyOf(cancel, send(TxAsset(null, "ETH", "Ether", 18), BigInteger("4850000000000000000")), "PulsarNova", "PulsarNova #5", null)

    private fun usdc(): EvmCancelCopy = evmCancelCopyOf(
        cancel,
        send(TxAsset("0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48", "USDC", "USD Coin", 6), BigInteger.valueOf(25_000_000_000L)),
        "PulsarNova",
        "PulsarNova #5",
        null,
    )

    /**
     * The frames' Algorand cancel: 18,000 ALGO from Algo 0, its lease, last valid round 47,812,340, and a fee of 0.01 ALGO. With [othersStopped], the
     * send's second attempt, whose cancel also stops the first (#3382).
     */
    private fun algo(othersStopped: Boolean = false): AlgorandCancelCopy = AlgorandCancelCopy(
        amount = "18,000 ALGO",
        token = null,
        attempt = if (othersStopped) 2 else 1,
        sendFeeText = "0.001 ALGO",
        recipient = "MXQ43KBN63OXX7N34XFVXRWAHZMOXMECCLRR3WY5QRY5BOO4K3CQEIKKEQ",
        recipientName = null,
        ownName = "Algo 0",
        ownAddress = AlgorandPendingFrames.ME,
        leaseStart = "K7f2 Qm9x",
        lastValid = 47_812_340L,
        cancelFee = "0.01 ALGO",
        above = true,
        network = "Algorand Mainnet",
        othersStopped = othersStopped,
    )

    /** The frames' Solana cancel: 2,400 SOL from Sol 0, its nonce account, and a fee of 0.000105 SOL with a priority fee of 0.0001 SOL. */
    private fun sol(): SolanaCancelCopy = SolanaCancelCopy(
        amount = "2,400 SOL",
        token = null,
        attempt = 1,
        sendFeeText = "0.0000059 SOL",
        recipient = "4Nd1aNSTVAdHGB5BWaTNzFS8oQ8zBiBNggZY6CEGDB4T",
        recipientName = null,
        ownName = "Sol 0",
        ownAddress = "7xKXtg2CW87d97TXJSDpbD5jBkheTqA83TZRuJosgAsU",
        nonceAccount = "HnS18W5oKc2vRt7LpQ4dXy9ZbWm3NfJh6GsAmQwT3pZr",
        cancelFee = "0.000105 SOL",
        priorityFee = "0.0001 SOL",
        lenslyMaxFee = "up to 105000 lamports",
        network = "Solana Mainnet",
    )

    @Composable
    private fun CancelReview(copy: CancelCopy) = CancelReviewPage(
        copy = copy,
        onCancel = {},
        onChangeFee = if (copy is AlgorandCancelCopy) null else ({}),
        backLabel = "",
        offline = null,
        onBack = {},
        onLock = {},
    )

    @Composable
    private fun CancelQr() = SendShowPage(
        parts = partsOf(EthSignRequestEncoder.encode(EvmSend.request(cancel, 0x12345678L, ByteArray(16) { 7 }))),
        onNext = {},
        onCancel = {},
        backLabel = "",
        offline = null,
        onBack = {},
        onLock = {},
        heading = EvmCancelCopy.QR_HEADING,
        step = CANCEL_STEP_SIGN,
        steps = CANCEL_STEPS,
        shows = eth().lenslyShows,
        leaveLabel = GO_BACK,
    )

    @Composable
    private fun CancelScan(notPart: Boolean = false) = SignatureScanScreen(
        reading = ReplyReading(6, 9),
        notice = null,
        onText = {},
        onBack = {},
        onCancel = {},
        backLabel = "",
        onLock = {},
        body = CANCEL_SCAN_BODY,
        step = CANCEL_STEP_SIGN,
        steps = CANCEL_STEPS,
        leaveLabel = GO_BACK,
        onStartAgain = if (notPart) ({}) else null,
    )

    @Composable
    private fun CancelSent(copy: CancelCopy = eth()) = CancelSentPage(
        copy = copy,
        signedAtMs = GOLDEN_CLOCK_MS + NINE_MINUTES_MS,
        sentAtMs = GOLDEN_CLOCK_MS + NINE_MINUTES_MS,
        explorerLabel = "View on Explorer",
        onExplorer = {},
        onDone = {},
        backLabel = "",
        onLock = {},
    )

    @Test
    fun cancelEth() = compose.lumioSnapshot("cancel_eth") { CancelReview(eth()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun cancelEthLight() = compose.lumioSnapshot("cancel_eth_light") { CancelReview(eth()) }

    @Test
    fun cancelEthLargeFont() = compose.lumioSnapshot("cancel_eth_font_1_3", frame = SMALL, fontScale = 1.3f) { CancelReview(eth()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun cancelEthLargeFontLight() = compose.lumioSnapshot("cancel_eth_font_1_3_light", frame = SMALL, fontScale = 1.3f) { CancelReview(eth()) }

    @Test
    fun cancelUsdc() = compose.lumioSnapshot("cancel_usdc") { CancelReview(usdc()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun cancelUsdcLight() = compose.lumioSnapshot("cancel_usdc_light") { CancelReview(usdc()) }

    @Test
    fun cancelUsdcLargeFont() = compose.lumioSnapshot("cancel_usdc_font_1_3", frame = SMALL, fontScale = 1.3f) { CancelReview(usdc()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun cancelUsdcLargeFontLight() = compose.lumioSnapshot("cancel_usdc_font_1_3_light", frame = SMALL, fontScale = 1.3f) { CancelReview(usdc()) }

    @Test
    fun cancelQr() = compose.lumioSnapshot("cancel_qr") { CancelQr() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun cancelQrLight() = compose.lumioSnapshot("cancel_qr_light") { CancelQr() }

    @Test
    fun cancelQrLargeFont() = compose.lumioSnapshot("cancel_qr_font_1_3", frame = SMALL, fontScale = 1.3f) { CancelQr() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun cancelQrLargeFontLight() = compose.lumioSnapshot("cancel_qr_font_1_3_light", frame = SMALL, fontScale = 1.3f) { CancelQr() }

    @Test
    fun cancelScan() = compose.lumioSnapshot("cancel_scan") { CancelScan() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun cancelScanLight() = compose.lumioSnapshot("cancel_scan_light") { CancelScan() }

    @Test
    fun cancelScanLargeFont() = compose.lumioSnapshot("cancel_scan_font_1_3", frame = SMALL, fontScale = 1.3f) { CancelScan() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun cancelScanLargeFontLight() = compose.lumioSnapshot("cancel_scan_font_1_3_light", frame = SMALL, fontScale = 1.3f) { CancelScan() }

    /** A code that is not part of the reply being read (#3695): a card says so under the camera, above Start Scan Again. */
    @Test
    fun cancelScanNotPart() = compose.lumioSnapshot("cancel_scan_not_part") { CancelScan(notPart = true) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun cancelScanNotPartLight() = compose.lumioSnapshot("cancel_scan_not_part_light") { CancelScan(notPart = true) }

    @Test
    fun cancelScanNotPartLargeFont() = compose.lumioSnapshot("cancel_scan_not_part_font_1_3", frame = SMALL, fontScale = 1.3f) { CancelScan(notPart = true) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun cancelScanNotPartLargeFontLight() = compose.lumioSnapshot("cancel_scan_not_part_font_1_3_light", frame = SMALL, fontScale = 1.3f) {
        CancelScan(notPart = true)
    }

    @Test
    fun csentEth() = compose.lumioSnapshot("csent_eth") { CancelSent() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun csentEthLight() = compose.lumioSnapshot("csent_eth_light") { CancelSent() }

    @Test
    fun csentEthLargeFont() = compose.lumioSnapshot("csent_eth_font_1_3", frame = SMALL, fontScale = 1.3f) { CancelSent() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun csentEthLargeFontLight() = compose.lumioSnapshot("csent_eth_font_1_3_light", frame = SMALL, fontScale = 1.3f) { CancelSent() }

    @Test
    fun cancelAlgo() = compose.lumioSnapshot("cancel_algo") { CancelReview(algo()) }

    /** #3382: the review of a send with two attempts says the cancel also stops the other one, under its first line. */
    @Test
    fun cancelAlgoOtherAttempts() = compose.lumioSnapshot("cancel_algo_other_attempts") { CancelReview(algo(othersStopped = true)) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun cancelAlgoLight() = compose.lumioSnapshot("cancel_algo_light") { CancelReview(algo()) }

    @Test
    fun cancelAlgoLargeFont() = compose.lumioSnapshot("cancel_algo_font_1_3", frame = SMALL, fontScale = 1.3f) { CancelReview(algo()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun cancelAlgoLargeFontLight() = compose.lumioSnapshot("cancel_algo_font_1_3_light", frame = SMALL, fontScale = 1.3f) { CancelReview(algo()) }

    @Test
    fun csentAlgo() = compose.lumioSnapshot("csent_algo") { CancelSent(algo()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun csentAlgoLight() = compose.lumioSnapshot("csent_algo_light") { CancelSent(algo()) }

    @Test
    fun csentAlgoLargeFont() = compose.lumioSnapshot("csent_algo_font_1_3", frame = SMALL, fontScale = 1.3f) { CancelSent(algo()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun csentAlgoLargeFontLight() = compose.lumioSnapshot("csent_algo_font_1_3_light", frame = SMALL, fontScale = 1.3f) { CancelSent(algo()) }

    @Test
    fun cancelSol() = compose.lumioSnapshot("cancel_sol") { CancelReview(sol()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun cancelSolLight() = compose.lumioSnapshot("cancel_sol_light") { CancelReview(sol()) }

    @Test
    fun cancelSolLargeFont() = compose.lumioSnapshot("cancel_sol_font_1_3", frame = SMALL, fontScale = 1.3f) { CancelReview(sol()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun cancelSolLargeFontLight() = compose.lumioSnapshot("cancel_sol_font_1_3_light", frame = SMALL, fontScale = 1.3f) { CancelReview(sol()) }

    @Test
    fun csentSol() = compose.lumioSnapshot("csent_sol") { CancelSent(sol()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun csentSolLight() = compose.lumioSnapshot("csent_sol_light") { CancelSent(sol()) }

    @Test
    fun csentSolLargeFont() = compose.lumioSnapshot("csent_sol_font_1_3", frame = SMALL, fontScale = 1.3f) { CancelSent(sol()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun csentSolLargeFontLight() = compose.lumioSnapshot("csent_sol_font_1_3_light", frame = SMALL, fontScale = 1.3f) { CancelSent(sol()) }

    /** The cancel Lensly signed with the send at 14:02 (#2806, frame presign-cancel), or with blocks at 16 gwei, above its 14 gwei (frame presign-low). */
    private fun presigned(blocksGwei: Long): EvmCancelCopy = evmCancelCopyOf(
        cancel,
        send(TxAsset(null, "ETH", "Ether", 18), BigInteger("4850000000000000000")),
        "PulsarNova",
        "PulsarNova #5",
        null,
        signedAtMs = GOLDEN_CLOCK_MS,
        blocksTake = BigInteger.valueOf(blocksGwei * 1_000_000_000L),
    )

    @Test
    fun presignCancel() = compose.lumioSnapshot("presign_cancel") { CancelReview(presigned(10)) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun presignCancelLight() = compose.lumioSnapshot("presign_cancel_light") { CancelReview(presigned(10)) }

    @Test
    fun presignCancelLargeFont() = compose.lumioSnapshot("presign_cancel_font_1_3", frame = SMALL, fontScale = 1.3f) { CancelReview(presigned(10)) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun presignCancelLargeFontLight() = compose.lumioSnapshot("presign_cancel_font_1_3_light", frame = SMALL, fontScale = 1.3f) { CancelReview(presigned(10)) }

    @Test
    fun presignLow() = compose.lumioSnapshot("presign_low") { CancelReview(presigned(16)) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun presignLowLight() = compose.lumioSnapshot("presign_low_light") { CancelReview(presigned(16)) }

    @Test
    fun presignLowLargeFont() = compose.lumioSnapshot("presign_low_font_1_3", frame = SMALL, fontScale = 1.3f) { CancelReview(presigned(16)) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun presignLowLargeFontLight() = compose.lumioSnapshot("presign_low_font_1_3_light", frame = SMALL, fontScale = 1.3f) { CancelReview(presigned(16)) }

    private companion object {
        /** The frames' cancel is signed and sent at 14:11, nine minutes after the golden clock's 14:02. */
        const val NINE_MINUTES_MS = 9 * 60_000L
    }
}
