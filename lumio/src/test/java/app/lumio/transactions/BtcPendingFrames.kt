package app.lumio.transactions

import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.BTC_ASSET
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxStatus
import java.math.BigInteger
import java.time.Instant

/**
 * The approved frames' sample data of Pending Send and Replace Send of a Bitcoin send (pend-btc, history-btc, late-btc, redit-btc, rreview-btc;
 * design/approved/2764-2762-pending-send-and-approvals): a send of 0.73 BTC that spends 2 coins, 209 vB, and a cancel of 178 vB.
 */
internal object BtcPendingFrames {
    const val FRIEND = "bc1qxy2kgdygjrsqtzq2n0yrf2493p83kkfjhx0wlh"
    const val LENA = "bc1q5nvh3pwxgxu24erzjqlyf4x067r4yz3umy38l0"
    const val ME = "bc1qme0000000000000000000000000000000000me"
    const val CHANGE = "bc1qchange00000000000000000000000000000ch"
    val SENT_MS: Long = Instant.parse("2026-11-22T14:02:00Z").toEpochMilli()
    private const val MINUTE = 60_000L
    private val COINS = listOf("aa".repeat(32) + ":0", "bb".repeat(32) + ":1")
    private val network = NetworkId(Networks.BTC_MAINNET, testnet = false)

    /** An attempt of the frames' send, of [kind], at [place], [minutes] after the send, paying [feeSats] over [vsize] vB. */
    fun attempt(
        kind: AttemptKind,
        place: Int,
        txid: String,
        minutes: Long,
        feeSats: Long,
        vsize: Long,
        amountSats: Long = 73_000_000L,
        recipient: String = FRIEND,
    ): SendAttempt = SendAttempt(
        index = place,
        kind = kind,
        txid = txid,
        plannedFee = BigInteger.valueOf(feeSats),
        sentAtMs = SENT_MS + minutes * MINUTE,
        status = AttemptStatus.PENDING,
        chain = "bitcoin:mainnet",
        slot = AttemptSlot.Bitcoin(COINS),
        amount = BigInteger.valueOf(amountSats),
        asset = BTC_ASSET,
        recipient = recipient,
        feeDetail = AttemptFeeDetail.Bitcoin(vsize),
        sendId = "frame-send",
        account = ME,
    )

    fun send(): SendAttempt = attempt(AttemptKind.SEND, 0, "3741a8ce" + "0".repeat(48) + "b41b1957", 0L, 627L, 209L)

    fun replace(): SendAttempt = attempt(AttemptKind.REPLACE, 1, "7af64153" + "0".repeat(48) + "aa174e87", 29L, 1_881L, 209L)

    /** The cancel of history-btc, attempt 3: both coins, 0.75 BTC, back to the account less 4,272 sat. */
    fun historyCancel(): SendAttempt =
        attempt(AttemptKind.CANCEL, 2, "9e35f2cc" + "0".repeat(48) + "d39914f3", 46L, 4_272L, 178L, amountSats = 74_995_728L, recipient = CHANGE)

    /** The cancel of late-btc, attempt 2, sent at 14:11. */
    fun lateCancel(): SendAttempt =
        attempt(AttemptKind.CANCEL, 1, "7af64153" + "0".repeat(48) + "aa174e87", 9L, 3_916L, 178L, amountSats = 74_996_084L, recipient = CHANGE)

    /** Pending Send of [attempts] at [minutes] after the send, in the frames' account Savings, with blocks at about 18 sat/vB. */
    fun view(attempts: List<SendAttempt>, minutes: Long = 38L, blocksRate: Double? = 18.0): PendingSendView = BtcPendingSend.viewOf(
        attempts = attempts,
        ownName = "Savings",
        recipientName = null,
        recipientLine = null,
        blocksRate = blocksRate,
        nowMs = SENT_MS + minutes * MINUTE,
        zone = PendingSendFrames.utc,
    )

    fun pendBtc(): PendingSendView = view(listOf(send()))

    /** The history's row of [attempt] in block 874,302 at [minutes] after the send. */
    fun rowOf(attempt: SendAttempt, minutes: Long, status: TxStatus = TxStatus.CONFIRMED): LumioTx = LumioTx(
        id = attempt.txid,
        network = network,
        account = ME,
        hash = attempt.txid,
        timestampMs = SENT_MS + minutes * MINUTE,
        asset = BTC_ASSET,
        amount = attempt.amount ?: BigInteger.ZERO,
        direction = TxDirection.OUT,
        fee = attempt.plannedFee,
        counterparty = attempt.recipient,
        status = status,
        confirmations = 1L,
        blockNumber = 874_302L,
        inputData = null,
        memo = null,
    )

    fun outcome(attempts: List<SendAttempt>, row: LumioTx): PendingSendView? =
        BtcPendingSend.outcomeOf(attempts, row, ownName = "Savings", recipientName = null, recipientLine = null, zone = PendingSendFrames.utc)

    /** The cancel, attempt 3, confirmed at 15:06, after a replacement (frame history-btc). */
    fun historyBtc(): PendingSendView = requireNotNull(outcome(listOf(send(), replace(), historyCancel()), rowOf(historyCancel(), 64L)))

    /** The send confirmed at 14:11, before its cancel, worth $79,145.87 (frame late-btc). */
    fun lateBtc(): PendingSendView = requireNotNull(outcome(listOf(send(), lateCancel()), rowOf(send(), 9L))).copy(usd = 79_145.87)

    /** The replacement the frames show: 0.73 BTC to [to], the send's 2 coins, 3,916 sat over 178 vB, 22 sat/vB. */
    fun replacement(to: String = FRIEND): BtcReplace.Replacement = BtcReplace.Replacement(to, 73_000_000L, 3_916L, 178L, 2)

    /** Frame redit-btc: the replacement of the pending send, as it starts. */
    fun reditBtc(): ReplaceView {
        val attempts = listOf(send())
        return BtcReplace.viewOf(attempts, replacement(), "Bitcoin Mainnet", fast = true, review = false, null, null, view(attempts).attempts)
    }

    /** Frame rreview-btc: the review of a replacement that goes to Lena Park, from the Address Book, in place of the frames' recipient. */
    fun rreviewBtc(): ReplaceView {
        val attempts = listOf(send())
        return BtcReplace.viewOf(attempts, replacement(LENA), "Bitcoin Mainnet", fast = true, review = true, "Lena Park", "Address book", view(attempts).attempts)
    }
}
