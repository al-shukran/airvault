package app.lensly.core.registry

import app.airvault.abi.AbiDecoder
import app.airvault.abi.CallDecode
import app.airvault.abi.DecodedParam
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
 * [StepCall.apply] records and shows. A fee is feeBips of the balance, from 1 to 100 bips, sent to the fee recipient before the rest goes on. An exact input of zero spends the whole balance the router holds, as CONTRACT_BALANCE does in
 * V3SwapRouter.sol. A single-pool swap with a price limit is not read, because the limit can stop the swap short of its amount.
 *
 * A multicall reverts the whole batch when one of its calls fails. A multicall inside a multicall is not read, since no real transaction has
 * one. A call Lensly cannot read is shown as raw input and warns. The recipient flags are read as in V3SwapRouter.sol: address(1) is the
 * signer, and address(2) is the router. A swap that leaves its output in the router, with no unwrapWETH9, sweepToken or refundETH to take
 * it out, is flagged: the next caller can take it.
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

    /** The fee of a call that has one, or null when its bips are outside 1 to 100, which the router reverts. */
    private fun fee(bips: BigInteger, recipient: String): RouterFee? =
        RouterFee(bips, recipient).takeIf { bips.signum() > 0 && bips <= MAX_FEE_BIPS }

    /** A call the router runs: its signature, the layout of its arguments, and the steps it reads from them. */
    private class Call(val signature: String, val layout: List<WhitelistParam>, val describe: (StepCall) -> Step?)

    private val CALLS: Map<String, Call> = mapOf(
        "0x04e45aaf" to Call("exactInputSingle($SINGLE)", params("params" to SINGLE)) { singlePool(it, exactIn = true) },
        "0xb858183f" to Call("exactInput($PATH)", params("params" to PATH)) { multiHop(it, exactIn = true) },
        "0x5023b4df" to Call("exactOutputSingle($SINGLE)", params("params" to SINGLE)) { singlePool(it, exactIn = false) },
        "0x09b81346" to Call("exactOutput($PATH)", params("params" to PATH)) { multiHop(it, exactIn = false) },
        "0x49404b7c" to Call("unwrapWETH9(uint256,address)", params("amountMinimum" to "uint256", "recipient" to "address")) {
            unwrapWeth(it, it.uint(0), it.address(1))
        },
        "0x12210e8a" to Call("refundETH()", emptyList()) { it.apply(RouterEffect.SwapRouter02Refund) },
        "0xdf2ab5bb" to Call(
            "sweepToken(address,uint256,address)",
            params("token" to "address", "amountMinimum" to "uint256", "recipient" to "address"),
        ) { sweepToken(it, it.address(0), it.uint(1), it.address(2)) },
        "0xe90a182f" to Call("sweepToken(address,uint256)", params("token" to "address", "amountMinimum" to "uint256")) {
            sweepToken(it, it.address(0), it.uint(1), recipient = null)
        },
        "0x49616997" to Call("unwrapWETH9(uint256)", params("amountMinimum" to "uint256")) {
            unwrapWeth(it, it.uint(0), recipient = null)
        },
        "0x9b2c0a37" to Call(
            "unwrapWETH9WithFee(uint256,address,uint256,address)",
            params("amountMinimum" to "uint256", "recipient" to "address", "feeBips" to "uint256", "feeRecipient" to "address"),
        ) { c -> fee(c.uint(2), c.address(3))?.let { unwrapWeth(c, c.uint(0), c.address(1), it) } },
        "0xd4ef38de" to Call(
            "unwrapWETH9WithFee(uint256,uint256,address)",
            params("amountMinimum" to "uint256", "feeBips" to "uint256", "feeRecipient" to "address"),
        ) { c -> fee(c.uint(1), c.address(2))?.let { unwrapWeth(c, c.uint(0), recipient = null, fee = it) } },
        "0xe0e189a0" to Call(
            "sweepTokenWithFee(address,uint256,address,uint256,address)",
            params("token" to "address", "amountMinimum" to "uint256", "recipient" to "address", "feeBips" to "uint256", "feeRecipient" to "address"),
        ) { c -> fee(c.uint(3), c.address(4))?.let { sweepToken(c, c.address(0), c.uint(1), c.address(2), it) } },
        "0x3068c554" to Call(
            "sweepTokenWithFee(address,uint256,uint256,address)",
            params("token" to "address", "amountMinimum" to "uint256", "feeBips" to "uint256", "feeRecipient" to "address"),
        ) { c -> fee(c.uint(2), c.address(3))?.let { sweepToken(c, c.address(0), c.uint(1), recipient = null, fee = it) } },
    )

    /**
     * Whether [contract] on [chainId] is known to run its `multicall` by delegating to itself, so each call keeps the message sender of the
     * batch. Only SwapRouter02 on mainnet is known to. Any other contract is read as making ordinary calls, which its own address sends.
     */
    fun delegatesItsBatch(chainId: Long, contract: String): Boolean = chainId == MAINNET && contract.lowercase() == ROUTER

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
                known.describe(call) ?: Step.Unread(listOf(UNREADABLE_CALL))
            }
        }
    }

    /** The steps of a multicall's [items], which are its calls in order: one step per call, and an empty multicall as its own line. */
    private fun multicall(call: StepCall, items: List<StepValue>): Step {
        if (items.isEmpty()) return line { text("No calls: the router does nothing") }
        return Step.Batch.each(items) { _, item -> callStep(call, item.bytes()) }
    }

    /** The step of one call inside a multicall: its selector names it, and its arguments are read with the layout it names. */
    private fun callStep(call: StepCall, input: ByteArray): Step {
        if (input.size < SELECTOR_BYTES) return unreadable("0x", input)
        val selector = "0x" + input.copyOf(SELECTOR_BYTES).toHex()
        // A multicall inside a multicall has no real transaction behind it, so it is shown as raw input.
        if (selector == MULTICALL || selector == MULTICALL_DEADLINE) return unreadable(selector, input)
        val known = CALLS[selector] ?: return unknown(selector, input)
        val decoded = decode(input, known.layout) ?: return unreadable(selector, input)
        return call.ledger.nested { known.describe(call.inner(decoded)) } ?: unreadable(selector, input)
    }

    /** The arguments of [input], read with [layout] (which the input's selector precedes), or null when they do not decode. */
    private fun decode(input: ByteArray, layout: List<WhitelistParam>): List<DecodedParam>? =
        (AbiDecoder.decode(input, layout) as? CallDecode.Ok)?.params

    private fun unknown(selector: String, input: ByteArray): Step = line {
        text("Unknown router call $selector: raw input 0x${input.toHex()}")
        warning("Lensly cannot read router call $selector in this multicall. Its raw input is under Details.")
    }

    private fun unreadable(selector: String, input: ByteArray): Step = line {
        text("Router call $selector could not be read: raw input 0x${input.toHex()}")
        warning("Lensly cannot read the input of router call $selector. Its raw input is under Details.")
    }

    /** A swap through one pool: the struct is (tokenIn, tokenOut, fee, recipient, amount, limit, sqrtPriceLimitX96). */
    private fun singlePool(c: StepCall, exactIn: Boolean): Step? {
        val p = c.items(0)
        if (p[6].word().signum() != 0) return null
        // A pool fee is a uint24, so a larger value is not a fee the pool can have.
        val fee = p[2].word()
        if (fee.bitLength() > UINT24_BITS) return null
        val route = Route(listOf(p[0].address(), p[1].address()), listOf(fee.toInt()))
        return swap(c, route, p[3].address(), p[4].word(), p[5].word(), exactIn)
    }

    /** A swap through a path of pools: the struct is (path, recipient, amount, limit). An exact-output path lists its output first. */
    private fun multiHop(c: StepCall, exactIn: Boolean): Step? {
        val p = c.items(0)
        val route = v3Route(p[0].bytes()) ?: return null
        val trade = if (exactIn) route else route.reversed()
        return swap(c, trade, p[1].address(), p[2].word(), p[3].word(), exactIn)
    }

    /**
     * One swap, as the signer reads it: an exact input is spent for at least its minimum, and an exact output is bought for at most its
     * maximum. An exact input of zero spends the balance the router holds.
     */
    private fun swap(c: StepCall, route: Route, recipient: String, amount: BigInteger, limit: BigInteger, exactIn: Boolean): Step =
        c.apply(RouterEffect.SwapRouter02Swap(route, recipient, amount, limit, exactIn))

    /** Unwraps all the WETH the router holds, if at least the minimum, and sends the ETH to [recipient] less any [fee]. A null [recipient] is the message sender. */
    private fun unwrapWeth(c: StepCall, minimum: BigInteger, recipient: String?, fee: RouterFee? = null): Step =
        c.apply(RouterEffect.SwapRouter02Unwrap(minimum, recipient, fee))

    /** Sends all [token] the router holds to [recipient] less any [fee], if at least the minimum. A null [recipient] is the message sender. */
    private fun sweepToken(c: StepCall, token: String, minimum: BigInteger, recipient: String?, fee: RouterFee? = null): Step =
        c.apply(RouterEffect.SwapRouter02Sweep(token, minimum, recipient, fee))

    /** The named fields of a call, in the order its signature lists them. */
    private fun params(vararg fields: Pair<String, String>): List<WhitelistParam> =
        fields.map { (name, type) -> WhitelistParam(name, type) }
}
