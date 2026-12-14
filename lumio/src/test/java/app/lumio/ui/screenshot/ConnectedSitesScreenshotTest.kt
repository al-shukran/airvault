package app.lumio.ui.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lensly.ui.camera.EntryGesture
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.LumioApp
import app.lumio.data.config.DisplaySettings
import app.lumio.data.config.FinishItem
import app.lumio.data.config.FinishSetup
import app.lumio.data.config.TransactionSettings
import app.lumio.market.BrowserVisit
import app.lumio.market.ConnectedSite
import app.lumio.market.MarketChainFamily
import app.lumio.market.provider.SiteAccount
import app.lumio.market.provider.SiteNetwork
import app.lumio.market.provider.SiteOrigin
import app.lumio.market.provider.SiteRequest
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.home.chainIconOf
import app.lumio.ui.market.BrowserScreen
import app.lumio.ui.market.ConnectedSitesPage
import app.lumio.ui.market.NetworkSheet
import app.lumio.ui.settings.LumioSettingsScreen
import app.lumio.ui.settings.SettingsFacts
import app.lumio.ui.settings.settingsRows
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val HOST = "app.uniswap.org"
private const val SHEET_SETTLE_MS = 500L

private fun site(host: String, family: MarketChainFamily, app: String?, network: String) =
    ConnectedSite(SiteOrigin.of("https://$host")!!, family, app, network, "Demo 0")

private val SITES = listOf(
    site("app.aave.com", MarketChainFamily.ETHEREUM, "Aave", "Ethereum"),
    site("jup.ag", MarketChainFamily.SOLANA, "Jupiter", "Solana"),
    site("beefy.finance", MarketChainFamily.ETHEREUM, null, "Ethereum"),
)

private fun ComposeContentTestRule.frame(name: String, large: Boolean, light: Boolean, before: ComposeContentTestRule.() -> Unit = {}, content: @Composable () -> Unit) =
    lumioSnapshot(
        name = name + (if (large) "_large" else "") + (if (light) "_light" else ""),
        beforeCapture = before,
        frame = if (large) DpSize(360.dp, 600.dp) else DpSize(360.dp, 740.dp),
        fontScale = if (large) 2f else 1f,
    ) {
        Box(Modifier.fillMaxSize().background(LocalClearAirPalette.current.background)) { content() }
    }

/** The browser under [request]'s sheet, or on [network] with no sheet. */
private fun ComposeContentTestRule.browser(name: String, large: Boolean, light: Boolean, request: SiteRequest?, network: String) {
    val registry = (RuntimeEnvironment.getApplication() as LumioApp).registry
    val icon = { chain: SiteNetwork -> chainIconOf(registry, chain.chainId, chain.name) }
    frame(name, large, light) {
        BrowserScreen(
            visit = BrowserVisit("https://$HOST/") { true },
            network = network,
            networkIcon = if (network == "Base") icon(SiteNetwork(8453L, "Base")) else AssetIconSpec.Chain(registry.network(1L)),
            onClose = {},
            onLock = {},
            onOpenLink = {},
            account = "Demo 0",
            sheet = { NetworkSheet(request != null, request, icon, onSwitch = {}, onDecline = {}) },
        ) { Box(it) }
    }
}

private fun ComposeContentTestRule.switchFrame(large: Boolean, light: Boolean = false) = browser(
    "browser_switch_network",
    large,
    light,
    SiteRequest.SwitchNetwork(
        SiteOrigin.of("https://$HOST")!!,
        SiteAccount("Demo 0", "0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266"),
        SiteNetwork(1L, "Ethereum"),
        SiteNetwork(8453L, "Base"),
    ),
    "Ethereum",
)

private fun ComposeContentTestRule.switchedFrame(large: Boolean, light: Boolean = false) = browser("browser_switched_network", large, light, null, "Base")

private fun ComposeContentTestRule.unknownFrame(large: Boolean, light: Boolean = false) =
    browser("browser_unknown_network", large, light, SiteRequest.UnknownNetwork(SiteOrigin.of("https://$HOST")!!, 31337L), "Ethereum")

