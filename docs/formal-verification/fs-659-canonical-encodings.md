# FS-659: Canonical Encodings

## Claims

### Scope

- P1 Every valid request has exactly one correct encoding. — PART: restated as "Lensly's check accepts at most one encoding of a decoded data item". Each step of the check is proved; that the whole walk follows from the steps is argued. Covers the CBOR payload of the EVM, Solana and Algorand requests. The request parsers read more than one data item as the same request (a request ID with or without tag 37 for EVM and Solana, a keypath with or without its depth, an empty Solana address as none), so "one encoding for each request" is not claimed. Bitcoin `crypto-psbt` requests and UR framing are not claimed. [accepted 2026-12-05]
- P2 Decoding then encoding the same request gives back the same bytes. — PART: proved per step for the check; the Kotlin reader and writer are tested. [accepted 2026-12-05]
- P3 No second, different encoding can describe the same request. — PART: as P1. [accepted 2026-12-05]
- P4 Invalid or unusual bytes are rejected, not reinterpreted as something else. — PART: as P1; this is the existing fail-closed check, described as it is. Which refusal code a rejection carries is not claimed (P4.1 is deleted). Payloads Lensly writes and Lumio reads (pairing, signatures, crypto-account) are not claimed. [accepted 2026-12-05]

### Our Code

- P1.1 An accepted head is the shortest encoding of its value and its only accepted encoding; the island refuses a non-shortest, indefinite or reserved head. [PROVED: head_never_panics, accepted_head_is_its_shortest_encoding, each_admitted_value_has_one_encoding, non_shortest_head_is_refused, indefinite_and_reserved_heads_are_refused, head_step_is_its_shortest_encoding, head_step_advances_by_its_encoded_length, head_step_stays_in_its_buffer, head_step_refuses_with_a_listed_code, head_refusal_names_its_condition]
- P1.2 From any state that meets the invariant, one step never panics, keeps the invariant and moves the cursor forward, for inputs up to 2^31 − 1 bytes. [PROVED: start_state_meets_the_invariant, step_keeps_the_invariant_and_advances]
- P1.3 The whole walk is the loop of that step, so the step facts give: it returns, it accepts exactly one item that fills the input, and it writes back to the same bytes. [ARGUED] [accepted 2026-12-05]
- P2.1 A step that goes on or accepts read one shortest head and moved the cursor by its length and content. [PROVED: step_reads_one_shortest_head]
- P2.2 The Kotlin writer gives back the bytes of every accepted seed. [TESTED: CborTest] [accepted 2026-12-05]
- P3.1 `common_prefix` is the first difference, and `bytes_ge` never panics on any length. [PROVED: common_prefix_is_the_first_difference, bytes_ge_never_panics_on_any_length]
- P3.2 A step counts the items left frame by frame. [ARGUED] [accepted 2026-12-05]
- P3.3 In strict mode a step records a map key only after it compared above the key before it. [ARGUED] [accepted 2026-12-05]
- P4.1b `Cbor.decodeRequest` refuses a map with a key that is not above the key before it by their encoded bytes, a repeated key included, and reads a map whose keys rise in that order. [TESTED: decodeRequestRefusesUnsortedAndDuplicateKeys, decodeRequestComparesTheEncodingsOfKeys, decodeRequestOrdersKeysByTheirBytesNotByTheirLength, decodeRequestComparesKeysAtTheirFirstDifferentByteAsUnsigned, decodeRequestChecksEachKeyAgainstTheKeyBeforeItInEveryMap] [accepted 2026-12-05]
- P4.2 Text is accepted only when it is well-formed UTF-8. [TESTED: CborCheckUtf8Test] [accepted 2026-12-05]
- P4.3 `Cbor.decode` reads nothing when the check answers a code other than 0. [TESTED: CborTest, CanonicalRequestTest] [accepted 2026-12-05]
- P4.4 The EVM, Solana and Algorand request parsers reach the strict check through one entry that has no key-order switch. [TESTED: CanonicalRequestTest] [accepted 2026-12-05]
- P4.6 The `cborCheck` export passes its array unchanged. [PROVED: cbor_check_export_passes_its_arguments_unchanged, cbor_check_export_refuses_a_null_or_unreadable_array, cbor_check_refuses_the_empty_input]

### Outside Facts

- O1 (P1, P2, P3, P4) Kani 0.68: its unbounded slices and loop contracts are sound. [ASSUMED] [accepted 2026-12-05]
- O2 (P4) Rust `core::str::from_utf8`: it accepts exactly the well-formed UTF-8 sequences. [ASSUMED] [accepted 2026-12-05]

## Notes

Notes explain. They are not claims, and nothing below is evidence.

