package app.lensly.core.registry

import app.airvault.abi.WhitelistParam
import java.math.BigInteger

/**
 * Steps for command 0x10 (V4_SWAP) on Universal Router V2. Its input is ABI-encoded as (bytes actions, bytes[] params): the router runs
 * actions[i] on params[i], in order, and the two arrays have the same length. Each action is one step. The router runs nine actions, and
 * Lensly reads those nine. A command is read whole or not at all. An action Lensly does not read, params that do not decode, a list or
 * path past its bound, or a pool that cannot exist returns null, and the caller shows the command as raw input with a warning. No partial
 * summary is given, so the steps are never shown for part of a command. Each action that moves the router's tokens is one [RouterEffect],
 * which [StepCall.apply] records and shows.
 *
 * Action IDs are src/libraries/Actions.sol at Uniswap/v4-periphery 4d85e047e321d0c02134fec9044879c0cd00ea7d, which
 * Uniswap/universal-router b122a8d2a5 pins as lib/v4-periphery. Argument layouts are the structs of src/interfaces/IV4Router.sol and
 * src/libraries/PathKey.sol. The meaning of each action, and which address pays or receives, is src/V4Router.sol with
 * src/base/BaseActionsRouter.sol and src/base/DeltaResolver.sol. The router's dispatch is V4Router.sol's `_handleAction`, which reverts
 * with UnsupportedAction on SETTLE_PAIR, TAKE_PAIR, SWEEP, WRAP, UNWRAP and the rest, and UR's V4SwapRouter.sol adds none. The pool rules
 * are Uniswap/v4-core b619b6718e at src/libraries/LPFeeLibrary.sol (MAX_LP_FEE, which also excludes the dynamic-fee flag) and
 * src/PoolManager.sol (currency0 below currency1 in initialize). A take portion is at most BPS_DENOMINATOR (10,000) in
 * src/libraries/BipsLibrary.sol at v4-periphery 4d85e047, and calculatePortion reverts above it.
 *
 * Each line shows every value its action decodes (FS-660 property 2). The command's input is read from its own bytes
 * ([StepValue.arguments]), `actions` one byte at a time ([StepValue.eachByte]), and each action's params from their own bytes. Each line
 * shows its action's byte by its first words ("Swap ", "Pay ", "Take "), and the router command byte that ran the v4 swap by the name of
 * the pool manager, "Uniswap v4" (an empty list of actions, by its first words, "No actions"). Three values are left unshown with a caution
 * row ([Exemption]): a pool's tick spacing, its hook data, and the payer flag of a native settle. A minimum of 0 and a pool with no hook
 * are left unshown as a [Default], with no caution row.
 */
internal object V4SwapSteps {
    /** The most actions one command may hold. This is a Lensly bound: a longer list is shown as raw input. */
    private const val MAX_ACTIONS = 16

    /** The most pools one path may hold. This is a Lensly bound: a longer path is shown as raw input. */
    private const val MAX_HOPS = 4

    /** Each pool of a route and each hook has its own row, so each call makes its own [Exemption]. */
    private fun tickSpacingExemption() = Exemption("Pool tick spacing", "The pool is named by its tokens and fee.")
    private fun hookDataExemption() = Exemption("Hook data", "The hook is named by its address.")
    private val NATIVE_PAYER_EXEMPTION = Exemption("Payer flag", "A native coin always comes from the router.")

    /** LPFeeLibrary.MAX_LP_FEE, in hundredths of a bip: 1,000,000 is 100%. */
    private val MAX_LP_FEE: BigInteger = BigInteger.valueOf(1_000_000)

    /** The largest uint256. No amount can exceed a maximum this large, so it is shown as no limit. */
    private val MAX_UINT256: BigInteger = BigInteger.ONE.shiftLeft(256).subtract(BigInteger.ONE)

    /** A settle-all maximum of the largest uint256, which no debt can exceed, shown by the words that say so. */
    private val NO_LIMIT = Display.Choice(mapOf(MAX_UINT256 to " (no limit)"))

    /** An empty `actions` value, shown by the words that say what an empty list does. */
    private val NOTHING_TO_DO = Display.Empty(": the router does nothing")

