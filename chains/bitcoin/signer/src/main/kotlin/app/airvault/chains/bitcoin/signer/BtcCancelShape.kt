package app.airvault.chains.bitcoin.signer

import app.airvault.core.model.Danger
import app.airvault.core.model.DisplayValue
import app.airvault.core.model.Review
import app.airvault.core.model.ReviewRow
import app.airvault.core.model.ReviewSection
import app.airvault.core.model.Warning
import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.OP_PUSHDATA
import fr.acinq.bitcoin.Script
import fr.acinq.bitcoin.ScriptWitness
import fr.acinq.bitcoin.Transaction
import fr.acinq.bitcoin.TxIn
import fr.acinq.bitcoin.psbt.DataEntry
import fr.acinq.bitcoin.psbt.Input
import fr.acinq.bitcoin.psbt.Psbt
import java.math.BigInteger

/**
 * The cancel Lensly signs together with a Bitcoin send (#2806). The wallet sends it inside the send's PSBT, under the global proprietary key
 * [KEY], as the cancel's unsigned transaction alone, and Lensly signs its inputs with the send's own input data. Lensly signs it only when it is
 * the cancel of that send ([of]): it spends every input of the send, in the same order, and each of them is a coin of the signing account; it has
 * exactly one output, to a change address of that account whose script Lensly derives itself ([isCancel], as the #2807 cancel review proves
 * it), worth the inputs less its fee; and its fee is above the send's. Each sentence the review shows of the cancel is then true by this check.
 * Only [read] reads the cancel's bytes: the app calls it inside guardedDecode, and the signer in its decode, before any key is opened (#1910).
 */
object BtcCancelShape {
    /** The heading of the review section that shows the cancel. */
    const val HEADING = "Also Signed: Its Cancel"

    /** The code of the banner sentence that says Lensly signs the cancel too. */
    const val WARNING_CODE = "bitcoin.presigned-cancel"

    /**
     * The global proprietary key of the cancel: type 0xFC, the length-prefixed prefix "airvault", subtype 2 (subtypes 0 and 1 are the companion
     * marker and the risk mark of [BtcPsbt]), and no key data. A request's value is the cancel's unsigned transaction, and an answer's the signed one.
     */
    val KEY = ByteVector(byteArrayOf(0xFC.toByte(), 0x08) + "airvault".encodeToByteArray() + byteArrayOf(0x02))

    /** A cancel read from its send before any key is opened: the cancel's PSBT, and the scripts of it that [BtcParsedScripts.of] read. */
    class Read(val psbt: Psbt, val scripts: BtcParsedScripts)

    /** Whether [send] carries a cancel, readable or not. It reads no bytes, only the keys of the PSBT's global map. */
    fun carries(send: Psbt): Boolean = send.global.unknown.any { it.key == KEY }

    /**
     * The cancel that [send] carries, or null when it carries none or one that does not read. It reads only an unsigned transaction in its
     * canonical form (no script and no witness on any input) whose inputs spend the outpoints of [send], in order. The cancel's PSBT is [send] with
     * that transaction, the send's input maps, so each input is signed with the data the send's review read, and empty output maps.
     */
    fun read(send: Psbt): Read? {
        val bytes = send.global.unknown.singleOrNull { it.key == KEY }?.value?.toByteArray() ?: return null
        val tx = runCatching { Transaction.read(bytes) }.getOrNull() ?: return null
        val unsigned = tx.txIn.all { it.signatureScript.isEmpty() && it.witness.stack.isEmpty() }
        val sameCoins = tx.txIn.map { it.outPoint } == send.global.tx.txIn.map { it.outPoint }
        if (!unsigned || !sameCoins || !Transaction.write(tx).contentEquals(bytes)) return null
        val others = send.global.unknown.filterNot { it.key == KEY }
        val psbt = Psbt(tx).let { it.copy(global = send.global.copy(tx = tx, unknown = others), inputs = send.inputs) }
        return Read(psbt, BtcParsedScripts.of(psbt))
    }

