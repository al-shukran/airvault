package app.lumio.ui.market

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.market.positions.AreaSummary
import app.lumio.market.positions.Position
import app.lumio.market.positions.PositionAccount
import app.lumio.market.positions.PositionArea
import app.lumio.market.positions.PositionState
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
        text("app.aave.com · No position found").assertIsDisplayed()
    }

    @Test
    fun kaminoNamesTheOnlyPartThatWasRead() {
        compose.setContent {
            ClearAirTheme { PositionAppRow("Kamino", "kamino.com", PositionState.None, false, false, at, {}, {}) }
        }
        text("kamino.com · No position found in lending markets").assertIsDisplayed()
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
    fun withNothingToShowTheRowNamesItsApps() {
        taskRow(AreaSummary.Apps)
        text("Aave, Spark, Sky and 10 more").assertIsDisplayed()
    }
}
