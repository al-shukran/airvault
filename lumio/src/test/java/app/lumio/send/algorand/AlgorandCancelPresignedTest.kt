package app.lumio.send.algorand

import app.airvault.chains.algorand.AlgoSignRequest
import app.airvault.chains.algorand.AlgoSignResponse
import app.airvault.chains.algorand.AlgorandNetwork
import app.airvault.chains.algorand.bytesToSign
import app.airvault.chains.algorand.signer.AlgorandCancelShape
import app.airvault.chains.algorand.signer.AlgorandRequestCheck
import app.airvault.chains.algorand.signer.AlgorandRequestParser
import app.airvault.chains.algorand.signer.AlgorandSigner
import app.airvault.chains.algorand.signer.toReview
import app.airvault.core.model.Approval
import app.airvault.core.model.Curve
import app.airvault.core.signer.AppRequest
import app.airvault.core.signer.EcdsaSignature
import app.airvault.core.signer.KeyAccess
import app.airvault.core.signer.ParseOutcome
import app.airvault.core.signer.Path
import app.airvault.core.signer.PublicKey
import app.airvault.core.signer.canonicalBytes
import app.lensly.core.algorand.AlgoSignedTxn
import app.lensly.core.parse.ParserLimits
import app.lensly.core.ur.Cbor
import app.lensly.core.wallet.toHex
import app.lumio.data.provider.AlgorandSuggestedParams
import app.lumio.data.provider.NotSent
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.algorand.ALGORAND_TESTNET
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxStore
import app.lumio.send.Landing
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
import kotlinx.coroutines.runBlocking
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.junit.Test

/**
 * The cancel Lensly signs together with an Algorand send (#2806 T6, Lumio half), with no network: Lumio puts it in the request only when the paired Lensly
 * announced the feature, Lensly's own parser, cancel rule (#3293, AlgorandCancelShape) and signer read and sign it, Lumio keeps it only when the answer
 * carries the account's signature of it under key 4, and Cancel uses the stored cancel only while the send has its one attempt and the cancel still
 * passes every check of flow A's. Only the node's own refusal is final for the stored bytes, and the cancel Try Again opens never has the refused bytes.
 */
class AlgorandCancelPresignedTest {
    private val privateKey = Ed25519PrivateKeyParameters(ByteArray(32) { 7 }, 0)
    private val signer: ByteArray = privateKey.generatePublicKey().encoded
    private val address = app.airvault.chains.algorand.AlgoAddress.encode(signer)
    private val recipient = ByteArray(32) { 0x42 }
    private val requestId = ByteArray(16) { 9 }
    private val network = AlgorandNetwork.TESTNET
    private val params = AlgorandSuggestedParams(network.genesisId, network.genesisHash, lastRound = 50_000_000L, feePerByte = 0L, minFee = 1_000L)
    private val funds = AlgorandFunds(BigInteger.valueOf(100_000_000_000L), params)
    private val account = AlgorandSlot.Account(ALGORAND_TESTNET, address, signer, FINGERPRINT, 0)
    private val algo = TxAsset(contract = null, symbol = "ALGO", name = "Algorand", decimals = 6)

    /** The send: 18,000 ALGO to another account at the minimum fee, with its own lease. */
    private fun send(): AlgorandPaymentPlan = AlgorandSend.plan(ALGORAND_TESTNET, funds, FINGERPRINT, 0, signer, recipient, BigInteger.valueOf(18_000_000_000L))

    /** The sign request that [parts] carry, as Lensly reads it. */
    private fun requestOf(parts: List<String>): ByteArray {
        val decoder = URDecoder()
        parts.forEach { decoder.receivePart(it) }
        return assertNotNull(decoder.result).ur.cborBytes
    }

    /** Lensly's answer to [parts] as AlgorandSigner.sign makes it with the account's key, after its approval of the review that shows the cancel (#3293). */
    private fun lenslyAnswer(parts: List<String>): UR {
        val parsed = AlgorandRequestParser.parse(AlgoSignRequest.UR_TYPE, requestOf(parts), ParserLimits())
        val request = assertIs<ParseOutcome.Parsed>(parsed).request
        val response = AlgorandSigner.sign(AlgorandSigner.decode(request), approvalOf(request), Keys())
        return UR(AlgoSignResponse.UR_TYPE, response.cbor)
    }