    /**
     * [cancel] when it is the cancel of [send], both reviewed by the signer of the account that signs [send], keys and all. Null when any rule
     * fails, and the request is then refused whole. It reads no bytes.
     */
    fun of(send: BtcReview, cancel: BtcReview): BtcReview? {
        val sameCoins = cancel.inputs.map { it.outPoint } == send.inputs.map { it.outPoint }
        val ownCoins = send.inputs.all { it.ownerPath != null } && cancel.inputs.all { it.ownerPath != null }
        val sendFee = send.feeSats
        val cancelFee = cancel.feeSats
        val paysMore = sendFee != null && cancelFee != null && cancelFee > sendFee
        return cancel.takeIf { sameCoins && ownCoins && it.isCancel && paysMore }
    }

    /**
     * [review] with [cancel] shown: one more banner sentence (a caution, with no check to tick), the cancel's own cautions ([cautionsOf]), and the
     * section [HEADING] with the coins it spends, where it pays, its amount, its fee rate and its fee. [accountName] names the account that signs,
     * which the cancel pays.
     */
    fun shownIn(review: Review, cancel: BtcReview, accountName: String): Review = review.copy(
        warnings = review.warnings + warningsOf(cancel),
        sections = review.sections + ReviewSection(HEADING, rowsOf(cancel, accountName)),
    )

    /**
     * Whether [review] shows [cancel]: its banner sentence and its cautions, each once, and its section with the rows [shownIn] gives it. The To row
     * names the account, which the signer does not know, so only its label is compared.
     */
    fun isShownIn(review: Review, cancel: BtcReview): Boolean {
        val section = review.sections.singleOrNull { it.heading == HEADING } ?: return false
        val expected = rowsOf(cancel, accountName = "")
        val sameRows = section.rows.size == expected.size &&
            section.rows.zip(expected).all { (shown, row) -> shown.label == row.label && (row.label == "To" || shown.value == row.value) }
        val shown = review.warnings.filter { it.code == WARNING_CODE || it.code.startsWith("$WARNING_CODE.") }
        return sameRows && shown.map { it.code to it.message } == warningsOf(cancel).map { it.code to it.message }
    }

    /**
     * The transaction of [signed], the cancel's PSBT once the signer signed every input, with each input's one signature put in place for its
     * kind, as BtcPsbt.finalizeAndExtract does on the online side. No script is run here, under the keys: the wallet verifies the transaction
     * against the outputs it spends before it keeps it. An input without exactly its one signature refuses the request.
     */
    fun signedTransactionOf(signed: Psbt): Transaction {
        val tx = signed.global.tx
        return tx.copy(txIn = tx.txIn.mapIndexed { index, txIn -> withSignature(txIn, signed.inputs[index]) })
    }

    /** [answer], the signed PSBT of the send, carrying [cancel], the signed cancel, under [KEY] in place of the unsigned one. */
    fun answerWith(answer: Psbt, cancel: Transaction): Psbt {
        val others = answer.global.unknown.filterNot { it.key == KEY }
        return answer.copy(global = answer.global.copy(unknown = others + DataEntry(KEY, ByteVector(Transaction.write(cancel)))))
    }

    private fun withSignature(txIn: TxIn, input: Input): TxIn = when (input) {
        is Input.WitnessInput.PartiallySignedWitnessInput -> {
            val taproot = input.taprootKeySignature
            if (taproot != null) {
                txIn.copy(witness = ScriptWitness(listOf(taproot)))
            } else {
                val (key, signature) = onlySignature(input.partialSigs)
                // A nested P2WPKH input pushes its redeem script; a native one has no script.
                val script = input.redeemScript?.let { ByteVector(Script.write(listOf(OP_PUSHDATA(Script.write(it))))) } ?: ByteVector.empty
                txIn.copy(signatureScript = script, witness = ScriptWitness(listOf(signature, key.value)))
            }
        }
        is Input.NonWitnessInput.PartiallySignedNonWitnessInput -> {
            val (key, signature) = onlySignature(input.partialSigs)
            txIn.copy(signatureScript = ByteVector(Script.write(listOf(OP_PUSHDATA(signature), OP_PUSHDATA(key.value)))))
        }
        else -> throw BtcRefusedException(BtcRefusal.NotItsCancel)
    }

