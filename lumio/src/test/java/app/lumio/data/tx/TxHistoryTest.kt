package app.lumio.data.tx

import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lumio.btc.EsploraInput
import app.lumio.btc.EsploraParse
import app.lumio.btc.EsploraOutput
import app.lumio.btc.EsploraPrevout
import app.lumio.btc.EsploraTx
import app.lumio.data.ETH
import app.lumio.data.FakeClock
import app.lumio.data.FakeProvider
import app.lumio.data.config.Limits
import app.lumio.data.config.ProviderConfig
import app.lumio.data.db.LumioDatabase
import app.lumio.data.db.writeLumio110Database
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.provider.BlockHashAt
import app.lumio.data.provider.HeadBlock
import app.lumio.data.provider.Http
import app.lumio.data.provider.EvmReceipt
import app.lumio.data.provider.EvmTx
import app.lumio.data.provider.Kind
import app.lumio.data.provider.MAX_TX_PAGE
import app.lumio.data.provider.OpKey
import app.lumio.data.provider.Ops
import app.lumio.data.provider.EvmLog
import app.lumio.data.provider.Provider
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.Request
import app.lumio.data.provider.Trait
import app.lumio.data.provider.TxByHash
import app.lumio.data.provider.TxReceipt
import app.lumio.data.provider.explorer.ExplorerTx
import app.lumio.data.provider.explorer.explorerAnswer
import app.lumio.data.provider.explorer.explorerNormalTxs
import app.lumio.data.provider.explorer.explorerTokenTxs
import app.lumio.data.provider.explorer.normalRow
import app.lumio.data.provider.explorer.tokenRow
import app.lumio.data.sched.Scheduler
import java.io.File
import java.math.BigInteger
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The refresh of a history: the providers' answers are mapped, flagged by the spam heuristic against what the store already holds, and stored. The
 * providers are fakes that answer in the shapes of the explorers and of Esplora.
 */
