package app.lumio

import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import app.lumio.market.BrowserVisit
import app.lumio.evm.EvmCatalog
import app.lumio.evm.EvmSettingsStore
import app.lumio.market.ConnectionStore
import app.lumio.market.MarketChainFamily
import app.lumio.market.hostOf
import app.lumio.market.provider.SiteNetwork
import app.lumio.market.siteWallet
import app.lumio.market.solanaSiteWallet
import app.lumio.pair.PairedWallets
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.home.chainIconOf
import app.lumio.ui.market.BrowserScreen
import app.lumio.ui.market.SiteConnectSheet
import app.lumio.ui.market.SiteNetworkSheet
import app.lumio.ui.market.SiteSession
import app.lumio.ui.market.back
import app.lumio.ui.market.browse
import app.lumio.ui.market.provide
import app.lumio.ui.market.siteReads
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The in-app browser on [url]. [listed] says that its host is in Lumio's list. No other host counts as listed here. The web view is made only after
 * the website data of an earlier vault is gone, so while that is not certain the page stays empty. A site can ask to connect to the wallet that
 * [selection] names; [solana] says which chain family's provider and accounts it gets.
 */
@Composable
internal fun BrowserRoute(url: String, listed: Boolean, solana: Boolean, selection: NetworkSelection, onClose: () -> Unit, onLock: () -> Unit) {
    val app = LocalContext.current.applicationContext as LumioApp
    val start = hostOf(url)
    if (start == null) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val visit = remember(url) { BrowserVisit(url) { listed && it == start } }
    val vault = app.lumioVault()
    val ready by produceState(initialValue = false, vault) {
        if (vault != null) value = withContext(Dispatchers.IO) { app.openWebsiteData(vault) }
    }
    var web by remember { mutableStateOf<WebView?>(null) }
    val scope = rememberCoroutineScope()
    val site = remember(url, vault) {
        if (vault == null) return@remember null
        // Built-in and custom networks, on or off: a site may be switched to any network Lumio has.
        val networkName: suspend (Long) -> String? = { chainId ->
            withContext(Dispatchers.IO) { EvmCatalog.chains(app.registry, EvmSettingsStore.read(vault.session)).firstOrNull { it.chainId == chainId }?.name }
        }
        SiteSession(
            connections = ConnectionStore(vault.cache),
            readWallet = {
                val wallets = withContext(Dispatchers.IO) { PairedWallets.list(vault.session) }
                wallets.active(selection) { it.id }?.let { if (solana) it.solanaSiteWallet() else it.siteWallet() }
            },
            pageUrl = { web?.url },
            reads = siteReads(app, vault),
            scope = scope,
            family = if (solana) MarketChainFamily.SOLANA else MarketChainFamily.ETHEREUM,
            networkName = networkName,
        )
    }
    val iconOf = { network: SiteNetwork -> chainIconOf(app.registry, network.chainId, network.name) }
    val switched = site?.networkOn(visit.host)
    // Back goes back in the site's history, then closes. The Leave sheet takes it first while it is open.
    BackHandler { if (web?.back(visit) != true) onClose() }
    BrowserScreen(
        visit = visit,
        network = switched?.name ?: if (solana) "Solana" else "Ethereum",
        networkIcon = switched?.let(iconOf) ?: if (solana) AssetIconSpec.Solana else AssetIconSpec.Chain(app.registry.network(1L)),
        onClose = onClose,
        onLock = onLock,
        onOpenLink = { web?.loadUrl(it) },
        account = site?.accountOn(visit.host),
        sheet = {
            if (site != null) {
                SiteConnectSheet(site, visit)
                SiteNetworkSheet(site, visit, iconOf)
            }
        },
    ) { modifier ->
        if (ready) {
            AndroidView(
                factory = { context ->
                    WebView(context).apply {
                        browse(visit, onGone = onClose, onShown = { site?.pageShown() })
                        site?.let { provide(it) }
                        web = this
                        loadUrl(visit.startUrl)
                    }
                },
                modifier = modifier,
                onRelease = {
                    web = null
                    it.destroy()
                },
            )
        } else {
            Box(modifier)
        }
    }
}
