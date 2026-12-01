package app.airvault.chains.bitcoin.signer

import fr.acinq.bitcoin.Bitcoin
import fr.acinq.bitcoin.BlockHash
import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.Script

/**
 * The locking script of an output, as the review shows it and the signer signs it: one value, so the address shown and the script signed
 * cannot differ (FS-656-P2, COMPILED). A [Paid] script shows its address; any other script is [Raw] and shows its bytes.
 */
sealed class BtcOutputScript {
    /** The script bytes that the signed transaction carries. */
    abstract val script: ByteVector

    /**
     * A script that pays [address]. Only [of] makes one, and only when the address encodes back to exactly [script], byte for byte, so the
     * address row shows the script that gets signed.
     */
    class Paid private constructor(override val script: ByteVector, val address: String) : BtcOutputScript() {
        override fun equals(other: Any?): Boolean = other is Paid && script == other.script && address == other.address

        override fun hashCode(): Int = 31 * script.hashCode() + address.hashCode()

        override fun toString(): String = "Paid(script=${script.toHex()}, address=$address)"

        companion object {
            /**
             * The script [script] as the address it pays on the chain with [chainHash], or null when it does not parse, pays no address, or
             * is not exactly the script that this address encodes to (a push encoded longer than it needs to be, for example).
             */
            fun of(script: ByteVector, chainHash: BlockHash): Paid? = runCatching {
                val address = Bitcoin.addressFromPublicKeyScript(chainHash, Script.parse(script)).right ?: return null
                val encoded = Bitcoin.addressToPublicKeyScript(chainHash, address).right ?: return null
                if (Script.write(encoded).contentEquals(script.toByteArray())) Paid(script, address) else null
            }.getOrNull()
        }
    }

    /** A script shown as itself: one that pays no address, or one that its address does not encode back to. */
    data class Raw(override val script: ByteVector) : BtcOutputScript()

    companion object {
        /** [script] as the review shows it on the chain with [chainHash]: [Paid] when [Paid.of] accepts it, otherwise [Raw]. */
        fun of(script: ByteVector, chainHash: BlockHash): BtcOutputScript = Paid.of(script, chainHash) ?: Raw(script)
    }
}
