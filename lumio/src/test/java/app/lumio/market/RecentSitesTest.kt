package app.lumio.market

import app.lensly.app.export.PairingCodec
import app.lensly.app.export.PairingPayload
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lumio.LumioVault
import app.lumio.data.FakeClock
import app.lumio.data.config.LockSettingsStore
import app.lumio.data.cache.Cache
import app.lumio.data.cache.CacheKeys
import app.lumio.data.db.LumioDatabase
import app.lumio.eraseLumioStores
import app.lumio.gate.LumioGate
import app.lumio.lumioDatabaseFile
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairImport
import app.lumio.pair.PairedWallets
import app.lumio.removeWalletHistory
import com.sparrowwallet.hummingbird.UR
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Recent: the five-entry cap, the order, the chip filter, Clear, removal with a wallet, and the cache's keys deciding what can be read. */
@RunWith(RobolectricTestRunner::class)
class RecentSitesTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val context get() = RuntimeEnvironment.getApplication()

    private fun session(seed: Int): VaultSession =
        VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it * 5 + seed).toByte() })

    private fun cacheOf(database: LumioDatabase, seed: Int = 1): Cache = Cache(database.kv(), CacheKeys.from(session(seed)), FakeClock(1L))

    private companion object {
        const val PASSWORD = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
    }

    @Test
    fun aWalletKeepsTheFiveNewestSitesNewestFirst() = runBlocking {
        val database = LumioDatabase.open(context, File(tmp.root, "cap.db"))
        val cache = cacheOf(database)
        for (n in 1..7) RecentSites.record(cache, "w1", "site$n.example", n.toLong())

        assertEquals(listOf("site7.example", "site6.example", "site5.example", "site4.example", "site3.example"), RecentSites.read(cache, "w1").map { it.origin })
        database.close()
    }

    @Test
    fun openingASiteAgainMovesItToTheFront() = runBlocking {
        val database = LumioDatabase.open(context, File(tmp.root, "front.db"))
        val cache = cacheOf(database)
        RecentSites.record(cache, "w1", "a.example", 1L)
        RecentSites.record(cache, "w1", "b.example", 2L)
        RecentSites.record(cache, "w1", "a.example", 3L)

        assertEquals(listOf("a.example" to 3L, "b.example" to 2L), RecentSites.read(cache, "w1").map { it.origin to it.atMs })
        database.close()
    }

    @Test
    fun entriesAcrossWalletsAreNewestFirstOncePerOrigin() = runBlocking {
        val database = LumioDatabase.open(context, File(tmp.root, "across.db"))
        val cache = cacheOf(database)
        RecentSites.record(cache, "w1", "x.example", 10L)
        RecentSites.record(cache, "w1", "y.example", 1L)
        RecentSites.record(cache, "w2", "y.example", 5L)
        RecentSites.record(cache, "w2", "z.example", 7L)

        assertEquals(listOf("x.example", "z.example", "y.example"), RecentSites.entries(cache, listOf("w1", "w2")).map { it.origin })
        database.close()
    }

    @Test
    fun theChipKeepsTheSitesOfItsFamilyAndCapsAtFive() {
        val sites = listOf(
            RecentSite("jup.ag", 9L),
            RecentSite("beefy.finance", 8L),
            RecentSite("a.example", 7L),
            RecentSite("b.example", 6L),
            RecentSite("c.example", 5L),
            RecentSite("d.example", 4L),
            RecentSite("app.uniswap.org", 3L),
        )

        assertEquals(listOf("beefy.finance", "a.example", "b.example", "c.example", "d.example"), sites.shownUnder(MarketChip.ETHEREUM).map { it.origin })
        assertEquals(listOf("jup.ag"), sites.shownUnder(MarketChip.SOLANA).map { it.origin })
        assertEquals(listOf("jup.ag", "beefy.finance", "a.example", "b.example", "c.example"), sites.shownUnder(MarketChip.ALL).map { it.origin })
    }

    @Test
    fun aListedSiteSitsOnItsAppsChainAndAnUnlistedSiteOnEthereum() {
        assertEquals(MarketChainFamily.SOLANA, RecentSite("jup.ag", 1L).family)
        assertEquals(MarketChainFamily.ETHEREUM, RecentSite("beefy.finance", 1L).family)
        // Listed as "www.phoenix.trade": the form without "www." is the same site.
        assertEquals(MarketChainFamily.SOLANA, RecentSite("phoenix.trade", 1L).family)
    }

    @Test
    fun clearEmptiesEveryWalletAndDropRemovesOnlyOne() = runBlocking {
        val database = LumioDatabase.open(context, File(tmp.root, "clear.db"))
        val cache = cacheOf(database)
        RecentSites.record(cache, "w1", "a.example", 1L)
        RecentSites.record(cache, "w2", "b.example", 2L)
        RecentSites.clear(cache, listOf("w1", "w2"))
        assertEquals(emptyList<RecentSite>(), RecentSites.entries(cache, listOf("w1", "w2")))

        RecentSites.record(cache, "w1", "a.example", 3L)
        RecentSites.record(cache, "w2", "b.example", 4L)
        RecentSites.drop(cache, "w1")
        assertEquals(emptyList<RecentSite>(), RecentSites.read(cache, "w1"))
        assertEquals(listOf("b.example"), RecentSites.read(cache, "w2").map { it.origin })
        database.close()
    }

    @Test
    fun removingAWalletRemovesItsListAndKeepsTheOthers() = runBlocking {
        val session = session(1)
        val database = LumioDatabase.open(context, File(tmp.root, "remove.db"))
        val vault = LumioVault(session, database)
        val payload = PairingPayload(
            fingerprint = PairFixtures.fingerprint(PairFixtures.seed).toLong() and 0xFFFFFFFFL,
            name = "Demo",
            autoNameBase = "Demo",
            accounts = listOf(PairFixtures.ethereumAccount(0, "Main", seed = PairFixtures.seed)),
        )
        PairedWallets.save(session, PairImport.of(UR(PairingCodec.UR_TYPE, PairingCodec.encode(payload, null))), nowMs = 1L)
        val wallet = PairedWallets.list(session).single()
        RecentSites.record(vault.cache, wallet.id, "a.example", 1L)
        RecentSites.record(vault.cache, "other", "b.example", 2L)

        removeWalletHistory(vault, wallet)

        assertEquals(emptyList<RecentSite>(), RecentSites.read(vault.cache, wallet.id))
        assertEquals(listOf("b.example"), RecentSites.read(vault.cache, "other").map { it.origin })
        database.close()
        session.close()
    }

    @Test
    fun aLumioResetRemovesTheList() = runBlocking {
        val layout = VaultLayout(File(tmp.root, "data"), File(tmp.root, "photos"))
        val vault = Vault(layout, MemoryKeystore(), app.lensly.core.vault.FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))
        assertEquals(CreateResult.Created, vault.create(PASSWORD.toCharArray()))
        val gate = LumioGate(vault)
        val session = (vault.unlock(PASSWORD.toCharArray()) as UnlockResult.Unlocked).session
        gate.gate.adopt(session, gate.gate.unlockEpoch())
        val databaseFile = lumioDatabaseFile(layout).apply { parentFile!!.mkdirs() }
        val database = LumioDatabase.open(context, databaseFile)
        val cache = Cache(database.kv(), CacheKeys.from(session), FakeClock(1L))
        RecentSites.record(cache, "w1", "a.example", 1L)
        assertEquals(1, RecentSites.read(cache, "w1").size)
        database.close()

        eraseLumioStores(gate, databaseFile, File(tmp.root, "receive"), LockSettingsStore.open(context), websiteData = {})

        val after = LumioDatabase.open(context, databaseFile.apply { parentFile!!.mkdirs() })
        assertEquals(0, after.openHelper.readableDatabase.query("SELECT COUNT(*) FROM kv").use { it.moveToFirst(); it.getInt(0) })
        after.close()
    }

    @Test
    fun theListSurvivesLockAndUnlockWithTheSameVaultKey() = runBlocking {
        val layout = VaultLayout(File(tmp.root, "data"), File(tmp.root, "photos"))
        val vault = Vault(layout, MemoryKeystore(), app.lensly.core.vault.FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))
        assertEquals(CreateResult.Created, vault.create(PASSWORD.toCharArray()))
        val database = LumioDatabase.open(context, lumioDatabaseFile(layout).apply { parentFile!!.mkdirs() })
        val gate = LumioGate(vault, attach = { session -> LumioVault(session, database) })
        suspend fun unlock() {
            val session = (vault.unlock(PASSWORD.toCharArray()) as UnlockResult.Unlocked).session
            assertTrue(gate.gate.adopt(session, gate.gate.unlockEpoch()))
        }

        unlock()
        RecentSites.record((gate.gate.sessionAttachment() as LumioVault).cache, "w1", "a.example", 1L)
        gate.gate.lock()
        assertNull("The lock closes the session.", gate.gate.openSession())

        unlock()
        val cache = (gate.gate.sessionAttachment() as LumioVault).cache
        cache.purgeUnreadable()
        assertEquals(listOf("a.example"), RecentSites.read(cache, "w1").map { it.origin })
        database.close()
    }

    @Test
    fun aDuressKeyCannotReadTheListAndTheUnlockPurgeRemovesIt() = runBlocking {
        val database = LumioDatabase.open(context, File(tmp.root, "duress.db"))
        RecentSites.record(cacheOf(database, seed = 1), "w1", "a.example", 1L)

        val duress = cacheOf(database, seed = 2)
        assertEquals(emptyList<RecentSite>(), RecentSites.read(duress, "w1"))
        duress.purgeUnreadable()
        assertEquals(emptyList<RecentSite>(), RecentSites.read(cacheOf(database, seed = 1), "w1"))
        database.close()
    }
}
