package app.lensly.core.algorand

import app.airvault.chains.algorand.AlgoTxn
import app.airvault.chains.algorand.AssetTransfer
import app.airvault.chains.algorand.Payment
import app.airvault.chains.algorand.signer.AlgorandRequestCheck
import app.airvault.chains.algorand.signer.AlgoTxnDecoder
import app.airvault.chains.algorand.signer.toReview
import app.airvault.core.model.FieldPath
import app.airvault.core.model.Review
import org.junit.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * FS-656 property 1 for Algorand: the bytes that get signed are rebuilt from the fields the review accounts for (its rows and its
 * exclusions), and nothing else. The values come from the decoded transaction, and the encoder is [AlgoTxnEncoder]. The corpus is the
 * py-algorand-sdk vectors, which the review and the signer both read.
 */
class AlgoSignedBytesFromReviewTest {

    @Test
    fun everyReviewedFixtureIsRebuiltFromItsReviewedFields() {
        val fixtures = AlgoTxnVectors.valid().map { it.name to it.raw } + AlgoReviewCorpus.constructed()
        val rebuilt = HashSet<String>()
        for ((name, raw) in fixtures) {
            val txn = AlgoTxnDecoder.decode(raw)
            val result = AlgorandRequestCheck.checkSigner(raw, 0, txn.sender)
            if (result is AlgorandRequestCheck.Result.Refused) {
                assertEquals(AlgoReviewCorpus.refused[name], result.reason, "$name is refused by the review for another reason")
                continue
            }
            val review = (result as AlgorandRequestCheck.Result.Ok).review.toReview()
            val covered = review.coveredFields()
            val carried = carriedFields(txn)
            assertEquals(carried.keys, review.coverage.decoded, "$name: the decoded set is not the fields the signed bytes carry")
            assertEquals(emptySet(), carried.keys - covered, "$name: signed fields that no row shows and no exclusion names")
            assertContentEquals(raw, rebuild(carried.filterKeys { it in covered }), "$name: rebuilt bytes differ")
            rebuilt += name
        }
        assertEquals(fixtures.map { it.first }.toSet() - AlgoReviewCorpus.refused.keys, rebuilt)
    }

    /** The check has teeth: a signed field the review leaves out is named, and its bytes cannot be rebuilt. */
    @Test
    fun aSignedFieldTheReviewLeavesOutIsNamedAndNotRebuilt() {
        val vector = AlgoTxnVectors.valid().single { it.name == "pay_note_close" }
        val txn = AlgoTxnDecoder.decode(vector.raw)
        val review = (AlgorandRequestCheck.checkSigner(vector.raw, 0, txn.sender) as AlgorandRequestCheck.Result.Ok).review.toReview()
        val covered = review.coveredFields() - FieldPath("algorand.note")
        val carried = carriedFields(txn)
        assertEquals(setOf(FieldPath("algorand.note")), carried.keys - covered)
        assertTrue(!rebuild(carried.filterKeys { it in covered }).contentEquals(vector.raw))
    }

    /** Every path a row shows or an exclusion names. The fields of a row with no value still count as shown. */
    private fun Review.coveredFields(): Set<FieldPath> =
        (facts + sections.flatMap { it.rows } + listOfNotNull(network.row)).mapNotNullTo(HashSet()) { it.field } + coverage.excluded.keys

