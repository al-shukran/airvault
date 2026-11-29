# FS-657: Key Scope Boundaries

## FS-657-KS Key Scope Check

### Purpose

A chain app asks the core to derive or sign a key under a path, and names a curve. The core allows the request only when a key scope of the app on that curve covers the path. That decision is the run-time check in `ScopedKeyAccess` (`core/signer-api/src/main/kotlin/app/airvault/core/signer/ScopedKeyAccess.kt`). It is now decided by the island `allows` in `islands/src/scope.rs`, which Kani proves.

This specification covers #657 property 2 for the core layer: no request reaches a key outside its allowed path range or on the wrong curve. Property 1 is tested as a generated property against spec 2.2 and guarded at registry construction, not proved (see Guarded at Registry Construction). Properties 3 and 4 are guarded by static checks, not proved (see Guarded by a Static Check).

### State

- The island is a pure, stateless, deterministic function: `allows(curve, path, scopes) -> bool`.
- Inputs, all unsigned:
  - `curve`, a `u32`: the code of the curve. The codes are fixed in ScopedKeyAccess.kt. The island compares them for equality only.
  - `path`, a sequence of `u32` steps in BIP-32 form: bits 0 to 30 are the index, and bit 31 is set when the step is hardened.
  - `scopes`, a flat sequence of `u64`. Each prefix is one entry: its curve code, its number of levels `n`, then its `n` levels. A fixed level holds its BIP-32 form in bits 0 to 31. A wildcard level sets bit 32, and its bits 0 to 31 hold only the hardened bit.
- Output: `bool`, true when some prefix on the curve covers the path.
- The scope declarations are the `KeyScope` values of each app manifest. `ChainRegistry` checks them when it loads an app (spec 2.2). They are outside the island.

### Preconditions

- Step indices lie in 0 to 2^31 − 1, the BIP-32 index range. POST-1 and POST-3 concern such indices. The island itself is total on every input.

#### Guaranteed by Callers, Not Relied on by the Proof

- ScopedKeyAccess.kt refuses a path with a negative index, because that index has no BIP-32 form. It leaves out a prefix of more than 16 levels, because such a prefix covers no path of at most 16 steps.
- KeyPath.kt refuses an index above `Int.MAX_VALUE`, and the `PathTemplate` parser refuses the same for a fixed level.

### Postconditions

Let `covers(P, p)` mean that prefix `P` has no more levels than path `p` has steps, and each level of `P` agrees with the step of `p` at its depth: a fixed level agrees on index and hardening, and a wildcard agrees on hardening alone. Let `Rule(c, p, S)` mean that `p` has one to 16 steps and some prefix of `S` on curve `c` covers `p`.

- POST-1: for a well-formed scope list `S` and a path `p` of one to 16 steps, `allows(c, p, S)` equals `Rule(c, p, S)`. A path deeper than its prefix is covered.
- POST-2: no prefix on another curve allows the path. When no prefix of `S` is on `c`, `allows(c, p, S)` is false.
- POST-3: a fixed level whose index or hardening differs from the step at its depth does not cover the path, at any depth.
- POST-4: an empty path, a path of more than 16 steps, or a malformed scope list gives false. A scope list is malformed when an entry is truncated, has more than 16 levels, has a curve above 32 bits, or has a level with a bit set that its form does not use.
- POST-5: the call returns for every input, with no panic, no out-of-bounds access and no overflow.

### Invariants

- INV-1: a malformed scope list is refused as a whole. A covering entry in the same list does not rescue it.
- INV-2: the decision reads each level once and does no arithmetic on indices, so no overflow is possible.

### Verification Criteria

- Every POST and INV has a Kani harness that reports VERIFIED within the bounds stated under Verification Method, with no `kani::assume` beyond those bounds.
- A mutation of the rule makes a harness fail. Checked: changing `levels.len() > path.len()` to `levels.len() >= path.len()` in `covers` (islands/src/scope.rs) makes POST-1 fail.
- pr-ok runs `cargo kani` whenever a file under `islands/` changes, except the harnesses listed in `islands/kani-nightly.txt`, which nightly.yml runs.

### Verification Method

- Kani bit-precise bounded model checking, with Kani 0.68.0 and the toolchain pinned in `islands/rust-toolchain.toml`. Every harness unwinds its loops 8 times. Kani's unwinding assertions check that the bound covers every iteration.
- Command: `cd islands && cargo kani --output-format=terse -j`. CI runs every harness not listed in `islands/kani-nightly.txt` in the `kani` step of pr-ok, and nightly.yml's `kani` job runs all of them.
- The island uses indexed `while` loops rather than iterator chains. Kani unrolls each loop, and iterator adapters made the proof about ten times slower with the same rule.
- Bounds of each harness:
  - (a) POST-1: paths of one to six steps. Up to two prefixes, each of up to five levels, on any curve codes. Indices in 0 to 2^31 − 1.
  - (b) POST-2: the bounds of (a), with every prefix on a curve other than the one asked.
  - (c) POST-3: one prefix of up to five levels, with its fixed level at any depth, and a path of one to six steps that is at least as deep as the prefix.
  - (d1) POST-4: a path of zero steps, or of 17 or 18 steps, with up to two prefixes of up to five levels.
  - (d2) POST-4 and INV-1: one or two prefixes as in (a), with one of five kinds of damage: a truncated list, a count of 17, a curve above 32 bits, a stray bit above the wildcard flag, or index bits on a wildcard.
  - (e) POST-5 and INV-2: any values. A list of up to eight values and a path of up to 18 values.
