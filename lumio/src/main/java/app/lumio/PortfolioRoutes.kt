package app.lumio

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavHostController
import app.lensly.app.VaultGate
import app.lensly.app.addressKeyOf
import app.lumio.chains.NativeBalances
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.provider.algorand.ALGORAND_MAINNET
import app.lumio.data.provider.solana.SOLANA_MAINNET
import app.lumio.evm.EvmChain
import app.lumio.network.NetworkMode
import app.lumio.pair.PairedWallet
import app.lumio.portfolio.ChainFamily
import app.lumio.portfolio.PortfolioBoard
import app.lumio.portfolio.PortfolioFilter
import app.lumio.portfolio.PortfolioFormat
import app.lumio.portfolio.PortfolioHolding
import app.lumio.portfolio.PortfolioReads
import app.lumio.portfolio.PortfolioRow
import app.lumio.transactions.ActivityFilter
import app.lumio.transactions.TxFeedItem
import app.lumio.transactions.chainLabel
import app.lumio.transactions.vaultChains
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.home.chainIconOf
import app.lumio.ui.home.tokenIcon
import app.lumio.ui.kit.LumioTab
import app.lumio.ui.portfolio.OtherSide
import app.lumio.ui.portfolio.PortfolioScreen
import app.lumio.ui.portfolio.PortfolioSheet
import app.lumio.ui.portfolio.demoPicker
import app.lumio.ui.shell.LumioPageScreen
import app.lumio.ui.transactions.ActivityList
import app.lumio.ui.transactions.AddOnLenslyScreen
import app.lumio.ui.wallets.AssetRows
import app.lumio.watchlist.WatchedAsset
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.EmptyCoroutineContext

/** The most recent rows that the Portfolio tab shows under its balances. The activity page shows the rest. */
private const val RECENT_ROWS = 3

/**
 * The Portfolio tab: the balances of the side, what they are made of, the filter sentence, whose sheets open over the whole root, and the newest rows of
 * the activity. The board reads the caches when the side or the wallets change, so the tab shows the last read at once.
 */
@Composable
internal fun PortfolioTab(navController: NavHostController, gate: VaultGate, selection: NetworkSelection, listVersion: Int, onLock: () -> Unit) {
    val app = LocalContext.current.applicationContext as LumioApp
    val board = app.lumioVault()?.portfolio
    val mode = selection.mode
    val other = if (mode == NetworkMode.TESTNET) NetworkMode.MAINNET else NetworkMode.TESTNET
    val wallets = pairedWallets(navController, gate, listVersion)
    val display = rememberDisplay(app)
    val transactions = rememberTransactions(app)
    val scope = rememberCoroutineScope()
    var filter by remember { mutableStateOf(PortfolioFilter()) }
    var picker by remember { mutableStateOf(demoPicker()) }
    var otherSide by remember { mutableStateOf<OtherSide?>(null) }
    // The Portfolio covers the wallet the profile panel chose, as Home does, and the first paired wallet until the owner chooses one.
    val active = wallets.active(selection) { it.id }
    LaunchedEffect(board, mode, active?.id, listVersion, transactions.activityIncludesSpam) {
        // The holdings and the activity are read side by side, so a slow price source holds back neither.
        screenRead(EmptyCoroutineContext) {
            coroutineScope {
                launch { board?.readHoldings(mode, active?.id) }
                launch { board?.readActivity(mode, active?.id, ActivityFilter(), includeSpam = transactions.activityIncludesSpam) }
            }
        }
    }
    // The first holding with funds on the other side, for the card that an empty side shows. The board keeps only the side it shows.
    LaunchedEffect(board, other, active?.id, listVersion) {
        screenRead(EmptyCoroutineContext) {
            otherSide = app.lumioVault()?.let { vault ->
                // Only the amount is shown, so no price is read.
                val held = PortfolioReads.holdings(app, vault, other, active?.id, live = false).firstOrNull { it.amount.signum() > 0 } ?: return@let null
                val icon = AssetRows.nativeIcon(held.network, held.coin, app.registry::network)
                otherSideOf(held, withContext(Dispatchers.IO) { vaultChains(app, vault) }, other, icon) { selection.choose(other) }
            }
        }
    }
    val receive = active?.let { wallet -> { navController.navigate(LumioRoute.wallet(wallet.id)) } }
    val sheet: @Composable () -> Unit = {
        PortfolioSheet(
            picker = picker,
            onClose = { picker = null },
            holdings = board?.holdings,
            filter = filter,
            onFilter = { filter = it },
            accounts = accountCounts(listOfNotNull(active)),
            showBalance = display.showAssets,
            familyIcon = { family -> familyIcon(app, family) },
        )
    }
    TabRoute(tab = LumioTab.PORTFOLIO, navController = navController, gate = gate, selection = selection, listVersion = listVersion, onLock = onLock, sheet = sheet) {
        PortfolioScreen(
            holdings = board?.holdings,
            filter = filter,
            onPick = { picker = it },
            walletName = active?.name ?: "All Wallets",
            showBalance = display.showAssets,
            hidesSmall = display::hidesSmallBalance,
            testnet = mode == NetworkMode.TESTNET,
            recent = board?.activity?.items.orEmpty().take(RECENT_ROWS),
            names = board?.activity?.names.orEmpty(),
            addressLike = board?.activity?.addressLike.orEmpty(),
            zone = ZoneId.systemDefault(),
            onOpenActivity = { navController.navigate(LumioRoute.ACTIVITY) },
            onOpenRow = { item -> openTransaction(scope, navController, board, wallets, item) },
            otherSide = otherSide,
            onReceive = receive,
            iconOf = { row -> portfolioIcon(app, row) },
            chainIconsOf = { row -> row.networks.map { AssetRows.nativeIcon(it, row.coin, app.registry::network) } },
            badgeOf = { row -> portfolioBadge(app, row) },
            networkName = { network -> app.registry.network(Networks.evmIdOf(network.chain))?.name ?: network.name },
            sheetOpen = picker != null,
        )
    }
}

