package app.lumio

import android.view.View
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.navigation.NavController
import app.lensly.app.vaultGate
import app.lumio.market.BrowserVisit
import app.lumio.evm.EvmCatalog
import app.lumio.evm.EvmSettingsStore
import app.lumio.market.ConnectionStore
import app.lumio.market.ListedOrigins
import app.lumio.market.MarketChainFamily
import app.lumio.chains.ChainHoldings
import app.lumio.data.provider.SolanaBlockhashValid
import app.lumio.data.provider.solana.SOLANA_MAINNET
import app.lumio.data.sched.Priority
import app.lumio.market.hostOf
import app.lumio.market.provider.SiteNetwork
import app.lumio.market.sign.transaction.lenslyRegistry
import app.lumio.market.siteSigner
import app.lumio.market.siteWallet
import app.lumio.network.NetworkMode
import app.lumio.market.solanaSiteWallet
import app.lumio.pair.PairedWallets
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.home.chainIconOf
import app.lumio.data.provider.Broadcast
import app.lumio.ui.home.tokenIcon
import app.lumio.ui.market.BrowserScreen
import app.lumio.ui.market.SiteConnectSheet
import app.lumio.ui.market.SiteNetworkSheet
import app.lumio.ui.market.SiteRefusal
import app.lumio.ui.market.SiteSendOverlay
import app.lumio.ui.market.SiteSession
import app.lumio.ui.market.SitesOnMainOnly
import app.lumio.ui.market.SiteSignOverlay
import app.lumio.ui.market.SolanaSignOverlay
import app.lumio.ui.market.SiteSigner
import app.lumio.ui.market.SiteTransactionRequests
import app.lumio.ui.market.back
import app.lumio.ui.market.browse
import app.lumio.ui.market.provide
import app.lumio.ui.market.siteNetwork
import app.lumio.ui.market.siteReads
import fr.acinq.bitcoin.Base58
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The in-app browser on [url]. A host is listed when [ListedOrigins] says so, for the start address and every later one. Until a site is connected,
 * the bar names the network of the app the shown host is, and Ethereum for a site that is not in the list; beside a connected account it names the
 * chain that account's site is on. The web view is made only after the website data of an earlier vault is
 * gone, so while that is not certain the page stays empty. A site can ask to connect to the wallet that [selection] names; a listed Solana app gets
 * the Solana provider and accounts, and every other site gets Ethereum's, wherever the visit started.
 */
@Composable
internal fun BrowserRoute(url: String, selection: NetworkSelection, onClose: () -> Unit, onLock: () -> Unit, onLocked: () -> Unit, ready: Boolean = websiteDataReady()) {
    if (hostOf(url) == null) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    // The side in memory is the default (main) again when the screen is made anew, as after a turn of the phone, so the owner's stored side is read
    // before a web view can be made. With no open vault there is no stored side and no provider.
    val session = LocalContext.current.vaultGate().openSession()
    LaunchedEffect(session == null) {
        if (session == null) onLocked()
    }
    if (!rememberSideRead(session, selection) && session != null) {
        Box(Modifier.fillMaxSize())
        return
    }
    // The providers answer on mainnet only. On the Testnet side no web view is made, and a site that is open when the side changes is dropped with its
    // provider, its signing jobs and its coroutine scope.
    if (selection.mode != NetworkMode.MAINNET) {
        BackHandler(onBack = onClose)
        SitesOnMainOnly(onBack = onClose)
        return
    }
    MainnetBrowser(url, selection, onClose, onLock, ready)
}

