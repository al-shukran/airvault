package app.lumio.ui.market

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.ui.kit.ROW_CHEVRON_TAG
import app.lumio.market.positions.AreaSummary
import app.lumio.market.positions.Position
import app.lumio.market.positions.PositionAccount
import app.lumio.market.positions.PositionArea
import app.lumio.market.positions.PositionState
import app.lumio.market.positions.Positions
import java.math.BigDecimal
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The states of an app's row and of an Explore task row. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h2000dp")
class PositionRowsTest {
    @get:Rule
    val compose = createComposeRule()

    private val at = 49_320_000L // 13:42 UTC
    private val held = PositionState.Has(listOf(Position.Supplied(PositionAccount("Demo 0", "0x1020"), "WETH", BigDecimal("3"), 12857.1)), at)
    private val staked = listOf(Position.Staked(PositionAccount("Demo 0", "0x1020"), "ETH", BigDecimal("2"), null))
    private var opened = 0
    private var retried = 0

    private fun row(state: PositionState, hidden: Boolean = false, offline: Boolean = false) = compose.setContent {
        ClearAirTheme {
            PositionAppRow("Aave", "app.aave.com", state, hidden, offline, at, { opened++ }, { retried++ }, zone = ZoneId.of("UTC"))
        }
    }

    private fun text(value: String) = compose.onNodeWithText(value, substring = true)

    @Test
    fun aPositionShowsItsFiguresWithoutTheDomain() {
        row(held)
        text("Supplied 3 WETH").assertIsDisplayed()
        text("$12,857.10").assertIsDisplayed()
        text("app.aave.com").assertDoesNotExist()
    }

    @Test
    fun hiddenBalancesShowNoAmount() {
        row(held, hidden = true)
        text("••••••").assertIsDisplayed()
        text("12,857").assertDoesNotExist()
        text("3 WETH").assertDoesNotExist()
    }

    @Test
    fun earlierFiguresShowTheirTimeAndRetry() {
        row(held.copy(readAgainFailed = true))
        text("◆ Not read again. As of 13:42.").assertIsDisplayed()
        compose.onNodeWithText("Retry").performClick()
        assertEquals(1, retried)
        assertEquals(0, opened)
    }

    @Test
    fun aFailedReadSaysSoAndOffersRetry() {
        row(PositionState.Failed)
        text("◆ Positions could not be read.").assertIsDisplayed()
        compose.onNodeWithText("Retry").performClick()
        assertEquals(1, retried)
    }

    @Test
    fun offlineOffersNoRetry() {
        row(PositionState.Failed, offline = true)
        text("◆ Positions could not be read.").assertIsDisplayed()
        text("Retry").assertDoesNotExist()
    }

    @Test
    fun loadingShowsABarAndNoFigure() {
        row(PositionState.Loading)
        compose.onNodeWithTag(POSITION_LOADING_TAG, useUnmergedTree = true).assertExists()
        text("$").assertDoesNotExist()
    }

    @Test
    fun nothingFoundIsSaid() {
        row(PositionState.None)
        text("app.aave.com · No position found in the Ethereum lending markets Lumio reads").assertIsDisplayed()
    }

    @Test
    fun kaminoNamesWhatWasReadAndWhatWasNot() {
        compose.setContent {
            ClearAirTheme { PositionAppRow("Kamino", "kamino.com", PositionState.None, false, false, at, {}, {}) }
        }
        text("kamino.com · No position found in lending markets. Earn vaults and liquidity strategies are not read").assertIsDisplayed()
    }

    @Test
    fun anAppWithNoReaderIsMarked() {
        row(PositionState.NotRead)
        text("app.aave.com · Positions not read").assertIsDisplayed()
    }

    private fun taskRow(summary: AreaSummary) = compose.setContent {
        ClearAirTheme {
            PositionTaskRow("Lend and Borrow", "Aave, Spark, Sky and 10 more", PositionArea.LEND, summary, false, at, {}, zone = ZoneId.of("UTC"))
        }
    }

    @Test
    fun aTotalThatMissesAnAppSaysSo() {
        taskRow(AreaSummary.Held(listOf("Compound"), listOf("Aave"), emptyList(), held.positions))
        text("◆ Aave could not be read").assertIsDisplayed()
        text("Incomplete").assertIsDisplayed()
        text("$12,857.10").assertIsDisplayed()
    }

    @Test
    fun aCompleteTotalNamesItsApps() {
        taskRow(AreaSummary.Held(listOf("Aave"), emptyList(), emptyList(), held.positions))
        text("In Aave").assertIsDisplayed()
        text("Incomplete").assertDoesNotExist()
    }

    @Test
    fun anUnreadAreaShowsNoFigure() {
        taskRow(AreaSummary.Unread)
        text("◆ Positions could not be read").assertIsDisplayed()
        text("$").assertDoesNotExist()
    }

    @Test
    fun whileReadingRetryIsReadingAgainAndTakesItsTap() {
        var state by mutableStateOf<PositionState>(PositionState.Failed)
        compose.setContent {
            ClearAirTheme {
                PositionAppRow("Aave", "app.aave.com", state, false, false, at, { opened++ }, { retried++ }, zone = ZoneId.of("UTC"), reading = true)
            }
        }
        for (next in listOf(PositionState.Failed, held.copy(readAgainFailed = true))) {
            state = next
            text("◆").assertIsDisplayed()
            text("Retry").assertDoesNotExist()
            // Its own node, announced politely: merged into the row, the node found would be the row's.
            compose.onNodeWithText("Reading again…")
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
                .performClick()
        }
        assertEquals(0, opened)
        assertEquals(0, retried)
    }

