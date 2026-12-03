# FS-655: Vault Fail-Closed Wipe

## FS-655-UNLOCK Wipe Decision at Unlock

### Purpose

The vault never unlocks on saved state that cannot be checked. When that happens, it wipes itself on the next unlock attempt, before
any password is checked. A wrong try wipes it at the owner's chosen limit, and a changed clock or reboot count cannot stop that. It
covers #655 properties 1, 2 and 4 for the decision, and the clock and boot-count rules of the failure delay (threats 4 to 9 of
`FailureDelay.kt`), which decide whether a try is refused and how long it waits. Property 3 is compiled for `:shared`, `core/*`,
`chains/*`, `abi`, `:app` and `:lumio`, which cannot name the vault (see Verification Method). `:app` reaches the vault only through the
public calls of `:vault-gate`, and `:lumio` through those and Lumio's `:lumio-gate`, whose Reset wipes without a password and which only
`:lumio` may depend on. Which code feeds those calls a password is guarded, not proved. The order of the
steps inside the failure check is tested, not proved. The unlock stretch takes a token only the failure check makes (type-enforced).
A text guard, the primary guarantee being the token, checks that no unlock path names a raw stretch outside `unlockSoftKey`, and that
every Vault function that takes a password checks it first (a static guard, not proved). A key-only unlock (`unlockWithVaultKey`) is not
covered (see Verification Method and Out of Scope).

For the wait, a wall-clock change or a boot count below the saved one never shortens the wait (DLY-3, DLY-6). A boot count set back after a restart is the known limitation under Out of Scope.

### State

- The wipe island is three pure, stateless, deterministic functions in `islands/src/vault.rs`:
  - `before_password(header_verified, key_file_verified, failures) -> PROCEED | ERASE`, where `PROCEED` is 0 and `ERASE` is 1;
  - `after_wrong_try(failures, wipe_after) -> PROCEED | ERASE`;
  - `next_failures(previous) -> count`.
- Inputs: two booleans, which say whether the saved header and the key file verify; `failures`, the saved count; `wipe_after`, the
  owner's erase count; and `previous`, the saved count before one more try. All are treated as mathematical integers.
- No input of the wipe island is a clock, a boot count, or any other value from outside the vault. This is the structural part of
  property 4: a clock or boot change cannot change an answer of these three functions.
- The delay island is five pure, stateless, deterministic functions in `islands/src/delay.rs`: `wait_ms`, `elapsed_ms` and
  `remaining_ms` (the wait, the served time and the wait still to run), `cap_ms` and `delay_for` (the cap in force and the delay after
  some failures). They take one `Input`: the saved failure state, the vault's creation wall time, the configured cap, and the two clock
  readings and the boot count now. Kotlin packs it as 13 integers (see Assumptions). No function holds state or loops.
- Every sum and difference of times in `delay.rs` saturates, so no input wraps or panics. A saturated value is never read as a shorter
  wait (DLY-3, DLY-6).
- Constants: `TAMPER_FAILURES` is 64 (`FailureStore.TAMPER_FAILURES`), the cap on the count is 1,000,000, and the erase count runs from
  3 to 20 (`FailureDelay.MIN_WIPE_AFTER` and `MAX_WIPE_AFTER`). `FailureWipeIslandTest` pins the Kotlin constants to these values. The
  delay constants are `BASE_DELAY_MS` 10,000, `LEARNING_PERIOD_MS` 7 days, `LEARNING_CAP_MS` 10,000, `MIN_CAP_MS` 10,000 and
  `MAX_CAP_MS` 3,600,000, which `FailureDelayDecisionTest` pins to the same values.

### Preconditions

- `before_password` and `after_wrong_try` are total: every `bool` pair with every `u32`, and every pair of `u32`.
- `next_failures` is total. Its monotone and cap claims (INV-1, INV-2) need `previous ≤ 1,000,000`, which every saved count meets:
  `initialize` writes 0, `recordFailure` caps the count at 1,000,000, and `recordSuccess` writes 0. A tamper lock is the tamper count or
  the largest count of a verified copy.
