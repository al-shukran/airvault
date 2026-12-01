package app.lensly.core.registry

import java.math.BigInteger

/**
 * What one router command a describer reads does to the router's balances, as one value (FS-660 property 3). A describer builds the effect
 * from the values it decoded and hands it to [StepCall.apply], the one place that appends the effect's ops to the router log and renders
 * its line from the same fields, so the line shows the amount and token the ops record, and each effect appends its ops once.
 *
 * Which ops each kind appends is a model of Uniswap's own contracts, which Lensly cannot run: it is TRUSTED, and each branch of
 * [StepCall.apply] cites the upstream source it models at these pinned commits (FS-660 Trusted Base):
 * - SwapRouter02: Uniswap/swap-router-contracts v1.3.0, commit c696aada49b33c8e764e6f0bd0a0a56bd8aa455f. The previous release, v1.1.0
 *   (8fe4f086cee7c08f0bdb6ebe20c9ab615921c65f), has the same router contracts line for line.
 * - its payments: Uniswap/v3-periphery v1.3.0, commit 80f26c86c57b8a5e4b913f42844d4c8bd274d058. The previous release, v1.2.0
 *   (42d7ed83c0608b210d89c1b9f115de682b3e6365), differs only in the visibility of unwrapWETH9 and sweepToken, on the same lines.
 * - Universal Router: Uniswap/universal-router b122a8d2a5d5cdd616252e62cc5c112cb99b432d, the source of the V2 deployment, and
 *   95f11c086593f5c45a6c0bf2fd22ae8e8b6ba764, the source of the V1.2 deployment: the two versions Lensly approves. Each branch cites
 *   the V2 lines and the V1.2 lines. They model each command the same way; PAY_PORTION of 0 bips reverts on V1.2 only.
 * - its v4 swap: Uniswap/v4-periphery 4d85e047e321d0c02134fec9044879c0cd00ea7d, which the V2 source pins as lib/v4-periphery. V1.2
 *   has no v4 swap.
 */
internal sealed interface RouterEffect {
    /*
     * The SwapRouter02 effects carry the decoded values their line shows, and [StepCall.apply] reads the same values with `peek` for the
     * ops (FS-660 properties 2 and 3). [selector] is the selector part of a call inside a multicall ([StepValue.call]), which the line shows
     * by its first words, or null for a call made on its own, whose selector is not a decoded value.
     */

    /**
     * A SwapRouter02 Uniswap v3 swap through [path]: an exact input spends [amount] for at least [limit], and an exact output buys [amount]
     * for at most [limit]. An exact input of zero spends the balance the router holds. The output goes to [recipient].
     */
    class SwapRouter02Swap(
        val selector: StepValue?,
        val path: SwapPath,
        val recipient: StepValue,
        val amount: StepValue,
        val limit: StepValue,
        val exactIn: Boolean,
    ) : RouterEffect {
        /** The tokens and fees of [path] in trade order. */
        val route: Route = path.route(exactIn)
        val tokenIn: String get() = route.tokens.first()
        val tokenOut: String get() = route.tokens.last()

        /** Whether the swap spends all [tokenIn] the router holds: an exact input of zero, CONTRACT_BALANCE in SwapRouter02. */
        val allIn: Boolean get() = exactIn && amount.peekWord().signum() == 0

        internal fun line(c: StepCall): Step.Line = line {
            // One pool names its tokens as decoded values; a path names them in its own bytes, which the route display shows.
            val pool = path as? SwapPath.OnePool
            val amountIn = pool?.let { Display.Amount(c, it.tokenIn) } ?: Display.Amount(c, tokenIn)
            val amountOut = pool?.let { Display.Amount(c, it.tokenOut) } ?: Display.Amount(c, tokenOut)
            verb(selector, "Swap ")
            if (exactIn) {
                if (allIn) {
                    shown(amount, ALL)
                    if (pool != null) shown(pool.tokenIn, Display.Symbol(c)) else text(c.symbolOf(tokenIn))
                    text(" the router holds")
                } else {
                    text("exactly ")
                    shown(amount, amountIn)
                }
                text(" for ≥ ")
                shown(limit, amountOut)
            } else {
                text("up to ")
                shown(limit, amountIn)
                text(" for exactly ")
                shown(amount, amountOut)
            }
            text(" ")
            when (path) {
                is SwapPath.OnePool -> {
                    text("via Uniswap v3 (")
                    shown(path.fee, Display.PoolFee)
                    text(")")
                }
                is SwapPath.Pools -> shown(path.path, Display.V3Path(c, exactIn))
            }
            if (c.paysSigner(recipient.peekAddress())) {
                recipient.unshownAsDefault(Default.RECIPIENT_SIGNER, c)
            } else {
                text(", ")
                shown(recipient, Display.Destination(c))
            }
            payees(c, SWAP_OUTPUT to c.payee(recipient.peekAddress()))
        }
    }

