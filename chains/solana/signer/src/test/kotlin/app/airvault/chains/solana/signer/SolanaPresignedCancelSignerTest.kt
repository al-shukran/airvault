package app.airvault.chains.solana.signer

import app.airvault.chains.solana.lumioNonceAccountOf
import app.airvault.chains.solana.solanaManifest
import app.airvault.core.model.Approval
import app.airvault.core.model.Curve
import app.airvault.core.signer.AppRequest
import app.airvault.core.signer.EcdsaSignature
import app.airvault.core.signer.KeyAccess
import app.airvault.core.signer.ParseOutcome
import app.airvault.core.signer.Path
import app.airvault.core.signer.PublicKey
import app.airvault.core.signer.canonicalBytes
import app.lensly.core.parse.ParserLimits
import app.lensly.core.parse.READER_FALLBACK
import app.lensly.core.solana.SolanaMessageEncoder
import app.lensly.core.ur.Cbor
import fr.acinq.bitcoin.Base58
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The signer's half of the pre-signed cancel (#2806): one approval signs the send and its cancel with the one key, and a cancel that is not the
 * cancel of the send, or that the approved review does not show, refuses the whole request before any signature is made.
 */
class SolanaPresignedCancelSignerTest {
    @Test
    fun aValidPairIsSignedWithTheOneKeyAndAnsweredUnderKey3() {
        val keys = FakeKeys()
        val request = request(SEND, CANCEL)

        val response = SolanaSigner().sign(SolanaSigner().decode(request), approvalOf(request), keys)

        assertEquals(listOf(SEND.toList(), CANCEL.toList()), keys.signed.map { it.toList() })
        val fields = assertIs<Cbor.Dict>(Cbor.decode(response.cbor)).entries.associate { (key, value) -> (key as Cbor.Uint).value to value }
        assertEquals(setOf(1L, 2L, 3L), fields.keys)
        assertContentEquals(SIGNATURE, assertIs<Cbor.Bytes>(fields.getValue(3L)).value)
    }

    @Test
    fun aCancelOfAnotherNonceValueSignsNothing() {
        val keys = FakeKeys()
        val other = request(SEND, cancel(ByteArray(32) { 0x44 }))

        val refused = assertFailsWith<IllegalArgumentException> { SolanaSigner().sign(SolanaSigner().decode(other), approvalOf(request(SEND, CANCEL)), keys) }

        assertEquals(READER_FALLBACK, refused.message)
        assertTrue(keys.signed.isEmpty())
    }

    @Test
    fun aCancelTheApprovedReviewDoesNotShowSignsNothing() {
        val keys = FakeKeys()
        val request = request(SEND, CANCEL)

        val refused = assertFailsWith<IllegalArgumentException> { SolanaSigner().sign(SolanaSigner().decode(request), approvalOf(request(SEND, null)), keys) }

        assertEquals(READER_FALLBACK, refused.message)
        assertTrue(keys.signed.isEmpty())
    }

    @Test
    fun aCancelThatDoesNotReadIsRefusedBeforeAnyKeyIsOpened() {
        assertEquals(READER_FALLBACK, assertIs<SolanaDecoded.Rejected>(SolanaSigner().decode(request(SEND, byteArrayOf(1, 2, 3)))).reason)
    }

    /** The approval of [request] as the app gives it: the send's review, with the cancel it carries shown beside it when it is the send's cancel. */
    private fun approvalOf(request: AppRequest): Approval {
        val sol = assertIs<SolSignRequest.Result.Ok>(SolSignRequest.decode(request.body)).request
        val send = assertIs<SolanaRequestCheck.Result.Ok>(SolanaRequestCheck.check(sol, listOf(SIGNER))).review
        val review = SolanaCancelShape.requestOf(sol)?.let { cancelRequest ->
            val cancel = assertIs<SolanaRequestCheck.Result.Ok>(SolanaRequestCheck.check(cancelRequest, listOf(SIGNER))).review
            SolanaCancelShape.shownIn(send.toReview(), assertNotNull(SolanaCancelShape.of(send, cancel)), "Sol 0")
        } ?: send.toReview()
        return assertNotNull(Approval.of(review, emptySet(), "wallet", 0, request.canonicalBytes()))
    }

