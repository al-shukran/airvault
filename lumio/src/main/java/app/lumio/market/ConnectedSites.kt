package app.lumio.market

import app.lumio.market.provider.SiteOrigin
import app.lumio.market.provider.SiteWallet

/** One site with a permission, as the Connected Sites page lists it: [app] is its name in Lumio's list, null for a site that is not in it. */
data class ConnectedSite(val origin: SiteOrigin, val family: MarketChainFamily, val app: String?, val network: String, val account: String)

/**
 * Every permission of one wallet as the Connected Sites page lists it, in the order of [connections], the newest first. [ethereum] and [solana] are
 * the wallet's accounts of each family, and [networkName] names a chain ID that Lumio has. A permission whose account left the wallet is listed
 * too, by its address, so it can be removed.
 */
fun connectedSites(connections: List<Connection>, ethereum: SiteWallet, solana: SiteWallet, networkName: (Long) -> String?): List<ConnectedSite> =
    connections.mapNotNull { connection ->
        val origin = SiteOrigin.of(connection.origin) ?: return@mapNotNull null
        // An Ethereum address starts with "0x", and "0" is no base58 digit, so no Solana address does.
        val family = if (connection.address.startsWith("0x")) MarketChainFamily.ETHEREUM else MarketChainFamily.SOLANA
        val isEthereum = family == MarketChainFamily.ETHEREUM
        val account = (if (isEthereum) ethereum else solana).accounts.firstOrNull { it.address.equals(connection.address, ignoreCase = isEthereum) }
        val chainId = connection.chainId ?: FIRST_CHAIN_ID
        ConnectedSite(
            origin = origin,
            family = family,
            app = MarketApps.ALL.firstOrNull { it.domain == origin.shown && it.chainFamily == family }?.name,
            network = if (isEthereum) networkName(chainId) ?: "chain $chainId" else "Solana",
            account = account?.name ?: connection.address,
        )
    }

/** The chain every Ethereum site is on until it is switched. */
const val FIRST_CHAIN_ID = 1L
