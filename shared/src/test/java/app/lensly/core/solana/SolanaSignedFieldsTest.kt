package app.lensly.core.solana

import app.airvault.chains.solana.signer.SolSignRequest
import app.airvault.chains.solana.signer.SolSignType
import app.airvault.chains.solana.signer.SolanaMessage
import app.airvault.chains.solana.signer.SolanaMessageAccount
import app.airvault.chains.solana.signer.SolanaRequestCheck
import app.airvault.chains.solana.signer.SolanaSignedField
import app.airvault.chains.solana.signer.SolanaSigned
import app.airvault.chains.solana.signer.signedFields
import app.lensly.core.ur.PathStep
import fr.acinq.bitcoin.Base58
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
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
        assertEquals(14, rebuilt, "the reviewed fixtures")
    }

    /**
     * A v0 message with two address tables, each with a writable and a readonly entry, and one instruction that reads loaded accounts from
     * both tables. The loaded accounts are numbered after the two static keys: the writable entries of the tables in table order, then the
     * readonly entries in table order. The bytes are written out by hand from the wire format, not made by the encoder, so a wrong count,
     * position or table order in the encoder or the lookup resolution fails here.
     */
    @Test
    fun aV0MessageWithTwoLookupTablesIsSignedAsItsHandWrittenBytes() {
        val message = assertIs<SolanaMessage.Result.Ok>(SolanaMessage.decode(twoTablesV0), "the hand-written bytes parse").message
        assertEquals(
            listOf(
                SolanaMessageAccount.Lookup(SolanaVectors.TABLE, 5, writable = true),
                SolanaMessageAccount.Lookup(SolanaVectors.TABLE, 9, writable = true),
                SolanaMessageAccount.Lookup(SolanaVectors.SRC2, 1, writable = true),
                SolanaMessageAccount.Lookup(SolanaVectors.SRC2, 4, writable = true),
                SolanaMessageAccount.Lookup(SolanaVectors.TABLE, 7, writable = false),
                SolanaMessageAccount.Lookup(SolanaVectors.SRC2, 0, writable = false),
            ),
            (2 until message.accountCount).map { message.account(it) },
        )
        val review = assertIs<SolanaRequestCheck.Result.Ok>(SolanaRequestCheck.check(request(twoTablesV0), listOf(payer))).review
        assertEquals(2, review.signedFields().filterIsInstance<SolanaSignedField.Lookup>().size)
        assertContentEquals(twoTablesV0, SolanaSigned(review.signedFields()).bytes)
    }

    /** The hand-written v0 message of [aV0MessageWithTwoLookupTablesIsSignedAsItsHandWrittenBytes], one segment per field. */
    private val twoTablesV0 = hexBytes(
        "80" +                                                        // version prefix: v0
        "010001" +                                                    // header: 1 signature, 0 readonly signed, 1 readonly unsigned
        "02" +                                                        // two static keys
        "8d65fcf7d4880cd5224b36c33e43617cc519fc6514f79759f65fb571649dffab" +// static key 0: the payer (signer)
        "8289aa0f9e5f09bf89074d951b434c05c16f3b4ffaec715bc657b312312b25a2" +// static key 1: the unknown program
        "2255df13e0eba62852d0c628db8bc6291d022f2d699a612c231a6472696c973b" +// recent blockhash
        "01" +                                                        // one instruction
        "01" +                                                        // program index 1: the unknown program
        "05" +                                                        // five account indices
        "0204050607" +                                                // accounts: loaded 2 (table A 5), 4 (table B 1), 5 (table B 4), 6 (table A 7), 7 (table B 0)
        "03" +                                                        // three data bytes
        "010203" +                                                    // data 01 02 03
        "02" +                                                        // two address table lookups
        "aa69b96c83b5f2bde07c0b54b1ba97fce4019118e36c3d8a3d1a827388d87e9a" +// table A key
        "02" +                                                        // two writable entries
        "0509" +                                                      // table A writable indexes 5, 9
        "01" +                                                        // one readonly entry
        "07" +                                                        // table A readonly index 7
        "ada987408d4654e36fc691a5d4383af83cdaf396c088eb6370a5a18235786882" +// table B key
        "02" +                                                        // two writable entries
        "0104" +                                                      // table B writable indexes 1, 4
        "01" +                                                        // one readonly entry
        "00"                                                          // table B readonly index 0
    )

    private fun hexBytes(hex: String): ByteArray = ByteArray(hex.length / 2) { hex.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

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
