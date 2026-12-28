package app.lumio.transactions

import app.lensly.ui.components.groupAddress
import app.lumio.data.provider.SolanaTx
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.millisOf
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.SendAttempt
import app.lumio.groupedAmount
import app.lumio.home.Masking
import app.lumio.send.cancel.newestSendOf
import app.lumio.send.solana.SolanaSendInput
import app.lumio.ui.send.clockOf
import app.lumio.ui.send.namedWithAddress
import java.math.BigInteger
import java.time.ZoneId
import java.util.Locale

/**
 * Pending Send of a Solana send (#2764 T5; frames pend-sol, cancelled-sol, late-sol): its attempts are its broadcasts, oldest first, each a transaction
 * that names the same durable nonce value ([AttemptSlot.Solana]), so only one of them can land. The page, its words and its marks are those of an EVM
 * send ([EvmPendingSend]); a Solana send "lands", its fee is the network fee and the priority fee together, and the nonce takes no number.
 */
object SolanaPendingSend {
    /** The line of every attempt while it is pending (frames pend-sol, redit-sol). */
    const val UNTIL_USED = "Can land until an attempt uses the nonce."

    /** The note of a send with no cancel out (frame pend-sol): a durable send has no expiry. */
    const val NO_EXPIRY = "Sends from your nonce account do not expire, so this one can still land at any time."

    /** The same note while more than one attempt is out with no cancel (no frame; new text, coordinator-written 2026-12-11). */
    const val NO_EXPIRY_SEVERAL = "Sends from your nonce account do not expire, so one of these attempts can still land at any time."

    /**
     * What Happened once the nonce account no longer holds the send's nonce and its history does not show an attempt of the send landed (no frame; new
     * text, coordinator-written 2026-12-11): a transaction used the nonce, one of the send's or another (#3359), so no attempt can still land.
     */
    const val NONCE_USED = "The nonce of this send is already used by a confirmed transaction."

    /**
     * Pending Send of the Solana send whose broadcasts are [attempts], in broadcast order, sent from the account named [ownName], whose address the
     * attempts hold. [recipientName] and
     * [recipientLine] name the send's recipient, null when nothing does. [nowMs] is the clock the age is counted to. [gone] is true when no provider sees
     * any attempt and the nonce account still holds their nonce (#3422), and [sendAgain] when the newest attempt's signed bytes are held, so Send Again can
     * send them. Throws IllegalArgumentException when the attempts are not one Solana send's, at one nonce value, whose newest send holds what the
     * screen shows.
     */
    fun viewOf(
        attempts: List<SendAttempt>,
        ownName: String,
        recipientName: String?,
        recipientLine: String?,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        hidden: Boolean = false,
        gone: Boolean = false,
        sendAgain: Boolean = false,
    ): PendingSendView {
        val shown = newestSendOf(attempts)
        val (amount, recipient) = sendOf(attempts, hidden, shown)
        val send = attempts.first()
        val cancels = attempts.filter { it.kind == AttemptKind.CANCEL }
        val several = attempts.size > 1
        val status = when {
            cancels.isNotEmpty() -> "Not confirmed · cancel sent ${clockOf(cancels.last().sentAtMs, zone)}"
            several -> "Not confirmed · first sent ${clockOf(send.sentAtMs, zone)}, ${EvmPendingSend.ageOf(nowMs - send.sentAtMs)}"
            else -> "Not confirmed · sent ${clockOf(send.sentAtMs, zone)}, ${EvmPendingSend.ageOf(nowMs - send.sentAtMs)}"
        }
        val note = when {
            gone -> PendingNote(PendingNoteMark.INFO, goneNote(attempts.size, attempts.size.takeIf { sendAgain }))
            cancels.isNotEmpty() -> PendingNote(PendingNoteMark.INFO, cancellingNote(attempts.size, amount, namedWithAddress(ownName, send.account)), ownAddress = send.account)
            several -> PendingNote(PendingNoteMark.CLOCK, NO_EXPIRY_SEVERAL)
            else -> PendingNote(PendingNoteMark.CLOCK, NO_EXPIRY)
        }
        val rows = attempts.mapIndexed { place, attempt ->
            PendingAttemptRow(
                title = "Attempt ${place + 1}",
                kind = if (several) EvmPendingSend.kindOf(attempt.kind) else null,
                fee = feeLine(attempt),
                sent = clockOf(attempt.sentAtMs, zone),
                txid = attempt.txid,
                line = if (gone) EvmPendingSend.NOT_SEEN else UNTIL_USED,
                tag = EvmPendingSend.PENDING,
            )
        }
        return PendingSendView(
            heading = if (cancels.isNotEmpty()) EvmPendingSend.CANCELLING else "Sending $amount",
            status = status,
            recipient = recipient,
            recipientName = recipientName,
            recipientLine = recipientLine,
            note = note,
            attempts = rows,
            cancelling = cancels.isNotEmpty(),
            sendTxid = requireNotNull(shown).txid,
            gone = gone,
        )
    }

