package app.airvault.chains.bitcoin.signer

import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.OutPoint
import fr.acinq.bitcoin.Satoshi
import fr.acinq.bitcoin.Transaction
import fr.acinq.bitcoin.TxIn
import fr.acinq.bitcoin.TxOut

/**
 * One value a Bitcoin signature commits to: the legacy digest, BIP143 and BIP341 hash only these (FS-656-P2). [signedFields] lists every one
 * of a review. The signer hashes what [BtcSigned] builds from that list alone, and the review turns each one into a row or an exclusion with an
 * exhaustive `when` (BitcoinReview.kt). A new kind of signed value therefore does not compile until the review shows it or says why it does not,
 * and every row shows the value of the very field the signer hashes.
 */
sealed interface BtcSignedField {
    data class Version(val version: Long) : BtcSignedField

    data class Prevout(val input: Int, val outPoint: OutPoint) : BtcSignedField

    /** The amount of the output the input spends: BIP143 signs it for its own input, BIP341 for every input. */
    data class InputAmount(val input: Int, val sats: Long) : BtcSignedField

    data class Sequence(val input: Int, val sequence: Long) : BtcSignedField

    /** The script of the output the input spends: the script code of a legacy or P2WPKH digest, and part of every BIP341 digest. */
    data class SpentScript(val input: Int, val script: ByteVector) : BtcSignedField

    /** The sighash type the input names, or null when it names none, so the signer's default applies. */
    data class Sighash(val input: Int, val sighash: Int?) : BtcSignedField

    /** The amount of the output, and the address its script pays (null for a script with no address), as [OutputScript] carries it. */
    data class OutputAmount(val output: Int, val sats: Long, val address: String?) : BtcSignedField

    /** The locking script of the output, and the address it pays, read from that script by the signer; null for a script with no address. */
    data class OutputScript(val output: Int, val script: ByteVector, val address: String?) : BtcSignedField

    data class LockTime(val lockTime: Long) : BtcSignedField
}

/** Every signed value of this review: the version, each input's, each output's, then the locktime. */
fun BtcReview.signedFields(): List<BtcSignedField> = buildList {
    add(BtcSignedField.Version(version))
    inputs.forEach {
        add(BtcSignedField.Prevout(it.index, it.outPoint))
        add(BtcSignedField.InputAmount(it.index, it.amountSats))
        add(BtcSignedField.Sequence(it.index, it.sequence))
        add(BtcSignedField.SpentScript(it.index, it.spentScript))
        add(BtcSignedField.Sighash(it.index, it.sighash))
    }
    outputs.forEach {
        add(BtcSignedField.OutputAmount(it.index, it.amountSats, it.address))
        add(BtcSignedField.OutputScript(it.index, ByteVector(it.script), it.address))
    }
    add(BtcSignedField.LockTime(lockTime))
}

/**
 * What a signature hashes, built from [fields] and nothing else: the unsigned transaction, the output each input spends, and each input's
 * sighash type. Fields missing, repeated or out of order are refused, so no value reaches a digest unless it is one of [fields].
 */
class BtcSigned(fields: List<BtcSignedField>) {
    val transaction: Transaction

    /** The output each input spends, in input order. */
    val spent: List<TxOut>

    private val sighashes: List<Int?>

    init {
        val prevouts = fields.filterIsInstance<BtcSignedField.Prevout>().inOrder { it.input }
        val amounts = fields.filterIsInstance<BtcSignedField.InputAmount>().inOrder { it.input }
        val sequences = fields.filterIsInstance<BtcSignedField.Sequence>().inOrder { it.input }
        val scripts = fields.filterIsInstance<BtcSignedField.SpentScript>().inOrder { it.input }
        val types = fields.filterIsInstance<BtcSignedField.Sighash>().inOrder { it.input }
        val outputAmounts = fields.filterIsInstance<BtcSignedField.OutputAmount>().inOrder { it.output }
        val outputScripts = fields.filterIsInstance<BtcSignedField.OutputScript>().inOrder { it.output }
        require(setOf(prevouts.size, amounts.size, sequences.size, scripts.size, types.size).size == 1) { INCOMPLETE }
        require(outputAmounts.size == outputScripts.size) { INCOMPLETE }
        transaction = Transaction(
            version = fields.filterIsInstance<BtcSignedField.Version>().single().version,
            txIn = prevouts.map { TxIn(it.outPoint, ByteVector.empty, sequences[it.input].sequence) },
            txOut = outputAmounts.map { TxOut(Satoshi(it.sats), outputScripts[it.output].script) },
            lockTime = fields.filterIsInstance<BtcSignedField.LockTime>().single().lockTime,
        )
        spent = amounts.map { TxOut(Satoshi(it.sats), scripts[it.input].script) }
        sighashes = types.map { it.sighash }
    }

    /** The sighash type input [index] names, or null when it names none. */
    fun sighashOf(index: Int): Int? = sighashes[index]
}

private const val INCOMPLETE = "The signed fields of this request are incomplete."

/** This list, checked to hold indices 0, 1, 2 and so on, each once and in order. */
private fun <T> List<T>.inOrder(index: (T) -> Int): List<T> = also { require(map(index) == indices.toList()) { INCOMPLETE } }
