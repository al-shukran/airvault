package app.lumio.ui.wallets

import app.airvault.core.model.AccountId
import app.airvault.core.model.ChainId
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.home.HomeFormat
import app.lumio.home.NativeAsset
import app.lumio.wallets.WalletAccount
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Test

/** The wallet screens' state and text: the line under a wallet, the freshness of a total, the monograms, and the fold of a family's accounts. */
class WalletRowsTest {

    private fun account(
        chain: ChainId,
        index: Int = 0,
        balance: NativeAsset? = null,
        name: String? = null,
        script: String? = null,
    ) = WalletAccount(
        walletId = "wallet-demo",
        id = AccountId.of(chain, "0x" + "%040x".format(index + 1)),
        index = index,
        networkName = "network",
        coin = null,
        balance = balance,
        script = script,
        name = name,
    )

    private fun coins(amount: String, network: NetworkId = NetworkId(Networks.evm(10143), testnet = true)) =
        NativeAsset("EVM-10143", "MON", "Monad testnet", network, BigDecimal(amount))

    @Test
    fun summaryCountsAccountsAndTheAppsThatHoldThem() {
        assertEquals("No accounts", summaryLine(emptyList()))
        assertEquals("1 account · 1 app", summaryLine(listOf(account(Networks.evm(1L)))))
        assertEquals("2 accounts · 1 app", summaryLine(listOf(account(Networks.evm(1L)), account(Networks.evm(1L), index = 1))))
        val fourApps = listOf(
            account(Networks.BTC_MAINNET),
            account(Networks.evm(1L)),
            account(Networks.SOL_MAINNET),
            account(Networks.ALGO_MAINNET),
        )
        assertEquals("4 accounts · 4 apps", summaryLine(fourApps))
    }

    @Test
    fun updatedAgoReadsTheAgeInMinutesAndHours() {
        assertEquals("Updated just now", updatedAgo(0L))
        assertEquals("Updated just now", updatedAgo(59_999L))
        assertEquals("Updated just now", updatedAgo(-5_000L), "a clock that runs behind reads as just now")
        assertEquals("Updated 1 min ago", updatedAgo(60_000L))
        assertEquals("Updated 3 min ago", updatedAgo(3 * 60_000L + 12_000L))
        assertEquals("Updated 59 min ago", updatedAgo(59 * 60_000L))
        assertEquals("Updated 1 h ago", updatedAgo(60 * 60_000L))
        assertEquals("Updated 26 h ago", updatedAgo(26 * 60 * 60_000L))
    }

    @Test
    fun freshnessLineIsCheckingThenTheAge() {
        assertEquals("Checking…", freshnessLine(refreshing = true, updatedAtMs = 0L, nowMs = 0L))
        assertEquals("Checking…", freshnessLine(refreshing = true, updatedAtMs = null, nowMs = 0L))
        assertEquals("Not updated yet", freshnessLine(refreshing = false, updatedAtMs = null, nowMs = 5_000_000L))
        assertEquals("Updated 3 min ago", freshnessLine(refreshing = false, updatedAtMs = 1_000_000L, nowMs = 1_000_000L + 3 * 60_000L))
    }

    @Test
    fun accountsGroupByChainEthereumFirstAndSkipEmptyChains() {
        val accounts = listOf(
            account(Networks.BTC_MAINNET),
            account(Networks.evm(1L)),
            account(Networks.evm(1L), index = 1),
            account(Networks.ALGO_MAINNET),
        )
        val groups = accountsByChain(accounts)
        // Ethereum leads, as the approved Accounts frames list the islands (issue #1427).
        assertEquals(listOf(Networks.EIP155, Networks.BIP122, Networks.ALGORAND), groups.map { it.first })
        assertEquals(2, groups.single { it.first == Networks.EIP155 }.second.size)
    }

