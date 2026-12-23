package app.lensly.core.vault

import app.airvault.core.islands.Islands

/*
 * Threat model for the Failure Delay. The attacker holds the phone, can edit the app's files (root, or a restored backup), reboot
 * it, set its clocks, write Settings.Global.BOOT_COUNT, and make the Keystore or the storage fail. Each attack and its defence:
 * 1. Restore an older pair of copies: every save MACs under a new Keystore key and deletes the older keys, so the older pair does
 *    not verify. A pair older than the newest key the Keystore still lists is tampered too, because a deletion may have failed.
 *    Tampering keeps the count and the cap of the copies that verify, and restarts the wait at the full cap (item 6). With no copy
 *    verifying, the count is the tamper count, which erases the vault at the next unlock attempt (item 15).
 * 2. Delete one copy: the other still verifies, so its count and the owner's cap are kept, and the missing copy is rewritten.
 * 3. Delete both copies, or every key: nothing verifies, so the vault is erased at the next unlock attempt (item 15).
 * 4. Reboot: the served time is saved at each check. A monotonic reading below the save time proves that the clock restarted, and
 *    the wait goes on from the served time plus the time since that boot, never from zero.
 * 5. Move the wall clock forward within one boot: the monotonic reading bounds the wait, so the jump cannot shorten it.
 * 6. Move the wall clock back past the failure: a negative reading is tampering. The copies that verify keep their failure count, so
 *    erasing still counts the wrong tries (item 15), and the wait restarts at the full cap. The wall clock never shortens a wait, so
 *    a clock that went back only lengthens it.
 * 7. Move the wall clock forward across a reboot: the wall clock never credits more than the served time plus the time since the
 *    boot, with or without a boot count, so the jump cannot end the wait early.
 * 8. Raise BOOT_COUNT without a reboot: the monotonic clock did not restart, so the count is not believed. The wait is measured on
 *    the monotonic clock alone, which cannot overstate the served time. The learning week needs the count it was made under, so a
 *    raised count ends it (item 16).
 * 9. Lower BOOT_COUNT: no reboot does that, so the state is tampered. As in item 6, the copies that verify keep their count and cap,
 *    the wait restarts at the full cap, and erasing still counts the wrong tries (item 15).
 * 10. Make BOOT_COUNT unreadable: the recorded count is not compared, and items 4, 5, 6 and 7 still hold. The learning week needs a
 *     readable count, so while it is unreadable the owner's cap applies (item 16).
 * 11. Make the Keystore or the storage fail: no error is thrown past FailureStore. Each try is counted before its password is
 *    checked. A try whose count cannot be saved gets no verdict: the vault refuses it without checking the password. A lock that
 *    cannot be saved is held in memory with the time it was first made, so repeated attempts cannot extend it. A right password is
 *    refused while its count cannot be saved, and a Keystore or storage fault that leaves no verified copy erases the vault instead
 *    (item 15).
 * 12. Time the attempts: a blocked attempt saves once, as a failed attempt does, whether or not BOOT_COUNT is readable. A passing
 *    attempt saves twice, the count and then the reset, so it makes one save more than a failed attempt does.
 * 13. Replay an older payload: a reset is never written under a key that is already on disk, because two payloads would then verify
 *    under it. While no new key can be made, the reset stays in memory for this process.
 * 14. Crash between the write of a save and the deletion of the old key: the deletion is repeated on every load and save, so the
 *    next load recovers it.
 * 15. Count wrong tries: the owner's erase count is in the MAC-protected payload, so an edit cannot change it. When the last allowed
 *    try is wrong, the vault is erased. A try is counted before its password is checked (item 11), so a try that a reboot or an
 *    error cuts short still counts. A clock or BOOT_COUNT change (items 6 and 9) keeps the count of the copies that verify, so it
 *    never stops the erase. A state with no verified copy (items 1, 3 and 11, a crash between a key and its copies, or a power cut
 *    that loses the last save) is at the erase threshold: its count is TAMPER_FAILURES, which is above every erase count, so the
 *    next unlock attempt erases the vault before the password is checked. Lensly accepts data loss over keeping a vault it cannot
 *    verify, so an accidental erase from a corrupted write or a Keystore read error is an accepted cost. A fresh vault is not in
 *    this case: its state verifies from creation, and no vault means no attempt.
 * 16. Set the clock back into the first week: the learning cap needs proof that the vault is still in its first week. The proof is the
 *     monotonic time since the vault was made, read within the boot it was made in. The boot count recorded then must still be the
 *     current one, which shows no reboot since, so a reboot that the saved failure shows, or that a save latched (`rebootSeen`), ends the
 *     week until a right password clears the latch, and an unreadable count ends it while it is unreadable. A clock that reads before
 *     the vault was made ends it too. Without the proof the owner's cap applies, so the wall
 *     clock never opens the learning week.
 * 17. Open the Decoy Vault with the Duress Password: the right password is counted like any try (item 11), and the unlock promotes the
 *     decoy to be the vault. Its success clears the count like any right password, once the promotion is committed, so a promotion
 *     that fails keeps its counted try (item 15). Every success sets the succeeded flag, which hides the tries-left warning until the
 *     next wrong try.
 * 18. Make the erase fail after the last allowed try: every erase the vault starts first saves the count as the erase count plus one,
 *     and a count above the erase count erases before any password or key is tried, in this process or a new one (see
 *     [FailureDelay.eraseOwed]). A count at the erase count is not owed: the try that reached it may have been cut short, or been right
 *     with a reset that could not be saved, so it gets one verdict, counted first. When every write fails right after the last allowed
 *     try is counted, this process keeps the erase owed in memory, and a new process gives that one verdict; its count puts the state
 *     above the erase count, so at most one verdict follows the last allowed try. Two faults in a row on right last tries (a reset that
 *     is not saved, or a crash) can erase the vault on the right password: an accepted cost, as in item 15.
 * 19. Cancel the device-authentication prompt, on any try or on the last allowed one. Every password check, the unlock included, runs
 *     the hardware step for every password, a wrong one on random bytes, so a wrong, an App and a Duress Password show the same prompt,
 *     and a cancelled prompt ends the try alike for all three, with the try counted: the prompt does not tell whether a password is
 *     valid. On the last allowed try the vault is erased when the step does not finish. No password is told from another until the step
 *     ends, so a cancelled prompt on the last try erases the vault for the App Password too: an accepted cost of treating every
 *     password alike. A process ended under the prompt runs no code, so item 18 holds: the count stays at the erase count, one more
 *     verdict follows, and the ended try gave none. The cover gallery's gate asks before it looks at the password or the vault (see
 *     [Vault.deviceCheck]), on a key with a shorter authentication window than the hardware key's, so its prompt does not tell whether a
 *     vault exists either. No second prompt follows it while the try reaches its hardware step within the margin between the two
 *     windows and the check key can be used; where the key cannot be used, the gate skips its check.
 */

