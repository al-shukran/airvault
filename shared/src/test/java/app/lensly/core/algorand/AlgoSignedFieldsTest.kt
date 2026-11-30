package app.lensly.core.algorand

import app.airvault.chains.algorand.signer.AlgoSigned
import app.airvault.chains.algorand.signer.AlgoSignedField
import app.airvault.chains.algorand.signer.AlgoTxnDecoder
import app.airvault.chains.algorand.signer.AlgorandRequestCheck
import app.airvault.chains.algorand.signer.signedFields
import app.airvault.chains.algorand.signer.toReview
import app.airvault.core.model.FieldPath
import org.junit.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * FS-656 property 2 for Algorand: the bytes an account signs are the encoding of the signed fields alone, and the origin a request claims is
 * counted in the review but is not one of the signed fields.
 */
class AlgoSignedFieldsTest {
    /** Every reviewed fixture is signed from its own fields, byte for byte. The refused fixtures sign nothing. */
    @Test
    fun everyReviewedFixtureIsSignedFromItsFields() {
        val fixtures = AlgoTxnVectors.valid().map { it.name to it.raw } + AlgoReviewCorpus.constructed()
        val signed = HashSet<String>()
        for ((name, raw) in fixtures) {
            val txn = AlgoTxnDecoder.decode(raw)
            when (val result = AlgorandRequestCheck.checkSigner(raw, 0, txn.sender)) {
                is AlgorandRequestCheck.Result.Refused ->
                    assertEquals(AlgoReviewCorpus.refused[name], result.reason, "$name is refused by the review for another reason")
                is AlgorandRequestCheck.Result.Ok -> {
                    assertContentEquals(raw, AlgoSigned(result.review.signedFields()).bytes, "$name: the signed bytes differ from the fixture")
                    signed += name
                }
            }
        }
        assertEquals(fixtures.map { it.first }.toSet() - AlgoReviewCorpus.refused.keys, signed)
    }

    /** The signed fields are a complete set: one of each kind, and an asset ID only for an asset transfer. */
    @Test
    fun aFieldMissingOrRepeatedIsRefused() {
        val fields = reviewOf(payment(), origin = null).signedFields()
        assertFailsWith<IllegalArgumentException> { AlgoSigned(fields.filterNot { it is AlgoSignedField.Fee }) }
        assertFailsWith<IllegalArgumentException> { AlgoSigned(fields + fields.filterIsInstance<AlgoSignedField.Fee>()) }
        assertFailsWith<IllegalArgumentException> { AlgoSigned(fields + AlgoSignedField.AssetId(1UL)) }
    }

    /**
     * The claimed origin is shown and counted as decoded, and it is not signed: the origin a request names changes no signed field and no
     * signed byte.
     */
    @Test
    fun theClaimedOriginIsCountedButNotSigned() {
        val named = reviewOf(payment(), origin = "Lumio")
        val unnamed = reviewOf(payment(), origin = null)
        assertEquals(unnamed.signedFields().map { it::class }, named.signedFields().map { it::class })
        assertContentEquals(AlgoSigned(unnamed.signedFields()).bytes, AlgoSigned(named.signedFields()).bytes)

        val origin = FieldPath("algorand.origin")
        val review = named.toReview()
        assertTrue(origin in review.coverage.decoded)
        assertTrue(review.sections.single().rows.any { it.field == origin })
        assertFalse(origin in unnamed.toReview().coverage.decoded)
    }

    private fun payment(): ByteArray = AlgoTxnVectors.valid().single { it.name == "pay_basic" }.raw

    private fun reviewOf(raw: ByteArray, origin: String?) =
        (AlgorandRequestCheck.checkSigner(raw, 0, AlgoTxnDecoder.decode(raw).sender, origin = origin) as AlgorandRequestCheck.Result.Ok).review
}
