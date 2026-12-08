package app.lensly.core.btc

import app.airvault.chains.bitcoin.signer.BitcoinRefusals
import app.airvault.chains.bitcoin.signer.BitcoinRequestParser
import app.airvault.chains.bitcoin.signer.BtcParsedScripts
import app.airvault.chains.bitcoin.signer.BtcPsbt
import app.airvault.chains.bitcoin.signer.NOT_A_PSBT
import app.airvault.core.signer.ParseOutcome
import app.lensly.core.parse.ParserLimits
import app.lensly.core.wallet.WalletKeyAccess
import com.sparrowwallet.hummingbird.registry.CryptoPSBT
import app.airvault.chains.bitcoin.signer.BtcRefusal
import app.airvault.chains.bitcoin.signer.BtcRefusedException
import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.Satoshi
import fr.acinq.bitcoin.SigHash
import fr.acinq.bitcoin.TxOut
import fr.acinq.bitcoin.psbt.Input
import fr.acinq.bitcoin.psbt.Psbt
import java.util.Random
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.junit.Test

class BitcoinRefusalListTest {
    private val seed = BitcoinVectors.seed()
    private val native = BtcAccount.fromSeed(seed, BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT)

    private fun spends() = listOf(
        BtcFixtures.Spend(BtcFixtures.funding(native, 0, 0, 100_000L, salt = 1), native, 0, 0),
        BtcFixtures.Spend(BtcFixtures.funding(native, 0, 1, 50_000L, salt = 2), native, 0, 1),
    )

    private fun outputs() = listOf(TxOut(Satoshi(140_000L), ByteVector(native.scriptPubKey(0, 5))))

    /** A signing rule names the input it refuses, the position the review shows: that sentence stays, with no fallback (#2021). */
    @Test
    fun aSecondInputWithASighashOtherThanAllKeepsTheSentenceThatNamesIt() {
        val psbt = BtcFixtures.psbt(spends(), outputs())
        val none = psbt.copy(
            inputs = psbt.inputs.mapIndexed { index, input ->
                if (index == 1) (input as Input.WitnessInput.PartiallySignedWitnessInput).copy(sighashType = SigHash.SIGHASH_NONE) else input
            },
        )

        val refusal = assertFailsWith<BtcRefusedException> { BtcFixtures.signerOf(native, seed).sign(none, BtcParsedScripts.of(none), WalletKeyAccess(seed)) }.refusal

        assertEquals(BtcRefusal.SighashNotAll(1), refusal)
        assertEquals("Input 1 is signed with a sighash type other than ALL.", refusal.reason)
    }

    /** The signing library's own text is not shown: it is a run-time text (#2021). */
    @Test
    fun aSigningFailureNamesTheInputAndNoDetail() {
        val reason = BtcRefusal.SigningFailed(2, "the taproot input has no internal key").reason

        assertEquals("Input 2 could not be signed.", reason)
    }

    /**
     * The reason shown for the PSBT [bytes] read through the real path: the parser, then the review of [native]. Null when it is accepted, or
     * when the review throws something else, which the app answers with its own fixed sentence.
     */
    private fun refusalOf(bytes: ByteArray): BtcRefusalOrText? {
        val ur = CryptoPSBT(bytes).toUR()
        val parsed = when (val outcome = BitcoinRequestParser.parse(ur.type, ur.cborBytes, ParserLimits())) {
            is ParseOutcome.Refused -> return BtcRefusalOrText(null, outcome.reason)
            is ParseOutcome.Parsed -> outcome.request
        }
        return try {
            BtcFixtures.signerOf(native, seed).review(BtcPsbt.parse(BtcPsbt.requestPsbt(parsed.body)))
            null
        } catch (e: BtcRefusedException) {
            BtcRefusalOrText(e.refusal, e.refusal.reason)
        } catch (e: RuntimeException) {
            null
        }
    }

    private class BtcRefusalOrText(val refusal: BtcRefusal?, val reason: String)

    /** A rule that names the position of an input: outside the list, since the number is the position the review shows (#2021). */
    private fun namesAnInput(refusal: BtcRefusal?): Boolean = refusal is BtcRefusal.MissingPreviousTransaction ||
        refusal is BtcRefusal.PreviousTransactionMismatch || refusal is BtcRefusal.ScriptTypeNotUsed ||
        refusal is BtcRefusal.SegwitWithoutWitness || refusal is BtcRefusal.InputOutsideAccount ||
        refusal is BtcRefusal.InconsistentOwnership || refusal is BtcRefusal.SighashNotAll ||
        refusal is BtcRefusal.AlreadyFinalized || refusal is BtcRefusal.DuplicateInput

    @Test
    fun aPsbtTheReaderRefusesIsRefusedWithAMemberOfTheListAndNoInputNumber() {
        val bytes = Psbt.write(BtcFixtures.psbt(spends(), outputs())).toByteArray()

        val refused = checkNotNull(refusalOf(bytes.copyOf(bytes.size / 2)))

        assertEquals(NOT_A_PSBT, refused.reason)
        assertTrue(refused.reason in BitcoinRefusals.LIST)
    }

    /** Seeded changes to a well-formed PSBT, through the parser and the review: every refusal is on the list or names an input by position. */
    @Test
    fun everyRefusalOfAChangedPsbtIsAMemberOfTheListOrNamesAnInput() {
        val base = Psbt.write(BtcFixtures.psbt(spends(), outputs())).toByteArray()
        assertEquals(null, refusalOf(base))
        var refused = 0
        for (seed in 0 until 300) {
            val random = Random(seed.toLong())
            val bytes = when (seed % 4) {
                0 -> base.copyOf().also { val at = random.nextInt(it.size); it[at] = (it[at].toInt() xor (1 shl random.nextInt(8))).toByte() }
                1 -> base.copyOf().also { it[random.nextInt(it.size)] = random.nextInt(256).toByte() }
                2 -> base.copyOf(random.nextInt(base.size))
                else -> base + ByteArray(1 + random.nextInt(16)).also(random::nextBytes)
            }
            val refusal = refusalOf(bytes) ?: continue
            refused++
            assertTrue(refusal.reason in BitcoinRefusals.LIST || namesAnInput(refusal.refusal), "seed $seed: ${refusal.reason}")
        }
        println("Bitcoin seeded changes: 300 cases, $refused refused")
        assertTrue(refused >= 100, "$refused refused")
    }
}
