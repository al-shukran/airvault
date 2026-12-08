# FS-655: Vault Fail-Closed Wipe

## Claims

### Scope

- P1 If any part of the vault's saved state cannot be checked, the vault never unlocks. — PART: proved for the decision over the facts; how Kotlin reads the saved state into those facts is tested. [accepted 2026-12-05]
- P2 When that happens, the vault wipes itself on the next unlock attempt, before any password is checked. — PART: the decision is proved, and the compiler refuses `unlockSoftKey` without the token; that no other stretch opens a session, and that only the failure check makes the token, are guarded by a script; the order of the steps inside `checkPasswordLocked` is tested. [accepted 2026-12-05]
- P3 Nothing a remote app, QR code, or network message sends can cause the wipe. — PART: restated as "no Lensly module outside `:vault` and `:vault-gate` declares a dependency that lets it name a vault entry point, and the one direct wipe takes a token that only an accepted password check makes". The build reads declared dependencies only (P3.1), and a text check refuses test fixtures on a main classpath (P3.1b); a build edit that neither reads is not covered. Which code feeds a password to the gate is guarded. Plain platform deletes (`File.delete`, `KeyStore.deleteEntry`) are not covered. Lumio's Reset and biometric unlock are Lumio code, not claimed. [accepted 2026-12-05]
- P4 Wrong tries wipe the vault at the user's chosen limit, and changing the phone clock or reboot count cannot prevent it. — PART: proved for the decision and the wait rule over the readings Lensly takes; a boot count set back after a restart that the saved reading does not show (#1853) is not covered; the readings themselves are the platform's. [accepted 2026-12-05]

### Our Code

