package app.lumio

import android.app.Application
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import app.lensly.app.VaultApplication
import app.lensly.app.EntryGestureHolder
import app.lensly.app.EntryGestureStore
import app.lensly.app.GateBiometric
import app.lensly.app.SessionAttachment
import app.lensly.app.VaultGate
import app.lensly.app.logBackupExclusion
import app.lensly.app.shredRecordingInBackground
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.registry.Registry
import app.lensly.core.registry.RegistryLoader
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.ui.camera.clearCaptureTemps
import app.lensly.ui.navigation.LockPolicy
import app.lumio.approvals.SpenderNames
import app.lumio.btc.networkId
import app.lumio.btc.publicElectrumFor
import app.lumio.btc.scanJob
import app.lumio.chains.NativeBalances
import app.lumio.data.MonotonicClock
import app.lumio.data.WallClock
import app.lumio.market.MARKETPLACE
import app.lumio.market.WebsiteData
import app.lumio.data.config.LockSettingsStore
import app.lumio.data.config.PreferRpcStore
import app.lumio.data.db.LumioDatabase
import app.lumio.data.electrum.ElectrumPool
import app.lumio.data.esplora.BlockstreamProvider
import app.lumio.data.esplora.CustomEsploraProvider
import app.lumio.data.esplora.EsploraProtocol
import app.lumio.data.esplora.MempoolProvider
import app.lumio.data.net.NetworkId
import app.lumio.data.price.CoinImages
import app.lumio.data.price.PriceRepository
import app.lumio.data.price.TokenLogos
import app.lumio.data.provider.Http
import app.lumio.data.provider.Provider
import app.lumio.data.provider.ProviderCatalog
import app.lumio.data.provider.EvmReceipt
import app.lumio.data.provider.EvmTx
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.blockchair.BlockchairProvider
import app.lumio.data.provider.fetchBytes
import app.lumio.data.provider.noRedirects
import app.lumio.data.rpc.JsonRpc
import app.lumio.data.scan.QueuedJob
import app.lumio.data.scan.ScanQueue
import app.lumio.data.scan.ScanRunner
import app.lumio.data.sched.Priority
import app.lumio.data.sched.Scheduler
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxHistory
import app.lumio.data.tx.TxSpam
import app.lumio.evm.EvmCatalog
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmReads
import app.lumio.evm.EvmRpc
import app.lumio.evm.EvmSettingsStore
import app.lumio.gate.LumioGate
import app.lumio.network.NetworkModeStore
import app.lumio.tokens.CustomTokenStore
import app.lumio.tokens.Token
import app.lumio.tokens.TokenCatalog
import app.lumio.pair.PairedWallets
import app.lumio.portfolio.PortfolioBoard
import app.lumio.send.ArrivalNotifications
import app.lumio.send.SendArrivals
import app.lumio.transactions.evmNetwork
import app.lumio.ui.receive.deleteReleasedShareFolder
import app.lumio.update.LenslyWarning
import app.lumio.update.SafeVersionFile
import app.lumio.update.lenslyPairing
import app.lumio.wallets.WalletsBoard
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import app.lumio.market.positions.PositionReader
import app.lumio.market.positions.positionReaders
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Lumio's application object. It owns the holders that the shared cover and gate use, the chain registry, and the RPC client. Lumio holds no wallet key
 * material. Its vault is the App Password gate, and it keeps no wallet secret. The Bitcoin data path is one scheduler over the Esplora providers,
 * one scan queue and one scan runner, all shared by every screen.
 */
class LumioApp : Application(), VaultApplication {
    /** The vault. Reset Lumio wipes it (see [eraseLumio]), and every other call reaches it through [vaultGate]. The open session's idle deadline follows the saved Auto-Lock choice (#4325). */
    private val lumioGate: LumioGate by lazy {
        LumioGate(
            this,
            onErased = ::onVaultErased,
            beforeOpen = ::beforeVaultOpens,
            attach = ::openVault,
            purge = ::purgeUnkept,
            idlePolicy = ::idlePolicy,
        )
    }
    override val vaultGate: VaultGate by lazy { lumioGate.gate }
    override val entryGestureHolder: EntryGestureHolder by lazy { EntryGestureHolder(EntryGestureStore.open(this)) }

