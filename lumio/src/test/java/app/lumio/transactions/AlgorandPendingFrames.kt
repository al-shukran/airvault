package app.lumio.transactions

import app.lumio.data.provider.algorand.ALGORAND_MAINNET
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxStatus
import app.lumio.data.tx.TxStore
import java.math.BigInteger
import java.time.Instant

/**
 * The approved frames' sample data of Pending Send and Replace Send of an Algorand send (pend-algo, pend-algo-nolease, cancelled-algo, late-algo,
 * redit-algo, rreview-algo; design/approved/2764-2762-pending-send-and-approvals): a send of 18,000 ALGO from Algo 0 at a fee of 0.001 ALGO, valid until
 * round 47,812,340 in the lease that starts "K7f2 Qm9x", and a cancel in the same lease at a fee of 0.01 ALGO.
 */
internal object AlgorandPendingFrames {
    const val FRIEND = "MXQ43KBN63OXX7N34XFVXRWAHZMOXMECCLRR3WY5QRY5BOO4K3CQEIKKEQ"
    const val LENA = "IJBEEQSCK3RTYHWJ6GHBQ5MJ2NV3XUCDLW4PGY7KZFAOS6TERV2Q5XH4AM"
    const val ME = "ALGOZEROACCOUNTAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"

    /** A lease whose base64 starts "K7f2Qm9x", as the frames show it. */
    val LEASE = "2bb7f6426f71" + "00".repeat(26)
    val SEND_TXID = "OTF4BGPR" + "A".repeat(36) + "7YFYNXWF"
    val CANCEL_TXID = "2KIND6F5" + "A".repeat(36) + "N47Z7LKL"
    val SENT_MS: Long = Instant.parse("2026-11-22T14:02:00Z").toEpochMilli()
    const val FIRST_VALID = 47_811_340L
    const val LAST_VALID = 47_812_340L

    /** The network's round 16 minutes after the send: 660 rounds, about 31 minutes, before the last valid round. */
    const val LAST_ROUND = 47_811_680L
    const val CONFIRMED_ROUND = 47_811_766L
    private const val MINUTE = 60_000L
    val ALGO = TxAsset(contract = null, symbol = "ALGO", name = "Algorand", decimals = 6)

    /** An attempt of the frames' send, of [kind], at [place], [minutes] after the send, at [fee] microAlgos, in [lease] (none before #2796). */
    fun attempt(
        kind: AttemptKind,
        place: Int,
        txid: String,
        minutes: Long,
        fee: Long,
        recipient: String = FRIEND,
        micro: Long = 18_000_000_000L,
        lease: String? = LEASE,
    ): SendAttempt = SendAttempt(
        index = place,
        kind = kind,
        txid = txid,
        plannedFee = BigInteger.valueOf(fee),
        sentAtMs = SENT_MS + minutes * MINUTE,
        status = AttemptStatus.PENDING,
        chain = TxStore.networkKey(ALGORAND_MAINNET),
        slot = AttemptSlot.Algorand(lease, FIRST_VALID, LAST_VALID),
        amount = BigInteger.valueOf(micro),
        asset = ALGO,
        recipient = recipient,
        feeDetail = AttemptFeeDetail.Algorand,
        sendId = "frame-send",
        account = ME,
    )

    fun send(lease: String? = LEASE): SendAttempt = attempt(AttemptKind.SEND, 0, SEND_TXID, 0L, 1_000L, lease = lease)

    /** The cancel of cancelled-algo and late-algo, attempt 2, sent at 14:11: nothing to the account itself. */
    fun cancel(): SendAttempt = attempt(AttemptKind.CANCEL, 1, CANCEL_TXID, 9L, 10_000L, recipient = ME, micro = 0L)

    /** Pending Send of [attempts] 16 minutes after the send, with the network at [LAST_ROUND], in the frames' account Algo 0. */
    fun view(attempts: List<SendAttempt>, minutes: Long = 16L): PendingSendView = AlgorandPendingSend.viewOf(
        attempts = attempts,
        ownName = "Algo 0",
        recipientName = null,
        recipientLine = null,
        nowMs = SENT_MS + minutes * MINUTE,
        lastRound = LAST_ROUND,
        zone = PendingSendFrames.utc,
    )

    fun pendAlgo(): PendingSendView = view(listOf(send()))

    fun pendAlgoNoLease(): PendingSendView = view(listOf(send(lease = null)))

    /** The history's row of [attempt], confirmed in round 47,811,766 at [minutes] after the send, paying [fee] microAlgos. */
    fun rowOf(attempt: SendAttempt, minutes: Long, fee: Long? = 10_000L, round: Long? = CONFIRMED_ROUND, status: TxStatus = TxStatus.CONFIRMED): LumioTx =
        LumioTx(
            id = attempt.txid,
            network = ALGORAND_MAINNET,
            account = ME,
            hash = attempt.txid,
            timestampMs = SENT_MS + minutes * MINUTE,
            asset = ALGO,
            amount = attempt.amount ?: BigInteger.ZERO,
            direction = if (attempt.kind == AttemptKind.CANCEL) TxDirection.SELF else TxDirection.OUT,
            fee = fee?.let { BigInteger.valueOf(it) },
            counterparty = attempt.recipient,
            status = status,
            confirmations = 1L,
            blockNumber = round,
            inputData = null,
            memo = null,
        )

    fun outcome(attempts: List<SendAttempt>, row: LumioTx): PendingSendView? =
        AlgorandPendingSend.outcomeOf(attempts, row, ownName = "Algo 0", recipientName = null, recipientLine = null, zone = PendingSendFrames.utc)

    /** The cancel confirmed at 14:12 and cost 0.01 ALGO (frame cancelled-algo). */
    fun cancelledAlgo(): PendingSendView = requireNotNull(outcome(listOf(send(), cancel()), rowOf(cancel(), 10L)))

    /** The send confirmed at 14:11, before its cancel, worth $3,420.00 (frame late-algo). */
    fun lateAlgo(): PendingSendView = requireNotNull(outcome(listOf(send(), cancel()), rowOf(send(), 9L, fee = 1_000L))).copy(usd = 3_420.0)

    /** The replacement the frames show: 18,000 ALGO to [to] at the cancel's fee of 0.01 ALGO, in the send's lease and rounds. */
    fun replacement(to: String = FRIEND): AlgorandReplace.Replacement = AlgorandReplace.Replacement(
        recipient = to,
        amount = BigInteger.valueOf(18_000_000_000L),
        symbol = "ALGO",
        decimals = 6,
        assetId = null,
        fee = BigInteger.valueOf(10_000L),
        slot = AttemptSlot.Algorand(LEASE, FIRST_VALID, LAST_VALID),
    )

    /** Frame redit-algo: the replacement of the pending send, as it starts. */
    fun reditAlgo(): ReplaceView {
        val attempts = listOf(send())
        return AlgorandReplace.viewOf(attempts, replacement(), "Algorand Mainnet", review = false, null, null, AlgorandPendingSend.rowsOf(attempts, PendingSendFrames.utc))
    }

    /** Frame rreview-algo: the review of a replacement that goes to Lena Park, from the Address Book, in place of the frames' recipient. */
    fun rreviewAlgo(): ReplaceView {
        val attempts = listOf(send())
        return AlgorandReplace.viewOf(
            attempts, replacement(LENA), "Algorand Mainnet", review = true, "Lena Park", "Address book", AlgorandPendingSend.rowsOf(attempts, PendingSendFrames.utc),
        )
    }
}
