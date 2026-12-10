package app.lumio.transactions

import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxStatus
import app.lumio.evm.EvmChain
import java.math.BigInteger
import java.time.Instant
import java.time.ZoneId

/**
 * The approved frames' sample data of Pending Send (pend-eth, pend-usdc, cancelling-eth, cancelled-eth, late-eth;
 * design/approved/2764-2762-pending-send-and-approvals).
 */
internal object PendingSendFrames {
    val ethereum = EvmChain(1L, "Ethereum", "ETH", 18, false, "https://etherscan.io")
    val utc: ZoneId = ZoneId.of("UTC")
    const val FRIEND = "0x9f8F72aA9304c8B593d555F12eF6589cC3A579A2"
    const val ME = "0x9858EfFD232B4033E47d90003D41EC34EcaEda94"
    val SENT_MS: Long = Instant.parse("2026-11-22T14:02:00Z").toEpochMilli()
    val CANCEL_MS: Long = SENT_MS + 9 * 60_000L
    private const val GWEI = 1_000_000_000L
    val ETH = TxAsset(null, "ETH", "Ether", 18)
    val USDC = TxAsset("0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48", "USDC", "USD Coin", 6)

    /** What blocks take now in the frames: about 6.8 gwei. */
    val BLOCKS_TAKE: BigInteger = BigInteger.valueOf(6_800_000_000L)

    fun send(asset: TxAsset = ETH, gas: Long = 21_000L, txid: String = "0x9c689365" + "0".repeat(48) + "dba9957f"): SendAttempt = SendAttempt(
        index = 0,
        kind = AttemptKind.SEND,
        txid = txid,
        plannedFee = BigInteger.valueOf(gas * 2_400_000_000L),
        sentAtMs = SENT_MS,
        status = AttemptStatus.PENDING,
        chain = "EVM:1",
        slot = AttemptSlot.Evm(41),
        amount = if (asset == ETH) BigInteger("4850000000000000000") else BigInteger.valueOf(25_000_000_000L),
        asset = asset,
        recipient = FRIEND,
        feeDetail = AttemptFeeDetail.Evm(BigInteger.valueOf(GWEI), BigInteger.valueOf(gas), legacy = false),
        maxFeePerGas = BigInteger.valueOf(2_400_000_000L),
        sendId = "frame-send",
        account = ME,
    )

    fun cancel(): SendAttempt = SendAttempt(
        index = 1,
        kind = AttemptKind.CANCEL,
        txid = "0x3fd46b7f" + "0".repeat(48) + "468cd017",
        plannedFee = BigInteger.valueOf(21_000L * 14 * GWEI),
        sentAtMs = CANCEL_MS,
        status = AttemptStatus.PENDING,
        chain = "EVM:1",
        slot = AttemptSlot.Evm(41),
        amount = BigInteger.ZERO,
        asset = ETH,
        recipient = ME,
        feeDetail = AttemptFeeDetail.Evm(BigInteger.valueOf(2 * GWEI), BigInteger.valueOf(21_000L), legacy = false),
        maxFeePerGas = BigInteger.valueOf(14 * GWEI),
        sendId = "frame-send",
        account = ME,
    )

    /** Pending Send of [attempts] at 14:11, nine minutes after the send, in the frames' account PulsarNova, with blocks at about 6.8 gwei. */
    fun view(attempts: List<SendAttempt>, blocksTake: BigInteger? = BLOCKS_TAKE): PendingSendView = EvmPendingSend.viewOf(
        attempts = attempts,
        chain = ethereum,
        ownName = "PulsarNova",
        recipientName = null,
        recipientLine = null,
        blocksTake = blocksTake,
        nowMs = CANCEL_MS,
        zone = utc,
    )

    fun pendEth(): PendingSendView = view(listOf(send()))

    fun pendUsdc(): PendingSendView = view(listOf(send(USDC, gas = 65_000L, txid = "0x5432a4af" + "0".repeat(48) + "ca932845")))

    fun cancellingEth(): PendingSendView = view(listOf(send(), cancel()))

    /** The history's row of [attempt] in block 21,404,117 at [atMs], with the [fee] it paid, in [status]. */
    fun rowOf(attempt: SendAttempt, atMs: Long, fee: BigInteger? = null, status: TxStatus = TxStatus.CONFIRMED, block: Long? = 21_404_117L): LumioTx = LumioTx(
        id = attempt.txid,
        network = evmNetwork(ethereum),
        account = ME,
        hash = attempt.txid,
        timestampMs = atMs,
        asset = attempt.asset ?: ETH,
        amount = attempt.amount ?: BigInteger.ZERO,
        direction = TxDirection.OUT,
        fee = fee,
        counterparty = attempt.recipient,
        status = status,
        confirmations = 1L,
        blockNumber = block,
        inputData = null,
        memo = null,
    )

    /** The outcome of [attempts] once [row] is in a block, in the frames' account PulsarNova. */
    fun outcome(attempts: List<SendAttempt>, row: LumioTx): PendingSendView? =
        EvmPendingSend.outcomeOf(attempts, row, ethereum, ownName = "PulsarNova", recipientName = null, recipientLine = null, zone = utc)

    /** What the cancel paid in the frame cancelled-eth: 0.000189 ETH. */
    val CANCEL_COST: BigInteger = BigInteger.valueOf(189_000_000_000_000L)

    /** The cancel confirmed at 14:12 (frame cancelled-eth). */
    fun cancelledEth(): PendingSendView = requireNotNull(outcome(listOf(send(), cancel()), rowOf(cancel(), CANCEL_MS + 60_000L, CANCEL_COST)))

    /** The send confirmed at 14:11, before its cancel, worth $20,785.65 (frame late-eth). */
    fun lateEth(): PendingSendView = requireNotNull(outcome(listOf(send(), cancel()), rowOf(send(), CANCEL_MS))).copy(usd = 20_785.65)
}
