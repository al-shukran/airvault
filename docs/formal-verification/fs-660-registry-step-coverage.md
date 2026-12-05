# FS-660: Registry Step Coverage

## Claims

### Scope

- P1 Every supported contract call produces exactly one review step. — FULL as restated: one step per action of a call [accepted 2026-12-01]
- P2 No amount, token, or recipient is left out of the steps. — PART: a value may be left out of the steps with a stated reason; it then has a line under the call's details, and its argument is shown there. [accepted 2026-12-05]
- P3 No amount is counted twice. — NOT: Lensly no longer counts amounts in a router. Every call to a listed contract shows the one must-tick DANGER, and the user decides there. Lensly keeps only a list of the token names a call's steps may leave in a router: more than 8 at once shows the call as 'cannot read'. [accepted 2026-12-05]
- P4 An unsupported call is shown as unsupported rather than silently skipped. — FULL

### Our Code

- P1.1 Each step is a `Step.Line`, a `Step.Unread` or a `Step.Batch`, and Kotlin code outside `Step.Line` and `Step.Batch` cannot call their constructors. [COMPILED: Step.Line, Step.Unread, Step.Batch]
- P1.2 In the Lean copies C3 to C7, every batch (router commands, v4 actions, multicall calls, Bulker actions, Lido requests, Permit2 batches) passes its decoded list, and item i is the step of item i. [PROVED: batchSteps_length, batchSteps_pairs_by_index, permitBatchSteps_length, permitBatchSteps_by_index, transferBatchSteps_length, transferBatchSteps_by_index, pairUp_pairs_by_index, multicallSteps_length, multicallSteps_by_index, bulkerBatch_length, bulkerBatch_pairs_by_index, bulkerBatch_none_when_counts_differ, lidoRequests_length, lidoRequests_by_index]
- P1.3 In the Lean copies C4 to C6, the first action that is a `Step.Unread` becomes the one step of its V4_SWAP command or Bulker call; the allow-revert note keeps each step's kind and one step per item. [PROVED: v4_describe_is_the_first_unread_action_or_the_batch, v4Steps_none_iff, bulker_describe_is_the_first_unread_action_or_the_batch, stepOfActions_is_firstUnreadOr, batchMap_one_step_per_item, noted_batch_one_step_per_item, noted_keeps_the_kind, noted_leaves, the_allow_revert_batch_has_one_step_per_command]
- P1.4 `items` and `eachByte` give the values of a decoded list in ABI order, and `mapIndexed` passes each item with its index in order. [ARGUED] [accepted 2026-12-05]
- P1.5 Given P1.6, the step check answers 0 exactly when the call is described, has a line or warning, and `first_unlisted` finds no decoded id unaccounted (unless warnings only) and no other id named. [PROVED: zero_exactly_when_every_condition_holds, first_unlisted_is_the_first_id_in_neither_list]
- P1.6 The step check's list helpers find the first entry that is an id, test membership in either list and find the first id in neither, for lists of any length. [PROVED: position_is_the_first_entry_that_is_the_id, listed_is_true_exactly_when_the_id_is_in_either_list, first_unlisted_is_the_first_id_in_neither_list]
- P1.7 Given P1.6, the step check returns for every input with no panic, and its answer is 0 or a combination of the four reason bits. [PROVED: never_panics, first_unlisted_is_the_first_id_in_neither_list]
- P1.8 The `stepsCheck` export passes its arrays unchanged and refuses a null or unreadable array, and its array copies return exactly the Java array. [PROVED: copy_ints_returns_exactly_the_java_array, copy_ints_refuses_when_an_exception_is_pending, copy_longs_returns_exactly_the_java_array, copy_longs_refuses_when_an_exception_is_pending, copy_bytes_returns_exactly_the_java_array, copy_bytes_refuses_when_an_exception_is_pending, steps_export_passes_its_arguments_unchanged, steps_export_refuses_a_null_or_unreadable_array]
- P2.1 `unshownAsDefault` throws for a value that does not hold its `Default`, for each of the 13 Defaults. [TESTED: StepLedgerTest] [accepted 2026-12-05]
- P2.2 In the Lean copy C1, for a ledger numbered from 0, `verdict` passes every registered id, as read exactly those a line shows or a value was decoded from, as exempt exactly the exempt and Default ones. [PROVED: verdict_decoded, verdict_consumed, verdict_exempt]
- P2.2b In the Lean copy C1, for a ledger numbered from 0, a value and a container (`eachByte` of bytes below 256, `split`, `arguments`, `call`) register exactly their decoded values and keep the numbering. [PROVED: make_spec, eachByte_registers_its_bytes, split_registers_two_parts, arguments_registers_exactly_its_decode, call_registers_exactly_its_selector_and_decode]
- P2.3 In the Lean copy C8, given O2 and O3, equal token names are equal tokens, and equal v3 path texts are equal paths, for every registry whose symbols hold no space and every network it holds. [PROVED: entries_symbolOf_injective, entries_v3PathText_injective, Entries.plain, uniqueSymbol_injective]
- P2.4 In the Lean copy C8, given O2, equal account names are the same account after `paid`, for a call whose signer and sender are addresses, and `paysSigner` is true exactly when `paid` gives the signer. [PROVED: who_injective, recipientName_same, destination_same, paysSigner_iff]
- P2.5 In the Lean copy C9, a value is left as a `Default` only where `holds` is true. [PROVED: unshown_only_when_holds, holds_iff, Default.mem_all]
- P2.5b `Builder.shown` appends the display's text of its value to the line and records that value once; `warningShowing` throws unless its values have one text and its warning holds it. [TESTED: aValueALineShowsHasItsTextInTheLine, aValueShownOnlyInAWarningCountsAsShown] [accepted 2026-12-05]
- P2.6 In the Lean copies C10 and C11, equal amount, percentage, fee, number and hex texts are equal values. [PROVED: stepAmount_identifies, stepAmount_injective, nativeAmount_identifies, wrappedAmount_identifies, allowance_injective, percent_injective, portion_injective, poolFee_injective, javaToInt_of_bits, raw_injective, hexDisplay_injective]
- P2.7 In the Lean copies C12 and C13, given O2 and O4, equal address, spender, date and CoW order texts are equal values. [PROVED: fullAddress_injective, spenderName_injective, until_injective, untilClock_consistent, orderText_injective]
- P2.8 In the Lean copies C14 and C15, given O2, equal market symbols, Bulker action labels, choice texts and empty texts are equal values, for a call whose sender is an address. [PROVED: marketSymbol_injective, table_symbols_distinct, actionLabel_injective, choice_injective, every_choice_names_each_value_with_its_own_text, empty_injective]
- P2.9 In the Lean copy C12, grouping a text adds only spaces (the text without its spaces is unchanged), and after the prefix every group has 1 to 4 characters and every group but the last has 4. [PROVED: group_lossless, groupsOf_groups]
- P2.10 Given P1.6, the step check sets `UNREAD` exactly when `first_unlisted` finds a decoded id neither read nor exempt and the steps are not warnings only (no line and at least one warning). [PROVED: unread_is_set_exactly_when_a_decoded_value_is_unaccounted, first_unlisted_is_the_first_id_in_neither_list]
- P2.11 Given P1.6, the step check sets `NOT_DESCRIBED` and `NO_LINES` for their own causes only, and `UNKNOWN_ID` exactly when `first_unlisted` finds a read or exempt id that is not decoded. [PROVED: the_other_reason_bits_are_set_for_their_own_causes, first_unlisted_is_the_first_id_in_neither_list]
- P2.12 In the Lean copies C6 and C17, each Bulker action Lensly cannot read has its own named check, or the whole call has one; the review is not approved until those checks are ticked. [PROVED: every_action_lensly_cannot_read_has_its_check, every_unread_action_is_named_for_its_check, no_approval_without_the_check_of_every_unread_action]
- P2.13 Two commands, calls or actions with the same effect in Lensly's describers show lines that differ in words. [TESTED: eachOfTwoCommandsThatCanDoTheSameThingTellsItsLineApart, eachOfTwoCallsThatCanDoTheSameThingTellsItsLineApart, eachOfTwoActionsThatCanDoTheSameThingTellsItsLineApart] [accepted 2026-12-05]
- P2.14 Under a described call's Details the review has one line, name and reason, for each `Exemption` and each `Default` its steps leave unshown; values with the same one share the line. [TESTED: aValueTheStepsDoNotShowIsALineUnderDetailsAndNotAWarning, aZeroMinimumIsALineUnderDetails, anAaveSupplyWithAPermitShowsOneRowForItsDeadlineAndOneForItsSignature] [OPEN]
- P2.15 A describer that throws while it reads an argument makes `CallSteps.describe` answer the unreadable steps: the one line that Lensly cannot read the call. [TESTED: aDescriberThatThrowsIsShownAsUnreadable] [OPEN]
- P3.6 In the Lean copy C2, a command that is not read leaves the held set and its overflow flag as before it. [PROVED: unread_command_leaves_the_held_set, unread_described_command_leaves_the_held_set]
- P3.7 In the Lean copy C3, the native coin sent with a call is added to the held set at most once, and only when value is sent. [PROVED: the_sent_coin_is_kept_once, nothing_is_kept_when_nothing_is_sent]
- P3.9 A transaction with a call or batch the signed list approves, read or not, shows the one must-tick listed-contract DANGER. [TESTED: aSwapRouterMulticallOfNoCallsThatSendsEthShowsTheListedContractWarning, aRouterCallLenslyCannotReadShowsTheListedContractWarning, everyOtherWayToReachAListedContractShowsTheOneWarningOnce] [accepted 2026-12-05]
- P3.10 A call to a listed contract whose calldata is not its canonical encoding is refused with its raw data, and nothing is signed. [ARGUED] [accepted 2026-12-05]
- P3.11 No Kotlin code outside `ShownSteps` can call its constructor. [COMPILED: ShownSteps]
- P3.12 A router call whose steps may leave more than 8 different tokens in the router at once, or that sends a value wider than 256 bits, is shown as 'cannot read'. [TESTED: RouterDescribeTest] [accepted 2026-12-05]
- P3.13 `sums_to` answers yes exactly when up to 4 amounts sum exactly to the total, one `add_to_sum` step is exact for any running sum, and the `routerSumsTo` export passes its arrays unchanged. [PROVED: sums_to_is_exact, add_to_sum_is_exact, router_sums_to_export_passes_its_arguments_unchanged]
- P3.13b No Kotlin code outside `FundedBatch` can call its constructor. [COMPILED: FundedBatch]
- P3.13c In the Lean copy C1, `FundedBatch.of` makes a batch whose calls name values exactly when every amount is a uint256 and the island answers that they sum to the total. [PROVED: funded_batch_made_iff]
- P3.13d A top-level `aggregate3Value` batch whose call values do not sum to the value sent is refused. [TESTED: anAggregate3ValueBatchWhoseValuesDoNotAddUpToTheAmountIsRefused, anAggregate3ValueBatchWhoseValuesWrapPast256BitsIsRefused] [accepted 2026-12-05]
- P4.1 When no describer produced the steps, the step check never answers 0. [PROVED: steps_that_no_describer_produced_are_never_ok]
- P4.2 Outside `Islands`, Kotlin gets the step answer only as a sealed `StepsVerdict`, and `Gap.Approved` of the review takes its steps only as a `ShownSteps`. [COMPILED: StepsVerdict, ShownSteps]
- P4.3 In the Lean copy C16, `ShownSteps.of` shows a describer's steps only when they exist, the step answer is 0 and the held set did not overflow; every other case is the unreadable line. [PROVED: shown_iff_zero, shown_iff, unreadable_when_the_answer_is_not_zero, unreadable_when_the_held_set_overflows]

