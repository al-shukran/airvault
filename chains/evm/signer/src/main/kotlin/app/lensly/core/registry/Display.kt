package app.lensly.core.registry

import app.airvault.chains.evm.signer.ContractCall
import app.lensly.core.wallet.toHex
import java.math.BigInteger

/**
 * The named ways a step line shows one decoded value (FS-660 property 2). [Step.Line.Builder.shown] writes a value only through one of
 * these, so every value a line counts as shown has its text in the line. Each kind reads its value with the non-marking `peek` accessors;
 * the line, not the display, records the value as shown. Every kind is declared here, so the set is read in one place.
 */
internal sealed interface Display {
    /** The text of [value]. */
    fun text(value: StepValue): String

    /** The values this display shows besides the one it writes, such as the token an [Amount] names by its symbol. */
    val alsoShown: List<StepValue> get() = emptyList()

    /** An amount of a token, such as 1,234.5 USDC, or its raw integer and short address when the token is unregistered. */
    class Amount private constructor(private val call: StepCall, private val token: String, override val alsoShown: List<StepValue>) : Display {
        /** An amount of the token at the address [token] holds, which it shows by its symbol too. */
        constructor(call: StepCall, token: StepValue) : this(call, token.peekAddress(), listOf(token))

        /**
         * An amount of the pool currency [token] that a v4 swap's direction flag [side] (zeroForOne) picks from the pool's two currencies:
         * the symbol names that currency, and so which way the pool swaps, so it shows [side] too.
         */
        constructor(call: StepCall, token: StepValue, side: StepValue) : this(call, token.peekAddress(), listOf(token, side))

        /** An amount of [token], a token the contract fixes rather than a decoded value. */
        constructor(call: StepCall, token: String) : this(call, token, emptyList())

        override fun text(value: StepValue): String = call.amount(value.peekWord(), token)
    }

    /** A token address by its symbol, or its short address when it is unregistered. */
    class Symbol(private val call: StepCall) : Display {
        override fun text(value: StepValue): String = call.symbolOf(value.peekAddress())
    }

    /** An amount of the native coin, such as 0.5 ETH. */
    class Native(private val call: StepCall) : Display {
        override fun text(value: StepValue): String = call.nativeAmount(value.peekWord())
    }

    /** An amount of the wrapped native coin, such as 0.5 WETH. */
    class Wrapped(private val call: StepCall) : Display {
        override fun text(value: StepValue): String = call.wrappedAmount(value.peekWord())
    }

    /** An account: "you", the batch that calls the contract, or its short address (see [StepCall.who]). */
    class Who(private val call: StepCall) : Display {
        override fun text(value: StepValue): String = call.who(value.peekAddress())
    }

    /**
     * A display whose text differs for every value it writes, so the text identifies its value: two values never share one text. A
     * warning that counts values as shown takes only these (see [Step.Line.Builder.warningShowing]).
     */
    sealed interface Identifying : Display

    /** An address in full, its EIP-55 checksum in groups of 4, as an address row shows it (see [fullAddress]). */
    object FullAddress : Identifying {
        override fun text(value: StepValue): String = fullAddress(value.peekAddress())
    }

    /**
     * Where a swap sends its output, when that is not the signer: "kept in the router" or "sent to <name>" (see [StepCall.destination]). A
     * recipient that pays the signer has no destination to show; the step leaves it unshown as [Default.RECIPIENT_SIGNER] instead.
     */
    class Destination(private val call: StepCall) : Display {
        override fun text(value: StepValue): String = requireNotNull(call.destination(value.peekAddress())) { "the signer is not a destination" }
    }

    /**
     * A recipient as a router step names it: "you", "the router" for the flag 0x…02 or the router's own address, the batch that calls the
     * router, or its short address (see [StepCall.recipientName]).
     */
    class RecipientName(private val call: StepCall) : Display {
        override fun text(value: StepValue): String = call.recipientName(value.peekAddress())
    }

    /** The spender of a Universal Router Permit2 approval: the router itself by name, and any other spender by its short address. */
    class Spender(private val call: StepCall) : Display {
        override fun text(value: StepValue): String = UniversalRouterSteps.spenderName(call, value.peekAddress())
    }

    /** Seconds since the epoch as a UTC date and time, such as 2026-11-29 00:27:00 UTC, or the raw number when no clock holds it (see [untilText]). */
    object Date : Display {
        override fun text(value: StepValue): String = untilText(value.peekWord())
    }

