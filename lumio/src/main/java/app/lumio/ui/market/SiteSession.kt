package app.lumio.ui.market

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.lumio.LumioApp
import app.lumio.LumioVault
import app.lumio.evm.EvmCatalog
import app.lumio.evm.EvmSettingsStore
import app.lumio.market.ConnectionStore
import app.lumio.market.FIRST_CHAIN_ID
import app.lumio.market.MarketChainFamily
import app.lumio.market.provider.EvmProvider
import app.lumio.market.provider.EvmSiteReads
import app.lumio.market.provider.PageChannel
import app.lumio.market.provider.PageMessage
import app.lumio.market.provider.PageProvider
import app.lumio.market.provider.ProviderScript
import app.lumio.market.provider.SiteNetwork
import app.lumio.market.provider.SiteOrigin
import app.lumio.market.provider.SiteReads
import app.lumio.market.provider.SolanaProvider
import app.lumio.market.provider.SolanaProviderScript
import app.lumio.market.provider.SiteWallet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The provider of one visit of the in-app browser, for the site's chain [family], with what the browser shows of it: the open Connect request and
 * the connected account.
 * Every call is made on the main thread. Cancelling [scope], as leaving the browser and the app lock do, drops the open requests.
 */
internal class SiteSession(
    connections: ConnectionStore,
    readWallet: suspend () -> SiteWallet?,
    private val pageUrl: () -> String?,
    reads: SiteReads,
    private val scope: CoroutineScope,
    val family: MarketChainFamily = MarketChainFamily.ETHEREUM,
    private val networkName: suspend (Long) -> String? = { null },
) {
    val requests = SheetRequestHandler()

    /** The wallet as last read: the Connect sheet lists its accounts. */
    var wallet: SiteWallet? by mutableStateOf(null)
        private set

    /** The host of a connected page, the name of its account, and the chain an Ethereum site is on. */
    private var connected by mutableStateOf<Connected?>(null)

    private data class Connected(val host: String, val account: String, val network: SiteNetwork?)

    private val provider: PageProvider = run {
        val current: suspend () -> SiteWallet? = { readWallet().also { wallet = it } }
        when (family) {
            MarketChainFamily.ETHEREUM -> EvmProvider(connections, current, { FIRST_CHAIN_ID }, pageUrl, reads, networkName, requests)
            MarketChainFamily.SOLANA -> SolanaProvider(connections, current, pageUrl, requests)
        }
    }

    init {
        // A permission removed while the page is open is told to the page.
        scope.launch {
            ConnectionStore.removals.drop(1).collect {
                attempt { provider.refresh() }
                readConnected()
            }
        }
    }

    /** The chain family as the browser's bar and the Connect sheet name it. */
    val network: String get() = if (family == MarketChainFamily.SOLANA) "Solana" else "Ethereum"

    /** The script that puts this provider in a page. */
    val script: String get() = if (family == MarketChainFamily.SOLANA) SolanaProviderScript.source else ProviderScript.source

    /** Passes one message of the page to the provider. */
    fun receive(message: PageMessage, channel: PageChannel) {
        scope.launch {
            provider.onMessage(message, channel)
            readConnected()
        }
    }

    /** The web view shows another page. */
    fun pageShown() {
        scope.launch { readConnected() }
    }

    /** The name of the account that the site on [host], as the browser's bar writes it, is connected to, or null. */
    fun accountOn(host: String): String? = connected?.takeIf { it.host == host }?.account

    /** The chain that the connected Ethereum site on [host] is on, or null for a site that is not connected and for Solana. */
    fun networkOn(host: String): SiteNetwork? = connected?.takeIf { it.host == host }?.network

    private suspend fun readConnected() {
        val origin = SiteOrigin.of(pageUrl()) ?: return
        // On a failed read the bar says the site is not connected. The provider reads the permission again on every request.
        connected = attempt {
            val account = provider.connectedAccount(origin) ?: return@attempt null
            val chainId = if (family == MarketChainFamily.ETHEREUM) provider.switchedChain(origin) ?: FIRST_CHAIN_ID else null
            Connected(origin.shown, account.name, chainId?.let { SiteNetwork(it, networkName(it) ?: "chain $it") })
        }
    }

    /** The result of [read], or null when it fails. */
    private suspend fun <T> attempt(read: suspend () -> T): T? = try {
        read()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}

/** The reads of a connected page through [vault]'s Ethereum providers. A network that is switched off sends no request. */
internal fun siteReads(app: LumioApp, vault: LumioVault): SiteReads {
    val reads = EvmSiteReads(app.evmReadsFor(vault.session)) { chainId ->
        val settings = EvmSettingsStore.read(vault.session)
        EvmCatalog.chains(app.registry, settings).firstOrNull { it.chainId == chainId && chainId in settings.enabled }
    }
    return SiteReads { chainId, method, params -> withContext(Dispatchers.IO) { reads.read(chainId, method, params) } }
}
