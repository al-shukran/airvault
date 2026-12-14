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
import app.lumio.market.MarketChainFamily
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
private const val JUPITER = "jup.ag"
private const val BEEFY = "beefy.finance"
private const val LONG_HOST = "app.governance-and-rewards-portal-for-long-term-holders.example-of-a-very-long-domain-name.finance"

private const val PICKER_SETTLE_MS = 500L

/** The browser's connect frames at 100% and 200% font: a listed site, its account list, an unlisted site, a very long address and a Solana site. */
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

    @Test fun solana() = compose.connectFrame("browser_connect_solana", JUPITER)

    @Test fun solanaLarge() = compose.connectFrame("browser_connect_solana_large", JUPITER, large = true)

    @Test fun solanaAccounts() = compose.connectFrame("browser_connect_solana_accounts", JUPITER, picker = true)

    @Test fun solanaAccountsLarge() = compose.connectFrame("browser_connect_solana_accounts_large", JUPITER, large = true, picker = true)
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

    @Test fun solana() = compose.connectFrame("browser_connect_solana_light", JUPITER)

    @Test fun solanaLarge() = compose.connectFrame("browser_connect_solana_large_light", JUPITER, large = true)

    @Test fun solanaAccounts() = compose.connectFrame("browser_connect_solana_accounts_light", JUPITER, picker = true)

    @Test fun solanaAccountsLarge() = compose.connectFrame("browser_connect_solana_accounts_large_light", JUPITER, large = true, picker = true)
}

private fun ComposeContentTestRule.connectFrame(name: String, host: String, large: Boolean = false, picker: Boolean = false) {
    val solana = host == JUPITER
    val listed = host == AAVE || solana
    val visit = BrowserVisit("https://$host/") { it == AAVE || it == JUPITER }
    val family = if (solana) MarketChainFamily.SOLANA else MarketChainFamily.ETHEREUM
    val network = if (solana) "Solana" else "Ethereum"
    val accounts = if (solana) {
        listOf(
            SiteAccount("Demo 0", "4BZp4ci5rhNYqbayj1uppeTas1osK2Q4b74x7UENC5Hd"),
            SiteAccount("Demo 1", "7xKXtg2CW87d97TXJSDpbD5jBkheTqA83TZRuJosgAsU"),
        )
    } else {
        listOf(
            SiteAccount("Demo 0", "0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266"),
            SiteAccount("Demo 1", "0x70997970C51812dc3A010C7d01b50e0d17dc79C8"),
        )
    }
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
            network = network,
            networkIcon = if (solana) AssetIconSpec.Solana else AssetIconSpec.Chain(null),
            onClose = {},
            onLock = {},
            onOpenLink = {},
            sheet = { ConnectSheet(true, host, network, accounts, listed, onConnect = {}, onDecline = {}, mark = if (listed) markOf(host, family) else null) },
        ) { Box(it) }
    }
}
