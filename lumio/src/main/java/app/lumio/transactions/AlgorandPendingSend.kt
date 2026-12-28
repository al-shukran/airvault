package app.lumio.transactions

import app.lensly.ui.components.groupAddress
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxStatus
import app.lumio.groupedAmount
import app.lumio.home.Masking
import app.lumio.send.algorand.AlgorandSend
import app.lumio.send.algorand.ROUND_SECONDS
import app.lumio.send.cancel.newestSendOf
import app.lumio.ui.send.clockOf
import app.lumio.ui.send.namedWithAddress
import java.math.BigInteger
import java.time.ZoneId
import java.util.Locale

/**
 * Pending Send of an Algorand send (#2764 T6; frames pend-algo, pend-algo-nolease, cancelled-algo, late-algo): its attempts are its broadcasts, oldest
 * first, each holding the send's lease and valid rounds ([AttemptSlot.Algorand]), so only one of them can confirm, and none after the last valid round.
 * The page, its words and its marks are those of an EVM send ([EvmPendingSend]); the lease and the last valid round take the place of the nonce. A send
 * made before Lumio added a lease (#2796) holds none: it can be neither cancelled nor replaced (#2797 T4).
 */
object AlgorandPendingSend {
    /** The first sentence of the note of a send that holds no lease (frame pend-algo-nolease). */
    const val NO_LEASE = "This send was made before Lumio added a lease to its Algorand sends, so it cannot be cancelled or replaced."

    /**
     * The body of Pending Send once the network has passed the send's last valid round and no attempt is known to have confirmed (no frame; new text,
     * coordinator-written 2026-12-11, the words of [app.lumio.send.algorand.AlgorandCancel.ROUND_PASSED] for the send alone). It holds whether or not an
     * attempt confirmed before that round.
     */
    const val ROUND_PASSED = "Your send's last valid round has passed, so it cannot confirm from now on."

    /** What Happened once the network has passed [lastValid], the send's last valid round (no frame; new text, the words of frame pend-algo). */
    fun roundPassed(lastValid: Long): String = "The network has passed round ${roundText(lastValid)}. After that round this send can never confirm."

    /** The line of every attempt while it is pending (frames pend-algo, pend-algo-nolease, redit-algo): "Can confirm until round 47,812,340." */
    fun untilLine(lastValid: Long): String = "Can confirm until round ${roundText(lastValid)}."

    /**
     * Pending Send of the Algorand send whose broadcasts are [attempts], in broadcast order, sent from the account named [ownName], whose address the
     * attempts hold, with the network at
     * [lastRound]. [recipientName] and [recipientLine] name the send's recipient, null when nothing does. [nowMs] is the clock the age is counted to.
     * [gone] is true when no provider sees any attempt while the last valid round has not passed (#3422), and [sendAgain] when the newest attempt's
     * signed bytes are held, so Send Again can send them. Throws IllegalArgumentException when the attempts are not one Algorand send's, in one lease
     * and pair of valid rounds, whose newest send holds what the screen shows.
     */
    fun viewOf(
        attempts: List<SendAttempt>,
        ownName: String,
        recipientName: String?,
        recipientLine: String?,
        nowMs: Long,
        lastRound: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        hidden: Boolean = false,
        gone: Boolean = false,
        sendAgain: Boolean = false,
    ): PendingSendView {
        val shown = newestSendOf(attempts)
        val (amount, recipient, slot) = sendOf(attempts, hidden, shown)
        val send = attempts.first()
        val cancels = attempts.filter { it.kind == AttemptKind.CANCEL }
        val several = attempts.size > 1
        val status = when {
            cancels.isNotEmpty() -> "Not confirmed · cancel sent ${clockOf(cancels.last().sentAtMs, zone)}"
            several -> "Not confirmed · first sent ${clockOf(send.sentAtMs, zone)}, ${EvmPendingSend.ageOf(nowMs - send.sentAtMs)}"
            else -> "Not confirmed · sent ${clockOf(send.sentAtMs, zone)}, ${EvmPendingSend.ageOf(nowMs - send.sentAtMs)}"
        }
        val until = roundText(slot.lastValid)
        val ends = "until round $until, about ${minutesTo(slot.lastValid, lastRound)} min from now"
        val note = when {
            gone -> PendingNote(PendingNoteMark.INFO, goneNote(attempts.size, until, attempts.size.takeIf { sendAgain }))
            slot.lease == null -> PendingNote(PendingNoteMark.CLOCK, "$NO_LEASE It can confirm $ends. After that round it can never confirm.")
            cancels.isNotEmpty() -> PendingNote(PendingNoteMark.INFO, cancellingNote(attempts.size, until, amount, namedWithAddress(ownName, send.account)), ownAddress = send.account)
            several -> PendingNote(PendingNoteMark.CLOCK, "Only one of these attempts can confirm, $ends. After that round none of them can confirm.")
            else -> PendingNote(PendingNoteMark.CLOCK, "It can confirm $ends. After that round it can never confirm.")
        }
        return PendingSendView(
            heading = if (cancels.isNotEmpty()) EvmPendingSend.CANCELLING else "Sending $amount",
            status = status,
            recipient = recipient,
            recipientName = recipientName,
            recipientLine = recipientLine,
            note = note,
            attempts = rowsOf(attempts, zone, gone),
            cancelling = cancels.isNotEmpty(),
            sendTxid = requireNotNull(shown).txid,
            gone = gone,
        )
    }

