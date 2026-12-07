package app.airvault.chains.evm.signer

import app.airvault.core.model.Review

/** The `evm.chainId` exclusion reasons (#2247). The header has three forms, and each form has one reason; Any Chain has two. */
internal object HeaderChainIdReasons {
    const val CHAINLESS_DOMAIN = "the signed domain names no chain ID; the header shows Any Chain"
    const val NO_CHAIN_READ = "Lensly read no chain ID in this request; the header shows Any Chain"
    const val HYPERLIQUID = "the header names the Hyperliquid network that the message names"
    const val CHAIN_ID = "the header names the network by its chain ID"

    /**
     * The reason of the header form [review] shows, read from the header's network name: Any Chain (typed data whose signed domain names no
     * chain ID when [typedData], any other request otherwise), a Hyperliquid network that the message names, or the network of the chain ID.
     */
    fun of(review: Review, typedData: Boolean): String = when (review.network.name) {
        "Any Chain" -> if (typedData) CHAINLESS_DOMAIN else NO_CHAIN_READ
        "Hyperliquid Mainnet", "Hyperliquid Testnet" -> HYPERLIQUID
        else -> CHAIN_ID
    }
}
