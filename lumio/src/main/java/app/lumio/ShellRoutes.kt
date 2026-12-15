package app.lumio

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavHostController
import app.airvault.core.model.AccountId
import app.lensly.app.VaultGate
import app.lensly.ui.navigation.GateRoutes
import app.lensly.ui.navigation.openHidden
import app.lumio.data.net.Networks
import app.lumio.evm.EvmCatalog
import app.lumio.evm.EvmEdits
import app.lumio.evm.EvmSettings
import app.lumio.evm.EvmSettingsStore
import app.lumio.network.NetworkMode
import app.lumio.pair.PairedWallet
import app.lumio.ui.home.chainIconOf
import app.lumio.ui.kit.LumioTab
import app.lumio.ui.kit.WalletEmblemTone
import app.lumio.ui.network.PanelWallet
import app.lumio.ui.network.TestNetworksScreen
import app.lumio.ui.network.testNetworkSentence
import app.lumio.ui.settings.walletSummary
import app.lumio.ui.shell.LumioPageScreen
import app.lumio.ui.shell.LumioRootScreen
import app.lumio.ui.shell.offlineBand
import app.lumio.ui.shell.rememberOnline
import app.lumio.wallets.WalletAccounts
import kotlinx.coroutines.launch

/** The test networks that have no switch: one each on Bitcoin, Solana and Algorand, which Lumio reads on every build. */
private const val FIXED_TEST_NETWORKS = 3

/**
 * The root of a tab, with the shell around [content]: the root top bar, the offline band, the tab bar, and the profile panel, whose wallets and count of
 * test networks it reads here. The side the panel chooses is kept in the vault by [NetworkSelection]. A tab switch replaces the tab that is open.
 */
@Composable
internal fun TabRoute(
    tab: LumioTab,
    navController: NavHostController,
    gate: VaultGate,
    selection: NetworkSelection,
    listVersion: Int,
    onLock: () -> Unit,
    title: String = tab.label,
    sheet: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val app = LocalContext.current.applicationContext as LumioApp
    val online = rememberOnline()
    val wallets = pairedWallets(navController, gate, listVersion)
    val active = wallets.active(selection) { it.id }
    val networks = testNetworkSummary(app, gate, listVersion)
    val scanChain = scanChain(app, gate, selection.mode, listVersion)
    LumioRootScreen(
        tab = tab,
        title = title,
        mode = selection.mode,
        onMode = { selection.choose(it) },
        panelWallets = wallets.mapIndexed { position, wallet ->
            PanelWallet(id = wallet.id, name = wallet.name, detail = walletSummary(wallet), tone = WalletEmblemTone.at(position))
        },
        activeWalletId = active?.id,
        onWallet = { selection.walletId = it },
        testNetworks = networks.count,
        networkSentence = testNetworkSentence(networks.evmNames),
        scanNote = scanNoteOf(active, scanChain?.chainId),
        scanReady = scanChain != null,
        offline = if (online) null else offlineBand(app.lumioVault()?.wallets?.updatedAtMs),
        onTab = { navController.openTab(it) },
        onScan = {
            if (scanChain != null) active?.let { scanToPayRoute(it, scanChain.chainId) }?.let { navController.navigate(it) }
        },
        onTestNetworks = { navController.navigate(LumioRoute.TEST_NETWORKS) },
        onPair = { navController.navigate(LumioRoute.PAIR_SCAN) },
        onLock = onLock,
        search = { onClose ->
            SearchRoute(navController = navController, gate = gate, selection = selection, listVersion = listVersion, onClose = onClose)
        },
        sheet = sheet,
        content = content,
    )
}

/**
 * Opens [tab]'s root in place of the tab that is open. The tab bar shows only on the roots, so a switch always starts from a root, and the start
 * tab, Home, stays below the others so that Back from another tab returns to Home.
 */