    /**
     * The amount of an approval of [token]: "unlimited" when [ContractCall.isUnlimited] reads it so, and otherwise its quantity in the
     * token's decimals, or its raw base units when they are unknown (see [StepCall.quantity]). The line names the token on its own.
     */
    class Allowance(private val call: StepCall, private val token: String) : Display {
        override fun text(value: StepValue): String =
            value.peekWord().let { if (ContractCall.isUnlimited(it)) "unlimited" else call.quantity(it, token) }
    }

    /**
     * A bytes value that holds nothing, by [words] that say so, such as "No commands": its bytes are exactly [nothing], no bytes at all or
     * [EMPTY_LIST]. Any other value holds something, and is not shown this way.
     */
    class Empty(private val words: String, private val nothing: ByteArray = ByteArray(0)) : Display {
        override fun text(value: StepValue): String {
            require(value.peekBytes().contentEquals(nothing)) { "not empty" }
            return words
        }

        companion object {
            /** The ABI arguments of one empty list: its offset, 32, and its length, 0. */
            val EMPTY_LIST: ByteArray = ByteArray(64).also { it[31] = 32 }
        }
    }

    /** Basis points as a percentage, such as 0.5% for 50 (see [percentOf]). */
    object Percent : Display {
        override fun text(value: StepValue): String = percentOf(value.peekWord())
    }

    /** A Uniswap v3 pool fee, a uint24 in hundredths of a bip, as a percentage such as 0.05% (see [feeText]). A wider value is not a fee. */
    object PoolFee : Display {
        private const val UINT24_BITS = 24

        override fun text(value: StepValue): String {
            val fee = value.peekWord()
            require(fee.bitLength() <= UINT24_BITS) { "not a pool fee" }
            return feeText(fee.toInt())
        }
    }

    /**
     * A Uniswap v3 path of one pool or more, as [via] names it in trade order: "via Uniswap v3 (0.3%)" for one pool, and each pool's tokens
     * and fee for more. An exact-output path lists its output first, so it is read from the other end. A path that is not whole pools is
     * not a path.
     */
    class V3Path(private val call: StepCall, private val exactIn: Boolean) : Display {
        override fun text(value: StepValue): String {
            val route = requireNotNull(v3Route(value.peekBytes())) { "not a v3 path" }
            return via(call, "Uniswap v3", if (exactIn) route else route.reversed())
        }
    }

    /** A word as its decimal integer, such as a request number or a category. */
    object Raw : Display {
        override fun text(value: StepValue): String = value.peekWord().toString()
    }

    /**
     * A word that selects the wording, such as "Use" for a flag of 1 and "Stop using" for 0. Each value it shows has its own text, so the
     * wording names the value; a value [texts] does not hold is a describer error, which shows the call as unreadable.
     */
    class Choice(private val texts: Map<BigInteger, String>) : Display {
        init {
            require(texts.isNotEmpty()) { "a choice names at least one value" }
            require(texts.values.none { it.isBlank() }) { "a choice names each value with text" }
            require(texts.values.toSet().size == texts.size) { "a choice names each value with its own text" }
        }

        override fun text(value: StepValue): String = requireNotNull(texts[value.peekWord()]) { "no wording for this value" }
    }

    /** A bytes value as 0x and its lowercase hex, such as the raw input of an action Lensly cannot read. */
    object Hex : Display {
        override fun text(value: StepValue): String = "0x" + value.peekBytes().toHex()
    }

    /** A Compound V3 market by its symbol, such as cWETHv3, on the call's network. A market Lensly does not know is a describer error. */
    class CompoundMarketSymbol(private val call: StepCall) : Display {
        override fun text(value: StepValue): String =
            requireNotNull(ProtocolSteps.compoundMarket(call.chainId, value.peekAddress())) { "not a known market" }.symbol
    }

    /** A Compound V3 bulker action word: its ASCII name, or 0x and its 64 hex digits when it is not a name (see [BulkerSteps.actionLabel]). */
    object BulkerAction : Display {
        override fun text(value: StepValue): String = BulkerSteps.actionLabel(value.peekHex())
    }

    /** A CoW Protocol order UID: its digest, owner and expiry (see [CowSteps.orderText]). */
    class CowOrder(private val call: StepCall) : Display {
        override fun text(value: StepValue): String = CowSteps.orderText(call, value.peekBytes())
    }
}
