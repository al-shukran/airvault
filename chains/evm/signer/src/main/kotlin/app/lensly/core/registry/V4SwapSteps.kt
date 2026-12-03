package app.lensly.core.registry

import app.airvault.abi.WhitelistParam
import java.math.BigInteger

/**
 * Steps for command 0x10 (V4_SWAP) on Universal Router V2. Its input is ABI-encoded as (bytes actions, bytes[] params): the router runs
 * actions[i] on params[i], in order, and the two arrays have the same length. Each action is one step. The router runs nine actions, and
 * Lensly reads those nine. A command is read whole or not at all. An action Lensly does not read, params that do not decode, a list or
 * path past its bound, or a pool whose fee it cannot read, is refused (returns null), and the caller shows the command as raw input
 * with a warning. No partial summary is given, so the steps are never shown for part of a command. Each action that moves the router's
 * tokens is one [RouterEffect], which [StepCall.apply] records and shows.
 *
 * Action IDs are src/libraries/Actions.sol at Uniswap/v4-periphery 4d85e047e321d0c02134fec9044879c0cd00ea7d, which
 * Uniswap/universal-router b122a8d2a5 pins as lib/v4-periphery. Argument layouts are the structs of src/interfaces/IV4Router.sol and
 * src/libraries/PathKey.sol. Each router deployment runs the v4-periphery its source pins ([Periphery]), and the later two differ from
 * 4d85e047 only in the swap structs, their minimum price per hop, and whether an exact output may be filled in part. The meaning of each action, and which address pays or receives, is src/V4Router.sol with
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
 * row ([Exemption]): a pool's tick spacing, its hook data, and the payer flag of a native settle. A minimum of 0, a pool with no hook, the
 * empty hook data of a pool with no hook, and a swap with no minimum price per hop are left unshown as a [Default], with no caution row.
 */
internal object V4SwapSteps {
    /** The most actions one command may hold. This is a Lensly bound: a longer list is shown as raw input. */
    private const val MAX_ACTIONS = 16

    /** The most pools one path may hold. This is a Lensly bound: a longer path is shown as raw input. */
    private const val MAX_HOPS = 4

    /** Each pool of a route and each hook has its own row, so each call makes its own [Exemption]. */
    private fun tickSpacingExemption() =
        Exemption("Pool tick spacing", "The review shows the pool's tokens, fee and any hook, but two pools that share these can have different tick spacings.")
    private fun hookDataExemption() = Exemption("Hook data", "Only the pool's hook reads it, and a warning names the hook if the pool has one.")
    private val NATIVE_PAYER_EXEMPTION = Exemption("Payer flag", "A native coin always comes from the router.")

    /** LPFeeLibrary.MAX_LP_FEE, in hundredths of a bip: 1,000,000 is 100%. */
    private val MAX_LP_FEE: BigInteger = BigInteger.valueOf(1_000_000)

    /** An empty `actions` value, shown by the words that say what an empty list does. */
    private val NOTHING_TO_DO = Display.Empty(": the router does nothing")

    /** The argument of a single-pool swap, which is the one struct `abi.decode(params, (ExactInputSingleParams))` reads. */
    private const val SINGLE = "((address,address,uint24,int24,address),bool,uint128,uint128,bytes)"

    /** The argument of a multi-pool swap, which is the one struct `abi.decode(params, (ExactInputParams))` reads. */
    private const val PATH = "(address,(address,uint24,int24,address,bytes)[],uint128,uint128)"

    /**
     * The argument of a single-pool swap from v4-periphery 3231810e on: the struct of [SINGLE] with minHopPriceX36, a uint256, before the hook
     * data (IV4Router.sol at 3231810e :28-35 and :47-54).
     */
    private const val SINGLE_HOP_PRICE = "((address,address,uint24,int24,address),bool,uint128,uint128,uint256,bytes)"

    /** The argument of a multi-pool swap from v4-periphery 3231810e on: the struct of [PATH] with minHopPriceX36, a uint256[], after the path. */
    private const val PATH_HOP_PRICES = "(address,(address,uint24,int24,address,bytes)[],uint256[],uint128,uint128)"

    /** The positions of minHopPriceX36 in [SINGLE_HOP_PRICE] and [PATH_HOP_PRICES]: without it, each struct is the one of 4d85e047. */
    private const val SINGLE_HOP_PRICE_AT = 4
    private const val PATH_HOP_PRICES_AT = 2

    /** Why a swap with a minimum price per hop is shown as raw input: Lensly does not show those prices yet. */
    private const val HOP_PRICE_UNREAD =
        "Command 0x10 sets a minimum price for each pool of a v4 swap, which Lensly does not show yet. Its raw input is under Details."

