package app.lensly.core.registry

import app.airvault.abi.WhitelistParam
import app.lensly.core.wallet.toHex
import java.math.BigInteger

/**
 * Steps for the calls on the Uniswap SwapRouter02 deployment on Ethereum mainnet: the Uniswap v3 swaps, unwrapWETH9 and sweepToken to a
 * recipient or the message sender, with or without a fee, refundETH, and multicall, which runs its calls in order. The layouts and
 * semantics are those of contracts/interfaces/IV3SwapRouter.sol, contracts/base/MulticallExtended.sol,
 * contracts/base/PeripheryPaymentsExtended.sol and contracts/base/PeripheryPaymentsWithFeeExtended.sol at Uniswap/swap-router-contracts
 * v1.3.0, and of contracts/base/Multicall.sol, contracts/base/PeripheryPayments.sol and contracts/base/PeripheryPaymentsWithFee.sol at
 * Uniswap/v3-periphery v1.3.0, at the commits [RouterEffect] pins. Each call that moves the router's tokens is one [RouterEffect], which
 * [StepCall.apply] records and shows. A fee is feeBips of the balance, from 1 to 100 bips, sent to the fee recipient before the rest goes on. An exact input of zero spends up to the balance the router holds, as CONTRACT_BALANCE does in
 * V3SwapRouter.sol. A single-pool swap with a price limit is not read, because the limit can stop the swap short of its amount.
 *
 * Each line shows every value its call decodes (FS-660 property 2): a call inside a multicall is read from its item's bytes
 * ([StepValue.call]), and its line shows the selector part by its first words and each argument by a [Display]. Three values that hold the
 * one value that changes nothing are left unshown as a [Default], with no caution row: a price limit of 0, a minimum of 0, and a swap
 * recipient that pays the signer.
 *
 * A multicall reverts the whole batch when one of its calls fails. A multicall inside a multicall is not read, since no real transaction has
 * one. A call Lensly cannot read is shown as raw input and warns, and the owner ticks its check before signing (#2425); so is a swap the
 * router always reverts on, with its reason ([reverts]): a route through the zero address or from a token to itself, an amount of 2^255
 * or more, an exact output of 0 or with a maximum input of 0, or an exact input with a minimum output of 2^255 or more (#2469, #2478,
 * #2482). The recipient flags
 * are read as in V3SwapRouter.sol: address(1) is the signer, and address(2) is the router. A swap that leaves its output in the router, with
 * no unwrapWETH9, sweepToken or refundETH to take it out, is flagged: the next caller can take it.
 */
internal object SwapRouterSteps {
    private const val ROUTER = "0x68b3465833fb72a70ecdf485e0e4c7bd8665fc45"
    private const val MAINNET = 1L
    private const val SELECTOR_BYTES = 4
    private const val UINT24_BITS = 24
    private const val MULTICALL = "0xac9650d8"
    private const val MULTICALL_DEADLINE = "0x5ae401dc"
    private const val MULTICALL_SIGNATURE = "multicall(bytes[])"
    private const val MULTICALL_DEADLINE_SIGNATURE = "multicall(uint256,bytes[])"
    private const val SINGLE = "(address,address,uint24,address,uint256,uint256,uint160)"
    private const val PATH = "(bytes,address,uint256,uint256)"
    private val MAX_FEE_BIPS: BigInteger = BigInteger.valueOf(100)
    private val DEADLINE_EXEMPTION = Exemption("Router deadline", "The router checks it before it runs the calls.")

    /**
     * Why a swap whose route names the zero address is shown as raw input: no Uniswap v3 pool holds it, as the factory requires a pool's
     * lower token to be another address, so the router's call to that pool, which has no code, reverts (#2469).
     */
    private const val ZERO_ADDRESS_POOL =
        "SwapRouter02 cannot swap through a pool with the zero address, which cannot exist, so this call would revert. Its raw input is under Details."

    /** Why a swap with a hop from a token to itself is shown as raw input: the router computes no pool address for it (#2478). */
    private const val SAME_TOKEN_POOL =
        "SwapRouter02 cannot swap a token for itself, which no pool allows, so this call would revert. Its raw input is under Details."

    /** Why a swap of 2^255 or more is shown as raw input: the router's cast of its amount to int256 reverts. */
    private const val INT256_AMOUNT =
        "SwapRouter02 cannot swap more than a Uniswap v3 pool can take, so this call would revert. Its raw input is under Details."

