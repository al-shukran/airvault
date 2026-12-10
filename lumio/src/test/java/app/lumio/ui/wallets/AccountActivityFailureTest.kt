package app.lumio.ui.wallets

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.airvault.core.model.AccountId
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.data.net.Networks
import app.lumio.ui.home.AssetIconSpec
import app.lumio.wallets.WalletAccount
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** An Algorand account whose history read failed: the tab says so, with Retry, and never says there is no activity (#2802). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AccountActivityFailureTest {
    @get:Rule
    val compose = createComposeRule()

    private val account = WalletAccount(
        walletId = "wallet-demo",
        id = AccountId.of(Networks.ALGO_MAINNET, "VCMJKWOY" + "Q".repeat(44) + "UYBIJA"),
        index = 0,
        networkName = "Algorand",
        coin = null,
        balance = null,
    )

    private fun render(failed: Boolean, loading: Boolean = false, onRetry: () -> Unit = {}) {
        compose.setContent {
            ClearAirTheme {
                AccountScreen(
                    walletName = "Air 1", account = account, showBalance = true, onSend = {}, onReceive = {},
                    loadingActivity = loading, activityFailed = failed, onRetryActivity = onRetry,
                )
            }
        }
        compose.onNodeWithText("Activity").performClick()
    }

    @Test
    fun aFailedReadSaysSoWithRetryAndNeverThatThereIsNoActivity() {
        var retries = 0
        render(failed = true, onRetry = { retries++ })
        compose.onNodeWithText("Algorand activity could not be read.").assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithTextCount("No activity yet", substring = true))
        assertEquals(0, compose.onAllNodesWithTextCount("Activity is not read", substring = true))
        compose.onNodeWithText("Retry").performClick()
        assertEquals(1, retries)
    }

    @Test
    fun aReadThatAnsweredWithNothingSaysThereIsNoActivityYet() {
        render(failed = false)
        compose.onNodeWithText("No activity yet", substring = true).assertIsDisplayed()
    }

    private val usdc = AssetRowModel(
        assetKey = "31566704", symbol = "USDC", name = "USDC", network = "Algorand", amountText = "12", usd = 12.0, icon = AssetIconSpec.Letter("U"),
        assetId = null, isNative = false, testnet = false, zero = false,
    )

    private fun renderAsset(failure: String?, loading: Boolean = false, onRetry: () -> Unit = {}) {
        compose.setContent {
            ClearAirTheme {
                AssetScreen(
                    asset = usdc, showBalance = true, onSend = {}, onReceive = {},
                    loadingActivity = loading, activityFailure = failure, onRetryActivity = onRetry,
                )
            }
        }
    }

    @Test
    fun theAssetPageOfAFailedReadSaysSoWithRetryAndNeverThatThereIsNoActivity() {
        var retries = 0
        renderAsset(failure = activityFailureText(Networks.ALGORAND), onRetry = { retries++ })
        compose.onNodeWithText("Algorand activity could not be read.").assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithTextCount("No activity yet", substring = true))
        compose.onNodeWithText("Retry").performClick()
        assertEquals(1, retries)
    }

    @Test
    fun theAssetPageWhileTheReadRunsSaysNoActivityYetOnlyAfterItAnswered() {
        renderAsset(failure = null, loading = true)
        assertEquals(0, compose.onAllNodesWithTextCount("No activity yet", substring = true))
    }

    @Test
    fun theAssetPageOfAReadThatAnsweredWithNothingSaysThereIsNoActivityYet() {
        renderAsset(failure = null)
        compose.onNodeWithText("No activity yet", substring = true).assertIsDisplayed()
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextCount(text: String, substring: Boolean): Int =
        onAllNodes(androidx.compose.ui.test.hasText(text, substring = substring)).fetchSemanticsNodes().size
}
