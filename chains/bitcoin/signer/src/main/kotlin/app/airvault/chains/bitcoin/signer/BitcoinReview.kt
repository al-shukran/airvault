package app.airvault.chains.bitcoin.signer

import app.airvault.core.model.ChainId
import app.airvault.core.model.Coverage
import app.airvault.core.model.Danger
import app.airvault.core.model.DisplayValue
import app.airvault.core.model.FieldPath
import app.airvault.core.model.NetworkLabel
import app.airvault.core.model.Review
import app.airvault.core.model.ReviewRow
import app.airvault.core.model.ReviewSection
import app.airvault.core.model.SummaryPart
import app.airvault.core.model.Warning
import app.airvault.core.model.checked
import app.airvault.core.model.hex32Upper
import app.airvault.core.model.text
import app.airvault.core.model.trimmedAmount
import app.lensly.core.wallet.toHex
import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.OP_PUSHDATA
import fr.acinq.bitcoin.OutPoint
import fr.acinq.bitcoin.Script
import java.math.BigInteger
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The decimal places of a satoshi: one BTC is 10^8 satoshis. */
internal const val SAT_DECIMALS = 8

/** The code of the warning on unverified amounts. The owner ticks it before a request that needs confirmation can be signed. */
const val UNVERIFIED_AMOUNTS_CODE = "bitcoin.unverified-amounts"

/** The tick the owner gives before a request with unverified amounts can be signed. Set only when the review asks for it. */
const val UNVERIFIED_CHECK = "I have checked the unverified input amounts"

private const val UNKNOWN_FEE_NOTE = "Unknown until every input amount is verified or confirmed."
private const val SIZE_NOTE = "Estimated from the unsigned request, so the signed size may differ by a few vbytes."
private const val NOT_ENFORCED_NOTE = "Not enforced, because every input is final."
private const val NO_ADDRESS_NOTE = "No address. The script is not paid to an address."
private const val PREVOUT_REASON = "the previous output names the coin the input spends, and its amount is shown"
private const val SIGHASH_REASON = "Lensly signs only with the standard signature type, which covers all inputs and outputs"
private const val OP_RETURN_OPCODE: Byte = 0x6a
private const val OP_PUSHDATA1_OPCODE: Byte = 0x4c
private const val OP_PUSHDATA2_OPCODE: Byte = 0x4d
private val ASCII_PRINTABLE = 0x20..0x7e

private val FEE = FieldPath("bitcoin.fee")
private val FEE_RATE = FieldPath("bitcoin.fee-rate")
private val TOTAL = FieldPath("bitcoin.total")
private val CHANGE = FieldPath("bitcoin.change")
private val INPUT_COUNT = FieldPath("bitcoin.input-count")
private val OUTPUT_COUNT = FieldPath("bitcoin.output-count")
private val SCRIPT_TYPE = FieldPath("bitcoin.script-type")
private val SIZE = FieldPath("bitcoin.size")

/**
 * The review of this request (spec 3.2), built for the one review renderer. [chain] is the Bitcoin network's chain ID and [network] names it.
 * [scriptType] is the Script Type of the account in words, and [from] is the address of the account the request spends from. The decoded set
 * is the path of every signed value ([BtcSignedField.path]), never what the rows name, and the coverage check is applied, so a signed value
 * that no row shows and no exclusion names is a BLOCK.
 */
