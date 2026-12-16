package app.lumio.market

import app.lumio.R

/**
 * The marketplace switch: whether a build reaches the marketplace (Explore's apps, the in-app browser, Connected Sites and the position reads). On in
 * every build.
 */
const val MARKETPLACE = true

/**
 * The marketplace's apps: the 62 candidates of the approved design, in category order and in the order of use inside each category. A candidate is listed
 * only after it passed Lumio's automated tests (ListedAppsFlowTest); [listed] shows every candidate in a debug build, so the list can be tested.
 */
object MarketApps {
    val ALL: List<MarketApp> = listOf(
        MarketApp("Hyperliquid", MarketCategory.TRADE_PERPS, "app.hyperliquid.xyz", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_hyperliquid, passedTest = true, tradingKeyAllowed = true),
        MarketApp("Lighter", MarketCategory.TRADE_PERPS, "app.lighter.xyz", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_lighter, passedTest = true, tradingKeyAllowed = true),
        MarketApp("Aster", MarketCategory.TRADE_PERPS, "www.asterdex.com", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_aster),
        MarketApp("GMX", MarketCategory.TRADE_PERPS, "app.gmx.io", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_gmx, passedTest = true, tradingKeyAllowed = true),
        MarketApp("dYdX", MarketCategory.TRADE_PERPS, "dydx.trade", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_dydx),
        MarketApp("Gains", MarketCategory.TRADE_PERPS, "gains.trade", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_gains),
        MarketApp("Drift", MarketCategory.TRADE_PERPS, "app.drift.trade", MarketChainFamily.SOLANA, "Solana", null, R.drawable.market_drift, tradingKeyAllowed = true),
        MarketApp("Phoenix", MarketCategory.TRADE_PERPS, "www.phoenix.trade", MarketChainFamily.SOLANA, "Solana", null, R.drawable.market_phoenix),
        MarketApp("Pacifica", MarketCategory.TRADE_PERPS, "app.pacifica.fi", MarketChainFamily.SOLANA, "Solana", null, R.drawable.market_pacifica),
        MarketApp("Uniswap", MarketCategory.SWAP, "app.uniswap.org", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_uniswap, passedTest = true),
        MarketApp("PancakeSwap", MarketCategory.SWAP, "pancake.xyz", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_pancake, passedTest = true),
        MarketApp("1inch", MarketCategory.SWAP, "1inch.com", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_oneinch, passedTest = true),
        MarketApp("CoW Swap", MarketCategory.SWAP, "swap.cow.fi", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_cow, passedTest = true),
        MarketApp("Curve", MarketCategory.SWAP, "www.curve.finance", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_curve),
        MarketApp("Aerodrome", MarketCategory.SWAP, "aerodrome.finance", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_aerodrome),
        MarketApp("Kyber", MarketCategory.SWAP, "kyberswap.com", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_kyber),
        MarketApp("Velora", MarketCategory.SWAP, "app.velora.xyz", MarketChainFamily.ETHEREUM, "Ethereum", "Formerly ParaSwap", R.drawable.market_velora),
        MarketApp("SushiSwap", MarketCategory.SWAP, "www.sushi.com", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_sushi),
        MarketApp("QuickSwap", MarketCategory.SWAP, "quickswap.exchange", MarketChainFamily.ETHEREUM, "Polygon", null, R.drawable.market_quickswap),
        MarketApp("LFJ", MarketCategory.SWAP, "lfj.gg", MarketChainFamily.ETHEREUM, "Avalanche", "Formerly Trader Joe", R.drawable.market_lfj),
        MarketApp("Jupiter", MarketCategory.SWAP, "jup.ag", MarketChainFamily.SOLANA, "Solana", null, R.drawable.market_jupiter, passedTest = true),
        MarketApp("Raydium", MarketCategory.SWAP, "raydium.io", MarketChainFamily.SOLANA, "Solana", null, R.drawable.market_raydium, passedTest = true),
        MarketApp("Orca", MarketCategory.SWAP, "www.orca.so", MarketChainFamily.SOLANA, "Solana", null, R.drawable.market_orca),
        MarketApp("Meteora", MarketCategory.SWAP, "www.meteora.ag", MarketChainFamily.SOLANA, "Solana", null, R.drawable.market_meteora),
        MarketApp("Aave", MarketCategory.LEND_AND_BORROW, "app.aave.com", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_aave, passedTest = true),
        MarketApp("Spark", MarketCategory.LEND_AND_BORROW, "app.spark.finance", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_spark),
        MarketApp("Sky", MarketCategory.LEND_AND_BORROW, "app.sky.money", MarketChainFamily.ETHEREUM, "Ethereum", "Formerly Maker", R.drawable.market_sky, passedTest = true),
        MarketApp("Morpho", MarketCategory.LEND_AND_BORROW, "app.morpho.org", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_morpho),
        MarketApp("Compound", MarketCategory.LEND_AND_BORROW, "app.compound.xyz", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_compound, passedTest = true),
        MarketApp("Lista DAO", MarketCategory.LEND_AND_BORROW, "lista.org", MarketChainFamily.ETHEREUM, "Ethereum", "Lista Lending", R.drawable.market_lista),
        MarketApp("Fluid", MarketCategory.LEND_AND_BORROW, "fluid.io", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_fluid),
        MarketApp("Venus", MarketCategory.LEND_AND_BORROW, "venus.io", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_venus),
        MarketApp("Euler", MarketCategory.LEND_AND_BORROW, "app.euler.finance", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_euler),
        MarketApp("BENQI", MarketCategory.LEND_AND_BORROW, "app.benqi.fi", MarketChainFamily.ETHEREUM, "Avalanche", null, R.drawable.market_benqi),
        MarketApp("Kamino", MarketCategory.LEND_AND_BORROW, "kamino.com", MarketChainFamily.SOLANA, "Solana", null, R.drawable.market_kamino, passedTest = true),
        MarketApp("Jupiter Lend", MarketCategory.LEND_AND_BORROW, "jup.ag", MarketChainFamily.SOLANA, "Solana", "Same site as Jupiter", R.drawable.market_jupiter),
        MarketApp("Save", MarketCategory.LEND_AND_BORROW, "save.finance", MarketChainFamily.SOLANA, "Solana", "Formerly Solend", R.drawable.market_save),
        MarketApp("Lido", MarketCategory.STAKE, "stake.lido.fi", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_lido, passedTest = true),
        MarketApp("ether.fi", MarketCategory.STAKE, "www.ether.fi", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_etherfi),
        MarketApp("Rocket Pool", MarketCategory.STAKE, "stake.rocketpool.net", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_rocket),
        MarketApp("Stader Labs", MarketCategory.STAKE, "www.staderlabs.com", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_stader),
        MarketApp("Jito", MarketCategory.STAKE, "www.jito.network", MarketChainFamily.SOLANA, "Solana", null, R.drawable.market_jito, passedTest = true),
        MarketApp("Sanctum", MarketCategory.STAKE, "app.sanctum.so", MarketChainFamily.SOLANA, "Solana", null, R.drawable.market_sanctum),
        MarketApp("Marinade", MarketCategory.STAKE, "marinade.finance", MarketChainFamily.SOLANA, "Solana", null, R.drawable.market_marinade),
        MarketApp("Ethena", MarketCategory.YIELD, "app.ethena.fi", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_ethena),
        MarketApp("Pendle", MarketCategory.YIELD, "app.pendle.finance", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_pendle),
        MarketApp("Convex Finance", MarketCategory.YIELD, "www.convexfinance.com", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_convex),
        MarketApp("Yearn", MarketCategory.YIELD, "yearn.fi", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_yearn),
        MarketApp("Frax", MarketCategory.YIELD, "frax.com", MarketChainFamily.ETHEREUM, "Ethereum", "frxUSD", R.drawable.market_frax),
        MarketApp("Exponent", MarketCategory.YIELD, "www.exponent.finance", MarketChainFamily.SOLANA, "Solana", null, R.drawable.market_exponent),
        MarketApp("Symbiotic", MarketCategory.RESTAKING, "app.symbiotic.fi", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_symbiotic),
        MarketApp("Stargate", MarketCategory.BRIDGE, "stargate.finance", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_stargate),
        MarketApp("Across", MarketCategory.BRIDGE, "across.to", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_across),
        MarketApp("LI.FI", MarketCategory.BRIDGE, "li.fi", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_lifi),
        MarketApp("OpenSea", MarketCategory.NFTS, "opensea.io", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_opensea),
        MarketApp("Tensor", MarketCategory.NFTS, "www.tensor.trade", MarketChainFamily.SOLANA, "Solana", null, R.drawable.market_tensor),
        MarketApp("Magic Eden", MarketCategory.NFTS, "magiceden.io", MarketChainFamily.SOLANA, "Solana", null, null),
        MarketApp("ENS", MarketCategory.NAMES, "app.ens.domains", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_ens),
        MarketApp("SNS", MarketCategory.NAMES, "www.sns.id", MarketChainFamily.SOLANA, "Solana", "Solana Name Service", R.drawable.market_sns),
        MarketApp("Safe", MarketCategory.MULTISIG_AND_VOTING, "app.safe.global", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_safe),
        MarketApp("Snapshot", MarketCategory.MULTISIG_AND_VOTING, "snapshot.org", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_snapshot),
        MarketApp("Ondo", MarketCategory.REAL_WORLD_ASSETS, "ondo.finance", MarketChainFamily.ETHEREUM, "Ethereum", null, R.drawable.market_ondo),
    )

    /** The apps the marketplace lists: every candidate in a debug build, and only the apps that passed the automated tests in a release build. */
    fun listed(debug: Boolean): List<MarketApp> = if (debug) ALL else ALL.filter { it.passedTest }
}