/**
 * Failure bookkeeping as persisted by [FailureStore].
 *
 * [seq] grows on every write, so an older copy of the file can be recognised as a rollback.
 * The two `lastFailure` readings are the wall-clock and monotonic times at the most recent failure, moved onto the clocks of the
 * boot in which each save is made, so the time since them is the wait served (see [FailureStore]).
 * [capMs] is the Failure Delay cap the owner chose, or null for Default, which is the spec default.
 * [bootCount] is `Settings.Global.BOOT_COUNT` when the state was written, or null when the device did not report it.
 * [elapsedAtSave] is how much of the delay had run when the state was written, so a reboot continues the wait.
 * [wipeAfter] is the owner's erase count: the vault is erased when this many wrong tries come in a row (see [FailureDelay.erases]).
 * [createdElapsedMs] is the monotonic reading when the vault was made, and [createdBootCount] the boot count then, or null when either
 * was not known. Together they prove the learning week (see [FailureDelay]).
 * [fullCapWait] is true after a clock or boot-count anomaly whose copies verified: the wait then runs the full cap, whatever the count.
 * [succeededSinceFailure] is true once a right password has opened the vault, either vault, since the last wrong try. It hides the
 * tries-left warning (see [triesLeftToWarn]).
 * [rebootSeen] is true once a save has latched a reboot that the saved failure showed (see [FailureDelay.rebootLatch]). Every save
 * writes it. A right password clears it with the failure count (see [FailureStore.recordSuccess]), and a new record starts without it.
 */
