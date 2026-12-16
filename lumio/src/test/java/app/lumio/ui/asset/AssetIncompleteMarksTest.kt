package app.lumio.ui.asset

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.airvault.core.model.AccountId
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.price.ChartFrame
import app.lumio.home.NativeAsset
import app.lumio.ui.kit.INCOMPLETE
import app.lumio.wallets.WalletAccount
import app.lumio.watchlist.WatchedAsset
import java.math.BigDecimal
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Asset page's holdings row, its Send and Receive pickers, and Holdings Breakdown say "Incomplete" under a Bitcoin figure that may be less than the
 * coins held, as the Portfolio row does (#3791). Figures from complete scans say nothing more.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w400dp-h2000dp")
class AssetIncompleteMarksTest {
    @get:Rule
    val compose = createComposeRule()

    private val bitcoin = NetworkId(Networks.BTC_MAINNET, testnet = false)

    private fun btc(index: Int, amount: String, incomplete: Boolean = false) = WalletAccount(
        walletId = "wallet-a",
        id = AccountId.of(bitcoin.chain, "bc1q" + "%038d".format(index)),
        index = index,
        networkName = "Bitcoin",
        coin = null,
        balance = NativeAsset(NativeAsset.idOf(bitcoin), "BTC", "Bitcoin", bitcoin, BigDecimal(amount), incomplete = incomplete),
        incomplete = incomplete,
    )

    private fun incomplete() = compose.onAllNodesWithText("Incomplete", useUnmergedTree = true)

    private fun showPage(held: CoinHeld, accounts: List<CoinAccount> = emptyList()) {
        compose.setContent {
            ClearAirTheme {
                AssetPage(
                    name = "Bitcoin",
                    symbol = "BTC",
                    icon = { size -> Spacer(Modifier.size(size)) },
                    priceText = "\$100,000.00",
                    change = null,
                    series = null,
                    range = ChartFrame.H1,
                    onRange = {},
                    watched = false,
                    onWatch = {},
                    held = held,
                    onHoldings = {},
                    accounts = accounts,
                    onBack = {},
                    onLock = {},
                    onAllActivity = {},
                    activity = { Text("No activity yet.") },
                )
            }
        }
    }

    private fun held(incomplete: Boolean, value: String? = "\$150,000.00") =
        CoinHeld(amount = "1.5 BTC", summary = "2 accounts · 1 chain", value = value, incomplete = incomplete)

    @Test
    fun theHoldingsRowMarksAPartialTotal() {
        showPage(held(incomplete = true))

        incomplete().assertCountEquals(1)
    }

    @Test
    fun theHoldingsRowWithNoPriceMarksItUnderItsSummary() {
        showPage(held(incomplete = true, value = null))

        incomplete().assertCountEquals(1)
    }

    @Test
    fun theHoldingsRowOfCompleteScansSaysNothingMore() {
        showPage(held(incomplete = false))

        incomplete().assertCountEquals(0)
    }

    private fun account(title: String, note: String?) =
        CoinAccount(title, "Air 1 #0", "bc1q" + "0".repeat(38), "0.5 BTC", onSend = {}, onReceive = {}, trailingNote = note)

    @Test
    fun theSendPickerMarksOnlyThePartialAccount() {
        showPage(held(incomplete = false), listOf(account("Savings", INCOMPLETE), account("Spending", null)))

        compose.onNodeWithText("Send BTC").performClick()
        compose.waitForIdle()

        incomplete().assertCountEquals(1)
    }

    @Test
    fun theReceivePickerMarksOnlyThePartialAccount() {
        showPage(held(incomplete = false), listOf(account("Savings", INCOMPLETE), account("Spending", null)))

        compose.onNodeWithText("Receive").performClick()
        compose.waitForIdle()

        incomplete().assertCountEquals(1)
    }

    private fun showBreakdown(partial: Boolean) {
        val accounts = listOf(btc(0, "1"), btc(1, "0.5", incomplete = partial))
        val holdings = holdingsOf(WatchedAsset(bitcoin), "BTC", accounts, emptyMap())
        compose.setContent {
            ClearAirTheme {
                HoldingsPage(
                    title = "Your BTC",
                    symbol = "BTC",
                    chains = chainHoldings(holdings, "Air 1", incomplete = partial),
                    showBalance = true,
                    onAccount = {},
                    onBack = {},
                    onLock = {},
                )
            }
        }
    }

    @Test
    fun holdingsBreakdownMarksTheChainTotalAndThePartialAccount() {
        showBreakdown(partial = true)

        incomplete().assertCountEquals(2)
    }

    @Test
    fun holdingsBreakdownOfCompleteScansSaysNothingMore() {
        showBreakdown(partial = false)

        incomplete().assertCountEquals(0)
    }
}