- `wait_ms`, `elapsed_ms`, `remaining_ms`, `cap_ms` and `delay_for` are total over every `Input` and every `i64`, with no premise. The
  one premise is the cap of DLY-7, `MIN_CAP_MS ≤ configured ≤ MAX_CAP_MS`, which the constructor of `FailureDelay` checks.

#### Guaranteed by Callers, Not Relied on by the Proof

- The counts are `Int`s read from MAC-checked copies, and JNI maps them to `u32`. Negative counts cannot be saved. A negative `Int` maps
  above every bound, so the answers erase.
- The facts come from `Vault.verifiedHeader()` and `verifiedKeyFile(...)`. The header is read first, because the delay check needs it.
- `FailureDelay` reads the two clocks and `Settings.Global.BOOT_COUNT` once per decision, and packs them with the saved state. An absent
  value is passed with its flag clear. A malformed array is refused in the direction that lengthens the wait (see Assumptions).

### Postconditions

- POST-1 (property 1 and 2): if `header_verified` or `key_file_verified` is false, `before_password` returns `ERASE`.
- POST-2 (property 2): if `failures ≥ 64`, `before_password` returns `ERASE`.
- POST-3 (property 4): with `3 ≤ wipe_after ≤ 20`, `after_wrong_try` returns `ERASE` exactly when `failures ≥ wipe_after`.
- POST-4 (property 4): with `wipe_after` outside 3 to 20, `after_wrong_try` returns `ERASE`.
- POST-5 (property 4): from no failures, each try counted by `next_failures` gives `ERASE` on the try whose count is `wipe_after`, and on no
  earlier try.
- POST-6: `next_failures(p) = min(p + 1, 1,000,000)` for every `p`, which is the separately written spec of the harness.
- POST-7: every answer is `PROCEED` or `ERASE`, and no input panics.
- DLY-1 (threat 4): after a reboot, which the monotonic reading below the saved time shows, the served time is the saved served time plus
  the time since this boot, when the saved count is readable.
- DLY-2 (threat 5): without a reboot, the served time never exceeds the monotonic time since the failure, whatever the wall clock reads.
- DLY-3 (threat 6): a backward wall-clock step never shortens the remaining wait, whatever the other inputs are.
- DLY-4 (threat 7): after a reboot, the served time never exceeds the saved served time plus the time since this boot, whatever the wall
  clock reads, with or without a saved count.
- DLY-5 (threat 8): a count raised above the saved one without a reboot gives a served time equal to the monotonic time since the failure,
  whatever the wall clock reads. The same rule closes the learning week when the count differs from the one recorded at creation.
- DLY-6 (threat 9): a count below the saved one gives the full cap, and a count lowered below the saved one never shortens the remaining
  wait. The learning week never runs after such a count. With zero failures, a count below the saved one still gives the full cap. This is intended: the lock that such a count triggers in `FailureStore` also restarts the full cap.
