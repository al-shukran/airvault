package app.lumio.data.tx

import app.lensly.core.algorand.AlgorandAccount
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lumio.data.FakeClock
import app.lumio.data.FakeProvider
import app.lumio.data.db.LumioDatabase
import app.lumio.data.provider.ALGORAND_TX_PAGE
import app.lumio.data.provider.AlgorandIndexerTx
import app.lumio.data.provider.AlgorandMove
import app.lumio.data.provider.AlgorandTxPage
import app.lumio.data.provider.AsaHolding
import app.lumio.data.provider.AsaInfo
import app.lumio.data.provider.Http
import app.lumio.data.provider.Ops
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.algorand.ALGORAND_MAINNET
import app.lumio.data.provider.algorand.ALGORAND_TESTNET
import app.lumio.data.sched.Scheduler
import java.io.File
import java.math.BigInteger
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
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

/** The refresh of an Algorand history: every page, the decimals of every asset, all or nothing, and the end of Lumio's own pending sends. */
@RunWith(RobolectricTestRunner::class)
class AlgorandHistoryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var database: LumioDatabase
    private lateinit var store: TxStore
    private val me = AlgorandAccount.addressOf(ByteArray(32) { 1 })
    private val friend = AlgorandAccount.addressOf(ByteArray(32) { 2 })
    private val net = ALGORAND_TESTNET
    private val lastValid = HashMap<String, Long>()

    @Before
    fun open() {
        database = LumioDatabase.open(RuntimeEnvironment.getApplication(), File(tmp.root, "history.db"))
        store = TxStore(database.txs(), TxKeys.from(VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { 3 })))
    }

    @After
    fun close() {
        database.close()
    }

    private fun indexer(vararg nets: app.lumio.data.net.NetworkId = arrayOf(net)) =
        FakeProvider("algorand", networks = nets.toSet(), ops = setOf(Ops.ALGO_TX_HISTORY, Ops.ALGO_ASSET_INFO))

    private fun history(scope: CoroutineScope, provider: FakeProvider, clock: FakeClock = FakeClock(0L)) = TxHistory(
        scheduler = Scheduler(listOf(provider), { emptyMap() }, Http(OkHttpClient()), clock, Random(7), scope),
        store = store,
        spam = TxSpam(isKnownToken = { _, _ -> false }, isCustomToken = { _, _ -> false }),
        nativeAsset = { null },
        preferRpc = { false },
        clock = clock,
        algorandLastValid = { lastValid[it] },
    )

    /** #3678: a round time that cannot be held in milliseconds is stored at the time Lumio read it, not at a time wrapped into the past. */
    @Test
    fun anAlgorandRowWhoseRoundTimeCannotBeInMillisecondsIsStoredAtTheObservedTime() = runBlocking {
        val clock = FakeClock(1_700_000_000_000L)
        val provider = indexer()
        provider.outcomes.add(AlgorandTxPage(500L, null, listOf(pay(1).copy(roundTime = Long.MAX_VALUE))))
        assertEquals(1, history(this, provider, clock).refresh(net, me))
        assertEquals(1_700_000_000_000L, rows().single().timestampMs)
    }

    /**
     * #3677: a refresh reads at most 200 pages. It keeps the rows it read and judges no pending row, since a row it does not list may sit on a page
     * it did not read. The pending row here would end as failed if it were judged: the round is past its last valid round.
     */
    @Test
    fun anAlgorandRefreshStopsAtThePageLimitAndJudgesNoPendingRow() = runBlocking {
        val provider = indexer()
        val page = (1..ALGORAND_TX_PAGE).map { pay(it) }
        repeat(250) { provider.outcomes.add(AlgorandTxPage(500L, "token$it", page)) }
        store.put(listOf(pending(999)))
        lastValid[txid(999)] = 1L
        history(this, provider).refresh(net, me)
        assertEquals(200, provider.calls)
        assertEquals(TxStatus.PENDING, store.tx(me, txIdOf(net, txid(999)))?.status)
    }

    /** #3677: a refresh that runs past its deadline reads no further page. Each provider call moves the clock 60 s, so ten pages are read. */
    @Test
    fun anAlgorandRefreshStopsAtTheDeadline() = runBlocking {
        val clock = FakeClock(0L)
        val provider = FakeProvider("algorand", networks = setOf(net), ops = setOf(Ops.ALGO_TX_HISTORY, Ops.ALGO_ASSET_INFO), now = { clock.now += 60_000L; clock.now })
        val page = (1..ALGORAND_TX_PAGE).map { pay(it) }
        repeat(50) { provider.outcomes.add(AlgorandTxPage(500L, "token$it", page)) }
        history(this, provider, clock).refresh(net, me)
        assertEquals(10, provider.calls)
    }

    private fun txid(n: Int) = n.toString().padStart(52, 'A').replace('0', 'B').replace('1', 'C').replace('8', 'D').replace('9', 'E')

    private fun pay(n: Int, from: String = friend, to: String = me, amount: Long = 1_000_000) = AlgorandIndexerTx(
        id = txid(n), type = "pay", sender = from, fee = BigInteger.valueOf(1000), roundTime = 1_700_000_000L + n, confirmedRound = 100L + n,
        payment = AlgorandMove(to, BigInteger.valueOf(amount)),
    )

    private fun optIn(n: Int, assetId: ULong) = AlgorandIndexerTx(
        id = txid(n), type = "axfer", sender = me, fee = BigInteger.valueOf(1000), roundTime = 1_700_000_000L, confirmedRound = 100L,
        assetTransfer = AlgorandMove(me, BigInteger.ZERO, assetId = assetId),
    )

    private fun pending(n: Int) = LumioTx(
        id = txIdOf(net, txid(n)), network = net, account = me, hash = txid(n), timestampMs = 1L, asset = ALGO_ASSET, amount = BigInteger.TEN,
        direction = TxDirection.OUT, fee = null, counterparty = friend, status = TxStatus.PENDING, confirmations = 0L, inputData = null, memo = null,
    )

    private suspend fun rows() = store.search(TxQuery(accounts = setOf(me), includeSpam = true))

    @Test
    fun everyPageIsReadAndStored() = runBlocking {
        val provider = indexer()
        provider.outcomes.add(AlgorandTxPage(500L, "next", (1..ALGORAND_TX_PAGE).map { pay(it) }))
        provider.outcomes.add(AlgorandTxPage(500L, "next2", listOf(pay(60))))
        assertEquals(ALGORAND_TX_PAGE + 1, history(this, provider).refresh(net, me))
        assertEquals(ALGORAND_TX_PAGE + 1, rows().size)
        assertTrue(rows().all { it.status == TxStatus.CONFIRMED && store.isSettled(me, it.id) })
    }

    @Test
    fun anAssetWhoseDecimalsCannotBeReadFailsTheWholeReadAndStoresNothing() = runBlocking {
        val provider = indexer()
        provider.outcomes.add(AlgorandTxPage(500L, null, listOf(pay(1), optIn(2, 31566704UL))))
        provider.outcomes.add(ProviderError.Fatal("down"))
        assertFailsWith<ProviderError> { history(this, provider).refresh(net, me) }
        assertTrue(rows().isEmpty())
    }

    @Test
    fun anOwnOptInOnMainnetIsNotHiddenAsSpam() = runBlocking {
        val provider = indexer(ALGORAND_MAINNET)
        provider.outcomes.add(AlgorandTxPage(500L, null, listOf(optIn(1, 31566704UL))))
        provider.outcomes.add(AsaInfo(6, "USDC", "USDC"))
        history(this, provider).refresh(ALGORAND_MAINNET, me)
        assertFalse(store.search(TxQuery(accounts = setOf(me))).isEmpty(), "the opt-in is shown")
    }

    @Test
    fun aPendingSendTheHistoryListsIsReplacedByItsConfirmedRow() = runBlocking {
        store.put(listOf(pending(1)))
        lastValid[txid(1)] = 1_000L
        val provider = indexer()
        provider.outcomes.add(AlgorandTxPage(200L, null, listOf(pay(1, from = me, to = friend))))
        history(this, provider).refresh(net, me)
        assertEquals(TxStatus.CONFIRMED, store.tx(me, pending(1).id)?.status)
    }

    @Test
    fun aPendingSendEndsNotSentOnlyOnceTheIndexerHasReadPastItsLastValidRound() = runBlocking {
        store.put(listOf(pending(1)))
        lastValid[txid(1)] = 300L
        val provider = indexer()
        provider.outcomes.add(AlgorandTxPage(300L, null, emptyList()))
        history(this, provider).refresh(net, me)
        assertEquals(TxStatus.PENDING, store.tx(me, pending(1).id)?.status, "round 300 can still include it")

        provider.outcomes.add(AlgorandTxPage(301L, null, emptyList()))
        history(this, provider).refresh(net, me)
        val ended = store.tx(me, pending(1).id)!!
        assertEquals(TxStatus.FAILED, ended.status)
        assertEquals(null, ended.fee, "it paid no fee")
    }

    @Test
    fun aPendingRowNoAttemptNamesIsRemovedSinceNothingCanEndIt() = runBlocking {
        // Without its attempt the row has no last valid round, so no read could end it: it would stay Confirming for ever (#3355 review).
        store.put(listOf(pending(1)))
        val provider = indexer()
        provider.outcomes.add(AlgorandTxPage(10_000L, null, emptyList()))
        history(this, provider).refresh(net, me)
        assertEquals(null, store.tx(me, pending(1).id))
    }
    private fun received(n: Int, assetId: ULong) = AlgorandIndexerTx(
        id = txid(n), type = "axfer", sender = friend, fee = BigInteger.valueOf(1000), roundTime = 1_700_000_000L + n, confirmedRound = 100L + n,
        assetTransfer = AlgorandMove(me, BigInteger.ZERO, assetId = assetId),
    )

    private fun holdingsReader(): FakeProvider =
        FakeProvider("algorand", networks = setOf(ALGORAND_MAINNET), ops = setOf(Ops.ALGO_TX_HISTORY, Ops.ALGO_ASSET_INFO, Ops.ALGO_TOKEN_BALANCES))

    /**
     * #3711: an asset the account has opted in to counts as added, so a transfer of it is not hidden for its value or its name. The row here moves 0 of
     * an asset named with a call to action, which both rules flag for an asset the account did not add.
     */
    @Test
    fun aTransferOfAnOptedInAssetIsNotHiddenForItsValueOrItsName() = runBlocking {
        val provider = holdingsReader()
        provider.outcomes.add(AlgorandTxPage(500L, null, listOf(received(1, 777UL))))
        provider.outcomes.add(AsaInfo(0, "CLAIM", "Visit claim"))
        provider.outcomes.add(listOf(AsaHolding(777UL, BigInteger.ZERO, frozen = false)))
        history(this, provider).refresh(ALGORAND_MAINNET, me)
        assertFalse(rows().single().spam)
    }

    /**
     * #3711: the flag follows the opt-in each time the history is judged. A holdings read that fails keeps the flag (warn unless shown clean); a read that
     * shows the opt-in clears the stored flag; a read that shows no opt-in sets it again.
     */
    @Test
    fun aStoredFlagClearsOnceTheOptInIsReadAndStaysWhileItCannotBe() = runBlocking {
        val provider = holdingsReader()
        fun read(holdings: Any) {
            provider.outcomes.add(AlgorandTxPage(500L, null, listOf(received(1, 777UL))))
            provider.outcomes.add(AsaInfo(0, "CLAIM", "Visit claim"))
            provider.outcomes.add(holdings)
        }
        read(ProviderError.Fatal("down"))
        history(this, provider).refresh(ALGORAND_MAINNET, me)
        assertTrue(rows().single().spam, "no opt-in was read")

        read(listOf(AsaHolding(777UL, BigInteger.ZERO, frozen = false)))
        history(this, provider).refresh(ALGORAND_MAINNET, me)
        assertFalse(rows().single().spam, "the opt-in was read")

        read(listOf(AsaHolding(778UL, BigInteger.ZERO, frozen = false)))
        history(this, provider).refresh(ALGORAND_MAINNET, me)
        assertTrue(rows().single().spam, "the account no longer holds the asset")
    }

    /**
     * #3711: rows of one address on mainnet and testnet share one stored account, so a testnet refresh judges the stored mainnet rows too. It reads the
     * mainnet holdings for them, so an opted-in mainnet asset stays clean, and it reads no testnet holdings, whose rows are never flagged (#3714 review).
     */
    @Test
    fun aTestnetRefreshReadsTheMainnetOptInsOfTheStoredMainnetRowsAndNoTestnetHoldings() = runBlocking {
        val mainnet = holdingsReader()
        mainnet.outcomes.add(AlgorandTxPage(500L, null, listOf(received(1, 777UL))))
        mainnet.outcomes.add(AsaInfo(0, "CLAIM", "Visit claim"))
        mainnet.outcomes.add(listOf(AsaHolding(777UL, BigInteger.ZERO, frozen = false)))
        history(this, mainnet).refresh(ALGORAND_MAINNET, me)
        assertFalse(rows().single().spam)

        val mainnetHoldings = FakeProvider("algod", networks = setOf(ALGORAND_MAINNET), ops = setOf(Ops.ALGO_TOKEN_BALANCES))
        val testnet = FakeProvider("algorand", networks = setOf(ALGORAND_TESTNET), ops = setOf(Ops.ALGO_TX_HISTORY, Ops.ALGO_ASSET_INFO, Ops.ALGO_TOKEN_BALANCES))
        mainnetHoldings.outcomes.add(listOf(AsaHolding(777UL, BigInteger.ZERO, frozen = false)))
        testnet.outcomes.add(AlgorandTxPage(600L, null, listOf(received(2, 888UL))))
        testnet.outcomes.add(AsaInfo(0, "TEST", "Test asset"))
        val clock = FakeClock(0L)
        TxHistory(
            scheduler = Scheduler(listOf(mainnetHoldings, testnet), { emptyMap() }, Http(OkHttpClient()), clock, Random(7), this),
            store = store,
            spam = TxSpam(isKnownToken = { _, _ -> false }, isCustomToken = { _, _ -> false }),
            nativeAsset = { null },
            preferRpc = { false },
            clock = clock,
            algorandLastValid = { lastValid[it] },
        ).refresh(ALGORAND_TESTNET, me)
        assertEquals(2, rows().size)
        assertFalse(rows().single { it.network == ALGORAND_MAINNET }.spam, "the mainnet opt-in was read")
        assertEquals(1, mainnetHoldings.calls, "one mainnet holdings read")
        assertEquals(2, testnet.calls, "the testnet page and asset, and no testnet holdings read")
    }
}
