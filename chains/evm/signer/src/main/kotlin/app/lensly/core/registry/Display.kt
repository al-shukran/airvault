package app.lensly.core.registry

import app.airvault.chains.evm.signer.ContractCall
import app.lensly.core.wallet.toHex
import java.math.BigInteger

/**
 * The named ways a step line shows one decoded value (FS-660 property 2). [Step.Line.Builder.shown] writes a value only through one of
 * these, so every value a line counts as shown has its text in the line. Each kind reads its value with the non-marking `peek` accessors;
 * the line, not the display, records the value as shown. Every kind is declared here, so the set is read in one place.
 *
 * A line records a value as shown only through an [Identifying] display, whose text tells the value apart from every other value it can
 * write (COMPILED: [Step.Line.Builder.shown] and [Step.Line.Builder.warningShowing] take only that type). A display that is not
 * [Identifying] could write text, but no line could count its value as shown.
 */
internal sealed interface Display {
    /** The text of [value]. */
    fun text(value: StepValue): String

    /** The values this display shows besides the one it writes, such as the token an [Amount] names by its symbol. */
    val alsoShown: List<StepValue> get() = emptyList()

    /**
     * A display whose text differs for every value it writes, so the text identifies its value: two values of one display never share
     * one text, though two displays may (`COMMAND_VERBS` maps 0x00 and 0x01 both to "Swap "). A line counts a value as shown only through
     * one of these ([Step.Line.Builder.shown], [Step.Line.Builder.warningShowing]). An account named by a router flag (0x…01, 0x…02)
     * shares its name with the account the flag stands for, as the router reads the two as one account.
     */
    sealed interface Identifying : Display

    /**
     * An amount of a token, such as 1,234.5 USDC, or its raw integer and full address when the token is unregistered. The amount is exact,
     * and the token is named as [StepCall.symbolOf] names it, by a name that stands for that token alone.
     */
    class Amount private constructor(private val call: StepCall, private val token: String, override val alsoShown: List<StepValue>) : Identifying {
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

    /** A token address by its symbol when that symbol names it alone, and otherwise in full (see [StepCall.symbolOf]). */
    class Symbol(private val call: StepCall) : Identifying {
        override fun text(value: StepValue): String = call.symbolOf(value.peekAddress())
    }

    /** An amount of the native coin, such as 0.5 ETH. */
    class Native(private val call: StepCall) : Identifying {
        override fun text(value: StepValue): String = call.nativeAmount(value.peekWord())
    }

    /** An amount of the wrapped native coin, such as 0.5 WETH. */
    class Wrapped(private val call: StepCall) : Identifying {
        override fun text(value: StepValue): String = call.wrappedAmount(value.peekWord())
    }

    /** An account: "you", the batch that calls the contract, or its full address (see [StepCall.who]). */
    class Who(private val call: StepCall) : Identifying {
        override fun text(value: StepValue): String = call.who(value.peekAddress())
    }

    /** An address in full, its EIP-55 checksum in groups of 4, as an address row shows it (see [fullAddress]). */
    object FullAddress : Identifying {
        override fun text(value: StepValue): String = fullAddress(value.peekAddress())
    }

    /**
     * Where a swap sends its output, when that is not the signer: "kept in the router" or "sent to <name>" (see [StepCall.destination]). A
     * recipient that pays the signer has no destination to show; the step leaves it unshown as [Default.RECIPIENT_SIGNER] instead.
     */
    class Destination(private val call: StepCall) : Identifying {
        override fun text(value: StepValue): String = requireNotNull(call.destination(value.peekAddress())) { "the signer is not a destination" }
    }

    /**
     * A recipient as a router step names it: "you", "the router" for the flag 0x…02 or the router's own address, the batch that calls the
     * router, or its full address (see [StepCall.recipientName]).
     */
    class RecipientName(private val call: StepCall) : Identifying {
        override fun text(value: StepValue): String = call.recipientName(value.peekAddress())
    }

    /** The spender of a Universal Router Permit2 approval: the router itself by name, and any other spender by its full address. */
    class Spender(private val call: StepCall) : Identifying {
        override fun text(value: StepValue): String = UniversalRouterSteps.spenderName(call, value.peekAddress())
    }

    /** Seconds since the epoch as a UTC date and time, such as 2026-11-29 00:27:00 UTC, or the raw number when no clock holds it (see [untilText]). */
    object Date : Identifying {
        override fun text(value: StepValue): String = untilText(value.peekWord())
    }

