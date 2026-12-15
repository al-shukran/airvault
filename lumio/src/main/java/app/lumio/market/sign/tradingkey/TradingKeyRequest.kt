package app.lumio.market.sign.tradingkey

import app.airvault.chains.evm.signer.MulticallShape
import app.airvault.chains.evm.signer.TypedData
import app.airvault.chains.evm.signer.TypedDataParser
import app.airvault.chains.evm.signer.TypedValue
import app.airvault.chains.evm.signer.multicallOf
import app.lensly.core.registry.Grant
import app.lensly.core.registry.OffChainDomain
import app.lensly.core.registry.offChainDomainOf
import org.web3j.crypto.Keys

/** What a site asks to have signed, as the bytes the request for Lensly carries. */
sealed interface SignPayload {
    /** The EIP-712 JSON document of a typed data request. */
    class Typed(val document: ByteArray) : SignPayload

    /** The bytes of a personal message. */
    class Message(val bytes: ByteArray) : SignPayload

    /** The calldata of a transaction. */
    class Transaction(val data: ByteArray) : SignPayload
}

/**
 * A kind of trading-key approval or derivation request. [domain] is the listed app whose key this kind is, and null for a kind that no site may
 * ask for: its key is derived from the signature, or the request names no product Lumio knows.
 */
enum class TradingKeyKind(val domain: String?) {
    HYPERLIQUID_AGENT("app.hyperliquid.xyz"),
    ASTER_AGENT("www.asterdex.com"),
    LIGHTER_API_KEY("app.lighter.xyz"),
    GMX_SUBACCOUNT("app.gmx.io"),
    GAINS_DELEGATE("gains.trade"),
    UNKNOWN_AGENT(null),
    DYDX_DERIVATION(null),
}

/** What the bytes of a sign request show about a trading key. */
sealed interface TradingKeyReading {
    /** No recorded kind: a normal sign request. */
    data object None : TradingKeyReading

    /** A typed data document that cannot be read, so nothing can be said about it. */
    data object Unreadable : TradingKeyReading

    /**
     * A recorded kind. [key] is the address or public key that gets the power, and null when the bytes name none that can be read.
     * [canWithdraw] is true when the bytes do not show that a key with a withdrawal switch has it off.
     */
    data class Found(val kind: TradingKeyKind, val key: String?, val canWithdraw: Boolean = false) : TradingKeyReading

    companion object {
        fun of(payload: SignPayload): TradingKeyReading = when (payload) {
            is SignPayload.Typed -> (TypedDataParser.parse(payload.document) as? TypedDataParser.Result.Ok)?.let { typed(it.data) } ?: Unreadable
            is SignPayload.Message -> message(payload.bytes.toString(Charsets.UTF_8))
            is SignPayload.Transaction -> transaction(payload.data)
        }
    }
}

private fun typed(data: TypedData): TradingKeyReading {
    val fields = data.message.fields
    val domainName = (data.domain.fields["name"] as? TypedValue.TextValue)?.value
    // dYdX: the dYdX Chain keys are derived from the signature over this payload. github.com/dydxprotocol/v4-web, src/constants/wallets.ts,
    // getSignTypedData, and v4-documentation, integration-onboarding.mdx.
    if (data.primaryType == "dYdX" || domainName == "dYdX Chain") return found(TradingKeyKind.DYDX_DERIVATION, null)
    val domain = offChainDomainOf(data.domain)
    if (domainName == "AsterSignTransaction") aster(data, domain)?.let { return it }
    return when (data.primaryType.substringAfterLast(':')) {
        "ApproveAgent", "UpdateAgent" -> {
            // Only Hyperliquid's own type on its user-signed domains is its agent approval. Every other ApproveAgent or UpdateAgent is of no known product.
            val known = domain?.isAgentApproval(data.primaryType, data.message) == true
            found(if (known) TradingKeyKind.HYPERLIQUID_AGENT else TradingKeyKind.UNKNOWN_AGENT, addressOf(fields["agentAddress"]))
        }
        "SubaccountApproval" -> gmx(domainName, fields)
        else -> TradingKeyReading.None
    }
}

/**
 * The agent approval of an AsterDex domain, or null for another message on it. The typed form is that of github.com/asterdex/api-docs,
 * demo/aster-code.py, which writes each member with a capital; the msg form is read by [asterMessage]. An approval on a domain or of a type that
 * the registry does not record is of no known product.
 */
