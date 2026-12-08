package app.lensly.app

import app.airvault.core.model.Danger
import app.airvault.core.model.RecordRow
import app.lensly.app.sign.BitcoinRecordFacts
import app.lensly.app.sign.BitcoinRecordNotice
import app.lensly.app.sign.BitcoinRecordOutput
import app.lensly.app.sign.NoticeLevel
import app.lensly.app.sign.ReviewKind
import app.lensly.app.sign.ReviewOutcome
import app.lensly.app.sign.ReviewRecord
import app.lensly.core.vault.REVIEW_RECORD_PREFIX
import app.lensly.core.vault.VaultSession
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.util.UUID

/** One Review Record with the wallet it belongs to. */
data class WalletReviewRecord(val walletId: String, val record: ReviewRecord)

/** The refusal records a wallet keeps. A refusal past this many replaces the oldest refusal; signed and cancelled records are never replaced. */
private const val MAX_REFUSALS = 50

/**
 * The Review Records of the wallets that an open [VaultSession] holds. Each record is one slot in the shared Review Record pool,
 * sealed under the wallet's Per-Wallet Key. So Delete Wallet and Wipe overwrite it with the wallet, and a session reads only
 * the records of its own wallets. The record's name is a random id, so the name shows neither the time nor the content.
 */
class ReviewHistory(private val session: VaultSession) {

    /**
     * Stores [record] as a Review Record of wallet [walletId]. A refusal is not stored again when the wallet already holds a refusal of the
     * same request, which is the same [ReviewRecord.requestHash]. When the wallet holds [MAX_REFUSALS] refusals, a new one replaces the oldest.
     */
    fun append(walletId: String, record: ReviewRecord) {
        val bytes = ReviewRecordCodec.encode(record)
        try {
            if (record.outcome != ReviewOutcome.REFUSED) {
                session.putReview(walletId, newName(), bytes)
                return
            }
            val refusals = refusalsOf(walletId)
            val request = record.requestHash
            if (request != null && refusals.any { (_, kept) -> kept.requestHash == request }) return
            val name = if (refusals.size < MAX_REFUSALS) newName() else refusals.minBy { (_, kept) -> kept.atMs }.first
            session.putReview(walletId, name, bytes)
        } finally {
            bytes.fill(0)
        }
    }

    private fun newName(): String = REVIEW_RECORD_PREFIX + UUID.randomUUID()

    /** The refusal records of wallet [walletId] with their pool names. A record that cannot be read is left out. */
    private fun refusalsOf(walletId: String): List<Pair<String, ReviewRecord>> = session.reviewRecords(walletId)
        .mapNotNull { (name, bytes) -> decodeOrNull(bytes)?.let { name to it } }
        .filter { (_, kept) -> kept.outcome == ReviewOutcome.REFUSED }

    /**
     * The Review Records of wallet [walletId], newest first. A record that cannot be read is left out. A wallet this session cannot
     * open has none.
     */
    fun list(walletId: String): List<ReviewRecord> = session.reviewRecords(walletId)
        .mapNotNull { (_, bytes) -> decodeOrNull(bytes) }
        .sortedByDescending { it.atMs }

    /**
     * The Review Records of every wallet this session holds, newest first, each with the wallet it belongs to. It reads each wallet
     * the same way [list] does. A session holds only the wallets its key owns, so it lists only their records.
     */
    fun listAll(): List<WalletReviewRecord> = session.listWallets()
        .flatMap { walletId -> list(walletId).map { record -> WalletReviewRecord(walletId, record) } }
        .sortedByDescending { it.record.atMs }

    /** The record in [bytes], or null if it cannot be read. Zeroes [bytes]. */
    private fun decodeOrNull(bytes: ByteArray): ReviewRecord? = try {
        ReviewRecordCodec.decode(bytes)
    } catch (e: IOException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    } finally {
        bytes.fill(0)
    }
}

/**
 * The binary layout of a Review Record, written the way [WalletRecords] writes its records: a version byte, then each field in
 * order. Text is a length and its UTF-8 bytes, so a long message fits, which DataOutputStream.writeUTF refuses past 64 KiB. Each
 * optional field is a flag, then its value when the flag is set. A row is its label, its text and its address flag. The Bitcoin facts come after the data hash, then the checks ticked and the
 * warnings shown.
 */
internal object ReviewRecordCodec {
    private const val VERSION = 11
    private const val MAX_TEXT_BYTES = 1 shl 20
    private const val MAX_ROWS = 256
    private const val MAX_OUTPUTS = 4096
    private const val MAX_NOTICES = 256
    private const val MAX_CHECKS = 256
    private const val MAX_WARNINGS = 256

    fun encode(record: ReviewRecord): ByteArray = WalletRecords.writeBytes { out ->
        out.writeByte(VERSION)
        out.writeByte(record.outcome.wire)
        out.writeByte(record.kind.wire)
        out.writeLong(record.atMs)
        out.writeOptional(record.networkName) { writeText(it) }
        out.writeOptional(record.accountIndex) { writeInt(it) }
        out.writeOptional(record.address) { writeText(it) }
        out.writeOptional(record.function) { writeText(it) }
        out.writeOptional(record.to) { writeText(it) }
        out.writeOptional(record.amount) { writeText(it) }
        out.writeOptional(record.tokenContract) { writeText(it) }
        out.writeRows(record.fee)
        out.writeRows(record.params)
        out.writeOptional(record.origin) { writeText(it) }
        out.writeOptional(record.refusal) { writeText(it) }
        out.writeText(record.dataHash)
        out.writeOptional(record.requestHash) { writeText(it) }
        out.writeOptional(record.bitcoin) { writeBitcoin(it) }
        out.writeTexts(record.acknowledged)
        out.writeWarnings(record.warnings)
    }

