package app.lumio.ui.screenshot

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lensly.app.AddressBookEntry
import app.lensly.core.registry.Registry
import app.lensly.core.registry.RegistryLoader
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxStatus
import app.lumio.home.NativeAsset
import app.lumio.home.TokenAsset
import app.lumio.network.NetworkMode
import app.lumio.portfolio.ChainFamily
import app.lumio.portfolio.PortfolioFilter
import app.lumio.portfolio.PortfolioHolding
import app.lumio.portfolio.PortfolioRow
import app.lumio.portfolio.SentencePicker
import app.lumio.portfolio.holdingOf
import app.lumio.transactions.ActivityFilter
import app.lumio.transactions.TxFeedItem
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.home.chainIconOf
import app.lumio.ui.home.tokenIcon
import app.lumio.ui.kit.LumioTab
import app.lumio.ui.kit.WalletEmblemTone
import app.lumio.ui.network.PanelWallet
import app.lumio.ui.portfolio.OtherSide
import app.lumio.ui.portfolio.PortfolioScreen
import app.lumio.ui.portfolio.PortfolioSheet
import app.lumio.ui.shell.LumioRootScreen
import app.lumio.ui.shell.LumioPageScreen
import app.lumio.ui.transactions.ActivityList
import app.lumio.ui.transactions.AddOnLenslyScreen
import app.lumio.ui.transactions.AddressInfoSheet
import app.lumio.ui.kit.ClearAirTestnetHatch
import app.lumio.ui.wallets.AssetRows
import java.io.File
import java.math.BigDecimal
import java.math.BigInteger
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The goldens of the consolidated views in the dark theme: the Portfolio balances, the filter pickers, the activity, the address sheets and the handoff
 * page. The light theme is in [ConsolidatedViewsLightScreenshotTest], with the same screens.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ConsolidatedViewsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun portfolioBalances() = compose.portfolioFrame("portfolio_balances") { PortfolioSample(PortfolioFilter()) }

    /** Bitcoin's price is from earlier today and USDC's from another day, so both rows show their time. */
    @Test
    fun portfolioStalePrices() = compose.portfolioFrame("portfolio_stale_prices") {
        PortfolioSample(PortfolioFilter(), sampleStaleHoldings(), nowMs = SAMPLE_NOW_MS, recent = sampleActivity().take(2))
    }

    @Test
    fun portfolioNotGroupedByChain() = compose.portfolioFrame("portfolio_chain_filtered") { PortfolioSample(PortfolioFilter(chain = ChainFamily.BTC)) }

    @Test
    fun portfolioEmptyOnMainnet() = compose.portfolioFrame("portfolio_empty") { PortfolioEmpty() }

    /** The balances and the empty side at the system's larger font sizes: each text grows and wraps, and none is cut. */
    @Test
    fun portfolioBalancesLargeFont() = compose.portfolioFrame("portfolio_balances_font_1_3", fontScale = 1.3f) { PortfolioSample(PortfolioFilter()) }

    @Test
    fun portfolioBalancesLargestFont() = compose.portfolioFrame("portfolio_balances_font_2", fontScale = 2f) { PortfolioSample(PortfolioFilter()) }

    /** A Bitcoin account whose scan failed part way: the hero and the Bitcoin row each say "Incomplete" (#3791). */
    @Test
    fun portfolioIncomplete() = compose.portfolioFrame("portfolio_incomplete") { PortfolioSample(PortfolioFilter(), incomplete = true) }

    @Test
    fun portfolioIncompleteLargestFont() = compose.portfolioFrame("portfolio_incomplete_font_2", fontScale = 2f) { PortfolioSample(PortfolioFilter(), incomplete = true) }

    @Test
    fun portfolioEmptyLargeFont() = compose.portfolioFrame("portfolio_empty_font_1_3", fontScale = 1.3f) { PortfolioEmpty() }

    @Test
    fun portfolioEmptyLargestFont() = compose.portfolioFrame("portfolio_empty_font_2", fontScale = 2f) { PortfolioEmpty() }

    /** The chain sheet open over the whole Portfolio, top bar and tab bar included: as tall as its rows, at the bottom, each row led by its logo. */
    @Test
    fun chainChoices() = compose.portfolioFrame("portfolio_chain_sheet", sheet = SentencePicker.CHAIN) { PortfolioSample(PortfolioFilter(), sheetOpen = true) }

    /** The grouping sheet over the Portfolio of Solana alone, where grouping is disabled and says why. */
    @Test
    fun groupingDisabledForOneChain() = compose.portfolioFrame("portfolio_grouping_sheet", PortfolioFilter(chain = ChainFamily.SOL), SentencePicker.GROUPING) {
        PortfolioSample(PortfolioFilter(chain = ChainFamily.SOL), sheetOpen = true)
    }

    @Test
    fun activityList() = compose.pageFrame("activity_list", "Activity") { ActivitySample() }

    /** #3659: the frame's USDC row as a token that the registry does not list and the owner did not add, with UNVERIFIED under its value. */
    @Test
    fun activityListUnverified() = compose.pageFrame("activity_list_unverified", "Activity") { ActivitySample(unverifiedUsdc = true) }

    @Test
    fun addressKnown() = compose.lumioSnapshot("address_known", frame = DpSize(360.dp, 740.dp)) { AddressSheetSample(known = true) }

    @Test
    fun addressUnknown() = compose.lumioSnapshot("address_unknown", frame = DpSize(360.dp, 740.dp)) { AddressSheetSample(known = false) }

    @Test
    fun addOnLensly() = compose.lumioSnapshot("address_handoff", frame = DpSize(360.dp, 740.dp)) { HandoffSample() }
}