private fun aster(data: TypedData, domain: OffChainDomain?): TradingKeyReading? {
    val fields = data.message.fields
    return when (data.primaryType) {
        "ApproveAgent", "UpdateAgent" -> {
            val kind = if (domain?.grantTypes?.get(data.primaryType) == Grant.AGENT) TradingKeyKind.ASTER_AGENT else TradingKeyKind.UNKNOWN_AGENT
            val canWithdraw = (fields["CanWithdraw"] as? TypedValue.FlagValue)?.value != false
            TradingKeyReading.Found(kind, addressOf(fields["AgentAddress"]), canWithdraw)
        }
        "Message" -> {
            val msg = (fields["msg"] as? TypedValue.TextValue)?.value
            // A parameter name, not a value: a name chosen by a user may hold the word.
            val namesAgent = msg?.split('&')?.any { it.substringBefore('=').contains("agentAddress", ignoreCase = true) } == true
            if (!namesAgent && domain?.isAgentApproval(data.primaryType, data.message) != true) return null
            asterMessage(msg).let { if (domain == null) it.copy(kind = TradingKeyKind.UNKNOWN_AGENT) else it }
        }
        else -> null
    }
}

/**
 * GMX one-click trading. github.com/gmx-io/gmx-interface, sdk/src/utils/subaccount/getSubaccountApprovalTypedData.ts. The contract
 * (gmx-synthetics, SubaccountUtils.handleSubaccountApproval) adds the key when shouldAdd is true, and sets its expiry and its action count when
 * those are above zero, so only a message with none of the three grants nothing.
 */
private fun gmx(domainName: String?, fields: Map<String, TypedValue>): TradingKeyReading {
    val grantsNothing = (fields["shouldAdd"] as? TypedValue.FlagValue)?.value == false &&
        listOf("expiresAt", "maxAllowedCount").all { (fields[it] as? TypedValue.IntValue)?.value?.signum() == 0 }
    if (grantsNothing) return TradingKeyReading.None
    val kind = if (domainName == "GmxBaseGelatoRelayRouter") TradingKeyKind.GMX_SUBACCOUNT else TradingKeyKind.UNKNOWN_AGENT
    return found(kind, addressOf(fields["subaccount"]))
}

/**
 * The msg form of an AsterDex agent approval, `key=value` pairs joined by ampersands: the V3 futures doc, "Register and Approve Agent". A name
 * that appears twice or in another case, and a percent escape or a control character anywhere, leave the value unread.
 */
private fun asterMessage(msg: String?): TradingKeyReading.Found {
    val pairs = msg?.takeUnless { text -> '%' in text || text.any { it.isISOControl() } }
        ?.split('&')?.map { it.substringBefore('=') to it.substringAfter('=', "") }.orEmpty()
    fun only(name: String): String? = pairs.singleOrNull { it.first.equals(name, ignoreCase = true) }?.takeIf { it.first == name }?.second
    val key = only("agentAddress")?.takeIf(ADDRESS::matches)?.let(Keys::toChecksumAddress)
    return TradingKeyReading.Found(TradingKeyKind.ASTER_AGENT, key, canWithdraw = only("canWithdraw") != "false")
}

/**
 * The Lighter message that registers an API key: lighter-go, types/txtypes, as Lensly's review reads it (LighterMessage.kt). Any message headed
 * so is the request; only the exact template names a key.
 */
private fun message(text: String): TradingKeyReading {
    if (!text.trimStart().startsWith("Register Lighter Account", ignoreCase = true)) return TradingKeyReading.None
    return found(TradingKeyKind.LIGHTER_API_KEY, LIGHTER_REGISTER.matchEntire(text)?.let { "0x" + it.groupValues[1] })
}

/**
 * The calldata of a transaction: one call, or a batch that [multicallOf] reads, as Lensly's review does, to any depth. GMX sends its approval in
 * such a batch, its router's `multicall(bytes[])`. A batch that grants two different keys names none, so it is refused. So is a batch that cannot
 * be read and holds the selector of a grant. A call of any other shape is searched by [wrapped], so a grant carried as an argument of an unknown
 * wrapper (an `execute(address,bytes)`, a smart account, a Safe) is read as well.
 */
private fun transaction(data: ByteArray): TradingKeyReading {
    if (MulticallShape.of(data) == null) return call(data).takeIf { it is TradingKeyReading.Found } ?: wrapped(data)
    val batch = multicallOf(data)
        ?: return KEY_CALLS.firstOrNull { data.holds(it.first) }?.let { found(it.second, null) } ?: TradingKeyReading.None
    return together(batch.calls.map { transaction(it.calldata) })
}

/** The one grant among [readings], or a grant with no key when they hold two different ones, or None when they hold none. */
private fun together(readings: List<TradingKeyReading>): TradingKeyReading {
    val grants = readings.filterIsInstance<TradingKeyReading.Found>().distinct()
    val first = grants.firstOrNull() ?: return TradingKeyReading.None
    return if (grants.size == 1) first else found(first.kind, null)
}

