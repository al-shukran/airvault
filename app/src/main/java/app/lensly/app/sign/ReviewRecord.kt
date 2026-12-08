package app.lensly.app.sign

import app.airvault.chains.bitcoin.signer.BtcPsbt
import app.airvault.chains.bitcoin.signer.btcText
import app.airvault.core.model.Danger
import app.airvault.core.model.RecordRow
import app.airvault.core.model.Review
import app.airvault.core.model.text
import app.lensly.app.BitcoinReviewed
import app.lensly.core.wallet.toHex
import app.lensly.ui.flow.guardedDecode
import app.lensly.ui.sign.scriptTypeName
import java.security.MessageDigest

/** What a Review Record says was decided. */
enum class ReviewOutcome(val wire: Int) {
    /** A signature was made, and it was handed back to the online wallet. */
    SIGNED(0),

    /** Lensly refused the request, and the owner was shown why. */
    REFUSED(1),

    /** The owner left a reviewed request without signing it. */
    CANCELLED(2);

    companion object {
        /** The outcome stored as [wire] in a record. An unknown value is refused. */
        fun fromWire(wire: Int): ReviewOutcome = entries.firstOrNull { it.wire == wire }
            ?: throw IllegalArgumentException("Unknown review outcome.")
    }
}

/** What was reviewed. Typed data is a message too: it is signed as one, never sent as a transaction. */
enum class ReviewKind(val wire: Int) {
    TRANSACTION(0),
    MESSAGE(1),

    /** A Bitcoin PSBT. Its facts are in [ReviewRecord.bitcoin]. */
    BITCOIN_TRANSACTION(2);

    companion object {
        /** The kind stored as [wire] in a record. An unknown value is refused. */
        fun fromWire(wire: Int): ReviewKind = entries.firstOrNull { it.wire == wire }
            ?: throw IllegalArgumentException("Unknown review kind.")
    }
}

/** Whether a notice of a Bitcoin review only warns, or blocks the request. */
enum class NoticeLevel(val wire: Int) {
    /** A warning the owner read on the review. Signing was still allowed. */
    WARN(0),

    /** The reason the request was refused, after the review or before it. Nothing was signed. */
    BLOCK(1);

    companion object {
        /** The level stored as [wire] in a record. An unknown value is refused. */
        fun fromWire(wire: Int): NoticeLevel = entries.firstOrNull { it.wire == wire }
            ?: throw IllegalArgumentException("Unknown notice level.")
    }
}

/** One notice a Bitcoin review showed, with its words as shown. */
data class BitcoinRecordNotice(val level: NoticeLevel, val text: String)

/**
 * One output of a Bitcoin request, as the review showed it: [address] is the text of its Address row, and for an output with no address
 * [script] is the text of its Script row. Exactly one of them is set.
 */
data class BitcoinRecordOutput(val address: String?, val script: String?, val amountSats: Long, val isOwnChange: Boolean) {
    init {
        require((address == null) != (script == null)) { "A record output keeps its address or its script." }
    }
}

/** The most outputs a Bitcoin record keeps. A PSBT with more keeps its first outputs and counts the rest in [BitcoinRecordFacts.outputsNotKept]. */
const val MAX_RECORD_OUTPUTS = 200

/**
 * The most bytes of address and script text a Bitcoin record keeps for its outputs. A script can be far longer than an address, and the
 * whole record must fit one Review Record pool slot, so the record keeps its leading outputs up to this size.
 */
const val MAX_RECORD_OUTPUT_TEXT_BYTES = 32 * 1024

/**
 * The leading [outputs] a record keeps: as many as fit, at most [MAX_RECORD_OUTPUTS] and at most [MAX_RECORD_OUTPUT_TEXT_BYTES] of address and
 * script text.
 */
internal fun recordOutputsOf(outputs: List<BitcoinRecordOutput>): List<BitcoinRecordOutput> {
    var textBytes = 0
    val kept = ArrayList<BitcoinRecordOutput>()
    for (output in outputs) {
        textBytes += (output.address ?: output.script).orEmpty().toByteArray(Charsets.UTF_8).size
        if (kept.size == MAX_RECORD_OUTPUTS || textBytes > MAX_RECORD_OUTPUT_TEXT_BYTES) break
        kept += output
    }
    return kept
}

/**
 * What a Bitcoin review showed of its PSBT. A record of any other request has none. [scriptType] is the Script Type of the account, as
 * shown. [accountAddress] is that account's first receive address, which names the account the change went to without the seed. The fee is null while an input amount is unverified, and so is its rate. [feeRateTenths] is the rate in tenths of a sat/vB, the whole number the
 * review computed, so no floating-point value is on its path. [outputsNotKept] counts the outputs
 * that [outputs] leaves out (see [recordOutputsOf]).
 */
data class BitcoinRecordFacts(
    val scriptType: String,
    val accountAddress: String,
    val outputs: List<BitcoinRecordOutput>,
    val feeSats: Long?,
    val feeRateTenths: Long?,
    val notices: List<BitcoinRecordNotice>,
    val outputsNotKept: Int = 0,
)

/**
 * The device's own record of one review: what the owner was shown, what was decided, and when. It holds no key material. The
 * record is sealed under the wallet's Per-Wallet Key, and [dataHash] is the SHA-256 of the reviewed data.
 *
 * The facts are the ones the owner saw. A refusal before any review keeps what the request named: its network, its origin and the
 * reason. Every address is kept in full, and so is the text of a message or the decoded arguments of a call, in [params]. [fee]
 * and [params] are [RecordRow]s in the order they were shown, each with the kind the review gave it: address or text.
 */
