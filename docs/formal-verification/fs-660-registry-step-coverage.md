# FS-660: Registry Step Coverage

## FS-660-SC Step Coverage Check

### Purpose

The registry turns each approved contract call into the plain-language steps the owner reviews before signing. The steps of a call are shown only when they account for it: the call has at least one step line or warning, and every value the call decodes is read by a step or left out with a stated reason. Steps that are warnings with no line show no value, so they are not held to the second condition. The decision is the run-time check `StepLedger.verdict` in `chains/evm/signer`, which calls the island `check` in `islands/src/steps.rs` through `Islands.stepsCheck`. `ShownSteps.of` shows the call as unreadable whenever the answer is not 0, and the review holds only a `ShownSteps`.

This specification covers the four properties of issue #660 for the registry's step mapping:

- Property 1, every call Lensly describes is one step tree. A call that is not a batch is one action. A batch (Universal Router commands, SwapRouter02 multicall calls, V4 actions, Bulker actions, Lido withdrawal requests) has exactly one step per item of the decoded list it reads. Each action's step is exactly one line, or, when Lensly cannot read that action, its warnings and no line. COMPILED (`Step` sealed type, `Step.Batch.each`) plus POST-1 (PROVED, at least one line or warning per call).
- Property 2, every decoded word or bytes value is shown in a line by a named display function, or left unshown with a stated reason, in steps that show a line. A reason is either an `Exemption` (its caution row "<Value> not shown. <reason>") or a `Default` (a value that holds its one no-effect value, such as a price limit of 0: no row, and FS-660 lists every `Default`). A bytes value that holds ABI arguments, a call's selector and arguments, or one byte per action (a decoded container) is shown through the values decoded from its own bytes. Island rule PROVED (POST-1, POST-2); ledger registration COMPILED (#2136); "read means shown" COMPILED after T3e: a value counts as read only when a line of the checked steps holds it in its text or one of its warnings (`Step.Line.Builder.shown`, `warningShowing`) or, for a container, while the values decoded from its own bytes are in the ledger (`StepValue.arguments`, `call`, `eachByte`), and `Default` is checked against its value.
- Property 3, no amount is counted twice. Proved for the router ledger's rule in `islands/src/router.rs` (POST-5 and POST-6): each amount a step leaves in the router is added once, a later step takes out at most what is held, and what is still held is reported as leftover (LEFTOVER). Every op a router command appends is appended by `StepCall.apply` from one `RouterEffect`, and the registry's router steps record their ops in `RouterLog` (`chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepCall.kt`), which the island replays; `ShownSteps.of` reads the leftover from that log. COMPILED: the op helpers and the call's router log are private to `StepCall`, so no code outside it appends to a call's log or reads it except through `routerReport`. The native coin sent with the call is one KEEP appended by `keepSent`. The effect each Uniswap command maps to is TRUSTED as a model of the named Uniswap contracts (Trusted Base). A call the island refuses (more distinct tokens than its slots, a sum beyond 320 bits, or a malformed log) is shown as unreadable. `RouterLedgerDifferentialTest` checks the island's answers against the held map it replaced, one op per action, and `SwapRouterStepsTest`, `UniversalRouterStepsTest`, `V4SwapStepsTest` and `StepLedgerTest` test the amounts each command's effect appends. The batch sum is the island's `sums_to`, called as `routerSumsTo` by `FundedBatch.of` (`chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/Checked.kt`). COMPILED: `EvmReview.checkCalls` reviews a batch only as a `FundedBatch`, whose constructor is private, so no batch whose calls name their values is reviewed unless their exact sum is the value it receives; `EvmReviewTest.anAggregate3ValueBatchWhoseValuesWrapPast256BitsIsRefused` tests a batch whose values wrap past 256 bits.
- Property 4, an unsupported call is shown as unsupported rather than skipped. Proved for the island, which never accepts steps that no describer produced. The unreadable line is COMPILED (INV-1).

### State

- The island is a pure, stateless, deterministic function: `check(decoded, consumed, exempt, line_count, warning_count, described) -> u32`.
- Inputs:
  - `decoded`, a list of `u32` ids: one per word or bytes value the call decodes, in decode order.
  - `consumed`, a list of `u32` ids: the values a step reads.
  - `exempt`, a list of `u32` ids: the values a step leaves unshown with a stated reason.
  - `line_count` and `warning_count`, `u32`: the number of step lines and of warnings.
  - `described`, `bool`: whether a describer produced the steps.
  The island sees only ids and counts, never the text of a step.
