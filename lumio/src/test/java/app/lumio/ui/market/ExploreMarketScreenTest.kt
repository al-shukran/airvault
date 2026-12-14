package app.lumio.ui.market

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.market.MarketApps
import app.lumio.market.MarketCategory
import app.lumio.market.MarketChainFamily
import app.lumio.market.MarketApp
import app.lumio.market.RecentSite
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The marketplace's Explore page: the names of each task row, the chip filter, the order of the blocks, Recent, and the debug switch. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h1400dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExploreMarketScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private fun show(apps: List<MarketApp> = MarketApps.ALL, recent: List<RecentSite> = emptyList(), onClear: () -> Unit = {}) {
        compose.setContent {
            ClearAirTheme {
                ExploreMarketScreen(apps = apps, recent = recent, onClear = onClear, onNetwork = {}, onArticle = {})
            }
        }
    }

    @Test
    fun aTaskNamesItsFirstThreeAppsAndCountsTheRest() {
        show()

        compose.onNodeWithText("Hyperliquid, Lighter, Aster and 6 more").fetchSemanticsNode()
        compose.onNodeWithText("Uniswap, PancakeSwap, 1inch and 12 more").fetchSemanticsNode()
        compose.onNodeWithText("Aave, Spark, Sky and 10 more").fetchSemanticsNode()
        compose.onNodeWithText("Lido, ether.fi, Rocket Pool and 4 more").fetchSemanticsNode()
        compose.onNodeWithText("Yield, Restaking, Bridge, NFTs, Names, Multisig and Voting, Real-World Assets").fetchSemanticsNode()
    }

    @Test
    fun theSolanaChipShowsOnlySolanaApps() {
        show()

        compose.onNodeWithText("Solana").performClick()

        compose.onNodeWithText("Drift, Phoenix, Pacifica").fetchSemanticsNode()
        compose.onNodeWithText("Jupiter, Raydium, Orca and 1 more").fetchSemanticsNode()
        compose.onNodeWithText("Kamino, Jupiter Lend, Save").fetchSemanticsNode()
        compose.onNodeWithText("Jito, Sanctum, Marinade").fetchSemanticsNode()
        compose.onNodeWithText("Yield, NFTs, Names").fetchSemanticsNode()
        compose.onAllNodesWithText("Hyperliquid, Lighter, Aster and 6 more").assertCountEquals(0)
    }

    @Test
    fun aTaskWithNoAppUnderTheChipIsNotShown() {
        show(apps = MarketApps.ALL.filter { it.category != MarketCategory.STAKE || it.chainFamily == MarketChainFamily.ETHEREUM })

        compose.onNodeWithText("Solana").performClick()

        compose.onAllNodesWithText("Stake").assertCountEquals(0)
        compose.onNodeWithText("Lend and Borrow").fetchSemanticsNode()
    }

    @Test
    fun theBlocksAreInTheDesignOrder() {
        show(recent = listOf(RecentSite("beefy.finance", 1L)))

        val order = listOf(
            "Search or type a web address",
            "Trade Perps",
            "More",
            "Each app is another company's website. A listing is not a safety check.",
            "Network",
            "Recent",
            "Learn AirVault",
        )
        val tops = order.map { compose.onNodeWithText(it, ignoreCase = true).fetchSemanticsNode().positionInRoot.y }
        assertEquals(tops.sorted(), tops)
    }

    @Test
    fun recentShowsAtMostFiveSitesAndUnlistedSitesSayNotInLumio() {
        val sites = (6 downTo 1).map { RecentSite("site$it.example", it.toLong()) }
        show(recent = sites)

        compose.onNodeWithText("Clear").fetchSemanticsNode()
        compose.onNodeWithText("site6.example").fetchSemanticsNode()
        compose.onNodeWithText("site2.example").fetchSemanticsNode()
        compose.onAllNodesWithText("site1.example").assertCountEquals(0)
        compose.onAllNodesWithText("Not in Lumio's list").assertCountEquals(5)
    }

    @Test
    fun recentIsNotShownWhenItIsEmpty() {
        show(recent = emptyList())

        compose.onAllNodesWithText("Recent", ignoreCase = true).assertCountEquals(0)
        compose.onNodeWithText("Trade Perps").fetchSemanticsNode()
    }

    @Test
    fun theMarketIsOnlyInDebugBuilds() {
        assertTrue(exploreShowsMarket(debug = true))
        assertFalse(exploreShowsMarket(debug = false))
    }
}
