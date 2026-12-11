package app.lensly.app.sign

import app.airvault.chains.algorand.AlgoSignRequest
import app.airvault.chains.algorand.algorandManifest
import app.airvault.chains.bitcoin.bitcoinManifest
import app.airvault.chains.bitcoin.signer.BtcPsbt
import app.airvault.chains.evm.evmManifest
import app.airvault.chains.evm.signer.EvmRequestBody
import app.airvault.chains.solana.signer.SolSignRequest
import app.airvault.chains.solana.solanaManifest
import app.airvault.core.islands.RequestAcceptance
import app.airvault.core.model.ChainId
import app.airvault.core.model.FieldPath
import app.airvault.core.model.RecordRow
import app.airvault.core.model.ReviewRow
import app.airvault.core.model.SummaryPart
import app.airvault.core.model.recordFacts
import app.airvault.core.model.text
import app.airvault.core.model.Review as CoreReview
import app.airvault.core.signer.AppRequest
import app.airvault.core.signer.RequestKind
import app.airvault.core.signer.canonicalBytes
import app.lensly.app.AddressNotes
import app.lensly.app.ReviewRecordCodec
import app.lensly.app.SigningAccount
import app.lensly.app.addressesIn
import app.lensly.core.vault.REVIEW_RECORD_MAX_BYTES
import app.lensly.core.wallet.toHex
import app.lensly.ui.flow.guardedDecode
import java.security.MessageDigest

/**
 * The review of a request of an installed chain app, as the one sign flow holds it: the review the owner reads, the account that signs, and
 * the addresses the review names. The app builds it from the request it parsed.
 */
sealed interface AppPrepared {
    /**
     * The request names an account of the wallet and passed every rule. [request] is the parsed request, which the app signs. [accountIndex] is
     * the account that signs, or null for a key that is no account's, such as a BIP44 address key. [signer] is its name and address, and
     * [counterparties] the addresses the review names, looked up on [addressChain]. [acceptance] is the island's acceptance of [request].
     * [addressBookUnread] is set when the Address Book could not be read, so [addressNotes] were not checked for a lookalike (#3533).
     */
    data class Ready(
        val walletId: String,
        val request: AppRequest,
        val review: CoreReview,
        val accountIndex: Int?,
        val signer: SigningAccount,
        val addressChain: ChainId,
        val counterparties: List<String>,
        val addressNotes: Map<String, AddressNotes>,
        val acceptance: RequestAcceptance,
        /** What the review of a Bitcoin request showed of its PSBT, which its Review Record keeps. Null for every other app. */
        val bitcoin: BitcoinRecordFacts? = null,
        /** Whether the request asks to sign a cancel of its send too (#2806), which [review] shows, so one hold signs both. */
        val signsCancel: Boolean = false,
        val addressBookUnread: Boolean = false,
    ) : AppPrepared

    /**
     * The request cannot be signed. [reason] says why, in plain words. Nothing is signed for it. [rows] are set when the request is a contract call
     * Lensly cannot decode, so the refusal can show all of it.
     */
    data class Refused(val reason: String, val rows: List<ReviewRow> = emptyList()) : AppPrepared
}

/** The addresses the rows of [review] show, each one looked up in the Address Book. */
fun counterpartiesOf(review: CoreReview): List<String> = addressesIn(review.sections.flatMap { it.rows }.map { it.value.text() })

/**
 * What the one sign flow showed and decided for one request of an installed chain app, of wallet [walletId]. [reviewed] is the review the owner
 * saw, when the request got one. [acknowledged] are the checks the owner ticked before the signature. [refusal] is the reason, for a refusal.
 */
class AppReviewEntry(
    val walletId: String,
    val outcome: ReviewOutcome,
    val request: AppRequest,
    val reviewed: AppPrepared.Ready?,
    val acknowledged: List<String>,
    val refusal: String?,
)

/** The field of the function an EVM review names for the whole call. A call inside a batch names its own field, which the record keeps as a row. */
private val FUNCTION_FIELD = FieldPath("evm.data.function")