- Why these bounds cover the rule, as an argument and not a machine proof:
  - The decision applies one test to each level in turn, and the test does not depend on the depth, the index or the number of levels. A level at depth six or more runs the same code as a level at depth one to five.
  - The decision reads the prefixes one at a time and returns the OR of their answers. A malformed entry makes the whole answer false. No prefix's answer depends on another prefix, so a list of any length asks the same question as its prefixes taken one at a time. Harnesses (a) to (d2) check up to two in one run.
  - Panic freedom (POST-5) rests on guards that check each index against a length before it is used, and on loops bounded by those lengths. Harness (e) checks those guards on lists of up to eight values and paths of up to 18. A longer list runs the same guards, so the bound does not change which indexing operations exist.
  - The length limits, 16 steps and 16 levels, are explicit checks (`path.len() > 16`, `count > 16`). Harnesses (d1) and (d2) test them at and beyond their boundary. The proofs do not run prefixes or paths at the full length of 16. The unit tests in `scope.rs` (`sixteen_steps_are_decided_and_seventeen_are_refused`) and `ScopedKeyAccessEncodingTest` do.
- Supporting evidence, which is not proof: the unit tests of `islands/src/scope.rs`, `ScopedKeyAccessDifferentialTest` (500 seeded random cases against a test-only copy of the former rule), `ScopedKeyAccessEncodingTest`, and `ScopedKeyAccessTest`.

### Traceability

| Item | Harness | Code |
| :--- | :--- | :--- |
| POST-1 | `allows_equals_the_rule_for_every_well_formed_input` (nightly) | `islands/src/scope.rs` |
| POST-2 | `a_curve_no_prefix_declares_is_refused` (nightly) | `islands/src/scope.rs` |
| POST-3 | `a_fixed_level_that_differs_from_its_step_refuses_the_path` | `islands/src/scope.rs` |
| POST-4 | `an_empty_or_overlong_path_is_refused`, `a_malformed_scope_list_is_refused` (nightly) | `islands/src/scope.rs` |
| POST-5, INV-2 | `no_input_panics` (nightly) | `islands/src/scope.rs` |
| INV-1 | `a_malformed_scope_list_is_refused` (nightly) | `islands/src/scope.rs` |

### Assumptions

- The JNI export passes the two arrays unchanged. `keyScopeAllows` in `islands/src/jni.rs` copies them out with `GetArrayLength` and `GetIntArrayRegion` or `GetLongArrayRegion`, which are slots 171, 203 and 204 of the JNI function table. The JVM tests call the export, which checks the wiring. No proof covers it.
- The Kotlin encoder in ScopedKeyAccess.kt (`allows`, `encodeScopes`, `encodeLevel`, `hardenedBit`, and the curve codes) builds the encoding the island reads. It is tested, not proved, by `ScopedKeyAccessDifferentialTest` and `ScopedKeyAccessEncodingTest`.
- The encoder departs from the former rule on inputs that a key path cannot produce. In each case it refuses, so the island never allows a path that the former rule would refuse:
  - a negative index, which has no BIP-32 form. The former rule allowed it under a wildcard;
  - a prefix of more than 16 levels, which the encoder leaves out. It covers no path of at most 16 steps, so the answer for those paths is unchanged;
  - an empty path, or a path of more than 16 steps. The island refuses both. The former rule allowed an empty path under the root prefix `m`, which the registry never admits (`ChainRegistry.checkKeyScope` requires a hardened level in each prefix), and it allowed a 17-step path under a deep enough prefix, which the key-path decoder never produces.
- The curve codes are distinct. `eachCurveHasItsOwnCodeSoAScopeOnOneCurveNeverAllowsAnother` tests this.

### Trusted Base

