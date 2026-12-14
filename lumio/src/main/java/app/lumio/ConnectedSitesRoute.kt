package app.lumio

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavHostController
import app.lensly.app.VaultGate
import app.lensly.ui.navigation.GateRoutes
import app.lensly.ui.navigation.openHidden
import app.lumio.evm.EvmCatalog
import app.lumio.evm.EvmSettingsStore
import app.lumio.market.ConnectedSite
import app.lumio.market.ConnectionStore
import app.lumio.market.connectedSites
import app.lumio.market.siteWallet
import app.lumio.market.solanaSiteWallet
import app.lumio.pair.PairedWallets
import app.lumio.ui.market.ConnectedSitesPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The sites of the current wallet, the one that [selection] names. */
internal class WalletSites(val walletId: String?, val sites: List<ConnectedSite>)

/** The Connected Sites page of Settings. */
@Composable
internal fun ConnectedSitesRoute(navController: NavHostController, gate: VaultGate, selection: NetworkSelection, onLock: () -> Unit) {
    val app = LocalContext.current.applicationContext as LumioApp
    val session = gate.openSession()
    LaunchedEffect(session == null) {
        if (session == null) navController.openHidden(GateRoutes.GATE)
    }
    val vault = app.lumioVault() ?: return
    val connections = remember(vault) { ConnectionStore(vault.cache) }
    val removals by ConnectionStore.removals.collectAsState()
    val read by produceState<WalletSites?>(initialValue = null, vault, selection.walletId, removals) {
        value = withContext(Dispatchers.IO) {
            val wallet = PairedWallets.list(vault.session).active(selection) { it.id } ?: return@withContext WalletSites(null, emptyList())
            val chains = EvmCatalog.chains(app.registry, EvmSettingsStore.read(vault.session))
            val sites = connectedSites(connections.list(wallet.id), wallet.siteWallet(), wallet.solanaSiteWallet()) { chainId ->
                chains.firstOrNull { it.chainId == chainId }?.name
            }
            WalletSites(wallet.id, sites)
        }
    }
    val scope = rememberCoroutineScope()
    ConnectedSitesPage(
        sites = read?.sites,
        offline = rememberSettingsOffline(),
        onBack = { navController.popBackStack() },
        onLock = onLock,
        onDisconnect = { origin ->
            val walletId = read?.walletId ?: return@ConnectedSitesPage
            // It runs to its end also when the page is left at once. A permission that could not be removed stays in the list.
            scope.launch { withContext(Dispatchers.IO + NonCancellable) { runCatching { connections.disconnect(walletId, origin) } } }
        },
    )
}
