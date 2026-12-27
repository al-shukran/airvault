package app.airvault.core.model

import app.airvault.core.islands.Islands
import java.math.BigInteger
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A field the review shows or accounts for, dotted, for example `algorand.amount`. */
@JvmInline
value class FieldPath(val value: String) {
    init {
        require(value.isNotBlank()) { "field path is blank" }
    }

    override fun toString(): String = value
}

/**
 * What the owner reads before a request is signed (spec 3.2). The app builds it from a parsed request and the one review screen draws it.
 * [summary] is the sentence at the top, and [facts] are the short lines under it. [sections] hold the rows in display order.
 */
data class Review(
    val title: String,
    val chain: ChainId,
    val network: NetworkLabel,
    val summary: List<SummaryPart>,
    val facts: List<ReviewRow>,
    val sections: List<ReviewSection>,
    val warnings: List<Warning>,
    val coverage: Coverage,
)

/**
 * One piece of the summary sentence, in order, or a [Send] that is the whole summary. A [Counterparty] is named from the Address Book or
 * this device when either holds its address, and shown short otherwise. The names are the app's to add, so the core only says which address
 * is a counterparty.
 */
sealed interface SummaryPart {
    data class Text(val text: String) : SummaryPart

    /** Text in the monospace face, such as an amount inside the sentence. */
    data class Mono(val text: String) : SummaryPart

    data class Counterparty(val address: String) : SummaryPart

    /**
     * A send of one amount to one recipient, and the whole summary of it. [amount] is in whole units with no trailing zeros, [asset] names
     * its unit, and [from] and [to] are the addresses. The app writes it as a question and names each address from this device and the
     * Address Book, so the core says only what is sent and between which addresses.
     */
    data class Send(val amount: String, val asset: String, val from: String, val to: String) : SummaryPart
}

/** The summary as plain text, with each counterparty written as its address. Records and tests read a summary this way. */
fun List<SummaryPart>.text(): String = joinToString("") { part ->
    when (part) {
        is SummaryPart.Text -> part.text
        is SummaryPart.Mono -> part.text
        is SummaryPart.Counterparty -> part.address
        is SummaryPart.Send -> "Send ${part.amount} ${part.asset} from ${part.from} to ${part.to}?"
    }
}

/**
 * An amount in base units with [decimals] places, as whole units with no trailing zeros. It is exact: 400000 at six places is "0.4", and
 * 1000000 at six places is "1".
 */
fun trimmedAmount(baseUnits: BigInteger, decimals: Int): String = trimmedText(baseUnits, decimals)

/**
 * The network a review is for: its name, whether it is a testnet, and its raw detail under the name, such as the genesis ID. [row] is a row the
 * header shows under the name, such as the cluster a Solana request states.
 */
data class NetworkLabel(val name: String, val testnet: Boolean, val detail: String?, val row: ReviewRow? = null)

/**
 * A titled group of rows. [style] sets how the rows draw. [SectionStyle.Rows] shows each row as a label over its value. [SectionStyle.Steps]
 * numbers the rows in order, each row's label being one step's sentence, so a step row carries no value. A row that has a value is no step:
 * it shows its label and value and takes no number.
 */
data class ReviewSection(val heading: String, val rows: List<ReviewRow>, val style: SectionStyle = SectionStyle.Rows)

enum class SectionStyle { Rows, Steps }

/**
 * The label of the row a typed-data review shows under the heading of an empty array, since the array's length is signed. That row has no value,
 * and the record keeps it under the heading's label with this text (see [recordFacts]).
 */
const val EMPTY_ARRAY_LABEL = "(none)"

/**
 * One label and the value it shows. [value] is null for a row that shows only its label: a heading over the rows under it, or a step. [field]
 * is the decoded field the row shows, which the coverage check reads. It is null for a row that shows no decoded field, so a heading or a step
 * never accounts for one. [depth] indents the row under the rows above it; 0 is the section's own level. [notes] are short sentences under
 * the value, for what the owner should know about it, such as whether Lensly signs an input. [spokenLabel] is what a screen reader says for a row
 * with no value, when that differs from [label]: the empty array's "(none)" row is read as "items, none".
 */
data class ReviewRow(
    val label: String,
    val value: DisplayValue?,
    val field: FieldPath?,
    val depth: Int = 0,
    val notes: List<String> = emptyList(),
    val spokenLabel: String? = null,
)

