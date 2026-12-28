package app.lumio.transactions

import app.lensly.ui.components.groupAddress
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxStatus
import app.lumio.evm.EvmAdvanced
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmFormat
import app.lumio.groupedAmount
import app.lumio.home.Masking
import app.lumio.send.cancel.newestSendOf
import app.lumio.ui.kit.hashLineText
import app.lumio.ui.send.clockOf
import app.lumio.ui.send.namedWithAddress
import java.math.BigDecimal
import java.math.BigInteger
import java.math.MathContext
import java.math.RoundingMode
import java.time.ZoneId
import java.util.Locale

/**
 * The mark of a note on Pending Send: the clock of a fee below what blocks take, the info mark of a send with more than one attempt, the check of a
 * cancel that confirmed ([CONFIRMED], frame cancelled-eth), the alert of a cancel that came too late ([TOO_LATE]) and the hand of what the user can do
 * now ([HAND], frame late-eth).
 */
enum class PendingNoteMark { CLOCK, INFO, CONFIRMED, TOO_LATE, HAND }

/** A note on Pending Send, under the To card, with its [title] when it has one. [ownAddress] is the sending account's address where [text] names the account. */
data class PendingNote(val mark: PendingNoteMark, val text: String, val title: String? = null, val ownAddress: String? = null)

/**
 * How Pending Send marks an attempt: still pending; in a block, as the outcome the user wanted ([WON_WANTED], a cancel) or the opposite
 * ([WON_UNWANTED], the send while a cancel is out); or no longer able to confirm, quietly ([ENDED]) or as the outcome the user did not want
 * ([ENDED_UNWANTED], a cancel that came too late). Colours follow the outcome (Decision 2026-12-07, #2808).
 */
enum class AttemptMark { PENDING, WON_WANTED, WON_UNWANTED, ENDED, ENDED_UNWANTED }

/** What a send came to once an attempt of it is in a block (#2764 T2): its cancel confirmed (frame cancelled-eth), or the send did, before a cancel (late-eth). */
enum class PendingOutcome { CANCELLED, LATE }

/**
 * One attempt of a send as Pending Send lists it: its [title] ("Attempt 1"), its [kind] after it when the send has more than one attempt ("Your send",
 * "Cancel", "Replace"), its [fee] line, the clock time it was [sent], its [txid], which the row shortens and links to the explorer, the [line] that says
 * what it waits for, and its status [tag].
 */
data class PendingAttemptRow(
    val title: String,
    val kind: String?,
    val fee: String,
    val sent: String,
    val txid: String,
    val line: String,
    val tag: String,
    val mark: AttemptMark = AttemptMark.PENDING,
) {
    /** The short form of [txid], as the row shows it: "0x9c68 9365 … dba9 957f". */
    val shortTxid: String get() = hashLineText(txid)
}

/**
 * Pending Send of a send whose attempts are all still pending (#2764; frames pend-eth, pend-usdc, cancelling-eth): the [heading], the [status] line
 * under it, the [recipient] with its [recipientName] and the [recipientLine] under the name, null when nothing names it, the [note], its [attempts]
 * oldest first, and whether a cancel is out ([cancelling]), which makes Close the primary action in place of Cancel This Send. [gone] is true when no
 * provider sees any attempt at the send's nonce and the nonce is still unused (#3379): the page then offers Send Again and Cancel This Send.
 *
 * Once an attempt is in a block (#2764 T2), the page's [title] names the [outcome], its [notes] say what it means, [usd] is the send's value in dollars
 * when it confirmed (null when unknown or on a testnet), and [outcomeTxid] is the transaction ID of the attempt in the block, which the explorer opens
 * and Copy Transaction ID copies. Before that they take [sendTxid], the attempt the [heading] and the [recipient] describe (#3773).
 */
data class PendingSendView(
    val heading: String,
    val status: String,
    val recipient: String,
    val recipientName: String?,
    val recipientLine: String?,
    val note: PendingNote?,
    val attempts: List<PendingAttemptRow>,
    val cancelling: Boolean,
    val sendTxid: String,
    val title: String = EvmPendingSend.TITLE,
    val outcome: PendingOutcome? = null,
    val notes: List<PendingNote> = emptyList(),
    val usd: Double? = null,
    val outcomeTxid: String? = null,
    val gone: Boolean = false,
)

