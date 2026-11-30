package app.airvault.chains.bitcoin.signer

import fr.acinq.bitcoin.Bitcoin
import fr.acinq.bitcoin.BlockHash
import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.Script
import fr.acinq.bitcoin.ScriptElt
import fr.acinq.bitcoin.psbt.Input
import fr.acinq.bitcoin.psbt.Psbt

/**
 * The scripts of a PSBT that the signer reads as bytes, parsed from the request before any key is opened (#1910): the script of each output, which
 * the review turns into its address, and the script code of each legacy input with no redeem script, which the legacy digest signs. [of] reads them.
 * The signer and the review read only these values, so no request byte is parsed under the keys.
 */
class BtcParsedScripts private constructor(
    /** The elements of each output's script, in output order, or null when the script does not parse. */
    private val outputs: List<List<ScriptElt>?>,
    /** The script code of each input, in input order, or null for an input whose spent script is not one of a legacy input or does not parse. */
    private val scriptCodes: List<ByteArray?>,
) {
    /** The address that the output at [index] pays on the chain with [chainHash], or null when its script does not parse or pays no address. */
    fun addressOf(index: Int, chainHash: BlockHash): String? =
        outputs[index]?.let { Bitcoin.addressFromPublicKeyScript(chainHash, it).right }

    /** The script code that the legacy digest of the input at [index] signs, or null when the input has none to read. */
    fun scriptCodeOf(index: Int): ByteArray? = scriptCodes[index]

    companion object {
        /**
         * The scripts of [psbt]. Nothing is refused here: a script that does not parse reads as null, and the review or the signing refuses the
         * request on its own rules.
         */
        fun of(psbt: Psbt): BtcParsedScripts {
            val tx = psbt.global.tx
            return BtcParsedScripts(
                outputs = tx.txOut.map { parseOrNull(it.publicKeyScript.toByteArray()) },
                scriptCodes = tx.txIn.mapIndexed { index, txIn -> legacyScriptCode(txIn.outPoint.index, psbt.inputs.getOrNull(index)) },
            )
        }

        private fun parseOrNull(script: ByteArray): List<ScriptElt>? = runCatching { Script.parse(ByteVector(script)) }.getOrNull()

        /**
         * The script code of [input] when it is a legacy input with no redeem script: the output it spends, written from its parsed script, as the
         * legacy digest signs it. Null for any other input, and for a spent output that is missing or does not parse.
         */
        private fun legacyScriptCode(spentIndex: Long, input: Input?): ByteArray? {
            if (input !is Input.NonWitnessInput.PartiallySignedNonWitnessInput || input.redeemScript != null) return null
            val previous = input.nonWitnessUtxo ?: return null
            if (spentIndex < 0 || spentIndex >= previous.txOut.size) return null
            val script = previous.txOut[spentIndex.toInt()].publicKeyScript.toByteArray()
            return runCatching { Script.write(Script.parse(ByteVector(script))) }.getOrNull()
        }
    }
}