/** The networks of the sample balances: Ethereum mainnet with two of its layer 2s, Bitcoin, Solana and Algorand. */
internal val SampleEthereum = NetworkId(Networks.evm(1), testnet = false)
internal val SampleArbitrum = NetworkId(Networks.evm(42161), testnet = false)
internal val SampleBase = NetworkId(Networks.evm(8453), testnet = false)
internal val SampleBitcoin = NetworkId(Networks.BTC_MAINNET, testnet = false)
private val SampleSolana = NetworkId(Networks.SOL_MAINNET, testnet = false)
private val SampleAlgorand = NetworkId(Networks.ALGO_MAINNET, testnet = false)

/**
 * The sample holdings, the approved frame's: ETH on three networks, Bitcoin in two accounts, USD Coin on two networks, Solana, WETH on Arbitrum, and two
 * balances the frame's total counts and its list leaves out, which the sample hides as small ([SAMPLE_SMALL]): bridged USDC on Arbitrum and Algorand.
 */
internal fun sampleHoldings(): List<PortfolioHolding> = listOf(
    holdingOf(NativeAsset("e1", "ETH", "Ethereum", SampleEthereum, BigDecimal("12"), usd = 51_000.0, change24h = -2.41)),
    holdingOf(NativeAsset("e2", "ETH", "Arbitrum One", SampleArbitrum, BigDecimal("5"), usd = 21_250.0, change24h = -2.41)),
    holdingOf(NativeAsset("e3", "ETH", "Base", SampleBase, BigDecimal("5.23"), usd = 23_021.11, change24h = -2.41)),
    holdingOf(NativeAsset("b1", "BTC", "Bitcoin", SampleBitcoin, BigDecimal("0.15"), usd = 16_262.86, change24h = 1.82)),
    holdingOf(NativeAsset("b2", "BTC", "Bitcoin", SampleBitcoin, BigDecimal("0.0604"), usd = 6_548.78, change24h = 1.82)),
    holdingOf(sampleToken(SampleEthereum, USDC_ETHEREUM, "USDC", "10000", 10_000.0), title = "USD Coin"),
    holdingOf(sampleToken(SampleBase, USDC_BASE, "USDC", "10100", 10_100.0), title = "USD Coin"),
    holdingOf(NativeAsset("s1", "SOL", "Solana", SampleSolana, BigDecimal("31.5"), usd = 5_802.30, change24h = 4.10)),
    holdingOf(sampleToken(SampleArbitrum, WETH_ARBITRUM, "WETH", "0.85", 3_642.85, change = -2.41), title = "WETH"),
    holdingOf(sampleToken(SampleArbitrum, USDC_E_ARBITRUM, "USDC", "1714.70", 1_714.70, change = null), title = "Bridged USDC"),
    holdingOf(NativeAsset("a1", "ALGO", "Algorand", SampleAlgorand, BigDecimal("1270"), usd = 426.50, change24h = 22.484)),
)

