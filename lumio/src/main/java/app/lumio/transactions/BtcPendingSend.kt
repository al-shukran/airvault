package app.lumio.transactions

import app.lensly.ui.components.groupAddress
import app.lumio.btc.BtcCancel
import app.lumio.btc.btcText
import app.lumio.btc.effectiveRateTenths
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxStatus
import app.lumio.groupedAmount
import app.lumio.home.Masking
import app.lumio.send.cancel.newestSendOf
import app.lumio.ui.send.clockOf
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.ZoneId
import java.util.Locale

/**
 * Pending Send of a Bitcoin send (#2764 T4; frames pend-btc, history-btc, late-btc): its attempts are its broadcasts, oldest first, each a transaction
 * that spends the same coins ([AttemptSlot.Bitcoin]), so only one of them can confirm. The page, its words and its marks are those of an EVM send
 * ([EvmPendingSend]); a fee is a whole fee and a rate in sat/vB, and the coins take the place of the nonce.
 */
object BtcPendingSend {
    /** The line of every attempt while more than one is out (no frame; the coins take the place of cancelling-eth's nonce). */
    const val UNTIL_USED = "Can confirm until an attempt uses the coins."

    /**
     * Pending Send of the Bitcoin send whose broadcasts are [attempts], in broadcast order, sent from the account named [ownName]. [recipientName] and
     * [recipientLine] name the send's recipient, null when nothing does. [blocksRate] is what blocks take now, in sat/vB, null when it could not be read:
     * the fee note shows only when it is above the rate of every attempt. [nowMs] is the clock the age is counted to. [gone] is true when no provider
     * sees any attempt and their coins are still unspent (#3422), and [sendAgain] when the newest attempt's signed bytes are held, so Send Again can
     * send them. Throws IllegalArgumentException when the attempts are not one Bitcoin send's whose newest send holds what the screen shows.
     */
    fun viewOf(
        attempts: List<SendAttempt>,
        ownName: String,
        recipientName: String?,
        recipientLine: String?,
        blocksRate: Double?,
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
            cancels.isNotEmpty() -> PendingNote(PendingNoteMark.INFO, cancellingNote(attempts.size, ownName))
            else -> feeNote(attempts, blocksRate)
        }
        val rows = attempts.mapIndexed { place, attempt ->
            PendingAttemptRow(
                title = "Attempt ${place + 1}",
                kind = if (several) EvmPendingSend.kindOf(attempt.kind) else null,
                fee = feeLine(attempt),
                sent = clockOf(attempt.sentAtMs, zone),
                txid = attempt.txid,
                line = when {
                    gone -> EvmPendingSend.NOT_SEEN
                    several -> UNTIL_USED
                    else -> EvmPendingSend.WAITING
                },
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
     * The note of a send whose [count] attempts no provider sees now, with their coins still unspent (#3422; the words of the EVM note, #3379, with the
     * coins in place of the nonce), and what Send Again sends: the attempt numbered [again], the send's newest, or nothing when its bytes are not held.
     */
    private fun goneNote(count: Int, again: Int?): String {
        val seen = if (count == 1) {
            "None of your providers sees this send now, and its coins are still unspent."
        } else {
            "None of your providers sees any of the $count attempts now, and their coins are still unspent."
        }
        val send = when {
            again == null -> ""
            count == 1 -> " Send Again sends the same signed transaction again."
            else -> " Send Again sends attempt $again again."
        }
        return seen + send
    }

    /**
     * Pending Send of the Bitcoin send whose broadcasts are [attempts] once the history holds [row], the transaction of one of them, in a block: its
     * cancel confirmed (frame history-btc), or the send confirmed while a cancel was out (frame late-btc). The attempt in the block is Confirmed and
     * says which block; an attempt sent before it is Replaced by the attempt after it, and one sent after it Dropped. Null when no frame draws the case,
     * so the page of [row] opens in its place: [row] is not confirmed, it is not an attempt of the send, a replacement confirmed, or the cancel does
     * not hold what it paid back. Throws IllegalArgumentException as [viewOf] does.
     */
    fun outcomeOf(
        attempts: List<SendAttempt>,
        row: LumioTx,
        ownName: String,
        recipientName: String?,
        recipientLine: String?,
        zone: ZoneId = ZoneId.systemDefault(),
        hidden: Boolean = false,
    ): PendingSendView? {
        // A send that confirmed is described as it was sent (late-btc); any other outcome as the pending page described the send (#3773).
        val shown = attempts.firstOrNull { it.kind == AttemptKind.SEND && it.txid.equals(row.hash, ignoreCase = true) } ?: newestSendOf(attempts)
        val (amount, recipient) = sendOf(attempts, hidden, shown)
        if (row.status != TxStatus.CONFIRMED) return null
        val won = attempts.indexOfFirst { it.txid.equals(row.hash, ignoreCase = true) }.takeIf { it >= 0 } ?: return null
        val winner = attempts[won]
        val outcome = when {
            winner.kind == AttemptKind.CANCEL -> PendingOutcome.CANCELLED
            winner.kind == AttemptKind.SEND && attempts.any { it.kind == AttemptKind.CANCEL } -> PendingOutcome.LATE
            else -> return null
        }
        val at = clockOf(row.timestampMs, zone)
        val block = row.blockNumber?.let { "In block ${String.format(Locale.ROOT, "%,d", it)} at $at." } ?: "Confirmed at $at."
        val cancelled = outcome == PendingOutcome.CANCELLED
        val rows = attempts.mapIndexed { place, attempt ->
            PendingAttemptRow(
                title = "Attempt ${place + 1}",
                kind = EvmPendingSend.kindOf(attempt.kind),
                fee = feeLine(attempt),
                sent = clockOf(attempt.sentAtMs, zone),
                txid = attempt.txid,
                line = when {
                    place == won -> "$block This one won."
                    place < won -> "Attempt ${place + 2} took its place."
                    else -> "${EvmPendingSend.nameOf(attempts, won)} used the coins first. ${EvmPendingSend.nameOf(attempts, place)} can no longer confirm."
                },
                tag = when {
                    place == won -> EvmPendingSend.CONFIRMED
                    place < won -> EvmPendingSend.REPLACED
                    else -> EvmPendingSend.DROPPED
                },
                mark = when {
                    place == won && cancelled -> AttemptMark.WON_WANTED
                    place == won -> AttemptMark.WON_UNWANTED
                    cancelled -> AttemptMark.ENDED
                    else -> AttemptMark.ENDED_UNWANTED
                },
            )
        }
        val notes = if (cancelled) {
            val back = winner.amount ?: return null
            val coins = (winner.slot as? AttemptSlot.Bitcoin)?.inputs?.size ?: return null
            listOf(PendingNote(PendingNoteMark.CONFIRMED, cancelledNote(attempts, won, at, back.longValueExact(), coins, winner.plannedFee.longValueExact(), ownName, hidden)))
        } else {
            EvmPendingSend.lateNotes(at, recipient, attempts.first().asset?.symbol)
        }
        return PendingSendView(
            heading = if (cancelled) "Send Cancelled" else "Sent $amount",
            status = if (cancelled) "Cancel confirmed · $at" else "Confirmed · $at",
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
            outcomeTxid = winner.txid,
        )
    }

    /**
     * The note of a confirmed cancel (frame history-btc): which attempt it is and when it confirmed, that every other attempt can no longer confirm and
     * paid no fee, and what came back to the account [ownName]: [backSats], its [coins] less the cancel's fee [feeSats].
     */
    private fun cancelledNote(
        attempts: List<SendAttempt>,
        won: Int,
        at: String,
        backSats: Long,
        coins: Int,
        feeSats: Long,
        ownName: String,
        hidden: Boolean,
    ): String {
        val others = attempts.indices.filter { it != won }.map { "${it + 1}" }
        val ended = if (others.size == 1) {
            "Attempt ${others.single()} can no longer confirm, and its fee was never paid."
        } else {
            "Attempts ${others.dropLast(1).joinToString(", ")} and ${others.last()} can no longer confirm, and their fees were never paid."
        }
        val which = when (coins) {
            1 -> "its coin"
            2 -> "both coins"
            else -> "all $coins coins"
        }
        return "The cancel, attempt ${won + 1}, confirmed at $at. $ended ${masked(backSats, hidden)} is back in $ownName: $which, less the cancel's fee of " +
            "${btcText(feeSats)}."
    }

    /**
     * The note of a send with a cancel out: two attempts are both signed; with more, the count. They spend the same coins, so only one confirms, and a
     * cancel that confirms first pays the coins back to the account [ownName], less its fee.
     */
    private fun cancellingNote(count: Int, ownName: String): String =
        if (count == 2) {
            "Both are signed and spend the same coins, so only one can confirm. If the cancel confirms first, the coins come back to $ownName, less the cancel's fee."
        } else {
            "$count attempts are signed and spend the same coins, so only one can confirm. If a cancel confirms first, the coins come back to $ownName, " +
                "less the cancel's fee."
        }

    /**
     * The note of a fee below what blocks take now, [blocksRate] in sat/vB (frame pend-btc): shown only when the highest rate of the attempts, as the note
     * prints it, is below [blocksRate] as the note prints it ([aboutRate]), so the sentence holds for each and never names two rates that read the
     * same. Null when it is not, when [blocksRate] could not be read, or when an attempt holds no size.
     */
    internal fun feeNote(attempts: List<SendAttempt>, blocksRate: Double?): PendingNote? {
        val take = blocksRate?.takeIf { it > 0 } ?: return null
        val tenths = attempts.map { attempt -> rateTenthsOf(attempt) ?: return null }
        val highest = tenths.maxOrNull() ?: return null
        val about = aboutRate(take)
        if (BigDecimal.valueOf(highest) >= BigDecimal(about).movePointRight(1)) return null
        val its = if (attempts.size == 1) "Its fee" else "Its highest fee"
        val rate = attempts.first { rateTenthsOf(it) == highest }.let { BtcCancel.rateText(it.plannedFee.longValueExact(), vsizeOf(it)!!) }
        return PendingNote(PendingNoteMark.CLOCK, "$its, $rate sat/vB, is below what blocks take now, about $about sat/vB, so it can wait for hours or days.")
    }

    /** [satPerVb] to two significant digits, as "about" reads it: "18", "6.8", "1.2". */
    internal fun aboutRate(satPerVb: Double): String =
        BigDecimal.valueOf(satPerVb).round(MathContext(2, RoundingMode.HALF_UP)).stripTrailingZeros().toPlainString()

    /** The fee line of a Bitcoin attempt: its fee, and its rate when it holds its size: "Fee 0.00000627 BTC · 3 sat/vB". */
    internal fun feeLine(attempt: SendAttempt): String {
        val fee = "Fee ${btcText(attempt.plannedFee.longValueExact())}"
        val vsize = vsizeOf(attempt) ?: return fee
        return "$fee · ${BtcCancel.rateText(attempt.plannedFee.longValueExact(), vsize)} sat/vB"
    }

    private fun vsizeOf(attempt: SendAttempt): Long? = (attempt.feeDetail as? AttemptFeeDetail.Bitcoin)?.vsize?.takeIf { it > 0 }

    /** The rate of [attempt] in tenths of a sat/vB, rounded up as the fee line prints it, or null when it holds no size. */
    private fun rateTenthsOf(attempt: SendAttempt): Long? = vsizeOf(attempt)?.let { effectiveRateTenths(attempt.plannedFee.longValueExact(), it) }

    /** [sats] in BTC, its number masked while the wallet hides its amounts ([hidden]). */
    private fun masked(sats: Long, hidden: Boolean): String = "${Masking.amount(groupedAmount(sats.toBigInteger(), BTC_DECIMALS), hidden)} BTC"

    /**
     * The amount with its symbol, masked while the wallet hides its amounts ([hidden]), and the recipient of the send whose broadcasts are [attempts].
     * Throws IllegalArgumentException when the attempts are not one Bitcoin send's whose newest send holds what the screen shows.
     */
    private fun sendOf(attempts: List<SendAttempt>, hidden: Boolean, shown: SendAttempt?): Pair<String, String> {
        require(attempts.isNotEmpty()) { "This send has no attempt." }
        val first = attempts.first()
        require(first.kind == AttemptKind.SEND && attempts.all { it.sendId == first.sendId }) { "These attempts are not one send's." }
        require(attempts.all { it.slot is AttemptSlot.Bitcoin }) { "These attempts are not a Bitcoin send's." }
        val send = requireNotNull(shown) { "This send has no attempt." }
        val amount = requireNotNull(send.amount) { "The send does not hold its amount." }
        val recipient = requireNotNull(send.recipient) { "The send does not hold its recipient." }
        return masked(amount.longValueExact(), hidden) to recipient
    }

    private const val BTC_DECIMALS = 8
}
