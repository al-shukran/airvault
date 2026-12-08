package app.lensly.core.vault

import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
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
 * The erase after the owner's wrong tries in a row, through the vault: the wipe on the last allowed try, the warning, the reset on a
 * right password, and the same outcome whether or not a Decoy Vault exists.
 */
class VaultEraseTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    private val keys = MemoryKeystore()
    private lateinit var layout: VaultLayout
    private lateinit var vault: Vault

    /** Files and folders a test takes write access from. They get it back after the test, so the temporary folder can be removed. */
    private val denied = mutableListOf<File>()

    @Before
    fun setUp() {
        layout = VaultLayout(File(tmp.root, "vault"))
        vault = Vault(layout, keys, clock, KDF)
    }

    @After
    fun giveBackWriteAccess() {
        denied.forEach { it.setWritable(true) }
    }

    @Test
    fun anEraseWithNoDurableRecordIsNotReportedAsDone() {
        val probe = EraseProbe()
        probe.createVault()

        assertRejected(probe.lastWrongTryWithStorageFailing())

        assertEquals(0, probe.erased)
        // Neither record of an erase is there: no marker, and the key file is where it was.
        assertFalse(layout.wipeMarker.exists())
        assertTrue(layout.vaultKey.exists())
    }

    @Test
    fun afterAnEraseThatLeftNoRecordNoPasswordOpensTheVault() {
        val probe = EraseProbe()
        probe.createVault()
        val real = unlocked(attempt(APP))
        assertEquals(DuressResult.Enabled, runBlocking { vault.setDuress(real, DURESS.toCharArray()) { it.createWallet() } })
        val vaultKey = real.copyOfVaultKey()
        val side = real.side
        real.close()
        assertRejected(probe.lastWrongTryWithStorageFailing())
        val keyFile = layout.vaultKey.readBytes()

        for (password in listOf(APP, DURESS, WRONG)) {
            val stretches = probe.stretches
            val erases = probe.keys.deleteAlls

            assertRejected(attempt(password))

            // The erase ran again before any password was tried, and nothing was promoted: the key file is the one the erase left.
            assertEquals(erases + 1, probe.keys.deleteAlls, password)
            assertEquals(stretches, probe.stretches, password)
            assertTrue(keyFile.contentEquals(layout.vaultKey.readBytes()), password)
        }
        // The Vault Key that a biometric unlock holds opens nothing either, and the erase runs again there too.
        val erases = probe.keys.deleteAlls
        assertNull(runBlocking { vault.unlockWithVaultKey(vaultKey, side) })
        assertEquals(erases + 1, probe.keys.deleteAlls)
        assertEquals(0, probe.erased)
    }

    @Test
    fun anEraseOwedWhoseCauseIsGoneStillRunsBeforeTheRightPassword() {
        val probe = EraseProbe()
        probe.createVault()
        // The hardware key is gone for good, so the right password's try erases the vault, and the storage fails right after its count.
        keys.hardwareKeyInvalidated = true
        probe.failStorageAfterTheNextCount()
        assertRejected(attempt(APP))
        assertEquals(0, probe.erased)

        // The cause is gone, and the saved count is far from the erase count: only the owed erase keeps the vault shut.
        keys.hardwareKeyInvalidated = false
        val stretches = probe.stretches
        assertRejected(attempt(APP))
        assertEquals(stretches, probe.stretches)

        giveBackStorage()
        assertEquals(UnlockResult.Erased, attempt(APP))
        assertEquals(1, probe.erased)
        assertFalse(layout.root.exists())
    }

    @Test
    fun anOwedEraseIsFinishedByTheNextUnlock() {
        val probe = EraseProbe()
        probe.createVault()
        assertRejected(probe.lastWrongTryWithStorageFailing())

        giveBackStorage()

        assertEquals(UnlockResult.Erased, attempt(APP))
        assertEquals(1, probe.erased)
        assertFalse(layout.root.exists())
        assertRejected(attempt(APP))
        assertEquals(1, probe.erased)
    }

    @Test
    fun aRestartAfterAnUnrecordedEraseStillErasesFirst() {
        val probe = EraseProbe()
        probe.createVault()
        assertRejected(probe.lastWrongTryWithStorageFailing())
        giveBackStorage()

        // A new process: the vault object and the in-memory state are gone, and the saved count is read from the copies on disk.
        FailureStore.forget(layout.root)
        val restarted = EraseProbe()
        assertEquals(UnlockResult.Erased, attempt(APP))

        // The kept count erased the vault before the password was tried.
        assertEquals(0, restarted.stretches)
        assertEquals(1, restarted.erased)
        assertFalse(layout.root.exists())
        assertRejected(attempt(APP))
    }

    @Test
    fun theLastAllowedWrongTryErasesTheVaultAndNothingOpensIt() {
        createVault()
        setEraseAfter(5)

        repeat(4) { assertRejected(attempt(WRONG)) }
        assertEquals(UnlockResult.Erased, attempt(WRONG))

        assertFalse(layout.root.exists())
        assertFalse(vault.exists())
        assertNull(runBlocking { vault.triesBeforeErase() })
        assertRejected(attempt(APP))
    }

    @Test
    fun theLastAllowedWrongTryShredsAPlainVideoThatAnInterruptedRecordingLeft() {
        val recording = File(tmp.root, "cache/recording.mp4").apply {
            parentFile.mkdirs()
            writeBytes(ByteArray(64) { 7 })
        }
        layout = VaultLayout(File(tmp.root, "vault"), recording = recording)
        vault = Vault(layout, keys, clock, KDF)
        createVault()
        setEraseAfter(3)

        repeat(2) { assertRejected(attempt(WRONG)) }
        assertTrue(recording.exists())
        assertEquals(UnlockResult.Erased, attempt(WRONG))

        assertFalse(recording.exists())
    }

    @Test
    fun aLeftoverVideoThatCannotBeDeletedStaysReportedAsErasedAndIsFinishedAtTheNextGate() {
        // A folder with a file in it stands in for a recording that cannot be deleted.
        val recording = File(tmp.root, "cache/recording.mp4").apply { mkdirs() }
        File(recording, "in-the-way").writeBytes(byteArrayOf(1))
        layout = VaultLayout(File(tmp.root, "vault"), recording = recording)
        vault = Vault(layout, keys, clock, KDF)
        createVault()
        setEraseAfter(3)

        repeat(2) { assertRejected(attempt(WRONG)) }
        assertEquals(UnlockResult.Erased, attempt(WRONG))

        // The leftover is not kept silently: the erase stays marked, so the vault stays shut and the next gate tries again.
        assertTrue(layout.isPartial())
        assertFalse(runBlocking { vault.finishPendingWipe() })
        recording.deleteRecursively()
        assertTrue(runBlocking { vault.finishPendingWipe() })
        assertTrue(layout.isBeforeSetup())
    }

    @Test
    fun aKeyDeleteFailureStillErasesTheFilesOnTheLastWrongTry() {
        createVault()
        setEraseAfter(3)
        keys.failDeleteAll = true

        repeat(2) { assertRejected(attempt(WRONG)) }
        assertEquals(UnlockResult.Erased, attempt(WRONG))

        assertFalse(layout.root.exists())
        assertFalse(vault.exists())
    }

    @Test
    fun theLowestEraseCountErasesOnTheThirdWrongTry() {
        createVault()
        setEraseAfter(3)

        assertNull(runBlocking { vault.triesBeforeErase() })
        assertRejected(attempt(WRONG))
        assertEquals(2, runBlocking { vault.triesBeforeErase() })
        assertRejected(attempt(WRONG))
        assertEquals(1, runBlocking { vault.triesBeforeErase() })
        assertEquals(UnlockResult.Erased, attempt(WRONG))

        assertFalse(vault.exists())
    }

    @Test
    fun theWarningShowsFromThreeTriesBeforeTheErase() {
        createVault()
        setEraseAfter(5)

        assertNull(runBlocking { vault.triesBeforeErase() })
        attempt(WRONG)
        assertNull(runBlocking { vault.triesBeforeErase() })
        attempt(WRONG)
        assertEquals(3, runBlocking { vault.triesBeforeErase() })
        attempt(WRONG)
        assertEquals(2, runBlocking { vault.triesBeforeErase() })
        attempt(WRONG)
        assertEquals(1, runBlocking { vault.triesBeforeErase() })
    }

    @Test
    fun aRightPasswordResetsTheCount() {
        createVault()
        setEraseAfter(5)
        repeat(4) { attempt(WRONG) }

        unlocked(attempt(APP)).close()
        repeat(4) { assertRejected(attempt(WRONG)) }

        assertTrue(vault.exists())
        assertEquals(1, runBlocking { vault.triesBeforeErase() })
    }

    @Test
    fun theCountSurvivesARestartOfTheVault() {
        createVault()
        setEraseAfter(5)
        repeat(3) { attempt(WRONG) }

        // A new process: the in-memory state is gone, and the count is read from the stored copies.
        FailureStore.forget(layout.root)
        vault = Vault(layout, keys, clock, KDF)

        assertEquals(2, runBlocking { vault.triesBeforeErase() })
        assertRejected(attempt(WRONG))
        assertEquals(UnlockResult.Erased, attempt(WRONG))
    }

    @Test
    fun aWrongTryOnTheLockoutScreenCountsAndErasesToo() {
        createVault()
        setEraseAfter(5)
        repeat(4) { attempt(WRONG) }

        clock.advance(MAX_WAIT)
        assertEquals(FailureCapResult.Erased, runBlocking { vault.setFailureLimits(WRONG.toCharArray(), 10_000L, 5) })
        assertFalse(vault.exists())
    }

    @Test
    fun theEraseRemovesTheDecoyTooAndLooksTheSameAsNoDecoy() {
        createVault()
        val real = unlocked(attempt(APP))
        assertEquals(DuressResult.Enabled, runBlocking { vault.setDuress(real, DURESS.toCharArray()) { it.createWallet() } })
        real.close()
        setEraseAfter(5)

        repeat(4) { assertRejected(attempt(WRONG)) }
        assertEquals(UnlockResult.Erased, attempt(WRONG))

        assertFalse(layout.root.exists())
        assertRejected(attempt(DURESS))
        assertRejected(attempt(APP))
    }

    @Test
    fun theEraseCountIsSetInTheSettingsAndBounded() {
        createVault()
        assertEquals(FailureCapResult.Saved, runBlocking { vault.setFailureLimits(APP.toCharArray(), null, 20) })
        assertEquals(20, runBlocking { vault.failureEraseAfter() })

        assertFailsWith<IllegalArgumentException> { runBlocking { vault.setFailureLimits(APP.toCharArray(), null, 2) } }
        assertFailsWith<IllegalArgumentException> { runBlocking { vault.setFailureLimits(APP.toCharArray(), null, 21) } }
        assertEquals(20, runBlocking { vault.failureEraseAfter() })
    }

    @Test
    fun aRestoredOlderPairErasesTheVaultAtTheNextAttemptEvenWithTheRightPassword() {
        createVault()
        setEraseAfter(5)
        val primary = File(layout.root, FailureStore.PRIMARY_FILE_NAME)
        val backup = File(layout.root, FailureStore.BACKUP_FILE_NAME)
        val olderPrimary = primary.readBytes()
        val olderBackup = backup.readBytes()
        assertRejected(attempt(WRONG))

        // Restoring both older copies leaves no copy that verifies. The count is unknown, so the threshold counts as reached.
        primary.writeBytes(olderPrimary)
        backup.writeBytes(olderBackup)
        FailureStore.forget(layout.root)
        vault = Vault(layout, keys, clock, KDF)

        assertEquals(UnlockResult.Erased, attempt(APP))
        assertFalse(layout.root.exists())
        assertRejected(attempt(APP))
    }

    @Test
    fun aBlockedTryDoesNotAddAndAFullDiskAtTheEraseThresholdErasesNothing() {
        createVault()
        setEraseAfter(3)
        assertRejected(attempt(WRONG))
        assertRejected(attempt(WRONG))

        // A try during the wait is refused and not counted, so the count stays at two.
        assertRejected(runBlocking { vault.unlock(APP.toCharArray()) })
        assertEquals(2, vault.failureCountForTesting())

        // The next try is the owner's last allowed one, and the disk is full, so it cannot be counted. It gets no verdict, and nothing
        // is erased.
        layout.root.setWritable(false)
        try {
            assumeFalse(layout.root.canWrite())
            assertRejected(attempt(WRONG))
            assertRejected(attempt(APP))
            assertTrue(vault.exists())
        } finally {
            layout.root.setWritable(true)
        }

        // With the disk writable again, the right password opens the vault.
        unlocked(attempt(APP)).close()
    }

    @Test
    fun anAttemptWithNoVaultRefusesAndCreatesNothing() {
        assertRejected(attempt(APP))
        assertRejected(attempt(WRONG))
        assertFalse(layout.root.exists())
    }

    private fun createVault() {
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
    }

    /** Keys that count the erases that reach the Keystore. */
    private class CountingKeys(val inner: MemoryKeystore) : VaultKeys by inner {
        var deleteAlls = 0

        override fun deleteAll() {
            deleteAlls++
            inner.deleteAll()
        }
    }

    /**
     * Makes [vault] a vault that counts its password stretches, its erases and the runs of its erase hook, and that can make the storage
     * fail between the count of a try and the erase that try calls for.
     */
    private inner class EraseProbe {
        val keys = CountingKeys(this@VaultEraseTest.keys)
        var stretches = 0
        var erased = 0
        private var failStorageAtNextStretch = false

        init {
            vault = Vault(layout, keys, clock, KDF, onErased = { erased++ }, argon2 = { password, salt, params ->
                stretches++
                if (failStorageAtNextStretch) {
                    failStorageAtNextStretch = false
                    failStorage()
                }
                Argon2Kdf.derive(password, salt, params)
            })
        }

        fun createVault() = this@VaultEraseTest.createVault()

        /** The next password stretch, which comes after its try is counted, first makes the storage fail (see [failStorage]). */
        fun failStorageAfterTheNextCount() {
            failStorageAtNextStretch = true
        }

        /**
         * Sets the erase count to 3 and makes the third wrong try. Its count is saved, and then the storage fails: the erase it calls for
         * can write no marker, and can neither change nor remove any file of the vault folder, nor any Keystore key.
         */
        fun lastWrongTryWithStorageFailing(): UnlockResult {
            setEraseAfter(3)
            repeat(2) { assertRejected(attempt(WRONG)) }
            failStorageAfterTheNextCount()
            return attempt(WRONG)
        }
    }

    /** Takes the write access of the vault folder and of every file in it, and makes the Keystore refuse its delete. */
    private fun failStorage() {
        keys.failDeleteAll = true
        (layout.root.listFiles().orEmpty().filter { it.isFile } + layout.root).forEach {
            denied += it
            it.setWritable(false)
            assumeFalse(it.canWrite())
        }
    }

    /** Undoes [failStorage]. */
    private fun giveBackStorage() {
        keys.failDeleteAll = false
        denied.forEach { it.setWritable(true) }
    }

    /** Saves [eraseAfter] with the App Password, keeping the default cap. */
    private fun setEraseAfter(eraseAfter: Int) {
        assertEquals(FailureCapResult.Saved, runBlocking { vault.setFailureLimits(APP.toCharArray(), null, eraseAfter) })
    }

    /** Moves the clock past any failure delay, then tries [password]. */
    private fun attempt(password: String): UnlockResult {
        clock.advance(MAX_WAIT)
        return runBlocking { vault.unlock(password.toCharArray()) }
    }

    private fun unlocked(result: UnlockResult): VaultSession {
        assertTrue(result is UnlockResult.Unlocked, "Expected Unlocked but was $result")
        return (result as UnlockResult.Unlocked).session
    }

    private fun assertRejected(result: UnlockResult) {
        assertTrue(result is UnlockResult.Rejected, "Expected Rejected but was $result")
    }

    private companion object {
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val WRONG = "Zx8#Vb2!Nm5\$Qw7%Ld4"
        const val DURESS = "Gh5%Rt8!Yu2#Pk6@Ws3Fn"
        const val MAX_WAIT = FailureDelay.MAX_CAP_MS + 1
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