data class FailureState(
    val seq: Long,
    val failures: Int,
    val lastFailureWallMs: Long,
    val lastFailureElapsedMs: Long,
    val capMs: Long? = null,
    val bootCount: Int? = null,
    val elapsedAtSave: Long = 0L,
    val wipeAfter: Int = FailureDelay.DEFAULT_WIPE_AFTER,
    val createdElapsedMs: Long? = null,
    val createdBootCount: Int? = null,
    val fullCapWait: Boolean = false,
    val succeededSinceFailure: Boolean = false,
    /** SHA-256 in hex of the `unlock.bin` last written, or empty when none is recorded. An older copy of the file does not match it. */
    val keyFileDigest: String = "",
    /** True once a save has latched a reboot that the saved failure showed, until a right password clears it. See [FailureDelay.rebootLatch]. */
    val rebootSeen: Boolean = false,
)

/**
 * Failure-delay policy for App Password checks. The island in islands/src/delay.rs decides every wait, served time and remaining wait from
 * the saved state, the two clock readings and the boot count, passed as plain values. This class packs them and reads the answers back.
 *
 * After `failures >= 1` consecutive failed checks the delay is `min(cap, BASE_DELAY_MS * 2^(failures - 1))`, and it is zero with no failures.
 * While the learning week is proven to run the cap is [LEARNING_CAP_MS] (or [configuredCapMs] if that is smaller). Otherwise it is
 * [configuredCapMs], and so is the wait of a clock anomaly (see [FailureState.fullCapWait]) and of a boot count that went down.
 */
