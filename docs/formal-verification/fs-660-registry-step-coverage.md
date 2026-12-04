# FS-660: Registry Step Coverage

## Claims

### Scope

- P1 Every supported contract call produces exactly one review step. — FULL as restated: one step per action of a call [accepted 2026-12-01]
- P2 No amount, token, or recipient is left out of the steps. — PART: a value may be left unshown with a stated reason (an Exemption row or a listed Default). [OPEN]
- P3 No amount is counted twice. — PART: restated as "Lensly's router ledger shows the call as clean only when its own log holds nothing for the router at the end; each op Lensly appends reaches the verdict once and in order; a step Lensly cannot read gives the must-tick DANGER". Lensly makes no claim that its log matches what a router does. The command-to-op table is Lensly's design, not a proved fact. The user decides at the warning. [OPEN]
- P4 An unsupported call is shown as unsupported rather than silently skipped. — FULL

### Our Code

- P1.1 Each step is one `Step.Line`, one `Step.Unread` or one nested `Step.Batch` over a decoded list. [COMPILED: Step.Line, Step.Unread, Step.Batch]
- P1.2 Every batch (router commands, v4 actions, multicall calls, Bulker actions, Lido requests, Permit2 batches) passes its decoded list, and item i is the step of item i. [PROVED: batchSteps_length, batchSteps_pairs_by_index, permitBatchSteps_length, permitBatchSteps_by_index, transferBatchSteps_length, transferBatchSteps_by_index, pairUp_pairs_by_index, multicallSteps_length, multicallSteps_by_index, bulkerBatch_length, bulkerBatch_pairs_by_index, bulkerBatch_none_when_counts_differ, lidoRequests_length, lidoRequests_by_index]
- P1.3 An unread action makes a V4_SWAP command or Bulker call one step, the first unread one with its check; the allow-revert note keeps each step's kind and one step per item. [PROVED: v4_describe_is_the_first_unread_action_or_the_batch, v4Steps_none_iff, bulker_describe_is_the_first_unread_action_or_the_batch, stepOfActions_is_firstUnreadOr, batchMap_one_step_per_item, noted_batch_one_step_per_item, noted_keeps_the_kind, noted_leaves, the_allow_revert_batch_has_one_step_per_command]
- P1.4 `items` and `eachByte` give the values of a decoded list in ABI order, and `mapIndexed` passes each item with its index in order. [ARGUED] [OPEN]
- P1.5 The step check answers 0 exactly when the call is described, has a line or warning, every decoded id is read or exempt (unless it shows warnings only) and no other id is named. [PROVED: zero_exactly_when_every_condition_holds]
- P1.6 The step check's list helpers find the first entry that is an id, test membership in either list and find the first id in neither, for lists of any length. [PROVED: position_is_the_first_entry_that_is_the_id, listed_is_true_exactly_when_the_id_is_in_either_list, first_unlisted_is_the_first_id_in_neither_list]
- P1.7 The step check returns for every input with no panic, and its answer is 0 or a combination of the four reason bits. [PROVED: never_panics]
- P1.8 The `stepsCheck` export passes its arrays unchanged and refuses a null or unreadable array, and its array copies return exactly the Java array. [PROVED: copy_ints_returns_exactly_the_java_array, copy_ints_refuses_when_an_exception_is_pending, copy_longs_returns_exactly_the_java_array, copy_longs_refuses_when_an_exception_is_pending, copy_bytes_returns_exactly_the_java_array, copy_bytes_refuses_when_an_exception_is_pending, steps_export_passes_its_arguments_unchanged, steps_export_refuses_a_null_or_unreadable_array]
- P2.1 A line or warning counts a value as shown only through a `Display.Identifying`, and a `Default` is checked against its value. [COMPILED: warningShowing, Identifying, unshownAsDefault]
- P2.2 `StepLedger.verdict` passes the island exactly the ids of the registered, shown and exempt values, and each container registers exactly the values decoded from its bytes. [PROVED: make_spec, nested_rolls_back, verdict_decoded, verdict_consumed, verdict_exempt, eachByte_registers_its_bytes, split_registers_two_parts, arguments_registers_exactly_its_decode, call_registers_exactly_its_selector_and_decode]
- P2.3 Equal token names are equal tokens, and equal v3 path texts are equal paths, for every registry. [PROVED: entries_symbolOf_injective, entries_v3PathText_injective, Entries.plain, uniqueSymbol_injective]
- P2.4 Equal account names are the same account after `paid`, and `paysSigner` is true exactly when `paid` gives the signer. [PROVED: who_injective, recipientName_same, destination_same, paysSigner_iff]
- P2.5 A line counts as shown only values whose text it holds, and a value is left unshown as a `Default` only where its `holds` is true. [PROVED: line_inv, noted_inv, unshown_only_when_holds, holds_iff, Default.mem_all]
- P2.6 Equal amount, percentage, fee, number and hex texts are equal values. [PROVED: stepAmount_identifies, stepAmount_injective, nativeAmount_identifies, wrappedAmount_identifies, allowance_injective, percent_injective, portion_injective, poolFee_injective, javaToInt_of_bits, raw_injective, hexDisplay_injective]
- P2.7 Equal address, spender, date and CoW order texts are equal values. [PROVED: fullAddress_injective, spenderName_injective, until_injective, untilClock_consistent, orderText_injective]
- P2.8 Equal market symbols, Bulker action labels, choice texts and empty texts are equal values. [PROVED: marketSymbol_injective, table_symbols_distinct, actionLabel_injective, choice_injective, every_choice_names_each_value_with_its_own_text, empty_injective]
- P2.9 A full address is shown in groups of 4 that keep every character of the address. [PROVED: group_lossless, groupsOf_groups]
- P2.10 The step check sets `UNREAD` exactly when a decoded id is neither read nor exempt and the steps show a line. [PROVED: unread_is_set_exactly_when_a_decoded_value_is_unaccounted]
- P2.11 The step check sets `NOT_DESCRIBED`, `NO_LINES` and `UNKNOWN_ID` for their own causes only. [PROVED: the_other_reason_bits_are_set_for_their_own_causes]
- P2.12 A Bulker action Lensly cannot read has its own check, named for it, and the review is not approved until that check is ticked. [PROVED: every_action_lensly_cannot_read_has_its_check, every_unread_action_is_named_for_its_check, no_approval_without_the_check_of_every_unread_action]
- P2.13 Two commands, calls or actions with the same effect in Lensly's describers show lines that differ in words. [TESTED: eachOfTwoCommandsThatCanDoTheSameThingTellsItsLineApart, eachOfTwoCallsThatCanDoTheSameThingTellsItsLineApart, eachOfTwoActionsThatCanDoTheSameThingTellsItsLineApart] [OPEN]
- P3.1 The leftover verdict is router::report over the op log; the JNI export passes its arrays unchanged. [PROVED: router_report_export_passes_its_arguments_unchanged]
- P3.1b Kotlin reads that answer only through Islands.routerLogReport and RouterReport.of. [COMPILED: routerLogReport, RouterReport]
- P3.2 report shows clean only when the ledger holds no entry. [PROVED: report_of_sets_each_bit_by_its_rule, leftover_is_exactly_a_surely_held_entry]
- P3.3 An op changes an entry only by its rule in change; only TAKE_ALL, SPEND, PAY_PORTION, SPEND_UP_TO and TAKE_UP_TO_ALL reduce one. [PROVED: apply_keeps_every_token_balanced, keep_follows_its_rule, spend_takes_at_most_what_is_held, a_spend_up_to_shows_what_surely_stays, a_part_that_may_stay_is_never_a_sure_leftover, a_portion_takes_out_what_the_router_pays]
- P3.4 A malformed log or an overflow shows the DANGER and never clean. [PROVED: overflow_and_malformed_fail_closed]
- P3.5 Each ledger helper appends exactly one op of its kind, and every appended op reaches the island in order. [PROVED: report_passes_every_op, append_inv, spendFromRouter_appends_one_spend, keepInRouterAmount_appends_one_keep, keepInRouterUnknown_appends_one_keep_unknown, emptyRouterOf_appends_one_take_all, spendUnknownFromRouter_appends_one_spend_unknown, wrapEthInstead_appends_one_wrap_eth]
- P3.6 A command that is not read leaves the log and the v4 debts as before it. [PROVED: unread_command_leaves_the_log, every_unread_program_leaves_the_log, v4Debt_is_its_own_commands]
- P3.7 The coin sent with a call is kept once. [PROVED: the_sent_coin_is_kept_once, nothing_is_kept_when_nothing_is_sent]
- P3.8 The router DANGER and caution rows come only from `ShownSteps.leavesInRouter` and `ShownSteps.mayStayInRouter`. [TESTED: EvmReviewTest] [OPEN]
- P3.9 A call to a Universal Router deployment or SwapRouter02 that is not described, or holds a step Lensly did not read, shows the router-leftover DANGER. [TESTED: RouterDescribeTest, RouterUnreadCasesTest, SwapRouterStepsTest, UniversalRouterStepsTest] [OPEN]
- P3.10 A call Lensly cannot decode in its canonical form is shown as "cannot read" with its tick and no steps. [ARGUED] [OPEN]
- P3.11 Only the companion of `ShownSteps` (`of`, `ofRouter`, `UNREADABLE` and `UNREADABLE_ROUTER`) makes a `ShownSteps`, which carries a call's steps and router report to the review. [COMPILED: ShownSteps]
- P4.1 When no describer produced the steps, the step check never answers 0. [PROVED: steps_that_no_describer_produced_are_never_ok]
- P4.2 Kotlin reads the island's answers as the sealed `StepsVerdict` and `RouterReport`, and the review holds a call's steps only as a `ShownSteps`. [COMPILED: StepsVerdict, RouterReport, ShownSteps]
- P4.3 `ShownSteps.of` shows a describer's steps only when they exist, the step answer is 0 and the router report is read; every other case is the unreadable line. [PROVED: shown_iff_zero, shown_iff, unreadable_when_the_answer_is_not_zero, unreadable_when_the_island_refuses_the_router_log, unreadable_when_a_router_bit_is_unknown, refused_when_the_island_refuses, refused_when_a_bit_is_unknown, read_reads_the_island_bits]