- Out of scope: UR framing and the fountain code around the CBOR payload; the payloads Lensly writes and Lumio reads (pairing, signatures, `crypto-account`, `crypto-hdkey`), which keep the shortest-form rule but not the key order; what any chain does with the bytes.
- Data item and request: the claim lines are about one CBOR data item. `EthSignRequest.requestIdOf` and `SolSignRequest.requestIdOf` take the request ID as tag 37 or as plain bytes (`AlgoSignRequest` asks for the tag); `keyPathOf`, which the three parsers share, takes the keypath with or without its depth key 3; `SolSignRequest` reads an empty address as no address. A review run (2026-12-05) decoded three different byte strings to equal `EthSignRequest`s. Making the parsers refuse the second forms is a product change and is not planned here.
- P4.5 (no claim line): a Bitcoin `crypto-psbt` request does not pass this check; a third-party decoder reads it (`BtcPsbt`, `decodeFromRegistry`). Sending it through the strict check would add a new refusal to sign, so it is left as it is and P1 says so.
- Island signature: `cbor::check(bytes, max_depth, max_items, strict_key_order) -> u32` in `islands/src/cbor.rs`. 0 accepts; any other code names the first rule broken (`NOT_SHORTEST` 1, `KEY_ORDER` 2, `UNSUPPORTED_TYPE` 3, `INDEFINITE` 4, `UINT_TOO_LARGE` 5, `TRUNCATED` 6, `TRAILING` 7, `DEPTH` 8, `ITEMS` 9, `BAD_UTF8` 10, `BAD_ARGUMENT` 11). `check` refuses a `max_depth` above 8, then loops `step` from `State::start` until a step returns `Done`.
- Accepted subset: major types 0, 2, 3, 4, 5 and 6 and the simple values false and true; every argument in its shortest form; with `strict_key_order`, map keys strictly increasing by their encoded bytes. `Cbor.decode` and `Cbor.decodeRequest` pass depth 8 (`ParserLimits.MAX_CBOR_DEPTH`) and their item budget; only `decodeRequest` asks for the key order.
- The step harnesses take any input of up to 2^31 − 1 bytes (Kani's unbounded slice); the JNI export copies a Java `byte[]`, which is no longer. They let the UTF-8 and key-order predicates answer anything.
- P1.3: the induction from the step facts to the whole walk is written out in the earlier text of this document (git history); no tool checks it.
- P3.2 and P3.3: `step_counts_the_items_left` (peak 14.9 GB) and `step_records_only_increasing_map_keys` (13.7 GB) pass when run by hand; they are in `islands/kani-heavy.txt` and no CI job runs them, so the lines are ARGUED (owner question Q6).
- P4.1 (no claim line): which refusal code a rejection carries is not claimed, and scope P4 says so. Two reviews each found a code whose condition the harnesses do not show (`KEY_ORDER`, then `TRAILING`), so the line is deleted. `step_refuses_only_for_the_named_condition` still runs nightly; no line names it.
- P4.1b: the five tests call `Cbor.decodeRequest` on named maps. `{2: 0, 1: 0}`, `{1: 0, 1: 0}`, `{"aa": 1, "b": 2}` and `{24: 0, 1: 0}` are refused; `{"b": 1, "aa": 2}` and `{1: 0, 24: 0}` are read. `{100: 0, "": 0}` (18 64 before 60) is read and `{"": 0, 100: 0}` is refused, which an order by length first answers the other way round. `{127: 0, 128: 0}` and `{"a": 0, "b": 0}` are read and their reverses refused (the first different byte decides, as an unsigned byte). `{1: 0, 3: 0, 2: 0}` is refused, and so is `{2: 0, 1: 0}` inside a map or an array. The tests see a refusal, not its code. They are cases: an order that agrees with the encoded bytes on all of them passes.
- P4.2: `check` calls `core::str::from_utf8`. The test calls `Islands.cborCheck` with named texts: well-formed ones of one to four bytes, and overlong, surrogate, above U+10FFFF, truncated and bad-lead-byte ones. `Cbor.decode` checks the text again in Kotlin, so a test through it does not see the island's answer.
- P4.4: the three request parsers (`EthSignRequest`, `SolSignRequest`, `AlgoSignRequest`) call `Cbor.decodeRequest(bytes)`. The `Cbor` function with the key-order switch is private. A parser that calls `Cbor.decode(bytes)` or `Islands.cborCheck` with the switch does compile; for these three parsers its case in `CanonicalRequestTest` fails, so the line is TESTED, not COMPILED. A new parser has no case until one is written.
- P4.6: a null or unreadable array reaches the check as the empty input, which it refuses, and a negative limit is refused as `BAD_ARGUMENT`.
- Not claimed any more: the RFC 8949 and Keystone vector sentences (the unit tests stay); the table of released producers (history, in git).
- Bite checks, each reverted: accepting a one-byte non-shortest head in `step` fails `step_refuses_only_for_the_named_condition`; dropping the key comparison from `step` fails `step_records_only_increasing_map_keys`; dropping the byte comparison from `common_prefix` fails its loop invariant. They are recorded in the merged PRs of #659 and #1806.
- Earlier prose (Purpose, State, Preconditions, Postconditions, Invariants, Proof Structure, Traceability, Assumptions, Trusted Base, Status) is deleted; git history keeps it.
