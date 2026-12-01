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
    /**
     * A SwapRouter02 Uniswap v3 swap along [route] in trade order: an exact input spends [amount] for at least [limit], and an exact output
     * buys [amount] for at most [limit]. An exact input of zero spends the balance the router holds. The output goes to [recipient].
     */
    class SwapRouter02Swap(val route: Route, val recipient: String, val amount: BigInteger, val limit: BigInteger, val exactIn: Boolean) :
        RouterEffect {
        val tokenIn: String get() = route.tokens.first()
        val tokenOut: String get() = route.tokens.last()

        /** Whether the swap spends all [tokenIn] the router holds: an exact input of zero, CONTRACT_BALANCE in SwapRouter02. */
        val allIn: Boolean get() = exactIn && amount.signum() == 0

        internal fun line(c: StepCall): Step.Line {
            val sentence = if (exactIn) {
                val spend = if (allIn) "all ${c.symbolOf(tokenIn)} the router holds" else "exactly ${c.amount(amount, tokenIn)}"
                "Swap $spend for ≥ ${c.amount(limit, tokenOut)}"
            } else {
                "Swap up to ${c.amount(limit, tokenIn)} for exactly ${c.amount(amount, tokenOut)}"
            }
            val to = c.destination(recipient)?.let { ", $it" }.orEmpty()
            return c.paying("$sentence ${via(c, "Uniswap v3", route)}$to", "pays the swap output to", recipient)
        }
    }

    /**
     * SwapRouter02's unwrapWETH9: unwraps all the WETH the router holds, if at least [minimum], and sends the ETH to [recipient] less any
     * [fee]. A null [recipient] is the message sender. The router takes a given address as it is: no flag is mapped.
     */
    class SwapRouter02Unwrap(val minimum: BigInteger, val recipient: String?, val fee: RouterFee?) : RouterEffect {
        internal fun line(c: StepCall): Step.Line {
            val least = if (minimum.signum() == 0) "" else " (at least ${c.wrappedAmount(minimum)})"
            val to = recipient?.let(c::who) ?: c.callerName
            val line = "Unwrap all ${c.wrappedSymbol} the router holds → ${c.network.nativeSymbol} for $to${feeText(c, fee)}$least"
            return payout(c, line, "sends the unwrapped ${c.network.nativeSymbol} to", recipient, fee)
        }
    }

    /**
     * SwapRouter02's sweepToken: sends all [token] the router holds, if at least [minimum], to [recipient] less any [fee]. A null [recipient]
     * is the message sender. The router takes a given address as it is: no flag is mapped.
     */
    class SwapRouter02Sweep(val token: String, val minimum: BigInteger, val recipient: String?, val fee: RouterFee?) : RouterEffect {
        internal fun line(c: StepCall): Step.Line {
            val least = if (minimum.signum() == 0) "" else " (at least ${c.amount(minimum, token)})"
            val to = recipient?.let(c::who) ?: c.callerName
            val line = "Sweep all ${c.symbolOf(token)} held by the router to $to${feeText(c, fee)}$least"
            return payout(c, line, "sweeps the router's tokens to", recipient, fee)
        }
    }

    /** SwapRouter02's refundETH: sends all the native coin the router holds to the message sender. */
    object SwapRouter02Refund : RouterEffect {
        internal fun line(c: StepCall): Step.Line = c.paying(
            "Refund all ${c.network.nativeSymbol} the router holds to ${c.callerName}",
            "refunds the router's ${c.network.nativeSymbol} to",
            MSG_SENDER,
        )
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

/** The cut a fee call takes: [bips] of the balance, in basis points, paid to [recipient] first. */
internal class RouterFee(val bips: BigInteger, val recipient: String)

private fun feeText(c: StepCall, fee: RouterFee?): String =
    fee?.let { ", less a ${percentOf(it.bips)} fee for ${c.who(it.recipient)}" }.orEmpty()

/** The step of a call that pays [recipient] and any [fee] recipient. The router takes a given address as it is: no flag is mapped. */
private fun payout(c: StepCall, sentence: String, what: String, recipient: String?, fee: RouterFee?): Step.Line {
    val main = if (recipient == null) c.paying(sentence, what, MSG_SENDER) else c.payingAddress(sentence, what, recipient)
    val fees = fee?.let { c.payingAddress(sentence, "pays the fee to", it.recipient) } ?: return main
    return line {
        text(sentence)
        (main.warnings + fees.warnings).forEach { warning(it) }
        (main.addresses + fees.addresses).distinct().forEach { addressRow(it) }
    }
}