    /**
     * The fields the signed bytes carry, by path, with their values. The canonical encoding writes a field only when it is not zero or
     * empty, so a zero or empty field is not carried: no genesis ID, and a receiver that is the zero address, are not carried either. The
     * values come from the decoded transaction, not from the review.
     */
    private fun carriedFields(txn: AlgoTxn): Map<FieldPath, Any> = buildMap {
        put(FieldPath("algorand.type"), if (txn is Payment) "pay" else "axfer")
        put(FieldPath("algorand.sender"), txn.sender)
        if (txn.genesisId.isNotEmpty()) put(FieldPath("algorand.genesisId"), txn.genesisId)
        put(FieldPath("algorand.genesisHash"), txn.genesisHash)
        if (txn.fee != 0UL) put(FieldPath("algorand.fee"), txn.fee)
        if (txn.firstValid != 0UL) put(FieldPath("algorand.firstValid"), txn.firstValid)
        if (txn.lastValid != 0UL) put(FieldPath("algorand.lastValid"), txn.lastValid)
        if (txn.note.isNotEmpty()) put(FieldPath("algorand.note"), txn.note)
        txn.lease?.let { put(FieldPath("algorand.lease"), it) }
        txn.group?.let { put(FieldPath("algorand.group"), it) }
        txn.rekeyTo?.let { put(FieldPath("algorand.rekeyTo"), it) }
        when (txn) {
            is Payment -> {
                if (!txn.receiver.isZeroAddress()) put(FieldPath("algorand.receiver"), txn.receiver)
                if (txn.amount != 0UL) put(FieldPath("algorand.amount"), txn.amount)
                txn.closeTo?.let { put(FieldPath("algorand.closeTo"), it) }
            }
            is AssetTransfer -> {
                put(FieldPath("algorand.assetId"), txn.assetId)
                if (!txn.receiver.isZeroAddress()) put(FieldPath("algorand.receiver"), txn.receiver)
                if (txn.amount != 0UL) put(FieldPath("algorand.amount"), txn.amount)
                txn.closeTo?.let { put(FieldPath("algorand.closeTo"), it) }
                txn.assetSender?.let { put(FieldPath("algorand.assetSender"), it) }
            }
        }
    }

    private fun ByteArray.isZeroAddress(): Boolean = all { it == 0.toByte() }

    /**
     * The transaction the values describe, encoded by [AlgoTxnEncoder]. A field that the encoding needs and the values lack fails here,
     * with its path named. A field the encoding leaves out when zero or empty is filled with that zero or empty value only.
     */
    private fun rebuild(values: Map<FieldPath, Any>): ByteArray {
        fun value(path: String): Any? = values[FieldPath(path)]
        fun required(path: String): Any = checkNotNull(value(path)) { "signed field $path is not among the reviewed fields" }
        fun bytes(path: String): ByteArray? = value(path) as ByteArray?
        fun number(path: String): ULong = value(path) as ULong? ?: 0UL
        return when (required("algorand.type")) {
            "pay" -> AlgoTxnEncoder.encodePayment(
                Payment(
                    sender = required("algorand.sender") as ByteArray,
                    fee = number("algorand.fee"),
                    firstValid = number("algorand.firstValid"),
                    lastValid = number("algorand.lastValid"),
                    genesisId = value("algorand.genesisId") as String? ?: "",
                    genesisHash = required("algorand.genesisHash") as ByteArray,
                    note = bytes("algorand.note") ?: ByteArray(0),
                    lease = bytes("algorand.lease"),
                    group = bytes("algorand.group"),
                    rekeyTo = bytes("algorand.rekeyTo"),
                    receiver = bytes("algorand.receiver") ?: ByteArray(32),
                    amount = number("algorand.amount"),
                    closeTo = bytes("algorand.closeTo"),
                ),
            )
            else -> AlgoTxnEncoder.encodeAssetTransfer(
                AssetTransfer(
                    sender = required("algorand.sender") as ByteArray,
                    fee = number("algorand.fee"),
                    firstValid = number("algorand.firstValid"),
                    lastValid = number("algorand.lastValid"),
                    genesisId = value("algorand.genesisId") as String? ?: "",
                    genesisHash = required("algorand.genesisHash") as ByteArray,
                    note = bytes("algorand.note") ?: ByteArray(0),
                    lease = bytes("algorand.lease"),
                    group = bytes("algorand.group"),
                    rekeyTo = bytes("algorand.rekeyTo"),
                    assetId = required("algorand.assetId") as ULong,
                    amount = number("algorand.amount"),
                    receiver = bytes("algorand.receiver") ?: ByteArray(32),
                    closeTo = bytes("algorand.closeTo"),
                    assetSender = bytes("algorand.assetSender"),
                ),
            )
        }
    }
}
