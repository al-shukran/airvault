package app.lumio.ui.screenshot

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lumio.market.BrowserVisit
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.market.BrowserScreen
import app.lumio.ui.market.SitesOnMainOnly
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The browser's frames at 100% and 200% font: Jupiter, an unlisted site, the Leave sheet, the other site and a failed load. The web area is the site's own. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BrowserScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test fun jupiter() = compose.browserFrame("browser_jupiter", jupiterFrame())

    @Test fun jupiterLarge() = compose.browserFrame("browser_jupiter_large", jupiterFrame(), large = true)

    @Test fun unlisted() = compose.browserFrame("browser_unlisted", beefyFrame())

    @Test fun unlistedLarge() = compose.browserFrame("browser_unlisted_large", beefyFrame(), large = true)

    @Test fun leaving() = compose.browserFrame("browser_leaving", leavingJupiterFrame())

    @Test fun leavingLarge() = compose.browserFrame("browser_leaving_large", leavingJupiterFrame(), large = true)

    @Test fun otherSite() = compose.browserFrame("browser_other_site", otherFrame())

    @Test fun otherSiteLarge() = compose.browserFrame("browser_other_site_large", otherFrame(), large = true)

    @Test fun failed() = compose.browserFrame("browser_failed", failedFrame())

    @Test fun failedLarge() = compose.browserFrame("browser_failed_large", failedFrame(), large = true)

    @Test fun testnet() = compose.testnetFrame("browser_testnet")

    @Test fun testnetLarge() = compose.testnetFrame("browser_testnet_large", large = true)
}

/** The frames of [BrowserScreenshotTest] on the light page. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BrowserLightScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test fun jupiter() = compose.browserFrame("browser_jupiter_light", jupiterFrame())

    @Test fun jupiterLarge() = compose.browserFrame("browser_jupiter_large_light", jupiterFrame(), large = true)

    @Test fun unlisted() = compose.browserFrame("browser_unlisted_light", beefyFrame())

    @Test fun unlistedLarge() = compose.browserFrame("browser_unlisted_large_light", beefyFrame(), large = true)

    @Test fun leaving() = compose.browserFrame("browser_leaving_light", leavingJupiterFrame())

    @Test fun leavingLarge() = compose.browserFrame("browser_leaving_large_light", leavingJupiterFrame(), large = true)

    @Test fun otherSite() = compose.browserFrame("browser_other_site_light", otherFrame())

    @Test fun otherSiteLarge() = compose.browserFrame("browser_other_site_large_light", otherFrame(), large = true)

    @Test fun failed() = compose.browserFrame("browser_failed_light", failedFrame())

    @Test fun failedLarge() = compose.browserFrame("browser_failed_large_light", failedFrame(), large = true)

    @Test fun testnet() = compose.testnetFrame("browser_testnet_light")

    @Test fun testnetLarge() = compose.testnetFrame("browser_testnet_large_light", large = true)
}

private class Frame(val visit: BrowserVisit, val network: String, val icon: AssetIconSpec, val account: String? = null)

private fun jupiterFrame() = Frame(BrowserVisit("https://jup.ag/") { it == "jup.ag" }, "Solana", AssetIconSpec.Solana)

private fun beefyFrame() = Frame(BrowserVisit("https://beefy.finance/") { false }, "Ethereum", AssetIconSpec.Chain(null))

private fun leavingJupiterFrame() = Frame(
    BrowserVisit("https://jup.ag/") { it == "jup.ag" }.apply { link("https://x.com/") },
    "Solana",
    AssetIconSpec.Solana,
    account = "Demo 0",
)

private fun otherFrame() = Frame(BrowserVisit("https://x.com/") { false }, "Ethereum", AssetIconSpec.Chain(null))

private fun failedFrame() = Frame(
    BrowserVisit("https://app.aave.com/") { true }.apply { fail(startUrl) },
    "Ethereum",
    AssetIconSpec.Chain(null),
)

/** The page that stands in for the browser on the Testnet side. */
private fun ComposeContentTestRule.testnetFrame(name: String, large: Boolean = false) =
    lumioSnapshot(name = name, frame = if (large) DpSize(360.dp, 600.dp) else DpSize(360.dp, 740.dp), fontScale = if (large) 2f else 1f) {
        SitesOnMainOnly(onBack = {})
    }

private fun ComposeContentTestRule.browserFrame(name: String, frame: Frame, large: Boolean = false) =
    lumioSnapshot(name = name, frame = if (large) DpSize(360.dp, 600.dp) else DpSize(360.dp, 740.dp), fontScale = if (large) 2f else 1f) {
        BrowserScreen(frame.visit, frame.network, frame.icon, onClose = {}, onLock = {}, onOpenLink = {}, account = frame.account) { Box(it) }
    }
