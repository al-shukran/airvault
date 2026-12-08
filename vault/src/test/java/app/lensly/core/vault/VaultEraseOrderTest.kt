package app.lensly.core.vault

import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The order of an unlock attempt (FS-655): the wipe decision on the saved state is made before any password is stretched. Each case makes
 * the saved state unverifiable and counts the stretches of the attempt, which must stay at zero. [anIntactVaultStretchesOnAWrongTry] shows
 * that the count is real.
 */
class VaultEraseOrderTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    private val keys = MemoryKeystore()
    private val stretches = AtomicInteger()
    private lateinit var layout: VaultLayout
    private lateinit var vault: Vault

    @Before
    fun setUp() {
        layout = VaultLayout(File(tmp.root, "vault"))
        vault = countingVault()
    }

    @Test
    fun anIntactVaultStretchesOnAWrongTry() {
        createVault()

        assertTrue(attempt(WRONG) is UnlockResult.Rejected)
        assertTrue(stretches.get() > 0)
    }

    @Test
    fun anUnverifiableHeaderErasesBeforeAnyPasswordIsStretched() {
        createVault()
        corrupt(layout.header)
        restart()

        assertEquals(UnlockResult.Erased, attempt(APP))
        assertFalse(layout.root.exists())
        assertEquals(0, stretches.get())
    }

    @Test
    fun anUnverifiedFailureStateErasesBeforeAnyPasswordIsStretched() {
        createVault()
        corrupt(File(layout.root, FailureStore.PRIMARY_FILE_NAME))
        corrupt(File(layout.root, FailureStore.BACKUP_FILE_NAME))
        restart()

        assertEquals(UnlockResult.Erased, attempt(APP))
        assertFalse(layout.root.exists())
        assertEquals(0, stretches.get())
    }

    @Test
    fun anUnverifiableKeyFileErasesBeforeAnyPasswordIsStretched() {
        createVault()
        corrupt(layout.vaultKey)
        restart()

        assertEquals(UnlockResult.Erased, attempt(APP))
        assertFalse(layout.root.exists())
        assertEquals(0, stretches.get())
    }

    @Test
    fun aLockThatCouldNotBeSavedIsMadeAgainAfterARestartAndErasesBeforeAnyPasswordIsStretched() {
        createVault()
        corrupt(File(layout.root, FailureStore.PRIMARY_FILE_NAME))
        corrupt(File(layout.root, FailureStore.BACKUP_FILE_NAME))
        layout.root.setWritable(false)
        try {
            assumeFalse(layout.root.canWrite())
            // The first load makes the lock, and the save of the lock fails, so the lock is held in memory only.
            assertEquals(FailureStore.TAMPER_FAILURES, FailureStore(layout.root, keys).load(clock).failures)

            // A new process: a new store over the same files, which still do not verify, and a save that still fails.
            restart()

            // The erase runs, but in a folder that takes no change it can record itself neither by its marker nor by removing the key
            // file, so it is not reported, and it is owed.
            assertEquals(UnlockResult.Rejected, attempt(APP))
            assertEquals(0, stretches.get())
        } finally {
            layout.root.setWritable(true)
        }
        // With the folder writable again, the next try finishes the owed erase, before any password is stretched.
        assertEquals(UnlockResult.Erased, attempt(APP))
        assertEquals(0, stretches.get())
        assertFalse(layout.root.exists())
    }

    /**
     * The key file is read before the try is counted (FS-655 P2.3): a try whose key file cannot be read is refused, and the count stays as
     * it was. With the count saved first, this try would be counted.
     */
    @Test
    fun aTryWhoseKeyFileCannotBeReadIsNotCounted() {
        createVault()
        restart()
        layout.vaultKey.setReadable(false)
        try {
            assumeFalse(layout.vaultKey.canRead())
            clock.advance(MAX_WAIT)
            assertFailsWith<VaultException> { runBlocking { vault.unlock(APP.toCharArray()) } }
        } finally {
            layout.vaultKey.setReadable(true)
        }

        assertEquals(0, vault.failureCountForTesting())
        assertTrue(layout.root.exists())
    }

    private fun countingVault(): Vault = Vault(layout, keys, clock, KDF, argon2 = { password, salt, params ->
        stretches.incrementAndGet()
        Argon2Kdf.derive(password, salt, params)
    })

    private fun createVault() {
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
    }

    /** A new process: the in-memory state is gone, and the next attempt reads the files. */
    private fun restart() {
        FailureStore.forget(layout.root)
        vault = countingVault()
    }

    /** Moves the clock past any failure delay, then tries [password]. The stretches counted are those of this try only. */
    private fun attempt(password: String): UnlockResult {
        clock.advance(MAX_WAIT)
        stretches.set(0)
        return runBlocking { vault.unlock(password.toCharArray()) }
    }

    /** Flips the last byte of [file], which breaks its MAC or its digest. */
    private fun corrupt(file: File) {
        val bytes = file.readBytes()
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 0x01).toByte()
        file.writeBytes(bytes)
    }

    private companion object {
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val WRONG = "Zx8#Vb2!Nm5\$Qw7%Ld4"
        const val MAX_WAIT = FailureDelay.MAX_CAP_MS + 1
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