/**
 * The most rows a Review Record keeps. The history holds at most 256 rows, so a longer review keeps its first rows and a note of how many it
 * left out. Every chain app's record is bounded the same way.
 */
private const val MAX_RECORD_ROWS = 200

/**
 * The Review Record of [entry], written at [atMs] (spec 8.6). Its facts are the review's [recordFacts]: the network, the rows the owner read,
 * and the checks ticked. [origin] is the origin the request names, [dataHash] the hash of its data, and [displayName] the name of its chain app,
 * which names the network of a request refused before any review. A signed record's function is the one the review named for the call (#3523):
 * the record keeps it as its own field, in place of that very row, so History can name the call. A call the review named no function for keeps
 * none, and so does a refusal, which History names by its reason (#3535). A signed record of a review whose summary is one send keeps that
 * send's amount with its unit, as the summary wrote it, and its recipient when the review showed it as an address, so History shows them
 * (#3536). Any other record keeps neither: a field the review did not state is left out, never worked out from the rows.
 */
fun appReviewRecordOf(entry: AppReviewEntry, atMs: Long, origin: String?, dataHash: String, displayName: String): ReviewRecord {
    val reviewed = entry.reviewed
    val review = reviewed?.review
    val functionRow = review?.takeIf { entry.outcome == ReviewOutcome.SIGNED }
        ?.let { (it.facts + it.sections.flatMap { section -> section.rows }).firstOrNull { row -> row.field == FUNCTION_FIELD && row.value != null } }
    val facts = review?.withoutRow(functionRow)?.recordFacts(entry.acknowledged)
    val send = review?.takeIf { entry.outcome == ReviewOutcome.SIGNED }?.summary?.singleOrNull() as? SummaryPart.Send
    val record = ReviewRecord(
        atMs = atMs,
        outcome = entry.outcome,
        kind = kindOf(entry.request.header.kind),
        networkName = facts?.network?.name ?: displayName,
        accountIndex = reviewed?.accountIndex,
        address = reviewed?.signer?.address,
        function = functionRow?.value?.text(),
        // A Solana account from a lookup table is shown as text, not as an address, so it is no recipient the record can name.
        to = send?.to?.takeIf { it in facts?.addresses.orEmpty() },
        amount = send?.let { "${it.amount} ${it.asset}" },
        tokenContract = null,
        fee = emptyList(),
        params = keptRows(facts?.let { it.facts + it.rows }.orEmpty()),
        origin = origin,
        refusal = entry.refusal,
        dataHash = dataHash,
        requestHash = requestHashOf(entry.request),
        acknowledged = entry.acknowledged,
        warnings = facts?.warnings.orEmpty(),
    )
    return fittedToSlot(record)
}

/** This review without [row], the very row object it holds, so the record keeps no second copy of a fact it keeps as a field. */
private fun CoreReview.withoutRow(row: ReviewRow?): CoreReview =
    if (row == null) {
        this
    } else {
        copy(facts = facts.filterNot { it === row }, sections = sections.map { section -> section.copy(rows = section.rows.filterNot { it === row }) })
    }

/**
 * [record] as it fits one Review Record pool slot. A record that fits is kept as it is. Otherwise its rows keep their text in order until the
 * slot is full, and a label or value that would pass it is cut between characters, with the bytes left out counted ("... N more bytes"). The
 * review the owner read still showed the text whole; only the record keeps it cut.
 */
private fun fittedToSlot(record: ReviewRecord): ReviewRecord {
    if (ReviewRecordCodec.encode(record).size <= REVIEW_RECORD_MAX_BYTES) return record
    // The bytes of the record with every row empty: its other fields, the length of each label and text, and each address flag.
    val frame = ReviewRecordCodec.encode(record.copy(params = record.params.map { it.copy(label = "", text = "") })).size
    var left = REVIEW_RECORD_MAX_BYTES - frame - CUT_RESERVE_BYTES * 2 * record.params.size
    val params = record.params.map { row ->
        val label = cutTo(row.label, left).also { left -= utf8Size(it) }
        val text = cutTo(row.text, left).also { left -= utf8Size(it) }
        // A cut text is no longer an address: kept as text, it is never listed or shown as one.
        RecordRow(label, text, isAddress = row.isAddress && text == row.text)
    }
    return record.copy(params = params)
}

