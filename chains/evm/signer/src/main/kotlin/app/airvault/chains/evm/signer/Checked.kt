package app.airvault.chains.evm.signer

import app.airvault.abi.AbiDecoder
import app.airvault.abi.AbiValue
import app.airvault.abi.DecodedParam
import app.airvault.core.islands.BatchSum
import app.airvault.core.islands.Islands
import app.lensly.core.registry.toUint256
import app.lensly.core.registry.toUint256Words
import java.math.BigInteger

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
        /**
         * The checked batch for [calldata], or null when [batch] does not encode to exactly [calldata] in any shape. The batch holds a deep
         * copy of [batch], so no later change to the caller's lists or arrays changes it.
         */
        fun of(batch: Multicall, calldata: ByteArray): CheckedBatch? {
            val copy = batch.deepCopy()
            return encodesAs(calldata, copy)?.let { CheckedBatch(copy, it, calldata.copyOf()) }
        }
    }
}

/** A copy that shares no mutable state with this batch: its calls, the calldata of each call, and every nested batch. */
private fun Multicall.deepCopy(): Multicall = Multicall(deadline, calls.map { it.deepCopy() })

private fun InnerCall.deepCopy(): InnerCall = copy(calldata = calldata.copyOf(), nested = nested?.deepCopy())

/**
 * A checked batch with the value it receives. When its calls name their own values (aggregate3Value), those values sum exactly to [value]:
 * the island's exact sum `batch_sum::sums_to` (`Islands.routerBatchSum`, FS-660 property 3) decides it, so a sum that wraps past 256 bits does
 * not match. Only [of] makes one, so no batch is reviewed without that sum (COMPILED).
 */
class FundedBatch private constructor(val checked: CheckedBatch, val value: BigInteger) {
    companion object {
        /** The funded batch, or null when the calls of [checked] name values that do not sum exactly to [value]. */
        fun of(checked: CheckedBatch, value: BigInteger): FundedBatch? {
            if (checked.shape.hasValue) {
                val values = checked.batch.calls.map { it.value ?: BigInteger.ZERO }
                when (Islands.routerBatchSum(values.toUint256Words(), value.toUint256())) {
                    BatchSum.Equal -> Unit
                    BatchSum.NotEqual -> return null
                }
            }
            return FundedBatch(checked, value)
        }
    }
}

/**
 * The decoded arguments of a call, which encode back to exactly the argument bytes of the signed calldata. Only [of] makes one, after it
 * compares the encoding with the signed calldata, so a row built from it shows the bytes that get signed (FS-656-P2, COMPILED).
 */
class CheckedArguments private constructor(val arguments: List<DecodedParam>, val calldata: ByteArray) {
    companion object {
        /**
         * The checked arguments of [calldata], or null when [arguments] do not encode back to exactly its argument bytes. The arguments hold a
         * deep copy of [arguments], so no later change to the caller's lists changes them.
         */
        fun of(arguments: List<DecodedParam>, calldata: ByteArray): CheckedArguments? {
            val copy = arguments.map { it.deepCopy() }
            return if (AbiDecoder.encode(copy)?.contentEquals(argumentsOf(calldata)) == true) CheckedArguments(copy, calldata.copyOf()) else null
        }
    }
}

/** A copy that shares no mutable state with this argument: its value, and every item of that value. */
private fun DecodedParam.deepCopy(): DecodedParam = copy(value = value.deepCopy())

private fun AbiValue.deepCopy(): AbiValue = when (this) {
    is AbiValue.Items -> AbiValue.Items(items.map { it.deepCopy() })
    is AbiValue.Word, is AbiValue.Dynamic -> this
}