    @Test
    fun readingAgainTakesTheRoomOfRetry() {
        var state by mutableStateOf<PositionState>(PositionState.Failed)
        var reading by mutableStateOf(false)
        var fontScale by mutableFloatStateOf(1f)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                ClearAirTheme {
                    PositionAppRow("Aave", "app.aave.com", state, false, false, at, {}, {}, Modifier.testTag("row"), ZoneId.of("UTC"), reading = reading)
                }
            }
        }
        for (scale in listOf(1f, 2f)) {
            for (next in listOf(PositionState.Failed, held.copy(readAgainFailed = true))) {
                fontScale = scale
                state = next
                reading = false
                val retry = compose.onNodeWithTag("row").getBoundsInRoot().height
                reading = true
                assertEquals("$next at $scale", retry, compose.onNodeWithTag("row").getBoundsInRoot().height)
            }
        }
    }

    private fun colorOf(value: String): Color {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(value, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return layouts.single().layoutInput.style.color
    }

    @Test
    fun whileReadingFiguresAreShownAsEarlierOnes() {
        var reading by mutableStateOf(false)
        var ink = Color.Unspecified
        var ink2 = Color.Unspecified
        compose.setContent {
            ClearAirTheme {
                ink = LocalClearAirPalette.current.ink
                ink2 = LocalClearAirPalette.current.ink2
                PositionAppRow("Aave", "app.aave.com", held, false, false, at, {}, {}, reading = reading)
                val summary = AreaSummary.Held(listOf("Aave"), emptyList(), emptyList(), held.positions)
                PositionTaskRow("Lend and Borrow", "Aave", PositionArea.STAKE, summary.copy(positions = staked), false, at, {}, reading = reading)
            }
        }
        for (value in listOf("$12,857.10", "2 ETH")) assertEquals(value, ink, colorOf(value))
        reading = true
        for (value in listOf("$12,857.10", "2 ETH")) assertEquals(value, ink2, colorOf(value))
    }

    @Test
    fun aSwitchedOffNetworkIsNamedOnTheRowWithoutRetry() {
        var networks by mutableStateOf(listOf("Ethereum"))
        compose.setContent {
            ClearAirTheme {
                PositionAppRow("GMX", "app.gmx.io", PositionState.NetworkOff(networks), false, false, at, {}, {})
            }
        }
        text("app.gmx.io · Ethereum is off").assertIsDisplayed()
        networks = listOf("Arbitrum One", "Avalanche")
        text("app.gmx.io · Arbitrum One and Avalanche are off").assertIsDisplayed()
        networks = listOf("Arbitrum One", "Avalanche", "MegaETH")
        text("app.gmx.io · Arbitrum One, Avalanche and MegaETH are off").assertIsDisplayed()
        text("Retry").assertDoesNotExist()
    }

    @Test
    fun theLineAboveACategorySaysReadingOnlyWhereNoRowDoes() {
        var positions by mutableStateOf(Positions(mapOf("Aave" to held), reading = true))
        compose.setContent { ClearAirTheme { ReadingPositions(listOf("Aave"), positions) } }
        text("Reading positions…").assertIsDisplayed()
        positions = positions.copy(reading = false)
        text("Reading positions…").assertDoesNotExist()
        for (says in listOf(PositionState.Failed, held.copy(readAgainFailed = true))) {
            positions = Positions(mapOf("Aave" to says), reading = true)
            text("Reading positions…").assertDoesNotExist()
        }
        positions = Positions(mapOf("Aave" to PositionState.Loading))
        text("Reading positions…").assertIsDisplayed()
    }

    @Test
    fun theFirstFigureLeadsAndTheNextIsSecondary() {
        var ink = Color.Unspecified
        var ink2 = Color.Unspecified
        compose.setContent {
            ClearAirTheme {
                ink = LocalClearAirPalette.current.ink
                ink2 = LocalClearAirPalette.current.ink2
                val owed = Position.Borrowed(PositionAccount("Demo 0", "0x1020"), "USDC", BigDecimal("4000"), 4000.0)
                val summary = AreaSummary.Held(listOf("Aave"), emptyList(), emptyList(), held.positions + owed)
                PositionTaskRow("Lend and Borrow", "Aave", PositionArea.LEND, summary, false, at, {})
            }
        }
        assertEquals(ink, colorOf("$12,857.10"))
        assertEquals(ink2, colorOf("$4,000.00 owed"))
    }

    @Test
    fun atTwiceTheFontSizeTheFiguresShareALine() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale = 2f)) {
                ClearAirTheme {
                    val trade = Position.Perp(PositionAccount("Demo 0", "0x1020"), "ETH", true, BigDecimal("2"), 177.5, null, null)
                    val summary = AreaSummary.Held(listOf("Hyperliquid"), emptyList(), emptyList(), listOf(trade, trade.copy(pnlUsd = 0.0)))
                    PositionTaskRow("Trade Perps", "Hyperliquid", PositionArea.PERPS, summary, false, at, {}, Modifier.requiredWidth(360.dp))
                }
            }
        }
        fun top(text: String) = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y
        assertEquals(top("+$177.50"), top("2 open"))
    }

    @Test
    fun aRowBeingReadHasBarsForItsFigures() {
        taskRow(AreaSummary.Loading)
        compose.onNodeWithTag(POSITION_LOADING_TAG, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag(ROW_CHEVRON_TAG, useUnmergedTree = true).assertDoesNotExist()
        text("Aave, Spark, Sky and 10 more").assertIsDisplayed()
    }

    @Test
    fun withNothingToShowTheRowNamesItsApps() {
        taskRow(AreaSummary.Apps)
        text("Aave, Spark, Sky and 10 more").assertIsDisplayed()
    }
}