    /** The parsed request for [send] on account 0, carrying [cancel] as key 8 when it is set. */
    private fun request(send: ByteArray, cancel: ByteArray?): AppRequest {
        val path = listOf(44L, 501L, 0L).flatMap { listOf(Cbor.Uint(it), Cbor.Bool(true)) }
        val keypath = Cbor.Tagged(304, Cbor.Dict(listOf(Cbor.Uint(1L) to Cbor.Arr(path), Cbor.Uint(2L) to Cbor.Uint(0x12121212L))))
        val fields = listOfNotNull(
            Cbor.Uint(1L) to Cbor.Tagged(37, Cbor.Bytes(ByteArray(16) { 0x11 })),
            Cbor.Uint(2L) to Cbor.Bytes(send),
            Cbor.Uint(3L) to keypath,
            Cbor.Uint(6L) to Cbor.Uint(1L),
            cancel?.let { Cbor.Uint(8L) to Cbor.Bytes(it) },
        )
        val parsed = SolanaRequestParser.parse(SolSignRequest.UR_TYPE, Cbor.encode(Cbor.Dict(fields)), ParserLimits())
        return assertIs<ParseOutcome.Parsed>(parsed).request.also { assertEquals(solanaManifest.id, it.header.app) }
    }

    /** Key access whose key is [SIGNER]. It records each message it signs. */
    private class FakeKeys : KeyAccess {
        val signed = mutableListOf<ByteArray>()

        override fun publicKey(curve: Curve, path: Path): PublicKey = PublicKey(curve, SIGNER)

        override fun signEd25519(curve: Curve, path: Path, message: ByteArray): ByteArray {
            signed += message
            return SIGNATURE
        }

        override fun signEcdsaSecp256k1(path: Path, digest32: ByteArray): EcdsaSignature = error("not used by Solana")

        override fun signSchnorrBip340(path: Path, digest32: ByteArray, tweak: ByteArray?): ByteArray = error("not used by Solana")
    }

    private companion object {
        val SIGNER = ByteArray(32) { 7 }
        val SIGNATURE = ByteArray(64) { 0x5a }
        val NONCE = lumioNonceAccountOf(SIGNER)
        val RECIPIENT = ByteArray(32) { 0x21 }
        val NONCE_VALUE = ByteArray(32) { 0x17 }
        val SYSTEM = ByteArray(32)
        val SYSVAR = Base58.decode("SysvarRecentB1ockHashes11111111111111111111")

        /** Lumio's send of 1000 lamports to [RECIPIENT]: the advance of the signer's own nonce, then the transfer. */
        val SEND = message(listOf(SIGNER, NONCE, RECIPIENT, SYSTEM, SYSVAR), listOf(Triple(3, listOf(1, 4, 0), le(4).putInt(4).array()), Triple(3, listOf(0, 2), le(12).putInt(2).putLong(1_000L).array())))

        /** Its cancel: the advance of the same nonce at the same value, then 0 SOL from the signer to itself. */
        val CANCEL = cancel(NONCE_VALUE)

        fun cancel(nonceValue: ByteArray): ByteArray =
            message(listOf(SIGNER, NONCE, SYSTEM, SYSVAR), listOf(Triple(2, listOf(1, 3, 0), le(4).putInt(4).array()), Triple(2, listOf(0, 0), le(12).putInt(2).putLong(0L).array())), nonceValue)

        /** A legacy message signed by the first of [keys] alone, the last two keys read-only, with the [instructions] (program, accounts, data). */
        fun message(keys: List<ByteArray>, instructions: List<Triple<Int, List<Int>, ByteArray>>, blockhash: ByteArray = NONCE_VALUE): ByteArray =
            SolanaMessageEncoder.encode(
                SolanaMessage(
                    version = SolanaMessage.Version.LEGACY,
                    header = SolanaMessage.Header(1, 0, 2),
                    accountKeys = keys,
                    recentBlockhash = blockhash,
                    instructions = instructions.map { (program, accounts, data) -> SolanaMessage.CompiledInstruction(program, accounts, data) },
                    addressTableLookups = emptyList(),
                ),
            )

        fun le(size: Int): ByteBuffer = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
    }
}