fun BtcReview.toReview(
    chain: ChainId,
    network: NetworkLabel,
    scriptType: String,
    from: String,
): Review {
    val accounted = signedFields().map { accounted(it, chain) }
    val shown = accounted.filterIsInstance<Accounted.Shown>()
    fun rows(section: Section) = shown.filter { it.section == section }.map { it.row }
    val excluded = accounted.filterIsInstance<Accounted.Excluded>()
    return Review(
        title = "Review",
        chain = chain,
        network = network,
        summary = listOf(sentence(from)),
        facts = facts(),
        sections = listOf(
            ReviewSection("Inputs", rows(Section.INPUTS)),
            ReviewSection("Outputs", rows(Section.OUTPUTS)),
            ReviewSection("Transaction", transactionRows(scriptType) + rows(Section.TRANSACTION)),
        ),
        warnings = warnings().map { warningOf(it, requiresConfirmation, riskCheck()) },
        coverage = Coverage(
            decoded = signedFields().mapTo(LinkedHashSet()) { it.path },
            excluded = excluded.associate { it.field to it.reason },
        ),
    ).checked()
}

/** The section a signed value's row goes in. */
private enum class Section { INPUTS, OUTPUTS, TRANSACTION }

/** What the review does with one signed value: a row in a section that shows it, or the reason it is not shown. */
private sealed interface Accounted {
    class Shown(val section: Section, val row: ReviewRow) : Accounted

    class Excluded(val field: FieldPath, val reason: String) : Accounted
}

/**
 * The row that shows [field], or the reason it is not shown (FS-656-P2). The `when` is exhaustive, so a new kind of signed value does not compile
 * until it is shown or excluded. Each row shows the value [field] holds, the very value the signer hashes ([BtcSigned]).
 */
private fun BtcReview.accounted(field: BtcSignedField, chain: ChainId): Accounted = when (field) {
    is BtcSignedField.Version -> Accounted.Shown(Section.TRANSACTION, ReviewRow("Version", DisplayValue.Text(field.version.toString()), VERSION))
    is BtcSignedField.Prevout -> Accounted.Excluded(inputField(field.input, "prevout"), PREVOUT_REASON)
    is BtcSignedField.Sighash -> Accounted.Excluded(inputField(field.input, "sighash"), SIGHASH_REASON)
    is BtcSignedField.SpentScript -> Accounted.Shown(
        Section.INPUTS,
        scriptRow(field.paid, chain, inputField(field.input, scriptFieldName(field.paid)), notes = emptyList()),
    )
    is BtcSignedField.InputAmount -> Accounted.Shown(
        Section.INPUTS,
        ReviewRow("Input ${field.input}", amount(field.sats), inputField(field.input, "amount"), notes = inputNotes(inputs[field.input])),
    )
    is BtcSignedField.Sequence ->
        Accounted.Shown(Section.INPUTS, ReviewRow("Sequence", DisplayValue.Text(sequenceText(field.sequence, version)), inputField(field.input, "sequence")))
    is BtcSignedField.OutputAmount -> Accounted.Shown(
        Section.OUTPUTS,
        ReviewRow(
            "Output ${field.output}",
            amount(field.sats),
            outputField(field.output, "amount"),
            notes = if (field.paid is BtcOutputScript.Raw) listOf(NO_ADDRESS_NOTE) else emptyList(),
        ),
    )
    is BtcSignedField.OutputScript -> outputs[field.output].let { output ->
        Accounted.Shown(Section.OUTPUTS, scriptRow(field.paid, chain, outputField(output.index, scriptFieldName(field.paid)), changeNotes(output)))
    }
    is BtcSignedField.LockTime -> Accounted.Shown(
        Section.TRANSACTION,
        ReviewRow(
            "Locktime",
            DisplayValue.Text(lockTimeText(field.lockTime)),
            LOCK_TIME,
            notes = if (field.lockTime != 0L && !lockTimeEnforced) listOf(NOT_ENFORCED_NOTE) else emptyList(),
        ),
    )
}

/**
 * The summary: a single outside output with an address is a [SummaryPart.Send] from [from]. A cancel ([isCancel]) is a send of its one output
 * from [from] to that output's own address. Any other request that pays nothing outside the wallet says so, and several outside outputs are
 * counted. An outside output with no address is named as a script.
 */
