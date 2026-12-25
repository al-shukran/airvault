package app.lumio.send.solana

import app.airvault.chains.solana.signer.SolSignRequest
import app.airvault.chains.solana.signer.SolSignResponse
import app.airvault.chains.solana.signer.SolanaCancelShape
import app.airvault.chains.solana.signer.SolanaRequestCheck
import app.airvault.chains.solana.signer.SolanaRequestParser
import app.airvault.chains.solana.signer.SolanaSigner
import app.airvault.chains.solana.signer.toReview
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
import app.lensly.core.solana.SolanaNonce
import app.lensly.core.solana.SolanaPriorityFee
import app.lensly.core.ur.Cbor
import app.lensly.core.wallet.toHex
import app.lumio.data.provider.NotSent
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.solana.SOLANA_DEVNET
import app.lumio.data.rpc.JsonRpc
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.refusedCancelsOf
import app.lumio.data.tx.TxAsset
import com.sparrowwallet.hummingbird.UR
import com.sparrowwallet.hummingbird.URDecoder
import java.math.BigInteger
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.junit.Test

/**
 * The cancel Lensly signs together with a Solana send (#2806 T6, Lumio half), with no network: Lumio puts it in the request only when the paired Lensly
 * announced the feature, Lensly's own parser, cancel rule (#3262, SolanaCancelShape) and signer read and sign it, Lumio keeps it only when the answer
 * carries the account's signature of it under key 3, and Cancel uses the stored cancel only while the send has its one attempt and its nonce has not moved.
 */
class SolanaCancelPresignedTest {
    private val privateKey = Ed25519PrivateKeyParameters(ByteArray(32) { 7 }, 0)
    private val key: ByteArray = privateKey.generatePublicKey().encoded
    private val account = SolanaSendAccount(index = 0, key = key, sourceFingerprint = 0x1234)
    private val nonceValue = ByteArray(32) { 0x17 }
    private val balance = BigInteger.valueOf(3_000_000_000_000L)
    private val sol = TxAsset(contract = null, symbol = "SOL", name = "Solana", decimals = 9)

    /** The send: 2,400 SOL to another account at the account's nonce, with the Priority Fee switch as given. */
    private fun send(priority: Boolean = false): SolanaSendPlan =
        SolanaSend.plan(SOLANA_DEVNET, account, ByteArray(32) { 0x21 }, 2_400_000_000_000L, balance, nonceValue, ByteArray(16) { 1 }, priority)

    /** The sign request that [parts] carry, as Lensly reads it. */
    private fun requestOf(parts: List<String>): ByteArray {
        val decoder = URDecoder()
        parts.forEach { decoder.receivePart(it) }
        return assertNotNull(decoder.result).ur.cborBytes
    }

    /** Lensly's answer to [parts] as SolanaSigner.sign makes it with the account's key, after its approval of the review that shows the cancel (#3262). */
    private fun lenslyAnswer(parts: List<String>): UR {
        val body = requestOf(parts)
        val request = assertIs<ParseOutcome.Parsed>(SolanaRequestParser.parse(SolSignRequest.UR_TYPE, body, ParserLimits())).request
        val response = SolanaSigner().sign(SolanaSigner().decode(request), approvalOf(request), Keys())
        return UR(SolSignResponse.UR_TYPE, response.cbor)
    }

    /** The approval of [request] as Lensly's app gives it: the send's review, with the cancel it carries shown when it is the send's cancel. */
    private fun approvalOf(request: AppRequest): Approval {
        val parsed = assertIs<SolSignRequest.Result.Ok>(SolSignRequest.decode(request.body)).request
        val send = assertIs<SolanaRequestCheck.Result.Ok>(SolanaRequestCheck.check(parsed, listOf(key))).review
        val review = SolanaCancelShape.requestOf(parsed)?.let { cancelRequest ->
            val cancel = assertIs<SolanaRequestCheck.Result.Ok>(SolanaRequestCheck.check(cancelRequest, listOf(key))).review
            SolanaCancelShape.shownIn(send.toReview(), assertNotNull(SolanaCancelShape.of(send, cancel), "Lensly's cancel shape accepts it"), "Sol 0")
        } ?: send.toReview()
        return assertNotNull(Approval.of(review, emptySet(), "wallet", 0, request.canonicalBytes()))
    }

    /** The account's key, as Lensly holds it. */
    private inner class Keys : KeyAccess {
        override fun publicKey(curve: Curve, path: Path): PublicKey = PublicKey(curve, key)

        override fun signEd25519(curve: Curve, path: Path, message: ByteArray): ByteArray = sign(message)

        override fun signEcdsaSecp256k1(path: Path, digest32: ByteArray): EcdsaSignature = error("not used by Solana")

        override fun signSchnorrBip340(path: Path, digest32: ByteArray, tweak: ByteArray?): ByteArray = error("not used by Solana")
    }