    /**
     * The note of a send whose [count] attempts no provider sees now, with the nonce account still holding their nonce (#3422; the words of the EVM note,
     * #3379, with the nonce that takes no number), and what Send Again sends: the attempt numbered [again], the send's newest, or nothing when its bytes
     * are not held.
     */
    private fun goneNote(count: Int, again: Int?): String {
        val seen = if (count == 1) {
            "None of your providers sees this send now, and its nonce is still unused."
        } else {
            "None of your providers sees any of the $count attempts now, and the nonce is still unused."
        }
        val send = when {
            again == null -> ""
            count == 1 -> " Send Again sends the same signed transaction again."
            else -> " Send Again sends attempt $again again."
        }
        return seen + send
    }

    /**
     * Pending Send of the Solana send whose broadcasts are [attempts] once the nonce account's history shows [used], the transaction that used the send's
     * nonce: its cancel landed (frame cancelled-sol), or the send landed while a cancel was out (frame late-sol). The attempt that landed is Confirmed and
     * says which slot; every other attempt can no longer land and is Dropped. Null when no frame draws the case: [used] is not an attempt of the send, it
     * failed, its block time is not known, or a replacement landed, or the send landed with no cancel out. Throws IllegalArgumentException as [viewOf] does.
     */
    fun outcomeOf(
        attempts: List<SendAttempt>,
        used: SolanaTx,
        ownName: String,
        recipientName: String?,
        recipientLine: String?,
        zone: ZoneId = ZoneId.systemDefault(),
        hidden: Boolean = false,
        observedMs: Long = System.currentTimeMillis(),
    ): PendingSendView? {
        // A send that landed is described as it was sent; any other outcome as the pending page described the send (#3773).
        val shown = attempts.firstOrNull { it.kind == AttemptKind.SEND && it.txid == used.signature } ?: newestSendOf(attempts)
        val (amount, recipient) = sendOf(attempts, hidden, shown)
        if (used.failed) return null
        val timeS = used.blockTimeS ?: return null
        val won = attempts.indexOfFirst { it.txid == used.signature }.takeIf { it >= 0 } ?: return null
        val outcome = when {
            attempts[won].kind == AttemptKind.CANCEL -> PendingOutcome.CANCELLED
            attempts[won].kind == AttemptKind.SEND && attempts.any { it.kind == AttemptKind.CANCEL } -> PendingOutcome.LATE
            else -> return null
        }
        val at = clockOf(millisOf(timeS, observedMs), zone)
        val cancelled = outcome == PendingOutcome.CANCELLED
        val rows = attempts.mapIndexed { place, attempt ->
            PendingAttemptRow(
                title = "Attempt ${place + 1}",
                kind = EvmPendingSend.kindOf(attempt.kind),
                // The attempt that landed states what the chain says it paid, the cost its note names; the others their planned fee.
                fee = used.fee?.takeIf { place == won }?.let { "Fee ${solText(BigInteger.valueOf(it))}" } ?: feeLine(attempt),
                sent = clockOf(attempt.sentAtMs, zone),
                txid = attempt.txid,
                line = when {
                    place == won -> "In slot ${String.format(Locale.ROOT, "%,d", used.slot)} at $at. This one won."
                    place < won -> "${EvmPendingSend.nameOf(attempts, won)} used the nonce. It can no longer land."
                    else -> "${EvmPendingSend.nameOf(attempts, won)} used the nonce first. ${EvmPendingSend.nameOf(attempts, place)} can no longer land."
                },
                tag = if (place == won) EvmPendingSend.CONFIRMED else EvmPendingSend.DROPPED,
                mark = when {
                    place == won && cancelled -> AttemptMark.WON_WANTED
                    place == won -> AttemptMark.WON_UNWANTED
                    cancelled -> AttemptMark.ENDED
                    else -> AttemptMark.ENDED_UNWANTED
                },
            )
        }
        val notes = if (cancelled) {
            val cost = used.fee?.let { " The cancel cost ${solText(BigInteger.valueOf(it))}." }.orEmpty()
            listOf(
                PendingNote(
                    PendingNoteMark.CONFIRMED,
                    "Your cancel landed at $at, so your send to ${groupAddress(recipient)} can no longer land. The $amount is still in ${namedWithAddress(ownName, attempts.first().account)}.$cost",
                    ownAddress = attempts.first().account,
                ),
            )
        } else {
            EvmPendingSend.lateNotes(at, recipient, attempts.first().asset?.symbol, landed = true)
        }
        return PendingSendView(
            heading = if (cancelled) "Send Cancelled" else "Sent $amount",
            status = if (cancelled) "Cancel landed · $at" else "Landed · $at",
            recipient = recipient,
            recipientName = recipientName,
            recipientLine = recipientLine,
            note = null,
            attempts = rows,
            cancelling = false,
            sendTxid = requireNotNull(shown).txid,
            title = if (cancelled) "Cancelled Send" else "Confirmed Send",
            outcome = outcome,
            notes = notes,
            outcomeTxid = attempts[won].txid,
        )
    }