The [shared trusted base](README.md#trusted-base-shared-by-every-proof) applies. This specification adds two entries of its own:

- the JNI slot numbers of the three functions named under Assumptions, which the JVM tests check;
- the Kotlin encoder, which is tested, not proved.

### Guarded at Registry Construction (Tests, Not Proved)

#657 property 1, a chain app requests only paths of its own blockchain, is guarded when `ChainRegistry` loads an app, and tested as a generated property (`ChainRegistryKeyScopePropertyTest`, below). The guard is tested, not proved. Each check refuses the manifest, and each has tests in `core/model/src/test/kotlin/app/airvault/core/model/ChainRegistryTest.kt`:

- Coin type: `checkKeyScope` requires each coin-type level to be hardened and to name one of the app's own networks' `slip44` values (spec 2.2, rule 2). Test: `rejectsKeyPathsThatBreakRulesOneToFour`.
- Curve: `checkCurves` requires each key scope to use a curve that its networks' namespace allows. The table is `CURVES_BY_NAMESPACE` in `ChainRegistry.kt`: SECP256K1 for `bip122` and `eip155`, ED25519_SLIP10 for `solana`, and ED25519_BIP32 for `algorand`. A namespace missing from the table is refused. Tests: `rejectsAKeyScopeOnTheCurveOfAnotherNamespace` and `rejectsANamespaceWithNoKeyCurve`.
- Purpose: `checkKeyScope` requires the purpose level, level 0 of each path, to be hardened and one of 44, 49, 84 or 86. Test: `rejectsAPurposeLevelOutsideBip44To86`.
- Overlap: `checkSharedKeys` refuses overlapping prefixes on one curve between two apps unless one lists the other in `sharesKeysWith` (spec 2.2, rule 5). Test: `rejectsOverlappingKeysOnOneCurveUnlessTheAppsLinkThem`.

`ChainRegistryKeyScopePropertyTest` states rules 1 to 5, 7 and 8 as a reference written from the spec text. On 2000 seeded random sets of apps, it checks that the registry refuses a set exactly when the reference does, that each refusal cites a rule the set breaks, and that each path an app can request lies under its own scopes, uses its own coin type, and lies under no scope of an unlinked app on the same curve.

The four installed manifests (Bitcoin, EVM, Solana and Algorand) pass these checks. `ConformanceKitTest.everySignerPassesTheManifestChecks` runs each one through the registry.

### Guarded by a Static Check (Static, Not Proved)

#657 property 3, no chain app obtains raw private key bytes, the seed or the mnemonic, and property 4, only the core signs and only the approved request, are guarded by `scripts/ci/check-key-access-callers.sh` (static, with self-tests in `scripts/ci/selftest-guards.sh`), not proved. The check fails when a shipped file that is not listed in `scripts/ci/key-access-callers.txt`:

- calls `withPrivateKey`, the only `KeyAccess` method that gives raw private key bytes to a caller. It requires `Capability.RAW_PRIVATE_KEY`, and the bytes are zeroed when the block returns (KeyAccess.kt);
- implements or returns a `KeyAccess`, or constructs `WalletKeyAccess`, `SingleKeyAccess` or `StoredKeyAccess`, the unscoped holders of a seed or a private key. Only `ScopedKeyAccess` wraps them with the app's scopes;
- under `chains/`, uses a signing primitive: web3j's `ECKeyPair`, `Bip32ECKeyPair`, `Sign.sign*`, bouncycastle's Ed25519 and ECDSA signers, bitcoin-kmp's `Crypto.sign*`, or `Secp256k1`, the raw-key signer. A chain app signs only through `signEcdsaSecp256k1`, `signSchnorrBip340` and `signEd25519`, which `ScopedKeyAccess` checks before it delegates.

The text rules are matched after decoding `\uXXXX` escapes, blanking comments and joining each member chain split over lines. They also resolve import aliases and typealiases. Each listed file has a reason in the allowlist. The scan covers every `.kt` and `.java` file except the test source sets (`test`, `androidTest`, `testFixtures` and their `Debug`, `Release` and `Benchmark` variants), so a test-only helper in `src/testFixtures` is not production code, and a file with a name that ships is scanned.

A second static check, `scripts/ci/check-chains-dependencies.sh`, guards the boundary the text rules rely on. A chain module's dependencies are listed with reasons in `scripts/ci/chains-dependencies.txt`. A chain module may reach, directly or through the project graph, only `chains/`, `core/` and `abi/`, so it cannot reach the key holders in `shared/`, `app/` or `lumio/`. `testFixtures` is never a main dependency, so the test-only raw-key signer cannot reach the release classpath.

Known limits. A whole allowlisted file is exempt, so a new use inside it passes; its review is the control. The text rules do not match a reflective lookup built from a computed name, nor a raw key read through an accessor other than `withPrivateKey`, such as `HdWallet.privateKey` outside `chains/`. The signing-primitive and library rules apply under `chains/` only: `shared/`, `app/` and `lumio/` are the core's modules, and a chain module cannot reach them. A catalog entry that changes its artifact is caught only in review of `gradle/libs.versions.toml`. The two checks are a guard, not a proof: property 3 and property 4 hold for the code they scan, and they are not a proof that no other route exists.

### Out of Scope

- The derivation and signing arithmetic of each curve (BIP-32, SLIP-10, secp256k1 and Ed25519). It is not in this island.

### Status

Partly proved. Property 2 is proved for the core check: POST-1 to POST-5 and INV-1 and INV-2 hold within the bounds above, and six harnesses report VERIFIED. Property 1 is tested as a generated property against the spec 2.2 rules (`ChainRegistryKeyScopePropertyTest`) and guarded at registry construction, not proved. The per-path check that a request lies under one of its app's scopes is the `allows` decision that scope.rs proves. Properties 3 and 4 are guarded by two static checks with self-tests, `scripts/ci/check-key-access-callers.sh` and `scripts/ci/check-chains-dependencies.sh`, and are not proved. The `kani` step of the `ci` workflow reruns the proofs on every change to `islands/`.