private fun BtcReview.sentence(from: String): SummaryPart {
    if (isCancel) {
        val back = outputs.single()
        // A change output is a key of this account, so it always pays an address.
        return SummaryPart.Send(trimmedAmount(BigInteger.valueOf(back.amountSats), SAT_DECIMALS), "BTC", from, checkNotNull(back.address))
    }
    val others = outputs.filterNot { it.isOwnChange }
    return when (others.size) {
        0 -> SummaryPart.Text("Pay nothing outside this wallet")
        1 -> {
            val output = others.single()
            val address = output.address
            if (address == null) {
                SummaryPart.Text("Send ${btcShort(output.amountSats)} to a script with no address")
            } else {
                SummaryPart.Send(trimmedAmount(BigInteger.valueOf(output.amountSats), SAT_DECIMALS), "BTC", from, address)
            }
        }
        else -> SummaryPart.Text("Send ${btcShort(sentToOthersSats())} to ${others.size} addresses")
    }
}

/**
 * The key/value list under the sentence. The fee, the fee rate and the total are unknown while an input amount is unverified, and they say
 * so in words. The change back is "None" when the request returns no change. A cancel ([isCancel]) shows the coins it spends and its one
 * output in place of the total and the change back, as the approved frame lensly-btc draws it (#2807): its total is the fee, and the sentence
 * shows its change.
 */
private fun BtcReview.facts(): List<ReviewRow> {
    val fee = feeSats
    val rate = feeRateTenths
    val total = totalSats()
    val change = changeBackSats()
    val shared = listOf(
        ReviewRow("Network Fee", fee?.let(::amount) ?: DisplayValue.Text("Unknown"), FEE),
        ReviewRow("Fee Rate", DisplayValue.Text(rate?.let { "${tenthsText(it)} sat/vB" } ?: "Unknown"), FEE_RATE),
    )
    if (isCancel) {
        return shared + listOf(
            ReviewRow("Inputs", DisplayValue.Text(inputs.size.toString()), INPUT_COUNT),
            ReviewRow("Outputs", DisplayValue.Text("1 · this wallet"), OUTPUT_COUNT),
        )
    }
    return shared + listOf(
        ReviewRow("Total", total?.let(::amount) ?: DisplayValue.Text("Unknown"), TOTAL),
        ReviewRow("Change Back", if (change > 0) amount(change) else DisplayValue.Text("None"), CHANGE),
    )
}

/**
 * True when the request has the shape of a cancel (#2807): exactly one output, and that output is this account's own change, which the
 * signer proved by deriving its script ([BtcReviewOutput.isOwnChange]). Lensly cannot see the chain, so the review never says a send is
 * pending; any other shape is reviewed as before.
 */
internal val BtcReview.isCancel: Boolean
    get() = outputs.singleOrNull()?.isOwnChange == true

/**
 * The row of a script: the address of a [BtcOutputScript.Paid] script, which encodes back to exactly the signed script, or the script itself.
 * [field] is the row's path, which [BtcSignedField.path] decodes.
 */
private fun scriptRow(paid: BtcOutputScript, chain: ChainId, field: FieldPath, notes: List<String>): ReviewRow = when (paid) {
    is BtcOutputScript.Raw -> ReviewRow("Script", DisplayValue.Text(scriptText(paid.script.toByteArray())), field)
    is BtcOutputScript.Paid -> ReviewRow("Address", DisplayValue.Address(chain, paid.address), field, notes = notes)
}

/** The note an output's address row carries: that the output is the owner's own change. */
private fun changeNotes(output: BtcReviewOutput): List<String> =
    if (output.isOwnChange) listOf("Your change, at change index ${output.changeIndex}") else emptyList()