private fun ComposeContentTestRule.sitesFrame(name: String, large: Boolean, sites: List<ConnectedSite>, disconnect: Boolean = false, light: Boolean = false) {
    val before: ComposeContentTestRule.() -> Unit = {
        if (disconnect) {
            onNodeWithText("app.aave.com").performSemanticsAction(SemanticsActions.OnClick)
            // The harness holds the clock, so the sheet is drawn only after it moves.
            waitForIdle()
            mainClock.advanceTimeBy(SHEET_SETTLE_MS)
            waitForIdle()
            onNodeWithText("Keep Connected").assertExists()
        }
    }
    frame(name, large, light, before) { ConnectedSitesPage(sites, offline = null, onBack = {}, onLock = {}, onDisconnect = {}) }
}

private fun ComposeContentTestRule.settingsFrame(large: Boolean, light: Boolean = false) {
    val facts = SettingsFacts(DisplaySettings(), TransactionSettings(), 3, false, 9, 11, 1, 2, FinishSetup(FinishItem.entries.toSet()))
    // At large text the row is below the fold. The harness holds the clock, and a scroll needs its frames.
    val before: ComposeContentTestRule.() -> Unit = {
        mainClock.autoAdvance = true
        onNodeWithText("Connected Sites").performScrollTo()
        waitForIdle()
        mainClock.autoAdvance = false
    }
    frame("settings_connected_sites", large, light, before) {
        LumioSettingsScreen(
            rows = settingsRows(facts, EntryGesture.DOUBLE_TAP_HOLD, "0.1.0", connectedSites = 3),
            finish = facts.finish,
            onFinish = {},
            onOpen = {},
            onReset = {},
        )
    }
}

/** The network switch sheets, the bar after a switch, the Connected Sites row and page, its Disconnect sheet and the empty page. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ConnectedSitesScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test fun switch() = compose.switchFrame(large = false)

    @Test fun switchLarge() = compose.switchFrame(large = true)

    @Test fun switched() = compose.switchedFrame(large = false)

    @Test fun switchedLarge() = compose.switchedFrame(large = true)

    @Test fun unknown() = compose.unknownFrame(large = false)

    @Test fun unknownLarge() = compose.unknownFrame(large = true)

    @Test fun settingsRow() = compose.settingsFrame(large = false)

    @Test fun settingsRowLarge() = compose.settingsFrame(large = true)

    @Test fun sites() = compose.sitesFrame("connected_sites", false, SITES)

    @Test fun sitesLarge() = compose.sitesFrame("connected_sites", true, SITES)

    @Test fun disconnect() = compose.sitesFrame("connected_sites_disconnect", false, SITES, disconnect = true)

    @Test fun disconnectLarge() = compose.sitesFrame("connected_sites_disconnect", true, SITES, disconnect = true)

    @Test fun empty() = compose.sitesFrame("connected_sites_empty", false, emptyList())

    @Test fun emptyLarge() = compose.sitesFrame("connected_sites_empty", true, emptyList())
}

/** The frames of [ConnectedSitesScreenshotTest] on the light page. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ConnectedSitesLightScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test fun switch() = compose.switchFrame(large = false, light = true)

    @Test fun switchLarge() = compose.switchFrame(large = true, light = true)

    @Test fun switched() = compose.switchedFrame(large = false, light = true)

    @Test fun switchedLarge() = compose.switchedFrame(large = true, light = true)

    @Test fun unknown() = compose.unknownFrame(large = false, light = true)

    @Test fun unknownLarge() = compose.unknownFrame(large = true, light = true)

    @Test fun settingsRow() = compose.settingsFrame(large = false, light = true)

    @Test fun settingsRowLarge() = compose.settingsFrame(large = true, light = true)

    @Test fun sites() = compose.sitesFrame("connected_sites", false, SITES, light = true)

    @Test fun sitesLarge() = compose.sitesFrame("connected_sites", true, SITES, light = true)

    @Test fun disconnect() = compose.sitesFrame("connected_sites_disconnect", false, SITES, disconnect = true, light = true)

    @Test fun disconnectLarge() = compose.sitesFrame("connected_sites_disconnect", true, SITES, disconnect = true, light = true)

    @Test fun empty() = compose.sitesFrame("connected_sites_empty", false, emptyList(), light = true)

    @Test fun emptyLarge() = compose.sitesFrame("connected_sites_empty", true, emptyList(), light = true)
}
