package app.lumio.ui.market

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.LumioApp
import app.lumio.home.Masking
import app.lumio.market.MarketApps
import app.lumio.market.MarketCategory
import app.lumio.market.MarketChip
import app.lumio.market.positions.Position
import app.lumio.market.positions.PositionAccount
import app.lumio.market.positions.PositionState
import app.lumio.market.positions.Positions
import app.lumio.ui.kit.RowStack
import java.math.BigDecimal
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The positions on the rows of a category page: their figures, their order, and their loading, failed, offline, hidden and empty states. */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class, qualifiers = "w360dp-h1400dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CategoryPositionsTest {

    @get:Rule
    val compose = createComposeRule()

    private val app: LumioApp get() = RuntimeEnvironment.getApplication() as LumioApp

    private val at = 49_320_000L // 13:42 UTC
    private val demo = PositionAccount("Demo 0", "0x1")
    private var retried = 0
    private var disclosed = 0
    private val opened = mutableListOf<String>()

    private fun supplied(usd: Double, asset: String = "USDC", amount: String = "2500") =
        PositionState.Has(listOf(Position.Supplied(demo, asset, BigDecimal(amount), usd)), at)

    private var shown by mutableStateOf(Positions())

    private fun show(
        positions: Positions,
        category: MarketCategory = MarketCategory.LEND_AND_BORROW,
        hidden: Boolean = false,
        addressReaders: List<String> = emptyList(),
        initialChip: MarketChip = MarketChip.ALL,
    ) {
        shown = positions
        compose.setContent {
            ClearAirTheme {
                RowStack(Modifier.verticalScroll(rememberScrollState())) {
                    CategoryScreen(
                        apps = MarketApps.ALL,
                        category = category,
                        initialChip = initialChip,
                        registry = app.registry,
                        positions = shown,
                        hidden = hidden,
                        onRetry = { retried++ },
                        onOpen = { opened += it.name },
                        nowMs = at + 120_000L,
                        zone = ZoneId.of("UTC"),
                        addressReaders = addressReaders,
                        onAddressDisclosureShown = { disclosed++ },
                    )
                }
            }
        }
    }

    private fun says(text: String, times: Int = 1) =
        compose.onAllNodesWithText(text, substring = true, useUnmergedTree = true).assertCountEquals(times)

    private fun topOf(text: String): Float = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y

    @Test
    fun appsWithAPositionLeadByValueThenTheFailedThenTheRest() {
        show(Positions(mapOf("Aave" to PositionState.Failed, "Spark" to PositionState.None, "Compound" to supplied(10.0), "Kamino" to supplied(900.0))))

        val order = listOf("Kamino", "Compound", "Aave", "Morpho", "Spark")
        assertEquals(order, order.sortedBy(::topOf))
        says("Supplied 2500 USDC", times = 0)
        says("Supplied 2,500 USDC", times = 2)
        says("$900.00")
        says("app.compound.xyz", times = 0)
    }

    /** The list is in order of use until every read has ended. */
    @Test
    fun whileReadingTheOrderStaysAndNoFigureShows() {
        show(Positions(mapOf("Compound" to PositionState.Loading, "Aave" to PositionState.Loading), reading = true))

        says("Reading positions…")
        assertEquals(listOf("Aave", "Compound"), listOf("Compound", "Aave").sortedBy(::topOf))
        says("$", times = 0)
        says("No position found", times = 0)
        says("app.aave.com")
    }

    @Test
    fun aStartingReadDisclosesTheAddressSendBeforeTheFigures() {
        show(
            Positions(mapOf("Aave" to PositionState.Loading), reading = true),
            addressReaders = listOf("Hyperliquid", "Lighter"),
        )

        says("To read positions, Lumio sends every Ethereum account address to Hyperliquid and Lighter. Reading positions…")
    }

    @Test
    fun aChipWithNoAppStillShowsTheAddressDisclosure() {
        show(
            Positions(mapOf("Hyperliquid" to PositionState.Loading)),
            category = MarketCategory.RESTAKING,
            initialChip = MarketChip.SOLANA,
            addressReaders = listOf("Hyperliquid", "Lighter"),
        )

        says("To read positions, Lumio sends every Ethereum account address to Hyperliquid and Lighter.")
        says("No Solana App")
        assertTrue("the chip with no app did not report the disclosure", disclosed > 0)
    }

    @Test
    fun aFailedReadSaysSoAndRetryReadsAgain() {
        show(Positions(mapOf("Aave" to PositionState.Failed)))

        says("Positions could not be read.")
        says("No position found", times = 0)
        compose.onNodeWithText("Retry").performClick()
        assertEquals(1, retried)
        // Retry is its own press: the row it sits in does not open the app.
        assertEquals(emptyList<String>(), opened)
    }

    /** The testnet side reads nothing, so a row of an app with a reader has no state, says that its positions are not read, and still opens. */
    @Test
    fun aRowOfAnAppWithNoStateSaysItIsNotReadAndOpensIt() {
        show(Positions())

        compose.onNodeWithText("app.aave.com · Positions not read").fetchSemanticsNode()
        compose.onNodeWithText("Aave").performClick()
        assertEquals(listOf("Aave"), opened)
    }

    @Test
    fun offlineOffersNoRetry() {
        show(Positions(mapOf("Aave" to PositionState.Failed), offline = true))

        says("Positions could not be read.")
        says("Retry", times = 0)
    }

    @Test
    fun anEarlierFigureKeepsItsTimeAndOffersRetry() {
        show(Positions(mapOf("Aave" to supplied(12857.1, "WETH", "3").copy(readAgainFailed = true))))

        says("Supplied 3 WETH")
        says("Not read again. As of 13:42.")
        compose.onNodeWithText("Retry").performClick()
        assertEquals(1, retried)
    }

    @Test
    fun nothingFoundIsSaidOnlyOfAnAppThatWasRead() {
        show(Positions(mapOf("Aave" to PositionState.None, "Spark" to PositionState.Loading)))

        says("No position found", times = 1)
        compose.onNodeWithText("app.morpho.org · Positions not read").fetchSemanticsNode()
        // Spark is being read and has no answer yet, so nothing is claimed about it.
        compose.onNodeWithText("app.spark.finance").fetchSemanticsNode()
    }

    @Test
    fun hiddenBalancesMaskEveryAmount() {
        show(Positions(mapOf("Aave" to supplied(12857.1, "WETH", "3"))), hidden = true)

        says(Masking.MASK)
        says("WETH", times = 0)
        says("12,857", times = 0)
    }

    @Test
    fun aCategoryWithoutPositionsShowsNoneAndSwapSaysWhy() {
        show(Positions(mapOf("Uniswap" to supplied(10.0))), category = MarketCategory.SWAP)

        says("A swap leaves no standing position. Lumio does not read open limit orders; an app can still hold one.")
        says("Positions not read", times = 0)
        says("Supplied", times = 0)
    }
}