/** The Transaction section's rows that show no signed value: the script type, the fee and the size. The version and locktime rows follow them. */
private fun BtcReview.transactionRows(scriptType: String): List<ReviewRow> = listOf(
    ReviewRow("Script Type", DisplayValue.Text(scriptType), SCRIPT_TYPE),
    ReviewRow(
        "Fee",
        DisplayValue.Text(feeSats?.let { "$it sat" } ?: "Unknown"),
        FEE,
        notes = if (feeSats == null) listOf(UNKNOWN_FEE_NOTE) else emptyList(),
    ),
    ReviewRow("Estimated Size", DisplayValue.Text("$estimatedVsize vB"), SIZE, notes = listOf(SIZE_NOTE)),
)

/** The notes an input's row carries: whose key signs it, and whether its amount is verified. */
private fun inputNotes(input: BtcReviewInput): List<String> = buildList {
    add(
        if (input.ownerPath != null) "Owned by this wallet, so Lensly signs it"
        else "Not owned by this account, so Lensly does not sign it",
    )
    if (!input.amountVerified) add("Amount not verified against its previous transaction")
}

/**
 * The script of an output with no address, as the review shows it. A script that is exactly OP_RETURN followed by one canonical push shows
 * that push's data after "OP_RETURN": as hex, and with the text in brackets when every byte is printable ASCII. Any other script shows all
 * of its bytes as hex, with no prefix. Decoded data always starts with "OP_RETURN " and raw bytes never contain a space, so no two different
 * scripts show the same text. That includes an OP_RETURN with a second push or a non-push opcode such as a Runes tag, an OP_RETURN whose
 * push is empty, cut short or encoded longer than it needs to be.
 */
internal fun scriptText(script: ByteArray): String {
    val pushed = singlePushData(script)
    if (pushed == null || pushed.isEmpty()) return script.toHex()
    val hex = "OP_RETURN ${pushed.toHex()}"
    return if (pushed.all { it.toInt() in ASCII_PRINTABLE }) "$hex (${String(pushed, Charsets.US_ASCII)})" else hex
}

/**
 * The data of a script that is exactly OP_RETURN followed by one canonical push, or null for any other script. A script that does not
 * parse, such as one with a truncated push, is null too, so it shows its own bytes instead of failing the review.
 */
private fun singlePushData(script: ByteArray): ByteArray? {
    if (script.firstOrNull() != OP_RETURN_OPCODE) return null
    return runCatching {
        val elements = Script.parse(ByteVector(script))
        val push = elements.getOrNull(1) as? OP_PUSHDATA
        val data = if (elements.size == 2 && push != null) push.data.toByteArray() else null
        data?.takeIf { script.contentEquals(byteArrayOf(OP_RETURN_OPCODE) + canonicalPushPrefix(it.size) + it) }
    }.getOrNull()
}

/** The bytes that start a canonical push of [size] data bytes: a direct length byte, then OP_PUSHDATA1 or OP_PUSHDATA2 for longer data. */
private fun canonicalPushPrefix(size: Int): ByteArray = when {
    size <= 75 -> byteArrayOf(size.toByte())
    size <= 0xff -> byteArrayOf(OP_PUSHDATA1_OPCODE, size.toByte())
    else -> byteArrayOf(OP_PUSHDATA2_OPCODE, size.toByte(), (size shr 8).toByte())
}

/**
 * The check the owner ticks before a request that spends marked inputs can be signed. It names the count and every marked outpoint, so one tick
 * confirms exactly that set, and a request whose marked set changes asks for a new tick. Null when no input is marked.
 */
private fun BtcReview.riskCheck(): String? {
    val marked = inputs.filter { it.riskMarked }.map { outPointText(it.outPoint) }
    if (marked.isEmpty()) return null
    return "I understand spending ${marked.size} marked input(s) may burn any inscription or rune they carry: ${marked.joinToString(", ")}."
}

/** The outpoint as the review names it: its transaction id, a colon, and the output index. */
internal fun outPointText(outPoint: OutPoint): String = "${outPoint.txid}:${outPoint.index}"

