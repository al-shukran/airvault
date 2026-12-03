# FS-657: Key Scope Boundaries

## FS-657-KS Key Scope Check

### Purpose

A chain app asks the core to derive or sign a key under a path, and names a curve. The core allows the request only when a key scope of the app on that curve covers the path. That decision is the run-time check in `ScopedKeyAccess` (`core/signer-api/src/main/kotlin/app/airvault/core/signer/ScopedKeyAccess.kt`). It is now decided by the island `allows` in `islands/src/scope.rs`, which Kani proves.

This specification covers #657 property 2 for the core layer: no request reaches a key outside its allowed path range or on the wrong curve. Property 1 is decided at registry construction by the islands in `islands/src/registry.rs`. Its rules and their predicates are proved at full width. The composition over apps and sets is tested, not proved (see Registry Construction). Properties 3 and 4 are guarded by static checks, not proved (see Guarded by a Static Check).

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
- pr-ok runs `cargo kani` when a file under `islands/` other than `islands/lean/` or a Markdown file changes, except the harnesses listed in `islands/kani-nightly.txt` (nightly.yml runs them) and in `islands/kani-heavy.txt` (no CI job runs them; by hand only).

### Verification Method

- Kani bit-precise bounded model checking, with Kani 0.68.0 and the toolchain pinned in `islands/rust-toolchain.toml`. Every harness unwinds its loops 8 times. Kani's unwinding assertions check that the bound covers every iteration.
- Command: `cd islands && cargo kani --output-format=terse -j`. CI runs every harness listed in neither `islands/kani-nightly.txt` nor `islands/kani-heavy.txt` in the `kani` step of pr-ok; nightly.yml's `kani` job runs that set, then `islands/kani-nightly.txt` one at a time, and no job runs `islands/kani-heavy.txt`.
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
| REG-1 (rules 1 to 4 and 7 on one prefix) | `prefix_rules_equal_the_spec_for_every_bounded_prefix` | `islands/src/registry.rs` |
| REG-2 (an accepted prefix takes its own coin type) | `an_accepted_prefix_takes_only_its_own_coin_type` | `islands/src/registry.rs` |
| REG-3 (rule 8 for one network and scope) | `allows_equals_the_spec_for_every_mask_and_curve` | `islands/src/registry.rs` |
| REG-4 (rule 5 for two prefixes) | `two_prefixes_overlap_exactly_when_some_path_covers_both` | `islands/src/registry.rs` |
| REG-5 (no panic on six words) | `check_manifest_never_panics_on_any_words` (nightly) | `islands/src/registry.rs` |
| Composition of rules 1 to 5, 7 and 8 over apps and sets | not proved; tested by `ChainRegistryIslandDifferentialTest` and `ChainRegistryKeyScopePropertyTest` | `islands/src/registry.rs`, `ChainRegistry.kt` |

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

### Registry Construction (Property 1: Rules Proved, Composition Tested)

#657 property 1, a chain app requests only paths of its own blockchain, is guarded when `ChainRegistry` loads an app. Two islands in `islands/src/registry.rs` decide the key-scope rules of spec 2.2. `check_manifest` decides rules 1 to 4, 7 and 8 for one app, in the order `ChainRegistry.checkManifest` checks them. `check_shared` decides rule 5 across a set of apps, in the order `ChainRegistry.checkSharedKeys` checks them. Each returns the first rule broken and where it breaks, and Kotlin builds the refusal text from that place, so the refusal texts are unchanged. Each app is parsed once into fixed-capacity arrays. An input beyond the limits (16 apps, 8 networks, 4 key scopes, 16 prefixes per key scope and 8 levels per prefix) is refused with a CAPACITY verdict, 10 to 14, and Kotlin reports each limit as a plain message.

**Proved** (Kani, at full width of one prefix or one pair of prefixes):

- `prefix_rules_equal_the_spec_for_every_bounded_prefix` (REG-1): rules 1, 2, 3, 4 and 7 on one prefix, in the spec's order, for up to 6 levels, up to 3 coin types and any curve code.
- `an_accepted_prefix_takes_only_its_own_coin_type` (REG-2): a prefix that those rules accept leads only to paths whose coin-type level is hardened and is one of the app's own coin types, for paths of up to 6 steps.
- `allows_equals_the_spec_for_every_mask_and_curve` (REG-3): rule 8 for one network and one key scope: the namespace's mask lists the curve, for any mask and any curve code.
- `two_prefixes_overlap_exactly_when_some_path_covers_both` (REG-4): rule 5 for two prefixes of up to 6 levels: they overlap exactly when some path covers both, shown by a witness path.
- `check_manifest_never_panics_on_any_words` (REG-5): for any six words, `check_manifest` returns a verdict whose rule the island defines, with no panic and no out-of-bounds access. This is a bounded claim, and it runs nightly (`islands/kani-nightly.txt`).