    /**
     * The attempts of the send whose broadcasts are [attempts] as Pending Send lists them while they are pending: each with its kind when there is more
     * than one, its fee, the time it was sent in [zone], and the round it can confirm until, or that no provider sees it while [gone] (#3422). Throws
     * IllegalArgumentException as [viewOf] does.
     */
    fun rowsOf(attempts: List<SendAttempt>, zone: ZoneId = ZoneId.systemDefault(), gone: Boolean = false): List<PendingAttemptRow> {
        val slot = slotOf(attempts)
        val several = attempts.size > 1
        return attempts.mapIndexed { place, attempt ->
            PendingAttemptRow(
                title = "Attempt ${place + 1}",
                kind = if (several) EvmPendingSend.kindOf(attempt.kind) else null,
                fee = feeLine(attempt.plannedFee),
                sent = clockOf(attempt.sentAtMs, zone),
                txid = attempt.txid,
                line = if (gone) EvmPendingSend.NOT_SEEN else untilLine(slot.lastValid),
                tag = EvmPendingSend.PENDING,
            )
        }
    }

    /**
     * Pending Send of the send whose broadcasts are [attempts] once the history holds [row], the transaction of one of them, confirmed in a round: its
     * cancel confirmed (frame cancelled-algo), or the send confirmed while a cancel was out (frame late-algo). The attempt in the round is Confirmed,
     * with the fee the history says it paid; every other attempt can no longer confirm, as Replaced when it was sent before that one and as Dropped when
     * after it. Null when no frame draws the case, so the page of [row] opens in its place: [row] is not confirmed in a known round, it is not an attempt
     * of the send, or a replacement confirmed, or the send confirmed with no cancel out. Throws IllegalArgumentException as [viewOf] does.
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
        // A send that confirmed is described as it was sent; any other outcome as the pending page described the send (#3773).
        val shown = attempts.firstOrNull { it.kind == AttemptKind.SEND && it.txid == row.hash } ?: newestSendOf(attempts)
        val (amount, recipient, _) = sendOf(attempts, hidden, shown)
        if (row.status != TxStatus.CONFIRMED) return null
        val round = row.blockNumber ?: return null
        val won = attempts.indexOfFirst { it.txid == row.hash }.takeIf { it >= 0 } ?: return null
        val outcome = when {
            attempts[won].kind == AttemptKind.CANCEL -> PendingOutcome.CANCELLED
            attempts[won].kind == AttemptKind.SEND && attempts.any { it.kind == AttemptKind.CANCEL } -> PendingOutcome.LATE
            else -> return null
        }
        val at = clockOf(row.timestampMs, zone)
        val cancelled = outcome == PendingOutcome.CANCELLED
        val rows = attempts.mapIndexed { place, attempt ->
            PendingAttemptRow(
                title = "Attempt ${place + 1}",
                kind = EvmPendingSend.kindOf(attempt.kind),
                // The attempt in the round states what the history says it paid, the cost its note names; the others their planned fee.
                fee = feeLine(row.fee?.takeIf { place == won } ?: attempt.plannedFee),
                sent = clockOf(attempt.sentAtMs, zone),
                txid = attempt.txid,
                line = when {
                    place == won -> "In round ${roundText(round)} at $at. This one won."
                    place < won -> "${EvmPendingSend.nameOf(attempts, won)} used the lease. It can no longer confirm."
                    else -> "${EvmPendingSend.nameOf(attempts, won)} used the lease first. ${EvmPendingSend.nameOf(attempts, place)} can no longer confirm."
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
            val cost = row.fee?.let { " The cancel cost ${algoText(it)}." }.orEmpty()
            listOf(
                PendingNote(
                    PendingNoteMark.CONFIRMED,
                    "Your cancel confirmed at $at, so your send to ${groupAddress(recipient)} can no longer confirm. The $amount is still in ${namedWithAddress(ownName, attempts.first().account)}.$cost",
                    ownAddress = attempts.first().account,
                ),
            )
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
            outcomeTxid = attempts[won].txid,
        )
    }

    /**
     * The lease and valid rounds of the send whose broadcasts are [attempts], once they are checked as [viewOf] checks them. Throws
     * IllegalArgumentException as [viewOf] does.
     */
    fun checkedSlot(attempts: List<SendAttempt>): AttemptSlot.Algorand = sendOf(attempts, hidden = false, newestSendOf(attempts)).third

