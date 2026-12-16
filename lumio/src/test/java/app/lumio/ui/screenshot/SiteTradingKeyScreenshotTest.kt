package app.lumio.ui.screenshot

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lumio.market.BrowserVisit
import app.lumio.market.sign.tradingkey.TradingKeyRefusal
import app.lumio.market.sign.tradingkey.TradingKeyWarning
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.market.BrowserScreen
import app.lumio.ui.market.TradingKeyRefusedSheet
import app.lumio.ui.market.TradingKeySheet
import app.lumio.ui.market.markOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The trading-key warning and refusal sheets at 100% and 200% font, with the values of the approved design. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SiteTradingKeyScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test fun warning() = compose.warningFrame("site_trading_key")

    @Test fun warningLarge() = compose.warningFrame("site_trading_key_large", large = true)

    @Test fun refused() = compose.refusedFrame("site_trading_key_refused")

    @Test fun refusedLarge() = compose.refusedFrame("site_trading_key_refused_large", large = true)
}

/** The frames of [SiteTradingKeyScreenshotTest] on the light page. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SiteTradingKeyLightScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test fun warning() = compose.warningFrame("site_trading_key_light")

    @Test fun warningLarge() = compose.warningFrame("site_trading_key_large_light", large = true)

    @Test fun refused() = compose.refusedFrame("site_trading_key_refused_light")

    @Test fun refusedLarge() = compose.refusedFrame("site_trading_key_refused_large_light", large = true)
}

private const val HYPERLIQUID = "app.hyperliquid.xyz"

private fun ComposeContentTestRule.warningFrame(name: String, large: Boolean = false) = keyFrame(name, HYPERLIQUID, listed = true, large) {
    val warning = TradingKeyWarning(HYPERLIQUID, "Demo 0", "0x5FbDB2315678afecb367f032d93F642f64180aa3")
    TradingKeySheet(warning, ACCOUNT_ADDRESS, onShow = {}, onRefuse = {}, mark = markOf(HYPERLIQUID))
}

private fun ComposeContentTestRule.refusedFrame(name: String, large: Boolean = false) = keyFrame(name, "beefy.finance", listed = false, large) {
    TradingKeyRefusedSheet(TradingKeyRefusal("beefy.finance", listed = false), onBack = {})
}

private fun ComposeContentTestRule.keyFrame(name: String, host: String, listed: Boolean, large: Boolean, sheet: @Composable () -> Unit) =
    lumioSnapshot(name = name, frame = if (large) DpSize(360.dp, 600.dp) else DpSize(360.dp, 740.dp), fontScale = if (large) 2f else 1f) {
        BrowserScreen(
            visit = BrowserVisit("https://$host/") { listed },
            network = "Ethereum",
            networkIcon = AssetIconSpec.Chain(null),
            onClose = {},
            onLock = {},
            onOpenLink = {},
            account = "Demo 0",
            sheet = sheet,
        ) { Box(it) }
    }
