package app.lensly.core.btc

import app.airvault.chains.bitcoin.signer.BtcOutputScript
import app.airvault.chains.bitcoin.signer.BtcPsbt
import app.airvault.chains.bitcoin.signer.BtcReview
import app.airvault.chains.bitcoin.signer.InputVerificationPolicy
import app.airvault.chains.bitcoin.signer.UNVERIFIED_AMOUNTS_CODE
import app.airvault.core.model.Danger
import app.airvault.core.model.FieldPath
import app.airvault.core.model.Review
import app.airvault.core.model.checked
import app.lensly.core.btc.BtcSignedFixtures.fixtures
import app.lensly.core.btc.BtcSignedFixtures.reviewOf
import app.lensly.core.btc.BtcSignedFixtures.seed
import app.lensly.core.btc.BtcSignedFixtures.signedRequest
import fr.acinq.bitcoin.Bitcoin
import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.OutPoint
import fr.acinq.bitcoin.Satoshi
import fr.acinq.bitcoin.Script
import fr.acinq.bitcoin.SigHash
import fr.acinq.bitcoin.Transaction
import fr.acinq.bitcoin.TxIn
import fr.acinq.bitcoin.TxOut
import fr.acinq.bitcoin.psbt.Psbt
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test

/** The BIP143 sigversion of a witness v0 digest, and the base sigversion of a legacy digest, as bitcoin-kmp's hashForSigning takes them. */
private const val SIGVERSION_BASE = 0
private const val SIGVERSION_WITNESS_V0 = 1

/**
 * FS-656 property 1 for Bitcoin, from real PSBT bytes. Each fixture PSBT is serialized, parsed back with [BtcPsbt.parse], and reviewed
 * under the policy it is signed under. The fields come from the parsed request, and the digests come from the calls the signer makes to
 * its key access.
 */
class BtcSignedBytesFromReviewTest {
    /** Every field that a signed digest commits to is in the review's decoded set, and is shown in a review row or excluded with a reason. */
    @Test
    fun everySignedBitcoinFieldIsShownOrExcluded() {
        val reviews = fixtures().map { fixture ->
            val parsed = BtcPsbt.parse(Psbt.write(fixture.psbt).toByteArray())
            val btc = BtcFixtures.signerOf(fixture.account, seed, fixture.policy).review(parsed)
            val signed = btc.inputs.filter { it.ownerPath != null }.map { it.index }
            Triple(fixture.name, signedFields(parsed, signed, fixture.account), reviewOf(btc, fixture))
        }
        fun gaps(missing: (Set<FieldPath>, Review) -> Set<FieldPath>) = reviews.associate { (name, fields, review) ->
            name to missing(fields, review).map { it.value }.sorted()
        }.filterValues { it.isNotEmpty() }
        assertEquals(emptyMap<String, List<String>>(), gaps { fields, review -> fields - review.coverage.decoded }, "signed fields not decoded")
        assertEquals(
            emptyMap<String, List<String>>(),
            gaps { fields, review -> fields - review.coveredFields() },
            "signed fields that no row shows and no exclusion names",
        )
    }

    /** The digest each signature commits to, rebuilt from the covered values alone, equals the digest the signer passes to its keys. */
    @Test
    fun theCoveredFieldsRebuildTheDigestEachSignatureCommitsTo() {
        for (fixture in fixtures()) {
            val (parsed, btc, digests) = signedRequest(fixture)
            val covered = reviewOf(btc, fixture).coveredFields()
            val values = decodedValues(parsed, fixture.account).filterKeys { it in covered }
            val owned = btc.inputs.filter { it.ownerPath != null }.map { it.index }
            assertTrue(digests.isNotEmpty(), "${fixture.name}: the signer signed nothing")
            assertEquals(owned.size, digests.size, "${fixture.name}: one digest per owned input")
            owned.zip(digests).forEach { (index, digest) ->
                assertContentEquals(digest, rebuiltDigest(values, index, fixture, btc), "${fixture.name}: input $index")
            }
        }
    }

