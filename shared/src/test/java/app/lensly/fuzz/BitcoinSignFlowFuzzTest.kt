package app.lensly.fuzz

import app.airvault.chains.bitcoin.signer.BitcoinDecoded
import app.airvault.chains.bitcoin.signer.BitcoinSigner
import app.airvault.chains.bitcoin.signer.BtcPsbt
import app.airvault.chains.bitcoin.signer.BtcRefusedException
import app.airvault.chains.bitcoin.signer.InputVerificationPolicy
import app.airvault.chains.bitcoin.signer.chainOfAccount
import app.airvault.chains.bitcoin.signer.toReview
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.BtcSignedFixtures
import app.lensly.core.btc.BtcSigner
import app.lensly.core.btc.ScriptType
import app.lensly.core.wallet.WalletKeyAccess
import com.code_intelligence.jazzer.junit.FuzzTest
import kotlin.test.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.provider.MethodSource

/**
 * A scanned `ur:crypto-psbt` through the sandbox scan, the Bitcoin decode, the signer's review, the approval and the signature. The input is
 * the CBOR of the PSBT. Only the refusals the sign flow shows are caught, so any other exception fails the run.
 */
class BitcoinSignFlowFuzzTest {

    @MethodSource("seeds")  // Jazzer requires @FuzzTest to be the last annotation on the method.
    @FuzzTest(maxDuration = "15m")
    fun psbtIsScannedReviewedAndSigned(bytes: ByteArray) {
        run(bytes)
    }

    /** The fixtures that the default input policy signs. A witness-only fixture is refused under it, and stays a seed of the refusal. */
    @Test
    fun everySeedWithItsPreviousTransactionsIsSigned() {
        BtcSignedFixtures.fixtures().filter { it.policy == InputVerificationPolicy.STRICT }.forEach {
            assertEquals(Reach.SIGNED, run(BtcPsbt.cborOf(it.psbt)), it.name)
        }
    }

    companion object {
        private val app = BitcoinSigner()

        private fun run(cbor: ByteArray): Reach {
            val request = PipelineFuzz.request(BtcPsbt.UR_TYPE, cbor) ?: return Reach.REFUSED
            // VaultSignPorts.bitcoinPrepare keeps the signer references of the routed wallet and names the chain of its account.
            val signers = request.header.signers.filter { it.fingerprint == PipelineFuzz.masterFingerprint }
            val signer = signers.singleOrNull() ?: return Reach.PARSED
            val narrowed = request.copy(header = request.header.copy(signers = signers, chain = chainOfAccount(signer)))
            val decoded: BitcoinDecoded = app.decode(narrowed)
            val path = signer.path.takeIf { steps -> steps.size == 3 && steps.all { it.hardened } } ?: return Reach.PARSED
            val scriptType = ScriptType.entries.firstOrNull { it.purpose == path[0].index } ?: return Reach.PARSED
            val network = BtcNetwork.entries.firstOrNull { it.coinType == path[1].index } ?: return Reach.PARSED
            val reviewer = BtcSigner(
                network, scriptType, path[2].index, PipelineFuzz.masterFingerprint.toLong() and 0xFFFF_FFFFL, WalletKeyAccess(PipelineFuzz.seed),
            )
            return try {
                val review = reviewer.review(decoded.psbt, decoded.scripts).toReview(
                    chain = BtcSignedFixtures.chainOf(network),
                    network = BtcSignedFixtures.labelOf(network),
                    scriptType = scriptType.name,
                    from = "the account",
                )
                val approval = PipelineFuzz.approve(review, narrowed, path[2].index) ?: return Reach.REVIEWED
                app.sign(decoded, approval, PipelineFuzz.keys(app))
                Reach.SIGNED
            } catch (e: BtcRefusedException) {
                Reach.PARSED
            } catch (e: IllegalArgumentException) {
                Reach.PARSED
            }
        }

        @JvmStatic
        fun seeds(): List<ByteArray> = BtcSignedFixtures.fixtures().map { BtcPsbt.cborOf(it.psbt) }
    }
}
