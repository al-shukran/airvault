package app.lensly.core.btc

import app.airvault.chains.bitcoin.signer.BtcSigned
import app.airvault.chains.bitcoin.signer.BtcSignedField
import app.airvault.chains.bitcoin.signer.signedFields
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.junit.Test

/**
 * The signer hashes what [BtcSigned] builds from the reviewed fields (FS-656-P2). These tests check that the fields of every fixture rebuild the
 * PSBT's transaction exactly, so the signer refuses no request it signed before, and that a field list with one value missing builds nothing.
 */
class BtcSignedFieldsTest {
    @Test
    fun theReviewedFieldsOfEveryFixtureRebuildItsTransaction() {
        for (fixture in BtcSignedFixtures.fixtures()) {
            val (psbt, review, digests) = BtcSignedFixtures.signedRequest(fixture)
            val signed = BtcSigned(review.signedFields())
            assertEquals(psbt.global.tx, signed.transaction, fixture.name)
            assertEquals(review.inputs.map { it.amountSats }, signed.spent.map { it.amount.sat }, fixture.name)
            assertEquals(review.inputs.count { it.ownerPath != null }, digests.size, fixture.name)
        }
    }

    @Test
    fun aFieldListWithAValueMissingBuildsNothing() {
        val (_, review, _) = BtcSignedFixtures.signedRequest(BtcSignedFixtures.fixtures().first())
        val fields = review.signedFields()
        for (kind in fields.map { it::class }.distinct()) {
            val missing = fields.filterNot { it::class == kind }
            assertFailsWith<RuntimeException>(kind.simpleName) { BtcSigned(missing) }
        }
        assertFailsWith<IllegalArgumentException> { BtcSigned(fields + BtcSignedField.Sequence(0, 0L)) }
    }
}
