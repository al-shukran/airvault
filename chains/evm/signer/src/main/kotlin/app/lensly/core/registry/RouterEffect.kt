package app.lensly.core.registry

import app.airvault.chains.evm.signer.ContractCall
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
 * - Universal Router: Uniswap/universal-router b122a8d2a5d5cdd616252e62cc5c112cb99b432d, the source of the V2 deployment,
 *   95f11c086593f5c45a6c0bf2fd22ae8e8b6ba764, the source of the V1.2 deployment, and 999d561c3ad58fb5cab91b602911f3c75591a9c7, the
 *   source of the 2.1.1 deployment (2.1.2, 802fe4c18f47300e0f183e2a42e9146ec2ea9fc3, has the same contracts): the versions Lensly
 *   approves. Each branch cites the V2, V1.2 and 2.1.1 lines. They model each command the same way; PAY_PORTION of 0 bips reverts on
 *   V1.2 only, and PAY_PORTION_FULL_PRECISION is 2.1.x only.
 * - its v4 swap: Uniswap/v4-periphery 4d85e047e321d0c02134fec9044879c0cd00ea7d, which the V2 source pins as lib/v4-periphery. V1.2
 *   has no v4 swap. Universal Router 2.1.1 pins 3231810e39b8c4d569b9d66907fa4ef8cd2cec22 and 2.1.2 pins
 *   545a5d2a87228167edde48f3b9eda122d1e3c4d6, which run each v4 effect the same way ([V4SwapSteps.Periphery] names what differs).
 */
internal sealed interface RouterEffect {
    /*
     * The SwapRouter02 effects carry the decoded values their line shows, and [StepCall.apply] reads the same values with `peek` for the
     * ops (FS-660 properties 2 and 3). [selector] is the selector part of a call inside a multicall ([StepValue.call]), which the line shows
     * by its first words, or null for a call made on its own, whose selector is not a decoded value.
     */