    /**
     * SwapRouter02's unwrapWETH9: unwraps all the WETH the router holds, if at least [minimum], and sends the ETH to [recipient] less any
     * [fee]. A null [recipient] is the message sender. The router takes a given address as it is: no flag is mapped.
     */
    class SwapRouter02Unwrap(val selector: StepValue?, val minimum: StepValue, val recipient: StepValue?, val fee: RouterFee?) : RouterEffect {
        internal fun line(c: StepCall): Step.Line = payout(c, "sends the unwrapped ${c.network.nativeSymbol} to", recipient, fee) {
            verb(selector, "Unwrap ")
            text("all ${c.wrappedSymbol} the router holds → ${c.network.nativeSymbol} for ")
            account(c, recipient)
            feeCut(c, fee)
            least(c, minimum, Display.Wrapped(c))
        }
    }

    /**
     * SwapRouter02's sweepToken: sends all [token] the router holds, if at least [minimum], to [recipient] less any [fee]. A null [recipient]
     * is the message sender. The router takes a given address as it is: no flag is mapped.
     */
    class SwapRouter02Sweep(val selector: StepValue?, val token: StepValue, val minimum: StepValue, val recipient: StepValue?, val fee: RouterFee?) :
        RouterEffect {
        internal fun line(c: StepCall): Step.Line = payout(c, "sweeps the router's tokens to", recipient, fee) {
            verb(selector, "Sweep ")
            text("all ")
            shown(token, Display.Symbol(c))
            text(" held by the router to ")
            account(c, recipient)
            feeCut(c, fee)
            least(c, minimum, Display.Amount(c, token))
        }
    }

    /** SwapRouter02's refundETH: sends all the native coin the router holds to the message sender. */
    class SwapRouter02Refund(val selector: StepValue?) : RouterEffect {
        internal fun line(c: StepCall): Step.Line = line {
            verb(selector, "Refund ")
            text("all ${c.network.nativeSymbol} the router holds to ${c.callerName}")
            payees(c, "refunds the router's ${c.network.nativeSymbol} to" to c.payee(MSG_SENDER))
        }
    }

    /**
     * A Universal Router Uniswap v3 swap along [route] in trade order: an exact input spends [amount] for at least [limit], and an exact
     * output buys [amount] for at most [limit]. An exact input of [CONTRACT_BALANCE] spends the balance the router holds. The output goes
     * to [recipient]; the signer, or the batch that calls the router, pays when [payerIsUser], and the router pays otherwise.
     */
    class UniversalRouterV3Swap(
        val route: Route,
        val recipient: String,
        val amount: BigInteger,
        val limit: BigInteger,
        val exactIn: Boolean,
        val payerIsUser: Boolean,
    ) : RouterEffect {
        val tokenIn: String get() = route.tokens.first()
        val tokenOut: String get() = route.tokens.last()

        internal fun line(c: StepCall): Step.Line {
            val sentence = if (exactIn) {
                val spend = if (amount == CONTRACT_BALANCE) "all ${c.symbolOf(tokenIn)} the router holds" else "exactly ${c.amount(amount, tokenIn)}"
                "Swap $spend for ≥ ${c.amount(limit, tokenOut)}"
            } else {
                "Swap up to ${c.amount(limit, tokenIn)} for exactly ${c.amount(amount, tokenOut)}"
            }
            return c.paying(sentence + " " + via(c, "Uniswap v3", route) + tail(c, recipient, payerIsUser), SWAP_OUTPUT, recipient)
        }
    }

