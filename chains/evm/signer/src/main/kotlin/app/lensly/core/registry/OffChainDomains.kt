package app.lensly.core.registry

import app.airvault.chains.evm.signer.TypedValue
import app.lensly.core.wallet.toHex
import java.math.BigInteger

private const val ZERO_ADDRESS = "0x0000000000000000000000000000000000000000"

/** The four members the SDKs of these domains declare. A domain that declares another member, such as a salt, is not labelled. */
private val SDK_DOMAIN_MEMBERS = setOf("name", "version", "chainId", "verifyingContract")

/** The keys of the documented AsterDex master-account msg, in the documented order (V3 futures doc, "Supported Signing Algorithms"). */
private val ASTER_MASTER_MSG_KEYS = listOf("childAddress", "name", "nonce", "user", "childSignature")

/** The chains whose HyperliquidSignTransaction domain is labelled: Arbitrum One and Arbitrum Sepolia. */
private val HYPERLIQUID_USER_SIGNED_CHAINS = listOf(42161L, 421614L)

/**
 * The primary types that Hyperliquid's user-signed actions sign on the HyperliquidSignTransaction domain. hyperliquid-python-sdk, hyperliquid/utils/signing.py:
 * each action helper calls sign_user_signed_action, and that sets signatureChainId to 0x66eee. CDeposit, CWithdraw and SendToEvmWithData are not in
 * that SDK: their types are the ones of github.com/nktkas/hyperliquid, src/api/exchange/_methods/{cDeposit,cWithdraw,sendToEvmWithData}.ts, and the
 * API doc, hyperliquid.gitbook.io/hyperliquid-docs/for-developers/api/exchange-endpoint ("Deposit into staking", "Withdraw from staking",
 * "Send to EVM with data").
 */
private val HYPERLIQUID_USER_SIGNED = setOf(
    "HyperliquidTransaction:ApproveAgent",
    "HyperliquidTransaction:ApproveBuilderFee",
    "HyperliquidTransaction:CDeposit",
    "HyperliquidTransaction:CWithdraw",
    "HyperliquidTransaction:ConvertToMultiSigUser",
    "HyperliquidTransaction:SendAsset",
    "HyperliquidTransaction:SendMultiSig",
    "HyperliquidTransaction:SendToEvmWithData",
    "HyperliquidTransaction:SpotSend",
    "HyperliquidTransaction:TokenDelegate",
    "HyperliquidTransaction:UsdClassTransfer",
    "HyperliquidTransaction:UsdSend",
    "HyperliquidTransaction:UserDexAbstraction",
    "HyperliquidTransaction:UserSetAbstraction",
    "HyperliquidTransaction:Withdraw",
)

/**
 * An off-chain signing domain that has a friendly product label. A typed-data message gets the label when its domain declares exactly the four
 * SDK members, equals this domain's name, version, chain ID and verifying contract, and its primary type is one of [primaryTypes]. The review then
 * titles the signature with [title]. The label adds to the review. It never decides whether a message can be signed.
 */