    /** The argument of a single-pool swap, which is the one struct `abi.decode(params, (ExactInputSingleParams))` reads. */
    private const val SINGLE = "((address,address,uint24,int24,address),bool,uint128,uint128,bytes)"

    /** The argument of a multi-pool swap, which is the one struct `abi.decode(params, (ExactInputParams))` reads. */
    private const val PATH = "(address,(address,uint24,int24,address,bytes)[],uint128,uint128)"

    private val INPUT = params("actions" to "bytes", "params" to "bytes[]")

    /** One action: the layout its params decode with, and the steps it reads from them, or null when they cannot be read. */
    private class Action(val layout: List<WhitelistParam>, val describe: (StepCall, V4Parts, List<StepValue>) -> Step?)

    private val ACTIONS: Map<Int, Action> = mapOf(
        0x06 to Action(params("params" to SINGLE)) { c, p, v -> singlePool(c, p, v, exactIn = true) },
        0x07 to Action(params("params" to PATH)) { c, p, v -> path(c, p, v, exactIn = true) },
        0x08 to Action(params("params" to SINGLE)) { c, p, v -> singlePool(c, p, v, exactIn = false) },
        0x09 to Action(params("params" to PATH)) { c, p, v -> path(c, p, v, exactIn = false) },
        0x0b to Action(params("currency" to "address", "amount" to "uint256", "payerIsUser" to "bool")) { c, p, v -> settle(c, p, v) },
        0x0c to Action(params("currency" to "address", "maxAmount" to "uint256")) { c, p, v -> settleAll(c, p, v) },
        0x0e to Action(params("currency" to "address", "recipient" to "address", "amount" to "uint256")) { c, p, v -> take(c, p, v) },
        0x0f to Action(params("currency" to "address", "minAmount" to "uint256")) { c, p, v -> takeAll(c, p, v) },
        0x10 to Action(params("currency" to "address", "recipient" to "address", "bips" to "uint256")) { c, p, v -> takePortion(c, p, v) },
    )

    /**
     * The steps of the V4_SWAP command [command], a part of the router's commands, on its [input], one per action, or null when the input or
     * any of its actions cannot be read. The caller runs it inside [StepLedger.nested], so a null rolls back every value it read.
     */
    fun describe(command: StepValue, input: StepValue, call: StepCall): Step? {
        val values = input.arguments(INPUT) ?: return null
        val actions = values[0]
        val params = values[1].items()
        val count = actions.peekBytes().size
        if (count > MAX_ACTIONS || count != params.size) return null
        if (count == 0) {
            // No action names the pool manager, so the command part is shown by the first words of the line its branch writes.
            return line {
                shown(command, Display.Choice(mapOf(command.peekWord() to "No actions")))
                shown(actions, NOTHING_TO_DO)
            }
        }
        // Each action is a part of its own, which the step of that action shows, so the steps show every byte of `actions`.
        val parts = actions.eachByte()
        // Every action is read before the batch is made, so one action Lensly cannot read makes the whole command unreadable.
        val steps = params.mapIndexed { index, param -> action(V4Parts(command, parts[index]), param, call) ?: return null }
        return Step.Batch.each(params) { index, _ -> steps[index] }
    }

    private fun action(parts: V4Parts, param: StepValue, call: StepCall): Step? {
        val known = ACTIONS[parts.action.peekWord().toInt()] ?: return null
        val values = param.arguments(known.layout) ?: return null
        return known.describe(call, parts, values)
    }

    /**
     * A swap through one pool, whose struct is (poolKey, zeroForOne, amount, limit, hookData). The pool key must be ordered as the pool
     * manager orders it, and its fee must be a static one, so a pool that cannot exist is not read.
     */
    private fun singlePool(c: StepCall, parts: V4Parts, v: List<StepValue>, exactIn: Boolean): Step? {
        val s = v[0].items()
        val (currency0, currency1, fee, tickSpacing, hook) = s[0].items()
        if (currency0.peekAddress() >= currency1.peekAddress() || fee.peekWord() > MAX_LP_FEE) return null
        tickSpacing.exempt(tickSpacingExemption())
        s[4].exempt(hookDataExemption())
        return c.apply(RouterEffect.V4Swap(parts, V4Pools.OnePool(currency0, currency1, fee, hook, zeroForOne = s[1]), s[2], s[3], exactIn))
    }