### Copies

- C1 (P2, P3) `islands/lean/LedgerFeed.lean` is a copy of `StepLedger.verdict`, the `StepValue` registrations, `toUint256` and `FundedBatch.of` with `BatchSum`. [GUARDED: pinCheck] [accepted 2026-12-05]
- C2 (P3) `islands/lean/UnreadRollback.lean` is a copy of `RouterHeld`, `StepCall.nested`, `StepLedger.nested` and the command read in `stepOf`. [GUARDED: pinCheck] [accepted 2026-12-05]
- C3 (P1, P3) `islands/lean/SwapRouterSteps.lean` is a copy of the multicall batch of `SwapRouterSteps.kt` and of `StepCall.keepSent`. [GUARDED: pinCheck] [accepted 2026-12-05]
- C4 (P1) `islands/lean/UniversalRouterSteps.lean` is a copy of the command, Permit2 batch and allow-revert code of `UniversalRouterSteps.kt` and `Step.kt`. [GUARDED: pinCheck] [accepted 2026-12-05]
- C5 (P1) `islands/lean/V4SwapSteps.lean` is a copy of the action pairing and unread rule of `V4SwapSteps.kt`. [GUARDED: pinCheck] [accepted 2026-12-05]
- C6 (P1, P2) `islands/lean/BulkerSteps.lean` is a copy of the batch, unread rule and unread checks of `BulkerSteps.kt`. [GUARDED: pinCheck] [accepted 2026-12-05]
- C7 (P1) `islands/lean/ProtocolSteps.lean` is a copy of the Lido withdrawal request batch of `ProtocolSteps.kt`. [GUARDED: pinCheck] [accepted 2026-12-05]
- C8 (P2) `islands/lean/TokenText.lean` is a copy of the token, path and account texts of `StepCall.kt`, `Registry.kt` and `SwapRoutes.kt`. [GUARDED: pinCheck] [accepted 2026-12-05]
- C9 (P2) `islands/lean/LineShown.lean` is a copy of `Step.Line.Builder` and every `Default` of `StepLedger.kt`. [GUARDED: pinCheck] [accepted 2026-12-05]
- C10 (P2) `islands/lean/Amounts.lean` is a copy of the amount, percentage, portion, pool fee and raw displays of `Display.kt` and `StepCall.kt`. [GUARDED: pinCheck] [accepted 2026-12-05]
- C11 (P2) `islands/lean/Hex.lean` is a copy of `toHex` and `Display.Hex`. [GUARDED: pinCheck] [accepted 2026-12-05]
- C12 (P2) `islands/lean/AddressText.lean` is a copy of `Display.FullAddress`, `Display.Spender` and the address grouping. [GUARDED: pinCheck] [accepted 2026-12-05]
- C13 (P2) `islands/lean/DateText.lean` is a copy of `Display.Date` and `Display.CowOrder`. [GUARDED: pinCheck] [accepted 2026-12-05]
- C14 (P2) `islands/lean/BulkerText.lean` is a copy of the market symbol and action label displays of `Display.kt`, `ProtocolSteps.kt` and `BulkerSteps.kt`. [GUARDED: pinCheck] [accepted 2026-12-05]
- C15 (P2) `islands/lean/ChoiceText.lean` is a copy of `Display.Choice`, every `Display.Choice` site and `Display.Empty`. [GUARDED: pinCheck] [accepted 2026-12-05]
- C16 (P4) `islands/lean/IslandAnswers.lean` is a copy of `StepsVerdict.of` and `ShownSteps.of`. [GUARDED: pinCheck] [accepted 2026-12-05]
- C17 (P2) `islands/lean/BulkerSteps.lean` is a copy of the warning and approval code it pins in `CallSteps.kt`, `EvmReview.kt` and `Approval.kt`. [GUARDED: pinCheck] [accepted 2026-12-05]

