package app.lensly.core.btc

import app.airvault.chains.bitcoin.bitcoinManifest
import app.airvault.chains.bitcoin.signer.BtcPsbt
import app.airvault.chains.bitcoin.signer.InputVerificationPolicy
import app.airvault.chains.bitcoin.signer.toReview
import app.airvault.core.model.FieldPath
import app.airvault.core.model.NetworkLabel
import app.airvault.core.model.Review
import fr.acinq.bitcoin.Bitcoin
import fr.acinq.bitcoin.psbt.Psbt
import kotlin.test.assertEquals
import org.junit.Test

/**
 * FS-656 property 1 for Bitcoin, from real PSBT bytes: every field that the signatures of a request commit to is shown in a review row or
 * excluded with a reason. Each fixture PSBT is serialized, parsed back with [BtcPsbt.parse], and reviewed under the policy it is signed under.
 * The signed fields are read from the parsed request, not from the review.
 *
 * This test fails while the spent script of a signed input is neither shown nor excluded. An ECDSA digest commits to that script through its
 * scriptCode, and a taproot digest commits to every input's script (sha_scriptpubkeys). See docs/formal-verification/fs-656-shown-equals-signed.md.
 */
class BtcSignedBytesFromReviewTest {
    private val seed = BitcoinVectors.seed()
    private val testnet4 = BtcNetwork.TESTNET4
    private val chain = bitcoinManifest.networks.single { it.testnet }.chainId
    private val network = NetworkLabel(name = "Bitcoin Testnet4", testnet = true, detail = null)

    /** A PSBT, the account whose keys sign its owned inputs, and the input policy the request is reviewed under. */
    private class Fixture(val name: String, val psbt: Psbt, val account: BtcAccount, val policy: InputVerificationPolicy)

    @Test
    fun everySignedBitcoinFieldIsShownOrExcluded() {
        val gaps = fixtures().associate { fixture ->
            val parsed = BtcPsbt.parse(Psbt.write(fixture.psbt).toByteArray())
            val btc = BtcFixtures.signerOf(fixture.account, seed, fixture.policy).review(parsed)
            val signed = btc.inputs.filter { it.ownerPath != null }.map { it.index }
            val review = btc.toReview(
                chain = chain,
                network = network,
                scriptType = fixture.account.scriptType.name,
                from = fixture.account.receiveAddress(0),
            )
            fixture.name to (signedFields(parsed, signed, fixture.account) - review.coveredFields()).map { it.value }.sorted()
        }.filterValues { it.isNotEmpty() }
        assertEquals(emptyMap<String, List<String>>(), gaps, "signed fields that no row shows and no exclusion names")
    }

    /** One single-input PSBT per Script Type, with and without its previous transaction, and a request with a foreign input between two owned inputs. */
    private fun fixtures(): List<Fixture> = buildList<Fixture> {
        for (type in ScriptType.entries) {
            val account = BtcAccount.fromSeed(seed, testnet4, type)
            for (withPrevious in listOf(true, false)) {
                // A legacy input always carries its previous transaction, so it has no witness-only variant.
                if (type == ScriptType.LEGACY && !withPrevious) continue
                val spend = BtcFixtures.Spend(BtcFixtures.funding(account, 0, 0, 100_000L), account, 0, 0)
                val psbt = BtcFixtures.psbt(
                    listOf(spend),
                    BtcFixtures.paying(account, paid = 30_000L, change = 60_000L),
                    withPreviousTransaction = withPrevious,
                )
                // A witness UTXO alone verifies nothing, so only the weaker input policy reviews it.
                val policy = if (withPrevious) InputVerificationPolicy.STRICT else InputVerificationPolicy.SEGWIT_WITNESS_UTXO_WITH_WARNING
                add(Fixture("${type.name} previousTransaction=$withPrevious", psbt, account, policy))
            }
        }
        val account = BtcAccount.fromSeed(seed, testnet4, ScriptType.NATIVE_SEGWIT)
        val foreign = BtcAccount.fromSeed(ByteArray(16) { 9 }, testnet4, ScriptType.NATIVE_SEGWIT)
        val spends = listOf(
            BtcFixtures.Spend(BtcFixtures.funding(account, 0, 0, 40_000L, salt = 1), account, 0, 0),
            BtcFixtures.Spend(BtcFixtures.funding(foreign, 0, 0, 30_000L, salt = 2), foreign, 0, 0),
            BtcFixtures.Spend(BtcFixtures.funding(account, 1, 2, 70_000L, salt = 3), account, 1, 2),
        )
        val psbt = BtcFixtures.psbt(spends, BtcFixtures.paying(account, paid = 100_000L, change = 35_000L))
        add(Fixture("NATIVE_SEGWIT two owned inputs and a foreign input", psbt, account, InputVerificationPolicy.STRICT))
    }

    /**
     * The fields the digests of the [signed] inputs commit to, by path, read from the parsed request. Every digest covers the version, the
     * locktime, each input's previous output, amount, sequence and sighash type, and each output's amount and address or script. A taproot
     * digest also commits to every input's script, and an ECDSA digest commits to the script of each signed input, through its scriptCode.
     */
    private fun signedFields(psbt: Psbt, signed: List<Int>, account: BtcAccount): Set<FieldPath> {
        val tx = psbt.global.tx
        val scripted = if (account.scriptType == ScriptType.TAPROOT) tx.txIn.indices.toList() else signed
        return buildSet {
            add(FieldPath("bitcoin.version"))
            add(FieldPath("bitcoin.locktime"))
            tx.txIn.indices.forEach { i ->
                add(FieldPath("bitcoin.input.$i.prevout"))
                add(FieldPath("bitcoin.input.$i.amount"))
                add(FieldPath("bitcoin.input.$i.sequence"))
                add(FieldPath("bitcoin.input.$i.sighash"))
            }
            tx.txOut.forEachIndexed { j, txOut ->
                add(FieldPath("bitcoin.output.$j.amount"))
                val address = Bitcoin.addressFromPublicKeyScript(account.network.chain.chainHash, txOut.publicKeyScript.toByteArray()).right
                add(FieldPath("bitcoin.output.$j.${if (address != null) "address" else "script"}"))
            }
            scripted.forEach { add(FieldPath("bitcoin.input.$it.script")) }
        }
    }

    /** Every path a review row shows and every path an exclusion names. */
    private fun Review.coveredFields(): Set<FieldPath> =
        (facts + sections.flatMap { it.rows }).mapNotNullTo(HashSet()) { it.field } + coverage.excluded.keys
}
