package app.lumio.market

import app.lensly.app.export.PairingCodec
import app.lensly.app.export.PairingPayload
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lumio.LumioVault
import app.lumio.data.cache.CachePolicy
import app.lumio.data.containsBytes
import app.lumio.data.db.LumioDatabase
import app.lumio.market.provider.SiteOrigin
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairImport
import app.lumio.pair.PairedWallets
import app.lumio.removeWalletHistory
import com.sparrowwallet.hummingbird.UR
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class ConnectionStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val aave = SiteOrigin.of("https://app.aave.com")!!
    private val jup = SiteOrigin.of("https://jup.ag")!!
    private val address = "0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266"

    private fun session(seed: Int = 1) = VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it * 5 + seed).toByte() })

    private fun open() = LumioDatabase.open(RuntimeEnvironment.getApplication(), File(tmp.root, "connections.db"))

    @Test
    fun aPermissionIsOneOriginAndOneWallet() = runBlocking {
        val database = open()
        val store = ConnectionStore(LumioVault(session(), database).cache) { 7L }

        store.connect("w1", aave, address)

        assertEquals(Connection(aave.value, address, 7L), store.get("w1", aave))
        assertNull(store.get("w2", aave))
        assertNull(store.get("w1", SiteOrigin.of("https://app.aave.com:8443")!!))
        assertNull(store.get("w1", SiteOrigin.of("https://aave.com")!!))
        database.close()
    }

    @Test
    fun aNewerConnectionComesFirstAndDisconnectRemovesOnlyItsOrigin() = runBlocking {
        val database = open()
        val store = ConnectionStore(LumioVault(session(), database).cache)

        store.connect("w1", aave, address)
        store.connect("w1", jup, address)
        assertEquals(listOf(jup.value, aave.value), store.list("w1").map { it.origin })

        store.disconnect("w1", jup)
        assertEquals(listOf(aave.value), store.list("w1").map { it.origin })
        database.close()
    }

    @Test
    fun disconnectingTheLastOriginLeavesNoEntryForTheWallet() = runBlocking {
        val database = open()
        val vault = LumioVault(session(), database)
        val store = ConnectionStore(vault.cache)
        store.connect("w1", aave, address)

        store.disconnect("w1", aave)

        assertEquals(emptyList(), store.list("w1"))
        assertNull(vault.cache.get(CachePolicy.LastKnown, "connections/w1"))
        database.close()
    }

    @Test
    fun itSurvivesARestartAndTheOtherPurgesOfTheCacheAndNamesNoSiteInTheFile() = runBlocking {
        val first = open()
        ConnectionStore(LumioVault(session(), first).cache).connect("w1", aave, address)
        first.close()

        val bytes = tmp.root.listFiles()!!.filter { it.name.startsWith("connections.db") }.flatMap { it.readBytes().toList() }.toByteArray()
        assertFalse(bytes.containsBytes("app.aave.com".toByteArray()))
        assertFalse(bytes.containsBytes(address.toByteArray()))

        val second = open()
        val vault = LumioVault(session(), second)
        vault.cache.purgeUnreadable()
        vault.store.retain(emptySet())
        assertEquals(address, ConnectionStore(vault.cache).get("w1", aave)?.address)
        second.close()
    }

    @Test
    fun anotherVaultKeyAsAfterADuressUnlockReadsNothingAndPurgesIt() = runBlocking {
        val database = open()
        ConnectionStore(LumioVault(session(seed = 1), database).cache).connect("w1", aave, address)

        val other = LumioVault(session(seed = 2), database)
        assertNull(ConnectionStore(other.cache).get("w1", aave))
        other.cache.purgeUnreadable()

        assertNull(ConnectionStore(LumioVault(session(seed = 1), database).cache).get("w1", aave))
        database.close()
    }

    @Test
    fun removingAWalletRemovesItsConnectionsAndNoOthers() = runBlocking {
        val session = session()
        val database = open()
        val vault = LumioVault(session, database)
        PairedWallets.save(session, pairing(), nowMs = 100L)
        val wallet = PairedWallets.list(session).single()
        val store = ConnectionStore(vault.cache)
        store.connect(wallet.id, aave, wallet.evmAddresses.single())
        store.connect("another", aave, address)

        removeWalletHistory(vault, wallet)

        assertEquals(emptyList(), store.list(wallet.id))
        assertEquals(address, store.get("another", aave)?.address)
        database.close()
    }

    private fun pairing(): PairingPayload {
        val payload = PairingPayload(
            fingerprint = PairFixtures.fingerprint(PairFixtures.seed).toLong() and 0xFFFFFFFFL,
            name = "Demo",
            autoNameBase = "Demo",
            accounts = listOf(PairFixtures.ethereumAccount(0, "Main", seed = PairFixtures.seed)),
        )
        return PairImport.of(UR(PairingCodec.UR_TYPE, PairingCodec.encode(payload, null)))
    }
}