### Outside Facts

- O1 (P1, P2) web3j `org.web3j:abi` 6.1.0: ABI decoding as called by `AbiDecoder`; Lensly takes its answer. [ASSUMED] [accepted 2026-12-05]
- O2 (P2) web3j `org.web3j:crypto` 6.1.0 `Keys.toChecksumAddress`: its answer for a text of `0x` and 40 lowercase hex digits is that text with only the case of letters changed. [ASSUMED] [accepted 2026-12-05]
- O3 (P2) Kotlin standard library 2.4.21 on Android API 31 and later: `lowercase()` returns a text of `0x` and 40 lowercase hex digits unchanged, and `equals(ignoreCase = true)` holds of a text and itself. [ASSUMED] [accepted 2026-12-05]
- O4 (P2) Android API 31 and later `DateTimeFormatter`, pattern `UNTIL`: the year is digits after an optional `+`, the other five fields have 2 characters, and the six field texts name one second. [ASSUMED] [accepted 2026-12-05]

## Notes

Notes explain. They are not claims, and nothing below is evidence.

- Out of scope: how a router, pool, hook, lending market, token contract or chain acts on a call; whether Lensly's command-to-op table (`StepCall.apply` over `RouterEffect`) matches a router; the wording and placement of steps and warnings; Lumio code.
- Island signatures: `steps::check(decoded, consumed, exempt, line_count, warning_count, described) -> u32` in `islands/src/steps.rs`, with the reason bits `NOT_DESCRIBED` 1, `NO_LINES` 2, `UNREAD` 4 and `UNKNOWN_ID` 8; `batch_sum::sums_to` in `islands/src/batch_sum.rs`; the exports `stepsCheck` and `routerSumsTo` in `islands/src/jni.rs`.
- Every `Exemption` and every `Default` states its reason in the code and adds one line under the call's details; `LineShown.lean` fails when the model and the Kotlin list of Defaults differ.
- P1.2, P1.3, P2.2 to P2.9, P2.12, P3.6, P3.7, P3.13c and P4.3 are proofs about the Lean copies; that each copy agrees with the shipped code is its copy line (C1 to C17).
- P2.3, P2.4, P2.7 and P2.8 hold given the outside facts they name. The theorems take O2 as the hypothesis `IsChecksum`, O3 as the fields of `Casing`, and O4 as `UntilFields` and `UntilClock`; `untilClock_consistent` shows only that some clock meets O4. `UNTIL` in O4 is the formatter of `StepCall.kt`, `yyyy-MM-dd HH:mm:ss 'UTC'` in UTC, for the seconds it can write.
- An address in P2.3, P2.4, P2.7 and P2.8 is a text of `0x` and 40 lowercase hex digits (`IsAddress`). `peekAddress` and `CallSteps.describe` (which passes the signer and the sender through `lowercase()`) are where the shipped code makes such texts; that every address they pass has this form is not proved.
- P1.5, P1.7, P2.10 and P2.11: each harness replaces `first_unlisted` by any index up to the length of its list, and "`first_unlisted` finds no id" is its answer being that length. That the shipped `first_unlisted` returns such an index without a panic, and which ids its answer speaks of, is P1.6, whose harness each of the four lines names.
- P2.1: `StepLedgerTest` holds a refused value for each of the 13 Defaults. That `shown` and `warningShowing` take only a `Display.Identifying` is a parameter type, which `LineShown.lean` pins (C9); no line claims it.
- P2.2: a bytes value passes as read when a line shows it or when a value was decoded from it (`arguments`, `call`, `eachByte`, `split`); the values decoded from it are registered and pass as read only when shown themselves.
- P2.5 and P2.5b: `line_inv` and `noted_inv` of LineShown.lean are named by no line. Their predicate `ShownIn` asks for some display whose text is in the line, not the display the builder used, and a display with an empty text meets it for every value, so they say nothing. That a line holds the text of the value it counts is tested in Kotlin (P2.5b), for `Display.FullAddress`, which also shows nothing. The values a display lists in `alsoShown` are counted with the value it writes and have no text of their own (`Display.Amount` lists the v4 direction flag); no line claims a text for them.
- P2.14 is `StepLedger.unshownRows` and the "Steps Note" rows that `EvmReview.approvedDetails` adds to the Arguments section (the call's
  Details). A line is "<name> not shown. <reason>" or the text of a `Default`; it does not hold the value, which is in the argument,
  Calldata and Word rows of the same section. Bites (2026-12-05): without the rows in `approvedDetails`, without either half of
  `unshownRows`, without the reason, or without either `distinct()`, a named test fails.
