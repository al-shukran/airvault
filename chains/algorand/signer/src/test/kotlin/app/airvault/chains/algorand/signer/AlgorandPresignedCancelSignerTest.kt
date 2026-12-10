package app.airvault.chains.algorand.signer

import app.airvault.chains.algorand.AlgoSignRequest
import app.airvault.chains.algorand.AlgorandNetwork
import app.airvault.chains.algorand.Payment
import app.airvault.chains.algorand.algorandManifest
import app.airvault.chains.algorand.bytesToSign
import app.airvault.core.model.Approval
import app.airvault.core.model.Curve
import app.airvault.core.signer.AppRequest
import app.airvault.core.signer.EcdsaSignature
import app.airvault.core.signer.KeyAccess
import app.airvault.core.signer.ParseOutcome
import app.airvault.core.signer.Path
import app.airvault.core.signer.PublicKey
import app.airvault.core.signer.canonicalBytes
import app.lensly.core.algorand.AlgoTxnEncoder
import app.lensly.core.parse.ParserLimits
import app.lensly.core.parse.READER_FALLBACK
import app.lensly.core.ur.Cbor
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The signer's half of the pre-signed cancel (#2806) for Algorand: one approval signs the send and its cancel with the one key, and a cancel that is
 * not the cancel of the send, or that the approved review does not show, refuses the whole request before any signature is made.
 */
class AlgorandPresignedCancelSignerTest {
    @Test
    fun aValidPairIsSignedWithTheOneKeyAndAnsweredUnderKey4() {
        val keys = FakeKeys()
        val request = request(SEND, CANCEL)

        val response = AlgorandSigner.sign(AlgorandSigner.decode(request), approvalOf(request), keys)

        assertEquals(listOf(bytesToSign(SEND).toList(), bytesToSign(CANCEL).toList()), keys.signed.map { it.toList() })
        val fields = fieldsOf(response.cbor)
        assertEquals(setOf(1L, 2L, 3L, 4L), fields.keys)
        assertContentEquals(SIGNATURE, assertIs<Cbor.Bytes>(fields.getValue(4L)).value)
    }

    @Test
    fun aSendWithoutACancelIsAnsweredAsBefore() {
        val keys = FakeKeys()
        val request = request(SEND, null)

        val response = AlgorandSigner.sign(AlgorandSigner.decode(request), approvalOf(request), keys)

        assertEquals(1, keys.signed.size)
        assertEquals(setOf(1L, 2L, 3L), fieldsOf(response.cbor).keys)
    }

    @Test
    fun aCancelOfAnotherLeaseSignsNothing() {
        val keys = FakeKeys()
        val other = request(SEND, cancel(lease = ByteArray(32) { 0x44 }))

        val refused = assertFailsWith<IllegalArgumentException> { AlgorandSigner.sign(AlgorandSigner.decode(other), approvalOf(request(SEND, CANCEL)), keys) }

        assertEquals(READER_FALLBACK, refused.message)
        assertTrue(keys.signed.isEmpty())
    }

    @Test
    fun aCancelTheApprovedReviewDoesNotShowSignsNothing() {
        val keys = FakeKeys()
        val request = request(SEND, CANCEL)

        val refused = assertFailsWith<IllegalArgumentException> { AlgorandSigner.sign(AlgorandSigner.decode(request), approvalOf(request(SEND, null)), keys) }

        assertEquals(READER_FALLBACK, refused.message)
        assertTrue(keys.signed.isEmpty())
    }

    /** The cancel's fee is in its signed bytes, so the signer compares the fee the approved review shows with the fee it signs. */
    @Test
    fun aCancelOfAnotherFeeThanTheApprovedOneSignsNothing() {
        val keys = FakeKeys()
        val other = request(SEND, cancel(fee = 20_000UL))

        val refused = assertFailsWith<IllegalArgumentException> { AlgorandSigner.sign(AlgorandSigner.decode(other), approvalOf(request(SEND, CANCEL)), keys) }

        assertEquals(READER_FALLBACK, refused.message)
        assertTrue(keys.signed.isEmpty())
    }

    @Test
    fun aCancelThatDoesNotReadIsRefusedBeforeAnyKeyIsOpened() {
        assertEquals(READER_FALLBACK, assertIs<AlgorandDecoded.Rejected>(AlgorandSigner.decode(request(SEND, byteArrayOf(1, 2, 3)))).reason)
    }

    @Test
    fun aCancelThatRekeysIsRefusedBeforeAnyKeyIsOpened() {
        val rekey = AlgoTxnEncoder.encodePayment(cancelTxn().copy(rekeyTo = ByteArray(32) { 0x66 }))

        assertEquals(READER_FALLBACK, assertIs<AlgorandDecoded.Rejected>(AlgorandSigner.decode(request(SEND, rekey))).reason)
    }