/** The sample's small balances, which its list hides: the two the frame's total counts and its list leaves out. */
private const val SAMPLE_SMALL = 2_000.0

/** The accounts of each chain, as the frame's chain sheet counts them. */
private val SAMPLE_ACCOUNTS = mapOf(ChainFamily.EVM to 3, ChainFamily.BTC to 2, ChainFamily.SOL to 1, ChainFamily.ALGO to 17)

private const val USDC_ETHEREUM = "0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48"
private const val USDC_BASE = "0x833589fcd6edb6e08f4c7c32d4f71b54bda02913"
private const val USDC_E_ARBITRUM = "0xff970a61a04b1ca14834a43f5de4533ebddb5cc8"
private const val WETH_ARBITRUM = "0x82af49447d8a07e3bd95bd0d56f35241523fbab1"

private fun sampleToken(network: NetworkId, contract: String, symbol: String, amount: String, usd: Double, change: Double? = 0.0): TokenAsset = TokenAsset(
    id = TokenAsset.idOf(network, contract),
    symbol = symbol,
    name = network.name,
    network = network,
    contract = contract,
    balance = BigDecimal(amount),
    usd = usd,
    change24h = change,
)

internal val SAMPLE_NOW_MS = Instant.parse("2026-11-26T15:30:00Z").toEpochMilli()

/**
 * The sample holdings with last-known prices: Bitcoin's is from 09:41 today and keeps its change, USDC's on Ethereum is from 25 November, and Wrapped
 * Ether's has no change, so its row shows the time alone.
 */
internal fun sampleStaleHoldings(): List<PortfolioHolding> = sampleHoldings().map { holding ->
    when {
        holding.coin == "BTC" -> holding.copy(staleAsOfMs = Instant.parse("2026-11-26T09:41:00Z").toEpochMilli())
        holding.coin == "USDC" && holding.network == SampleEthereum -> holding.copy(staleAsOfMs = Instant.parse("2026-11-25T22:10:00Z").toEpochMilli())
        holding.coin == "WETH" -> holding.copy(change24h = null, staleAsOfMs = Instant.parse("2026-11-26T11:20:00Z").toEpochMilli())
        else -> holding
    }
}

/** The shared registry, read the way the registry tests read it, so the rows show the logos the app ships. */
private val registry: Registry = RegistryLoader.load { path ->
    listOf("../shared/src/main/assets", "../shared/src/debug/assets").map { File(it, path) }.firstOrNull(File::isFile)?.readText()
}

/** A row's logo, by the app's rule: a token's own, Ethereum's for ETH on several networks, and a native coin's chain logo. */
private fun sampleIcon(row: PortfolioRow): AssetIconSpec {
    val network = row.networks.first()
    val contract = row.contract
    if (contract != null) return tokenIcon(registry.token(Networks.evmIdOf(network.chain), contract), registry.network(Networks.evmIdOf(network.chain)), row.coin)
    if (row.merged && row.coin == "ETH") return AssetIconSpec.Chain(registry.network(1L))
    return AssetRows.nativeIcon(network, row.coin, registry::network)
}

/** The logo of a chain family in the chain sheet, as the app draws it. */
private fun sampleFamilyIcon(family: ChainFamily): AssetIconSpec = when (family) {
    ChainFamily.EVM -> AssetIconSpec.Chain(registry.network(1L))
    ChainFamily.BTC -> AssetIconSpec.Bitcoin
    ChainFamily.SOL -> AssetIconSpec.Solana
    ChainFamily.ALGO -> AssetIconSpec.Algorand
}

/** The mock's gesture area under the tab bar, which a phone's navigation inset gives it. */
private val GESTURE_AREA = 24.dp

/**
 * A golden of the Portfolio tab in the approved frame's 360 × 740 dp: the root top bar titled "Portfolio", [content], the tab bar, and the gesture
 * area. [sheet] opens that picker's sheet over the whole root, as the app's root draws a tab's sheet, for [filter]. [fontScale] is the system font size.
 */