**Not proved**: the composition of those predicates over the prefixes of an app, the networks and key scopes of an app, and the pairs of apps and of their scopes and prefixes in a set. `check_manifest` returns at the first prefix or network that breaks a rule, and `check_shared` returns at the first overlapping pair, so each verdict depends on loops over those items. The composition harnesses (one app at the shipped sizes, split into its prefix loop and its rule-8 loop, a set of two apps, a set of three apps, and a no-panic harness for `check_shared`) each ran past their 20-minute limit on the final code, and the prefix loop once ran out of memory. No composition harness is in the tree. `check_shared` has no proved panic freedom. Property 1 is therefore: rules and their predicates proved (full width); the manifest/set composition is tested by the 1000-seed differential test and the generated property; not proved.

**Loop argument** (an argument, not a proof): each loop body is one of the proved predicates, and each loop reads only the item at its own index. `check_manifest` applies the prefix rule (REG-1, REG-2) to each prefix of each scope in order, then the rule-8 check (REG-3) to each network and key scope in order. `check_shared` applies the overlap predicate (REG-4) to each pair of prefixes of each pair of scopes on one curve, for each unlinked pair of apps, in order. The first refusal of each loop is the first broken rule in the order that `ChainRegistry` checks, so the verdict is that rule, and the loop bounds are the capacity limits.

**Bounds and the shipped registry**: the predicate proofs cover the shipped registry's sizes. The four shipped apps (Bitcoin, EVM, Solana and Algorand) each have one key scope (the proofs allow up to 2 scopes). Bitcoin's scope has 8 prefixes (the predicates hold for each prefix, so the count does not change them), and no shipped prefix has more than 5 levels (the proofs allow 6). The shipped apps have at most 3 networks (the proofs allow 3). A larger registry, up to the capacity limits, is covered by the differential test, not by the proof.

**Assumptions**: the Kotlin encoder `encodeManifest` and `encodeSet` in `ChainRegistry.kt` gives curve codes 0 to 2, the codes `ScopedKeyAccess` uses. It gives each network the mask of the curves its namespace allows in `CURVES_BY_NAMESPACE` (0 for an unknown namespace), masks each slip44 value to 32 bits, and gives the pairs of apps that link their keys through `sharesKeysWith`, in either direction. The JNI exports `registryManifestRule` and `registrySharedRule` copy their arrays in and write the location into a `long[4]` through the JNI function table, slot 212 (`SetLongArrayRegion`). The JVM tests call the exports.

**Tests**: `ChainRegistryTest` covers the refusal rules and messages. `ChainRegistryKeyScopePropertyTest` checks 2000 seeded sets: the registry refuses exactly when the spec reference breaks a rule. `ChainRegistryIslandDifferentialTest` checks 1000 seeded sets: the island agrees with the reference, and the registry's refusal cites the island's rule. The unit tests of `islands/src/registry.rs` cover the rules, the malformed inputs, the capacity limits, and 20,000 random well-formed apps that parse.

The refusal rules have these tests in `core/model/src/test/kotlin/app/airvault/core/model/ChainRegistryTest.kt`:

- Coin type (rule 2, decided by `check_manifest`): requires each coin-type level to be hardened and to name one of the app's own networks' `slip44` values (spec 2.2, rule 2). Test: `rejectsKeyPathsThatBreakRulesOneToFour`.
- Curve (rule 8, decided by `check_manifest`): requires each key scope to use a curve that its networks' namespace allows. The table is `CURVES_BY_NAMESPACE` in `ChainRegistry.kt`: SECP256K1 for `bip122` and `eip155`, ED25519_SLIP10 for `solana`, and ED25519_BIP32 for `algorand`. A namespace missing from the table is refused. Tests: `rejectsAKeyScopeOnTheCurveOfAnotherNamespace` and `rejectsANamespaceWithNoKeyCurve`.
- Purpose (rule 7, decided by `check_manifest`): requires the purpose level, level 0 of each path, to be hardened and one of 44, 49, 84 or 86. Test: `rejectsAPurposeLevelOutsideBip44To86`.
- Overlap (rule 5, decided by `check_shared`): refuses overlapping prefixes on one curve between two apps unless one lists the other in `sharesKeysWith` (spec 2.2, rule 5). Test: `rejectsOverlappingKeysOnOneCurveUnlessTheAppsLinkThem`.

`ChainRegistryKeyScopePropertyTest` states rules 1 to 5, 7 and 8 as a reference written from the spec text. On 2000 seeded random sets of apps, it checks that the registry refuses a set exactly when the reference does, that each refusal cites a rule the set breaks, and that each path an app can request lies under its own scopes, uses its own coin type, and lies under no scope of an unlinked app on the same curve.

The four installed manifests (Bitcoin, EVM, Solana and Algorand) pass these checks. `ConformanceKitTest.everySignerPassesTheManifestChecks` runs each one through the registry.

### Compiled: No Raw Key on a Chain's Classpath (Property 3)

#657 property 3, no chain app obtains raw private key bytes, the seed or the mnemonic, is enforced by the compiler and the build, except
through reflection:

- `KeyAccess` (core/signer-api), the only key interface a chain app gets, has no method that returns private key bytes, the seed or the
  mnemonic. It gives a public key and three signatures (`signEcdsaSecp256k1`, `signSchnorrBip340`, `signEd25519`). A call to a removed
  method such as `withPrivateKey` fails to compile ("Unresolved reference 'withPrivateKey' on receiver of type 'KeyAccess'").
- The types that hold a seed or a private key (`WalletKeyAccess`, `SingleKeyAccess` and `StoredKeyAccess`, and the vault's records)
  are declared in `:shared` and `:app`. A chain module reaches only modules under `chains/`, `core/` and `abi/`, so those types are not
  on its compile classpath and a chain source file cannot name them ("Unresolved reference 'WalletKeyAccess'"). The root
  `build.gradle.kts` checks this on Gradle's dependency model after every project is configured: every configuration of a chain module,
  and then the non-test configurations of each module it reaches. A build with any other edge fails before it compiles anything.

Trusted base: the Kotlin compiler, Gradle's dependency model and the 20-line check in `build.gradle.kts`. Not covered: reflection. A
chain app runs in the same process as the core, so reflection (for example on the private `delegate` of `ScopedKeyAccess`) can reach a
key holder at run time without naming it. `scripts/ci/check-key-access-callers.sh` is the net for that (#2002).

### Guarded by a Static Check (Static, Not Proved)

The reflection route of #657 property 3 (see above), and property 4, only the core signs and only the approved request, are guarded by `scripts/ci/check-key-access-callers.sh` (static, with self-tests in `scripts/ci/selftest-guards.sh`), not proved. The check fails when a shipped file that is not listed in `scripts/ci/key-access-callers.txt`:

- calls `withPrivateKey`, which `KeyAccess` no longer declares; the rule stops a key holder from adding it back under the same name;
- implements or returns a `KeyAccess`, or constructs `WalletKeyAccess`, `SingleKeyAccess` or `StoredKeyAccess`, the unscoped holders of a seed or a private key. Only `ScopedKeyAccess` wraps them with the app's scopes;
- under `chains/`, uses a signing primitive: web3j's `ECKeyPair`, `Bip32ECKeyPair`, `Sign.sign*`, bouncycastle's Ed25519 and ECDSA signers, bitcoin-kmp's `Crypto.sign*`, or `Secp256k1`, the raw-key signer. A chain app signs only through `signEcdsaSecp256k1`, `signSchnorrBip340` and `signEd25519`, which `ScopedKeyAccess` checks before it delegates.

The text rules are matched after decoding `\uXXXX` escapes, blanking comments and joining each member chain split over lines. They also resolve import aliases and typealiases. Each listed file has a reason in the allowlist. The scan covers every `.kt` and `.java` file except the test source sets (`test`, `androidTest`, `testFixtures` and their `Debug`, `Release` and `Benchmark` variants), so a test-only helper in `src/testFixtures` is not production code, and a file with a name that ships is scanned.

A second static check, `scripts/ci/check-chains-dependencies.sh`, repeats the build's chain boundary as text and lists each library with a reason. A chain module's dependencies are listed with reasons in `scripts/ci/chains-dependencies.txt`. A chain module may reach, directly or through the project graph, only `chains/`, `core/` and `abi/`, so it cannot reach the key holders in `shared/`, `app/` or `lumio/`. `testFixtures` is never a main dependency, so the test-only raw-key signer cannot reach the release classpath.

Known limits. A whole allowlisted file is exempt, so a new use inside it passes; its review is the control. The text rules do not match a reflective lookup built from a computed name, nor a raw key read through an accessor other than `withPrivateKey`, such as `HdWallet.privateKey` outside `chains/`. The signing-primitive and library rules apply under `chains/` only: `shared/`, `app/` and `lumio/` are the core's modules, and a chain module cannot reach them. A catalog entry that changes its artifact is caught only in review of `gradle/libs.versions.toml`. The two checks are a guard, not a proof: property 3 and property 4 hold for the code they scan, and they are not a proof that no other route exists.

### Out of Scope

- The derivation and signing arithmetic of each curve (BIP-32, SLIP-10, secp256k1 and Ed25519). It is not in this island.

### Status

Partly proved. Property 2 is proved for the core check: POST-1 to POST-5 and INV-1 and INV-2 hold within the bounds above, and six harnesses report VERIFIED. Property 1: rules and their predicates proved (full width); the manifest and set composition is tested by the 1000-seed differential test and the generated property (`ChainRegistryKeyScopePropertyTest`); not proved. The islands in `islands/src/registry.rs` decide the rules at registry construction. The per-path check that a request lies under one of its app's scopes is the `allows` decision that scope.rs proves. Property 3 is compiled: `KeyAccess` hands out no key bytes, and the build keeps every key holder off a chain module's classpath; reflection is the residual, guarded by `scripts/ci/check-key-access-callers.sh`. Property 4 is guarded by the static checks `scripts/ci/check-key-access-callers.sh` and `scripts/ci/check-chains-dependencies.sh`, and is not proved. The `kani` step of the `ci` workflow reruns the proofs on every change to `islands/`.
