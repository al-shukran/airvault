package app.lumio.ui.screenshot

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.airvault.core.model.AccountId
import app.lensly.core.btc.BtcNetwork
import app.lumio.btc.networkId
import app.lumio.chains.ChainHolding
import app.lumio.data.Clock
import app.lumio.data.asset.AssetId
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.price.Price
import app.lumio.data.price.PricePoint
import app.lumio.data.price.PriceSeries
import app.lumio.data.provider.solana.SOLANA_DEVNET
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxStatus
import app.lumio.evm.EvmChain
import app.lumio.home.NativeAsset
import app.lumio.network.NetworkMode
import app.lumio.tokens.Token
import app.lumio.tokens.TokenHolding
import app.lumio.transactions.TxFeedItem
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.kit.LumioTab
import app.lumio.ui.kit.WalletEmblemTone
import app.lumio.ui.network.PanelWallet
import app.lumio.ui.shell.LumioPageScreen
import app.lumio.ui.shell.LumioRootScreen
import app.lumio.ui.wallets.AccountScreen
import app.lumio.ui.wallets.AssetRowModel
import app.lumio.ui.wallets.AssetRows
import app.lumio.ui.wallets.AssetScreen
import app.lumio.ui.wallets.WalletRow
import app.lumio.ui.wallets.WalletScreen
import app.lumio.ui.wallets.WalletsScreen
import app.lumio.ui.wallets.moreAccountsTitle
import app.lumio.wallets.AccountCoin
import app.lumio.wallets.WalletAccount
import app.lumio.wallets.WalletReads
import java.math.BigDecimal
import java.math.BigInteger
import java.time.ZoneOffset
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** One day in milliseconds, the spacing of the price points in the chart golden. */
private const val DAY_MS = 86_400_000L

/** The time the wallet goldens are drawn at, so the freshness line reads the same on every run. */
private const val FIXED_NOW = 1_731_800_000_000L

/** The clock of the goldens: [FIXED_NOW] at every read. */
private val fixedClock = Clock { FIXED_NOW }

/** A read three minutes before [FIXED_NOW], which the freshness line shows as "Updated 3 min ago". */
private const val UPDATED_3_MIN_AGO = FIXED_NOW - 3 * 60_000L

/** The day the test wallet was paired, which its detail line reads as "7 Nov" in UTC. */
private const val PAIRED_AT_MS = 1_731_000_000_000L

/** A small phone, 360 by 640 dp, which the wallet goldens also draw at font scale 2.0. */
private val SMALL_PHONE = DpSize(360.dp, 640.dp)

/** How long the paused clock runs after a tap, so the frames that show the tapped state are drawn before the capture. */
private const val SETTLE_MS = 1_000L

/** A landscape phone, 640 by 360 dp. */
private val LANDSCAPE = DpSize(640.dp, 360.dp)

