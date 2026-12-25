package app.lensly.core.vault

import android.security.keystore.KeyPermanentlyInvalidatedException
import app.airvault.core.islands.Islands
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.ProviderException
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.SecretKey

/**
 * Persists [FailureState] as two copies in the vault directory: `failures.bin`, then `failures.bak`. Each copy is the state
 * followed by an HMAC-SHA256 made with the Keystore key for that state's sequence number (see
 * [VaultKeys.createFailureMacKey]). The primary copy is always written first. The threat model, and the defence against each
 * attack, is at the top of FailureDelay.kt.
 *
 * A save creates the key for its new sequence number, writes both copies atomically (temp, fsync, rename), and only then deletes
 * every other Delay State key. So a copy verifies only while its own key exists, and a pair older than the newest key the Keystore
 * lists is tampered. A deletion that the Keystore refuses does not fail the save, because the new pair is already on disk. The next
 * save, or the next load that can list the keys, deletes the keys that are left.
 *
 * The cap, the boot count, the time the wait had already run, the reading and boot count at creation, and the three flags are in
 * the MAC-protected payload. Each check made while a wait runs saves the time served so far (see [checkDelay]), so a reboot
 * continues the wait.
 *
 * A pair whose copies hold different sequence numbers, which a crash between the two writes leaves, is settled by saving it again
 * under a new sequence number. The pending delay is kept.
 *
 * [load], [checkDelay] and [remainingWaitMs] throw [VaultKeystoreUnavailableException] when the Keystore fails while a copy is read or its
 * MAC is made, after one more try; such a load locks, saves or erases nothing. [recordSuccess] never throws: a save it cannot make is
 * held in memory (see [PENDING]), so the delay still applies to this process until a save goes through. [recordFailure] throws when the
 * count cannot be saved, and the vault then refuses the try before it checks the password. [recordLimits], [recordKeyFile] and
 * [initialize] throw too: a vault change or creation reports that to its caller.
 *
 * Assumptions and residual risk:
 * - A deleted Keystore key cannot be brought back. This class cannot prove it. It rests on KeyMint: the StrongBox guarantee the owner
 *   accepted, and whatever the TEE provides. The public SDK offers no rollback-resistance flag for app keys. A Delay State key that is
 *   not hardware-backed is refused in a release build instead (see [VaultKeystore.createFailureMacKey]).
 * - A Keystore that cannot list its keys adds nothing to the newest-key check. A pair restored while the deletion of its newer key
 *   also failed then verifies, so a load without the list, and without a pair this process wrote, deletes no key and saves nothing,
 *   and every save is refused until a load can list the keys (see [UNLISTED]). The newer key stays, and that load locks the pair as
 *   tampered. A try made in between is refused, because its count cannot be saved.
 * - A crash between making a key and writing the copies leaves a key newer than the pair on disk. The next load reads the pair as
 *   unverified, and the next unlock attempt erases the vault (FailureDelay item 15). This is an accepted cost.
 * - The directory is not fsynced after a rename. A power cut right after a save can leave the previous pair with its key already
 *   deleted, which reads as unverified: the owner's cap is kept when one copy verifies, and otherwise the vault is erased.
 * - A lock or reset that could not be saved lives in memory only. A new process reads the stored copies, which may be the stricter
 *   state, and makes a new lock from its first load if they cannot be read.
 */
