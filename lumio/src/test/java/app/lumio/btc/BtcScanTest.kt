package app.lumio.btc

import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lumio.data.FakeClock
import app.lumio.data.FakeKvDao
import app.lumio.data.MonotonicClock
import app.lumio.data.cache.Cache
import app.lumio.data.cache.CacheKeys
import app.lumio.data.cache.DEFAULT_SHORT_TTL_MS
import app.lumio.data.electrum.Answer
import app.lumio.data.electrum.ElectrumError
import app.lumio.data.electrum.ElectrumPool
import app.lumio.data.electrum.ElectrumServer
import app.lumio.data.electrum.FakeElectrum
import app.lumio.data.electrum.TestIdentities
import app.lumio.data.electrum.Trust
import app.lumio.data.electrum.TrustedIdentity
import app.lumio.data.electrum.scripthash
import app.lumio.data.esplora.BlockstreamProvider
import app.lumio.data.esplora.MempoolProvider
import app.lumio.data.provider.Http
import app.lumio.data.provider.ProviderError
import app.lumio.data.scan.QueuedJob
import app.lumio.data.scan.ScanJob
import app.lumio.data.scan.ScanRunner
import app.lumio.data.sched.Priority
import app.lumio.data.sched.Scheduler
import app.lumio.pair.PairFixtures
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The chain tip that the fake Electrum server reports, apart from the 850000 of the fake Esplora. */
private const val ELECTRUM_TIP = 850_123L

/** The whole coin supply in sats, written out here so these tests do not lean on the constant they check. */
private const val SUPPLY = 2_100_000_000_000_000L

/**
 * The gap-limit scan through the scheduler, against two local Esplora servers that stand in for mempool.space and blockstream.info. The scan's
 * numbers are checked here; a server that answers 429 is served by the other one, with no wait.
 */
class BtcScanTest {
    @get:Rule
    internal val trusted = TrustedIdentity(TestIdentities.server)

    private val account = PairFixtures.account(PairFixtures.seed, BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT)
    private val ref = BtcAccountRef("wallet-1", account)
    private val first = FakeEsplora()
    private val second = FakeEsplora()
    private val serverA = MockWebServer()
    private val serverB = MockWebServer()

    @get:Rule
    val tmp = TemporaryFolder()

