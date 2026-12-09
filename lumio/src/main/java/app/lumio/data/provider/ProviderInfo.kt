package app.lumio.data.provider

import app.lumio.data.esplora.CustomEsploraProvider
import app.lumio.data.provider.solana.CustomSolanaRpc
import app.lumio.data.rpc.ChainlistRpc
import app.lumio.data.rpc.CustomRpc

/** What sort of service a provider is, as its page names it after its status: an explorer, an RPC endpoint, or a source of prices. */
enum class ProviderKind(val word: String) {
    EXPLORER("explorer"),
    RPC("RPC"),
    PRICES("price source"),
}

/**
 * What a provider's page states about it. [usedFor] names what Lumio reads from it, as its plugin's operations serve them. [website] is the host of the
 * provider's main public site, or null for a server the owner set up, which has none. [kind] is the sort of service it is.
 */
data class ProviderInfo(val usedFor: String, val website: String?, val kind: ProviderKind) {
    /** The address the Website row opens, or null when there is no [website]. */
    val websiteUrl: String? get() = website?.let { "https://$it" }
}

/** The explorers that serve EVM balances and history: `supports` of Routescan, Etherscan and Blockscout answers for those two reads only. */
private const val EVM_EXPLORER_USE = "Balances, history"

/** An Esplora server serves address balances and history, fee estimates and broadcasts (`ESPLORA_OPS`). */
private const val ESPLORA_USE = "Balances, history, fees, sending"

/** An EVM RPC endpoint serves native balances, contract calls (token balances and gas estimates), fees, broadcasts, receipts and block hashes (`EVM_OPS`). */
private const val EVM_RPC_USE = "Balances, tokens, fees, sending"

/** A Solana RPC endpoint serves balances, history, token balances and broadcasts (`SOLANA_OPS`). */
private const val SOLANA_RPC_USE = "Balances, history, tokens, sending"

/**
 * The page facts of every provider Lumio ships, by provider ID. Each line follows the provider's plugin: what its `supports` answers for, and the site
 * its documentation names. A test fails when a shipped provider has no entry.
 */
object ProviderInfos {
    private val BY_ID: Map<String, ProviderInfo> = mapOf(
        "blockchair" to ProviderInfo("Balances", "blockchair.com", ProviderKind.EXPLORER),
        "3xpl" to ProviderInfo("Balances", "3xpl.com", ProviderKind.EXPLORER),
        "routescan" to ProviderInfo(EVM_EXPLORER_USE, "routescan.io", ProviderKind.EXPLORER),
        "etherscan" to ProviderInfo(EVM_EXPLORER_USE, "etherscan.io", ProviderKind.EXPLORER),
        "blockscout" to ProviderInfo(EVM_EXPLORER_USE, "blockscout.com", ProviderKind.EXPLORER),
        "mempool" to ProviderInfo(ESPLORA_USE, "mempool.space", ProviderKind.EXPLORER),
        "blockstream" to ProviderInfo(ESPLORA_USE, "blockstream.info", ProviderKind.EXPLORER),
        "coingecko" to ProviderInfo("Prices, market data, logos", "coingecko.com", ProviderKind.PRICES),
        "defillama" to ProviderInfo("Prices, charts", "defillama.com", ProviderKind.PRICES),
        "1rpc" to ProviderInfo(EVM_RPC_USE, "1rpc.io", ProviderKind.RPC),
        "publicnode" to ProviderInfo(EVM_RPC_USE, "publicnode.com", ProviderKind.RPC),
        "ankr" to ProviderInfo(EVM_RPC_USE, "ankr.com", ProviderKind.RPC),
        "drpc" to ProviderInfo(EVM_RPC_USE, "drpc.org", ProviderKind.RPC),
        // Without a key Alchemy serves no broadcast, so sending is not named.
        "alchemy" to ProviderInfo("Balances, tokens, fees", "alchemy.com", ProviderKind.RPC),
        "tenderly" to ProviderInfo(EVM_RPC_USE, "tenderly.co", ProviderKind.RPC),
        ChainlistRpc.ID to ProviderInfo(EVM_RPC_USE, "chainid.network", ProviderKind.RPC),
        CustomRpc.ID to ProviderInfo(EVM_RPC_USE, null, ProviderKind.RPC),
        "solana" to ProviderInfo(SOLANA_RPC_USE, "solana.com", ProviderKind.RPC),
        "algorand" to ProviderInfo("Balances, tokens, sending", "algonode.io", ProviderKind.RPC),
    )

    /** The facts of provider [id], or null when Lumio ships no provider with that ID. The owner's own servers share one line per family. */
    fun of(id: String): ProviderInfo? = BY_ID[id] ?: when {
        id.startsWith(CustomEsploraProvider.ID_PREFIX) -> ProviderInfo(ESPLORA_USE, null, ProviderKind.EXPLORER)
        id.startsWith(CustomSolanaRpc.ID_PREFIX) -> ProviderInfo(SOLANA_RPC_USE, null, ProviderKind.RPC)
        else -> null
    }
}