    private fun sign(message: ByteArray): ByteArray = Ed25519Signer().run {
        init(true, privateKey)
        update(message, 0, message.size)
        generateSignature()
    }

    /** [plan] stored as the first attempt of its send, holding [cancel], the cancel Lensly signed with it. */
    private fun attemptOf(plan: SolanaSendPlan, cancel: SolanaSignedCancel?, index: Int = 0, kind: AttemptKind = AttemptKind.SEND) = SendAttempt(
        index = index, kind = kind, txid = "tx$index", plannedFee = BigInteger.valueOf(plan.feeLamports), sentAtMs = index.toLong(),
        status = AttemptStatus.PENDING, chain = "solana", slot = AttemptSlot.Solana(plan.blockhash.toHex()),
        amount = BigInteger.valueOf(plan.lamports), asset = sol, recipient = plan.recipientAddress,
        feeDetail = AttemptFeeDetail.Solana(plan.priorityFeeLamports), sendId = plan.sendId, account = plan.senderAddress,
        presignedCancel = cancel?.let(SolanaCancel::presignedCancelOf),
    )

    /** The send, its cancel and Lensly's answer that signs both. */
    private fun signedPair(priority: Boolean = false): Triple<SolanaSendPlan, SolanaSendPlan, UR> {
        val send = send(priority)
        val cancel = assertNotNull(SolanaCancel.presigned(send, signsCancel = true, replacing = false))
        return Triple(send, cancel, lenslyAnswer(SolanaSend.requestParts(send, cancel)))
    }

    /**
     * DeepSeek lane A, #3291: Lensly's Ed25519 signature is deterministic, so a cancel with the refused stored cancel's message would be the refused
     * transaction again. The cancel Try Again opens has its Priority Fee 1 micro-lamport per unit above the refused one, and a refused cancel with no
     * priority fee gets no Try Again (Decision 2026-12-10).
     */
    @Test
    fun theCancelAfterARefusalNeverHasTheRefusedMessage() {
        val (send, cancel, answer) = signedPair()
        val attempts = listOf(attemptOf(send, assertNotNull(SolanaCancel.signedCancel(cancel, answer, 0L))))
        val stored = assertNotNull(SolanaCancel.stored(SOLANA_DEVNET, account, attempts, nonceValue)).send.plan
        val price = SolanaPriorityFee.MICRO_LAMPORTS_PER_UNIT
        val planAt = { on: Boolean, at: Long -> SolanaCancel.plan(SOLANA_DEVNET, account, attempts, balance, nonceValue, on, SolanaSend.newRequestId(), at) }
        assertContentEquals(stored.message, planAt(true, price).message, "at the same price a new cancel is the refused message byte for byte")

        val next = assertNotNull(SolanaCancel.retryAfter(stored, price, planAt))
        assertFalse(next.message.contentEquals(stored.message), "Try Again never asks Lensly for the refused message")
        assertContentEquals(SolanaNonce.cancelMessage(key, nonceValue, priority = true, microLamportsPerUnit = price + 1), next.message)
        assertEquals(901L, next.priorityFeeLamports, "the review shows the fee of the bytes: 9,000 units at 100,001 micro-lamports, rounded up")
        assertNull(SolanaCancel.retryAfter(planAt(false, price), price, planAt), "a refused cancel with no priority fee gets no Try Again")
    }

    /**
     * #3294: the node's refusal drops the stored cancel, and opening Cancel again plans flow A, whose message at the usual price is the refused one; Lensly's
     * deterministic Ed25519 signature would make it the refused transaction again. The refused bytes stay with the send's attempt, and the cancel starts
     * 1 micro-lamport per unit above.
     */
    @Test
    fun aCancelOpenedAgainAfterTheNodesRefusalNeverHasTheRefusedMessage() {
        val (send, cancel, answer) = signedPair()
        val kept = SolanaCancel.presignedCancelOf(assertNotNull(SolanaCancel.signedCancel(cancel, answer, 0L)))
        val attempts = listOf(attemptOf(send, null).copy(refusedCancels = listOf(kept.raw)))
        val usual = SolanaPriorityFee.MICRO_LAMPORTS_PER_UNIT
        val planAt = { on: Boolean, at: Long -> SolanaCancel.plan(SOLANA_DEVNET, account, attempts, balance, nonceValue, on, SolanaSend.newRequestId(), at) }
        val refused = refusedCancelsOf(attempts).mapNotNull(SolanaCancel::messageOf).single()
        assertContentEquals(refused, planAt(true, usual).message, "at the usual price the cancel is the refused message byte for byte")

        val price = SolanaCancel.startPrice(listOf(refused), planAt)
        assertEquals(usual + 1, price)
        assertFalse(planAt(true, price).message.contentEquals(refused), "Lensly is never asked for the refused message again")
        assertFalse(planAt(false, price).message.contentEquals(refused), "nor with the switch off")
        assertEquals(usual, SolanaCancel.startPrice(emptyList(), planAt), "with no refused cancel the price is the usual one")
        // PR #3301 review (lanes A and B, finding 1): the node refused the cancel 1 micro-lamport above too; neither message is planned again.
        assertEquals(usual + 2, SolanaCancel.startPrice(listOf(refused, planAt(true, usual + 1).message), planAt))
    }

