# FS-657: Key Scope Boundaries

## Claims

### Scope

- P1 A chain app can only request signatures under account paths that belong to its own blockchain. — PART: each registry rule is proved on one prefix, one network or one pair of prefixes, within the bounds in the lines; the loops that apply them over an app and over a set of apps are argued and tested. [accepted 2026-12-05]
- P2 No request can make a chain app reach a key at a path outside its allowed range, or on the wrong curve. — FULL for the island's decision: proved for a scope list of any length (P2.1). [accepted 2026-12-05]
- P3 No chain app can obtain raw private key bytes, the seed, or the mnemonic. — PART: compiled for named access; reflection inside the one process is guarded by a text check. [accepted 2026-12-05]
- P4 Only the core can produce a signature, and it signs only the request that was approved. — PART: guarded by a text check for "only the core signs"; "only the approved request" is #656 P3. [accepted 2026-12-05]

### Our Code

- P1.1 Rules 1 to 4 and 7 hold on one prefix of up to 6 levels and 3 coin types, and an accepted prefix leads only to its own coin types. [PROVED: prefix_rules_equal_the_spec_for_every_bounded_prefix, an_accepted_prefix_takes_only_its_own_coin_type]
- P1.2 Rule 8 holds for one network and scope, for any mask and curve code. [PROVED: allows_equals_the_spec_for_every_mask_and_curve]
- P1.3 Two prefixes of up to 6 levels overlap exactly when some path covers both. [PROVED: two_prefixes_overlap_exactly_when_some_path_covers_both]
- P1.4 `check_manifest` never panics on any six words. [PROVED: check_manifest_never_panics_on_any_words]
- P1.5 `check_manifest` and `check_shared` apply those rules to every prefix, network and pair, and return the first one broken. [ARGUED] [accepted 2026-12-05]
- P1.6 `encodeManifest` and `encodeSet` give the island the registry's curves, masks, coin types and links. [TESTED: ChainRegistryIslandDifferentialTest] [accepted 2026-12-05]
- P1.7 `ChainRegistry` throws when the island names a rule that a manifest or a pair of manifests breaks. [TESTED: ChainRegistryTest, theIslandRefusesWithTheFirstRuleTheSpecBreaksInCodeOrder] [accepted 2026-12-05]
- P1.8 `check_manifest` refuses with rule 9, before any other rule, an app whose encoding flags a network's coin type as not allowed. [PROVED: check_manifest_refuses_a_coin_flag_of_zero_first]
- P1.9 For the three apps of `rejectsACoinTypeItsNamespaceDoesNotAllow`, each with a coin type `COIN_TYPES_BY_NAMESPACE` does not list for its namespace, `ChainRegistry` refuses the manifest by rule 9. [TESTED: ChainRegistryTest] [accepted 2026-12-10]
- P2.1 `allows` follows the rule for well-formed input, refuses a foreign curve, a differing fixed level, a bad path or list, and never panics, for a scope list of any length and paths of up to 16 steps. [PROVED: allows_equals_the_rule_for_a_scope_list_of_any_length, an_entry_is_read_by_the_rule]
- P2.2 The `ScopedKeyAccess` encoder gives the island the app's scopes. [TESTED: ScopedKeyAccessEncodingTest, ScopedKeyAccessDifferentialTest] [accepted 2026-12-05]
- P2.3 The `keyScopeAllows`, `registryManifestRule` and `registrySharedRule` exports pass their arrays unchanged. [PROVED: key_scope_export_passes_its_arguments_unchanged, key_scope_export_refuses_a_null_or_unreadable_array, registry_manifest_export_passes_its_arguments_unchanged, registry_manifest_export_refuses_a_null_or_unreadable_array, registry_shared_export_passes_its_arguments_unchanged, registry_shared_export_refuses_a_null_or_unreadable_array]
- P2.4 `ScopedKeyAccess` throws before its delegate sees a `publicKey` or signing call whose curve and path the island does not allow. [TESTED: ScopedKeyAccessTest] [accepted 2026-12-05]
- P2.5 `appSign` hands a signer the wallet's keys inside a `ScopedKeyAccess` with that signer's scopes: an approved EVM request for a key outside the EVM scopes fails with `KeyScopeViolation`. [TESTED: aRequestForAKeyOutsideTheEvmScopeIsRefusedByTheKeyAccessWhenItWasApproved] [accepted 2026-12-05]
- P2.6 The keys of `bitcoinReviewKeys` refuse the named test's keys outside the Bitcoin key scopes, and a text rule finds `val keys = bitcoinReviewKeys(` in `bitcoinReview` and no unscoped key holder. [GUARDED: check-key-access-callers.sh, theReviewReadsKeysOnlyInsideTheBitcoinKeyScope] [accepted 2026-12-10]
- P3.1 `KeyAccess` has no member that returns a private key, the seed or the mnemonic. [ARGUED] [accepted 2026-12-05]
- P3.2 As the tree stands, chain code that names a key holder does not compile. At check time the build fails if a chain module's project dependencies reach a module outside `chains/`, `core/` and `abi`. [COMPILED: WalletKeyAccess, SingleKeyAccess, StoredKeyAccess, allowedForChains]
- P3.3 No shipped chain file reaches a key holder by reflection or uses a signing primitive. [GUARDED: check-key-access-callers.sh, check-chains-dependencies.sh] [accepted 2026-12-05]
- P4.1 A chain app signs only through the three `KeyAccess` signing calls, which `ScopedKeyAccess` checks before it delegates. [GUARDED: check-key-access-callers.sh] [accepted 2026-12-05]

