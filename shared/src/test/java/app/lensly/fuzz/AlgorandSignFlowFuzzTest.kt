package app.lensly.fuzz

import app.airvault.chains.algorand.AlgoAddress
import app.airvault.chains.algorand.AlgoSignRequest
import app.airvault.chains.algorand.AlgoSignRequestEncoder
import app.airvault.chains.algorand.AlgoSignType
import app.airvault.chains.algorand.AlgorandNetwork
import app.airvault.chains.algorand.Payment
import app.airvault.chains.algorand.signer.AlgoTxnDecoder
import app.airvault.chains.algorand.signer.AlgorandCancelShape
import app.airvault.chains.algorand.signer.AlgorandDecoded
import app.airvault.chains.algorand.signer.AlgorandRequestCheck
import app.airvault.chains.algorand.signer.AlgorandSigner
import app.airvault.chains.algorand.signer.toReview
import app.airvault.core.model.Curve
import app.lensly.core.algorand.AlgoTxnEncoder
import app.lensly.core.algorand.AlgoTxnVectors
import app.lensly.core.wallet.WalletKeyAccess
import com.code_intelligence.jazzer.junit.FuzzTest
import com.sparrowwallet.hummingbird.URDecoder
import kotlin.test.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.provider.MethodSource

/**
 * A scanned `ur:algo-sign-request` through the sandbox scan, the Algorand decode, the request check and its review, the approval and the
 * signature. The input is the request's CBOR. Only the refusals the sign flow shows are caught, so any other exception fails the run.
 */
class AlgorandSignFlowFuzzTest {

    @MethodSource("seeds")  // Jazzer requires @FuzzTest to be the last annotation on the method.
    @FuzzTest(maxDuration = "15m")
    fun algoSignRequestIsScannedReviewedAndSigned(bytes: ByteArray) {
        run(bytes)
    }

    @Test
    fun everySeedIsSigned() {
        seeds().forEachIndexed { index, seed -> assertEquals(Reach.SIGNED, run(seed), "seed $index") }
    }

    companion object {
        private val accountPath = WalletKeyAccess.algorandPath(0)
        private val accountKey: ByteArray =
            WalletKeyAccess(PipelineFuzz.seed).publicKey(Curve.ED25519_BIP32, accountPath).bytes

        private fun run(cbor: ByteArray): Reach {
            val request = PipelineFuzz.request(AlgoSignRequest.UR_TYPE, cbor) ?: return Reach.REFUSED
            val decoded = AlgorandSigner.decode(request) as? AlgorandDecoded.Ok ?: return Reach.PARSED
            // The checks the app makes before the review (VaultSignPorts).
            if (decoded.algo.sourceFingerprint != PipelineFuzz.masterFingerprint) return Reach.PARSED
            val index = AlgorandRequestCheck.accountIndexOf(decoded.algo.derivationPath)
            if (index != 0) return Reach.PARSED
            val checked = AlgorandRequestCheck.checkSigner(decoded.algo.signData, decoded.txn, index, accountKey)
            val send = (checked as? AlgorandRequestCheck.Result.Ok)?.review ?: return Reach.PARSED
            // A cancel signed with the send (#2806) is checked under the same rules and shown beside it (VaultSignPorts.algorandPrepare).
            val cancel = decoded.cancel?.let { txn ->
                val bytes = checkNotNull(decoded.algo.cancelSignData)
                val cancelChecked = AlgorandRequestCheck.checkSigner(bytes, txn, index, accountKey)
                (cancelChecked as? AlgorandRequestCheck.Result.Ok)?.review?.let { AlgorandCancelShape.of(send, it) } ?: return Reach.PARSED
            }
            val review = cancel?.let { AlgorandCancelShape.shownIn(send.toReview(), it, "Account") } ?: send.toReview()
            val approval = PipelineFuzz.approve(review, request, index) ?: return Reach.REVIEWED
            return try {
                AlgorandSigner.sign(decoded, approval, PipelineFuzz.keys(AlgorandSigner))
                Reach.SIGNED
            } catch (e: IllegalArgumentException) {
                Reach.REVIEWED
            }
        }

        /** The SDK vector [name], with the wallet's account 0 as its sender. */
        private fun fromAccount(name: String): ByteArray {
            val raw = AlgoTxnVectors.valid().single { it.name == name }.raw.copyOf()
            val sender = AlgoTxnDecoder.decode(raw).sender
            for (start in 0..raw.size - sender.size) {
                if (raw.copyOfRange(start, start + sender.size).contentEquals(sender)) accountKey.copyInto(raw, start)
            }
            return raw
        }

        /** A payment with a lease from the wallet's account 0: the send of the pair when it pays another account, its cancel when 0 to itself. */
        private fun payment(receiver: ByteArray, amount: ULong, fee: ULong): ByteArray = AlgoTxnEncoder.encodePayment(
            Payment(
                sender = accountKey,
                fee = fee,
                firstValid = 1_000UL,
                lastValid = 2_000UL,
                genesisId = AlgorandNetwork.MAINNET.genesisId,
                genesisHash = AlgorandNetwork.MAINNET.genesisHash,
                note = ByteArray(0),
                lease = ByteArray(32) { 0x17 },
                group = null,
                rekeyTo = null,
                receiver = receiver,
                amount = amount,
                closeTo = null,
            ),
        )

        private fun request(signData: ByteArray, cancel: ByteArray? = null): ByteArray {
            val frames = AlgoSignRequestEncoder.encode(
                AlgoSignRequest(
                    requestId = ByteArray(16) { 0x11 },
                    signData = signData,
                    derivationPath = accountPath.steps,
                    sourceFingerprint = PipelineFuzz.masterFingerprint,
                    address = AlgoAddress.encode(accountKey),
                    origin = "Lumio",
                    signType = AlgoSignType.TRANSACTION,
                    cancelSignData = cancel,
                ),
                maxFragment = 4096,
            )
            return URDecoder.decode(frames.first()).cborBytes
        }

        @JvmStatic
        fun seeds(): List<ByteArray> = listOf("pay_basic", "axfer").map { request(fromAccount(it)) } +
            request(payment(ByteArray(32) { 0x21 }, amount = 2_000_000UL, fee = 1_000UL), cancel = payment(accountKey, amount = 0UL, fee = 10_000UL))
    }
}
