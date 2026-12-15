package app.lumio.ui.market

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.airvault.chains.solana.signer.SolanaTokenList
import app.lumio.LumioApp
import app.lumio.LumioVault
import app.lumio.evm.EvmCatalog
import app.lumio.evm.EvmSettingsStore
import app.lumio.market.ConnectionStore
import app.lumio.market.FIRST_CHAIN_ID
import app.lumio.market.ListedOrigins
import app.lumio.market.MarketChainFamily
import app.lumio.market.SiteSigner
import app.lumio.market.provider.EvmProvider
import app.lumio.market.provider.EvmSiteReads
import app.lumio.market.provider.PageChannel
import app.lumio.market.provider.PageMessage
import app.lumio.market.provider.PageProvider
import app.lumio.market.provider.SiteNetwork
import app.lumio.market.provider.SiteOrigin
import app.lumio.market.provider.SiteReads
import app.lumio.market.provider.SiteRequest
import app.lumio.market.provider.SolanaProvider
import app.lumio.market.provider.SiteWallet
import app.lumio.market.sign.SiteSend
import app.lumio.market.sign.SiteSignFlow
import app.lumio.market.sign.SiteSignJob
import app.lumio.pair.PairedWallet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The chain family as the browser's bar and the Connect sheet name it. */
internal val MarketChainFamily.siteNetwork: String get() = if (this == MarketChainFamily.SOLANA) "Solana" else "Ethereum"

/**
 * The providers of one visit of the in-app browser, one per chain family, with what the browser shows of them: the open Connect request and the
 * connected account. The host of the page that asks says which family's provider and accounts serve it ([ListedOrigins.familyOf]).
 * Every call is made on the main thread. Cancelling [scope], as leaving the browser and the app lock do, drops the open requests.
 */
internal class SiteSession(
    connections: ConnectionStore,
    readWallet: suspend (MarketChainFamily) -> SiteWallet?,
    private val pageUrl: () -> String?,
    reads: SiteReads,
    private val scope: CoroutineScope,
    blockhashValid: suspend (ByteArray) -> Boolean,
    private val networkName: suspend (Long) -> String? = { null },
    signer: suspend (MarketChainFamily, String) -> SiteSigner? = { _, _ -> null },
    signingJob: suspend (SiteRequest.Signing) -> SiteSignJob? = { null },
    solanaWallet: suspend () -> PairedWallet? = { null },
    broadcastSolana: suspend (ByteArray) -> String = { error("This visit sends nothing.") },
    solanaTokens: suspend () -> SolanaTokenList = { SolanaTokenList.EMPTY },
) {
    /** The hand-off of this visit's signing requests to Lensly. */
    val signing = SiteSignFlow(blockhashValid)

    /** The sends of this visit's signed transactions. */
    val sends = SiteSend(scope)

    /** This visit's Solana transactions. */
    val solana = SolanaSiteSigning(signing, scope, solanaWallet, solanaTokens, broadcast = broadcastSolana)

    private val messages = MessageSignJobs(signer, networkName)

    /** [signingJob] is asked first. It and the message reader take different request types, so neither answers for the other. */
    val requests = SheetRequestHandler(signing, sends, solana) { request -> (request as? SiteRequest.Signing)?.let { signingJob(it) } ?: messages.job(request) }

    private val wallets = mutableStateMapOf<MarketChainFamily, SiteWallet>()

    /** The wallet as last read for [family]: the Connect sheet lists its accounts. */
    fun walletOf(family: MarketChainFamily): SiteWallet? = wallets[family]

    /** The host of a connected page, the name of its account, and the chain an Ethereum site is on. */
    private var connected by mutableStateOf<Connected?>(null)

    private data class Connected(val host: String, val account: String, val network: SiteNetwork?)

    private val providers: Map<MarketChainFamily, PageProvider> = run {
        fun walletRead(family: MarketChainFamily): suspend () -> SiteWallet? =
            { readWallet(family).also { if (it == null) wallets.remove(family) else wallets[family] = it } }
        mapOf(
            MarketChainFamily.ETHEREUM to
                EvmProvider(connections, walletRead(MarketChainFamily.ETHEREUM), { FIRST_CHAIN_ID }, pageUrl, reads, networkName, requests),
            MarketChainFamily.SOLANA to SolanaProvider(connections, walletRead(MarketChainFamily.SOLANA), pageUrl, requests),
        )
    }

    private fun providerOf(origin: SiteOrigin): PageProvider = providers.getValue(ListedOrigins.familyOf(origin.shown))

    init {
        // A permission removed while the page is open is told to the page.
        scope.launch {
            ConnectionStore.removals.drop(1).collect {
                providers.values.forEach { attempt { it.refresh() } }
                readConnected()
            }
        }
    }

    /** Passes one message of the page to the provider of its family. A message of no https origin is dropped, as each provider would drop it. */
    fun receive(message: PageMessage, channel: PageChannel) {
        val origin = SiteOrigin.of(message.sourceOrigin) ?: return
        scope.launch(Arrival(signing.drops)) {
            providerOf(origin).onMessage(message, channel)
            readConnected()
        }
    }

    /**
     * The view holds another document: the signing request of the last one is dropped, and the send of its page is closed as its Back control closes
     * it. The site is answered, and no page of the old document stays over the new one.
     */
    fun documentLeft() {
        requests.drop()
        sends.close()
        solana.closeSending()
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
            val provider = providerOf(origin)
            val account = provider.connectedAccount(origin) ?: return@attempt null
            val isEthereum = ListedOrigins.familyOf(origin.shown) == MarketChainFamily.ETHEREUM
            val chainId = if (isEthereum) provider.switchedChain(origin) ?: FIRST_CHAIN_ID else null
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