    @Test
    fun theRequestCarriesTheCancelOnlyWhenThePairedLenslyAnnouncedIt() {
        for (priority in listOf(true, false)) {
            val send = send(priority)
            val cancel = assertNotNull(SolanaCancel.presigned(send, signsCancel = true, replacing = false))
            val read = assertIs<SolSignRequest.Result.Ok>(SolSignRequest.decode(requestOf(SolanaSend.requestParts(send, cancel)))).request
            assertContentEquals(cancel.message, read.cancelSignData, "key 8 is the cancel's message (priority $priority)")
            assertContentEquals(send.blockhash, cancel.blockhash, "the cancel names the send's nonce value")
            assertEquals(send.sendId, cancel.sendId)
            assertContentEquals(send.requestId, cancel.requestId, "Lensly answers both under the send's request ID")
            assertEquals(0L, cancel.lamports)
            assertTrue(cancel.recipient.contentEquals(key), "0 SOL goes back to the account")
        }
        // A wallet paired before the update (or with Lensly 1.3.0) announced nothing: no cancel, and the request is the one released Lensly reads.
        val send = send()
        assertNull(SolanaCancel.presigned(send, signsCancel = false, replacing = false))
        val plain = requestOf(SolanaSend.requestParts(send, null))
        assertNull(assertIs<SolSignRequest.Result.Ok>(SolSignRequest.decode(plain)).request.cancelSignData)
        assertContentEquals(plain, requestOf(SolanaSend.requestParts(send)))
        // A send in a pending send's nonce, and the one-time setup, get none.
        assertNull(SolanaCancel.presigned(send, signsCancel = true, replacing = true))
        val setup = SolanaSend.setupPlan(SOLANA_DEVNET, account, 1_447_680L, balance, ByteArray(32) { 3 }, ByteArray(16) { 4 }, SetupWindow(100L))
        assertNull(SolanaCancel.presigned(setup, signsCancel = true, replacing = false))
    }

    @Test
    fun lenslysAnswerSignsBothAndLumioKeepsTheSignedCancel() {
        val (send, cancel, answer) = signedPair()
        val signedSend = SolanaSend.signed(send, answer)
        val kept = assertNotNull(SolanaCancel.signedCancel(cancel, answer, nowMs = 42L))
        assertEquals(42L, kept.signedAtMs)
        assertContentEquals(sign(cancel.message), org.web3j.utils.Numeric.hexStringToByteArray(SolanaCancel.presignedCancelOf(kept).raw).copyOfRange(1, 65))
        assertFalse(kept.send.raw.contentEquals(signedSend.value.raw), "the cancel is its own transaction, never the send")
        assertNull(SolanaCancel.presignedCancelOf(kept).maxFeePerGas)
    }

    @Test
    fun anAnswerWithNoCancelOrAnotherSignatureKeepsNoCancelAndTheSendStillGoesOut() {
        val (send, cancel, _) = signedPair()
        // Lensly 1.3.0 answers with the send's signature alone.
        val plain = UR(SolSignResponse.UR_TYPE, SolSignResponse.cbor(send.requestId, sign(send.message)))
        SolanaSend.signed(send, plain)
        assertNull(SolanaCancel.signedCancel(cancel, plain, 1L))
        // A key 3 that signs the send, not the cancel, is no cancel.
        val wrong = UR(SolSignResponse.UR_TYPE, SolSignResponse.cbor(send.requestId, sign(send.message), sign(send.message)))
        SolanaSend.signed(send, wrong)
        assertNull(SolanaCancel.signedCancel(cancel, wrong, 1L))
        // No cancel was asked for: nothing is kept, whatever the answer holds.
        assertNull(SolanaCancel.signedCancel(null, UR(SolSignResponse.UR_TYPE, SolSignResponse.cbor(send.requestId, sign(send.message), sign(cancel.message))), 1L))
    }

