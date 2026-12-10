package app.lumio.transactions

import app.lumio.coinNames
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxStatus
import app.lumio.portfolio.ChainFamily
import app.lumio.portfolio.PortfolioFormat
import app.lumio.portfolio.SentencePart
import app.lumio.portfolio.SentencePicker
import app.lumio.watchlist.WatchedAsset
import java.math.BigDecimal
import java.math.BigInteger
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The order of the activity: the newest rows first, or the largest amounts first. */
enum class ActivitySort { NEWEST, LARGEST }

/**
 * The chain family the activity is for, or null for all chains, its order, and the [coin] it is for, or null for every coin. Every account is always
 * shown. A coin names its own chains, so a chain choice does not apply to it.
 */
data class ActivityFilter(val chain: ChainFamily? = null, val sort: ActivitySort = ActivitySort.NEWEST, val coin: WatchedAsset? = null)

/**
 * The filter sentence of the activity: "Showing all chains, all accounts, newest first.", or "Showing ETH, all accounts, newest first." for a coin.
 */
fun ActivityFilter.sentence(): List<SentencePart> = listOf(
    SentencePart.Text("Showing "),
    coin?.let { SentencePart.Text(coinNames(it).first) } ?: SentencePart.Pick(chain?.label ?: "all chains", SentencePicker.CHAIN),
    SentencePart.Text(", all accounts, "),
    SentencePart.Pick(if (sort == ActivitySort.NEWEST) "newest" else "largest", SentencePicker.SORT),
    SentencePart.Text(" first."),
)

/** One row of the activity as it reads: its title, its line under it, its amount, and its value in dollars when a price is known. */
data class ActivityLine(
    val title: String,
    val detail: String,
    val amount: String,
    /** The value in dollars, null when no price is known. */
    val usd: Double?,
    val incoming: Boolean,
    val pending: Boolean,
    /** The other side's address when no name knows it, which a row shows on a line of its own after [addressWord]; null otherwise. */
    val address: String? = null,
    /** "From" for money in and "To" for money out. */
    val addressWord: String = "To",
    /** True for a native-coin row that moved no amount and has a fee: the fee is its amount, and its value reads "Fee only" in place of a price. */
    val feeOnly: Boolean = false,
    /** True for an Algorand send of Lumio's that was never confirmed and can no longer be: "Not Sent", its amount with no sign and no value. */
    val notSent: Boolean = false,
)