- Output: `u32`. 0 when the steps may be shown. Otherwise the bits of the reasons they may not: `NOT_DESCRIBED` (1), `NO_LINES` (2), `UNREAD` (4) and `UNKNOWN_ID` (8). No other bit is set.

### Preconditions

- None on the inputs. The island is total: any lists, including empty ones, and any counts.
- The ids are compared only for equality and membership, so the proof does not depend on how the ids are numbered.

#### Guaranteed by Callers, Not Relied on by the Proof

- `StepLedger` in `chains/evm/signer` gives each word or bytes value its own id, numbered in decode order. An array or tuple is not a value of its own. A nested decode that a describer abandons is rolled back, so its values are neither read nor counted (`StepLedger.nested`).
- `ShownSteps.of` maps a non-zero answer to the single unreadable line, with no warnings (INV-1).

### Postconditions

Let `Rule(D, C, E, lines, warnings, described)` mean that `described` holds, that `lines` is at least 1 or `warnings` is at least 1, that every id of `D` is in `C` or in `E` unless the steps are warnings with no line (`lines` is 0 and `warnings` is at least 1), and that every id of `C` and of `E` is in `D`.

- POST-1: `check(D, C, E, lines, warnings, described)` is 0 exactly when `Rule` holds.
- POST-2: `UNREAD` is set exactly when an id of `D` is in neither `C` nor `E`, and the steps are not warnings with no line. `NOT_DESCRIBED` is set exactly when `described` is false. `NO_LINES` is set exactly when `lines` and `warnings` are both 0. `UNKNOWN_ID` is set exactly when an id of `C` or of `E` is not in `D`. No other bit is set.
- POST-3: when `described` is false, the answer is never 0, whatever the ids and counts are.
- POST-4: the call returns for every input, with no panic, and its answer is 0 or a combination of the four reason bits.

The router ledger (`islands/src/router.rs`) has its own postconditions. A log is a sequence of ops on a ledger that starts empty; each op names a token, and `WRAP_ETH` also names the native coin.

