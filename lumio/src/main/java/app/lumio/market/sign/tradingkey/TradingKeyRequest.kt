package app.lumio.market.sign.tradingkey

import app.airvault.chains.evm.signer.MulticallShape
import app.airvault.chains.evm.signer.TypedData
import app.airvault.chains.evm.signer.TypedDataParser
import app.airvault.chains.evm.signer.TypedValue
import app.airvault.chains.evm.signer.multicallOf
import app.airvault.chains.solana.signer.SolanaMessage
import app.airvault.chains.solana.signer.SolanaMessageAccount
import app.lensly.core.registry.Grant
import app.lensly.core.registry.OffChainDomain
import app.lensly.core.registry.offChainDomainOf
import fr.acinq.bitcoin.Base58
import org.web3j.crypto.Keys

/** What a site asks to have signed, as the bytes the request for Lensly carries. */
sealed interface SignPayload {
    /** The EIP-712 JSON document of a typed data request. */
    class Typed(val document: ByteArray) : SignPayload

    /** The bytes of a personal message. */
    class Message(val bytes: ByteArray) : SignPayload

    /** The calldata of a transaction. */
    class Transaction(val data: ByteArray) : SignPayload

    /** The message bytes of a serialized Solana transaction, as the site built it. */
    class SolanaTransaction(val message: ByteArray) : SignPayload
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
    DRIFT_DELEGATE("app.drift.trade"),
    PHOENIX_DELEGATE("www.phoenix.trade"),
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
            is SignPayload.SolanaTransaction -> solana(payload.message)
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
            // A namespace prefix on the name still reads as an approval (no hiding), but it is not Hyperliquid's own exact type, so it is no known product.
            val known = domain?.isAgentApproval(data.primaryType, data.message) == true && data.primaryType == domain.agentApprovalType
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
    // A namespace prefix ("Ns:Message") does not hide the approval: the type is read by its bare name. Only the exact registered name is a known product.
    val exact = ':' !in data.primaryType
    return when (data.primaryType.substringAfterLast(':')) {
        "ApproveAgent", "UpdateAgent" -> {
            val kind = if (exact && domain?.grantTypes?.get(data.primaryType) == Grant.AGENT) TradingKeyKind.ASTER_AGENT else TradingKeyKind.UNKNOWN_AGENT
            val canWithdraw = (fields["CanWithdraw"] as? TypedValue.FlagValue)?.value != false
            TradingKeyReading.Found(kind, addressOf(fields["AgentAddress"]), canWithdraw)
        }
        "Message" -> {
            val msg = (fields["msg"] as? TypedValue.TextValue)?.value
            // A parameter name, not a value: a name chosen by a user may hold the word.
            val namesAgent = msg?.split('&')?.any { it.substringBefore('=').contains("agentAddress", ignoreCase = true) } == true
            if (!namesAgent && domain?.isAgentApproval(data.primaryType, data.message) != true) return null
            asterMessage(msg).let { if (domain == null || !exact) it.copy(kind = TradingKeyKind.UNKNOWN_AGENT) else it }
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
 * The Lighter message that registers an API key, `ChangePubKey` or `ChangeECDSAPubKey`: github.com/elliottech/lighter-go, types/txtypes/utils.go
 * (TemplateChangePubKey, a 40-byte Schnorr key; TemplateChangeECDSAPubKey, a 33-byte compressed secp256k1 key). Any message headed so is the
 * request; only an exact template names a key. The key can also withdraw to the account's own L1 address and move funds between
 * the Lighter accounts of that address (docs.lighter.xyz, developers/integration-guides/api-keys), and the message holds no switch for that.
 * The zero key revokes (IsZeroSchnorrPubKey, IsZeroECDSAPubKey), so its registration grants nothing.
 */
private fun message(text: String): TradingKeyReading {
    if (!text.trimStart().startsWith("Register Lighter Account", ignoreCase = true)) return TradingKeyReading.None
    val match = LIGHTER_REGISTER.matchEntire(text) ?: LIGHTER_REGISTER_ECDSA.matchEntire(text)
    val key = match?.groupValues?.get(1)
    if (key != null && LIGHTER_ZERO_KEY.matches(key)) return TradingKeyReading.None
    return found(TradingKeyKind.LIGHTER_API_KEY, key?.let { "0x$it" })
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

/**
 * The Solana grants of a transaction, read from its top-level instructions only. Drift: `update_user_delegate(sub_account_id: u16, delegate: Pubkey)`,
 * github.com/drift-labs/protocol-v2, programs/drift/src/instructions/user.rs (handle_update_user_delegate), program dRiftyHA39MWEi3m9aunc5MzRF1JYuBsbn6VPcn33UH
 * (lib.rs declare_id); an Anchor discriminator, the u16 and the 32-byte key. A zero key removes the delegate, so it is no grant. Phoenix: `DelegateTrader`,
 * github.com/Ellipsis-Labs/rise-public, rust/ix/src/delegate_trader.rs and test-fixtures/sdk-instruction-fixtures.json: eight bytes of data and six accounts,
 * the new position authority the last; the trader's own wallet there resets the delegation. A grant that is read in another shape names no key.
 */
private fun solana(bytes: ByteArray): TradingKeyReading {
    val message = (SolanaMessage.decode(bytes) as? SolanaMessage.Result.Ok)?.message ?: return TradingKeyReading.None
    return together(message.instructions.map { solanaGrant(message, it) })
}

private fun solanaGrant(message: SolanaMessage, instruction: SolanaMessage.CompiledInstruction): TradingKeyReading {
    val data = instruction.data
    val program = programOf(message, instruction)
    return when {
        // A program loaded from an address lookup table cannot be named from the message, so a call shaped like a grant is read as one with no key.
        program == null && data.startsWith(DRIFT_UPDATE_USER_DELEGATE) -> found(TradingKeyKind.DRIFT_DELEGATE, null)
        program == null && data.contentEquals(PHOENIX_DELEGATE_TRADER) -> found(TradingKeyKind.PHOENIX_DELEGATE, null)
        program == DRIFT_PROGRAM && data.startsWith(DRIFT_UPDATE_USER_DELEGATE) -> {
            val key = data.takeIf { it.size == DRIFT_DELEGATE_BYTES }?.copyOfRange(DRIFT_KEY_AT, DRIFT_DELEGATE_BYTES)
            if (key != null && key.all { it == 0.toByte() }) TradingKeyReading.None else found(TradingKeyKind.DRIFT_DELEGATE, key?.let(Base58::encode))
        }
        program == PHOENIX_PROGRAM && data.startsWith(PHOENIX_DELEGATE_TRADER) -> {
            val accounts = instruction.accountIndices.takeIf { data.size == PHOENIX_DELEGATE_TRADER.size && it.size == PHOENIX_ACCOUNTS }
            val wallet = accounts?.get(PHOENIX_WALLET_AT)?.let(message.accountKeys::getOrNull)
            val next = accounts?.get(PHOENIX_NEW_AUTHORITY_AT)?.let(message.accountKeys::getOrNull)
            if (wallet != null && next != null && wallet.contentEquals(next)) TradingKeyReading.None else found(TradingKeyKind.PHOENIX_DELEGATE, next?.let(Base58::encode))
        }
        else -> SOLANA_PERMISSIONS.firstOrNull { (program == null || program == it.program) && data.startsWith(it.tag) && !it.removes(data) }
            ?.let { found(it.kind, null) } ?: TradingKeyReading.None
    }
}

/**
 * Another Drift or Phoenix instruction that gives power to a key or a trader account. The warning names a key and says it can trade, which is not
 * confirmed for these, so none is named and each is refused. [removes] is true when the data only takes power away, which is no grant.
 */
private class SolanaPermission(val program: String, val tag: ByteArray, val kind: TradingKeyKind, val removes: (ByteArray) -> Boolean)

/**
 * Drift's signed-message websocket delegates: github.com/drift-labs/protocol-v2, programs/drift/src/instructions/user.rs and sdk/src/idl/drift.json;
 * an empty list adds none, and `add = false` removes one. Phoenix: github.com/Ellipsis-Labs/rise-public, ts/src/core/permissionInstructions.ts
 * (both SetPermission forms start with the u64 permission bits, and none set revokes), rust/ix/src/onboard_trader_delegated.rs (a list of
 * capability and on/off pairs), and test-fixtures/sdk-instruction-fixtures.json for the tags.
 */
private val SOLANA_PERMISSIONS: List<SolanaPermission> by lazy {
    val noBits = { data: ByteArray -> data.size >= PERMISSION_BITS_END && (TAG_BYTES until PERMISSION_BITS_END).all { data[it] == 0.toByte() } }
    listOf(
        SolanaPermission(DRIFT_PROGRAM, hexBytes("288460dbb8c15008"), TradingKeyKind.UNKNOWN_AGENT) { data ->
            data.size == VEC_AT && (TAG_BYTES until VEC_AT).all { data[it] == 0.toByte() }
        },
        SolanaPermission(DRIFT_PROGRAM, hexBytes("fccafcdbb31b548a"), TradingKeyKind.UNKNOWN_AGENT) { data ->
            data.size == DRIFT_STATUS_BYTES && data.last() == 0.toByte()
        },
        // set_permission is what a wallet signs for Phoenix's TWAP executor; set_permission_delegated is the same data from a delegated manager.
        SolanaPermission(PHOENIX_PROGRAM, hexBytes("467e29c2f5bd8008"), TradingKeyKind.PHOENIX_DELEGATE, noBits),
        SolanaPermission(PHOENIX_PROGRAM, hexBytes("23193944ff1aa1e5"), TradingKeyKind.PHOENIX_DELEGATE, noBits),
        SolanaPermission(PHOENIX_PROGRAM, hexBytes("cfaa111535235897"), TradingKeyKind.PHOENIX_DELEGATE) { data ->
            val pairs = (data.size - VEC_AT) / 2
            data.size >= VEC_AT && data.size == VEC_AT + 2 * pairs &&
                data.copyOfRange(TAG_BYTES, VEC_AT).contentEquals(byteArrayOf(pairs.toByte(), 0, 0, 0)) &&
                (0 until pairs).all { data[VEC_AT + 2 * it + 1] == 0.toByte() }
        },
    )
}

/**
 * Whether the transaction holds a Solana grant and nothing else but compute budget settings, whose whole effect is in the network fee. The warning says
 * nothing of a payment or another call, so a grant with any other instruction is refused.
 */
fun solanaGrantAlone(bytes: ByteArray): Boolean {
    val message = (SolanaMessage.decode(bytes) as? SolanaMessage.Result.Ok)?.message ?: return false
    val grants = message.instructions.filter { solanaGrant(message, it) != TradingKeyReading.None }
    val others = message.instructions.filter { it !in grants }
    return grants.size == 1 && others.all { programOf(message, it) == COMPUTE_BUDGET_PROGRAM }
}

/** The address of the program of [instruction], or null when it is loaded from an address lookup table or the index is out of range. */
private fun programOf(message: SolanaMessage, instruction: SolanaMessage.CompiledInstruction): String? =
    instruction.programIdIndex.takeIf { it in 0 until message.accountCount }
        ?.let { (message.account(it) as? SolanaMessageAccount.Static)?.address }

private fun ByteArray.startsWith(prefix: ByteArray): Boolean = size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }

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
private val LIGHTER_REGISTER_ECDSA = Regex(
    "Register Lighter Account\n\npubkey: 0x(0[23][0-9a-f]{64})\nnonce: 0x[0-9a-f]{16}\naccount index: 0x[0-9a-f]{16}\n" +
        "api key index: 0x[0-9a-f]{16}\nexpired at: 0x[0-9a-f]{16}\nchainId: 0x[0-9a-f]{16}",
)
private val LIGHTER_ZERO_KEY = Regex("0{80}|020{64}")

/**
 * The calls that grant a key, by selector. gTrade's `setTradingDelegate(address)`, 0x604755cf: github.com/GainsNetwork-org/trading-sdk,
 * src/abi/GNSDiamond.json. GMX's `addSubaccount(address)`, 0x3914f217: github.com/gmx-io/gmx-synthetics, contracts/router/SubaccountRouter.sol.
 */
private val KEY_CALLS = listOf(
    byteArrayOf(0x60, 0x47, 0x55, 0xcf.toByte()) to TradingKeyKind.GAINS_DELEGATE,
    byteArrayOf(0x39, 0x14, 0xf2.toByte(), 0x17) to TradingKeyKind.GMX_SUBACCOUNT,
)
private const val DRIFT_PROGRAM = "dRiftyHA39MWEi3m9aunc5MzRF1JYuBsbn6VPcn33UH"
private const val PHOENIX_PROGRAM = "EtrnLzgbS7nMMy5fbD42kXiUzGg8XQzJ972Xtk1cjWih"
private const val COMPUTE_BUDGET_PROGRAM = "ComputeBudget111111111111111111111111111111"

/** sha256("global:update_user_delegate") first 8 bytes, as Anchor writes it, and Drift's idl (sdk/src/idl/drift.json). */
private val DRIFT_UPDATE_USER_DELEGATE = hexBytes("8bcd8d8d71245ebb")

/** Phoenix's `DelegateTrader` discriminator, from test-fixtures/sdk-instruction-fixtures.json of rise-public. */
private val PHOENIX_DELEGATE_TRADER = hexBytes("03a4c06a775b7ae0")
private const val DRIFT_KEY_AT = 10
private const val DRIFT_DELEGATE_BYTES = 42
private const val PHOENIX_ACCOUNTS = 6
private const val PHOENIX_WALLET_AT = 3
private const val PHOENIX_NEW_AUTHORITY_AT = 5
private const val TAG_BYTES = 8
private const val VEC_AT = 12
private const val PERMISSION_BITS_END = 16
private const val DRIFT_STATUS_BYTES = 41

private fun hexBytes(hex: String): ByteArray = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
private const val SELECTOR_BYTES = 4
private const val WORD_BYTES = 32
private const val ADDRESS_BYTES = 20
private const val ADDRESS_AT = 16
private const val CALL_BYTES = 36