    private val session by lazy { VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it * 7 + 3).toByte() }) }

    /** A store over a fresh cache whose highest used indexes are kept in the vault of [session]. */
    private fun storeOf() = BtcStore(Cache(FakeKvDao(), CacheKeys(ByteArray(32) { 1 }, ByteArray(32) { 2 }), FakeClock(1_000L)), BtcUsedIndexes(session))

    @Before
    fun start() {
        serverA.dispatcher = first
        serverB.dispatcher = second
        serverA.start()
        serverB.start()
    }

    @After
    fun stop() {
        serverA.close()
        serverB.close()
    }

    /** A scheduler over the two servers, as the mempool and blockstream plugins, both serving testnet4. */
    private fun CoroutineScope.scheduler(): Scheduler = Scheduler(
        providers = listOf(
            MempoolProvider(bases = mapOf("testnet4" to serverA.url("/api").toString())),
            BlockstreamProvider(bases = mapOf("testnet4" to serverB.url("/api").toString())),
        ),
        configs = { emptyMap() },
        http = Http(OkHttpClient()),
        clock = MonotonicClock,
        random = Random(11),
        scope = this,
    )

    /** Both servers answer the same history: the first receive address holds [sats] confirmed, in one unspent output. */
    private fun fund(sats: Long) {
        val address = account.receiveAddress(0)
        val utxo = """[{"txid":"${"a".repeat(64)}","vout":0,"value":$sats,"status":{"confirmed":true,"block_height":850000,"block_hash":"${"b".repeat(64)}"}}]"""
        for (server in listOf(first, second)) {
            server.stats[address] = addressJson(chain = side(fundedSum = sats, fundedCount = 1, txCount = 1))
            server.utxos[address] = utxo
        }
    }

    @Test
    fun aScanReadsTheBalanceAndTheUnspentOutputsAndStopsAtTheGapLimit() = runBlocking {
        fund(sats = 120_000L)
        val scheduler = this.scheduler()
        val steps = mutableListOf<Int>()

        val snapshot = scanAccount(ref, scheduler, Priority.VISIBLE, nowMs = 5_000L, step = { steps += it })

        assertEquals(120_000L, snapshot.confirmedSats)
        assertEquals(1, snapshot.utxos.size)
        assertEquals(1, snapshot.nextReceiveIndex, "index 0 is used, so the next receive address is index 1")
        // The receive chain needs index 0 and its 20-address gap: 21 reads. The change chain has no history: 20 reads. The gap is read in windows
        // of 20, so the reads of a window may run past the stop, and each read that is sent is asked for: 41 requests at least, 60 at most.
        val asked = first.statsRequests().size + second.statsRequests().size
        assertTrue(asked in 41..60, "the scan asked for $asked addresses")
        assertEquals((1..steps.size).toList(), steps.sorted(), "each address asked for is reported once, as the scan goes")
        assertTrue(first.statsRequests().isNotEmpty() && second.statsRequests().isNotEmpty(), "the two servers share the requests")
    }

    @Test
    fun aScanReportsTheHighestIndexUsedOnEachChain() = runBlocking {
        fund(sats = 120_000L)
        // Receive index 2 is used past the unused index 1, so the walk reaches it, and the highest receive index is 2.
        for (server in listOf(first, second)) {
            server.stats[account.receiveAddress(2)] = addressJson(chain = side(fundedSum = 1_000L, fundedCount = 1, txCount = 1))
        }

        val snapshot = scanAccount(ref, this.scheduler(), Priority.VISIBLE, nowMs = 5_000L)

        assertEquals(BtcUsed(receive = 2, change = BtcUsed.NO_INDEX), snapshot.highestUsed)
    }

    @Test
    fun aRateLimitedServerIsServedByTheOtherWithoutAWait() = runBlocking {
        fund(sats = 5_000L)
        // Every answer of the first server is a 429 with a 600 s Retry-After. The scan must not wait for it.
        repeat(10) { first.queued.add(MockResponse.Builder().code(429).setHeader("Retry-After", "600").build()) }
        val scheduler = this.scheduler()
        val started = System.nanoTime()

        val snapshot = scanAccount(ref, scheduler, Priority.VISIBLE, nowMs = 1L)

        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertEquals(5_000L, snapshot.confirmedSats, "the second server answers the whole scan")
        // Its lane allows four calls at once, and the first 429 cools it. No call is admitted to it after that, so it sees at most four.
        assertTrue(first.paths.size <= 4, "a cooled server gets no new call: it saw ${first.paths.size}")
        // The second server's own rate (5 calls a second, after a burst of 10) paces the scan's requests: about 10 s. A wait on the
        // 600 s header would fail this.
        assertTrue(elapsedMs < 30_000, "the scan must not wait out the Retry-After: it took $elapsedMs ms")
    }

    /** Both servers answer the same history for [address]: [sats] confirmed, in one used address. */
    private fun setStats(address: String, sats: Long) {
        for (server in listOf(first, second)) {
            server.stats[address] = addressJson(chain = side(fundedSum = sats, fundedCount = 1, txCount = 1))
        }
    }

    @Test
    fun aPaymentBelowAUsedAddressShowsOnceTheEarlierReadIsOlderThanTheTtl() = runBlocking<Unit> {
        setStats(account.receiveAddress(2), 10_000L)
        val scheduler = this.scheduler()
        val memo = ConcurrentHashMap<String, MemoStats>()
        val firstScan = scanAccount(ref, scheduler, Priority.VISIBLE, nowMs = 1_000L, memo = memo)
        assertEquals(10_000L, firstScan.confirmedSats)

        // A payment lands on receive address 1, below the used address 2. Within the TTL the walk still trusts its earlier read of address 1.
        setStats(account.receiveAddress(1), 7_000L)
        val within = scanAccount(ref, scheduler, Priority.VISIBLE, nowMs = 1_000L + DEFAULT_SHORT_TTL_MS - 1, memo = memo)
        assertEquals(10_000L, within.confirmedSats)

        // Once that read is a TTL old, the walk asks again, and the payment shows.
        val after = scanAccount(ref, scheduler, Priority.VISIBLE, nowMs = 1_000L + DEFAULT_SHORT_TTL_MS, memo = memo)
        assertEquals(17_000L, after.confirmedSats)
    }

    @Test
    fun theOpenAccountReadsItsRecentTransactionsAndAPortfolioScanDoesNot() = runBlocking {
        fund(sats = 1_000L)
        val scheduler = this.scheduler()

        scanAccount(ref, scheduler, Priority.VISIBLE, nowMs = 1L, detail = false)
        assertFalse((first.paths + second.paths).any { it.endsWith("/txs") })

        scanAccount(ref, scheduler, Priority.FOREGROUND, nowMs = 2L, detail = true)
        assertTrue((first.paths + second.paths).any { it.endsWith("/txs") })
    }

    @Test
    fun aScanThatFailsMidwayKeepsWhatItHasRead() = runBlocking {
        // Two used receive addresses, then an address whose requests fail on both servers, so the receive walk ends there.
        for (server in listOf(first, second)) {
            server.stats[account.receiveAddress(0)] = addressJson(chain = side(fundedSum = 120_000L, fundedCount = 1, txCount = 1))
            server.stats[account.receiveAddress(2)] = addressJson(chain = side(fundedSum = 30_000L, fundedCount = 1, txCount = 1))
            server.failing += account.receiveAddress(4)
        }
        val store = storeOf()
        val job = QueuedJob(1L, ScanJob("wallet-1", ref.account.network.networkId(), ref.key, Priority.VISIBLE))

        assertFailsWith<ProviderError.Transient> {
            scanJob(job, listOf(ref), this.scheduler(), store, AddressStatsCache(), nowMs = { 1_000L }, step = {})
        }

        val kept = store.snapshot(ref.key)
        assertEquals(150_000L, kept?.confirmedSats, "the two addresses read before the failure are kept")
        assertEquals(listOf(account.receiveAddress(0), account.receiveAddress(2)), kept?.addresses)
    }

    /**
     * A complete scan stores 150,000 sats on receive addresses 0 and 2. Then the address at [failingIndex] fails on both servers, and the next scan
     * of the account fails. Returns the stored scan after that failed scan.
     */
    private suspend fun CoroutineScope.failedScanAfterACompleteOne(failingIndex: Int): BtcSnapshot? {
        for (server in listOf(first, second)) {
            server.stats[account.receiveAddress(0)] = addressJson(chain = side(fundedSum = 120_000L, fundedCount = 1, txCount = 1))
            server.stats[account.receiveAddress(2)] = addressJson(chain = side(fundedSum = 30_000L, fundedCount = 1, txCount = 1))
        }
        val store = storeOf()
        val job = QueuedJob(1L, ScanJob("wallet-1", ref.account.network.networkId(), ref.key, Priority.VISIBLE))
        scanJob(job, listOf(ref), scheduler(), store, AddressStatsCache(), nowMs = { 1_000L }, step = {})

        for (server in listOf(first, second)) server.failing += account.receiveAddress(failingIndex)
        assertFailsWith<ProviderError.Transient> {
            scanJob(job, listOf(ref), scheduler(), store, AddressStatsCache(), nowMs = { 2_000L }, step = {})
        }
        return store.snapshot(ref.key)
    }

    @Test
    fun aFailedScanThatReadsLessThanTheStoredScanKeepsTheStoredScan() = runBlocking {
        // Address 2 fails, so the second scan reads only address 0 (120,000 sats) before it stops.
        val kept = failedScanAfterACompleteOne(failingIndex = 2)

        assertEquals(150_000L, kept?.confirmedSats, "the balance of the complete scan is kept")
        assertEquals(listOf(account.receiveAddress(0), account.receiveAddress(2)), kept?.addresses, "no stored address is dropped")
        assertEquals(false, kept?.complete, "the kept balance is marked incomplete")
    }

    @Test
    fun aFailedScanThatReadsNoAddressKeepsTheStoredScan() = runBlocking {
        // Address 0 fails, so the second scan reads nothing before it stops.
        val kept = failedScanAfterACompleteOne(failingIndex = 0)

        assertEquals(150_000L, kept?.confirmedSats, "the balance of the complete scan is kept")
        assertEquals(listOf(account.receiveAddress(0), account.receiveAddress(2)), kept?.addresses, "no stored address is dropped")
        assertEquals(false, kept?.complete, "the kept balance is marked incomplete")
    }

    @Test
    fun aFailedUtxoReadKeepsTheStoredUtxos() = runBlocking {
        // The complete scan reads the balance and one unspent output of address 0. Then only the UTXO requests of that address fail.
        fund(sats = 120_000L)
        val store = storeOf()
        val job = QueuedJob(1L, ScanJob("wallet-1", ref.account.network.networkId(), ref.key, Priority.VISIBLE))
        scanJob(job, listOf(ref), this.scheduler(), store, AddressStatsCache(), nowMs = { 1_000L }, step = {})
        val stored = store.snapshot(ref.key)
        assertEquals(1, stored?.utxos?.size)

        for (server in listOf(first, second)) server.failingUtxos += account.receiveAddress(0)
        assertFailsWith<ProviderError.Transient> {
            scanJob(job, listOf(ref), this.scheduler(), store, AddressStatsCache(), nowMs = { 2_000L }, step = {})
        }

        val kept = store.snapshot(ref.key)
        assertEquals(120_000L, kept?.confirmedSats, "the balance of the complete scan is kept")
        assertEquals(stored?.utxos, kept?.utxos, "the stored unspent outputs are kept, not replaced by the partial list")
        assertEquals(false, kept?.complete, "the kept scan is marked incomplete")
    }

    @Test
    fun aFailedScanThatReadsMoreThanTheStoredScanReplacesIt() = runBlocking {
        for (server in listOf(first, second)) {
            server.stats[account.receiveAddress(0)] = addressJson(chain = side(fundedSum = 120_000L, fundedCount = 1, txCount = 1))
        }
        val store = storeOf()
        val job = QueuedJob(1L, ScanJob("wallet-1", ref.account.network.networkId(), ref.key, Priority.VISIBLE))
        scanJob(job, listOf(ref), this.scheduler(), store, AddressStatsCache(), nowMs = { 1_000L }, step = {})

        // A payment of 30,000 sats lands on address 0, and address 4 fails on both servers, so the second scan stops after address 3.
        for (server in listOf(first, second)) {
            server.stats[account.receiveAddress(0)] = addressJson(chain = side(fundedSum = 150_000L, fundedCount = 2, txCount = 2))
            server.failing += account.receiveAddress(4)
        }
        assertFailsWith<ProviderError.Transient> {
            scanJob(job, listOf(ref), this.scheduler(), store, AddressStatsCache(), nowMs = { 2_000L }, step = {})
        }

        val replaced = store.snapshot(ref.key)
        assertEquals(150_000L, replaced?.confirmedSats, "a partial scan that reads no less than the stored one replaces it")
        assertEquals(false, replaced?.complete, "the refresh is marked incomplete")
    }

    /** The receive addresses by index, for the walk tests that read no server. */
    private val receive: List<String> = List(150) { account.receiveAddress(it) }
    private val usedStats = EsploraParse.addressStats(addressJson(chain = side(fundedSum = 1_000L, fundedCount = 1, txCount = 1)))
    private val unusedStats = EsploraParse.addressStats(addressJson())

    /** The used indexes that [scanChain] finds, for [window], when the receive addresses in [used] have history and the others have none. */
    private suspend fun walkedUsed(used: Set<Int>, window: Int, usedBelow: Int = 0): List<Int> {
        val indexOf = receive.withIndex().associate { it.value to it.index }
        return scanChain(
            addressAt = { receive[it] },
            statsOf = { address -> if (indexOf.getValue(address) in used) usedStats else unusedStats },
            window = window,
            usedBelow = usedBelow,
        ).used.map { it.index }
    }

    /** The walk of a window of 1 and the walk of a whole gap must both find the used addresses that the one-at-a-time walk finds. */
    private suspend fun assertWalksAgree(used: Set<Int>) {
        val expected = sequentialWalk(used)
        for (window in listOf(1, BtcAccount.GAP_LIMIT)) {
            assertEquals(expected, walkedUsed(used, window), "used at $used, window $window")
        }
    }

    /** The walk that [scanChain] replaced: one address at a time, stopping after the gap limit. The windowed walk must find what it finds. */
    private fun sequentialWalk(used: Set<Int>): List<Int> {
        val found = mutableListOf<Int>()
        var unused = 0
        var index = 0
        while (unused < BtcAccount.GAP_LIMIT) {
            if (index in used) {
                found += index
                unused = 0
            } else {
                unused++
            }
            index++
        }
        return found
    }

    @Test
    fun theWindowedWalkFindsWhatTheOneAtATimeWalkFinds() = runBlocking {
        val fixtures = listOf(
            emptySet<Int>(),
            setOf(0),
            setOf(19),
            setOf(35),
            setOf(0, 20),
            setOf(0, 20, 40),
            setOf(0, 21),
            setOf(4, 23, 42),
        )
        for (used in fixtures) assertWalksAgree(used)
        // Random histories of every density, so the walk stops in many places: inside a window and at its edges.
        val random = Random(42)
        repeat(300) {
            val density = 1 + random.nextInt(30)
            assertWalksAgree((0 until 100).filter { random.nextInt(100) < density }.toSet())
        }
    }

    @Test
    fun aWalkOfOneAddressAtATimeReadsNoAddressPastTheStop() = runBlocking {
        val read = mutableListOf<Int>()
        scanChain(
            addressAt = { receive[it] },
            statsOf = { address ->
                val index = receive.indexOf(address)
                read += index
                if (index == 0) usedStats else unusedStats
            },
            window = 1,
        )
        // Index 0 is used, so the walk stops after the 20 unused addresses that follow it.
        assertEquals((0..20).toList(), read)
    }

    @Test
    fun aWindowIsAskedForAtOnce() = runBlocking {
        var inFlight = 0
        var mostInFlight = 0
        scanChain(
            addressAt = { receive[it] },
            statsOf = {
                inFlight++
                mostInFlight = maxOf(mostInFlight, inFlight)
                delay(5)
                inFlight--
                unusedStats
            },
        )
        assertTrue(mostInFlight > 1, "the reads of a window are in flight together: at most $mostInFlight at once")
    }

    @Test
    fun aFailedReadKeepsTheUsedAddressesBeforeItAndNoneAfter() = runBlocking {
        // Index 19 is used, and the read of 20, which opens the next window, fails. Index 25 may be read in that window,
        // but the walk never reaches it.
        val found = mutableListOf<UsedAddress>()
        assertFailsWith<ProviderError.Transient> {
            scanChain(
                addressAt = { receive[it] },
                statsOf = { address ->
                    when (receive.indexOf(address)) {
                        20 -> throw ProviderError.Transient()
                        19, 25 -> usedStats
                        else -> unusedStats
                    }
                },
                found = found,
            )
        }
        assertEquals(listOf(19), found.map { it.index })
    }

    /** The receive address of each scripthash, so that a fake Electrum server can answer by index. */
    private val indexOfScripthash: Map<String, Int> =
        receive.withIndex().associate { (index, address) -> scripthash(scriptOf(BtcNetwork.TESTNET4, address)) to index }

    /**
     * An Electrum server for the account's receive addresses. Index 0 holds 120,000 sats confirmed, in one unspent output. Index 2 holds 30,000 sats
     * unconfirmed, in one unspent output. [refused] names a method that the server answers with an error. [override] answers a method for a
     * receive index in place of the server, when it returns an answer.
     */
    private fun electrumServer(
        refused: String? = null,
        override: (method: String, index: Int?) -> Answer? = { _, _ -> null },
    ): FakeElectrum = FakeElectrum(TestIdentities.server, answer = { method, params ->
        val index = params.firstOrNull()?.let { indexOfScripthash[it.jsonPrimitive.content] }
        val txid = if (index == 0) "a".repeat(64) else "b".repeat(64)
        override(method, index) ?: when (method) {
            refused -> Answer.Fail("refused")
            "blockchain.headers.subscribe" -> Answer.Reply(
                buildJsonObject {
                    put("height", JsonPrimitive(ELECTRUM_TIP))
                    put("hex", JsonPrimitive("00"))
                },
            )
            "blockchain.scripthash.get_history" -> Answer.Reply(
                JsonArray(
                    when (index) {
                        0 -> listOf(historyItem(txid, 850_000))
                        2 -> listOf(historyItem(txid, 0))
                        else -> emptyList()
                    },
                ),
            )
            "blockchain.scripthash.get_balance" -> Answer.Reply(
                buildJsonObject {
                    put("confirmed", JsonPrimitive(if (index == 0) 120_000L else 0L))
                    put("unconfirmed", JsonPrimitive(if (index == 2) 30_000L else 0L))
                },
            )
            "blockchain.scripthash.listunspent" -> Answer.Reply(
                JsonArray(
                    when (index) {
                        0 -> listOf(unspentItem(txid, vout = 0, height = 850_000, sats = 120_000L))
                        2 -> listOf(unspentItem(txid, vout = 1, height = 0, sats = 30_000L))
                        else -> emptyList()
                    },
                ),
            )
            else -> Answer.Fail("no such method: $method")
        }
    })

    private fun historyItem(txid: String, height: Int, fee: Long? = null) = buildJsonObject {
        put("tx_hash", JsonPrimitive(txid))
        put("height", JsonPrimitive(height))
        if (fee != null) put("fee", JsonPrimitive(fee))
    }

    private fun unspentItem(txid: String, vout: Int, height: Int, sats: Long) = buildJsonObject {
        put("tx_hash", JsonPrimitive(txid))
        put("tx_pos", JsonPrimitive(vout))
        put("height", JsonPrimitive(height))
        put("value", JsonPrimitive(sats))
    }

    /** The used indexes that [electrumChain] finds when the receive addresses in [used] have history, and the number of batches it sent. */
    private suspend fun electrumWalk(used: Set<Int>, usedBelow: Int = 0): Pair<List<Int>, Int> {
        val indexOf = receive.withIndex().associate { it.value to it.index }
        var batches = 0
        val walk = electrumChain(
            addressAt = { receive[it] },
            read = { addresses ->
                batches++
                addresses.map { AddressReading(used = indexOf.getValue(it) in used, confirmedSats = 0L, unconfirmedSats = 0L) }
            },
            usedBelow = usedBelow,
        )
        return walk.used.map { it.index } to batches
    }

    @Test
    fun theElectrumWalkFindsWhatTheOneAtATimeWalkFinds() = runBlocking {
        val fixtures = listOf(
            emptySet<Int>(),
            setOf(0),
            setOf(19),
            setOf(35),
            setOf(0, 20),
            setOf(0, 20, 40),
            setOf(0, 21),
            setOf(4, 23, 42),
        )
        for (used in fixtures) assertEquals(sequentialWalk(used), electrumWalk(used).first, "used at $used")
        val random = Random(7)
        repeat(300) {
            val density = 1 + random.nextInt(30)
            val used = (0 until 100).filter { random.nextInt(100) < density }.toSet()
            assertEquals(sequentialWalk(used), electrumWalk(used).first, "used at $used")
        }
    }

    @Test
    fun aWindowOfTheElectrumWalkIsOneBatch() = runBlocking {
        // With no history the gap closes inside the first window of 20 addresses.
        assertEquals(1, electrumWalk(emptySet()).second)
        // Index 0 is used, so the gap runs on to index 20, which the second window holds.
        assertEquals(2, electrumWalk(setOf(0)).second)
    }

    @Test
    fun aRescanWithTheStoredNextIndexAsksForTheGapInTheFirstBatch() = runBlocking {
        // Indexes 0 to 4 were used at the scan before, so the next index is 5. The gap after them closes at index 24: one batch of 25 addresses.
        val used = (0 until 5).toSet()
        val (found, batches) = electrumWalk(used, usedBelow = 5)
        assertEquals(sequentialWalk(used), found)
        assertEquals(1, batches)
        assertEquals(2, electrumWalk(used).second, "without the hint the gap is asked for in a second batch")
    }

    @Test
    fun aHintNeverChangesWhatTheWalkFinds() = runBlocking {
        val random = Random(11)
        repeat(200) {
            val used = (0 until 120).filter { random.nextInt(100) < 1 + random.nextInt(25) }.toSet()
            // A hint is the used run below the next index, as a stored scan records it. The walk must find the same addresses with or without it.
            val usedBelow = generateSequence(0) { it + 1 }.first { it !in used }
            assertEquals(sequentialWalk(used), electrumWalk(used, usedBelow).first, "used at $used, hint $usedBelow")
            assertEquals(sequentialWalk(used), walkedUsed(used, BtcAccount.GAP_LIMIT, usedBelow), "used at $used, hint $usedBelow")
        }
    }

    @Test
    fun aRescanAsksForTheWholeKnownWindowAtOnce() = runBlocking {
        var inFlight = 0
        var mostInFlight = 0
        scanChain(
            addressAt = { receive[it] },
            statsOf = { address ->
                inFlight++
                mostInFlight = maxOf(mostInFlight, inFlight)
                delay(5)
                inFlight--
                if (receive.indexOf(address) < 5) usedStats else unusedStats
            },
            usedBelow = 5,
        )
        assertEquals(25, mostInFlight, "the first window reaches the gap after the five used addresses")
    }

    @Test
    fun electrumReadsTheWalkAndTheCoinsWhileEsploraAnswersNoAddress() = runBlocking {
        electrumServer().use { fake ->
            val pool = ElectrumPool(servers = listOf(ElectrumServer("localhost", Trust.Pinned(TestIdentities.server.spkiSha256), port = fake.port)))

            val snapshot = scanAccount(ref, this.scheduler(), Priority.VISIBLE, nowMs = 1L, electrum = pool)

            assertEquals(120_000L, snapshot.confirmedSats)
            assertEquals(30_000L, snapshot.unconfirmedSats)
            assertEquals(listOf(receive[0], receive[2]), snapshot.addresses)
            assertEquals(1, snapshot.nextReceiveIndex)
            assertEquals(listOf(BtcUtxo("a".repeat(64), 0, 120_000L, 850_000L), BtcUtxo("b".repeat(64), 1, 30_000L, null)), snapshot.utxos)
            assertTrue(first.statsRequests().isEmpty() && second.statsRequests().isEmpty(), "Electrum answered the walk; Esplora was asked no address")
            assertEquals(ELECTRUM_TIP, snapshot.tipHeight)
            assertTrue(first.paths.isEmpty() && second.paths.isEmpty(), "Electrum answered the tip too; Esplora was asked nothing")
        }
    }

    @Test
    fun anElectrumTipBehindTheListedTransactionsDoesNotMakeThemPending() = runBlocking {
        // Esplora lists a transaction in a block that is above the tip Electrum reports, as when Electrum lags by 77 blocks.
        val block = ELECTRUM_TIP + 77
        val tx = """[{"txid":"${"a".repeat(64)}","vin":[],"vout":[{"scriptpubkey_address":"${receive[0]}","value":120000}],""" +
            """"status":{"confirmed":true,"block_height":$block,"block_hash":"${"b".repeat(64)}","block_time":1700000000}}]"""
        for (server in listOf(first, second)) server.txs[receive[0]] = tx
        electrumServer().use { fake ->
            val pool = ElectrumPool(servers = listOf(ElectrumServer("localhost", Trust.Pinned(TestIdentities.server.spkiSha256), port = fake.port)))
            val seen = mutableListOf<Long>()

            val snapshot = scanAccount(
                ref, this.scheduler(), Priority.VISIBLE, nowMs = 1L, detail = true, electrum = pool,
                onTxs = { _, _, tipHeight -> seen += tipHeight },
            )

            assertEquals(block, snapshot.tipHeight)
            assertEquals(1L, snapshot.confirmations(snapshot.transactions.single()), "the transaction is in the tip block, not pending")
            assertTrue(seen.all { it >= block }, "the stored history is counted from a tip that is not below its blocks: $seen")
        }
    }

    @Test
    fun electrumReadsTheAccountWhileEveryEsploraProviderIsDown() = runBlocking {
        first.status = 500
        second.status = 429
        electrumServer().use { fake ->
            val pool = ElectrumPool(servers = listOf(ElectrumServer("localhost", Trust.Pinned(TestIdentities.server.spkiSha256), port = fake.port)))

            val snapshot = scanAccount(ref, this.scheduler(), Priority.VISIBLE, nowMs = 1L, electrum = pool)

            assertEquals(120_000L, snapshot.confirmedSats)
            assertEquals(ELECTRUM_TIP, snapshot.tipHeight)
        }
    }

    @Test
    fun aPoolThatCannotConnectIsReadFromEsplora() = runBlocking {
        fund(sats = 120_000L)
        val unreachable = ElectrumPool(
            servers = listOf(ElectrumServer("localhost", Trust.Authority)),
            open = { _ -> throw ElectrumError.Transport("refused") },
        )

        val snapshot = scanAccount(ref, this.scheduler(), Priority.VISIBLE, nowMs = 1L, electrum = unreachable)

        assertEquals(120_000L, snapshot.confirmedSats)
        assertEquals(1, snapshot.utxos.size)
        assertTrue(first.statsRequests().isNotEmpty(), "Esplora read the account")
    }

    @Test
    fun aServerThatRefusesABatchIsReadFromEsplora() = runBlocking {
        fund(sats = 120_000L)
        electrumServer(refused = "blockchain.scripthash.get_history").use { fake ->
            val pool = ElectrumPool(servers = listOf(ElectrumServer("localhost", Trust.Pinned(TestIdentities.server.spkiSha256), port = fake.port)))

            val snapshot = scanAccount(ref, this.scheduler(), Priority.VISIBLE, nowMs = 1L, electrum = pool)

            assertEquals(120_000L, snapshot.confirmedSats)
            assertEquals(1, snapshot.utxos.size)
            assertTrue(first.statsRequests().isNotEmpty(), "Esplora read the account")
        }
    }

    @Test
    fun theFallbackAfterAFailedElectrumReadAsksEsploraForEveryAddress() = runBlocking {
        fund(sats = 120_000L)
        // Electrum answers the walk (index 1 unused, below the used index 2), then fails on the unspent outputs.
        electrumServer(refused = "blockchain.scripthash.listunspent").use { fake ->
            val pool = ElectrumPool(servers = listOf(ElectrumServer("localhost", Trust.Pinned(TestIdentities.server.spkiSha256), port = fake.port)))

            val snapshot = scanAccount(ref, this.scheduler(), Priority.VISIBLE, nowMs = 1L, electrum = pool)

            assertEquals(120_000L, snapshot.confirmedSats)
            val asked = first.statsRequests() + second.statsRequests()
            val walked = receive.take(BtcAccount.GAP_LIMIT + 1)
            assertEquals(walked, walked.filter { it in asked }, "Esplora was asked for every address of the fallback walk")
        }
    }

    /**
     * A scan whose Electrum server answers as [electrumServer] does, except where [override] answers. Esplora holds 70,000 sats at receive index 0,
     * and Electrum 120,000, so the confirmed balance shows which source the scan read.
     */
    private suspend fun scanWithElectrum(override: (method: String, index: Int?) -> Answer?): BtcSnapshot = coroutineScope {
        fund(sats = 70_000L)
        electrumServer(override = override).use { fake ->
            val pool = ElectrumPool(servers = listOf(ElectrumServer("localhost", Trust.Pinned(TestIdentities.server.spkiSha256), port = fake.port)))
            scanAccount(ref, scheduler(), Priority.VISIBLE, nowMs = 1L, electrum = pool)
        }
    }

    /** An Electrum `get_balance` answer for receive index 0 of [confirmed] and [unconfirmed]; the other indexes answer as [electrumServer]. */
    private fun balanceAtIndex0(confirmed: Long, unconfirmed: Long): (String, Int?) -> Answer? = { method, index ->
        if (method == "blockchain.scripthash.get_balance" && index == 0) {
            Answer.Reply(
                buildJsonObject {
                    put("confirmed", JsonPrimitive(confirmed))
                    put("unconfirmed", JsonPrimitive(unconfirmed))
                },
            )
        } else {
            null
        }
    }

    @Test
    fun electrumBalanceRefusesAnAmountOutsideTheCoinSupply() = runBlocking {
        val refused = listOf(SUPPLY + 1 to 0L, -1L to 0L, SUPPLY to -SUPPLY - 1, 0L to SUPPLY + 1, SUPPLY to 1L)
        for ((confirmed, unconfirmed) in refused) {
            val snapshot = scanWithElectrum(balanceAtIndex0(confirmed, unconfirmed))
            assertEquals(70_000L, snapshot.confirmedSats, "confirmed $confirmed, unconfirmed $unconfirmed: the Electrum answer is unreadable, Esplora is read")
        }
        // The bounds themselves are amounts: the whole supply confirmed, and a pending spend of all of it. Index 2 has nothing pending here, so the
        // account's confirmed plus pending is the supply itself, not past it.
        val atSupply = scanWithElectrum { method, index ->
            if (method == "blockchain.scripthash.get_balance" && index == 2) {
                Answer.Reply(buildJsonObject { put("confirmed", JsonPrimitive(0L)); put("unconfirmed", JsonPrimitive(0L)) })
            } else {
                balanceAtIndex0(SUPPLY, 0L)(method, index)
            }
        }
        assertEquals(SUPPLY, atSupply.confirmedSats)
        val spentInMempool = scanWithElectrum(balanceAtIndex0(SUPPLY, -SUPPLY))
        assertEquals(SUPPLY, spentInMempool.confirmedSats)
        assertEquals(-SUPPLY + 30_000L, spentInMempool.unconfirmedSats)
    }

    @Test
    fun electrumUnspentRefusesAnAmountOutsideTheCoinSupply() = runBlocking {
        fun unspentAtIndex0(sats: Long): (String, Int?) -> Answer? = { method, index ->
            if (method == "blockchain.scripthash.listunspent" && index == 0) {
                Answer.Reply(JsonArray(listOf(unspentItem("a".repeat(64), vout = 0, height = 850_000, sats = sats))))
            } else {
                null
            }
        }
        for (sats in listOf(SUPPLY + 1, -1L)) {
            val snapshot = scanWithElectrum(unspentAtIndex0(sats))
            assertEquals(70_000L, snapshot.confirmedSats, "value $sats: the Electrum answer is unreadable, Esplora is read")
            assertEquals(listOf(70_000L), snapshot.utxos.map { it.valueSats })
        }
        // Index 2 lists nothing here, so the unspent total is the supply itself, not past it (issue #2276).
        val onlyIndex0 = unspentAtIndex0(SUPPLY)
        val atSupply = scanWithElectrum { method, index ->
            if (method == "blockchain.scripthash.listunspent" && index == 2) Answer.Reply(JsonArray(emptyList())) else onlyIndex0(method, index)
        }
        assertEquals(120_000L, atSupply.confirmedSats)
        assertEquals(listOf(SUPPLY), atSupply.utxos.map { it.valueSats })
    }

    @Test
    fun electrumHistoryRefusesAnAmountOutsideTheCoinSupply() = runBlocking {
        fun feeAtIndex2(fee: Long): (String, Int?) -> Answer? = { method, index ->
            if (method == "blockchain.scripthash.get_history" && index == 2) {
                Answer.Reply(JsonArray(listOf(historyItem("b".repeat(64), 0, fee = fee))))
            } else {
                null
            }
        }
        for (fee in listOf(SUPPLY + 1, -1L)) {
            assertEquals(70_000L, scanWithElectrum(feeAtIndex2(fee)).confirmedSats, "fee $fee: the Electrum answer is unreadable, Esplora is read")
        }
        assertEquals(120_000L, scanWithElectrum(feeAtIndex2(SUPPLY)).confirmedSats)
        assertEquals(120_000L, scanWithElectrum(feeAtIndex2(0L)).confirmedSats)
    }

    @Test
    fun addressReadingRefusesAnAmountOutsideTheCoinSupply() {
        val refused = listOf(SUPPLY + 1 to 0L, -1L to 0L, 0L to -SUPPLY - 1, SUPPLY to -SUPPLY - 1, 0L to SUPPLY + 1, SUPPLY to 1L)
        for ((confirmed, unconfirmed) in refused) {
            assertFailsWith<IllegalArgumentException>("confirmed $confirmed, unconfirmed $unconfirmed") {
                AddressReading(used = true, confirmedSats = confirmed, unconfirmedSats = unconfirmed)
            }
        }
        for ((confirmed, unconfirmed) in listOf(0L to 0L, SUPPLY to 0L, SUPPLY to -SUPPLY, 0L to SUPPLY)) {
            assertEquals(confirmed + unconfirmed, AddressReading(used = true, confirmedSats = confirmed, unconfirmedSats = unconfirmed).balance)
        }
    }

    @Test
    fun aCombinedBalanceBelowZeroIsRefusedOnEveryPath() = runBlocking {
        // Each side is inside its range, and their sum is below zero.
        assertEquals(70_000L, scanWithElectrum(balanceAtIndex0(100L, -101L)).confirmedSats, "Electrum: the answer is unreadable, Esplora is read")
        assertFailsWith<IllegalArgumentException> { AddressReading(used = true, confirmedSats = 100L, unconfirmedSats = -101L) }
        assertFailsWith<EsploraException> {
            EsploraParse.addressStats(addressJson(chain = side(fundedSum = 100, txCount = 1), mempool = side(spentSum = 101, txCount = 1)))
        }
        Unit
    }

    /**
     * A complete scan stores 120,000 sats on receive address 0. Then [change] sets what both servers answer, and the next scan of the account must
     * fail as unreadable, with the words of any failed scan, and leave the stored scan as it was.
     */
    private suspend fun CoroutineScope.assertUnreadableAndStoredScanStays(change: () -> Unit) {
        fund(sats = 120_000L)
        val store = storeOf()
        val job = QueuedJob(1L, ScanJob("wallet-1", ref.account.network.networkId(), ref.key, Priority.FOREGROUND))
        scanJob(job, listOf(ref), scheduler(), store, AddressStatsCache(), nowMs = { 1_000L }, step = {})
        val stored = store.snapshot(ref.key)
        assertEquals(120_000L, stored?.confirmedSats)

        change()
        val failed = assertFailsWith<ProviderError.Unreadable> {
            scanJob(job, listOf(ref), scheduler(), store, AddressStatsCache(), nowMs = { 2_000L }, step = {})
        }

        assertEquals(ScanRunner.messageOf(Exception()), ScanRunner.messageOf(failed), "no new text: the words of any failed scan")
        assertEquals(stored, store.snapshot(ref.key), "the stored scan stays")
    }

    @Test
    fun aScanWhoseTotalLeavesTheCoinSupplyIsUnreadable() = runBlocking {
        // Receive addresses 0 and 2 each hold the whole supply: each reading is an amount, and their sum is not.
        assertUnreadableAndStoredScanStays {
            for (server in listOf(first, second)) {
                server.stats[account.receiveAddress(0)] = addressJson(chain = side(fundedSum = SUPPLY, fundedCount = 1, txCount = 1))
                server.stats[account.receiveAddress(2)] = addressJson(chain = side(fundedSum = SUPPLY, fundedCount = 1, txCount = 1))
            }
        }
        // Electrum: the whole supply confirmed at index 0, and its fake's 30,000 sats pending at index 2.
        assertFailsWith<ProviderError.Unreadable> {
            scanWithElectrum { method, index ->
                if (method == "blockchain.scripthash.get_balance" && index == 2) {
                    Answer.Reply(buildJsonObject { put("confirmed", JsonPrimitive(SUPPLY)); put("unconfirmed", JsonPrimitive(0L)) })
                } else {
                    balanceAtIndex0(SUPPLY, 0L)(method, index)
                }
            }
        }
        // The sum is exact: a sum past Long.MAX_VALUE that a 64-bit sum would wrap back to 0, or below 0, is no amount.
        assertNull(sumSats(listOf(Long.MAX_VALUE, Long.MAX_VALUE, 2L)))
        assertNull(sumSats(listOf(-1L)))
        assertNull(sumUnconfirmedSats(listOf(-SUPPLY, -1L)))
        assertNull(sumUnconfirmedSats(listOf(SUPPLY, 1L)))

        // No false refusal: two addresses that hold the supply together, and a pending spend of all of it.
        for (server in listOf(first, second)) {
            server.stats[account.receiveAddress(0)] = addressJson(chain = side(fundedSum = SUPPLY - 1, fundedCount = 1, txCount = 1))
            server.stats[account.receiveAddress(2)] = addressJson(chain = side(fundedSum = 1, fundedCount = 1, txCount = 1))
        }
        assertEquals(SUPPLY, scanAccount(ref, this.scheduler(), Priority.VISIBLE, nowMs = 3_000L).confirmedSats)
        assertEquals(-SUPPLY, sumUnconfirmedSats(listOf(-SUPPLY + 1, -1L)))
        assertEquals(0L, sumSats(emptyList()))
    }

    @Test
    fun aScanWhoseUnconfirmedTotalLeavesTheCoinSupplyIsUnreadable() = runBlocking {
        // Receive addresses 0 and 2 each have the whole supply pending in: each reading is in range, and their pending sum is not. Below minus the
        // supply cannot be reached: each balance is at least 0, so such a pending sum needs a confirmed sum above the supply, which is refused first.
        assertUnreadableAndStoredScanStays {
            for (server in listOf(first, second)) {
                server.stats[account.receiveAddress(0)] = addressJson(chain = side(txCount = 1), mempool = side(fundedSum = SUPPLY, fundedCount = 1, txCount = 1))
                server.stats[account.receiveAddress(2)] = addressJson(chain = side(txCount = 1), mempool = side(fundedSum = SUPPLY, fundedCount = 1, txCount = 1))
            }
        }
        // Electrum: the whole supply pending at index 0 and at index 2.
        assertFailsWith<ProviderError.Unreadable> {
            scanWithElectrum { method, index ->
                if (method == "blockchain.scripthash.get_balance" && index == 2) {
                    Answer.Reply(buildJsonObject { put("confirmed", JsonPrimitive(0L)); put("unconfirmed", JsonPrimitive(SUPPLY)) })
                } else {
                    balanceAtIndex0(0L, SUPPLY)(method, index)
                }
            }
        }

        // No false refusal: two addresses whose pending sum is the supply itself.
        for (server in listOf(first, second)) {
            server.stats[account.receiveAddress(0)] = addressJson(chain = side(txCount = 1), mempool = side(fundedSum = SUPPLY - 1, fundedCount = 1, txCount = 1))
            server.stats[account.receiveAddress(2)] = addressJson(chain = side(txCount = 1), mempool = side(fundedSum = 1, fundedCount = 1, txCount = 1))
        }
        assertEquals(SUPPLY, scanAccount(ref, this.scheduler(), Priority.VISIBLE, nowMs = 3_000L).unconfirmedSats)
    }

    @Test
    fun aScanWhoseCombinedTotalLeavesTheCoinSupplyIsUnreadable() = runBlocking {
        // Receive address 0 holds the whole supply confirmed and address 2 has 1 sat pending in: each reading, the confirmed sum and the pending sum
        // are in range, and confirmed plus pending is not. A stored scan with such a total reads as no scan yet, so the fresh scan must not store it.
        assertUnreadableAndStoredScanStays {
            for (server in listOf(first, second)) {
                server.stats[account.receiveAddress(0)] = addressJson(chain = side(fundedSum = SUPPLY, fundedCount = 1, txCount = 1))
                server.stats[account.receiveAddress(2)] = addressJson(chain = side(txCount = 1), mempool = side(fundedSum = 1, fundedCount = 1, txCount = 1))
            }
        }
        // Electrum: the whole supply confirmed at index 0, and 1 sat pending at index 2.
        assertFailsWith<ProviderError.Unreadable> {
            scanWithElectrum { method, index ->
                if (method == "blockchain.scripthash.get_balance" && index == 2) {
                    Answer.Reply(buildJsonObject { put("confirmed", JsonPrimitive(0L)); put("unconfirmed", JsonPrimitive(1L)) })
                } else {
                    balanceAtIndex0(SUPPLY, 0L)(method, index)
                }
            }
        }

        // No false refusal: confirmed plus pending equal to the supply itself is read.
        for (server in listOf(first, second)) {
            server.stats[account.receiveAddress(0)] = addressJson(chain = side(fundedSum = SUPPLY - 1, fundedCount = 1, txCount = 1))
            server.stats[account.receiveAddress(2)] = addressJson(chain = side(txCount = 1), mempool = side(fundedSum = 1, fundedCount = 1, txCount = 1))
        }
        val read = scanAccount(ref, this.scheduler(), Priority.VISIBLE, nowMs = 3_000L)
        assertEquals(SUPPLY, read.confirmedSats + read.unconfirmedSats)
    }

    @Test
    fun aScanWhoseUnspentTotalLeavesTheCoinSupplyIsUnreadable() = runBlocking {
        fun outputs(vararg sats: Long) = sats.withIndex().joinToString(",", "[", "]") { (vout, value) ->
            """{"txid":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","vout":$vout,"value":$value,"status":{"confirmed":true,"block_height":850000,"block_hash":"${"b".repeat(64)}"}}"""
        }
        // Address 0 lists two outputs of the whole supply each: each is an amount, and their sum is not.
        assertUnreadableAndStoredScanStays {
            for (server in listOf(first, second)) server.utxos[account.receiveAddress(0)] = outputs(SUPPLY, SUPPLY)
        }
        // Electrum: the whole supply at index 0, and its fake's 30,000 sats at index 2.
        assertFailsWith<ProviderError.Unreadable> {
            scanWithElectrum { method, index ->
                if (method == "blockchain.scripthash.listunspent" && index == 0) {
                    Answer.Reply(JsonArray(listOf(unspentItem("a".repeat(64), vout = 0, height = 850_000, sats = SUPPLY))))
                } else {
                    null
                }
            }
        }

        // No false refusal: outputs that add up to the supply itself.
        for (server in listOf(first, second)) server.utxos[account.receiveAddress(0)] = outputs(SUPPLY - 1, 1L)
        val atSupply = scanAccount(ref, this.scheduler(), Priority.VISIBLE, nowMs = 3_000L)
        assertEquals(listOf(SUPPLY - 1, 1L), atSupply.utxos.map { it.valueSats })
    }

    @Test
    fun aScanWithATransactionTotalOutsideTheCoinSupplyIsUnreadable() = runBlocking {
        val mine = account.receiveAddress(0)
        val stranger = account.receiveAddress(40)
        fun tx(inputs: List<Long>, outputs: List<Long>) = EsploraTx(
            txid = "c".repeat(64),
            inputs = inputs.map { EsploraInput(EsploraPrevout(mine, it)) } + EsploraInput(EsploraPrevout(stranger, 1_000L)),
            outputs = outputs.map { EsploraOutput(mine, it) } + EsploraOutput(stranger, 500L),
            blockHeight = 850_000L,
            blockTimeSec = 1L,
        )
        // Received or spent past the supply: each amount is one, and their sum is not.
        assertFailsWith<ProviderError.Unreadable> { netSats(tx(inputs = emptyList(), outputs = listOf(SUPPLY, SUPPLY)), setOf(mine)) }
        assertFailsWith<ProviderError.Unreadable> { netSats(tx(inputs = listOf(SUPPLY, SUPPLY), outputs = emptyList()), setOf(mine)) }
        // A server that lists such a transaction for the open account: the scan is unreadable. The Esplora parse refuses that answer before any
        // sum (EsploraParse.checkTotals), so this half held before issue #2276; netSats above is the sum that the scan itself takes.
        fund(sats = 120_000L)
        val json = """[{"txid":"cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc","vin":[],"vout":[{"scriptpubkey_address":"$mine","value":$SUPPLY},""" +
            """{"scriptpubkey_address":"$mine","value":$SUPPLY}],"status":{"confirmed":true,"block_height":850000,"block_hash":"${"b".repeat(64)}","block_time":1}}]"""
        for (server in listOf(first, second)) server.txs[mine] = json
        assertFailsWith<ProviderError.Unreadable> { scanAccount(ref, this.scheduler(), Priority.FOREGROUND, nowMs = 1L, detail = true) }

        // No false refusal: received and spent totals at the supply itself.
        assertEquals(SUPPLY, netSats(tx(inputs = emptyList(), outputs = listOf(SUPPLY - 1, 1L)), setOf(mine)))
        assertEquals(-SUPPLY, netSats(tx(inputs = listOf(SUPPLY - 1, 1L), outputs = emptyList()), setOf(mine)))
    }

    @Test
    fun thePublicElectrumServersAreNotUsedForAnOwnerServerOrForTestnet() {
        val pool = ElectrumPool(servers = emptyList())
        assertSame(pool, publicElectrumFor(pool, BtcNetwork.MAINNET, owned = emptySet()))
        assertNull(publicElectrumFor(pool, BtcNetwork.MAINNET, owned = setOf(BtcNetwork.MAINNET)))
        assertNull(publicElectrumFor(pool, BtcNetwork.TESTNET4, owned = emptySet()))
    }
}
