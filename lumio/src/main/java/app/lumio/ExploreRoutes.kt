package app.lumio

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import app.lumio.market.MARKETPLACE
import app.lumio.ui.kit.lumioComposable
import app.lensly.app.VaultGate
import app.lensly.core.registry.Registry
import app.lumio.evm.EvmCatalog
import app.lumio.evm.EvmSettings
import app.lumio.evm.EvmSettingsStore
import app.lumio.data.WallClock
import app.lumio.market.FieldInput
import app.lumio.market.MarketApps
import app.lumio.market.hostOf
import app.lumio.market.MarketCategory
import app.lumio.market.MarketChip
import app.lumio.ui.market.CategoryScreen
import app.lumio.ui.market.PositionDetailFooter
import app.lumio.ui.market.PositionDetailScreen
import app.lumio.ui.market.PositionOptionsSheet
import app.lumio.ui.market.WITH_POSITIONS
import app.lumio.market.MarketApp
import app.lumio.market.positions.PositionState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import app.lumio.ui.market.MoreScreen
import app.lumio.market.RecentSite
import app.lumio.market.RecentSites
import app.lumio.market.positions.PositionReader
import app.lumio.market.positions.Positions
import app.lumio.market.positions.positionAccounts
import app.lumio.portfolio.ChainFamily
import app.lumio.ui.shell.rememberOnline
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import app.lumio.pair.PairedWallets
import app.lumio.ui.market.ExploreMarketScreen
import app.lensly.core.vault.VaultSession
import app.lensly.ui.navigation.GateRoutes
import app.lensly.ui.navigation.openHidden
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import app.lumio.network.NetworkMode
import app.lumio.ui.explore.ChainRow
import app.lumio.ui.explore.ExploreScreen
import app.lumio.ui.explore.LearnArticleScreen
import app.lumio.ui.explore.LearnArticles
import app.lumio.ui.explore.NetworkScreen
import app.lumio.ui.explore.chainRows
import app.lumio.ui.kit.LumioTab
import app.lumio.ui.settings.ProviderRow
import app.lumio.ui.settings.SettingsFrame
import kotlinx.coroutines.Dispatchers

/**
 * The Explore tab: the chains the owner's accounts sit on, the networks on the side, the data providers, and the Learn AirVault articles, read the way the Data providers page reads
 * them. The providers are read once, when the tab opens.
 */
/** What the Explore tab and the Network page show, read when they open; null until the owner's side and the provider lists are read. */
internal class ExploreReads(val chains: List<ChainRow>, val networks: Int, val providers: List<ProviderRow>, val providerCount: Int)

@Composable
internal fun rememberExploreReads(gate: VaultGate, selection: NetworkSelection, listVersion: Int): ExploreReads? {
    val app = LocalContext.current.applicationContext as LumioApp
    val vault = app.lumioVault()
    val session = gate.openSession()
    val lists by produceState<ProviderLists?>(initialValue = null, vault) {
        if (vault != null) screenRead { readLists(app, vault) }?.let { value = it }
    }
    val evmSettings by produceState<EvmSettings?>(initialValue = null, session) {
        if (session != null) screenRead { EvmSettingsStore.read(session) }?.let { value = it }
    }
    val sideRead = rememberSideRead(session, selection)
    val view = rememberWalletsBoard(app, selection.mode, listVersion, ready = sideRead)?.view
    // Nothing shows until the owner's side is read, so no chain row and no count of the default side appears first.
    if (!sideRead) return null
    val current = lists ?: return null
    val settings = evmSettings ?: return null
    return ExploreReads(
        chains = view?.let { shown -> chainRows(app.registry, selection.mode, shown.wallets.flatMap { wallet -> shown.accountsOf(wallet.id) }) }.orEmpty(),
        networks = networksOn(app.registry, settings, selection.mode),
        providers = current.data + current.prices,
        providerCount = current.listed,
    )
}