- P1.1 The decision before a password erases on any fact that is not verified and never answers open. [PROVED: before_password_equals_spec_for_all_inputs, unverified_state_erases_before_password]
- P1.2 A header whose MAC check fails, a failure state with no copy that passes its MAC check, or a key file whose digest is not the saved one erases the vault on the next unlock try. [TESTED: anUnverifiableHeaderErasesBeforeAnyPasswordIsStretched, anUnverifiedFailureStateErasesBeforeAnyPasswordIsStretched, anUnverifiableKeyFileErasesBeforeAnyPasswordIsStretched] [accepted 2026-12-05]
- P1.3 `FailureStore` reads, writes, MACs and locks the saved state. [TESTED: FailureStoreTest] [accepted 2026-12-05]
- P1.4 The 9 vault and delay JNI exports pass their values unchanged, and a null or mis-sized array gives the longest wait. [PROVED: before_password_export_passes_its_arguments_unchanged, after_wrong_try_export_passes_its_arguments_unchanged, next_failures_export_passes_its_arguments_unchanged, failure_delay_for_export_passes_its_arguments_unchanged, failure_cap_export_passes_its_arguments_unchanged, failure_wait_export_passes_its_arguments_unchanged, failure_wait_export_refuses_a_null_unreadable_or_mis_sized_array, failure_remaining_export_passes_its_arguments_unchanged, failure_remaining_export_refuses_a_null_unreadable_or_mis_sized_array, failure_elapsed_export_passes_its_arguments_unchanged, failure_elapsed_export_refuses_a_null_unreadable_or_mis_sized_array, failure_reboot_latch_export_passes_its_arguments_unchanged, failure_reboot_latch_export_refuses_a_null_unreadable_or_mis_sized_array]
- P1.5 A failure-state copy with a valid MAC and an erase count of 2 or 21 does not verify; with both copies so, `load` gives the tamper count and `FailureDelay.unverified` is true. [TESTED: validMacOverAnEraseCountBelowTheRangeIsTampering, validMacOverAnEraseCountAboveTheRangeIsTampering] [accepted 2026-12-05]
- P2.1 The unlock stretch takes a `FailureChecked` token that only the failure check makes. [GUARDED: check-unlock-stretch.sh] [accepted 2026-12-05]
- P2.2 A password opens a session only from an `OpenedSlot` that holds the token. [GUARDED: check-unlock-stretch.sh] [accepted 2026-12-05]
- P2.3 An unlock try stretches no password before it erases for an unverified header, failure state or key file; a try whose key file cannot be read is not counted; each stretch sees its own try counted. [TESTED: VaultEraseOrderTest, VaultStretchTokenTest] [accepted 2026-12-05]
- P2.4 No unlock path names a raw stretch outside `unlockSoftKey`. [GUARDED: check-unlock-stretch.sh] [accepted 2026-12-05]
- P3.1 At check time the build fails if a non-test bucket declares `:vault` outside `:vault` and the gates or in a gate's api bucket, or `:vault-gate` in `:shared`, `core/*`, `chains/*`, `abi` or `tools/*`. [COMPILED: mayNotReachVaultGate]
- P3.1b `testFixtures(...)` is declared only in a configuration whose name starts with `test`, `androidTest` or `testFixtures`; the `:shared` test fixtures carry `:vault`. [GUARDED: check-chains-dependencies.sh] [accepted 2026-12-05]
- P3.2 The direct wipe (`WipeVaultPorts.erase`, `ShredPorts.erase`) takes a `PasswordAccepted` token that only an accepted password check makes. [TESTED: WipeGestureTest] [accepted 2026-12-05]
- P3.3 The callers of the vault entry points are a fixed list, none in a QR, UR or network package. [GUARDED: check-vault-entry-callers.sh] [accepted 2026-12-05]
- P4.1 After a wrong try the island answers erase exactly at the chosen count and for a count outside the range, and a saved count of at most `MAX_FAILURES` only grows. [PROVED: erases_exactly_at_the_erase_count, erase_count_outside_the_range_erases, nth_wrong_try_erases_and_no_earlier_one_does, next_failures_equals_spec_for_all_inputs, count_only_grows_and_stays_within_the_cap, never_panics_or_overflows]
- P4.2 A wall clock set back or a boot count below the saved one never shortens the wait; the time served is at most the monotonic time since the failure or, after a shown restart, saved time plus uptime. [PROVED: a_backward_wall_step_never_shortens_the_wait, a_lower_boot_count_never_shortens_the_wait, a_count_below_the_saved_one_gives_the_full_cap, a_forward_wall_jump_within_a_boot_never_serves_more_than_the_monotonic_time, a_wall_jump_across_a_reboot_never_credits_more_than_the_continued_time, a_raised_boot_count_without_a_reboot_measures_the_monotonic_time_alone]
- P4.3 A decision whose saved failure shows a restart, or whose input carries the latch, keeps the learning week closed and returns the latch set. [PROVED: a_reboot_continues_the_served_time, after_a_detected_reboot_the_learning_week_never_applies, a_latched_reboot_keeps_the_learning_week_closed, the_reboot_latch_is_never_lost, a_detected_reboot_sets_the_reboot_latch, a_latch_set_by_one_save_keeps_the_learning_week_closed_after_the_next_save]
- P4.3b A wrong try saved after a restart that the saved failure shows writes the latch, so a boot count that reads as at creation does not bring back the learning cap; a right password clears the latch. [TESTED: aWrongTrySavedInANewBootKeepsTheRebootSoACountSetBackDoesNotReopenTheLearningCap, aRightPasswordAfterALatchedRebootRestoresTheLearningCapForTheNextWrongTries] [accepted 2026-12-05]
- P4.4 The wait never exceeds the documented maximum for a configured cap of 10 s to 1 h, and the delay functions never panic. [PROVED: wait_never_exceeds_the_documented_maximum, never_panics]
- P4.5 `FailureDelay.packed` writes the 13 numbers in the order `delay::from_longs` reads. [TESTED: FailureDelayDifferentialTest] [accepted 2026-12-05]
- P4.6 With the clock moved past the longest wait before each try, the wrong try that reaches the erase count erases the vault and no earlier one does, for erase counts 3 and 5. [TESTED: theLastAllowedWrongTryErasesTheVaultAndNothingOpensIt, theLowestEraseCountErasesOnTheThirdWrongTry] [accepted 2026-12-05]
- P4.7 `FailureDelay.isBlocked` is false once the island's remaining wait is zero, and a wrong try made `MAX_CAP_MS` and 1 ms after the last one is counted, not refused for the wait. [TESTED: blocksUntilTheDelayHasRunOut, theLowestEraseCountErasesOnTheThirdWrongTry] [accepted 2026-12-05]

