package app.lumio.transactions

import app.lumio.LumioApp
import app.lumio.LumioVault
import app.lumio.data.asset.AssetId
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.price.Price
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.TxQuery
import app.lumio.evm.EvmCatalog
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmSettingsStore
import java.math.BigDecimal

/**
 * One row of the feed: the transaction, its value in dollars when a price is known, its comment, the chain it is on, and how many broadcast
 * attempts its send has ([attempts]; one for a send that was broadcast once). [unverified] is true for an EVM token that the registry does not list and
 * the owner did not add ([app.lumio.data.tx.TxSpam.isUnverified]): its row says UNVERIFIED under the amount (#3659).
 */
data class TxFeedItem(
    val tx: LumioTx,
    val usd: Double? = null,
    val comment: String? = null,
    val chain: String = "",
    val attempts: Int = 1,
    val unverified: Boolean = false,
)

/** A page of the feed, with the number of transactions that the filter matches in all. */
data class TxPage(val items: List<TxFeedItem>, val count: Int) {
    companion object {
        val EMPTY = TxPage(emptyList(), 0)
    }
}

/**
 * The value in dollars of the account row [tx] at [prices]: only a mainnet Algorand row that moved some of a priced coin has one (#2802). A testnet row,
 * another chain's row and a row that moved nothing (an opt-in) have none.
 */
internal fun accountRowUsd(tx: LumioTx, prices: Map<AssetId, Price>): Double? {
    if (!tx.network.isAlgo || tx.network.testnet || tx.amount.signum() == 0) return null
    val price = prices[assetIdOf(tx)] ?: return null
    return BigDecimal(tx.amount).movePointLeft(tx.asset.decimals).toDouble() * price.usd
}

/** The EVM network of [chain], as the store names it. */
fun evmNetwork(chain: EvmChain): NetworkId = NetworkId(Networks.evm(chain.chainId), chain.testnet)

/** The price key of the asset that [tx] moved: its token (an ERC-20 contract, or an Algorand asset ID), or the native coin of its network. */
fun assetIdOf(tx: LumioTx): AssetId = tx.asset.contract?.let { AssetId.token(tx.network, it) } ?: AssetId.Native(tx.network)

/** The name of the chain that [network] is, as the feed shows it. */
internal fun chainLabel(network: NetworkId, evm: Map<NetworkId, EvmChain>): String = when {
    network.isBtc -> if (network.testnet) "Bitcoin Testnet4" else "Bitcoin"
    network.isAlgo -> if (network.testnet) "Algorand Testnet" else "Algorand"
    network.isEvm -> evm[network]?.name ?: "Chain ${network.name}"
    else -> network.name
}

/** The chains of [chains] keyed by their network, so that a row finds the name of its chain. */
internal fun evmChainsByNetwork(chains: List<EvmChain>): Map<NetworkId, EvmChain> = chains.associateBy { evmNetwork(it) }

/** The chains of the open vault, the registry's and the owner's own, keyed by network. */
internal fun vaultChains(app: LumioApp, vault: LumioVault): Map<NetworkId, EvmChain> =
    evmChainsByNetwork(EvmCatalog.chains(app.registry, EvmSettingsStore.read(vault.session)))

/**
 * The newest [limit] rows of the accounts [addresses] on [networks], from the vault's store, each with its comment and its chain. Spam is left out. Only a
 * mainnet Algorand row carries its value in dollars, ALGO or a priced asset, as the approved Algorand activity frames draw it (#2802); the other chains'
 * rows show as the store holds them. It reads no network: the prices are the last ones kept.
 */
internal suspend fun accountPage(app: LumioApp, vault: LumioVault, addresses: Set<String>, networks: Set<NetworkId>, limit: Int): TxPage {
    if (addresses.isEmpty() || networks.isEmpty()) return TxPage.EMPTY
    val store = vault.txs
    val query = TxQuery(accounts = addresses, networks = networks)
    val chains = vaultChains(app, vault)
    val notes = store.comments().associate { it.txId to it.text }
    val attemptCounts = vault.attempts.countsByTxid()
    val matches = store.search(query)
    val rows = matches.take(limit)
    val priced = rows.filter { it.network.isAlgo && !it.network.testnet }.map { assetIdOf(it) }.distinct()
    // The last prices kept: the rows never wait on a price source, as the board's own reads have kept the prices of the account's assets.
    val prices = if (priced.isEmpty()) emptyMap() else app.prices.lastPrices(priced)
    val spam = app.txSpam(vault.session)
    val items = rows.map { tx ->
        TxFeedItem(
            tx = tx,
            usd = accountRowUsd(tx, prices),
            comment = notes[tx.id],
            chain = chainLabel(tx.network, chains),
            attempts = attemptCounts[tx.hash] ?: 1,
            unverified = spam.isUnverified(tx),
        )
    }
    return TxPage(items = items, count = matches.size)
}