    /** Why an exact output of 0 is shown as raw input: the pool reverts on an amount of 0 (#2478). */
    private const val ZERO_AMOUNT =
        "SwapRouter02 cannot swap an amount of 0, so this call would revert. Its raw input is under Details."

    /** Why an exact output whose maximum input is 0 is shown as raw input: the pool always asks for more than 0 (#2478). */
    private const val ZERO_MAXIMUM =
        "This call sets a maximum input of 0, so SwapRouter02 would revert. Its raw input is under Details."

    /** Why an exact input whose minimum output is 2^255 or more is shown as raw input: no pool ever pays out that much (#2482). */
    private const val UNPAYABLE_MINIMUM =
        "This call asks for more than a Uniswap v3 pool can ever pay out, so SwapRouter02 would revert. Its raw input is under Details."

    private val INT256_LIMIT: BigInteger = BigInteger.ONE.shiftLeft(255)

    /** The fee of a call that has one, or null when its bips are outside 1 to 100, which the router reverts. */
    private fun fee(bips: StepValue, recipient: StepValue): RouterFee? =
        RouterFee(bips, recipient).takeIf { bips.peekWord().signum() > 0 && bips.peekWord() <= MAX_FEE_BIPS }

    /**
     * A call the router runs: its signature, the layout of its arguments, and the step it reads from them. The step takes the call and, for
     * a call inside a multicall, its selector part ([StepValue.call]), which its line shows; a call made on its own has none.
     */
    private class Call(val signature: String, val layout: List<WhitelistParam>, val describe: (StepCall, StepValue?) -> Step?)

    private val CALLS: Map<String, Call> = mapOf(
        "0x04e45aaf" to Call("exactInputSingle($SINGLE)", params("params" to SINGLE)) { c, s -> singlePool(c, s, exactIn = true) },
        "0xb858183f" to Call("exactInput($PATH)", params("params" to PATH)) { c, s -> multiHop(c, s, exactIn = true) },
        "0x5023b4df" to Call("exactOutputSingle($SINGLE)", params("params" to SINGLE)) { c, s -> singlePool(c, s, exactIn = false) },
        "0x09b81346" to Call("exactOutput($PATH)", params("params" to PATH)) { c, s -> multiHop(c, s, exactIn = false) },
        "0x49404b7c" to Call("unwrapWETH9(uint256,address)", params("amountMinimum" to "uint256", "recipient" to "address")) { c, s ->
            unwrapWeth(c, s, c.arg(0), c.arg(1))
        },
        "0x12210e8a" to Call("refundETH()", emptyList()) { c, s -> c.apply(RouterEffect.SwapRouter02Refund(s)) },
        "0xdf2ab5bb" to Call(
            "sweepToken(address,uint256,address)",
            params("token" to "address", "amountMinimum" to "uint256", "recipient" to "address"),
        ) { c, s -> sweepToken(c, s, c.arg(0), c.arg(1), c.arg(2)) },
        "0xe90a182f" to Call("sweepToken(address,uint256)", params("token" to "address", "amountMinimum" to "uint256")) { c, s ->
            sweepToken(c, s, c.arg(0), c.arg(1), recipient = null)
        },
        "0x49616997" to Call("unwrapWETH9(uint256)", params("amountMinimum" to "uint256")) { c, s ->
            unwrapWeth(c, s, c.arg(0), recipient = null)
        },
        "0x9b2c0a37" to Call(
            "unwrapWETH9WithFee(uint256,address,uint256,address)",
            params("amountMinimum" to "uint256", "recipient" to "address", "feeBips" to "uint256", "feeRecipient" to "address"),
        ) { c, s -> fee(c.arg(2), c.arg(3))?.let { unwrapWeth(c, s, c.arg(0), c.arg(1), it) } },
        "0xd4ef38de" to Call(
            "unwrapWETH9WithFee(uint256,uint256,address)",
            params("amountMinimum" to "uint256", "feeBips" to "uint256", "feeRecipient" to "address"),
        ) { c, s -> fee(c.arg(1), c.arg(2))?.let { unwrapWeth(c, s, c.arg(0), recipient = null, fee = it) } },
        "0xe0e189a0" to Call(
            "sweepTokenWithFee(address,uint256,address,uint256,address)",
            params("token" to "address", "amountMinimum" to "uint256", "recipient" to "address", "feeBips" to "uint256", "feeRecipient" to "address"),
        ) { c, s -> fee(c.arg(3), c.arg(4))?.let { sweepToken(c, s, c.arg(0), c.arg(1), c.arg(2), it) } },
        "0x3068c554" to Call(
            "sweepTokenWithFee(address,uint256,uint256,address)",
            params("token" to "address", "amountMinimum" to "uint256", "feeBips" to "uint256", "feeRecipient" to "address"),
        ) { c, s -> fee(c.arg(2), c.arg(3))?.let { sweepToken(c, s, c.arg(0), c.arg(1), recipient = null, fee = it) } },
    )