### Copies

- C1 (P2, P3) `islands/lean/LedgerFeed.lean` is a copy of `StepLedger.verdict`, the `StepValue` registrations and `RouterLog.report` with its one-op helpers. [GUARDED: pinCheck] [OPEN]
- C2 (P3) `islands/lean/UnreadRollback.lean` is a copy of `RouterLog`, `StepCall.nested`, `StepLedger.nested`, `v4Debt` and the command read in `stepOf`. [GUARDED: pinCheck] [OPEN]
- C3 (P1, P3) `islands/lean/SwapRouterSteps.lean` is a copy of the multicall batch of `SwapRouterSteps.kt` and of `StepCall.keepSent`. [GUARDED: pinCheck] [OPEN]
- C4 (P1) `islands/lean/UniversalRouterSteps.lean` is a copy of the command, Permit2 batch and allow-revert code of `UniversalRouterSteps.kt` and `Step.kt`. [GUARDED: pinCheck] [OPEN]
- C5 (P1) `islands/lean/V4SwapSteps.lean` is a copy of the action pairing and unread rule of `V4SwapSteps.kt`. [GUARDED: pinCheck] [OPEN]
- C6 (P1, P2) `islands/lean/BulkerSteps.lean` is a copy of the batch, unread rule and unread checks of `BulkerSteps.kt`. [GUARDED: pinCheck] [OPEN]
- C7 (P1) `islands/lean/ProtocolSteps.lean` is a copy of the Lido withdrawal request batch of `ProtocolSteps.kt`. [GUARDED: pinCheck] [OPEN]
- C8 (P2) `islands/lean/TokenText.lean` is a copy of the token, path and account texts of `StepCall.kt`, `Registry.kt` and `SwapRoutes.kt`. [GUARDED: pinCheck] [OPEN]
- C9 (P2) `islands/lean/LineShown.lean` is a copy of `Step.Line.Builder` and every `Default` of `StepLedger.kt`. [GUARDED: pinCheck] [OPEN]
- C10 (P2) `islands/lean/Amounts.lean` is a copy of the amount, percentage, portion, pool fee and raw displays of `Display.kt` and `StepCall.kt`. [GUARDED: pinCheck] [OPEN]
- C11 (P2) `islands/lean/Hex.lean` is a copy of `toHex` and `Display.Hex`. [GUARDED: pinCheck] [OPEN]
- C12 (P2) `islands/lean/AddressText.lean` is a copy of `Display.FullAddress`, `Display.Spender` and the address grouping. [GUARDED: pinCheck] [OPEN]
- C13 (P2) `islands/lean/DateText.lean` is a copy of `Display.Date` and `Display.CowOrder`. [GUARDED: pinCheck] [OPEN]
- C14 (P2) `islands/lean/BulkerText.lean` is a copy of the market symbol and action label displays of `Display.kt`, `ProtocolSteps.kt` and `BulkerSteps.kt`. [GUARDED: pinCheck] [OPEN]
- C15 (P2) `islands/lean/ChoiceText.lean` is a copy of `Display.Choice`, every `Display.Choice` site and `Display.Empty`. [GUARDED: pinCheck] [OPEN]
- C16 (P4) `islands/lean/IslandAnswers.lean` is a copy of `StepsVerdict.of`, `RouterReport.of`, `ShownSteps.of` and `ShownSteps.ofRouter`. [GUARDED: pinCheck] [OPEN]