internal class FailureStore(
    private val dir: File,
    private val keys: VaultKeys,
    private val readBootCount: () -> Int? = { null },
    private val write: (File, ByteArray) -> Unit = ::writeAtomically,
    /**
     * True when a version 7 copy, as Lumio 1.1.0 writes it, is read too (#2229). Only Lumio sets it: Lensly is installed fresh, so it
     * keeps refusing every version but the current one.
     */
    private val readsLumio110: Boolean = false,
) {
    private val primary = File(dir, PRIMARY_FILE_NAME)
    private val backup = File(dir, BACKUP_FILE_NAME)
    private val seenKey = dir.absolutePath

    /** Saves attempted by this instance, so [checkDelay] can tell whether its load already made this attempt's save. */
    private var saveAttempts = 0

    /** The device's current `Settings.Global.BOOT_COUNT`, or null when it could not be read. */
    fun currentBootCount(): Int? = readBootCount()

    /**
     * The stored state, or the lockout when the copies cannot be trusted. A missing key or a MAC mismatch is a verdict on the copies;
     * a transient Keystore exception from reading a copy's key or making its MAC is not: after one retry it is thrown as
     * [VaultKeystoreUnavailableException], and nothing is locked, saved or erased. A state this process could not save is returned
     * first, so no Keystore or storage error can lift it.
     */
    fun load(clock: Clock): FailureState = checkNotNull(read(clock, mayWrite = true))

    /**
     * The stored state as [load] reads it. With [mayWrite] false nothing is saved, deleted or locked: where [load] would save or lock, the
     * result is null, and the state is left as it is.
     */
    private fun read(clock: Clock, mayWrite: Boolean): FailureState? {
        val written = WRITTEN[seenKey]
        val p = readCopyRetrying(primary, clock)
        val b = readCopyRetrying(backup, clock)
        // The newest Delay State key the Keystore holds, or the pair this process wrote last. A pair older than either was replaced by a
        // later save, even when a failed deletion left its key behind.
        val listed = keystoreOrNull { keys.failureMacKeySeqs() }
        val newest = maxOf(written?.state?.seq ?: 0L, listed?.maxOrNull() ?: 0L)
        // Without either, a copy that verifies may be an older pair restored over a newer one whose key is still there. Nothing is
        // deleted or saved on its strength until a load can list the keys, so the newer key is kept and that load locks the pair.
        val unlisted = listed == null && written == null && (p != null || b != null)
        if (mayWrite) {
            if (unlisted) UNLISTED.add(seenKey) else UNLISTED.remove(seenKey)
        }
        val highestSeq = maxOf(p?.seq ?: 0L, b?.seq ?: 0L, newest)
        PENDING[seenKey]?.let { pending ->
            // A state this process could not save stays in force, with the times it was first made, until a save goes through.
            if (!mayWrite) return pending
            return trySave(pending.copy(seq = maxOf(highestSeq, pending.seq) + 1), clock) ?: pending
        }
        val bootCount = readBootCount()
        // A copy verifies when its MAC checks out under its own key and no later save is known. Only copies that are not older than
        // the newest key count.
        val verified = listOfNotNull(p, b).filter { it.seq >= newest }
        // A boot count that went down is tampering, whatever the copies say, because no reboot does that.
        val recorded = listOfNotNull(p, b) + listOfNotNull(written?.state)
        if (recorded.any { FailureDelay.bootCountWentBack(it, bootCount) }) {
            return lockIfWriting(mayWrite, clock, highestSeq, verified)
        }
        if (p != null && b != null && p.seq >= b.seq && p.seq >= newest && !clockWentBack(p, clock, bootCount)) {
            // Copies that differ in sequence number mean a save was interrupted. Saving the state again under a new sequence number
            // settles both copies and deletes the keys they no longer use.
            if (p.seq != b.seq) return if (mayWrite) settle(p, clock) else p
            // Keys left behind by an interrupted save, or by a deletion the Keystore refused, are deleted here.
            if (mayWrite && !unlisted) deleteOtherKeys(p.seq)
            return p
        }
        // The lock this process wrote last is kept while the copies still hold exactly those bytes. Without this, a Keystore that cannot
        // read the key of that lock would lock again at every load, and the owner could never get through.
        if (written != null && FailureDelay.unverified(written.state) && onDisk(primary, written.bytes) && onDisk(backup, written.bytes)) {
            return written.state
        }
        return lockIfWriting(mayWrite, clock, highestSeq, verified)
    }

    /** The lockout that [read] gives for a state it cannot trust, or null when [read] must not write. */
    private fun lockIfWriting(mayWrite: Boolean, clock: Clock, highestSeq: Long, verified: List<FailureState>): FailureState? =
        if (mayWrite) lockAsTampered(clock, highestSeq, verified) else null

    /** Saves a pair that [load] found out of step, under a new sequence number. A failed save leaves the pair as it verified. */
    private fun settle(state: FailureState, clock: Clock): FailureState =
        trySave(state.copy(seq = state.seq + 1), clock) ?: state

    /** Creates the initial state for a new vault: no failures, sequence 1. */
    fun initialize(clock: Clock, keyFileDigest: String = "") {
        save(
            FailureState(
                seq = 1,
                failures = 0,
                lastFailureWallMs = clock.wallMillis(),
                lastFailureElapsedMs = clock.elapsedMillis(),
                createdElapsedMs = clock.elapsedMillis(),
                createdBootCount = currentBootCount(),
                keyFileDigest = keyFileDigest,
            ),
            clock,
        )
    }

    /** Records the digest of the `unlock.bin` that is about to be written, and returns the new state. See [FailureState.keyFileDigest]. */
    fun recordKeyFile(previous: FailureState, keyFileDigest: String, clock: Clock): FailureState =
        save(previous.copy(seq = previous.seq + 1, keyFileDigest = keyFileDigest), clock)

    /**
     * Records one more failed check, made at [clock]'s current time, and returns the new state. The vault makes this call before it
     * checks the password, so a try is counted even when its check never finishes.
     *
     * @throws VaultException or [IOException] when the state cannot be saved. The vault then refuses the try, with no verdict.
     */
    fun recordFailure(previous: FailureState, clock: Clock): FailureState =
        save(
            previous.copy(
                seq = previous.seq + 1,
                failures = Islands.nextFailures(previous.failures),
                lastFailureWallMs = clock.wallMillis(),
                lastFailureElapsedMs = clock.elapsedMillis(),
                // A new wait has served nothing, whatever the state it follows. The save takes this boot's count and reads 0.
                bootCount = null,
                elapsedAtSave = 0L,
                // A new wait is the normal one, not the full cap of a clock anomaly.
                fullCapWait = false,
                // A wrong try ends the run of right passwords, so the tries-left warning comes back.
                succeededSinceFailure = false,
                // The times below move onto this boot, which would erase a reboot that they show, so the latch is taken from them first.
                rebootSeen = FailureDelay.rebootLatch(previous, clock),
            ),
            clock,
        )

    /**
     * Saves the erase the vault is about to run as owed: the count goes above the erase count (see [FailureDelay.eraseOwed]), so a new
     * process erases before any password or key is tried, even when the erase leaves no record of its own. A count that owes the erase
     * already, the tamper count of a state that does not verify included, is left as it is. A save that fails is not held in memory: the
     * vault keeps the erase owed itself, and runs the erase whatever this throws (see [Vault.eraseLocked]).
     */
    fun recordEraseOwed(clock: Clock) {
        val state = load(clock)
        if (FailureDelay.eraseOwed(state)) return
        trySave(state.copy(seq = state.seq + 1, failures = state.wipeAfter + 1), clock)
    }

    /**
     * Clears the failure count after a right password that opened the real vault, and marks the success (see
     * [FailureState.succeededSinceFailure]). The vault saves the count before the password is checked (see [recordFailure]), so a right
     * password makes this save as well. The state is written even when there was nothing to clear, so the reset costs the same two writes
     * and fsyncs as a failed check's save. The reboot latch (see [FailureDelay.rebootLatch]) is cleared with the count. The vault calls
     * this after the hardware step.
     */
    fun recordSuccess(counted: FailureState, clock: Clock): FailureState =
        saveSuccess(counted.copy(seq = counted.seq + 1, failures = 0, rebootSeen = false), clock)

    /**
     * Saves a state after a right password. The count is already saved, so a Keystore that refuses this key does not refuse the password.
     * The save is tried twice. When both fail, the state is kept in memory for this process, and nothing is written: a state is never
     * written under a key that is already on disk, because two payloads would then verify under it, and an older one would bring the
     * failures back. A new process sees the stored count, which is the stricter one. This never throws.
     */
    private fun saveSuccess(state: FailureState, clock: Clock): FailureState {
        // The caller has moved the sequence number on, so every save makes a key of its own and never replaces the key of the pair on disk.
        val success = state.copy(fullCapWait = false, succeededSinceFailure = true)
        trySave(success, clock)?.let { return it }
        trySave(success, clock)?.let { return it }
        PENDING[seenKey] = success
        return success
    }

    /**
     * Saves the Failure Delay cap the owner chose, or null for Default, and the erase count, and returns the new state. The failure
     * count is left as it is. The caller has already checked the App Password.
     */
    fun recordLimits(previous: FailureState, capMs: Long?, wipeAfter: Int, clock: Clock): FailureState {
        if (capMs != null) {
            require(capMs in FailureDelay.MIN_CAP_MS..FailureDelay.MAX_CAP_MS) { "cap must be between 10 s and 1 h" }
        }
        require(wipeAfter in FailureDelay.MIN_WIPE_AFTER..FailureDelay.MAX_WIPE_AFTER) { "erase count must be between 3 and 20" }
        return save(previous.copy(seq = previous.seq + 1, capMs = capMs, wipeAfter = wipeAfter), clock)
    }

    /** What [checkDelay] found: the state as it was loaded, and whether the Failure Delay blocks the attempt. */
    class DelayCheck(val state: FailureState, val blocked: Boolean)

    /**
     * The Failure Delay check made before each password attempt, and the only such check. [vaultCreatedWallMs] is when the vault
     * was made, and a clock that reads before it cannot open the learning week. While the wait runs, the attempt is blocked, and
     * the time the wait has served is saved, so that a reboot continues it (see the threat model in FailureDelay.kt).
     */
    fun checkDelay(clock: Clock, vaultCreatedWallMs: Long): DelayCheck {
        val savesBefore = saveAttempts
        val state = load(clock)
        val blocked = FailureDelay(vaultCreatedWallMs, FailureDelay.configuredCapFor(state)).isBlocked(state, clock, currentBootCount())
        if (!blocked) return DelayCheck(state, blocked = false)
        // A load that saved, a lockout for instance, has already done this attempt's one save.
        if (saveAttempts != savesBefore) return DelayCheck(state, blocked = true)
        return DelayCheck(recordWaitServed(state, clock), blocked = true)
    }

    /**
     * The Failure Delay still to run, in milliseconds, as [checkDelay] would find it. This is a read: it saves nothing, counts no try and
     * serves no wait, so it can be asked any number of times. It is zero when no wait runs, and when the state would have to be saved or
     * locked first, since then the next attempt, which checks it, is what acts on that state.
     */
    fun remainingWaitMs(clock: Clock, vaultCreatedWallMs: Long): Long {
        val state = read(clock, mayWrite = false) ?: return 0L
        if (FailureDelay.unverified(state)) return 0L
        return FailureDelay(vaultCreatedWallMs, FailureDelay.configuredCapFor(state)).remainingMs(state, clock, currentBootCount())
    }

    /**
     * Saves the time the running wait has served, as of [clock] now. It is saved whether or not the device reports a boot count, so a
     * blocked attempt costs the same storage work as a failed or a passing one. A Keystore or storage error leaves the state as it was
     * loaded, which still blocks the attempt, so the check never fails because of this save.
     */
    private fun recordWaitServed(state: FailureState, clock: Clock): FailureState =
        trySave(state.copy(seq = state.seq + 1), clock) ?: state

    /** A wall clock moved back past the last failure within one boot. */
    private fun clockWentBack(state: FailureState, clock: Clock, bootCount: Int?): Boolean =
        state.failures > 0 && FailureDelay.elapsedSinceFailure(state, clock, bootCount) < 0

    /** True when [file] holds exactly [bytes]. A file that cannot be read does not. */
    private fun onDisk(file: File, bytes: ByteArray): Boolean =
        try {
            file.readBytes().contentEquals(bytes)
        } catch (e: IOException) {
            false
        }

    /**
     * The lockout for a state that cannot be trusted as it stands: a clock or boot-count anomaly, or copies that do not verify. The count
     * of the copies that verify is kept, so erasing still counts the wrong tries, and the wait restarts at the full cap. With no copy
     * verified the count is the tamper count, which is at the erase threshold, so the next unlock attempt erases the vault (see
     * [FailureDelay.unverified]). The lockout is saved, which repairs a damaged copy. When it cannot be saved it is held in memory,
     * anchored at this first attempt, and [load] returns it until a save goes through. Later attempts do not move the end of the wait.
     */
    private fun lockAsTampered(clock: Clock, highestSeq: Long, verified: List<FailureState>): FailureState {
        val kept = verified.firstOrNull()
        val locked = FailureState(
            seq = highestSeq + 1,
            failures = verified.maxOfOrNull { it.failures } ?: TAMPER_FAILURES,
            lastFailureWallMs = clock.wallMillis(),
            lastFailureElapsedMs = clock.elapsedMillis(),
            capMs = tamperedCap(verified),
            wipeAfter = tamperedWipeAfter(verified),
            createdElapsedMs = kept?.createdElapsedMs,
            createdBootCount = kept?.createdBootCount,
            fullCapWait = true,
            // The success mark of the kept copy stays with its count, so a lock does not bring back a warning that a success hid.
            succeededSinceFailure = kept?.succeededSinceFailure == true,
            keyFileDigest = kept?.keyFileDigest.orEmpty(),
            // A reboot that a verified copy shows stays latched, so the lock does not reopen the learning week.
            rebootSeen = verified.any { FailureDelay.rebootLatch(it, clock) },
        )
        // A lock made from copies that no load could check against the key list is not held for a later save: the next load makes the
        // lock again from what it can see.
        return trySave(locked, clock) ?: locked.also { if (seenKey !in UNLISTED) PENDING[seenKey] = it }
    }

    /** [save], or null when the Keystore or the storage refused it. */
    private fun trySave(state: FailureState, clock: Clock): FailureState? = try {
        save(state, clock)
    } catch (e: VaultException) {
        null
    } catch (e: IOException) {
        null
    }

    /**
     * The cap a tampered state keeps, so tampering never weakens the owner's protection. One verified copy: its own cap,
     * and the other copy is repaired. Two verified copies that disagree: the stricter of the two, so a rolled-back copy
     * cannot lower the cap. No verified copy: the strictest cap allowed, one hour, so corrupting both files cannot lower
     * the owner's cap.
     */
    private fun tamperedCap(verified: List<FailureState>): Long? = when (verified.size) {
        0 -> FailureDelay.MAX_CAP_MS
        1 -> verified.single().capMs
        else -> verified.maxBy { FailureDelay.configuredCapFor(it) }.capMs
    }

    /** The erase count a tampered state keeps: the strictest of the copies that verify, or the strictest allowed when none does. */
    private fun tamperedWipeAfter(verified: List<FailureState>): Int =
        verified.minOfOrNull { it.wipeAfter } ?: FailureDelay.MIN_WIPE_AFTER

    /**
     * Writes [state] under a new key for its sequence number, then deletes every other Delay State key. The keys of earlier states go
     * only after both copies carry the new one, so a crash leaves at least one key for each copy. The boot count and the time the wait
     * had already run are recorded with the state, so a reboot continues the wait instead of restarting it.
     */
    private fun save(state: FailureState, clock: Clock): FailureState {
        saveAttempts++
        // A state read from copies that could not be checked against the key list is not saved: under the next number it would replace a
        // newer key and stand in for that newer state.
        if (seenKey in UNLISTED) throw VaultException(STATE_UNAVAILABLE)
        dir.mkdirs()
        // Keys left by a deletion that failed are deleted again before this save makes its key, so nothing depends on remembering the
        // failure. The key kept is the one of the pair this process wrote last, which is the pair on disk. The number before this one is
        // not assumed, because a lockout can jump the sequence.
        WRITTEN[seenKey]?.let { deleteOtherKeys(it.state.seq) }
        val stamped = stamped(state, clock)
        val key = try {
            keystore(STATE_UNAVAILABLE) { keys.createFailureMacKey(stamped.seq) }
        } catch (e: VaultException) {
            discardKey(stamped.seq)
            throw e
        }
        val bytes = try {
            encode(stamped, key).also { write(primary, it) }
        } catch (e: VaultException) {
            discardKey(stamped.seq)
            throw e
        } catch (e: IOException) {
            discardKey(stamped.seq)
            throw e
        }
        // From here the primary names the new key, so the key stays even when the backup cannot be written: the next load settles the pair.
        write(backup, bytes)
        WRITTEN[seenKey] = Written(stamped, bytes)
        PENDING.remove(seenKey)
        // Once both copies carry the new state, every other key goes. The sequence numbers need not be consecutive.
        deleteOtherKeys(stamped.seq)
        return stamped
    }

    /** Deletes the key of [seq] after a save failed, so that no key newer than the pair on disk is left for a load to find. */
    private fun discardKey(seq: Long) {
        keystoreOrNull { keys.deleteFailureMacKey(seq) }
    }

    /**
     * Deletes every Delay State key except [keepSeq]. The pair on disk names [keepSeq], so the keys that go are not in use. A Keystore
     * error does not fail the caller, because the new pair is already on disk. The keys that are left are deleted by the next save or
     * load. Until then a newer key makes [load] read the pair as tampered, which fails closed.
     */
    private fun deleteOtherKeys(keepSeq: Long?) {
        keystoreOrNull { keys.deleteFailureMacKeysExcept(keepSeq) }
    }

    /**
     * [state] with the readings that are only known now: the device's boot count, and how much of the wait had run when the state
     * is written. The failure readings move onto this boot's clocks, so a later check in this boot measures from the same point,
     * and after a reboot the wait continues from the served time. The served time is never below zero, because a wall clock that
     * went back must not shorten the wait.
     */
    private fun stamped(state: FailureState, clock: Clock): FailureState {
        val bootCount = readBootCount()
        // A lockout with no wrong try yet still has a wait, so its served time is kept too.
        val served = if (state.failures == 0 && !state.fullCapWait) {
            0L
        } else {
            maxOf(0L, FailureDelay.elapsedSinceFailure(state, clock, bootCount))
        }
        return state.copy(
            bootCount = bootCount,
            elapsedAtSave = served,
            lastFailureWallMs = clock.wallMillis() - served,
            lastFailureElapsedMs = clock.elapsedMillis() - served,
            // The times above move onto this boot, which would erase a reboot that they show, so the latch is taken from them first.
            rebootSeen = FailureDelay.rebootLatch(state, clock),
        )
    }

    /**
     * The copy at [file] if it verifies under its own key, or null. A missing or unreadable file is not a copy. A version 7 copy, read only
     * with [readsLumio110], has no reboot latch: the latch is derived from its times with [FailureDelay.rebootLatch] at [clock]'s time.
     * Every other field keeps its value, and the next save writes the current version.
     */
    /**
     * One copy if it verifies under its own key, or null when the key is missing, the copy is absent, a version this build does not read,
     * its size or magic is wrong, or its MAC does not match: those are definitive verdicts. A Keystore exception while the key is read or
     * the MAC is made is not a verdict on the copy, so it is thrown as [VaultKeystoreUnavailableException] instead of being taken for a
     * MAC mismatch; [readCopyRetrying] tries once more. A [VaultDeviceLockedException] always reaches the caller.
     */
    private fun readCopy(file: File, clock: Clock): FailureState? {
        val bytes = try {
            file.readBytes()
        } catch (e: IOException) {
            return null
        }
        val version = bytes.getOrNull(MAGIC.size)
        val payloadSize = when {
            version == VERSION -> PAYLOAD_SIZE
            version == LUMIO_110_VERSION && readsLumio110 -> LUMIO_110_PAYLOAD_SIZE
            else -> return null
        }
        if (bytes.size != payloadSize + MAC_SIZE || !bytes.copyOf(MAGIC.size).contentEquals(MAGIC)) return null
        val payload = bytes.copyOfRange(0, payloadSize)
        val mac = bytes.copyOfRange(payloadSize, bytes.size)
        // The key is named by its sequence number, which is read before the MAC is checked. A missing key is definitive, and a wrong
        // number names no key or another one, so the MAC fails. A Keystore error is no verdict on the copy.
        val seq = ByteBuffer.wrap(payload).getLong(MAGIC.size + 1)
        val key = try {
            keys.failureMacKey(seq)
        } catch (e: VaultDeviceLockedException) {
            throw e
        } catch (e: VaultKeystoreUnavailableException) {
            throw e
        } catch (e: VaultKeyInvalidatedException) {
            return null
        } catch (e: KeyPermanentlyInvalidatedException) {
            return null
        } catch (e: GeneralSecurityException) {
            throw VaultKeystoreUnavailableException(STATE_UNAVAILABLE, e)
        } catch (e: ProviderException) {
            throw VaultKeystoreUnavailableException(STATE_UNAVAILABLE, e)
        } catch (e: IOException) {
            throw VaultKeystoreUnavailableException(STATE_UNAVAILABLE, e)
        } catch (e: VaultException) {
            throw VaultKeystoreUnavailableException(STATE_UNAVAILABLE, e)
        } ?: return null
        val expected = try {
            refusingWhileLocked(keys::deviceLocked) { macOf(key, payload) }
        } catch (e: VaultDeviceLockedException) {
            throw e
        } catch (e: VaultKeyInvalidatedException) {
            return null
        } catch (e: KeyPermanentlyInvalidatedException) {
            return null
        } catch (e: GeneralSecurityException) {
            throw VaultKeystoreUnavailableException(STATE_UNAVAILABLE, e)
        } catch (e: ProviderException) {
            throw VaultKeystoreUnavailableException(STATE_UNAVAILABLE, e)
        } catch (e: IOException) {
            throw VaultKeystoreUnavailableException(STATE_UNAVAILABLE, e)
        } catch (e: VaultException) {
            throw VaultKeystoreUnavailableException(STATE_UNAVAILABLE, e)
        }
        if (!MessageDigest.isEqual(mac, expected)) return null
        if (version == VERSION) return parse(payload, hasRebootFlag = true)
        return parse(payload, hasRebootFlag = false)?.let { it.copy(rebootSeen = FailureDelay.rebootLatch(it, clock)) }
    }

    /** [readCopy] with one more try when the Keystore threw a transient error. Only a second fault reaches the caller as unavailable. */
    private fun readCopyRetrying(file: File, clock: Clock): FailureState? = try {
        readCopy(file, clock)
    } catch (e: VaultKeystoreUnavailableException) {
        readCopy(file, clock)
    }

    /** The state in [payload]. A version 7 payload has no reboot flag ([hasRebootFlag] false), and its latch is left clear here. */
    private fun parse(payload: ByteArray, hasRebootFlag: Boolean): FailureState? {
        val buffer = ByteBuffer.wrap(payload).apply { position(MAGIC.size + 1) }
        val seq = buffer.getLong()
        val failures = buffer.getInt()
        val lastFailureWallMs = buffer.getLong()
        val lastFailureElapsedMs = buffer.getLong()
        val capMs = when (val stored = buffer.getLong()) {
            NO_CAP_ON_DISK -> null
            // A MAC-valid cap outside the offered range is not something this app writes, so the copy is not trusted.
            in FailureDelay.MIN_CAP_MS..FailureDelay.MAX_CAP_MS -> stored
            else -> return null
        }
        val bootCount = bootCountOf(buffer.getInt())
        val elapsedAtSave = buffer.getLong()
        val wipeAfter = buffer.getInt()
        // A MAC-valid erase count outside the offered range is not something this app writes, so the copy is not trusted.
        if (wipeAfter !in FailureDelay.MIN_WIPE_AFTER..FailureDelay.MAX_WIPE_AFTER) return null
        val createdElapsedMs = buffer.getLong().takeIf { it >= 0L }
        val createdBootCount = bootCountOf(buffer.getInt())
        val fullCapWait = when (buffer.get()) {
            FALSE_ON_DISK -> false
            TRUE_ON_DISK -> true
            else -> return null
        }
        val succeededSinceFailure = when (buffer.get()) {
            FALSE_ON_DISK -> false
            TRUE_ON_DISK -> true
            else -> return null
        }
        val rebootSeen = if (!hasRebootFlag) {
            false
        } else {
            when (buffer.get()) {
                FALSE_ON_DISK -> false
                TRUE_ON_DISK -> true
                else -> return null
            }
        }
        val digest = ByteArray(DIGEST_BYTES).also { buffer.get(it) }
        val keyFileDigest = if (digest.all { it == 0.toByte() }) "" else digest.joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return FailureState(
            seq, failures, lastFailureWallMs, lastFailureElapsedMs, capMs, bootCount, elapsedAtSave, wipeAfter,
            createdElapsedMs, createdBootCount, fullCapWait, succeededSinceFailure, keyFileDigest, rebootSeen,
        )
    }

    private fun encode(state: FailureState, key: SecretKey): ByteArray {
        val payload = ByteBuffer.allocate(PAYLOAD_SIZE)
            .put(MAGIC)
            .put(VERSION)
            .putLong(state.seq)
            .putInt(state.failures)
            .putLong(state.lastFailureWallMs)
            .putLong(state.lastFailureElapsedMs)
            .putLong(state.capMs ?: NO_CAP_ON_DISK)
            .putInt(state.bootCount ?: NO_BOOT_COUNT)
            .putLong(state.elapsedAtSave)
            .putInt(state.wipeAfter)
            .putLong(state.createdElapsedMs ?: NO_CREATED_ON_DISK)
            .putInt(state.createdBootCount ?: NO_BOOT_COUNT)
            .put(if (state.fullCapWait) TRUE_ON_DISK else FALSE_ON_DISK)
            .put(if (state.succeededSinceFailure) TRUE_ON_DISK else FALSE_ON_DISK)
            .put(if (state.rebootSeen) TRUE_ON_DISK else FALSE_ON_DISK)
            .put(if (state.keyFileDigest.isEmpty()) ByteArray(DIGEST_BYTES) else state.keyFileDigest.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
            .array()
        return payload + keystore(STATE_UNAVAILABLE) { refusingWhileLocked(keys::deviceLocked) { macOf(key, payload) } }
    }

    companion object {
        const val PRIMARY_FILE_NAME = "failures.bin"
        const val BACKUP_FILE_NAME = "failures.bak"

        /**
         * Failure count used when no copy verifies, so the true count is unknown. It is above every erase count (at most 20), so that
         * state erases (see [FailureDelay.unverified]). Any count from 41 on gives the full cap.
         */
        const val TAMPER_FAILURES = 64

        private val MAGIC = "LNFS".toByteArray(Charsets.US_ASCII)

        /**
         * The layout of a copy that this build writes and reads. A copy of any other version is not a copy, except Lumio 1.1.0's version 7
         * where the store reads it ([readsLumio110]).
         */
        private const val VERSION: Byte = 8

        /** The cap on disk when the owner chose Default. Zero is outside the offered range, so it cannot be a real cap. */
        private const val NO_CAP_ON_DISK = 0L

        /** The boot count on disk when the device did not report one. A real count is never negative. */
        private const val NO_BOOT_COUNT = -1

        /** The creation reading on disk when it was not known. The monotonic clock never reads below zero. */
        private const val NO_CREATED_ON_DISK = -1L

        /** The flags on disk, one byte each: the full-cap flag, the succeeded flag, then the reboot flag. */
        private const val FALSE_ON_DISK: Byte = 0
        private const val TRUE_ON_DISK: Byte = 1

        private const val DIGEST_BYTES = 32

        /**
         * magic (4), version (1), seq (8), failures (4), wall (8), elapsed (8), cap (8), boot count (4), time served (8), erase count (4),
         * creation reading (8), creation boot count (4), full-cap flag (1), succeeded flag (1), reboot flag (1), key file digest (32, zeros for none).
         */
        // Internal so the tests build records with the production layout (#2044).
        internal const val PAYLOAD_SIZE = 4 + 1 + 8 + 4 + 8 + 8 + 8 + 4 + 8 + 4 + 8 + 4 + 1 + 1 + 1 + DIGEST_BYTES
        private const val MAC_SIZE = 32

        /** Lumio 1.1.0's layout (tag lumio-v1.1.0): this layout without the reboot flag. */
        private const val LUMIO_110_VERSION: Byte = 7
        private const val LUMIO_110_PAYLOAD_SIZE = PAYLOAD_SIZE - 1

        private const val STATE_UNAVAILABLE = "The Failure Delay state could not be read or written through the Keystore."

        /** The boot count read from the record, or null for the marker this app writes when it had none. */
        private fun bootCountOf(stored: Int): Int? = if (stored == NO_BOOT_COUNT) null else stored

        /** The record this process last wrote to both copies, and the state it holds. Keyed by vault directory. */
        private val WRITTEN = ConcurrentHashMap<String, Written>()

        /**
         * A state this process could not save: a lock, or a reset. It keeps the times it was first made, and it stays in force until a
         * save goes through. Keyed by vault directory.
         */
        private val PENDING = ConcurrentHashMap<String, FailureState>()

        /**
         * Vault directories whose last load read copies without the Keystore's key list and without a pair this process wrote. Nothing
         * is saved for them until a load can list the keys.
         */
        private val UNLISTED: MutableSet<String> = ConcurrentHashMap.newKeySet()

        /** Forgets the in-process state for [dir]. Call this when the vault is wiped. A test calls it to model a restart. */
        fun forget(dir: File) {
            WRITTEN.remove(dir.absolutePath)
            PENDING.remove(dir.absolutePath)
            UNLISTED.remove(dir.absolutePath)
        }
    }
}

/** The record this process last wrote: the state, and the bytes written to both copies. */
private class Written(val state: FailureState, val bytes: ByteArray)

/**
 * Runs a Keystore call. The Keystore's own errors become a [VaultException] with [message], so the app treats them as damage
 * and never as a crash.
 */
private inline fun <T> keystore(message: String, block: () -> T): T = try {
    block()
} catch (e: GeneralSecurityException) {
    throw VaultKeystoreUnavailableException(message, e)
} catch (e: ProviderException) {
    throw VaultKeystoreUnavailableException(message, e)
} catch (e: IOException) {
    throw VaultKeystoreUnavailableException(message, e)
}
