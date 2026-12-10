package app.lumio.transactions

import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.SendAttempt
import app.lumio.evm.EvmAdvanced
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmFormat
import app.lumio.groupedAmount
import app.lumio.ui.kit.hashLineText
import app.lumio.ui.send.clockOf
import java.math.BigDecimal
import java.math.BigInteger
import java.math.MathContext
import java.math.RoundingMode
import java.time.ZoneId

/** The mark of the note on Pending Send: the clock of a fee below what blocks take, or the info mark of a send with more than one attempt. */
enum class PendingNoteMark { CLOCK, INFO }

/** The note on Pending Send, under the To card. */
data class PendingNote(val mark: PendingNoteMark, val text: String)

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
) {
    /** The short form of [txid], as the row shows it: "0x9c68 9365 … dba9 957f". */
    val shortTxid: String get() = hashLineText(txid)
}

/**
 * Pending Send of a send whose attempts are all still pending (#2764; frames pend-eth, pend-usdc, cancelling-eth): the [heading], the [status] line
 * under it, the [recipient] with its [recipientName] and the [recipientLine] under the name, null when nothing names it, the [note], its [attempts]
 * oldest first, and whether a cancel is out ([cancelling]), which makes Close the primary action in place of Cancel This Send.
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
)

/** The words of Pending Send of an EVM send. */
object EvmPendingSend {
    const val TITLE = "Pending Send"
    const val CANCEL = "Cancel This Send"
    const val CLOSE = "Close"
    const val EXPLORER = "View on Explorer"
    const val PENDING = "Pending"
    const val CANCELLING = "Cancelling Your Send"
    const val NOT_IN_BOOK = "Not in address book"
    const val ADDRESS_BOOK = "Address book"
    const val WAITING = "Waiting for a block."

    /** The body of Pending Send once a confirmed transaction uses the send's nonce, before the history holds it: no attempt can still confirm. */
    const val USED_BODY = "Your send, or another transaction in its place, already confirmed."

    /** The eyebrow of the attempts: "Attempts, Oldest First · 2". */
    fun eyebrow(count: Int): String = "Attempts, Oldest First · $count"

    /**
     * Pending Send of the send whose broadcasts are [attempts], in broadcast order, on [chain], sent from the account named [ownName]. [recipientName]
     * and [recipientLine] name the send's recipient, null when nothing does. [blocksTake] is what blocks take per gas now ([app.lumio.evm.EvmCancel.blocksTake]),
     * null when it could not be read: the fee note shows only when it is above the fee cap of every attempt. [nowMs] is the clock the age is counted to.
     * Throws IllegalArgumentException when the attempts are not one EVM send's, in one nonce, whose first attempt holds what the screen shows.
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
    ): PendingSendView {
        require(attempts.isNotEmpty()) { "This send has no attempt." }
        val send = attempts.first()
        require(send.kind == AttemptKind.SEND && attempts.all { it.sendId == send.sendId }) { "These attempts are not one send's." }
        val nonce = requireNotNull(attempts.map { (it.slot as? AttemptSlot.Evm)?.nonce }.toSet().singleOrNull()) { "The attempts do not share one nonce." }
        val asset = requireNotNull(send.asset) { "The send does not hold its asset." }
        val amount = "${groupedAmount(requireNotNull(send.amount) { "The send does not hold its amount." }, asset.decimals)} ${asset.symbol}"
        val recipient = requireNotNull(send.recipient) { "The send does not hold its recipient." }
        val cancels = attempts.filter { it.kind == AttemptKind.CANCEL }
        val several = attempts.size > 1
        val status = when {
            cancels.isNotEmpty() -> "Not confirmed · cancel sent ${clockOf(cancels.last().sentAtMs, zone)}"
            several -> "Not confirmed · first sent ${clockOf(send.sentAtMs, zone)}, ${ageOf(nowMs - send.sentAtMs)}"
            else -> "Not confirmed · sent ${clockOf(send.sentAtMs, zone)}, ${ageOf(nowMs - send.sentAtMs)}"
        }
        val note = when {
            cancels.isNotEmpty() -> PendingNote(PendingNoteMark.INFO, cancellingNote(attempts.size, nonce, amount, ownName))
            else -> feeNote(attempts, blocksTake)
        }
        val line = if (several) "Can confirm until an attempt uses nonce $nonce." else WAITING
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
        )
    }

    /** The kind of an attempt after its number, as the frames name it (cancelling-eth, history-btc). */
    private fun kindOf(kind: AttemptKind): String = when (kind) {
        AttemptKind.SEND -> "Your send"
        AttemptKind.CANCEL -> "Cancel"
        AttemptKind.REPLACE -> "Replace"
    }

    /** The fee line of an EVM attempt: its max fee, and its fee cap per gas when it holds one: "Max fee 0.0000504 ETH · 2.4 gwei". */
    private fun feeLine(attempt: SendAttempt, chain: EvmChain): String {
        val fee = "Max fee ${EvmFormat.amount(attempt.plannedFee, chain.decimals, chain.symbol)}"
        return attempt.maxFeePerGas?.let { "$fee · ${EvmAdvanced.gwei(it)} gwei" } ?: fee
    }

    /**
     * The note of a send with a cancel out: two attempts are both signed; with more, the count. Each uses the nonce, so only one confirms, and a cancel
     * that confirms first leaves the send's [amount] in the account [ownName].
     */
    private fun cancellingNote(count: Int, nonce: Long, amount: String, ownName: String): String =
        if (count == 2) {
            "Both are signed and use nonce $nonce, so only one can confirm. If the cancel confirms first, your $amount stays in $ownName."
        } else {
            "$count attempts are signed and use nonce $nonce, so only one can confirm. If a cancel confirms first, your $amount stays in $ownName."
        }

    /**
     * The note of a fee below what blocks take now, [blocksTake] per gas: shown only when it is above the fee cap of every attempt, so the sentence holds
     * for the highest one. Null when it is not, when [blocksTake] could not be read, or when an attempt holds no fee cap.
     */
    internal fun feeNote(attempts: List<SendAttempt>, blocksTake: BigInteger?): PendingNote? {
        val take = blocksTake ?: return null
        val caps = attempts.map { it.maxFeePerGas ?: return null }
        val highest = caps.maxOrNull() ?: return null
        if (highest >= take) return null
        val its = if (attempts.size == 1) "Its max fee" else "Its highest max fee"
        return PendingNote(
            PendingNoteMark.CLOCK,
            "$its, ${EvmAdvanced.gwei(highest)} gwei, is below what blocks take now, about ${aboutGwei(take)} gwei, so it can wait for a long time.",
        )
    }

    /** [wei] per gas in gwei to two significant digits, as "about" reads it: "6.8", "14", "0.012". */
    internal fun aboutGwei(wei: BigInteger): String =
        BigDecimal(wei).movePointLeft(GWEI_DECIMALS).round(MathContext(2, RoundingMode.HALF_UP)).stripTrailingZeros().toPlainString()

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