    /** The approval of [request] as Lensly's app gives it: the send's review, with the cancel it carries shown when it is the send's cancel. */
    private fun approvalOf(request: AppRequest): Approval {
        val parsed = assertIs<AlgoSignRequest.Result.Ok>(AlgoSignRequest.decode(request.body)).request
        val send = assertIs<AlgorandRequestCheck.Result.Ok>(AlgorandRequestCheck.check(parsed, listOf(signer))).review
        val review = AlgorandCancelShape.requestOf(parsed)?.let { cancelRequest ->
            val cancel = assertIs<AlgorandRequestCheck.Result.Ok>(AlgorandRequestCheck.check(cancelRequest, listOf(signer))).review
            AlgorandCancelShape.shownIn(send.toReview(), assertNotNull(AlgorandCancelShape.of(send, cancel), "Lensly's cancel shape accepts it"), "Algo 0")
        } ?: send.toReview()
        return assertNotNull(Approval.of(review, emptySet(), "wallet", 0, request.canonicalBytes()))
    }

    /** The account's key, as Lensly holds it. */
    private inner class Keys : KeyAccess {
        override fun publicKey(curve: Curve, path: Path): PublicKey = PublicKey(curve, signer)

        override fun signEd25519(curve: Curve, path: Path, message: ByteArray): ByteArray = sign(message)

        override fun signEcdsaSecp256k1(path: Path, digest32: ByteArray): EcdsaSignature = error("not used by Algorand")

        override fun signSchnorrBip340(path: Path, digest32: ByteArray, tweak: ByteArray?): ByteArray = error("not used by Algorand")
    }

    private fun sign(message: ByteArray): ByteArray = Ed25519Signer().run {
        init(true, privateKey)
        update(message, 0, message.size)
        generateSignature()
    }

    /** [plan] stored as attempt [index] of its send, holding [cancel], the cancel Lensly signed with it. */
    private fun attemptOf(plan: AlgorandSendPlan, cancel: AlgorandSignedCancel?, index: Int = 0, kind: AttemptKind = AttemptKind.SEND) = SendAttempt(
        index = index, kind = kind, txid = "tx$index", plannedFee = plan.fee, sentAtMs = index.toLong(), status = AttemptStatus.PENDING,
        chain = TxStore.networkKey(ALGORAND_TESTNET), slot = AlgorandSend.attemptSlot(plan), amount = plan.amount, asset = algo,
        recipient = plan.toAddress, feeDetail = AttemptFeeDetail.Algorand, sendId = plan.sendId, account = plan.fromAddress,
        presignedCancel = cancel?.let(AlgorandCancel::presignedCancelOf),
    )

    /** The send, its cancel and Lensly's answer that signs both. */
    private fun signedPair(): Triple<AlgorandPaymentPlan, AlgorandPaymentPlan, UR> {
        val send = send()
        val cancel = assertNotNull(AlgorandCancel.presigned(send, funds, signsCancel = true))
        return Triple(send, cancel, lenslyAnswer(AlgorandSend.requestParts(send, requestId, cancel)))
    }

    @Test
    fun theRequestCarriesTheCancelOnlyWhenThePairedLenslyAnnouncedIt() {
        val send = send()
        val cancel = assertNotNull(AlgorandCancel.presigned(send, funds, signsCancel = true))
        val read = assertIs<AlgoSignRequest.Result.Ok>(AlgoSignRequest.decode(requestOf(AlgorandSend.requestParts(send, requestId, cancel)))).request
        assertContentEquals(cancel.txnBytes, read.cancelSignData, "key 7 is the cancel's transaction")
        assertContentEquals(send.txnBytes, read.signData)
        assertEquals(send.sendId, cancel.sendId)
        assertEquals(BigInteger.ZERO, cancel.amount)
        assertEquals(address, cancel.toAddress, "0 ALGO goes back to the account")
        assertContentEquals(send.lease, cancel.lease, "the cancel holds the send's lease")
        assertEquals(send.firstValid to send.lastValid, cancel.firstValid to cancel.lastValid, "and its rounds")
        // It is the cancel flow A builds of the send's one attempt at the same read, byte for byte.
        val flowA = runBlocking { AlgorandCancel.build(listOf(attemptOf(send, null)), account, funds) { Landing.PENDING } }
        assertContentEquals(flowA.txnBytes, cancel.txnBytes)

        // A wallet paired before the update (or with Lensly 1.3.0) announced nothing: no cancel, and the request is the one released Lensly reads.
        assertNull(AlgorandCancel.presigned(send, funds, signsCancel = false))
        val plain = requestOf(AlgorandSend.requestParts(send, requestId, null))
        assertNull(assertIs<AlgoSignRequest.Result.Ok>(AlgoSignRequest.decode(plain)).request.cancelSignData)
        assertContentEquals(plain, requestOf(AlgorandSend.requestParts(send, requestId)))
        assertFalse(assertIs<Cbor.Dict>(Cbor.decode(plain)).entries.any { (key, _) -> (key as? Cbor.Uint)?.value == 7L }, "no key 7")
        // An opt-in has no Cancel This Send, so it gets none; neither does a send whose cancel the balance cannot pay.
        val optIn = AsaSend.optIn(ALGORAND_TESTNET, funds, FINGERPRINT, 0, signer, 31_566_704UL)
        assertNull(AlgorandCancel.presigned(optIn, funds, signsCancel = true))
        assertNull(AlgorandCancel.presigned(send, AlgorandFunds(BigInteger.valueOf(105_000L), params), signsCancel = true))
    }