@Composable
internal fun ExploreRoute(
    navController: NavHostController,
    gate: VaultGate,
    selection: NetworkSelection,
    listVersion: Int,
    onLock: () -> Unit,
    market: Boolean = MARKETPLACE,
) {
    if (market) {
        ExploreMarketRoute(navController = navController, gate = gate, selection = selection, listVersion = listVersion, onLock = onLock)
        return
    }
    val reads = rememberExploreReads(gate, selection, listVersion)
    TabRoute(tab = LumioTab.EXPLORE, navController = navController, gate = gate, selection = selection, listVersion = listVersion, onLock = onLock) {
        val shown = reads ?: return@TabRoute
        ExploreScreen(
            chains = shown.chains,
            networks = shown.networks,
            providers = shown.providers,
            providerCount = shown.providerCount,
            onChains = { navController.navigate(LumioRoute.SETTINGS_NETWORKS) },
            onProviders = { navController.navigate(LumioRoute.DATA_PROVIDERS) },
            onProvider = { id -> navController.navigate(LumioRoute.provider(id)) },
            onArticle = { id -> navController.navigate(LumioRoute.article(id)) },
        )
    }
}

/** The ids of the paired wallets of [session]. A wallet's Recent list is kept under its id. */
private fun walletIdsOf(session: VaultSession): List<String> = PairedWallets.list(session).map { it.id }

/**
 * The marketplace's Explore tab. Recent is read from the vault's cache, which is local, so the page shows without waiting for any
 * network call. Clear empties every wallet's Recent list at once.
 */
@Composable
private fun ExploreMarketRoute(navController: NavHostController, gate: VaultGate, selection: NetworkSelection, listVersion: Int, onLock: () -> Unit) {
    val app = LocalContext.current.applicationContext as LumioApp
    val vault = app.lumioVault()
    val session = gate.openSession()
    val scope = rememberCoroutineScope()
    var reads by remember { mutableIntStateOf(0) }
    val openSite = rememberOpenSite(navController, gate, selection)
    val recent by produceState(initialValue = emptyList<RecentSite>(), vault, session, listVersion, reads) {
        if (vault != null && session != null) screenRead { RecentSites.entries(vault.cache, walletIdsOf(session)) }?.let { value = it }
    }
    val readers = remember(session) { session?.let(app.positionReadersOf).orEmpty() }
    val page = rememberPositionPage(navController, gate, selection, listVersion, readers)
    val hidden = !rememberDisplay(app).showAssets
    TabRoute(tab = LumioTab.EXPLORE, navController = navController, gate = gate, selection = selection, listVersion = listVersion, onLock = onLock) {
        ExploreMarketScreen(
            apps = MarketApps.listed(BuildConfig.DEBUG),
            recent = recent,
            onClear = {
                if (vault != null && session != null) {
                    scope.launch {
                        screenRead { RecentSites.clear(vault.cache, walletIdsOf(session)) }
                        reads++
                    }
                }
            },
            onNetwork = { navController.navigate(LumioRoute.EXPLORE_NETWORK) },
            onArticle = { id -> navController.navigate(LumioRoute.article(id)) },
            positions = page.positions,
            readerApps = readers.map { it.app }.toSet(),
            hidden = hidden,
            positionsRead = selection.mode == NetworkMode.MAINNET,
            onCategory = { category, chip -> navController.navigate(LumioRoute.category(category, chip)) },
            onMore = { chip -> navController.navigate(LumioRoute.more(chip)) },
            onOpen = openSite,
            addressReaders = page.addressReaders,
            onAddressDisclosureShown = page.onAddressDisclosureShown,
        )
    }
}

/**
 * Opens an https address in the in-app browser. Its host first becomes the newest site in the Recent list
 * of the active wallet, so it is there however soon the browser closes. With no paired wallet there is no list to write.
 */
