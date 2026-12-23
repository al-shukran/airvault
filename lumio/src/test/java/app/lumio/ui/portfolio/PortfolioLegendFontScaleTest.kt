package app.lumio.ui.portfolio

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.portfolio.PortfolioFilter
import app.lumio.portfolio.PortfolioHolding
import java.math.BigDecimal
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A long ticker in the allocation legend wraps inside its own item at a large font scale and is not cut (#1979). The legend item is one of the FlowRow's
 * children, so the ticker's line breaks stay within it and the full ticker and its share are shown.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h4000dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PortfolioLegendFontScaleTest {
    @get:Rule
    val compose = createComposeRule()

    private val longTicker = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"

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

    @Test
    fun aLongTickerInTheLegendIsWhollyShownAtFontScaleTwo() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                ClearAirTheme {
                    PortfolioScreen(
                        holdings = listOf(holding(longTicker, 40.0), holding("ETH", 60.0)),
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
                        sheetOpen = false,
                    )
                }
            }
        }

        val text = "$longTicker 40%"
        val node = compose.onNodeWithText(text, substring = true).fetchSemanticsNode()
        val layout = mutableListOf<TextLayoutResult>().also { node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(it) }.single()
        assertFalse("the legend item is cut at font scale 2", layout.didOverflowHeight)
        assertEquals("the whole legend item is on the lines", text.length, layout.getLineEnd(layout.lineCount - 1, visibleEnd = false))
    }
}