- POST-5, per-op rules: an op changes the entry of its token by the rule of FS-660 1.3 (`change` for every op but `WRAP_ETH`, and `wrap` for `WRAP_ETH`, which also changes the native coin's entry). The amounts the op deposits, removes and drops for that entry balance: what the entry showed, plus what the op deposited, is what it shows afterwards, plus what the op removed and dropped. `apply` writes that entry and no other, and sets OVERFLOW exactly when a token with no entry needs a free slot and none is free, or a known sum does not fit in 320 bits. A log is malformed, and refused with MALFORMED, when an op code is unknown or a `WRAP_ETH` names the native coin.
- POST-6, accounting (INV-C): for every log that sets neither OVERFLOW nor MALFORMED, of any length, and every token t: deposited(t) = removed(t) + held(t) + dropped(t). The three sums run over the ops of the log in exact arithmetic, and held(t) is what the ledger shows for t after the log. LEFTOVER is set exactly when some entry is present after the ops.

How these relate to issue #660:

- Property 1 has two parts. Exactly one step per action is COMPILED: `Step.Batch.each` gives a batch one step per item, and each action's step is one `Step.Line` or one `Step.Unread`. POST-1 is PROVED: every call has at least one line or warning. The island checks only that there is at least one, not how many. A describer may show several steps for one call, for example one for each action of a batch.
- Property 2 is POST-1 and POST-2 (`UNREAD`): no decoded value goes unshown without a reason, in steps that show a line. Steps that are warnings with no line show no value, so nothing in them can be misstated, and their warning carries the message. A bulker whose action and data counts differ is the case: it reverts before it reads any action, and its steps are its warning alone. Whether a value is an amount, a token or a recipient is the describers' job and is checked by their unit tests; that a line names each value it reads is COMPILED (read means shown).
- Property 4 is POST-3. The Kotlin side maps every non-zero answer, including "no describer matched", to the unreadable line.

### Invariants

- INV-1: a non-zero answer shows the call as the unreadable line and no steps. COMPILED: the review's `Gap.Approved` holds a `ShownSteps` (`CallSteps.kt`), whose constructor is private. Only `ShownSteps.of` makes one with a describer's steps, and only when the island's step answer for the call's own ledger is 0 and its router log sets neither OVERFLOW nor MALFORMED; every other `ShownSteps` is `UNREADABLE`, the unreadable line and no steps. Bite check: constructing a `ShownSteps` outside its class does not compile, and dropping `verdict != 0` from `of` fails `StepLedgerTest.aDecodedValueThatTheStepsNeverReadIsShownAsUnreadable`.

### Verification Criteria

- Every POST has a Kani harness that reports VERIFIED within the bounds stated under Verification Method. The only `kani::assume` in the step harnesses is the bound on list lengths.
- A mutation of the rule makes a harness fail. Checked: changing `line_count == 0 && warning_count == 0` to `line_count == 0` in `islands/src/steps.rs`, the rule before warnings counted, makes `zero_exactly_when_every_condition_holds` and `the_other_reason_bits_are_set_for_their_own_causes` fail. Checked on a copy: removing the waiver for warnings with no line (`warnings_only` set to `false`), and extending it to steps that have a line (`warnings_only` set to `warning_count >= 1`), each make `zero_exactly_when_every_condition_holds` and `unread_is_set_exactly_when_a_decoded_value_is_unaccounted` fail.
- The Kotlin differential test `StepLedgerTest.theIslandGivesTheRuleOfTheLedgerForEveryInput` checks the island against a Kotlin copy of the rule on 20,000 seeded inputs.
- CI's `kani` step runs whenever a file under `islands/` changes, except for the harnesses that `islands/kani-nightly.txt` lists: those run nightly, in `kani-full`.

### Verification Method

- Kani bit-precise bounded model checking, with Kani 0.68.0 and the toolchain pinned in `islands/rust-toolchain.toml`. Every harness unwinds its loops 6 times (`#[kani::unwind(6)]`), and Kani's unwinding assertions check that the bound covers every iteration.
- Command: `cd islands && cargo kani`. CI runs it in the `kani` step. One harness: `cargo kani --exact --harness steps::proofs::<name>`.
- Bounds:
  - Ids: each id is one of the 16 values 0 to 15 (`any_id`).
  - Lists: `decoded`, `consumed` and `exempt` each hold up to four ids (`BOUND = 4`).
  - Counts and flags: `line_count` and `warning_count` are any `u32`, and `described` is any `bool`.
- Harnesses:
  - (a) POST-1: `zero_exactly_when_every_condition_holds`.
  - (b1) POST-2, `UNREAD`, not set for warnings with no line: `unread_is_set_exactly_when_a_decoded_value_is_unaccounted`.
  - (b2) POST-2, the other bits: `the_other_reason_bits_are_set_for_their_own_causes`.
  - (c) POST-3: `steps_that_no_describer_produced_are_never_ok`.
  - (d) POST-4: `never_panics`.
- Why these bounds cover the rule, as an argument and not a machine proof:
  - The check compares ids only by equality and by membership, and it compares counts only with zero. It never orders or adds ids, and it never adds or subtracts counts.
  - Ids: the three lists hold at most 12 entries between them, so at most 12 distinct ids occur. Renaming those ids in order of first appearance keeps every equality and maps the input onto ids 0 to 11, which the 16 values cover. The answer depends only on equalities, so a proof over 16 values holds for every `u32` id.
  - Lists: each condition is an AND or an OR over the entries of a list, of a test that depends only on the entry and on membership in the other lists. Longer lists run the same loops. The proofs cover lists of up to four entries; the argument for longer lists is this one, not a machine proof.
  - Counts: the rule uses a count only as zero or not zero, so the proof over every `u32` value is complete.
- Supporting evidence, which is tested, not proved: the nine unit tests in `islands/src/steps.rs`; `StepLedgerTest`, which holds the differential test and the ledger rules (nested rollback, lists read through their values, exemptions that cover a list); and the describer tests (`BatchCallerStepsTest`, `BulkerStepsTest`, `CowStepsTest`, `ProtocolStepsTest`, `SwapRouterStepsTest`, `UniversalRouterStepsTest` and `V4SwapStepsTest`).

- Router ledger (POST-5 and POST-6): Kani 0.68.0 with `#[kani::unwind(50)]` on every router harness, because Kani compares arrays of `u64` byte by byte and the bound must exceed 40. Run one harness with `cargo kani --exact --harness router::proofs::<name>`.
  - POST-5, per entry: `keep_follows_its_rule`, `spend_takes_at_most_what_is_held` and `take_all_unknown_and_wrap_follow_their_rules` check `change` and `wrap` on every entry state (absent, unknown, or a known amount of any width), with the ledger full or not, and check that each op balances for its entry with the amounts the rule says it moves (`moves` and `wrap_drops` in the proofs, which read only the entries before the op).
  - POST-5, writes: the frame lemmas `apply_changes_only_the_slot_of_its_token` and `apply_wrap_changes_only_the_slots_of_its_two_tokens` show that `apply` changes at most the slot of the op's token (and, for `WRAP_ETH`, of the native coin), or the first free slot when the token has none, and leaves every other slot unchanged. The link lemmas `apply_writes_the_rule_result_into_its_slot` and `apply_wrap_writes_the_rule_result_into_its_slots` show that the entry written is the rule's entry and that the overflow flag rises exactly when the rule overflows.
  - POST-6, by induction over the length of the log, on `apply` itself. `replay` starts from `Table::empty()` and applies the ops in order with `apply`, and refuses the log at the first op `apply` refuses. Let deposited, removed and dropped be, for each token, the sums of the amounts the ops so far move for it by the rule of FS-660 1.3 (`moves_for` in the proofs), in exact arithmetic. Base: `replay_of_no_ops_holds_nothing` proves that the replay of no ops holds nothing for any token and has no overflow; the three sums are zero, so INV-C holds. Step: `apply_keeps_every_token_balanced` proves, for a ledger in any state (any entries, a token in more than one slot or not, the overflow flag set or not), any op of the seven kinds, any native coin and any token t, that `apply` accepts the op and never lowers the overflow flag, and that when no overflow is set after the op, what the ledger showed for t plus what the op deposited for t is what it shows for t afterwards plus what the op removed and dropped for t, in exact arithmetic. Adding that equation to INV-C before the op gives INV-C after it. The flag only rises, so a log that ends with no OVERFLOW had none after any of its ops, and the step applies to each op. The step holds for every ledger state, so the induction needs no other invariant. No bound on the length is needed: the three sums are exact integers, and every amount the ledger stores is exact, or the log is refused. The step took 282 s on the laptop (2026-12-01, load 6 to 8), so it runs nightly; the base takes under 4 s. They replace the four-op log harness, which gave no verdict in 3 h.
  - The rest: `leftover_is_exactly_a_present_entry` (LEFTOVER), `overflow_and_malformed_fail_closed` (overflow and malformed logs) and `amount_arithmetic_is_exact` (320-bit sums, comparison and difference, each against a model of its own: a six-limb sum with 128-bit carries, and the borrow of a limb-by-limb subtraction for the comparison).
  - The batch sum, for any number of amounts, by induction over the list. `sums_to` folds `add_to_sum` over the amounts, starting from `Some(0)`, and is true exactly when the result is `Some(total)`. Let S be the exact sum of the amounts so far. Invariant: the running value is `Some(S)` when S is below 2^320, and `None` otherwise. Base: `Some(0)`, and S is 0. Step, `add_to_sum_is_exact`, for any running value and any amount v: `None` stays `None`, which keeps the invariant because no amount is negative, so S + v is still at least 2^320; `Some(s)` becomes `Some(s + v)` exactly when the exact s + v is below 2^320, and `None` otherwise. So at the end `sums_to` is true exactly when S equals `total`. `sums_to_is_exact` also checks the whole function, its fold included, on lists of up to four amounts.
  - The flat parsers that the JNI exports call, for arrays of any length up to `i32::MAX` (a Java array is no longer): `report_flat_refuses_every_malformed_shape` and `sums_to_flat_refuses_every_malformed_shape` show that arrays of unequal length, amounts that are not 32 bytes per item, and a query amount or total that is not 32 bytes are refused (MALFORMED with LEFTOVER, or not equal); these two replace `report` and `sums_to` by any answer, which a refused shape never reaches. `op_at_reads_one_index_of_each_array` shows that op i is `kinds[i]`, `tokens[i]`, `flags[i] != 0` and the amount at i, and `amount_at_reads_32_big_endian_bytes` that the amount at i is the 32 bytes from 32·i read big-endian, byte for byte. `report_flat` passes `report` the list `(0..count).map(op_at).collect()`, and `sums_to_flat` passes `sums_to` the list `(0..count).map(amount_at).collect()`; that this list holds the items for 0 to count − 1 in order is the Rust core library's (Trusted Base).
  - Assumptions: the amounts a call names are uint256 (the top limb is zero); the tokens of a ledger are distinct (the frame and link lemmas only; the accounting step holds for every ledger state); a `WRAP_ETH` names a token other than the native coin. `apply` refuses the other case as malformed; that refusal is a unit test (`a_wrap_of_the_native_coin_and_an_unknown_op_code_are_malformed`), not a proof.

### Traceability

| Item | Harness | Code |
| :--- | :--- | :--- |
| Property 1, one step per action | COMPILED: Step.Batch.each, Step.Line | Step.kt |
| Property 2, read means shown | COMPILED: Step.Line.Builder.shown, warningShowing, StepValue.arguments/call/eachByte, Default.holds | Step.kt, StepLedger.kt |
| POST-1, property 1 (at least one step) | `zero_exactly_when_every_condition_holds` | `islands/src/steps.rs` |
| POST-2, property 2 (`UNREAD`) | `unread_is_set_exactly_when_a_decoded_value_is_unaccounted` | `islands/src/steps.rs` |
| POST-2, the other reason bits | `the_other_reason_bits_are_set_for_their_own_causes` | `islands/src/steps.rs` |
| POST-3, property 4 | `steps_that_no_describer_produced_are_never_ok` | `islands/src/steps.rs` |
| POST-4 | `never_panics` | `islands/src/steps.rs` |
| POST-5, per-op rules, every entry state | `keep_follows_its_rule`, `spend_takes_at_most_what_is_held`, `take_all_unknown_and_wrap_follow_their_rules` | `islands/src/router.rs` (`change`, `wrap`) |
| POST-5, a write touches only its slot | `apply_changes_only_the_slot_of_its_token`, `apply_wrap_changes_only_the_slots_of_its_two_tokens` | `islands/src/router.rs` (`apply`) |
| POST-5, a write is the rule's entry | `apply_writes_the_rule_result_into_its_slot`, `apply_wrap_writes_the_rule_result_into_its_slots` | `islands/src/router.rs` (`apply`) |
| POST-5, overflow and malformed logs | `overflow_and_malformed_fail_closed` | `islands/src/router.rs` |
| POST-6, accounting (INV-C), any length | `replay_of_no_ops_holds_nothing` (base) and `apply_keeps_every_token_balanced` (step), by the induction in Verification Method | `islands/src/router.rs` (`apply`, `replay`) |
| POST-6, LEFTOVER | `leftover_is_exactly_a_present_entry` | `islands/src/router.rs` |
| Batch sum (`sums_to`), any number of amounts, and 320-bit arithmetic | `add_to_sum_is_exact` (step) and `sums_to_is_exact`, by the induction in Verification Method; `amount_arithmetic_is_exact` | `islands/src/router.rs` (`sums_to`, `add_to_sum`) |
| The flat parsers the JNI exports call, any length | `report_flat_refuses_every_malformed_shape`, `sums_to_flat_refuses_every_malformed_shape`, `op_at_reads_one_index_of_each_array`, `amount_at_reads_32_big_endian_bytes` | `islands/src/router.rs` (`report_flat`, `sums_to_flat`, `op_at`, `amount_at`) |
| Property 3 (no double count), the registry's wiring | COMPILED: the op helpers and the call's router log are private to `StepCall`; `ShownSteps.of` reads the leftover through `routerReport`; `RouterLedgerDifferentialTest` checks the island's answers. COMPILED: `EvmReview.checkCalls` takes a `FundedBatch` (private constructor; `FundedBatch.of` calls `routerSumsTo`) | `StepCall.kt` (`apply`, `RouterLog`), `CallSteps.kt`, `Checked.kt` (`FundedBatch`), `EvmReview.kt` (`checkCalls`) |

### Assumptions

- The JNI export `Java_app_airvault_core_islands_Islands_stepsCheck` in `islands/src/jni.rs` copies its three arrays with `copy_ints`, which uses `GetArrayLength` and `GetIntArrayRegion`, the JNI function table slots 171 and 203 that `keyScopeAllows` also uses. A null array is refused as not described, so the call is shown as unreadable. No proof covers the JNI layer; the JVM tests call the export.
- `StepLedger` registers every decoded word or bytes value once, and counts it read when a line of the call's steps shows it (`Step.Line.Builder.shown` writes it through a named `Display` into the line's text, or `Step.Line.Builder.warningShowing` into one of its warnings, such as the hook of a v4 pool, and `Step.Line` has a private constructor). An array or tuple is read through its values. A bytes value that holds ABI arguments, such as one Bulker action's data, is read through the values decoded from its own bytes: `StepValue.arguments(layout)` decodes them, registers each as a ledger value of its own that names it in `decodedFrom`, and the bytes value counts as read while they are in the ledger. Its bytes are exactly their encoding (`CheckedArguments.of` compares them), so a step that shows each decoded value shows every byte of it, and a value it leaves unshown leaves the call unreadable; when the step is rolled back (`StepLedger.nested`), its decoded values go and the bytes value is unread again. A bytes value that holds a call, one SwapRouter02 multicall item, is read the same way through its parts: `StepValue.call(layout)` registers its 4-byte selector as a word and then its arguments, and `CheckedArguments.of` checks that the rest of its bytes is exactly their encoding. The selector part is always a value of its own, so a call with no arguments (`refundETH`) counts only while its selector is shown; a SwapRouter02 line shows it by its first words ("Swap ", "Unwrap ", "Sweep ", "Refund "), the words of the branch that selector chose. A bytes value read one byte at a time, the `commands` of a Universal Router call or the `actions` of its v4 swap, is read the same way through its parts: `StepValue.eachByte()` registers one word per byte, whose low byte is that byte, so the parts in order are exactly its bytes, and each command's or action's line shows its part by its first words, a choice keyed on the exact byte. Each v4 action's line also shows the command part that ran the v4 swap, by the name of the pool manager, "Uniswap v4"; an empty list of actions shows it by the first words of its line, "No actions". A bytes value that holds nothing (no commands, no v4 actions, or a Permit2 transfer batch of an empty list) decodes to no part, and its line shows it by the words that say so (`Display.Empty`, which takes only those exact bytes). COMPILED: only the private constructor of `StepValue` sets `decodedFrom`, and only `arguments`, `call` and `eachByte` call it with the decoded values of their own bytes (bite: a value made with `decodedFrom` outside the class does not compile). COMPILED: `StepValue` (`StepLedger.Value`) registers itself in its ledger when it is made, by an exhaustive `when` over the sealed `AbiValue`, and `StepLedger.add` is private to the ledger, so no value exists that a ledger does not hold and none is added twice. `StepCall` registers its arguments in its constructor and keeps them private, and `ShownSteps.of` asks about that call's own ledger. A value's content is private: only the `peek` accessors return it, for a decision or a `Display`, and they mark nothing. Bite checks: calling `add` or reading a value's content outside the class does not compile, and a `when` that drops a kind of `AbiValue` does not compile.
- A describer that returns steps with no line but at least one warning describes the call, and its warnings stay in the review. Its values are not held to the read rule, because no value is shown. The Kotlin tests that pin this are `CowStepsTest.aPreSignatureOfAnotherAccountsOrderIsNotAStepAndWarns`, `CowStepsTest.aRevocationIsNotReadAndWarns`, `BulkerStepsTest.aBatchWhoseActionsAndDataDifferWarnsAndShowsNoStepLine`, `UniversalRouterStepsTest.aCountMismatchWarnsAndShowsNoSteps`, `SwapRouterStepsTest.aSwapWithAPriceLimitWarnsAsUnreadable`, `SwapRouterStepsTest.aFeeWiderThanAUint24WarnsAsUnreadable` and `BatchCallerStepsTest`.
- A decoded value may be left unread only by an exemption or a `Default` (below), and each exemption states its reason in the code:

| Value left unshown | Where | Reason stated in code |
| :--- | :--- | :--- |
| Revocation flag of a CoW pre-signature | `CowSteps.kt` | A revocation is not described: no revocation was in the transactions Lensly has vectors for. |
| Aave permit deadline, `v`, `r` and `s` | `ProtocolSteps.kt` | The pool checks the permit's deadline and signature, so the steps do not show them. |
| Pool address, the first argument of the four Aave gateway calls | `ProtocolSteps.kt` | The gateway does not use this argument, so the steps do not show it. |
| Lido claim hints (`items(1)`) | `ProtocolSteps.kt` | The hints are checkpoint indices the queue reads, not amounts, so the steps do not show them. |
| SwapRouter multicall deadline | `SwapRouterSteps.kt` | The router checks the deadline before it runs the calls, so the steps do not show it. |
| Universal Router execute deadline | `UniversalRouterSteps.kt` | The router checks the deadline before it runs the commands, so the steps do not show it. |
| Universal Router Permit2 signature | `UniversalRouterSteps.kt` | Permit2 checks the signature against the permit, so the steps do not show it. |
| Universal Router Permit2 nonce | `UniversalRouterSteps.kt` | Permit2 checks the nonce against its stored nonce, so the steps do not show it. |
| Universal Router Permit2 signature deadline | `UniversalRouterSteps.kt` | Permit2 checks the signature deadline when the permit is used, so the steps do not show it. |
| V4 pool tick spacing | `V4SwapSteps.kt` | The pool is named by its currencies and fee, so the steps do not show its tick spacing. |
| V4 hook data | `V4SwapSteps.kt` | The hook is shown by its address, and the steps do not show the data passed to it. |
| V4 native settle payer flag | `V4SwapSteps.kt` | A native coin comes from the router whoever is named as payer, so the steps do not show the flag. |