    @Test
    fun accountTitleIsTheNameInLenslyOrItsPlaceInTheWallet() {
        assertEquals("PulsarNova", accountTitle(account(Networks.evm(10143L), name = "PulsarNova")))
        assertEquals("Account 2", accountTitle(account(Networks.evm(10143L), index = 1)))
    }

    @Test
    fun monogramTakesTheCapitalsOfTheNameOrItsFirstLetters() {
        assertEquals("PN", monogramOf(account(Networks.evm(10143L), name = "PulsarNova")))
        assertEquals("CS", monogramOf(account(Networks.evm(10143L), name = "Cold Storage")))
        assertEquals("TR", monogramOf(account(Networks.evm(10143L), name = "Trading")))
        assertEquals("E2", monogramOf(account(Networks.evm(10143L), index = 1)), "an unnamed account is its chain's letter and its place")
        assertEquals("B1", monogramOf(account(Networks.BTC_TESTNET4)), "a Bitcoin account with no name is B and its place")
    }

    @Test
    fun accountSummaryIsTheScriptForBitcoinTheChainWithNoTokenAndTheAssetCountWithTokens() {
        val held = account(Networks.evm(10143L), balance = coins("12.5")).copy(networkName = "Ethereum")
        assertEquals("Ethereum", accountSummary(held, tokens = 0), "an account that holds no token names its chain")
        assertEquals("3 assets", accountSummary(held, tokens = 2), "the coin and two tokens")
        val bitcoin = account(Networks.BTC_TESTNET4, script = "Native SegWit")
        assertEquals("Native SegWit", accountSummary(bitcoin, tokens = 0))
    }

    @Test
    fun aBitcoinBalanceShowsFourDecimalsCutDownAndOtherCoinsAsBefore() {
        val btc = NativeAsset("BTC-T4", "BTC", "Bitcoin testnet4", NetworkId(Networks.BTC_TESTNET4, testnet = true), BigDecimal("0.2"))
        assertEquals("0.2000", nativeCoins(btc), "the frame's 0.2000 BTC")
        assertEquals("0.0104", nativeCoins(btc.copy(balance = BigDecimal("0.0104"))))
        assertEquals("0.0000", nativeCoins(btc.copy(balance = BigDecimal("0.00009"))), "cut down, never up")
        assertEquals("12.5", nativeCoins(coins("12.5")), "other coins keep HomeFormat.coins")
    }

    @Test
    fun aTokenAmountIsHomeCoinsBelowTenThousandThenThousandsAndMillionsCutDown() {
        assertEquals(HomeFormat.coins(BigDecimal("9999.99")), tokenCoins(BigDecimal("9999.99")), "under 10,000 keeps HomeFormat.coins")
        assertEquals("10K", tokenCoins(BigDecimal("10000")), "from 10,000 the .0 is dropped")
        assertEquals("19.9K", tokenCoins(BigDecimal("19999")), "cut down, never up")
        assertEquals("20.1K", tokenCoins(BigDecimal("20100")), "the frame's 20.1K USDC")
        assertEquals("9999.9K", tokenCoins(BigDecimal("9999999")), "under 10,000,000 is still thousands")
        assertEquals("10M", tokenCoins(BigDecimal("10000000")), "from 10,000,000 it is millions")
        assertEquals("12.5M", tokenCoins(BigDecimal("12500000")), "cut down, never up")
    }

    @Test
    fun theCoinLineNamesTheTopTokenAfterTheCoinOrNotAtAll() {
        val eth = NativeAsset("EVM-1", "ETH", "Ethereum", NetworkId(Networks.evm(1L), testnet = false), BigDecimal("11"))
        assertEquals("11 ETH · 20.1K USDC", coinsLine(eth, "20.1K USDC"), "the frame's line")
        assertEquals("11 ETH", coinsLine(eth, null), "an account with no priced token shows its coin alone")
    }

    @Test
    fun accountSummaryIsEmptyWhileNoReadHasLanded() {
        val unread = account(Networks.evm(10143L), balance = null)
        assertNull(accountSummary(unread, tokens = 0), "the address takes the summary's place")
    }