    /** The lock choices of Settings → Security. They sit outside the vault, because the cover reads them before the vault opens. */
    val lockSettings: LockSettingsStore by lazy { LockSettingsStore.open(this) }

    /** The gate's idle deadline policy: the saved Auto-Lock choice, read on every check so a change applies to the session already open (#4325). */
    internal fun idlePolicy(): LockPolicy = lockSettings.load().policy

    /** Opt-in biometric unlock. It is on while its sealed Vault Key is in the vault's folder. */
    val biometricUnlock: GateBiometric by lazy { GateBiometric(this) }

    /** The chain registry, read from the catalogs in this APK. Debug builds include the debug testnets. */
    val registry: Registry by lazy { RegistryLoader.fromAssets(assets) }

    /** The five major tokens of each mainnet chain, from the bundled list `assets/tokens/default-tokens.json`. */
    val defaultTokens: List<Token> by lazy { TokenCatalog.parse(assets.open("tokens/default-tokens.json").bufferedReader().use { it.readText() }) }

    /** The spenders the Token Approvals screen names, from the bundled list `assets/approvals/spenders.json` (#2762 D3). */
    val spenderNames: Map<Pair<Long, String>, String> by lazy { SpenderNames.parse(assets.open("approvals/spenders.json").bufferedReader().use { it.readText() }) }

    /** The HTTP stack that every RPC call shares: no redirects, and each call is bounded by a timeout. */
    val rpcHttp: Http by lazy { JsonRpc.newHttp() }

