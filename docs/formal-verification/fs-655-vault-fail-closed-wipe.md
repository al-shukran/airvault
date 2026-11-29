# FS-655: Vault Fail-Closed Wipe

## FS-655-UNLOCK Wipe Decision at Unlock

### Purpose

The vault never unlocks on saved state that cannot be checked. When that happens, it wipes itself on the next unlock attempt, before
any password is checked. A wrong try wipes it at the owner's chosen limit, and a changed clock or reboot count cannot stop that. It
covers #655 properties 1, 2 and 4 for the decision. Property 3 is guarded, not proved. The unlock stretch takes a token only the failure
check makes (type-enforced). A text guard, the primary guarantee being the token, checks that no unlock path names a raw stretch outside
`unlockSoftKey`, and that every Vault function that takes a password checks it first (a static guard, not proved). A key-only unlock
(`unlockWithVaultKey`) is not covered (see Out of Scope).

### State

- The island is three pure, stateless, deterministic functions in `islands/src/vault.rs`:
  - `before_password(header_verified, key_file_verified, failures) -> PROCEED | ERASE`, where `PROCEED` is 0 and `ERASE` is 1;
  - `after_wrong_try(failures, wipe_after) -> PROCEED | ERASE`;
  - `next_failures(previous) -> count`.
- Inputs: two booleans, which say whether the saved header and the key file verify; `failures`, the saved count; `wipe_after`, the
  owner's erase count; and `previous`, the saved count before one more try. All are treated as mathematical integers.
- No input is a clock, a boot count, or any other value from outside the vault. This is the structural part of property 4: a clock or
  boot change cannot change an answer.
- Constants: `TAMPER_FAILURES` is 64 (`FailureStore.TAMPER_FAILURES`), the cap on the count is 1,000,000, and the erase count runs from
  3 to 20 (`FailureDelay.MIN_WIPE_AFTER` and `MAX_WIPE_AFTER`). `FailureWipeIslandTest` pins the Kotlin constants to these values.

### Preconditions

- `before_password` and `after_wrong_try` are total: every `bool` pair with every `u32`, and every pair of `u32`.
- `next_failures` is total. Its monotone and cap claims (INV-1, INV-2) need `previous ≤ 1,000,000`, which every saved count meets:
  `initialize` writes 0, `recordFailure` caps the count at 1,000,000, and `recordSuccess` writes 0. A tamper lock is the tamper count or
  the largest count of a verified copy.

#### Guaranteed by Callers, Not Relied on by the Proof

- The counts are `Int`s read from MAC-checked copies, and JNI maps them to `u32`. Negative counts cannot be saved. A negative `Int` maps
  above every bound, so the answers erase.
- The facts come from `Vault.verifiedHeader()` and `verifiedKeyFile(...)`. The header is read first, because the delay check needs it.

### Postconditions

- POST-1 (property 1 and 2): if `header_verified` or `key_file_verified` is false, `before_password` returns `ERASE`.
- POST-2 (property 2): if `failures ≥ 64`, `before_password` returns `ERASE`.
- POST-3 (property 4): with `3 ≤ wipe_after ≤ 20`, `after_wrong_try` returns `ERASE` exactly when `failures ≥ wipe_after`.
- POST-4 (property 4): with `wipe_after` outside 3 to 20, `after_wrong_try` returns `ERASE`.
- POST-5 (property 4): from no failures, each try counted by `next_failures` gives `ERASE` on the try whose count is `wipe_after`, and on no
  earlier try.
- POST-6: `next_failures(p) = min(p + 1, 1,000,000)` for every `p`, which is the separately written spec of the harness.
- POST-7: every answer is `PROCEED` or `ERASE`, and no input panics.

### Invariants

Each invariant holds for every input that its premise allows.

- INV-1 (property 4): the count only grows. For `p ≤ 1,000,000`, `next_failures(p) ≥ p`, and `next_failures(p) > p` below the cap.
- INV-2 (property 4): the count never exceeds 1,000,000 for `p ≤ 1,000,000`.
- INV-3: no intermediate value overflows. The count is saturating, and every product or sum is bounded by the cap.
- INV-4: the answers depend on the facts, the counts and the erase count only. No clock or boot count is an input, so none can move them.

### Verification Criteria