    /** An unknown map key in the answer keeps no cancel unless the paired Lensly announced pairing feature 2. */
    @Test
    fun anUnknownMapKeyKeepsNoCancelUnlessThePairingAnnouncedFeature2() {
        val (_, cancel, answer) = signedPair()
        val dict = assertIs<Cbor.Dict>(Cbor.decode(answer.cborBytes))
        val withKey = UR(answer.type, Cbor.encode(Cbor.Dict(dict.entries + (Cbor.Uint(1000L) to Cbor.Uint(0)))))

        assertNull(SolanaCancel.signedCancel(cancel, withKey, 1L))
        val kept = assertNotNull(SolanaCancel.signedCancel(cancel, withKey, 1L, allowUnknownKeys = true))
        assertContentEquals(sign(cancel.message), org.web3j.utils.Numeric.hexStringToByteArray(SolanaCancel.presignedCancelOf(kept).raw).copyOfRange(1, 65))
    }

    @Test
    fun cancelUsesTheStoredCancelOnlyWhileTheSendHasItsOneAttemptAndItsNonce() {
        for (priority in listOf(true, false)) {
            val (send, cancel, answer) = signedPair(priority)
            val kept = assertNotNull(SolanaCancel.signedCancel(cancel, answer, 7L))
            val stored = assertNotNull(SolanaCancel.stored(SOLANA_DEVNET, account, listOf(attemptOf(send, kept)), nonceValue), "priority $priority")
            assertContentEquals(kept.send.raw, stored.send.raw)
            assertEquals(kept.send.signature, stored.send.signature)
            assertEquals(7L, stored.signedAtMs)
            assertEquals(send.sendId, stored.send.plan.sendId)
            assertEquals(cancel.priorityFeeLamports, stored.send.plan.priorityFeeLamports, "its fee is read from its bytes")
            assertContentEquals(cancel.message, stored.send.plan.message)
        }
        val (send, cancel, answer) = signedPair()
        val kept = assertNotNull(SolanaCancel.signedCancel(cancel, answer, 7L))
        // The nonce has moved: the send, or another transaction with its nonce, landed.
        assertNull(SolanaCancel.stored(SOLANA_DEVNET, account, listOf(attemptOf(send, kept)), ByteArray(32) { 0x18 }))
        // The send has a second attempt: Cancel runs flow A.
        assertNull(SolanaCancel.stored(SOLANA_DEVNET, account, listOf(attemptOf(send, kept), attemptOf(send, null, 1, AttemptKind.REPLACE)), nonceValue))
        assertNull(SolanaCancel.stored(SOLANA_DEVNET, account, listOf(attemptOf(send, null)), nonceValue))
        // Bytes that are not the account's signed cancel of the send are never offered: a changed signature, and the signed send itself.
        val raw = kept.send.raw.copyOf().also { it[5] = (it[5] + 1).toByte() }
        val tampered = SolanaSignedCancel(SolanaSignedSend(cancel, raw, kept.send.signature), 7L)
        assertNull(SolanaCancel.stored(SOLANA_DEVNET, account, listOf(attemptOf(send, tampered)), nonceValue))
        val sendBytes = SolanaSignedCancel(SolanaSend.signed(send, answer).value, 7L)
        assertNull(SolanaCancel.stored(SOLANA_DEVNET, account, listOf(attemptOf(send, sendBytes)), nonceValue))
    }

    @Test
    fun onlyTheNodesOwnRefusalIsFinalForTheStoredCancel() {
        val refusal = ProviderError.JsonRpcError("The endpoint returned a JSON-RPC error.")
        assertFalse(SolanaCancel.storedFailure(refusal, unknown = false).retryable)
        assertTrue(SolanaCancel.nodeRefused(refusal, unknown = false))
        // After an unknown outcome the bytes may have landed: Try Again keeps them.
        assertTrue(SolanaCancel.storedFailure(refusal, unknown = true).retryable)
        assertFalse(SolanaCancel.nodeRefused(refusal, unknown = true))
        // A failed read before the broadcast, a provider's refusal of the request, and a balance that can still change keep them too.
        assertTrue(SolanaCancel.storedFailure(ProviderError.Transient(NotSent("no network", refusal)), unknown = false).retryable)
        assertTrue(SolanaCancel.storedFailure(ProviderError.Fatal("rejected key"), unknown = false).retryable)
        assertTrue(SolanaCancel.storedFailure(ProviderError.Transient(), unknown = false).retryable)
        // A moved nonce keeps the words of flow A: the send is no longer pending.
        val moved = SolanaCancel.storedFailure(ProviderError.Fatal(JsonRpc.BLOCKHASH_REFUSED_MESSAGE), unknown = false)
        assertFalse(moved.retryable)
        assertTrue(SolanaCancel.noLongerPending(moved.message))
        assertFalse(SolanaCancel.nodeRefused(ProviderError.Fatal(JsonRpc.BLOCKHASH_REFUSED_MESSAGE), unknown = false))
    }
}
