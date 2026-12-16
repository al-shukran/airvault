package app.lumio.market

import androidx.annotation.DrawableRes

/**
 * An app of the marketplace: its [name], its [category], the [domain] it opens on, its chain family and [network] (the chain's name, such as "Ethereum" or
 * "Avalanche"), its [note], its [logo] (null when no official logo is bundled, and the app shows its initial), whether it [passedTest] (Lumio's automated tests of its
 * requests, which use stand-in pages and no network) and whether it may be given a trading key ([tradingKeyAllowed]).
 */
data class MarketApp(
    val name: String,
    val category: MarketCategory,
    val domain: String,
    val chainFamily: MarketChainFamily,
    val network: String,
    val note: String?,
    @DrawableRes val logo: Int?,
    val passedTest: Boolean = false,
    val tradingKeyAllowed: Boolean = false,
)

/** The categories of the marketplace, with the labels the design shows. */
enum class MarketCategory(val label: String) {
    TRADE_PERPS("Trade Perps"),
    SWAP("Swap"),
    LEND_AND_BORROW("Lend and Borrow"),
    STAKE("Stake"),
    YIELD("Yield"),
    RESTAKING("Restaking"),
    BRIDGE("Bridge"),
    NFTS("NFTs"),
    NAMES("Names"),
    MULTISIG_AND_VOTING("Multisig and Voting"),
    REAL_WORLD_ASSETS("Real-World Assets"),
}

/** The chain families an app can sit on. Ethereum covers every EVM network. */
enum class MarketChainFamily { ETHEREUM, SOLANA }