    /**
     * The amount of an approval of [token] in a field whose largest value is [unlimited], such as a Permit2 uint160 amount, which Permit2
     * never spends down: "unlimited" for that one value, and any other amount exactly, as its quantity in the token's decimals, or its raw
     * base units when they are unknown (see [StepCall.quantity]). The line names the token on its own. A large amount below the largest
     * still warns ([ContractCall.isUnlimited]), but its line shows the amount itself.
     */
    class Allowance(private val call: StepCall, private val token: String, private val unlimited: BigInteger) : Identifying {
        override fun text(value: StepValue): String =
            value.peekWord().let { if (it == unlimited) "unlimited" else call.quantity(it, token) }
    }

    /**
     * A bytes value that holds nothing, by [words] that say so, such as "No commands": its bytes are exactly [nothing], no bytes at all or
     * [EMPTY_LIST]. Any other value holds something, and is not shown this way.
     */
    class Empty(private val words: String, private val nothing: ByteArray = ByteArray(0)) : Identifying {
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
    object Percent : Identifying {
        override fun text(value: StepValue): String = percentOf(value.peekWord())
    }

    /**
     * A portion of [PORTION_WHOLE] as a percentage at full precision, with no rounding, such as 0.25% for 2.5 × 10^15: [Amounts.format] at 16
     * places, which drops only trailing zeros.
     */
    object Portion : Identifying {
        private const val PERCENT_PLACES = 16

        override fun text(value: StepValue): String = Amounts.format(value.peekWord(), PERCENT_PLACES) + "%"
    }

    /** A Uniswap v3 pool fee, a uint24 in hundredths of a bip, as a percentage such as 0.05% (see [feeText]). A wider value is not a fee. */
    object PoolFee : Identifying {
        private const val UINT24_BITS = 24

        override fun text(value: StepValue): String {
            val fee = value.peekWord()
            require(fee.bitLength() <= UINT24_BITS) { "not a pool fee" }
            return feeText(fee.toInt())
        }
    }

    /**
     * A Uniswap v3 path of one pool or more, as [via] names it in trade order: each pool's tokens and fee, such as "via Uniswap v3: WETH →
     * USDC (0.05%)". An exact-output path lists its output first, so it is read from the other end. A path that is not whole pools is not
     * a path.
     */
    class V3Path(private val call: StepCall, private val exactIn: Boolean) : Identifying {
        override fun text(value: StepValue): String {
            val route = requireNotNull(v3Route(value.peekBytes())) { "not a v3 path" }
            return via(call, "Uniswap v3", if (exactIn) route else route.reversed())
        }
    }

    /** A word as its decimal integer, such as a request number or a category. */
    object Raw : Identifying {
        override fun text(value: StepValue): String = value.peekWord().toString()
    }

    /**
     * A word that selects the wording, such as "Use" for a flag of 1 and "Stop using" for 0. Each value it shows has its own text, so the
     * wording names the value; a value [texts] does not hold is a describer error, which shows the call as unreadable. A selector, command
     * or action part is shown by the first words of the branch it chose, and two parts that choose the same first words choose lines that
     * differ in the rest of their words (StepLinesTellPartsApartTest).
     */
    class Choice(private val texts: Map<BigInteger, String>) : Identifying {
        init {
            require(texts.isNotEmpty()) { "a choice names at least one value" }
            require(texts.values.none { it.isBlank() }) { "a choice names each value with text" }
            require(texts.values.toSet().size == texts.size) { "a choice names each value with its own text" }
        }

        override fun text(value: StepValue): String = requireNotNull(texts[value.peekWord()]) { "no wording for this value" }
    }

    /** A bytes value as 0x and its lowercase hex, such as the raw input of an action Lensly cannot read. */
    object Hex : Identifying {
        override fun text(value: StepValue): String = "0x" + value.peekBytes().toHex()
    }

    /** A Compound V3 market by its symbol, such as cWETHv3, on the call's network. A market Lensly does not know is a describer error. */
    class CompoundMarketSymbol(private val call: StepCall) : Identifying {
        override fun text(value: StepValue): String =
            requireNotNull(ProtocolSteps.compoundMarket(call.chainId, value.peekAddress())) { "not a known market" }.symbol
    }

    /** A Compound V3 bulker action word: its ASCII name, or 0x and its 64 hex digits when it is not a name (see [BulkerSteps.actionLabel]). */
    object BulkerAction : Identifying {
        override fun text(value: StepValue): String = BulkerSteps.actionLabel(value.peekHex())
    }

    /** A CoW Protocol order UID: its digest in full, its owner and its expiry (see [CowSteps.orderText]). */
    class CowOrder(private val call: StepCall) : Identifying {
        override fun text(value: StepValue): String = CowSteps.orderText(call, value.peekBytes())
    }
}
