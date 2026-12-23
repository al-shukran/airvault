package app.lumio.ui.portfolio

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.data.net.Networks
import app.lumio.data.net.NetworkId
import app.lumio.portfolio.PortfolioFilter
import app.lumio.portfolio.PortfolioHolding
import java.math.BigDecimal
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The allocation legend is drawn under the bar, except while a picker sheet is open over the Portfolio: the sheet frames have no legend behind them. They
 * leave out the legend's 15 dp line and keep the 8 dp over it, so the sentence and the rows are 15 dp higher behind a sheet (p1-08 against p2-05 and p2-06).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h4000dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PortfolioSheetLegendTest {
    @get:Rule
    val compose = createComposeRule()

    private fun holding(coin: String, usd: Double) = PortfolioHolding(
        coin = coin,
        title = coin,
        network = NetworkId(Networks.evm(1L), false),
        amount = BigDecimal("1"),
        usd = usd,
        change24h = null,
        mergeKey = null,
        bridged = false,
    )

    private fun show(sheetOpen: Boolean) = show(mutableStateOf(sheetOpen))

    private fun show(sheetOpen: androidx.compose.runtime.MutableState<Boolean>) {
        compose.setContent {
            ClearAirTheme {
                PortfolioScreen(
                    holdings = listOf(holding("ETH", 60.0), holding("BTC", 40.0)),
                    filter = PortfolioFilter(),
                    onPick = {},
                    walletName = "Air 1",
                    showBalance = true,
                    testnet = false,
                    recent = emptyList(),
                    names = emptyMap(),
                    zone = ZoneId.of("UTC"),
                    onOpenActivity = {},
                    onOpenRow = {},
                    sheetOpen = sheetOpen.value,
                )
            }
        }
    }

    @Test
    fun theLegendIsDrawnWhenNoSheetIsOpen() {
        show(sheetOpen = false)

        compose.onNodeWithText("ETH 60%").assertIsDisplayed()
    }

    @Test
    fun theLegendIsNotDrawnBehindAnOpenPickerSheet() {
        show(sheetOpen = true)

        compose.onNodeWithText("ETH 60%").assertDoesNotExist()
        compose.onNodeWithText("BTC 40%").assertDoesNotExist()
    }

    @Test
    fun behindASheetTheSentenceRisesByTheLegendLineAndNotTheSpaceOverIt() {
        val sheetOpen = mutableStateOf(false)
        show(sheetOpen)
        val withLegend = compose.sentenceTop()

        compose.runOnIdle { sheetOpen.value = true }
        compose.waitForIdle()

        assertEquals("the sentence rises by the legend's 15 dp line only", 15f, withLegend - compose.sentenceTop(), 0.01f)
    }

    private fun ComposeContentTestRule.sentenceTop() = onNodeWithText("Showing", substring = true).fetchSemanticsNode().positionInRoot.y
}
