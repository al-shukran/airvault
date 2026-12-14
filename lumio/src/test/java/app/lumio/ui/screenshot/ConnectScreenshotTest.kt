package app.lumio.ui.screenshot

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lumio.market.BrowserVisit
import app.lumio.market.provider.SiteAccount
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.market.BrowserScreen
import app.lumio.ui.market.ConnectSheet
import app.lumio.ui.market.markOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val AAVE = "app.aave.com"
private const val BEEFY = "beefy.finance"
private const val LONG_HOST = "app.governance-and-rewards-portal-for-long-term-holders.example-of-a-very-long-domain-name.finance"

private const val PICKER_SETTLE_MS = 500L

/** The browser's connect frames at 100% and 200% font: a listed site, its account list, an unlisted site and a very long address. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ConnectScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test fun listed() = compose.connectFrame("browser_connect", AAVE)

    @Test fun listedLarge() = compose.connectFrame("browser_connect_large", AAVE, large = true)

    @Test fun accounts() = compose.connectFrame("browser_connect_accounts", AAVE, picker = true)

    @Test fun accountsLarge() = compose.connectFrame("browser_connect_accounts_large", AAVE, large = true, picker = true)

    @Test fun unlisted() = compose.connectFrame("browser_connect_unlisted", BEEFY)

    @Test fun unlistedLarge() = compose.connectFrame("browser_connect_unlisted_large", BEEFY, large = true)

    @Test fun longAddress() = compose.connectFrame("browser_connect_long", LONG_HOST)

    @Test fun longAddressLarge() = compose.connectFrame("browser_connect_long_large", LONG_HOST, large = true)
}

/** The frames of [ConnectScreenshotTest] on the light page. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ConnectLightScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test fun listed() = compose.connectFrame("browser_connect_light", AAVE)

    @Test fun listedLarge() = compose.connectFrame("browser_connect_large_light", AAVE, large = true)

    @Test fun accounts() = compose.connectFrame("browser_connect_accounts_light", AAVE, picker = true)

    @Test fun accountsLarge() = compose.connectFrame("browser_connect_accounts_large_light", AAVE, large = true, picker = true)

    @Test fun unlisted() = compose.connectFrame("browser_connect_unlisted_light", BEEFY)

    @Test fun unlistedLarge() = compose.connectFrame("browser_connect_unlisted_large_light", BEEFY, large = true)

    @Test fun longAddress() = compose.connectFrame("browser_connect_long_light", LONG_HOST)

    @Test fun longAddressLarge() = compose.connectFrame("browser_connect_long_large_light", LONG_HOST, large = true)
}

private fun ComposeContentTestRule.connectFrame(name: String, host: String, large: Boolean = false, picker: Boolean = false) {
    val listed = host == AAVE
    val visit = BrowserVisit("https://$host/") { it == AAVE }
    val accounts = listOf(
        SiteAccount("Demo 0", "0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266"),
        SiteAccount("Demo 1", "0x70997970C51812dc3A010C7d01b50e0d17dc79C8"),
    )
    lumioSnapshot(
        name = name,
        beforeCapture = {
            if (picker) {
                onNodeWithText("Change").performSemanticsAction(SemanticsActions.OnClick)
                // The harness holds the clock, so the list is drawn only after it moves.
                waitForIdle()
                mainClock.advanceTimeBy(PICKER_SETTLE_MS)
                waitForIdle()
                onNodeWithText("Which Account?").assertExists()
            }
        },
        frame = if (large) DpSize(360.dp, 600.dp) else DpSize(360.dp, 740.dp),
        fontScale = if (large) 2f else 1f,
    ) {
        BrowserScreen(
            visit = visit,
            network = "Ethereum",
            networkIcon = AssetIconSpec.Chain(null),
            onClose = {},
            onLock = {},
            onOpenLink = {},
            sheet = { ConnectSheet(true, host, "Ethereum", accounts, listed, onConnect = {}, onDecline = {}, mark = if (listed) markOf(host) else null) },
        ) { Box(it) }
    }
}
