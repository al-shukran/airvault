package app.lumio.ui.screenshot

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lumio.market.BrowserVisit
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.market.BrowserScreen
import app.lumio.ui.market.RequestExpiredPage
import app.lumio.ui.market.SiteScanPage
import app.lumio.ui.market.SiteShowPage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val HOST = "jup.ag"

/** A fixed single-part code, so the code drawn on Show to Lensly is the same on every run. */
private const val PART = "ur:sol-sign-request/onadtpdagdndcawmgtfrkigrpmndutdnbtkgfssbjnaohdfdaeatwkbwimfttyoxwpadghjljsfdfxdkwpmduyrplyfnfdvtqzwnehspdnrtlsmsgshkrowzgdsgykihoyiaeeinhsckkpaolyks"

/** The pages of a site's request at 100% and 200% font: the code for Lensly, the scan of the reply, the line after it and the expired request. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SiteSignScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test fun show() = compose.showFrame("site_sign_show")

    @Test fun showLarge() = compose.showFrame("site_sign_show_large", large = true)

    @Test fun scan() = compose.scanFrame("site_sign_scan")

    @Test fun scanLarge() = compose.scanFrame("site_sign_scan_large", large = true)

    @Test fun returned() = compose.returnedFrame("site_sign_returned")

    @Test fun returnedLarge() = compose.returnedFrame("site_sign_returned_large", large = true)

    @Test fun expired() = compose.expiredFrame("site_sign_expired")

    @Test fun expiredLarge() = compose.expiredFrame("site_sign_expired_large", large = true)
}

/** The frames of [SiteSignScreenshotTest] on the light page. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SiteSignLightScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test fun show() = compose.showFrame("site_sign_show_light")

    @Test fun showLarge() = compose.showFrame("site_sign_show_large_light", large = true)

    @Test fun scan() = compose.scanFrame("site_sign_scan_light")

    @Test fun scanLarge() = compose.scanFrame("site_sign_scan_large_light", large = true)

    @Test fun returned() = compose.returnedFrame("site_sign_returned_light")

    @Test fun returnedLarge() = compose.returnedFrame("site_sign_returned_large_light", large = true)

    @Test fun expired() = compose.expiredFrame("site_sign_expired_light")

    @Test fun expiredLarge() = compose.expiredFrame("site_sign_expired_large_light", large = true)
}

private fun frameOf(large: Boolean) = if (large) DpSize(360.dp, 600.dp) else DpSize(360.dp, 740.dp)

private fun scaleOf(large: Boolean) = if (large) 2f else 1f

private fun ComposeContentTestRule.showFrame(name: String, large: Boolean = false) =
    lumioSnapshot(name = name, frame = frameOf(large), fontScale = scaleOf(large)) {
        SiteShowPage(parts = listOf(PART), expires = true, onNext = {}, onCancel = {}, onBack = {}, onLock = {})
    }

private fun ComposeContentTestRule.scanFrame(name: String, large: Boolean = false) =
    lumioSnapshot(name = name, frame = frameOf(large), fontScale = scaleOf(large)) {
        SiteScanPage(reading = null, notice = null, onText = {}, onBack = {}, onLock = {})
    }

private fun ComposeContentTestRule.returnedFrame(name: String, large: Boolean = false) =
    lumioSnapshot(name = name, frame = frameOf(large), fontScale = scaleOf(large)) {
        BrowserScreen(
            visit = BrowserVisit("https://$HOST/") { it == HOST },
            network = "Solana",
            networkIcon = AssetIconSpec.Solana,
            onClose = {},
            onLock = {},
            onOpenLink = {},
            account = "Demo 0",
            signed = true,
        ) { Box(it) }
    }

private fun ComposeContentTestRule.expiredFrame(name: String, large: Boolean = false) =
    lumioSnapshot(name = name, frame = frameOf(large), fontScale = scaleOf(large)) {
        RequestExpiredPage(HOST, onDone = {}, onLock = {})
    }
