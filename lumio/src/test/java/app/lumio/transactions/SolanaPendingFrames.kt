package app.lumio.transactions

import app.lumio.data.provider.SolanaTx
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxAsset
import java.math.BigInteger
import java.time.Instant

/**
 * The approved frames' sample data of Pending Send and Replace Send of a Solana send (pend-sol, cancelled-sol, late-sol, redit-sol, rreview-sol;
 * design/approved/2764-2762-pending-send-and-approvals): a send of 2,400 SOL from Sol 0 with a priority fee of 0.0000009 SOL, and a cancel at the same
 * nonce with a priority fee of 0.0001 SOL.
 */
internal object SolanaPendingFrames {
    const val FRIEND = "4Nd1aNSTVAdHGB5BWaTNzFS8oQ8zBiBNggZY6CEGDB4T"
    const val LENA = "7tark5iZaRrMfGKtKy1aqpGuRgoxbE6ec7Z5Qa4Jc5xr"
    const val ME = "So1oAccount11111111111111111111111111111111"
    const val NONCE_ACCOUNT = "HnS18W5o" + "1111111111111111111111111111" + "mQwT3pZr"
    val NONCE = "ab".repeat(32)
    val SEND_TXID = "5hJJg5cg" + "1".repeat(72) + "5wTGCZMj"
    val CANCEL_TXID = "XneugZFN" + "1".repeat(72) + "NGxmgWJt"
    val SENT_MS: Long = Instant.parse("2026-11-22T14:02:00Z").toEpochMilli()
    const val SLOT = 301_447_912L
    private const val MINUTE = 60_000L
    val SOL = TxAsset(contract = null, symbol = "SOL", name = "Solana", decimals = 9)

    /** An attempt of the frames' send, of [kind], at [place], [minutes] after the send, with the priority fee [priority] in lamports. */
    fun attempt(
        kind: AttemptKind,
        place: Int,
        txid: String,
        minutes: Long,
        priority: Long,
        recipient: String = FRIEND,
        lamports: Long = 2_400_000_000_000L,
        nonce: String = NONCE,
    ): SendAttempt = SendAttempt(
        index = place,
        kind = kind,
        txid = txid,
        plannedFee = BigInteger.valueOf(5_000L),
        sentAtMs = SENT_MS + minutes * MINUTE,
        status = AttemptStatus.PENDING,
        chain = "solana:mainnet",
        slot = AttemptSlot.Solana(nonce),
        amount = BigInteger.valueOf(lamports),
        asset = SOL,
        recipient = recipient,
        feeDetail = AttemptFeeDetail.Solana(priority),
        sendId = "frame-send",
        account = ME,
    )

    fun send(): SendAttempt = attempt(AttemptKind.SEND, 0, SEND_TXID, 0L, 900L)

    /** The cancel of cancelled-sol and late-sol, attempt 2, sent at 14:11: nothing to the account itself. */
    fun cancel(): SendAttempt = attempt(AttemptKind.CANCEL, 1, CANCEL_TXID, 9L, 100_000L, recipient = ME, lamports = 0L)

    /** Pending Send of [attempts] at [minutes] after the send, in the frames' account Sol 0. */
    fun view(attempts: List<SendAttempt>, minutes: Long = 2L): PendingSendView = SolanaPendingSend.viewOf(
        attempts = attempts,
        ownName = "Sol 0",
        recipientName = null,
        recipientLine = null,
        nowMs = SENT_MS + minutes * MINUTE,
        zone = PendingSendFrames.utc,
    )

    fun pendSol(): PendingSendView = view(listOf(send()))

    /** The nonce account's history row of [attempt], in slot 301,447,912 at [minutes] after the send, paying [fee] lamports. */
    fun rowOf(attempt: SendAttempt, minutes: Long, fee: Long? = 105_000L, failed: Boolean = false): SolanaTx = SolanaTx(
        signature = attempt.txid,
        slot = SLOT,
        blockTimeS = (SENT_MS + minutes * MINUTE) / 1_000L,
        failed = failed,
        lamportDelta = null,
        recentBlockhash = null,
        fee = fee,
    )

    fun outcome(attempts: List<SendAttempt>, used: SolanaTx): PendingSendView? =
        SolanaPendingSend.outcomeOf(attempts, used, ownName = "Sol 0", recipientName = null, recipientLine = null, zone = PendingSendFrames.utc)

    /** The cancel landed at 14:12 and cost 0.000105 SOL (frame cancelled-sol). */
    fun cancelledSol(): PendingSendView = requireNotNull(outcome(listOf(send(), cancel()), rowOf(cancel(), 10L)))

    /** The send landed at 14:11, before its cancel, worth $442,080.00 (frame late-sol). */
    fun lateSol(): PendingSendView = requireNotNull(outcome(listOf(send(), cancel()), rowOf(send(), 9L, fee = 5_900L))).copy(usd = 442_080.0)

    /** The replacement the frames show: 2,400 SOL to [to], a priority fee of 0.0001 SOL, at the send's nonce. */
    fun replacement(to: String = FRIEND): SolanaReplace.Replacement = SolanaReplace.Replacement(
        recipient = to,
        amount = BigInteger.valueOf(2_400_000_000_000L),
        symbol = "SOL",
        decimals = 9,
        mint = null,
        feeLamports = 5_000L,
        priorityLamports = 100_000L,
        nonceAccount = NONCE_ACCOUNT,
        nonceValue = NONCE,
    )

    /** Frame redit-sol: the replacement of the pending send, as it starts. */
    fun reditSol(): ReplaceView {
        val attempts = listOf(send())
        return SolanaReplace.viewOf(attempts, replacement(), "Solana Mainnet", review = false, null, null, view(attempts).attempts)
    }

    /** Frame rreview-sol: the review of a replacement that goes to Lena Park, from the Address Book, in place of the frames' recipient. */
    fun rreviewSol(): ReplaceView {
        val attempts = listOf(send())
        return SolanaReplace.viewOf(attempts, replacement(LENA), "Solana Mainnet", review = true, "Lena Park", "Address book", view(attempts).attempts)
    }
}
