package app.lumio

import app.lensly.app.SessionAttachment
import app.lensly.core.vault.VaultSession
import app.lensly.core.vault.VaultSessionClosed
import app.lumio.btc.AddressStatsCache
import app.lumio.btc.BtcStore
import app.lumio.btc.BtcUsedIndexes
import app.lumio.data.Clock
import app.lumio.data.WallClock
import app.lumio.data.cache.Cache
import app.lumio.data.cache.CacheKeys
import app.lumio.data.config.DisplaySettings
import app.lumio.data.config.DisplaySettingsStore
import app.lumio.data.config.PreferRpcStore
import app.lumio.data.config.ProviderConfig
import app.lumio.data.config.ProviderConfigStore
import app.lumio.data.config.TransactionSettings
import app.lumio.data.config.TransactionSettingsStore
import app.lumio.data.db.LumioDatabase
import app.lumio.data.scan.ScanRows
import app.lumio.data.tx.TxAttemptStore
import app.lumio.data.tx.TxKeys
import app.lumio.data.tx.TxStore
import app.lumio.pair.FirstSyncImports
import app.lumio.pair.PairedWallets
import app.lumio.portfolio.ActivityPage
import app.lumio.portfolio.PortfolioBoard
import app.lumio.approvals.RevokeWatches
import app.lumio.market.positions.PositionAccount
import app.lumio.market.positions.PositionBoard
import app.lumio.market.positions.PositionReader
import app.lumio.portfolio.ChainFamily
import app.lumio.send.ArrivalNotice
import app.lumio.send.NoArrivalNotice
import app.lumio.send.SendArrivals
import app.lumio.ui.receive.ReceiveShares
import app.lumio.update.LenslyWarning
import app.lumio.wallets.WalletsBoard
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * What Lumio keeps for one open vault: the cache, the scan job rows, the last known balances and the provider settings. Every key in it comes
 * from [session], so when the vault locks, [app.lensly.app.VaultGate] drops this object and nothing it holds can be read. [wipe] zeroes the keys
 * derived from [session] (#3660), as closing the session zeroes the Vault Key.
 */
class LumioVault(
    val session: VaultSession,
    database: LumioDatabase,
    clock: Clock = WallClock,
    arrivalNotice: ArrivalNotice = NoArrivalNotice,
    foreground: () -> Boolean = { true },
) : SessionAttachment {
    /** The keys of [cache], derived from [session]. [wipe] zeroes them. */
    private val cacheKeys = CacheKeys.from(session)

    /** The keys of [txs], [attempts] and the comment export, derived from [session]. [wipe] zeroes them. */
    internal val txKeys = TxKeys.from(session)

    /** The cache of chain data. Its entries are sealed under keys derived from [session]. */
    val cache: Cache = Cache(database.kv(), cacheKeys, clock)

    private var positions: Pair<Map<ChainFamily, List<PositionAccount>>, PositionBoard>? = null

    /**
     * The position board of [accounts], kept while the same accounts are shown, so that a read that fails later still has the earlier figures. Memory
     * only, and it goes with the vault.
     */
    @Synchronized
    fun positionBoard(accounts: Map<ChainFamily, List<PositionAccount>>, readers: List<PositionReader>): PositionBoard =
        positions?.takeIf { it.first == accounts }?.second ?: PositionBoard(readers).also { positions = accounts to it }

    /** The rows of the scan queue, sealed under a key derived from [session]. */
    val scanRows: ScanRows = ScanRows(database.scanJobs(), session.deriveKey(SCAN_JOB_PURPOSE))

    /** The transaction history of this vault: its rows, their search index and the comments, under keys derived from [session]. */
    val txs: TxStore = TxStore(database.txs(), txKeys)

    /** The broadcast attempts of each send, sealed under keys derived from [session]. */
    val attempts: TxAttemptStore = TxAttemptStore(database.attempts(), txKeys)

    /** The receive codes shared from this vault. Memory only, and [wipe] closes them, so no code outlives a lock. */
    internal val receiveShares = ReceiveShares()

    /** The address readings that this session's scans, transaction feed and sends have taken. Memory only, and it goes with the vault. */
    val addressStats = AddressStatsCache()

    /** The highest used index of each paired Bitcoin account, read as the vault opens. [store] raises it as the scans find more. */
    internal val usedIndexes = BtcUsedIndexes(session)

    /** The last known balances, read from the cache. */
    val store: BtcStore = BtcStore(cache, usedIndexes)

    @Volatile
    private var providerConfigs: Map<String, ProviderConfig> = ProviderConfigStore(session).load()

    /** The provider settings of this vault, as they were last saved or read. */
    fun configs(): Map<String, ProviderConfig> = providerConfigs

    /** Saves [configs] in place of the earlier settings. @throws IllegalStateException when the vault has closed. */
    @Synchronized
    fun saveConfigs(configs: Map<String, ProviderConfig>) {
        ProviderConfigStore(session).save(configs)
        providerConfigs = configs
    }

    /**
     * Saves the settings that [change] makes of the current ones, in one write. The settings screen changes the enable switch, the priorities and the
     * API key through it. An API key is kept in the settings record with the rest, which the vault seals.
     */
    @Synchronized
    fun updateConfigs(change: (Map<String, ProviderConfig>) -> Map<String, ProviderConfig>) {
        saveConfigs(change(providerConfigs))
    }

    @Volatile
    private var preferRpcChoice: Boolean = PreferRpcStore.read(session)

    /** The owner's "Prefer RPC over Explorers" choice, as it was last saved or read. It can be read after the vault has closed. */
    fun preferRpc(): Boolean = preferRpcChoice

    /** Saves the "Prefer RPC over Explorers" choice. @throws IllegalStateException when the vault has closed. */
    @Synchronized
    fun savePreferRpc(on: Boolean) {
        PreferRpcStore.write(session, on)
        preferRpcChoice = on
    }

    private val displayState = MutableStateFlow(DisplaySettingsStore.read(session))

    /** The display settings of this vault, as they were last saved or read. Home collects it, and the settings screen changes it. */
    val display: StateFlow<DisplaySettings> = displayState.asStateFlow()

    /**
     * Saves the display settings that [change] makes of the current ones, in one write, and then publishes them to [display]. A write that fails
     * throws, and [display] keeps the settings it had.
     */
    @Synchronized
    fun updateDisplay(change: (DisplaySettings) -> DisplaySettings) {
        val next = change(displayState.value)
        DisplaySettingsStore.write(session, next)
        displayState.value = next
    }

    private val transactionState = MutableStateFlow(TransactionSettingsStore.read(session))

    /** The transaction settings of this vault, as they were last saved or read. Activity and the send flow collect it, and the settings screen changes it. */
    val transactions: StateFlow<TransactionSettings> = transactionState.asStateFlow()

    /**
     * Saves the transaction settings that [change] makes of the current ones, in one write, and then publishes them to [transactions]. A write that fails
     * throws, and [transactions] keeps the settings it had.
     */
    @Synchronized
    fun updateTransactions(change: (TransactionSettings) -> TransactionSettings) {
        val next = change(transactionState.value)
        TransactionSettingsStore.write(session, next)
        transactionState.value = next
    }

    /** The balances that the wallet screens of this vault share. [LumioApp] sets it as the vault opens, and [wipe] closes it when the vault locks. */
    internal var wallets: WalletsBoard? = null

    /** The balances and the activity of the Portfolio tab. [LumioApp] sets it with [wallets], and [wipe] closes it with them. */
    internal var portfolio: PortfolioBoard? = null

    /** The out-of-date Lensly warning. [LumioApp] sets it with [wallets]. */
    internal var lenslyWarning: LenslyWarning? = null

    /** The coin activity page read ahead of a push to the Asset page, see [CoinActivityPreload]. It belongs to this vault, so [wipe] drops it. */
    @Volatile
    internal var keptCoinActivity: Pair<CoinActivityKey, ActivityPage>? = null

    /**
     * The scope of the work that reads or writes through this vault: scan passes, the first sync, the coin activity preload and the arrival watches. Such work uses keys
     * derived from [session], and closing the session zeroes only the Vault Key, so [wipe] cancels this scope and zeroes those keys: a locked vault holds nothing that is still running.
     *
     * A lock does not wait for this work. Work that was blocked outside a suspension point when the scope was cancelled can reach [session] after it closed, and
     * then fails with [VaultSessionClosed]: once the scope is cancelled, that failure ends the work quietly, as a cancellation. Every other failure, and a
     * closed-session failure while the scope is still active, goes to the thread's uncaught-exception handler.
     */
    internal val scans: CoroutineScope = SupervisorJob().let { job ->
        CoroutineScope(
            job + Dispatchers.Default + CoroutineExceptionHandler { _, failure ->
                if (failure is VaultSessionClosed && !job.isActive) return@CoroutineExceptionHandler
                val thread = Thread.currentThread()
                thread.uncaughtExceptionHandler?.uncaughtException(thread, failure)
            },
        )
    }

    /**
     * The sent transactions this vault watches. They poll on [scans] and read through this vault, so a watch ends with the vault and never reads through
     * the next one that opens. An arrival notice that falls due while the vault is locked is given up, and the activity list shows the status on unlock.
     */
    internal val arrivals = SendArrivals(scans, arrivalNotice, foreground)

    /** The revokes of token approvals sent from this vault (#2762 T6), followed by [arrivals]' watches and dropped with them when it locks. */
    internal val revokes = RevokeWatches(arrivals)

    /** The pending EVM rows that a history refresh found dropped once ([app.lumio.data.tx.TxHistory]); a second refresh that finds one so removes it. */
    internal val evmDropNoticed: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())

    /**
     * Cancels [scans], drops what this vault keeps and zeroes the keys derived from [session], even when a drop fails. A use of a key after this
     * throws [VaultSessionClosed]. [app.lensly.app.VaultHolder] calls it while [session] is still open, then closes the session.
     */
    override fun wipe() {
        receiveShares.close()
        try {
            scans.cancel()
            arrivals.clear()
            revokes.clear()
            keptCoinActivity = null
            wallets?.close()
            wallets = null
            portfolio?.close()
            portfolio = null
            lenslyWarning = null
            PairedWallets.forget(session)
        } finally {
            cacheKeys.wipe()
            txKeys.wipe()
            scanRows.key.wipe()
        }
    }

    /** The facts the Settings list shows, read when the vault opens and again when the list is shown. */
    internal val settingsFacts = SettingsFactsHolder(this)

    /** The imports whose first sync this vault has started, so returning to an import reattaches to its run. */
    internal val firstSyncs = FirstSyncImports()

    private companion object {
        const val SCAN_JOB_PURPOSE = "lumio-scan-job-v1"
    }
}