@Composable
private fun rememberOpenSite(navController: NavHostController, gate: VaultGate, selection: NetworkSelection): (String) -> Unit {
    val app = LocalContext.current.applicationContext as LumioApp
    val vault = app.lumioVault()
    val session = gate.openSession()
    val scope = rememberCoroutineScope()
    var opening by remember { mutableStateOf<Job?>(null) }
    return open@{ url ->
        val host = hostOf(url)
        if (host == null || vault == null || session == null) return@open
        // The page beneath can still be tapped while the browser slides in. A second navigation would name its site in the bar over the first one's page.
        if (opening?.isActive == true || navController.currentDestination?.route == LumioRoute.BROWSER) return@open
        opening = scope.launch {
            // Null only when a lock ends the read: with no paired wallet there is no list, and the site still opens.
            screenRead {
                PairedWallets.list(session).active(selection) { it.id }?.let { RecentSites.record(vault.cache, it.id, host, WallClock.nowMs()) }
                Unit
            } ?: return@launch
            navController.navigate(LumioRoute.browser(url))
        }
    }
}

/** Opens a listed app's website, as [rememberOpenSite] opens an address. */
@Composable
private fun rememberOpenApp(navController: NavHostController, gate: VaultGate, selection: NetworkSelection): (MarketApp) -> Unit {
    val openSite = rememberOpenSite(navController, gate, selection)
    return { openSite(FieldInput.addressOf(it)) }
}

/** The one thread that a position board is called from. It is not the main thread, since its readers read the vault's settings. */
private val POSITIONS_THREAD = Dispatchers.Default.limitedParallelism(1)

/** The readers whose own server receives every Ethereum account's address when a position read runs: Hyperliquid and Lighter. */
private val ADDRESS_READERS = listOf("Hyperliquid", "Lighter")

/** Ethereum mainnet's chain ID: the network Hyperliquid and Lighter read, and whose switch stops their sends. */
private const val ETHEREUM_CHAIN_ID = 1L

/** One page's position read: the [positions] shown, the readers whose servers receive every Ethereum account address for the read
 * ([addressReaders]), and [onAddressDisclosureShown], which the screen calls once the disclosure line is in the composition. */
private class PositionPage(
    val positions: Positions,
    val addressReaders: List<String>,
    val onAddressDisclosureShown: () -> Unit,
)

/**
 * The positions of all accounts of the current wallet, read each time the page opens and when the connection comes or goes, and the readers whose
 * servers receive every Ethereum account address for that read. One load of the wallets, the side and the EVM settings decides both the read and
 * the disclosure: the read starts only once they have loaded, and when addresses will be sent, one frame after the disclosure is composed so the
 * note naming the receivers can be seen before any address leaves the phone. The readers read mainnet, so the testnet side asks nothing and shows
 * no figure. Figures of another wallet are never returned: each set of accounts has its own board.
 */