    @Test
    fun anUnnamedAccountIsItsPlaceAndItsChainsLetter() {
        assertEquals("Account 1", unnamedTitle(0))
        assertEquals("E1", unnamedMonogram(Networks.EIP155, 0))
        assertEquals("S3", unnamedMonogram(Networks.SOLANA, 2))
    }

    @Test
    fun foldKeepsAccountsWorthMoreThanTheThresholdAndAnyWithoutARead() {
        val big = account(Networks.evm(10143L), index = 0, balance = coins("10000"))
        val unread = account(Networks.evm(10143L), index = 1, balance = null)
        val priced = { _: WalletAccount -> 25_000.0 }
        val fold = foldAccounts(listOf(big, unread), priced)
        assertEquals(listOf(big, unread), fold.shown)
        assertEquals(emptyList(), fold.folded)
    }

    @Test
    fun foldTakesEmptyAccountsAndAccountsUnderTheThreshold() {
        val empty = account(Networks.evm(10143L), index = 0, balance = coins("0"))
        val small = account(Networks.evm(10143L), index = 1, balance = coins("4000"))
        val unpriced = account(Networks.evm(10143L), index = 2, balance = coins("3"))
        val big = account(Networks.evm(10143L), index = 3, balance = coins("9000"))
        val usdOf: (WalletAccount) -> Double? = { account -> if (account === big) 22_500.0 else if (account === small) 10_000.0 else null }
        val fold = foldAccounts(listOf(empty, small, unpriced, big), usdOf)
        assertEquals(listOf(unpriced, big), fold.shown, "shown accounts keep their order in the wallet")
        assertEquals(listOf(empty, small), fold.folded)
        assertEquals(1, fold.empty)
        assertEquals(1, fold.under)
        assertEquals("1 empty, 1 under \$13K", foldSummary(fold))
        assertEquals("2 More Accounts", moreAccountsTitle(2))
        assertEquals("1 More Account", moreAccountsTitle(1))
    }

    @Test
    fun foldSummaryNamesOnlyTheKindsThatAreThere() {
        val empty = account(Networks.evm(10143L), index = 0, balance = coins("0"))
        assertEquals("1 empty", foldSummary(foldAccounts(listOf(empty), usdOf = { null })))
        val small = account(Networks.evm(10143L), index = 1, balance = coins("1"))
        assertEquals("1 under \$13K", foldSummary(foldAccounts(listOf(small), usdOf = { 2.5 })))
    }

    @Test
    fun foldCountsTheTokensAnAccountHoldsWithItsCoin() {
        val empty = account(Networks.evm(10143L), index = 0, balance = coins("0"))
        val holdsTokens = account(Networks.evm(10143L), index = 1, balance = coins("0"))
        val tokenWorth = { account: WalletAccount -> if (account === holdsTokens) 20_000.0 else null }
        val fold = foldAccounts(listOf(empty, holdsTokens), usdOf = { null }, tokenUsdOf = tokenWorth)
        assertEquals(listOf(holdsTokens), fold.shown, "an empty coin with tokens worth the threshold stays in view")
        assertEquals(listOf(empty), fold.folded)
        val smallTokens = { _: WalletAccount -> 5_000.0 }
        assertEquals(emptyList(), foldAccounts(listOf(holdsTokens), usdOf = { null }, tokenUsdOf = smallTokens).shown)
    }

    @Test
    fun groupUsdIsNullWhenNoAccountHasAPrice() {
        val priced = account(Networks.evm(10143L), index = 0, balance = coins("1"))
        val unpriced = account(Networks.BTC_TESTNET4, index = 0, balance = null)
        val usdOf: (WalletAccount) -> Double? = { account -> if (account === priced) 25.0 else null }
        assertEquals(25.0, groupUsd(listOf(priced, unpriced), usdOf))
        assertNull(groupUsd(listOf(unpriced), usdOf))
    }
}