    @Test
    fun lenslysAnswerSignsBothAndLumioKeepsTheSignedCancel() {
        val (send, cancel, answer) = signedPair()
        AlgorandSend.signed(send, requestId, answer)
        val kept = assertNotNull(AlgorandCancel.signedCancel(cancel, requestId, answer, nowMs = 42L))
        assertEquals(42L, kept.signedAtMs)
        assertContentEquals(sign(bytesToSign(cancel.txnBytes)), kept.signature)
        val stored = AlgorandCancel.presignedCancelOf(kept)
        assertEquals(AlgoSignedTxn.assemble(cancel.txnBytes, kept.signature).toHex(), stored.raw)
        assertFalse(stored.raw == AlgoSignedTxn.assemble(send.txnBytes, kept.signature).toHex(), "the cancel is its own transaction, never the send")
        assertNull(stored.maxFeePerGas)
    }

    @Test
    fun anAnswerWithNoCancelOrAnotherSignatureKeepsNoCancelAndTheSendStillGoesOut() {
        val (send, cancel, _) = signedPair()
        val sendSignature = sign(bytesToSign(send.txnBytes))
        // Lensly 1.3.0 answers with the send's signature alone.
        val plain = UR(AlgoSignResponse.UR_TYPE, AlgoSignResponse.cbor(requestId, sendSignature, signer))
        AlgorandSend.signed(send, requestId, plain)
        assertNull(AlgorandCancel.signedCancel(cancel, requestId, plain, 1L))
        // A key 4 that signs the send, not the cancel, is no cancel.
        val wrong = UR(AlgoSignResponse.UR_TYPE, AlgoSignResponse.cbor(requestId, sendSignature, signer, sendSignature))
        AlgorandSend.signed(send, requestId, wrong)
        assertNull(AlgorandCancel.signedCancel(cancel, requestId, wrong, 1L))
        // The cancel's signature under another request, or from another account, is no cancel.
        val cancelSignature = sign(bytesToSign(cancel.txnBytes))
        assertNull(AlgorandCancel.signedCancel(cancel, ByteArray(16), UR(AlgoSignResponse.UR_TYPE, AlgoSignResponse.cbor(requestId, sendSignature, signer, cancelSignature)), 1L))
        assertNull(AlgorandCancel.signedCancel(cancel, requestId, UR(AlgoSignResponse.UR_TYPE, AlgoSignResponse.cbor(requestId, sendSignature, recipient, cancelSignature)), 1L))
        // No cancel was asked for: nothing is kept, whatever the answer holds.
        assertNull(AlgorandCancel.signedCancel(null, requestId, UR(AlgoSignResponse.UR_TYPE, AlgoSignResponse.cbor(requestId, sendSignature, signer, cancelSignature)), 1L))
    }

    @Test
    fun cancelUsesTheStoredCancelOnlyWhileTheSendHasItsOneAttemptAndItStillPassesFlowAsChecks() {
        val (send, cancel, answer) = signedPair()
        val kept = assertNotNull(AlgorandCancel.signedCancel(cancel, requestId, answer, 7L))
        val stored = assertNotNull(AlgorandCancel.stored(listOf(attemptOf(send, kept)), account, funds))
        assertContentEquals(cancel.txnBytes, stored.plan.txnBytes)
        assertContentEquals(kept.signature, stored.signature)
        assertEquals(7L, stored.signedAtMs)
        assertEquals(send.sendId, stored.plan.sendId)
        assertEquals(cancel.fee, stored.plan.fee, "its fee is read from its bytes")

        // The send has a second attempt: Cancel runs flow A.
        assertNull(AlgorandCancel.stored(listOf(attemptOf(send, kept), attemptOf(send, null, 1, AttemptKind.CANCEL)), account, funds))
        assertNull(AlgorandCancel.stored(listOf(attemptOf(send, null)), account, funds))
        // Bytes that are not the account's signed cancel of the send are never offered: a changed byte, the signed send itself, another account.
        val raw = AlgoSignedTxn.assemble(cancel.txnBytes, kept.signature).also { it[it.size - 3] = (it[it.size - 3] + 1).toByte() }
        val tampered = attemptOf(send, null).copy(presignedCancel = AlgorandCancel.presignedCancelOf(kept).copy(raw = raw.toHex()))
        assertNull(AlgorandCancel.stored(listOf(tampered), account, funds))
        val sendBytes = AlgorandSignedCancel(send, sign(bytesToSign(send.txnBytes)), 7L)
        assertNull(AlgorandCancel.stored(listOf(attemptOf(send, sendBytes)), account, funds))
        val other = AlgorandSlot.Account(ALGORAND_TESTNET, address, recipient, FINGERPRINT, 0)
        assertNull(AlgorandCancel.stored(listOf(attemptOf(send, kept)), other, funds))
        // A fee below the network's fee per byte now, a balance that cannot pay it, and a last round passed: Cancel runs flow A, which says why.
        assertNull(AlgorandCancel.stored(listOf(attemptOf(send, kept)), account, AlgorandFunds(funds.balance, params.copy(feePerByte = 1_000L))))
        assertNull(AlgorandCancel.stored(listOf(attemptOf(send, kept)), account, AlgorandFunds(BigInteger.valueOf(100_000L), params)))
        assertNull(AlgorandCancel.stored(listOf(attemptOf(send, kept)), account, AlgorandFunds(funds.balance, params.copy(lastRound = send.lastValid.toLong()))))
    }

