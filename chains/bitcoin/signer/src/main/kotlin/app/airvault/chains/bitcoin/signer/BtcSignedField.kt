package app.airvault.chains.bitcoin.signer

import app.airvault.core.model.FieldPath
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

    /**
     * The script of the output the input spends: the script code of a legacy or P2WPKH digest, and part of every BIP341 digest. The review shows
     * [paid]'s address or its bytes, as [OutputScript] does.
     */
    data class SpentScript(val input: Int, val paid: BtcOutputScript) : BtcSignedField

    /** The sighash type the input names, or null when it names none, so the signer's default applies. */
    data class Sighash(val input: Int, val sighash: Int?) : BtcSignedField

    /** The amount of the output, with the output's script as [OutputScript] carries it, so the amount says whether the script pays an address. */
    data class OutputAmount(val output: Int, val sats: Long, val paid: BtcOutputScript) : BtcSignedField

    /** The locking script of the output: the transaction carries [paid]'s script, and the review shows [paid]'s address or its bytes. */
    data class OutputScript(val output: Int, val paid: BtcOutputScript) : BtcSignedField

    data class LockTime(val lockTime: Long) : BtcSignedField
}

/** Every signed value of this review: the version, each input's, each output's, then the locktime. */
fun BtcReview.signedFields(): List<BtcSignedField> = buildList {
    add(BtcSignedField.Version(version))
    inputs.forEach {
        add(BtcSignedField.Prevout(it.index, it.outPoint))
        add(BtcSignedField.InputAmount(it.index, it.amountSats))
        add(BtcSignedField.SpentScript(it.index, it.spentScript))
        add(BtcSignedField.Sequence(it.index, it.sequence))
        add(BtcSignedField.Sighash(it.index, it.sighash))
    }
    outputs.forEach {
        add(BtcSignedField.OutputAmount(it.index, it.amountSats, it.output))
        add(BtcSignedField.OutputScript(it.index, it.output))
    }
    add(BtcSignedField.LockTime(lockTime))
}

/**
 * The path the review decodes this signed value as, which its row or its exclusion must name (FS-656-P1). The `when` is exhaustive, so a new
 * kind of signed value does not compile until it has a path, and the review's decoded set is these paths, never what the rows name.
 */
val BtcSignedField.path: FieldPath
    get() = when (this) {
        is BtcSignedField.Version -> VERSION
        is BtcSignedField.Prevout -> inputField(input, "prevout")
        is BtcSignedField.InputAmount -> inputField(input, "amount")
        is BtcSignedField.Sequence -> inputField(input, "sequence")
        is BtcSignedField.SpentScript -> inputField(input, scriptFieldName(paid))
        is BtcSignedField.Sighash -> inputField(input, "sighash")
        is BtcSignedField.OutputAmount -> outputField(output, "amount")
        is BtcSignedField.OutputScript -> outputField(output, scriptFieldName(paid))
        is BtcSignedField.LockTime -> LOCK_TIME
    }

internal val VERSION = FieldPath("bitcoin.version")
internal val LOCK_TIME = FieldPath("bitcoin.locktime")

/** The field of a script's row: "address" for a script that encodes back to its address, so the address is shown; "script" for any other. */
internal fun scriptFieldName(paid: BtcOutputScript): String = if (paid is BtcOutputScript.Paid) "address" else "script"

internal fun inputField(index: Int, name: String) = FieldPath("bitcoin.input.$index.$name")

internal fun outputField(index: Int, name: String) = FieldPath("bitcoin.output.$index.$name")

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
            txOut = outputAmounts.map { TxOut(Satoshi(it.sats), outputScripts[it.output].paid.script) },
            lockTime = fields.filterIsInstance<BtcSignedField.LockTime>().single().lockTime,
        )
        spent = amounts.map { TxOut(Satoshi(it.sats), scripts[it.input].paid.script) }
        sighashes = types.map { it.sighash }
    }

    /** The sighash type input [index] names, or null when it names none. */
    fun sighashOf(index: Int): Int? = sighashes[index]
}

private const val INCOMPLETE = "The signed fields of this request are incomplete."

/** This list, checked to hold indices 0, 1, 2 and so on, each once and in order. */
private fun <T> List<T>.inOrder(index: (T) -> Int): List<T> = also { require(map(index) == indices.toList()) { INCOMPLETE } }