/**
 * The goldens of the wallet-first screens: the Wallets start screen, one wallet's accounts, one account and one asset. Each shows its fullest common state,
 * on the testnet side where the owner's coins are, and the edge states: an empty activity, a zero balance, hidden balances and long names. Recorded with
 * `:lumio:recordRoborazziDebug` (on the Linux runner, `record-goldens.yml`), checked with `:lumio:verifyRoborazziDebug`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WalletScreensScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private val bitcoin = WalletAccount(
        walletId = "wallet-demo",
        id = AccountId.of(Networks.BTC_TESTNET4, "tb1qk3z8f0d6c2m9a7v4w5x1y2z3q4r5s6t7u8v9w0"),
        index = 0,
        networkName = "Bitcoin Testnet4",
        coin = AccountCoin("BTC", "Bitcoin Testnet4", BtcNetwork.TESTNET4.networkId()),
        balance = NativeAsset("BTC-testnet4", "BTC", "Bitcoin Testnet4", BtcNetwork.TESTNET4.networkId(), BigDecimal("0.0012")),
        script = "Native SegWit",
    )
    private val ethereum = WalletAccount(
        walletId = "wallet-demo",
        id = AccountId.of(Networks.evm(10143), "0x" + "a1b2c3d4".repeat(5)),
        index = 0,
        networkName = "Monad testnet",
        coin = AccountCoin("MON", "Monad testnet", NetworkId(Networks.evm(10143), testnet = true)),
        balance = NativeAsset("EVM-10143", "MON", "Monad testnet", NetworkId(Networks.evm(10143), testnet = true), BigDecimal("12.5")),
    )
    private val solana = WalletAccount(
        walletId = "wallet-demo",
        id = AccountId.of(Networks.SOL_DEVNET, "7xKXtg2CW87d97TXJSDpbD5jBkheTqA83TZRuJosgAsU"),
        index = 0,
        networkName = "Solana Devnet",
        coin = AccountCoin("SOL", "Solana Devnet", SOLANA_DEVNET),
        balance = NativeAsset("SOL-devnet", "SOL", "Solana Devnet", SOLANA_DEVNET, BigDecimal("0.4")),
        // Read before the latest Solana read began, so the kept balance says how old it is.
        readAtMs = FIXED_NOW - 4 * 60_000L,
    )
    private val algorand = WalletAccount(
        walletId = "wallet-demo",
        id = AccountId.of(Networks.ALGO_TESTNET, "ALGOADDRESSEXAMPLEFORSCREENSHOTONLY0000000000000000000000000"),
        index = 0,
        networkName = "Algorand Testnet",
        coin = null,
        balance = null,
    )
    private val zeroEthereum = ethereum.copy(
        balance = NativeAsset("EVM-10143", "MON", "Monad testnet", NetworkId(Networks.evm(10143), testnet = true), BigDecimal.ZERO),
    )

    private val monad = EvmChain(10143L, "Monad testnet", "MON", 18, true, "https://testnet.monadexplorer.com")
    private val usdc = Token(10143L, "0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48", "USDC", "USD Coin", 6)
    private val usdcHolding = TokenHolding(monad, usdc, BigInteger.valueOf(1_250_500_000L), atMs = 0L)
    private val etherAsset = TxAsset(contract = null, symbol = "MON", name = "Monad", decimals = 18)
    private val usdcAsset = TxAsset(contract = usdc.contract, symbol = "USDC", name = "USD Coin", decimals = 6)
    private val splUsdc = ChainHolding(
        "USDC",
        "Solana Devnet",
        BigInteger("1500000"),
        6,
        AssetId.Spl(NetworkId(Networks.SOL_DEVNET, testnet = true), "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"),
    )

    /** The prices the goldens show: the Monad coin at $2.50 and the USDC token at $1. */
    private val prices: Map<AssetId, Price> = mapOf(
        AssetId.Native(NetworkId(Networks.evm(10143), testnet = true)) to Price(usd = 2.5, change24hPct = null, asOfMs = 0L, stale = false),
        AssetId.Erc20.of(NetworkId(Networks.evm(10143), testnet = true), usdc.contract) to Price(usd = 1.0, change24hPct = 0.01, asOfMs = 0L, stale = false),
    )

    /** The asset rows of [account] as the account screen lists them, priced by [prices] and with no registry logos. */
    private fun rowsOf(account: WalletAccount, tokens: List<TokenHolding> = emptyList(), holdings: List<ChainHolding> = emptyList()): List<AssetRowModel> =
        AssetRows.of(account, tokens, holdings, prices, network = { null }, token = { _, _ -> null })

    /** The wallets of the Accounts tab: the testnet side's two wallets, with their totals. */
    private val walletRows = listOf(
        WalletRow("wallet-demo", "Demo", summary = "4 accounts · 4 apps", usd = 1234.56),
        WalletRow("wallet-second", "Savings", summary = "2 accounts · 1 app", usd = 980.0, tone = WalletEmblemTone.STONE),
    )

    /** The Air 1 wallet of the approved frames: its two wallets on the Accounts tab, with their totals and 24-hour changes. */
    private val frameWalletRows = listOf(
        WalletRow("wallet-air-1", "Air 1", summary = "30 accounts · 4 apps", usd = 149_769.10, changePct = -1.15, active = true),
        WalletRow("wallet-air-2", "Air 2", summary = "3 accounts · 2 apps", usd = 2_140.55, changePct = 0.62, tone = WalletEmblemTone.STONE),
    )

    /** PulsarNova, the account of the approved account frame p1-06: Trading in Group DeFi, index 5, holding 11 ETH. */
    private val frameAccount = ethereum.copy(
        id = AccountId.of(Networks.evm(10143), "0x10203040" + "0".repeat(24) + "8191122b"),
        index = 5,
        name = "PulsarNova",
        label = "Trading",
        group = "Group DeFi",
        balance = ethereum.balance?.copy(symbol = "ETH", balance = BigDecimal("11")),
    )

    /** The accounts of the approved wallet frame p1-05, by name: ten Ethereum accounts (four empty, three under $13K) and two Bitcoin ones. */
    private val frameWalletAccounts: List<WalletAccount> = listOf(
        frameAccount,
        frameNamed(1, "NothingLess", "0x10203040" + "0".repeat(24) + "8191127a", "Ethereum", "4"),
        frameNamed(0, "FelixStone", "0x10203040" + "0".repeat(24) + "8191122D", "Arbitrum", "3.23"),
        frameNamed(6, "Empty A", "0x10203040" + "0".repeat(24) + "8191a001", "Ethereum", "0"),
        frameNamed(7, "Empty B", "0x10203040" + "0".repeat(24) + "8191a002", "Ethereum", "0"),
        frameNamed(8, "Empty C", "0x10203040" + "0".repeat(24) + "8191a003", "Ethereum", "0"),
        frameNamed(9, "Empty D", "0x10203040" + "0".repeat(24) + "8191a004", "Ethereum", "0"),
        frameNamed(10, "Under A", "0x10203040" + "0".repeat(24) + "8191a005", "Ethereum", "1"),
        frameNamed(11, "Under B", "0x10203040" + "0".repeat(24) + "8191a006", "Ethereum", "2"),
        frameNamed(12, "Under C", "0x10203040" + "0".repeat(24) + "8191a007", "Ethereum", "3"),
        bitcoin.copy(id = AccountId.of(Networks.BTC_TESTNET4, "bc1qk3z8f0d6c2m9a7v4w5x1y2z3q4r5s6t7u8v7k2m"), name = "Savings", index = 0, balance = bitcoin.balance?.copy(balance = BigDecimal("0.2000"))),
        bitcoin.copy(id = AccountId.of(Networks.BTC_TESTNET4, "bc1qk3z8f0d6c2m9a7v4w5x1y2z3q4r5s6t7u8v7k3f9x"), name = "Spending", index = 1, balance = bitcoin.balance?.copy(balance = BigDecimal("0.0104"))),
    ) + (0 until 12).map { n ->
        // Eighteen more accounts below the fold, in Solana and Algorand, so the wallet holds 30 accounts in 4 apps as the frame says.
        solana.copy(id = AccountId.of(Networks.SOL_DEVNET, "7xKXtg2CW87d97TXJSDpbD5jBkheTqA83TZRuJosgAs%02d".format(n)), index = n, name = "Sol $n")
    } + (0 until 6).map { n ->
        algorand.copy(id = AccountId.of(Networks.ALGO_TESTNET, "ALGOSCREENSHOTONLY%02d".format(n)), index = n, name = "Algo $n")
    }

    /** An Ethereum account of the approved frame p1-05, under [name], with [coins] of the Monad coin and the given index. */
    private fun frameNamed(index: Int, name: String, address: String, network: String, coins: String) = ethereum.copy(
        id = AccountId.of(Networks.evm(10143), address),
        index = index,
        name = name,
        networkName = network,
        balance = ethereum.balance?.copy(symbol = "ETH", balance = BigDecimal(coins)),
    )

    /** The dollars of each account of the frame p1-05, by its name: the fold takes the empty and the under-$13K ones. */
    private val frameUsd: Map<String, Double> = mapOf(
        "PulsarNova" to 70_885.55,
        "NothingLess" to 17_142.80,
        "FelixStone" to 13_842.81,
        "Empty A" to 0.0,
        "Empty B" to 0.0,
        "Empty C" to 0.0,
        "Empty D" to 0.0,
        "Under A" to 4_000.0,
        "Under B" to 8_000.0,
        "Under C" to 6_857.50,
        "Savings" to 21_684.07,
        "Spending" to 1_127.57,
    )

    private val frameUsdOf: (WalletAccount) -> Double? = { account -> account.name?.let { frameUsd[it] } }

    /** 21 November, the day Air 1 was paired, which the frame's detail line reads as "paired 21 Nov" in UTC. */
    private val FRAME_PAIRED_AT_MS = 1_732_190_400_000L

    /** The frame's Accounts tab, account page and the top bar's gesture area: 360 by 740 dp, and 24 dp under the tab bar. */
    private val FRAME_PHONE = DpSize(360.dp, 740.dp)
    private val NAV_GESTURE_AREA = 24.dp

    /** The dollar values the wallet goldens show: the Monad coin at $2.50, and no price for the other chains. */
    private val usdOf: (WalletAccount) -> Double? = { account ->
        if (account.namespace == Networks.EIP155) account.balance?.balance?.multiply(BigDecimal("2.5"))?.toDouble() else null
    }

    @Test
    fun wallets() = compose.lumioSnapshot("wallets", frame = FRAME_PHONE, content = walletsFrame)

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun walletsLight() = compose.lumioSnapshot("wallets_light", frame = FRAME_PHONE, content = walletsFrame)

    /** The Accounts tab of the approved frame: the root's top bar and tab bar around the two wallets, and the gesture area under the tab bar. */
    private val walletsFrame: @Composable () -> Unit = {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.weight(1f)) {
                LumioRootScreen(
                    tab = LumioTab.ACCOUNTS,
                    mode = NetworkMode.MAINNET,
                    onMode = {},
                    panelWallets = listOf(PanelWallet(id = "wallet-air-1", name = "Air 1", detail = "", tone = WalletEmblemTone.BLUE)),
                    activeWalletId = "wallet-air-1",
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
                ) {
                    WalletsScreen(
                        rows = frameWalletRows,
                        totalUsd = 151_909.65,
                        showTotal = true,
                        refreshing = false,
                        updatedAtMs = UPDATED_3_MIN_AGO,
                        notice = null,
                        onWallet = {},
                        onPair = {},
                        onRefresh = {},
                        clock = fixedClock,
                    )
                }
            }
            Spacer(Modifier.height(NAV_GESTURE_AREA))
        }
    }

    /** The totals are hidden: the group total and each wallet's total show the mask, and nothing moves. */
    @Test
    fun walletsHiddenTotals() = compose.lumioSnapshot("wallets_hidden") {
        WalletsScreen(
            rows = walletRows,
            totalUsd = 2214.56,
            showTotal = false,
            refreshing = false,
            updatedAtMs = UPDATED_3_MIN_AGO,
            notice = null,
            onWallet = {},
            onPair = {},
            onRefresh = {},
            clock = fixedClock,
        )
    }

    @Test
    fun walletsEmpty() = compose.lumioSnapshot("wallets_empty") {
        WalletsScreen(
            rows = emptyList(),
            totalUsd = null,
            showTotal = true,
            refreshing = false,
            updatedAtMs = null,
            notice = null,
            onWallet = {},
            onPair = {},
            onRefresh = {},
            clock = fixedClock,
        )
    }

    /** A read that did not answer: its note says so beside the age of the last complete read, and the balances kept from before stay. */
    @Test
    fun walletsNotice() = compose.lumioSnapshot("wallets_notice") {
        WalletsScreen(
            rows = listOf(WalletRow("wallet-demo", "Demo", summary = "4 accounts · 4 apps", usd = null)),
            totalUsd = null,
            showTotal = true,
            refreshing = false,
            updatedAtMs = UPDATED_3_MIN_AGO,
            notice = "Some balances could not be refreshed. The last known balances are shown.",
            onWallet = {},
            onPair = {},
            onRefresh = {},
            clock = fixedClock,
        )
    }

    /** The Accounts tab before its balances are read: skeleton rows hold the places of the wallets, and the pair intro does not show. */
    @Test
    fun walletsLoading() = compose.lumioSnapshot("wallets_loading") {
        WalletsScreen(
            rows = emptyList(),
            totalUsd = null,
            showTotal = true,
            refreshing = false,
            updatedAtMs = null,
            notice = null,
            onWallet = {},
            onPair = {},
            onRefresh = {},
            loading = true,
            clock = fixedClock,
        )
    }

    /** The first wallet's total includes a Bitcoin scan that failed part way: its row and the header total each say "Incomplete" (#3791). */
    @Test
    fun walletsIncomplete() = compose.lumioSnapshot("wallets_incomplete") { WalletsIncomplete() }

    @Test
    fun walletsIncompleteSmallPhoneLargeFont() = compose.lumioSnapshot("wallets_incomplete_font_2", frame = SMALL_PHONE, fontScale = 2f) { WalletsIncomplete() }

    @Composable
    private fun WalletsIncomplete() = WalletsScreen(
        rows = walletRows.mapIndexed { index, row -> if (index == 0) row.copy(incomplete = true) else row },
        totalUsd = 2214.56,
        showTotal = true,
        refreshing = false,
        updatedAtMs = UPDATED_3_MIN_AGO,
        notice = null,
        onWallet = {},
        onPair = {},
        onRefresh = {},
        clock = fixedClock,
        incomplete = true,
    )

    /** A small phone at font scale 2.0: the wallet names wrap to a second line, and nothing clips or ends in an ellipsis. */
    @Test
    fun walletsSmallPhoneLargeFont() = compose.lumioSnapshot("wallets_small_font_2", frame = SMALL_PHONE, fontScale = 2f) {
        WalletsScreen(
            rows = walletRows + WalletRow("wallet-long", "Savings for the house, the garden and the car", summary = "2 accounts · 1 app", usd = 5.0),
            totalUsd = 2219.56,
            showTotal = true,
            refreshing = false,
            updatedAtMs = UPDATED_3_MIN_AGO,
            notice = null,
            onWallet = {},
            onPair = {},
            onRefresh = {},
            clock = fixedClock,
        )
    }

    @Test
    fun walletsLandscape() = compose.lumioSnapshot("wallets_landscape", frame = LANDSCAPE) {
        WalletsScreen(
            rows = walletRows,
            totalUsd = 2214.56,
            showTotal = true,
            refreshing = false,
            updatedAtMs = UPDATED_3_MIN_AGO,
            notice = null,
            onWallet = {},
            onPair = {},
            onRefresh = {},
            clock = fixedClock,
        )
    }

    /** One wallet's accounts on the testnet side: Bitcoin, Ethereum, Solana and Algorand, each with its address and its asset count. */
    /** One wallet's accounts, as the approved frame p1-05 draws them: Air 1's Ethereum and Bitcoin accounts, in the page's top bar. */
    @Test
    fun walletAccounts() = compose.lumioSnapshot("wallet_accounts", frame = FRAME_PHONE, content = walletAccountsFrame)

    private val walletAccountsFrame: @Composable () -> Unit = {
        LumioPageScreen(title = "Air 1", backLabel = null, offline = null, onBack = {}, onLock = {}) {
            WalletScreen(
                mode = NetworkMode.MAINNET,
                accounts = frameWalletAccounts,
                tokenCounts = mapOf(frameWalletAccounts[0] to 2),
                topTokens = mapOf(frameWalletAccounts[0] to "20.1K USDC"),
                totalUsd = 149_769.10,
                usdOf = frameUsdOf,
                showTotal = true,
                showBalances = true,
                updatedAtMs = UPDATED_3_MIN_AGO,
                notice = null,
                changePct = -1.15,
                changeUsd = -1_728.13,
                pairedAtMs = FRAME_PAIRED_AT_MS,
                zone = ZoneOffset.UTC,
                onAccount = {},
                onRefresh = {},
                clock = fixedClock,
            )
        }
    }

    /** The testnet side with its Solana devnet unreachable: the Solana island says so under its eyebrow, and its account keeps the balance it had. */
    @Test
    fun walletAccountsProviderError() = compose.lumioSnapshot("wallet_provider_error") {
        WalletScreen(
            mode = NetworkMode.TESTNET,
            accounts = listOf(bitcoin, ethereum, solana, algorand),
            tokenCounts = mapOf(ethereum to 2),
            totalUsd = 31.25,
            usdOf = usdOf,
            showTotal = true,
            showBalances = true,
            updatedAtMs = UPDATED_3_MIN_AGO,
            notice = null,
            pairedAtMs = PAIRED_AT_MS,
            zone = ZoneOffset.UTC,
            onAccount = {},
            onRefresh = {},
            reads = WalletReads(unreachable = setOf(Networks.SOL_DEVNET), startedAtMs = mapOf(Networks.SOLANA to UPDATED_3_MIN_AGO)),
            clock = fixedClock,
        )
    }

    /** Accounts that hold nothing, or are under the threshold, fold into one row, which shows them in place when it is opened. */
    @Test
    fun walletAccountsFolded() = compose.lumioSnapshot("wallet_accounts_folded", content = foldedWallet)

    @Test
    fun walletAccountsFoldOpen() = compose.lumioSnapshot(
        name = "wallet_accounts_fold_open",
        beforeCapture = {
            onNodeWithText("More Accounts", substring = true).performTouchInput { click() }
            // Idle the looper before the paused clock moves: advancing the clock first left the fold row's ripple pressed at the capture (#720).
            waitForIdle()
            mainClock.advanceTimeBy(SETTLE_MS)
        },
        content = foldedWallet,
    )

    private val foldedWallet: @Composable () -> Unit = {
        WalletScreen(
            mode = NetworkMode.TESTNET,
            accounts = listOf(
                funded(0, "PulsarNova", "4000"),
                funded(1, "NothingLess", "10000"),
                funded(2, "FelixStone", "0"),
                funded(3, "Cold Storage", "0.5"),
                funded(4, "Trading", "0"),
            ),
            tokenCounts = emptyMap(),
            totalUsd = 35_000.0,
            usdOf = usdOf,
            showTotal = true,
            showBalances = true,
            updatedAtMs = UPDATED_3_MIN_AGO,
            notice = null,
            pairedAtMs = PAIRED_AT_MS,
            zone = ZoneOffset.UTC,
            onAccount = {},
            onRefresh = {},
            clock = fixedClock,
        )
    }

    /** An Ethereum account of the test wallet with [coins] of the Monad coin, under the given name in Lensly. */
    private fun funded(index: Int, name: String, coins: String) = ethereum.copy(
        id = AccountId.of(Networks.evm(10143), "0x" + "%040x".format(index + 1)),
        index = index,
        balance = ethereum.balance?.copy(balance = BigDecimal(coins)),
        name = name,
    )

    /** The accounts of [foldedWallet] that fold: two that hold nothing and two that are under the threshold. */
    private val FOLDED_COUNT = 4

    /** A wallet with no account on the side: its hero says so, and no island is drawn. */
    @Test
    fun walletAccountsEmpty() = compose.lumioSnapshot("wallet_accounts_empty") {
        WalletScreen(
            mode = NetworkMode.MAINNET,
            accounts = emptyList(),
            tokenCounts = emptyMap(),
            totalUsd = null,
            usdOf = usdOf,
            showTotal = true,
            showBalances = true,
            updatedAtMs = UPDATED_3_MIN_AGO,
            notice = null,
            onAccount = {},
            onRefresh = {},
            clock = fixedClock,
        )
    }

    /** Accounts whose balances no read has reached: each value is a bar of its size, and the rows keep their places. */
    @Test
    fun walletAccountsHiddenWhileReading() = compose.lumioSnapshot("wallet_accounts_reading") {
        WalletScreen(
            mode = NetworkMode.MAINNET,
            accounts = listOf(ethereum.copy(networkName = "Ethereum", balance = null)),
            tokenCounts = emptyMap(),
            totalUsd = null,
            usdOf = usdOf,
            showTotal = false,
            showBalances = false,
            reads = WalletReads(checking = setOf(Networks.EIP155)),
            refreshing = true,
            updatedAtMs = null,
            notice = null,
            onAccount = {},
            onRefresh = {},
            clock = fixedClock,
        )
    }

    /** A wallet with hidden totals and balances: every amount reads as the mask, and nothing moves. */
    @Test
    fun walletAccountsHidden() = compose.lumioSnapshot("wallet_accounts_hidden") {
        WalletScreen(
            mode = NetworkMode.TESTNET,
            accounts = listOf(bitcoin, ethereum, solana),
            tokenCounts = mapOf(ethereum to 2),
            totalUsd = 31.25,
            usdOf = usdOf,
            showTotal = false,
            showBalances = false,
            updatedAtMs = UPDATED_3_MIN_AGO,
            notice = null,
            onAccount = {},
            onRefresh = {},
            clock = fixedClock,
        )
    }

    /** An account name that runs past the width of the screen: it wraps to a second line, and nothing ends in an ellipsis. */
    @Test
    fun walletLongName() = compose.lumioSnapshot("wallet_long_name") {
        WalletScreen(
            mode = NetworkMode.TESTNET,
            accounts = listOf(ethereum.copy(name = "An account name that the owner gave it in Lensly and that keeps going past one line")),
            tokenCounts = mapOf(ethereum to 12),
            totalUsd = 31.25,
            usdOf = usdOf,
            showTotal = true,
            showBalances = true,
            updatedAtMs = UPDATED_3_MIN_AGO,
            notice = null,
            onAccount = {},
            onRefresh = {},
            clock = fixedClock,
        )
    }

    /** A small phone at font scale 2.0: the totals, the monograms and the rows reflow, and the address stays whole. */
    @Test
    fun walletSmallPhoneLargeFont() = compose.lumioSnapshot("wallet_small_font_2", frame = SMALL_PHONE, fontScale = 2f) {
        WalletScreen(
            mode = NetworkMode.TESTNET,
            accounts = listOf(bitcoin, ethereum, solana),
            tokenCounts = mapOf(ethereum to 2),
            totalUsd = 31.25,
            usdOf = usdOf,
            showTotal = true,
            showBalances = true,
            updatedAtMs = UPDATED_3_MIN_AGO,
            notice = null,
            onAccount = {},
            onRefresh = {},
            clock = fixedClock,
        )
    }

    @Test
    fun walletLandscape() = compose.lumioSnapshot("wallet_landscape", frame = LANDSCAPE) {
        WalletScreen(
            mode = NetworkMode.TESTNET,
            accounts = listOf(bitcoin, ethereum, solana),
            tokenCounts = mapOf(ethereum to 2),
            totalUsd = 31.25,
            usdOf = usdOf,
            showTotal = true,
            showBalances = true,
            updatedAtMs = UPDATED_3_MIN_AGO,
            notice = null,
            onAccount = {},
            onRefresh = {},
            clock = fixedClock,
        )
    }

    /** An Ethereum account with one held token and two transactions: the Assets tab lists its coins, and Activity is one tap away. */
    @Test
    fun accountEthereumWithTokensAndActivity() = compose.lumioSnapshot("account_ethereum_activity", frame = FRAME_PHONE, content = frameAccountScreen)

    /** The approved frame p1-06: PulsarNova of Air 1 in the account page's top bar, with the Assets and Activity tabs and the balance. */
    private val frameAccountScreen: @Composable () -> Unit = {
        LumioPageScreen(title = "PulsarNova", backLabel = null, offline = null, onBack = {}, onLock = {}, index = "#5") {
            AccountScreen(
                walletName = "Air 1",
                account = frameAccount,
                showBalance = true,
                assets = rowsOf(frameAccount, tokens = listOf(usdcHolding)),
                activity = ethereumActivity,
                onSend = {},
                onReceive = {},
                onRefresh = {},
                clock = fixedClock,
            )
        }
    }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun accountEthereumLight() = compose.lumioSnapshot("account_ethereum_light", content = accountEthereumScreen)

    /** The Activity tab of the same account: its transactions, in their own rows. */
    @Test
    fun accountEthereumActivityTab() = compose.lumioSnapshot(
        name = "account_ethereum_activity_tab",
        beforeCapture = {
            onNodeWithText("Activity").performClick()
            mainClock.advanceTimeBy(SETTLE_MS)
        },
        content = accountEthereumScreen,
    )

    private val accountEthereumScreen: @Composable () -> Unit = {
        AccountScreen(
            walletName = "Demo",
            account = ethereum.copy(name = "PulsarNova", label = "Trading", group = "Group DeFi"),
            showBalance = true,
            assets = rowsOf(ethereum, tokens = listOf(usdcHolding)),
            activity = ethereumActivity,
            updatedAtMs = UPDATED_3_MIN_AGO,
            onSend = {},
            onReceive = {},
            onOpenTransaction = {},
            onRefresh = {},
            clock = fixedClock,
            zone = ZoneOffset.UTC,
        )
    }

    /**
     * A Bitcoin account on its first frame. The board holds its activity from the store before the page opens, so its rows show at once, with no loading row.
     */
    @Test
    fun accountBitcoinFirstFrameWithActivity() = compose.lumioSnapshot("account_bitcoin_first_frame") {
        AccountScreen(
            walletName = "Demo",
            account = bitcoin,
            showBalance = true,
            assets = rowsOf(bitcoin),
            activity = listOf(
                accountTx(
                    1,
                    TxDirection.IN,
                    BigInteger.valueOf(120_000L),
                    "tb1qk3z8f0d6c2m9a7v4w5x1y2z3q4r5s6t7u8v9w0",
                    1_731_800_000_000L,
                    asset = TxAsset(contract = null, symbol = "BTC", name = "Bitcoin", decimals = 8),
                ),
            ),
            loadingAssets = false,
            loadingActivity = false,
            onSend = {},
            onReceive = {},
            onOpenTransaction = {},
            onRefresh = {},
            clock = fixedClock,
            zone = ZoneOffset.UTC,
        )
    }

    private val ethereumActivity = listOf(
        accountTx(1, TxDirection.IN, BigInteger.valueOf(1_500_000_000_000_000_000L), "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed", 1_731_800_000_000L),
        accountTx(2, TxDirection.OUT, BigInteger.valueOf(250_000_000_000_000_000L), "0x2b5634C42055806a59e9107ED44D43c426E58258", 1_731_700_000_000L),
    )

    /** A zero balance: no coin in the account, so Receive is the capsule and Send drops out to the text action. */
    @Test
    fun accountZeroBalance() = compose.lumioSnapshot("account_zero_balance") {
        AccountScreen(
            walletName = "Demo",
            account = zeroEthereum,
            showBalance = true,
            assets = rowsOf(zeroEthereum),
            onSend = {},
            onReceive = {},
            onRefresh = {},
        )
    }

    /** An account whose tokens and activity are still being read: its native row shows, and the rows that follow hold their places as skeleton bars. */
    @Test
    fun accountLoadingReads() = compose.lumioSnapshot("account_loading") {
        AccountScreen(
            walletName = "Demo",
            account = ethereum,
            showBalance = true,
            assets = rowsOf(ethereum),
            loadingAssets = true,
            activity = emptyList(),
            loadingActivity = true,
            onSend = {},
            onReceive = {},
            onRefresh = {},
        )
    }

    /** A funded account with no transaction yet: the Activity tab says so, in words. */
    @Test
    fun accountEmptyActivity() = compose.lumioSnapshot(
        name = "account_empty_activity",
        beforeCapture = {
            onNodeWithText("Activity").performClick()
            mainClock.advanceTimeBy(SETTLE_MS)
        },
    ) {
        AccountScreen(
            walletName = "Demo",
            account = ethereum,
            showBalance = true,
            assets = rowsOf(ethereum, tokens = listOf(usdcHolding)),
            onSend = {},
            onReceive = {},
            onRefresh = {},
        )
    }

    /** Hidden balances: every amount, the total included, reads as the mask. */
    @Test
    fun accountHiddenBalances() = compose.lumioSnapshot("account_hidden_balances") {
        AccountScreen(
            walletName = "Demo",
            account = ethereum,
            showBalance = false,
            assets = rowsOf(ethereum, tokens = listOf(usdcHolding)),
            activity = ethereumActivity,
            onSend = {},
            onReceive = {},
            onRefresh = {},
        )
    }

    /** Long names: a wallet, a label and an account name run past the width of the screen, and they wrap rather than clip. */
    @Test
    fun accountLongNames() = compose.lumioSnapshot("account_long_names") {
        val longNetwork = EvmChain(10143L, "Monad testnet and every other EVM network this wallet reads", "MON", 18, true, monad.explorerUrl)
        val longAccount = ethereum.copy(networkName = longNetwork.name, name = "A long account name that wraps", label = "A long label", group = "A long group")
        AccountScreen(
            walletName = "A wallet name that runs on past the width of the screen",
            account = longAccount,
            showBalance = true,
            assets = AssetRows.of(
                longAccount,
                listOf(TokenHolding(longNetwork, usdc, BigInteger.valueOf(1_250_500_000L), atMs = 0L)),
                emptyList(),
                prices,
                network = { null },
                token = { _, _ -> null },
            ),
            activity = ethereumActivity,
            onSend = {},
            onReceive = {},
            onRefresh = {},
        )
    }

    @Test
    fun accountBitcoin() = compose.lumioSnapshot("account_bitcoin") {
        AccountScreen(
            walletName = "Demo",
            account = bitcoin,
            showBalance = true,
            assets = rowsOf(bitcoin),
            onSend = {},
            onReceive = {},
            onRefresh = {},
        )
    }

    /** A Solana account with an SPL token beside its SOL: the holding shows in the Assets list, and Activity is not read yet. */
    @Test
    fun accountSolanaSend() = compose.lumioSnapshot("account_solana") {
        AccountScreen(
            walletName = "Demo",
            account = solana,
            showBalance = true,
            assets = rowsOf(solana, holdings = listOf(splUsdc)),
            onSend = {},
            onReceive = {},
            onRefresh = {},
        )
    }

    /** Offline: Send is disabled and says why under it, and Receive stays live, with the balances from the last read. */
    @Test
    fun accountOffline() = compose.lumioSnapshot("account_offline") {
        AccountScreen(
            walletName = "Demo",
            account = ethereum,
            showBalance = true,
            assets = rowsOf(ethereum, tokens = listOf(usdcHolding)),
            online = false,
            onSend = {},
            onReceive = {},
            onRefresh = {},
        )
    }

    /** A small phone at font scale 2.0: the total, the capsule and the text action sit side by side, and the address wraps in whole groups. */
    @Test
    fun accountSmallPhoneLargeFont() = compose.lumioSnapshot("account_small_font_2", frame = SMALL_PHONE, fontScale = 2f) {
        AccountScreen(
            walletName = "Air 1",
            account = ethereum.copy(name = "PulsarNova", label = "Trading", group = "Group DeFi"),
            showBalance = true,
            assets = rowsOf(ethereum, tokens = listOf(usdcHolding)),
            activity = ethereumActivity,
            onSend = {},
            onReceive = {},
            onRefresh = {},
        )
    }

    @Test
    fun accountLandscape() = compose.lumioSnapshot("account_landscape", frame = LANDSCAPE) {
        AccountScreen(
            walletName = "Air 1",
            account = ethereum.copy(name = "PulsarNova", label = "Trading", group = "Group DeFi"),
            showBalance = true,
            assets = rowsOf(ethereum, tokens = listOf(usdcHolding)),
            activity = ethereumActivity,
            onSend = {},
            onReceive = {},
            onRefresh = {},
        )
    }

    /** A token's page: its amount and value, its price chart, and its own activity, with Send and Receive as the actions. */
    @Test
    fun assetToken() = compose.lumioSnapshot("asset_token") {
        AssetScreen(
            asset = rowsOf(ethereum, tokens = listOf(usdcHolding)).single { it.symbol == "USDC" },
            showBalance = true,
            chart = usdcChart,
            activity = listOf(
                accountTx(3, TxDirection.IN, BigInteger.valueOf(500_000_000L), "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed", 1_731_800_000_000L, usdcAsset),
                accountTx(4, TxDirection.OUT, BigInteger.valueOf(100_000_000L), "0x2b5634C42055806a59e9107ED44D43c426E58258", 1_731_700_000_000L, usdcAsset),
            ),
            onSend = {},
            onReceive = {},
        )
    }

    /** An Algorand asset the account has not opted in to: the notice says why it cannot hold it yet, and no action is offered. */
    @Test
    fun assetAsaNotOpted() = compose.lumioSnapshot("asset_asa_not_opted_in") {
        AssetScreen(
            asset = AssetRowModel(
                assetKey = "10458941",
                symbol = "USDC",
                name = "USDC",
                network = "Algorand Testnet",
                amountText = "0",
                usd = null,
                icon = AssetIconSpec.Letter("U"),
                assetId = null,
                isNative = false,
                testnet = false,
                zero = true,
            ),
            showBalance = true,
            notice = "This account can't hold USDC yet. Algorand needs a one-time opt-in; 0.1 ALGO stays reserved.",
            onSend = {},
            onReceive = {},
        )
    }

    /** A week of USDC prices that rise and fall a little, for the chart. */
    private val usdcChart = PriceSeries(
        listOf(0.998, 1.001, 1.004, 0.999, 1.002, 1.006, 1.003).mapIndexed { index, usd -> PricePoint(timeMs = index * DAY_MS, usd = usd) },
    )

    /** One transaction of the account as the activity lists it: a native transfer on Monad testnet, unless [asset] says otherwise. */
    private fun accountTx(
        n: Int,
        direction: TxDirection,
        amount: BigInteger,
        counterparty: String,
        timestampMs: Long,
        asset: TxAsset = etherAsset,
    ) = TxFeedItem(
        tx = LumioTx(
            id = "EVM:10143:tx$n",
            network = NetworkId(Networks.evm(10143), testnet = true),
            account = "0x" + "ab".repeat(20),
            hash = "0x" + "%064x".format(n),
            timestampMs = timestampMs,
            asset = asset,
            amount = amount,
            direction = direction,
            fee = null,
            counterparty = counterparty,
            status = TxStatus.CONFIRMED,
            confirmations = 120L,
            inputData = null,
            memo = null,
        ),
        chain = "Monad testnet",
    )
}