    /** The fee line of a Solana attempt: its network fee and its priority fee together, "Fee 0.0000059 SOL", as the cancel review names the send's fee. */
    internal fun feeLine(attempt: SendAttempt): String = "Fee ${solText(feeOf(attempt))}"

    /** What [attempt] pays at most: its network fee and its priority fee. */
    internal fun feeOf(attempt: SendAttempt): BigInteger = attempt.plannedFee + BigInteger.valueOf(priorityOf(attempt))

    /** The priority fee of [attempt] in lamports, 0 when it holds none. */
    internal fun priorityOf(attempt: SendAttempt): Long = (attempt.feeDetail as? AttemptFeeDetail.Solana)?.priorityLamports ?: 0L

    /** [lamports] as SOL, as the send and cancel pages write it: "0.000105 SOL". */
    internal fun solText(lamports: BigInteger): String = "${SolanaSendInput.format(lamports)} SOL"

    /**
     * The note of a send with a cancel out: two attempts are both signed; with more, the count (no frame; new text, coordinator-written 2026-12-11, the
     * words of cancelling-eth with the nonce and "land" of the Solana frames). They use the same nonce, so only one lands, and a cancel that lands first
     * leaves the send's [amount] in the account [ownName].
     */
    private fun cancellingNote(count: Int, amount: String, ownName: String): String =
        if (count == 2) {
            "Both are signed and use the same nonce, so only one can land. If the cancel lands first, your $amount stays in $ownName."
        } else {
            "$count attempts are signed and use the same nonce, so only one can land. If a cancel lands first, your $amount stays in $ownName."
        }

    /**
     * The nonce value (hex) the attempts share, read from [attempts]. Throws IllegalArgumentException when they do not share one.
     */
    internal fun nonceOf(attempts: List<SendAttempt>): String =
        requireNotNull(attempts.map { (it.slot as? AttemptSlot.Solana)?.nonceValue }.toSet().singleOrNull()) { "The attempts do not share one nonce." }

    /**
     * The amount with its symbol, masked while the wallet hides its amounts ([hidden]), and the recipient of the send whose broadcasts are [attempts].
     * Throws IllegalArgumentException when the attempts are not one Solana send's, at one nonce value, whose newest send holds what the screen shows.
     */
    private fun sendOf(attempts: List<SendAttempt>, hidden: Boolean, shown: SendAttempt?): Pair<String, String> {
        require(attempts.isNotEmpty()) { "This send has no attempt." }
        val first = attempts.first()
        require(first.kind == AttemptKind.SEND && attempts.all { it.sendId == first.sendId }) { "These attempts are not one send's." }
        nonceOf(attempts)
        val send = requireNotNull(shown) { "This send has no attempt." }
        val asset = requireNotNull(send.asset) { "The send does not hold its asset." }
        val coins = groupedAmount(requireNotNull(send.amount) { "The send does not hold its amount." }, asset.decimals)
        val recipient = requireNotNull(send.recipient) { "The send does not hold its recipient." }
        return "${Masking.amount(coins, hidden)} ${asset.symbol}" to recipient
    }
}