    /**
     * A swap through a path of pools, whose struct is (currency, path, amount, limit). An exact input starts at its currency, and each
     * pool is the hop to its intermediate currency. An exact output ends at its currency, and the path lists the input of each pool first.
     */
    private fun path(c: StepCall, parts: V4Parts, v: List<StepValue>, exactIn: Boolean): Step? {
        val s = v[0].items()
        val hops = s[1].items().map { it.items() }
        if (hops.isEmpty() || hops.size > MAX_HOPS || hops.any { it[1].peekWord() > MAX_LP_FEE }) return null
        hops.forEach { hop ->
            hop[2].exempt(tickSpacingExemption())
            hop[4].exempt(hookDataExemption())
        }
        val pools = V4Pools.Path(s[0], hops.map { V4Hop(currency = it[0], fee = it[1], hook = it[3]) }, exactIn)
        return c.apply(RouterEffect.V4Swap(parts, pools, s[2], s[3], exactIn))
    }

    /**
     * Pays a stated amount, or the router's whole debt when zero, to the pool manager. The payer is the signer or the router, and a native
     * coin is paid from the router's own balance, so it names no payer.
     */
    private fun settle(c: StepCall, parts: V4Parts, v: List<StepValue>): Step {
        val (currency, amount, payer) = v
        // A native coin comes from the router whoever is named as payer, so the payer flag is not shown for it.
        if (currency.peekAddress() == NATIVE_COIN) payer.exempt(NATIVE_PAYER_EXEMPTION)
        return c.apply(RouterEffect.V4Settle(parts, currency, amount, payer))
    }

    /**
     * Pays the whole debt of [currency], which must not exceed the stated maximum. The signer pays an ERC-20, and a native coin comes
     * from the router.
     */
    private fun settleAll(c: StepCall, parts: V4Parts, v: List<StepValue>): Step = line {
        val (currency, maximum) = v
        v4Verb(parts, "Pay ")
        text("all ")
        shown(currency, Display.Symbol(c))
        text(" the router owes")
        if (currency.peekAddress() != NATIVE_COIN) text(" from ${c.callerName}")
        text(" to ")
        uniswapV4(parts)
        if (maximum.peekWord() == MAX_UINT256) {
            shown(maximum, NO_LIMIT)
        } else {
            text(" (at most ")
            shown(maximum, Display.Amount(c, currency))
            text(")")
        }
    }

    /** Takes a stated amount, or the router's whole credit when zero, from the pool manager to [recipient]. */
    private fun take(c: StepCall, parts: V4Parts, v: List<StepValue>): Step = c.apply(RouterEffect.V4Take(parts, v[0], v[1], v[2]))

    /** Takes the whole credit of [currency] to the message sender, which must be at least the stated minimum. */
    private fun takeAll(c: StepCall, parts: V4Parts, v: List<StepValue>): Step = line {
        val (currency, minimum) = v
        v4Verb(parts, "Take ")
        text("all ")
        shown(currency, Display.Symbol(c))
        text(" owed to the router from ")
        uniswapV4(parts)
        text(" to ${senderName(c)}")
        least(c, minimum, Display.Amount(c, currency))
        payees(c, V4_TAKES to c.payee(MSG_SENDER))
    }

    /** Takes a share, in basis points, of the whole credit of [currency] to [recipient]. A share above the whole is not read. */
    private fun takePortion(c: StepCall, parts: V4Parts, v: List<StepValue>): Step? {
        if (v[2].peekWord() > BPS_DENOMINATOR) return null
        return c.apply(RouterEffect.V4TakePortion(parts, v[0], v[1], v[2]))
    }

    /** The named fields of a call, in the order its layout lists them. */
    private fun params(vararg fields: Pair<String, String>): List<WhitelistParam> =
        fields.map { (name, type) -> WhitelistParam(name, type) }
}
