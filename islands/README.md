# Islands

The Rust islands behind AirVault's proved decisions. The crate is `airvault-islands` (library `airvault_islands`) and has no
dependencies. What a proof means here, and the specifications, are in
[docs/formal-verification/README.md](../docs/formal-verification/README.md).

| File | What it holds |
| :--- | :--- |
| `src/fee.rs` | The Bitcoin fee warnings of `BtcFeeThresholds.warnings`, the fee rate and fee share the review shows (`fee_rate_tenths`, `fee_share_tenths`), and the Kani proofs in `#[cfg(kani)] mod proofs`. |
| `src/solana_fee.rs` | The Solana base fee, priority fee and max fee that `SolanaRequestReview` shows, and their Kani proofs. |
| `lean/AbiText.lean` | The text of one call-data word (FS-656 L6) reads back to the signed word. |
| `lean/AddressText.lean` | The full address text of a review row (FS-660 property 2): the grouped text shows every character of the address once and in order, and two addresses never show the same text. |
| `lean/Amounts.lean` | The amount text of a review row (FS-656 P2) reads back to the amount. |
| `lean/BulkerSteps.lean` | The step the Compound V3 bulker describer chooses for each action (FS-660). |
| `lean/BulkerText.lean` | The market symbol and the action label of a Compound V3 bulker line (FS-660 property 2): two markets on one network never show the same symbol, and two action words never show the same label. |
| `lean/Ceilings.lean` | The Lean 4 proof that `ceil_div` (`fee.rs`) and `lamports_rounded_up` (`solana_fee.rs`) are the exact ceilings and never wrap, for every input; the fee proofs replace them by that specification (FS-658). |
| `lean/ChoiceText.lean` | The text of a choice or an empty display (FS-660 property 2): two words that show the same text are one word, and every choice the shipped code builds has distinct texts. |
| `lean/Coverage.lean` | The field coverage count of a review, one number per field (FS-656 P1). |
| `lean/CowSteps.lean` | The step the CoW Protocol describer chooses for a pre-signature (FS-660). |
| `lean/DateText.lean` | The date text of a typed-data review row and of a #660 step (FS-656 P2). |
| `lean/Hex.lean` | The hex text of a review row (FS-656 P2). |
| `lean/IslandAnswers.lean` | The Kotlin mapping of the step and router answers (FS-660). |
| `lean/LabelledText.lean` | The note and EVM personal message texts (FS-656 P2) read back to the signed bytes. |
| `lean/LedgerFeed.lean` | What the step ledger and the router log pass the islands, the `RouterOp` codes, `toUint256` and the batch sum (FS-660). |
| `lean/LineShown.lean` | A line counts as shown only the values whose text it holds, and leaves a value unshown as a `Default` only where it holds (FS-660 property 2). |
| `lean/LockTime.lean` | The locktime text of a Bitcoin review row (FS-656 P2). |
| `lean/Pin.lean` | The source pins (#2328): each Lean proof's transcription still occurs in the shipped source. |
| `lean/ProtocolSteps.lean` | The effect the protocol describer chooses for each approved call (FS-660 property 2). |
| `lean/QuotedText.lean` | The typed-data string text (FS-656 T9) reads back to the signed string. |
| `lean/RouterPortion.lean` | What a router portion pays at full width (FS-660, #2459): `portion_of` returns exactly the known amount times the part over 10^18, which is at most the known amount, and no step wraps. |
| `lean/RowText.lean` | The Solana row text of a lookup-table account, a removed authority and instruction data (FS-656 P2). |
| `lean/ScriptText.lean` | The Bitcoin script text (FS-656 L1) reads back to the signed script. |
| `lean/SwapRouterSteps.lean` | The effect the SwapRouter02 describer chooses for each call (FS-660). |
| `lean/Tables.lean` | The fixed texts of the review name the value they show (FS-656 P2). |
| `lean/TokenText.lean` | The name of an account, the name of a token and the words of a Uniswap v3 path tell their values apart (FS-660 property 2). |
| `lean/UniversalRouterSteps.lean` | The steps the Universal Router describer makes of a call: one per command and per Permit2 detail, also with the allow-revert note (FS-660 property 1). |
| `lean/UnreadRollback.lean` | A router command that is not read leaves the router log as it was before it (FS-660 property 3). |
| `lean/V4OuterDecode.lean` | Lensly's outer decode of a V4_SWAP input (FS-660, #2573): the values it keeps are the ones whose ABI encoding is the input. |
| `lean/V4SwapSteps.lean` | The pairing of each v4 action with its params, and the step they become (FS-660 property 1). |
| `src/solana_offchain.rs` | The signer rule of a Solana off-chain message (FS-656, I15): `offchain_signers`, which accepts a message only when this account is its first signer and no later one, the unit tests, and the Kani proofs in `#[cfg(kani)] mod proofs`. |
| `src/transport.rs` | The acceptance rules of a sign request on Lensly and of a signature answering it on Lumio (FS-661), and their Kani proofs. |
| `src/vault.rs` | The vault's wipe decision (FS-655): `before_password`, `after_wrong_try` and `next_failures`, and the Kani proofs in `#[cfg(kani)] mod proofs`. |
| `src/delay.rs` | The failure delay (FS-655, threats 4 to 9): `wait_ms`, `elapsed_ms` and `remaining_ms` for the wait, the served time and the wait still to run, `cap_ms` and `delay_for`, the packed input (`from_longs`), the unit tests, and the Kani proofs in `#[cfg(kani)] mod proofs`. |
| `src/scope.rs` | The key-scope check of `ScopedKeyAccess` (`allows`) and its flat encoding, the unit tests, and the Kani proofs in `#[cfg(kani)] mod proofs`. |
| `src/registry.rs` | The key-scope construction rules of `ChainRegistry` (spec 2.2 rules 1 to 5, 7 and 8, FS-657 property 1): `check_manifest` for one app and `check_shared` for a set of apps, their flat encodings, the unit tests, and the Kani proofs in `#[cfg(kani)] mod proofs`. |
| `src/steps.rs` | The registry's step coverage check (FS-660): `check` and its four reason bits, the unit tests, and the Kani proofs in `#[cfg(kani)] mod proofs`. |
| `src/router.rs` | The router ledger of the registry's step coverage (FS-660 property 3): the ops and their rules (`change`, `wrap`), `report` and `report_flat`, the batch sum `sums_to` and `sums_to_flat`, the unit tests, and the Kani proofs in `#[cfg(kani)] mod proofs`. |
| `src/coverage.rs` | The field coverage of a review (FS-656 P1): `uncovered`, and the Kani proofs in `#[cfg(kani)] mod proofs`. |
| `src/approval.rs` | The sign-time approval check (FS-656 P3): `verdict`, which approves a request when its digest is the approved digest byte for byte, and the Kani proofs in `#[cfg(kani)] mod proofs`. |
| `src/pairing.rs` | The pairing codec's decisions on runs and ids (FS-661 P1): `continues_run`, `run_fits` and `is_canonical_uuid`; the room of Lumio's wallet record for a pairing's account names, `names_fit` and `record_bytes`, with their unit tests; and the Kani proofs in `#[cfg(kani)] mod proofs`. |
| `src/cbor.rs` | The canonical CBOR check of the request payloads, `check`, the unit tests, and the Kani proofs in `#[cfg(kani)] mod proofs`. See [FS-659](../docs/formal-verification/fs-659-canonical-encodings.md). |
| `src/jni.rs` | The JNI exports, one per island function: `btcFeeWarnings`, `acceptResponse`, `beforePassword`, `afterWrongTry`, `nextFailures`, `failureWaitMs`, `failureElapsedMs`, `failureRemainingMs` (each copies its `long[]` out, see `delay.rs`), `failureCapMs`, `failureDelayFor`, `keyScopeAllows` (it copies two arrays out and passes them on), `feeRateTenths`, `feeShareTenths`, `solanaBaseFee`, `solanaPriorityFee`, `solanaMaxFee`, `stepsCheck`, `coverageUncovered` (each copies its three `int[]` arguments out the same way), `approvalVerdict` (it copies its two `byte[]` digests out the same way), `cborCheck` (it copies its byte array out the same way), `registryManifestRule` and `registrySharedRule` (each copies its `long[]` in and writes its location into a `long[4]`), `routerReport` and `routerSumsTo` (each copies its arrays out the same way), `continuesRun` and `isCanonicalUuid` (each copies its arrays out the same way), `runFits`, and `pairingNamesFit` (it copies its `int[]` out the same way). They marshal values and decide nothing. |
| `src/lib.rs` | The crate root. |
| `rust-toolchain.toml` | Pins rustc 1.98.1 and the two Android targets. rustup reads the pin from the working directory, so run cargo here. |

## Build

Run cargo from this directory, so that rustup applies the pin:

```sh
cargo build --release --locked
```

Gradle builds the host library for the JVM unit tests (`cargoHostBuild` in the root `build.gradle.kts`). Each app builds its Android
libraries (`cargoAndroidBuild` and `copyIslandsJniLibs`, from `gradle/islands-android.gradle.kts`) with the NDK clang of its pinned
`ndkVersion`, for `arm64-v8a` and `x86_64`.

## Prove

Kani 0.68.0 checks the proofs. Install it once, then run the proofs from this directory:

```sh
cargo install --locked kani-verifier --version 0.68.0
cargo kani setup
cargo kani --output-format=terse -j
```

Lean 4.35.0 (core only, no Mathlib) checks `lean/`, the divisions that the fee proofs replace by their specification: from this
directory, run `lean lean/Ceilings.lean` (`scripts/ci/run-step.sh lean` downloads the pinned release and checks its SHA-256).

The harnesses prove the following. For the Bitcoin fee (`fee.rs`): the bits equal the rules for every input, only the two defined bits are set, no input panics or overflows, a value exactly on a limit never warns, a higher fee never removes a warning, and two lemmas: for a positive amount, each limit's product never shrinks as the limit grows. With the bits-equal-rules harness, the lemmas prove that a higher limit never adds a warning (INV-4). Outside the money domain the fee rate and fee share shown are `i64::MAX`, above every limit. Inside it, the gap between a shown value and its limit, times the size or the amount, is not negative: the key-link lemmas of INV-5 and INV-6. Inside it, the shown values are the exact ceilings to a tenth, proved with `ceil_div` replaced by its specification, which `lean/Ceilings.lean` proves `ceil_div` meets (FS-658). For the Solana fees (`solana_fee.rs`): the base fee is the exact value capped at `u64::MAX`, and no input panics or overflows. The priority fee is the exact capped ceiling, proved the same way with `lamports_rounded_up` (FS-658). For the acceptance rules (`transport.rs`, FS-661): a request or a response is accepted exactly when every fact holds, each false fact sets its own bit, and only the defined bits are set. For a Solana or Algorand request (`accept_key_request`), the account is known exactly when its key is stored, the address matches exactly when none is named, the account is unknown, or the named key is that key, a malformed key list refuses, and the wallet reason is kept. For an EVM request (`accept_address_request`), the account is known exactly when its number is below the account count, and the address matches exactly when none is named, the account is unknown, or the named and derived addresses are the same 20 bytes. For a Bitcoin request (`accept_path_request`), the wallet, the one named account and the address paths of its claims are decided from the claims, and a malformed list refuses. For the Solana off-chain signer rule (`solana_offchain.rs`, FS-656), for every account key and every list of up to three signer keys: each reason bit is set exactly for its own cause, a message is accepted exactly when its first key is this account and no later key is, and a malformed account or list is refused. For the vault's wipe decision (`vault.rs`, FS-655): the answers equal their rules for every input, an unverified fact or the tamper count erases before the password, an erase count erases exactly when the count reaches it, an erase count outside 3 to 20 erases, the n-th wrong try erases and no earlier one does, the count only grows up to its cap, and no input panics or overflows. For the failure delay (`delay.rs`, FS-655, threats 4 to 9): the wait, the served time and the wait still to run equal their rules for every input, a reboot continues the served time, a forward wall-clock jump within one boot never serves more than the monotonic time, a backward wall-clock step never shortens the remaining wait, a count below the saved one gives the full cap and never shortens the remaining wait, a count raised without a reboot serves the monotonic time alone, the wait never exceeds the documented maximum for every cap the constructor admits, and no input panics or overflows. The [FS-658 specification](../docs/formal-verification/fs-658-fee-and-amount-arithmetic.md) gives the argument that composes the properties no single harness states (the key links, the money bound, the max fee and its monotonicity). For the key-scope decision (`scope.rs`, FS-657): `allows` equals the rule for every well-formed input within the bounds stated in `src/scope.rs` and in [FS-657](../docs/formal-verification/fs-657-key-scope-boundaries.md), a curve that no scope declares is refused, a fixed level that differs from its step refuses the path, an empty, overlong or malformed input is refused, and no input panics. For the step coverage decision (`steps.rs`, FS-660), for lists of any length JNI can pass and any ids: the answer is 0 exactly when the steps are described, have a line or a warning, name no other id, and read or exempt every decoded value unless they are warnings with no line; each reason bit is set exactly for its own cause, and UNREAD is not set for warnings with no line; a call that no describer produced is never shown; and no input panics. Each of its three loops is proved by a loop invariant at a probe index, and the layers compose with each callee replaced by its proved postcondition. For the router ledger (`router.rs`, FS-660 property 3): each op changes the entry of its token as the KDoc of its op constant states, leaves every other token as it was, for every entry state and whether or not the ledger is full, and the amounts it moves balance (what the entry showed plus what the op deposited is what it now shows plus what the op removed and dropped). The table applies that rule to the token's entry and writes nothing else, and one op on a ledger in any state keeps every token balanced, so a log without overflow balances for each token by induction over its ops from the empty ledger; LEFTOVER is set exactly when an entry is surely held, and MAY_STAY exactly when an entry is present and none is surely held (a part of a swap the pool may fill in part, which never becomes a sure leftover); a ninth distinct token that needs a free slot, or a sum above 320 bits, sets OVERFLOW, and a malformed log is refused; `sums_to` is exact for any number of amounts, by induction over the list; and `report_flat` and `sums_to_flat`, which the JNI exports call, refuse every malformed shape and read each op and amount from its own index, for arrays of any length JNI can pass. For the review's field coverage (`coverage.rs`, FS-656 P1), over lists of up to four field numbers each: the count is zero exactly when every decoded field is shown or excluded, it equals its spec, adding a shown or excluded field never raises it, adding a decoded field that nothing shows or excludes makes it positive, and no input panics. For the JNI reads (`jni.rs`, FS-656 P1 and FS-660), for a function table that behaves as the JNI specification states and arrays of any length: `copy_ints` and `copy_bytes` return exactly the Java array and refuse one whose copy leaves an exception pending; the `coverageUncovered` export passes its three arrays to `coverage::uncovered` unchanged and blocks a null array; and the `stepsCheck`, `routerReport` and `routerSumsTo` exports pass their arguments to the island unchanged, and pass it only the input it refuses when an array is null or unreadable, calling no JNI function while an exception is pending. For the sign-time approval (`approval.rs`, FS-656 P3), over digests of up to 32 bytes each: the verdict is approved exactly when the two digests are equal byte for byte, so a single differing byte in either digest is refused, digests of different lengths are refused, and no input panics. For the pairing codec's run and id decisions (`pairing.rs`, FS-661 P1): `continues_run` equals its rule for every head, next and run length, so a run that continues has its next index at the head's index plus the run length; `run_fits` equals its rule on the codec's domain (a first index up to 2^31 − 1 and a count up to 512); `is_canonical_uuid` equals the per-position rule for every id of up to 40 bytes; and `run_fits` returns for every input. For the room of Lumio's wallet record (`pairing.rs`, FS-661 P1), over up to four names: `names_fit` is the record's size rule, true exactly when every name is within 96 bytes and the record's fixed part, the wallet name, the base and each name with its length byte take at most 8192 bytes; and over aggregate counts, every pairing Lensly can make fits, given the limits of Lensly's own records that FS-661 names, so Lumio keeps every name as sent and refuses no code Lensly makes. For the canonical CBOR check (`cbor.rs`, [FS-659](../docs/formal-verification/fs-659-canonical-encodings.md)), for every input that JNI can pass (any length up to 2^31 − 1): every head is in its shortest form, each admitted value has exactly one accepted encoding, and non-shortest, indefinite and reserved heads are refused. `check` is a loop of `step`, and Kani proves, for every state that meets the walk's invariant, that a step never panics, keeps the invariant and moves forward; that it reads exactly one shortest head with its content and counts the items left; that with strict key order a map key is recorded only above the key before it; and that each refusal code names its rule. By induction on the steps, `check` returns, accepts exactly one item that fills the input and is the concatenation of the shortest encodings of its heads, and keeps every map's keys strictly increasing. The loops of `is_utf8` and `common_prefix` are proved by loop invariants.

Each harness reports VERIFIED. The proofs run in two tiers:

- The pull request gate (`scripts/ci/run-step.sh kani`, when a file under `islands/` other than `islands/lean/` or a Markdown file changes) runs every harness except the ones listed in [`kani-nightly.txt`](kani-nightly.txt) and [`kani-heavy.txt`](kani-heavy.txt), in parallel.
- The nightly workflow (`nightly.yml`, job `kani`) runs the gate's harnesses, then the listed ones (`scripts/ci/run-step.sh kani-nightly`), one at a time (`KANI_NIGHTLY_JOBS`): running several at once starved the runner of memory (#2037).

A harness goes in `kani-nightly.txt` when it takes longer than about 60 s on CI, one name per line, as `cargo kani list` prints it.

[`kani-heavy.txt`](kani-heavy.txt) holds the harnesses whose peak memory (13.5 to 14.9 GB each) is too close to the 16 GB GitHub runner's limit: the runner died on them even one at a time (#2037). No workflow runs them. They run by hand with `scripts/ci/run-step.sh kani-heavy` on a machine with 32 GB or more, one at a time. Each passed on a 64 GB laptop on 2026-12-03, and #2037 tracks reshaping them to fit the runner.

## Rules

- **No island logic in Kotlin.** Kotlin only maps the bits of an island to the values it shows. A new decision goes into an island,
  with a proof, and the Kotlin side calls it.
- **A rule change changes its proof in the same commit.** The spec in `fee.rs` states the rule; the implementation must match it for
  every input.
- **No dependencies.** The crate has no registry dependency, so the proofs cover this code alone and the build needs no network. The
  JNI export is written by hand.
