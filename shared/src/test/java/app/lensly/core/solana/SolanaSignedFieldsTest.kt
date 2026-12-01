package app.lensly.core.solana

import app.airvault.chains.solana.signer.SolSignRequest
import app.airvault.chains.solana.signer.SolSignType
import app.airvault.chains.solana.signer.SolanaRequestCheck
import app.airvault.chains.solana.signer.SolanaSigned
import app.airvault.chains.solana.signer.signedFields
import app.lensly.core.ur.PathStep
import fr.acinq.bitcoin.Base58
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import org.junit.Test

/**
 * FS-656 for Solana: the bytes a transaction signature covers are the ones [SolanaSigned] builds from the signed fields of its review, and those
 * fields rebuild the request's sign data exactly. The fixtures are the encoder fixtures. The two that the review refuses for a lookup recipient
 * have no reviewed fields, so nothing is signed from them, and they are counted as refused.
 */
class SolanaSignedFieldsTest {
    private val payer = Base58.decode(SolanaVectors.PAYER)

    @Test
    fun theSignedFieldsOfEveryReviewedFixtureRebuildItsSignData() {
        var rebuilt = 0
        for (name in encoderFixtures) {
            when (val outcome = SolanaRequestCheck.check(request(SolanaVectors[name]), listOf(payer))) {
                is SolanaRequestCheck.Result.Refused -> assertEquals(SolanaRequestCheck.LOOKUP_RECIPIENT_REFUSAL, outcome.reason, name)
                is SolanaRequestCheck.Result.Ok -> {
                    assertContentEquals(SolanaVectors[name], SolanaSigned(outcome.review.signedFields()).bytes, "$name: rebuilt bytes differ")
                    rebuilt++
                }
            }
        }
        assertEquals(12, rebuilt, "the reviewed fixtures")
    }

    private fun request(signData: ByteArray) = SolSignRequest(
        requestId = null,
        signData = signData,
        derivationPath = listOf(PathStep(44, true), PathStep(501, true), PathStep(0, true)),
        sourceFingerprint = null,
        address = null,
        origin = null,
        signType = SolSignType.TRANSACTION,
    )
}