class FailureDelay(
    private val vaultCreatedWallMs: Long,
    private val configuredCapMs: Long = DEFAULT_CAP_MS,
) {
    init {
        require(configuredCapMs in MIN_CAP_MS..MAX_CAP_MS) { "cap must be between 10 s and 1 h" }
    }

    /** The cap in force: the learning cap while the learning week runs, otherwise the configured cap. */
    fun capMs(learningWeek: Boolean): Long = Islands.failureCapMs(learningWeek, configuredCapMs)

    /** The delay that follows [failures] consecutive failed checks, with the learning week running or not. */
    fun delayFor(failures: Int, learningWeek: Boolean): Long = Islands.failureDelayFor(failures, learningWeek, configuredCapMs)

    /**
     * The wait that [state]'s last failure starts, as seen at [clock]'s time: zero with no failures. [bootCount] is the device's current
     * `Settings.Global.BOOT_COUNT`, or null when it could not be read. The learning week is proven to run only when the boot count is the
     * one recorded at creation, and it never runs after a count that went down or after a reboot that the saved failure shows
     * (islands/src/delay.rs).
     */
    fun waitFor(state: FailureState, clock: Clock, bootCount: Int? = null): Long =
        Islands.failureWaitMs(packed(state, clock, bootCount, configuredCapMs, vaultCreatedWallMs))

    /** The wait still to run at [clock]'s time, in milliseconds: zero when the attempt is not blocked. [bootCount] is as for [waitFor]. */
    fun remainingMs(state: FailureState, clock: Clock, bootCount: Int? = null): Long =
        Islands.failureRemainingMs(packed(state, clock, bootCount, configuredCapMs, vaultCreatedWallMs))

    /** True while the delay that follows [state]'s last failure has not yet run out. [bootCount] is as for [waitFor]. */
    fun isBlocked(state: FailureState, clock: Clock, bootCount: Int? = null): Boolean = remainingMs(state, clock, bootCount) > 0

    companion object {
        const val BASE_DELAY_MS = 10_000L
        const val LEARNING_PERIOD_MS = 7L * 24 * 60 * 60 * 1000
        const val LEARNING_CAP_MS = 10_000L
        const val DEFAULT_CAP_MS = 60_000L
        const val MIN_CAP_MS = 10_000L
        const val MAX_CAP_MS = 3_600_000L

        /** The erase count the owner may choose, from 3 to 20. Erasing cannot be switched off. */
        const val MIN_WIPE_AFTER = 3
        const val MAX_WIPE_AFTER = 20
        const val DEFAULT_WIPE_AFTER = 10

        /** The warning starts when this many tries, or fewer, are left before the vault is erased. */
        const val WARN_TRIES_LEFT = 3

        /** The cap that applies to [state]: the owner's choice, or [DEFAULT_CAP_MS] for Default. */
        fun configuredCapFor(state: FailureState): Long = state.capMs ?: DEFAULT_CAP_MS

        /**
         * True once [state] has had its last allowed wrong try, so the vault is erased. A state with no verified copy counts as at the
         * erase threshold, because [FailureStore.TAMPER_FAILURES] is above every erase count (threat 15). The island decides it, and it
         * erases an erase count outside the range the owner may choose (islands/src/vault.rs).
         */
        fun erases(state: FailureState): Boolean = Islands.afterWrongTry(state.failures, state.wipeAfter) == Islands.ERASE

        /**
         * True when [state]'s count is above the erase count: the try that reached the erase count was answered and its erase is owed, so
         * the vault is erased before any password or key is tried. A count at the erase count is not owed: that try may have been cut short,
         * or been right with a reset that was not saved, so it gets one more verdict. The island decides it on the count before the last one.
         */
        fun eraseOwed(state: FailureState): Boolean = state.failures > 0 && erases(state.copy(failures = state.failures - 1))

        /**
         * True for the state that no copy verifies, which [FailureStore] gives the tamper count. The unlock attempt erases the vault
         * before it checks the password, so an unverified state is never used to open the vault (threat 15).
         */
        fun unverified(state: FailureState): Boolean =
            erasesBeforePassword(headerVerified = true, keyFileVerified = true, failures = state.failures)

        /**
         * True when an unlock attempt erases the vault before it checks the password, on the facts known so far: [headerVerified] (the
         * vault header verifies), [keyFileVerified] (the key file is the one last written and reads as one) and [failures] (the count of
         * the saved state). The island decides it (islands/src/vault.rs), for every combination of the facts.
         */
        fun erasesBeforePassword(headerVerified: Boolean, keyFileVerified: Boolean, failures: Int): Boolean =
            Islands.beforePassword(headerVerified, keyFileVerified, failures) == Islands.ERASE

        /**
         * The tries left before the vault is erased, when that is [WARN_TRIES_LEFT] or fewer and a wrong try has been made. Null
         * otherwise: with the lowest erase count, [WARN_TRIES_LEFT] already covers a vault with no wrong tries, which must not warn.
         * Null too after a right password, until the next wrong try.
         */
        fun triesLeftToWarn(state: FailureState): Int? =
            (state.wipeAfter - state.failures).takeIf {
                state.failures > 0 && !state.succeededSinceFailure && it in 1..WARN_TRIES_LEFT
            }

        /** Bits of the flags entry that [packed] passes to islands/src/delay.rs. */
        private const val FULL_CAP_WAIT = 1L
        private const val STORED_BOOT_PRESENT = 2L
        private const val CREATED_ELAPSED_PRESENT = 4L
        private const val CREATED_BOOT_PRESENT = 8L
        private const val NOW_BOOT_PRESENT = 16L
        private const val REBOOT_SEEN = 32L

        /**
         * Milliseconds of the wait served since the failure recorded in [state], as the least that the clocks allow. It is never more
         * than the real time that has passed, so the wait ends only after the delay has really run (see the threat model above).
         *
         * [state] was saved at monotonic time `lastFailureElapsedMs + elapsedAtSave`. A monotonic reading below that time proves that
         * the clock restarted, which is a reboot. Then the wait continues from the served time plus the time since this boot. With a
         * boot count on the state, the wall clock is not used at all. Without one, the wall clock may only shorten that credit, so a
         * moved clock cannot add to it. Without a restart, the monotonic reading alone measures the wait, and the wall clock may only
         * shorten it. A boot count that went up without a restart is not believed, because it can be written without one.
         *
         * [bootCount] is the device's current `Settings.Global.BOOT_COUNT`, or null when it could not be read. A count that went down
         * is tampering, which [FailureStore] detects with [bootCountWentBack]. A negative result means the wall clock moved backwards
         * past the failure, which [FailureStore] also treats as tampering.
         */
        fun elapsedSinceFailure(state: FailureState, clock: Clock, bootCount: Int? = null): Long =
            // The cap and the creation time do not enter the served time, so they are passed as 0.
            Islands.failureElapsedMs(packed(state, clock, bootCount, configuredCapMs = 0L, vaultCreatedWallMs = 0L))

        /**
         * True when [state] shows a reboot at [clock]'s time, or has latched one that an earlier save saw (islands/src/delay.rs). A save
         * writes the latch with the state it moves onto this boot, so the reboot stays known after that save.
         */
        fun rebootLatch(state: FailureState, clock: Clock): Boolean =
            Islands.failureRebootLatch(packed(state, clock, bootCount = null, configuredCapMs = 0L, vaultCreatedWallMs = 0L))

        /** True when the device reports a boot count below the one recorded with [state], which no reboot can cause. */
        fun bootCountWentBack(state: FailureState, bootCount: Int?): Boolean {
            val stored = state.bootCount ?: return false
            return bootCount != null && bootCount < stored
        }

        /**
         * The decision's inputs in the layout that islands/src/delay.rs unpacks: the flags (the bits above, set for a full-cap wait and for
         * each optional value that is present), the failure count, the stored, created and current boot counts (0 when absent), the last
         * failure's wall and monotonic times, the elapsed time saved into the wait, the created monotonic time (0 when absent), the cap, the
         * vault's creation wall time, and the wall and monotonic clocks. The clocks are read once, here.
         */
        private fun packed(
            state: FailureState,
            clock: Clock,
            bootCount: Int?,
            configuredCapMs: Long,
            vaultCreatedWallMs: Long,
        ): LongArray {
            val flags = (if (state.fullCapWait) FULL_CAP_WAIT else 0L) or
                (if (state.bootCount != null) STORED_BOOT_PRESENT else 0L) or
                (if (state.createdElapsedMs != null) CREATED_ELAPSED_PRESENT else 0L) or
                (if (state.createdBootCount != null) CREATED_BOOT_PRESENT else 0L) or
                (if (bootCount != null) NOW_BOOT_PRESENT else 0L) or
                (if (state.rebootSeen) REBOOT_SEEN else 0L)
            return longArrayOf(
                flags,
                state.failures.toLong(),
                (state.bootCount ?: 0).toLong(),
                (state.createdBootCount ?: 0).toLong(),
                (bootCount ?: 0).toLong(),
                state.lastFailureWallMs,
                state.lastFailureElapsedMs,
                state.elapsedAtSave,
                state.createdElapsedMs ?: 0L,
                configuredCapMs,
                vaultCreatedWallMs,
                clock.wallMillis(),
                clock.elapsedMillis(),
            )
        }
    }
}
