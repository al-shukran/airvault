package app.lumio.send.algorand

import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lumio.data.db.LumioDatabase
import app.lumio.data.provider.AlgorandSuggestedParams
import app.lumio.data.provider.algorand.ALGORAND_TESTNET
import app.lumio.data.tx.ALGO_ASSET
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxKeys
import app.lumio.data.tx.TxStatus
import app.lumio.data.tx.TxStore
import app.lumio.data.tx.txIdOf
import java.io.File
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** The pending row of an Algorand send (#2802): written at broadcast under the id the history gives it, and ended confirmed by the send's watch. */
@RunWith(RobolectricTestRunner::class)
class AlgorandPendingRowTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var database: LumioDatabase
    private lateinit var store: TxStore
    private val funds = AlgorandFunds(
        balance = BigInteger.valueOf(10_000_000L),
        params = AlgorandSuggestedParams(genesisId = "testnet-v1.0", genesisHash = ByteArray(32) { 1 }, lastRound = 50_000_000L, feePerByte = 0L, minFee = 1_000L),
    )
    private val plan = AlgorandAssets.plan(AlgorandAssets.native, ALGORAND_TESTNET, funds, 1L, 0, ByteArray(32) { 9 }, ByteArray(32) { 8 }, BigInteger("1500000"), recipientOptedIn = true)
    private val txid = "T".repeat(52)

    @Before
    fun open() {
        database = LumioDatabase.open(RuntimeEnvironment.getApplication(), File(tmp.root, "pending.db"))
        store = TxStore(database.txs(), TxKeys.from(VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { 4 })))
    }

    @After
    fun close() {
        database.close()
    }

    @Test
    fun aBroadcastWritesAPendingRowThatTheHistoryCanReplace() = runBlocking {
        store.recordAlgorandPending(plan, AlgorandAssets.native, txid, nowMs = 5L)

        val row = assertNotNull(store.tx(plan.fromAddress, txIdOf(ALGORAND_TESTNET, txid)))
        assertEquals(TxStatus.PENDING, row.status)
        assertEquals(TxDirection.OUT, row.direction)
        assertEquals(BigInteger("1500000"), row.amount)
        assertEquals(ALGO_ASSET.symbol, row.asset.symbol)
        assertEquals(6, row.asset.decimals)
        assertEquals(plan.toAddress, row.counterparty)
        assertNull(row.fee)
        assertFalse(store.isSettled(plan.fromAddress, row.id))
    }

    @Test
    fun theWatchEndsItConfirmedWithItsFeeButNotFinalSoTheHistoryRowReplacesIt() = runBlocking {
        store.recordAlgorandPending(plan, AlgorandAssets.native, txid)
        store.recordAlgorandLanded(plan, txid)

        val row = assertNotNull(store.tx(plan.fromAddress, txIdOf(ALGORAND_TESTNET, txid)))
        assertEquals(TxStatus.CONFIRMED, row.status)
        assertEquals(plan.fee, row.fee)
        assertFalse(store.isSettled(plan.fromAddress, row.id))
    }

    @Test
    fun aSecondBroadcastAnswerAfterTheWatchEndedTheRowLeavesItConfirmedWithItsFee() = runBlocking {
        // The landed row is confirmed but not final, so the store would take a new pending row over it: only the guard keeps it (#3355 review).
        store.recordAlgorandPending(plan, AlgorandAssets.native, txid)
        store.recordAlgorandLanded(plan, txid)
        store.recordAlgorandPending(plan, AlgorandAssets.native, txid)

        val row = assertNotNull(store.tx(plan.fromAddress, txIdOf(ALGORAND_TESTNET, txid)))
        assertEquals(TxStatus.CONFIRMED, row.status)
        assertEquals(plan.fee, row.fee)
    }

    @Test
    fun aSettledRowIsLeftAsItIs() = runBlocking {
        store.recordAlgorandPending(plan, AlgorandAssets.native, txid)
        val id = txIdOf(ALGORAND_TESTNET, txid)
        val confirmed = assertNotNull(store.tx(plan.fromAddress, id)).copy(status = TxStatus.CONFIRMED, confirmations = 1L, blockNumber = 9L)
        store.put(listOf(confirmed))
        store.recordAlgorandPending(plan, AlgorandAssets.native, txid)

        assertEquals(TxStatus.CONFIRMED, store.tx(plan.fromAddress, id)?.status)
    }
}
