package app.lumio.data.cache

import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lumio.data.ETH
import app.lumio.data.FakeClock
import app.lumio.data.FakeProvider
import app.lumio.data.MonotonicClock
import app.lumio.data.containsBytes
import app.lumio.data.db.LumioDatabase
import app.lumio.data.provider.Http
import app.lumio.data.provider.TipHeight
import app.lumio.data.sched.Scheduler
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** The cache's three policies, and what its database holds, on Robolectric with a real Room database file. */
@RunWith(RobolectricTestRunner::class)
class CacheTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val context get() = RuntimeEnvironment.getApplication()

    private fun session(seed: Int): VaultSession =
        VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it * 5 + seed).toByte() })

    private fun keys(seed: Int = 1): CacheKeys = CacheKeys.from(session(seed))

    @Test
    fun shortTtlValuesExpireAfterTheirTimeToLive() = runBlocking {
        val clock = FakeClock(1_000L)
        val database = LumioDatabase.open(context, File(tmp.root, "ttl.db"))
        val cache = Cache(database.kv(), keys(), clock)
        val policy = CachePolicy.ShortTtl(ttlMs = 60_000L)

        cache.put(policy, "balance:eth:1", byteArrayOf(7))
        clock.now += 59_999L
        assertNotNull(cache.get(policy, "balance:eth:1"))

        clock.now += 1L
        assertNull(cache.get(policy, "balance:eth:1"))
        database.close()
    }

    @Test
    fun immutableValuesSurviveAReopenOfTheDatabase() = runBlocking {
        val database = LumioDatabase.open(context, File(tmp.root, "reopen.db"))
        Cache(database.kv(), keys(), FakeClock(1L)).put(CachePolicy.Immutable, "block:42", "header".toByteArray())
        database.close()

        val reopened = LumioDatabase.open(context, File(tmp.root, "reopen.db"))
        val entry = Cache(reopened.kv(), keys(), FakeClock(2L)).get(CachePolicy.Immutable, "block:42")
        reopened.close()

        assertEquals("header", entry?.value?.decodeToString())
    }

    @Test
    fun valuesAreUnreadableWithoutTheVaultKeyAndAreNeverStoredInTheClear() = runBlocking {
        val marker = "plain-marker-8731"
        val database = LumioDatabase.open(context, File(tmp.root, "sealed.db"))
        Cache(database.kv(), keys(seed = 1), FakeClock(1L)).put(CachePolicy.Immutable, "tx:cafe", marker.toByteArray())
        database.close()

        val file = File(tmp.root, "sealed.db").readBytes()
        assertTrue(file.isNotEmpty())
        assertFalse(file.containsBytes(marker.toByteArray()))
        assertFalse(file.containsBytes("tx:cafe".toByteArray()))

        val reopened = LumioDatabase.open(context, File(tmp.root, "sealed.db"))
        assertNull(Cache(reopened.kv(), keys(seed = 2), FakeClock(2L)).get(CachePolicy.Immutable, "tx:cafe"))
        reopened.close()
    }

    @Test
    fun theLeastRecentlyUsedImmutableValueGoesFirstWhenTheCapIsReached() = runBlocking {
        val clock = FakeClock(0L)
        val database = LumioDatabase.open(context, File(tmp.root, "lru.db"))
        val cache = Cache(database.kv(), keys(), clock, immutableCapBytes = 300L)
        val value = ByteArray(100) { 1 }

        cache.put(CachePolicy.Immutable, "a", value)
        clock.now = 1L
        cache.put(CachePolicy.Immutable, "b", value)
        clock.now = 2L
        cache.put(CachePolicy.Immutable, "c", value)

        assertNull(cache.get(CachePolicy.Immutable, "a"))
        assertNotNull(cache.get(CachePolicy.Immutable, "b"))
        assertNotNull(cache.get(CachePolicy.Immutable, "c"))
        database.close()
    }

    @Test
    fun lastKnownValuesStayUntilReplacedAndKeepTheirTime() = runBlocking {
        val clock = FakeClock(5_000L)
        val database = LumioDatabase.open(context, File(tmp.root, "last.db"))
        val cache = Cache(database.kv(), keys(), clock)
        val name = "wallet-1|eth|0xabc"

        cache.put(CachePolicy.LastKnown, name, "1 ETH".toByteArray())
        clock.now = 900_000L
        assertEquals(5_000L, cache.get(CachePolicy.LastKnown, name)?.atMs)

        cache.put(CachePolicy.LastKnown, name, "2 ETH".toByteArray())
        val replaced = cache.get(CachePolicy.LastKnown, name)
        assertEquals("2 ETH", replaced?.value?.decodeToString())
        assertEquals(900_000L, replaced?.atMs)
        database.close()
    }

    @Test
    fun aCachedResultIsServedBeforeAnyProviderIsRouted() = runBlocking {
        val database = LumioDatabase.open(context, File(tmp.root, "routing.db"))
        val provider = FakeProvider("a")
        val cache = Cache(database.kv(), keys(), FakeClock(1L))
        val scheduler = Scheduler(
            providers = listOf(provider),
            configs = { emptyMap() },
            http = Http(OkHttpClient()),
            clock = MonotonicClock,
            random = Random(3),
            scope = this,
            cache = { cache },
        )
        val use = CacheUse(CachePolicy.ShortTtl(), "tip", LongCodec)

        assertEquals(100L, scheduler.run(TipHeight(ETH), cacheUse = use))
        assertEquals(100L, scheduler.run(TipHeight(ETH), cacheUse = use))
        assertEquals(1, provider.calls)
        database.close()
    }

    private object LongCodec : Codec<Long> {
        override fun encode(value: Long): ByteArray = value.toString().toByteArray()

        override fun decode(bytes: ByteArray): Long = bytes.decodeToString().toLong()
    }

    /** The database file and its log of [name], as a copy of the database taken now would hold them. */
    private fun databaseFiles(name: String): List<File> = listOf(File(tmp.root, name), File(tmp.root, "$name-wal")).filter { it.exists() }

    /** Truncates the log, so the writes so far are in the file, as they are after a checkpoint. */
    private fun checkpoint(database: LumioDatabase) {
        database.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
    }

    /** Issue #2938: a deleted value leaves none of its sealed bytes in the database file or its log when the delete returns. */
    @Test
    fun deleteLeavesNoDeletedValueInTheDatabaseOrItsLog() = runBlocking {
        val database = LumioDatabase.open(context, File(tmp.root, "delete.db"))
        val cache = Cache(database.kv(), keys(), FakeClock(1L))
        cache.put(CachePolicy.Immutable, "block:7", "value-to-delete".toByteArray())
        val sealed = database.kv().all().single().v
        checkpoint(database)
        assertTrue("the fixture holds the value before the delete", databaseFiles("delete.db").any { it.readBytes().containsBytes(sealed) })

        cache.delete(CachePolicy.Immutable, "block:7")

        assertEquals(0, database.kv().all().size)
        databaseFiles("delete.db").forEach { assertFalse("${it.name} holds a deleted value", it.readBytes().containsBytes(sealed)) }
        database.close()
    }

    /** Issue #2938: a value that [Cache.retainStored] removes leaves none of its sealed bytes in the database file or its log. */
    @Test
    fun retainStoredLeavesNoRemovedValueInTheDatabaseOrItsLog() = runBlocking {
        val database = LumioDatabase.open(context, File(tmp.root, "retain.db"))
        val cache = Cache(database.kv(), keys(), FakeClock(1L))
        cache.put(CachePolicy.LastKnown, "wallet-1|eth|0xabc", "1 ETH".toByteArray())
        val sealed = database.kv().all().single().v
        checkpoint(database)
        assertTrue("the fixture holds the value before the removal", databaseFiles("retain.db").any { it.readBytes().containsBytes(sealed) })

        cache.retainStored(CachePolicy.LastKnown) { false }

        assertEquals(0, database.kv().all().size)
        databaseFiles("retain.db").forEach { assertFalse("${it.name} holds a removed value", it.readBytes().containsBytes(sealed)) }
        database.close()
    }

    /** Issue #2938: an evicted value leaves none of its sealed bytes in the database file or its log when the eviction returns. */
    @Test
    fun evictionLeavesNoEvictedValueInTheDatabaseOrItsLog() = runBlocking {
        val clock = FakeClock(0L)
        val database = LumioDatabase.open(context, File(tmp.root, "evict.db"))
        val cache = Cache(database.kv(), keys(), clock, immutableCapBytes = 300L)
        val value = ByteArray(100) { 1 }
        cache.put(CachePolicy.Immutable, "a", value)
        clock.now = 1L
        cache.put(CachePolicy.Immutable, "b", value)
        val sealed = database.kv().all().single { it.atMs == 0L }.v
        checkpoint(database)
        assertTrue("the fixture holds the evicted value before the eviction", databaseFiles("evict.db").any { it.readBytes().containsBytes(sealed) })

        clock.now = 2L
        cache.put(CachePolicy.Immutable, "c", value)

        assertNull(cache.get(CachePolicy.Immutable, "a"))
        databaseFiles("evict.db").forEach { assertFalse("${it.name} holds an evicted value", it.readBytes().containsBytes(sealed)) }
        database.close()
    }

}
