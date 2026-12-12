package app.lensly.core.vault

import java.io.File
import java.security.GeneralSecurityException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * A load that cannot list the Delay State keys cannot tell the current pair from an older pair restored over it whose key a refused
 * deletion left behind. Such a load reads the pair, but nothing is deleted or saved on its strength, so the next load that can list the
 * keys still sees the newer key and locks the restored pair as tampered.
 */
class FailureStoreListingFailureTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    private val keys = MemoryKeystore()
    private val flaky = FlakyListing(keys)
    private var bootCount = 7

    private fun File.primary() = File(this, FailureStore.PRIMARY_FILE_NAME)

    private fun File.backup() = File(this, FailureStore.BACKUP_FILE_NAME)

    private fun store(dir: File) = FailureStore(dir, flaky, { bootCount })

    /**
     * A Keystore whose alias listing and bulk deletion can each fail on its own. The real VaultKeystore lists the aliases in both calls,
     * so [failListing] without [failDeletes] is a listing error that has cleared by the time the load's deletion runs.
     */
    private class FlakyListing(private val inner: VaultKeys) : VaultKeys by inner {
        var failListing = false
        var failDeletes = false

        override fun failureMacKeySeqs(): List<Long> {
            if (failListing) throw GeneralSecurityException("the Keystore cannot list its keys")
            return inner.failureMacKeySeqs()
        }

        override fun deleteFailureMacKeysExcept(keepSeq: Long?) {
            if (failDeletes) throw GeneralSecurityException("the Keystore cannot list its keys")
            inner.deleteFailureMacKeysExcept(keepSeq)
        }
    }

    /**
     * The rollback setup: the older pair 1 (no failures, Default cap, erase count 10) is back on disk with its key, next to the key of
     * the newer, stricter pair 2 (cap 1 h, erase count 3), whose save could not delete key 1. The process has restarted.
     */
    private fun rolledBackVault(): File {
        val dir = File(tmp.root, "vault")
        val store = store(dir)
        store.initialize(clock)
        val oldPrimary = dir.primary().readBytes()
        val oldBackup = dir.backup().readBytes()
        flaky.failDeletes = true
        val strict = store.recordLimits(store.load(clock), FailureDelay.MAX_CAP_MS, FailureDelay.MIN_WIPE_AFTER, clock)
        flaky.failDeletes = false
        assertEquals(2L, strict.seq)
        assertEquals(setOf(1L, 2L), keys.failureMacKeySeqs().toSet())
        dir.primary().writeBytes(oldPrimary)
        dir.backup().writeBytes(oldBackup)
        FailureStore.forget(dir)
        return dir
    }

    /** The lock for copies that do not verify: the tamper count, the strictest cap and the strictest erase count. */
    private fun assertTamperLock(state: FailureState) {
        assertEquals(FailureStore.TAMPER_FAILURES, state.failures)
        assertEquals(FailureDelay.MAX_CAP_MS, state.capMs)
        assertEquals(FailureDelay.MIN_WIPE_AFTER, state.wipeAfter)
    }

    @Test
    fun aLoadThatCannotListTheKeysDeletesNoKey() {
        val dir = rolledBackVault()

        flaky.failListing = true
        assertEquals(1L, store(dir).load(clock).seq)
        // The listing works again by the time the cleanup would run, but the load deletes nothing: the newer key 2 stays.
        flaky.failListing = false
        assertEquals(setOf(1L, 2L), keys.failureMacKeySeqs().toSet())

        assertTamperLock(store(dir).load(clock))
        // The lock is saved under its own number, and the keys of both older pairs go.
        assertEquals(listOf(3L), keys.failureMacKeySeqs())
    }

    @Test
    fun aLoadThatCanListTheKeysAgainLetsTheNextSaveThrough() {
        val dir = File(tmp.root, "vault")
        store(dir).initialize(clock)
        FailureStore.forget(dir)

        flaky.failListing = true
        val unchecked = store(dir).load(clock)
        assertFailsWith<VaultException> { store(dir).recordFailure(unchecked, clock) }

        // The refusal lasts only until a load can list the keys: the try after it is counted and saved.
        flaky.failListing = false
        val counted = store(dir).recordFailure(store(dir).load(clock), clock)
        assertEquals(1, counted.failures)
        assertEquals(listOf(counted.seq), keys.failureMacKeySeqs())
    }

    @Test
    fun noSaveFollowsALoadThatCannotListTheKeys() {
        val dir = rolledBackVault()

        flaky.failListing = true
        flaky.failDeletes = true
        val accepted = store(dir).load(clock)
        assertEquals(1L, accepted.seq)
        // The try cannot be counted, so the vault refuses it. Under the next number the save would replace key 2.
        assertFailsWith<VaultException> { store(dir).recordFailure(accepted, clock) }
        // A Keystore that can list again does not let a save through before a load has listed the keys.
        flaky.failListing = false
        flaky.failDeletes = false
        assertFailsWith<VaultException> { store(dir).recordFailure(accepted, clock) }
        assertTrue(keys.failureMacKeySeqs().contains(2L))

        FailureStore.forget(dir)
        assertTamperLock(store(dir).load(clock))
    }

    @Test
    fun aLockMadeFromCopiesNoLoadCouldListIsNotSaved() {
        val dir = rolledBackVault()

        // A boot count that went back locks the state, and the lock keeps the cap and erase count of the copies that verify.
        bootCount = 6
        flaky.failListing = true
        assertTrue(store(dir).checkDelay(clock, FakeClock.START_WALL).blocked)
        assertTrue(keys.failureMacKeySeqs().contains(2L))

        // Once the keys can be listed, the restored pair is older than key 2, and nothing of it is kept.
        flaky.failListing = false
        assertTamperLock(store(dir).load(clock))
    }
}