/**
 * The most bytes the cut form adds to a cut text: "... " and " more bytes" around a count of at most ten digits. Each label and value has
 * this much set aside, so the cut form of every row still fits the slot.
 */
private const val CUT_RESERVE_BYTES = 32

/** [text] whole when its UTF-8 bytes fit [limit], otherwise its first bytes up to [limit], cut between characters, and the count of the rest. */
private fun cutTo(text: String, limit: Int): String {
    val bytes = text.toByteArray(Charsets.UTF_8)
    if (bytes.size <= limit) return text
    var cut = limit.coerceAtLeast(0)
    while (cut > 0 && (bytes[cut].toInt() and 0xC0) == 0x80) cut-- // a continuation byte: the cut would split a character
    return String(bytes, 0, cut, Charsets.UTF_8) + "... ${bytes.size - cut} more bytes"
}

private fun utf8Size(text: String): Int = text.toByteArray(Charsets.UTF_8).size

/**
 * The origin a request names, and the SHA-256 of the data it asks to sign, as its chain app reads them (spec 8.6). For Algorand that data is the
 * transaction the review decoded. The signature also covers the "TX" tag that go-algorand puts before those bytes. The record does not hash the
 * tag, so its hash is of the transaction the owner was shown. For Ethereum it is the signed data.
 */
internal fun appRequestFactsOf(request: AppRequest): Pair<String?, String> = when (request.header.app) {
    algorandManifest.id -> when (val decoded = guardedDecode(null) { AlgoSignRequest.decode(request.body) }) {
        is AlgoSignRequest.Result.Ok -> decoded.request.origin to sha256Hex(decoded.request.signData)
        is AlgoSignRequest.Result.Rejected, null -> null to sha256Hex(request.body)
    }
    solanaManifest.id -> when (val decoded = guardedDecode(null) { SolSignRequest.decode(request.body) }) {
        is SolSignRequest.Result.Ok -> decoded.request.origin to sha256Hex(decoded.request.signData)
        is SolSignRequest.Result.Rejected, null -> null to sha256Hex(request.body)
    }
    evmManifest.id -> evmFactsOf(request)
    bitcoinManifest.id -> null to sha256Hex(guardedDecode(null) { BtcPsbt.requestPsbt(request.body) } ?: request.body)
    else -> null to sha256Hex(request.body)
}

/** The origin an Ethereum request names, and the SHA-256 of its signed data. A body that does not decode keeps the hash of the body. */
private fun evmFactsOf(request: AppRequest): Pair<String?, String> {
    val parsed = guardedDecode(null) { EvmRequestBody.decode(request.body) } ?: return null to sha256Hex(request.body)
    return parsed.request.origin to sha256Hex(parsed.request.signData)
}

private fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).toHex()

/** The SHA-256 of the request's canonical bytes, in hex (see [ReviewRecord.requestHash]). */
internal fun requestHashOf(request: AppRequest): String = sha256Hex(request.canonicalBytes())

/**
 * The rows a record keeps: the facts, such as the network's cluster and the fees, then the rows the owner read. All of them up to
 * [MAX_RECORD_ROWS]; otherwise the first rows and a note of how many were left out.
 */
private fun keptRows(rows: List<RecordRow>): List<RecordRow> =
    if (rows.size > MAX_RECORD_ROWS) {
        rows.take(MAX_RECORD_ROWS - 1) + RecordRow("More", "${rows.size - MAX_RECORD_ROWS + 1} rows not kept", isAddress = false)
    } else {
        rows
    }

private fun kindOf(kind: RequestKind): ReviewKind = when (kind) {
    RequestKind.TRANSACTION -> ReviewKind.TRANSACTION
    RequestKind.MESSAGE, RequestKind.TYPED_DATA -> ReviewKind.MESSAGE
}