- Every POST, and every INV except INV-4, has a Kani harness that reports VERIFIED. The only `kani::assume` calls are the case premises of POST-3, POST-4
  and POST-5, and the cap premise of INV-1 and INV-2.
- A mutation of the comparison in `after_wrong_try` (`<` to `<=`) or in the tamper test of `before_password` (`<` to `<=`) makes its
  harness FAIL.
- pr-ok fails if any harness fails: the `kani` step of `scripts/ci/run-step.sh` runs `cargo kani` when `islands/` changes.

### Verification Method

- Kani bit-precise bounded model checking. The island's functions have no loops. The POST-5 harness has one loop, bounded by
  `#[kani::unwind(21)]`, which covers the largest erase count of 20.
- Command: `cd islands && cargo kani`. CI: the `kani` step, which runs when `islands/` changes.
- Supporting evidence, which is not proof: `FailureWipeIslandTest` (the constants, the boundaries and the mapping of the answers),
  `FailureDelayTest`, `FailureStoreTest`, `EraseRuleTest`, `VaultEraseTest`, `VaultWipeRecoveryTest` and `VaultIoFailureTest`.
- Type enforcement: the unlock stretch (`Vault.unlockSoftKey`) takes a `FailureChecked` token or a `FailureCheck.Refused` outcome. The
  token's constructor is private to `FailureChecked`, so its factory `FailureChecked.of` is the only way to make one, and only
  `Vault.checkFailureStateLocked` calls it, after the count is saved. A password stretch through `unlockSoftKey` before the check does not
  compile.
- Static guard, a text check: `scripts/ci/check-unlock-stretch.sh` reads the tokens of `Vault.kt` and checks five rules. (a) A name that
  reaches a password stretch (`deriveSoftKey`, `deriveStoredKey`, `opensSlot`, `calibrateKdf`, `KdfCalibration`, `argon2*`, the PBKDF2 and
  scrypt names, and reflection) is named only inside a Vault function on its allowed list, each with a reason; `unlockSoftKey` names only
  `deriveSoftKey`. (b) Every `unlockSoftKey` takes `FailureChecked` or `FailureCheck.Refused` first. (c) `FailureChecked` is built by one
  factory, `of`, which only `checkFailureStateLocked` calls. (d) The declarations reached from `checkPasswordLocked`, by any name they
  contain, stop at `unlockSoftKey` and reach no allowed non-unlock function. A refused try's spend also goes through `unlockSoftKey`, on
  a fixed input, so the guard needs no exception. (e) Every Vault function that takes a password (a `CharArray` or `String` parameter
  named `pass*` or `pin`) is on rule (a)'s list, is `unlockSoftKey`, is on the non-unlock list (`create`, `rekey` and `setDuress`, each
  with its reason: they take no check because they make a password or take an open session), or reaches `checkPasswordLocked` before its
  body names `openSessionLocked`. Supporting evidence, which is not proof: `VaultEraseOrderTest` (zero password stretches
  on each unverifiable state) and `VaultStretchTokenTest` (each stretch sees its own try already counted).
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
| Property 3 (guarded, not proved) | `scripts/ci/check-vault-entry-callers.sh`, its self-test cases, and the allowlist `scripts/ci/vault-entry-callers.txt` | `shared/src/main/java/app/lensly/core/vault/Vault.kt` and the listed callers |
| Order of the checks before an unlock stretch (type-enforced) | `FailureChecked` token: `unlockSoftKey` takes it, only `checkFailureStateLocked` makes it. Tests: `VaultEraseOrderTest`, `VaultStretchTokenTest` | `shared/src/main/java/app/lensly/core/vault/Vault.kt` (`checkFailureStateLocked`, `unlockSoftKey`) |
| No unlock path names a raw stretch outside `unlockSoftKey`, and every password function checks it first (text-based static guard, rules a to e) | `scripts/ci/check-unlock-stretch.sh` and its self-test cases in `scripts/ci/selftest-guards.sh` | `shared/src/main/java/app/lensly/core/vault/Vault.kt` (`checkPasswordLocked` and the functions it reaches) |

### Assumptions

- JNI passes the values unchanged and maps a Kotlin `Boolean` to a `jboolean` (`core/islands/src/main/kotlin/app/airvault/core/islands/Islands.kt`,
  `islands/src/jni.rs`).
