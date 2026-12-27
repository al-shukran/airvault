package app.lumio.btc

import app.airvault.chains.bitcoin.signer.BtcParsedScripts
import app.airvault.chains.bitcoin.signer.BtcPsbt
import app.airvault.core.islands.PairedSignature
import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcCoin
import app.lensly.core.btc.BtcFixtures
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lensly.core.wallet.WalletKeyAccess
import app.lensly.core.wallet.toHex
import app.lumio.BroadcastRecorder
import app.lumio.acceptedSignature
import app.lumio.data.Clock
import app.lumio.data.MonotonicClock
import app.lumio.data.cache.DEFAULT_SHORT_TTL_MS
import app.lumio.data.config.Limits
import app.lumio.data.config.ProviderConfig
import app.lumio.data.electrum.Answer
import app.lumio.data.electrum.ElectrumPool
import app.lumio.data.electrum.ElectrumServer
import app.lumio.data.electrum.FakeElectrum
import app.lumio.data.electrum.TestIdentities
import app.lumio.data.electrum.Trust
import app.lumio.data.electrum.TrustedIdentity
import app.lumio.data.electrum.scripthash
import app.lumio.data.esplora.BlockstreamProvider
import app.lumio.data.esplora.MempoolProvider
import app.lumio.data.net.NetworkId
import app.lumio.data.provider.Http
import app.lumio.data.provider.Kind
import app.lumio.data.provider.OpKey
import app.lumio.data.provider.Provider
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.Request
import app.lumio.data.provider.Trait
import app.lumio.data.sched.Priority
import app.lumio.data.sched.Scheduler
import app.lumio.pair.PairFixtures
import com.sparrowwallet.hummingbird.URDecoder
import fr.acinq.bitcoin.Transaction
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * Zero-delay test limits. Esplora's production limit of 3 requests a second would pace a scan of 40 addresses to about 11 s of real time. The
 * production limits stay as they are; these only let the tests' scans finish at once.
 */
private val FAST_LIMITS = Limits(rps = 1_000.0, burst = 1_000, maxConcurrent = 8)

/** The block that the fixtures list their confirmed outputs in, at height 850,000. The local Esplora reports it there unless a test says otherwise. */
private val LISTED_BLOCK = "d".repeat(64)

/** A provider that is down: every request fails as a transient error, as a server's 500 does. */
private class DownProvider : Provider {
    override val id = "down"
    override val kind = Kind.DATA
    override val traits: Set<Trait> = setOf(Trait.KEYLESS)

    override fun supports(net: NetworkId, op: OpKey, cfg: ProviderConfig): Boolean = true

    override fun defaultLimits(cfg: ProviderConfig): Limits = FAST_LIMITS

    override suspend fun <T> execute(req: Request<T>, cfg: ProviderConfig, http: Http): T = throw ProviderError.Transient()
}

/**
 * The spend walk and the broadcast over a local Esplora. [FakeEsplora] answers the history, the UTXO and the tip. This test adds the raw
 * transaction of `GET /tx/{txid}/hex` and the `POST /tx` broadcast, and records every posted body. Nothing reaches the network.
 */
class BtcSendNetworkTest {
    @get:Rule
    internal val trusted = TrustedIdentity(TestIdentities.server)

    private val testnet4 = BtcNetwork.TESTNET4
    private val account = BtcAccount.fromSeed(PairFixtures.seed, testnet4, ScriptType.NATIVE_SEGWIT)
    private val watch = account.watchOnly()
    private val fake = FakeEsplora()
    private val raw = mutableMapOf<String, String>()
    private val posted = CopyOnWriteArrayList<String>()
    /** The answer to each `POST /tx`, given the posted body. A test sets it, so the default refuses. */
    private var answerToPost: (String) -> MockResponse = { MockResponse.Builder().code(500).build() }
    private val server = MockWebServer()

    /** The answer to each indexer lookup, given its path. A test sets it, so the default is a server error. */
    private var ordAnswer: (String) -> MockResponse = { MockResponse.Builder().code(500).build() }
    private val ordAsked = CopyOnWriteArrayList<String>()