@Composable
private fun rememberPositionPage(
    navController: NavHostController,
    gate: VaultGate,
    selection: NetworkSelection,
    listVersion: Int,
    readers: List<PositionReader>,
    attempt: Int = 0,
): PositionPage {
    val vault = (LocalContext.current.applicationContext as LumioApp).lumioVault()
    val session = gate.openSession()
    val listed = pairedWalletsOrNull(navController, gate, listVersion)
    val wallet = listed.orEmpty().active(selection) { it.id }
    val sideRead = rememberSideRead(session, selection)
    val online = rememberOnline()
    val settings by produceState<EvmSettings?>(initialValue = null, session) {
        if (session != null) screenRead { EvmSettingsStore.read(session) }?.let { value = it }
    }
    val accounts = remember(wallet, sideRead, selection.mode) {
        wallet?.takeIf { sideRead && selection.mode == NetworkMode.MAINNET }?.let(::positionAccounts)
    }
    val board = remember(vault, accounts) { if (accounts == null) null else vault?.positionBoard(accounts, readers) }
    val built = readers.map { it.app }.toSet()
    val ethereumAccounts = accounts?.get(ChainFamily.EVM).orEmpty()
    val ethereumOn = settings?.enabled?.contains(ETHEREUM_CHAIN_ID) == true
    val disclosureShown = remember(session) { mutableStateOf(false) }
    // Every condition that decides whether addresses go out also decides the note that names the receivers, read once here for both.
    val addressReaders = if (
        session != null && online && sideRead && selection.mode == NetworkMode.MAINNET && ethereumOn && ethereumAccounts.isNotEmpty()
    ) {
        ADDRESS_READERS.filter { it in built }
    } else {
        emptyList()
    }
    val inputsLoaded = session != null && listed != null && sideRead && settings != null
    val mayRead = inputsLoaded && (addressReaders.isEmpty() || disclosureShown.value)
    // A new attempt reads again, as Retry asks. When addresses will be sent, the read waits for the screen state that composes the disclosure,
    // then one frame, so the note naming the receivers is on screen before any address leaves the phone.
    LaunchedEffect(board, online, attempt, mayRead, addressReaders) {
        if (mayRead && board != null && accounts != null) {
            if (addressReaders.isNotEmpty()) withFrameNanos { }
            screenRead(POSITIONS_THREAD) { board.read(accounts, offline = !online) }
        }
    }
    // Keyed, so the first frame of another board does not show the last one's figures. The key is never null: a null key here makes the page
    // lose its saved state, such as the chip and the typed text, when a screen pushed over it closes.
    // With no board yet, a reader's app is being read while the paired wallets are still being read (#4258). Otherwise nothing is read, and each app says so.
    val reading = listed == null && session != null && selection.mode == NetworkMode.MAINNET
    val positions = if (board == null) Positions(readers.associate { it.app to if (reading) PositionState.Loading else PositionState.NotRead }) else key(board) { board.positions.collectAsState().value }
    return PositionPage(positions, addressReaders, onAddressDisclosureShown = { disclosureShown.value = true })
}

/** The page's position read while a session is open; without one nothing is read and the page stays where it is. */
@Composable
private fun rememberPage(
    navController: NavHostController,
    gate: VaultGate,
    selection: NetworkSelection,
    listVersion: Int,
    readers: List<PositionReader>,
    attempt: Int,
): PositionPage =
    if (gate.openSession() == null) PositionPage(Positions(), emptyList(), {}) else rememberPositionPage(navController, gate, selection, listVersion, readers, attempt)


/** The marketplace's pages under the Explore tab: a category page and the More page, each opened on the chip it was chosen with, and Position Details. */
internal fun NavGraphBuilder.marketRoutes(
    navController: NavHostController,
    gate: VaultGate,
    selection: NetworkSelection,
    listVersion: Int,
    onLock: () -> Unit,
) {
    lumioComposable(
        route = LumioRoute.EXPLORE_CATEGORY,
        arguments = listOf(
            navArgument(LumioRoute.CATEGORY_ARG) { type = NavType.StringType },
            navArgument(LumioRoute.CHIP_ARG) { type = NavType.StringType },
        ),
    ) { entry ->
        val category = MarketCategory.valueOf(entry.arguments?.getString(LumioRoute.CATEGORY_ARG).orEmpty())
        val chip = MarketChip.valueOf(entry.arguments?.getString(LumioRoute.CHIP_ARG).orEmpty())
        LumioBackdrop(selection) {
            CategoryRoute(
                navController = navController,
                gate = gate,
                selection = selection,
                listVersion = listVersion,
                category = category,
                chip = chip,
                onLock = onLock,
            )
        }
    }
    lumioComposable(
        route = LumioRoute.EXPLORE_MORE,
        arguments = listOf(navArgument(LumioRoute.CHIP_ARG) { type = NavType.StringType }),
    ) { entry ->
        val chip = MarketChip.valueOf(entry.arguments?.getString(LumioRoute.CHIP_ARG).orEmpty())
        LumioBackdrop(selection) { MoreRoute(navController = navController, gate = gate, chip = chip, onLock = onLock) }
    }
    lumioComposable(
        route = LumioRoute.EXPLORE_POSITION,
        arguments = listOf(navArgument(LumioRoute.APP_ARG) { type = NavType.StringType }),
    ) { entry ->
        val name = entry.arguments?.getString(LumioRoute.APP_ARG).orEmpty()
        LumioBackdrop(selection) {
            PositionRoute(navController = navController, gate = gate, selection = selection, listVersion = listVersion, name = name, onLock = onLock)
        }
    }
}