    /** The check has teeth: a changed output amount, which the review shows, changes the rebuilt digest and so no longer matches. */
    @Test
    fun aChangedShownValueMakesTheRebuiltDigestMismatch() {
        val fixture = fixtures().first { it.name == "NATIVE_SEGWIT previousTransaction=true" }
        val (parsed, btc, digests) = signedRequest(fixture)
        val covered = reviewOf(btc, fixture).coveredFields()
        val values = decodedValues(parsed, fixture.account).filterKeys { it in covered }
        val amount = FieldPath("bitcoin.output.0.amount")
        val changed = values + (amount to (values.getValue(amount) as Long) + 1L)
        val rebuilt = rebuiltDigest(changed, 0, fixture, btc)
        assertFalse(digests.single().contentEquals(rebuilt), "a changed shown amount must change the digest")
    }

    /** Each exclusion carries its part of the review: removing any one leaves a decoded field unaccounted for, so the review is blocked. */
    @Test
    fun removingAnyExclusionBlocksTheReview() {
        for (fixture in fixtures()) {
            val review = reviewOf(signedRequest(fixture).second, fixture)
            assertTrue(review.coverage.excluded.isNotEmpty(), "${fixture.name}: nothing is excluded")
            for (key in review.coverage.excluded.keys) {
                val without = review.copy(coverage = review.coverage.copy(excluded = review.coverage.excluded - key)).checked()
                assertTrue(
                    without.warnings.any { it.level == Danger.BLOCK && it.code == "coverage" },
                    "${fixture.name}: removing the exclusion of ${key.value} does not block the review",
                )
            }
        }
    }

    /** The unverified-amounts warning stays on the review for a request whose inputs are given only as witness UTXOs. */
    @Test
    fun witnessUtxoOnlyInputsKeepTheUnverifiedAmountsWarning() {
        val witnessOnly = fixtures().filter { it.policy == InputVerificationPolicy.SEGWIT_WITNESS_UTXO_WITH_WARNING }
        assertTrue(witnessOnly.isNotEmpty())
        for (fixture in witnessOnly) {
            val review = reviewOf(signedRequest(fixture).second, fixture)
            val codes = review.warnings.map { it.code }
            assertTrue(UNVERIFIED_AMOUNTS_CODE in codes, "${fixture.name}: the unverified amounts warning is missing")
        }
    }

