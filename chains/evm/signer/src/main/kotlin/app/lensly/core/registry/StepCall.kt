package app.lensly.core.registry

import app.airvault.abi.DecodedParam
import app.airvault.chains.evm.signer.MULTICALL3_ADDRESS
import app.airvault.core.model.AddressGroups
import app.lensly.core.wallet.toHex
import java.math.BigInteger
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import org.web3j.crypto.Keys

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
 * full address and raw base units, and never as a guessed symbol or decimals. [router] is the set of tokens the router steps may leave
 * in the router and no later step has taken all of ([RouterHeld], FS-660), so the steps of one call share it. The native coin sent with the
 * call counts as held from the start ([keepSent]).
 */
internal class StepCall private constructor(
    val registry: Registry,
    val network: NetworkEntry,
    val contract: String,
    val from: String,
    val sent: BigInteger,
    val caller: String,
    /**
     * The tokens the steps of this call and of the calls inside it may leave in the router. Only this class makes one: a top-level call
     * makes its own, and a call inside it shares it ([inner]), so no code outside this class changes it.
     */
    private val router: RouterHeld,
    /** The ledger the values of the call are registered in, which the steps read (FS-660). A call inside this one shares it. */
    val ledger: StepLedger,
    /** The values of the call's arguments, registered in [ledger]. */
    private val values: List<StepValue>,
) {
    /** A top-level call with arguments [params], which registers them in [ledger] and starts an empty held set of its own. */
    constructor(
        registry: Registry,
        network: NetworkEntry,
        contract: String,
        from: String,
        sent: BigInteger,
        params: List<DecodedParam>,
        caller: String = from,
        ledger: StepLedger = StepLedger(),
    ) : this(registry, network, contract, from, sent, caller, RouterHeld(), ledger, ledger.register(params, topLevel = true))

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

    /** Whether the steps of this call may leave more different tokens in the router than [RouterHeld.SLOTS], so the call is shown as unreadable ([ShownSteps.of]). */
    internal fun routerOverflows(): Boolean = router.overflow

    /** A step that pays an unknown amount of [token] to [recipient]: the flag 0x…02 or the router's own address keeps it in the router. */
    private fun keepInRouter(token: String, recipient: String) {
        if (paid(recipient) == ADDRESS_THIS) router.keep(token)
    }

    /** A step that pays [amount] of [token] to [recipient], such as a wrap of a stated amount: an amount of 0 keeps nothing. */
    private fun keepInRouter(token: String, amount: BigInteger, recipient: String) {
        if (paid(recipient) == ADDRESS_THIS && amount.signum() != 0) router.keep(token)
    }

    /**
     * A step that takes [token] out of the router to [recipient]: [all] of it empties the router of it, and the router itself leaves it
     * there. WETH9 pays the native coin back as WETH ([paidBackAsWeth]).
     */
    private fun takeFromRouter(token: String, recipient: String, all: Boolean) {
        if (paid(recipient) == ADDRESS_THIS) return
        if (all) router.empty(token)
        paidBackAsWeth(token, recipient)
    }

    /**
     * A payment of [token] by the router to [recipient] that comes back to it: WETH9 wraps the native coin it is paid and credits the
     * sender, so the router may then hold WETH.
     */
    private fun paidBackAsWeth(token: String, recipient: String?) {
        if (token == NATIVE_COIN && recipient == WETH_MAINNET) router.keep(WETH_MAINNET)
    }

    /** Each middle token of a multi-hop exact input passes through the router, and a part of it may stay there. */
    private fun middleTokensMayStay(route: Route) {
        for (token in route.tokens.drop(1).dropLast(1)) router.keep(token)
    }

    /**
     * The step of one router command: changes [router] once, and renders its line from the same fields (FS-660
     * property 3). Each branch models the Uniswap source it cites, at the commits pinned in [RouterEffect] (TRUSTED, FS-660 Trusted Base).
     */
    fun apply(effect: RouterEffect): Step.Line = when (effect) {
        /**
         * swap-router-contracts contracts/V3SwapRouter.sol:112-117 and :134-141 (an exact input of CONTRACT_BALANCE, 0 at
         * contracts/libraries/Constants.sol:8, swaps the router's balance and pays from it), :149 and :159 (each hop but the last pays the router, which pays the next pool), :84-85 and :178-179
         * (recipient flags); v3-periphery contracts/base/PeripheryPayments.sol:58-61 (pay() of WETH wraps the router's ETH when it holds
         * enough, whoever the payer is, and leaves the payer's WETH in place; :125, :141, :217 and :231 name the payer). `wrapped` says
         * that may happen: the input is WETH and the router may hold ETH (#2426, #2441). Each middle token of an exact input may stay in
         * part (#2405), and an output paid to the router stays there. An exact output pays pool to pool, so its hops never pass through the
         * router.
         */
        is RouterEffect.SwapRouter02Swap -> {
            val wrapped = effect.tokenIn == WETH_MAINNET && router.holds(NATIVE_COIN)
            if (effect.exactIn) middleTokensMayStay(effect.route)
            keepInRouter(effect.tokenOut, effect.recipient.peekAddress())
            effect.line(this, wrapped)
        }
        /**
         * v3-periphery contracts/base/PeripheryPayments.sol:19-27 and PeripheryPaymentsWithFee.sol:17-34; swap-router-contracts
         * contracts/base/PeripheryPaymentsExtended.sol:11-13 and PeripheryPaymentsWithFeeExtended.sol:15-21 (no recipient: the message
         * sender). All the router's WETH leaves it, whoever the recipient is. The router takes ETH only from WETH9
         * (PeripheryPayments.sol:14-16), so an unwrap to the router itself, or a fee paid to it, reverts unless the router holds no WETH:
         * no ETH stays (#2456). The Universal Router's unwrap differs, as its Payments.sol skips the transfer to itself. ETH paid to WETH9,
         * as the recipient or as the fee recipient, comes back to the router as WETH ([paidBackAsWeth]).
         */
        is RouterEffect.SwapRouter02Unwrap -> {
            router.empty(WETH_MAINNET)
            paidBackAsWeth(NATIVE_COIN, effect.recipient?.peekAddress())
            paidBackAsWeth(NATIVE_COIN, effect.fee?.recipient?.peekAddress())
            effect.line(this)
        }
        /**
         * v3-periphery contracts/base/PeripheryPayments.sol:30-41 and PeripheryPaymentsWithFee.sol:37-54; swap-router-contracts
         * contracts/base/PeripheryPaymentsExtended.sol:21-23 and PeripheryPaymentsWithFeeExtended.sol:24-31 (no recipient: the message
         * sender). All the router's token leaves it, unless the recipient is the router itself. A fee paid to the router itself
         * (PeripheryPaymentsWithFee.sol:50-52) stays in it, an amount the ledger does not state.
         */
        is RouterEffect.SwapRouter02Sweep -> {
            if (effect.recipient?.peekAddress() != contract) router.empty(effect.token.peekAddress())
            if (effect.fee?.recipient?.peekAddress() == contract) router.keep(effect.token.peekAddress())
            effect.line(this)
        }
        /** v3-periphery contracts/base/PeripheryPayments.sol:44-46: all the router's native coin goes to the message sender. */
        is RouterEffect.SwapRouter02Refund -> {
            router.empty(NATIVE_COIN)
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
            // leave the rest in the router (#2368).
            if (effect.exactIn) middleTokensMayStay(effect.route)
            keepInRouter(effect.tokenOut, effect.recipient.peekAddress())
            effect.line(this)
        }
        /**
         * universal-router contracts/base/Dispatcher.sol:156-187 (V1.2 :131-162, 2.1.1 :178-211), :291-299 (V1.2
         * LockAndMsgSender.sol:26-34, 2.1.1 :323-331); contracts/modules/uniswap/v2/V2SwapRouter.sol:52-74 (V1.2 :53-75, 2.1.1 :67-95);
         * Permit2Payments.sol:42-45 (2.1.1 the same) and Payments.sol:25-35 (V1.2 :28-38, 2.1.1 :26-36).
         */
        is RouterEffect.UniversalRouterV2Swap -> {
            // An exact input of ALREADY_PAID (0) makes no payment (V2SwapRouter.sol:61-65, V1.2 :62-66, 2.1.1 :82-86).
            if (effect.exactIn && !effect.alreadyPaid && !effect.payerIsUser.peekBool() && effect.amount.peekWord() == CONTRACT_BALANCE) router.empty(effect.tokenIn)
            keepInRouter(effect.tokenOut, effect.recipient.peekAddress())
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
            takeFromRouter(effect.token.peekAddress(), effect.recipient.peekAddress(), all = true)
            effect.line(this)
        }
        /**
         * universal-router contracts/base/Dispatcher.sol:128-138 (V1.2 :103-113, 2.1.1 :140-150); contracts/modules/Payments.sol:25-35 (V1.2
         * :28-38, 2.1.1 :26-36: CONTRACT_BALANCE pays all the router holds of a token, and a native payment is the amount it states).
         */
        is RouterEffect.UniversalRouterTransfer -> {
            if (effect.allOfToken || effect.value.peekWord() != CONTRACT_BALANCE) {
                takeFromRouter(effect.token.peekAddress(), effect.recipient.peekAddress(), all = effect.allOfToken)
            }
            effect.line(this)
        }
        /**
         * universal-router contracts/base/Dispatcher.sol:139-149 (V1.2 :114-124, 2.1.1 :151-161); contracts/modules/Payments.sol:41-51 (V1.2
         * :59-70, which also reverts on 0 bips, 2.1.1 :42-52): the router pays balance * bips / BPS_DENOMINATOR, rounded down (V2 and 2.1.1
         * through v4-periphery BipsLibrary.calculatePortion), which is the same share as bips * 10^14 parts of PORTION_WHOLE (#2459).
         */
        is RouterEffect.UniversalRouterPayPortion -> {
            takeFromRouter(effect.token.peekAddress(), effect.recipient.peekAddress(), all = effect.bips.peekWord() >= BPS_DENOMINATOR)
            effect.line(this)
        }
        /**
         * universal-router 2.1.1 contracts/base/Dispatcher.sol:162-172; contracts/modules/Payments.sol:58-69: the router pays
         * balance * portion / 1e18, rounded down, so PORTION_WHOLE pays all it holds, and more reverts (#2459).
         */
        is RouterEffect.UniversalRouterPayPortionFullPrecision -> {
            takeFromRouter(effect.token.peekAddress(), effect.recipient.peekAddress(), all = effect.portion.peekWord() >= PORTION_WHOLE)
            effect.line(this)
        }
        /**
         * universal-router contracts/base/Dispatcher.sol:203-211 (V1.2 :171-179, 2.1.1 :228-236); contracts/modules/Payments.sol:73-85 (V1.2
         * :111-123, 2.1.1 :91-103).
         */
        is RouterEffect.UniversalRouterWrapEth -> {
            // The wrap spends the router's ETH: all of it for CONTRACT_BALANCE, and the stated amount otherwise.
            val amount = effect.amount.peekWord()
            if (amount == CONTRACT_BALANCE) {
                router.empty(NATIVE_COIN)
                keepInRouter(WETH_MAINNET, effect.recipient.peekAddress())
            } else {
                keepInRouter(WETH_MAINNET, amount, effect.recipient.peekAddress())
            }
            effect.line(this)
        }
        /**
         * universal-router contracts/base/Dispatcher.sol:212-220 (V1.2 :180-188, 2.1.1 :237-245); contracts/modules/Payments.sol:90-101 (V1.2
         * :128-139, 2.1.1 :108-119).
         */
        is RouterEffect.UniversalRouterUnwrapWeth -> {
            router.empty(WETH_MAINNET)
            keepInRouter(NATIVE_COIN, effect.recipient.peekAddress())
            paidBackAsWeth(NATIVE_COIN, effect.recipient.peekAddress())
            effect.line(this)
        }
        /**
         * universal-router contracts/base/Dispatcher.sol:248-250 (V2 only); v4-periphery src/V4Router.sol:34-49 (the four swaps), which
         * leave deltas in the pool manager and move no coin (#2418), so they change no held token.
         */
        is RouterEffect.V4Swap -> effect.line(this)
        /**
         * v4-periphery src/V4Router.sol:64-67, src/base/DeltaResolver.sol:38-48 and :79-87 (CONTRACT_BALANCE is the router's balance, and
         * OPEN_DELTA, zero, the whole debt), src/base/BaseActionsRouter.sol:71-73 (payer); universal-router
         * contracts/modules/uniswap/v4/V4SwapRouter.sol:14-16 and contracts/modules/Permit2Payments.sol:42-45 (the router pays from its own
         * balance). A native coin comes from the router whoever is named as payer, by `settle{value: amount}`. A settle of all the router holds,
         * paid by the router, takes all of that currency out of it.
         */
        is RouterEffect.V4Settle -> {
            if (!effect.payerIsUser && effect.amount.peekWord() == CONTRACT_BALANCE) router.empty(effect.currency.peekAddress())
            effect.line(this)
        }
        /**
         * v4-periphery src/V4Router.sol:52-57 (the whole debt, at most the maximum, paid by the message sender) and DeltaResolver.sol:38-48:
         * the signer pays an ERC-20, and the router pays a native coin.
         */
        is RouterEffect.V4SettleAll -> effect.line(this)
        /**
         * v4-periphery src/V4Router.sol:68-71, src/base/DeltaResolver.sol:27-30 and :90-96, src/base/BaseActionsRouter.sol:60-69 (recipient
         * flags); v4-core src/PoolManager.sol `take` (the amount is a debt of the router). A take to the router keeps the currency
         * there.
         */
        is RouterEffect.V4Take -> {
            keepInRouter(effect.currency.peekAddress(), effect.recipient.peekAddress())
            effect.line(this)
        }
        /**
         * v4-periphery src/V4Router.sol:72-75, src/base/DeltaResolver.sol:27-30 (a take of 0 returns at once), src/base/BaseActionsRouter.sol:60-69
         * (recipient flags). A portion of 0 bips is 0, so nothing is taken. Any portion reads the whole credit, which reverts on a debt.
         */
        is RouterEffect.V4TakePortion -> {
            if (effect.bips.peekWord().signum() != 0) keepInRouter(effect.currency.peekAddress(), effect.recipient.peekAddress())
            effect.line(this)
        }
    }

    /**
     * The native coin sent with the call is in the router until a step spends or takes it out. A router step calls this first; a call
     * inside another sends none. It adds the native coin the first time and nothing after.
     */
    fun keepSent() {
        if (sentKept) return
        sentKept = true
        // A native amount wider than a uint256 is no amount a call can send, so the call is unreadable.
        require(sent.bitLength() <= UINT256_BYTES * Byte.SIZE_BITS) { "$sent is not a uint256" }
        if (sent.signum() > 0) router.keep(NATIVE_COIN)
    }

    /**
     * The call [call] that the same contract makes, read from a bytes value of this one ([StepValue.call]), sharing what the steps so far
     * left in the router. Its arguments are the values decoded from that bytes value, and it sends no native coin.
     */
    fun inner(call: StepLedger.InnerCall): StepCall =
        StepCall(registry, network, contract, from, BigInteger.ZERO, caller, router, ledger, call.arguments)

    /**
     * [describe], read whole or not at all: when it returns null, the values it registered are rolled back ([StepLedger.nested]), and so
     * is the held set, so it is again exactly as it was before (FS-660 property 3, #2558). A router command that is not read leaves the
     * held set as it was, wherever its first unread action stands.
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
     * The tokens the steps of one top-level call may leave in the router, by name only: no amounts. A step that keeps a token in the
     * router adds it, and a step that takes all of a token out removes it. It decides two things and no warning: a call that may leave
     * more than [SLOTS] different tokens there at once is shown as unreadable ([overflow]), and a SwapRouter02 swap paid in WETH names the
     * router's ETH when the router may hold some ([holds]). It is private to [StepCall], so no code outside the class changes it.
     */
    private class RouterHeld {
        private val tokens = LinkedHashSet<String>()

        /** Whether a step needed room for one more token than [SLOTS]. It stays set, and the call is then unreadable. */
        var overflow = false
            private set

        /** [token] may now be in the router. A token beyond [SLOTS] is not added: it sets [overflow]. */
        fun keep(token: String) {
            if (token in tokens) return
            if (tokens.size == SLOTS) overflow = true else tokens += token
        }

        /** All of [token] leaves the router. */
        fun empty(token: String) {
            tokens -= token
        }

        /** Whether [token] may be in the router. */
        fun holds(token: String): Boolean = token in tokens

        /** What is held now, which [rollBack] puts back. */
        fun mark(): Mark = Mark(tokens.toList(), overflow)

        /** Puts back what was held when [mark] was taken, and the overflow flag as it was then. */
        fun rollBack(mark: Mark) {
            tokens.clear()
            tokens += mark.tokens
            overflow = mark.overflow
        }

        /** The tokens held and the overflow flag when [mark] took them. */
        class Mark(val tokens: List<String>, val overflow: Boolean)

        companion object {
            /** The most different tokens the steps of a call may leave in the router at once. */
            const val SLOTS = 8
        }
    }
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

/** The 32-byte words of these amounts, one after another: the form the island takes for a list of amounts (islands/src/batch_sum.rs). */
internal fun List<BigInteger>.toUint256Words(): ByteArray {
    val words = ByteArray(size * UINT256_BYTES)
    forEachIndexed { index, amount -> amount.toUint256().copyInto(words, index * UINT256_BYTES) }
    return words
}
