package app.lumio.ui.wallets

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import app.airvault.core.model.AccountId
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.home.NativeAsset
import app.lumio.network.NetworkMode
import app.lumio.wallets.WalletAccount
import java.math.BigDecimal
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Every figure of the Wallets tab, the wallet page, the account page and the account's asset page that includes a Bitcoin total which may be less than
 * the coins held says "Incomplete" under it, as the Portfolio row does (#3791). The same figures built from complete scans say nothing more.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w400dp-h3000dp")
class WalletIncompleteMarksTest {
    @get:Rule
    val compose = createComposeRule()

    private val bitcoin = NetworkId(Networks.BTC_MAINNET, testnet = false)

    private fun btc(index: Int, amount: String?, incomplete: Boolean = false) = WalletAccount(
        walletId = "wallet-a",
        id = AccountId.of(bitcoin.chain, "bc1q" + "%038d".format(index)),
        index = index,
        networkName = "Bitcoin",
        coin = null,
        balance = amount?.let { NativeAsset(NativeAsset.idOf(bitcoin), "BTC", "Bitcoin", bitcoin, BigDecimal(it), incomplete = incomplete) },
        incomplete = incomplete,
    )

    private fun incomplete() = compose.onAllNodesWithText("Incomplete", useUnmergedTree = true)

    private fun showWallets(incomplete: Boolean, showTotal: Boolean = true) {
        compose.setContent {
            ClearAirTheme {
                WalletsScreen(
                    rows = listOf(WalletRow(id = "wallet-a", name = "Air 1", summary = "2 accounts", usd = 100_001.0, changePct = 1.0, incomplete = incomplete)),
                    totalUsd = 100_001.0,
                    showTotal = showTotal,
                    refreshing = false,
                    updatedAtMs = null,
                    notice = null,
                    onWallet = {},
                    onPair = {},
                    onRefresh = {},
                    incomplete = incomplete,
                )
            }
        }
    }

    @Test
    fun theWalletsRowAndTheHeaderTotalMarkAPartialTotal() {
        showWallets(incomplete = true)

        incomplete().assertCountEquals(2)
    }

    @Test
    fun aHiddenWalletTotalKeepsItsMark() {
        showWallets(incomplete = true, showTotal = false)

        incomplete().assertCountEquals(2)
    }

    @Test
    fun wholeWalletTotalsSayNothingMore() {
        showWallets(incomplete = false)

        incomplete().assertCountEquals(0)
    }

    private fun showWallet(accounts: List<WalletAccount>) {
        compose.setContent {
            ClearAirTheme {
                WalletScreen(
                    mode = NetworkMode.MAINNET,
                    accounts = accounts,
                    tokenCounts = emptyMap(),
                    totalUsd = 100_001.0,
                    usdOf = { account -> account.balance?.balance?.toDouble()?.times(100_000.0) },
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

    @Test
    fun theWalletHeroAndItsBitcoinIslandMarkAnUnscannedAccount() {
        // The unscanned account has no balance of its own to mark, and no folded account is partial.
        showWallet(listOf(btc(0, "1"), btc(1, null)))

        incomplete().assertCountEquals(2)
    }

    @Test
    fun aFoldedPartialAccountMarksTheFoldRowTheIslandAndTheHero() {
        // The partial account is worth $1, under the fold, so its own row and its mark are folded away.
        showWallet(listOf(btc(0, "1"), btc(1, "0.00001", incomplete = true)))

        incomplete().assertCountEquals(3)
    }

    @Test
    fun aWalletOfCompleteScansSaysNothingMore() {
        showWallet(listOf(btc(0, "1"), btc(1, "0.00001")))

        incomplete().assertCountEquals(0)
    }

    private fun showAccount(incomplete: Boolean) {
        val account = btc(0, "0.5", incomplete = incomplete)
        compose.setContent {
            ClearAirTheme {
                AccountScreen(
                    walletName = "Air 1",
                    account = account,
                    showBalance = true,
                    onSend = {},
                    onReceive = {},
                    assets = AssetRows.of(account, emptyList(), emptyList(), emptyMap(), { null }, { _, _ -> null }),
                )
            }
        }
    }

    @Test
    fun theAccountTotalAndItsAssetRowMarkAPartialScan() {
        showAccount(incomplete = true)

        incomplete().assertCountEquals(2)
    }

    @Test
    fun anAccountOfACompleteScanSaysNothingMore() {
        showAccount(incomplete = false)

        incomplete().assertCountEquals(0)
    }

    private fun showAsset(incomplete: Boolean) {
        val asset = AssetRows.of(btc(0, "0.5", incomplete = incomplete), emptyList(), emptyList(), emptyMap(), { null }, { _, _ -> null }).single()
        compose.setContent {
            ClearAirTheme {
                AssetScreen(asset = asset, showBalance = true, onSend = {}, onReceive = {})
            }
        }
    }

    @Test
    fun theAccountsAssetPageMarksAPartialAmount() {
        showAsset(incomplete = true)

        incomplete().assertCountEquals(1)
    }

    @Test
    fun theAccountsAssetPageOfACompleteScanSaysNothingMore() {
        showAsset(incomplete = false)

        incomplete().assertCountEquals(0)
    }
}
