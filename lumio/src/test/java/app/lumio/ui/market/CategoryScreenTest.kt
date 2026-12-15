package app.lumio.ui.market

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.LumioApp
import app.lumio.LumioRoute
import app.lumio.NetworkSelection
import app.lumio.market.MarketApps
import app.lumio.market.MarketCategory
import app.lumio.market.MarketChainFamily
import app.lumio.market.MarketChip
import app.lumio.market.appsUnder
import app.lumio.marketRoutes
import app.lumio.ui.kit.RowStack
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.rules.TemporaryFolder
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The marketplace's category pages and More: the apps of each, their grouping and chain marks, the chain with no app, and what Back keeps. */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class, qualifiers = "w360dp-h1400dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CategoryScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val app: LumioApp get() = RuntimeEnvironment.getApplication() as LumioApp

    @get:Rule
    val tmp = TemporaryFolder()

    @After
    fun lock() {
        app.vaultGate.lock()
    }

    /** Opens an empty vault. A category page is reached with a vault open, and its redirect to the gate needs a session. */
    private fun openVault() = runBlocking {
        val vault = Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))
        assertEquals(CreateResult.Created, vault.create(PASSWORD.toCharArray()))
        val opened = vault.unlock(PASSWORD.toCharArray()) as UnlockResult.Unlocked
        assertTrue(app.vaultGate.adopt(opened.session, app.vaultGate.unlockEpoch()))
    }

    private var shown by mutableStateOf(MarketCategory.SWAP to MarketChip.ALL)

    private fun show(category: MarketCategory, chip: MarketChip = MarketChip.ALL) {
        shown = category to chip
        compose.setContent {
            ClearAirTheme {
                key(shown) {
                    RowStack(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        CategoryScreen(apps = MarketApps.ALL, category = shown.first, initialChip = shown.second, registry = app.registry)
                    }
                }
            }
        }
    }

    private fun open(category: MarketCategory, chip: MarketChip = MarketChip.ALL) {
        shown = category to chip
        compose.waitForIdle()
    }

    private fun assertMarks(network: String, count: Int) =
        compose.onAllNodesWithContentDescription(network, useUnmergedTree = true).assertCountEquals(count)

    private fun topOf(text: String): Float = compose.onNodeWithText(text).fetchSemanticsNode().positionInRoot.y

    @Test
    fun eachCategoryListsExactlyItsAppsOnce() {
        show(MarketCategory.TRADE_PERPS)

        MarketCategory.entries.forEach { category ->
            MarketChip.entries.forEach { chip ->
                open(category, chip)
                val listed = appsUnder(MarketApps.ALL, category, chip).map { it.name }.toSet()
                MarketApps.ALL.map { it.name }.forEach { name ->
                    compose.onAllNodesWithText(name).assertCountEquals(if (name in listed) 1 else 0)
                }
            }
        }
    }

    @Test
    fun aPageWithoutPositionsListsItsAppsInTheApprovedOrder() {
        show(MarketCategory.TRADE_PERPS)

        listOf(
            MarketCategory.TRADE_PERPS to "Hyperliquid, Lighter, Aster, dYdX, GMX, Drift, Pacifica, Gains, Phoenix",
            MarketCategory.LEND_AND_BORROW to "Aave, Morpho, Spark, Sky, Kamino, Compound, Jupiter Lend, Lista DAO, Fluid, Euler, Venus, BENQI, Save",
            MarketCategory.STAKE to "Lido, ether.fi, Jito, Rocket Pool, Marinade, Sanctum, Stader Labs",
        ).forEach { (category, names) ->
            open(category)
            val order = names.split(", ")
            assertEquals(appsUnder(MarketApps.ALL, category, MarketChip.ALL).map { it.name }.toSet(), order.toSet())
            assertEquals(order, order.sortedBy(::topOf))
        }
    }

    @Test
    fun aRowNamesItsDomainItsNoteAndAnotherNetwork() {
        show(MarketCategory.SWAP)

        compose.onNodeWithText("app.uniswap.org").fetchSemanticsNode()
        compose.onNodeWithText("app.velora.xyz · Formerly ParaSwap").fetchSemanticsNode()
        compose.onNodeWithText("quickswap.exchange · Polygon").fetchSemanticsNode()
        compose.onNodeWithText("lfj.gg · Formerly Trader Joe · Avalanche").fetchSemanticsNode()
    }

    @Test
    fun aGroupedCategoryHeadsEachChainFamilyAndMarksNoLogo() {
        show(MarketCategory.SWAP)

        val order = listOf("ETHEREUM AND EVM CHAINS", "Uniswap", "LFJ", "SOLANA", "Jupiter")
        assertEquals(order.map(::topOf).sorted(), order.map(::topOf))
        assertMarks("Ethereum", 0)
        assertMarks("Solana", 0)

        compose.onNodeWithText("Solana").performClick()

        compose.onAllNodesWithText("ETHEREUM AND EVM CHAINS").assertCountEquals(0)
        compose.onNodeWithText("SOLANA").fetchSemanticsNode()
    }

    @Test
    fun aSingleListMarksEachLogoWithItsChainUnderAllOnly() {
        show(MarketCategory.LEND_AND_BORROW)
        val lend = MarketApps.ALL.filter { it.category == MarketCategory.LEND_AND_BORROW }

        compose.onAllNodesWithText("SOLANA").assertCountEquals(0)
        compose.onAllNodesWithText("ETHEREUM AND EVM CHAINS").assertCountEquals(0)
        assertMarks("Ethereum", lend.count { it.network == "Ethereum" })
        assertMarks("Solana", lend.count { it.chainFamily == MarketChainFamily.SOLANA })
        assertMarks("Avalanche", 1)

        compose.onNodeWithText("Ethereum").performClick()

        assertMarks("Ethereum", 0)
        assertMarks("Avalanche", 0)
    }

    @Test
    fun onlyTradePerpsSaysAScanCanBeNeededForEveryOrder() {
        show(MarketCategory.TRADE_PERPS)

        compose.onNodeWithText("Trading can need a scan for every order. $APP_NOTE").fetchSemanticsNode()
        open(MarketCategory.STAKE)
        compose.onNodeWithText(APP_NOTE).fetchSemanticsNode()
    }

    @Test
    fun aChainWithNoListedAppSaysSoAndOffersAllChains() {
        show(MarketCategory.RESTAKING, MarketChip.SOLANA)

        MarketCategory.entries.forEach { category ->
            open(category, MarketChip.SOLANA)
            val none = appsUnder(MarketApps.ALL, category, MarketChip.SOLANA).isEmpty()
            compose.onAllNodesWithText("No Solana App").assertCountEquals(if (none) 1 else 0)
            compose.onAllNodesWithText("Lumio lists no Solana app for ${category.label}. To open a site, type its web address on Explore.")
                .assertCountEquals(if (none) 1 else 0)
        }

        open(MarketCategory.RESTAKING, MarketChip.SOLANA)
        compose.onNodeWithText("Show All Chains").performClick()

        compose.onNodeWithText("All").assertIsSelected()
        compose.onNodeWithText("Symbiotic").fetchSemanticsNode()
        compose.onAllNodesWithText("No Solana App").assertCountEquals(0)
    }

    private lateinit var nav: NavHostController

    /** The Explore page and the marketplace's routes. The page is drawn without its tab's shell, so the test opens no vault and starts no read. */
    private fun showRoutes() {
        openVault()
        compose.setContent {
            ClearAirTheme {
                val controller = rememberNavController().also { nav = it }
                NavHost(navController = controller, startDestination = LumioRoute.EXPLORE) {
                    composable(LumioRoute.EXPLORE) {
                        ExploreMarketScreen(
                            apps = MarketApps.ALL,
                            recent = emptyList(),
                            onClear = {},
                            onNetwork = {},
                            onArticle = {},
                            onCategory = { category, chip -> controller.navigate(LumioRoute.category(category, chip)) },
                            onMore = { chip -> controller.navigate(LumioRoute.more(chip)) },
                            readerApps = emptySet(),
                        )
                    }
                    marketRoutes(navController = controller, gate = app.vaultGate, selection = NetworkSelection(), listVersion = 0, onLock = {})
                    composable(ABOVE) { Text("Above") }
                }
            }
        }
    }

    private fun back() {
        compose.onNodeWithContentDescription("Back", substring = true).performClick()
        compose.waitForIdle()
    }

    @Test
    fun aCategoryOpensWithTheChipOfExploreAndAChipChangeIsNotAStepBack() {
        showRoutes()
        compose.onNodeWithText("Solana").performClick()

        compose.onNodeWithText("Swap").performClick()
        compose.onNodeWithText("Solana").assertIsSelected()
        compose.onNodeWithText("Jupiter").fetchSemanticsNode()
        compose.onNodeWithText("All").performClick()
        compose.onNodeWithText("Uniswap").fetchSemanticsNode()
        back()

        compose.onNodeWithText("Solana").assertIsSelected()
        compose.onNodeWithText("Search or type a web address").fetchSemanticsNode()
    }

    @Test
    fun moreKeepsItsChipWhenACategoryCloses() {
        showRoutes()
        compose.onNodeWithText("More").performClick()
        compose.onNodeWithText("Ethereum").performClick()
        compose.onNodeWithText("Ethena, Pendle, Convex Finance and 2 more").fetchSemanticsNode()

        compose.onNodeWithText("Yield").performClick()
        compose.onNodeWithText("Ethereum").assertIsSelected()
        compose.onNodeWithText("Solana").performClick()
        compose.onNodeWithText("Exponent").fetchSemanticsNode()
        back()

        compose.onNodeWithText("Ethereum").assertIsSelected()
        compose.onNodeWithText("Ethena, Pendle, Convex Finance and 2 more").fetchSemanticsNode()
    }

    @Test
    fun moreListsOnlyTheCategoriesWithAnAppUnderTheChip() {
        showRoutes()
        compose.onNodeWithText("Solana").performClick()

        compose.onNodeWithText("More").performClick()

        compose.onNodeWithText("Yield").fetchSemanticsNode()
        compose.onNodeWithText("Tensor, Magic Eden").fetchSemanticsNode()
        compose.onNodeWithText("Names").fetchSemanticsNode()
        listOf("Restaking", "Bridge", "Multisig and Voting", "Real-World Assets").forEach { compose.onAllNodesWithText(it).assertCountEquals(0) }
    }

    @Test
    @Config(qualifiers = "w360dp-h480dp-xhdpi")
    fun aCategoryKeepsItsFilterAndScrollUnderTheNextScreen() {
        showRoutes()
        compose.runOnIdle { nav.navigate(LumioRoute.category(MarketCategory.SWAP, MarketChip.ALL)) }
        compose.onNodeWithText("Ethereum").performClick()
        compose.onNodeWithText(APP_NOTE).performScrollTo()
        val scrolled = topOf(APP_NOTE)

        compose.runOnIdle { nav.navigate(ABOVE) }
        compose.onNodeWithText("Above").fetchSemanticsNode()
        compose.runOnIdle { nav.popBackStack() }

        compose.onNodeWithText(APP_NOTE).assertIsDisplayed()
        assertEquals(scrolled, topOf(APP_NOTE), 0.5f)
        compose.onAllNodesWithText("SOLANA").assertCountEquals(0)
    }

    private companion object {
        const val ABOVE = "above"
        const val PASSWORD = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
    }
}