/** The text of the activity rows: what each one is, who it went to or came from, when, and how much. */
object ActivityText {
    private val CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
    private val DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
    private val DATE_TIME = DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.ENGLISH)
    private const val MINUTE_MS = 60_000L
    private const val MINUTES_PER_HOUR = 60L
    private const val MINUTES_PER_DAY = 24 * 60L

    /**
     * The section a row belongs to, by its day: "Today", "Yesterday", or the day, such as "18 Nov". [nowMs] is the time the list is read at, and
     * [zone] the zone the days are counted in.
     */
    fun section(timestampMs: Long, nowMs: Long, zone: ZoneId): String {
        val day = Instant.ofEpochMilli(timestampMs).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        return when (day) {
            today -> "Today"
            today.minusDays(1) -> "Yesterday"
            else -> DAY.format(day)
        }
    }

    /**
     * How long before [nowMs] [timestampMs] was: "5 min" under an hour and "2 h" under a day. A day or more before, it is the clock time under a day's
     * section ([dayHeaders]), and the day otherwise, such as "18 Nov", as on the Asset page, which has no day sections.
     */
    fun age(timestampMs: Long, nowMs: Long, zone: ZoneId, dayHeaders: Boolean): String {
        // A time after the clock is not an age: it shows its date and time, never "1 min" (#1980).
        if (timestampMs > nowMs) return DATE_TIME.format(Instant.ofEpochMilli(timestampMs).atZone(zone))
        val minutes = (nowMs - timestampMs) / MINUTE_MS
        return when {
            minutes < MINUTES_PER_HOUR -> "${minutes.coerceAtLeast(1L)} min"
            minutes < MINUTES_PER_DAY -> "${minutes / MINUTES_PER_HOUR} h"
            else -> (if (dayHeaders) CLOCK else DAY).format(Instant.ofEpochMilli(timestampMs).atZone(zone))
        }
    }

    /**
     * The line of [tx]. [party] names the other side of a transfer, from the address book or the wallet's own accounts, or null when neither
     * knows it, and the line then carries the address, on a line of its own, after the direction word. [chain] is the network's name and [usd] the value in dollars, or null without a price.
     * The line ends with the clock time, or with the [age] at [nowMs] when it is given; [dayHeaders] says the row is under a day's section.
     * A pending row whose send was broadcast more than once says its [attempts] after "Confirming".
     */
    fun line(tx: LumioTx, chain: String, usd: Double?, party: String?, zone: ZoneId, nowMs: Long? = null, dayHeaders: Boolean = false, attempts: Int = 1): ActivityLine {
        val incoming = tx.direction == TxDirection.IN
        val notSent = isNotSent(tx)
        val optIn = isOptIn(tx)
        val title = when {
            notSent -> "Not Sent"
            incoming -> "Received"
            optIn -> "Opted In"
            tx.direction == TxDirection.OUT && (isContractCall(tx) || tx.txType == APP_CALL) -> "Contract Call"
            tx.txType != null -> "Other Transaction"
            else -> "Sent"
        }
        val address = tx.counterparty?.takeIf { party == null }
        val time = nowMs?.let { age(tx.timestampMs, it, zone, dayHeaders) } ?: CLOCK.format(Instant.ofEpochMilli(tx.timestampMs).atZone(zone))
        val pending = tx.status == TxStatus.PENDING
        val word = if (incoming) "From" else "To"
        val direction = party?.let { "$word $it" }
        val parts = listOfNotNull(
            if (pending) "Confirming" else null,
            if (pending && attempts > 1) "$attempts attempts" else null,
            if (optIn) tx.asset.symbol else direction,
            chain,
            if (pending) null else time,
        )
        val sign = when {
            tx.amount.signum() == 0 || notSent -> ""
            incoming -> "+"
            else -> "−"
        }
        val amount = BigDecimal(tx.amount).movePointLeft(tx.asset.decimals)
        val fee = tx.fee?.takeIf { it.signum() > 0 }
        val feeOnly = tx.amount.signum() == 0 && tx.asset.contract == null && fee != null
        return ActivityLine(
            title = title,
            detail = parts.joinToString(" · "),
            amount = when {
                feeOnly -> "${PortfolioFormat.coins(BigDecimal(fee).movePointLeft(tx.asset.decimals))} ${tx.asset.symbol}"
                // A send that was never confirmed paid no fee, so it is never "Fee only".
                amount.signum() == 0 && !notSent -> "Fee only"
                else -> "$sign${PortfolioFormat.coins(amount)} ${tx.asset.symbol}"
            },
            address = address,
            addressWord = word,
            // A row that moved nothing has no value in dollars: an opt-in reads "Fee only", never "$0.00" under it.
            usd = if (notSent || tx.amount.signum() == 0) null else usd,
            incoming = incoming,
            pending = pending,
            feeOnly = feeOnly,
            notSent = notSent,
        )
    }

    /** An Algorand transaction that failed: only Lumio's own send that the network never confirmed and no longer can, since a block holds no failed one. */
    fun isNotSent(tx: LumioTx): Boolean = tx.network.isAlgo && tx.status == TxStatus.FAILED

    /** An Algorand opt-in: a transfer of none of an asset from the account to itself. */
    fun isOptIn(tx: LumioTx): Boolean = tx.network.isAlgo && tx.direction == TxDirection.SELF && tx.asset.contract != null && tx.amount.signum() == 0

    /** Algorand's type of an application call. */
    private const val APP_CALL = "appl"

    /** Whether [tx] calls a contract: an outgoing transaction that carries call data. A plain transfer carries none. */
    private fun isContractCall(tx: LumioTx): Boolean = tx.inputData?.let { it.isNotEmpty() && it != "0x" } == true

}
