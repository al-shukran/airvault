package app.lumio.ui.screenshot

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lumio.data.rpc.JsonRpc
import app.lumio.market.BrowserVisit
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.market.BrowserScreen
import app.lumio.ui.market.SiteSendFailedPage
import app.lumio.ui.market.SiteSendingPage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val SITE = "app.aave.com"

/** The send of a site's Ethereum transaction at 100% and 200% font: on its way, accepted, not taken and not confirmed. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SiteSendScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test fun sending() = compose.sendingFrame("site_send_sending")

    @Test fun sendingLarge() = compose.sendingFrame("site_send_sending_large", large = true)

    @Test fun sent() = compose.sentFrame("site_send_sent")

    @Test fun sentLarge() = compose.sentFrame("site_send_sent_large", large = true)

    @Test fun notTaken() = compose.failedFrame("site_send_not_taken", unknown = false)

    @Test fun notTakenLarge() = compose.failedFrame("site_send_not_taken_large", unknown = false, large = true)

    @Test fun unknown() = compose.failedFrame("site_send_unknown", unknown = true)

    @Test fun unknownLarge() = compose.failedFrame("site_send_unknown_large", unknown = true, large = true)
}

/** The frames of [SiteSendScreenshotTest] on the light page. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SiteSendLightScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test fun sending() = compose.sendingFrame("site_send_sending_light")

    @Test fun sendingLarge() = compose.sendingFrame("site_send_sending_large_light", large = true)

    @Test fun sent() = compose.sentFrame("site_send_sent_light")

    @Test fun sentLarge() = compose.sentFrame("site_send_sent_large_light", large = true)

    @Test fun notTaken() = compose.failedFrame("site_send_not_taken_light", unknown = false)

    @Test fun notTakenLarge() = compose.failedFrame("site_send_not_taken_large_light", unknown = false, large = true)

    @Test fun unknown() = compose.failedFrame("site_send_unknown_light", unknown = true)

    @Test fun unknownLarge() = compose.failedFrame("site_send_unknown_large_light", unknown = true, large = true)
}

private fun ComposeContentTestRule.frame(name: String, large: Boolean, content: @Composable () -> Unit) =
    lumioSnapshot(
        name = name,
        frame = if (large) DpSize(360.dp, 600.dp) else DpSize(360.dp, 740.dp),
        fontScale = if (large) 2f else 1f,
        content = content,
    )

private fun ComposeContentTestRule.sendingFrame(name: String, large: Boolean = false) =
    frame(name, large) { SiteSendingPage("Ethereum", onClose = {}, onLock = {}) }

private fun ComposeContentTestRule.sentFrame(name: String, large: Boolean = false) = frame(name, large) {
    BrowserScreen(
        visit = BrowserVisit("https://$SITE/") { it == SITE },
        network = "Ethereum",
        networkIcon = AssetIconSpec.Chain(null),
        onClose = {},
        onLock = {},
        onOpenLink = {},
        account = "Demo 0",
        sentTo = "Ethereum",
    ) { Box(it) }
}

private fun ComposeContentTestRule.failedFrame(name: String, unknown: Boolean, large: Boolean = false) =
    frame(name, large) {
        SiteSendFailedPage(
            host = SITE,
            network = "Ethereum",
            unknown = unknown,
            words = if (unknown) "" else JsonRpc.INSUFFICIENT_FUNDS_MESSAGE,
            onTryAgain = {},
            onDone = {},
            onLock = {},
        )
    }