/**
 * The activity of every account on the side, newest or largest first, with the spam it hides until the owner shows it. A [coin] limits it to that coin,
 * as the Asset page's All link opens it.
 */
@Composable
internal fun ActivityRoute(
    navController: NavHostController,
    gate: VaultGate,
    selection: NetworkSelection,
    listVersion: Int,
    coin: WatchedAsset?,
    onLock: () -> Unit,
) {
    val app = LocalContext.current.applicationContext as LumioApp
    val board = app.lumioVault()?.portfolio
    val mode = selection.mode
    val wallets = pairedWallets(navController, gate, listVersion)
    val display = rememberDisplay(app)
    val transactions = rememberTransactions(app)
    val scope = rememberCoroutineScope()
    var filter by remember { mutableStateOf(ActivityFilter(coin = coin)) }
    // With Hide Spam off, the spam is shown from the start, and the owner has no hidden rows to reveal. The activity of the Portfolio's All link covers
    // the chosen wallet, and a coin's activity covers every wallet of the side, as its Asset page's All link opens it.
    var showSpam by remember { mutableStateOf(transactions.activityIncludesSpam) }
    val walletId = if (coin == null) wallets.active(selection) { it.id }?.id else null
    LaunchedEffect(board, mode, filter, showSpam, walletId) {
        screenRead(EmptyCoroutineContext) { board?.readActivity(mode, walletId, filter, showSpam) }
    }
    val page = board?.activity
    LumioPageScreen(
        title = "Activity",
        backLabel = navController.backLabel(),
        offline = null,
        onBack = { navController.popBackStack() },
        onLock = onLock,
    ) {
        ActivityList(
            items = page?.items,
            filter = filter,
            onFilter = { filter = it },
            families = listOfNotNull(
                ChainFamily.EVM.takeIf { wallets.any { it.evmAddresses.isNotEmpty() } },
                ChainFamily.BTC.takeIf { wallets.any { it.bitcoin.isNotEmpty() } },
            ),
            names = page?.names.orEmpty(),
            addressLike = page?.addressLike.orEmpty(),
            spamHidden = page?.spamHidden ?: 0,
            showingSpam = showSpam,
            onShowSpam = { showSpam = true },
            showBalance = display.showAssets,
            zone = ZoneId.systemDefault(),
            nowMs = System.currentTimeMillis(),
            onOpen = { item -> openTransaction(scope, navController, board, wallets, item) },
        )
    }
}

/** The handoff page of an address, which Lensly reads as a code. Done returns to the transaction the address was opened from. */
@Composable
internal fun AddOnLenslyRoute(navController: NavHostController, address: String, edit: Boolean, onLock: () -> Unit) {
    AddOnLenslyScreen(
        address = address,
        edit = edit,
        backLabel = navController.backLabel(),
        onBack = { navController.popBackStack() },
        onLock = onLock,
        onDone = { navController.popBackStack() },
    )
}