private fun warningOf(warning: BtcWarning, confirmation: Boolean, riskCheck: String?): Warning = when (warning) {
    // Under the relaxed policy the owner ticks nothing, so the warning is a CAUTION: a DANGER with no check would stop the review.
    is BtcWarning.UnverifiedAmounts -> Warning(
        if (confirmation) Danger.DANGER else Danger.CAUTION,
        UNVERIFIED_AMOUNTS_CODE,
        warningText(warning),
        acknowledge = UNVERIFIED_CHECK.takeIf { confirmation },
    )
    is BtcWarning.RiskMarkedInput -> Warning(
        Danger.DANGER,
        "bitcoin.risk-marked",
        warningText(warning),
        inputField(warning.index, "amount"),
        acknowledge = riskCheck,
    )
    is BtcWarning.RiskUnchecked -> Warning(Danger.CAUTION, "bitcoin.risk-unchecked", warningText(warning))
    is BtcWarning.ExternalInputs -> Warning(Danger.CAUTION, "bitcoin.external-inputs", warningText(warning))
    is BtcWarning.UnknownChange -> Warning(Danger.CAUTION, "bitcoin.unknown-change", warningText(warning))
    is BtcWarning.LockTime -> Warning(Danger.CAUTION, "bitcoin.lock-time", warningText(warning))
    is BtcWarning.RelativeLock -> Warning(Danger.CAUTION, "bitcoin.relative-lock", warningText(warning))
    is BtcWarning.DustOutputs -> Warning(Danger.CAUTION, "bitcoin.dust", warningText(warning))
    is BtcWarning.HighFeeRate -> Warning(Danger.CAUTION, "bitcoin.high-fee-rate", warningText(warning))
    is BtcWarning.HighFeeShare -> Warning(Danger.CAUTION, "bitcoin.high-fee-share", warningText(warning))
    is BtcWarning.Cancel -> Warning(Danger.CAUTION, "bitcoin.cancel", warningText(warning))
}

/** The words a warning shows on the review and in its record. */
fun warningText(warning: BtcWarning): String = when (warning) {
    is BtcWarning.ExternalInputs -> "${warning.count} input(s) belong to another signer. Lensly does not sign them."
    is BtcWarning.UnverifiedAmounts ->
        "${warning.count} input amount(s) come from a witness UTXO only. They are not verified, so the fee is unknown until " +
            "they are confirmed."
    is BtcWarning.UnknownChange ->
        "${warning.count} output(s) name a key of this wallet but do not pay this account's change. Check where they go."
    is BtcWarning.HighFeeRate ->
        "The fee rate is ${tenthsText(warning.satPerVbTenths)} sat/vB, above your limit of " +
            "${warning.thresholdSatPerVb} sat/vB."
    is BtcWarning.HighFeeShare ->
        "The fee is ${tenthsText(warning.percentTenths)}% of the amount sent to others, above your limit " +
            "of ${warning.thresholdPercent}%."
    is BtcWarning.DustOutputs ->
        "${warning.count} output(s) pay less than $DUST_LIMIT_SATS sats, the dust limit. The network may not relay them."
    is BtcWarning.LockTime -> "The transaction cannot confirm before ${lockTimePoint(warning.lockTime)}."
    is BtcWarning.RelativeLock ->
        "This transaction has a relative lock: it cannot confirm until ${relativeLockText(warning.kind)} after the coin of input " +
            "${warning.input} confirmed."
    is BtcWarning.RiskMarkedInput ->
        "Input ${warning.index} (${outPointText(warning.outPoint)}) is marked as carrying an inscription or rune. Spending it may burn it."
    is BtcWarning.RiskUnchecked -> "Inputs were not checked for inscriptions or runes."
    // Word for word from the approved frame lensly-btc, and its singular form for one coin (#2807 plan, 2026-12-07).
    is BtcWarning.Cancel -> if (warning.coins == 1) {
        "Every output goes back to this wallet. This spends 1 coin: it can stop a pending send that spends it, but only if this one confirms first."
    } else {
        "Every output goes back to this wallet. This spends ${warning.coins} coins: it can stop a pending send that spends any of them, but only " +
            "if this one confirms first."
    }
}

