package app.lumio.ui.asset

import app.airvault.core.model.AccountId
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.home.NativeAsset
import app.lumio.wallets.AccountCoin
import app.lumio.wallets.WalletAccount
import app.lumio.watchlist.WatchedAsset
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test

/**
 * The Asset page's holdings row and Holdings Breakdown mark a Bitcoin total that may be less than the coins held, counted over every account that can
 * hold the coin, and the Send and Receive pickers mark a partial account's drawn amount (#3791).
 */
class CoinIncompleteTest {
    private val bitcoin = NetworkId(Networks.BTC_MAINNET, testnet = false)
    private val testnet4 = NetworkId(Networks.BTC_TESTNET4, testnet = true)
    private val ethereum = NetworkId(Networks.evm(1L), testnet = false)

    private fun btc(index: Int, amount: String?, incomplete: Boolean = false, network: NetworkId = bitcoin) = WalletAccount(
        walletId = "wallet-a",
        id = AccountId.of(network.chain, "bc1q" + "%038d".format(index)),
        index = index,
        networkName = "Bitcoin",
        coin = AccountCoin(symbol = "BTC", name = "Bitcoin", network = network),
        balance = amount?.let { NativeAsset(NativeAsset.idOf(network), "BTC", "Bitcoin", network, BigDecimal(it), incomplete = incomplete) },
        incomplete = incomplete,
    )

    @Test
    fun aPartialScanThatReadNothingMarksTheOthersTotal() = assertTrue(holdingsIncomplete(listOf(btc(0, "1"), btc(1, "0", incomplete = true)), WatchedAsset(bitcoin)))

    @Test
    fun anUnscannedAccountMarksTheOthersTotal() = assertTrue(holdingsIncomplete(listOf(btc(0, "1"), btc(1, null)), WatchedAsset(bitcoin)))

    @Test
    fun completeScansSayNothingMore() = assertFalse(holdingsIncomplete(listOf(btc(0, "1"), btc(1, "0")), WatchedAsset(bitcoin)))

    @Test
    fun anotherCoinIsNotMarkedByABitcoinScan() = assertFalse(holdingsIncomplete(listOf(btc(0, "1", incomplete = true), btc(1, null)), WatchedAsset(ethereum)))

    @Test
    fun onlyAccountsThatCanHoldTheCoinCount() =
        assertFalse(holdingsIncomplete(listOf(btc(0, "1"), btc(1, null, network = testnet4)), WatchedAsset(bitcoin)))

    @Test
    fun thePickerMarksAPartialAccountsDrawnAmount() = assertEquals("Incomplete", pickerNote(btc(0, "0.5", incomplete = true), BigDecimal("0.5")))

    @Test
    fun thePickerMarksNoRowWithoutAnAmount() = assertNull(pickerNote(btc(0, "0", incomplete = true), null))

    @Test
    fun thePickerLeavesACompleteAccountUnmarked() = assertNull(pickerNote(btc(0, "0.5"), BigDecimal("0.5")))
}