    /**
     * A Universal Router Uniswap v2 swap along [path]: as [UniversalRouterV3Swap], and an exact input of zero swaps what was already sent
     * to the first pool.
     */
    class UniversalRouterV2Swap(
        val path: List<String>,
        val recipient: String,
        val amount: BigInteger,
        val limit: BigInteger,
        val exactIn: Boolean,
        val payerIsUser: Boolean,
    ) : RouterEffect {
        val tokenIn: String get() = path.first()
        val tokenOut: String get() = path.last()

        internal fun line(c: StepCall): Step.Line {
            val sentence = when {
                !exactIn -> "Swap up to ${c.amount(limit, tokenIn)} for exactly ${c.amount(amount, tokenOut)}"
                amount.signum() == 0 -> "Swap the input already sent to the Uniswap v2 pool for ≥ ${c.amount(limit, tokenOut)}"
                amount == CONTRACT_BALANCE -> "Swap all ${c.symbolOf(tokenIn)} the router holds for ≥ ${c.amount(limit, tokenOut)}"
                else -> "Swap exactly ${c.amount(amount, tokenIn)} for ≥ ${c.amount(limit, tokenOut)}"
            }
            val line = sentence + " " + via(c, "Uniswap v2", Route(path, emptyList())) + tail(c, recipient, payerIsUser)
            return c.paying(line, SWAP_OUTPUT, recipient)
        }
    }

    /** The Universal Router's PERMIT2_TRANSFER_FROM: Permit2 moves [amount] of [token] from the message sender to [recipient]. */
    class UniversalRouterPermit2Transfer(val token: String, val recipient: String, val amount: BigInteger) : RouterEffect {
        internal fun line(c: StepCall): Step.Line {
            val line = "Transfer ${c.amount(amount, token)} from ${c.callerName} to ${c.recipientName(recipient)} via Permit2"
            return c.paying(line, "moves your tokens to", recipient)
        }
    }

    /**
     * One detail of the Universal Router's PERMIT2_TRANSFER_FROM_BATCH: Permit2 moves [amount] of [token] from [from] to [to]. Permit2
     * takes [to] as it is, so no flag is mapped.
     */
    class UniversalRouterPermit2TransferBatchItem(val from: String, val to: String, val amount: BigInteger, val token: String) : RouterEffect {
        internal fun line(c: StepCall): Step.Line =
            c.payingAddress("Transfer ${c.amount(amount, token)} from ${c.who(from)} to ${c.who(to)} via Permit2", "moves tokens to", to)
    }

    /** The Universal Router's SWEEP: sends all [token] the router holds, if at least [minimum], to [recipient]. */
    class UniversalRouterSweep(val token: String, val recipient: String, val minimum: BigInteger) : RouterEffect {
        internal fun line(c: StepCall): Step.Line {
            val least = if (minimum.signum() == 0) "" else " (at least ${c.amount(minimum, token)})"
            val line = "Sweep all ${c.symbolOf(token)} held by the router to ${c.recipientName(recipient)}$least"
            return c.paying(line, "sweeps the router's tokens to", recipient)
        }
    }

    /**
     * The Universal Router's TRANSFER: sends [value] of [token] from the router to [recipient]. The router reads [CONTRACT_BALANCE] as
     * all it holds for tokens only, so a native transfer of that value is the amount it is.
     */
    class UniversalRouterTransfer(val token: String, val recipient: String, val value: BigInteger) : RouterEffect {
        /** Whether the transfer sends all [token] the router holds. */
        val allOfToken: Boolean get() = token != NATIVE_COIN && value == CONTRACT_BALANCE