data class ReviewRecord(
    val atMs: Long,
    val outcome: ReviewOutcome,
    val kind: ReviewKind,
    /** The network's name, or the unknown-chain name for a chain outside the registry. Null when the request named no chain. */
    val networkName: String?,
    /** The index of the account that signs, or null when no account was chosen. */
    val accountIndex: Int?,
    /** The full address of that account, or null when no account was chosen. */
    val address: String?,
    /** The function the review showed, such as transfer. Null before a review. */
    val function: String?,
    /** The recipient or spender, in full. Null when there is none. */
    val to: String?,
    /** The amount with its unit, as shown, such as "0.0100 MON". Null when there is none. */
    val amount: String?,
    /** The contract of the token that moves, in full. Null for a native transfer and for a message. */
    val tokenContract: String?,
    val fee: List<RecordRow>,
    /** The decoded arguments of a call, or the text of a message. */
    val params: List<RecordRow>,
    val origin: String?,
    /** The reason the request was refused. Null when it was not refused. */
    val refusal: String?,
    /** The SHA-256 of the reviewed data, in hex. */
    val dataHash: String,
    /**
     * The SHA-256 of the request's canonical bytes, in hex: its header and its body. Two records share it only when they are the same
     * request, so a refusal is kept once per request. Null for a record that was not made from a request.
     */
    val requestHash: String? = null,
    /** What a Bitcoin review showed of the PSBT. Null for every other record. */
    val bitcoin: BitcoinRecordFacts? = null,
    /** The checks the owner ticked before the signature, by label. Empty for every record that was not signed. */
    val acknowledged: List<String> = emptyList(),
    /**
     * The warnings the review showed, by level and message, whether or not the request was signed. A Bitcoin record keeps its notices
     * instead.
     */
    val warnings: List<Pair<Danger, String>> = emptyList(),
)

/**
 * What the Bitcoin review [reviewed] showed of its PSBT, as the record keeps it: the Script Type, each output, the fee and its rate, and a WARN
 * notice for each warning of [review], the review the owner read. Each output keeps the text of its Address row or its Script row in [review].
 */
fun bitcoinRecordFactsOf(reviewed: BitcoinReviewed, review: Review): BitcoinRecordFacts {
    val outputs = reviewed.review.outputs
    // The text of each row of the review, by the path of the signed value it shows: "bitcoin.output.<index>.address" or ".script".
    val shown = review.sections.flatMap { it.rows }.mapNotNull { row -> row.field?.let { it.value to row.value.text() } }.toMap()
    val kept = recordOutputsOf(
        outputs.map {
            BitcoinRecordOutput(shown["bitcoin.output.${it.index}.address"], shown["bitcoin.output.${it.index}.script"], it.amountSats, it.isOwnChange)
        },
    )
    return BitcoinRecordFacts(
        scriptType = scriptTypeName(reviewed.account.scriptType),
        accountAddress = reviewed.account.firstReceiveAddress,
        outputs = kept,
        feeSats = reviewed.review.feeSats,
        feeRateTenths = reviewed.review.feeRateTenths,
        notices = review.warnings.map { BitcoinRecordNotice(NoticeLevel.WARN, it.message) },
        outputsNotKept = outputs.size - kept.size,
    )
}

/**
 * The Review Record of the Bitcoin request [entry], written at [atMs]. The record keeps the account, its Script Type and network, each output, the
 * fee and its rate, and every notice the review showed. A refusal after the review adds its reason as a BLOCK notice. A refusal before any review
 * keeps only its reason, since no account was chosen.
 */
fun bitcoinReviewRecordOf(entry: AppReviewEntry, atMs: Long): ReviewRecord {
    val reviewed = entry.reviewed
    val facts = reviewed?.bitcoin
    val block = entry.refusal?.takeIf { entry.outcome == ReviewOutcome.REFUSED && reviewed != null }
    return ReviewRecord(
        atMs = atMs,
        outcome = entry.outcome,
        kind = ReviewKind.BITCOIN_TRANSACTION,
        networkName = reviewed?.review?.network?.name,
        accountIndex = reviewed?.accountIndex,
        address = null,
        function = null,
        to = null,
        amount = facts?.let(::bitcoinRecordAmountOf),
        tokenContract = null,
        fee = emptyList(),
        params = emptyList(),
        origin = null,
        refusal = entry.refusal,
        dataHash = bitcoinDataHash(guardedDecode(null) { BtcPsbt.requestPsbt(entry.request.body) } ?: entry.request.body),
        requestHash = requestHashOf(entry.request),
        bitcoin = facts?.let { shown -> shown.copy(notices = shown.notices + listOfNotNull(block?.let { BitcoinRecordNotice(NoticeLevel.BLOCK, it) })) },
        // The checks the owner ticked: on a signed request, the approval's checks, which are the review's checkLabels.
        acknowledged = entry.acknowledged,
    )
}

/**
 * The Amount a Bitcoin record shows: the sum of its outputs that are not change. A record that leaves outputs out shows no sum, since the sum of
 * the kept outputs would be short; it says how many outputs it does not keep.
 */
internal fun bitcoinRecordAmountOf(facts: BitcoinRecordFacts): String = when (val left = facts.outputsNotKept) {
    0 -> btcText(facts.outputs.filterNot { it.isOwnChange }.sumOf { it.amountSats })
    1 -> "Incomplete: 1 output not kept"
    else -> "Incomplete: $left outputs not kept"
}

/** The SHA-256 of the PSBT bytes [psbt], in hex. */
fun bitcoinDataHash(psbt: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(psbt).toHex()