data class OffChainDomain(
    val name: String,
    val version: String,
    val chainId: Long,
    /** Lowercase 0x-prefixed 20-byte address. */
    val verifyingContract: String,
    /** The product the signature is for. */
    val label: String,
    /** The primary types the product signs on this domain. */
    val primaryTypes: Set<String>,
    /** The primary types whose message carries a hash of the action and not the action, so the review cannot show what the action does. */
    val hashedActionTypes: Set<String> = emptySet(),
    /** The top-level `string` members that hold an address, such as a destination. The review shows one that is a valid 0x address as an address. */
    val stringAddressMembers: Set<String> = emptySet(),
    /** The primary type that lets another key act for the account, or null. The review gives its message the DANGER of an ApproveAgent. */
    val agentApprovalType: String? = null,
    /**
     * The keys, in order, of the one documented msg of [agentApprovalType] that is not an approval, or null when the primary type alone is the
     * approval. AsterDex sends its parameters as one msg text joined by ampersands. A message of [agentApprovalType] is an approval unless its
     * msg is exactly this documented form: the keys in this order, each with a value, with no percent-escape and no whitespace.
     */
    val nonApprovalMsgKeys: List<String>? = null,
    /** The primary types of this domain that hand control or funds to another party, each with the kind of grant it is. Any other type is unknown. */
    val grantTypes: Map<String, Grant> = emptyMap(),
    /** True when a primary type outside [primaryTypes] on this domain is warned about, since its field layout is not known. */
    val warnsOtherTypes: Boolean = false,
) {
    /** The title the review gives the signature. */
    val title: String get() = "Off-Chain Signature for $label"

    /** True when a message with [primaryType] carries a hash of the action and not the action. */
    fun hashesAction(primaryType: String): Boolean = hashedActionTypes.any { sameTypeName(it, primaryType) }

    /** True when the product of this domain signs [primaryType] on it, whether or not a namespace prefix is on the name. */
    fun signs(primaryType: String): Boolean = primaryTypes.any { sameTypeName(it, primaryType) }

    /**
     * The Hyperliquid network that [message] is for, from its `source` ("a" or "b", the phantom agent of an L1 action) or its `hyperliquidChain`
     * ("Mainnet" or "Testnet", a user-signed action), or null for another product or a value the SDK does not write.
     */
    fun hyperliquidNetwork(message: TypedValue.StructValue): HyperliquidNetwork? {
        if (label != "Hyperliquid") return null
        val source = (message.fields["source"] as? TypedValue.TextValue)?.value
        val chain = (message.fields["hyperliquidChain"] as? TypedValue.TextValue)?.value
        return when {
            source == "a" || chain == "Mainnet" -> HyperliquidNetwork.MAINNET
            source == "b" || chain == "Testnet" -> HyperliquidNetwork.TESTNET
            else -> null
        }
    }

    /** True when a message with [primaryType] and [message] lets another key act for the account. */
    fun isAgentApproval(primaryType: String, message: TypedValue.StructValue): Boolean {
        if (agentApprovalType == null || !sameTypeName(agentApprovalType, primaryType)) return false
        val keys = nonApprovalMsgKeys ?: return true
        // A msg that is absent or not text, or not the documented form, counts as the approval: the check fails closed.
        val text = (message.fields["msg"] as? TypedValue.TextValue)?.value ?: return true
        return msgKeysOf(text) != keys
    }
}

/**
 * True when the type [name] of a message is the registered type [registered]: the same name, or a name with a namespace prefix ("Ns:Type") whose
 * bare name after the last colon is the registered bare name. Every check that a registry entry keys by type name compares through this, so a
 * prefix hides no type. A name without a colon is compared as it is.
 */
fun sameTypeName(registered: String, name: String): Boolean =
    registered == name || (':' in name && registered.substringAfterLast(':') == name.substringAfterLast(':'))

/** The two environments of Hyperliquid. Only the mainnet holds real funds. */
enum class HyperliquidNetwork(val label: String) { MAINNET("Hyperliquid Mainnet"), TESTNET("Hyperliquid Testnet") }

/** What a primary type that is not a plain message hands over. */
enum class Grant { AGENT, BUILDER, ASSET_MIGRATION }

/** The keys of [msg] read as key=value pairs joined by ampersands, or null when it is not in that strict form (empty, whitespace, percent-escape). */
private fun msgKeysOf(msg: String): List<String>? {
    if (msg.any { it.isWhitespace() || it.isISOControl() || it == '%' }) return null
    val pairs = msg.split("&").map { it.split("=", limit = 2) }
    if (pairs.any { it.size != 2 || !MSG_KEY.matches(it[0]) || it[1].isEmpty() }) return null
    return pairs.map { it[0] }
}

private val MSG_KEY = Regex("[A-Za-z][A-Za-z0-9]*")

/**
 * The off-chain domains that get a product label. Each entry is the exact domain of a published message format, and its source is named beside it.
 */