    /**
     * Whether [contract] on [chainId] is known to run its `multicall` by delegating to itself, so each call keeps the message sender of the
     * batch. Only SwapRouter02 on mainnet is known to. Any other contract is read as making ordinary calls, which its own address sends.
     */
    fun delegatesItsBatch(chainId: Long, contract: String): Boolean = chainId == MAINNET && contract.lowercase() == ROUTER

    /** Whether [contract], in lower case, on [chainId] is SwapRouter02 on mainnet. */
    fun isRouter(chainId: Long, contract: String): Boolean = chainId == MAINNET && contract == ROUTER

    /** The step of [call] when it is an approved SwapRouter02 call on mainnet, and null for any other call. */
    fun describe(call: StepCall, selector: String, signature: String): Step? {
        if (call.chainId != MAINNET || call.contract != ROUTER) return null
        call.keepSent()
        return when (selector) {
            MULTICALL -> if (signature == MULTICALL_SIGNATURE) multicall(call, call.items(0)) else null
            MULTICALL_DEADLINE -> if (signature == MULTICALL_DEADLINE_SIGNATURE) {
                call.exempt(0, DEADLINE_EXEMPTION)
                multicall(call, call.items(1))
            } else {
                null
            }
            else -> CALLS[selector]?.takeIf { it.signature == signature }?.let { known ->
                known.describe(call, null) ?: Step.Unread(listOf(UNREADABLE_CALL))
            }
        }
    }

    /** The steps of a multicall's [items], which are its calls in order: one step per call, and an empty multicall as its own line. */
    private fun multicall(call: StepCall, items: List<StepValue>): Step {
        if (items.isEmpty()) return line { text("No calls: the router does nothing") }
        return Step.Batch.each(items) { _, item -> callStep(call, item) }
    }

    /**
     * The step of the call [item] holds inside a multicall: its selector names it, and its arguments are read with the layout it names. The
     * line shows the selector part and each argument, and so [item] itself ([StepValue.call]); a call Lensly cannot read shows [item] raw.
     */
    private fun callStep(call: StepCall, item: StepValue): Step {
        val input = item.peekBytes()
        if (input.size < SELECTOR_BYTES) return unreadable("0x", item)
        val selector = "0x" + input.copyOf(SELECTOR_BYTES).toHex()
        // A multicall inside a multicall has no real transaction behind it, so it is shown as raw input.
        if (selector == MULTICALL || selector == MULTICALL_DEADLINE) return unreadable(selector, item)
        val known = CALLS[selector] ?: return unknown(selector, item)
        // A call the router would revert on is a [Step.Unread] of the reason, and it is shown as raw input with that reason as its warning.
        var refusal: Step.Unread? = null
        return call.ledger.nested {
            when (val read = item.call(known.layout)?.let { inner -> known.describe(call.inner(inner), inner.selector) }) {
                is Step.Unread -> {
                    refusal = read
                    null
                }
                else -> read
            }
        } ?: unreadable(selector, item, refusal)
    }

    /** The line of a call Lensly does not know, which shows [item] raw. [selector] is its first 4 bytes, as the raw input shows them too. */
    private fun unknown(selector: String, item: StepValue): Step = line {
        text("Unknown router call $selector: raw input ")
        shown(item, Display.Hex)
        warning("Lensly cannot read router call $selector in this multicall. Its raw input is under Details.")
        unreadCommand("router call $selector")
    }

    /**
     * The line of a call Lensly knows but cannot read, which shows [item] raw. [selector] is its first 4 bytes, or 0x when it has none. A
     * call its describer refuses because the router would revert on it warns with the reasons of its [refusal].
     */
    private fun unreadable(selector: String, item: StepValue, refusal: Step.Unread? = null): Step = line {
        text("Router call $selector could not be read: raw input ")
        shown(item, Display.Hex)
        (refusal?.warnings ?: listOf("Lensly cannot read the input of router call $selector. Its raw input is under Details.")).forEach { warning(it) }
        unreadCommand("router call $selector")
    }

