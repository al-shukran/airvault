package app.lensly.core.registry

import app.airvault.abi.DecodedParam
import app.airvault.chains.evm.signer.MULTICALL3_ADDRESS
import app.airvault.core.islands.Islands
import app.airvault.core.islands.RouterReport
import app.airvault.core.model.AddressGroups
import app.lensly.core.wallet.toHex
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import org.web3j.crypto.Keys

/**
 * The least a v4 pool may deliver for an exact output where the router does not check what it delivered (v4-periphery 4d85e047 and
 * 3231810e): a delivery is an amount of a BalanceDelta, an int128, which a hook may make negative (#2555).
 */
private val V4_LEAST_DELIVERY: BigInteger = BigInteger.ONE.shiftLeft(127).negate()

/** The address a call names for the native coin, which a router uses as ETH. */
internal const val NATIVE_COIN = "0x0000000000000000000000000000000000000000"

/** The router flag for the message sender, ActionConstants.MSG_SENDER: whoever calls the router, which inside a batch is the batch contract. */
internal const val MSG_SENDER = "0x0000000000000000000000000000000000000001"

/** The router flag for the router itself, ActionConstants.ADDRESS_THIS. */
internal const val ADDRESS_THIS = "0x0000000000000000000000000000000000000002"

private const val ADDRESS_BYTES = 20

private val UNTIL: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC'").withZone(ZoneOffset.UTC)
// The last second UNTIL can write, LocalDateTime.MAX in UTC: 31 Dec +999999999, 23:59:59 UTC. Instant.MAX is a year later, and the formatter
// throws for every second in between (#2084, as #2083 and #2085 fixed for dateText).
private val LAST_DATE_SECOND: BigInteger = BigInteger.valueOf(LocalDateTime.MAX.toEpochSecond(ZoneOffset.UTC))

/** The wrapped native coin on Ethereum mainnet, the only network the Uniswap routers are approved on. */
internal const val WETH_MAINNET = "0xc02aaa39b223fe8d0a0e5c4f27ead9083c756cc2"

/** [address] for a sentence: its EIP-55 checksum as the first two and last two groups of 4, as the summary shows it. The full value is under Details. */
internal fun shortAddress(address: String): String = AddressGroups.ends(Keys.toChecksumAddress(address))

/** [address] in full for a sentence: its EIP-55 checksum in all ten groups of 4, as an address row shows it. */
internal fun fullAddress(address: String): String = AddressGroups.group(Keys.toChecksumAddress(address))

/** What a review calls the batch contract [address]: "Multicall3" for the real one, and its short address for any other, which must never wear a well-known name. */
internal fun batchName(address: String): String =
    if (address.equals(MULTICALL3_ADDRESS, ignoreCase = true)) "Multicall3" else shortAddress(address)

/**
 * The warning of a step that pays or credits [address], or an empty list when [address] is the signer. [what] is the action that reaches
 * it, as the text "This <what> <address>, not you" reads: "withdraws to", "supplies for" or "repays the debt of".
 */
internal fun notYou(from: String, what: String, address: String): List<String> =
    if (address == from) emptyList() else listOf("This $what ${shortAddress(address)}, not you")

/**
 * [seconds] since the epoch, as a UTC date and time such as 2026-11-29 00:27:00 UTC, or the raw number when it is outside the dates a clock holds.
 * It is not truncated to a Long first, which would show a different date.
 */
internal fun untilText(seconds: BigInteger): String =
    if (seconds.signum() < 0 || seconds > LAST_DATE_SECOND) "$seconds (not a date)"
    else UNTIL.format(Instant.ofEpochSecond(seconds.toLong()))

/**
 * [decimal] with a comma between each group of three digits of its whole part, such as 1,234,567.5. A leading minus stays in front of the
 * groups, such as -1,234.5.
 */
internal fun groupDigits(decimal: String): String {
    val sign = if (decimal.startsWith('-')) "-" else ""
    val whole = decimal.removePrefix(sign).substringBefore('.').reversed().chunked(3).joinToString(",").reversed()
    val fraction = decimal.substringAfter('.', "")
    return sign + if (fraction.isEmpty()) whole else "$whole.$fraction"
}

/** [bips] basis points as a percentage, such as 0.5% for 50. */
internal fun percentOf(bips: BigInteger): String = Amounts.format(bips, 2) + "%"

/** The bytes of a Uniswap v3 path or the like, read as the address at [at]. */
internal fun ByteArray.addressAt(at: Int): String = "0x" + copyOfRange(at, at + ADDRESS_BYTES).toHex()

/**
 * One approved call a step describes: its contract, the signing address, the native amount it sends, its decoded arguments, and its
 * network. [caller] is the address the contract sees as its message sender: the signer, or the batch contract that calls it inside a
 * batch. A router flag for the message sender means [caller], so inside a batch it is not the signer. Addresses are lowercase. The names and amounts a step shows come from [registry], so a token it does not know is shown as its
 * full address and raw base units, and never as a guessed symbol or decimals. [router] is what the router steps leave in the router and no later
 * step has taken out, as the island's ops record it (FS-660), so the steps of one call share it. The native coin sent with the call counts as held from the start. A token's value is the amount known to be there (a wrap of a stated
 * amount), which a later spend of that amount takes out, or unknown when the amount is not known (a swap output), which only a step that
 * takes everything takes out.
 */
