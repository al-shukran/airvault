package app.lumio

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavHostController
import app.lensly.app.VaultGate
import app.lensly.core.registry.Registry
import app.lumio.evm.EvmCatalog
import app.lumio.evm.EvmSettings
import app.lumio.evm.EvmSettingsStore
import app.lumio.data.WallClock
import app.lumio.market.MarketApps
import app.lumio.market.hostOf
import app.lumio.market.RecentSite
import app.lumio.market.RecentSites
import app.lumio.pair.PairedWallets
import app.lumio.ui.market.ExploreMarketScreen
import app.lumio.ui.market.exploreShowsMarket
import app.lensly.core.vault.VaultSession
import app.lensly.core.vault.VaultSessionClosed
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import kotlinx.coroutines.withContext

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
        if (vault != null) value = withContext(Dispatchers.IO) { readLists(app, vault) }
    }
    val evmSettings by produceState<EvmSettings?>(initialValue = null, session) {
        if (session != null) value = withContext(Dispatchers.IO) { EvmSettingsStore.read(session) }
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
    market: Boolean = exploreShowsMarket(BuildConfig.DEBUG),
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
 * The marketplace's Explore tab, in debug builds. Recent is read from the vault's cache, which is local, so the page shows without waiting for any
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
        if (vault != null && session != null) {
            try {
                value = withContext(Dispatchers.IO) { RecentSites.entries(vault.cache, walletIdsOf(session)) }
            } catch (e: VaultSessionClosed) {
                // The app locked under the read. The cover is up, and the next session reads the list again.
            }
        }
    }
    TabRoute(tab = LumioTab.EXPLORE, navController = navController, gate = gate, selection = selection, listVersion = listVersion, onLock = onLock) {
        ExploreMarketScreen(
            apps = MarketApps.listed(BuildConfig.DEBUG),
            recent = recent,
            onClear = {
                if (vault != null && session != null) {
                    scope.launch {
                        withContext(Dispatchers.IO) { RecentSites.clear(vault.cache, walletIdsOf(session)) }
                        reads++
                    }
                }
            },
            onNetwork = { navController.navigate(LumioRoute.EXPLORE_NETWORK) },
            onArticle = { id -> navController.navigate(LumioRoute.article(id)) },
            onOpen = openSite,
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
    return open@{ url ->
        val host = hostOf(url)
        if (host == null || vault == null || session == null) return@open
        scope.launch {
            withContext(Dispatchers.IO) {
                PairedWallets.list(session).active(selection) { it.id }?.let { RecentSites.record(vault.cache, it.id, host, WallClock.nowMs()) }
            }
            // A second tap before the browser shows does not stack another one.
            navController.navigate(LumioRoute.browser(url)) { launchSingleTop = true }
        }
    }
}

/** The Network page, pushed from the Explore tab: its chains and its data providers, under a page header and without the tab bar. */
@Composable
internal fun NetworkRoute(navController: NavHostController, gate: VaultGate, selection: NetworkSelection, listVersion: Int, onLock: () -> Unit) {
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