- P1.3 and rule 1 of the issue: a `Step.Unread` is a refusal a describer returns (`BulkerSteps.describe` for lists of different lengths, an action's describer for a case it refuses). An action Lensly cannot read (a word that is no name, a name it does not read, or data that does not decode) is not a `Step.Unread`: `BulkerSteps.actionStep` gives it its own line with its raw input, a warning and its check (P2.12), and the other actions keep their steps.
- P2.15: `unshownAsDefault` throws through `require` (P2.1). `CallSteps.describe` catches a `RuntimeException` of any describer and answers `ShownSteps.UNREADABLE`; `UniversalRouterSteps.stepOf` catches one inside a command first and shows that command as raw input with its check. Bites (2026-12-05): with the catch of `CallSteps.describe` rethrowing, the named test fails; with the catch of `stepOf` removed no test fails, so no line claims the command case.
- P3.9 is about a call the signed list approves: `whitelisted` looks the entry up by contract and selector. A call to a listed contract with another selector, and a transfer with no calldata inside a batch, take the unknown-call path (refused, or the unknown-call DANGER, by `UnknownCallPolicy`).
- P2.9 is about `AddressGroups.group` of any text. That a full address text gives back its address needs O2 and is `fullAddress_injective` (P2.7).
- P2.2 holds for a ledger numbered from 0: the ids of its values are 0, 1, 2 and so on, in order (`Ledger.Indexed`). One registration keeps that (`make_spec`); that every ledger starts so and stays so after a rollback is an induction no tool checks. `nested_rolls_back` is no longer named: it assumes that a describer only appends to the ledger, and P2.2 claims nothing about a rollback.
- P2.3 holds for a registry whose symbols hold no space and for a network that registry holds. `TokenEntry` and `NetworkEntry` refuse a symbol with a space in `init`, which `TokenText.lean` pins (C8); `Entries.plain` restates that condition and proves nothing more.
- The Lean copies write the library calls of the copied code (JDK `BigInteger` and `String.format`, Kotlin list and string functions) as Lean functions. That those functions act as the libraries do is part of what each copy line leaves unproved; O2 to O4 are only the library facts that theorems take as hypotheses.
- Comments in `islands/lean` that cite "FS-660 Trusted Base" mean O1 to O4 and the copy lines of this document. `UniversalRouterSteps.lean` cites it for router deployments, which are out of scope.
- P1.4 is what the batch proofs of P1.2 take as given about the decoder and the Kotlin standard library.
- P3.13 is the island's answer: `sums_to` is proved for up to 4 amounts, and `add_to_sum` gives none for a sum past 320 bits. That the steps give the sum of any number of amounts is an induction no tool checks.
- P3.13d is the refusal in `EvmReview.multicallTransaction`. The refusal of a nested batch in `EvmReview.checkCalls` is a second call site, which these two tests do not reach, so no line claims it.
- P1.1, P3.11, P3.13b and P4.2 say what the compiler refuses. A batch over a list that a describer builds by hand compiles; that each batch passes its decoded list is P1.2. A second function inside the companion of `FundedBatch` that makes one without the sum compiles, and so does a `CallSteps` made in `EvmReview.kt`.
- P2.12: when the island refuses the steps or an action is a `Step.Unread`, the check is the one that Lensly cannot read the whole call.
- P3.10 is the refusal of `CallDecode.Refused` in `EvmReview.whitelisted`. An argument of one router command that is not canonical is another case: only that command is shown as raw input.
- Bite checks are recorded in the merged PRs of #660 (among them #2535, #2537, #2546, #2558, #2564, #2565 and #2572) and in the pin checks of each Lean file.
- Earlier prose (Purpose, State, Preconditions, Postconditions, Invariants, Verification Method, Traceability, Assumptions, Trusted Base, Out of Scope and Status) is deleted; git history keeps it.
