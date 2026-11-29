package app.lensly.core.algorand

import app.airvault.chains.algorand.AlgoTxn
import app.airvault.chains.algorand.AlgorandNetwork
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
    private val sender = ByteArray(32) { 7 }
    private val receiver = ByteArray(32) { 9 }
    private val network = AlgorandNetwork.TESTNET

    /** The fixtures the review refuses before any review exists, with the reason it gives. Nothing is signed from them. */
    private val refused = mapOf(
        "pay_rekey" to AlgorandRequestCheck.REKEY_REFUSED,
        "axfer_rekey" to AlgorandRequestCheck.REKEY_REFUSED,
        "axfer_full_16_keys" to AlgorandRequestCheck.REKEY_REFUSED,
        "axfer_clawback" to AlgorandRequestCheck.CLAWBACK_REFUSED,
    )

    /**
     * Transactions the review tests build that no reviewed vector carries: a payment with a lease and a group, and an opt-in with both. The
     * production encoder writes them, so their bytes are what the signer would sign.
     */
    private fun constructed(): List<Pair<String, ByteArray>> = listOf(
        "a payment with a lease, a group, a note and a close-to" to AlgoTxnEncoder.encodePayment(
            Payment(
                sender = sender,
                fee = 1_000UL,
                firstValid = 100UL,
                lastValid = 200UL,
                genesisId = network.genesisId,
                genesisHash = network.genesisHash,
                note = byteArrayOf(0x68, 0x69),
                lease = ByteArray(32) { 1 },
                group = ByteArray(32) { 2 },
                rekeyTo = null,
                receiver = receiver,
                amount = 1_500_000UL,
                closeTo = ByteArray(32) { 5 },
            ),
        ),
        "an opt-in with a lease and a group" to AlgoTxnEncoder.encodeAssetTransfer(
            AssetTransfer(
                sender = sender,
                fee = 1_000UL,
                firstValid = 100UL,
                lastValid = 200UL,
                genesisId = network.genesisId,
                genesisHash = network.genesisHash,
                note = ByteArray(0),
                lease = ByteArray(32) { 1 },
                group = ByteArray(32) { 2 },
                rekeyTo = null,
                assetId = 31_566_704UL,
                amount = 0UL,
                receiver = sender,
                closeTo = null,
                assetSender = null,
            ),
        ),
    )

    @Test
    fun everyReviewedFixtureIsRebuiltFromItsReviewedFields() {
        val fixtures = AlgoTxnVectors.valid().map { it.name to it.raw } + constructed()
        val rebuilt = HashSet<String>()
        for ((name, raw) in fixtures) {
            val txn = AlgoTxnDecoder.decode(raw)
            val result = AlgorandRequestCheck.checkSigner(raw, 0, txn.sender)
            if (result is AlgorandRequestCheck.Result.Refused) {
                assertEquals(refused[name], result.reason, "$name is refused by the review for another reason")
                continue
            }
            val covered = (result as AlgorandRequestCheck.Result.Ok).review.toReview().coveredFields()
            val carried = carriedFields(txn)
            assertEquals(emptySet(), carried.keys - covered, "$name: signed fields that no row shows and no exclusion names")
            assertContentEquals(raw, rebuild(carried.filterKeys { it in covered }), "$name: rebuilt bytes differ")
            rebuilt += name
        }
        assertEquals(fixtures.map { it.first }.toSet() - refused.keys, rebuilt)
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
     * empty, so a zero or empty field is not carried. The values come from the decoded transaction, not from the review.
     */
    private fun carriedFields(txn: AlgoTxn): Map<FieldPath, Any> = buildMap {
        put(FieldPath("algorand.type"), if (txn is Payment) "pay" else "axfer")
        put(FieldPath("algorand.sender"), txn.sender)
        put(FieldPath("algorand.genesisId"), txn.genesisId)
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
                put(FieldPath("algorand.receiver"), txn.receiver)
                if (txn.amount != 0UL) put(FieldPath("algorand.amount"), txn.amount)
                txn.closeTo?.let { put(FieldPath("algorand.closeTo"), it) }
            }
            is AssetTransfer -> {
                put(FieldPath("algorand.assetId"), txn.assetId)
                put(FieldPath("algorand.receiver"), txn.receiver)
                if (txn.amount != 0UL) put(FieldPath("algorand.amount"), txn.amount)
                txn.closeTo?.let { put(FieldPath("algorand.closeTo"), it) }
                txn.assetSender?.let { put(FieldPath("algorand.assetSender"), it) }
            }
        }
    }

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
                    genesisId = required("algorand.genesisId") as String,
                    genesisHash = required("algorand.genesisHash") as ByteArray,
                    note = bytes("algorand.note") ?: ByteArray(0),
                    lease = bytes("algorand.lease"),
                    group = bytes("algorand.group"),
                    rekeyTo = bytes("algorand.rekeyTo"),
                    receiver = required("algorand.receiver") as ByteArray,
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
                    genesisId = required("algorand.genesisId") as String,
                    genesisHash = required("algorand.genesisHash") as ByteArray,
                    note = bytes("algorand.note") ?: ByteArray(0),
                    lease = bytes("algorand.lease"),
                    group = bytes("algorand.group"),
                    rekeyTo = bytes("algorand.rekeyTo"),
                    assetId = required("algorand.assetId") as ULong,
                    amount = number("algorand.amount"),
                    receiver = required("algorand.receiver") as ByteArray,
                    closeTo = bytes("algorand.closeTo"),
                    assetSender = bytes("algorand.assetSender"),
                ),
            )
        }
    }
}
