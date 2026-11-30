package app.airvault.chains.bitcoin.signer

import fr.acinq.bitcoin.Bitcoin
import fr.acinq.bitcoin.BlockHash
import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.Script
import fr.acinq.bitcoin.ScriptElt
import fr.acinq.bitcoin.psbt.Psbt

/**
 * The scripts of a PSBT that the signer reads as bytes, parsed from the request before any key is opened (#1910): the script of each output, which
 * the review turns into its address. [of] reads them. The signer and the review read only these values and the reviewed fields, so no request byte
 * is parsed under the keys.
 */
class BtcParsedScripts private constructor(
    /** The elements of each output's script, in output order, or null when the script does not parse. */
    private val outputs: List<List<ScriptElt>?>,
) {
    /** The address that the output at [index] pays on the chain with [chainHash], or null when its script does not parse or pays no address. */
    fun addressOf(index: Int, chainHash: BlockHash): String? =
        outputs[index]?.let { Bitcoin.addressFromPublicKeyScript(chainHash, it).right }

    companion object {
        /**
         * The scripts of [psbt]. Nothing is refused here: a script that does not parse reads as null, and the review or the signing refuses the
         * request on its own rules.
         */
        fun of(psbt: Psbt): BtcParsedScripts =
            BtcParsedScripts(outputs = psbt.global.tx.txOut.map { parseOrNull(it.publicKeyScript.toByteArray()) })

        private fun parseOrNull(script: ByteArray): List<ScriptElt>? = runCatching { Script.parse(ByteVector(script)) }.getOrNull()
    }
}
