package app.lensly.fuzz

import app.airvault.chains.bitcoin.signer.BitcoinDecoded
import app.airvault.chains.bitcoin.signer.BitcoinSigner
import app.airvault.chains.bitcoin.signer.BtcCancelShape
import app.airvault.chains.bitcoin.signer.BtcPsbt
import app.airvault.chains.bitcoin.signer.BtcRefusedException
import app.airvault.chains.bitcoin.signer.InputVerificationPolicy
import app.airvault.chains.bitcoin.signer.chainOfAccount
import app.airvault.chains.bitcoin.signer.toReview
import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcFixtures
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.BtcSignedFixtures
import app.lensly.core.btc.BtcSigner
import app.lensly.core.btc.ScriptType
import app.lensly.core.wallet.WalletKeyAccess
import com.code_intelligence.jazzer.junit.FuzzTest
import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.Satoshi
import fr.acinq.bitcoin.Transaction
import fr.acinq.bitcoin.TxOut
import fr.acinq.bitcoin.psbt.DataEntry
import fr.acinq.bitcoin.psbt.Psbt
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
        assertEquals(Reach.SIGNED, run(BtcPsbt.cborOf(sendWithCancel())), "a send with its cancel")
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
                val send = reviewer.review(decoded.psbt, decoded.scripts)
                val shown = send.toReview(
                    chain = BtcSignedFixtures.chainOf(network),
                    network = BtcSignedFixtures.labelOf(network),
                    scriptType = scriptType.name,
                    from = "the account",
                )
                // A cancel the PSBT carries (#2806) is reviewed by the same signer and shown beside the send, or the request is refused.
                val cancel = if (BtcCancelShape.carries(decoded.psbt)) {
                    val read = decoded.cancel ?: return Reach.PARSED
                    BtcCancelShape.of(send, reviewer.review(read.psbt, read.scripts)) ?: return Reach.PARSED
                } else {
                    null
                }
                val review = cancel?.let { BtcCancelShape.shownIn(shown, it, "Account") } ?: shown
                val approval = PipelineFuzz.approve(review, narrowed, path[2].index) ?: return Reach.REVIEWED
                app.sign(decoded, approval, PipelineFuzz.keys(app))
                Reach.SIGNED
            } catch (e: BtcRefusedException) {
                Reach.PARSED
            } catch (e: IllegalArgumentException) {
                Reach.PARSED
            }
        }

        /** A send of one coin that carries its cancel as Lumio sends it: the same coin back to the account's change at a higher fee. */
        private fun sendWithCancel(): Psbt {
            val account = BtcAccount.fromSeed(PipelineFuzz.seed, BtcSignedFixtures.testnet4, ScriptType.NATIVE_SEGWIT)
            val spends = listOf(BtcFixtures.Spend(BtcFixtures.funding(account, 0, 0, 100_000L), account, 0, 0))
            val send = BtcFixtures.psbt(spends, BtcFixtures.paying(account, paid = 30_000L, change = 60_000L))
            val cancel = send.global.tx.copy(txOut = listOf(TxOut(Satoshi(80_000L), ByteVector(account.scriptPubKey(1, 0)))))
            val entry = DataEntry(BtcCancelShape.KEY, ByteVector(Transaction.write(cancel)))
            return send.copy(global = send.global.copy(unknown = send.global.unknown + entry))
        }

        @JvmStatic
        fun seeds(): List<ByteArray> = (BtcSignedFixtures.fixtures().map { it.psbt } + sendWithCancel()).map(BtcPsbt::cborOf)
    }
}