        internal fun line(c: StepCall): Step.Line {
            val name = c.recipientName(recipient)
            val sentence = if (allOfToken) {
                "Transfer all ${c.symbolOf(token)} held by the router to $name"
            } else {
                "Transfer ${c.amount(value, token)} from the router to $name"
            }
            return c.paying(sentence, "transfers the router's tokens to", recipient)
        }
    }

    /** The Universal Router's PAY_PORTION: sends [bips] basis points of the [token] the router holds to [recipient]. */
    class UniversalRouterPayPortion(val token: String, val recipient: String, val bips: BigInteger) : RouterEffect {
        internal fun line(c: StepCall): Step.Line {
            val line = "Pay ${percentOf(bips)} of the router's ${c.symbolOf(token)} balance to ${c.recipientName(recipient)}"
            return c.paying(line, "pays part of the router's tokens to", recipient)
        }
    }

    /** The Universal Router's WRAP_ETH: wraps [amount] of the router's native coin, or all of it for [CONTRACT_BALANCE], for [recipient]. */
    class UniversalRouterWrapEth(val recipient: String, val amount: BigInteger) : RouterEffect {
        internal fun line(c: StepCall): Step.Line {
            val what = if (amount == CONTRACT_BALANCE) "all ${c.network.nativeSymbol} the router holds" else c.nativeAmount(amount)
            val place = when (val name = c.recipientName(recipient)) {
                "the router" -> " in the router"
                "you" -> ""
                else -> " for $name"
            }
            return c.paying("Wrap $what → ${c.wrappedSymbol}$place", "wraps ${c.network.nativeSymbol} for", recipient)
        }
    }

    /** The Universal Router's UNWRAP_WETH: unwraps all the WETH the router holds, if at least [minimum], for [recipient]. */
    class UniversalRouterUnwrapWeth(val recipient: String, val minimum: BigInteger) : RouterEffect {
        internal fun line(c: StepCall): Step.Line {
            val least = if (minimum.signum() == 0) "" else " (at least ${c.wrappedAmount(minimum)})"
            val name = c.recipientName(recipient)
            val to = if (name == "the router") "in the router" else "for $name"
            val line = "Unwrap all ${c.wrappedSymbol} the router holds → ${c.network.nativeSymbol} $to$least"
            return c.paying(line, "sends the unwrapped ${c.network.nativeSymbol} to", recipient)
        }
    }

    /**
     * A v4 swap along [route] in trade order, through pools with [hooks]: an exact input spends [amount] for at least [limit], and an exact
     * output buys [amount] for at most [limit]. A zero amount is the router's whole credit for an exact input, and its whole debt for an
     * exact output.
     */
    class V4Swap(val route: Route, val hooks: List<String>, val amount: BigInteger, val limit: BigInteger, val exactIn: Boolean) : RouterEffect {
        val tokenIn: String get() = route.tokens.first()
        val tokenOut: String get() = route.tokens.last()

        internal fun line(c: StepCall): Step.Line {
            val sentence = if (exactIn) {
                val spend = if (amount.signum() == 0) "all ${c.symbolOf(tokenIn)} owed to the router" else "exactly ${c.amount(amount, tokenIn)}"
                "Swap $spend for ≥ ${c.amount(limit, tokenOut)}"
            } else {
                val buy = if (amount.signum() == 0) "all ${c.symbolOf(tokenOut)} the router owes" else "exactly ${c.amount(amount, tokenOut)}"
                "Swap up to ${c.amount(limit, tokenIn)} for $buy"
            }
            return line {
                text("$sentence ${viaV4(c, route)}")
                hookWarnings(hooks).forEach { warning(it) }
            }
        }
    }

