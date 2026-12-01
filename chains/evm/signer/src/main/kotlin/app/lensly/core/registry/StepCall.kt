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
 * short address and raw base units, and never as a guessed symbol or decimals. [held] is the tokens a router step has left in the router and
 * no later step has taken out, so the steps of one call share it. The native coin sent with the call counts as held from the start. A token's value is the amount known to be there (a wrap of a stated
 * amount), which a later spend of that amount takes out, or null when the amount is not known (a swap output), which only a step that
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
    private val held: MutableMap<String, BigInteger?> = LinkedHashMap(),
    /** The ledger the values of [params] are registered in, which the steps read (FS-660). A call inside this one shares it. */
    val ledger: StepLedger = StepLedger(),
) {
    /** The values of [params], registered in [ledger] when the call is built. */
    private val values: List<StepValue> = ledger.register(params, topLevel = true)

    init {
        // The native coin sent with the call is in the router until a step spends or takes it out. A call inside it sends none.
        if (sent.signum() > 0) held[NATIVE_COIN] = sent
    }

    val chainId: Long get() = network.chainId

    /** The wrapped native coin's symbol, such as WETH on Ethereum: W and the native symbol. */
    val wrappedSymbol: String get() = "W${network.nativeSymbol}"

    fun uint(index: Int): BigInteger = values[index].word()

    fun address(index: Int): String = values[index].address()

    fun bool(index: Int): Boolean = values[index].bool()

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

    /** How a step names [recipient]: "you", "the router" for the flag 0x…02, the batch ([callerName]), or the short address of another. */
    fun recipientName(recipient: String): String = paid(recipient).let { if (it == ADDRESS_THIS) "the router" else who(it) }

    /** What a swap says about where its output goes, or null when it goes to the signer: "kept in the router", or "sent to <name>". */
    fun destination(recipient: String): String? = when (val address = paid(recipient)) {
        from -> null
        ADDRESS_THIS -> "kept in the router"
        else -> "sent to ${recipientName(address)}"
    }

    /** Whether a step has left a token in the router that no later step has taken out, where anyone can take it. */
    val leavesInRouter: Boolean get() = held.isNotEmpty()

    /** A step that pays an unknown amount of [token] to [recipient]: the flag 0x…02 or the router's own address keeps it in the router. */
    fun keepInRouter(token: String, recipient: String) {
        if (paid(recipient) == ADDRESS_THIS) held[token] = null
    }

    /** A step that pays [amount] of [token] to [recipient], such as a wrap of a stated amount: it adds to any amount of [token] already known there. */
    fun keepInRouter(token: String, amount: BigInteger, recipient: String) {
        if (paid(recipient) != ADDRESS_THIS || amount.signum() == 0) return
        val known = held[token]
        if (!held.containsKey(token)) held[token] = amount else if (known != null) held[token] = known + amount
    }

    /** A step that takes all [token], or only [amount] of it, out of the router to [recipient]: the router itself leaves it there. */
    fun takeFromRouter(token: String, recipient: String, amount: BigInteger? = null) {
        if (paid(recipient) == ADDRESS_THIS) return
        if (amount == null) emptyRouterOf(token) else spendFromRouter(token, amount)
    }

    /** A step that spends or unwraps all [token] the router holds, so none is left. */
    fun emptyRouterOf(token: String) {
        held -= token
    }

    /** A step that spends [amount] of [token] from the router: it takes out the amount a wrap left there, and no more than that. */
    fun spendFromRouter(token: String, amount: BigInteger) {
        val known = held[token] ?: return
        if (amount >= known) held -= token else held[token] = known - amount
    }

    /** A step that spends [amount] of [token] only if the router is known to hold at least that much, as a swap paid in WETH spends ETH. */
    fun spendFromRouterIfHeld(token: String, amount: BigInteger) {
        val known = held[token] ?: return
        if (known >= amount) spendFromRouter(token, amount)
    }

    /** A step that spends some unknown part of the [token] the router holds, so only a step that takes all of it takes the rest out. */
    fun spendUnknownFromRouter(token: String) {
        if (held.containsKey(token)) held[token] = null
    }

    /**
     * A swap pays WETH from the router: when the router holds ETH, pay() wraps some of that ETH instead, how much is not known, and leaves
     * the WETH where it is. [strands] says the router holds WETH from an earlier hop, which is not known to be held otherwise. Returns
     * whether the router holds ETH, so the swap is read this way.
     */
    fun wrapEthInstead(token: String, strands: Boolean): Boolean {
        if (!held.containsKey(NATIVE_COIN)) return false
        held[NATIVE_COIN] = null
        if (strands || held.containsKey(token)) held[token] = null
        return true
    }

    /** The same call with its steps' leftover check made: [CallSteps.leavesInRouter] says what the router still holds at the end. */
    fun checked(steps: CallSteps): CallSteps = steps.copy(leavesInRouter = leavesInRouter)

    /** A call the same contract makes with [params], sharing what the steps so far left in the router. */
    fun inner(params: List<DecodedParam>): StepCall = StepCall(registry, network, contract, from, BigInteger.ZERO, params, caller, held, ledger)

    /**
     * The steps of one line that pays [recipient], as [what] reads in "This <what> <address>, not you". A recipient that is not the signer
     * and not the router earns the warning and its full address as a row, so it gets the grouping, its names and the lookalike check.
     */
    fun paying(line: String, what: String, recipient: String): CallSteps =
        if (paid(recipient) == ADDRESS_THIS) CallSteps(listOf(line), emptyList()) else payingAddress(line, what, paid(recipient))

    /**
     * The steps [lines] of a call that pays or credits other accounts. Each of [others] is an action and the account it reaches, as
     * [notYou] reads them, and an account that is not the signer earns its warning after [warnings]. Inside a batch those accounts are also
     * address rows, which makes the review warn of them as a DANGER; outside a batch the steps are the lines and warnings alone.
     */
    fun steps(lines: List<String>, vararg others: Pair<String, String>, warnings: List<String> = emptyList()): CallSteps {
        val paid = others.filter { it.second != from }
        val rows = if (caller == from) emptyList() else paid.map { it.second }.distinct()
        return CallSteps(lines, warnings + paid.flatMap { (what, address) -> notYou(from, what, address) }, rows)
    }

    /** [paying] for an [address] the router takes as it is, with no flag mapped. */
    fun payingAddress(line: String, what: String, address: String): CallSteps {
        val other = address != from
        return CallSteps(listOf(line), if (other) notYou(from, what, address) else emptyList(), if (other) listOf(address) else emptyList())
    }

    private fun decimalsOf(token: String): Int? = if (token == NATIVE_COIN) {
        network.nativeDecimals
    } else {
        registry.token(chainId, token)?.decimals
    }
}
