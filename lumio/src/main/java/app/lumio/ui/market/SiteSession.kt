package app.lumio.ui.market

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.lumio.LumioApp
import app.lumio.LumioVault
import app.lumio.evm.EvmCatalog
import app.lumio.evm.EvmSettingsStore
import app.lumio.market.ConnectionStore
import app.lumio.market.provider.EvmProvider
import app.lumio.market.provider.EvmSiteReads
import app.lumio.market.provider.PageChannel
import app.lumio.market.provider.PageMessage
import app.lumio.market.provider.SiteOrigin
import app.lumio.market.provider.SiteReads
import app.lumio.market.provider.SiteWallet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The one chain an Ethereum site is on, until the network of a site can be switched. */
private const val SITE_CHAIN_ID = 1L

/**
 * The Ethereum provider of one visit of the in-app browser, with what the browser shows of it: the open Connect request and the connected account.
 * Every call is made on the main thread. Cancelling [scope], as leaving the browser and the app lock do, drops the open requests.
 */
internal class SiteSession(
    private val connections: ConnectionStore,
    private val readWallet: suspend () -> SiteWallet?,
    private val pageUrl: () -> String?,
    reads: SiteReads,
    private val scope: CoroutineScope,
) {
    val requests = SheetRequestHandler()

    /** The wallet as last read: the Connect sheet lists its accounts. */
    var wallet: SiteWallet? by mutableStateOf(null)
        private set

    /** The host of a connected page and the name of its account. */
    private var connected by mutableStateOf<Pair<String, String>?>(null)

    private val provider = EvmProvider(connections, { readWallet().also { wallet = it } }, { SITE_CHAIN_ID }, pageUrl, reads, requests)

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
    fun accountOn(host: String): String? = connected?.takeIf { it.first == host }?.second

    private suspend fun readConnected() {
        val origin = SiteOrigin.of(pageUrl()) ?: return
        connected = try {
            val open = readWallet()
            val held = open?.let { connections.get(it.id, origin) }
            open?.accounts?.firstOrNull { it.address.equals(held?.address, ignoreCase = true) }?.let { origin.shown to it.name }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The bar then says the site is not connected. The provider reads the permission again on every request.
            null
        }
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