/** The words of Pending Send of an EVM send. */
object EvmPendingSend {
    const val TITLE = "Pending Send"
    const val CANCEL = "Cancel This Send"
    const val REPLACE = "Replace Send"
    const val CLOSE = "Close"
    const val EXPLORER = "View on Explorer"
    const val PENDING = "Pending"
    const val CANCELLING = "Cancelling Your Send"
    const val NOT_IN_BOOK = "Not in address book"
    const val ADDRESS_BOOK = "Address book"
    const val WAITING = "Waiting for a block."
    const val CONFIRMED = "Confirmed"
    const val REPLACED = "Replaced"
    const val DROPPED = "Dropped"
    const val COPY_TXID = "Copy Transaction ID"
    const val SEND_AGAIN = "Send Again"

    /** The line of an attempt that no provider sees now (#3379). */
    const val NOT_SEEN = "None of your providers sees it now."
    const val WAS_GOING_TO = "Was Going To"
    const val TO = "To"

    /** The body of Pending Send once a confirmed transaction uses the send's nonce, before the history holds it: no attempt can still confirm. */
    const val USED_BODY = "Your send, or another transaction in its place, already confirmed."

    /** The eyebrow of the attempts: "Attempts, Oldest First · 2". */
    fun eyebrow(count: Int): String = "Attempts, Oldest First · $count"