    /**
     * A swap through one pool: the struct is (tokenIn, tokenOut, fee, recipient, amount, limit, sqrtPriceLimitX96). A price limit of 0 is
     * no limit, left unshown as [Default.PRICE_LIMIT_ZERO]; any other limit is not read.
     */
    private fun singlePool(c: StepCall, selector: StepValue?, exactIn: Boolean): Step? {
        val p = c.items(0)
        reverts(listOf(p[0].peekAddress(), p[1].peekAddress()), p[4], p[5], exactIn)?.let { return it }
        if (p[6].peekWord().signum() != 0) return null
        // A pool fee is a uint24, so a larger value is not a fee the pool can have.
        if (p[2].peekWord().bitLength() > UINT24_BITS) return null
        p[6].unshownAsDefault(Default.PRICE_LIMIT_ZERO, c)
        return swap(c, selector, SwapPath.OnePool(p[0], p[1], p[2]), p[3], p[4], p[5], exactIn)
    }

    /** A swap through a path of pools: the struct is (path, recipient, amount, limit). An exact-output path lists its output first. */
    private fun multiHop(c: StepCall, selector: StepValue?, exactIn: Boolean): Step? {
        val p = c.items(0)
        val route = v3Route(p[0].peekBytes()) ?: return null
        reverts(route.tokens, p[2], p[3], exactIn)?.let { return it }
        return swap(c, selector, SwapPath.Pools(p[0]), p[1], p[2], p[3], exactIn)
    }

    /**
     * Why the router always reverts on a swap whose route's tokens, in path order, are [tokens], of [amount] with [limit], or null when
     * it may not: no pool holds the zero address or one token twice, so the router's call to its pool reverts; the router's cast of the
     * amount to int256 reverts on 2^255 or more; and an exact output reverts on an amount of 0, which the pool refuses, and on a maximum
     * input of 0, below any payment a pool asks; an exact input reverts on a minimum output of 2^255 or more, which no pool ever pays
     * out (#2482). An exact input of 0 swaps the router's balance, so it is not refused.
     */
    private fun reverts(tokens: List<String>, amount: StepValue, limit: StepValue, exactIn: Boolean): Step.Unread? = when {
        NATIVE_COIN in tokens -> ZERO_ADDRESS_POOL
        tokens.zipWithNext().any { (a, b) -> a == b } -> SAME_TOKEN_POOL
        amount.peekWord() >= INT256_LIMIT -> INT256_AMOUNT
        !exactIn && amount.peekWord().signum() == 0 -> ZERO_AMOUNT
        !exactIn && limit.peekWord().signum() == 0 -> ZERO_MAXIMUM
        exactIn && limit.peekWord() >= INT256_LIMIT -> UNPAYABLE_MINIMUM
        else -> null
    }?.let { Step.Unread(listOf(it)) }

    /**
     * One swap, as the signer reads it: an exact input is spent for at least its minimum, and an exact output is bought for at most its
     * maximum. An exact input of zero spends the balance the router holds.
     */
    private fun swap(
        c: StepCall,
        selector: StepValue?,
        path: SwapPath,
        recipient: StepValue,
        amount: StepValue,
        limit: StepValue,
        exactIn: Boolean,
    ): Step = c.apply(RouterEffect.SwapRouter02Swap(selector, path, recipient, amount, limit, exactIn))

    /** Unwraps all the WETH the router holds, if at least the minimum, and sends the ETH to [recipient] less any [fee]. A null [recipient] is the message sender. */
    private fun unwrapWeth(c: StepCall, selector: StepValue?, minimum: StepValue, recipient: StepValue?, fee: RouterFee? = null): Step =
        c.apply(RouterEffect.SwapRouter02Unwrap(selector, minimum, recipient, fee))

    /** Sends all [token] the router holds to [recipient] less any [fee], if at least the minimum. A null [recipient] is the message sender. */
    private fun sweepToken(c: StepCall, selector: StepValue?, token: StepValue, minimum: StepValue, recipient: StepValue?, fee: RouterFee? = null): Step =
        c.apply(RouterEffect.SwapRouter02Sweep(selector, token, minimum, recipient, fee))

    /** The named fields of a call, in the order its signature lists them. */
    private fun params(vararg fields: Pair<String, String>): List<WhitelistParam> =
        fields.map { (name, type) -> WhitelistParam(name, type) }
}