- A decoded value may also be left unshown as a `Default` (`StepLedger.kt`), when it holds the one value that changes nothing. A `Default` adds no caution row. `StepValue.unshownAsDefault` requires `Default.holds` for the value, and throws otherwise, so the call is unreadable rather than a value that changes the action left unshown; any other value is shown. Every `Default`:

| Default | Where | Text | Holds when |
| :--- | :--- | :--- | :--- |
| `PRICE_LIMIT_ZERO` | `SwapRouterSteps.kt`, single-pool `sqrtPriceLimitX96` | Price limit not shown. It is 0, no limit. | the word is 0 (a non-zero limit is not read) |
| `MINIMUM_ZERO` | `RouterEffect.kt`, SwapRouter02 unwrapWETH9 and sweepToken `amountMinimum`, Universal Router SWEEP and UNWRAP_WETH minimum, v4 TAKE_ALL `minAmount` | Minimum not shown. It is 0, no minimum. | the word is 0 (a non-zero minimum is shown as "(at least …)") |
| `RECIPIENT_SIGNER` | `RouterEffect.kt`, SwapRouter02 swap `recipient`, Universal Router v2 and v3 swap and WRAP_ETH `recipient` | Recipient not shown. It is the signing account. | the recipient pays the signer (`StepCall.paysSigner`: the signer, or the flag 0x…01 outside a batch); any other is shown as ", kept in the router" or ", sent to …" (a swap), or " in the router" or " for …" (a wrap) |
| `PAYER_ROUTER` | `RouterEffect.kt`, Universal Router v2 and v3 swap `payerIsUser` | Payer not shown. It is the router, which pays from the tokens it holds. | the flag is false (true is shown as ", paid by …") |
| `NO_HOOK` | `RouterEffect.kt`, v4 single-pool swap pool key `hooks` and v4 path PathKey `hooks` | Hook not shown. The pool has no hook. | the hooks address is the zero address (any other hook is shown in the warning "A pool hook at … runs its own code during this swap", once per distinct hook) |
| `PERMIT_NO_DETAILS` | `UniversalRouterSteps.kt`, PERMIT2_PERMIT_BATCH permit tuple (its spender and signature deadline) | Permit spender not shown. The permit holds no details, so it approves nothing. | the permit's details list is empty (any other permit shows its spender on each approval line) |
| `AAVE_REFERRAL_ZERO` | `ProtocolSteps.kt`, the referral code of Aave supply, borrow, supplyWithPermit, depositETH and borrowETH | Referral code not shown. It is 0, no referral, and it does not change the action. | the code is 0 (a non-zero code is shown as " (referral code …)") |
| `COMPOUND_ACCOUNT_CALLER` | `ProtocolSteps.kt`, Compound V3 supplyTo `dst` and withdrawFrom `src` | Account not shown. It is the account that calls the market. | the account is the caller (any other account is shown as " for …" or " of …") |
| `LIDO_REFERRAL_NONE` | `ProtocolSteps.kt`, Lido submit `referral` | Referral not shown. It is the zero address, no referral, and it does not change the stETH you get. | the referral is the zero address (any other is shown as " (referral …)") |
| `WITHDRAWAL_OWNER_NO_REQUEST` | `ProtocolSteps.kt`, Lido requestWithdrawals owner | Withdrawal owner not shown. No withdrawal is requested. | the amounts list is empty (a request shows its owner on each line) |

