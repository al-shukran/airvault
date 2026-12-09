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
import app.lumio.data.db.LumioDatabase
import app.lumio.data.db.writeLumio110Database
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.provider.Http
import app.lumio.data.provider.EvmReceipt
import app.lumio.data.provider.Kind
import app.lumio.data.provider.MAX_TX_PAGE
import app.lumio.data.provider.OpKey
import app.lumio.data.provider.Ops
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.Trait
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
import kotlin.test.assertNull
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

    private fun scheduler(scope: CoroutineScope, vararg providers: FakeProvider): Scheduler = Scheduler(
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

    /** Chain reads with set answers: the account's confirmed nonce, each hash's receipt, and each hash's nonce from its attempt. */
    private class Reads(var confirmed: Long = 0L) : TxHistory.PendingReads {
        val receipts = HashMap<String, EvmReceipt>()
        val nonces = HashMap<String, Long>()

        override suspend fun confirmedNonce(net: NetworkId, address: String): Long = confirmed

        override suspend fun receipt(net: NetworkId, hash: String): EvmReceipt? = receipts[hash]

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

    private fun explorer() = FakeProvider("explorer", traits = setOf(Trait.KEYLESS), networks = setOf(ETH), ops = setOf(Ops.EVM_TX_HISTORY))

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

        explorer.outcomes.add(listOf<ExplorerTx>(token(hash2, lookalike, me, BigInteger.ZERO)))
        assertEquals(1, history.refresh(ETH, me))

        assertEquals(listOf(hash1), store.page(TxQuery(accounts = setOf(me)), 0, 10).map { it.hash })
        assertEquals(2, store.count(TxQuery(accounts = setOf(me), includeSpam = true)))
    }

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
     * #3062: an explorer row is confirmed and settled only once the network's RPC endpoint reports the block the row names at its number. Until then it
     * is pending with no confirmations, so it is not stored as settled. Each block is read once per refresh, and a settled row is not read again.
     */
    @Test
    fun anEvmExplorerRowIsConfirmedOnlyOnceItsBlockIsReportedAtItsNumber() = runBlocking {
        val explorer = explorer()
        // The op key by its text, so this test also compiles where the EVM block op is not named yet.
        val rpc = FakeProvider("rpc", kind = Kind.RPC, networks = setOf(ETH), ops = setOf(OpKey("evm.block")))
        val rows = explorerNormalTxs(explorerAnswer("1", "OK", "[" + normalRow(hash1, friend, me) + "]")) +
            explorerTokenTxs(explorerAnswer("1", "OK", "[" + tokenRow(hash2, friend, me) + "]"))
        val history = history(scheduler(this, explorer, rpc))
        fun stored(): List<LumioTx> = runBlocking { store.page(TxQuery(accounts = setOf(me), includeSpam = true), 0, 10) }

        // 1,000 confirmations by the explorer's count, but the endpoint reports another block at that number.
        explorer.outcomes.add(rows)
        rpc.outcomes.add("0x" + "22".repeat(32))
        history.refresh(ETH, me)
        assertEquals(listOf(TxStatus.PENDING, TxStatus.PENDING), stored().map { it.status })
        assertEquals(listOf(0L, 0L), stored().map { it.confirmations })
        assertEquals(1, rpc.calls, "both rows name one block, which is read once")

        // The endpoint reports the listed block at its number: confirmed, with the explorer's confirmations.
        explorer.outcomes.add(rows)
        rpc.outcomes.add("0x" + "11".repeat(32))
        history.refresh(ETH, me)
        assertEquals(listOf(TxStatus.CONFIRMED, TxStatus.CONFIRMED), stored().map { it.status })
        assertEquals(setOf(1_000L, 900L), stored().map { it.confirmations }.toSet())

        // Both rows are now settled, so the block is not read again.
        explorer.outcomes.add(rows)
        history.refresh(ETH, me)
        assertEquals(2, rpc.calls)
    }

    /**
     * #3062: an explorer row whose block was not checked is pending, so the refresh's receipt reads end it. A receipt's fee is the sender's: a received
     * transaction and a token transfer keep no fee, as the explorer maps them (with Prefer RPC on, no explorer read writes them again).
     */
    @Test
    fun aReceiptThatEndsAReceivedExplorerRowGivesItNoFee() = runBlocking {
        val explorer = explorer()
        val rpc = FakeProvider("rpc", kind = Kind.RPC, networks = setOf(ETH), ops = setOf(OpKey("evm.block")))
        explorer.outcomes.add(
            explorerNormalTxs(explorerAnswer("1", "OK", "[" + normalRow(hash1, friend, me) + "]")) +
                explorerTokenTxs(explorerAnswer("1", "OK", "[" + tokenRow(hash2, friend, me) + "]")),
        )
        rpc.outcomes.add("0x" + "22".repeat(32))
        history(scheduler(this, explorer, rpc)).refresh(ETH, me)
        fun stored(): List<LumioTx> = runBlocking { store.page(TxQuery(accounts = setOf(me), includeSpam = true), 0, 10) }
        assertEquals(listOf(TxStatus.PENDING, TxStatus.PENDING), stored().map { it.status })

        val reads = Reads().apply {
            receipts[hash1] = EvmReceipt(success = true, feeWei = BigInteger.valueOf(420_000_000_000_000L), blockNumber = 18_000_000L)
            receipts[hash2] = EvmReceipt(success = true, feeWei = BigInteger.valueOf(50_000L), blockNumber = 18_000_000L)
        }
        assertFailsWith<ProviderError.Unsupported> { history(scheduler(this), preferRpc = true, pending = reads).refresh(ETH, me) }

        assertEquals(listOf(TxStatus.CONFIRMED, TxStatus.CONFIRMED), stored().map { it.status })
        assertEquals(listOf<BigInteger?>(null, null), stored().map { it.fee }, "the account paid no fee for either row")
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
}