@RunWith(RobolectricTestRunner::class)
class TxHistoryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val context get() = RuntimeEnvironment.getApplication()
    private lateinit var database: LumioDatabase
    private lateinit var store: TxStore
    private val clock = FakeClock(0L)

    private val me = "0x" + "ab".repeat(20)
    private val usdc = "0x" + "ee".repeat(20)
    private val listed = "0x" + "aa".repeat(20)
    private val friend = "0x1234" + "a".repeat(32) + "9f9f"
    private val lookalike = "0x1234" + "b".repeat(32) + "9f9f"
    private val hash1 = "0x" + "1a".repeat(32)
    private val hash2 = "0x" + "2b".repeat(32)
    private val native = TxAsset(null, "ETH", "Ether", 18)
    private val btc = NetworkId(Networks.BTC_MAINNET, testnet = false)
    private val btcAccount = "bc1qmyaccountaddress12345"

    @Before
    fun open() {
        database = LumioDatabase.open(context, File(tmp.root, "history.db"))
        val session = VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it * 5 + 1).toByte() })
        store = TxStore(database.txs(), TxKeys.from(session))
    }

    @After
    fun close() {
        database.close()
    }

    private fun scheduler(scope: CoroutineScope, vararg providers: Provider): Scheduler = Scheduler(
        providers = providers.toList(),
        configs = { emptyMap() },
        http = Http(OkHttpClient()),
        clock = clock,
        random = Random(7),
        scope = scope,
    )

    private fun history(scheduler: Scheduler, preferRpc: Boolean = false, pending: TxHistory.PendingReads? = null, noticed: MutableSet<String> = HashSet()) =
        TxHistory(
            scheduler = scheduler,
            store = store,
            spam = TxSpam(isKnownToken = { _, contract -> contract == listed }, isCustomToken = { _, _ -> false }),
            nativeAsset = { if (it.isEvm) native else null },
            preferRpc = { preferRpc },
            clock = clock,
            pendingReads = pending,
            dropNoticed = noticed,
        )

    /**
     * Chain reads with set answers: the account's confirmed nonce, each hash's receipt and transaction, and each hash's nonce from its attempt. A
     * transaction read of a hash in [failing] fails.
     */
    private class Reads(var confirmed: Long = 0L) : TxHistory.PendingReads {
        val receipts = HashMap<String, EvmReceipt>()
        val txs = HashMap<String, EvmTx>()
        val failing = HashSet<String>()
        val nonces = HashMap<String, Long>()

        override suspend fun confirmedNonce(net: NetworkId, address: String): Long = confirmed

        override suspend fun receipt(net: NetworkId, hash: String): EvmReceipt? = receipts[hash]

        override suspend fun transaction(net: NetworkId, hash: String): EvmTx? = if (hash in failing) throw ProviderError.Fatal("down") else txs[hash]

        override suspend fun nonceOf(hash: String): Long? = nonces[hash]
    }

    /** A pending row of a send from [me] with [hash], as a broadcast writes it. */
    private fun pendingSend(hash: String) = LumioTx(
        id = txIdOf(ETH, hash), network = ETH, account = me, hash = hash, timestampMs = 1L, asset = native, amount = BigInteger.ONE,
        direction = TxDirection.OUT, fee = null, counterparty = friend, status = TxStatus.PENDING, confirmations = 0L, inputData = null, memo = null,
    )

    private fun statusOf(hash: String): TxStatus? = runBlocking { store.tx(me, txIdOf(ETH, hash))?.status }

    @Test
    fun anEvmRefreshEndsAPendingRowByItsReceipt() = runBlocking {
        store.put(listOf(pendingSend(hash1), pendingSend(hash2)))
        val reads = Reads().apply {
            receipts[hash1] = EvmReceipt(success = true)
            receipts[hash2] = EvmReceipt(success = false)
            txs[hash1] = EvmTx(me, friend, BigInteger.ONE)
            txs[hash2] = EvmTx(me, friend, BigInteger.ONE)
        }
        // With Prefer RPC on, no explorer is read, so only the receipts can settle the rows.
        assertFailsWith<ProviderError.Unsupported> { history(scheduler(this), preferRpc = true, pending = reads).refresh(ETH, me) }

        assertEquals(TxStatus.CONFIRMED, statusOf(hash1))
        assertEquals(TxStatus.FAILED, statusOf(hash2))
    }

    @Test
    fun anEvmRefreshRemovesADroppedRowOnTheSecondRefreshThatFindsItDropped() = runBlocking {
        store.put(listOf(pendingSend(hash1), pendingSend(hash2)))
        val reads = Reads(confirmed = 6L).apply {
            nonces[hash1] = 5L
            nonces[hash2] = 6L
        }
        val noticed = HashSet<String>()
        val refresh = suspend { assertFailsWith<ProviderError.Unsupported> { history(scheduler(this), true, reads, noticed).refresh(ETH, me) } }

        refresh()
        assertEquals(TxStatus.PENDING, statusOf(hash1), "one check that finds it dropped is not enough")
        refresh()
        assertNull(statusOf(hash1))
        assertEquals(TxStatus.PENDING, statusOf(hash2), "its nonce is not used yet")
    }

    @Test
    fun aDroppedLookingRowThatIsSeenFreeAgainStartsItsCountOver() = runBlocking {
        store.put(listOf(pendingSend(hash1)))
        val reads = Reads(confirmed = 6L).apply { nonces[hash1] = 5L }
        val noticed = HashSet<String>()
        val refresh = suspend { assertFailsWith<ProviderError.Unsupported> { history(scheduler(this), true, reads, noticed).refresh(ETH, me) } }

        refresh()
        reads.confirmed = 5L
        refresh()
        reads.confirmed = 6L
        refresh()
        assertEquals(TxStatus.PENDING, statusOf(hash1))
    }

    /** #3678: a row whose time cannot be held in milliseconds is stored at the time Lumio read it, not at a time wrapped into the past. */
    @Test
    fun anEvmRowWhoseTimeCannotBeInMillisecondsIsStoredAtTheObservedTime() = runBlocking {
        clock.now = 1_700_000_000_000L
        val explorer = explorer()
        explorer.outcomes.add(listOf<ExplorerTx>(normal(hash1, friend, me).copy(timestampSec = Long.MAX_VALUE)))
        assertEquals(1, history(scheduler(this, explorer)).refresh(ETH, me))
        assertEquals(1_700_000_000_000L, store.page(TxQuery(accounts = setOf(me)), 0, 10).single().timestampMs)
    }

    /** #3677: a refresh reads at most 100 pages, and keeps the rows of the pages it read. A provider that always answers a full page is cut there. */
    @Test
    fun anEvmRefreshStopsAtThePageLimitAndKeepsTheRowsOfItsPages() = runBlocking {
        val explorer = explorer()
        val page = normals(0 until MAX_TX_PAGE)
        repeat(150) { explorer.outcomes.add(page) }
        assertEquals(100 * MAX_TX_PAGE, history(scheduler(this, explorer)).refresh(ETH, me))
        assertEquals(100, explorer.calls)
        assertEquals(MAX_TX_PAGE, store.count(TxQuery(accounts = setOf(me), includeSpam = true)))
    }

    /**
     * #3677: a refresh that runs past its deadline reads no further page. Each provider call moves the clock 60 s, so the ten-minute deadline is
     * reached after ten pages.
     */
    @Test
    fun anEvmRefreshStopsAtTheDeadlineAndKeepsTheRowsOfItsPages() = runBlocking {
        val explorer = explorer(now = { clock.now += 60_000L; clock.now })
        val page = normals(0 until MAX_TX_PAGE)
        repeat(20) { explorer.outcomes.add(page) }
        assertEquals(10 * MAX_TX_PAGE, history(scheduler(this, explorer)).refresh(ETH, me))
        assertEquals(10, explorer.calls)
    }

    private fun explorer(now: () -> Long = { 0L }) = FakeProvider("explorer", traits = setOf(Trait.KEYLESS), networks = setOf(ETH), ops = setOf(Ops.EVM_TX_HISTORY), now = now)

    private fun normal(hash: String, from: String, to: String) = ExplorerTx.Normal(
        hash = hash,
        timestampSec = 1_693_526_411L,
        from = from,
        to = to,
        confirmations = 1_000L,
        blockNumber = 18_000_000L,
        valueWei = BigInteger.TEN.pow(18),
        failed = false,
        gasUsed = BigInteger.valueOf(21_000L),
        gasPrice = BigInteger.valueOf(20_000_000_000L),
        input = "0x",
        createdContract = null,
    )

    private fun token(hash: String, from: String, to: String, amount: BigInteger) = ExplorerTx.Token(
        hash = hash,
        timestampSec = 1_693_526_411L,
        from = from,
        to = to,
        confirmations = 900L,
        blockNumber = 18_000_000L,
        contract = usdc,
        name = "USD Coin",
        symbol = "USDC",
        decimals = 6,
        amount = amount,
        ordinal = 0,
    )

    @Test
    fun anEvmHistoryIsStoredAndATransferOfAnUnlistedTokenFromALookalikeIsFlaggedAsSpam() = runBlocking {
        val explorer = explorer()
        explorer.outcomes.add(listOf<ExplorerTx>(normal(hash1, me, friend)))
        val history = history(scheduler(this, explorer))
        assertEquals(1, history.refresh(ETH, me))

        explorer.outcomes.add(listOf<ExplorerTx>(later(token(hash2, lookalike, me, BigInteger.ZERO))))
        assertEquals(1, history.refresh(ETH, me))

        assertEquals(listOf(hash1), store.page(TxQuery(accounts = setOf(me)), 0, 10).map { it.hash })
        assertEquals(2, store.count(TxQuery(accounts = setOf(me), includeSpam = true)))
    }

    /** #3655: the first read of a history lists the address and its lookalike together, with nothing stored yet. The lookalike is flagged all the same. */
    @Test
    fun aLookalikeThatTheFirstReadListsWithTheAddressItCopiesIsFlagged() = runBlocking {
        val explorer = explorer()
        explorer.outcomes.add(listOf(normal(hash1, friend, me), later(token(hash2, lookalike, me, BigInteger.valueOf(1_500_000L)))))
        assertEquals(2, history(scheduler(this, explorer)).refresh(ETH, me))

        assertEquals(listOf(hash1), store.page(TxQuery(accounts = setOf(me)), 0, 10).map { it.hash })
    }

    /**
     * #3655: a settled row stored without a flag, before the address it copies was stored (an earlier page, an earlier read or an earlier version of the
     * heuristic), is flagged by the next read, which lists neither row.
     */
    @Test
    fun aSettledLookalikeStoredWithoutAFlagIsFlaggedByTheNextRead() = runBlocking {
        val settled = { hash: String, from: String, at: Long ->
            pendingSend(hash).copy(
                direction = TxDirection.IN, counterparty = from, status = TxStatus.CONFIRMED, confirmations = 1_000L, timestampMs = at, blockNumber = at,
            )
        }
        store.put(listOf(settled(hash1, friend, 1L), settled(hash2, lookalike, 2L)))
        assertTrue(store.isSettled(me, txIdOf(ETH, hash2)))
        assertEquals(2, store.page(TxQuery(accounts = setOf(me)), 0, 10).size)

        val explorer = explorer()
        explorer.outcomes.add(emptyList<ExplorerTx>())
        history(scheduler(this, explorer)).refresh(ETH, me)

        assertEquals(listOf(hash1), store.page(TxQuery(accounts = setOf(me)), 0, 10).map { it.hash })
        assertTrue(store.tx(me, txIdOf(ETH, hash2))!!.spam)
    }

    /** [row] a minute and a block after the rows of [normal] and [token]. */
    private fun later(row: ExplorerTx.Token) = row.copy(timestampSec = row.timestampSec + 60L, blockNumber = row.blockNumber + 1L)

    /**
     * Lumio 1.1.0 stored one page of an account's history, so its store holds the first page only. The update drops those rows, and the refill that
     * follows must read every page of the history, not only the first one.
     */
    @Test
    fun aLumio110HistoryIsRefilledInFullAfterTheUpdate() = runBlocking {
        database.close()
        val upgraded = File(tmp.root, "lumio-data.db")
        writeLumio110Database(upgraded, account = ByteArray(32) { 2 }, rows = 150)
        database = LumioDatabase.open(context, upgraded)
        store = TxStore(database.txs(), TxKeys.from(VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it * 5 + 1).toByte() })))
        assertEquals(0, store.count(TxQuery(accounts = setOf(me), includeSpam = true)), "the update drops the 1.1.0 rows")

        val explorer = explorer()
        explorer.outcomes.add(normals(0 until MAX_TX_PAGE))
        explorer.outcomes.add(normals(MAX_TX_PAGE until 150))
        val history = history(scheduler(this, explorer))

        assertEquals(150, history.refresh(ETH, me))
        assertEquals(150, store.count(TxQuery(accounts = setOf(me), includeSpam = true)))
    }

    /**
     * An EVM RPC endpoint with set answers: each hash's receipt (none while the network has not included it), the head block, and the listed block at
     * its number, so a check of the block alone (#3062) would pass. Each read is recorded by its op.
     */
    private class Endpoint(var head: Long = 18_000_000L) : Provider {
        val receipts = HashMap<String, EvmReceipt>()
        val txs = HashMap<String, EvmTx>()
        var txFails = false
        val reads = ArrayList<String>()
        override val id = "rpc"
        override val kind = Kind.RPC
        override val traits = setOf(Trait.KEYLESS)

        override fun supports(net: NetworkId, op: OpKey, cfg: ProviderConfig): Boolean =
            net == ETH && op in setOf(Ops.EVM_RECEIPT, Ops.EVM_HEAD_BLOCK, Ops.EVM_BLOCK, Ops.EVM_TX)

        override fun defaultLimits(cfg: ProviderConfig): Limits = Limits(rps = 1_000.0, burst = 1_000, maxConcurrent = 100)

        @Suppress("UNCHECKED_CAST")
        override suspend fun <T> execute(req: Request<T>, cfg: ProviderConfig, http: Http): T {
            reads += req.op.key
            return when (req) {
                is TxReceipt -> receipts[req.hash]
                is TxByHash -> if (txFails) throw ProviderError.Fatal("down") else txs[req.hash]
                is HeadBlock -> head
                is BlockHashAt -> LISTED_BLOCK
                else -> throw ProviderError.Unsupported()
            } as T
        }
    }

    /** A receipt in block [hash] at [number], with [logs]. */
    private fun receipt(number: Long = 18_000_000L, hash: String = LISTED_BLOCK, logs: List<EvmLog> = emptyList(), success: Boolean = true) =
        EvmReceipt(success = success, feeWei = null, blockNumber = number, blockHash = hash, logs = logs)

    /** The transaction of the normal row that [explorerRows] lists, as the endpoint holds it: 1 ETH from [friend] to [me]. */
    private fun fromFriend(from: String = friend, to: String? = me, value: BigInteger = BigInteger.TEN.pow(18)) = EvmTx(from, to, value)

    /** The log of the token row that [explorerRows] lists: 1.5 USDC from [friend] to [me]. */
    private fun usdcLog(to: String = me, amount: Long = 1_500_000L, contract: String = usdc) = transferLog(contract, friend, to, BigInteger.valueOf(amount))

    /** A normal transaction from [friend] to [me] and a USDC transfer of the same pair, both in [LISTED_BLOCK] at 18,000,000 with 1,000 and 900 explorer confirmations. */
    private fun explorerRows(): List<ExplorerTx> = explorerNormalTxs(explorerAnswer("1", "OK", "[" + normalRow(hash1, friend, me) + "]")) +
        explorerTokenTxs(explorerAnswer("1", "OK", "[" + tokenRow(hash2, friend, me) + "]"))

    private fun storedRows(): List<LumioTx> = runBlocking { store.page(TxQuery(accounts = setOf(me), includeSpam = true), 0, 10) }

    /**
     * #3071: an explorer row that names a real block (the endpoint reports that block at its number) is still pending while the endpoint shows no
     * receipt of its transaction in that block: no receipt, a receipt in another block, or one at another number.
     */
    @Test
    fun anEvmExplorerRowWhoseTransactionIsNotInItsBlockStaysPending() = runBlocking {
        val explorer = explorer()
        val rpc = Endpoint(head = 18_000_100L)
        val history = history(scheduler(this, explorer, rpc))
        val elsewhere = listOf(
            emptyMap(),
            mapOf(hash1 to receipt(hash = "0x" + "22".repeat(32)), hash2 to receipt(hash = "0x" + "22".repeat(32), logs = listOf(usdcLog()))),
            mapOf(hash1 to receipt(number = 18_000_001L), hash2 to receipt(number = 18_000_001L, logs = listOf(usdcLog()))),
        )
        for (receipts in elsewhere) {
            rpc.receipts.clear()
            rpc.receipts.putAll(receipts)
            explorer.outcomes.add(explorerRows())
            history.refresh(ETH, me)
            assertEquals(listOf(TxStatus.PENDING, TxStatus.PENDING), storedRows().map { it.status }, "receipts: $receipts")
            assertEquals(listOf(0L, 0L), storedRows().map { it.confirmations })
        }
        assertTrue(Ops.EVM_HEAD_BLOCK.key !in rpc.reads, "no row was shown in its block, so the head was not read")
    }

    /**
     * #3071: a row whose receipt is in its block is confirmed, with the endpoint's depth (head block minus the receipt's block) as its confirmations,
     * never the explorer's count. It settles at 64, and a settled row is not read again. Each receipt and the head are read once per refresh.
     */
    @Test
    fun anEvmExplorerRowTakesItsDepthFromTheEndpointHeadAndSettlesAt64() = runBlocking {
        val explorer = explorer()
        val rpc = Endpoint(head = 18_000_063L)
        rpc.receipts[hash1] = receipt()
        rpc.txs[hash1] = fromFriend()
        rpc.receipts[hash2] = receipt(logs = listOf(usdcLog()))
        val history = history(scheduler(this, explorer, rpc))
        val ids = listOf(txIdOf(ETH, hash1), txIdOf(ETH, hash2, explorerRows()[1] as ExplorerTx.Token))

        // 63 blocks deep by the endpoint's head, though the explorer counts 1,000 and 900: confirmed, not settled.
        explorer.outcomes.add(explorerRows())
        history.refresh(ETH, me)
        assertEquals(listOf(TxStatus.CONFIRMED, TxStatus.CONFIRMED), storedRows().map { it.status })
        assertEquals(listOf(63L, 63L), storedRows().map { it.confirmations })
        assertEquals(listOf(false, false), ids.map { store.isSettled(me, it) })
        assertEquals(listOf(Ops.EVM_RECEIPT.key, Ops.EVM_TX.key, Ops.EVM_HEAD_BLOCK.key, Ops.EVM_RECEIPT.key), rpc.reads)

        // 64 deep: settled.
        rpc.head = 18_000_064L
        explorer.outcomes.add(explorerRows())
        history.refresh(ETH, me)
        assertEquals(listOf(64L, 64L), storedRows().map { it.confirmations })
        assertEquals(listOf(true, true), ids.map { store.isSettled(me, it) })

        // Settled rows are not read again.
        val reads = rpc.reads.size
        explorer.outcomes.add(explorerRows())
        history.refresh(ETH, me)
        assertEquals(reads, rpc.reads.size)
    }

    /** #3071: a reverted transaction's receipt in its block makes its row failed, whatever the explorer says. */
    @Test
    fun aReceiptThatSaysTheTransactionRevertedMakesItsRowFailed() = runBlocking {
        val explorer = explorer()
        val rpc = Endpoint(head = 18_000_064L)
        rpc.receipts[hash1] = receipt(success = false)
        rpc.txs[hash1] = fromFriend()
        explorer.outcomes.add(explorerNormalTxs(explorerAnswer("1", "OK", "[" + normalRow(hash1, friend, me) + "]")))
        history(scheduler(this, explorer, rpc)).refresh(ETH, me)
        assertEquals(TxStatus.FAILED, statusOf(hash1))
    }

    /**
     * #3071: a token transfer row is confirmed only when its transaction's receipt holds a log of that transfer: its contract, its parties and its
     * amount. A receipt in the right block without it leaves the row pending, and a second identical transfer needs a second log.
     */
    @Test
    fun aTokenRowIsConfirmedOnlyWhenAReceiptLogShowsItsTransfer() = runBlocking {
        val explorer = explorer()
        val rpc = Endpoint(head = 18_000_100L)
        rpc.receipts[hash1] = receipt()
        rpc.txs[hash1] = fromFriend()
        val history = history(scheduler(this, explorer, rpc))
        fun statuses(): Map<String, TxStatus> = storedRows().associate { (if (it.asset.contract == null) "normal" else "token") to it.status }

        val mismatches = listOf(
            emptyList(),
            listOf(usdcLog(amount = 1_499_999L)),
            listOf(usdcLog(contract = listed)),
            listOf(usdcLog(to = lookalike)),
            listOf(usdcLog().copy(topics = usdcLog().topics.take(1))),
        )
        for (logs in mismatches) {
            rpc.receipts[hash2] = receipt(logs = logs)
            explorer.outcomes.add(explorerRows())
            history.refresh(ETH, me)
            assertEquals(mapOf("normal" to TxStatus.CONFIRMED, "token" to TxStatus.PENDING), statuses(), "logs: $logs")
        }

        rpc.receipts[hash2] = receipt(logs = listOf(usdcLog(amount = 7L), usdcLog()))
        explorer.outcomes.add(explorerRows())
        history.refresh(ETH, me)
        assertEquals(TxStatus.CONFIRMED, statuses()["token"])

        // A second identical transfer of the transaction (ordinal 1) needs a second matching log.
        val second = (explorerRows()[1] as ExplorerTx.Token).copy(ordinal = 1)
        explorer.outcomes.add(listOf(second))
        history.refresh(ETH, me)
        assertEquals(TxStatus.PENDING, store.tx(me, txIdOf(ETH, hash2, second))?.status)
        rpc.receipts[hash2] = receipt(logs = listOf(usdcLog(), usdcLog()))
        explorer.outcomes.add(listOf(second))
        history.refresh(ETH, me)
        assertEquals(TxStatus.CONFIRMED, store.tx(me, txIdOf(ETH, hash2, second))?.status)
    }

    /**
     * #3062: an explorer row whose block was not checked is pending, so the refresh's receipt reads end it. A receipt's fee is the sender's: a received
     * transaction and a token transfer keep no fee, as the explorer maps them (with Prefer RPC on, no explorer read writes them again). #3071: the token
     * transfer row is ended only by a receipt that holds a log of the transfer.
     */
    @Test
    fun aReceiptThatEndsAReceivedExplorerRowGivesItNoFee() = runBlocking {
        val explorer = explorer()
        explorer.outcomes.add(explorerRows())
        history(scheduler(this, explorer, Endpoint())).refresh(ETH, me)
        assertEquals(listOf(TxStatus.PENDING, TxStatus.PENDING), storedRows().map { it.status })

        val reads = Reads().apply {
            receipts[hash1] = EvmReceipt(success = true, feeWei = BigInteger.valueOf(420_000_000_000_000L), blockNumber = 18_000_000L)
            receipts[hash2] = EvmReceipt(success = true, feeWei = BigInteger.valueOf(50_000L), blockNumber = 18_000_000L)
            txs[hash1] = fromFriend()
        }
        assertFailsWith<ProviderError.Unsupported> { history(scheduler(this), preferRpc = true, pending = reads).refresh(ETH, me) }
        val tokenRow = storedRows().single { it.asset.contract != null }
        assertEquals(TxStatus.PENDING, tokenRow.status, "the receipt holds no log of the transfer")

        reads.receipts[hash2] = reads.receipts.getValue(hash2).copy(logs = listOf(usdcLog()))
        assertFailsWith<ProviderError.Unsupported> { history(scheduler(this), preferRpc = true, pending = reads).refresh(ETH, me) }
        assertEquals(listOf(TxStatus.CONFIRMED, TxStatus.CONFIRMED), storedRows().map { it.status })
        assertEquals(listOf<BigInteger?>(null, null), storedRows().map { it.fee }, "the account paid no fee for either row")
    }

    /**
     * #3071 review: two identical transfers of one transaction (ordinals 0 and 1) need two logs, on the settle path as on the refresh. A receipt with one
     * log of the transfer ends only the row of ordinal 0; the row of ordinal 1 stays pending.
     */
    @Test
    fun aReceiptWithOneTransferLogEndsOnlyTheFirstOfTwoIdenticalTransferRows() = runBlocking {
        val explorer = explorer()
        explorer.outcomes.add(explorerTokenTxs(explorerAnswer("1", "OK", "[" + tokenRow(hash2, friend, me) + "," + tokenRow(hash2, friend, me) + "]")))
        history(scheduler(this, explorer, Endpoint())).refresh(ETH, me)
        assertEquals(listOf(TxStatus.PENDING, TxStatus.PENDING), storedRows().map { it.status })

        val reads = Reads().apply { receipts[hash2] = EvmReceipt(success = true, blockNumber = 18_000_000L, logs = listOf(usdcLog())) }
        assertFailsWith<ProviderError.Unsupported> { history(scheduler(this), preferRpc = true, pending = reads).refresh(ETH, me) }
        assertEquals(
            mapOf("0" to TxStatus.CONFIRMED, "1" to TxStatus.PENDING),
            storedRows().associate { it.id.substringAfterLast(':') to it.status },
        )
    }

    /**
     * #3108: a normal row whose receipt is in its block is confirmed only when the endpoint's transaction of its hash has the row's sender, recipient
     * and value. No transaction, another recipient, another sender or another value leaves it pending; and a contract creation needs the receipt's
     * contract to be the row's.
     */
    @Test
    fun aNormalRowIsConfirmedOnlyWhenTheEndpointsTransactionHasItsPartiesAndValue() = runBlocking {
        val explorer = explorer()
        val rpc = Endpoint(head = 18_000_100L)
        rpc.receipts[hash1] = receipt()
        val history = history(scheduler(this, explorer, rpc))
        val row = explorerNormalTxs(explorerAnswer("1", "OK", "[" + normalRow(hash1, friend, me) + "]"))
        val mismatches = listOf(null, fromFriend(to = lookalike), fromFriend(to = null), fromFriend(from = lookalike), fromFriend(value = BigInteger.TEN.pow(18) - BigInteger.ONE))
        for (tx in mismatches) {
            rpc.txs.clear()
            if (tx != null) rpc.txs[hash1] = tx
            explorer.outcomes.add(row)
            history.refresh(ETH, me)
            assertEquals(TxStatus.PENDING, statusOf(hash1), "tx: $tx")
            assertEquals(0L, store.tx(me, txIdOf(ETH, hash1))?.confirmations)
        }

        rpc.txs[hash1] = fromFriend(from = friend.uppercase().replace("0X", "0x"))
        explorer.outcomes.add(row)
        history.refresh(ETH, me)
        assertEquals(TxStatus.CONFIRMED, statusOf(hash1))
        assertEquals(100L, store.tx(me, txIdOf(ETH, hash1))?.confirmations)

        // A creation row that names no contract is not shown by a receipt that names none either: no contract is no match.
        rpc.txs[hash2] = EvmTx(me, null, BigInteger.ZERO)
        rpc.receipts[hash2] = receipt()
        explorer.outcomes.add(explorerNormalTxs(explorerAnswer("1", "OK", "[" + normalRow(hash2, me, "", value = "0") + "]")))
        history.refresh(ETH, me)
        assertEquals(TxStatus.PENDING, statusOf(hash2), "a creation that names no contract")

        // A contract creation has no recipient: the receipt's contract must be the one the row names.
        val created = "0x" + "c0".repeat(20)
        val creation = explorerNormalTxs(explorerAnswer("1", "OK", "[" + normalRow(hash2, me, "", value = "0", contractAddress = created) + "]"))
        rpc.txs[hash2] = EvmTx(me, null, BigInteger.ZERO)
        rpc.receipts[hash2] = receipt().copy(contractAddress = "0x" + "c1".repeat(20))
        explorer.outcomes.add(creation)
        history.refresh(ETH, me)
        assertEquals(TxStatus.PENDING, statusOf(hash2))
        rpc.receipts[hash2] = receipt().copy(contractAddress = created)
        explorer.outcomes.add(creation)
        history.refresh(ETH, me)
        assertEquals(TxStatus.CONFIRMED, statusOf(hash2))
    }

    /** #3108: a failed read of the transaction leaves a normal row pending, though its receipt is in its block. */
    @Test
    fun aNormalRowWhoseTransactionReadFailsStaysPending() = runBlocking {
        val explorer = explorer()
        val rpc = Endpoint(head = 18_000_100L)
        rpc.receipts[hash1] = receipt()
        rpc.txs[hash1] = fromFriend()
        rpc.txFails = true
        explorer.outcomes.add(explorerNormalTxs(explorerAnswer("1", "OK", "[" + normalRow(hash1, friend, me) + "]")))
        history(scheduler(this, explorer, rpc)).refresh(ETH, me)
        assertEquals(TxStatus.PENDING, statusOf(hash1))
        assertTrue(Ops.EVM_TX.key in rpc.reads)
    }

    /**
     * #3108: the refresh's receipt reads end a pending normal row only when the endpoint's transaction has the row's sender, recipient and value, so a
     * row that the explorer check left pending is not confirmed by its receipt alone. A failed transaction read leaves it pending too.
     */
    @Test
    fun aPendingNormalRowIsEndedOnlyWhenTheEndpointsTransactionHasItsPartiesAndValue() = runBlocking {
        val explorer = explorer()
        explorer.outcomes.add(explorerNormalTxs(explorerAnswer("1", "OK", "[" + normalRow(hash1, friend, me) + "]")))
        history(scheduler(this, explorer, Endpoint())).refresh(ETH, me)
        assertEquals(TxStatus.PENDING, statusOf(hash1))

        val reads = Reads().apply { receipts[hash1] = EvmReceipt(success = true, blockNumber = 18_000_000L) }
        val settle = suspend { assertFailsWith<ProviderError.Unsupported> { history(scheduler(this), preferRpc = true, pending = reads).refresh(ETH, me) } }
        for (tx in listOf(null, fromFriend(to = lookalike), fromFriend(from = lookalike), fromFriend(value = BigInteger.ONE))) {
            reads.txs.clear()
            if (tx != null) reads.txs[hash1] = tx
            settle()
            assertEquals(TxStatus.PENDING, statusOf(hash1), "tx: $tx")
        }
        reads.txs[hash1] = fromFriend()
        reads.failing += hash1
        settle()
        assertEquals(TxStatus.PENDING, statusOf(hash1), "the read failed")

        reads.failing.clear()
        settle()
        assertEquals(TxStatus.CONFIRMED, statusOf(hash1))

        // A creation row that names no contract has no recipient to compare, so its receipt and transaction leave it pending too.
        explorer.outcomes.add(explorerNormalTxs(explorerAnswer("1", "OK", "[" + normalRow(hash2, me, "", value = "0") + "]")))
        history(scheduler(this, explorer, Endpoint())).refresh(ETH, me)
        assertEquals(TxStatus.PENDING, statusOf(hash2))
        reads.receipts[hash2] = EvmReceipt(success = true, blockNumber = 18_000_000L)
        reads.txs[hash2] = EvmTx(me, null, BigInteger.ZERO)
        settle()
        assertEquals(TxStatus.PENDING, statusOf(hash2), "a creation that names no contract")
    }

    /** One normal transaction of [me] to [friend] for each index in [range], with a hash that is distinct for each index. */
    private fun normals(range: IntRange): List<ExplorerTx> = range.map { normal("0x" + "%064x".format(it), me, friend) }

    @Test
    fun withPreferRpcOnNoExplorerIsAskedAndTheHistoryIsRefused() = runBlocking {
        val explorer = explorer()

        assertFailsWith<ProviderError.Unsupported> { history(scheduler(this, explorer), preferRpc = true).refresh(ETH, me) }
        assertEquals(0, explorer.calls)
    }

    @Test
    fun aBitcoinRefreshDropsThePendingRowsTheListNoLongerHas() = runBlocking {
        val esplora = FakeProvider("esplora", traits = setOf(Trait.KEYLESS), networks = setOf(btc), ops = setOf(Ops.BTC_ADDRESS_TXS, Ops.BTC_TIP_HEIGHT))
        val pending = esploraTx("aa", blockHeight = null, blockTimeSec = null)
        val confirmed = esploraTx("cc", blockHeight = 799_990L, blockTimeSec = 1_699_999_000L)
        esplora.outcomes.add(800_000L)
        esplora.outcomes.add(listOf(pending, confirmed))
        esplora.outcomes.add(800_000L)
        esplora.outcomes.add(listOf(confirmed))
        val history = history(scheduler(this, esplora))

        assertEquals(2, history.refresh(btc, btcAccount))
        assertEquals(1, history.refresh(btc, btcAccount))

        assertEquals(listOf("cc".repeat(32)), store.page(TxQuery(accounts = setOf(btcAccount)), 0, 10).map { it.hash })
    }

    /**
     * #2931: a transaction the address list shows in a block is confirmed only once the provider reports that block at its height. Until then it is
     * pending, so it is not stored as settled, and a later list that shows it unconfirmed is kept.
     */
    @Test
    fun aBitcoinRowIsConfirmedOnlyOnceItsBlockIsReportedAtItsHeight() = runBlocking {
        val esplora = FakeProvider("esplora", traits = setOf(Trait.KEYLESS), networks = setOf(btc), ops = setOf(Ops.BTC_ADDRESS_TXS, Ops.BTC_TIP_HEIGHT, Ops.BTC_BLOCK))
        val listedBlock = "1b".repeat(32)
        val id = txIdOf(btc, "ff".repeat(32))
        fun stored(): LumioTx? = runBlocking { store.tx(btcAccount, id) }
        val history = history(scheduler(this, esplora))

        // Six confirmations by the listed height, but the provider reports another block at that height.
        esplora.outcomes.addAll(listOf(800_005L, listedTx("ff", height = 800_000L, hash = listedBlock), "2c".repeat(32)))
        history.refresh(btc, btcAccount)
        assertEquals(TxStatus.PENDING, stored()?.status)
        assertEquals(0L, stored()?.confirmations)

        // The server now lists it unconfirmed: the stored row follows.
        esplora.outcomes.addAll(listOf(800_005L, listedTx("ff", height = null, hash = null)))
        history.refresh(btc, btcAccount)
        assertEquals(TxStatus.PENDING, stored()?.status)

        // The provider reports the listed block at its height: confirmed, with six confirmations.
        esplora.outcomes.addAll(listOf(800_005L, listedTx("ff", height = 800_000L, hash = listedBlock), listedBlock.uppercase()))
        history.refresh(btc, btcAccount)
        assertEquals(TxStatus.CONFIRMED, stored()?.status)
        assertEquals(6L, stored()?.confirmations)

        // The row is now settled, so its block is not read again: the refresh asks only the tip and the list.
        val calls = esplora.calls
        esplora.outcomes.addAll(listOf(800_006L, listedTx("ff", height = 800_000L, hash = listedBlock)))
        history.refresh(btc, btcAccount)
        assertEquals(calls + 2, esplora.calls)
        assertEquals(TxStatus.CONFIRMED, stored()?.status)
    }

    /** The address list as an Esplora server answers it: one transaction to the account, in block [hash] at [height], or unconfirmed. */
    private fun listedTx(name: String, height: Long?, hash: String?): List<EsploraTx> {
        val status = if (height == null) """{"confirmed":false}""" else """{"confirmed":true,"block_height":$height,"block_hash":"$hash","block_time":1699999000}"""
        return EsploraParse.txs("""[{"txid":"${name.repeat(32)}","vin":[],"vout":[{"scriptpubkey_address":"$btcAccount","value":40000}],"status":$status}]""")
    }

    @Test
    fun aBitcoinScanStoresTheTransactionsItReadForTheAddress() = runBlocking {
        val history = history(scheduler(this))
        val spent = esploraTx("dd", blockHeight = 799_990L, blockTimeSec = 1_699_999_000L)

        assertEquals(1, history.storeBitcoin(btc, btcAccount, listOf(spent), tipHeight = 800_000L))

        assertEquals(listOf("dd".repeat(32)), store.page(TxQuery(accounts = setOf(btcAccount)), 0, 10).map { it.hash })
    }

    @Test
    fun theTransactionOfAStoredRowIsReadBackByItsIdAndAccount() = runBlocking {
        val history = history(scheduler(this))
        val spent = esploraTx("ee", blockHeight = 799_990L, blockTimeSec = 1_699_999_000L)
        history.storeBitcoin(btc, btcAccount, listOf(spent), tipHeight = 800_000L)
        val stored = store.page(TxQuery(accounts = setOf(btcAccount)), 0, 10).single()

        assertEquals(stored, store.tx(btcAccount, stored.id))
        assertNull(store.tx("bc1qsomeoneelse", stored.id))
    }

    private fun esploraTx(name: String, blockHeight: Long?, blockTimeSec: Long?) = EsploraTx(
        txid = name.repeat(32),
        inputs = listOf(EsploraInput(EsploraPrevout("bc1qother", 50_000L))),
        outputs = listOf(EsploraOutput(btcAccount, 40_000L)),
        blockHeight = blockHeight,
        blockTimeSec = blockTimeSec,
    )

    private companion object {
        /** The block that the explorer fixtures name, at 18,000,000. */
        val LISTED_BLOCK = "0x" + "11".repeat(32)
    }
}
