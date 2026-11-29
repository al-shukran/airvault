# FS-660: Registry Step Coverage

## FS-660-SC Step Coverage Check

### Purpose

The registry turns each approved contract call into the plain-language steps the owner reviews before signing. The steps of a call are shown only when they account for it: the call has at least one step line or warning, and every value the call decodes is read by a step or left out with a stated reason. Steps that are warnings with no line show no value, so they are not held to the second condition. The decision is the run-time check `StepLedger.verdict` in `chains/evm/signer`, which calls the island `check` in `islands/src/steps.rs` through `Islands.stepsCheck`. `CallSteps.describe` shows the call as unreadable whenever the answer is not 0.

This specification covers the four properties of issue #660 for the registry's step mapping:

- Property 1, every supported call produces a review step. Proved as at least one step (a line or a warning), not exactly one.
- Property 2, no amount, token or recipient is left out of the steps. Proved for the island's rule, that every decoded value is read or exempt, in steps that show a line. The ledger's registration and reads are tested.
- Property 3, no amount is counted twice. Tested, not proved. `held` in `chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepCall.kt` (line 82) maps each token address to a `BigInteger` amount, or to null when the amount is unknown. The native coin sent with the call is held from the start (line 91). A step that leaves an amount in the router adds it to a known entry (line 186). A step that spends an amount removes the entry when the amount is at least the held amount, and otherwise stores the remainder (line 203). `spendFromRouterIfHeld` spends only when the held amount is at least the amount (line 209). An unknown entry is cleared only by a step that takes all of it (lines 196-198). The leftover flag is `held.isNotEmpty()` (line 175), and it raises the DANGER warning in `chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/EvmReview.kt` (line 621). So each amount a step leaves in the router is added once, a later step takes out at most what is held, and anything left is warned. It is not proved because the decision is unbounded `BigInteger` arithmetic keyed by token. One decoded amount is deliberately spent as ETH and kept as WETH (`UniversalRouterSteps.kt`, lines 309-310), which the id-based steps island does not model. A fixed-width island would have to refuse `uint256` values above its width, which is a behaviour change. It is tested by `SwapRouterStepsTest.ethSentWithAMulticallThatNoStepUsesIsLeftInTheRouter` and `SwapRouterStepsTest.aSwapPaidInWethSpendsOnlyTheEthItNeedsAndTheRestIsLeftUntilARefund` (lines 673-689), and by the `leavesInRouter` assertions in `UniversalRouterStepsTest` and `V4SwapStepsTest`.
- Property 4, an unsupported call is shown as unsupported rather than skipped. Proved for the island, which never accepts steps that no describer produced. The unreadable line is tested.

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
- `CallSteps.describe` maps a non-zero answer to the single unreadable line, with no warnings.

### Postconditions

Let `Rule(D, C, E, lines, warnings, described)` mean that `described` holds, that `lines` is at least 1 or `warnings` is at least 1, that every id of `D` is in `C` or in `E` unless the steps are warnings with no line (`lines` is 0 and `warnings` is at least 1), and that every id of `C` and of `E` is in `D`.

- POST-1: `check(D, C, E, lines, warnings, described)` is 0 exactly when `Rule` holds.
- POST-2: `UNREAD` is set exactly when an id of `D` is in neither `C` nor `E`, and the steps are not warnings with no line. `NOT_DESCRIBED` is set exactly when `described` is false. `NO_LINES` is set exactly when `lines` and `warnings` are both 0. `UNKNOWN_ID` is set exactly when an id of `C` or of `E` is not in `D`. No other bit is set.
- POST-3: when `described` is false, the answer is never 0, whatever the ids and counts are.
- POST-4: the call returns for every input, with no panic, and its answer is 0 or a combination of the four reason bits.

How these relate to issue #660:

- Property 1 is POST-1 with "at least one line or warning". The island does not count lines, so "exactly one review step" is not proved. A describer may show several steps for one call, for example one for each action of a batch. "Exactly one" is met as at least one shown step (POST-1, proved) plus no amount counted twice (property 3, tested); the spec does not prove that a call yields a single line.
- Property 2 is POST-1 and POST-2 (`UNREAD`): no decoded value goes unshown without a reason, in steps that show a line. Steps that are warnings with no line show no value, so nothing in them can be misstated, and their warning carries the message. A bulker whose action and data counts differ is the case: it reverts before it reads any action, and its steps are its warning alone. Whether a value is an amount, a token or a recipient, and whether the step that reads it names it, is the describers' job and is tested.
- Property 4 is POST-3. The Kotlin side maps every non-zero answer, including "no describer matched", to the unreadable line.

### Invariants

- INV-1: a non-zero answer shows the call as the unreadable line and no steps (`CallSteps.describe`). Tested, not proved.

### Verification Criteria