/** A value a review shows. [text] is the one way it becomes text, so every screen and every record shows it alike. */
sealed interface DisplayValue {
    data class Address(val chain: ChainId, val address: String) : DisplayValue

    /** An amount in base units, written with [decimals] places and then [symbol]. Without decimals it is shown in base units only. */
    data class Amount(val baseUnits: BigInteger, val decimals: Int?, val symbol: String?) : DisplayValue

    data class Number(val value: BigInteger) : DisplayValue

    /**
     * Text the app has checked, such as a note whose every character can be read. [mono] sets a fact in the monospace face, for a shortened
     * address or a fee.
     */
    data class Text(val text: String, val mono: Boolean = false) : DisplayValue

    /** A message the owner reads whole, in the monospace face on a raised block, since its text is what is signed. */
    data class Message(val text: String) : DisplayValue

    /** Bytes, shown as hex and never as guessed text. Two are equal when their bytes are, so two reviews of the same request are equal. */
    class Bytes(val bytes: ByteArray) : DisplayValue {
        override fun equals(other: Any?): Boolean = other is Bytes && bytes.contentEquals(other.bytes)

        override fun hashCode(): Int = bytes.contentHashCode()
    }
}

/** The text a value shows on screen and in a record. A row with no value shows no text. */
fun DisplayValue?.text(): String = when (this) {
    null -> ""
    is DisplayValue.Address -> address
    is DisplayValue.Amount -> if (decimals == null) "$baseUnits base units" else scaled(baseUnits, decimals, symbol)
    is DisplayValue.Number -> value.toString()
    is DisplayValue.Text -> text
    is DisplayValue.Message -> text
    is DisplayValue.Bytes -> "0x" + hexText(bytes)
}

private fun scaled(baseUnits: BigInteger, decimals: Int, symbol: String?): String =
    decimalText(baseUnits, decimals) + (symbol?.let { " $it" } ?: "")

/**
 * [units] base units written with every one of [decimals] places: 150000000 at eight places is "1.50000000", and -5 at two is "-0.05".
 * islands/lean/Amounts.lean proves that reading this text the decimal way gives back [units] exactly, so two amounts never show the same
 * text (FS-656-P2). That file pins these lines: change them only together with it.
 */
internal fun decimalText(units: BigInteger, decimals: Int): String {
    require(decimals >= 0) { "decimals is negative" }
    val sign = if (units.signum() < 0) "-" else ""
    val (whole, part) = units.abs().divideAndRemainder(BigInteger.TEN.pow(decimals))
    return if (decimals == 0) "$sign$whole" else "$sign$whole." + part.toString().padStart(decimals, '0')
}

/**
 * [units] base units with [decimals] places, as whole units with no trailing zeros: 400000 at six places is "0.4", and 1000000 at six
 * places is "1". islands/lean/Amounts.lean proves that reading this text the decimal way gives back [units] exactly. That file pins these
 * lines: change them only together with it.
 */
fun trimmedText(units: BigInteger, decimals: Int): String {
    require(decimals >= 0) { "decimals is negative" }
    val sign = if (units.signum() < 0) "-" else ""
    val (whole, fraction) = units.abs().divideAndRemainder(BigInteger.TEN.pow(decimals))
    if (fraction.signum() == 0) return "$sign$whole"
    val digits = fraction.toString().padStart(decimals, '0').trimEnd('0')
    return "$sign$whole.$digits"
}

// The digit of each value 0 to 15, for hexText (lowercase) and hex32Upper (capitals).
private const val HEX = "0123456789abcdef"
private const val HEX_UPPER = "0123456789ABCDEF"

/**
 * [bytes] as lowercase hex, two digits a byte, with no prefix: a byte of 15 is "0f" and a byte of -1 is "ff". islands/lean/Hex.lean proves
 * that reading this text the hex way gives back [bytes] exactly, so two byte strings never show the same text (FS-656-P2). That file pins
 * these lines: change them only together with it.
 */
fun hexText(bytes: ByteArray): String {
    val text = CharArray(2 * bytes.size)
    for ((index, byte) in bytes.withIndex()) {
        val b = byte.toInt()
        text[2 * index] = HEX[(b shr 4) and 15]
        text[2 * index + 1] = HEX[b and 15]
    }
    return String(text)
}

/**
 * [value] as eight upper-case hex digits: 0xFFFFFFFD is "FFFFFFFD". A number outside 32 bits is refused. islands/lean/Hex.lean proves that
 * reading this text the hex way gives back [value] exactly. That file pins these lines: change them only together with it.
 */