    /** The approval of [request] as the app gives it: the send's review, with the cancel it carries shown beside it when it is the send's cancel. */
    private fun approvalOf(request: AppRequest): Approval {
        val algo = assertIs<AlgoSignRequest.Result.Ok>(AlgoSignRequest.decode(request.body)).request
        val send = assertIs<AlgorandRequestCheck.Result.Ok>(AlgorandRequestCheck.check(algo, listOf(SIGNER))).review
        val review = AlgorandCancelShape.requestOf(algo)?.let { cancelRequest ->
            val cancel = assertIs<AlgorandRequestCheck.Result.Ok>(AlgorandRequestCheck.check(cancelRequest, listOf(SIGNER))).review
            AlgorandCancelShape.shownIn(send.toReview(), assertNotNull(AlgorandCancelShape.of(send, cancel)), "Algo 0")
        } ?: send.toReview()
        return assertNotNull(Approval.of(review, emptySet(), "wallet", 0, request.canonicalBytes()))
    }

    /** The parsed request for [send] on account 0, carrying [cancel] as key 7 when it is set. */
    private fun request(send: ByteArray, cancel: ByteArray?): AppRequest {
        val path = listOf(44L to true, 283L to true, 0L to true, 0L to false, 0L to false).flatMap { (index, hardened) -> listOf(Cbor.Uint(index), Cbor.Bool(hardened)) }
        val keypath = Cbor.Tagged(304, Cbor.Dict(listOf(Cbor.Uint(1L) to Cbor.Arr(path), Cbor.Uint(2L) to Cbor.Uint(0x12121212L))))
        val fields = listOfNotNull(
            Cbor.Uint(1L) to Cbor.Tagged(37, Cbor.Bytes(ByteArray(16) { 0x11 })),
            Cbor.Uint(2L) to Cbor.Bytes(send),
            Cbor.Uint(3L) to keypath,
            Cbor.Uint(4L) to Cbor.Text(""),
            Cbor.Uint(5L) to Cbor.Text("Lumio"),
            Cbor.Uint(6L) to Cbor.Uint(1L),
            cancel?.let { Cbor.Uint(7L) to Cbor.Bytes(it) },
        )
        val parsed = AlgorandRequestParser.parse(AlgoSignRequest.UR_TYPE, Cbor.encode(Cbor.Dict(fields)), ParserLimits())
        return assertIs<ParseOutcome.Parsed>(parsed).request.also { assertEquals(algorandManifest.id, it.header.app) }
    }

    private fun fieldsOf(cbor: ByteArray): Map<Long, Cbor> =
        assertIs<Cbor.Dict>(Cbor.decode(cbor)).entries.associate { (key, value) -> (key as Cbor.Uint).value to value }

    /** Key access whose key is [SIGNER]. It records each message it signs. */
    private class FakeKeys : KeyAccess {
        val signed = mutableListOf<ByteArray>()

        override fun publicKey(curve: Curve, path: Path): PublicKey = PublicKey(curve, SIGNER)

        override fun signEd25519(curve: Curve, path: Path, message: ByteArray): ByteArray {
            signed += message
            return SIGNATURE
        }

        override fun signEcdsaSecp256k1(path: Path, digest32: ByteArray): EcdsaSignature = error("not used by Algorand")

        override fun signSchnorrBip340(path: Path, digest32: ByteArray, tweak: ByteArray?): ByteArray = error("not used by Algorand")
    }

    private companion object {
        val SIGNER = ByteArray(32) { 7 }
        val SIGNATURE = ByteArray(64) { 0x5a }
        val LEASE = ByteArray(32) { 0x17 }
        val NETWORK = AlgorandNetwork.MAINNET

        /** Lumio's send of 2 ALGO to another account, with a lease, in rounds 1000 to 2000. */
        val SEND: ByteArray = AlgoTxnEncoder.encodePayment(cancelTxn().copy(receiver = ByteArray(32) { 0x21 }, amount = 2_000_000UL, fee = 1_000UL))

        /** Its cancel: 0 ALGO from the signer to itself, in the same lease and rounds, at a fee of 0.01 ALGO. */
        val CANCEL: ByteArray = cancel()

        fun cancel(lease: ByteArray = LEASE, fee: ULong = 10_000UL): ByteArray = AlgoTxnEncoder.encodePayment(cancelTxn().copy(lease = lease, fee = fee))

        fun cancelTxn() = Payment(
            sender = SIGNER,
            fee = 10_000UL,
            firstValid = 1_000UL,
            lastValid = 2_000UL,
            genesisId = NETWORK.genesisId,
            genesisHash = NETWORK.genesisHash,
            note = ByteArray(0),
            lease = LEASE,
            group = null,
            rekeyTo = null,
            receiver = SIGNER,
            amount = 0UL,
            closeTo = null,
        )
    }
}
