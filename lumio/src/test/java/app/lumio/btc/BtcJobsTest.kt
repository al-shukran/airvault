package app.lumio.btc

import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lumio.data.FakeClock
import app.lumio.data.FakeKvDao
import app.lumio.data.FakeProvider
import app.lumio.data.MonotonicClock
import app.lumio.data.cache.Cache
import app.lumio.data.cache.CacheKeys
import app.lumio.data.cache.CachePolicy
import app.lumio.data.esplora.MempoolProvider
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.provider.Http
import app.lumio.data.provider.Ops
import app.lumio.data.provider.ProviderError
import app.lumio.data.scan.QueuedJob
import app.lumio.data.scan.ScanJob
import app.lumio.data.sched.Priority
import app.lumio.data.sched.Scheduler
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import app.lumio.pair.PairFixtures

/** A block is cached for good, and a transaction only once it has six confirmations. An unconfirmed one is read again. */
class BtcJobsTest {
    private val net = NetworkId(Networks.BTC_TESTNET4, testnet = true)
    private val txid = "e".repeat(64)
    private val hash = "f".repeat(64)

    @get:Rule
    val tmp = TemporaryFolder()

    private val session by lazy { VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it * 7 + 3).toByte() }) }

    private fun cache() = Cache(FakeKvDao(), CacheKeys(ByteArray(32) { 1 }, ByteArray(32) { 2 }), FakeClock(1_000L))

    /** A store over [cache] whose highest used indexes are kept in the vault of [session]. */
    private fun storeOf(cache: Cache = cache()) = BtcStore(cache, BtcUsedIndexes(session))

    private fun provider() = FakeProvider("blockstream", networks = setOf(net), ops = setOf(Ops.BTC_TX, Ops.BTC_BLOCK))

    private fun scheduler(provider: FakeProvider, cache: Cache, scope: CoroutineScope): Scheduler = Scheduler(
        providers = listOf(provider),
        configs = { emptyMap() },
        http = Http(OkHttpClient()),
        clock = MonotonicClock,
        random = Random(4),
        scope = scope,
        cache = { cache },
    )

    @Test
    fun aTransactionWithSixConfirmationsIsReadOnceAndThenServedFromTheCache() = runBlocking {
        val provider = provider()
        provider.outcomes.add(app.lumio.btc.EsploraTxStatus(txid, confirmed = true, blockHeight = 100L, blockHash = hash, blockTimeSec = 1L))
        provider.outcomes.add(hash)
        val scheduler = scheduler(provider, cache(), this)

        val first = scheduler.transaction(net, txid, tipHeight = 105L)
        val second = scheduler.transaction(net, txid, tipHeight = 105L)

        assertEquals(first, second)
        assertEquals(2, provider.calls, "six confirmations in the block the provider reports at height 100 make the status final: the status and that block are asked for once")
    }

    @Test
    fun aFinalStatusWhoseBlockTheProviderDoesNotReportAtItsHeightIsReadAgain() = runBlocking {
        val provider = provider()
        repeat(2) {
            provider.outcomes.add(app.lumio.btc.EsploraTxStatus(txid, confirmed = true, blockHeight = 100L, blockHash = hash, blockTimeSec = 1L))
            provider.outcomes.add("0".repeat(64))
        }
        val scheduler = scheduler(provider, cache(), this)

        scheduler.transaction(net, txid, tipHeight = 105L)
        scheduler.transaction(net, txid, tipHeight = 105L)

        assertEquals(4, provider.calls, "a block the provider does not report at height 100 leaves the status unkept, so it is read again")
    }

    @Test
    fun aTransactionWithFewerThanSixConfirmationsIsReadAgain() = runBlocking {
        val provider = provider()
        repeat(2) { provider.outcomes.add(app.lumio.btc.EsploraTxStatus(txid, true, 100L, hash, 1L)) }
        val scheduler = scheduler(provider, cache(), this)

        scheduler.transaction(net, txid, tipHeight = 104L)
        scheduler.transaction(net, txid, tipHeight = 104L)

        assertEquals(2, provider.calls, "five confirmations are not final yet")
    }

    @Test
    fun anUnconfirmedTransactionIsNeverKeptForGood() = runBlocking {
        val provider = provider()
        repeat(2) { provider.outcomes.add(app.lumio.btc.EsploraTxStatus(txid, false, null, null, null)) }
        val scheduler = scheduler(provider, cache(), this)

        scheduler.transaction(net, txid, tipHeight = 105L)
        scheduler.transaction(net, txid, tipHeight = 105L)

        assertEquals(2, provider.calls)
    }

    @Test
    fun aLastKnownBalanceOfAnAccountNoLongerPairedIsDropped() = runBlocking {
        val store = storeOf()
        store.save(lastKnown("wallet-1_TESTNET4_NATIVE_SEGWIT"))
        store.save(lastKnown("wallet-2_TESTNET4_NATIVE_SEGWIT"))

        store.retain(setOf("wallet-1_TESTNET4_NATIVE_SEGWIT"))

        assertEquals(5L, store.snapshot("wallet-1_TESTNET4_NATIVE_SEGWIT")?.confirmedSats)
        assertEquals(null, store.snapshot("wallet-2_TESTNET4_NATIVE_SEGWIT"), "a deleted wallet leaves no balance behind")
    }

    @Test
    fun retainingTheScansLeavesTheOtherLastKnownEntriesAlone() = runBlocking {
        val cache = cache()
        val price = "{\"usd\":3000.0}".toByteArray()
        cache.put(CachePolicy.LastKnown, "native-price:ETH", price)
        val store = storeOf(cache)
        store.save(lastKnown("wallet-1_TESTNET4_NATIVE_SEGWIT"))

        store.retain(emptySet())

        assertEquals(null, store.snapshot("wallet-1_TESTNET4_NATIVE_SEGWIT"))
        assertEquals(price.decodeToString(), cache.get(CachePolicy.LastKnown, "native-price:ETH")?.value?.decodeToString(), "a kept price is not a scan")
    }

    @Test
    fun aScanTooLargeForTheCacheIsSkippedNotThrown() = runBlocking {
        val store = storeOf()
        val huge = lastKnown("wallet-1_TESTNET4_NATIVE_SEGWIT").copy(utxos = List(15_000) { BtcUtxo("%064x".format(it), it, 1_000L, 1L) })

        store.save(huge)

        assertEquals(null, store.snapshot(huge.key), "an oversized scan is not kept")
    }

    @Test
    fun aScanTooLargeForTheCacheRemovesTheOlderSavedScan() = runBlocking {
        val store = storeOf()
        val key = "wallet-1_TESTNET4_NATIVE_SEGWIT"
        store.save(lastKnown(key))
        val huge = lastKnown(key).copy(utxos = List(15_000) { BtcUtxo("%064x".format(it), it, 1_000L, 1L) })

        store.save(huge)

        assertEquals(null, store.snapshot(key), "the older scan is removed, so no old balance shows after a restart")
    }

    private fun lastKnown(key: String) = BtcSnapshot(
        key = key,
        identity = "tb1qidentity",
        scannedAtMs = 1L,
        tipHeight = 1L,
        confirmedSats = 5L,
        unconfirmedSats = 0L,
        nextReceiveIndex = 0,
        utxos = emptyList(),
        transactions = emptyList(),
    )

    @Test
    fun aBlockIsCachedForGood() = runBlocking {
        val provider = provider()
        provider.outcomes.add(app.lumio.btc.EsploraBlock(hash, height = 100L, timestampSec = 1L))
        val scheduler = scheduler(provider, cache(), this)

        val first = scheduler.block(net, hash)
        val second = scheduler.block(net, hash)

        assertEquals(first, second)
        assertEquals(1, provider.calls)
    }

    /** A paired testnet4 account and a local Esplora that serves it, for the scans of a stored scan that fails the checks (issue #2277). */
    private val account = PairFixtures.account(PairFixtures.seed, BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT)
    private val ref = BtcAccountRef("wallet-1", account)

    /**
     * Stores, for [ref], a scan that a fresh scan would refuse: more than the coin supply confirmed, on receive addresses 0 and 2, with one coin and
     * one transaction. Then runs a background scan of [ref] against a local Esplora that [serve] sets up, and returns the stored scan after it.
     */
    private suspend fun scanAfterAStoredScanThatFailsTheChecks(serve: (FakeEsplora) -> Unit, scanFails: Boolean): BtcSnapshot? {
        val store = storeOf()
        store.save(
            BtcSnapshot(
                key = ref.key,
                identity = account.receiveAddress(0),
                scannedAtMs = 1L,
                tipHeight = 850_000L,
                confirmedSats = 2_100_000_000_000_001L,
                unconfirmedSats = 0L,
                nextReceiveIndex = 3,
                utxos = listOf(BtcUtxo("c".repeat(64), 0, 2_100_000_000_000_001L, 849_000L)),
                transactions = listOf(BtcTx("c".repeat(64), 2_100_000_000_000_001L, 849_000L, 1L)),
                addresses = listOf(account.receiveAddress(0), account.receiveAddress(2)),
            ),
        )
        val esplora = FakeEsplora().also(serve)
        val server = MockWebServer().apply { dispatcher = esplora; start() }
        try {
            coroutineScope {
                val scheduler = Scheduler(
                    providers = listOf(MempoolProvider(bases = mapOf("testnet4" to server.url("/api").toString()))),
                    configs = { emptyMap() },
                    http = Http(OkHttpClient()),
                    clock = MonotonicClock,
                    random = Random(11),
                    scope = this,
                )
                val job = QueuedJob(1L, ScanJob("wallet-1", ref.account.network.networkId(), ref.key, Priority.VISIBLE))
                val scan = suspend { scanJob(job, listOf(ref), scheduler, store, AddressStatsCache(), nowMs = { 2_000L }, step = {}) }
                if (scanFails) assertFailsWith<ProviderError.Transient> { scan() } else scan()
            }
        } finally {
            server.close()
        }
        return store.snapshot(ref.key)
    }

    @Test
    fun aFailedScanDoesNotKeepAStoredScanThatFailsTheChecks() = runBlocking {
        // Address 0 holds 120,000 sats; address 2 fails, so the scan stops having read less than the stored scan holds.
        val kept = scanAfterAStoredScanThatFailsTheChecks(scanFails = true, serve = { esplora ->
            esplora.stats[account.receiveAddress(0)] = addressJson(chain = side(fundedSum = 120_000L, fundedCount = 1, txCount = 1))
            esplora.failing += account.receiveAddress(2)
        })

        assertEquals(120_000L, kept?.confirmedSats, "the partial scan is saved; the stored scan that fails the checks is not put back")
        assertEquals(listOf(account.receiveAddress(0)), kept?.addresses)
        assertEquals(emptyList(), kept?.utxos, "no coin of the failed record is kept")
        assertEquals(emptyList(), kept?.transactions, "no transaction of the failed record is kept")
        assertEquals(false, kept?.complete, "the refresh is marked incomplete")
    }

    @Test
    fun aGoodScanReplacesAStoredScanThatFailsTheChecks() = runBlocking {
        val address = account.receiveAddress(0)
        val replaced = scanAfterAStoredScanThatFailsTheChecks(scanFails = false, serve = { esplora ->
            esplora.stats[address] = addressJson(chain = side(fundedSum = 120_000L, fundedCount = 1, txCount = 1))
            esplora.utxos[address] = """[{"txid":"${"a".repeat(64)}","vout":0,"value":120000,"status":{"confirmed":true,"block_height":850000,"block_hash":"${"b".repeat(64)}"}}]"""
        })

        assertEquals(120_000L, replaced?.confirmedSats, "the new scan replaces the stored one")
        assertEquals(listOf(BtcUtxo("a".repeat(64), 0, 120_000L, 850_000L)), replaced?.utxos)
        assertEquals(emptyList(), replaced?.transactions, "a background scan carries no transaction over from a record that fails the checks")
        assertEquals(true, replaced?.complete)
    }
}