    private fun <K, V> onlySignature(signatures: Map<K, V>): Pair<K, V> =
        signatures.entries.singleOrNull()?.toPair() ?: throw BtcRefusedException(BtcRefusal.NotItsCancel)

    /** The banner warnings of [cancel]: its sentence, then its own cautions. */
    private fun warningsOf(cancel: BtcReview): List<Warning> = listOf(Warning(Danger.CAUTION, WARNING_CODE, sentenceOf(cancel))) + cautionsOf(cancel)

    /**
     * The cautions of [cancel]'s own review that the send's review does not already show (#3233 review): its fee above the owner's limits, an
     * output below the dust limit, and its locks, each one as the send's review shows it for the send. The others need nothing more: the inputs'
     * marks are the send's, shown with it; [of] refuses a cancel with another signer's input, an unknown fee or an output that is not its change;
     * and the banner sentence takes the place of the cancel-shape warning.
     */
    private fun cautionsOf(cancel: BtcReview): List<Warning> = cancel.warnings().mapNotNull { warning ->
        when (warning) {
            is BtcWarning.HighFeeRate ->
                "high-fee-rate" to "The cancel's fee rate is ${tenthsText(warning.satPerVbTenths)} sat/vB, above your limit of ${warning.thresholdSatPerVb} sat/vB."
            is BtcWarning.HighFeeShare ->
                "high-fee-share" to "The cancel's fee is ${tenthsText(warning.percentTenths)}% of the amount sent to others, above your limit of ${warning.thresholdPercent}%."
            is BtcWarning.DustOutputs -> "dust" to "The cancel pays less than $DUST_LIMIT_SATS sats, the dust limit. The network may not relay it."
            is BtcWarning.LockTime -> "lock-time" to "The cancel cannot confirm before ${lockTimePoint(warning.lockTime)}."
            is BtcWarning.RelativeLock ->
                "relative-lock" to "The cancel has a relative lock: it cannot confirm until ${relativeLockText(warning.kind)} after the coin of input " +
                    "${warning.input} confirmed."
            is BtcWarning.RiskMarkedInput, BtcWarning.RiskUnchecked, is BtcWarning.ExternalInputs, is BtcWarning.UnverifiedAmounts,
            is BtcWarning.UnknownChange, is BtcWarning.Cancel -> null
        }?.let { (code, text) -> Warning(Danger.CAUTION, "$WARNING_CODE.$code", text) }
    }

    /** The banner sentence of [cancel], in the words of the approved frame presign-btc. */
    private fun sentenceOf(cancel: BtcReview): String =
        "Lensly also signs a cancel for this send: the same ${coins(cancel.inputs.size)} back to this same account, fee ${btcText(checkNotNull(cancel.feeSats))}. " +
            "Whoever holds the signed cancel can send it. It moves no funds away from you, and it can stop this send only if it confirms first."

    /** The rows of the section [HEADING], as the approved frame presign-btc draws them. */
    private fun rowsOf(cancel: BtcReview, accountName: String): List<ReviewRow> = listOf(
        ReviewRow("Spends", DisplayValue.Text("Same ${coins(cancel.inputs.size)} as this send"), null),
        ReviewRow("To", DisplayValue.Text("Your account · $accountName"), null),
        ReviewRow("Amount", btc(cancel.outputs.single().amountSats), null),
        ReviewRow("Fee Rate", DisplayValue.Text("${tenthsText(checkNotNull(cancel.feeRateTenths))} sat/vB"), null),
        ReviewRow("Network Fee", btc(checkNotNull(cancel.feeSats)), null),
    )

    /** A count of coins: the approved frame draws "2 coins", and one coin is singular, as the #2807 cancel warning writes it. */
    private fun coins(count: Int): String = if (count == 1) "1 coin" else "$count coins"

    private fun btc(sats: Long): DisplayValue.Amount = DisplayValue.Amount(BigInteger.valueOf(sats), SAT_DECIMALS, "BTC")
}
