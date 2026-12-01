package app.lensly.core.registry

import app.airvault.abi.DecodedParam
import app.airvault.chains.evm.signer.MULTICALL3_ADDRESS
import app.airvault.core.islands.Islands
import app.airvault.core.model.AddressGroups
import app.lensly.core.wallet.toHex
import java.io.ByteArrayOutputStream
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

private val UNTIL: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC)
// The last second UNTIL can write, LocalDateTime.MAX in UTC: 31 Dec +999999999, 23:59:59 UTC. Instant.MAX is a year later, and the formatter
// throws for every second in between (#2084, as #2083 and #2085 fixed for dateText).
private val LAST_DATE_SECOND: BigInteger = BigInteger.valueOf(LocalDateTime.MAX.toEpochSecond(ZoneOffset.UTC))

/** The wrapped native coin on Ethereum mainnet, the only network the Uniswap routers are approved on. */
internal const val WETH_MAINNET = "0xc02aaa39b223fe8d0a0e5c4f27ead9083c756cc2"

/** [address] for a sentence: its EIP-55 checksum as the first two and last two groups of 4, as the summary shows it. The full value is under Details. */
internal fun shortAddress(address: String): String = AddressGroups.ends(Keys.toChecksumAddress(address))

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
 * [seconds] since the epoch, as a UTC date and time such as 2026-11-29 00:27 UTC, or the raw number when it is outside the dates a clock holds.
 * It is not truncated to a Long first, which would show a different date.
 */
internal fun untilText(seconds: BigInteger): String =
    if (seconds.signum() < 0 || seconds > LAST_DATE_SECOND) "$seconds (not a date)"
    else UNTIL.format(Instant.ofEpochSecond(seconds.toLong()))

/** [decimal] with a comma between each group of three digits of its whole part, such as 1,234,567.5. */
internal fun groupDigits(decimal: String): String {
    val whole = decimal.substringBefore('.').reversed().chunked(3).joinToString(",").reversed()
    val fraction = decimal.substringAfter('.', "")
    return if (fraction.isEmpty()) whole else "$whole.$fraction"
}

/** [bips] basis points as a percentage, such as 0.5% for 50. */
internal fun percentOf(bips: BigInteger): String = Amounts.format(bips, 2) + "%"

/** The bytes of a Uniswap v3 path or the like, read as the address at [at]. */
internal fun ByteArray.addressAt(at: Int): String = "0x" + copyOfRange(at, at + ADDRESS_BYTES).toHex()

/**
 * One approved call a step describes: its contract, the signing address, the native amount it sends, its decoded arguments, and its
 * network. [caller] is the address the contract sees as its message sender: the signer, or the batch contract that calls it inside a
 * batch. A router flag for the message sender means [caller], so inside a batch it is not the signer. Addresses are lowercase. The names and amounts a step shows come from [registry], so a token it does not know is shown as its
 * short address and raw base units, and never as a guessed symbol or decimals. [router] is what the router steps leave in the router and no later
 * step has taken out, as the island's ops record it (FS-660), so the steps of one call share it. The native coin sent with the call counts as held from the start. A token's value is the amount known to be there (a wrap of a stated
 * amount), which a later spend of that amount takes out, or unknown when the amount is not known (a swap output), which only a step that
 * takes everything takes out.
 */