### Outside Facts

- O1 (P4) Android's monotonic clock and `Settings.Global.BOOT_COUNT`: they return the readings Lensly packs. [ASSUMED] [accepted 2026-12-05]
- O2 (P1, P2) The Android Keystore: it keeps and deletes keys as its API states. [ASSUMED] [accepted 2026-12-05]
- O3 (P3) Gradle's dependency model: it keeps a module that is not a dependency off the compile classpath. [ASSUMED] [accepted 2026-12-05]

## Notes

Notes explain. They are not claims, and nothing below is evidence.

- The islands. `islands/src/vault.rs`: `before_password(header_verified, key_file_verified, failures)`, `after_wrong_try(failures, wipe_after)`
  (each `PROCEED` 0 or `ERASE` 1) and `next_failures(previous)`. `islands/src/delay.rs`: `wait_ms`, `elapsed_ms`, `remaining_ms`,
  `reboot_latch`, `cap_ms` and `delay_for`, over one `Input` that Kotlin packs as a `long[]` of 13 entries (`FailureDelay.packed`,
  `delay::from_longs`). No input of `vault.rs` is a clock or a boot count.
- The 9 JNI exports of P1.4 are `beforePassword`, `afterWrongTry`, `nextFailures`, `failureWaitMs`, `failureElapsedMs`,
  `failureRemainingMs`, `failureRebootLatch`, `failureCapMs` and `failureDelayFor` in `islands/src/jni.rs`. For a null, unreadable or
  mis-sized array the wait and the remaining wait are `i64::MAX`, the served time is `i64::MIN`, and the reboot latch is set.
- P1.2 and P2.3 say what `VaultEraseOrderTest` and `VaultStretchTokenTest` see. `checkFailureStateLocked` reads the header, runs the
  delay check, reads the key file, saves the count and only then makes the `FailureChecked` token. No test tells whether the delay check
  comes before the key file is read, so no line claims that part of the order. The count that a wrong try adds is P4.1.
- P3.1 is the `gradle.projectsEvaluated` check of the root `build.gradle.kts` (the FS-655 block), stated as what it reads. Check time is
  the moment that callback runs: after every project is evaluated, and before any callback that a module's own build file registers
  for the same event. A non-test bucket is one whose name does not start with `test` or `androidTest`. The check reads the project
  dependencies each such bucket declares itself at check time. It does not read what a bucket takes from a bucket it extends, it does
  not follow edges, and it skips a module's plain edge to itself. The two gates are `:vault-gate` and `:lumio-gate`. A dependency added
  after check time is not read: in a judge run (2026-12-05) a `gradle.projectsEvaluated` callback in `app/build.gradle.kts` added
  `:vault` to `implementation`, the build passed, and `:app` main code compiled against `Vault` and `wipeVault`. So no line claims
  that main code cannot name `Vault`, `wipeVault` or `VaultKeystore` after a build edit; with the dependencies declared today it cannot
  (it does not compile).
- Scope P2 is the owner's text of 2026-12-05, narrowed: a judge run showed that a password stretched by `deriveSoftKey`, which takes no token,
  can feed `openSessionLocked` through `OpenGate.KeyOnly` and compiles; only `check-unlock-stretch.sh` refuses it. The owner accepted the
  narrowed text on 2026-12-05 (question tool). P2.1 is also run by `VaultEraseTest` and `VaultRollbackTest`.