    /**
     * The v4 SETTLE: pays [amount] of [currency], all the router holds for [CONTRACT_BALANCE], or the router's whole debt for zero, to the
     * pool manager. The signer, or the batch that calls the router, pays when [payerIsUser], and the router pays otherwise. A native coin
     * always comes from the router, so [payerIsUser] is false for it.
     */
    class V4Settle(val currency: String, val amount: BigInteger, val payerIsUser: Boolean) : RouterEffect {
        internal fun line(c: StepCall): Step.Line {
            val what = when (amount) {
                CONTRACT_BALANCE -> "all ${c.symbolOf(currency)} the router holds"
                BigInteger.ZERO -> "all ${c.symbolOf(currency)} the router owes"
                else -> c.amount(amount, currency)
            }
            val payer = when {
                currency == NATIVE_COIN -> ""
                payerIsUser -> " from ${c.callerName}"
                else -> " from the router"
            }
            return line { text("Pay $what$payer to $UNISWAP_V4") }
        }
    }

    /** The v4 TAKE: takes [amount] of [currency], or the router's whole credit for zero, from the pool manager to [recipient]. */
    class V4Take(val currency: String, val recipient: String, val amount: BigInteger) : RouterEffect {
        internal fun line(c: StepCall): Step.Line {
            val what = if (amount.signum() == 0) "all ${c.symbolOf(currency)} owed to the router" else c.amount(amount, currency)
            return c.paying("Take $what from $UNISWAP_V4 to ${c.recipientName(recipient)}", V4_TAKES, recipient)
        }
    }

    /** The v4 TAKE_PORTION: takes [bips] basis points of the router's whole credit of [currency] to [recipient]. */
    class V4TakePortion(val currency: String, val recipient: String, val bips: BigInteger) : RouterEffect {
        internal fun line(c: StepCall): Step.Line {
            val line = "Take ${percentOf(bips)} of all ${c.symbolOf(currency)} owed to the router from $UNISWAP_V4 to ${c.recipientName(recipient)}"
            return c.paying(line, "sends part of the swap output to", recipient)
        }
    }
}

/** ActionConstants.CONTRACT_BALANCE: an amount that means the whole balance the router holds. */
internal val CONTRACT_BALANCE: BigInteger = BigInteger.ONE.shiftLeft(255)

/** BipsLibrary.BPS_DENOMINATOR: a portion of this many basis points is the whole balance, and the router refuses a larger one. */
internal val BPS_DENOMINATOR: BigInteger = BigInteger.valueOf(10_000)

/** How the steps name the v4 pool manager. */
internal const val UNISWAP_V4 = "Uniswap v4"

/** What a v4 take does, as the warning of a step that pays another address reads it. */
internal const val V4_TAKES = "sends the swap output to"

private const val SWAP_OUTPUT = "pays the swap output to"
private const val NO_HOOK = "0x0000000000000000000000000000000000000000"

/** What a swap says about its payer and its recipient, after its route: nothing when the payer is the router and the recipient is you. */
private fun tail(c: StepCall, recipient: String, payerIsUser: Boolean): String {
    val notes = listOfNotNull(if (payerIsUser) "paid by ${c.callerName}" else null, c.destination(recipient))
    return notes.joinToString("") { ", $it" }
}

/** The route as the Uniswap v3 steps name one: "via Uniswap v4 (0.3%)" for one pool, and each pool in trade order for more. */
private fun viaV4(c: StepCall, route: Route): String {
    val hops = route.tokens.zipWithNext()
    if (hops.size == 1) return "via $UNISWAP_V4 (${feeText(route.fees[0])})"
    val pools = hops.mapIndexed { index, (from, to) -> "${c.symbolOf(from)} → ${c.symbolOf(to)} (${feeText(route.fees[index])})" }
    return "via $UNISWAP_V4: " + pools.joinToString(", ")
}

/** One warning per distinct hook. A hook runs its own code in its pool, so the amounts of the swap can differ from those shown. */
private fun hookWarnings(hooks: List<String>): List<String> = hooks.filter { it != NO_HOOK }.distinct().map { hook ->
    "A pool hook at ${shortAddress(hook)} runs its own code during this swap, so the amounts can differ from those shown."
}