/**
 * A grant call carried as a `bytes` argument of a call that is not a recognised batch, at any depth. An ABI `bytes` value is its length as a
 * 32-byte word, then its content, so a grant is a length word of at least four followed by the selector of a grant, wherever it sits. That form
 * is exactly what a wrapper such as `execute(address,bytes)` or Safe's `execTransaction` writes, and what an ordinary call has no reason to
 * hold, so every hit is a request to grant the key. The wrapper may also carry a payment or other calls that the key-only warning would not
 * mention, so the key is never named and the request is refused.
 */
private fun wrapped(data: ByteArray): TradingKeyReading = together(
    // The selector is compared in place and nothing is copied, so the work is linear in the calldata, which a page controls.
    (0..data.size - (WORD_BYTES + SELECTOR_BYTES)).mapNotNull { at ->
        val kind = kindAt(data, at + WORD_BYTES) ?: return@mapNotNull null
        val length = lengthWordAt(data, at) ?: return@mapNotNull null
        if (length < SELECTOR_BYTES || length > data.size - at - WORD_BYTES) null else found(kind, null)
    },
)

/** The value of the 32-byte word at [at] when it fits in an int, or null. */
private fun lengthWordAt(data: ByteArray, at: Int): Int? {
    if ((0 until WORD_BYTES - SELECTOR_BYTES).any { data[at + it] != 0.toByte() }) return null
    return (WORD_BYTES - SELECTOR_BYTES until WORD_BYTES).fold(0) { sum, i -> (sum shl 8) or (data[at + i].toInt() and 0xff) }.takeIf { it >= 0 }
}

/** One call that names the key it grants in its only argument. */
private fun call(data: ByteArray): TradingKeyReading {
    val kind = kindAt(data, 0) ?: return TradingKeyReading.None
    val key = data.takeIf { it.size == CALL_BYTES && it.copyOfRange(SELECTOR_BYTES, ADDRESS_AT).all { byte -> byte == 0.toByte() } }
        ?.copyOfRange(ADDRESS_AT, CALL_BYTES)
    return found(kind, key?.let(::checksummed))
}

/** The kind of grant whose selector is at [at] in [data], or null. Compares in place and copies nothing. */
private fun kindAt(data: ByteArray, at: Int): TradingKeyKind? =
    if (at < 0 || at + SELECTOR_BYTES > data.size) null
    else KEY_CALLS.firstOrNull { (selector, _) -> (0 until SELECTOR_BYTES).all { data[at + it] == selector[it] } }?.second

private fun ByteArray.holds(part: ByteArray): Boolean = (0..size - part.size).any { copyOfRange(it, it + part.size).contentEquals(part) }

private fun found(kind: TradingKeyKind, key: String?) = TradingKeyReading.Found(kind, key)

/** The address [value] holds, in its EIP-55 form, or null. An address member holds 20 bytes, and a string member its text. */
private fun addressOf(value: TypedValue?): String? = when (value) {
    is TypedValue.BytesValue -> value.bytes.takeIf { it.size == ADDRESS_BYTES }?.let(::checksummed)
    is TypedValue.TextValue -> value.value.takeIf(ADDRESS::matches)?.let(Keys::toChecksumAddress)
    else -> null
}

private fun checksummed(address: ByteArray): String = Keys.toChecksumAddress("0x" + address.joinToString("") { "%02x".format(it) })

private val ADDRESS = Regex("0x[0-9a-fA-F]{40}")
private val LIGHTER_REGISTER = Regex(
    "Register Lighter Account\n\npubkey: 0x([0-9a-f]{80})\nnonce: 0x[0-9a-f]{16}\naccount index: 0x[0-9a-f]{16}\n" +
        "api key index: 0x[0-9a-f]{16}\nOnly sign this message for a trusted client!",
)

/**
 * The calls that grant a key, by selector. gTrade's `setTradingDelegate(address)`, 0x604755cf: github.com/GainsNetwork-org/trading-sdk,
 * src/abi/GNSDiamond.json. GMX's `addSubaccount(address)`, 0x3914f217: github.com/gmx-io/gmx-synthetics, contracts/router/SubaccountRouter.sol.
 */
private val KEY_CALLS = listOf(
    byteArrayOf(0x60, 0x47, 0x55, 0xcf.toByte()) to TradingKeyKind.GAINS_DELEGATE,
    byteArrayOf(0x39, 0x14, 0xf2.toByte(), 0x17) to TradingKeyKind.GMX_SUBACCOUNT,
)
private const val SELECTOR_BYTES = 4
private const val WORD_BYTES = 32
private const val ADDRESS_BYTES = 20
private const val ADDRESS_AT = 16
private const val CALL_BYTES = 36