- DLY-7: the wait is at most the documented maximum, `MAX_CAP_MS`, for every configured cap the constructor admits.
- DLY-8: no input panics, and no sum, difference or shift overflows, for every `Input`.
- DLY-9 (threat 16, issues #1853 and #1996): after a reboot that the saved failure shows, or that an earlier save latched, the learning week never applies until a right password clears the latch, whatever the boot count reads, so a boot count set back to its creation value cannot shorten the wait. A save writes the latch. A right password clears it with the failure count, and a new record starts without it.

### Invariants

Each invariant holds for every input that its premise allows.

- INV-1 (property 4): the count only grows. For `p ≤ 1,000,000`, `next_failures(p) ≥ p`, and `next_failures(p) > p` below the cap.
- INV-2 (property 4): the count never exceeds 1,000,000 for `p ≤ 1,000,000`.
- INV-3: no intermediate value overflows. The count is saturating, and every product or sum is bounded by the cap.
- INV-4: the answers of the wipe island depend on the facts, the counts and the erase count only. No clock or boot count is an input to
  `vault.rs`, so none can move them.
- INV-5 (property 4, the count under a clock or boot change): the delay answers are a wait or a served time, with no count in their
  signatures, so the delay never changes the stored count. The count is changed only by `next_failures` (INV-1, INV-2) and by the lock
  in `FailureStore`, which is tested and not proved.

### Verification Criteria

- Every POST and every DLY has a Kani harness that reports VERIFIED, and so does every INV except INV-4 and INV-5, which hold by the
  signatures. The only `kani::assume` calls are the case premises of POST-3, POST-4 and POST-5, the case premises of DLY-2 to DLY-6 (a
  restart, no restart, a backward step, a count below the saved one, a count above it), the case premise of DLY-9 (a reboot that the saved
  failure shows, or a latched one), the cap premise of DLY-7, and the cap premise of INV-1 and INV-2.
- A mutation of the comparison in `after_wrong_try` (`<` to `<=`) or in the tamper test of `before_password` (`<` to `<=`) makes its
  harness FAIL. For the delay, each harness was checked against a copy of `delay.rs` with its rule broken (a backward step that adds to
  the served time, a count below the saved one that keeps the normal wait, a shift by 64 or more, and so on); each such copy FAILS the
  harness for that rule.
- pr-ok fails if any harness fails: the `kani` step of `scripts/ci/run-step.sh` runs `cargo kani` when `islands/` changes.

### Verification Method

- Kani bit-precise bounded model checking. The island's functions have no loops, except the POST-5 harness, which has one loop bounded by
  `#[kani::unwind(21)]`, which covers the largest erase count of 20.
- Command: `cd islands && cargo kani`. CI: the `kani` step, which runs when `islands/` changes.
- Supporting evidence, which is not proof: `FailureWipeIslandTest` (the constants, the boundaries and the mapping of the answers),
  `FailureDelayTest`, `FailureDelayDecisionTest` (the two cases the island fixed, at the Kotlin boundary), `FailureDelayDifferentialTest`
  (2,000 seeded cases of the island against a Kotlin reference written from the threat model), `FailureStoreTest`, `EraseRuleTest`,
  `VaultEraseTest`, `VaultWipeRecoveryTest` and `VaultIoFailureTest`.
- Type enforcement: the unlock stretch (`Vault.unlockSoftKey`) takes a `FailureChecked` token or a `FailureCheck.Refused` outcome. The
  token's constructor is private to `FailureChecked`, so its factory `FailureChecked.count`, which saves the count, is the only way to make
  one, and only `Vault.checkFailureStateLocked` calls it, after the count is saved. A password stretch through `unlockSoftKey` before the
  check does not compile. A session opens only through a sealed `OpenGate`: a password only from an `OpenedSlot`, which takes the token, so
  no session opens on a password before the count is saved (compiled).
- Static guard, a text check: `scripts/ci/check-unlock-stretch.sh` reads the tokens of `Vault.kt` and checks five rules. (a) A name that
  reaches a password stretch (`deriveSoftKey`, `deriveStoredKey`, `opensSlot`, `calibrateKdf`, `KdfCalibration`, `argon2*`, the PBKDF2 and
  scrypt names, and reflection) is named only inside a Vault function on its allowed list, each with a reason; `unlockSoftKey` names only
  `deriveSoftKey`. (b) Every `unlockSoftKey` takes `FailureChecked` or `FailureCheck.Refused` first. (c) `FailureChecked` is built by one
  factory, `count`, which only `checkFailureStateLocked` calls. (d) The declarations reached from `checkPasswordLocked`, by any name they
  contain, stop at `unlockSoftKey` and reach no allowed non-unlock function. A refused try's spend also goes through `unlockSoftKey`, on
  a fixed input, so the guard needs no exception. (e) `OpenGate.KeyOnly`, the gate of a session opened from a vault key with no password,
  is constructed exactly once, inside `unlockWithVaultKey`, and no string template names it. Supporting evidence, which is not proof:
  `VaultEraseOrderTest` (zero password stretches on each
  unverifiable state) and `VaultStretchTokenTest` (each stretch sees its own try already counted).
- Guards, which are checks and not proof: `scripts/ci/check-vault-entry-callers.sh` with its self-test cases in
  `scripts/ci/selftest-guards.sh` (the callers of the entry points).

### Traceability

| Item | Harness | Code |
| :--- | :--- | :--- |
| POST-1 | `before_password_equals_spec_for_all_inputs`, `unverified_state_erases_before_password` | `islands/src/vault.rs` |
| POST-2 | `before_password_equals_spec_for_all_inputs`, `unverified_state_erases_before_password` | `islands/src/vault.rs` |
| POST-3 | `erases_exactly_at_the_erase_count` | `islands/src/vault.rs` |
| POST-4 | `erase_count_outside_the_range_erases` | `islands/src/vault.rs` |
| POST-5 | `nth_wrong_try_erases_and_no_earlier_one_does` | `islands/src/vault.rs` |
| POST-6 | `next_failures_equals_spec_for_all_inputs` | `islands/src/vault.rs` |
| POST-7, INV-3 | `never_panics_or_overflows` | `islands/src/vault.rs` |
| INV-1, INV-2 | `count_only_grows_and_stays_within_the_cap` | `islands/src/vault.rs` |
| INV-4 | the signatures: no clock or boot count is an input | `islands/src/vault.rs` |
| INV-5 | the signatures: no count in the delay answers, and INV-1 and INV-2 for the count | `islands/src/delay.rs` |
| DLY-1 (threat 4) | `a_reboot_continues_the_served_time` | `islands/src/delay.rs` |
| DLY-2 (threat 5) | `a_forward_wall_jump_within_a_boot_never_serves_more_than_the_monotonic_time` | `islands/src/delay.rs` |
| DLY-3 (threat 6) | `a_backward_wall_step_never_shortens_the_wait` | `islands/src/delay.rs` |
| DLY-4 (threat 7) | `a_wall_jump_across_a_reboot_never_credits_more_than_the_continued_time` | `islands/src/delay.rs` |
| DLY-5 (threat 8) | `a_raised_boot_count_without_a_reboot_measures_the_monotonic_time_alone` | `islands/src/delay.rs` |
| DLY-6 (threat 9) | `a_count_below_the_saved_one_gives_the_full_cap`, `a_lower_boot_count_never_shortens_the_wait` | `islands/src/delay.rs` |
| DLY-7 | `wait_never_exceeds_the_documented_maximum` | `islands/src/delay.rs` |
| DLY-8 | `never_panics` | `islands/src/delay.rs` |
| DLY-9 (threat 16, #1853) | `after_a_detected_reboot_the_learning_week_never_applies` | `islands/src/delay.rs` |
| Property 3 for `:shared`, `core/*`, `chains/*`, `abi`, `:app` and `:lumio` (compiled, and the edges build-checked) | `Vault`, `wipeVault`, `FailureStore`, `FailureDelay` and `BiometricUnlock` are declared in the `:vault` module, and so are the vault's Keystore owner `VaultKeystore`, its backend `AndroidKeystoreBackend` and `VaultKeys`, the only interface with `deleteAll` and the other calls that delete or replace a vault key (the Delay State MAC deletes and the hardware, slot, header and biometric keys). The `KeystoreBackend` that `:shared` storage holds has only the wallet folder and pending photo key calls, and the registry's `RegistryKeys` (implemented for `:app` by `AndroidRegistryKeys` in `:vault-gate`) reaches no vault key. None of these modules has `:vault` on the compile classpath of its main code (`:vault` depends on `:shared`, not the other way; `:app` depends on `:vault-gate`, and `:lumio` on `:vault-gate` and `:lumio-gate`, which both keep `:vault` as `implementation`; `VaultGate.vault` is `internal`, and an app holds Biometric Unlock as `GateBiometric`, whose seal and unlock are `internal`). A source file there that names one, or calls `deleteAll` on a `KeystoreBackend` or `RegistryKeys`, fails to compile with "Unresolved reference". `./gradlew :shared:dependencies --configuration debugCompileClasspath`, `./gradlew :app:dependencies --configuration debugCompileClasspath` and `./gradlew :lumio:dependencies --configuration debugCompileClasspath` (and the release and benchmark classpaths) list no `project ':vault'`. The root `build.gradle.kts` (the FS-655 block, run by `./gradlew help`) fails the build on a non-test edge to `:vault` from any module but `:vault-gate` and `:lumio-gate`, on a non-test edge to `:lumio-gate` from any module but `:lumio`, on an `api` or `compileOnlyApi` edge from `:vault-gate` or `:lumio-gate` to `:vault`, and on a non-test edge to `:vault-gate` from `:shared`, `core/*`, `chains/*`, `abi` or `:tools:*` | `vault/build.gradle.kts`, `vault-gate/build.gradle.kts`, `lumio-gate/build.gradle.kts`, `shared/build.gradle.kts`, `app/build.gradle.kts` and `lumio/build.gradle.kts` (`:vault` only in test configurations) and the root `build.gradle.kts` |
| The public calls of `:vault-gate` that can wipe (reviewed, not proved; a change to this list is a review under FS-655) | The one direct wipe is `WipeVaultPorts.erase`, which wipes only after its own `checkPassword` accepted the App Password, once per accepted check (`WipeGestureTest.aWipeWithoutAnAcceptedAppPasswordErasesNothing`). The calls that check a password (`checkAppPassword`, `VaultGate.saveFailureLimits`, the unlock of `hiddenArea` and `GalleryGate`) erase on the owner's last allowed wrong try (property 4). Any call that reaches the vault, `finishPendingWipe` of the gate and `VaultGate.setDuress` among them, can trigger the vault's own erase of a state it cannot verify (POST-1, POST-2, and the fail-closed cases of `Vault.kt`, such as a half-made decoy whose undo failed). No other public call wipes: `VaultGate` exposes no wipe, and `VaultGate.vault` is `internal`. `AndroidRegistryKeys` implements `RegistryKeys` only (registry floor keys and revocation markers, which erasing the vault leaves), so no cast reaches a vault key through it | `vault-gate/src/main/java/app/lensly/` |
| The public calls of `:lumio-gate` (reviewed, not proved; a change to this list is a review under FS-655) | `LumioGate.reset` wipes the vault with no password: it is Reset Lumio, which the owner confirms on its screen (`LumioResetTest`). Only `:lumio` may depend on `:lumio-gate` (build-checked), so `:app` cannot name it. `LumioGate.gate` is the `VaultGate` above. The debug source set adds `DebugDemoVault`, which creates and unlocks the emulator's demo vault and never wipes | `lumio-gate/src/` |
| The callers of the vault entry points, a second net (guarded, not proved) | `scripts/ci/check-vault-entry-callers.sh`, its self-test cases, and the allowlist `scripts/ci/vault-entry-callers.txt` | `vault/src/main/java/app/lensly/core/vault/Vault.kt` and the listed callers |
| Order of the checks (guarded, not proved) | `VaultEraseOrderTest` | `vault/src/main/java/app/lensly/core/vault/Vault.kt` (`checkPasswordLocked`) |
| Order of the checks before an unlock stretch and before a session (type-enforced) | `FailureChecked` token: `unlockSoftKey` takes it, only `checkFailureStateLocked` makes it, and `OpenGate.Password` takes an `OpenedSlot` that holds it. Tests: `VaultEraseOrderTest`, `VaultStretchTokenTest` | `vault/src/main/java/app/lensly/core/vault/Vault.kt` (`checkFailureStateLocked`, `unlockSoftKey`, `openSessionLocked`) |
| No unlock path names a raw stretch outside `unlockSoftKey`, and only `unlockWithVaultKey` builds the key-only gate (text-based static guard, rules a to e) | `scripts/ci/check-unlock-stretch.sh` and its self-test cases in `scripts/ci/selftest-guards.sh` | `vault/src/main/java/app/lensly/core/vault/Vault.kt` (`checkPasswordLocked` and the functions it reaches, `unlockWithVaultKey`) |

### Assumptions

- JNI passes the values unchanged and maps a Kotlin `Boolean` to a `jboolean` (`core/islands/src/main/kotlin/app/airvault/core/islands/Islands.kt`,
  `islands/src/jni.rs`).
- The delay decision arrives as one `long[]` of 13 entries, in the order that `FailureDelay.packed` writes and `delay::from_longs`
  reads: the flags (bit 0 a full-cap wait, bit 1 a saved boot count, bit 2 a created monotonic time, bit 3 a created boot count, bit 4 a
  boot count now), the failure count, the saved, created and current boot counts, the last failure's wall and monotonic times, the elapsed
  time saved into the wait, the created monotonic time, the configured cap, the vault's creation wall time, and the wall and monotonic
  clocks now. An absent value is 0 with its flag clear. The differential test checks the layout through JNI. A null or mis-sized array
  is refused as `Long.MAX_VALUE` for the wait and the remaining wait, and as `Long.MIN_VALUE` for the served time, so it never shortens
  a wait.
- Kotlin computes the facts and the counts from the MAC-checked failure state and the header and key file reads (`FailureDelay.kt`,
  `FailureStore.kt`, `Vault.kt`). Those reads are tested, not proved.
- The steps that check the saved state run in this order: the header, then the delay check, then the key file, then the count is saved
  (`Vault.checkFailureStateLocked`). Only that step makes the `FailureChecked` token, and the unlock stretch takes it, so an unlock derives
  the password only after the count is saved, and a password opens a session only from an `OpenedSlot` that holds the token
  (`OpenGate.Password`). The compiler enforces the token and the gate. The order of the steps inside `Vault.checkPasswordLocked`
  is not proved; `VaultEraseOrderTest` tests it (see Out of Scope).

### Trusted Base

The [shared trusted base](README.md#trusted-base-shared-by-every-proof) applies. This specification adds eight entries of its own:

- Gradle's dependency model, which keeps `:vault` off the compile classpath of `:shared`, `core/*`, `chains/*`, `abi`, `:app` and `:lumio`
  (property 3 for those modules), and the edge check in the root `build.gradle.kts` that fails the build on an edge that would reach `:vault`,
  `:vault-gate` or `:lumio-gate` from them, and the code of `:vault-gate` and `:lumio-gate`, the only main code that the apps reach the vault
  through;
- the Kotlin mapping of the answers to `FailureDelay.unverified`, `erases` and `erasesBeforePassword` (tested, not proved);
- the Kotlin computation of the facts and the counts from the stored copies (tested, not proved);
- the steps of `Vault.checkFailureStateLocked` that run before the count is saved (tested, not proved). The token itself is enforced by the
  compiler.
- the static guard `scripts/ci/check-unlock-stretch.sh`, which reads names in `Vault.kt` (tested by its self-test cases, not proved).
- the callers of the vault entry points and of the failure store (guarded by a static check, not proved).
- the reading of the clocks and of `Settings.Global.BOOT_COUNT`, and their packing into the `long[]` (`FailureDelay.packed`, tested by
  `FailureDelayDifferentialTest`, not proved).
- the saved failure state's own fields, which `FailureStore` reads and writes (tested, not proved).

### Out of Scope

- Property 3 (nothing a remote app, QR code or network message sends can cause the wipe) is compiled only for the modules that cannot
  name a vault entry point: `:shared`, `core/*`, `chains/*`, `abi`, `:app` and `:lumio`. The apps can still call the password-taking calls
  of `:vault-gate`, and a wrong password counts as a wrong try, so which code feeds them a password is guarded, not proved. `:lumio` can
  also call `LumioGate.reset`, which wipes with no password; that only the Reset Lumio screen calls it, after the owner confirms, is
  reviewed, not proved. Code in `:shared` can still delete the vault's files or Keystore keys with plain platform calls (`File.delete`,
  `KeyStore.deleteEntry`), which no classpath stops; it cannot name `VaultKeystore` or a vault-wide Keystore delete. Through the
  `KeystoreBackend` the vault hands its storage, `:shared` code can delete one wallet folder key or the pending photo key, as the
  storage itself does when it shreds a wallet or discards the pending pair. The island takes no
  remote input, but the source of each input is Kotlin code that this proof does not cover. `scripts/ci/check-vault-entry-callers.sh`
  fails on a new caller of the vault entry points or the failure store, on a listed caller that is an exported component, and on a
  listed caller in a QR, UR or network package. It checks the callers, not how the inputs reach them. **Debug caller:**
  `lumio/src/debug/java/app/lumio/DebugDemoSeed.kt` is listed as a debug-only caller. Only the shell starts the seed: `DebugDemoActivity`
  is exported only behind `android.permission.DUMP`, which the shell holds and no app can, and the launcher never reads the seed's extras.
  On a phone, `debugEmulatorVault` refuses before any vault call, so the path does nothing there. The seed reaches the vault through
  `lumio-gate/src/debug/java/app/lumio/gate/DebugDemoVault.kt`, which creates and unlocks only and is listed as a debug-only caller too.
- A key-only unlock is not guarded. `unlockWithVaultKey` (Lumio's biometric unlock) takes a vault key, not a password, and does not call
  `checkPasswordLocked`. It counts no try, by design, since the biometric lockout limits those tries (see its doc comment). Rule (e)
  checks only that `OpenGate.KeyOnly` is built once, inside `unlockWithVaultKey`, so a second key-only gate is rejected. What that function
  does with the key is not checked here. A new password function that opens a session must still hold an `OpenedSlot`, which takes the
  `FailureChecked` token, so the count is saved first; whether it also reaches `checkPasswordLocked` is no longer checked by any guard.
- The static guard is a text check, and the token is the primary guarantee. It reads names and brace structure, not types. It sees a
  stretch only under a name it lists, so a new KDF primitive, a stretch defined in another file, or a name that is not in its list is not
  seen until the list grows. Reflection is listed by name only. It ignores comments and plain string text, and it reads the code of string
  templates. The allowed list names the new-password stretches (`deriveStoredKey`, `opensSlot`, `calibrateKdf`, and the creation, rekey and
  duress functions); they take no token and are not reached from the unlock path, which rule (d) checks. `VaultEraseOrderTest` tests the
  zero-stretch cases. The example
  `VaultEraseTest.aRestoredOlderPairErasesTheVaultAtTheNextAttemptEvenWithTheRightPassword` is a test too.
- The biometric unlock (`unlockWithVaultKey`) erases a key file whose two slots both name the vault key, as `VaultSlotBindingTest.aKeyFileThatNamesTheVaultKeyTwiceErasesOnTheBiometricPath` tests. It cannot see the narrower shape the password path catches, two slots that share one software blob with different tags, because it has no soft key.
- A reboot that the saved failure shows closes the learning week (DLY-9). A reboot is shown only when the monotonic reading after it is below the reading saved with the last failure. After a reboot whose reading has already passed the saved one, a boot count set back to the saved value (possible from adb shell) is read as current, so the learning-week cap can apply again. The wipe limit still bounds the number of tries.
  The boot-count rule (DLY-6) compares the current count only with the count saved with the last failure, so it proves only a count below the saved one. Tracked in #1853.
- The clock readings are one pair per decision, read by Kotlin. The proof says nothing about how far they are from the true time, and it
  relies on the monotonic reading to bound the served time (DLY-2, DLY-4).
- The stored state, its MAC, its copies and its locks in `FailureStore` (including `lockAsTampered`) are tested, not proved.

### Status

Proved: POST-1 to POST-7 and INV-1 to INV-3 for the wipe decision, and DLY-1 to DLY-9 for the failure delay, with INV-4 and INV-5 holding by
the signatures. For #655, properties 1, 2 and 4 are proved for the decision, including the clock and boot-count rules at the level of the
decision. Two defects found while proving them are fixed by the delay island: a wall clock set far into the past wrapped the served-time
arithmetic, and a boot count below the saved one did not restore the full cap at the decision (issue #1849). The claim proved for the failure delay is exactly this: a wall-clock change or a boot count below the saved one never shortens the wait. Issue #1853 is partly fixed: a restart that the saved failure shows keeps the learning week closed (DLY-9), and a restart that it does not show stays under Out of Scope. Property 3 is compiled for `:shared`, `core/*`, `chains/*`, `abi`, `:app` and `:lumio`, with Reset Lumio (`:lumio-gate`, reachable only from `:lumio`) reviewed and the debug caller under Out of Scope. The unlock stretch takes the `FailureChecked` token, which only the failure check makes, and a password opens a session only through an `OpenedSlot` that holds it (type-enforced). A text guard (`scripts/ci/check-unlock-stretch.sh`, limits under Out of Scope) checks that no unlock path names a raw stretch outside `unlockSoftKey`, and that only `unlockWithVaultKey` builds the key-only gate. The order of the steps before the unlock stretch is type-enforced; the order of the steps inside the failure check is guarded by `VaultEraseOrderTest` and `VaultStretchTokenTest`, not proved. A key-only unlock is not covered (Out of Scope). The in-memory lock case (a lock whose save fails, then a restart) is tested, no defect.
