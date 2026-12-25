package app.lensly.core.vault

import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.ProviderException
import javax.crypto.SecretKey
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Keystore errors on the Failure Delay state. On the load path, a transient Keystore exception is no verdict on the copies: after one
 * retry it is thrown as [VaultKeystoreUnavailableException], and the copies are neither locked nor rewritten. On the success save, a
 * correct password still unlocks.
 */
class FailureStoreKeystoreErrorTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    private val keys = MemoryKeystore()
    private val flaky = FlakyKeystore(keys)

    private fun File.primary() = File(this, FailureStore.PRIMARY_FILE_NAME)

    private fun File.backup() = File(this, FailureStore.BACKUP_FILE_NAME)

    /**
     * A keystore whose Delay State key calls fail when a test asks, the way a Keystore error does. A refused key creation also
     * makes the reads fail from then on, which is the case where the Keystore stops working during a save.
     */
    private class FlakyKeystore(private val inner: VaultKeys) : VaultKeys by inner {
        var failReads = false
        var refuseNewKeys = false

        override fun createFailureMacKey(seq: Long): SecretKey {
            if (refuseNewKeys) {
                failReads = true
                throw GeneralSecurityException("the Keystore refused a new key")
            }
            return inner.createFailureMacKey(seq)
        }

        override fun failureMacKey(seq: Long): SecretKey? {
            if (failReads) throw ProviderException("the key could not be read")
            return inner.failureMacKey(seq)
        }
    }

    @Test
    fun aKeyReadFailureOnLoadSurfacesUnavailableWithoutLockingOrSaving() {
        val dir = File(tmp.root, "vault")
        val store = FailureStore(dir, flaky)
        store.initialize(clock)
        store.recordFailure(store.load(clock), clock)
        val primaryBefore = dir.primary().readBytes()
        val backupBefore = dir.backup().readBytes()
        // Past the learning period, so the strictest cap would be in force if a lock were made.
        clock.advance(FailureDelay.LEARNING_PERIOD_MS)

        flaky.failReads = true
        assertFailsWith<VaultKeystoreUnavailableException> { FailureStore(dir, flaky).load(clock) }
        assertTrue(primaryBefore.contentEquals(dir.primary().readBytes()), "the primary copy was rewritten")
        assertTrue(backupBefore.contentEquals(dir.backup().readBytes()), "the backup copy was rewritten")

        // Once the Keystore answers, the state still holds the count it had, with no lock.
        flaky.failReads = false
        val kept = FailureStore(dir, flaky).load(clock)
        assertEquals(1, kept.failures)
        assertEquals(null, kept.capMs)
    }

    @Test
    fun aLoadThatCannotReadOrMakeAKeySurfacesUnavailable() {
        val dir = File(tmp.root, "vault")
        FailureStore(dir, flaky).initialize(clock)
        flaky.failReads = true
        flaky.refuseNewKeys = true

        // Nothing can be verified or saved, and a failed read is no verdict on the copies: the load throws unavailable.
        assertFailsWith<VaultKeystoreUnavailableException> { FailureStore(dir, flaky).load(clock) }
    }

    @Test
    fun aResetThatCannotRotateTheKeyIsNeverWrittenUnderTheOldOne() {
        val dir = File(tmp.root, "vault")
        val store = FailureStore(dir, flaky)
        store.initialize(clock)
        val failed = store.recordFailure(store.load(clock), clock)
        val primaryBefore = dir.primary().readBytes()
        val backupBefore = dir.backup().readBytes()

        flaky.refuseNewKeys = true
        flaky.failReads = true
        // The reset cannot make its key, so it is kept in memory for this process, and nothing is written under the key on disk.
        assertEquals(0, store.recordSuccess(failed, clock).failures)
        assertTrue(primaryBefore.contentEquals(dir.primary().readBytes()))
        assertTrue(backupBefore.contentEquals(dir.backup().readBytes()))

        // A new process sees the stored count, the stricter one, once the Keystore works again.
        flaky.refuseNewKeys = false
        flaky.failReads = false
        FailureStore.forget(dir)
        assertEquals(1, FailureStore(dir, flaky).load(clock).failures)
    }

    @Test
    fun aPersistentKeyCreationFailureDoesNotExtendTheLockFromEachAttempt() {
        val dir = File(tmp.root, "vault")
        FailureStore(dir, flaky).initialize(clock)
        // Past the learning period, so the strictest cap is the one that applies.
        clock.advance(FailureDelay.LEARNING_PERIOD_MS)
        // The copies are lost, and the Keystore refuses every new key, so the lockout cannot be saved.
        dir.primary().delete()
        dir.backup().delete()
        flaky.refuseNewKeys = true

        // The first attempt locks for one hour, from now.
        assertTrue(FailureStore(dir, flaky).checkDelay(clock, FakeClock.START_WALL).blocked)
        // Attempts inside that hour do not start another one, so the end of the wait does not move.
        clock.advance(FailureDelay.MAX_CAP_MS - 1)
        assertTrue(FailureStore(dir, flaky).checkDelay(clock, FakeClock.START_WALL).blocked)
        clock.advance(1)
        // The hour has run out, so the owner is no longer held.
        assertFalse(FailureStore(dir, flaky).checkDelay(clock, FakeClock.START_WALL).blocked)
    }

    @Test
    fun aReadFaultDoesNotSaveALockThatOutlivesIt() {
        val dir = File(tmp.root, "vault")
        FailureStore(dir, flaky).initialize(clock)
        // Past the learning period, so the strictest cap would be the one that applies.
        clock.advance(FailureDelay.LEARNING_PERIOD_MS)
        // The Keystore can make keys but cannot read them: the check throws unavailable and saves no lock.
        flaky.failReads = true
        assertFailsWith<VaultKeystoreUnavailableException> { FailureStore(dir, flaky).checkDelay(clock, FakeClock.START_WALL) }

        flaky.failReads = false
        assertFalse(FailureStore(dir, flaky).checkDelay(clock, FakeClock.START_WALL).blocked)
        assertEquals(0, FailureStore(dir, flaky).load(clock).failures)
    }

    @Test
    fun anIOExceptionFromTheKeystoreSurfacesUnavailableAndTheResetStaysInMemory() {
        val dir = File(tmp.root, "vault")
        val io = IoFailingKeystore(keys)
        val store = FailureStore(dir, io)
        store.initialize(clock)
        val healthy = store.recordFailure(store.load(clock), clock)

        clock.advance(FailureDelay.LEARNING_PERIOD_MS)
        io.failing = true
        // A transient Keystore failure while a copy is read is no verdict: the check throws unavailable instead of locking the vault.
        // A try whose count cannot be saved still throws, and a reset that cannot be saved is kept in memory and never throws.
        assertFailsWith<VaultKeystoreUnavailableException> { FailureStore(dir, io).checkDelay(clock, FakeClock.START_WALL) }
        assertFailsWith<VaultException> { FailureStore(dir, io).recordFailure(healthy, clock) }
        assertEquals(0, FailureStore(dir, io).recordSuccess(healthy, clock).failures)

        io.failing = false
        val passed = FailureStore(dir, io).checkDelay(clock, FakeClock.START_WALL)
        assertFalse(passed.blocked)
    }

    @Test
    fun aCorrectPasswordUnlocksWhenTheKeystoreFailsDuringTheSuccessSave() {
        val layout = VaultLayout(File(tmp.root, "vault"))
        // Armed only for the right password: the Keystore accepts the key for its try's count, then refuses the key for the reset that
        // follows, and then cannot read the key it has.
        var armed = false
        val refusingTheReset = object : VaultKeys by flaky {
            override fun slotMac(message: ByteArray): ByteArray {
                if (armed) flaky.refuseNewKeys = true
                return flaky.slotMac(message)
            }
        }
        val vault = Vault(layout, refusingTheReset, clock, KDF, readBootCount = { 7 })
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
        clock.advance(FailureDelay.LEARNING_PERIOD_MS)
        assertEquals(UnlockResult.Rejected, runBlocking { vault.unlock(WRONG.toCharArray()) })

        // Past the 10 s wait for one failure.
        clock.advance(FailureDelay.LEARNING_CAP_MS)
        armed = true
        val result = runBlocking { vault.unlock(APP.toCharArray()) }
        assertTrue(result is UnlockResult.Unlocked, "Expected Unlocked but was $result")
        (result as UnlockResult.Unlocked).session.close()

        // The reset was held in memory, so a new process reads the count that the right password's try saved.
        flaky.refuseNewKeys = false
        flaky.failReads = false
        FailureStore.forget(layout.root)
        assertEquals(2, Vault(layout, flaky, clock, KDF, readBootCount = { 7 }).failureCountForTesting())
    }

    @Test
    fun aKeyReadFailureOnTheLoadPathKeepsTheVaultAndSurfacesUnavailable() {
        val layout = VaultLayout(File(tmp.root, "vault"))
        val vault = Vault(layout, flaky, clock, KDF, readBootCount = { 7 })
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
        clock.advance(FailureDelay.LEARNING_PERIOD_MS)

        // A transient Keystore read fault is no verdict on the state: the right password is not judged, nothing is counted, and the vault stays.
        flaky.failReads = true
        assertFailsWith<VaultKeystoreUnavailableException> { runBlocking { vault.unlock(APP.toCharArray()) } }
        assertTrue(layout.exists())

        // Once the Keystore answers again, nothing was counted and the right password opens it.
        flaky.failReads = false
        assertEquals(0, vault.failureCountForTesting())
        val result = runBlocking { vault.unlock(APP.toCharArray()) }
        assertTrue(result is UnlockResult.Unlocked, "Expected Unlocked but was $result")
        (result as UnlockResult.Unlocked).session.close()
    }

    /** A keystore whose Delay State key calls throw an IOException, as a Keystore service that has died can. */
    private class IoFailingKeystore(private val inner: VaultKeys) : VaultKeys by inner {
        var failing = false

        private fun fail(): Nothing = throw IOException("the Keystore service is gone")

        override fun createFailureMacKey(seq: Long): SecretKey = if (failing) fail() else inner.createFailureMacKey(seq)

        override fun failureMacKey(seq: Long): SecretKey? = if (failing) fail() else inner.failureMacKey(seq)

        override fun failureMacKeySeqs(): List<Long> = if (failing) fail() else inner.failureMacKeySeqs()

        override fun deleteFailureMacKeysExcept(keepSeq: Long?) = if (failing) fail() else inner.deleteFailureMacKeysExcept(keepSeq)

        override fun deleteFailureMacKey(seq: Long) = if (failing) fail() else inner.deleteFailureMacKey(seq)
    }

    private companion object {
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val WRONG = "Zx8#Vb2!Nm5\$Qw7%Ld4"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