internal fun ComposeContentTestRule.portfolioFrame(
    name: String,
    filter: PortfolioFilter = PortfolioFilter(),
    sheet: SentencePicker? = null,
    fontScale: Float = 1f,
    content: @Composable ColumnScope.() -> Unit,
) = lumioSnapshot(name = name, frame = DpSize(360.dp, 740.dp), fontScale = fontScale) {
    Column(modifier = Modifier.fillMaxSize()) {
        Box(modifier = Modifier.weight(1f)) {
            LumioRootScreen(
                tab = LumioTab.PORTFOLIO,
                mode = NetworkMode.MAINNET,
                onMode = {},
                panelWallets = listOf(PanelWallet(id = "air-1", name = "Air 1", detail = "", tone = WalletEmblemTone.BLUE)),
                activeWalletId = "air-1",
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
        }
        Spacer(Modifier.height(GESTURE_AREA))
    }
    if (sheet != null) {
        PortfolioSheet(
            picker = sheet,
            onClose = {},
            holdings = sampleHoldings(),
            filter = filter,
            onFilter = {},
            accounts = SAMPLE_ACCOUNTS,
            showBalance = true,
            familyIcon = ::sampleFamilyIcon,
        )
    }
}

/**
 * The Portfolio tab with the sample balances under [filter]. The approved frames end above the Activity section, so a golden shows its rows only when given
 * [recent]. With [incomplete], the last Bitcoin holding is the kept result of a scan that failed part way (#3791).
 */
@Composable
internal fun PortfolioSample(
    filter: PortfolioFilter,
    holdings: List<PortfolioHolding> = sampleHoldings(),
    nowMs: Long = System.currentTimeMillis(),
    recent: List<TxFeedItem> = emptyList(),
    sheetOpen: Boolean = false,
    incomplete: Boolean = false,
) {
    val partial = if (incomplete) holdings.indexOfLast { it.coin == "BTC" } else -1
    PortfolioScreen(
        holdings = holdings.mapIndexed { index, holding -> if (index == partial) holding.copy(incomplete = true) else holding },
        nowMs = nowMs,
        filter = filter,
        onPick = {},
        walletName = "Air 1",
        showBalance = true,
        hidesSmall = { usd -> usd != null && usd < SAMPLE_SMALL },
        testnet = false,
        recent = recent,
        names = sampleNames(),
        zone = ZoneOffset.UTC,
        onOpenActivity = {},
        onOpenRow = {},
        iconOf = ::sampleIcon,
        chainIconsOf = { row -> row.networks.map { AssetRows.nativeIcon(it, row.coin, registry::network) } },
        badgeOf = { row -> if (row.contract != null && !row.merged) chainIconOf(registry, Networks.evmIdOf(row.networks.first().chain), row.coin) else null },
        networkName = { network -> if (network == SampleArbitrum) "Arbitrum" else network.name },
        sheetOpen = sheetOpen,
    )
}

/** The empty mainnet of Air 1, whose testnet holds 12.5 MON, with the Receive capsule. */
@Composable
internal fun PortfolioEmpty() {
    PortfolioScreen(
        holdings = emptyList(),
        filter = PortfolioFilter(),
        onPick = {},
        walletName = "Air 1",
        showBalance = true,
        testnet = false,
        recent = emptyList(),
        names = sampleNames(),
        zone = ZoneOffset.UTC,
        onOpenActivity = {},
        onOpenRow = {},
        otherSide = OtherSide(amount = "12.5 MON", network = "Monad Testnet", testnet = true, icon = AssetIconSpec.Chain(registry.network(10143L)), onSwitch = {}),
        onReceive = {},
    )
}

/** Sample activity: a receive from an address-book name, a pending contract call, and a send to an unnamed address. */
internal fun sampleActivity(): List<TxFeedItem> = listOf(
    TxFeedItem(tx = sampleTx("tx-in", SampleArbitrum, TxDirection.IN, "1000000000000000000", TxStatus.CONFIRMED, NOON_MS, "0x" + "9f".repeat(20)), usd = 4285.7, chain = "Arbitrum One"),
    TxFeedItem(tx = sampleTx("tx-call", SampleEthereum, TxDirection.OUT, "250000000000000000", TxStatus.PENDING, NOON_MS - HOUR_MS, "0x" + "3a".repeat(20), input = "0xa9059cbb"), usd = 571.2, chain = "Ethereum"),
    TxFeedItem(tx = sampleTx("tx-out", SampleBase, TxDirection.OUT, "5000000000", TxStatus.CONFIRMED, NOON_MS - 2 * DAY_MS, "0x" + "7e".repeat(20)), usd = 5000.0, chain = "Base"),
)

/** The names of the sample parties, by their address key. */
internal fun sampleNames(): Map<String, String> = mapOf(("0x" + "9f".repeat(20)) to "Exchange Deposit")

/** The clock of the activity frame: 20:30 on 21 November, in UTC. */
private val FRAME_NOW_MS = Instant.parse("2026-11-21T20:30:00Z").toEpochMilli()

private val FRAME_ETH = TxAsset(contract = null, symbol = "ETH", name = "Ether", decimals = 18)
private val FRAME_USDC = TxAsset(contract = "0x" + "ab".repeat(20), symbol = "USDC", name = "USD Coin", decimals = 6)
private val FRAME_SOL = TxAsset(contract = null, symbol = "SOL", name = "Solana", decimals = 9)
private val FRAME_ALGO = TxAsset(contract = null, symbol = "ALGO", name = "Algorand", decimals = 6)
private val FRAME_FELIX = "0x" + "b1".repeat(20)
private val FRAME_EXCHANGE = "0x" + "9f".repeat(20)
private val FRAME_LENA = "0x" + "c2".repeat(20)

/** The activity rows of the approved frame p2-08, at [FRAME_NOW_MS]. */
internal fun frameActivity(): List<TxFeedItem> = listOf(
    TxFeedItem(tx = frameTx("frame-sent", SampleArbitrum, FRAME_ETH, TxDirection.OUT, "500000000000000000", "0", TxStatus.PENDING, FRAME_NOW_MS - 10 * MINUTE_MS, FRAME_FELIX), usd = 2142.85, chain = "Arbitrum"),
    TxFeedItem(tx = frameTx("frame-received", SampleBase, FRAME_ETH, TxDirection.IN, "1000000000000000000", "0", TxStatus.CONFIRMED, FRAME_NOW_MS - 2 * HOUR_MS, FRAME_EXCHANGE), usd = 4285.7, chain = "Base"),
    TxFeedItem(tx = frameTx("frame-call", SampleEthereum, FRAME_ETH, TxDirection.OUT, "0", "1200000000000000", TxStatus.CONFIRMED, FRAME_NOW_MS - 6 * HOUR_MS, null, input = "0xa9059cbb"), chain = "Ethereum"),
    TxFeedItem(tx = frameTx("frame-optin", SampleAlgorand, FRAME_ALGO, TxDirection.OUT, "0", "1000", TxStatus.CONFIRMED, FRAME_NOW_MS - 26 * HOUR_MS - 10 * MINUTE_MS, null), chain = "Algorand"),
    TxFeedItem(tx = frameTx("frame-sol", SampleSolana, FRAME_SOL, TxDirection.IN, "12500000000", "5000", TxStatus.CONFIRMED, FRAME_NOW_MS - 35 * HOUR_MS - 18 * MINUTE_MS, FRAME_LENA), usd = 2302.5, chain = "Solana"),
    TxFeedItem(tx = frameTx("frame-usdc", SampleEthereum, FRAME_USDC, TxDirection.OUT, "5000000000", "300000000000000", TxStatus.CONFIRMED, FRAME_NOW_MS - 75 * HOUR_MS - 45 * MINUTE_MS, FRAME_EXCHANGE), usd = 5000.0, chain = "Ethereum"),
)

/** The names of the frame's parties, by their address key. */
internal fun frameNames(): Map<String, String> = mapOf(FRAME_FELIX to "FelixStone", FRAME_EXCHANGE to "Exchange Deposit", FRAME_LENA to "Lena Park")

private fun frameTx(
    id: String,
    network: NetworkId,
    asset: TxAsset,
    direction: TxDirection,
    amountWei: String,
    feeWei: String,
    status: TxStatus,
    timestampMs: Long,
    counterparty: String?,
    input: String? = null,
): LumioTx = LumioTx(
    id = id,
    network = network,
    account = "0x" + "a1".repeat(20),
    hash = "0x" + id.hashCode().toUInt().toString(16).padStart(64, '0'),
    timestampMs = timestampMs,
    asset = asset,
    amount = BigInteger(amountWei),
    direction = direction,
    fee = BigInteger(feeWei),
    counterparty = counterparty,
    status = status,
    confirmations = if (status == TxStatus.PENDING) 0L else 120L,
    inputData = input,
    memo = null,
)

/** A golden of one page of the shell in the approved frame's 360 × 740 dp: its top bar titled [title], with a plain back arrow, and [content]. */
internal fun ComposeContentTestRule.pageFrame(name: String, title: String, content: @Composable ColumnScope.() -> Unit) =
    lumioSnapshot(name = name, frame = DpSize(360.dp, 740.dp)) {
        LumioPageScreen(title = title, backLabel = null, offline = null, onBack = {}, onLock = {}, content = content)
    }

private const val MINUTE_MS = 60 * 1000L
private const val HOUR_MS = 60 * 60 * 1000L
private const val DAY_MS = 24 * HOUR_MS
private val NOON_MS = Instant.parse("2026-11-21T12:00:00Z").toEpochMilli()

private fun sampleTx(
    id: String,
    network: NetworkId,
    direction: TxDirection,
    amountWei: String,
    status: TxStatus,
    timestampMs: Long,
    counterparty: String,
    input: String? = null,
): LumioTx = LumioTx(
    id = id,
    network = network,
    account = "0x" + "a1".repeat(20),
    hash = "0x" + id.hashCode().toUInt().toString(16).padStart(64, '0'),
    timestampMs = timestampMs,
    asset = if (network == SampleBase) {
        TxAsset(contract = "0x" + "ab".repeat(20), symbol = "USDC", name = "USD Coin", decimals = 6)
    } else {
        TxAsset(contract = null, symbol = "ETH", name = "Ether", decimals = 18)
    },
    amount = BigInteger(amountWei),
    direction = direction,
    fee = BigInteger.valueOf(42_000),
    counterparty = counterparty,
    status = status,
    confirmations = if (status == TxStatus.PENDING) 0L else 120L,
    inputData = input,
    memo = null,
)

/** The activity list, with three spam rows hidden and the rows grouped under their day; [unverifiedUsdc] marks the USDC row UNVERIFIED. */
@Composable
internal fun ActivitySample(unverifiedUsdc: Boolean = false) {
    ActivityList(
        items = frameActivity().map { if (unverifiedUsdc && it.tx.asset == FRAME_USDC) it.copy(unverified = true) else it },
        filter = ActivityFilter(),
        onFilter = {},
        families = listOf(ChainFamily.EVM, ChainFamily.BTC),
        names = frameNames(),
        spamHidden = 3,
        showingSpam = false,
        onShowSpam = {},
        showBalance = true,
        zone = ZoneOffset.UTC,
        nowMs = FRAME_NOW_MS,
        onOpen = {},
    )
}

/** The address sheet of a known or an unknown address. */
@Composable
internal fun AddressSheetSample(known: Boolean) {
    val address = if (known) "0x4b1e2c90f7a366d108be9a4c13f5e2d87b6aa07c" else "0x7e215ac390d4b8f126e04c7a5d93e1b20f683c5e"
    AddressInfoSheet(
        address = address,
        entry = if (known) AddressBookEntry(id = "entry-1", address = address, name = "Lena Park", label = "Monad test buddy", notes = "Splits test MON for app trials", group = "Friends") else null,
        walletName = "Air 1",
        seenIn = 2,
        onEdit = {},
        onAdd = {},
        onClose = {},
    )
}

/** The handoff page that shows an address as a code for Lensly. */
@Composable
internal fun HandoffSample() {
    Column(modifier = Modifier.fillMaxSize()) {
        ClearAirTestnetHatch(text = "TESTNET · TEST FUNDS HAVE NO VALUE")
        Box(modifier = Modifier.weight(1f)) { HandoffPage() }
    }
}

@Composable
private fun HandoffPage() {
    AddOnLenslyScreen(
        address = "0x7e215ac390d4b8f126e04c7a5d93e1b20f683c5e",
        edit = false,
        backLabel = "Transaction",
        onBack = {},
        onLock = {},
        onDone = {},
    )
}