internal class StepCall private constructor(
    val registry: Registry,
    val network: NetworkEntry,
    val contract: String,
    val from: String,
    val sent: BigInteger,
    val caller: String,
    /**
     * The router ops of this call and of the calls inside it, which the island replays (FS-660). Only this class makes one: a top-level
     * call makes its own, and a call inside it shares it ([inner]), so no code outside this class appends to a call's log.
     */
    private val router: RouterLog,
    /** The ledger the values of the call are registered in, which the steps read (FS-660). A call inside this one shares it. */
    val ledger: StepLedger,
    /** The values of the call's arguments, registered in [ledger]. */
    private val values: List<StepValue>,
) {
    /** A top-level call with arguments [params], which registers them in [ledger] and starts an empty router log of its own. */
    constructor(
        registry: Registry,
        network: NetworkEntry,
        contract: String,
        from: String,
        sent: BigInteger,
        params: List<DecodedParam>,
        caller: String = from,
        ledger: StepLedger = StepLedger(),
    ) : this(registry, network, contract, from, sent, caller, RouterLog(), ledger, ledger.register(params, topLevel = true))

    /** Whether [keepSent] has run for this call, so the native coin sent with it is kept in the router once. */
    private var sentKept = false

    val chainId: Long get() = network.chainId

    /** The wrapped native coin's symbol, such as WETH on Ethereum: W and the native symbol. */
    val wrappedSymbol: String get() = "W${network.nativeSymbol}"

    /** The argument at [index], read with a `peek` accessor for a decision and shown by [Step.Line.Builder.shown]. */
    fun arg(index: Int): StepValue = values[index]

    fun items(index: Int): List<StepValue> = values[index].items()

    /** Leaves the value at [index] unshown, for [exemption]: the steps do not read it, and its reason says why that is right. */
    fun exempt(index: Int, exemption: Exemption) = values[index].exempt(exemption)

    /** Leaves the values at [indices] unshown under the one [exemption], so they share one caution row. */
    fun exempt(indices: IntRange, exemption: Exemption) = indices.forEach { values[it].exempt(exemption) }

    /**
     * The name of [token]: the native symbol for the zero address, the registered symbol when it names that token alone
     * ([Registry.uniqueSymbol]), and otherwise the address in full, so the name tells the token apart from every other.
     */
    fun symbolOf(token: String): String = if (token == NATIVE_COIN) {
        network.nativeSymbol
    } else {
        registry.uniqueSymbol(chainId, token) ?: fullAddress(token)
    }

    /** [raw] as a quantity of [token] in its decimals. A token whose decimals are unknown shows the raw integer in base units. */
    fun quantity(raw: BigInteger, token: String): String {
        val decimals = decimalsOf(token) ?: return "$raw base units"
        return groupDigits(Amounts.format(raw, decimals))
    }

    /** [raw] of [token] with its name ([symbolOf]), such as 1,234.5 USDC, or the raw integer and full address of an unregistered token. */
    fun amount(raw: BigInteger, token: String): String = if (decimalsOf(token) == null) {
        "$raw base units of ${fullAddress(token)}"
    } else {
        "${quantity(raw, token)} ${symbolOf(token)}"
    }

    /** [raw] of the native coin, such as 0.5 ETH. */
    fun nativeAmount(raw: BigInteger): String = "${groupDigits(Amounts.format(raw, network.nativeDecimals))} ${network.nativeSymbol}"

    /** [raw] of the wrapped native coin, which has the native coin's decimals, such as 0.5 WETH. */
    fun wrappedAmount(raw: BigInteger): String = "${groupDigits(Amounts.format(raw, network.nativeDecimals))} $wrappedSymbol"

    /**
     * "you" for the signing address, the name of the batch that calls the contract ([callerName]), and the full address of any other. Each
     * name stands for one address, so the text tells the account apart from every other.
     */
    fun who(address: String): String = when (address) {
        from -> "you"
        caller -> callerName
        else -> fullAddress(address)
    }

    /**
     * What the contract's message sender is in words: "you" for the signer, "Multicall3" for the real Multicall3 batch contract, and the
     * full address of any other batch contract.
     */
    val callerName: String get() = when {
        caller == from -> "you"
        caller.equals(MULTICALL3_ADDRESS, ignoreCase = true) -> "Multicall3"
        else -> fullAddress(caller)
    }

    /** [callerName] as a possessive before a noun: "your" for the signer, and "Multicall3's" or "<full address>'s" for the batch. */
    val callerOwn: String get() = if (caller == from) "your" else "${callerName}'s"

    /**
     * The address a step pays when it names [recipient]: the flag 0x…01 is [caller], the flag 0x…02 and the router's own address are both
     * [ADDRESS_THIS] because either leaves the tokens in the router, and any other value is itself.
     */
    private fun paid(recipient: String): String = when (recipient) {
        MSG_SENDER -> caller
        contract -> ADDRESS_THIS
        else -> recipient
    }

    /** Whether a step that names [recipient] pays the signing account, so a swap says nothing about where its output goes ([destination]). */
    fun paysSigner(recipient: String): Boolean = paid(recipient) == from

    /** The account a step that names [recipient] pays, or null when it keeps the tokens in the router. */
    fun payee(recipient: String): String? = paid(recipient).takeIf { it != ADDRESS_THIS }

    /**
     * How a step names [recipient]: as [who] names the account it pays, and "the router" for the flag 0x…02 or the router's own address. A
     * router flag and the account it stands for share one name, as the router reads them as one account.
     */
    fun recipientName(recipient: String): String = paid(recipient).let { if (it == ADDRESS_THIS) "the router" else who(it) }

    /** What a swap says about where its output goes, or null when it goes to the signer: "kept in the router", or "sent to <name>". */
    fun destination(recipient: String): String? = when (val address = paid(recipient)) {
        from -> null
        ADDRESS_THIS -> "kept in the router"
        else -> "sent to ${recipientName(address)}"
    }

    /** The router report of this call's log for [token] and [amount], as the island answers it for the log. [ShownSteps.of] reads the leftover with it. */
    internal fun routerReport(token: String = NATIVE_COIN, amount: BigInteger = BigInteger.ZERO): RouterReport = router.report(token, amount)

    /** A step that pays an unknown amount of [token] to [recipient] that may be zero: the router may keep a part of it, and none surely (#2571). */
    private fun mayKeepInRouter(token: String, recipient: String) {
        if (paid(recipient) == ADDRESS_THIS) router.append(RouterOp.MAY_KEEP, token)
    }

    /**
     * A step that pays an amount of [token] to [recipient] that is not known but is at least [least] in every run: kept in the router, a
     * part that may stay to which [least] is surely added, so a later spend of less than [least] still leaves a sure leftover. Each caller
     * names why every run pays at least [least] (FS-660 Assumptions, #2571); with 0 the amount only may stay.
     */
    private fun keepOutputInRouter(token: String, recipient: String, least: BigInteger) {
        mayKeepInRouter(token, recipient)
        keepInRouter(token, least, recipient)
    }

    /**
     * The least amount of [token] the router surely holds: 0 with no entry or a part that may stay, 1 for an amount not known, which every
     * run leaves positive, and otherwise the amount known, which the island's report bounds from below, found by halving over uint256. A
     * refused log gives 0: it stays refused, so the call is unreadable whichever way this is read.
     */
    private fun leastHeld(token: String): BigInteger {
        val any = router.report(token) as? RouterReport.Read ?: return BigInteger.ZERO
        if (!any.present) return BigInteger.ZERO
        if (!any.knownAtLeast) return BigInteger.ONE
        var low = BigInteger.ZERO
        var high = BigInteger.ONE.shiftLeft(256)
        while (high - low > BigInteger.ONE) {
            val middle = (low + high).shiftRight(1)
            if ((router.report(token, middle) as? RouterReport.Read)?.knownAtLeast == true) low = middle else high = middle
        }
        return low
    }

    /** A step that pays [amount] of [token] to [recipient], such as a wrap of a stated amount: it adds to any amount of [token] already known there. */
    private fun keepInRouter(token: String, amount: BigInteger, recipient: String) {
        if (paid(recipient) == ADDRESS_THIS && amount.signum() != 0) router.append(RouterOp.KEEP, token, amount = amount)
    }

    /** A step that takes all [token], or only [amount] of it, out of the router to [recipient]: the router itself leaves it there. */
    private fun takeFromRouter(token: String, recipient: String, amount: BigInteger? = null) {
        if (paid(recipient) == ADDRESS_THIS) return
        if (amount == null) emptyRouterOf(token) else spendFromRouter(token, amount)
    }

    /**
     * A step that pays [portion] parts in [PORTION_WHOLE] of all the [token] the router holds, rounded down, to [recipient]: the whole, or
     * more, which reverts, takes all of it out, and the router itself keeps it. A known amount loses exactly what is paid of it (#2459).
     */
    private fun payPortion(token: String, recipient: String, portion: BigInteger) {
        if (portion >= PORTION_WHOLE) takeFromRouter(token, recipient)
        else if (paid(recipient) != ADDRESS_THIS) router.append(RouterOp.PAY_PORTION, token, amount = portion)
    }

    /** A step that spends or unwraps all [token] the router holds, so none is left. */
    private fun emptyRouterOf(token: String) {
        router.append(RouterOp.TAKE_ALL, token)
    }

    /** A step that spends [amount] of [token] from the router: it takes out the amount a wrap left there, and no more than that. */
    private fun spendFromRouter(token: String, amount: BigInteger) {
        router.append(RouterOp.SPEND, token, amount = amount)
    }

    /**
     * A swap the pool may fill in part, paid from the router: it spends at most [amount] of [token], or at most all the router holds of it
     * for [CONTRACT_BALANCE], and what the pool does not take may stay in the router (#2368).
     */
    private fun spendUpTo(token: String, amount: BigInteger) {
        if (amount == CONTRACT_BALANCE) router.append(RouterOp.TAKE_UP_TO_ALL, token) else router.append(RouterOp.SPEND_UP_TO, token, amount = amount)
    }

    /**
     * A multi-hop exact input, paid by the router or the signer: each middle token is the output of one pool and the input of the next, which
     * takes at most that output and never what the router held before. What that pool does not take may stay in the router (#2405, #2414).
     */
    private fun middleTokensMayStay(route: Route) {
        for (token in route.tokens.drop(1).dropLast(1)) router.append(RouterOp.MAY_KEEP, token)
    }

    /**
     * Whether the router may hold ETH that the calls so far sent it or left there. A refused log stays refused, so the call is unreadable
     * whichever way the swap is read.
     */
    private fun mayHoldEth(): Boolean = when (val report = router.report(NATIVE_COIN)) {
        is RouterReport.Read -> report.present
        is RouterReport.Refused -> false
    }

    /**
     * A swap pays WETH from the router: when the router holds ETH, pay() wraps some of that ETH instead, how much is not known, and leaves
     * the WETH where it is. [strands] says the router holds WETH from an earlier hop, which is not known to be held otherwise.
     */
    private fun wrapEthInstead(token: String, strands: Boolean) {
        router.append(RouterOp.WRAP_ETH, token, flag = strands)
    }

    /**
     * The step of one router command: appends the ops of [effect] to [router] once, and renders its line from the same fields (FS-660
     * property 3). Each branch models the Uniswap source it cites, at the commits pinned in [RouterEffect] (TRUSTED, FS-660 Trusted Base).
     */
    fun apply(effect: RouterEffect): Step.Line = when (effect) {
        /**
         * swap-router-contracts contracts/V3SwapRouter.sol:112-117 and :134-141 (an exact input of CONTRACT_BALANCE, 0 at
         * contracts/libraries/Constants.sol:8, swaps the router's balance and pays from it), :149 and :159 (each hop but the last pays the router, which pays the next pool), :84-85 and :178-179
         * (recipient flags); v3-periphery contracts/base/PeripheryPayments.sol:58-61 (pay() of WETH wraps the router's ETH when it holds
         * enough, whoever the payer is, and leaves the payer's WETH in place; :125, :141, :217 and :231 name the payer). `wrapped` says
         * that may happen: the input is WETH and the router may hold ETH (#2426, #2441). The ops, in order (islands/lean/SwapRouterSteps.lean
         * pins them, order included):
         * 1. An exact input of zero spends all the router holds, up to all of it: it swaps with the widest price limit (:96-98), so the pool
         *    may take less than the amount and leave the rest in the router (#2375). When `wrapped`, pay() wraps the router's ETH instead, so
         *    the WETH stays in the router.
         * 2. When `wrapped`, an exact input of a stated amount spends up to that much ETH, as the pool may ask for less. Flagged: when the
         *    router is known to hold less than the amount, the ETH stays shown, as it all stays when the pool takes the whole amount, a
         *    deliberate over-warning, since a part fill may take it (#2434).
         * 3. When `wrapped`, an exact output spends up to its amountInMaximum of the ETH: the pool asks some amount that is not known, and
         *    the router reverts above that maximum ('Too much requested'), so what the ETH sent exceeds it by surely stays (#2571). Not
         *    flagged: the pool may ask for less than the router holds.
         * 4. Each middle token of an exact input may stay in part (#2405), before the WETH hop of 5, which reads a WETH middle token as
         *    surely kept when the router holds ETH to wrap (#2414).
         * 5. A WETH hop between two pools of an exact input: its WETH is left in the router when ETH is wrapped for the next pool instead.
         *    An exact output pays pool to pool, so its hops never pass through the router.
         * 6. The output, when the recipient is the router: at least amountOutMinimum of an exact input, which reverts below it ('Too little
         *    received'), and at least the amount of an exact output, which buys all of it, surely stay; what the pool pays above that may
         *    stay, and with a least of 0 only a part may stay (#2571).
         */
        is RouterEffect.SwapRouter02Swap -> {
            val wrapped = effect.tokenIn == WETH_MAINNET && mayHoldEth()
            when {
                effect.allIn -> if (wrapped) wrapEthInstead(effect.tokenIn, strands = false) else router.append(RouterOp.TAKE_UP_TO_ALL, effect.tokenIn)
                wrapped && effect.exactIn -> router.append(RouterOp.SPEND_UP_TO, NATIVE_COIN, flag = true, amount = effect.amount.peekWord())
                wrapped -> router.append(RouterOp.SPEND_UP_TO, NATIVE_COIN, amount = effect.limit.peekWord())
            }
            if (effect.exactIn) middleTokensMayStay(effect.route)
            if (effect.exactIn && WETH_MAINNET in effect.route.tokens.drop(1).dropLast(1)) wrapEthInstead(WETH_MAINNET, strands = true)
            keepOutputInRouter(effect.tokenOut, effect.recipient.peekAddress(), least = (if (effect.exactIn) effect.limit else effect.amount).peekWord())
            effect.line(this, wrapped)
        }
        /**
         * v3-periphery contracts/base/PeripheryPayments.sol:19-27 and PeripheryPaymentsWithFee.sol:17-34; swap-router-contracts
         * contracts/base/PeripheryPaymentsExtended.sol:11-13 and PeripheryPaymentsWithFeeExtended.sol:15-21 (no recipient: the message
         * sender). All the router's WETH leaves it, whoever the recipient is. The router takes ETH only from WETH9
         * (PeripheryPayments.sol:14-16), so an unwrap to the router itself, or a fee paid to it, reverts unless the router holds no WETH:
         * no ETH stays (#2456). The Universal Router's unwrap differs, as its Payments.sol skips the transfer to itself.
         */
        is RouterEffect.SwapRouter02Unwrap -> {
            emptyRouterOf(WETH_MAINNET)
            effect.line(this)
        }
        /**
         * v3-periphery contracts/base/PeripheryPayments.sol:30-41 and PeripheryPaymentsWithFee.sol:37-54; swap-router-contracts
         * contracts/base/PeripheryPaymentsExtended.sol:21-23 and PeripheryPaymentsWithFeeExtended.sol:24-31 (no recipient: the message
         * sender). All the router's token leaves it, unless the recipient is the router itself.
         */
        is RouterEffect.SwapRouter02Sweep -> {
            if (effect.recipient?.peekAddress() != contract) emptyRouterOf(effect.token.peekAddress())
            effect.line(this)
        }
        /** v3-periphery contracts/base/PeripheryPayments.sol:44-46: all the router's native coin goes to the message sender. */
        is RouterEffect.SwapRouter02Refund -> {
            emptyRouterOf(NATIVE_COIN)
            effect.line(this)
        }
        /**
         * universal-router contracts/base/Dispatcher.sol:58-89 (V1.2 :44-75, 2.1.1 :67-100: the payer is the router unless payerIsUser),
         * :291-299 (V1.2 contracts/base/LockAndMsgSender.sol:26-34, 2.1.1 Dispatcher.sol:323-331: recipient flags);
         * contracts/modules/uniswap/v3/V3SwapRouter.sol:71-111 (V1.2 :76-116, 2.1.1 :99-160: an exact input of CONTRACT_BALANCE swaps the
         * router's balance); contracts/modules/Permit2Payments.sol:42-45 (2.1.1 the same) and contracts/modules/Payments.sol:25-35 (V1.2
         * :28-38, 2.1.1 :26-36: the router pays from its own balance).
         */
        is RouterEffect.UniversalRouterV3Swap -> {
            // The router swaps with the widest price limit (V3SwapRouter.sol:150, V1.2 :155), so the pool may take less than the amount and
            // leave the rest in the router (#2368). An exact output the router pays spends at most its amountInMaximum, as the callback
            // reverts above it (V3SwapRouter.sol:58, V1.2 :63, 2.1.1 :78; islands/lean/UniversalRouterSteps.lean `specCallbackReverts`), so
            // what the router holds beyond it surely stays (#2571). The output kept in the router is at least amountOutMinimum of an exact
            // input, which reverts below it, and at least the amount of an exact output, which buys all of it.
            if (effect.exactIn && !effect.payerIsUser.peekBool()) spendUpTo(effect.tokenIn, effect.amount.peekWord())
            if (!effect.exactIn && !effect.payerIsUser.peekBool()) router.append(RouterOp.SPEND_UP_TO, effect.tokenIn, amount = effect.limit.peekWord())
            if (effect.exactIn) middleTokensMayStay(effect.route)
            keepOutputInRouter(effect.tokenOut, effect.recipient.peekAddress(), least = (if (effect.exactIn) effect.limit else effect.amount).peekWord())
            effect.line(this)
        }
        /**
         * universal-router contracts/base/Dispatcher.sol:156-187 (V1.2 :131-162, 2.1.1 :178-211), :291-299 (V1.2
         * LockAndMsgSender.sol:26-34, 2.1.1 :323-331); contracts/modules/uniswap/v2/V2SwapRouter.sol:52-74 (V1.2 :53-75, 2.1.1 :67-95);
         * Permit2Payments.sol:42-45 (2.1.1 the same) and Payments.sol:25-35 (V1.2 :28-38, 2.1.1 :26-36).
         */
        is RouterEffect.UniversalRouterV2Swap -> {
            // An exact input of ALREADY_PAID (0) makes no payment (V2SwapRouter.sol:61-65, V1.2 :62-66, 2.1.1 :82-86). An exact output the
            // router pays spends at most its amountInMaximum, as the router reverts above it (V2TooMuchRequested) (#2571). The output kept in
            // the router is at least amountOutMinimum of an exact input, which reverts below it (V2TooLittleReceived), and at least the
            // amount of an exact output, as each pair pays out at least what getAmountsIn asked of it.
            if (effect.exactIn && !effect.alreadyPaid && !effect.payerIsUser.peekBool()) spendOrEmpty(effect.tokenIn, effect.amount.peekWord())
            if (!effect.exactIn && !effect.payerIsUser.peekBool()) router.append(RouterOp.SPEND_UP_TO, effect.tokenIn, amount = effect.limit.peekWord())
            keepOutputInRouter(effect.tokenOut, effect.recipient.peekAddress(), least = (if (effect.exactIn) effect.limit else effect.amount).peekWord())
            effect.line(this)
        }
        /**
         * universal-router contracts/base/Dispatcher.sol:90-100 (V1.2 :76-86, 2.1.1 :101-111), :291-299 (V1.2 LockAndMsgSender.sol:26-34,
         * 2.1.1 :323-331); contracts/modules/Permit2Payments.sol:20-22 (V1.2 :21-23, 2.1.1 the same): the stated amount moves to the mapped
         * recipient.
         */
        is RouterEffect.UniversalRouterPermit2Transfer -> {
            keepInRouter(effect.token.peekAddress(), effect.amount.peekWord(), effect.recipient.peekAddress())
            effect.line(this)
        }
        /**
         * universal-router contracts/base/Dispatcher.sol:221-228 (V1.2 :189-192, 2.1.1 :246-253); contracts/modules/Permit2Payments.sol:27-35
         * (V1.2 and 2.1.1 the same): Permit2 moves each detail to its recipient as given, so only the router's own address keeps it there.
         */
        is RouterEffect.UniversalRouterPermit2TransferBatchItem -> {
            if (effect.to.peekAddress() == contract) keepInRouter(effect.token.peekAddress(), effect.amount.peekWord(), contract)
            effect.line(this)
        }
        /**
         * universal-router contracts/base/Dispatcher.sol:117-127 (V1.2 :92-102, 2.1.1 :129-139); contracts/modules/Payments.sol:57-68 (V1.2
         * :76-87, 2.1.1 :75-86).
         */
        is RouterEffect.UniversalRouterSweep -> {
            takeFromRouter(effect.token.peekAddress(), effect.recipient.peekAddress())
            effect.line(this)
        }
        /**
         * universal-router contracts/base/Dispatcher.sol:128-138 (V1.2 :103-113, 2.1.1 :140-150); contracts/modules/Payments.sol:25-35 (V1.2
         * :28-38, 2.1.1 :26-36: CONTRACT_BALANCE pays all the router holds of a token, and a native payment is the amount it states).
         */
        is RouterEffect.UniversalRouterTransfer -> {
            if (effect.allOfToken || effect.value.peekWord() != CONTRACT_BALANCE) {
                takeFromRouter(effect.token.peekAddress(), effect.recipient.peekAddress(), effect.value.peekWord().takeIf { !effect.allOfToken })
            }
            effect.line(this)
        }
        /**
         * universal-router contracts/base/Dispatcher.sol:139-149 (V1.2 :114-124, 2.1.1 :151-161); contracts/modules/Payments.sol:41-51 (V1.2
         * :59-70, which also reverts on 0 bips, 2.1.1 :42-52): the router pays balance * bips / BPS_DENOMINATOR, rounded down (V2 and 2.1.1
         * through v4-periphery BipsLibrary.calculatePortion), which is the same share as bips * 10^14 parts of PORTION_WHOLE (#2459).
         */
        is RouterEffect.UniversalRouterPayPortion -> {
            payPortion(effect.token.peekAddress(), effect.recipient.peekAddress(), effect.bips.peekWord() * (PORTION_WHOLE / BPS_DENOMINATOR))
            effect.line(this)
        }
        /**
         * universal-router 2.1.1 contracts/base/Dispatcher.sol:162-172; contracts/modules/Payments.sol:58-69: the router pays
         * balance * portion / 1e18, rounded down, so PORTION_WHOLE pays all it holds, and more reverts (#2459).
         */
        is RouterEffect.UniversalRouterPayPortionFullPrecision -> {
            payPortion(effect.token.peekAddress(), effect.recipient.peekAddress(), effect.portion.peekWord())
            effect.line(this)
        }
        /**
         * universal-router contracts/base/Dispatcher.sol:203-211 (V1.2 :171-179, 2.1.1 :228-236); contracts/modules/Payments.sol:73-85 (V1.2
         * :111-123, 2.1.1 :91-103).
         */
        is RouterEffect.UniversalRouterWrapEth -> {
            // The wrap spends the router's ETH: all of it for CONTRACT_BALANCE, and the stated amount otherwise. All of it is at least the
            // ETH the router surely holds, and may be 0, as a wrap of 0 does nothing (Payments.sol `if (amount > 0)`, #2571).
            val amount = effect.amount.peekWord()
            if (amount == CONTRACT_BALANCE) {
                val least = leastHeld(NATIVE_COIN)
                emptyRouterOf(NATIVE_COIN)
                keepOutputInRouter(WETH_MAINNET, effect.recipient.peekAddress(), least)
            } else {
                spendFromRouter(NATIVE_COIN, amount)
                keepInRouter(WETH_MAINNET, amount, effect.recipient.peekAddress())
            }
            effect.line(this)
        }
        /**
         * universal-router contracts/base/Dispatcher.sol:212-220 (V1.2 :180-188, 2.1.1 :237-245); contracts/modules/Payments.sol:90-101 (V1.2
         * :128-139, 2.1.1 :108-119).
         */
        is RouterEffect.UniversalRouterUnwrapWeth -> {
            // The unwrap reverts below its minimum and unwraps all the router's WETH, nothing of 0 (Payments.sol `if (value > 0)`), so the
            // ETH it keeps in the router is at least the minimum and at least the WETH the router surely holds (#2571).
            val least = effect.minimum.peekWord().max(leastHeld(WETH_MAINNET))
            emptyRouterOf(WETH_MAINNET)
            keepOutputInRouter(NATIVE_COIN, effect.recipient.peekAddress(), least)
            effect.line(this)
        }
        /**
         * universal-router contracts/base/Dispatcher.sol:248-250 (V2 only); v4-periphery src/V4Router.sol:34-49 (the four swaps), which
         * leave deltas in the pool manager and move no coin (#2418): see [V4Debt]. An exact input owes at most its amount of its input
         * currency, as the pool may fill it in part (#2407), and of zero (OPEN_DELTA) it spends the router's credit, not its coin (#2423): it
         * reverts on a debt (DeltaResolver.sol `_getFullCredit`) and takes at most the whole credit, so it leaves a credit of at least none,
         * which a pool that fills in full leaves at none, and the debt starts again from none (#2571). An exact output owes at most its amountInMaximum, as the router reverts above it (V4Router.sol
         * `V4TooMuchRequested`), and at least nothing; paid in the native coin, the router's ETH leaves only by the settle that pays that
         * debt (V4SettleAll, V4Settle), so the swap itself spends none of it (#2571).
         * Each currency a swap pays out is a credit that a later debt nets against: for the last currency of an exact output of an amount, the
         * least the router takes of it, which is the stated amount only where the router reverts on less ([RouterEffect.V4Swap.fills]), and
         * elsewhere [V4_LEAST_DELIVERY] (#2458, #2555); an amount not stated for any other.
         */
        is RouterEffect.V4Swap -> {
            val amount = effect.amount.peekWord()
            val input = v4Debt(effect.parts, effect.tokenIn)
            if (effect.exactIn && amount.signum() == 0) {
                input.owed = BigInteger.ZERO
                input.credit = BigInteger.ZERO
            } else {
                input.owed += if (effect.exactIn) amount else effect.limit.peekWord()
            }
            val out = paidOut(effect.pools)
            out.forEachIndexed { index, currency ->
                val debt = v4Debt(effect.parts, currency.peekAddress())
                debt.credit = if (index == out.lastIndex && !effect.exactIn && amount.signum() != 0) debt.credit?.plus(if (effect.fills) amount else V4_LEAST_DELIVERY) else null
            }
            effect.line(this)
        }
        /**
         * v4-periphery src/V4Router.sol:64-67, src/base/DeltaResolver.sol:38-48 and :79-87 (CONTRACT_BALANCE is the router's balance, and
         * OPEN_DELTA, zero, the whole debt), src/base/BaseActionsRouter.sol:71-73 (payer); universal-router
         * contracts/modules/uniswap/v4/V4SwapRouter.sol:14-16 and contracts/modules/Permit2Payments.sol:42-45 (the router pays from its own
         * balance). A native coin comes from the router whoever is named as payer, by `settle{value: amount}`. Zero pays the whole debt, from
         * the router unless the user pays (#2457). A stated amount is spent exactly and adds exactly that credit (`_settle`: the pool manager
         * counts what it is paid), so it nets against the debt as an exact output's credit does (#2571); all the router holds may pay more
         * than the debt, which leaves a credit of an amount not stated.
         */
        is RouterEffect.V4Settle -> {
            val currency = effect.currency.peekAddress()
            val amount = effect.amount.peekWord()
            val debt = v4Debt(effect.parts, currency)
            if (amount.signum() == 0) {
                payDebt(currency, debt, maximum = null, fromRouter = !effect.payerIsUser)
            } else {
                if (!effect.payerIsUser) spendOrEmpty(currency, amount)
                debt.credit = if (amount == CONTRACT_BALANCE) null else debt.credit?.plus(amount)
            }
            effect.line(this)
        }
        /**
         * v4-periphery src/V4Router.sol:52-57 (the whole debt, at most the maximum, paid by the message sender) and DeltaResolver.sol:38-48:
         * the signer pays an ERC-20, and the router pays a native coin.
         */
        is RouterEffect.V4SettleAll -> {
            val currency = effect.currency.peekAddress()
            payDebt(currency, v4Debt(effect.parts, currency), effect.maximum.peekWord(), fromRouter = currency == NATIVE_COIN)
            effect.line(this)
        }
        /**
         * v4-periphery src/V4Router.sol:68-71, src/base/DeltaResolver.sol:27-30 and :90-96, src/base/BaseActionsRouter.sol:60-69 (recipient
         * flags); v4-core src/PoolManager.sol `take` (the amount is a debt of the router). A stated amount adds to the debt, and zero takes
         * the whole credit and reverts on a debt (DeltaResolver.sol `_getFullCredit`), so it leaves no delta and the debt starts again from
         * none, as after a settle of the whole debt. What the router takes is the stated amount, or that credit, which is at least the
         * stated credit less what is owed and may be 0, which `_take` skips (#2571). A credit not stated may be one an exact input's minimum
         * makes surely positive, so it is read as at least 1: a credit of 0 then shows the leftover danger, an over-warning, never a missed one.
         */
        is RouterEffect.V4Take -> {
            val amount = effect.amount.peekWord()
            val debt = v4Debt(effect.parts, effect.currency.peekAddress())
            val least = if (amount.signum() != 0) amount else debt.credit?.let { (it - debt.owed).max(BigInteger.ZERO) } ?: BigInteger.ONE
            if (amount.signum() != 0) {
                debt.owed += amount
            } else {
                debt.owed = BigInteger.ZERO
                debt.credit = BigInteger.ZERO
            }
            keepOutputInRouter(effect.currency.peekAddress(), effect.recipient.peekAddress(), least)
            effect.line(this)
        }
        /**
         * v4-periphery src/V4Router.sol:72-75, src/base/DeltaResolver.sol:27-30 (a take of 0 returns at once), src/base/BaseActionsRouter.sol:60-69
         * (recipient flags). A portion of 0 bips is 0, so nothing is taken. Any portion reads the whole credit, which reverts on a debt.
         * The portion of the credit, rounded down, is at least that portion of the stated credit less what is owed, and may be 0 (#2571);
         * of a credit not stated it is read as at least 1, as in a TAKE of the whole credit: an over-warning, never a missed leftover.
         */
        is RouterEffect.V4TakePortion -> {
            val debt = v4Debt(effect.parts, effect.currency.peekAddress())
            val bips = effect.bips.peekWord()
            val least = debt.credit?.let { (it - debt.owed).max(BigInteger.ZERO) * bips / BPS_DENOMINATOR } ?: BigInteger.ONE
            debt.credit = null
            if (bips.signum() != 0) keepOutputInRouter(effect.currency.peekAddress(), effect.recipient.peekAddress(), least)
            effect.line(this)
        }
    }

    /** Spends all [token] the router holds for [CONTRACT_BALANCE], and [amount] of it otherwise. */
    private fun spendOrEmpty(token: String, amount: BigInteger) {
        if (amount == CONTRACT_BALANCE) emptyRouterOf(token) else spendFromRouter(token, amount)
    }

    /**
     * What the router owes the pool manager in one currency in one V4_SWAP command, which is one unlock of the pool manager (#2418). A v4
     * swap moves no coin: it leaves a delta, and the router's coin leaves it only by a settle (DeltaResolver.sol:38-48). A credit of the
     * same unlock nets against a debt, so a debt does not say that the coin is paid. [owed] is the sum of the amounts of the exact inputs
     * paid in the currency, of the amountInMaximum of the exact outputs paid in it (#2571) and of the takes of a stated amount since the
     * last settle of the whole debt, TAKE or exact input of the whole credit: the most they owe. [credit] is the sum of the least the router takes of each exact output that pays the currency out since then:
     * its stated amount where the router reverts on less, and [V4_LEAST_DELIVERY] elsewhere (#2458, #2555), and of the SETTLEs of a stated
     * amount (#2571). It is null once an action may have moved the delta by an amount not stated, so that settle may pay less or more by a
     * part that is not known.
     */
    private class V4Debt(val command: StepValue) {
        var owed: BigInteger = BigInteger.ZERO
        var credit: BigInteger? = BigInteger.ZERO
    }

    /** The debt in each currency of the last V4_SWAP command: each command starts with none, as the pool manager reverts on an open delta. */
    private val v4Debts = HashMap<String, V4Debt>()

    private fun v4Debt(parts: V4Parts, currency: String): V4Debt =
        v4Debts[currency]?.takeIf { it.command === parts.command } ?: V4Debt(parts.command).also { v4Debts[currency] = it }

    /**
     * A settle of the router's whole debt of [currency], at most [maximum] when it names one (SETTLE_ALL reverts above it), paid from the
     * router when [fromRouter]: with every credit since the last such settle stated, it spends up to [V4Debt.owed] less [V4Debt.credit] and
     * no more than [maximum], as the pools may fill in part. Every run that goes through pays no more than that, and some run pays at least
     * it, so the ledger shows exactly what surely stays (V4SwapSteps.lean, `a_settle_of_the_whole_debt_pays_no_more_than_recorded` and
     * `a_settle_of_the_whole_debt_spends_no_more_than_the_router_can_pay`). Once an amount is not stated, what is owed is no bound, and a
     * maximum alone may take what an earlier credit left surely in the router, so the settle spends nothing: the router keeps what it held,
     * and a balance the settle may take all of may show the leftover DANGER, an over-warning, never a missed one (FS-660 property 3, #2571).
     * The pool manager then holds no delta for the router in [currency], so the debt starts again from none.
     */
    private fun payDebt(currency: String, debt: V4Debt, maximum: BigInteger?, fromRouter: Boolean) {
        val most = debt.credit?.let { (debt.owed - it).max(BigInteger.ZERO) }?.let { maximum?.min(it) ?: it }
        if (fromRouter && most != null && most.signum() != 0) router.append(RouterOp.SPEND_UP_TO, currency, amount = most)
        debt.owed = BigInteger.ZERO
        debt.credit = BigInteger.ZERO
    }

    /**
     * A TAKE_ALL of [currency] (V4Router.sol:58-63, DeltaResolver.sol:71-76): it takes the whole credit, and reverts on a debt
     * (`_getFullCredit`), so it leaves no delta, and the debt starts again from none, as after a settle of the whole debt (#2571).
     */
    fun v4TakeAll(parts: V4Parts, currency: StepValue) {
        val debt = v4Debt(parts, currency.peekAddress())
        debt.owed = BigInteger.ZERO
        debt.credit = BigInteger.ZERO
    }

    /** The currencies a v4 swap pays out to the router: each one after its input, in trade order. */
    private fun paidOut(pools: V4Pools): List<StepValue> = when (pools) {
        is V4Pools.OnePool -> listOf(pools.tokenOut)
        is V4Pools.Path -> pools.tokens.drop(1)
    }

    /**
     * The native coin sent with the call is in the router until a step spends or takes it out. A router step calls this first; a call
     * inside another sends none. It appends one KEEP the first time and nothing after, so the sent coin is counted once.
     */
    fun keepSent() {
        if (sentKept) return
        sentKept = true
        if (sent.signum() > 0) router.append(RouterOp.KEEP, NATIVE_COIN, amount = sent)
    }

    /**
     * The call [call] that the same contract makes, read from a bytes value of this one ([StepValue.call]), sharing what the steps so far
     * left in the router. Its arguments are the values decoded from that bytes value, and it sends no native coin.
     */
    fun inner(call: StepLedger.InnerCall): StepCall =
        StepCall(registry, network, contract, from, BigInteger.ZERO, caller, router, ledger, call.arguments)

    /**
     * [describe], read whole or not at all: when it returns null, the values it registered are rolled back ([StepLedger.nested]), and so
     * are the router ops it appended, so the router log is again exactly as it was before (FS-660 property 3, #2558). A router command
     * that is not read leaves nothing in the log, wherever its first unread action stands.
     */
    fun <T : Any> nested(describe: () -> T?): T? {
        val mark = router.mark()
        return ledger.nested(describe) ?: run {
            router.rollBack(mark)
            null
        }
    }

    /**
     * The step of one action, the line [write] writes, that pays or credits other accounts. Each of [others] is an action and the account it
     * reaches, as [notYou] reads them, and an account that is not the signer earns its warning after the warnings [write] adds. Inside a
     * batch those accounts are also address rows, which makes the review warn of them as a DANGER; outside a batch the step is the line and
     * warnings alone.
     */
    fun steps(vararg others: Pair<String, String>, write: Step.Line.Builder.() -> Unit): Step.Line {
        val paid = others.filter { it.second != from }
        return line {
            write()
            paid.forEach { (what, account) -> notYou(from, what, account).forEach { warning(it) } }
            if (caller != from) paid.map { it.second }.distinct().forEach { addressRow(it) }
        }
    }

    private fun decimalsOf(token: String): Int? = if (token == NATIVE_COIN) {
        network.nativeDecimals
    } else {
        registry.token(chainId, token)?.decimals
    }

    /**
     * The router ops of one top-level call, in describe order, which the island replays to count each amount once (FS-660 POST-5 and
     * POST-6). Kotlin chooses the ops; the island decides what each one does to the amounts. A token is numbered when it first appears, and
     * the native coin is always number [NATIVE_ID]. An amount travels as 32 big-endian bytes, so one wider than 256 bits is refused when it
     * is appended, and the steps show the call as unreadable. It is private to [StepCall], so no code outside the class makes a log or
     * appends to one (FS-660 property 3).
     */
    private class RouterLog {
        private val ids = hashMapOf(NATIVE_COIN to NATIVE_ID)
        private val kinds = ArrayList<Int>()
        private val tokens = ArrayList<Int>()
        private val flags = ArrayList<Int>()
        private val amounts = ByteArrayOutputStream()

        /** Appends [op] on [token]: [flag] is read by [RouterOp.WRAP_ETH] only, and [amount] by the ops that take one (zero for the rest). */
        fun append(op: RouterOp, token: String, flag: Boolean = false, amount: BigInteger = BigInteger.ZERO) {
            kinds += op.code
            tokens += idOf(token)
            flags += if (flag) 1 else 0
            amounts.write(amount.toUint256())
        }

        /** The island's report for [queryToken] and [queryAmount] (islands/src/router.rs). */
        fun report(queryToken: String, queryAmount: BigInteger = BigInteger.ZERO): RouterReport = Islands.routerLogReport(
            NATIVE_ID,
            kinds.toIntArray(),
            tokens.toIntArray(),
            flags.toIntArray(),
            amounts.toByteArray(),
            idOf(queryToken),
            queryAmount.toUint256(),
        )

        /** Where the log ends now: the length of each of its lists, which [rollBack] cuts the log back to. */
        fun mark(): Mark = Mark(kinds.size, tokens.size, flags.size, amounts.size())

        /**
         * Removes everything appended to the log since [mark] was taken, so its lists are again exactly as they were then, also the part
         * of an op whose amount was refused as it was appended. Only [append] adds to the lists, so they have only grown since.
         */
        fun rollBack(mark: Mark) {
            kinds.subList(mark.kinds, kinds.size).clear()
            tokens.subList(mark.tokens, tokens.size).clear()
            flags.subList(mark.flags, flags.size).clear()
            val kept = amounts.toByteArray().copyOf(mark.amounts)
            amounts.reset()
            amounts.write(kept)
        }

        /** The length of each list of a log, when [mark] took it: the number of op kinds, tokens and flags, and of amount bytes. */
        class Mark(val kinds: Int, val tokens: Int, val flags: Int, val amounts: Int)

        private fun idOf(token: String): Int = ids.getOrPut(token) { ids.size }

        companion object {
            /** The number of the native coin in every log. */
            private const val NATIVE_ID = 0
        }
    }
}

