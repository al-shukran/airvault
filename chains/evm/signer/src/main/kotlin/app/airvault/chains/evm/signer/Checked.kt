package app.airvault.chains.evm.signer

import app.airvault.abi.AbiDecoder
import app.airvault.abi.DecodedParam

/**
 * A decoded call that encodes back to exactly the calldata that gets signed. Only [of] makes one, after it compares the encoding with the
 * signed calldata, so a row built from it shows the bytes that get signed (FS-656-P2, COMPILED).
 */
class CheckedCall private constructor(val call: ContractCall, val calldata: ByteArray) {
    companion object {
        /** The checked call for [calldata], or null when [call] does not encode back to exactly [calldata]. */
        fun of(call: ContractCall, calldata: ByteArray): CheckedCall? =
            if (call.encodesTo(calldata)) CheckedCall(call, calldata.copyOf()) else null
    }
}

/**
 * A batch whose calldata is exactly what its calls encode to, in the [shape] that the calldata has. Only [of] makes one, after it compares the
 * encoding with the signed calldata, so a row built from it shows the bytes that get signed (FS-656-P2, COMPILED).
 */
class CheckedBatch private constructor(val batch: Multicall, val shape: MulticallShape, val calldata: ByteArray) {
    companion object {
        /** The checked batch for [calldata], or null when [batch] does not encode to exactly [calldata] in any shape. */
        fun of(batch: Multicall, calldata: ByteArray): CheckedBatch? =
            encodesAs(calldata, batch)?.let { CheckedBatch(batch, it, calldata.copyOf()) }
    }
}

/**
 * The decoded arguments of a call, which encode back to exactly the argument bytes of the signed calldata. Only [of] makes one, after it
 * compares the encoding with the signed calldata, so a row built from it shows the bytes that get signed (FS-656-P2, COMPILED).
 */
class CheckedArguments private constructor(val arguments: List<DecodedParam>, val calldata: ByteArray) {
    companion object {
        /** The checked arguments of [calldata], or null when [arguments] do not encode back to exactly its argument bytes. */
        fun of(arguments: List<DecodedParam>, calldata: ByteArray): CheckedArguments? =
            if (AbiDecoder.encode(arguments)?.contentEquals(argumentsOf(calldata)) == true) CheckedArguments(arguments, calldata.copyOf()) else null
    }
}