/**
 * The pools of a SwapRouter02 swap, as the call names them: [OnePool] by its two tokens and fee (exactInputSingle, exactOutputSingle), or
 * [Pools] by a Uniswap v3 path of one pool or more (exactInput, exactOutput).
 */
internal sealed interface SwapPath {
    /** The tokens and fees in trade order. */
    fun route(exactIn: Boolean): Route

    /** One pool: [tokenIn] and [tokenOut] in trade order, and the pool's [fee], a uint24 the describer has checked. */
    class OnePool(val tokenIn: StepValue, val tokenOut: StepValue, val fee: StepValue) : SwapPath {
        override fun route(exactIn: Boolean): Route = Route(listOf(tokenIn.peekAddress(), tokenOut.peekAddress()), listOf(fee.peekWord().toInt()))
    }

    /** A path of whole pools, which the describer has checked. An exact-output path lists its output first, so it is read from the other end. */
    class Pools(val path: StepValue) : SwapPath {
        override fun route(exactIn: Boolean): Route = requireNotNull(v3Route(path.peekBytes())) { "not a v3 path" }.let { if (exactIn) it else it.reversed() }
    }
}

/** The cut a fee call takes: [bips] of the balance, in basis points, paid to [recipient] first. */
internal class RouterFee(val bips: StepValue, val recipient: StepValue)

/** An exact input of zero, which spends all the router holds, shown by its wording. */
private val ALL = Display.Choice(mapOf(BigInteger.ZERO to "all "))

/** The first words of a SwapRouter02 line: they show the [selector] part of a call inside a multicall, which chose this line, or are plain text. */
private fun Step.Line.Builder.verb(selector: StepValue?, verb: String) {
    if (selector != null) shown(selector, Display.Choice(mapOf(selector.peekWord() to verb))) else text(verb)
}

/** The account a payout reaches: [recipient] as given, or the message sender when the call names none. */
private fun Step.Line.Builder.account(c: StepCall, recipient: StepValue?) {
    if (recipient != null) shown(recipient, Display.Who(c)) else text(c.callerName)
}

/** ", less a 0.5% fee for <who>" for a call with a [fee], and nothing for one without. */
private fun Step.Line.Builder.feeCut(c: StepCall, fee: RouterFee?) {
    if (fee == null) return
    text(", less a ")
    shown(fee.bips, Display.Percent)
    text(" fee for ")
    shown(fee.recipient, Display.Who(c))
}

/** " (at least <minimum>)", or nothing for a minimum of 0, which changes nothing and is left unshown as [Default.MINIMUM_ZERO]. */
private fun Step.Line.Builder.least(c: StepCall, minimum: StepValue, display: Display) {
    if (minimum.peekWord().signum() == 0) {
        minimum.unshownAsDefault(Default.MINIMUM_ZERO, c)
        return
    }
    text(" (at least ")
    shown(minimum, display)
    text(")")
}

/**
 * The warnings and address rows of the accounts a step pays: each pair is what the step does and the account it pays, or null when it keeps
 * the tokens in the router. Each account that is not the signer gets its warning, "This <what> <account>, not you", in order, and then its
 * address row, once.
 */
private fun Step.Line.Builder.payees(c: StepCall, vararg accounts: Pair<String, String?>) {
    val others = accounts.mapNotNull { (what, account) -> account?.takeIf { it != c.from }?.let { what to it } }
    others.forEach { (what, account) -> notYou(c.from, what, account).forEach { warning(it) } }
    others.map { it.second }.distinct().forEach { addressRow(it) }
}

/**
 * The one line of a call that pays [recipient], or the message sender when it is null, and any [fee] recipient, written by [write]. The
 * router takes a given address as it is: no flag is mapped.
 */
private fun payout(c: StepCall, what: String, recipient: StepValue?, fee: RouterFee?, write: Step.Line.Builder.() -> Unit): Step.Line = line {
    write()
    payees(c, what to (recipient?.peekAddress() ?: c.payee(MSG_SENDER)), "pays the fee to" to fee?.recipient?.peekAddress())
}