/**
 * A marketplace category page, opened on [chip], under a page header and without the tab bar. A category with positions reads them as the page
 * opens, and holds the options sheet of its rows. [onOpen] opens an app.
 */
@Composable
internal fun CategoryRoute(
    navController: NavHostController,
    gate: VaultGate,
    selection: NetworkSelection,
    listVersion: Int,
    category: MarketCategory,
    chip: MarketChip,
    onLock: () -> Unit,
    onOpen: (MarketApp) -> Unit = rememberOpenApp(navController, gate, selection),
) {
    val app = LocalContext.current.applicationContext as LumioApp
    val session = gate.openSession()
    LaunchedEffect(session == null) {
        if (session == null) navController.openHidden(GateRoutes.GATE)
    }
    session ?: return
    val readers = remember(session) { session?.let(app.positionReadersOf).orEmpty() }
    var attempt by remember { mutableIntStateOf(0) }
    val page =
        if (category in WITH_POSITIONS) rememberPage(navController, gate, selection, listVersion, readers, attempt) else PositionPage(Positions(), emptyList(), {})
    val positions = page.positions
    val hidden = !rememberDisplay(app).showAssets
    val apps = MarketApps.listed(BuildConfig.DEBUG)
    var optionsFor by rememberSaveable { mutableStateOf<String?>(null) }
    // The sheet is for a row with figures, so it goes when they do.
    val options = apps.firstOrNull { it.category == category && it.name == optionsFor }?.takeIf { positions.of(it.name) is PositionState.Has }
    val details: (MarketApp) -> Unit = {
        optionsFor = null
        navController.navigate(LumioRoute.position(it.name))
    }
    SettingsFrame(
        title = category.label,
        offline = rememberSettingsOffline(),
        onBack = { navController.popBackStack() },
        onLock = onLock,
        backLabel = navController.backLabel(),
        sheet = {
            PositionOptionsSheet(
                app = options,
                onClose = { optionsFor = null },
                onOpen = {
                    optionsFor = null
                    onOpen(it)
                },
                onDetails = details,
            )
        },
    ) {
        CategoryScreen(
            apps = apps,
            category = category,
            initialChip = chip,
            registry = app.registry,
            positions = positions,
            hidden = hidden,
            onRetry = { attempt++ },
            onOpen = onOpen,
            onOptions = { optionsFor = it.name },
            onDetails = details,
            addressReaders = page.addressReaders,
            onAddressDisclosureShown = page.onAddressDisclosureShown,
        )
    }
}