internal fun NavHostController.openTab(tab: LumioTab) {
    navigate(tab.route()) {
        popUpTo(LumioRoute.HOME) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

/** Returns to the Accounts tab. Pairing starts from any tab, so Accounts may not be on the stack, and then it opens in place of what is above Home. */
internal fun NavHostController.backToAccounts() {
    if (!popBackStack(LumioRoute.WALLETS, inclusive = false)) openTab(LumioTab.ACCOUNTS)
}

/** The route of [tab]'s root. */
private fun LumioTab.route(): String = when (this) {
    LumioTab.HOME -> LumioRoute.HOME
    LumioTab.ACCOUNTS -> LumioRoute.WALLETS
    LumioTab.PORTFOLIO -> LumioRoute.PORTFOLIO
    LumioTab.EXPLORE -> LumioRoute.EXPLORE
    LumioTab.SETTINGS -> LumioRoute.SETTINGS
}


/**
 * The test networks page: the EVM test networks with a switch each, and the networks that have no switch. The settings are read once the page is up,
 * off the main thread, so the first frames list no EVM networks, and each switch is written at once. A refused change says why under the intro.
 */
@Composable
internal fun TestNetworksRoute(navController: NavHostController, gate: VaultGate, onLock: () -> Unit) {
    val app = LocalContext.current.applicationContext as LumioApp
    val session = gate.openSession()
    LaunchedEffect(session == null) {
        if (session == null) navController.openHidden(GateRoutes.GATE)
    }
    if (session == null) return
    var settings by remember(session) { mutableStateOf<EvmSettings?>(null) }
    LaunchedEffect(session) { settings = screenRead { EvmSettingsStore.read(session) } }
    var notice by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val online = rememberOnline()
    LumioPageScreen(
        title = "Test Networks",
        backLabel = navController.backLabel(),
        offline = if (online) null else offlineBand(app.lumioVault()?.wallets?.updatedAtMs),
        onBack = { navController.popBackStack() },
        onLock = onLock,
    ) {
        TestNetworksScreen(
            chains = settings?.let { EvmCatalog.chains(app.registry, it).filter { chain -> chain.testnet } }.orEmpty(),
            enabled = settings?.enabled.orEmpty(),
            notice = notice,
            onEnabled = { chainId, on ->
                scope.launch {
                    // A lock during the write or the read ends this quietly: the cover is up, and the next session reads again.
                    val (refusal, next) = screenRead {
                        EvmSettingsStore.change(session, app.evmRpc) { current, _ -> EvmEdits.setEnabled(current, chainId, on) } to EvmSettingsStore.read(session)
                    } ?: return@launch
                    notice = refusal
                    settings = next
                }
            },
            onAddCustom = { navController.navigate(LumioRoute.SETTINGS_ADD_NETWORK) },
            iconOf = { chain -> chainIconOf(app.registry, chain.chainId, chain.name) },
        )
    }
}

/**
 * The name that a page's back arrow gives: the screen that Back returns to, so TalkBack says where the arrow goes. A page with no tab or known page
 * beneath it says "the previous screen".
 */
internal fun NavHostController.backLabel(): String = backLabelOf(previousBackStackEntry?.destination?.route)

/** The name of the screen at [route], the one that Back returns to. A route with no name here says "the previous screen". */
internal fun backLabelOf(route: String?): String = when (route) {
    LumioRoute.HOME -> "Home"
    LumioRoute.WALLETS -> "Accounts"
    LumioRoute.PORTFOLIO -> "Portfolio"
    LumioRoute.EXPLORE -> "Explore"
    LumioRoute.EXPLORE_MORE -> "More"
    LumioRoute.SETTINGS -> "Settings"
    LumioRoute.SETTINGS_NETWORKS -> "Networks"
    LumioRoute.TEST_NETWORKS -> "Test Networks"
    LumioRoute.DATA_PROVIDERS -> "Data Providers"
    LumioRoute.WALLET -> "Wallet"
    else -> "the previous screen"
}

/** The test networks in use: how many there are, and the names of the EVM ones that are switched on. */
private data class TestNetworkSummary(val count: Int, val evmNames: List<String>)

/** The network Scan to Pay opens on, or null while the side has no EVM network on. */
private class ScanChain(val chainId: Long?)

/** The network Scan to Pay opens on once the settings are read, and null before that, so Scan to Pay stays inert until the switches are known. */
@Composable
private fun scanChain(app: LumioApp, gate: VaultGate, mode: NetworkMode, listVersion: Int): ScanChain? {
    val session = gate.openSession()
    val scanChain by produceState<ScanChain?>(initialValue = null, session, mode, listVersion) {
        value = if (session == null) {
            null
        } else {
            screenRead {
                val settings = EvmSettingsStore.read(session)
                val on = EvmCatalog.chains(app.registry, settings).filter { it.chainId in settings.enabled && mode.holds(it) }
                ScanChain(scanChainOf(on.map { it.chainId }, mode))
            }
        }
    }
    return scanChain
}

/** The test networks in use: the EVM ones that are switched on, and the networks that have no switch. */
@Composable
private fun testNetworkSummary(app: LumioApp, gate: VaultGate, listVersion: Int): TestNetworkSummary {
    val session = gate.openSession()
    val summary by produceState(initialValue = TestNetworkSummary(FIXED_TEST_NETWORKS, emptyList()), session, listVersion) {
        if (session == null) {
            value = TestNetworkSummary(FIXED_TEST_NETWORKS, emptyList())
        } else {
            screenRead {
                val settings = EvmSettingsStore.read(session)
                val on = EvmCatalog.chains(app.registry, settings).filter { it.testnet && it.chainId in settings.enabled }
                TestNetworkSummary(on.size + FIXED_TEST_NETWORKS, on.map { it.name })
            }?.let { value = it }
        }
    }
    return summary
}

/** The wallet the shell shows: the one the profile panel chose, or the first paired wallet until the owner chooses one. */
internal fun <T> List<T>.active(selection: NetworkSelection, id: (T) -> String): T? = firstOrNull { id(it) == selection.walletId } ?: firstOrNull()

/** The network Scan to Pay opens on among the side's networks that are [on]: the primary network when it is on, else the first one that is. Null when none is. */
internal fun scanChainOf(on: List<Long>, mode: NetworkMode): Long? = WalletAccounts.primaryEvmChainId(mode).takeIf { it in on } ?: on.firstOrNull()

/**
 * The send that Scan to Pay opens: the wallet's first Ethereum account on [chainId], with the camera on for the recipient. A scanned code that names
 * another network that is on moves the send there. A wallet with no Ethereum account has no such send, and neither does a side with no network on
 * ([chainId] null). The panel says why.
 */
internal fun scanToPayRoute(wallet: PairedWallet, chainId: Long?): String? {
    val address = wallet.evmAddresses.firstOrNull() ?: return null
    chainId ?: return null
    return LumioRoute.send(wallet.id, AccountId.of(Networks.evm(chainId), address), chainId, scan = true)
}

/**
 * The note Scan to Pay shows in place of its description when it cannot open a send, or null when it can: the wallet must be paired, it must have an
 * Ethereum account, and the side must have an Ethereum network on ([chainId] not null).
 */
internal fun scanNoteOf(wallet: PairedWallet?, chainId: Long?): String? = when {
    wallet == null -> "Pair a wallet to scan to pay"
    wallet.evmAddresses.isEmpty() -> "This wallet has no Ethereum account to scan to pay"
    chainId == null -> "Turn on a network to scan to pay"
    else -> null
}