    @Before
    fun start() {
        fake.blocks[850_000L] = LISTED_BLOCK
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.target
                val parts = path.split("/")
                return when {
                    request.method == "POST" && path == "/api/tx" -> {
                        val body = request.body?.utf8().orEmpty()
                        posted += body
                        answerToPost(body)
                    }
                    parts.size == 5 && parts[2] == "tx" && parts[4] == "hex" ->
                        raw[parts[3]]?.let { MockResponse.Builder().body(it).build() } ?: MockResponse.Builder().code(404).build()
                    path.startsWith("/ord/") -> {
                        ordAsked += path
                        ordAnswer(path)
                    }
                    else -> fake.dispatch(request)
                }
            }
        }
        server.start()
    }

    @After
    fun stop() {
        server.close()
    }

    private fun CoroutineScope.scheduler(): Scheduler = Scheduler(
        providers = listOf(MempoolProvider(bases = mapOf("testnet4" to server.url("/api").toString()))),
        configs = { mapOf("mempool" to ProviderConfig(limits = FAST_LIMITS)) },
        http = Http(OkHttpClient()),
        clock = MonotonicClock,
        random = Random(11),
        scope = this,
    )

    /**
     * A scheduler in virtual time. Its clock and its waits are the test's, so a retry, a backoff or a circuit that stays open for a minute
     * runs at once. Only providers that answer in-process may use it: a real socket is not in virtual time.
     */
    private fun TestScope.virtualScheduler(vararg providers: Provider): Scheduler = Scheduler(
        providers = providers.toList(),
        configs = { emptyMap() },
        http = Http(OkHttpClient()),
        clock = Clock { testScheduler.currentTime },
        random = Random(11),
        scope = this,
    )

    /** A funding of 100,000 sat to receive address 0, served as a confirmed output with its raw transaction. */
    private fun fund(): BtcFixtures.Spend {
        val funding = BtcFixtures.funding(account, 0, 0, 100_000L)
        raw[funding.txid.toString()] = Transaction.write(funding).toHex()
        val address = watch.receiveAddress(0)
        fake.stats[address] = addressJson(chain = side(fundedSum = 100_000L, fundedCount = 1, txCount = 1))
        fake.utxos[address] = """[{"txid":"${funding.txid}","vout":0,"value":100000,"status":{"confirmed":true,"block_height":850000,"block_hash":"$LISTED_BLOCK"}}]"""
        return BtcFixtures.Spend(funding, account, 0, 0)
    }

    /** Receive address 0 listed as holding one confirmed output of 100,000 sat, whose raw transaction pays [rawValue] at that output. */
    private fun fundListedAt100kWithRawValue(rawValue: Long) {
        val funding = BtcFixtures.funding(account, 0, 0, rawValue)
        raw[funding.txid.toString()] = Transaction.write(funding).toHex()
        val address = watch.receiveAddress(0)
        fake.stats[address] = addressJson(chain = side(fundedSum = 100_000L, fundedCount = 1, txCount = 1))
        fake.utxos[address] = """[{"txid":"${funding.txid}","vout":0,"value":100000,"status":{"confirmed":true,"block_height":850000,"block_hash":"$LISTED_BLOCK"}}]"""
    }

    private fun assertPreviousTransactionUnreadable(rawValue: Long) = runBlocking<Unit> {
        fundListedAt100kWithRawValue(rawValue)
        val error = assertFailsWith<BtcReadException> { BtcSend.spendable(watch, scheduler()) }
        assertEquals(BtcReadStep.PREVIOUS_TRANSACTIONS, error.step)
        assertTrue(error.failure is ProviderError.Unreadable, error.failure.toString())
    }

    @Test
    fun aPreviousOutputAboveTheCoinSupplyIsUnreadable() = assertPreviousTransactionUnreadable(MAX_SATS + 1)

    @Test
    fun aNegativePreviousOutputIsUnreadable() = assertPreviousTransactionUnreadable(-2L)

    @Test
    fun aPreviousOutputThatDiffersFromTheListedValueIsUnreadable() = assertPreviousTransactionUnreadable(100_001L)

    /** Receive addresses 0 and 1 each listed as holding one confirmed output, of [first] and [second] sat, with their raw transactions. */
    private fun fundTwoAddresses(first: Long, second: Long) {
        listOf(first, second).forEachIndexed { index, value ->
            val funding = BtcFixtures.funding(account, 0, index, value)
            raw[funding.txid.toString()] = Transaction.write(funding).toHex()
            val address = watch.receiveAddress(index)
            fake.stats[address] = addressJson(chain = side(fundedSum = value, fundedCount = 1, txCount = 1))
            fake.utxos[address] = """[{"txid":"${funding.txid}","vout":0,"value":$value,"status":{"confirmed":true,"block_height":850000,"block_hash":"$LISTED_BLOCK"}}]"""
        }
    }

    @Test
    fun coinsThatAddUpPastTheCoinSupplyAreUnreadableNotZeroAvailable() = runBlocking<Unit> {
        // Each coin is an amount; their sum is not. Decision (2026-12-08, #2276): an unreadable answer, never "0 BTC available".
        fundTwoAddresses(MAX_SATS, 1_000_000L)
        val error = assertFailsWith<BtcReadException> { BtcSend.spendable(watch, scheduler()) }
        assertEquals(BtcReadStep.UNSPENT_OUTPUTS, error.step)
        assertTrue(error.failure is ProviderError.Unreadable, error.failure.toString())
    }

    @Test
    fun coinsThatAddUpToTheCoinSupplyAreAvailable() = runBlocking<Unit> {
        fundTwoAddresses(MAX_SATS - 1_000_000L, 1_000_000L)
        assertEquals(MAX_SATS, BtcSend.spendable(watch, scheduler()).availableSats)
    }

    /** A plan that spends the funding and its signed transaction, as Lensly answers it. */
    private fun signedSend(): Pair<BtcSendPlan, PairedSignature<BtcSignedSend>> {
        val spend = fund()
        val coin = BtcCoin(spend.funding, 0, 0, 0)
        val recipient = BtcAccount.fromSeed(PairFixtures.seed, testnet4, ScriptType.NATIVE_SEGWIT, accountIndex = 1).receiveAddress(5)
        val plan = BtcSend.plan(watch, BtcSpendable(listOf(coin), nextChangeIndex = 0), recipient, 30_000L, 2.0)
        val tx = BtcSend.signed(plan, URDecoder.decode(BtcFixtures.signerOf(account, PairFixtures.seed).sign(plan.psbt, BtcParsedScripts.of(plan.psbt), WalletKeyAccess(PairFixtures.seed)).ur))
        return plan to tx
    }

    @Test
    fun theSpendableCoinsAreTheConfirmedOutputsWithTheirKeyAndTheFirstUnusedChangeAddress() = runBlocking<Unit> {
        fund()
        // Change address 0 has been used before, and it holds nothing now, so the next change goes to index 1.
        fake.stats[watch.changeAddress(0)] = addressJson(chain = side(txCount = 1))

        val spendable = BtcSend.spendable(watch, scheduler())

        assertEquals(1, spendable.coins.size)
        assertEquals(100_000L, spendable.coins[0].valueSats)
        assertEquals(0, spendable.coins[0].branch)
        assertEquals(0, spendable.coins[0].index)
        assertEquals(1, spendable.nextChangeIndex)
    }

    @Test
    fun aSignedTransactionIsPostedAsHexAndItsIdIsChecked() = runBlocking<Unit> {
        val (_, signed) = signedSend()
        val tx = signed.value.tx
        posted.clear()
        answerToPost = { MockResponse.Builder().body("${tx.txid}\n").build() }

        val txid = BtcSend.broadcast(scheduler(), signed)

        assertEquals(tx.txid.toString(), txid)
        assertEquals(listOf(Transaction.write(tx).toHex()), posted.toList())
    }

    /** An accepted value that holds plan B with the signed bytes of plan A is never sent: nothing reaches the network. */
    @Test
    fun aSignedSendOfAnotherPlanIsNeverSent() = runBlocking<Unit> {
        val (planA, signedA) = signedSend()
        val planB = BtcSend.plan(watch, BtcSpendable(planA.coins, nextChangeIndex = 0), planA.recipient, 40_000L, 2.0)
        val recorder = BroadcastRecorder { signedA.value.tx.txid.toString() }
        val planBWithBytesOfA = acceptedSignature(BtcSignedSend(planB, signedA.value.tx))

        assertFailsWith<IllegalStateException> { BtcSend.broadcast(recorder.scheduler(this), planBWithBytesOfA) }

        assertEquals(0, recorder.sent.size)
    }

    /** The broadcast goes to the network of the plan the signature was accepted for. */
    @Test
    fun theBroadcastUsesTheNetworkOfItsPlan() = runBlocking<Unit> {
        val (plan, signed) = signedSend()
        val recorder = BroadcastRecorder { signed.value.tx.txid.toString() }

        BtcSend.broadcast(recorder.scheduler(this), signed)

        assertEquals(plan.network.networkId(), recorder.sent.single().net)
    }

    @Test
    fun aServerThatReportsAnotherIdIsRefused() = runBlocking<Unit> {
        val (_, tx) = signedSend()
        answerToPost = { MockResponse.Builder().body("${"f".repeat(64)}\n").build() }
        assertFailsWith<IllegalArgumentException> { BtcSend.broadcast(scheduler(), tx) }
    }

    @Test
    fun aServerThatRefusesTheTransactionFailsTheBroadcast() = runBlocking<Unit> {
        val (_, tx) = signedSend()
        answerToPost = { MockResponse.Builder().code(400).body("bad-txns-inputs-missingorspent").build() }
        val error = assertFailsWith<BtcReadException> { BtcSend.broadcast(scheduler(), tx) }
        assertEquals(BtcReadStep.BROADCAST, error.step)
        assertTrue(error.message.orEmpty().contains("sending the transaction"), error.message)
    }

    @Test
    fun aSendAfterAScanAsksTheServerForNoAddressHistory() = runBlocking<Unit> {
        fund()
        val memo = ConcurrentHashMap<String, MemoStats>()
        val scheduler = scheduler()
        scanAccount(BtcAccountRef("wallet-1", watch), scheduler, Priority.VISIBLE, nowMs = 1_000L, memo = memo)
        fake.paths.clear()

        val spendable = BtcSend.spendable(watch, scheduler, memo, nowMs = 1_000L + 5_000L)

        assertEquals(1, spendable.coins.size)
        assertEquals(
            listOf(watch.changeAddress(0)),
            fake.statsRequests(),
            "the scan read every address a minute ago, so the send asks only for the change address that it pays to",
        )
    }

    @Test
    fun aStaleUnusedReadingOfTheChangeAddressIsAskedAgain() = runBlocking<Unit> {
        fund()
        val memo = ConcurrentHashMap<String, MemoStats>()
        val scheduler = scheduler()
        scanAccount(BtcAccountRef("wallet-1", watch), scheduler, Priority.VISIBLE, nowMs = 1_000L, memo = memo)
        // Another send has paid change to address 0 since the scan, and the scan's reading of it, within the TTL, still says unused.
        fake.stats[watch.changeAddress(0)] = addressJson(mempool = side(txCount = 1))

        val spendable = BtcSend.spendable(watch, scheduler, memo, nowMs = 1_000L + 5_000L)

        assertEquals(1, spendable.nextChangeIndex)
    }

    @Test
    fun twoSendsWithinTheTtlNeverPayChangeToTheSameAddress() = runBlocking<Unit> {
        fund()
        val memo = ConcurrentHashMap<String, MemoStats>()
        val scheduler = scheduler()
        val recipient = BtcAccount.fromSeed(PairFixtures.seed, testnet4, ScriptType.NATIVE_SEGWIT, accountIndex = 1).receiveAddress(5)

        val first = BtcSend.plan(watch, BtcSend.spendable(watch, scheduler, memo, nowMs = 1_000L), recipient, 30_000L, 2.0)
        // The server has not listed the first send yet, so only the reservation tells the second one.
        BtcSend.reserveChange(first, memo, nowMs = 2_000L)
        val second = BtcSend.plan(watch, BtcSend.spendable(watch, scheduler, memo, nowMs = 3_000L), recipient, 30_000L, 2.0)

        assertEquals(0, first.changeIndex)
        assertEquals(1, second.changeIndex)
    }

    /** A broadcast send's change address, reserved at [reservedMs], then a refresh at [refreshMs] while the server lists nothing of the send. */
    private suspend fun CoroutineScope.reserveThenRefresh(memo: ConcurrentHashMap<String, MemoStats>, refreshMs: Long, electrum: ElectrumPool? = null): BtcSendPlan {
        val recipient = BtcAccount.fromSeed(PairFixtures.seed, testnet4, ScriptType.NATIVE_SEGWIT, accountIndex = 1).receiveAddress(5)
        val first = BtcSend.plan(watch, BtcSend.spendable(watch, scheduler(), memo, nowMs = 1_000L), recipient, 30_000L, 2.0)
        BtcSend.reserveChange(first, memo, nowMs = 2_000L)
        scanAccount(BtcAccountRef("wallet-1", watch), scheduler(), Priority.VISIBLE, nowMs = refreshMs, memo = memo, electrum = electrum)
        return first
    }

    @Test
    fun aRefreshBeforeTheServerListsTheSendKeepsItsChangeAddressReserved() = runBlocking<Unit> {
        fund()
        val memo = ConcurrentHashMap<String, MemoStats>()
        val first = reserveThenRefresh(memo, refreshMs = 3_000L)

        val second = BtcSend.plan(watch, BtcSend.spendable(watch, scheduler(), memo, nowMs = 4_000L), first.recipient, 30_000L, 2.0)

        assertEquals(0, first.changeIndex)
        assertEquals(1, second.changeIndex)
    }

    @Test
    fun aRefreshThatTheServerAnswersWithTheSendReleasesTheReservationToTheServersReading() = runBlocking<Unit> {
        fund()
        val memo = ConcurrentHashMap<String, MemoStats>()
        reserveThenRefresh(memo, refreshMs = 3_000L)
        fake.stats[watch.changeAddress(0)] = addressJson(mempool = side(fundedCount = 1, fundedSum = 25_000L, txCount = 1))

        scanAccount(BtcAccountRef("wallet-1", watch), scheduler(), Priority.VISIBLE, nowMs = 5_000L, memo = memo)

        val held = memo.getValue(watch.changeAddress(0))
        assertEquals(25_000L, held.reading.unconfirmedSats, "the server's reading of the listed send replaces the reservation")
        assertEquals(5_000L, held.readAtMs)
    }

    @Test
    fun aReservationEndsAfterTheTtlWhenTheServerNeverListsTheSend() = runBlocking<Unit> {
        fund()
        val memo = ConcurrentHashMap<String, MemoStats>()
        reserveThenRefresh(memo, refreshMs = 3_000L)

        scanAccount(BtcAccountRef("wallet-1", watch), scheduler(), Priority.VISIBLE, nowMs = 2_000L + DEFAULT_SHORT_TTL_MS + 1L, memo = memo)

        assertEquals(false, memo.getValue(watch.changeAddress(0)).reading.used)
    }

    @Test
    fun anElectrumRefreshBeforeTheServerListsTheSendKeepsItsChangeAddressReserved() = runBlocking<Unit> {
        val spend = fund()
        val memo = ConcurrentHashMap<String, MemoStats>()
        electrumHolding(spend.funding).use { electrum ->
            val server = ElectrumServer("localhost", Trust.Pinned(TestIdentities.server.spkiSha256), port = electrum.port)
            reserveThenRefresh(memo, refreshMs = 3_000L, electrum = ElectrumPool(servers = listOf(server)))
        }

        assertEquals(true, memo.getValue(watch.changeAddress(0)).reading.used)
    }

    @Test
    fun aSendWithNoChangeReservesNothing() = runBlocking<Unit> {
        val spend = fund()
        val memo = ConcurrentHashMap<String, MemoStats>()
        val recipient = BtcAccount.fromSeed(PairFixtures.seed, testnet4, ScriptType.NATIVE_SEGWIT, accountIndex = 1).receiveAddress(5)
        val coin = BtcCoin(spend.funding, 0, 0, 0)
        val spendable = BtcSpendable(listOf(coin), nextChangeIndex = 0, states = mapOf((coin.previous.txid.toString() to coin.vout) to OrdState.PLAIN))
        val plan = BtcSend.plan(watch, spendable, recipient, BtcSend.maxAmountSats(watch, spendable, recipient, 2.0)!!, 2.0)

        BtcSend.reserveChange(plan, memo, nowMs = 1_000L)

        assertEquals(emptyMap(), memo.toMap())
    }

    /** An Electrum server that holds the funding of [funding] at receive address 0, and nothing else, as the Esplora fake does. */
    private fun electrumHolding(funding: Transaction): FakeElectrum {
        val funded = scripthash(scriptOf(testnet4, watch.receiveAddress(0)))
        val txid = funding.txid.toString()
        val history = JsonArray(listOf(buildJsonObject { put("tx_hash", JsonPrimitive(txid)); put("height", JsonPrimitive(850_000)) }))
        val unspent = JsonArray(
            listOf(buildJsonObject {
                put("tx_hash", JsonPrimitive(txid))
                put("tx_pos", JsonPrimitive(0))
                put("height", JsonPrimitive(850_000))
                put("value", JsonPrimitive(100_000L))
            }),
        )
        return FakeElectrum(TestIdentities.server, answer = { method, params ->
            val holds = params.firstOrNull()?.jsonPrimitive?.content == funded
            when (method) {
                "blockchain.headers.subscribe" -> Answer.Reply(
                    buildJsonObject { put("height", JsonPrimitive(850_000)); put("hex", JsonPrimitive("00")) },
                )
                "blockchain.scripthash.get_history" -> Answer.Reply(if (holds) history else JsonArray(emptyList()))
                "blockchain.scripthash.get_balance" -> Answer.Reply(
                    buildJsonObject { put("confirmed", JsonPrimitive(if (holds) 100_000L else 0L)); put("unconfirmed", JsonPrimitive(0L)) },
                )
                "blockchain.scripthash.listunspent" -> Answer.Reply(if (holds) unspent else JsonArray(emptyList()))
                else -> Answer.Fail("no such method: $method")
            }
        })
    }

    @Test
    fun aSendAfterAnElectrumScanAsksEsploraForNoAddressHistory() = runBlocking<Unit> {
        val spend = fund()
        val memo = ConcurrentHashMap<String, MemoStats>()
        electrumHolding(spend.funding).use { electrum ->
            val server = ElectrumServer("localhost", Trust.Pinned(TestIdentities.server.spkiSha256), port = electrum.port)
            val pool = ElectrumPool(servers = listOf(server))
            val scanned = scanAccount(BtcAccountRef("wallet-1", watch), scheduler(), Priority.VISIBLE, nowMs = 1_000L, memo = memo, electrum = pool)
            assertEquals(100_000L, scanned.confirmedSats)
        }
        assertEquals(emptyList(), fake.statsRequests(), "Electrum read the walk, so Esplora was asked no address by the scan")
        fake.paths.clear()

        val spendable = BtcSend.spendable(watch, scheduler(), memo, nowMs = 1_000L + 5_000L)

        assertEquals(1, spendable.coins.size)
        assertEquals(
            listOf(watch.changeAddress(0)),
            fake.statsRequests(),
            "the scan's readings are within the TTL, so the send asks Esplora only for the change address that it pays to",
        )
    }

    @Test
    fun aFailedReadNamesTheStepThatFailed() = runTest {
        // Five transient failures in a row open the scheduler's circuit for 60 s, and a call gives up at 30 s. Both waits run in virtual time.
        val error = assertFailsWith<BtcReadException> { BtcSend.spendable(watch, virtualScheduler(DownProvider())) }

        assertEquals(BtcReadStep.ADDRESS_HISTORY, error.step)
        assertTrue(error.message.orEmpty().contains("reading the address history"), error.message)
        assertTrue(error.message.orEmpty().startsWith("The Bitcoin network could not be read"), error.message)
        assertTrue(error.message.orEmpty().contains("the server did not answer in time"), error.message)
    }

    @Test
    fun aMempoolThatTimesOutIsServedByBlockstream() = runBlocking<Unit> {
        fund()
        // mempool.space never answers in time: its headers come 5 s late, and the client gives up after 500 ms.
        val hung = MockWebServer()
        hung.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse.Builder().headersDelay(5, TimeUnit.SECONDS).body("[]").build()
        }
        hung.start()
        try {
            val scheduler = Scheduler(
                providers = listOf(
                    MempoolProvider(bases = mapOf("testnet4" to hung.url("/api").toString())),
                    BlockstreamProvider(bases = mapOf("testnet4" to server.url("/api").toString())),
                ),
                configs = {
                    mapOf(
                        "mempool" to ProviderConfig(priority = 0, limits = FAST_LIMITS),
                        "blockstream" to ProviderConfig(priority = 1, limits = FAST_LIMITS),
                    )
                },
                http = Http(OkHttpClient.Builder().readTimeout(500, TimeUnit.MILLISECONDS).build()),
                clock = MonotonicClock,
                random = Random(11),
                scope = this,
            )

            val spendable = BtcSend.spendable(watch, scheduler)

            assertEquals(1, spendable.coins.size, "the coins come from blockstream, which answers")
            assertEquals(100_000L, spendable.coins[0].valueSats)
        } finally {
            hung.close()
        }
    }

    /** Two confirmed outputs of receive address 0, of 100,000 and 50,000 sat, with their raw transactions. Returns them in that order. */
    private fun fundTwo(): Pair<Transaction, Transaction> {
        val large = BtcFixtures.funding(account, 0, 0, 100_000L)
        val small = BtcFixtures.funding(account, 0, 0, 50_000L)
        listOf(large, small).forEach { raw[it.txid.toString()] = Transaction.write(it).toHex() }
        fake.stats[watch.receiveAddress(0)] = addressJson(chain = side(fundedSum = 150_000L, fundedCount = 2, txCount = 2))
        fake.utxos[watch.receiveAddress(0)] = """[{"txid":"${large.txid}","vout":0,"value":100000,"status":{"confirmed":true,"block_height":850000,"block_hash":"$LISTED_BLOCK"}},""" +
            """{"txid":"${small.txid}","vout":0,"value":50000,"status":{"confirmed":true,"block_height":850000,"block_hash":"$LISTED_BLOCK"}}]"""
        return large to small
    }

    /**
     * The answer of `GET /address/{address}/txs` that lists one transaction spending [txid]:[vout] of receive address 0, with [status]: unconfirmed
     * unless a test gives another.
     */
    private fun unconfirmedSpend(txid: String, vout: Int, valueSats: Long, status: String = """{"confirmed":false}"""): String =
        """[{"txid":"${"b".repeat(64)}","vin":[{"txid":"$txid","vout":$vout,"prevout":{"scriptpubkey_address":"${watch.receiveAddress(0)}","value":$valueSats}}],""" +
            """"vout":[{"scriptpubkey_address":"${watch.receiveAddress(1)}","value":${valueSats - 1_000}}],"status":$status}]"""

    private val pendingRefusal = "A send that hasn't confirmed yet is using these coins. Wait for it, or replace or cancel it in Pending Send."

    @Test
    fun aCoinThatAnUnconfirmedSendSpendsIsNotSpentAgainAndTheSendIsRefused() = runBlocking<Unit> {
        val spend = fund()
        fake.txs[watch.receiveAddress(0)] = unconfirmedSpend(spend.funding.txid.toString(), 0, 100_000L)
        val recipient = BtcAccount.fromSeed(PairFixtures.seed, testnet4, ScriptType.NATIVE_SEGWIT, accountIndex = 1).receiveAddress(5)

        val spendable = BtcSend.spendable(watch, scheduler())

        assertTrue(spendable.coins.isEmpty(), "the only coin is spent by the pending send")
        assertEquals(mapOf("b".repeat(64) to listOf("${spend.funding.txid}:0")), spendable.pendingCoins.mapValues { (_, coins) -> coins.map(::outpointOf) })
        assertEquals(100_000L, spendable.pendingCoins.values.single().single().valueSats)
        val error = assertFailsWith<IllegalArgumentException> { BtcSend.plan(watch, spendable, recipient, 30_000L, 2.0) }
        assertEquals(pendingRefusal, error.message)
    }

    /** #3063: a coin the server lists with a height is spent only once the provider reports its listed block at that height. */
    @Test
    fun aCoinIsConfirmedOnlyOnceItsBlockIsReportedAtItsHeight() = runBlocking<Unit> {
        fund()
        val recipient = BtcAccount.fromSeed(PairFixtures.seed, testnet4, ScriptType.NATIVE_SEGWIT, accountIndex = 1).receiveAddress(5)
        for (reported in listOf("e".repeat(64), null)) {
            if (reported == null) fake.blocks.remove(850_000L) else fake.blocks[850_000L] = reported

            val spendable = BtcSend.spendable(watch, scheduler())

            assertTrue(spendable.coins.isEmpty(), "block at the height: $reported; the listed block is not there, so the coin is not confirmed")
            assertFailsWith<IllegalArgumentException> { BtcSend.plan(watch, spendable, recipient, 30_000L, 2.0) }
        }
        fake.blocks[850_000L] = LISTED_BLOCK
        assertEquals(1, BtcSend.spendable(watch, scheduler()).coins.size, "the listed block is reported at its height, so the coin is confirmed")
    }

    /** #3063: a send of the account that the server lists with a height still holds its coins until its block is reported at that height. */
    @Test
    fun aListedSendWhoseBlockIsNotReportedAtItsHeightStillHoldsItsCoins() = runBlocking<Unit> {
        val spend = fund()
        val unchecked = """{"confirmed":true,"block_height":850001,"block_hash":"${"e".repeat(64)}","block_time":1700000000}"""
        fake.txs[watch.receiveAddress(0)] = unconfirmedSpend(spend.funding.txid.toString(), 0, 100_000L, unchecked)

        val spendable = BtcSend.spendable(watch, scheduler())

        assertTrue(spendable.coins.isEmpty(), "the send's block is not reported at its height, so its coin is still held")
        assertEquals(listOf("${spend.funding.txid}:0"), spendable.pendingCoins.getValue("b".repeat(64)).map(::outpointOf))
    }

    /**
     * #3063: a block read that fails is a failed read of the send, never a coin that is not confirmed: "no confirmed balance to send" or a send
     * "that hasn't confirmed yet" would be false then. A coin's block and a listed send's block are each checked.
     */
    @Test
    fun aBlockReadThatFailsIsAFailedReadNotAnUnconfirmedCoin() = runBlocking<Unit> {
        val spend = fund()
        fake.failingBlocks += 850_000L
        val coinBlock = assertFailsWith<BtcReadException> { BtcSend.spendable(watch, scheduler()) }
        assertEquals(BtcReadStep.UNSPENT_OUTPUTS, coinBlock.step)

        fake.failingBlocks.clear()
        fake.failingBlocks += 850_001L
        val listed = """{"confirmed":true,"block_height":850001,"block_hash":"${"e".repeat(64)}","block_time":1700000000}"""
        fake.txs[watch.receiveAddress(0)] = unconfirmedSpend(spend.funding.txid.toString(), 0, 100_000L, listed)
        val sendBlock = assertFailsWith<BtcReadException> { BtcSend.spendable(watch, scheduler()) }
        assertEquals(BtcReadStep.ACCOUNT_TRANSACTIONS, sendBlock.step)
    }

    @Test
    fun aPendingSpendOfOneOfTwoCoinsLeavesTheOtherToBeSpent() = runBlocking<Unit> {
        val (large, small) = fundTwo()
        fake.txs[watch.receiveAddress(0)] = unconfirmedSpend(large.txid.toString(), 0, 100_000L)
        val recipient = BtcAccount.fromSeed(PairFixtures.seed, testnet4, ScriptType.NATIVE_SEGWIT, accountIndex = 1).receiveAddress(5)

        val spendable = BtcSend.spendable(watch, scheduler())
        val plan = BtcSend.plan(watch, spendable, recipient, 30_000L, 2.0)

        assertEquals(listOf(50_000L), plan.coins.map { it.valueSats })
        assertEquals(listOf("${large.txid}:0"), spendable.pendingCoins.getValue("b".repeat(64)).map(::outpointOf), "the held coin is kept by its pending send")
        assertEquals(listOf(small.txid.toString()), plan.tx.txIn.map { it.outPoint.txid.toString() })
    }

    @Test
    fun aHeldCoinWhosePreviousOutputDiffersFromTheListedValueIsUnreadable() = runBlocking<Unit> {
        // A replacement spends the coins a pending send holds, so their values are checked as the free coins' are (#2275).
        fundListedAt100kWithRawValue(100_001L)
        val funding = BtcFixtures.funding(account, 0, 0, 100_001L)
        fake.txs[watch.receiveAddress(0)] = unconfirmedSpend(funding.txid.toString(), 0, 100_000L)
        val error = assertFailsWith<BtcReadException> { BtcSend.spendable(watch, scheduler()) }
        assertEquals(BtcReadStep.PREVIOUS_TRANSACTIONS, error.step)
        assertTrue(error.failure is ProviderError.Unreadable, error.failure.toString())
    }

    @Test
    fun aCoinSpentAfterTheAmountPageReadIsNotPlannedAtReview() = runBlocking<Unit> {
        val spend = fund()
        val recipient = BtcAccount.fromSeed(PairFixtures.seed, testnet4, ScriptType.NATIVE_SEGWIT, accountIndex = 1).receiveAddress(5)
        assertEquals(1, BtcSend.spendable(watch, scheduler()).coins.size, "the Amount page reads the coin")
        // A send of the coin is made after that read. The server lists it as unconfirmed, and still lists the coin as unspent.
        fake.txs[watch.receiveAddress(0)] = unconfirmedSpend(spend.funding.txid.toString(), 0, 100_000L)

        val review = BtcSend.spendable(watch, scheduler())

        assertTrue(review.coins.isEmpty(), "review reads the coins again, so the spent coin is not planned")
        assertFailsWith<IllegalArgumentException> { BtcSend.plan(watch, review, recipient, 30_000L, 2.0) }
    }

    @Test
    fun aBroadcastWhoseOutcomeIsUnknownReservesTheChangeAddress() = runBlocking<Unit> {
        val (_, tx) = signedSend()
        // The server answers with another transaction id, so the outcome of the broadcast cannot be read.
        answerToPost = { MockResponse.Builder().body("${"f".repeat(64)}\n").build() }
        val memo = ConcurrentHashMap<String, MemoStats>()

        assertFailsWith<IllegalArgumentException> { BtcSend.broadcastPlan(scheduler(), tx, memo, nowMs = 1_000L) }

        assertEquals(true, memo.getValue(watch.changeAddress(0)).reading.used)
    }

    @Test
    fun aBroadcastThatTheServerRefusesReservesNoChangeAddress() = runBlocking<Unit> {
        val (_, tx) = signedSend()
        answerToPost = { MockResponse.Builder().code(400).body("bad-txns-inputs-missingorspent").build() }
        val memo = ConcurrentHashMap<String, MemoStats>()

        assertFailsWith<BtcReadException> { BtcSend.broadcastPlan(scheduler(), tx, memo, nowMs = 1_000L) }

        assertEquals(emptyMap(), memo.toMap())
    }

    private fun ordIndexer(): OrdIndexer = OrdIndexer(Http(OkHttpClient()), server.url("/ord"), budgetMs = 2_000L)

    @Test
    fun aFailingIndexerLeavesEveryCoinUnchecked() = runBlocking<Unit> {
        val spend = fund()

        val spendable = BtcSend.spendable(watch, scheduler(), indexer = ordIndexer())

        assertEquals(listOf("/ord/output/${spend.funding.txid}:0"), ordAsked.toList())
        assertEquals(listOf(OrdState.UNCHECKED), spendable.coins.map(spendable::stateOf))
        assertEquals(listOf(false), spendable.coins.map { it.riskMarked })
        val recipient = BtcAccount.fromSeed(PairFixtures.seed, testnet4, ScriptType.NATIVE_SEGWIT, accountIndex = 1).receiveAddress(5)
        val plan = BtcSend.plan(watch, spendable, recipient, 30_000L, 2.0)
        assertTrue(plan.psbt.inputs.single().unknown.isEmpty(), "an unmarked input carries no mark, so Lensly shows its caution")
        val tx = BtcSend.signed(plan, URDecoder.decode(BtcFixtures.signerOf(account, PairFixtures.seed).sign(plan.psbt, BtcParsedScripts.of(plan.psbt), WalletKeyAccess(PairFixtures.seed)).ur))
        assertEquals(plan.tx.txOut, tx.value.tx.txOut)
    }

    @Test
    fun withoutAnIndexerEveryCoinIsPlain() = runBlocking<Unit> {
        fund()

        val spendable = BtcSend.spendable(watch, scheduler(), indexer = null)

        assertEquals(emptyList(), ordAsked.toList())
        assertEquals(listOf(OrdState.PLAIN), spendable.coins.map(spendable::stateOf))
        assertEquals(listOf(false), spendable.coins.map { it.riskMarked })
    }

    @Test
    fun aMarkedOutputIsMarkedAmongTheCoinsAndInTheRequest() = runBlocking<Unit> {
        val spend = fund()
        val inscribed = "/ord/output/${spend.funding.txid}:0"
        ordAnswer = { path ->
            MockResponse.Builder().body(if (path == inscribed) """{"inscriptions":["x"],"runes":{}}""" else """{"indexed":true,"inscriptions":[],"runes":{}}""").build()
        }

        val spendable = BtcSend.spendable(watch, scheduler(), indexer = ordIndexer())

        assertEquals(listOf(OrdState.MARKED), spendable.coins.map(spendable::stateOf))
        assertEquals(listOf(true), spendable.coins.map { it.riskMarked })
        val recipient = BtcAccount.fromSeed(PairFixtures.seed, testnet4, ScriptType.NATIVE_SEGWIT, accountIndex = 1).receiveAddress(5)
        val plan = BtcSend.plan(watch, spendable, recipient, 30_000L, 2.0)
        assertEquals(listOf(BtcPsbt.RISK_MARK), plan.psbt.inputs.single().unknown)
    }
}
