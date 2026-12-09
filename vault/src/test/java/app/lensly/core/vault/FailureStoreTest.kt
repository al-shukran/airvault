package app.lensly.core.vault

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import javax.crypto.Mac
import javax.crypto.SecretKey
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FailureStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val keys = MemoryKeystore()

    private fun open(dir: File, bootCount: () -> Int? = { null }) = FailureStore(dir, keys, bootCount)

    private fun File.primary() = File(this, FailureStore.PRIMARY_FILE_NAME)

    private fun File.backup() = File(this, FailureStore.BACKUP_FILE_NAME)

    /** Where the cap starts in a record: magic (4) + version (1) + seq (8) + failures (4) + wall (8) + elapsed (8). */
    private val capOffset = 33

    /** Where the erase count starts in a record: the cap (8), the boot count (4) and the time at the save (8) come between. */
    private val eraseCountOffset = capOffset + 20

    /** Where the succeeded flag sits in a record: the reboot flag and the 32-byte key-file digest follow it, at the end of the payload. */
    private val succeededFlagOffset = FailureStore.PAYLOAD_SIZE - 34

    /** The magic that opens every record. */
    private val magic = "LNFS".toByteArray(Charsets.US_ASCII)

    private fun macOf(key: SecretKey, payload: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").run {
        init(key)
        doFinal(payload)
    }

    /** Wraps a keystore so that its key deletion fails, which is what a Keystore error after the write looks like. */
    private class DeleteFails(private val inner: VaultKeys) : VaultKeys by inner {
        var armed = false

        override fun deleteFailureMacKeysExcept(keepSeq: Long?) {
            if (armed) throw GeneralSecurityException("the old key could not be deleted")
            inner.deleteFailureMacKeysExcept(keepSeq)
        }
    }

    @Test
    fun anOwedEraseIsSavedAboveTheEraseCount() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir)
        store.initialize(clock)
        store.recordFailure(store.load(clock), clock)

        store.recordEraseOwed(clock)
        val owed = open(dir).load(clock)
        assertEquals(FailureDelay.DEFAULT_WIPE_AFTER + 1, owed.failures)
        assertTrue(FailureDelay.eraseOwed(owed))

        // A count that owes the erase already is left as it is.
        store.recordEraseOwed(clock)
        assertEquals(owed.seq, open(dir).load(clock).seq)
    }

    @Test
    fun anOwedEraseIsNotSavedOverAStateThatDoesNotVerify() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        open(dir).initialize(clock)
        dir.primary().delete()
        dir.backup().delete()
        FailureStore.forget(dir)

        open(dir).recordEraseOwed(clock)

        assertEquals(FailureStore.TAMPER_FAILURES, open(dir).load(clock).failures)
    }

    @Test
    fun initialStateLoadsFromAFreshInstance() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        open(dir).initialize(clock)
        val loaded = open(dir).load(clock)
        assertEquals(0, loaded.failures)
        assertFalse(FailureDelay.unverified(loaded))
        assertFalse(FailureDelay.erases(loaded))
    }

    @Test
    fun failuresAndSuccessesArePersisted() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir)
        store.initialize(clock)

        val afterOne = store.recordFailure(store.load(clock), clock)
        store.recordFailure(afterOne, clock)
        assertEquals(2, open(dir).load(clock).failures)

        store.recordSuccess(open(dir).load(clock), clock)
        assertEquals(0, open(dir).load(clock).failures)
    }

    @Test
    fun recordSuccessWithoutFailuresKeepsTheCountAtZero() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir)
        store.initialize(clock)
        val after = store.recordSuccess(store.load(clock), clock)
        assertEquals(0, after.failures)
        assertEquals(0, open(dir).load(clock).failures)
    }

    @Test
    fun editedPrimaryCopyKeepsTheCountAndRestartsTheWaitAtTheFullCap() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir)
        store.initialize(clock)
        store.recordFailure(store.load(clock), clock)

        val bytes = dir.primary().readBytes()
        bytes[10] = (bytes[10].toInt() xor 0x01).toByte()
        dir.primary().writeBytes(bytes)

        // The backup still verifies, so the one failure is kept, and the wait restarts at the owner's full cap of one minute.
        val delay = FailureDelay(FakeClock.START_WALL)
        val locked = open(dir).load(clock)
        assertEquals(1, locked.failures)
        assertTrue(delay.isBlocked(locked, clock))
        clock.advance(FailureDelay.DEFAULT_CAP_MS - 1)
        assertTrue(delay.isBlocked(locked, clock))
        clock.advance(1)
        assertFalse(delay.isBlocked(locked, clock))
    }

    @Test
    fun missingBackupCopyKeepsTheFailureCount() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir)
        store.initialize(clock)
        store.recordFailure(store.load(clock), clock)
        dir.backup().delete()
        assertEquals(1, open(dir).load(clock).failures)
    }

    @Test
    fun rollingBackOnlyThePrimaryCopyKeepsTheFailureCount() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir)
        store.initialize(clock)
        val older = dir.primary().readBytes()
        store.recordFailure(store.load(clock), clock)

        dir.primary().writeBytes(older)
        assertEquals(1, open(dir).load(clock).failures)
    }

    @Test
    fun rollingBackBothCopiesIsDetectedWhileTheProcessIsAlive() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir)
        store.initialize(clock)
        val olderPrimary = dir.primary().readBytes()
        val olderBackup = dir.backup().readBytes()
        store.recordFailure(store.load(clock), clock)

        dir.primary().writeBytes(olderPrimary)
        dir.backup().writeBytes(olderBackup)
        val restored = open(dir).load(clock)
        assertEquals(FailureStore.TAMPER_FAILURES, restored.failures)
        assertTrue(FailureDelay.unverified(restored))
        assertTrue(FailureDelay.erases(restored))
    }

    @Test
    fun rollingBackBothCopiesEraseAtTheNextAttemptAndTheEraseIsKeptAcrossReads() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir)
        store.initialize(clock)
        val olderPrimary = dir.primary().readBytes()
        val olderBackup = dir.backup().readBytes()
        store.recordFailure(store.load(clock), clock)

        dir.primary().writeBytes(olderPrimary)
        dir.backup().writeBytes(olderBackup)
        FailureStore.forget(dir)
        // The attempt sees the unverified state, and that is what erases the vault. A read that repairs the copies does not undo it.
        assertTrue(FailureDelay.unverified(open(dir).checkDelay(clock, FakeClock.START_WALL).state))
        assertTrue(FailureDelay.unverified(open(dir).load(clock)))
        FailureStore.forget(dir)
        assertTrue(FailureDelay.unverified(open(dir).load(clock)))
    }

    @Test
    fun aRestoredPairErasesWhateverCapAndEraseCountTheOwnerChose() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir)
        store.initialize(clock)
        store.recordLimits(store.load(clock), FailureDelay.MIN_CAP_MS, FailureDelay.MIN_WIPE_AFTER, clock)
        val olderPrimary = dir.primary().readBytes()
        val olderBackup = dir.backup().readBytes()
        store.recordFailure(store.load(clock), clock)

        dir.primary().writeBytes(olderPrimary)
        dir.backup().writeBytes(olderBackup)
        FailureStore.forget(dir)
        val restored = open(dir).load(clock)
        assertTrue(FailureDelay.erases(restored))
        assertEquals(FailureDelay.MAX_CAP_MS, restored.capMs)
    }

    @Test
    fun rollingBackBothCopiesIsDetectedAfterARestart() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir)
        store.initialize(clock)
        val olderPrimary = dir.primary().readBytes()
        val olderBackup = dir.backup().readBytes()
        store.recordFailure(store.load(clock), clock)

        dir.primary().writeBytes(olderPrimary)
        dir.backup().writeBytes(olderBackup)
        // The process restarts, so nothing is remembered in memory. The older pair names a key that was deleted at the next save.
        FailureStore.forget(dir)
        val locked = open(dir).load(clock)
        assertEquals(FailureStore.TAMPER_FAILURES, locked.failures)
        assertEquals(FailureDelay.MAX_CAP_MS, locked.capMs)
        assertTrue(FailureDelay.unverified(locked))
    }

    @Test
    fun wallClockMovedBackwardKeepsTheFailureCountAndRestartsTheWaitAtTheFullCap() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir)
        store.initialize(clock)
        store.recordFailure(store.load(clock), clock)

        clock.wall -= 5
        val locked = open(dir).load(clock)
        assertEquals(1, locked.failures)
        val delay = FailureDelay(FakeClock.START_WALL)
        assertTrue(delay.isBlocked(locked, clock))
        clock.advance(FailureDelay.DEFAULT_CAP_MS - 1)
        assertTrue(delay.isBlocked(locked, clock))
        clock.advance(1)
        assertFalse(delay.isBlocked(locked, clock))
    }

    @Test
    fun aRebootWithoutABootCountIsNotShortenedByAForwardWallClockJump() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir)
        store.initialize(clock)
        store.recordFailure(store.load(clock), clock)

        // The device reboots: the monotonic clock restarts near zero, and the user moves the wall clock forward an hour.
        FailureStore.forget(dir)
        clock.elapsed = 2_000L
        clock.wall += FailureDelay.MAX_CAP_MS
        val reloaded = open(dir).load(clock)
        // This device reports no boot count. A reboot credits no more than the time since boot, so the hour cannot end the 10 s wait.
        assertEquals(1, reloaded.failures)
        assertTrue(FailureDelay(FakeClock.START_WALL).isBlocked(reloaded, clock))
    }

    @Test
    fun aBootCountRaisedWithoutARebootCannotEndTheWait() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        var bootCount = 7
        val store = open(dir) { bootCount }
        store.initialize(clock)
        store.recordFailure(store.load(clock), clock)

        // The attacker writes BOOT_COUNT up by one, with no reboot. Four seconds in, the attempt is checked and blocked.
        bootCount = 8
        clock.advance(4_000)
        assertTrue(open(dir) { bootCount }.checkDelay(clock, FakeClock.START_WALL).blocked)
        // The wait is 10 s. Master read the raised count as a reboot, and this check let the attempt through.
        clock.advance(5_999)
        assertTrue(open(dir) { bootCount }.checkDelay(clock, FakeClock.START_WALL).blocked)
        clock.advance(1)
        assertFalse(open(dir) { bootCount }.checkDelay(clock, FakeClock.START_WALL).blocked)
    }

    @Test
    fun aDecreasedBootCountKeepsTheCountAndCapAndRestartsTheWaitAtTheCap() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir) { 8 }
        store.initialize(clock)
        store.recordLimits(store.load(clock), 10_000L, FailureDelay.DEFAULT_WIPE_AFTER, clock)
        store.recordFailure(store.load(clock), clock)

        // No reboot lowers the count. The copies still verify, so the one failure and the owner's 10 s cap are kept, and the wait
        // restarts at that cap.
        val locked = open(dir) { 7 }.load(clock)
        assertEquals(1, locked.failures)
        assertEquals(10_000L, locked.capMs)
        val delay = FailureDelay(FakeClock.START_WALL, 10_000L)
        assertTrue(delay.isBlocked(locked, clock, bootCount = 7))
        clock.advance(9_999)
        assertTrue(delay.isBlocked(locked, clock, bootCount = 7))
        clock.advance(1)
        assertFalse(delay.isBlocked(locked, clock, bootCount = 7))
    }

    @Test
    fun theBootCountIsRecordedWithTheStateAndKeptAcrossARead() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir) { 7 }
        store.initialize(clock)

        assertEquals(7, store.load(clock).bootCount)
        assertEquals(7, open(dir) { 7 }.load(clock).bootCount)
    }

    @Test
    fun aDeviceThatDoesNotReportTheBootCountRecordsNone() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir)
        store.initialize(clock)

        assertNull(store.load(clock).bootCount)
        assertNull(open(dir).load(clock).bootCount)
    }

    @Test
    fun aRebootSeenByTheBootCountContinuesTheWait() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        var bootCount = 7
        val store = open(dir) { bootCount }
        store.initialize(clock)
        clock.advance(FailureDelay.LEARNING_PERIOD_MS)
        var state = store.load(clock)
        repeat(4) { state = store.recordFailure(state, clock) }

        // Ten seconds into the 60 s wait, the next check is made the way an unlock makes it. That check saves the time served.
        clock.advance(10_000)
        val check = store.checkDelay(clock, FakeClock.START_WALL)
        assertTrue(check.blocked)
        assertEquals(10_000L, open(dir) { bootCount }.load(clock).elapsedAtSave)

        // The device reboots one boot later, five seconds into the new boot, with the wall clock moved forward an hour.
        FailureStore.forget(dir)
        bootCount = 8
        clock.elapsed = 5_000L
        clock.wall += FailureDelay.MAX_CAP_MS
        val reloaded = open(dir) { bootCount }.load(clock)
        val delay = FailureDelay(FakeClock.START_WALL, FailureDelay.configuredCapFor(reloaded))

        // Ten seconds before the reboot and five after it: 45 s of the 60 s wait are left.
        assertEquals(4, reloaded.failures)
        assertEquals(15_000L, FailureDelay.elapsedSinceFailure(reloaded, clock, bootCount))
        clock.advance(44_999)
        assertTrue(delay.isBlocked(reloaded, clock, bootCount))
        clock.advance(1)
        assertFalse(delay.isBlocked(reloaded, clock, bootCount))
    }

    @Test
    fun aRebootSeenByTheBootCountIsNotTamperingWhenTheWallClockMovedBack() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        var bootCount = 7
        clock.elapsed = 5_000L
        val store = open(dir) { bootCount }
        store.initialize(clock)
        store.recordFailure(store.load(clock), clock)

        // The device reboots, and the wall clock goes back an hour. The monotonic clock restarts below the failure's reading, so the
        // reboot is seen, and the recorded boot count continues the wait instead of reading the backwards clock as tampering.
        FailureStore.forget(dir)
        bootCount = 8
        clock.elapsed = 1_000L
        clock.wall -= FailureDelay.MAX_CAP_MS
        val reloaded = open(dir) { bootCount }.load(clock)

        assertEquals(1, reloaded.failures)
        assertTrue(FailureDelay(FakeClock.START_WALL).isBlocked(reloaded, clock, bootCount))
    }

    @Test
    fun freshVaultUsesTheDefaultCap() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        open(dir).initialize(clock)
        val loaded = open(dir).load(clock)
        assertNull(loaded.capMs)
        assertEquals(FailureDelay.DEFAULT_CAP_MS, FailureDelay.configuredCapFor(loaded))
    }

    @Test
    fun capRoundTripsThroughTheFile() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir)
        store.initialize(clock)

        store.recordLimits(store.load(clock), 10_000L, FailureDelay.DEFAULT_WIPE_AFTER, clock)
        assertEquals(10_000L, open(dir).load(clock).capMs)

        store.recordLimits(open(dir).load(clock), FailureDelay.MAX_CAP_MS, FailureDelay.DEFAULT_WIPE_AFTER, clock)
        assertEquals(FailureDelay.MAX_CAP_MS, open(dir).load(clock).capMs)

        store.recordLimits(open(dir).load(clock), FailureDelay.MIN_CAP_MS, FailureDelay.DEFAULT_WIPE_AFTER, clock)
        assertEquals(FailureDelay.MIN_CAP_MS, open(dir).load(clock).capMs)

        store.recordLimits(open(dir).load(clock), null, FailureDelay.DEFAULT_WIPE_AFTER, clock)
        assertNull(open(dir).load(clock).capMs)
    }

    @Test
    fun capSurvivesFailuresAndSuccesses() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir)
        store.initialize(clock)
        store.recordLimits(store.load(clock), 300_000L, FailureDelay.DEFAULT_WIPE_AFTER, clock)

        store.recordFailure(store.load(clock), clock)
        assertEquals(300_000L, open(dir).load(clock).capMs)

        store.recordSuccess(open(dir).load(clock), clock)
        val reloaded = open(dir).load(clock)
        assertEquals(0, reloaded.failures)
        assertEquals(300_000L, reloaded.capMs)
    }

    @Test
    fun capOutsideOneSecondToOneHourIsRefusedAndNotSaved() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir)
        store.initialize(clock)
        val state = store.load(clock)

        assertFailsWith<IllegalArgumentException> { store.recordLimits(state, 999L, FailureDelay.DEFAULT_WIPE_AFTER, clock) }
        assertFailsWith<IllegalArgumentException> { store.recordLimits(state, FailureDelay.MAX_CAP_MS + 1, FailureDelay.DEFAULT_WIPE_AFTER, clock) }
        assertNull(open(dir).load(clock).capMs)
    }

    @Test
    fun editedCapInThePrimaryCopyKeepsTheOwnersCapAndRepairsThePrimary() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir)
        store.initialize(clock)
        store.recordLimits(store.load(clock), 10_000L, FailureDelay.DEFAULT_WIPE_AFTER, clock)

        // Change the owner's 5 s cap in the primary copy, and leave its MAC as it was.
        val bytes = dir.primary().readBytes()
        bytes[capOffset + 7] = (bytes[capOffset + 7].toInt() xor 0x01).toByte()
        dir.primary().writeBytes(bytes)

        // The backup still verifies, so its cap is kept, and saving the lockout rewrites the primary.
        val locked = open(dir).load(clock)
        assertEquals(0, locked.failures)
        assertEquals(10_000L, locked.capMs)
        // Even with no wrong try, the tampered lockout holds the owner's cap.
        assertTrue(FailureDelay(FakeClock.START_WALL, 10_000L).isBlocked(locked, clock))
        val repaired = open(dir).load(clock)
        assertEquals(0, repaired.failures)
        assertEquals(10_000L, repaired.capMs)
    }

    @Test
    fun editedCapInBothCopiesLocksToTheStrictestCap() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir)
        store.initialize(clock)
        store.recordLimits(store.load(clock), 10_000L, FailureDelay.DEFAULT_WIPE_AFTER, clock)

        for (file in listOf(dir.primary(), dir.backup())) {
            val bytes = file.readBytes()
            bytes[capOffset + 7] = (bytes[capOffset + 7].toInt() xor 0x01).toByte()
            file.writeBytes(bytes)
        }

        val locked = open(dir).load(clock)
        assertEquals(FailureStore.TAMPER_FAILURES, locked.failures)
        assertEquals(FailureDelay.MAX_CAP_MS, locked.capMs)
    }

    @Test
    fun missingBackupKeepsTheOwnersCap() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir)
        store.initialize(clock)
        store.recordLimits(store.load(clock), 10_000L, FailureDelay.DEFAULT_WIPE_AFTER, clock)
        dir.backup().delete()

        val locked = open(dir).load(clock)
        assertEquals(0, locked.failures)
        assertEquals(10_000L, locked.capMs)
    }

    @Test
    fun missingBothCopiesLocksToTheStrictestCap() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir)
        store.initialize(clock)
        store.recordLimits(store.load(clock), 10_000L, FailureDelay.DEFAULT_WIPE_AFTER, clock)
        dir.primary().delete()
        dir.backup().delete()

        val locked = open(dir).load(clock)
        assertEquals(FailureStore.TAMPER_FAILURES, locked.failures)
        assertEquals(FailureDelay.MAX_CAP_MS, locked.capMs)
    }

    @Test
    fun rolledBackPrimaryWhileAliveKeepsTheCapThisProcessSaved() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir)
        store.initialize(clock)
        store.recordLimits(store.load(clock), FailureDelay.MAX_CAP_MS, FailureDelay.DEFAULT_WIPE_AFTER, clock)
        val olderOneHour = dir.primary().readBytes()
        store.recordLimits(store.load(clock), 10_000L, FailureDelay.DEFAULT_WIPE_AFTER, clock)

        // The primary is put back to the one-hour copy. Its key was deleted at the 5 s save, so it does not verify.
        dir.primary().writeBytes(olderOneHour)

        val locked = open(dir).load(clock)
        assertEquals(0, locked.failures)
        assertEquals(10_000L, locked.capMs)
    }

    @Test
    fun rolledBackPrimaryAfterARestartKeepsTheStricterCap() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir)
        store.initialize(clock)
        store.recordLimits(store.load(clock), 10_000L, FailureDelay.DEFAULT_WIPE_AFTER, clock)
        val olderFiveSeconds = dir.primary().readBytes()
        store.recordLimits(store.load(clock), FailureDelay.MAX_CAP_MS, FailureDelay.DEFAULT_WIPE_AFTER, clock)

        // The primary is put back to the 5 s copy. After a restart this process has seen nothing, and its key is gone.
        dir.primary().writeBytes(olderFiveSeconds)
        FailureStore.forget(dir)

        val locked = open(dir).load(clock)
        assertEquals(0, locked.failures)
        assertEquals(FailureDelay.MAX_CAP_MS, locked.capMs)
    }

    @Test
    fun rollbackToAnOlderPairIsDetectedAfterARestartAndLocksToTheStrictestCap() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir)
        store.initialize(clock)
        val olderPrimary = dir.primary().readBytes()
        val olderBackup = dir.backup().readBytes()
        store.recordFailure(store.load(clock), clock)

        // The attacker snapshotted the pair before the failure, and puts it back after the restart.
        dir.primary().writeBytes(olderPrimary)
        dir.backup().writeBytes(olderBackup)
        FailureStore.forget(dir)

        val locked = open(dir).load(clock)
        assertEquals(FailureStore.TAMPER_FAILURES, locked.failures)
        assertEquals(FailureDelay.MAX_CAP_MS, locked.capMs)
        // The lockout is saved, so the keys of the pairs the attacker used are gone and one key remains.
        assertEquals(1, keys.failureMacKeyCount())
    }

    @Test
    fun onlyOneDelayStateKeyExistsAfterEachSave() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir)
        store.initialize(clock)
        assertEquals(1, keys.failureMacKeyCount())

        var state = store.load(clock)
        repeat(5) {
            state = store.recordFailure(state, clock)
            assertEquals(1, keys.failureMacKeyCount())
        }
        state = store.recordLimits(state, 10_000L, FailureDelay.DEFAULT_WIPE_AFTER, clock)
        assertEquals(1, keys.failureMacKeyCount())
        store.recordSuccess(state, clock)
        assertEquals(1, keys.failureMacKeyCount())
    }

    @Test
    fun aFailedKeyDeleteDoesNotFailTheSaveAndTheNextSaveRetriesIt() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        open(dir).initialize(clock)
        val deleting = DeleteFails(keys)
        val store = FailureStore(dir, deleting)
        val previous = store.load(clock)

        // The delete fails after both copies carry the new state. The save stands, and the old key is still there.
        deleting.armed = true
        val saved = store.recordFailure(previous, clock)
        assertEquals(2L, saved.seq)
        assertEquals(2, keys.failureMacKeyCount())

        // A new store, as each unlock builds one, tries the deletion again on its next save even though it cannot make its key.
        deleting.armed = false
        val refusing = object : VaultKeys by deleting {
            override fun createFailureMacKey(seq: Long): SecretKey = throw GeneralSecurityException("refused")
        }
        assertFailsWith<VaultException> { FailureStore(dir, refusing).recordFailure(saved, clock) }
        assertEquals(1, keys.failureMacKeyCount())

        // With a working Keystore the save goes through and one key is left.
        val next = open(dir).recordFailure(saved, clock)
        assertEquals(3L, next.seq)
        assertEquals(2, next.failures)
        assertEquals(1, keys.failureMacKeyCount())
    }

    @Test
    fun crashBetweenTheTwoCopiesSettlesOnTheNextLoad() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir)
        store.initialize(clock)
        val previous = store.load(clock)

        // A non-empty directory at the backup's path makes the second write fail at the rename, after the primary has the
        // new state. The old backup is put back afterwards, as it is on disk when the crash comes before the second write.
        val backup = File(dir, "failures.bak")
        val oldBackup = backup.readBytes()
        backup.delete()
        backup.mkdirs()
        File(backup, "held").writeText("x")
        assertFailsWith<IOException> { store.recordFailure(previous, clock) }
        backup.deleteRecursively()
        backup.writeBytes(oldBackup)

        val settled = open(dir).load(clock)
        assertEquals(1, settled.failures)
        assertEquals(3L, settled.seq)
        assertEquals(1, keys.failureMacKeyCount())
        assertEquals(settled, open(dir).load(clock))
    }

    @Test
    fun aRollbackWhileAFailedDeletionLeftTheNewerKeyIsTampered() {
        // A deletion that fails after a save leaves the older key behind. A restore of the copies from before the save names that
        // key, but the Keystore still lists the newer one, so the older pair is tampered: it locks at the strictest cap.
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir)
        store.initialize(clock)
        val beforeTheSavePrimary = dir.primary().readBytes()
        val beforeTheSaveBackup = dir.backup().readBytes()
        val deleting = DeleteFails(keys)
        val crashingStore = FailureStore(dir, deleting)
        deleting.armed = true
        crashingStore.recordFailure(crashingStore.load(clock), clock)

        dir.primary().writeBytes(beforeTheSavePrimary)
        dir.backup().writeBytes(beforeTheSaveBackup)
        FailureStore.forget(dir)

        val locked = open(dir).load(clock)
        assertEquals(FailureStore.TAMPER_FAILURES, locked.failures)
        assertEquals(FailureDelay.MAX_CAP_MS, locked.capMs)
        // The lockout is saved under a new key, and the older keys are gone.
        assertEquals(1, keys.failureMacKeyCount())
    }

    @Test
    fun aCrashBetweenTheWriteAndTheKeyDeleteIsRecoveredOnTheNextLoad() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        open(dir).initialize(clock)
        val deleting = DeleteFails(keys)
        val store = FailureStore(dir, deleting)
        // The save writes both copies, the deletion of the old key fails, and then the process dies.
        deleting.armed = true
        store.recordFailure(store.load(clock), clock)
        assertEquals(2, keys.failureMacKeyCount())
        FailureStore.forget(dir)

        // The next load finds the pair under its newest key, and deletes the key it no longer needs. Nothing was held in memory.
        deleting.armed = false
        val recovered = open(dir).load(clock)
        assertEquals(1, recovered.failures)
        assertEquals(2L, recovered.seq)
        assertEquals(1, keys.failureMacKeyCount())
    }

    @Test
    fun aKeystoreThatRefusesAKeyWritesNothingAndReportsUnavailable() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir)
        store.initialize(clock)
        val refusing = object : VaultKeys by keys {
            override fun createFailureMacKey(seq: Long): SecretKey = throw GeneralSecurityException("refused")
        }
        val previous = open(dir).load(clock)

        assertFailsWith<VaultException> { FailureStore(dir, refusing).recordFailure(previous, clock) }
        assertEquals(0, open(dir).load(clock).failures)
    }

    @Test
    fun validMacOverAnOutOfRangeCapIsTampering() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        open(dir).initialize(clock)

        // A record with the production layout and a valid MAC for the given cap, so only the cap can refuse it.
        fun recordWithCap(cap: Long): ByteArray {
            val payload = dir.primary().readBytes().copyOfRange(0, FailureStore.PAYLOAD_SIZE)
            ByteBuffer.wrap(payload).putLong(capOffset, cap)
            val seq = ByteBuffer.wrap(payload).getLong(magic.size + 1)
            return payload + macOf(keys.failureMacKey(seq)!!, payload)
        }

        // Control: the same record with an in-range cap is accepted, so the refusal below comes from the cap check.
        val accepted = recordWithCap(FailureDelay.DEFAULT_CAP_MS)
        dir.primary().writeBytes(accepted)
        dir.backup().writeBytes(accepted)
        val loaded = open(dir).load(clock)
        assertEquals(0, loaded.failures)
        assertEquals(FailureDelay.DEFAULT_CAP_MS, loaded.capMs)

        // A record this app would never write: the MAC is valid, but 1 ms is below the 10 s minimum.
        val outOfRange = recordWithCap(1L)
        dir.primary().writeBytes(outOfRange)
        dir.backup().writeBytes(outOfRange)

        // Neither copy verifies, so the cap is the strictest one allowed.
        val locked = open(dir).load(clock)
        assertEquals(FailureStore.TAMPER_FAILURES, locked.failures)
        assertEquals(FailureDelay.MAX_CAP_MS, locked.capMs)
    }

    @Test
    fun validMacOverAnEraseCountBelowTheRangeIsTampering() = assertAnEraseCountOutsideTheRangeIsTampering(FailureDelay.MIN_WIPE_AFTER - 1)

    @Test
    fun validMacOverAnEraseCountAboveTheRangeIsTampering() = assertAnEraseCountOutsideTheRangeIsTampering(FailureDelay.MAX_WIPE_AFTER + 1)

    /** Both copies hold [outOfRange] as the erase count under a valid MAC: neither verifies, so the state is the one that erases. */
    private fun assertAnEraseCountOutsideTheRangeIsTampering(outOfRange: Int) {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        open(dir).initialize(clock)

        // A record with the production layout and a valid MAC for the given erase count, so only the erase count can refuse it.
        fun recordWithEraseCount(eraseCount: Int): ByteArray {
            val payload = dir.primary().readBytes().copyOfRange(0, FailureStore.PAYLOAD_SIZE)
            ByteBuffer.wrap(payload).putInt(eraseCountOffset, eraseCount)
            val seq = ByteBuffer.wrap(payload).getLong(magic.size + 1)
            return payload + macOf(keys.failureMacKey(seq)!!, payload)
        }

        // Control: the same record with the nearest erase count in the range is accepted, so the refusal below comes from the range check.
        val inRange = outOfRange.coerceIn(FailureDelay.MIN_WIPE_AFTER, FailureDelay.MAX_WIPE_AFTER)
        val accepted = recordWithEraseCount(inRange)
        dir.primary().writeBytes(accepted)
        dir.backup().writeBytes(accepted)
        val loaded = open(dir).load(clock)
        assertEquals(0, loaded.failures)
        assertEquals(inRange, loaded.wipeAfter)

        // A record this app would never write: the MAC is valid, but the erase count is outside the range.
        val refused = recordWithEraseCount(outOfRange)
        dir.primary().writeBytes(refused)
        dir.backup().writeBytes(refused)

        // Neither copy verifies, so the state is the tamper count with the strictest erase count: the next unlock attempt erases.
        val locked = open(dir).load(clock)
        assertEquals(FailureStore.TAMPER_FAILURES, locked.failures)
        assertEquals(FailureDelay.MIN_WIPE_AFTER, locked.wipeAfter)
        assertTrue(FailureDelay.unverified(locked))
    }

    @Test
    fun aSeqJumpFromTheTamperPathLeavesOneKeyAfterTheNextSave() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        open(dir).initialize(clock)
        val firstPrimary = dir.primary().readBytes()
        val firstBackup = dir.backup().readBytes()
        var state = open(dir).load(clock)
        repeat(3) { state = open(dir).recordFailure(state, clock) }

        // The copies are rolled back to the first pair, whose key is gone. This process has written sequence 4, so the lockout
        // jumps to 5 and does not follow the pair on disk. Its key deletion fails, which leaves one key behind for the next save.
        dir.primary().writeBytes(firstPrimary)
        dir.backup().writeBytes(firstBackup)
        val deleting = DeleteFails(keys)
        deleting.armed = true
        val locked = FailureStore(dir, deleting).load(clock)
        assertEquals(5L, locked.seq)
        assertEquals(FailureStore.TAMPER_FAILURES, locked.failures)
        assertEquals(2, keys.failureMacKeyCount())

        // The next save writes sequence 6, and the only key left is the one for that sequence number.
        deleting.armed = false
        val next = FailureStore(dir, deleting).recordFailure(locked, clock)
        assertEquals(6L, next.seq)
        assertEquals(1, keys.failureMacKeyCount())
        assertEquals(next, open(dir).load(clock))
    }

    /** One day in milliseconds. */
    private val day = 24L * 60 * 60 * 1000

    @Test
    fun aClockSetBackIntoTheLearningWeekKeepsTheOwnersCap() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir) { 7 }
        store.initialize(clock)
        store.recordLimits(store.load(clock), FailureDelay.MAX_CAP_MS, FailureDelay.DEFAULT_WIPE_AFTER, clock)

        // A month passes, then the clock is set back to the vault's first day.
        clock.advance(30 * day)
        clock.wall = FakeClock.START_WALL + day
        var state = store.load(clock)
        repeat(4) { state = store.recordFailure(state, clock) }

        // Four wrong tries under the owner's one-hour cap wait 80 s. The learning cap would wait 10 s.
        clock.advance(79_999)
        assertTrue(store.checkDelay(clock, FakeClock.START_WALL).blocked)
        clock.advance(1)
        assertFalse(store.checkDelay(clock, FakeClock.START_WALL).blocked)
    }

    @Test
    fun aClockSetBeforeTheVaultWasMadeIsPastTheLearningWeek() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir) { 7 }
        store.initialize(clock)
        store.recordLimits(store.load(clock), FailureDelay.MAX_CAP_MS, FailureDelay.DEFAULT_WIPE_AFTER, clock)

        clock.wall = FakeClock.START_WALL - day
        var state = store.load(clock)
        repeat(4) { state = store.recordFailure(state, clock) }

        clock.advance(79_999)
        assertTrue(store.checkDelay(clock, FakeClock.START_WALL).blocked)
        clock.advance(1)
        assertFalse(store.checkDelay(clock, FakeClock.START_WALL).blocked)
    }

    @Test
    fun aNewVaultKeepsTheLearningCap() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir) { 7 }
        store.initialize(clock)
        store.recordLimits(store.load(clock), FailureDelay.MAX_CAP_MS, FailureDelay.DEFAULT_WIPE_AFTER, clock)
        var state = store.load(clock)
        repeat(4) { state = store.recordFailure(state, clock) }

        clock.advance(FailureDelay.LEARNING_CAP_MS)
        assertFalse(store.checkDelay(clock, FakeClock.START_WALL).blocked)
    }

    @Test
    fun aRebootSeenOnlyByTheBootCountEndsTheLearningWeek() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        var bootCount = 7
        val store = open(dir) { bootCount }
        store.initialize(clock)
        store.recordLimits(store.load(clock), FailureDelay.MAX_CAP_MS, FailureDelay.DEFAULT_WIPE_AFTER, clock)

        // The device reboots. Its clock reads past the reading at creation, so only BOOT_COUNT shows the reboot.
        FailureStore.forget(dir)
        bootCount = 8
        clock.elapsed = FakeClock.START_ELAPSED + 60_000L
        var state = open(dir) { bootCount }.load(clock)
        repeat(4) { state = open(dir) { bootCount }.recordFailure(state, clock) }

        clock.advance(79_999)
        assertTrue(open(dir) { bootCount }.checkDelay(clock, FakeClock.START_WALL).blocked)
        clock.advance(1)
        assertFalse(open(dir) { bootCount }.checkDelay(clock, FakeClock.START_WALL).blocked)
    }

    @Test
    fun aWrongTrySavedInANewBootKeepsTheRebootSoACountSetBackDoesNotReopenTheLearningCap() {
        // Issue #1996. Created 1 s into boot 4, one wrong try 3 s in, then a restart that the monotonic clock shows at 2 s. The count
        // reads its creation value (4) throughout. The save in the new boot replaced the times that showed the reboot, so the learning
        // cap came back. The owner's 60 s cap waits 20 s after two wrong tries, and the learning cap would wait 10 s.
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir) { 4 }
        clock.elapsed = 1_000L
        store.initialize(clock)
        clock.elapsed = 3_000L
        store.recordFailure(store.load(clock), clock)

        FailureStore.forget(dir)
        clock.elapsed = 2_000L
        clock.wall += 2_000L
        val saved = open(dir) { 4 }
        assertEquals(2, saved.recordFailure(saved.load(clock), clock).failures)

        clock.advance(10_000)
        assertTrue(open(dir) { 4 }.checkDelay(clock, FakeClock.START_WALL).blocked)
        clock.advance(9_999)
        assertTrue(open(dir) { 4 }.checkDelay(clock, FakeClock.START_WALL).blocked)
        clock.advance(1)
        assertFalse(open(dir) { 4 }.checkDelay(clock, FakeClock.START_WALL).blocked)
    }

    @Test
    fun aRightPasswordAfterALatchedRebootRestoresTheLearningCapForTheNextWrongTries() {
        // Issue #1996. Created 1 s into boot 4, a wrong try 3 s in, then a restart shown at 2 s, with the count reading 4 throughout.
        // The save in the new boot latches the reboot. Once the wait has run out, the right password clears the latch with the count,
        // so two wrong tries in the same boot wait the 10 s learning cap again, not the owner's 20 s.
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir) { 4 }
        clock.elapsed = 1_000L
        store.initialize(clock)
        clock.elapsed = 3_000L
        store.recordFailure(store.load(clock), clock)

        FailureStore.forget(dir)
        clock.elapsed = 2_000L
        clock.wall += 2_000L
        val saved = open(dir) { 4 }
        saved.recordFailure(saved.load(clock), clock)

        // Two wrong tries wait 20 s under the owner's 60 s cap. The right password comes after the wait, and its count is saved first.
        clock.advance(20_000)
        val unlocking = open(dir) { 4 }
        val check = unlocking.checkDelay(clock, FakeClock.START_WALL)
        assertFalse(check.blocked)
        unlocking.recordSuccess(unlocking.recordFailure(check.state, clock), clock)
        val afterSuccess = open(dir) { 4 }.load(clock)
        assertEquals(0, afterSuccess.failures)
        assertFalse(afterSuccess.rebootSeen)

        // The next two wrong tries are in the same boot, and the learning week still proves, so they wait the 10 s learning cap.
        val tries = open(dir) { 4 }
        var state = afterSuccess
        repeat(2) { state = tries.recordFailure(state, clock) }
        clock.advance(10_000)
        assertFalse(open(dir) { 4 }.checkDelay(clock, FakeClock.START_WALL).blocked)
    }

    @Test
    fun aForwardClockJumpDoesNotShortenAPendingWait() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir) { 7 }
        store.initialize(clock)
        clock.advance(30 * day)
        store.recordLimits(store.load(clock), FailureDelay.MAX_CAP_MS, FailureDelay.DEFAULT_WIPE_AFTER, clock)
        var state = store.load(clock)
        repeat(4) { state = store.recordFailure(state, clock) }

        // Twenty seconds into the 80 s wait, the wall clock jumps an hour forward. The monotonic clock still sets the wait.
        clock.advance(20_000)
        clock.wall += FailureDelay.MAX_CAP_MS
        assertTrue(store.checkDelay(clock, FakeClock.START_WALL).blocked)
        clock.advance(59_999)
        assertTrue(store.checkDelay(clock, FakeClock.START_WALL).blocked)
        clock.advance(1)
        assertFalse(store.checkDelay(clock, FakeClock.START_WALL).blocked)
    }

    @Test
    fun aLockoutWithNoWrongTryEndsAfterItsCapEvenWhenTheOwnerRetries() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir)
        store.initialize(clock)
        store.recordLimits(store.load(clock), 10_000L, FailureDelay.DEFAULT_WIPE_AFTER, clock)

        // Tamper with the owner's cap in the primary copy. The backup verifies, and the lockout keeps no wrong try.
        val bytes = dir.primary().readBytes()
        bytes[capOffset + 7] = (bytes[capOffset + 7].toInt() xor 0x01).toByte()
        dir.primary().writeBytes(bytes)

        assertTrue(open(dir).checkDelay(clock, FakeClock.START_WALL).blocked)
        // A retry during the wait saves the time served, so the wait still ends 10 s after the lockout, not 10 s after the retry.
        clock.advance(6_000)
        assertTrue(open(dir).checkDelay(clock, FakeClock.START_WALL).blocked)
        clock.advance(4_000)
        assertFalse(open(dir).checkDelay(clock, FakeClock.START_WALL).blocked)
    }

    @Test
    fun aWriteThatFailsDuringACheckStillBlocksTheAttempt() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        open(dir).initialize(clock)
        val failed = open(dir).recordFailure(open(dir).load(clock), clock)
        clock.advance(4_000)

        // The boot count is reported, so the check saves the time served, and the storage refuses the write.
        val refusing = FailureStore(dir, keys, { 7 }, write = { _, _ -> throw IOException("no space left on the device") })
        val check = refusing.checkDelay(clock, FakeClock.START_WALL)
        assertTrue(check.blocked)

        // Nothing was written, so the copies still hold the state from before the check.
        assertEquals(failed, open(dir).load(clock))
    }

    @Test
    fun anEditedSucceededFlagInBothCopiesIsUnverifiedAndErasesAtTheNextAttempt() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = open(dir)
        store.initialize(clock)
        store.recordSuccess(store.load(clock), clock)
        for (file in listOf(dir.primary(), dir.backup())) {
            val bytes = file.readBytes()
            bytes[succeededFlagOffset] = (bytes[succeededFlagOffset].toInt() xor 0x01).toByte()
            file.writeBytes(bytes)
        }

        val loaded = open(dir).load(clock)
        assertTrue(FailureDelay.unverified(loaded))
        assertTrue(FailureDelay.erases(loaded))
    }

    @Test
    fun aRecordOfTheCurrentLengthWithVersionFiveIsNotAccepted() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        open(dir).initialize(clock)
        // A record with the production layout and a valid MAC under its own key, with the given version byte. Only the version differs.
        fun recordWithVersion(version: Byte): ByteArray {
            val payload = dir.primary().readBytes().copyOfRange(0, FailureStore.PAYLOAD_SIZE)
            payload[magic.size] = version
            val seq = ByteBuffer.wrap(payload).getLong(magic.size + 1)
            return payload + macOf(keys.failureMacKey(seq)!!, payload)
        }

        // Control: the same record with the version this build writes is accepted, so the refusal below comes from the version check.
        val current = dir.primary().readBytes()[magic.size]
        val accepted = recordWithVersion(current)
        dir.primary().writeBytes(accepted)
        dir.backup().writeBytes(accepted)
        FailureStore.forget(dir)
        assertFalse(FailureDelay.unverified(open(dir).load(clock)))

        // A copy whose version byte is 5 has this build's length and a valid MAC, so only the version byte keeps it from being accepted.
        val old = recordWithVersion(5)
        dir.primary().writeBytes(old)
        dir.backup().writeBytes(old)
        FailureStore.forget(dir)

        assertTrue(FailureDelay.unverified(open(dir).load(clock)))
    }

    // Lumio 1.1.0 wrote version 7 of the failure state, without the reboot flag. A Lumio store carries it across (#2229).

    private fun lumio(dir: File, keystore: VaultKeys = keys, bootCount: () -> Int? = { null }) =
        FailureStore(dir, keystore, bootCount, readsLumio110 = true)

    @Test
    fun aVersion7RecordOfLumio110IsCarriedAcross() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        lumio(dir).initialize(clock)
        val written = Lumio110FailureState.rewrite(dir, keys, clock)

        val loaded = lumio(dir).load(clock)
        assertFalse(FailureDelay.unverified(loaded))
        assertEquals(written, loaded)

        // The next save writes the current version, which a store without the version 7 reader reads.
        lumio(dir).recordSuccess(loaded, clock)
        assertEquals(FailureStore.PAYLOAD_SIZE + 32, dir.primary().readBytes().size)
        FailureStore.forget(dir)
        assertFalse(FailureDelay.unverified(open(dir).load(clock)))
    }

    @Test
    fun aVersion7RecordKeepsItsCountCapAndWait() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        val store = lumio(dir)
        store.initialize(clock)
        var state = store.recordLimits(store.load(clock), 60_000L, 10, clock)
        repeat(3) { state = store.recordFailure(state, clock) }
        clock.advance(5_000)
        val waitBefore = store.remainingWaitMs(clock, FakeClock.START_WALL)

        Lumio110FailureState.rewrite(dir, keys, clock)
        val loaded = lumio(dir).load(clock)

        assertEquals(3, loaded.failures)
        assertEquals(60_000L, loaded.capMs)
        assertEquals(10, loaded.wipeAfter)
        assertTrue(waitBefore > 0)
        assertEquals(waitBefore, lumio(dir).remainingWaitMs(clock, FakeClock.START_WALL))
    }

    @Test
    fun aVersion7RecordWhoseTimesShowARebootSetsTheRebootLatch() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        var bootCount = 7
        val store = lumio(dir) { bootCount }
        store.initialize(clock)
        store.recordFailure(store.load(clock), clock)
        Lumio110FailureState.rewrite(dir, keys, clock)

        // The device reboots: the monotonic clock restarts below the failure's reading, so FailureDelay.rebootLatch sees the reboot.
        bootCount = 8
        clock.elapsed = 2_000L
        assertTrue(lumio(dir) { bootCount }.load(clock).rebootSeen)
    }

    @Test
    fun aVersion7RecordWhoseTimesShowNoRebootLeavesTheLatchClear() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        var bootCount = 7
        val store = lumio(dir) { bootCount }
        store.initialize(clock)
        store.recordFailure(store.load(clock), clock)
        Lumio110FailureState.rewrite(dir, keys, clock)

        // The latch is what FailureDelay.rebootLatch gives from the times, as for a version 8 record: a boot count that differs from the
        // recorded one does not set it (decision on #2229).
        bootCount = 8
        clock.advance(600_000)
        assertFalse(lumio(dir) { bootCount }.load(clock).rebootSeen)
    }

    @Test
    fun aDamagedVersion7RecordIsTreatedAsADamagedRecord() {
        // The state a Lumio store loads after [damage], from a record of the current version or from Lumio 1.1.0's version 7.
        fun loadAfter(version7: Boolean, damage: (File) -> Unit): FailureState {
            val dir = tmp.newFolder()
            val keystore = MemoryKeystore()
            val clock = FakeClock()
            val store = lumio(dir, keystore)
            store.initialize(clock)
            store.recordFailure(store.load(clock), clock)
            FailureStore.forget(dir)
            if (version7) Lumio110FailureState.rewrite(dir, keystore, clock)
            damage(dir)
            return lumio(dir, keystore).load(clock)
        }
        val damages = mapOf<String, (File) -> Unit>(
            "a wrong MAC" to { dir ->
                for (file in listOf(dir.primary(), dir.backup())) {
                    val bytes = file.readBytes()
                    bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 0x01).toByte()
                    file.writeBytes(bytes)
                }
            },
            "a wrong length" to { dir -> listOf(dir.primary(), dir.backup()).forEach { it.appendBytes(byteArrayOf(0)) } },
            "one copy unreadable" to { dir -> dir.backup().writeBytes(byteArrayOf(1, 2, 3)) },
        )
        for ((name, damage) in damages) {
            assertEquals(loadAfter(version7 = false, damage), loadAfter(version7 = true, damage), name)
        }
    }

    @Test
    fun anUnknownVersionIsStillRefused() {
        // Lumio 1.1.0's record with the given version byte and a valid MAC under its own key, loaded by a Lumio store.
        fun loadWithVersion(version: Byte): FailureState {
            val dir = tmp.newFolder()
            val keystore = MemoryKeystore()
            val clock = FakeClock()
            lumio(dir, keystore).initialize(clock)
            Lumio110FailureState.rewrite(dir, keystore, clock)
            val payload = dir.primary().readBytes().copyOfRange(0, Lumio110FailureState.PAYLOAD_SIZE)
            payload[magic.size] = version
            val seq = ByteBuffer.wrap(payload).getLong(magic.size + 1)
            val bytes = payload + macOf(keystore.failureMacKey(seq)!!, payload)
            dir.primary().writeBytes(bytes)
            dir.backup().writeBytes(bytes)
            return lumio(dir, keystore).load(clock)
        }

        // Control: version 7 is read, so the refusals below come from the version byte.
        assertFalse(FailureDelay.unverified(loadWithVersion(7)))
        assertTrue(FailureDelay.unverified(loadWithVersion(6)))
        assertTrue(FailureDelay.unverified(loadWithVersion(9)))
    }

    @Test
    fun lenslyDoesNotReadVersion7() {
        val dir = File(tmp.root, "vault")
        val clock = FakeClock()
        open(dir).initialize(clock)
        Lumio110FailureState.rewrite(dir, keys, clock)

        assertTrue(FailureDelay.unverified(open(dir).load(clock)))
    }
}