internal class StepCall(
    val registry: Registry,
    val network: NetworkEntry,
    val contract: String,
    val from: String,
    val sent: BigInteger,
    params: List<DecodedParam>,
    val caller: String = from,
    /** The router ops of this call and of the calls inside it, which the island replays (FS-660). A call inside this one shares it. */
    private val router: RouterLog = RouterLog(),
    /** The ledger the values of [params] are registered in, which the steps read (FS-660). A call inside this one shares it. */
    val ledger: StepLedger = StepLedger(),
    /** The call inside a bytes value of the outer call that this call is ([inner]), whose arguments are already in [ledger], or null. */
    innerCall: StepLedger.InnerCall? = null,
) {
    /** The values of [params], registered in [ledger] when the call is built, or the arguments of [innerCall]. */
    private val values: List<StepValue> = innerCall?.arguments ?: ledger.register(params, topLevel = true)

    val chainId: Long get() = network.chainId

    /** The wrapped native coin's symbol, such as WETH on Ethereum: W and the native symbol. */
    val wrappedSymbol: String get() = "W${network.nativeSymbol}"

    /** The argument at [index], read with a `peek` accessor for a decision and shown by [Step.Line.Builder.shown]. */
    fun arg(index: Int): StepValue = values[index]

    @Suppress("DEPRECATION")
    @Deprecated(MARKS)
    fun uint(index: Int): BigInteger = values[index].word()

    @Suppress("DEPRECATION")
    @Deprecated(MARKS)
    fun address(index: Int): String = values[index].address()

    @Suppress("DEPRECATION")
    @Deprecated(MARKS)
    fun bool(index: Int): Boolean = values[index].bool()

    @Suppress("DEPRECATION")
    @Deprecated(MARKS)
    fun bytes(index: Int): ByteArray = values[index].bytes()

    fun items(index: Int): List<StepValue> = values[index].items()

    /** Leaves the value at [index] unshown, for [exemption]: the steps do not read it, and its reason says why that is right. */
    fun exempt(index: Int, exemption: Exemption) = values[index].exempt(exemption)

    /** Leaves the values at [indices] unshown under the one [exemption], so they share one caution row. */
    fun exempt(indices: IntRange, exemption: Exemption) = indices.forEach { values[it].exempt(exemption) }

    /** The name of [token]: the native symbol for the zero address, the registered symbol, or the short address when unregistered. */
    fun symbolOf(token: String): String = if (token == NATIVE_COIN) {
        network.nativeSymbol
    } else {
        registry.token(chainId, token)?.symbol ?: shortAddress(token)
    }

    /** [raw] as a quantity of [token] in its decimals. A token whose decimals are unknown shows the raw integer in base units. */
    fun quantity(raw: BigInteger, token: String): String {
        val decimals = decimalsOf(token) ?: return "$raw base units"
        return groupDigits(Amounts.format(raw, decimals))
    }

    /** [raw] of [token] with its name, such as 1,234.5 USDC, or the raw integer and short address of an unregistered token. */
    fun amount(raw: BigInteger, token: String): String = if (decimalsOf(token) == null) {
        "$raw base units of ${shortAddress(token)}"
    } else {
        "${quantity(raw, token)} ${symbolOf(token)}"
    }

    /** [raw] of the native coin, such as 0.5 ETH. */
    fun nativeAmount(raw: BigInteger): String = "${groupDigits(Amounts.format(raw, network.nativeDecimals))} ${network.nativeSymbol}"

    /** [raw] of the wrapped native coin, which has the native coin's decimals, such as 0.5 WETH. */
    fun wrappedAmount(raw: BigInteger): String = "${groupDigits(Amounts.format(raw, network.nativeDecimals))} $wrappedSymbol"

    /** "you" for the signing address, the name of the batch that calls the contract ([callerName]), and the short address of any other. */
    fun who(address: String): String = when (address) {
        from -> "you"
        caller -> callerName
        else -> shortAddress(address)
    }

    /** What the contract's message sender is in words: "you" for the signer, and [batchName] for the batch contract that calls it. */
    val callerName: String get() = if (caller == from) "you" else batchName(caller)

    /** [callerName] as a possessive before a noun: "your" for the signer, and "Multicall3's" or "<short address>'s" for the batch. */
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

    /** The account a step that names [recipient] pays, as [paying] reads it, or null when it keeps the tokens in the router. */
    fun payee(recipient: String): String? = paid(recipient).takeIf { it != ADDRESS_THIS }

    /** How a step names [recipient]: "you", "the router" for the flag 0x…02, the batch ([callerName]), or the short address of another. */
    fun recipientName(recipient: String): String = paid(recipient).let { if (it == ADDRESS_THIS) "the router" else who(it) }

    /** What a swap says about where its output goes, or null when it goes to the signer: "kept in the router", or "sent to <name>". */
    fun destination(recipient: String): String? = when (val address = paid(recipient)) {
        from -> null
        ADDRESS_THIS -> "kept in the router"
        else -> "sent to ${recipientName(address)}"
    }

    /** Whether a step has left a token in the router that no later step has taken out, where anyone can take it. */
    val leavesInRouter: Boolean get() = (router.report(NATIVE_COIN) and RouterLog.LEFTOVER) != 0

    /** The router report of this call's log for [token] and [amount], as [RouterLog.report] answers it. [ShownSteps.of] reads the leftover with it. */
    internal fun routerReport(token: String = NATIVE_COIN, amount: BigInteger = BigInteger.ZERO): Int = router.report(token, amount)

    /** A step that pays an unknown amount of [token] to [recipient]: the flag 0x…02 or the router's own address keeps it in the router. */
    private fun keepInRouter(token: String, recipient: String) {
        if (paid(recipient) == ADDRESS_THIS) router.append(RouterOp.KEEP_UNKNOWN, token)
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

    /** A step that spends or unwraps all [token] the router holds, so none is left. */
    private fun emptyRouterOf(token: String) {
        router.append(RouterOp.TAKE_ALL, token)
    }

    /** A step that spends [amount] of [token] from the router: it takes out the amount a wrap left there, and no more than that. */
    private fun spendFromRouter(token: String, amount: BigInteger) {
        router.append(RouterOp.SPEND, token, amount = amount)
    }

    /** A step that spends [amount] of [token] only if the router is known to hold at least that much, as a swap paid in WETH spends ETH. */
    private fun spendFromRouterIfHeld(token: String, amount: BigInteger) {
        router.append(RouterOp.SPEND_IF_HELD, token, amount = amount)
    }

    /** A step that spends some unknown part of the [token] the router holds, so only a step that takes all of it takes the rest out. */
    private fun spendUnknownFromRouter(token: String) {
        router.append(RouterOp.SPEND_UNKNOWN, token)
    }

    /**
     * A swap pays WETH from the router: when the router holds ETH, pay() wraps some of that ETH instead, how much is not known, and leaves
     * the WETH where it is. [strands] says the router holds WETH from an earlier hop, which is not known to be held otherwise. Returns
     * whether the router holds ETH, so the swap is read this way.
     */
    private fun wrapEthInstead(token: String, strands: Boolean): Boolean {
        val present = (router.report(NATIVE_COIN) and RouterLog.PRESENT) != 0
        router.append(RouterOp.WRAP_ETH, token, flag = strands)
        return present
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
         * enough, and leaves the router's WETH in place).
         */
        is RouterEffect.SwapRouter02Swap -> {
            // pay() wraps the router's ETH instead of its WETH, so with ETH held an exact input of zero on WETH keeps the WETH in the router.
            val wrapped = effect.allIn && effect.tokenIn == WETH_MAINNET && wrapEthInstead(effect.tokenIn, strands = false)
            if (effect.allIn && !wrapped) emptyRouterOf(effect.tokenIn)
            // A swap paid in WETH wraps the ETH the router holds first, when it holds enough: an exact input spends that much ETH, and an
            // exact output spends some of it, how much is not known.
            if (effect.tokenIn == WETH_MAINNET && !wrapped) {
                if (effect.exactIn) spendFromRouterIfHeld(NATIVE_COIN, effect.amount.peekWord()) else spendUnknownFromRouter(NATIVE_COIN)
            }
            // The same for a WETH hop between two pools of an exact input: its WETH is left in the router when ETH is wrapped for the next
            // pool instead. An exact output pays pool to pool, so its hops never pass through the router.
            if (effect.exactIn && WETH_MAINNET in effect.route.tokens.drop(1).dropLast(1)) wrapEthInstead(WETH_MAINNET, strands = true)
            keepInRouter(effect.tokenOut, effect.recipient.peekAddress())
            effect.line(this)
        }
        /**
         * v3-periphery contracts/base/PeripheryPayments.sol:19-27 and PeripheryPaymentsWithFee.sol:17-34; swap-router-contracts
         * contracts/base/PeripheryPaymentsExtended.sol:11-13 and PeripheryPaymentsWithFeeExtended.sol:15-21 (no recipient: the message
         * sender). All the router's WETH leaves it, unless the recipient is the router itself.
         */
        is RouterEffect.SwapRouter02Unwrap -> {
            if (effect.recipient?.peekAddress() != contract) emptyRouterOf(WETH_MAINNET)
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
         * universal-router contracts/base/Dispatcher.sol:58-89 (V1.2 :44-75: the payer is the router unless payerIsUser), :291-299
         * (V1.2 contracts/base/LockAndMsgSender.sol:26-34: recipient flags); contracts/modules/uniswap/v3/V3SwapRouter.sol:71-111 (V1.2
         * :76-116: an exact input of CONTRACT_BALANCE swaps the router's balance); contracts/modules/Permit2Payments.sol:42-45 and
         * contracts/modules/Payments.sol:25-35 (V1.2 :28-38: the router pays from its own balance).
         */
        is RouterEffect.UniversalRouterV3Swap -> {
            if (effect.exactIn && !effect.payerIsUser.peekBool()) spendOrEmpty(effect.tokenIn, effect.amount.peekWord())
            keepInRouter(effect.tokenOut, effect.recipient.peekAddress())
            effect.line(this)
        }
        /**
         * universal-router contracts/base/Dispatcher.sol:156-187 (V1.2 :131-162), :291-299 (V1.2 LockAndMsgSender.sol:26-34);
         * contracts/modules/uniswap/v2/V2SwapRouter.sol:52-74 (V1.2 :53-75); Permit2Payments.sol:42-45 and Payments.sol:25-35 (V1.2 :28-38).
         */
        is RouterEffect.UniversalRouterV2Swap -> {
            if (effect.exactIn && !effect.payerIsUser.peekBool()) spendOrEmpty(effect.tokenIn, effect.amount.peekWord())
            keepInRouter(effect.tokenOut, effect.recipient.peekAddress())
            effect.line(this)
        }
        /**
         * universal-router contracts/base/Dispatcher.sol:90-100 (V1.2 :76-86), :291-299 (V1.2 LockAndMsgSender.sol:26-34);
         * contracts/modules/Permit2Payments.sol:20-22 (V1.2 :21-23): the stated amount moves to the mapped recipient.
         */
        is RouterEffect.UniversalRouterPermit2Transfer -> {
            keepInRouter(effect.token.peekAddress(), effect.amount.peekWord(), effect.recipient.peekAddress())
            effect.line(this)
        }
        /**
         * universal-router contracts/base/Dispatcher.sol:221-228 (V1.2 :189-192); contracts/modules/Permit2Payments.sol:27-35 (V1.2
         * :27-35): Permit2 moves each detail to its recipient as given, so only the router's own address keeps it there.
         */
        is RouterEffect.UniversalRouterPermit2TransferBatchItem -> {
            if (effect.to.peekAddress() == contract) keepInRouter(effect.token.peekAddress(), effect.amount.peekWord(), contract)
            effect.line(this)
        }
        /** universal-router contracts/base/Dispatcher.sol:117-127 (V1.2 :92-102); contracts/modules/Payments.sol:57-68 (V1.2 :76-87). */
        is RouterEffect.UniversalRouterSweep -> {
            takeFromRouter(effect.token.peekAddress(), effect.recipient.peekAddress())
            effect.line(this)
        }
        /**
         * universal-router contracts/base/Dispatcher.sol:128-138 (V1.2 :103-113); contracts/modules/Payments.sol:25-35 (V1.2 :28-38:
         * CONTRACT_BALANCE pays all the router holds of a token, and a native payment is the amount it states).
         */
        is RouterEffect.UniversalRouterTransfer -> {
            if (effect.allOfToken || effect.value.peekWord() != CONTRACT_BALANCE) {
                takeFromRouter(effect.token.peekAddress(), effect.recipient.peekAddress(), effect.value.peekWord().takeIf { !effect.allOfToken })
            }
            effect.line(this)
        }
        /**
         * universal-router contracts/base/Dispatcher.sol:139-149 (V1.2 :114-124); contracts/modules/Payments.sol:41-51 (V1.2 :59-70,
         * which also reverts on 0 bips): BPS_DENOMINATOR bips pays all the router holds, and more reverts.
         */
        is RouterEffect.UniversalRouterPayPortion -> {
            if (effect.bips.peekWord() >= BPS_DENOMINATOR) takeFromRouter(effect.token.peekAddress(), effect.recipient.peekAddress())
            effect.line(this)
        }
        /** universal-router contracts/base/Dispatcher.sol:203-211 (V1.2 :171-179); contracts/modules/Payments.sol:73-85 (V1.2 :111-123). */
        is RouterEffect.UniversalRouterWrapEth -> {
            // The wrap spends the router's ETH: all of it for CONTRACT_BALANCE, and the stated amount otherwise.
            val amount = effect.amount.peekWord()
            if (amount == CONTRACT_BALANCE) {
                emptyRouterOf(NATIVE_COIN)
                keepInRouter(WETH_MAINNET, effect.recipient.peekAddress())
            } else {
                spendFromRouter(NATIVE_COIN, amount)
                keepInRouter(WETH_MAINNET, amount, effect.recipient.peekAddress())
            }
            effect.line(this)
        }
        /** universal-router contracts/base/Dispatcher.sol:212-220 (V1.2 :180-188); contracts/modules/Payments.sol:90-101 (V1.2 :128-139). */
        is RouterEffect.UniversalRouterUnwrapWeth -> {
            emptyRouterOf(WETH_MAINNET)
            keepInRouter(NATIVE_COIN, effect.recipient.peekAddress())
            effect.line(this)
        }
        /**
         * universal-router contracts/base/Dispatcher.sol:248-250 (V2 only); v4-periphery src/V4Router.sol:34-49 (the four swaps) and
         * src/base/DeltaResolver.sol:38-48 (a native currency is settled from the router's own balance).
         */
        is RouterEffect.V4Swap -> {
            // A native input is paid from the ETH the router holds: an exact input spends its amount, and any other swap spends some of it.
            if (effect.tokenIn == NATIVE_COIN) {
                val amount = effect.amount.peekWord()
                if (effect.exactIn && amount.signum() != 0) spendFromRouter(NATIVE_COIN, amount) else spendUnknownFromRouter(NATIVE_COIN)
            }
            effect.line(this)
        }
        /**
         * v4-periphery src/V4Router.sol:64-67, src/base/DeltaResolver.sol:38-48 and :79-87 (CONTRACT_BALANCE is the router's balance),
         * src/base/BaseActionsRouter.sol:71-73 (payer); universal-router contracts/modules/uniswap/v4/V4SwapRouter.sol:14-16 and
         * contracts/modules/Permit2Payments.sol:42-45 (the router pays from its own balance).
         */
        is RouterEffect.V4Settle -> {
            // A native coin comes from the router whoever is named as payer. The swap that owes it has already spent its stated amount.
            val currency = effect.currency.peekAddress()
            val amount = effect.amount.peekWord()
            if (currency == NATIVE_COIN) {
                if (amount == CONTRACT_BALANCE) emptyRouterOf(currency)
            } else if (!effect.payerIsUser) {
                spendOrEmpty(currency, amount)
            }
            effect.line(this)
        }
        /** v4-periphery src/V4Router.sol:68-71, src/base/DeltaResolver.sol:27-30 and :90-96, src/base/BaseActionsRouter.sol:60-69 (recipient flags). */
        is RouterEffect.V4Take -> {
            keepInRouter(effect.currency.peekAddress(), effect.recipient.peekAddress())
            effect.line(this)
        }
        /** v4-periphery src/V4Router.sol:72-75, src/base/DeltaResolver.sol:27-30, src/base/BaseActionsRouter.sol:60-69 (recipient flags). */
        is RouterEffect.V4TakePortion -> {
            keepInRouter(effect.currency.peekAddress(), effect.recipient.peekAddress())
            effect.line(this)
        }
    }

    /** Spends all [token] the router holds for [CONTRACT_BALANCE], and [amount] of it otherwise. */
    private fun spendOrEmpty(token: String, amount: BigInteger) {
        if (amount == CONTRACT_BALANCE) emptyRouterOf(token) else spendFromRouter(token, amount)
    }

    /** The native coin sent with the call is in the router until a step spends or takes it out. A router step calls this first; a call inside another sends none. */
    fun keepSent() {
        if (sent.signum() > 0) router.append(RouterOp.KEEP, NATIVE_COIN, amount = sent)
    }

    /**
     * The call [call] that the same contract makes, read from a bytes value of this one ([StepValue.call]), sharing what the steps so far
     * left in the router. Its arguments are the values decoded from that bytes value.
     */
    fun inner(call: StepLedger.InnerCall): StepCall =
        StepCall(registry, network, contract, from, BigInteger.ZERO, emptyList(), caller, router, ledger, call)

    /**
     * The step of one action, shown as [sentence], that pays [recipient], as [what] reads in "This <what> <address>, not you". A recipient
     * that is not the signer and not the router earns the warning and its full address as a row, so it gets the grouping, its names and the
     * lookalike check.
     */
    fun paying(sentence: String, what: String, recipient: String): Step.Line =
        if (paid(recipient) == ADDRESS_THIS) line { text(sentence) } else payingAddress(sentence, what, paid(recipient))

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

    /** [paying] for an [account] the router takes as it is, with no flag mapped. */
    fun payingAddress(sentence: String, what: String, account: String): Step.Line = line {
        text(sentence)
        if (account != from) {
            notYou(from, what, account).forEach { warning(it) }
            addressRow(account)
        }
    }

    private fun decimalsOf(token: String): Int? = if (token == NATIVE_COIN) {
        network.nativeDecimals
    } else {
        registry.token(chainId, token)?.decimals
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

    /** Takes an amount of the token out of the router only when the router is known to hold at least that much. */
    SPEND_IF_HELD(5),

    /** Takes some unknown part of the token out of the router, so only a step that takes all of it takes the rest. */
    SPEND_UNKNOWN(6),

    /** Wraps the native coin the router holds into the token. The flag says the router already holds the token from an earlier step. */
    WRAP_ETH(7),
}

/**
 * The router ops of one top-level call, in describe order, which the island replays to count each amount once (FS-660 POST-5 and
 * POST-6). Kotlin chooses the ops; the island decides what each one does to the amounts. A token is numbered when it first appears, and
 * the native coin is always number [NATIVE_ID]. An amount travels as 32 big-endian bytes, so one wider than 256 bits is refused when it is
 * appended, and the steps show the call as unreadable.
 */
internal class RouterLog {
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

    /** The bits of the report for [queryToken] and [queryAmount], named by the constants of this class (islands/src/router.rs). */
    fun report(queryToken: String, queryAmount: BigInteger = BigInteger.ZERO): Int = Islands.routerReport(
        NATIVE_ID,
        kinds.toIntArray(),
        tokens.toIntArray(),
        flags.toIntArray(),
        amounts.toByteArray(),
        idOf(queryToken),
        queryAmount.toUint256(),
    )

    private fun idOf(token: String): Int = ids.getOrPut(token) { ids.size }

    companion object {
        /** Bit 0 of [report]: the query token has an entry in the router. */
        const val PRESENT = 1

        /** Bit 1 of [report]: the query token is held as a known amount that is at least the query amount. */
        const val KNOWN_AT_LEAST = 2

        /** Bit 2 of [report]: some entry is left in the router. */
        const val LEFTOVER = 4

        /** Bit 3 of [report]: the log needs more distinct tokens than the island holds, or a sum does not fit in 320 bits. */
        const val OVERFLOW = 8

        /** Bit 4 of [report]: the log is malformed. */
        const val MALFORMED = 16

        /** The number of the native coin in every log. */
        private const val NATIVE_ID = 0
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

/** The 32-byte words of these amounts, one after another: the form the island takes for a list of amounts (islands/src/router.rs). */
internal fun List<BigInteger>.toUint256Words(): ByteArray {
    val words = ByteArray(size * UINT256_BYTES)
    forEachIndexed { index, amount -> amount.toUint256().copyInto(words, index * UINT256_BYTES) }
    return words
}