fun hex32Upper(value: Long): String {
    require(value in 0..0xFFFFFFFFL) { "value is not a 32-bit number" }
    val text = CharArray(8)
    for (digit in 0 until 8) {
        text[digit] = HEX_UPPER[((value shr (28 - 4 * digit)) and 15L).toInt()]
    }
    return String(text)
}

// The last second DATE can write, LocalDateTime.MAX in UTC: 31 Dec +999999999, 23:59:59 UTC. Instant.MAX is a year later, and the formatter
// throws for every second in between.
private val LAST_DATE_SECOND: BigInteger = BigInteger.valueOf(LocalDateTime.MAX.toEpochSecond(ZoneOffset.UTC))
private val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm:ss 'UTC'", Locale.ENGLISH).withZone(ZoneOffset.UTC)

/**
 * [seconds] since the epoch as a UTC date and time to the second, such as "17 Mar 2030, 17:46:40 UTC", or "N (not a date)" when DATE cannot
 * write it: below zero or after [LAST_DATE_SECOND]. It is not truncated to a Long first, which would show a different date.
 * islands/lean/DateText.lean proves that the date text and "N (not a date)" are never a prefix of each other, and that a reader gets N back
 * from the second (FS-656-P2). That file pins these lines: change them only together with it.
 */
fun dateText(seconds: BigInteger): String =
    if (seconds.signum() < 0 || seconds > LAST_DATE_SECOND) "$seconds (not a date)"
    else DATE.format(Instant.ofEpochSecond(seconds.toLong()))

/**
 * A warning the review shows. [level] is the app's choice; the core enforces what each level means (spec 3.2). [acknowledge] is the label of a
 * check the owner ticks before the review can be signed, for a warning the app cannot resolve, such as an instruction it does not read. Warnings
 * with the same label share one check, so it is shown and ticked once. A DANGER with no label has no check to tick, so it stops the review.
 */
data class Warning(
    val level: Danger,
    val code: String,
    val message: String,
    val field: FieldPath? = null,
    val acknowledge: String? = null,
)

/** Whether this warning stops the review being signed (spec 3.2): a BLOCK, or a DANGER the owner has no check to tick for. */
val Warning.stopsSigning: Boolean get() = level == Danger.BLOCK || (level == Danger.DANGER && acknowledge == null)

/**
 * The fields a review accounts for (spec 3.2). [decoded] holds every field the parser read. Each one must be shown by a row, or be in
 * [excluded] with the reason it is not shown.
 */
data class Coverage(val decoded: Set<FieldPath>, val excluded: Map<FieldPath, String>)

/** The decoded fields that no row shows and no exclusion names. */
fun Review.unaccounted(): Set<FieldPath> {
    val shown = (facts + sections.flatMap { it.rows } + listOfNotNull(network.row)).mapNotNullTo(HashSet()) { it.field }
    return coverage.decoded - shown - coverage.excluded.keys
}

/**
 * The number of decoded fields that no row shows and no exclusion names, as the coverage island counts them (islands/src/coverage.rs).
 * Each field of the review gets a number, assigned in the order the review names the fields, so the island compares numbers. Zero when
 * every decoded field is accounted for.
 */
fun Review.uncoveredCount(): Int {
    val numbers = HashMap<FieldPath, Int>()
    fun numberOf(field: FieldPath): Int = numbers.getOrPut(field) { numbers.size }
    val shown = facts + sections.flatMap { it.rows } + listOfNotNull(network.row)
    return Islands.coverageUncovered(
        decoded = coverage.decoded.map(::numberOf).toIntArray(),
        shown = shown.mapNotNull { it.field?.let(::numberOf) }.toIntArray(),
        excluded = coverage.excluded.keys.map(::numberOf).toIntArray(),
    )
}

/**
 * The review checked for what stops it being signed (spec 3.2). A warning that [stopsSigning] is a BLOCK, so the screen refuses it as it refuses
 * any block. A decoded field no row shows adds a BLOCK warning of its own, and [uncoveredCount] decides whether one is due.
 */
fun Review.checked(): Review {
    val stopped = warnings.map { if (it.stopsSigning) it.copy(level = Danger.BLOCK) else it }
    if (uncoveredCount() == 0) return copy(warnings = stopped)
    return copy(warnings = stopped + Warning(Danger.BLOCK, "coverage", "This request has fields the app did not show.", null))
}
