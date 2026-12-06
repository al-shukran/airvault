package app.airvault.chains.bitcoin.signer

import app.lensly.core.btc.BtcNetwork
import fr.acinq.bitcoin.BlockHash
import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.OutPoint
import fr.acinq.bitcoin.psbt.Input
import fr.acinq.bitcoin.psbt.Psbt

/**
 * The scripts of a PSBT that the signer reads as bytes, parsed from the request before any key is opened (#1910): the script of each output
 * and the script each input spends, read on every Bitcoin network as the [BtcOutputScript] the review shows and the signer signs. [of] reads
 * them. The signer and the review read only these values and the reviewed fields, so no request byte is parsed under the keys.
 */
class BtcParsedScripts private constructor(
    /** Each output's script on each network's chain, in output order. */
    private val outputs: Map<BlockHash, List<BtcOutputScript>>,
    /** Each input's spent script on each network's chain, in input order. The script is null for an input that names no previous output. */
    private val spent: Map<BlockHash, List<BtcOutputScript?>>,
) {
    /** The script of the output at [index] on the chain with [chainHash], with the address it pays there when it pays one. */
    fun outputOf(index: Int, chainHash: BlockHash): BtcOutputScript {
        val scripts = outputs.getValue(chainHash)
        require(index in scripts.indices) { NOT_THIS_REQUEST }
        return scripts[index]
    }

    /** The script the input at [index] spends on the chain with [chainHash], with the address it pays there when it pays one. */
    fun spentOf(index: Int, chainHash: BlockHash): BtcOutputScript? {
        val scripts = spent.getValue(chainHash)
        require(index in scripts.indices) { NOT_THIS_REQUEST }
        return scripts[index]
    }

    companion object {
        /**
         * The scripts of [psbt]. Nothing is refused here: a script that pays no address on a network is [BtcOutputScript.Raw] there, and the
         * review or the signing refuses the request on its own rules.
         */
        fun of(psbt: Psbt): BtcParsedScripts {
            val spentBytes = psbt.global.tx.txIn.mapIndexed { index, txIn -> spentScriptOf(txIn.outPoint, psbt.inputs.getOrNull(index)) }
            return BtcParsedScripts(
                outputs = BtcNetwork.entries.associate { network ->
                    network.chain.chainHash to psbt.global.tx.txOut.map { BtcOutputScript.of(it.publicKeyScript, network.chain.chainHash) }
                },
                spent = BtcNetwork.entries.associate { network ->
                    network.chain.chainHash to spentBytes.map { script -> script?.let { BtcOutputScript.of(it, network.chain.chainHash) } }
                },
            )
        }

        /** The script that [input] spends, as the review reads it: from its previous transaction, or else from its witness output. */
        private fun spentScriptOf(outPoint: OutPoint, input: Input?): ByteVector? {
            val previous = input?.nonWitnessUtxo
            return if (previous != null) previous.txOut.getOrNull(outPoint.index.toInt())?.publicKeyScript else input?.witnessUtxo?.publicKeyScript
        }
    }
}

/** The reason [BtcParsedScripts] given with a request are refused when they were read from another request. */
internal const val NOT_THIS_REQUEST = "The scripts read before the keys were opened are not this request's."
