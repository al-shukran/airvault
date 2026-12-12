package app.lumio.btc

import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lumio.data.config.Limits
import app.lumio.data.config.ProviderConfig
import app.lumio.data.net.NetworkId
import app.lumio.data.provider.AddressStats
import app.lumio.data.provider.Http
import app.lumio.data.provider.Kind
import app.lumio.data.provider.OpKey
import app.lumio.data.provider.Ops
import app.lumio.data.provider.Provider
import app.lumio.data.provider.Request
import app.lumio.data.provider.Trait
import app.lumio.data.sched.Scheduler
import app.lumio.data.Clock
import app.lumio.pair.PairFixtures
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Test

/** An address that answers as used, with one transaction and no coins. */
private val USED_STATS = EsploraAddressStats(
    chain = EsploraSide(fundedCount = 1, fundedSum = 1_000L, spentCount = 0, spentSum = 0, txCount = 1),
    mempool = EsploraSide(fundedCount = 0, fundedSum = 0, spentCount = 0, spentSum = 0, txCount = 0),
)

/**
 * A server that answers used for every address except the first receive addresses, which it answers as unused. It fails the test as soon as it
 * has answered more than [limit] requests, so a search that never stops fails here instead of running on.
 */
private class UsedExceptReceiveServer(private val unusedReceive: Set<String>, private val limit: Int) : Provider {
    override val id = "used-except-receive"
    override val kind = Kind.DATA
    override val traits: Set<Trait> = setOf(Trait.KEYLESS)
    val requests = AtomicInteger(0)

    override fun supports(net: NetworkId, op: OpKey, cfg: ProviderConfig): Boolean =
        net.isBtc && op == Ops.BTC_ADDRESS_STATS

    override fun defaultLimits(cfg: ProviderConfig): Limits = Limits(rps = 1_000.0, burst = 1_000, maxConcurrent = 8)

    override suspend fun <T> execute(req: Request<T>, cfg: ProviderConfig, http: Http): T {
        check(requests.incrementAndGet() <= limit) { "the search asked for more addresses than the limit" }
        val address = (req as AddressStats).address
        val stats = if (address in unusedReceive) EMPTY_STATS else USED_STATS
        @Suppress("UNCHECKED_CAST")
        return stats as T
    }

    private companion object {
        val EMPTY_STATS = EsploraAddressStats(
            chain = EsploraSide(fundedCount = 0, fundedSum = 0, spentCount = 0, spentSum = 0, txCount = 0),
            mempool = EsploraSide(fundedCount = 0, fundedSum = 0, spentCount = 0, spentSum = 0, txCount = 0),
        )
    }
}

/**
 * Regression tests for the gap-limit walks and the change search without an upper bound: a server that answers used for every address must end
 * each of them at BtcUsed.MAX_INDEX with a read failure, after the requests up to the limit.
 */
class BtcWalkLimitTest {
    private val account = PairFixtures.account(PairFixtures.seed, BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT)

    @Test
    fun aGapLimitWalkThatEveryAddressAnswersAsUsedFailsAtTheLimit() = runBlocking {
        val asked = AtomicInteger(0)
        assertFailsWith<BtcReadException> {
            scanChain(
                addressAt = { "address-$it" },
                statsOf = {
                    // A walk that does not stop fails the test here, once it passes the limit.
                    check(asked.incrementAndGet() <= BtcUsed.MAX_INDEX + 1) { "the walk asked for more addresses than the limit" }
                    USED_STATS
                },
            )
        }
        assertEquals(BtcUsed.MAX_INDEX + 1, asked.get(), "the walk asks each index up to the limit, and no further")
    }

    @Test
    fun anElectrumWalkThatEveryAddressAnswersAsUsedFailsAtTheLimit() = runBlocking {
        val asked = AtomicInteger(0)
        assertFailsWith<BtcReadException> {
            electrumChain(
                addressAt = { "address-$it" },
                read = { addresses ->
                    check(asked.addAndGet(addresses.size) <= BtcUsed.MAX_INDEX + 1) { "the walk asked for more addresses than the limit" }
                    addresses.map { AddressReading(used = true, confirmedSats = 1_000L, unconfirmedSats = 0L) }
                },
            )
        }
        assertEquals(BtcUsed.MAX_INDEX + 1, asked.get(), "the walk asks each index up to the limit, and no further")
    }

    @Test
    fun aChangeSearchThatEveryChangeAddressAnswersAsUsedFailsAtTheLimit() = runTest {
        val receive = (0 until BtcAccount.GAP_LIMIT).map { account.receiveAddress(it) }.toSet()
        // The receive walk asks its gap (GAP_LIMIT requests), then the change search asks each index up to the limit.
        val server = UsedExceptReceiveServer(receive, limit = BtcUsed.MAX_INDEX + 1 + BtcAccount.GAP_LIMIT)
        // The change walk trusts these readings within the TTL, so it asks for none of them and the change search is what asks.
        val memo = ConcurrentHashMap<String, MemoStats>()
        for (index in 0 until BtcAccount.GAP_LIMIT) {
            memo[account.changeAddress(index)] = MemoStats(AddressReading(used = false, confirmedSats = 0L, unconfirmedSats = 0L), readAtMs = 0L)
        }
        val scheduler = scheduler(server)

        val failure = assertFailsWith<BtcReadException> { BtcSend.spendable(account, scheduler, memo, nowMs = 0L) }

        assertEquals(BtcReadStep.ADDRESS_HISTORY, failure.step)
        assertEquals(BtcUsed.MAX_INDEX + 1 + BtcAccount.GAP_LIMIT, server.requests.get(), "the search asks each change index up to the limit, and no further")
    }

    private fun TestScope.scheduler(vararg servers: Provider): Scheduler = Scheduler(
        providers = servers.toList(),
        configs = { emptyMap() },
        http = Http(OkHttpClient()),
        clock = Clock { testScheduler.currentTime },
        random = Random(11),
        scope = this,
    )
}
