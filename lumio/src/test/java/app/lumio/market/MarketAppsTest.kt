package app.lumio.market

import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Test

class MarketAppsTest {
    private data class Entry(val name: String, val category: MarketCategory, val domain: String, val chain: String)

    private val table = listOf(
        Entry("Hyperliquid", MarketCategory.TRADE_PERPS, "app.hyperliquid.xyz", "Ethereum"),
        Entry("Lighter", MarketCategory.TRADE_PERPS, "app.lighter.xyz", "Ethereum"),
        Entry("Aster", MarketCategory.TRADE_PERPS, "www.asterdex.com", "Ethereum"),
        Entry("GMX", MarketCategory.TRADE_PERPS, "app.gmx.io", "Ethereum"),
        Entry("dYdX", MarketCategory.TRADE_PERPS, "dydx.trade", "Ethereum"),
        Entry("Gains", MarketCategory.TRADE_PERPS, "gains.trade", "Ethereum"),
        Entry("Drift", MarketCategory.TRADE_PERPS, "app.drift.trade", "Solana"),
        Entry("Phoenix", MarketCategory.TRADE_PERPS, "www.phoenix.trade", "Solana"),
        Entry("Pacifica", MarketCategory.TRADE_PERPS, "app.pacifica.fi", "Solana"),
        Entry("Uniswap", MarketCategory.SWAP, "app.uniswap.org", "Ethereum"),
        Entry("PancakeSwap", MarketCategory.SWAP, "pancake.xyz", "Ethereum"),
        Entry("1inch", MarketCategory.SWAP, "1inch.com", "Ethereum"),
        Entry("CoW Swap", MarketCategory.SWAP, "swap.cow.fi", "Ethereum"),
        Entry("Curve", MarketCategory.SWAP, "www.curve.finance", "Ethereum"),
        Entry("Aerodrome", MarketCategory.SWAP, "aerodrome.finance", "Ethereum"),
        Entry("Kyber", MarketCategory.SWAP, "kyberswap.com", "Ethereum"),
        Entry("Velora", MarketCategory.SWAP, "app.velora.xyz", "Ethereum"),
        Entry("SushiSwap", MarketCategory.SWAP, "www.sushi.com", "Ethereum"),
        Entry("QuickSwap", MarketCategory.SWAP, "quickswap.exchange", "Polygon"),
        Entry("LFJ", MarketCategory.SWAP, "lfj.gg", "Avalanche"),
        Entry("Jupiter", MarketCategory.SWAP, "jup.ag", "Solana"),
        Entry("Raydium", MarketCategory.SWAP, "raydium.io", "Solana"),
        Entry("Orca", MarketCategory.SWAP, "www.orca.so", "Solana"),
        Entry("Meteora", MarketCategory.SWAP, "www.meteora.ag", "Solana"),
        Entry("Aave", MarketCategory.LEND_AND_BORROW, "app.aave.com", "Ethereum"),
        Entry("Spark", MarketCategory.LEND_AND_BORROW, "app.spark.finance", "Ethereum"),
        Entry("Sky", MarketCategory.LEND_AND_BORROW, "app.sky.money", "Ethereum"),
        Entry("Morpho", MarketCategory.LEND_AND_BORROW, "app.morpho.org", "Ethereum"),
        Entry("Compound", MarketCategory.LEND_AND_BORROW, "app.compound.xyz", "Ethereum"),
        Entry("Lista DAO", MarketCategory.LEND_AND_BORROW, "lista.org", "Ethereum"),
        Entry("Fluid", MarketCategory.LEND_AND_BORROW, "fluid.io", "Ethereum"),
        Entry("Venus", MarketCategory.LEND_AND_BORROW, "venus.io", "Ethereum"),
        Entry("Euler", MarketCategory.LEND_AND_BORROW, "app.euler.finance", "Ethereum"),
        Entry("BENQI", MarketCategory.LEND_AND_BORROW, "app.benqi.fi", "Avalanche"),
        Entry("Kamino", MarketCategory.LEND_AND_BORROW, "kamino.com", "Solana"),
        Entry("Jupiter Lend", MarketCategory.LEND_AND_BORROW, "jup.ag", "Solana"),
        Entry("Save", MarketCategory.LEND_AND_BORROW, "save.finance", "Solana"),
        Entry("Lido", MarketCategory.STAKE, "stake.lido.fi", "Ethereum"),
        Entry("ether.fi", MarketCategory.STAKE, "www.ether.fi", "Ethereum"),
        Entry("Rocket Pool", MarketCategory.STAKE, "stake.rocketpool.net", "Ethereum"),
        Entry("Stader Labs", MarketCategory.STAKE, "www.staderlabs.com", "Ethereum"),
        Entry("Jito", MarketCategory.STAKE, "www.jito.network", "Solana"),
        Entry("Sanctum", MarketCategory.STAKE, "app.sanctum.so", "Solana"),
        Entry("Marinade", MarketCategory.STAKE, "marinade.finance", "Solana"),
        Entry("Ethena", MarketCategory.YIELD, "app.ethena.fi", "Ethereum"),
        Entry("Pendle", MarketCategory.YIELD, "app.pendle.finance", "Ethereum"),
        Entry("Convex Finance", MarketCategory.YIELD, "www.convexfinance.com", "Ethereum"),
        Entry("Yearn", MarketCategory.YIELD, "yearn.fi", "Ethereum"),
        Entry("Frax", MarketCategory.YIELD, "frax.com", "Ethereum"),
        Entry("Exponent", MarketCategory.YIELD, "www.exponent.finance", "Solana"),
        Entry("Symbiotic", MarketCategory.RESTAKING, "app.symbiotic.fi", "Ethereum"),
        Entry("Stargate", MarketCategory.BRIDGE, "stargate.finance", "Ethereum"),
        Entry("Across", MarketCategory.BRIDGE, "across.to", "Ethereum"),
        Entry("LI.FI", MarketCategory.BRIDGE, "li.fi", "Ethereum"),
        Entry("OpenSea", MarketCategory.NFTS, "opensea.io", "Ethereum"),
        Entry("Tensor", MarketCategory.NFTS, "www.tensor.trade", "Solana"),
        Entry("Magic Eden", MarketCategory.NFTS, "magiceden.io", "Solana"),
        Entry("ENS", MarketCategory.NAMES, "app.ens.domains", "Ethereum"),
        Entry("SNS", MarketCategory.NAMES, "www.sns.id", "Solana"),
        Entry("Safe", MarketCategory.MULTISIG_AND_VOTING, "app.safe.global", "Ethereum"),
        Entry("Snapshot", MarketCategory.MULTISIG_AND_VOTING, "snapshot.org", "Ethereum"),
        Entry("Ondo", MarketCategory.REAL_WORLD_ASSETS, "ondo.finance", "Ethereum"),
    )