    /** Why a path swap whose minimum prices are not one per pool is shown as raw input: the router reverts with InvalidHopPriceLength. */
    private const val HOP_PRICE_COUNT_REVERTS =
        "Command 0x10 sets a different number of minimum prices than pools in a v4 swap, so the router would revert. Its raw input is under Details."

    private val INPUT = params("actions" to "bytes", "params" to "bytes[]")

    /**
     * The v4-periphery source a router deployment's V4_SWAP runs, by the commit its Universal Router source pins as lib/v4-periphery:
     * 4d85e047e321d0c02134fec9044879c0cd00ea7d (Universal Router V2, b122a8d2a5), 3231810e39b8c4d569b9d66907fa4ef8cd2cec22 (2.1.1, 999d561c)
     * and 545a5d2a87228167edde48f3b9eda122d1e3c4d6 (2.1.2, 802fe4c1). [hopPrices]: its swap structs hold minHopPriceX36 (IV4Router.sol).
     * [outputFills]: an exact output reverts unless each pool delivers at least the whole amount asked of it (V4ExactOutputUnfilled), so its
     * line may say "at least"; it never says "exactly", since a hook pool may deliver more, which the router allows. The router swaps with
     * the widest price limit (V4Router.sol `_swap`) and a pool stops there (v4-core Pool.sol `swap`): before 545a5d2a nothing checks what the
     * pool delivered, so an exact output can be filled in part, and over at a hook pool, and its line then says neither "up to" nor "at
     * least". At every commit an exact input checks only its minimum output, so it can spend less than its amount.
     */
    internal enum class Periphery(val hopPrices: Boolean, val outputFills: Boolean) {
        AT_4D85E047(hopPrices = false, outputFills = false),
        AT_3231810E(hopPrices = true, outputFills = false),
        AT_545A5D2A(hopPrices = true, outputFills = true),
    }

    /**
     * One action: the layout its params decode with, the layout for a [Periphery] whose swap structs hold minimum prices per hop, and the
     * steps it reads from them, or null when they cannot be read.
     */
    private class Action(
        val layout: List<WhitelistParam>,
        val hopLayout: List<WhitelistParam> = layout,
        val describe: (StepCall, V4Parts, List<StepValue>, Periphery) -> Step?,
    )

    private val ACTIONS: Map<Int, Action> = mapOf(
        0x06 to Action(params("params" to SINGLE), params("params" to SINGLE_HOP_PRICE)) { c, p, v, d -> singlePool(c, p, v, d, exactIn = true) },
        0x07 to Action(params("params" to PATH), params("params" to PATH_HOP_PRICES)) { c, p, v, d -> path(c, p, v, d, exactIn = true) },
        0x08 to Action(params("params" to SINGLE), params("params" to SINGLE_HOP_PRICE)) { c, p, v, d -> singlePool(c, p, v, d, exactIn = false) },
        0x09 to Action(params("params" to PATH), params("params" to PATH_HOP_PRICES)) { c, p, v, d -> path(c, p, v, d, exactIn = false) },
        0x0b to Action(params("currency" to "address", "amount" to "uint256", "payerIsUser" to "bool")) { c, p, v, _ -> settle(c, p, v) },
        0x0c to Action(params("currency" to "address", "maxAmount" to "uint256")) { c, p, v, _ -> settleAll(c, p, v) },
        0x0e to Action(params("currency" to "address", "recipient" to "address", "amount" to "uint256")) { c, p, v, _ -> take(c, p, v) },
        0x0f to Action(params("currency" to "address", "minAmount" to "uint256")) { c, p, v, _ -> takeAll(c, p, v) },
        0x10 to Action(params("currency" to "address", "recipient" to "address", "bips" to "uint256")) { c, p, v, _ -> takePortion(c, p, v) },
    )

    /**
     * The steps of the V4_SWAP command [command], a part of the router's commands, on its [input] as [periphery] runs it, one per action, or
     * null when the input or any of its actions cannot be read. An action that is [Step.Unread], with its reason, makes the whole command
     * that one [Step.Unread]. The caller runs it inside [StepCall.nested], so a null or an unread command rolls back every value it read and
     * every router op its readable actions appended (#2558).
     */
    fun describe(command: StepValue, input: StepValue, call: StepCall, periphery: Periphery): Step? {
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
        val steps = params.mapIndexed { index, param -> action(V4Parts(command, parts[index]), param, call, periphery) ?: return null }
        return steps.firstOrNull { it is Step.Unread } ?: Step.Batch.each(params) { index, _ -> steps[index] }
    }

    private fun action(parts: V4Parts, param: StepValue, call: StepCall, periphery: Periphery): Step? {
        val known = ACTIONS[parts.action.peekWord().toInt()] ?: return null
        val values = param.arguments(if (periphery.hopPrices) known.hopLayout else known.layout) ?: return null
        return known.describe(call, parts, values, periphery)
    }

