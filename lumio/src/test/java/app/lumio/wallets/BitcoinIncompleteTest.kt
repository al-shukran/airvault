package app.lumio.wallets

import app.airvault.core.model.AccountId
import app.lumio.data.asset.AssetId
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.price.Price
import app.lumio.home.NativeAsset
import app.lumio.pair.PairedWallet
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test

/**
 * Which Bitcoin figures may be less than the coins held (#3791), by the rule of the Portfolio's Bitcoin row: some Bitcoin account has a balance, and some
 * has none yet or one from a scan that failed part way. A wallet total and the total of all wallets carry it, though an unscanned account adds no holding.
 */
class BitcoinIncompleteTest {
    private val bitcoin = NetworkId(Networks.BTC_MAINNET, testnet = false)
    private val ethereum = NetworkId(Networks.evm(1L), testnet = false)

    private fun btc(walletId: String, index: Int, amount: String?, incomplete: Boolean = false) = WalletAccount(
        walletId = walletId,
        id = AccountId.of(bitcoin.chain, "bc1q" + "%038d".format(index)),
        index = index,
        networkName = "Bitcoin",
        coin = null,
        balance = amount?.let { NativeAsset(NativeAsset.idOf(bitcoin), "BTC", "Bitcoin", bitcoin, BigDecimal(it), incomplete = incomplete) },
        incomplete = incomplete,
    )

    private fun eth(walletId: String, index: Int) = WalletAccount(
        walletId = walletId,
        id = AccountId.of(ethereum.chain, "0x" + "%040x".format(index + 1)),
        index = index,
        networkName = "Ethereum",
        coin = null,
        balance = NativeAsset(NativeAsset.idOf(ethereum), "ETH", "Ethereum", ethereum, BigDecimal.ONE),
    )

    private fun wallet(id: String) = PairedWallet(id = id, name = id, fingerprint = 1L, createdAtMs = 1L, bitcoin = emptyList())

    private val prices: Map<AssetId, Price> = mapOf(
        AssetId.Native(bitcoin) to Price(usd = 100_000.0, change24hPct = 1.0, asOfMs = 1L, stale = false),
        AssetId.Native(ethereum) to Price(usd = 4_000.0, change24hPct = 1.0, asOfMs = 1L, stale = false),
    )

    @Test
    fun aPartialScanIsIncomplete() = assertTrue(bitcoinIncomplete(listOf(btc("a", 0, "1"), btc("a", 1, "0.5", incomplete = true))))

    @Test
    fun aScannedAccountBesideAnUnscannedOneIsIncomplete() = assertTrue(bitcoinIncomplete(listOf(btc("a", 0, "1"), btc("a", 1, null))))

    @Test
    fun noScannedAccountHasNoFigureToMark() = assertFalse(bitcoinIncomplete(listOf(btc("a", 0, null), btc("a", 1, null))))

    @Test
    fun completeScansAreNotIncomplete() = assertFalse(bitcoinIncomplete(listOf(btc("a", 0, "1"), btc("a", 1, "0.5"))))

    @Test
    fun noBitcoinAccountIsNotIncomplete() = assertFalse(bitcoinIncomplete(listOf(eth("a", 0))))

    @Test
    fun aWalletTotalCarriesItsBitcoinMark() {
        val view = WalletsView(
            wallets = listOf(wallet("a"), wallet("b")),
            accounts = mapOf("a" to listOf(btc("a", 0, "1"), btc("a", 1, null), eth("a", 2)), "b" to listOf(btc("b", 0, "1"), eth("b", 1))),
            prices = prices,
        )

        // Wallet a's unscanned account has no balance, so it is not among the holdings the total adds up: the mark comes from the accounts.
        assertTrue(view.total("a").incomplete)
        assertEquals(104_000.0, view.total("a").usd!!, 1e-9)
        assertFalse(view.total("b").incomplete)
        assertTrue(view.incomplete())
    }

    @Test
    fun theTotalOfAllWalletsCountsTheirBitcoinAccountsTogether() {
        // Wallet a has the only scanned account and wallet b the only unscanned one: neither wallet's own figure is marked, the sum of both is.
        val view = WalletsView(
            wallets = listOf(wallet("a"), wallet("b")),
            accounts = mapOf("a" to listOf(btc("a", 0, "1")), "b" to listOf(btc("b", 0, null), eth("b", 1))),
            prices = prices,
        )

        assertFalse(view.total("a").incomplete)
        assertFalse(view.total("b").incomplete)
        assertTrue(view.incomplete())
    }

    @Test
    fun wholeWalletsAreNotIncomplete() {
        val view = WalletsView(wallets = listOf(wallet("a")), accounts = mapOf("a" to listOf(btc("a", 0, "1"), eth("a", 1))), prices = prices)

        assertFalse(view.total("a").incomplete)
        assertFalse(view.incomplete())
    }
}