/**
 * Tenths as the review writes them: 2001 is "200.1". Whole numbers only, so no decimal rounding happens here. Lensly's history prints a
 * recorded fee rate with it too, so the history shows the review's own text.
 */
fun tenthsText(tenths: Long): String = "${tenths / 10}.${tenths % 10}"

/** The point a locktime holds the transaction until: "block N" for a block height, else the UTC date and time of a Unix time. */
internal fun lockTimePoint(lockTime: Long): String =
    if (lockTime < LOCK_TIME_THRESHOLD) "block $lockTime" else LOCK_TIME_DATE.format(Instant.ofEpochSecond(lockTime))

/** A locktime as the Transaction section shows it: "None" for zero, otherwise its point with a capital first letter. */
internal fun lockTimeText(lockTime: Long): String =
    if (lockTime == 0L) "None" else lockTimePoint(lockTime).replaceFirstChar { it.uppercaseChar() }

/** An input's sequence, its replace-by-fee state and the relative lock it holds in a transaction of [version], for the input's row. */
internal fun sequenceText(sequence: Long, version: Long): String {
    val hex = "0x" + hex32Upper(sequence)
    val text = "$hex, replace-by-fee ${if (sequence < NO_RBF_SEQUENCE) "on" else "off"}"
    return relativeLock(version, sequence)?.let { "$text, relative lock ${relativeLockText(it)}" } ?: text
}

/**
 * The length of a relative lock: "N blocks", or a time in days, hours and minutes. A time is cut down to whole minutes, never rounded up, so
 * "cannot confirm until" stays true; a unit of 0 is left out, and a unit of 1 is singular.
 */
internal fun relativeLockText(lock: RelativeLock): String = when (lock) {
    is RelativeLock.Blocks -> countText(lock.blocks, "block")
    is RelativeLock.Time -> {
        val minutes = lock.seconds / 60
        listOf(minutes / (24 * 60) to "day", minutes / 60 % 24 to "hour", minutes % 60 to "minute")
            .filter { it.first > 0 }
            .joinToString(", ") { (count, unit) -> countText(count, unit) }
    }
}

private fun countText(count: Long, unit: String): String = if (count == 1L) "1 $unit" else "$count ${unit}s"

/** An amount in satoshis as BTC, with all eight decimal places. */
fun btcText(sats: Long): String = amount(sats).text()

/** An amount in BTC with no zeros at its end, for the summary sentence. Only the trailing zeros go, so the value stays exact. */
internal fun btcShort(sats: Long): String = btcText(sats).removeSuffix(" BTC").trimEnd('0').trimEnd('.') + " BTC"

private fun amount(sats: Long): DisplayValue.Amount = DisplayValue.Amount(BigInteger.valueOf(sats), SAT_DECIMALS, "BTC")

/** Sats the request sends to others: every output that is not the wallet's change. */
internal fun BtcReview.sentToOthersSats(): Long = outputs.filterNot { it.isOwnChange }.sumOf { it.amountSats }

/** Sats the request returns to this Account as change. */
internal fun BtcReview.changeBackSats(): Long = outputs.filter { it.isOwnChange }.sumOf { it.amountSats }

/** What leaves the wallet: the sats sent to others, plus the fee. Null while the fee is unknown. */
internal fun BtcReview.totalSats(): Long? = feeSats?.let { sentToOthersSats() + it }

/** Shown to the second: the signed locktime is exact, so a minute would hide part of it (#1863). */
private val LOCK_TIME_DATE: DateTimeFormatter =
    DateTimeFormatter.ofPattern("d MMM yyyy HH:mm:ss 'UTC'", Locale.ROOT).withZone(ZoneOffset.UTC)
