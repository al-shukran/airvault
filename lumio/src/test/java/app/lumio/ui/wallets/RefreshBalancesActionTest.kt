package app.lumio.ui.wallets

import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.airvault.core.model.AccountId
import app.lumio.data.WallClock
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.data.net.Networks
import app.lumio.network.NetworkMode
import app.lumio.wallets.WalletAccount
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Each total offers the custom action "Refresh balances" (#4128), which runs the same refresh as the pull gesture, so a screen-reader or
 * Switch Access user can refresh without a pull.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RefreshBalancesActionTest {

    @get:Rule
    val compose = createComposeRule()

    private var refreshes = 0

    private fun SemanticsNode.refreshAction(): CustomAccessibilityAction? =
        config.getOrNull(SemanticsActions.CustomActions)?.firstOrNull { it.label == "Refresh balances" }

    /** Finds the one node that offers the action, runs it, and checks that it ran the refresh once. */
    private fun assertRefreshBalancesRunsTheRefresh() {
        val node = compose.onNode(SemanticsMatcher("offers the custom action Refresh balances") { it.refreshAction() != null })
        node.fetchSemanticsNode().refreshAction()!!.action()
        compose.waitForIdle()
        assertEquals(1, refreshes)
    }

    @Test
    fun theWalletsTotalOffersRefreshBalances() {
        compose.setContent {
            ClearAirTheme {
                WalletsScreen(
                    rows = listOf(WalletRow("a", "Air 1", "30 accounts · 4 apps", usd = 149_769.10, changePct = -1.15, active = true)),
                    totalUsd = 149_769.10,
                    showTotal = true,
                    refreshing = false,
                    updatedAtMs = null,
                    notice = null,
                    onWallet = {},
                    onPair = {},
                    onRefresh = { refreshes++ },
                )
            }
        }

        assertRefreshBalancesRunsTheRefresh()
    }

    @Test
    fun theWalletPageTotalOffersRefreshBalances() {
        compose.setContent {
            ClearAirTheme {
                WalletScreen(
                    mode = NetworkMode.MAINNET,
                    accounts = listOf(walletAccount()),
                    tokenCounts = emptyMap(),
                    totalUsd = 1_000.0,
                    usdOf = { null },
                    showTotal = true,
                    showBalances = true,
                    updatedAtMs = null,
                    notice = null,
                    onAccount = {},
                    onRefresh = { refreshes++ },
                )
            }
        }

        assertRefreshBalancesRunsTheRefresh()
    }

    @Test
    fun theAccountTotalOffersRefreshBalances() {
        compose.setContent {
            ClearAirTheme {
                AccountScreen(
                    walletName = "Air 1",
                    account = walletAccount(),
                    showBalance = true,
                    onSend = {},
                    onReceive = {},
                    onRefresh = { refreshes++ },
                )
            }
        }

        assertRefreshBalancesRunsTheRefresh()
    }

    @Test
    fun theFreshnessLineIsAnnouncedWhileARefreshRuns() {
        compose.setContent {
            ClearAirTheme { FreshnessLine(refreshing = true, updatedAtMs = null, clock = WallClock) }
        }

        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)).assertExists()
    }

    private fun walletAccount(): WalletAccount = WalletAccount(
        walletId = "wallet-demo",
        id = AccountId.of(Networks.evm(1L), "0x" + "%040x".format(1)),
        index = 0,
        networkName = "Ethereum",
        coin = null,
        balance = null,
    )
}