- Every POST has a Kani harness that reports VERIFIED within the bounds stated under Verification Method. The only `kani::assume` is the bound on list lengths.
- A mutation of the rule makes a harness fail. Checked: changing `line_count == 0 && warning_count == 0` to `line_count == 0` in `islands/src/steps.rs`, the rule before warnings counted, makes `zero_exactly_when_every_condition_holds` and `the_other_reason_bits_are_set_for_their_own_causes` fail. Checked on a copy: removing the waiver for warnings with no line (`warnings_only` set to `false`), and extending it to steps that have a line (`warnings_only` set to `warning_count >= 1`), each make `zero_exactly_when_every_condition_holds` and `unread_is_set_exactly_when_a_decoded_value_is_unaccounted` fail.
- The Kotlin differential test `StepLedgerTest.theIslandGivesTheRuleOfTheLedgerForEveryInput` checks the island against a Kotlin copy of the rule on 20,000 seeded inputs.
- CI runs `cargo kani` whenever a file under `islands/` changes.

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
- Supporting evidence, which is not proof: the nine unit tests in `islands/src/steps.rs`; `StepLedgerTest`, which holds the differential test and the ledger rules (nested rollback, lists read through their values, exemptions that cover a list); and the describer tests (`BatchCallerStepsTest`, `BulkerStepsTest`, `CowStepsTest`, `ProtocolStepsTest`, `SwapRouterStepsTest`, `UniversalRouterStepsTest` and `V4SwapStepsTest`).

### Traceability

| Item | Harness | Code |
| :--- | :--- | :--- |
| POST-1, property 1 (at least one step) | `zero_exactly_when_every_condition_holds` | `islands/src/steps.rs` |
| POST-2, property 2 (`UNREAD`) | `unread_is_set_exactly_when_a_decoded_value_is_unaccounted` | `islands/src/steps.rs` |
| POST-2, the other reason bits | `the_other_reason_bits_are_set_for_their_own_causes` | `islands/src/steps.rs` |
| POST-3, property 4 | `steps_that_no_describer_produced_are_never_ok` | `islands/src/steps.rs` |
| POST-4 | `never_panics` | `islands/src/steps.rs` |
| Property 3 (no double count) | none, tested | `StepCall.kt` (`held`), `StepLedger.kt` |

### Assumptions

- The JNI export `Java_app_airvault_core_islands_Islands_stepsCheck` in `islands/src/jni.rs` copies its three arrays with `copy_ints`, which uses `GetArrayLength` and `GetIntArrayRegion`, the JNI function table slots 171 and 203 that `keyScopeAllows` also uses. A null array is refused as not described, so the call is shown as unreadable. No proof covers the JNI layer; the JVM tests call the export.
- `StepLedger` registers every decoded word or bytes value once, and marks it read when a step reads it through `StepValue` (`word`, `address`, `bool`, `hex` or `bytes`). An array or tuple is read through its values. This is tested, not proved (`StepLedgerTest` and the describer tests).
- A describer that returns steps with no line but at least one warning describes the call, and its warnings stay in the review. Its values are not held to the read rule, because no value is shown. The Kotlin tests that pin this are `CowStepsTest.aPreSignatureOfAnotherAccountsOrderIsNotAStepAndWarns`, `CowStepsTest.aRevocationIsNotReadAndWarns`, `BulkerStepsTest.aBatchWhoseActionsAndDataDifferWarnsAndShowsNoStepLine`, `UniversalRouterStepsTest.aCountMismatchWarnsAndShowsNoSteps`, `SwapRouterStepsTest.aSwapWithAPriceLimitWarnsAsUnreadable`, `SwapRouterStepsTest.aFeeWiderThanAUint24WarnsAsUnreadable` and `BatchCallerStepsTest`.
- A decoded value may be left unread only by an exemption, and each exemption states its reason in the code:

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

- Two values that the decided list named as exemptions are read rather than exempt, so no exemption applies. The single-pool SwapRouter swap reads `sqrtPriceLimitX96` and refuses a non-zero limit. The Bulker describer reads the comet address to name its Compound market, and refuses a market it does not know.
- The Kotlin copy of the rule in `StepLedgerTest` is a second reading of the same rule. It is not a proof of the copy.

### Trusted Base

The [shared trusted base](README.md#trusted-base-shared-by-every-proof) applies. This specification adds two entries of its own:

- the JNI function table slots 171 and 203, which the JVM tests check through the export;
- the Kotlin ledger and describers, which are tested, not proved.

### Out of Scope

- Property 1's "exactly one": the island does not count lines. Whether each line is the right step for its call is not proved.
- Property 3, no amount counted twice. Not proved. The Purpose list states what the router's `held` map (`StepCall.kt`) guarantees and why it is tested.
- The wording and placement of steps and warnings, and the arithmetic that formats the amounts they show.
- Exemptions beyond the table above. Each new exemption needs its own stated reason and its own review.

### Status

Partly proved. POST-1 to POST-4 hold within the bounds above, and the five harnesses report VERIFIED. Property 1 is proved as at least one step, not exactly one. Property 2's rule is proved for the island, with the waiver for warnings with no line, and its registration in the ledger is tested. Property 3 is tested, not proved. Property 4 is proved for the island and shown through the unreadable line, which is tested. The `kani` step of CI reruns the proofs on every change to `islands/`.
