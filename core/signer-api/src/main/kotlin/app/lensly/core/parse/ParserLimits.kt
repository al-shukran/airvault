package app.lensly.core.parse

/**
 * The limits of the Parser Sandbox. Every parser that reads an online request stays inside these. A request that breaks
 * one is refused with a reason that names the limit, and none of them may crash the app.
 *
 * The core sets the limits, and a request parser receives them as a value. An app may lower them with [lowerTo], never
 * raise them. `ParserLimits()` holds the core's own limits. The constants in the companion object are the same values, for
 * the parsers that read them directly.
 */
data class ParserLimits(
    /** The largest data to sign one request may carry, in bytes. */
    val maxSignDataBytes: Int = MAX_SIGN_DATA_BYTES,
    /** The most bytes of one request's CBOR payload, as its UR carries it. The body an app request crosses with has its own bound. */
    val maxPayloadBytes: Int = MAX_APP_PAYLOAD_BYTES,
) {
    /** These limits, each one lowered to [app]'s value where that is lower. An app cannot raise a limit this way. */
    fun lowerTo(app: ParserLimits): ParserLimits = ParserLimits(
        maxSignDataBytes = minOf(maxSignDataBytes, app.maxSignDataBytes),
        maxPayloadBytes = minOf(maxPayloadBytes, app.maxPayloadBytes),
    )

    companion object {
        /** The most parts (animated frames) one UR may declare. A request of the largest size fits in parts of 68 bytes. */
        const val MAX_UR_PARTS = 1024

        /** The longest scanned UR part, in characters. A version-40 QR code holds at most 4,296 alphanumeric characters. */
        const val MAX_UR_PART_CHARS = 4096

        /** The largest data to sign, in bytes. It also caps every RLP payload, which carries that data. */
        const val MAX_SIGN_DATA_BYTES = 64 * 1024

        /** The largest cancel one request may carry beside its data to sign (#2806): an EVM cancel is about 120 bytes. */
        const val MAX_CANCEL_SIGN_DATA_BYTES = 1024

        /**
         * The most bytes of one request's CBOR payload. The data to sign and a cancel are the bulk of it, and the other fields are
         * small, so the whole payload has a fixed headroom of 4,096 bytes above them.
         */
        const val MAX_APP_PAYLOAD_BYTES = MAX_SIGN_DATA_BYTES + MAX_CANCEL_SIGN_DATA_BYTES + 4096

        /**
         * The most bytes of an app request's body, the bytes an app reads back from the wire. A body holds the data to sign and the
         * parsed copy of it, so typed data of the largest size needs about twice the data limit. It also holds the cancel a request
         * carries (#2806), so it grows by the cancel's cap, as the payload bound does.
         */
        const val MAX_APP_BODY_BYTES = 2 * MAX_SIGN_DATA_BYTES + MAX_CANCEL_SIGN_DATA_BYTES + 4096

        /**
         * The most UTF-8 bytes of the origin a request names: the wallet's word for the app that asked. The review shows it, and the
         * decoders of EVM, Algorand and Solana refuse a longer one.
         */
        const val MAX_ORIGIN_BYTES = 512

        /** The deepest nesting of a CBOR payload. */
        const val MAX_CBOR_DEPTH = 8

        /** The most items one CBOR payload may hold. A complete eth-sign-request holds about sixty. */
        const val MAX_CBOR_ITEMS = 256

        /**
         * The most items one AirVault pairing may hold. A pairing carries every account of a wallet, so it is larger than a request: 100
         * Ethereum accounts and 400 Bitcoin keys, the most a wallet can list, take about 8,000 items. The bound still stops a crafted code.
         */
        const val MAX_PAIRING_ITEMS = 16 * 1024

        /** The deepest nesting of an RLP transaction. */
        const val MAX_RLP_DEPTH = 8

        /** The most items one RLP transaction may hold. Its access list is the only part that grows with the transaction. */
        const val MAX_RLP_ITEMS = 4096

        /**
         * The largest calldata a transaction may carry, in bytes. A token transfer or approval needs 68 bytes, and a router or
         * multicall batch often runs 1.5 to 6 KB. A transaction above this size is refused.
         */
        const val MAX_CALLDATA_BYTES = 16 * 1024

        /** The deepest level a call of a multicall may sit at. The calls of the outer multicall are level 1, the calls inside them level 2. */
        const val MAX_NESTED_DEPTH = 3

        /** The most calls one request may show, the calls of nested multicalls included. */
        const val MAX_NESTED_CALLS = 32

        /** The most calls one multicall may read in the Parser Sandbox, nested ones included. It bounds a batch whose offsets overlap. */
        const val MAX_NESTED_NODES = 256

        /** The deepest nesting of an ABI type: arrays and tuples inside one another, as a whitelist entry may declare them. */
        const val MAX_ABI_DEPTH = 8

        /**
         * The longest fixed-length array an ABI type may declare, and the most fields a static tuple may have: the most items web3j's
         * `StaticArray` holds, so web3j's encoder takes every type the registry accepts (FS-656).
         */
        const val MAX_ABI_ARRAY_LENGTH = 32

        /** The most values one whitelisted call may decode to: every argument, array item and tuple field counted. */
        const val MAX_ABI_VALUES = 1024

        /** The deepest nesting of an EIP-712 document, counting its objects and arrays. */
        const val MAX_TYPED_DEPTH = 8
        /** The most JSON values one EIP-712 document may hold. */
        const val MAX_TYPED_VALUES = 4096
        /** The most struct types one EIP-712 document may declare. */
        const val MAX_TYPED_TYPES = 64
        /** The most members one struct type of an EIP-712 document may declare. */
        const val MAX_TYPED_MEMBERS = 64
        /** The time one decode may take, in nanoseconds. */
        const val DECODE_BUDGET_NANOS = 1_000_000_000L
    }
}

/**
 * The work one decode may do: at most [maxItems] items, and at most [maxNanos] of time. A parser calls [charge] once
 * for each item it reads, and refuses the input when the call returns a reason. [nanoTime] is injected so that a test
 * can run past the time budget without waiting for it.
 */
class DecodeBudget(
    /** Names the parser in the refusal reason, for example "CBOR". */
    private val name: String,
    /** The most items one decode may charge. The canonical CBOR check gets the same limit. */
    val maxItems: Int,
    private val maxNanos: Long = ParserLimits.DECODE_BUDGET_NANOS,
    private val nanoTime: () -> Long = DecodeClock.nanoTime,
) {
    private val started = nanoTime()
    private var items = 0

    /** Counts one item. Returns the reason to refuse the input, or null while the budget holds. */
    fun charge(): String? {
        items++
        if (items > maxItems) return overReason(name, maxItems)
        if (nanoTime() - started > maxNanos) return timeUpReason(name)
        return null
    }

    companion object {
        /** The reason [charge] gives when a decode named [name] runs past its time budget. [shownRefusal] reads it to recognise a time-up. */
        fun timeUpReason(name: String): String = "$name decoding ran past its time budget"

        /** The reason [charge] gives when a decode named [name] reads more than [maxItems] items. */
        fun overReason(name: String, maxItems: Int): String = "$name has more than $maxItems items"
    }
}

/**
 * The clock that a [DecodeBudget] reads when its caller gives none. The budget is wall-clock time, so a loaded runner can spend it
 * on a decode that is fine. A test whose subject is not the budget stops this clock for its run, and gives it back afterwards.
 */
object DecodeClock {
    @Volatile
    var nanoTime: () -> Long = System::nanoTime
}
