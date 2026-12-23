package app.lumio.ui.portfolio

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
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

/**
 * The Portfolio keeps its Activity section under the balances, with its All link, as released: the approved frames end above it, so a redesign of the
 * balances must not drop it. A funded side and an empty side both show it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h4000dp")
class PortfolioActivityTest {
    @get:Rule
    val compose = createComposeRule()

    private var opened = 0

    private val funded = PortfolioHolding(
        coin = "ETH",
        title = "Ethereum",
        network = NetworkId(Networks.evm(1L), false),
        amount = BigDecimal("1"),
        usd = 3_000.0,
        change24h = null,
        mergeKey = null,
        bridged = false,
    )

    private fun show(holdings: List<PortfolioHolding>) {
        compose.setContent {
            ClearAirTheme {
                PortfolioScreen(
                    holdings = holdings,
                    filter = PortfolioFilter(),
                    onPick = {},
                    walletName = "Air 1",
                    showBalance = true,
                    testnet = false,
                    recent = emptyList(),
                    names = emptyMap(),
                    zone = ZoneId.of("UTC"),
                    onOpenActivity = { opened++ },
                    onOpenRow = {},
                )
            }
        }
    }

    @Test
    fun aFundedPortfolioShowsItsActivitySectionAndAllOpensTheActivityPage() {
        show(listOf(funded))

        compose.onNodeWithText("ACTIVITY").assertExists()
        compose.onNodeWithText("All").performClick()

        assertEquals(1, opened)
    }

    @Test
    fun anEmptyPortfolioShowsItsActivitySectionToo() {
        show(emptyList())

        compose.onNodeWithText("ACTIVITY").assertExists()
        compose.onNodeWithText("All").assertExists()
    }
}
