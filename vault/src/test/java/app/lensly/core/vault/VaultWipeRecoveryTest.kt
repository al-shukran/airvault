package app.lensly.core.vault

import app.lensly.ui.camera.PhotoStore
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * A reset that fails half way. The erase is recorded before any key or file goes, so a failed erase leaves either the vault as it was,
 * or a vault that stays hidden until the next gate finishes the erase. No vault that exists but cannot be opened is left on the phone.
 */
class VaultWipeRecoveryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    private val keys = MemoryKeystore()
    private lateinit var layout: VaultLayout
    private lateinit var vault: Vault

    /** Folders a test takes write access from. They get it back after the test, so the temporary folder can be removed. */
    private val denied = mutableListOf<File>()

    @Before
    fun setUp() {
        layout = VaultLayout(File(tmp.root, "vault"), File(tmp.root, "photos"))
        vault = Vault(layout, keys, clock, KDF)
    }

    @After
    fun giveBackWriteAccess() {
        denied.forEach {
            it.setWritable(true)
            it.setReadable(true)
            it.setExecutable(true)
        }
    }

    @Test
    fun aResetThatCannotListTheVaultFolderFailsInsteadOfReportingSuccess() {
        createVault()
        deny(layout.root)
        layout.root.setReadable(false)
        layout.root.setExecutable(false)
        assumeFalse(layout.root.listFiles() != null)

        assertFailsWith<VaultException> { runBlocking { vault.wipe() } }

        // The folder is readable again, so the attempt below judges the vault itself and not the missing permissions.
        giveBack(layout.root)
        assertNull(keys.folderKeyIds().firstOrNull())
        assertNeverOpens(attempt(APP))
    }

    @Test
    fun aResetThatCannotWriteItsMarkerStillDeletesTheKeys() {
        createVault()
        deny(layout.root)

        assertFailsWith<VaultException> { runBlocking { vault.wipe() } }

        giveBack(layout.root)
        // The vault is never kept: its Keystore keys are gone, so the right password opens nothing.
        assertNull(keys.folderKeyIds().firstOrNull())
        assertFailsWith<VaultException> { keys.hardwareKey() }
        assertNeverOpens(attempt(APP))
    }

    @Test
    fun anEraseThatCannotWriteItsMarkerIsNotAnEraseThatKeepsTheVault() {
        var erased = 0
        // The folder takes no new file, so the marker cannot be written. It takes changes again once the keys are deleted, so the files go.
        val filesGoAfterTheKeys = object : VaultKeys by keys {
            override fun deleteAll() {
                giveBack(layout.root)
                keys.deleteAll()
            }
        }
        val withHook = Vault(layout, filesGoAfterTheKeys, clock, KDF, onErased = { erased++ })
        createVault()
        // Neither failure copy verifies, so the next try erases the vault before it checks the password.
        File(layout.root, "failures.bin").writeBytes(ByteArray(64))
        File(layout.root, "failures.bak").writeBytes(ByteArray(64))
        FailureStore.forget(layout.root)
        deny(layout.root)

        val result = attempt(APP, withHook)

        giveBack(layout.root)
        assertTrue(result is UnlockResult.Erased, "Expected Erased but was $result")
        assertEquals(1, erased)
        // No marker records the erase: the key file that is gone does.
        assertFalse(layout.wipeMarker.exists())
        assertFalse(layout.vaultKey.exists())
        assertNull(keys.folderKeyIds().firstOrNull())
        assertNeverOpens(attempt(APP))
    }

    @Test
    fun theEraseRemovesThePromotionMarkerAndTheKeyFileFirst() {
        createVault()
        unlocked(attempt(APP)).close()
        assertTrue(layout.promotionMarker.exists())
        // A task on the sealer holds the erase at its wait for the photo copies, before the other files.
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        PhotoStore.sealer.execute {
            started.countDown()
            release.await(30, TimeUnit.SECONDS)
        }
        assertTrue(started.await(10, TimeUnit.SECONDS))
        val erase = thread { runBlocking { vault.wipe() } }
        try {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while (layout.vaultKey.exists() && System.nanoTime() < deadline) Thread.sleep(10)

            assertFalse(layout.vaultKey.exists(), "The key file is still there while the erase waits for the photo copies")
            assertFalse(layout.promotionMarker.exists())
            assertTrue(layout.header.exists())
            assertTrue(layout.wipeMarker.exists())
        } finally {
            release.countDown()
            erase.join(30_000)
        }
        assertFalse(layout.root.exists())
    }

    @Test
    fun aResetThatStopsAfterItsKeysIsFinishedAtTheNextGate() {
        createVault()
        // A wallet folder that cannot be deleted stops the erase after the keys are gone.
        deny(layout.wallets)

        assertFailsWith<VaultException> { runBlocking { vault.wipe() } }

        giveBack(layout.wallets)
        assertFalse(vault.exists())
        assertTrue(vault.isPartial())
        assertTrue(runBlocking { vault.finishPendingWipe() })
        assertFalse(layout.root.exists())
        assertTrue(vault.isBeforeSetup())
    }

    @Test
    fun aFinishThatFailsAgainKeepsTheVaultShut() {
        createVault()
        deny(layout.wallets)
        assertFailsWith<VaultException> { runBlocking { vault.wipe() } }

        assertFalse(runBlocking { vault.finishPendingWipe() })

        assertFalse(vault.exists())
        assertTrue(vault.isPartial())
        assertRejected(attempt(APP))
        assertFailsWith<IllegalStateException> { runBlocking { vault.create(APP.toCharArray()) } }
        assertTrue(layout.wipeMarker.exists())
    }

    @Test
    fun aKeyThatCannotBeDeletedLeavesNoVaultAndNothingToFinish() {
        createVault()
        keys.failDeleteAll = true

        assertFailsWith<VaultException> { runBlocking { vault.wipe() } }

        // Every file is gone, so the erase has nothing left to finish. The key that stayed is inert, and the next create replaces it.
        assertFalse(layout.root.exists())
        assertFalse(layout.wipeMarker.exists())
        assertTrue(vault.isBeforeSetup())
    }

    @Test
    fun aFinishWithNoErasePendingLeavesTheVaultAlone() {
        createVault()

        assertTrue(runBlocking { vault.finishPendingWipe() })

        unlocked(attempt(APP)).close()
    }

    @Test
    fun aProcessThatStoppedAfterItsKeysIsFinishedAndTheAppCanCreateAVaultAgain() {
        createVault()
        // The process stopped after its keys went and before any file did: the keys are gone, the files and the marker are still there.
        keys.deleteAll()
        layout.wipeMarker.writeBytes(ByteArray(0))
        val relaunched = Vault(layout, keys, clock, KDF)

        assertTrue(runBlocking { relaunched.finishPendingWipe() })

        assertEquals(CreateResult.Created, runBlocking { relaunched.create(APP.toCharArray()) })
    }

    @Test
    fun aProcessThatStoppedBeforeItsKeysIsFinishedWithTheKeys() {
        createVault()
        // The process stopped right after the marker was written: the keys and every file are still there, and the vault is already hidden.
        layout.wipeMarker.writeBytes(ByteArray(0))
        assertFalse(vault.exists())
        assertRejected(attempt(APP))

        assertTrue(runBlocking { vault.finishPendingWipe() })

        assertNull(keys.folderKeyIds().firstOrNull())
        assertEquals(0, keys.failureMacKeyCount())
        assertFailsWith<VaultException> { keys.hardwareKey() }
        assertFalse(layout.root.exists())
    }

    @Test
    fun aProcessThatStoppedAfterTheLastFileIsFinished() {
        createVault()
        // Every key and file went, and the process stopped before the marker did.
        keys.deleteAll()
        layout.root.listFiles()!!.forEach { it.deleteRecursively() }
        layout.wipeMarker.writeBytes(ByteArray(0))

        assertTrue(runBlocking { vault.finishPendingWipe() })

        assertFalse(layout.root.exists())
        assertTrue(vault.isBeforeSetup())
    }

    @Test
    fun theDuressPasswordOpensNothingWhileAnEraseIsPending() {
        createVault()
        val real = unlocked(attempt(APP))
        assertEquals(DuressResult.Enabled, runBlocking { vault.setDuress(real, DURESS.toCharArray()) { it.createWallet() } })
        real.close()
        layout.wipeMarker.writeBytes(ByteArray(0))

        assertRejected(attempt(DURESS))
        assertTrue(runBlocking { vault.finishPendingWipe() })
        assertRejected(attempt(DURESS))
        assertFalse(layout.root.exists())
    }

    @Test
    fun anEraseThatAShredErrorEndedIsFinishedByTheNextGateWithTheAppsErase() {
        // #2956: the wipe deleted every file and its marker, then threw the Error. The erase's caller never reached the app's erase, and no
        // marker was left for the next gate to finish it.
        var erased = 0
        val withHook = Vault(layout, keys, clock, KDF, onErased = { erased++ })
        createVault()
        val error = InternalError("vm")
        shredOverwriteForTesting = { throw error }
        try {
            assertFailsWith<InternalError> { runBlocking { withHook.wipe() } }
        } finally {
            shredOverwriteForTesting = null
        }
        assertFalse(layout.vaultKey.exists())

        assertTrue(runBlocking { withHook.finishPendingWipe() })

        assertEquals(1, erased, "the app's erase ran")
        assertFalse(layout.root.exists())
    }

    @Test
    fun theFinishRunsTheAppsEraseOnlyWhenAnEraseWasPending() {
        var erased = 0
        val withHook = Vault(layout, keys, clock, KDF, onErased = { erased++ })
        createVault()

        assertTrue(runBlocking { withHook.finishPendingWipe() })
        assertEquals(0, erased)

        layout.wipeMarker.writeBytes(ByteArray(0))
        assertTrue(runBlocking { withHook.finishPendingWipe() })
        // The app's stores outside the vault go too, even when the process died before the caller of the erase reached them.
        assertEquals(1, erased)
    }

    @Test
    fun aKeyFailureOfAnyKindStillRemovesEveryFile() {
        createVault()

        val failure = assertFailsWith<VaultException> { wipeVault(layout) { throw IllegalStateException("keystore gone") } }

        assertIs<IllegalStateException>(failure.cause)
        assertFalse(layout.root.exists())
    }

    private fun createVault() {
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
    }

    /** Takes the write access of [dir], so nothing directly inside it can be deleted. A root user can still write, and then the test is skipped. */
    private fun deny(dir: File) {
        denied += dir
        dir.setWritable(false)
        assumeFalse(dir.canWrite())
    }

    /** Restores every permission [deny] and the tests took, so a later assertion reads the folder as the app would. */
    private fun giveBack(dir: File) {
        dir.setWritable(true)
        dir.setReadable(true)
        dir.setExecutable(true)
    }

    /** Moves the clock past any failure delay, then tries [password]. */
    private fun attempt(password: String, gate: Vault = vault): UnlockResult {
        clock.advance(MAX_WAIT)
        return runBlocking { gate.unlock(password.toCharArray()) }
    }

    private fun unlocked(result: UnlockResult): VaultSession {
        assertTrue(result is UnlockResult.Unlocked, "Expected Unlocked but was $result")
        return (result as UnlockResult.Unlocked).session
    }

    /** The vault is inert: with its keys gone the right password opens nothing, and the unverifiable vault is erased at this gate. */
    private fun assertNeverOpens(result: UnlockResult) {
        assertTrue(result is UnlockResult.Erased || result is UnlockResult.Rejected, "Expected no unlock but was $result")
    }

    private fun assertRejected(result: UnlockResult) {
        assertTrue(result is UnlockResult.Rejected, "Expected Rejected but was $result")
    }

    private companion object {
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val DURESS = "Gh5%Rt8!Yu2#Pk6@Ws3Fn"
        const val MAX_WAIT = FailureDelay.MAX_CAP_MS + 1
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