val OFF_CHAIN_DOMAINS: List<OffChainDomain> = listOf(
    // Hyperliquid L1 action, the phantom agent of source "a" or "b", primary type Agent. hyperliquid-python-sdk,
    // hyperliquid/utils/signing.py, l1_payload.
    OffChainDomain("Exchange", "1", 1337, ZERO_ADDRESS, "Hyperliquid", setOf("Agent"), hashedActionTypes = setOf("Agent"), warnsOtherTypes = true),
    // Hyperliquid user-signed actions. signing.py, user_signed_payload. The domain chain is the signatureChainId of the action: the SDK sets
    // 0x66eee (421614), and Hyperliquid's own app signs at the chain of the connected wallet, Arbitrum One (42161). No other chain is labelled.
) + HYPERLIQUID_USER_SIGNED_CHAINS.map { chainId ->
    OffChainDomain(
        "HyperliquidSignTransaction", "1", chainId, ZERO_ADDRESS, "Hyperliquid", HYPERLIQUID_USER_SIGNED,
        hashedActionTypes = setOf("HyperliquidTransaction:SendMultiSig"), stringAddressMembers = setOf("destination", "destinationRecipient", "builder", "fromSubAccount"),
        agentApprovalType = "HyperliquidTransaction:ApproveAgent", warnsOtherTypes = true,
    )
} + listOf(
    // AsterDex agent approval, registerAndApproveAgent, for an EVM user. github.com/asterdex/api-docs, V3 futures doc,
    // "Register and Approve Agent"; its primaryType is Message, and its msg names the agent with agentAddress. The only documented msg that is
    // not an approval is the master-account one below. The demo, demo/aster-code.py, signs other primary types on this domain too, with layouts
    // that are not yet settled (github.com/asterdex/api-docs/issues/126), so they are warned about, not labelled.
    OffChainDomain(
        "AsterSignTransaction", "1", 56, ZERO_ADDRESS, "AsterDex", setOf("Message"),
        agentApprovalType = "Message", nonApprovalMsgKeys = ASTER_MASTER_MSG_KEYS,
        grantTypes = mapOf(
            "ApproveAgent" to Grant.AGENT, "UpdateAgent" to Grant.AGENT,
            "ApproveBuilder" to Grant.BUILDER, "UpdateBuilder" to Grant.BUILDER,
            "UserAssetMigrate" to Grant.ASSET_MIGRATION,
        ),
        warnsOtherTypes = true,
    ),
    // AsterDex master-account signature, such as sub-account creation. The same doc, "Supported Signing Algorithms" (chainId=1666).
    OffChainDomain("AsterSignTransaction", "1", 1666, ZERO_ADDRESS, "AsterDex", setOf("Message"), warnsOtherTypes = true),
)

/**
 * The labelled off-chain domain that [domain] is, or null. The domain must declare exactly the four SDK members, and each must equal the entry's.
 * A domain that declares another member is not labelled.
 */
fun offChainDomainOf(domain: TypedValue.StructValue): OffChainDomain? {
    if (domain.fields.keys != SDK_DOMAIN_MEMBERS) return null
    val name = (domain.fields["name"] as? TypedValue.TextValue)?.value ?: return null
    val version = (domain.fields["version"] as? TypedValue.TextValue)?.value ?: return null
    val chainId = (domain.fields["chainId"] as? TypedValue.IntValue)?.value ?: return null
    val contract = (domain.fields["verifyingContract"] as? TypedValue.BytesValue)?.let { "0x" + it.bytes.toHex() } ?: return null
    return OFF_CHAIN_DOMAINS.firstOrNull { entry ->
        entry.name == name && entry.version == version && BigInteger.valueOf(entry.chainId) == chainId &&
            entry.verifyingContract == contract
    }
}

/** The label of a message with [primaryType] on [domain]: the domain must be labelled, and its product must sign that primary type on it. */
fun offChainLabelOf(domain: TypedValue.StructValue, primaryType: String): OffChainDomain? =
    offChainDomainOf(domain)?.takeIf { it.signs(primaryType) }