    /**
     * The fields the digests of the [signed] inputs commit to, by path, read from the parsed request. Every digest covers the version, the
     * locktime, each input's previous output, amount, sequence and sighash type, and each output's amount and address or script. A taproot
     * digest also commits to every input's script, and an ECDSA digest commits to the script of each signed input, through its scriptCode.
     */
    private fun signedFields(psbt: Psbt, signed: List<Int>, account: BtcAccount): Set<FieldPath> {
        val tx = psbt.global.tx
        val scripted = if (account.scriptType == ScriptType.TAPROOT) tx.txIn.indices.toList() else signed
        val spent = BtcPsbt.spentOutputs(psbt).map { checkNotNull(it) }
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
                add(outputField(account, j, txOut))
            }
            scripted.forEach { add(inputScriptField(account, it, spent[it].publicKeyScript.toByteArray())) }
        }
    }

    /**
     * The values the parsed request carries, by path: the version and locktime, and each input's previous output, sequence, amount, sighash
     * type and spent script, and each output's amount and its address or script. An input without a sighash type has the default of its
     * Script Type, which the signer uses for it.
     */
    private fun decodedValues(psbt: Psbt, account: BtcAccount): Map<FieldPath, Any> {
        val tx = psbt.global.tx
        val spent = BtcPsbt.spentOutputs(psbt).map { checkNotNull(it) }
        return buildMap<FieldPath, Any> {
            put(FieldPath("bitcoin.version"), tx.version)
            put(FieldPath("bitcoin.locktime"), tx.lockTime)
            tx.txIn.forEachIndexed { i, txIn ->
                put(FieldPath("bitcoin.input.$i.prevout"), txIn.outPoint)
                put(FieldPath("bitcoin.input.$i.sequence"), txIn.sequence)
                put(FieldPath("bitcoin.input.$i.amount"), spent[i].amount.sat)
                put(FieldPath("bitcoin.input.$i.sighash"), psbt.inputs[i].sighashType ?: defaultSighash(account.scriptType))
                val script = spent[i].publicKeyScript.toByteArray()
                put(inputScriptField(account, i, script), script)
            }
            tx.txOut.forEachIndexed { j, txOut ->
                put(FieldPath("bitcoin.output.$j.amount"), txOut.amount.sat)
                put(outputField(account, j, txOut), txOut.publicKeyScript.toByteArray())
            }
        }
    }

    /**
     * The digest input [index] commits to, rebuilt from [values] with the calls the signer makes: the BIP341 key-path digest of a taproot
     * input, and the legacy or BIP143 digest of an ECDSA input. A P2WPKH input's scriptCode comes from its spent script. A nested input's
     * scriptCode is the P2PKH of its account key, because no decoded field holds its redeem script; its exclusion names that account key.
     */
    private fun rebuiltDigest(values: Map<FieldPath, Any>, index: Int, fixture: SignedFixture, btc: BtcReview): ByteArray {
        fun value(path: String): Any = checkNotNull(values[FieldPath(path)]) { "signed field $path is not among the reviewed fields" }
        val inputs = btc.inputs.indices.map { i ->
            val field = if (btc.inputs[i].spentScript is BtcOutputScript.Paid) "address" else "script"
            Pair(value("bitcoin.input.$i.amount") as Long, value("bitcoin.input.$i.$field") as ByteArray)
        }
        val txIn = btc.inputs.indices.map { i ->
            TxIn(value("bitcoin.input.$i.prevout") as OutPoint, ByteVector.empty, value("bitcoin.input.$i.sequence") as Long)
        }
        val txOut = btc.outputs.indices.map { j ->
            val field = if (btc.outputs[j].address != null) "address" else "script"
            TxOut(Satoshi(value("bitcoin.output.$j.amount") as Long), ByteVector(value("bitcoin.output.$j.$field") as ByteArray))
        }
        val tx = Transaction(value("bitcoin.version") as Long, txIn, txOut, value("bitcoin.locktime") as Long)
        val sighash = value("bitcoin.input.$index.sighash") as Int
        val (amount, script) = inputs[index]
        return when (fixture.account.scriptType) {
            ScriptType.TAPROOT -> {
                val prevouts = inputs.map { (inputAmount, inputScript) -> TxOut(Satoshi(inputAmount), ByteVector(inputScript)) }
                tx.hashForSigningTaprootKeyPath(index, prevouts, sighash).toByteArray()
            }
            ScriptType.LEGACY -> tx.hashForSigning(index, script, sighash, Satoshi(amount), SIGVERSION_BASE)
            ScriptType.NATIVE_SEGWIT ->
                tx.hashForSigning(index, p2pkhOf(script.copyOfRange(2, 22)), sighash, Satoshi(amount), SIGVERSION_WITNESS_V0)
            ScriptType.NESTED_SEGWIT -> {
                // The path of an owned input is m/purpose'/coin'/account'/branch/index, so the branch and index are the last two levels.
                val path = checkNotNull(btc.inputs[index].ownerPath).path
                val key = fixture.account.publicKey(path[path.size - 2].toInt(), path[path.size - 1].toInt())
                val program = Script.write(Script.pay2wpkh(key)).copyOfRange(2, 22)
                tx.hashForSigning(index, p2pkhOf(program), sighash, Satoshi(amount), SIGVERSION_WITNESS_V0)
            }
        }
    }

    /** The script of input [index] as the review names it: its address when it pays one, else its script, the same rule as [outputField]. */
    private fun inputScriptField(account: BtcAccount, index: Int, script: ByteArray): FieldPath {
        val address = Bitcoin.addressFromPublicKeyScript(account.network.chain.chainHash, script).right
        return FieldPath("bitcoin.input.$index.${if (address != null) "address" else "script"}")
    }

    /** The script of output [index] as the review names it: its address when it has one, else its script. */
    private fun outputField(account: BtcAccount, index: Int, txOut: TxOut): FieldPath {
        val address = Bitcoin.addressFromPublicKeyScript(account.network.chain.chainHash, txOut.publicKeyScript.toByteArray()).right
        return FieldPath("bitcoin.output.$index.${if (address != null) "address" else "script"}")
    }

    private fun defaultSighash(type: ScriptType): Int = if (type == ScriptType.TAPROOT) SigHash.SIGHASH_DEFAULT else SigHash.SIGHASH_ALL

    private fun p2pkhOf(hash: ByteArray): ByteArray = Script.write(Script.pay2pkh(hash))

    /** Every path a review row shows and every path an exclusion names. */
    private fun Review.coveredFields(): Set<FieldPath> =
        (facts + sections.flatMap { it.rows }).mapNotNullTo(HashSet()) { it.field } + coverage.excluded.keys
}
