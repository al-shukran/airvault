package app.lumio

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
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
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
 * transaction row go, and the promoted vault's row stays.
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
        val photos = galleryStoreFor(vault, VaultLayout(File(tmp.root, "lumio-vault")), DURESS.toCharArray(), release = app.vaultGate::release)
        assertNotNull(photos, "The Duress Password opens the gallery of the promoted vault.").close()
        // The purge runs in the background, so it shows only after it has had time to run.
        delay(SETTLE_MS)
        assertCleared(database)
        database.close()
    }

    @Test
    fun aDuressUnlockThatALockRefusesClearsTheRealVaultsData() = runBlocking {
        val (vault, database) = realAndDecoy()
        val gate = app.vaultGate
        val epoch = gate.unlockEpoch()
        val promoted = unlocked(vault.unlock(DURESS.toCharArray()))
        assertEquals(1, promoted.side)
        gate.lock()
        assertFalse(gate.adopt(promoted, epoch), "The vault was locked during the unlock, so its session is not kept.")
        delay(SETTLE_MS)
        assertCleared(database)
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
        assertEquals(2, rowsIn(database, "tx"), "The real and the decoy transaction are in the table.")
        clock.advance(ONE_DAY_MS)
        return vault to database
    }

    private fun assertCleared(database: LumioDatabase) {
        assertFalse(File(receiveShareDir(app), "receive-qr.png").exists(), "The receive code of the real vault goes.")
        assertEquals(1, rowsIn(database, "tx"), "Only the promoted vault's transaction row is left.")
        assertTrue(app.vaultGate.openSession() == null, "The vault stays locked.")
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
        const val SETTLE_MS = 1_500L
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