- Kotlin computes the facts and the counts from the MAC-checked failure state and the header and key file reads (`FailureDelay.kt`,
  `FailureStore.kt`, `Vault.kt`). Those reads are tested, not proved.
- The steps that check the saved state run in this order: the header, then the delay check, then the key file, then the count is saved
  (`Vault.checkFailureStateLocked`). Only that step makes the `FailureChecked` token, and the unlock stretch takes it, so an unlock derives
  the password only after the count is saved. The compiler enforces the token; the order of the factory's own steps is tested, not proved.

### Trusted Base

The [shared trusted base](README.md#trusted-base-shared-by-every-proof) applies. This specification adds five entries of its own:

- the Kotlin mapping of the answers to `FailureDelay.unverified`, `erases` and `erasesBeforePassword` (tested, not proved);
- the Kotlin computation of the facts and the counts from the stored copies (tested, not proved);
- the steps of `Vault.checkFailureStateLocked` that run before the count is saved (tested, not proved). The token itself is enforced by the
  compiler.
- the static guard `scripts/ci/check-unlock-stretch.sh`, which reads names in `Vault.kt` (tested by its self-test cases, not proved).
- the callers of the vault entry points and of the failure store (guarded by a static check, not proved).

### Out of Scope

- Property 3 (nothing a remote app, QR code or network message sends can cause the wipe) is guarded, not proved. The island takes no
  remote input, but the source of each input is Kotlin code that this proof does not cover. `scripts/ci/check-vault-entry-callers.sh`
  fails on a new caller of the vault entry points or the failure store, on a listed caller that is an exported component, and on a
  listed caller in a QR, UR or network package. It checks the callers, not how the inputs reach them. **Debug caller:**
  `lumio/src/debug/java/app/lumio/DebugDemoSeed.kt` is listed as a debug-only caller. Only the shell starts the seed: `DebugDemoActivity`
  is exported only behind `android.permission.DUMP`, which the shell holds and no app can, and the launcher never reads the seed's extras.
  On a phone, `debugEmulatorVault` refuses before any vault call, so the path does nothing there.
- A key-only unlock is not guarded. `unlockWithVaultKey` (Lumio's biometric unlock) takes a vault key, not a password, and does not call
  `checkPasswordLocked`. It counts no try, by design, since the biometric lockout limits those tries (see its doc comment). Rule (e)
  checks password functions only, so this path is seen by no check here, and neither is a new key-only unlock path. A new password
  function that does not reach `checkPasswordLocked` is rejected by rule (e).
- The static guard is a text check, and the token is the primary guarantee. It reads names and brace structure, not types. It sees a
  stretch only under a name it lists, so a new KDF primitive, a stretch defined in another file, or a name that is not in its list is not
  seen until the list grows. Reflection is listed by name only. It ignores comments and plain string text, and it reads the code of string
  templates. The allowed list names the new-password stretches (`deriveStoredKey`, `opensSlot`, `calibrateKdf`, and the creation, rekey and
  duress functions); they take no token and are not reached from the unlock path, which rule (d) checks. `VaultEraseOrderTest` tests the
  zero-stretch cases. The example
  `VaultEraseTest.aRestoredOlderPairErasesTheVaultAtTheNextAttemptEvenWithTheRightPassword` is a test too.
- The clock and boot-count rules of `FailureDelay.kt` (threats 4 to 9). They decide whether a try is refused. They never reduce the count.
  `EraseRuleTest.theNthWrongTryErasesAfterABackwardClockStep` and `EraseRuleTest.theNthWrongTryErasesAfterTheBootCountGoesBack` test
  them, but they are not proved.

### Status

Proved: POST-1 to POST-7 and INV-1 to INV-3. INV-4 holds by the signatures. For #655, properties 1, 2 and 4 are proved for the decision.
Property 3 is guarded (static guard + tests, not proved), with the debug caller under Out of Scope. The unlock stretch takes the
`FailureChecked` token, which only the failure check makes (type-enforced). A text guard (`scripts/ci/check-unlock-stretch.sh`, limits under
Out of Scope) checks that no unlock path names a raw stretch outside `unlockSoftKey`, and that every password function checks the
password first. `VaultEraseOrderTest` and `VaultStretchTokenTest` test the runtime behaviour. A key-only unlock is not covered (Out of
Scope). The in-memory lock case (a lock whose save fails, then a restart) is tested, no defect.
