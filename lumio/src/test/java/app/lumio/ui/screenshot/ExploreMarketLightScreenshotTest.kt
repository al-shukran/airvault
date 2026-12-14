package app.lumio.ui.screenshot

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lumio.market.MarketApps
import app.lumio.market.RecentSite
import app.lumio.network.NetworkMode
import app.lumio.ui.kit.LumioTab
import app.lumio.ui.market.ExploreMarketScreen
import app.lumio.ui.shell.LumioRootScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The light-theme goldens of the marketplace Explore screens, recorded with the record-goldens workflow. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExploreMarketLightScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    /** The page in its shell: All, with two sites in Recent. */
    @Test
    fun exploreLight() = compose.lumioSnapshot("explore_market_light", frame = FRAME) { Page(recent = RECENT) }

    @Test
    fun exploreAtFontTwoLight() = compose.lumioSnapshot("explore_market_light_font_2", frame = FRAME_TWO, fontScale = 2f) { Page(recent = RECENT) }

    @Test
    fun exploreEthereumLight() = compose.lumioSnapshot("explore_market_light_ethereum", frame = FRAME, beforeCapture = { choose("Ethereum") }) {
        Page(recent = RECENT)
    }

    @Test
    fun exploreEthereumAtFontTwoLight() = compose.lumioSnapshot(
        "explore_market_light_ethereum_font_2",
        frame = FRAME_TWO,
        fontScale = 2f,
        beforeCapture = { choose("Ethereum") },
    ) { Page(recent = RECENT) }

    @Test
    fun exploreSolanaLight() = compose.lumioSnapshot("explore_market_light_solana", frame = FRAME, beforeCapture = { choose("Solana") }) {
        Page(recent = RECENT)
    }

    @Test
    fun exploreSolanaAtFontTwoLight() = compose.lumioSnapshot(
        "explore_market_light_solana_font_2",
        frame = FRAME_TWO,
        fontScale = 2f,
        beforeCapture = { choose("Solana") },
    ) { Page(recent = RECENT) }

    @Test
    fun recentClearedLight() = compose.lumioSnapshot("explore_market_light_recent_cleared", frame = FRAME) { Page(recent = emptyList()) }

    @Test
    fun recentClearedAtFontTwoLight() = compose.lumioSnapshot("explore_market_light_recent_cleared_font_2", frame = FRAME_TWO, fontScale = 2f) {
        Page(recent = emptyList())
    }

    /** The Explore tab in its shell, as the mock draws it: the root top bar with the title, the tab bar under the content. */
    @Composable
    private fun Page(recent: List<RecentSite>) {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.weight(1f)) {
                Shell {
                    ExploreMarketScreen(
                        apps = MarketApps.listed(debug = true),
                        recent = recent,
                        onClear = {},
                        onNetwork = {},
                        onArticle = {},
                        onCategory = { _, _ -> },
                        onMore = {},
                    )
                }
            }
            Spacer(Modifier.height(GESTURE_AREA))
        }
    }

    @Composable
    private fun Shell(content: @Composable ColumnScope.() -> Unit) = LumioRootScreen(
        tab = LumioTab.EXPLORE,
        mode = NetworkMode.MAINNET,
        onMode = {},
        panelWallets = emptyList(),
        activeWalletId = null,
        onWallet = {},
        testNetworks = 0,
        networkSentence = "",
        offline = null,
        onTab = {},
        onScan = {},
        onTestNetworks = {},
        onPair = {},
        onLock = {},
        search = { _ -> },
        content = content,
    )

    /**
     * Picks the chip [label] without a touch, so no ripple is in the capture. The harness holds the clock, so the clock runs on until the choice draws.
     */
    private fun ComposeContentTestRule.choose(label: String) {
        onNodeWithText(label).performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
        mainClock.advanceTimeBy(CHIP_SETTLE_MS)
        onNodeWithText(label).assertIsSelected()
    }

    private companion object {
        const val CHIP_SETTLE_MS = 1_000L

        /** The mock's gesture area under the tab bar, which a phone's navigation inset gives it. */
        val GESTURE_AREA = 24.dp
        val FRAME = DpSize(360.dp, 780.dp)
        val FRAME_TWO = DpSize(360.dp, 640.dp)

        /** Jupiter, then beefy.finance: the newer site first. */
        val RECENT = listOf(RecentSite("jup.ag", 2_000L), RecentSite("beefy.finance", 1_000L))
    }
}