### Outside Facts

- O1 (P2, P4) The BIP-32, SLIP-10, secp256k1 and Ed25519 code of the libraries Lensly calls: it derives and signs as called. [ASSUMED] [accepted 2026-12-05]
- O2 (P3) Gradle's dependency model: a module that is not a dependency stays off the compile classpath. [ASSUMED] [accepted 2026-12-05]

## Notes

Notes explain. They are not claims, and nothing below is evidence.

- Out of scope: the derivation and signing arithmetic of each curve (BIP-32, SLIP-10, secp256k1, Ed25519), which O1 names; Lumio code; what a chain does with a signature.
- Island signatures: `scope::allows(curve: u32, path: &[u32], scopes: &[u64]) -> bool` in `islands/src/scope.rs`; `registry::check_manifest` and `registry::check_shared` in `islands/src/registry.rs`, each returning the first broken rule and where it breaks.
- Scope encoding: a path step is its BIP-32 form (bit 31 = hardened). A scope entry is its curve code, its number of levels `n`, then `n` levels; a wildcard level sets bit 32.
- P2.1 bounds, from the harness module of `scope.rs`: a scope list has any length up to `i32::MAX`, the longest Java array, and a path of more than 16 steps is refused. The second harness proves what one entry is and when it covers the path; the first proves the walk over every entry through a loop invariant, with `entry` replaced by what the second proves.
- P1.8 (spec 2.2 rule 9, #1983): the flag is the `ok` word of a network, which `encodeManifest` writes after the curve masks. The harness takes words of any length up to `i32::MAX` and any network whose `ok` word the words hold and is not 1 (Kotlin writes 0); `check_manifest` refuses by rule 9 at the first such network and never calls the rules 1 to 4, 7 and 8 (`check_key_rules`, stubbed by a spy that records the call). The walk over the `ok` words is proved through a loop invariant over two probe networks. `rule_nine_changes_nothing_when_every_flag_is_set` proves that any other verdict is the one `check_key_rules` gives for the same words. P1.9: the island decides only on the flag, so which coin types a namespace allows is `COIN_TYPES_BY_NAMESPACE` in Kotlin; its test is `ChainRegistryTest.rejectsACoinTypeItsNamespaceDoesNotAllow`, cited by class because the name lookup of `check-fs-claims.sh` reads the `/*` of a wildcard path in that test as a comment start. Bites (2026-12-07): without the rule 9 branch of `check_manifest` the P1.8 harness fails; with every flag written as 1, `rejectsACoinTypeItsNamespaceDoesNotAllow` fails.
- P1.1 to P1.3 bounds come from the harness module of `registry.rs` (`NETWORKS = 3`, `LEVELS = 6`). `check_manifest_never_panics_on_any_words` runs nightly (`islands/kani-nightly.txt`).
- P1.5 argument: each loop body is one of the proved predicates and reads only the item at its own index, so the first refusal is the first broken rule in the order `ChainRegistry` checks. Composition harnesses ran past 20 minutes and are not in the tree. Tests: `ChainRegistryIslandDifferentialTest` (1000 seeded sets) and `ChainRegistryKeyScopePropertyTest` (2000 seeded sets).
- P3.2: the key holders are `WalletKeyAccess` and `SingleKeyAccess` (`:shared`) and `StoredKeyAccess` (`:app`). The first sentence is what the compiler refuses with the dependencies declared today. The second is the `gradle.projectsEvaluated` check of the root `build.gradle.kts` (the FS-657 block). Check time is the moment that callback runs: after every project is evaluated, and before any callback that a module's own build file registers for the same event. The check follows the project dependencies declared at check time in every bucket of a chain module, then in the buckets of each module reached whose name does not start with `test` or `androidTest`. A dependency added after check time is not read: in a judge run (2026-12-05) a `gradle.projectsEvaluated` callback in `chains/evm/wallet/build.gradle.kts` added `:tools:registry-pack`, the build passed, and chain code compiled against it. So no line claims that chain code cannot name a key holder after a build edit.
- P3.3 and P4.1: reflection from a computed name, and a raw key read through an accessor other than `withPrivateKey` outside `chains/`, are not matched by the text rules; an allowlisted file in `key-access-callers.txt` is exempt as a whole.
- P3.1: a `KeyAccess` member with a default body that returns key material compiles, and every implementer inherits it; the raw-key rule of
  `check-key-access-callers.sh` matches only the name `withPrivateKey`. The line is read from the interface.
- P1.7 and P2.4 are the Kotlin steps that act on the island's answers: `checkKeyScopes` and `checkSharedKeys` of `ChainRegistry` throw the
  refusal, and `ScopedKeyAccess.requireInScope` throws `KeyScopeViolation`. P1.7's tests in `ChainRegistryTest` are
  `rejectsKeyPathsThatBreakRulesOneToFour` and `rejectsOverlappingKeysOnOneCurveUnlessTheAppsLinkThem`; P2.4's in `ScopedKeyAccessTest`
  are `refusesEachPathJustOutsideThePrefixBeforeTheDelegateSeesIt` and `checksEverySigningCallNotOnlyPublicKey`. Bites (2026-12-05):
  without either `throw`, or with `requireInScope` only reporting, those tests fail.
- P2.5 is the wrap in `VaultSignPorts.appSign` (`ScopedKeyAccess(signer.manifest.keys, keys)`). `VaultSignPorts.kt` is listed in `key-access-callers.txt`, so `check-key-access-callers.sh` does not read it: P4.1's text search says nothing about this step. Bite (2026-12-05): with `val scoped = keys` the named test fails, and the guard and `ScopedKeyAccessTest` still pass. The test is one EVM case; the same line serves every app.
- P2.6 is the wrap in `WalletStore.bitcoinReviewKeys` (`ScopedPublicKeyAccess(bitcoinManifest.keys, WalletKeyAccess(seed))`), which `WalletStore.bitcoinReview` hands to `BtcSigner` (chain code) for the review, before any approval exists (#2656). `ScopedPublicKeyAccess` makes the same check as `ScopedKeyAccess` and has no signing member (#2658, FS-656 P3.5). The test asks those keys for a Solana, an Algorand and an Ethereum key and for secp256k1 paths outside the Bitcoin scopes, each refused with `KeyScopeViolation`, and for a receive and a change key of each purpose and coin type, each the wallet's own key. Bite (2026-12-07): with `bitcoinReviewKeys` returning `WalletKeyAccess(seed)` the test fails. That `bitcoinReview` calls `bitcoinReviewKeys` is checked only by rule bitcoin-review-keys of `check-key-access-callers.sh`, a text guard: the review asks only for keys under the stored account path, so no test can tell scoped from unscoped keys. Bite (2026-12-08): with `val keys = WalletKeyAccess(seed)` in `bitcoinReview` the test still passes and the guard fails. Signing a Bitcoin request goes through `appSign` and the scoped keys (P2.5).
- Bite checks: letting `covers` (`islands/src/scope.rs`) accept a path one level short makes `an_entry_is_read_by_the_rule` fail. Earlier bites are recorded in the merged PRs of #657.
- Earlier prose (Purpose, State, Postconditions, Traceability, Trusted Base, Status) is deleted; git history keeps it.