/** Position Details of the listed app [name], under a page header and without the tab bar. A name that is not listed closes the page. */
@Composable
internal fun PositionRoute(
    navController: NavHostController,
    gate: VaultGate,
    selection: NetworkSelection,
    listVersion: Int,
    name: String,
    onLock: () -> Unit,
    onOpen: (MarketApp) -> Unit = rememberOpenApp(navController, gate, selection),
) {
    val app = LocalContext.current.applicationContext as LumioApp
    // A locked vault goes to the gate first, whatever the name is.
    val session = gate.openSession()
    LaunchedEffect(session == null) {
        if (session == null) navController.openHidden(GateRoutes.GATE)
    }
    session ?: return
    val listed = MarketApps.listed(BuildConfig.DEBUG).firstOrNull { it.name == name }
    LaunchedEffect(listed == null) {
        if (listed == null) navController.popBackStack()
    }
    if (listed == null) return
    val readers = remember(session) { session?.let(app.positionReadersOf).orEmpty() }
    var attempt by remember { mutableIntStateOf(0) }
    val page = rememberPage(navController, gate, selection, listVersion, readers, attempt)
    val hidden = !rememberDisplay(app).showAssets
    SettingsFrame(
        title = listed.name,
        offline = rememberSettingsOffline(),
        onBack = { navController.popBackStack() },
        onLock = onLock,
        backLabel = navController.backLabel(),
        footer = { PositionDetailFooter(listed, onOpen = { onOpen(listed) }) },
    ) {
        PositionDetailScreen(
            app = listed,
            state = page.positions.of(listed.name),
            hidden = hidden,
            offline = page.positions.offline,
            reading = page.positions.reading,
            nowMs = WallClock.nowMs(),
            onRetry = { attempt++ },
            addressReaders = page.addressReaders,
            onAddressDisclosureShown = page.onAddressDisclosureShown,
        )
    }
}

/** The More page of the marketplace, opened on [chip], under a page header and without the tab bar. */
@Composable
internal fun MoreRoute(navController: NavHostController, gate: VaultGate, chip: MarketChip, onLock: () -> Unit) {
    val session = gate.openSession()
    LaunchedEffect(session == null) {
        if (session == null) navController.openHidden(GateRoutes.GATE)
    }
    session ?: return
    SettingsFrame(
        title = "More",
        offline = rememberSettingsOffline(),
        onBack = { navController.popBackStack() },
        onLock = onLock,
        backLabel = navController.backLabel(),
    ) {
        MoreScreen(apps = MarketApps.listed(BuildConfig.DEBUG), initialChip = chip) { category, chosen ->
            navController.navigate(LumioRoute.category(category, chosen))
        }
    }
}

/** The Network page, pushed from the Explore tab: its chains and its data providers, under a page header and without the tab bar. */
@Composable
internal fun NetworkRoute(navController: NavHostController, gate: VaultGate, selection: NetworkSelection, listVersion: Int, onLock: () -> Unit) {
    val session = gate.openSession()
    LaunchedEffect(session == null) {
        if (session == null) navController.openHidden(GateRoutes.GATE)
    }
    val reads = rememberExploreReads(gate, selection, listVersion)
    SettingsFrame(
        title = "Network",
        offline = rememberSettingsOffline(),
        onBack = { navController.popBackStack() },
        onLock = onLock,
        backLabel = navController.backLabel(),
    ) {
        val shown = reads ?: return@SettingsFrame
        NetworkScreen(
            chains = shown.chains,
            networks = shown.networks,
            providers = shown.providers,
            providerCount = shown.providerCount,
            onChains = { navController.navigate(LumioRoute.SETTINGS_NETWORKS) },
            onProviders = { navController.navigate(LumioRoute.DATA_PROVIDERS) },
            onProvider = { id -> navController.navigate(LumioRoute.provider(id)) },
            onTiming = if (BuildConfig.DEBUG) { { navController.navigate(LumioRoute.SOLANA_TIMING) } } else null,
        )
    }
}

/** The networks of [mode] that the owner has switched on, custom chains included: the count the Explore tab shows as All N. */
internal fun networksOn(registry: Registry, settings: EvmSettings, mode: NetworkMode): Int =
    EvmCatalog.chains(registry, settings).count { it.chainId in settings.enabled && mode.holds(it) }

/** A Learn AirVault article, by its ID. An ID that names no article closes the page. */
@Composable
internal fun LearnArticleRoute(navController: NavHostController, id: String, onLock: () -> Unit) {
    val article = LearnArticles.find(id)
    LaunchedEffect(article == null) {
        if (article == null) navController.popBackStack()
    }
    if (article == null) return
    LearnArticleScreen(
        article = article,
        offline = rememberSettingsOffline(),
        backLabel = navController.backLabel(),
        onBack = { navController.popBackStack() },
        onLock = onLock,
    )
}