- Two values that the decided list named as exemptions are not exempt. The single-pool SwapRouter swap refuses a non-zero `sqrtPriceLimitX96` and leaves a zero one unshown as `Default.PRICE_LIMIT_ZERO`. The Bulker describer reads the comet address to name its Compound market, and refuses a market it does not know.
- The Kotlin copy of the rule in `StepLedgerTest` is a second reading of the same rule. It is not a proof of the copy.

### Trusted Base

The [shared trusted base](README.md#trusted-base-shared-by-every-proof) applies. This specification adds five entries of its own:

- the JNI function table slots 171 and 203, which the JVM tests check through the export;
- the Rust core library's `Iterator::collect` of `(0..count).map(f)`, which `report_flat` and `sums_to_flat` use to list f(0) to f(count − 1) in order, and `Iterator::fold` over a slice, which `sums_to` uses to apply `add_to_sum` to the amounts in order;
- the in-house ABI encoder `AbiDecoder.encode` (FS-656 trusts it too), only as a function of the decoded values: equal values encode to equal bytes, so the bytes a `CheckedArguments` compares are fixed by its values. Its agreement with the Solidity ABI is not needed here;
- the Kotlin describers, which choose the wording of the steps; no proof covers them, and only their unit tests check them;
- the router command-to-effect table (`StepCall.apply` over `RouterEffect`, `chains/evm/signer/src/main/kotlin/app/lensly/core/registry/RouterEffect.kt`), as a model of the named Uniswap contracts. Each branch cites the upstream file and lines it models at pinned commits: for SwapRouter02, Uniswap/swap-router-contracts v1.3.0 `c696aada49b33c8e764e6f0bd0a0a56bd8aa455f` (v1.1.0 `8fe4f086cee7c08f0bdb6ebe20c9ab615921c65f` has the same router contracts) and Uniswap/v3-periphery v1.3.0 `80f26c86c57b8a5e4b913f42844d4c8bd274d058` (v1.2.0 `42d7ed83c0608b210d89c1b9f115de682b3e6365` differs only in function visibility); for the Universal Router, the sources of the two deployments Lensly approves, Uniswap/universal-router `b122a8d2a5d5cdd616252e62cc5c112cb99b432d` (V2, `0x66a9893cc07d91d95644aedd05d03f95e1dba8af`) and `95f11c086593f5c45a6c0bf2fd22ae8e8b6ba764` (V1.2, `0x3fc91a3afd70395cd496c647d5a6cc9d4b2b7fad`), each branch citing both versions' lines (they model every command the same way; PAY_PORTION of 0 bips reverts on V1.2 only, and `UniversalRouterStepsTest` checks a whole portion on each); and for its v4 swap, Uniswap/v4-periphery `4d85e047e321d0c02134fec9044879c0cd00ea7d`, which the V2 source pins as `lib/v4-periphery` (v4-periphery has no release tags). The later Universal Router releases 2.1.2 (`802fe4c18f47300e0f183e2a42e9146ec2ea9fc3`) and 2.2.0 (`64027f3372aa235734207c4e05667204f6f927e1`) are other deployments, which Lensly does not approve, so they are not modelled.

### Out of Scope

- The wording and placement of steps and warnings, and the arithmetic that formats the amounts they show.
- Exemptions and `Default`s beyond the tables above. Each new one needs its own stated reason and its own review.

### Status

Proved except the open gaps below. POST-1 to POST-4 hold within the bounds above, and the five step harnesses report VERIFIED; POST-5 and POST-6 hold for the router ledger, within the bounds of the router harnesses in Verification Method, subject to the gaps below. Property 1 is COMPILED for exactly one step per action (`Step.Batch.each`, `Step.Line`), and POST-1 is PROVED (at least one line or warning per call). Property 2's rule is proved for the island, with the waiver for warnings with no line, and its registration and read marking in the ledger are COMPILED. Property 3 is proved for the island's rule (POST-5 and POST-6), and every router op is appended by `StepCall.apply` into the island's log (`RouterLog`), whose helpers are private to `StepCall` (COMPILED); the command-to-effect table is TRUSTED as a model of the Uniswap contracts (#2139 tracks proving it). Property 4 is proved for the island, and the unreadable line is COMPILED (INV-1). The `kani` step of CI reruns the proofs on every change to `islands/`, except the harnesses that `islands/kani-nightly.txt` lists, which run nightly in `kani-full`.

Known gaps (open issues that weaken a property above):

- #2157 (property 3, LEFTOVER): the nightly run of `leftover_is_exactly_a_present_entry` has not been confirmed to report within the nightly `kani` job's 60-minute limit.
- #2220 (property 2): a registry deadline (CoW `validTo`, Permit2 `sigDeadline`) is written to the minute, so the line that holds it does not show its seconds, yet the ledger counts it as read.