    @Test
    fun onlyTheNodesOwnRefusalIsFinalForTheStoredCancel() {
        val refusal = ProviderError.BroadcastRefused()
        assertFalse(AlgorandCancel.storedFailure(refusal, unknown = false).retryable)
        assertTrue(AlgorandCancel.nodeRefused(refusal, unknown = false))
        // After an unknown outcome the bytes may have landed: Try Again keeps them.
        assertTrue(AlgorandCancel.storedFailure(refusal, unknown = true).retryable)
        assertFalse(AlgorandCancel.nodeRefused(refusal, unknown = true))
        // A failed read before the broadcast, a provider's refusal of the request with any other body, and a failure that may pass keep them too.
        assertTrue(AlgorandCancel.storedFailure(ProviderError.Transient(NotSent("no network", refusal)), unknown = false).retryable)
        assertTrue(AlgorandCancel.storedFailure(ProviderError.Fatal("The provider answered HTTP 400."), unknown = false).retryable)
        assertTrue(AlgorandCancel.storedFailure(ProviderError.Transient(), unknown = false).retryable)
        // A refusal after an attempt confirmed, and a cancel past its last round, keep the final words of flow A: the send is no longer pending.
        val confirmed = AlgorandCancel.storedFailure(AlgorandCancel.SendConfirmed(refusal), unknown = false)
        assertFalse(confirmed.retryable)
        assertTrue(AlgorandCancel.noLongerPending(confirmed.message))
        val expired = AlgorandCancel.storedFailure(AlgorandSendExpired(refusal), unknown = false)
        assertFalse(expired.retryable)
        assertTrue(AlgorandCancel.noLongerPending(expired.message))
        assertFalse(AlgorandCancel.noLongerPending(AlgorandCancel.storedFailure(refusal, unknown = false).message))
    }

    /**
     * Lensly's Ed25519 signature is deterministic, so a cancel with the refused stored cancel's bytes would be the refused transaction again (#3295 rule).
     * The cancel Try Again opens has a fee at least 1 microAlgo above the refused one, and none when no other cancel can be planned.
     */
    @Test
    fun theCancelAfterARefusalNeverHasTheRefusedBytes() {
        val (send, cancel, answer) = signedPair()
        val attempts = listOf(attemptOf(send, assertNotNull(AlgorandCancel.signedCancel(cancel, requestId, answer, 0L))))
        val stored = assertNotNull(AlgorandCancel.stored(attempts, account, funds)).plan
        val planAbove = { least: BigInteger -> AlgorandCancel.planOf(attempts, account, funds, least) }
        assertContentEquals(stored.txnBytes, planAbove(BigInteger.ZERO).txnBytes, "at the same read a new cancel is the refused bytes byte for byte")

        val next = assertNotNull(AlgorandCancel.retryAfter(stored, planAbove))
        assertFalse(next.txnBytes.contentEquals(stored.txnBytes), "Try Again never asks Lensly for the refused bytes")
        assertEquals(stored.fee + BigInteger.ONE, next.fee)
        assertContentEquals(stored.lease, next.lease)
        // No cancel with another fee can be planned, such as a balance that pays only the refused fee: no Try Again.
        val tight = AlgorandFunds(stored.fee + funds.minimum, params)
        assertNull(AlgorandCancel.retryAfter(stored) { least -> AlgorandCancel.planOf(attempts, account, tight, least) })
    }

    private companion object {
        const val FINGERPRINT = 0x12121212L
    }
}