    /** The lease and valid rounds every one of [attempts] holds. Throws IllegalArgumentException when they do not share one. */
    fun slotOf(attempts: List<SendAttempt>): AttemptSlot.Algorand =
        requireNotNull(attempts.map { it.slot as? AttemptSlot.Algorand }.toSet().singleOrNull()) {
            "The attempts do not share one lease and one pair of valid rounds."
        }

    /** [micro] microAlgos as the Algorand cancel pages write them: "0.001 ALGO". */
    internal fun algoText(micro: BigInteger): String = "${AlgorandSend.algoText(micro)} ALGO"

    /** The fee line of an attempt that pays [micro] microAlgos: "Fee 0.001 ALGO". */
    private fun feeLine(micro: BigInteger): String = "Fee ${algoText(micro)}"

    /** About how many minutes, at least 1, until [lastValid] with the network at [lastRound], at [ROUND_SECONDS] a round, as the Lease sheet counts them. */
    private fun minutesTo(lastValid: Long, lastRound: Long): Long =
        Math.round((lastValid - lastRound) * ROUND_SECONDS / SECONDS_PER_MINUTE).coerceAtLeast(1L)

    /** A round in groups of three: "47,812,340". */
    internal fun roundText(round: Long): String = String.format(Locale.US, "%,d", round)

    /**
     * The note of a send whose [count] attempts no provider sees now, while they can still confirm until round [until] (#3422; the words of the EVM note,
     * #3379, with the last round of frame pend-algo in place of the nonce; coordinator-written 2026-12-11). Its second sentence names the attempt Send
     * Again sends, [again], and is left out when its bytes are not held.
     */
    private fun goneNote(count: Int, until: String, again: Int?): String {
        val seen = if (count == 1) {
            "None of your providers sees this send now, and it can still confirm until round $until."
        } else {
            "None of your providers sees any of the $count attempts now, and one of them can still confirm until round $until."
        }
        val send = when {
            again == null -> ""
            count == 1 -> " Send Again sends the same signed transaction again."
            else -> " Send Again sends attempt $again again."
        }
        return seen + send
    }

    /**
     * The note of a send with a cancel out: two attempts are both signed; with more, the count (no frame; new text, coordinator-written 2026-12-11, the
     * words of cancelling-eth with the lease and the last round of the Algorand frames). Only one of them confirms, until round [until], and a cancel
     * that confirms first leaves the send's [amount] in the account [ownName].
     */
    private fun cancellingNote(count: Int, until: String, amount: String, ownName: String): String =
        if (count == 2) {
            "Both are signed and use the same lease, so only one can confirm, until round $until. If the cancel confirms first, your $amount stays in $ownName."
        } else {
            "$count attempts are signed and use the same lease, so only one can confirm, until round $until. If a cancel confirms first, your $amount stays " +
                "in $ownName."
        }

    /**
     * The amount with its symbol, masked while the wallet hides its amounts ([hidden]), the recipient and the slot of the send whose broadcasts are
     * [attempts]. Throws IllegalArgumentException when the attempts are not one Algorand send's, in one slot, whose newest send holds what the screen
     * shows.
     */
    private fun sendOf(attempts: List<SendAttempt>, hidden: Boolean, shown: SendAttempt?): Triple<String, String, AttemptSlot.Algorand> {
        require(attempts.isNotEmpty()) { "This send has no attempt." }
        val first = attempts.first()
        require(first.kind == AttemptKind.SEND && attempts.all { it.sendId == first.sendId }) { "These attempts are not one send's." }
        val slot = slotOf(attempts)
        val send = requireNotNull(shown) { "This send has no attempt." }
        val asset = requireNotNull(send.asset) { "The send does not hold its asset." }
        val coins = groupedAmount(requireNotNull(send.amount) { "The send does not hold its amount." }, asset.decimals)
        val recipient = requireNotNull(send.recipient) { "The send does not hold its recipient." }
        return Triple("${Masking.amount(coins, hidden)} ${asset.symbol}", recipient, slot)
    }

    private const val SECONDS_PER_MINUTE = 60.0
}