    /**
     * Pending Send of the send whose broadcasts are [attempts], in broadcast order, on [chain], sent from the account named [ownName], whose address the
     * attempts hold. [recipientName] and [recipientLine] name the send's recipient, null when nothing does. [blocksTake] is what blocks take per gas now ([app.lumio.evm.EvmCancel.blocksTake]),
     * null when it could not be read: the fee note shows only when it is above the fee cap of every attempt. [nowMs] is the clock the age is counted to.
     * [atNonce] is the number of transactions of the account sent at the send's nonce, the send's attempts and any other send's ([app.lumio.evm.EvmCancel.atNonce]),
     * which the note of a send with a cancel out counts. [gone] is true when no provider sees any of them and the nonce is still unused (#3379), and
     * [sendAgain] when the newest attempt's signed bytes are held, so Send Again can send them.
     * Throws IllegalArgumentException when the attempts are not one EVM send's, in one nonce, whose newest send holds what the screen shows.
     */
    fun viewOf(
        attempts: List<SendAttempt>,
        chain: EvmChain,
        ownName: String,
        recipientName: String?,
        recipientLine: String?,
        blocksTake: BigInteger?,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        hidden: Boolean = false,
        atNonce: Int = attempts.size,
        gone: Boolean = false,
        sendAgain: Boolean = false,
    ): PendingSendView {
        val shown = newestSendOf(attempts)
        val (nonce, amount, recipient) = sendOf(attempts, hidden, shown)
        val send = attempts.first()
        val cancels = attempts.filter { it.kind == AttemptKind.CANCEL }
        val several = attempts.size > 1
        val status = when {
            cancels.isNotEmpty() -> "Not confirmed · cancel sent ${clockOf(cancels.last().sentAtMs, zone)}"
            several -> "Not confirmed · first sent ${clockOf(send.sentAtMs, zone)}, ${ageOf(nowMs - send.sentAtMs)}"
            else -> "Not confirmed · sent ${clockOf(send.sentAtMs, zone)}, ${ageOf(nowMs - send.sentAtMs)}"
        }
        val note = when {
            gone -> PendingNote(PendingNoteMark.INFO, goneNote(atNonce, nonce, attempts.size.takeIf { sendAgain }))
            cancels.isNotEmpty() -> PendingNote(PendingNoteMark.INFO, cancellingNote(atNonce, nonce, amount, namedWithAddress(ownName, send.account)), ownAddress = send.account)
            else -> feeNote(attempts, blocksTake)
        }
        val line = when {
            gone -> NOT_SEEN
            several -> "Can confirm until an attempt uses nonce $nonce."
            else -> WAITING
        }
        val rows = attempts.mapIndexed { place, attempt ->
            PendingAttemptRow(
                title = "Attempt ${place + 1}",
                kind = if (several) kindOf(attempt.kind) else null,
                fee = feeLine(attempt, chain),
                sent = clockOf(attempt.sentAtMs, zone),
                txid = attempt.txid,
                line = line,
                tag = PENDING,
            )
        }
        return PendingSendView(
            heading = if (cancels.isNotEmpty()) CANCELLING else "Sending $amount",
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
     * Pending Send of the send whose broadcasts are [attempts] once the history holds [row], the transaction of one of them, in a block (#2764 T2): its
     * cancel confirmed (frame cancelled-eth), or the send confirmed while a cancel was out (frame late-eth). The attempt in the block is Confirmed and
     * says which block; every other attempt can no longer confirm, as Replaced when it was sent before that one and as Dropped when after it. Null when
     * no frame draws the case, so the page of [row] opens in its place: [row] is not confirmed (a failed transaction), it is not an attempt of the
     * send, or a replacement confirmed. Throws IllegalArgumentException as [viewOf] does.
     */
    fun outcomeOf(
        attempts: List<SendAttempt>,
        row: LumioTx,
        chain: EvmChain,
        ownName: String,
        recipientName: String?,
        recipientLine: String?,
        zone: ZoneId = ZoneId.systemDefault(),
        hidden: Boolean = false,
    ): PendingSendView? {
        // A send that confirmed is described as it was sent (late-eth); any other outcome as the pending page described the send (#3773).
        val shown = attempts.firstOrNull { it.kind == AttemptKind.SEND && it.txid.equals(row.hash, ignoreCase = true) } ?: newestSendOf(attempts)
        val (nonce, amount, recipient) = sendOf(attempts, hidden, shown)
        if (row.status != TxStatus.CONFIRMED) return null
        val won = attempts.indexOfFirst { it.txid.equals(row.hash, ignoreCase = true) }.takeIf { it >= 0 } ?: return null
        val outcome = when {
            attempts[won].kind == AttemptKind.CANCEL -> PendingOutcome.CANCELLED
            attempts[won].kind == AttemptKind.SEND && attempts.any { it.kind == AttemptKind.CANCEL } -> PendingOutcome.LATE
            else -> return null
        }
        val at = clockOf(row.timestampMs, zone)
        val block = row.blockNumber?.let { "In block ${String.format(Locale.ROOT, "%,d", it)} at $at." } ?: "Confirmed at $at."
        val cancelled = outcome == PendingOutcome.CANCELLED
        val rows = attempts.mapIndexed { place, attempt ->
            PendingAttemptRow(
                title = "Attempt ${place + 1}",
                kind = kindOf(attempt.kind),
                fee = feeLine(attempt, chain),
                sent = clockOf(attempt.sentAtMs, zone),
                txid = attempt.txid,
                line = if (place == won) "$block This one won." else endedLine(attempts, won, place, nonce),
                tag = when {
                    place == won -> CONFIRMED
                    place < won -> REPLACED
                    else -> DROPPED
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
            val cost = row.fee?.let { " The cancel cost ${EvmFormat.amount(it, chain.decimals, chain.symbol)}." }.orEmpty()
            listOf(
                PendingNote(
                    PendingNoteMark.CONFIRMED,
                    "Your cancel confirmed at $at, so your send to ${groupAddress(recipient)} can no longer confirm. The $amount is still in ${namedWithAddress(ownName, attempts.first().account)}.$cost",
                    ownAddress = attempts.first().account,
                ),
            )
        } else {
            lateNotes(at, recipient, attempts.first().asset?.symbol)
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
     * The nonce, the amount with its symbol, masked while the wallet hides its amounts ([hidden]) as the transaction page masks it, and the recipient
     * of [shown], the attempt the page describes, of the send whose broadcasts are [attempts]. Throws IllegalArgumentException when the attempts are not
     * one EVM send's, in one nonce, starting with its send, or when [shown] is null or does not hold what the screen shows.
     */
    private fun sendOf(attempts: List<SendAttempt>, hidden: Boolean, shown: SendAttempt?): Triple<Long, String, String> {
        require(attempts.isNotEmpty()) { "This send has no attempt." }
        val first = attempts.first()
        require(first.kind == AttemptKind.SEND && attempts.all { it.sendId == first.sendId }) { "These attempts are not one send's." }
        val nonce = requireNotNull(attempts.map { (it.slot as? AttemptSlot.Evm)?.nonce }.toSet().singleOrNull()) { "The attempts do not share one nonce." }
        val send = requireNotNull(shown) { "This send has no attempt." }
        val asset = requireNotNull(send.asset) { "The send does not hold its asset." }
        val coins = groupedAmount(requireNotNull(send.amount) { "The send does not hold its amount." }, asset.decimals)
        val recipient = requireNotNull(send.recipient) { "The send does not hold its recipient." }
        return Triple(nonce, "${Masking.amount(coins, hidden)} ${asset.symbol}", recipient)
    }

    /**
     * The value in dollars that the hero of [view] shows next to its status: the confirmed send's [row] at [price] dollars a coin, as the transaction
     * page counts it, only for a send that confirmed before its cancel (frame late-eth). Null for any other page, on a [testnet], or without a price.
     */
    fun usdOf(view: PendingSendView, row: LumioTx, testnet: Boolean, price: Double?): Double? {
        if (view.outcome != PendingOutcome.LATE || testnet || price == null) return null
        return BigDecimal(row.amount).movePointLeft(row.asset.decimals).toDouble() * price
    }

    /**
     * The line of the attempt at [place] once the attempt at [won] used the send's [nonce]: "The cancel used nonce 41. It can no longer confirm." for an
     * attempt sent before it, and "Your send used nonce 41 first. The cancel can no longer confirm." for one sent after it (frames cancelled-eth, late-eth).
     */
    private fun endedLine(attempts: List<SendAttempt>, won: Int, place: Int, nonce: Long): String = if (place < won) {
        "${nameOf(attempts, won)} used nonce $nonce. It can no longer confirm."
    } else {
        "${nameOf(attempts, won)} used nonce $nonce first. ${nameOf(attempts, place)} can no longer confirm."
    }

    /** How a line names the attempt at [place]: by its kind ("Your send", "The cancel"), or by its number when another attempt has the same kind. */
    internal fun nameOf(attempts: List<SendAttempt>, place: Int): String {
        val kind = attempts[place].kind
        if (attempts.count { it.kind == kind } > 1) return "Attempt ${place + 1}"
        return when (kind) {
            AttemptKind.SEND -> "Your send"
            AttemptKind.CANCEL -> "The cancel"
            AttemptKind.REPLACE -> "The replacement"
            AttemptKind.REVOKE -> "The revoke"
        }
    }

    /** The kind of an attempt after its number, as the frames name it (cancelling-eth, history-btc). */
    internal fun kindOf(kind: AttemptKind): String = when (kind) {
        AttemptKind.SEND -> "Your send"
        AttemptKind.CANCEL -> "Cancel"
        AttemptKind.REPLACE -> "Replace"
        AttemptKind.REVOKE -> "Revoke"
    }

    /** The fee line of an EVM attempt: its max fee, and its fee cap per gas when it holds one: "Max fee 0.0000504 ETH · 2.4 gwei". */
    private fun feeLine(attempt: SendAttempt, chain: EvmChain): String {
        val fee = "Max fee ${EvmFormat.amount(attempt.plannedFee, chain.decimals, chain.symbol)}"
        return attempt.maxFeePerGas?.let { "$fee · ${EvmAdvanced.gwei(it)} gwei" } ?: fee
    }

    /**
     * The note of a send whose [count] transactions at [nonce] no provider sees now, with the nonce still unused (#3379), and what Send Again sends: the
     * attempt numbered [again], the send's newest, or nothing when its bytes are not held (null).
     */
    private fun goneNote(count: Int, nonce: Long, again: Int?): String {
        val seen = if (count == 1) {
            "None of your providers sees this send now, and nonce $nonce is still unused."
        } else {
            "None of your providers sees any of the $count attempts at nonce $nonce now, and the nonce is still unused."
        }
        val send = when {
            again == null -> ""
            count == 1 -> " Send Again sends the same signed transaction again."
            else -> " Send Again sends attempt $again again."
        }
        return seen + send
    }

    /**
     * The note of a send with a cancel out: two attempts are both signed; with more, the count. [count] holds every transaction of the account at the
     * nonce, another send's included. Each uses the nonce, so only one confirms, and a cancel
     * that confirms first leaves the send's [amount] in the account [ownName].
     */
    private fun cancellingNote(count: Int, nonce: Long, amount: String, ownName: String): String =
        if (count == 2) {
            "Both are signed and use nonce $nonce, so only one can confirm. If the cancel confirms first, your $amount stays in $ownName."
        } else {
            "$count attempts are signed and use nonce $nonce, so only one can confirm. If a cancel confirms first, your $amount stays in $ownName."
        }

    /**
     * The note of a fee below what blocks take now, [blocksTake] per gas: shown only when it is above the fee cap of every attempt as the note prints it
     * ([aboutGwei]), so the sentence holds for the highest one and never names two fees that read the same. Null when it is not, when [blocksTake]
     * could not be read, or when an attempt holds no fee cap.
     */
    internal fun feeNote(attempts: List<SendAttempt>, blocksTake: BigInteger?): PendingNote? {
        val take = blocksTake ?: return null
        val caps = attempts.map { it.maxFeePerGas ?: return null }
        val highest = caps.maxOrNull() ?: return null
        val about = aboutGwei(take)
        if (BigDecimal(highest).movePointLeft(GWEI_DECIMALS) >= BigDecimal(about)) return null
        val its = if (attempts.size == 1) "Its max fee" else "Its highest max fee"
        return PendingNote(
            PendingNoteMark.CLOCK,
            "$its, ${EvmAdvanced.gwei(highest)} gwei, is below what blocks take now, about $about gwei, so it can wait for a long time.",
        )
    }

    /** [wei] per gas in gwei to two significant digits, as "about" reads it: "6.8", "14", "0.012". */
    internal fun aboutGwei(wei: BigInteger): String =
        BigDecimal(wei).movePointLeft(GWEI_DECIMALS).round(MathContext(2, RoundingMode.HALF_UP)).stripTrailingZeros().toPlainString()

    /**
     * The notes of a send that confirmed at [at] while its cancel was out (frames late-eth, late-btc): the cancel came too late, and only whoever holds
     * [recipient] can send the [symbol] back. A Solana send [landed] (frame late-sol), which the first note says in place of "confirmed".
     */
    internal fun lateNotes(at: String, recipient: String, symbol: String?, landed: Boolean = false): List<PendingNote> = listOf(
        PendingNote(
            PendingNoteMark.TOO_LATE,
            if (landed) {
                "Your send landed at $at, just before the cancel. The cancel was refused and cost nothing. A landed send cannot be reversed."
            } else {
                "Your send confirmed at $at, just before the cancel. The cancel was refused and cost nothing. A confirmed send cannot be reversed."
            },
            title = "The Cancel Came Too Late",
        ),
        PendingNote(
            PendingNoteMark.HAND,
            "Only whoever holds ${groupAddress(recipient)} can send the $symbol back. If you know who that is, or it is an " +
                "exchange's deposit address, contact them and give them the transaction ID.",
            title = "What You Can Do Now",
        ),
    )

    /** How long ago, for an age of [ms]: "less than 1 min ago", "9 min ago", "2 h ago", "1 h 51 min ago". */
    internal fun ageOf(ms: Long): String {
        val minutes = ms.coerceAtLeast(0L) / MINUTE_MS
        return when {
            minutes < 1L -> "less than 1 min ago"
            minutes < 60L -> "$minutes min ago"
            minutes % 60L == 0L -> "${minutes / 60L} h ago"
            else -> "${minutes / 60L} h ${minutes % 60L} min ago"
        }
    }

    private const val GWEI_DECIMALS = 9
    private const val MINUTE_MS = 60_000L
}