/**
 * Opens the page of [item]. The transaction is read before the page is pushed, so the page has it on its first frame. A second tap while the read runs
 * does not push the page twice.
 */
private fun openTransaction(scope: CoroutineScope, navController: NavHostController, board: PortfolioBoard?, wallets: List<PairedWallet>, item: TxFeedItem) {
    val account = item.tx.account
    val txId = item.tx.id
    val walletId = walletIdOf(wallets, account)
    scope.launch {
        // A lock that lands during the read ends it quietly, and the page is not pushed for a closed vault.
        screenRead(EmptyCoroutineContext) { board?.readTransaction(walletId, account, txId) } ?: return@launch
        navController.navigate(LumioRoute.transaction(walletId, account, txId)) { launchSingleTop = true }
    }
}

/**
 * The card of the other side, for [held] the first holding with funds there: its amount, the name of its chain as the feed shows it, and the side it is on.
 * [onSwitch] moves the page to [other].
 */
internal fun otherSideOf(held: PortfolioHolding, chains: Map<NetworkId, EvmChain>, other: NetworkMode, icon: AssetIconSpec, onSwitch: () -> Unit): OtherSide =
    OtherSide(
        amount = "${PortfolioFormat.coins(held.amount)} ${held.coin}",
        network = chainLabel(held.network, chains),
        testnet = other == NetworkMode.TESTNET,
        icon = icon,
        onSwitch = onSwitch,
        incomplete = held.incomplete,
    )

/** The number of accounts of each chain family across the wallets, for the chain choices. */
private fun accountCounts(wallets: List<PairedWallet>): Map<ChainFamily, Int> = mapOf(
    ChainFamily.EVM to wallets.sumOf { it.evmAddresses.size },
    ChainFamily.BTC to wallets.sumOf { it.bitcoin.size },
    ChainFamily.SOL to wallets.sumOf { it.solana.size },
    ChainFamily.ALGO to wallets.sumOf { it.algorand.size },
)

/** The wallet that holds [account], the address a transaction is on, or the first wallet when none of the wallets holds it. */
internal fun walletIdOf(wallets: List<PairedWallet>, account: String): String {
    val key = addressKeyOf(account)
    return wallets.firstOrNull { wallet -> ownedAddressesOf(wallet).any { addressKeyOf(it) == key } }?.id ?: wallets.firstOrNull()?.id.orEmpty()
}

/**
 * The address of each account of [wallet] on each chain, as the activity reads them: each Ethereum address, the receive address 0 of each Bitcoin
 * account (the address the activity feed queries), and each Solana and Algorand address.
 */
internal fun ownedAddressesOf(wallet: PairedWallet): List<String> =
    wallet.evmAddresses + wallet.bitcoin.map { it.receiveAddress(0) } +
        NativeBalances.addresses(wallet, SOLANA_MAINNET) + NativeBalances.addresses(wallet, ALGORAND_MAINNET)

/**
 * The logo of a Portfolio row: a token's own logo, else the coin's. A coin that adds up over several networks shows its home logo, which is Ethereum's
 * for ETH, and any other row shows the logo of its network.
 */
/** The logo of a chain family in the Chains sheet: Ethereum's for Ethereum and its layer 2s, and each other chain's own. */
private fun familyIcon(app: LumioApp, family: ChainFamily): AssetIconSpec = when (family) {
    ChainFamily.EVM -> AssetIconSpec.Chain(app.registry.network(1L))
    ChainFamily.BTC -> AssetIconSpec.Bitcoin
    ChainFamily.SOL -> AssetIconSpec.Solana
    ChainFamily.ALGO -> AssetIconSpec.Algorand
}

/** The badge of a Portfolio row: a token on one network wears that network's logo, and any other row none. */
private fun portfolioBadge(app: LumioApp, row: PortfolioRow): AssetIconSpec? {
    if (row.contract == null || row.merged) return null
    val network = row.networks.first()
    return chainIconOf(app.registry, Networks.evmIdOf(network.chain), network.name)
}

private fun portfolioIcon(app: LumioApp, row: PortfolioRow): AssetIconSpec {
    val network = row.networks.first()
    val contract = row.contract
    if (contract != null) {
        val chainId = Networks.evmIdOf(network.chain)
        return tokenIcon(app.registry.token(chainId, contract), app.registry.network(chainId), row.coin)
    }
    if (row.merged && row.coin == "ETH") return AssetIconSpec.Chain(app.registry.network(1L))
    return AssetRows.nativeIcon(network, row.coin, app.registry::network)
}