### Outside Facts

- O1 (P1, P2) web3j `org.web3j:abi` 6.1.0: ABI decoding as called by `AbiDecoder`; Lensly takes its answer. [ASSUMED] [OPEN]

## Notes

Notes explain. They are not claims, and nothing below is evidence.

- Out of scope: how a router, pool, hook, lending market, token contract or chain acts on a call; whether Lensly's command-to-op table (`StepCall.apply` over `RouterEffect`) matches a router; the wording and placement of steps and warnings; Lumio code.
- Island signatures: `steps::check(decoded, consumed, exempt, line_count, warning_count, described) -> u32` in `islands/src/steps.rs`, with the reason bits `NOT_DESCRIBED` 1, `NO_LINES` 2, `UNREAD` 4 and `UNKNOWN_ID` 8; `router::report` and `router::sums_to` in `islands/src/router.rs`; the exports `stepsCheck`, `routerReport` and `routerSumsTo` in `islands/src/jni.rs`.
- Every `Exemption` states its reason in the code and adds a caution row; every `Default` is listed in `StepLedger.kt`, and `LineShown.lean` fails when the model and the Kotlin list differ.
- P1.4 is what the batch proofs of P1.2 take as given about the decoder and the Kotlin standard library.
- P3.9: `CallSteps.describe` knows a router by its address, whatever the selector; `ShownSteps.ofRouter` decides the DANGER in Kotlin from the answer of `ShownSteps.of`, so a step Lensly did not read takes no slot of the island's table, and a router call the island refuses still shows the DANGER beside the "cannot read" caution (#2590). It shows the steps `of` shows and changes only the two router flags; `IslandAnswers.lean` pins its text and proves nothing about it. Lensly's own reading that a router would revert is no exception.
- P3.10: P4.3 proves that a call with no steps is the unreadable line; that a call not in its canonical form gives no steps, and the tick, are not proved.
- The router ledger has more harnesses in `islands/src/router.rs` (per-op writes, the accounting induction, the batch sum `sums_to`, the flat parsers) and the batch-sum gate `FundedBatch`; no line above names them.
- The Lean files `UniversalRouterSteps.lean`, `V4SwapSteps.lean`, `V4OuterDecode.lean`, `SwapRouterSteps.lean`, `ProtocolSteps.lean`, `BulkerSteps.lean` and `CowSteps.lean` also hold theorems that compare Lensly's choices with a hand-written description of a contract (a `def` whose comment cites a `.sol` file). They are not claim lines.
- Bite checks are recorded in the merged PRs of #660 (among them #2535, #2537, #2546, #2558, #2564, #2565 and #2572) and in the pin checks of each Lean file.
- Earlier prose (Purpose, State, Preconditions, Postconditions, Invariants, Verification Method, Traceability, Assumptions, Trusted Base, Out of Scope and Status) is deleted; git history keeps it.