- P3.1 covers main code only: the build check skips test source sets, and the `:app` tests name `wipeVault` (`ReviewHistoryTest`).
- P4.1 and P4.4 carry the premises their harnesses assume: a saved count of at most `MAX_FAILURES`, and a configured cap of 10 s to 1 h.
  The cap range comes from Kotlin's `require` in `FailureDelay` and `FailureStore.recordLimits`; no line above claims it.
- P4.2: a wall clock set forward can shorten the remaining wait. After an earlier change back it takes away the extra wait that change added,
  and inside a proven learning week it can bring back the 10 s learning cap. The bound on the time served holds for both directions.
- P4.3 and P4.3b: a restart that the saved failure shows is a monotonic reading below the saved failure time plus the time served. P4.3 is
  about one decision, whatever the rest of its input. That a save writes the latch its decision returned is Kotlin, which no harness reads.
  P4.3b tests it for a wrong try (`FailureStore.recordFailure` and `stamped`). No test fails when the lockout save (`lockAsTampered`)
  drops the latch, or when `stamped` keeps a set latch and sets none itself, so no line claims those two. `FailureStore.recordSuccess`
  clears the latch after a right password, and the learning week can then be open again.
- Bite checks: recorded in the text this document held before the claims rewrite (git history) and in the PRs that added each harness.
  A `<` to `<=` change in `after_wrong_try` or in the tamper test of `before_password` fails its harness; each delay harness fails
  on a copy of `delay.rs` with its rule broken. `cd islands && cargo kani --exact --harness <module>::proofs::<name>` runs one.
- Out of scope: Lumio code is not claimed here (Reset Lumio and `:lumio-gate`, the debug demo seed, the key-only unlock
  `unlockWithVaultKey`). Plain platform deletes (`File.delete`, `KeyStore.deleteEntry`) from `:shared` code are not covered.
  How far the clock readings are from the true time is the platform's. A boot count set back after a restart that the saved failure
  does not show can reopen the learning-week cap (#1853); the wipe limit still bounds the tries.
- P1.5, P4.6 and P4.7 are the Kotlin steps between the island's answers and the vault. P1.5: `FailureStore.parse` refuses a copy whose erase
  count is outside `MIN_WIPE_AFTER` to `MAX_WIPE_AFTER`, so Kotlin never hands the island such a count from a saved copy; the island's own
  answer for one is part of P4.1. P4.6: `Vault.wrongTry` calls `eraseLocked` when `FailureDelay.erases` is true. P4.7: `FailureDelay.isBlocked`
  is the island's remaining wait above zero, and `FailureStore.checkDelay` and `Vault.checkFailureStateLocked` refuse the try on it. Bites
  (2026-12-05): without the range test in `parse`, both P1.5 tests fail; without the `eraseLocked` call, or with `isBlocked` as `>= 0`,
  or with `checkDelay` always blocked, the named `VaultEraseTest` tests fail, and `blocksUntilTheDelayHasRunOut` fails on `>= 0`.
- No Lean file copies vault or delay code, so this document has no copy line.
- #2231 (PR #2900): an erase the vault starts first saves the failure count as the erase count plus one (`FailureStore.recordEraseOwed`),
  and a count above the erase count erases before any password or key is tried (`FailureDelay.eraseOwed`, read in
  `Vault.checkFailureStateLocked` and `Vault.unlockWithVaultKey`): `aWrongLastTryKilledAfterItsOwedCountErasesFirstAfterARestart`,
  `aBiometricUnlockOnAnOwedCountErases`. A count at the erase count gets one verdict, as after a try cut short:
  `aRightLastTryCutShortByACrashOpensAfterARestart`, `aBiometricUnlockAfterACrashOnTheRightLastTryOpens`. When every write fails right after
  the last allowed try is counted, a restart gives that one verdict and the next restart erases first, so at most one verdict follows the
  last allowed try: `withEveryWriteFailingARestartGivesOneMoreVerdictOnly`. No claim line covers this.