    /** The timers of the scheduler's waiting calls. They live as long as the app. */
    private val rpcScope: CoroutineScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Default) }

    /** The chain check for an RPC address that the owner enters in settings. Plain HTTP is accepted only in a debug build. */
    val evmRpc: EvmRpc by lazy { EvmRpc(allowLocalHttp = BuildConfig.DEBUG) }

    private var evmReads: Pair<VaultSession, EvmReads>? = null

    /** The EVM reads of [session]. They are built once per unlocked session, so the scheduler keeps its health and rates across refreshes. */
    @Synchronized
    fun evmReadsFor(session: VaultSession): EvmReads {
        evmReads?.takeIf { it.first === session }?.let { return it.second }
        return EvmReads.open(session, rpcHttp, rpcScope, allowLocalHttp = BuildConfig.DEBUG).also { evmReads = session to it }
    }

    /** The position readers of a session. Tests put fake readers here. */
    internal var positionReadersOf: (VaultSession) -> List<PositionReader> = { positionReaders(this, it, MARKETPLACE) }

    private var nativeScheduler: Pair<VaultSession, Scheduler>? = null

    /**
     * The scheduler of the Algorand and Solana balance reads of [session]. It is built once per unlocked session, so it keeps its health and rates across
     * refreshes, as the EVM reads do.
     */
    @Synchronized
    fun nativeSchedulerFor(session: VaultSession): Scheduler {
        nativeScheduler?.takeIf { it.first === session }?.let { return it.second }
        return NativeBalances.schedulerOf(session, rpcHttp, rpcScope, allowLocalHttp = BuildConfig.DEBUG).also { nativeScheduler = session to it }
    }

    /** The tokens each EVM chain reads for [session]: the bundled defaults, then the owner's own. The owner's list is read once, here. */
    fun tokensFor(session: VaultSession): (EvmChain) -> List<Token> {
        val defaults = defaultTokens
        val custom = CustomTokenStore.read(session)
        return { chain -> TokenCatalog.onChain(defaults, custom, chain.chainId) }
    }

    /** Where the list of Lensly's security fixes is read. A test serves its own, so it does not read the published one. */
    internal var lenslyListUrl: String = SafeVersionFile.URL

    /** The one HTTP client of Bitcoin data. Every Esplora provider of this process shares its connection pool. */
    val http: Http by lazy {
        Http(
            OkHttpClient.Builder()
                .connectTimeout(3, TimeUnit.SECONDS)
                .readTimeout(8, TimeUnit.SECONDS)
                .callTimeout(15, TimeUnit.SECONDS)
                .build(),
        )
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val arrivalNotice by lazy { ArrivalNotifications(this) }

    /** The sent transactions that [session]'s vault watches until they land, or null once it has locked. A lock ends them, so a watch never outlives its vault. */
    fun arrivalsOf(session: VaultSession): SendArrivals? = lumioVault()?.takeIf { it.session === session }?.arrivals

    /**
     * The Esplora providers, then Blockchair as the last fallback: a FALLBACK_ONLY provider serves a Bitcoin read only when no other provider can
     * serve it now. Blockchair serves UTXO reads only, so address statistics still need an Esplora provider. Each owner's server is a provider of
     * its own network, so its address never reaches another network.
     */
    private val providers: List<Provider> by lazy {
        DebugDemoData.providers(
            listOf(
                MempoolProvider(),
                BlockstreamProvider(),
                BlockchairProvider(fallbackOnly = true),
                CustomEsploraProvider("mainnet"),
                CustomEsploraProvider("testnet4"),
            ),
        )
    }

    /** The one scheduler of Bitcoin data calls. It reads the open vault's cache and provider settings, and has neither while the vault is locked. */
    val scheduler: Scheduler by lazy {
        Scheduler(
            providers = providers,
            configs = { lumioVault()?.configs().orEmpty() },
            http = http,
            clock = MonotonicClock,
            random = Random.Default,
            scope = scope,
            cache = { lumioVault()?.cache },
        )
    }

    /**
     * The one scheduler of price calls. CoinGecko is asked first only while it has a key and is enabled, and DefiLlama answers otherwise or when
     * CoinGecko fails. It keeps its own rates and cooldowns, apart from the Bitcoin scheduler, and it reads the same cache and provider settings.
     */
    internal val priceScheduler: Scheduler by lazy {
        Scheduler(
            providers = DebugDemoData.providers(ProviderCatalog.priceProviders()),
            configs = { ProviderCatalog.withDefaults(lumioVault()?.configs().orEmpty()) },
            http = http,
            clock = MonotonicClock,
            random = Random.Default,
            scope = scope,
            cache = { lumioVault()?.cache },
        )
    }

    /** The USD prices of the native coins and their 24-hour change. Each screen that shows a price reads them from here. */
    val prices: PriceRepository by lazy { PriceRepository(priceScheduler) { lumioVault()?.cache } }
    val logos: TokenLogos by lazy { TokenLogos(priceScheduler) }
    val coinImages: CoinImages by lazy { CoinImages(http, { lumioVault()?.cache }, demo = DebugDemoData::coinImage) }

    /** The one queue of Bitcoin scan jobs. It reads the open vault's rows, and nothing while the vault is locked. */
    val scanQueue: ScanQueue by lazy { ScanQueue { lumioVault()?.scanRows } }

    /**
     * The one runner of scan jobs, shared by every screen, so a scan goes on when its screen closes. Four accounts scan at once: each account's two
     * chains are walked one request at a time, so a wallet of four accounts is limited by the servers' rate, not by one walk after another.
     */
    val scanRunner: ScanRunner by lazy { ScanRunner(scanQueue, parallelism = 4) { job, step -> scanJobOf(job, step) } }

    /** The public Electrum servers that read Bitcoin balances. One pool serves the session, so each server keeps one connection. */
    internal val electrum = ElectrumPool()

    /** The public Electrum pool that reads each Bitcoin network of [vault], or null where the owner has a server of their own (see [publicElectrumFor]). */
    internal fun publicElectrumOf(vault: LumioVault): (BtcNetwork) -> ElectrumPool? {
        val owned = serverOverrides(vault.configs()).keys
        return { network -> if (DebugDemoData.active) null else publicElectrumFor(electrum, network, owned) }
    }

    /**
     * True when the registry or the bundled default list names [contract] on [network]. Lumio knows such a token, so the spam heuristic and Home judge it
     * as they judge any coin. Any other token is unknown: the owner added it, or someone else sent it.
     */
    fun isKnownToken(network: NetworkId, contract: String): Boolean {
        val chainId = network.name.toLongOrNull() ?: return false
        return registry.token(chainId, contract) != null ||
            defaultTokens.any { it.chainId == chainId && it.contract.equals(contract, ignoreCase = true) }
    }

    /** The spam heuristic and the unverified-token test of [session]: the registry's tokens and the owner's own tokens are the known ones. */
    fun txSpam(session: VaultSession): TxSpam {
        val owned = CustomTokenStore.read(session)
        return TxSpam(
            isKnownToken = { network, contract -> isKnownToken(network, contract) },
            isCustomToken = { network, contract -> CustomTokenStore.holds(owned, network, contract) },
        )
    }

    /**
     * The transaction history of [vault]: the scheduler's provider reads, written to the vault's store. Its EVM reads follow the owner's [PreferRpcStore]
     * choice, and its native coins are the chains that the vault lists, the registry's and the owner's own.
     */
    fun txHistory(vault: LumioVault): TxHistory {
        val session = vault.session
        val chains = EvmCatalog.chains(registry, EvmSettingsStore.read(session))
        return TxHistory(
            scheduler = scheduler,
            store = vault.txs,
            spam = txSpam(session),
            nativeAsset = { net ->
                chains.firstOrNull { net.isEvm && it.chainId.toString() == net.name }
                    ?.let { TxAsset(contract = null, symbol = it.symbol, name = it.name, decimals = it.decimals) }
            },
            preferRpc = { PreferRpcStore.read(session) },
            clock = WallClock,
            pendingReads = evmPendingReads(vault, chains),
            dropNoticed = vault.evmDropNoticed,
            algorandLastValid = { hash -> (vault.attempts.attemptOf(hash)?.attempt?.slot as? AttemptSlot.Algorand)?.lastValid },
        )
    }

    /** The reads that settle the pending EVM rows of [vault] on [chains]: they go through the session's EVM reads, so an owner's RPC address is kept. */
    private fun evmPendingReads(vault: LumioVault, chains: List<EvmChain>): TxHistory.PendingReads = object : TxHistory.PendingReads {
        private val reads by lazy { evmReadsFor(vault.session) }

        private fun chainOf(net: NetworkId): EvmChain = chains.firstOrNull { evmNetwork(it) == net } ?: throw ProviderError.Unsupported()

        override suspend fun confirmedNonce(net: NetworkId, address: String): Long =
            reads.nonce(chainOf(net), address, pending = false, Priority.BACKGROUND)

        override suspend fun receipt(net: NetworkId, hash: String): EvmReceipt? = reads.receipt(chainOf(net), hash)

        override suspend fun transaction(net: NetworkId, hash: String): EvmTx? = reads.transaction(chainOf(net), hash)

        override suspend fun nonceOf(hash: String): Long? = (vault.attempts.attemptOf(hash)?.attempt?.slot as? AttemptSlot.Evm)?.nonce
    }

    private var database: LumioDatabase? = null

    /** The open vault's Lumio state, or null while the vault is locked. */
    fun lumioVault(): LumioVault? = vaultGate.sessionAttachment() as? LumioVault

    /**
     * The Bitcoin network of the side the owner chose, read from [session]. Only its scan jobs run, so testnet4 and mainnet never scan together.
     * Until a choice is stored, it is mainnet.
     */
    fun selectedBtcNetwork(session: VaultSession): BtcNetwork = NetworkModeStore.read(session).btcNetwork()

    /** The network id of [selectedBtcNetwork] for [session]. */
    fun selectedNetwork(session: VaultSession): NetworkId = selectedBtcNetwork(session).networkId()

    /**
     * Runs a pass over the pending scan jobs of the selected network, on the open vault's scan scope, so the pass goes on when the screen that
     * started it closes and ends when the vault locks. The returned job completes when the pass has finished, at once when no vault is open.
     */
    fun startScan(net: NetworkId): Job = lumioVault()?.scans?.launch {
        val started = System.nanoTime()
        val jobs = scanRunner.pass(net)
        // Debug builds only: one line per pass, read beside the request lines of the same tag.
        if (BuildConfig.DEBUG) Log.d(EsploraProtocol.LOG_TAG, "pass chain=${net.chain} jobs=$jobs ms=${elapsedMs(started)}")
    } ?: Job().apply { complete() }

    /** Runs [block] on the application's own scope, so it goes on when the screen that started it closes. */
    fun runInAppScope(block: suspend () -> Unit): Job = scope.launch { block() }

    /** The shred that the start of the app began, for tests to wait on. */
    internal var startupShred: Job? = null

    override fun onCreate() {
        super.onCreate()
        // The QR decoder runs in an isolated process that cannot open preferences or files; it needs none of the app's state.
        if (android.os.Process.isIsolated()) return
        logBackupExclusion()
        // A video that an interrupted recording left in the cache is plain, so it goes at the start, as in Lensly. A large one takes
        // seconds, so it goes in the background.
        val layout = VaultLayout.of(this)
        websiteData.deleteAtStart()
        deleteReleasedShareFolder(this)
        val captureTemps = clearCaptureTemps(cacheDir)
        startupShred = shredRecordingInBackground {
            layout.shredRecordingAtStartup()
            captureTemps.get()
        }
        // The chain registry parses its catalogs on the app scope, so no screen's first composition parses them on the main thread.
        runInAppScope { registry }
    }

    /** What the in-app browser keeps on this phone. */
    internal val websiteData: WebsiteData by lazy { WebsiteData.of(this) }

    /**
     * Makes the website data safe for a web view under [vault]: the data of another vault goes, and the marker of this one is written. It returns true,
     * and throws rather than let a web view open on data it could not check. It returns false when [vault] is no longer the open one: a lock can
     * come after the last key use, while the marker is written, and then no web view may open.
     */
    internal suspend fun openWebsiteData(vault: LumioVault): Boolean = purges.withLock {
        check(websiteData.deletePending()) { "Website data marked for deletion is still on disk." }
        websiteData.purge(vault.cache)
        websiteData.mark(vault.cache)
        if (lumioVault() !== vault) return@withLock false
        websiteData.webViewMade()
        true
    }

    /** Runs in every unlock by password before the vault opens. The website data counts as unchecked until [purgeGone] has run for that vault. */
    internal fun beforeVaultOpens(): Int = websiteData.markUnchecked()

    /** Opens Lumio's state for an unlocked vault, runs [purgeGone] for it, and resumes the scan jobs that an earlier session left pending. */
    private fun openVault(session: VaultSession): SessionAttachment? {
        val vault = LumioVault(
            session = session,
            database = database(),
            arrivalNotice = arrivalNotice,
            foreground = { ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) },
        )
        vault.wallets = WalletsBoard(this, vault)
        vault.portfolio = PortfolioBoard(this, vault)
        val warning = LenslyWarning(
            cache = vault.cache,
            keys = SafeVersionFile.TRUSTED_KEYS,
            now = WallClock::nowMs,
            wallets = { PairedWallets.list(session).map { it.lenslyPairing() } },
            fetch = { fetchBytes(http.noRedirects(), Request.Builder().url(lenslyListUrl).get().build(), SafeVersionFile.MAX_BYTES.toLong()) },
        )
        vault.lenslyWarning = warning
        vault.scans.launch { warning.open() }
        // Read now, so Settings is whole on its first frame.
        vault.scans.launch { vault.settingsFacts.refresh() }
        vault.scans.launch {
            purgeGone(vault)
            scanRunner.pass(selectedNetwork(session))
        }
        return vault
    }

    /**
     * The purge of an unlock whose session the gate does not keep: the cover gallery's, or one that a lock refused (see [VaultGate.release]).
     * A Duress Password unlock on those paths erases the real vault too, so its rows and receive code go as they do on the hidden area's (#3723).
     */
    internal suspend fun purgeUnkept(session: VaultSession) {
        // The vault that the gate still holds open may be the one that this unlock erased.
        lumioVault()?.receiveShares?.clear()
        // The Lumio state of the session, not the vault: its wipe zeroes the keys derived for the purge and never reaches Vault.wipe.
        val lumio = LumioVault(session, database())
        try {
            purgeGone(lumio)
        } finally {
            lumio.wipe()
        }
    }

    /** Runs one purge at a time, so two unlocks never purge the same rows together. */
    private val purges = Mutex()

    /**
     * Removes the rows that [vault]'s key cannot read, which is how the rows of a vault that a Duress Password unlock replaced go, and that
     * vault's website data. Every unlock runs it, kept by the gate or not.
     */
    private suspend fun purgeGone(vault: LumioVault) = purges.withLock {
        // Website data that no marker of this vault covers was written under another one.
        websiteData.purge(vault.cache)
        // The session has carried its mark since it opened, so a purge that runs late leaves the mark of a later unlock.
        websiteData.checked(vault.session.openMark)
        vault.cache.purgeUnreadable()
        ScanQueue { vault.scanRows }.purgeUnreadable()
        vault.attempts.purgeUnreadable()
        // Last, because it also empties the database log, which holds the rows that the purges before it deleted.
        vault.txs.purgeUnreadable()
        vault.store.retain(bitcoinRefs(vault.session).map { it.key }.toSet())
    }

    /** The scan of one job, with the open vault's accounts and last known balances. */
    private suspend fun scanJobOf(job: QueuedJob, step: suspend (Int) -> Unit) {
        val vault = lumioVault() ?: throw ProviderError.Fatal("Unlock Lumio to scan.")
        val started = System.nanoTime()
        scanJob(
            job = job,
            refs = bitcoinRefs(vault.session),
            scheduler = scheduler,
            store = vault.store,
            memo = vault.addressStats,
            nowMs = { System.currentTimeMillis() },
            step = step,
            electrumFor = publicElectrumOf(vault),
        )
        if (BuildConfig.DEBUG) Log.d(EsploraProtocol.LOG_TAG, "account done priority=${job.job.priority} ms=${elapsedMs(started)}")
    }

    private fun elapsedMs(since: Long): Long = (System.nanoTime() - since) / 1_000_000

    /** The database of the open vault. It is reopened when the vault's file has gone, as a wipe removes it. */
    @Synchronized
    private fun database(): LumioDatabase {
        val file = databaseFile()
        database?.takeIf { it.isOpen && file.isFile }?.let { return it }
        database?.close()
        return LumioDatabase.open(this, file).also { database = it }
    }

    private fun databaseFile(): File = lumioDatabaseFile(VaultLayout.of(this))

    /** Reset Lumio: closes the database (a failing close skips no erase), then erases every Lumio store on this phone, see [eraseLumioStores]. The next vault opens a new database. */
    suspend fun eraseLumio() {
        eraseLumioStores(lumioGate, databaseFile(), lockSettings, ::closeDatabase, websiteData::clear)
    }

    /** The vault erased itself after a wrong try or an unverifiable file, so its folder is gone, with the database in it. See [eraseAfterVaultErase]. */
    private fun onVaultErased() {
        eraseAfterVaultErase(vaultGate, ::closeDatabase, databaseFile(), lockSettings, entryGestureHolder, websiteData::clear)
    }

    @Synchronized
    private fun closeDatabase() {
        database?.close()
        database = null
    }
}