    fun decode(bytes: ByteArray): ReviewRecord = WalletRecords.readBytes(bytes) { input ->
        val version = input.readUnsignedByte()
        require(version == VERSION) { "Unknown record version $version." }
        val outcome = ReviewOutcome.fromWire(input.readUnsignedByte())
        val kind = ReviewKind.fromWire(input.readUnsignedByte())
        val atMs = input.readLong()
        val networkName = input.readOptional { readText() }
        val accountIndex = input.readOptional { readInt() }
        val address = input.readOptional { readText() }
        val function = input.readOptional { readText() }
        val to = input.readOptional { readText() }
        val amount = input.readOptional { readText() }
        val tokenContract = input.readOptional { readText() }
        val fee = input.readRows()
        val params = input.readRows()
        val origin = input.readOptional { readText() }
        val refusal = input.readOptional { readText() }
        val dataHash = input.readText()
        val requestHash = input.readOptional { readText() }
        val bitcoin = input.readOptional { readBitcoin() }
        val acknowledged = input.readTexts()
        val warnings = input.readWarnings()
        ReviewRecord(
            atMs = atMs,
            outcome = outcome,
            kind = kind,
            networkName = networkName,
            accountIndex = accountIndex,
            address = address,
            function = function,
            to = to,
            amount = amount,
            tokenContract = tokenContract,
            fee = fee,
            params = params,
            origin = origin,
            refusal = refusal,
            dataHash = dataHash,
            requestHash = requestHash,
            bitcoin = bitcoin,
            acknowledged = acknowledged,
            warnings = warnings,
        )
    }

    private inline fun <T : Any> DataOutputStream.writeOptional(value: T?, writeValue: DataOutputStream.(T) -> Unit) {
        writeBoolean(value != null)
        if (value != null) this.writeValue(value)
    }

    private inline fun <T> DataInputStream.readOptional(readValue: DataInputStream.() -> T): T? =
        if (readBoolean()) this.readValue() else null

    private fun DataOutputStream.writeText(text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        writeInt(bytes.size)
        write(bytes)
    }

    private fun DataInputStream.readText(): String {
        val size = readInt()
        require(size in 0..MAX_TEXT_BYTES) { "Text is out of range." }
        return String(ByteArray(size).also { readFully(it) }, Charsets.UTF_8)
    }

    private fun DataOutputStream.writeBitcoin(facts: BitcoinRecordFacts) {
        writeText(facts.scriptType)
        writeText(facts.accountAddress)
        writeInt(facts.outputs.size)
        facts.outputs.forEach { output ->
            writeOptional(output.address) { writeText(it) }
            writeOptional(output.script) { writeText(it) }
            writeLong(output.amountSats)
            writeBoolean(output.isOwnChange)
        }
        writeInt(facts.outputsNotKept)
        writeOptional(facts.feeSats) { writeLong(it) }
        writeOptional(facts.feeRateTenths) { writeLong(it) }
        writeInt(facts.notices.size)
        facts.notices.forEach { notice ->
            writeByte(notice.level.wire)
            writeText(notice.text)
        }
    }

    private fun DataInputStream.readBitcoin(): BitcoinRecordFacts {
        val scriptType = readText()
        val accountAddress = readText()
        val outputCount = readInt()
        require(outputCount in 0..MAX_OUTPUTS) { "Too many outputs." }
        val outputs = List(outputCount) {
            BitcoinRecordOutput(
                address = readOptional { readText() },
                script = readOptional { readText() },
                amountSats = readLong(),
                isOwnChange = readBoolean(),
            )
        }
        val outputsNotKept = readInt()
        require(outputsNotKept in 0..MAX_OUTPUTS) { "Too many outputs." }
        val feeSats = readOptional { readLong() }
        val feeRateTenths = readOptional { readLong() }
        val noticeCount = readInt()
        require(noticeCount in 0..MAX_NOTICES) { "Too many notices." }
        val notices = List(noticeCount) {
            BitcoinRecordNotice(level = NoticeLevel.fromWire(readUnsignedByte()), text = readText())
        }
        return BitcoinRecordFacts(scriptType, accountAddress, outputs, feeSats, feeRateTenths, notices, outputsNotKept)
    }

    private fun DataOutputStream.writeRows(rows: List<RecordRow>) {
        writeInt(rows.size)
        rows.forEach { row ->
            writeText(row.label)
            writeText(row.text)
            writeBoolean(row.isAddress)
        }
    }

    private fun DataInputStream.readRows(): List<RecordRow> {
        val count = readInt()
        require(count in 0..MAX_ROWS) { "Too many rows." }
        return List(count) { RecordRow(label = readText(), text = readText(), isAddress = readBoolean()) }
    }

    private fun DataOutputStream.writeTexts(texts: List<String>) {
        writeInt(texts.size)
        texts.forEach { writeText(it) }
    }

    private fun DataInputStream.readTexts(): List<String> {
        val count = readInt()
        require(count in 0..MAX_CHECKS) { "Too many checks." }
        return List(count) { readText() }
    }

    private fun DataOutputStream.writeWarnings(warnings: List<Pair<Danger, String>>) {
        writeInt(warnings.size)
        warnings.forEach { (level, message) ->
            writeText(level.name)
            writeText(message)
        }
    }

    private fun DataInputStream.readWarnings(): List<Pair<Danger, String>> {
        val count = readInt()
        require(count in 0..MAX_WARNINGS) { "Too many warnings." }
        // An unknown level name fails here, and the record is left out of the history like any other unreadable record.
        return List(count) { Danger.valueOf(readText()) to readText() }
    }
}
