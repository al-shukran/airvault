package app.airvault.chains.evm.signer

import app.airvault.core.model.FieldPath

/**
 * How the review reads the calldata of a transaction, or of one call of a batch. Each kind holds the checked value its rows are built from, so
 * [paths] names the values the signed [calldata] encodes, never what the rows name (FS-656-P1).
 */
internal sealed interface CalldataRead {
    val calldata: ByteArray

    /** The calldata of a native transfer, which carries none. */
    data object Empty : CalldataRead {
        override val calldata: ByteArray get() = ByteArray(0)
    }

    /** A call [ContractCall] decodes, shown by its arguments. */
    class Call(val checked: CheckedCall) : CalldataRead {
        override val calldata: ByteArray get() = checked.calldata
    }

    /** A call the signed whitelist approves, shown by its arguments and by its calldata in full. */
    class Approved(val checked: CheckedArguments) : CalldataRead {
        override val calldata: ByteArray get() = checked.calldata
    }

    /** Permit2's revoke ([Permit2Revoke]), shown by its four arguments. */
    class Permit2(val revoke: Permit2Revoke) : CalldataRead {
        override val calldata: ByteArray get() = revoke.calldata
    }

    /** A call Lensly does not read, shown by its calldata in full. */
    class Unread(override val calldata: ByteArray) : CalldataRead

    /** A batch, shown call by call. [calls] holds how each call of [checked] is read, in order, and each must be a reading of that call. */
    class Batch(val checked: CheckedBatch, val calls: List<CalldataRead>) : CalldataRead {
        override val calldata: ByteArray get() = checked.calldata

        init {
            val signed = checked.batch.calls
            require(signed.size == calls.size && signed.indices.all { signed[it].calldata.contentEquals(calls[it].calldata) }) { OTHER_CALLDATA }
        }
    }
}

/** The path of each value this calldata encodes, under [prefix]. The `when` is exhaustive, so a new way to read calldata needs its paths. */
internal fun CalldataRead.paths(prefix: String): List<FieldPath> = when (this) {
    is CalldataRead.Empty -> listOf(FieldPath("$prefix.calldata"))
    is CalldataRead.Call -> (listOf("function") + checked.call.argumentNames).map { FieldPath("$prefix.$it") }
    is CalldataRead.Approved ->
        (listOf("function", "selector", "calldata") + checked.arguments.indices.map { "arg[$it]" }).map { FieldPath("$prefix.$it") }
    is CalldataRead.Permit2 -> listOf("function", "token", "spender", "amount", "expiration").map { FieldPath("$prefix.$it") }
    is CalldataRead.Unread -> listOf(FieldPath("$prefix.selector"), FieldPath("$prefix.calldata"))
    is CalldataRead.Batch -> buildList {
        add(FieldPath("$prefix.function"))
        checked.batch.deadline?.let { add(FieldPath("$prefix.deadline")) }
        checked.batch.calls.forEachIndexed { index, call ->
            val at = "$prefix.call[$index]"
            add(FieldPath("$at.function"))
            call.target?.let { add(FieldPath("$at.target")) }
            call.allowFailure?.let { add(FieldPath("$at.allowFailure")) }
            call.value?.let { add(FieldPath("$at.callValue")) }
            addAll(calls[index].paths(at))
        }
    }
}

internal const val OTHER_CALLDATA = "The calldata was read from other bytes than the signed ones."
