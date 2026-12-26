package app.lumio

import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.DuressResult
import app.lensly.core.vault.FailureDelay
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultKeys
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lumio.data.cache.CachePolicy
import app.lumio.data.db.LumioDatabase
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * What an unlock leaves to the background, with the real [LumioApp]: the vault's own cleanup, which opening Lumio does not wait for, and the
 * check of the website data, which a new start of the app makes up for when the process ended before it. Every wait has the bound
 * [HANG_MINUTES], which only a hang reaches.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class)
class OpenAfterUnlockTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val app: LumioApp get() = RuntimeEnvironment.getApplication() as LumioApp
    private val clock = FakeClock()
    private val memory = MemoryKeystore()

    @Volatile
    private var onFolderKeyDelete: () -> Unit = {}
    private val keys = object : VaultKeys by memory {
        override fun deleteFolderKey(keyId: String) {
            onFolderKeyDelete()
            memory.deleteFolderKey(keyId)
        }
    }
    private val vault by lazy {
        Vault(VaultLayout(File(tmp.root, "lumio-vault")), keys, clock, KdfParams(memoryKiB = 8 * 1024, iterations = 1), beforeOpen = { app.beforeVaultOpens() })
    }
    private val websiteFolder get() = File(app.dataDir, "app_webview")
    private val unchecked get() = File(app.noBackupFilesDir, "website-data-unchecked")

    /** A vault with a second password, and website data that is marked as the first one's. */
    @Before
    fun setUp() {
        assertEquals(CreateResult.Created, runBlocking { vault.create(FIRST.toCharArray()) })
        val session = unlock(FIRST)
        assertEquals(DuressResult.Enabled, runBlocking { vault.setDuress(session, SECOND.toCharArray()) { it.createWallet() } })
        val database = LumioDatabase.open(app, lumioDatabaseFile(VaultLayout.of(app)))
        val lumio = LumioVault(session, database)
        runBlocking { app.websiteData.mark(lumio.cache) }
        lumio.wipe()
        session.close()
        database.close()
        // The unlock above left the data unchecked, as nothing opened Lumio for it. A start settles that, and then the data is written.
        startAgain()
        File(websiteFolder.apply { mkdirs() }, "Cookies").writeText("a session")
    }

    @Test
    fun lumioOpensWhileTheVaultsCleanupIsStillRunning() {
        val stopped = CompletableFuture<Unit>()
        val goOn = CountDownLatch(1)
        onFolderKeyDelete = { if (stopped.complete(Unit)) goOn.await() }
        val thread = Executors.newSingleThreadExecutor()
        try {
            val session = unlock(SECOND)
            stopped.get(HANG_MINUTES, TimeUnit.MINUTES)

            val opened = thread.submit<Boolean> { app.vaultGate.adopt(session, app.vaultGate.unlockEpoch()) }

            assertTrue(opened.get(HANG_MINUTES, TimeUnit.MINUTES))
            assertNotNull(app.lumioVault())
        } finally {
            goOn.countDown()
            thread.shutdown()
        }
        runBlocking { vault.awaitCleanup() }
        app.vaultGate.lock()
    }

    /** The vault of the tests above is their own, so this one looks at the vault that the app builds. It cannot open here: it needs the Android Keystore. */
    @Test
    fun theAppsOwnVaultMarksTheWebsiteDataBeforeItOpens() {
        assertFalse(unchecked.exists())
        fun Any.field(name: String): Any = javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this)

        @Suppress("UNCHECKED_CAST")
        val beforeOpen = app.vaultGate.field("vault").field("beforeOpen") as () -> Int
        beforeOpen()

        assertTrue(unchecked.exists(), "the app's vault does not run the app's hook")
    }

    @Test
    fun websiteDataThatNoUnlockHasCheckedGoesAtTheNextStart() {
        for (password in listOf(FIRST, SECOND)) {
            File(websiteFolder.apply { mkdirs() }, "Cookies").writeText("a session")
            // The process ends right after the unlock: Lumio never opens for the session.
            unlock(password).close()
            assertTrue(websiteFolder.exists(), "an unlock deletes nothing itself")

            startAgain()

            assertFalse(websiteFolder.exists(), "the website data outlived a process that ended before its check")
        }
        runBlocking { vault.awaitCleanup() }
    }

    @Test
    fun websiteDataThatAnUnlockHasCheckedStaysAtTheNextStart() = runBlocking {
        val session = unlock(FIRST)
        assertTrue(unchecked.exists(), "the unlock marks the data")
        app.vaultGate.adopt(session, app.vaultGate.unlockEpoch())
        val lumio = assertNotNull(app.lumioVault())
        withTimeout(TimeUnit.MINUTES.toMillis(HANG_MINUTES)) { while (unchecked.exists()) delay(20) }

        startAgain()

        assertTrue(websiteFolder.exists(), "the vault's own website data is kept")
        assertNotNull(lumio.cache.get(CachePolicy.LastKnown, "website-data"))
        app.vaultGate.lock()
    }

    @Test
    fun aPurgeThatRunsAfterALaterUnlockLeavesTheMarkOfThatUnlock() = runBlocking {
        val earlier = unlock(FIRST)
        val later = unlock(SECOND)
        vault.awaitCleanup()

        app.purgeUnkept(earlier)
        assertTrue(unchecked.exists(), "the purge of the earlier unlock removed the mark of the later one")

        app.purgeUnkept(later)
        assertFalse(unchecked.exists())
        assertFalse(websiteFolder.exists(), "the later vault's purge deletes the data of the earlier one")
        earlier.close()
        later.close()
    }

    /** What the app does when its process starts. */
    private fun startAgain() = app.onCreate()

    private fun unlock(password: String): VaultSession {
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        val result = runBlocking { vault.unlock(password.toCharArray()) }
        assertIs<UnlockResult.Unlocked>(result)
        return result.session
    }

    private companion object {
        const val HANG_MINUTES = 2L
        const val FIRST = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val SECOND = "Hj3\$kP9wQz!Lm6Tn2Ysd"
    }
}