@Composable
private fun MainnetBrowser(url: String, selection: NetworkSelection, onClose: () -> Unit, onLock: () -> Unit, ready: Boolean) {
    val app = LocalContext.current.applicationContext as LumioApp
    val visit = remember(url) { BrowserVisit(url) { appAt(it) != null } }
    var web by remember { mutableStateOf<WebView?>(null) }
    val scope = rememberCoroutineScope()
    val vault = app.lumioVault()
    val transactions = remember(url, vault) { vault?.let { siteTransactions(app, it, selection) } }
    val site = remember(url, vault) {
        if (vault == null) return@remember null
        // Built-in and custom networks, on or off: a site may be switched to any network Lumio has.
        val networkName: suspend (Long) -> String? = { chainId ->
            withContext(Dispatchers.IO) { EvmCatalog.chains(app.registry, EvmSettingsStore.read(vault.session)).firstOrNull { it.chainId == chainId }?.name }
        }
        val approvals = approvalJobs(app, vault, selection)
        SiteSession(
            connections = ConnectionStore(vault.cache),
            readWallet = { family ->
                val wallets = withContext(Dispatchers.IO) { PairedWallets.list(vault.session) }
                wallets.active(selection) { it.id }?.let { if (family == MarketChainFamily.SOLANA) it.solanaSiteWallet() else it.siteWallet() }
            },
            pageUrl = { web?.url },
            reads = siteReads(app, vault),
            scope = scope,
            blockhashValid = { blockhash ->
                app.nativeSchedulerFor(vault.session).run(SolanaBlockhashValid(SOLANA_MAINNET, Base58.encode(blockhash)), Priority.FOREGROUND)
            },
            networkName = networkName,
            solanaWallet = {
                withContext(Dispatchers.IO) { PairedWallets.list(vault.session) }.active(selection) { it.id }
            },
            broadcastSolana = { raw -> app.nativeSchedulerFor(vault.session).run(Broadcast(SOLANA_MAINNET, raw), Priority.FOREGROUND) },
            solanaTokens = { withContext(Dispatchers.IO) { ChainHoldings.solanaNames(app) } },
            signer = { family, address ->
                val wallets = withContext(Dispatchers.IO) { PairedWallets.list(vault.session) }
                wallets.active(selection) { it.id }?.siteSigner(family, address)
            },
            signingJob = { request -> transactions?.jobAfter(request, approvals) },
        )
    }
    val iconOf = { network: SiteNetwork -> chainIconOf(app.registry, network.chainId, network.name) }
    // Back goes back in the site's history, then closes. The Leave sheet takes it first while it is open.
    BackHandler { if (web?.back(visit) != true) onClose() }
    val account = site?.accountOn(visit.host)
    // A connected site is on its provider's chain, whatever network the app is listed under. An Ethereum site can be switched to another one.
    val chain = site?.networkOn(visit.host)
    val network = chain?.name ?: appAt(visit.host)?.network?.takeIf { account == null } ?: ListedOrigins.familyOf(visit.host).siteNetwork
    BrowserScreen(
        visit = visit,
        network = network,
        networkIcon = chain?.let(iconOf)
            ?: if (network == "Solana") AssetIconSpec.Solana else AssetIconSpec.Chain(app.registry.network(EVM_CHAIN_IDS[network] ?: 1L)),
        onClose = onClose,
        onLock = onLock,
        onOpenLink = { web?.loadUrl(it) },
        account = account,
        signed = site?.signing?.signedFor == visit.host,
        onDismissSigned = { site?.signing?.closeSigned() },
        sentTo = site?.sends?.sent?.takeIf { it.host == visit.host }?.network ?: "Solana".takeIf { site?.solana?.sentFor == visit.host },
        onDismissSent = {
            site?.sends?.closeSent()
            site?.solana?.closeSent()
        },
        sheet = {
            if (site != null) {
                SiteConnectSheet(site, visit)
                SiteNetworkSheet(site, visit, iconOf)
                SiteSignOverlay(site.signing, visit, onLock)
                SolanaSignOverlay(site.solana, visit, onLock)
                SiteSendOverlay(site.sends, onLock)
                transactions?.let { SiteRefusal(it, site, visit) }
            }
        },
    ) { modifier ->
        if (ready) {
            AndroidView(
                factory = { context ->
                    WebView(context).apply {
                        browse(visit, onGone = onClose, onShown = { site?.pageShown() }, onLeft = { site?.documentLeft() })
                        site?.let { provide(it) }
                        web = this
                        loadUrl(visit.startUrl)
                    }
                },
                modifier = modifier,
                // The engine's own error page is neither shown nor read out under Lumio's.
                update = { it.visibility = if (visit.failed == null) View.VISIBLE else View.INVISIBLE },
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

/** The reader of a site's transactions for [vault], on the wallet that [selection] names. */
private fun siteTransactions(app: LumioApp, vault: LumioVault, selection: NetworkSelection) = SiteTransactionRequests(
    session = vault.session,
    reads = app.evmReadsFor(vault.session),
    attempts = vault.attempts,
    chainOf = { chainId ->
        val settings = EvmSettingsStore.read(vault.session)
        EvmCatalog.chains(app.registry, settings).firstOrNull { it.chainId == chainId && chainId in settings.enabled }
    },
    signerOf = { address ->
        val wallet = PairedWallets.list(vault.session).active(selection) { it.id }
        wallet?.evmAccounts?.firstOrNull { it.address.equals(address, ignoreCase = true) }?.let {
            SiteSigner(wallet.siteWallet().accounts.first { account -> account.address == it.address }.name, it.index, wallet.fingerprint, wallet.id, wallet.mayAddSignatureKeys)
        }
    },
    registry = { lenslyRegistry(app.assets) },
    tokenIconOf = { chain, contract, symbol -> tokenIcon(app.registry.token(chain.chainId, contract), app.registry.network(chain.chainId), symbol) },
)

private fun appAt(host: String) = ListedOrigins.appOf("https://$host")

/** The chain ids of the listed apps' EVM networks other than Ethereum. */
private val EVM_CHAIN_IDS = mapOf("Polygon" to 137L, "Avalanche" to 43114L)

/** True once the website data of an earlier vault is gone, so a web view may open over what is left. */
@Composable
private fun websiteDataReady(): Boolean {
    val app = LocalContext.current.applicationContext as LumioApp
    val vault = app.lumioVault()
    val ready by produceState(initialValue = false, vault) {
        // A lock can close the vault while the data is prepared: the page then stays empty under the lock cover.
        if (vault != null) value = screenRead { app.openWebsiteData(vault) } ?: false
    }
    return ready
}

/** Closes the browser onto the screen it was opened from, as that screen was left. A second tap while it leaves does not close that screen too. */
internal fun NavController.closeBrowser() {
    popBackStack(LumioRoute.BROWSER, inclusive = true)
}