    /**
     * A swap through one pool, whose struct is (poolKey, zeroForOne, amount, limit, hookData), with minHopPriceX36 before the hook data when
     * [periphery] has [Periphery.hopPrices]. The pool key must be ordered as the pool manager orders it, and its fee must be a static one,
     * so a pool whose fee it cannot read (a dynamic fee) is refused, not read. A minimum price of 0 checks nothing (V4Router.sol at
     * 3231810e :93-98 and :145-150), and any other is shown as raw input.
     */
    private fun singlePool(c: StepCall, parts: V4Parts, v: List<StepValue>, periphery: Periphery, exactIn: Boolean): Step? {
        val s = v[0].items().toMutableList()
        val price = if (periphery.hopPrices) s.removeAt(SINGLE_HOP_PRICE_AT) else null
        val (currency0, currency1, fee, tickSpacing, hook) = s[0].items()
        if (currency0.peekAddress() >= currency1.peekAddress() || fee.peekWord() > MAX_LP_FEE) return null
        if (price != null) {
            if (price.peekWord().signum() != 0) return Step.Unread(listOf(HOP_PRICE_UNREAD))
            price.unshownAsDefault(Default.NO_HOP_PRICE, c)
        }
        tickSpacing.exempt(tickSpacingExemption())
        unshownHookData(c, hook, s[4])
        return c.apply(RouterEffect.V4Swap(parts, V4Pools.OnePool(currency0, currency1, fee, hook, zeroForOne = s[1]), s[2], s[3], exactIn, fills = !exactIn && periphery.outputFills))
    }

    /**
     * A swap through a path of pools, whose struct is (currency, path, amount, limit), with minHopPriceX36 after the path when [periphery]
     * has [Periphery.hopPrices]. An exact input starts at its currency, and each pool is the hop to its intermediate currency. An exact output
     * ends at its currency, and the path lists the input of each pool first. An empty list of minimum prices checks nothing, a list of
     * another length than the path reverts with InvalidHopPriceLength (V4Router.sol at 3231810e :111-112 and :166-167), and any other is
     * shown as raw input.
     */
    private fun path(c: StepCall, parts: V4Parts, v: List<StepValue>, periphery: Periphery, exactIn: Boolean): Step? {
        val s = v[0].items().toMutableList()
        val prices = if (periphery.hopPrices) s.removeAt(PATH_HOP_PRICES_AT) else null
        val hops = s[1].items().map { it.items() }
        if (hops.isEmpty() || hops.size > MAX_HOPS || hops.any { it[1].peekWord() > MAX_LP_FEE }) return null
        if (prices != null) {
            val count = prices.items().size
            if (count != 0 && count != hops.size) return Step.Unread(listOf(HOP_PRICE_COUNT_REVERTS))
            if (count != 0) return Step.Unread(listOf(HOP_PRICE_UNREAD))
            prices.unshownAsDefault(Default.NO_HOP_PRICE, c)
        }
        hops.forEach { hop ->
            hop[2].exempt(tickSpacingExemption())
            unshownHookData(c, hook = hop[3], data = hop[4])
        }
        val pools = V4Pools.Path(s[0], hops.map { V4Hop(currency = it[0], fee = it[1], hook = it[3]) }, exactIn)
        return c.apply(RouterEffect.V4Swap(parts, pools, s[2], s[3], exactIn, fills = !exactIn && periphery.outputFills))
    }

    /**
     * Leaves a pool's hook [data] unshown: as [Default.NO_HOOK_DATA] when the pool's [hook] is the zero address and the data is empty, and
     * otherwise with a caution row of its own. The pool manager passes the data only to the pool's hook (v4-core src/libraries/Hooks.sol).
     */
    private fun unshownHookData(c: StepCall, hook: StepValue, data: StepValue) {
        if (hook.peekWord().signum() == 0 && data.peekBytes().isEmpty()) data.unshownAsDefault(Default.NO_HOOK_DATA, c) else data.exempt(hookDataExemption())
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
    private fun settleAll(c: StepCall, parts: V4Parts, v: List<StepValue>): Step = c.apply(RouterEffect.V4SettleAll(parts, v[0], v[1]))

    /** Takes a stated amount, or the router's whole credit when zero, from the pool manager to [recipient]. */
    private fun take(c: StepCall, parts: V4Parts, v: List<StepValue>): Step = c.apply(RouterEffect.V4Take(parts, v[0], v[1], v[2]))

    /** Takes the whole credit of [currency] to the message sender, which must be at least the stated minimum. */
    private fun takeAll(c: StepCall, parts: V4Parts, v: List<StepValue>): Step = line {
        val (currency, minimum) = v
        c.v4TakeAll(parts, currency)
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
