package app.lumio

import app.lensly.app.VaultGate
import app.lensly.app.testVaultGate
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.DuressResult
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.ui.navigation.galleryStoreFor
import app.lumio.data.db.LumioDatabase
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxStatus
import app.lumio.ui.receive.receiveShareDir
import java.io.File
import java.math.BigInteger
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * A Duress Password unlock whose session the gate does not keep erases the real vault as any unlock does, so Lumio's purge runs on it too
 * (#3723): the cover gallery's unlock, and an unlock refused because the vault was locked meanwhile. The real vault's receive code and
 * transaction row go, and the promoted vault's row stays. The gate is built on the vault that ran the promotion, with the app's purge, so
 * the session is closed by that vault once its own cleanup is done, exactly once.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class)
class DuressUnkeptUnlockClearsRealRowsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val app: LumioApp get() = RuntimeEnvironment.getApplication() as LumioApp

    @Test
    fun aDuressPasswordAtTheCoverGalleryClearsTheRealVaultsData() = runBlocking {
        val (vault, database) = realAndDecoy()
        val gate = purgingGate(vault, database)
        val photos = galleryStoreFor(vault, VaultLayout(File(tmp.root, "lumio-vault")), DURESS.toCharArray(), release = gate::release)
        assertNotNull(photos, "The Duress Password opens the gallery of the promoted vault.").close()
        assertCleared(gate, database)
        database.close()
    }

    @Test
    fun aDuressUnlockThatALockRefusesClearsTheRealVaultsData() = runBlocking {
        val (vault, database) = realAndDecoy()
        val gate = purgingGate(vault, database)
        val epoch = gate.unlockEpoch()
        val promoted = unlocked(vault.unlock(DURESS.toCharArray()))
        assertEquals(1, promoted.side)
        gate.lock()
        assertFalse(gate.adopt(promoted, epoch), "The vault was locked during the unlock, so its session is not kept.")
        assertCleared(gate, database)
        assertEquals(listOf(promoted), purged, "The refused session is the one purged.")
        database.close()
    }

    /**
     * A vault with a Duress Password whose decoy has a transaction of its own, and the real vault's transaction and shared receive code. The
     * rows go in through vaults of their own, so no purge of the app's runs while they are seeded.
     */
    private suspend fun realAndDecoy(): Pair<Vault, LumioDatabase> {
        val clock = FakeClock()
        val vault = Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), clock, KdfParams(memoryKiB = 8 * 1024, iterations = 1))
        assertEquals(CreateResult.Created, vault.create(REAL.toCharArray()))
        val gate = testVaultGate(vault)
        gate.adopt(unlocked(vault.unlock(REAL.toCharArray())), gate.unlockEpoch())
        val database = LumioDatabase.open(app, lumioDatabaseFile(VaultLayout.of(app)))
        assertEquals(
            DuressResult.Enabled,
            gate.setDuress(gate.openSession()!!, DURESS.toCharArray()) { decoy ->
                decoy.createWallet()
                runBlocking { LumioVault(decoy, database).txs.put(listOf(DECOY_TX)) }
            },
        )
        gate.lock()
        clock.advance(ONE_DAY_MS)
        val real = unlocked(vault.unlock(REAL.toCharArray()))
        LumioVault(real, database).txs.put(listOf(REAL_TX))
        real.close()
        File(receiveShareDir(app).apply { mkdirs() }, "receive-qr.png").writeBytes(byteArrayOf(1, 2, 3))
        File(File(app.dataDir, "app_webview").apply { mkdirs() }, "Cookies").writeText("the real vault's session")
        assertEquals(2, rowsIn(database, "tx"), "The real and the decoy transaction are in the table.")
        clock.advance(ONE_DAY_MS)
        return vault to database
    }

    /** The sessions the app's purge ran on, what the promoted session read right after it, and the sessions the vault closed. */
    private val purged = CopyOnWriteArrayList<VaultSession>()
    private val readAfterPurge = CopyOnWriteArrayList<LumioTx?>()
    private val closed = CopyOnWriteArrayList<VaultSession>()

    /**
     * A gate on [vault] with the app's own purge. Right after the purge, the session it ran on reads the promoted transaction back, so the row
     * that is left is shown to be the promoted vault's, not just counted. [vault] notes each session it closes.
     */
    private fun purgingGate(vault: Vault, database: LumioDatabase): VaultGate {
        vault.sessionClosedForTesting = { closed += it }
        return testVaultGate(vault, purge = { session ->
            app.purgeUnkept(session)
            purged += session
            val lumio = LumioVault(session, database)
            try {
                readAfterPurge += lumio.txs.tx(DECOY_TX.account, DECOY_TX.id)
            } finally {
                lumio.wipe()
            }
        })
    }

    private suspend fun assertCleared(gate: VaultGate, database: LumioDatabase) {
        // The purge runs in the background, and the vault closes the session last.
        withTimeout(SETTLE_MS) { while (closed.isEmpty()) delay(20) }
        assertEquals(purged.toList(), closed.toList(), "The vault that ran the promotion closes the purged session, once.")
        assertFalse(File(receiveShareDir(app), "receive-qr.png").exists(), "The receive code of the real vault goes.")
        assertFalse(File(app.dataDir, "app_webview").exists(), "The website data of the real vault goes.")
        assertEquals(1, rowsIn(database, "tx"), "One transaction row is left.")
        assertEquals(listOf<LumioTx?>(DECOY_TX), readAfterPurge.toList(), "The row left is the promoted vault's: its session reads it.")
        assertTrue(gate.openSession() == null, "The vault stays locked.")
    }

    /** The number of rows in [table], whatever key they are sealed under. */
    private fun rowsIn(database: LumioDatabase, table: String): Int =
        database.openHelper.readableDatabase.query("SELECT COUNT(*) FROM $table").use { cursor ->
            cursor.moveToFirst()
            cursor.getInt(0)
        }

    private fun unlocked(result: UnlockResult): VaultSession {
        assertIs<UnlockResult.Unlocked>(result)
        return result.session
    }

    private companion object {
        const val REAL = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val DURESS = "Hj3\$kP9wQz!Lm6Tn2Ysd"
        const val ONE_DAY_MS = 24 * 60 * 60 * 1000L
        const val SETTLE_MS = 10_000L
        val REAL_TX = txOf(1, "0x" + "ab".repeat(20))
        val DECOY_TX = txOf(2, "0x" + "cd".repeat(20))

        fun txOf(n: Int, account: String) = LumioTx(
            id = "EVM:1:0x$n:native",
            network = NetworkId(Networks.evm(1), testnet = false),
            account = account,
            hash = "0x$n",
            timestampMs = 1_000L * n,
            asset = TxAsset(null, "ETH", "Ether", 18),
            amount = BigInteger.TEN.pow(18),
            direction = TxDirection.IN,
            fee = null,
            counterparty = "0x" + "ef".repeat(20),
            status = TxStatus.CONFIRMED,
            confirmations = 1_000L,
            inputData = null,
            memo = "memo $n",
        )
    }
}