    @Test
    fun theSixtyTwoEntriesMatchTheApprovedTable() {
        assertEquals(table, MarketApps.ALL.map { Entry(it.name, it.category, it.domain, it.network) })
    }

    @Test
    fun domainsAreLowerCaseAndUniqueExceptJupiterAndJupiterLendOnOneOrigin() {
        assertTrue(MarketApps.ALL.all { it.domain == it.domain.lowercase() })
        assertEquals(setOf("jup.ag"), MarketApps.ALL.groupBy { it.domain }.filterValues { it.size > 1 }.keys)
    }

    @Test
    fun everyEntryButMagicEdenHasALogo() {
        assertEquals(listOf("Magic Eden"), MarketApps.ALL.filter { it.logo == null }.map { it.name })
    }

    /**
     * The apps of the results table of #3886 whose result is passed, by name. An app joins this list in the same pull request that sets its passedTest
     * flag, so the flags and the results table cannot drift apart.
     */
    private val passedApps: Set<String> = setOf(
        "Uniswap", "PancakeSwap", "1inch", "CoW Swap", "Jupiter", "Raydium", "Hyperliquid", "Lighter", "GMX", "Aave", "Compound", "Sky", "Kamino",
        "Lido", "Jito",
    )

    @Test
    fun theFlagsAreSetForExactlyTheAppsOfTheResultsTable() {
        assertEquals(passedApps, MarketApps.ALL.filter { it.passedTest }.map { it.name }.toSet())
        // GMX and Drift keys can only trade (#3876). Hyperliquid and Lighter may keep one although theirs are not proven trade-only
        // (Decision (2026-12-16)). Phoenix stays off, its position authority can swap collateral away.
        assertEquals(listOf("Hyperliquid", "Lighter", "GMX", "Drift"), MarketApps.ALL.filter { it.tradingKeyAllowed }.map { it.name })
    }

    @Test
    fun aReleaseBuildListsTheAppsOfTheResultsTableAndADebugBuildListsEveryCandidate() {
        assertEquals(MarketApps.ALL.filter { it.name in passedApps }, MarketApps.listed(debug = false))
        assertEquals(MarketApps.ALL, MarketApps.listed(debug = true))
    }
}
