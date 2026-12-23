package app.lumio.ui.wallets

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.airvault.core.model.AccountId
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.network.NetworkMode
import app.lumio.ui.search.WatchlistPicker
import app.lumio.wallets.AccountCoin
import app.lumio.wallets.WalletAccount
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What says that a read is still running is spoken: its lines are polite live regions and its text-less rows are described (WCAG 4.1.3, #4117). */
@RunWith(RobolectricTestRunner::class)
class WalletLoadingLiveRegionTest {

    @get:Rule
    val compose = createComposeRule()

    private val isPolite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)

    @Test
    fun checkingLineIsPoliteLiveRegion() {
        compose.setContent { ClearAirTheme { WalletLoadingContent() } }
        compose.onNode(hasText("Checking…") and isPolite).assertExists()
    }

    @Test
    fun checkingPriceLineOfAWalletIsPoliteLiveRegion() {
        showUnreadWallet()
        compose.onNode(hasText("Checking price…") and isPolite, useUnmergedTree = true).assertExists()
    }

    @Test
    fun accountRowsDoNotRepeatTheAnnouncement() {
        showUnreadWallet(accountCount = 3)
        compose.onAllNodes(isPolite, useUnmergedTree = true).assertCountEquals(1)
    }

    @Test
    fun failedReadNotesArePoliteLiveRegions() {
        compose.setContent {
            ClearAirTheme {
                Column {
                    ChainFailureNote(text = "Couldn't reach Ethereum.", showRetry = false, onRetry = {})
                    WalletNotice(message = "Couldn't refresh.")
                }
            }
        }
        compose.onNode(hasText("Couldn't reach Ethereum.") and isPolite, useUnmergedTree = true).assertExists()
        compose.onNode(hasText("Couldn't refresh.") and isPolite, useUnmergedTree = true).assertExists()
    }

    @Test
    fun loadingRowIsDescribed() {
        compose.setContent { ClearAirTheme { LoadingRow() } }
        compose.onNode(hasContentDescription("Checking…")).assertExists()
    }

    @Test
    fun watchlistLoadingRowsAreDescribed() {
        compose.setContent {
            ClearAirTheme {
                WatchlistPicker(
                    query = "",
                    onQuery = {},
                    label = "Coins",
                    rows = emptyList(),
                    onToggle = {},
                    onBack = {},
                    onLock = {},
                    image = { null },
                    loading = true,
                )
            }
        }
        compose.onAllNodes(hasContentDescription("Checking…"))[0].assertExists()
    }

    private fun showUnreadWallet(accountCount: Int = 1) {
        val ethereum = Networks.evm(1L)
        compose.setContent {
            ClearAirTheme {
                WalletScreen(
                    mode = NetworkMode.MAINNET,
                    accounts = List(accountCount) { index ->
                        WalletAccount(
                            walletId = "wallet-demo",
                            id = AccountId.of(ethereum, "0x" + "%040x".format(index + 1)),
                            index = index,
                            networkName = "Ethereum",
                            coin = AccountCoin("ETH", "Ethereum", NetworkId(ethereum, false)),
                            balance = null,
                        )
                    },
                    tokenCounts = emptyMap(),
                    totalUsd = null,
                    usdOf = { null },
                    showTotal = true,
                    showBalances = true,
                    updatedAtMs = null,
                    notice = null,
                    onAccount = {},
                    onRefresh = {},
                )
            }
        }
    }
}