    /**
     * A SwapRouter02 Uniswap v3 swap through [path]: an exact input spends up to [amount] for at least [limit], and an exact output buys
     * [amount] for at most [limit]. An exact input of zero spends up to the balance the router holds. The router swaps with the widest
     * price limit, and the pool stops there, so an exact input may spend less than its amount; an exact output reverts unless it buys
     * all of [amount]. The output goes to [recipient].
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

        /**
         * The line of this swap. [wrapped] says [StepCall.apply] read it as paid from the router's ETH: pay() wraps that ETH instead of
         * spending the WETH the router holds, whenever the router holds as much ETH as the pool asks, so the line names the ETH too.
         */
        internal fun line(c: StepCall, wrapped: Boolean): Step.Line = line {
            // One pool names its tokens as decoded values; a path names them in its own bytes, which the route display shows.
            val pool = path as? SwapPath.OnePool
            val amountIn = pool?.let { Display.Amount(c, it.tokenIn) } ?: Display.Amount(c, tokenIn)
            val amountOut = pool?.let { Display.Amount(c, it.tokenOut) } ?: Display.Amount(c, tokenOut)
            verb(selector, "Swap ")
            if (exactIn) {
                // The widest price limit lets the pool stop short of the amount, so an exact input is "up to", never "exactly".
                text("up to ")
                if (allIn) {
                    shown(amount, ALL)
                    if (pool != null) shown(pool.tokenIn, Display.Symbol(c)) else text(c.symbolOf(tokenIn))
                    text(" the router holds")
                    if (wrapped) text(", paid with its ${c.network.nativeSymbol} when it holds enough,")
                } else {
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

    /*
     * The Universal Router effects carry the decoded values their line shows, as the SwapRouter02 effects do, and [command] is the part of
     * the router's commands that chose the effect ([StepValue.eachByte]), which the line shows by its first words
     * ([UniversalRouterSteps.commandVerb]).
     */

    /**
     * A Universal Router Uniswap v3 swap through [path]: an exact input spends up to [amount] for at least [limit], and an exact output
     * buys [amount] for at most [limit]. An exact input of [CONTRACT_BALANCE] spends up to the balance the router holds. The router swaps
     * with the widest price limit, and the pool stops there, so an exact input may spend less than its amount; an exact output reverts
     * unless it buys all of [amount]. The output goes to [recipient]; the signer, or the batch that calls the router, pays when
     * [payerIsUser] is true, and the router pays otherwise.
     */
    class UniversalRouterV3Swap(
        val command: StepValue,
        val path: StepValue,
        val recipient: StepValue,
        val amount: StepValue,
        val limit: StepValue,
        val exactIn: Boolean,
        val payerIsUser: StepValue,
    ) : RouterEffect {
        /** The tokens and fees of [path] in trade order: an exact-output path lists the token it pays out first. */
        val route: Route = SwapPath.Pools(path).route(exactIn)
        val tokenIn: String get() = route.tokens.first()
        val tokenOut: String get() = route.tokens.last()

        internal fun line(c: StepCall): Step.Line = line {
            shown(command, UniversalRouterSteps.commandVerb(command))
            if (exactIn) {
                // The pool stops at the router's price limit, so it may take less than the amount: "up to", never "exactly".
                text("up to ")
                if (amount.peekWord() == CONTRACT_BALANCE) {
                    shown(amount, ALL_BALANCE)
                    text("${c.symbolOf(tokenIn)} the router holds")
                } else {
                    shown(amount, Display.Amount(c, tokenIn))
                }
                text(" for ≥ ")
                shown(limit, Display.Amount(c, tokenOut))
            } else {
                text("up to ")
                shown(limit, Display.Amount(c, tokenIn))
                text(" for exactly ")
                shown(amount, Display.Amount(c, tokenOut))
            }
            text(" ")
            shown(path, Display.V3Path(c, exactIn))
            tail(c, recipient, payerIsUser)
        }
    }

    /**
     * A Universal Router Uniswap v2 swap along [path], its tokens in trade order: as [UniversalRouterV3Swap], and an exact input of zero
     * swaps what was already sent to the first pool, so no one pays and [payerIsUser] is not used.
     */
    class UniversalRouterV2Swap(
        val command: StepValue,
        val path: List<StepValue>,
        val recipient: StepValue,
        val amount: StepValue,
        val limit: StepValue,
        val exactIn: Boolean,
        val payerIsUser: StepValue,
    ) : RouterEffect {
        val tokenIn: String get() = path.first().peekAddress()
        val tokenOut: String get() = path.last().peekAddress()

        /** Whether the swap is an exact input of zero, Constants.ALREADY_PAID: the router makes no payment, so the payer is not used. */
        val alreadyPaid: Boolean get() = exactIn && amount.peekWord().signum() == 0

        internal fun line(c: StepCall): Step.Line = line {
            val amountIn = Display.Amount(c, path.first())
            val amountOut = Display.Amount(c, path.last())
            shown(command, UniversalRouterSteps.commandVerb(command))
            when {
                !exactIn -> {
                    text("up to ")
                    shown(limit, amountIn)
                    text(" for exactly ")
                    shown(amount, amountOut)
                }
                alreadyPaid -> {
                    // The input token is named, as no amount of this line names it when the path is one pool.
                    text("the ")
                    shown(path.first(), Display.Symbol(c))
                    shown(amount, ALREADY_PAID)
                    text(" for ≥ ")
                    shown(limit, amountOut)
                }
                amount.peekWord() == CONTRACT_BALANCE -> {
                    shown(amount, ALL_BALANCE)
                    shown(path.first(), Display.Symbol(c))
                    text(" the router holds for ≥ ")
                    shown(limit, amountOut)
                }
                else -> {
                    text("exactly ")
                    shown(amount, amountIn)
                    text(" for ≥ ")
                    shown(limit, amountOut)
                }
            }
            // As [via] names a route with no fees: one pool by the protocol alone, and more by each token in trade order.
            text(" via Uniswap v2")
            if (path.size > 2) {
                text(": ")
                path.forEachIndexed { index, token ->
                    if (index > 0) text(" → ")
                    shown(token, Display.Symbol(c))
                }
            }
            if (alreadyPaid) payerIsUser.exempt(ALREADY_PAID_PAYER)
            tail(c, recipient, payerIsUser.takeUnless { alreadyPaid })
        }
    }

    /** The Universal Router's PERMIT2_TRANSFER_FROM: Permit2 moves [amount] of [token] from the message sender to [recipient]. */
    class UniversalRouterPermit2Transfer(val command: StepValue, val token: StepValue, val recipient: StepValue, val amount: StepValue) :
        RouterEffect {
        internal fun line(c: StepCall): Step.Line = line {
            shown(command, UniversalRouterSteps.commandVerb(command))
            shown(amount, Display.Amount(c, token))
            text(" from ${c.callerName} to ")
            shown(recipient, Display.RecipientName(c))
            text(" via Permit2")
            payees(c, "moves your tokens to" to c.payee(recipient.peekAddress()))
        }
    }

    /**
     * One detail of the Universal Router's PERMIT2_TRANSFER_FROM_BATCH: Permit2 moves [amount] of [token] from [from] to [to]. Permit2
     * takes [to] as it is, so no flag is mapped.
     */
    class UniversalRouterPermit2TransferBatchItem(
        val command: StepValue,
        val from: StepValue,
        val to: StepValue,
        val amount: StepValue,
        val token: StepValue,
    ) : RouterEffect {
        internal fun line(c: StepCall): Step.Line = line {
            shown(command, UniversalRouterSteps.commandVerb(command))
            shown(amount, Display.Amount(c, token))
            text(" from ")
            shown(from, Display.Who(c))
            text(" to ")
            shown(to, Display.Who(c))
            // " a Permit2 batch" tells this line apart from the single PERMIT2_TRANSFER_FROM, which can name the same accounts.
            text(" via a Permit2 batch")
            payees(c, "moves tokens to" to to.peekAddress())
        }
    }

    /** The Universal Router's SWEEP: sends all [token] the router holds, if at least [minimum], to [recipient]. */
    class UniversalRouterSweep(val command: StepValue, val token: StepValue, val recipient: StepValue, val minimum: StepValue) : RouterEffect {
        internal fun line(c: StepCall): Step.Line = line {
            shown(command, UniversalRouterSteps.commandVerb(command))
            text("all ")
            shown(token, Display.Symbol(c))
            text(" held by the router to ")
            shown(recipient, Display.RecipientName(c))
            least(c, minimum, Display.Amount(c, token))
            payees(c, "sweeps the router's tokens to" to c.payee(recipient.peekAddress()))
        }
    }

    /**
     * The Universal Router's TRANSFER: sends [value] of [token] from the router to [recipient]. The router reads [CONTRACT_BALANCE] as
     * all it holds for tokens only, so a native transfer of that value is the amount it is.
     */
    class UniversalRouterTransfer(val command: StepValue, val token: StepValue, val recipient: StepValue, val value: StepValue) : RouterEffect {
        /** Whether the transfer sends all [token] the router holds. */
        val allOfToken: Boolean get() = token.peekAddress() != NATIVE_COIN && value.peekWord() == CONTRACT_BALANCE

        internal fun line(c: StepCall): Step.Line = line {
            shown(command, UniversalRouterSteps.commandVerb(command))
            if (allOfToken) {
                shown(value, ALL_BALANCE)
                shown(token, Display.Symbol(c))
                text(" held by the router to ")
            } else {
                shown(value, Display.Amount(c, token))
                text(" from the router to ")
            }
            shown(recipient, Display.RecipientName(c))
            payees(c, "transfers the router's tokens to" to c.payee(recipient.peekAddress()))
        }
    }

    /** The Universal Router's PAY_PORTION: sends [bips] basis points of the [token] the router holds to [recipient]. */
    class UniversalRouterPayPortion(val command: StepValue, val token: StepValue, val recipient: StepValue, val bips: StepValue) : RouterEffect {
        internal fun line(c: StepCall): Step.Line = portionLine(c, command, bips, Display.Percent, token, recipient)
    }

    /**
     * The 2.1.x Universal Router's PAY_PORTION_FULL_PRECISION: sends [portion] of the [token] the router holds to [recipient], where
     * [PORTION_WHOLE] is all of it.
     */
    class UniversalRouterPayPortionFullPrecision(val command: StepValue, val token: StepValue, val recipient: StepValue, val portion: StepValue) :
        RouterEffect {
        internal fun line(c: StepCall): Step.Line = portionLine(c, command, portion, Display.Portion, token, recipient)
    }

    /**
     * The Universal Router's WRAP_ETH: wraps [amount] of the router's native coin, or all of it for [CONTRACT_BALANCE], for [recipient]. A
     * recipient that pays the signer is not named.
     */
    class UniversalRouterWrapEth(val command: StepValue, val recipient: StepValue, val amount: StepValue) : RouterEffect {
        internal fun line(c: StepCall): Step.Line = line {
            shown(command, UniversalRouterSteps.commandVerb(command))
            if (amount.peekWord() == CONTRACT_BALANCE) {
                shown(amount, ALL_BALANCE)
                text("${c.network.nativeSymbol} the router holds")
            } else {
                shown(amount, Display.Native(c))
            }
            text(" → ${c.wrappedSymbol}")
            val payee = c.payee(recipient.peekAddress())
            when {
                c.paysSigner(recipient.peekAddress()) -> recipient.unshownAsDefault(Default.RECIPIENT_SIGNER, c)
                payee == null -> {
                    text(" in ")
                    shown(recipient, Display.RecipientName(c))
                }
                else -> {
                    text(" for ")
                    shown(recipient, Display.RecipientName(c))
                }
            }
            payees(c, "wraps ${c.network.nativeSymbol} for" to payee)
        }
    }

    /** The Universal Router's UNWRAP_WETH: unwraps all the WETH the router holds, if at least [minimum], for [recipient]. */
    class UniversalRouterUnwrapWeth(val command: StepValue, val recipient: StepValue, val minimum: StepValue) : RouterEffect {
        internal fun line(c: StepCall): Step.Line = line {
            val payee = c.payee(recipient.peekAddress())
            shown(command, UniversalRouterSteps.commandVerb(command))
            text("all ${c.wrappedSymbol} the router holds → ${c.network.nativeSymbol} ")
            text(if (payee == null) "in " else "for ")
            shown(recipient, Display.RecipientName(c))
            least(c, minimum, Display.Wrapped(c))
            payees(c, "sends the unwrapped ${c.network.nativeSymbol} to" to payee)
        }
    }

    /*
     * The v4 effects carry the decoded values their line shows, as the Universal Router effects do. [V4Parts] are the router command part
     * that ran the v4 swap, which each line shows as the name of the pool manager, "Uniswap v4", and the part of the v4 actions that chose the
     * effect, which the line shows by its first words.
     */

    /**
     * A v4 swap through [pools]: an exact input spends [amount] for at least [limit], and an exact output buys [amount] for at most [limit].
     * A zero amount is the router's whole credit for an exact input, and its whole debt for an exact output. The router swaps with the
     * widest price limit, and a pool stops there (v4-core Pool.sol `swap`), so it can fill less than [amount]. [fills] says whether the
     * router then reverts (an exact output on [V4SwapSteps.Periphery.outputFills]): only then does an exact output's line say "at least"
     * [amount] or "at least all" of the debt, since a hook pool may deliver more, which the router allows. Elsewhere the router takes any
     * delivery, so the line says neither a ceiling nor a floor: the pool, with or without a hook, may deliver less, and one with a hook more.
     */
    class V4Swap(val parts: V4Parts, val pools: V4Pools, val amount: StepValue, val limit: StepValue, val exactIn: Boolean, val fills: Boolean) : RouterEffect {
        val tokenIn: String get() = pools.tokenIn.peekAddress()
        val tokenOut: String get() = pools.tokenOut.peekAddress()

        internal fun line(c: StepCall): Step.Line = line {
            val amountIn = pools.amount(c, pools.tokenIn)
            val amountOut = pools.amount(c, pools.tokenOut)
            v4Verb(parts, "Swap ")
            if (exactIn) {
                if (amount.peekWord().signum() == 0) {
                    text(if (fills) "all " else "up to all ")
                    shown(pools.tokenIn, Display.Symbol(c))
                    shown(amount, OWED_TO_ROUTER)
                } else {
                    text(if (fills) "exactly " else "up to ")
                    shown(amount, amountIn)
                }
                text(" for ≥ ")
                shown(limit, amountOut)
            } else {
                text("up to ")
                shown(limit, amountIn)
                text(if (fills) " for at least " else " for ")
                if (amount.peekWord().signum() == 0) {
                    text("all ")
                    shown(pools.tokenOut, Display.Symbol(c))
                    shown(amount, ROUTER_OWES)
                } else {
                    shown(amount, amountOut)
                }
                if (!fills) text(" (the pool may deliver more or less)")
            }
            text(" via ")
            uniswapV4(parts)
            when (pools) {
                is V4Pools.OnePool -> poolFee(pools.fee)
                // As [via] names a route: each pool's tokens in trade order and its fee, also for a path of one pool, which tells it apart
                // from the single-pool swap of the same pool.
                is V4Pools.Path -> {
                    text(": ")
                    pools.hops.forEachIndexed { index, hop ->
                        if (index > 0) text(", ")
                        shown(pools.tokens[index], Display.Symbol(c))
                        text(" → ")
                        shown(pools.tokens[index + 1], Display.Symbol(c))
                        poolFee(hop.fee)
                    }
                }
            }
            hooks(c, pools.hooks)
        }
    }

    /**
     * The v4 SETTLE: pays [amount] of [currency], all the router holds for [CONTRACT_BALANCE], or the router's whole debt for zero, to the
     * pool manager. The signer, or the batch that calls the router, pays when [payer] is true, and the router pays otherwise. A native coin
     * always comes from the router, so [payerIsUser] is false for it, and the line does not show [payer].
     */
    class V4Settle(val parts: V4Parts, val currency: StepValue, val amount: StepValue, val payer: StepValue) : RouterEffect {
        val payerIsUser: Boolean get() = currency.peekAddress() != NATIVE_COIN && payer.peekBool()

        internal fun line(c: StepCall): Step.Line = line {
            v4Verb(parts, "Pay ")
            when (amount.peekWord()) {
                CONTRACT_BALANCE, BigInteger.ZERO -> {
                    text("all ")
                    shown(currency, Display.Symbol(c))
                    shown(amount, WHOLE_SETTLE)
                }
                else -> shown(amount, Display.Amount(c, currency))
            }
            if (currency.peekAddress() != NATIVE_COIN) {
                shown(payer, Display.Choice(mapOf(BigInteger.ONE to " from ${c.callerName}", BigInteger.ZERO to " from the router")))
            }
            text(" to ")
            uniswapV4(parts)
        }
    }

    /**
     * The v4 SETTLE_ALL: pays the router's whole debt of [currency], which must not exceed [maximum], to the pool manager. The signer, or the
     * batch that calls the router, pays an ERC-20, and a native coin comes from the router.
     */
    class V4SettleAll(val parts: V4Parts, val currency: StepValue, val maximum: StepValue) : RouterEffect {
        internal fun line(c: StepCall): Step.Line = line {
            v4Verb(parts, "Pay ")
            text("all ")
            shown(currency, Display.Symbol(c))
            text(" the router owes")
            if (currency.peekAddress() != NATIVE_COIN) text(" from ${c.callerName}")
            text(" to ")
            uniswapV4(parts)
            if (maximum.peekWord() == ContractCall.MAX_UINT256) {
                shown(maximum, NO_LIMIT)
            } else {
                text(" (at most ")
                shown(maximum, Display.Amount(c, currency))
                text(")")
            }
        }
    }

    /** The v4 TAKE: takes [amount] of [currency], or the router's whole credit for zero, from the pool manager to [recipient]. */
    class V4Take(val parts: V4Parts, val currency: StepValue, val recipient: StepValue, val amount: StepValue) : RouterEffect {
        internal fun line(c: StepCall): Step.Line = line {
            v4Verb(parts, "Take ")
            if (amount.peekWord().signum() == 0) {
                text("all ")
                shown(currency, Display.Symbol(c))
                shown(amount, OWED_TO_ROUTER)
            } else {
                shown(amount, Display.Amount(c, currency))
            }
            text(" from ")
            uniswapV4(parts)
            text(" to ")
            shown(recipient, Display.RecipientName(c))
            payees(c, V4_TAKES to c.payee(recipient.peekAddress()))
        }
    }

    /** The v4 TAKE_PORTION: takes [bips] basis points of the router's whole credit of [currency] to [recipient]. */
    class V4TakePortion(val parts: V4Parts, val currency: StepValue, val recipient: StepValue, val bips: StepValue) : RouterEffect {
        internal fun line(c: StepCall): Step.Line = line {
            v4Verb(parts, "Take ")
            shown(bips, Display.Percent)
            text(" of all ")
            shown(currency, Display.Symbol(c))
            text(" owed to the router from ")
            uniswapV4(parts)
            text(" to ")
            shown(recipient, Display.RecipientName(c))
            payees(c, "sends part of the swap output to" to c.payee(recipient.peekAddress()))
        }
    }
}

/**
 * The parts that chose one v4 action's line: the router [command] part that ran the v4 swap ([StepValue.eachByte] of the router's
 * commands), and the [action] part of the v4 actions ([StepValue.eachByte] of its actions).
 */
internal class V4Parts(val command: StepValue, val action: StepValue)

/**
 * The pools of a v4 swap: [OnePool] by its pool key and direction (SWAP_EXACT_IN_SINGLE, SWAP_EXACT_OUT_SINGLE), or [Path] by a currency
 * and a path of pools (SWAP_EXACT_IN, SWAP_EXACT_OUT). The describer has checked each fee against the largest static fee.
 */
internal sealed interface V4Pools {
    /** The currency the swap pays in. */
    val tokenIn: StepValue

    /** The currency the swap pays out. */
    val tokenOut: StepValue

    /** The hook address of each pool, in trade order. */
    val hooks: List<StepValue>

    /** How the line shows an amount of [token], one of the swap's two ends. */
    fun amount(c: StepCall, token: StepValue): Display.Identifying

    /**
     * One pool, the currencies of its key in the pool manager's order, which [zeroForOne] reads in trade order: currency0 for currency1 when
     * it is true. An amount names its currency by its symbol, which shows which way the pool swaps, so it shows [zeroForOne] too.
     */
    class OnePool(val currency0: StepValue, val currency1: StepValue, val fee: StepValue, hook: StepValue, val zeroForOne: StepValue) : V4Pools {
        override val tokenIn: StepValue get() = if (zeroForOne.peekBool()) currency0 else currency1
        override val tokenOut: StepValue get() = if (zeroForOne.peekBool()) currency1 else currency0
        override val hooks: List<StepValue> = listOf(hook)

        override fun amount(c: StepCall, token: StepValue): Display.Identifying = Display.Amount(c, token, side = zeroForOne)
    }

    /**
     * A path of [hops] from or to [currency]. An exact input starts at [currency], and each hop is the pool to its currency. An exact output
     * ends at [currency], and the path lists the input of each pool first.
     */
    class Path(val currency: StepValue, val hops: List<V4Hop>, exactIn: Boolean) : V4Pools {
        /** The currencies in trade order: the pool of hop i swaps tokens[i] for tokens[i + 1]. */
        val tokens: List<StepValue> = if (exactIn) listOf(currency) + hops.map { it.currency } else hops.map { it.currency } + currency
        override val tokenIn: StepValue get() = tokens.first()
        override val tokenOut: StepValue get() = tokens.last()
        override val hooks: List<StepValue> = hops.map { it.hook }

        override fun amount(c: StepCall, token: StepValue): Display.Identifying = Display.Amount(c, token)
    }
}

/** One pool of a v4 path, a PathKey: its [currency], its [fee] and its [hook] address. */
internal class V4Hop(val currency: StepValue, val fee: StepValue, val hook: StepValue)

/** ActionConstants.CONTRACT_BALANCE: an amount that means the whole balance the router holds. */
internal val CONTRACT_BALANCE: BigInteger = BigInteger.ONE.shiftLeft(255)

/** BipsLibrary.BPS_DENOMINATOR: a portion of this many basis points is the whole balance, and the router refuses a larger one. */
internal val BPS_DENOMINATOR: BigInteger = BigInteger.valueOf(10_000)

/** The 2.1.x Payments.payPortionFullPrecision whole, 1e18: a portion of this much is the whole balance, and the router refuses a larger one. */
internal val PORTION_WHOLE: BigInteger = BigInteger.TEN.pow(18)

/** The message sender of a call that names no recipient, as "<name>, the sender", such as "you, the sender". */
internal fun senderName(c: StepCall): String = "${c.callerName}, the sender"

/** How the steps name the v4 pool manager. */
internal const val UNISWAP_V4 = "Uniswap v4"

/** What a v4 take does, as the warning of a step that pays another address reads it. */
internal const val V4_TAKES = "sends the swap output to"

private const val SWAP_OUTPUT = "pays the swap output to"

/**
 * What a Universal Router swap says after its route: ", paid by <who>" when [payerIsUser] is true, then where its output goes when that is
 * not the signer, and the warning and address row of a recipient that is not the signer. A payer of false, the router, and a recipient that
 * pays the signer are not named, and are left unshown as [Default.PAYER_ROUTER] and [Default.RECIPIENT_SIGNER]. A null [payerIsUser] is a
 * swap that makes no payment, whose caller has left the flag unshown with its reason.
 */
private fun Step.Line.Builder.tail(c: StepCall, recipient: StepValue, payerIsUser: StepValue?) {
    when {
        payerIsUser == null -> {}
        payerIsUser.peekBool() -> {
            text(", ")
            shown(payerIsUser, PAID_BY)
            text(c.callerName)
        }
        else -> payerIsUser.unshownAsDefault(Default.PAYER_ROUTER, c)
    }
    if (c.paysSigner(recipient.peekAddress())) {
        recipient.unshownAsDefault(Default.RECIPIENT_SIGNER, c)
    } else {
        text(", ")
        shown(recipient, Display.Destination(c))
    }
    payees(c, SWAP_OUTPUT to c.payee(recipient.peekAddress()))
}

/** The line of a PAY_PORTION or PAY_PORTION_FULL_PRECISION [command]: [portion] of the router's [token], as [display] shows it, to [recipient]. */
private fun portionLine(c: StepCall, command: StepValue, portion: StepValue, display: Display.Identifying, token: StepValue, recipient: StepValue) =
    line {
        shown(command, UniversalRouterSteps.commandVerb(command))
        shown(portion, display)
        text(" of the router's ")
        shown(token, Display.Symbol(c))
        text(" balance to ")
        shown(recipient, Display.RecipientName(c))
        payees(c, "pays part of the router's tokens to" to c.payee(recipient.peekAddress()))
    }

/** " (0.3%)": the fee of one pool, after the words that name it. */
private fun Step.Line.Builder.poolFee(fee: StepValue) {
    text(" (")
    shown(fee, Display.PoolFee)
    text(")")
}

/**
 * The hooks of a v4 swap's pools: one warning per distinct hook, which shows the pools that have it, since a hook runs its own code in its
 * pool, so the amounts of the swap can differ from those shown; a pool with no hook is left unshown as [Default.NO_HOOK].
 */
private fun Step.Line.Builder.hooks(c: StepCall, hooks: List<StepValue>) {
    val (none, some) = hooks.partition { it.peekWord().signum() == 0 }
    none.forEach { it.unshownAsDefault(Default.NO_HOOK, c) }
    some.groupBy { it.peekAddress() }.values.forEach { pools ->
        warningShowing(pools, Display.FullAddress) { hook -> "A pool hook at $hook runs its own code during this swap, so the amounts can differ from those shown." }
    }
}

/** The first words of a v4 action's line, which show the action part that chose it. */
internal fun Step.Line.Builder.v4Verb(parts: V4Parts, words: String) {
    shown(parts.action, Display.Choice(mapOf(parts.action.peekWord() to words)))
}

/** The pool manager, "Uniswap v4", as each v4 action's line names it: the words show the router command part that ran the v4 swap. */
internal fun Step.Line.Builder.uniswapV4(parts: V4Parts) {
    shown(parts.command, Display.Choice(mapOf(parts.command.peekWord() to UNISWAP_V4)))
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

/** A v4 amount of zero, the router's whole credit: an exact input that spends it, or a take of it. */
private val OWED_TO_ROUTER = Display.Choice(mapOf(BigInteger.ZERO to " owed to the router"))

/** A v4 exact output of zero, which buys the router's whole debt. */
private val ROUTER_OWES = Display.Choice(mapOf(BigInteger.ZERO to " the router owes"))

/** A v4 settle of [CONTRACT_BALANCE], all the router holds, or of zero, the router's whole debt. */
private val WHOLE_SETTLE = Display.Choice(mapOf(CONTRACT_BALANCE to " the router holds", BigInteger.ZERO to " the router owes"))

/** A settle-all maximum of the largest uint256, which no debt can exceed, shown by the words that say so. */
private val NO_LIMIT = Display.Choice(mapOf(ContractCall.MAX_UINT256 to " (no limit)"))

/** An exact input of zero, which spends all the router holds, shown by its wording. */
private val ALL = Display.Choice(mapOf(BigInteger.ZERO to "all "))

/** An amount of [CONTRACT_BALANCE], which is all the router holds, shown by its wording. */
private val ALL_BALANCE = Display.Choice(mapOf(CONTRACT_BALANCE to "all "))

/** A Universal Router v2 exact input of zero, Constants.ALREADY_PAID: the input was sent to the first pool before the swap. */
private val ALREADY_PAID = Display.Choice(mapOf(BigInteger.ZERO to " already sent to the Uniswap v2 pool"))

/** The payer flag of a Universal Router v2 swap of ALREADY_PAID, which makes no payment, so the flag is not used. */
private val ALREADY_PAID_PAYER = Exemption("Payer flag of the Uniswap v2 swap", "No payment is made when the amount is already paid.")

/** A Universal Router swap's payerIsUser of true, shown by its wording before the payer's name. */
private val PAID_BY = Display.Choice(mapOf(BigInteger.ONE to "paid by "))

/** The first words of a SwapRouter02 line: they show the [selector] part of a call inside a multicall, which chose this line, or are plain text. */
private fun Step.Line.Builder.verb(selector: StepValue?, verb: String) {
    if (selector != null) shown(selector, Display.Choice(mapOf(selector.peekWord() to verb))) else text(verb)
}

/**
 * The account a payout reaches: [recipient] as given, or the message sender when the call names none, as "<name>, the sender", which tells
 * the line apart from the call that names that account as its recipient.
 */
private fun Step.Line.Builder.account(c: StepCall, recipient: StepValue?) {
    if (recipient != null) shown(recipient, Display.Who(c)) else text(senderName(c))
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
internal fun Step.Line.Builder.least(c: StepCall, minimum: StepValue, display: Display.Identifying) {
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
internal fun Step.Line.Builder.payees(c: StepCall, vararg accounts: Pair<String, String?>) {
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
