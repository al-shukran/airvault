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
}

/** The cut a fee call takes: [bips] of the balance, in basis points, paid to [recipient] first. */
internal class RouterFee(val bips: BigInteger, val recipient: String)

private fun feeText(c: StepCall, fee: RouterFee?): String =
    fee?.let { ", less a ${percentOf(it.bips)} fee for ${c.who(it.recipient)}" }.orEmpty()

/** The step of a call that pays [recipient] and any [fee] recipient. The router takes a given address as it is: no flag is mapped. */
private fun payout(c: StepCall, line: String, what: String, recipient: String?, fee: RouterFee?): Step.Line {
    val main = if (recipient == null) c.paying(line, what, MSG_SENDER) else c.payingAddress(line, what, recipient)
    val fees = fee?.let { c.payingAddress(line, "pays the fee to", it.recipient) } ?: return main
    return Step.Line(main.text, main.warnings + fees.warnings, (main.addresses + fees.addresses).distinct())
}
