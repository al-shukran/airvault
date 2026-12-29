package app.lensly.fuzz

import app.airvault.chains.solana.signer.SolSignRequest
import app.airvault.chains.solana.signer.SolanaCancelShape
import app.airvault.chains.solana.signer.SolSignType
import app.airvault.chains.solana.signer.SolanaDecoded
import app.airvault.chains.solana.signer.SolanaRequestCheck
import app.airvault.chains.solana.signer.SolanaSigner
import app.airvault.chains.solana.signer.toReview
import app.airvault.core.model.Curve
import app.airvault.core.signer.Path
import app.lensly.core.registry.UnknownCallPolicy
import app.lensly.core.solana.SolanaNonce
import app.lensly.core.solana.SolanaVectors
import app.lensly.core.ur.PathStep
import app.lensly.core.ur.SolSignRequestEncoder
import app.lensly.core.wallet.WalletKeyAccess
import com.code_intelligence.jazzer.junit.FuzzTest
import com.sparrowwallet.hummingbird.URDecoder
import kotlin.test.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.provider.MethodSource

/**
 * A scanned `ur:sol-sign-request` through the sandbox scan, the Solana decode, the request check and its review, the approval and the
 * signature. The input is the request's CBOR. Only the refusals the sign flow shows are caught, so any other exception fails the run.
 */
class SolanaSignFlowFuzzTest {

    @MethodSource("seeds")  // Jazzer requires @FuzzTest to be the last annotation on the method.
    @FuzzTest(maxDuration = "15m")
    fun solSignRequestIsScannedReviewedAndSigned(bytes: ByteArray) {
        run(bytes)
    }

    @Test
    fun everySeedIsSigned() {
        seeds().forEachIndexed { index, seed -> assertEquals(Reach.SIGNED, run(seed), "seed $index") }
    }

    companion object {
        private val app = SolanaSigner()
        private val accountPath = listOf(PathStep(44, true), PathStep(501, true), PathStep(0, true))
        private val accountKey: ByteArray =
            WalletKeyAccess(PipelineFuzz.seed).publicKey(Curve.ED25519_SLIP10, Path(accountPath)).bytes

        /** A legacy message is three header bytes and a one-byte account count before its first account key, the fee payer. */
        private const val PAYER_OFFSET = 4

        private fun run(cbor: ByteArray): Reach {
            val request = PipelineFuzz.request(SolSignRequest.UR_TYPE, cbor) ?: return Reach.REFUSED
            val decoded = app.decode(request) as? SolanaDecoded.Ok ?: return Reach.PARSED
            // The checks the app makes before the review (VaultSignPorts.solanaPrepare).
            if (decoded.sol.sourceFingerprint != PipelineFuzz.masterFingerprint) return Reach.PARSED
            val index = SolanaRequestCheck.accountIndexOf(decoded.sol.derivationPath)
            if (index != 0) return Reach.PARSED
            val checked = SolanaRequestCheck.checkSigner(
                decoded.sol, decoded.signData, decoded.instructions, index, accountKey, unknownCalls = UnknownCallPolicy.REFUSE,
            )
            val send = (checked as? SolanaRequestCheck.Result.Ok)?.review ?: return Reach.PARSED
            // A cancel signed with the send (#2806) is checked under the same rules and shown beside it (VaultSignPorts.solanaPrepare).
            val cancel = decoded.cancel?.let { read ->
                val cancelChecked = SolanaRequestCheck.checkSigner(
                    read.request, read.signData, read.instructions, index, accountKey, unknownCalls = UnknownCallPolicy.REFUSE,
                )
                (cancelChecked as? SolanaRequestCheck.Result.Ok)?.review?.let { SolanaCancelShape.of(send, it) } ?: return Reach.PARSED
            }
            val review = cancel?.let { SolanaCancelShape.shownIn(send.toReview(), it, "Account") } ?: send.toReview()
            val approval = PipelineFuzz.approve(review, request, index) ?: return Reach.REVIEWED
            return try {
                app.sign(decoded, approval, PipelineFuzz.keys(app))
                Reach.SIGNED
            } catch (e: IllegalArgumentException) {
                Reach.REVIEWED
            }
        }

        private fun request(signData: ByteArray, cancel: ByteArray? = null): ByteArray {
            val frames = SolSignRequestEncoder.encode(
                SolSignRequest(
                    requestId = ByteArray(16) { 0x11 },
                    signData = signData,
                    derivationPath = accountPath,
                    sourceFingerprint = PipelineFuzz.masterFingerprint,
                    address = accountKey,
                    origin = "Lumio",
                    signType = SolSignType.TRANSACTION,
                    cancelSignData = cancel,
                ),
                maxFragment = 4096,
            )
            return URDecoder.decode(frames.first()).cborBytes
        }

        @JvmStatic
        fun seeds(): List<ByteArray> {
            val transfer = SolanaVectors["legacy-sol-transfer"]
            accountKey.copyInto(transfer, PAYER_OFFSET)
            // A send from the account's durable nonce and its cancel at the same nonce value, as Lumio builds the pair.
            val nonceValue = ByteArray(32) { 0x17 }
            val send = SolanaNonce.transferMessage(accountKey, ByteArray(32) { 0x21 }, 1_000L, nonceValue)
            return listOf(request(transfer), request(send, SolanaNonce.cancelMessage(accountKey, nonceValue)))
        }
    }
}