/** The kinds of router op a step emits, with the codes of islands/src/router.rs. The ops that take an amount are given one by the step. */
internal enum class RouterOp(val code: Int) {
    /** Puts an amount of the token in the router, which a step pays to the router with a known amount. */
    KEEP(1),

    /** Puts an amount of the token in the router that is not known, such as a swap's output. */
    KEEP_UNKNOWN(2),

    /** Takes all of the token out of the router. */
    TAKE_ALL(3),

    /** Takes an amount of the token out of the router, and no more than the router holds. */
    SPEND(4),

    /** Takes some unknown part of the token out of the router, so only a step that takes all of it takes the rest. */
    SPEND_UNKNOWN(5),

    /** Wraps the native coin the router holds into the token. The flag says the router already holds the token from an earlier step. */
    WRAP_ETH(6),

    /**
     * Takes at most an amount of the token out of the router: a swap the pool may fill in part, so what it does not take may stay. A swap
     * paid in WETH spends the router's ETH this way, flagged: an amount known to be less than the swap's stays shown (#2434).
     */
    SPEND_UP_TO(7),

    /** Takes all of the token out of the router but a part that may stay: a swap of all the router holds, which the pool may fill in part. */
    TAKE_UP_TO_ALL(8),

    /** Leaves a part of the token that may stay, and takes nothing held before: a token that passes between two pools of one swap. */
    MAY_KEEP(9),

    /**
     * Pays an amount of parts in 10^18 of all the router holds of the token, rounded down, as the Universal Router's PAY_PORTION does:
     * a known amount keeps exactly what is not paid (#2459).
     */
    PAY_PORTION(10),
}

/** The number of bytes in a uint256 word. */
private const val UINT256_BYTES = 32

/**
 * This amount as the 32 big-endian bytes the island takes. A negative amount, or one of more than 256 bits, has no such word, so it is refused.
 */
internal fun BigInteger.toUint256(): ByteArray {
    require(signum() >= 0 && bitLength() <= 256) { "$this is not a uint256" }
    // toByteArray puts a sign byte first, so an amount with bit 255 set has 33 bytes, and the first of them is zero.
    val bytes = toByteArray().takeLast(UINT256_BYTES).toByteArray()
    return ByteArray(UINT256_BYTES - bytes.size) + bytes
}

/** The 32-byte words of these amounts, one after another: the form the island takes for a list of amounts (islands/src/router.rs). */
internal fun List<BigInteger>.toUint256Words(): ByteArray {
    val words = ByteArray(size * UINT256_BYTES)
    forEachIndexed { index, amount -> amount.toUint256().copyInto(words, index * UINT256_BYTES) }
    return words
}
