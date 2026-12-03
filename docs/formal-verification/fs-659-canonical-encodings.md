# FS-659: Canonical Encodings

## FS-659-CBOR Canonical CBOR of Request Payloads

### Purpose

A request that Lensly signs must be exactly the bytes the owner approves, and two encodings of one request must not decode to two different requests. For the request payloads, the island accepts only the RFC 8949 section 4.2.1 core deterministic encoding: every argument in its shortest form, and every map's keys in strictly increasing bytewise order. It covers the CBOR part of #659 and fixes #1806, where the reader accepted the argument 5 written as `0x18 0x05`, map keys in any order, and repeated keys.

### State

- The island is a pure, stateless, deterministic function: `cbor::check(bytes, max_depth, max_items, strict_key_order) -> code`. It allocates nothing; its stack is a fixed array of nine frames.
- Inputs: `bytes`, a byte string of any length; `max_depth`, a `u32` that must be at most 8; `max_items`, a `u32`, the most heads allowed; `strict_key_order`, a `bool`.
- Output: `code`, a `u32`. Zero accepts the input. Any other value names the first rule the input breaks: `NOT_SHORTEST` (1), `KEY_ORDER` (2), `UNSUPPORTED_TYPE` (3), `INDEFINITE` (4), `UINT_TOO_LARGE` (5), `TRUNCATED` (6), `TRAILING` (7), `DEPTH` (8), `ITEMS` (9), `BAD_UTF8` (10), `BAD_ARGUMENT` (11).
- `check` is a loop of `step` with no logic of its own: after refusing a `max_depth` above 8, it starts from `State::start` and calls `step(bytes, state, is_utf8, bytes_ge)` until a step returns `Done(code)`. A `State` holds the cursor `pos`, the open frames (for each: its kind, where its head starts, the items it has left, and for a map whether a key or a value is next and the span of its last key), the heads read so far, and the limits. `step` reads one head with its content and finishes every item that this completes.
- `step` takes the two byte-run predicates as arguments: `utf8`, whether a text string is UTF-8, and `ge`, whether a map key is at or above the key before it. `check` passes `is_utf8` and `bytes_ge`; the proofs pass functions that answer anything, so every step proof holds whatever the two answer.
- `decode_head` reads one head, and `encode_head` writes the shortest form of a major type and argument. `bytes_ge` compares two keys by `common_prefix`, the first index at which they differ.

### Accepted Subset

`check` accepts one item that fills its input, in the subset that Lensly's reader reads: major types 0 (unsigned integers), 2 (byte strings), 3 (text), 4 (arrays), 5 (maps) and 6 (tags), and the simple values false (20) and true (21). It refuses negative integers, the other simple values and floats, indefinite lengths, the reserved additional information 28 to 30, arguments of 2^63 or more, text that is not UTF-8, items nested deeper than `max_depth`, more than `max_items` heads, and bytes after the item. Every argument must be in its shortest form. With `strict_key_order`, the keys of every map must be strictly increasing by the bytewise order of their encodings, which refuses a repeated key as well.

### Preconditions

- `max_depth` is at most 8. A larger value is refused with `BAD_ARGUMENT`, because the fixed stack holds nine frames.
- `Cbor.decode` passes the reader's depth limit (`ParserLimits.MAX_CBOR_DEPTH`, 8) and the item limit of its decode budget (`MAX_CBOR_ITEMS`, 256, for requests).
- `bytes` holds at most 2^31 − 1 bytes. The JNI export copies it from a Java `byte[]`, whose length is a `jsize` (an `i32`), so no longer input reaches `check`. The step proofs assume this bound (`any_input`), because Kani's pointer model keeps the top bits of an address for the object number: a far longer slice fails a pointer-offset check on `&bytes[pos..]` that no real slice fails. The head and predicate proofs need no bound.

### Postconditions

Every postcondition holds for every input that meets the preconditions (any bytes, of any length up to 2^31 − 1), every `max_depth` and `max_items`, and both key modes. Call `h₁ … h_K` the heads that the walk reads, in order, `p_k` the cursor before `h_k`, and `c_k` the content of `h_k`: the `arg` bytes after the head of a byte or text string, and nothing for the other majors.

- POST-1 (heads): every head that `decode_head` accepts is the shortest encoding of its value, and the only accepted encoding of that value.
- POST-2 (no panic, termination): `check` returns, and never panics.
- POST-3 (exactly one item): when `check` returns `OK`, the heads `h₁ … h_K` form exactly one item, and it ends at the end of the input. With `need₀ = 1` and `need_k = need_{k−1} − 1 + children(h_k)`, where `children` is the element count of an array, twice the pair count of a map, 1 for a tag and 0 otherwise, every `need_k` with `k < K` is at least 1 and `need_K = 0`. That is the characterization of one item written in prefix order: each head fills one open place and opens one place per item it holds. When the item ends before the end of the input, `check` returns `TRAILING`.
- POST-4 (key order): with `strict_key_order`, when `check` returns `OK`, the keys of every map are strictly increasing in the bytewise lexicographic order of their encodings, so no key repeats.
- POST-5 (round trip, #659 P2): when `check` returns `OK`, the input is exactly `enc(h₁) c₁ enc(h₂) c₂ … enc(h_K) c_K`, where `enc` is `encode_head`, the shortest encoding. Writing the decoded heads and contents back in order gives the same bytes.
- POST-6 (refusals): `check` returns each refusal code only for the rule that it names (see Proof Structure, obligation iv).

### Invariants

- INV-1: no input makes `decode_head` panic.
- INV-2: a head whose argument is below the minimum of its size, in 1, 2, 4 or 8 bytes, is refused with `NOT_SHORTEST`, and `NOT_SHORTEST` is returned only for such a head.
- INV-3: indefinite lengths and the reserved additional information 28 to 31 are refused for every major type.
- Inv, the invariant of the walk, holds in every state that `check` reaches (see Proof Structure).

### Proof Structure

`Inv(bytes, s)` is the inductive invariant of the walk (`inv` in `mod proofs`): `max_depth` is at most 8, the heads read are at most `max_items`, the cursor is inside the input, and at most `max_depth + 1` frames are open. With no frame open, the walk is at its start (`pos = 0`, no head read). Otherwise the first frame starts at 0, each frame starts after the frame around it and before the cursor and has an item left, a tag has one item, an array or a tag has no key, a map's last key starts after the map's head and ends at or before the cursor, and a map that waits for a value has a key. `rem(f)` is the items a frame still has to finish: the elements of an array, the item of a tag, and two per pair of a map, less the key when its value is next. `need(s)`, the items still to start, is 1 at the start and otherwise `Σ rem(f) − (open − 1)` over the open frames: each frame under the top has one item in progress, the frame above it.

Kani proves four obligations about one step, for every input of any length up to 2^31 − 1 (`any_input`, Kani's unbounded slice `kani::arbitrary::any_slice_ref_unbounded` with that bound) and every state `s` with `Inv(bytes, s)`, with `utf8` and `ge` answering anything. No harness has a loop over the input, so each proof is complete, not bounded.

- (i) `start_state_meets_the_invariant`: `Inv(bytes, State::start(…))`.
- (ii) `step_keeps_the_invariant_and_advances`: `step` never panics; `Continue(s')` gives `Inv(bytes, s')` and `s'.pos > s.pos`; a `Done` code is below `BAD_ARGUMENT`.
- (iii) `step_reads_one_shortest_head`: a step that returns `Continue(s')`, `OK` or `TRAILING` read the head `h = decode_head(bytes[s.pos..])`, which is not major 1, and moved the cursor to `end = s.pos + len(h) + len(c)`, inside the input; `OK` only when `end` is the end of the input, and `TRAILING` only when it is not.
- (iii) `step_counts_the_items_left`: for such a step, a head with `children(h) > 0` opens one frame, above the unchanged ones, with `rem = children(h)`. Any other head completes an item: the frames the step closes had `rem = 1` each, the frame it then reaches has `rem` one lower with its kind and start unchanged, and the frames under it are unchanged. The step returns `OK` or `TRAILING` only when every open frame had `rem = 1`, so the item closed them all. Summing these per frame gives `need(s') = need(s) − 1 + children(h)`: an opened frame adds `children(h)` and one frame in progress; a completed item takes one from the frame it reaches and removes each closed frame with its one item and its one item in progress. Each open frame has `rem ≥ 1` (Inv), so `need(s') ≥ 1` when the walk goes on, and the step that ends the walk leaves `need = 0`. Kani checks the per-frame facts; the sum is this two-line algebra, because the same identity stated over the sums did not finish in 50 minutes.
- (iii) `step_records_only_increasing_map_keys`: the frames under the top are unchanged; a frame the step opens starts at the head it read and has no key; a key that finishes is recorded as the span from its first head (the head just read, or the outermost frame the step closed) to the cursor. With `strict_key_order`, a key that follows another key of its map is recorded only after `ge` was asked about exactly those two spans and answered no; when it answers yes, the step returns `KEY_ORDER`. Without `strict_key_order`, `ge` is never asked.
- (iv) `step_refuses_only_for_the_named_condition`: `ITEMS` only when the head would be one more than `max_items`; `DEPTH` only when the item would sit deeper than `max_depth`; a refusal of the head only with the code `decode_head` returns for it, and `head_refusal_names_its_condition` ties each of those codes to its rule (an empty or cut-short head for `TRUNCATED`, additional information 31 for `INDEFINITE`, an argument below its size's minimum for `NOT_SHORTEST`, an argument of 2^63 or more for `UINT_TOO_LARGE`, major 7 other than 20 and 21, or additional information 28 to 30, for `UNSUPPORTED_TYPE`); `UNSUPPORTED_TYPE` after the head only for major 1; `TRUNCATED` only when a string's length or a container's count cannot fit in the rest of the input; `BAD_UTF8` only for a text string whose content `utf8` was asked about and refused; `KEY_ORDER` only in strict mode after `ge` answered yes. A text string is accepted only after `utf8` was asked about exactly its content and answered yes. `BAD_ARGUMENT` comes only from `check`.

The predicates and the head are proved separately, for every length:

- `is_utf8_never_panics_on_any_length` and `bytes_ge_never_panics_on_any_length`: the two predicates never panic. Their loops are proved by loop invariants (`#[kani::loop_invariant]`), so the input is an unbounded slice.
- `common_prefix_is_the_first_difference`: `common_prefix(a, b)` is at most the shorter length, differs there unless it is that length, and every index below it holds equal bytes. Kani 0.68 cannot instrument a quantifier in a loop invariant (goto-instrument ran out of 8 GB), so the invariant states the equality at one probe index, `PREFIX_PROBE`, which the proof sets to any index before the call and which the loop never writes. A proof for any probe index is a proof for every index. `bytes_ge` returns `a[i] > b[i]` at that index `i` when both have it, and otherwise whether `a` is at least as long as `b`: the bytewise lexicographic order.
- The head step lemma, clauses (a) to (e), over inputs of any length: an accepted head is in range and is its shortest encoding (`head_step_is_its_shortest_encoding`), its length is that encoding's (`head_step_advances_by_its_encoded_length`), it lies inside the input (`head_step_stays_in_its_buffer`), a refusal has a head's code (`head_step_refuses_with_a_listed_code`), and that code names the head's rule (`head_refusal_names_its_condition`).

From one step to the whole walk is induction on the number of steps. Let `s₀ = State::start(…)` and `s_{k+1}` the state of `Continue(s_{k+1}) = step(bytes, s_k, is_utf8, bytes_ge)`.

1. Every reached state meets Inv: `Inv(s₀)` by (i), and `Inv(s_k)` gives `Inv(s_{k+1})` by (ii). The step proofs let `utf8` and `ge` answer anything, so they cover the answers of `is_utf8` and `bytes_ge`, which never panic.
2. POST-2: each step from a state that meets Inv never panics (ii), and the cursor grows by at least one per step while staying at most `len`, so there are at most `len + 1` steps, and the last returns `Done`.
3. POST-5: by (iii), `p_{k+1} = p_k + len(h_k) + len(c_k)`, and by clause (a) the bytes `bytes[p_k .. p_k + len(h_k)]` are `enc(h_k)`. With `p₁ = 0`, the bytes before `p_{k+1}` are `enc(h₁) c₁ … enc(h_k) c_k`; when the last step returns `OK`, its end is the end of the input.
4. POST-3: `need(s₀) = 1` by definition, and (iii) gives each `need(s_k)` from the one before, at least 1 while the walk goes on and 0 exactly at the step that returns `OK` or `TRAILING`.
5. POST-4: (iii) keeps the frames under the top unchanged and starts every new frame without a key, so the keys recorded in one frame are the keys of one map, in input order, and each new key is the span from its own first head to the cursor after its last byte. In strict mode, each key after the first was recorded only after `bytes_ge(previous, new)` answered no, which is `previous < new` in the lexicographic order. That order is transitive, so the keys of each map are strictly increasing.
6. POST-6: each `Done` comes from one step, and (iv) names its condition; `BAD_ARGUMENT` comes only from `check`.

`check` is that loop literally (`src/cbor.rs`), so the induction is about the shipped code.

Equivalence with the walk before the split: `reference::check` keeps the earlier `check` unchanged. `step_walk_matches_the_reference_check_on_up_to_three_bytes` proves both return the same code for every input of up to three bytes, every `max_depth` and `max_items`, and both key modes, with `is_utf8` and `bytes_ge` replaced by fixed functions (an ASCII test, and the order of `[u8]`, which the reference uses for keys). They are stubbed because the loop invariants make each of their calls answer on its own under Kani. The unit tests compare the two on every input of up to three bytes and on 200,000 longer inputs. The properties above are proved of the step walk directly; the equivalence shows only that the split changed no answer.

### Verification Criteria

- Each harness in the traceability table reports VERIFIED.
- `cargo test` passes the unit tests, which cover the #1806 examples, the RFC 8949 key order, the Keystone request vectors in both key modes, and the comparison with the reference walk.
- The Kotlin tests in `CborTest`, `CanonicalRequestTest` and `PairingCodecTest` pass. The pairing test checks that a labeled Address Book entry is written in ascending key order.

### Verification Method

- Kani bit-precise model checking, with Kani 0.68.0 and CBMC 6.11.0. The input of every step, predicate and head harness is an unbounded slice, so each covers every length (up to 2^31 − 1 for the step harnesses, see Preconditions). The loops of `is_utf8` and `common_prefix` are proved by loop invariants (Kani's unstable `loop-contracts`); every other loop a step harness meets is over the nine frames or the at most eight digits of a head, and Kani's unwinding assertions check that the bound covers it.
- The step harnesses carry the whole walk by the induction above, which this specification states and Kani does not check.
- Command: `cd islands && cargo kani`. `islands/Cargo.toml` enables `stubbing` and `loop-contracts` for the runs, and `scripts/ci/run-step.sh` passes `-Z stubbing` to `cargo kani list`, which does not read that setting. CI reruns the gate harnesses when a file under `islands/` other than `islands/lean/` or a Markdown file changes; the nightly job runs the gate set, then `islands/kani-nightly.txt` one at a time, and `islands/kani-heavy.txt` runs in no CI job, only by hand.
- Supporting evidence, not proof: the Rust unit tests; the Kotlin differential test over the CBOR fuzz seeds, which checks `encode(decode(b)) == b` for every accepted seed; and the Keystone vectors.

### Traceability

| Item | Harness or test | Run | Time |
| :--- | :--- | :--- | :--- |
| POST-1, INV-1 | `head_never_panics`, `accepted_head_is_its_shortest_encoding`, `each_admitted_value_has_one_encoding` | PR gate | 7 s each |
| INV-2 | `non_shortest_head_is_refused`, `head_refusal_names_its_condition` | PR gate | 6 s, 21 s |
| INV-3 | `indefinite_and_reserved_heads_are_refused` | PR gate | 3 s |
| Head step lemma, clauses a to e, any length | `head_step_is_its_shortest_encoding`, `head_step_advances_by_its_encoded_length`, `head_step_stays_in_its_buffer`, `head_step_refuses_with_a_listed_code`, `head_refusal_names_its_condition` | PR gate | 6 to 21 s each |
| Obligation (i) | `start_state_meets_the_invariant` | PR gate | 3 s |
| Obligation (ii), POST-2 | `step_keeps_the_invariant_and_advances`, `is_utf8_never_panics_on_any_length`, `bytes_ge_never_panics_on_any_length` | nightly (`bytes_ge`: PR gate); `is_utf8_never_panics_on_any_length` by hand only (`islands/kani-heavy.txt`, no CI job) | 647 s, 107 s, 5 s |
| Obligation (iii), POST-3 and POST-5 | `step_reads_one_shortest_head`, `step_counts_the_items_left` | nightly; `step_counts_the_items_left` by hand only (`islands/kani-heavy.txt`) | 413 s, 787 s |
| Obligation (iii), POST-4 | `step_records_only_increasing_map_keys`, `common_prefix_is_the_first_difference` | nightly (`common_prefix`: PR gate); `step_records_only_increasing_map_keys` by hand only (`islands/kani-heavy.txt`) | 846 s, 7 s |
| Obligation (iv), POST-6 | `step_refuses_only_for_the_named_condition`, `head_refusal_names_its_condition` | nightly (the head lemma: PR gate) | 408 s, 21 s |
| The step walk equals the walk before it | `step_walk_matches_the_reference_check_on_up_to_three_bytes` (Kani, up to three bytes), `check_on_every_input_of_up_to_three_bytes` and `step_walk_matches_the_reference_check_on_longer_inputs` (tests) | by hand only (Kani, `islands/kani-heavy.txt`), tests | 1142 s |
| Refusals of #1806 | `non_shortest_arguments_are_refused_in_every_size`, `map_keys_must_strictly_increase_by_encoded_bytes`, `CborTest` | tests | |

Times are wall-clock `cargo kani --exact` runs, build included, measured locally with two to four proofs at once on a loaded host. A harness slower than about 60 s on CI is listed in `islands/kani-nightly.txt` and runs nightly, not in the pull request gate. `islands/kani-heavy.txt` lists the harnesses whose peak memory (13.5 to 14.9 GB) is too close to the 16 GB runner; they run in no CI job, only by hand with `scripts/ci/run-step.sh kani-heavy` on a machine with 32 GB or more.

### Properties to Proof Obligations

Each #659 property maps to the obligations below.

- **P1, one correct encoding: proved for the check.** An accepted input is determined by its heads and contents (POST-5), every head has exactly one accepted encoding (POST-1), and in strict mode each map's keys come in the one order that strictly increases (POST-4). So one decoded request has at most one accepted encoding. That the request samples have an accepted encoding is tested by `keystone_requests_are_accepted_in_both_key_modes`.
- **P2, decode then encode gives the same bytes: proved for the check (POST-5).** An accepted input is the concatenation of the shortest encodings of its heads, each followed by its string content. The Kotlin encoder's side (`encode(decode(b)) == b` in Kotlin) is tested by `everyAcceptedSeedIsWrittenBackByteForByte` and `reencodingDecodedItemIsIdentical` in `CborTest`.
- **P3, no second, different encoding: proved for the check.** A non-shortest head is refused (INV-2), as are indefinite and reserved heads (INV-3); in strict mode, out-of-order and repeated keys are refused (POST-4); and an input that holds anything but one item is refused (POST-3).
- **P4, invalid or unusual bytes are rejected: proved for the check.** `check` returns for every input (POST-2), accepts only inputs that meet POST-3 to POST-5 with UTF-8 text, and returns each refusal code only for its rule (POST-6).
  - UTF-8 is `is_utf8`, a transcription of the table of well-formed sequences of RFC 3629 (Unicode table 3-7). The unit tests compare it with `core::str::from_utf8` on every sequence of up to three bytes and on every lead byte with three boundary bytes after it; Kani proves only that it never panics.
  - The Kotlin mapping of refusal codes and the JNI binding are the trusted base.
  - Key order outside the request parsers is not enforced by design (see Compatibility of Released Producers), so an unsorted map in a released pairing is read, not rejected.
  - Out of scope: UR framing, the transport bytes around the CBOR payload. `check` does not read them, so a malformed frame is not part of P4.

### Compatibility of Released Producers

Shortest form is enforced for every decode. Key order is enforced only for the request payloads, because one released producer writes unsorted keys. The producers were checked by diffing their encoder files between `lensly-v1.0.0`, `lensly-v1.1.0`, `lensly-v1.2.0`, `lensly-v1.3.0`, `lumio-v1.0.0`, `lumio-v1.1.0` and `origin/master`.

| Payload | Producer | Released in | Result |
| :--- | :--- | :--- | :--- |
| eth-sign-request, sol-sign-request, algo-sign-request | Lumio's encoders in `shared/` and `chains/algorand/common`; for the ETH and SOL requests, Keystone's test vectors (decoded for this change) | `lumio-v1.0.0`, `lumio-v1.1.0`; the encoders are identical to master | Canonical: keys ascending, heads shortest. |
| eth-signature, sol-signature, algo-signature | `EvmSignResponse`, `SolSignResponse`, `AlgoSignResponse` | Identical from `lensly-v1.0.0` to master | Canonical: keys 1, 2 and 3 ascending. |
| x-airvault-pairing: envelope, body, runs | `PairingCodec` | `lensly-v1.0.0` to `lensly-v1.3.0` | Canonical: keys 1 and 6 and 7, keys 2 to 7, and run keys 1 to 13 ascend. |
| x-airvault-pairing: Address Book entry with a label | `PairingCodec.encodeAddress` | `lensly-v1.3.0` (format 8), read by `lumio-v1.1.0` | Released as keys 1, 2, 3, 5, 4. This change writes keys 1 to 5 in order, and the pairing reader accepts either order. |
| crypto-account, crypto-hdkey | `PairingExport`; `CryptoHdKeyEncoder` through Hummingbird 1.7.6 | From `lensly-v1.1.0`; the two files are unchanged since | Not key-order enforced. `CryptoHdKeyEncoder.kt` states that Hummingbird writes keys 3, 4, 6, 8 and 9 in the order of Keystone's reference vectors. That is not machine-checked here. |

The encoder of Lensly's CBOR (`Cbor.kt`) is unchanged since `lensly-v1.0.0`, so every released Lensly payload has shortest heads.

### Assumptions

- JNI copies the byte array unchanged. `islands/src/jni.rs` calls `GetArrayLength` (slot 171) and `GetByteArrayRegion` (slot 200) of the JNI function table, as the NDK's `jni.h` numbers them.
- The Kotlin reader reads the same items as the check accepts. This is tested, not proved, by `CborTest` and the fuzz-seed differential test.
- The three request parsers (`EthSignRequest`, `SolSignRequest`, `AlgoSignRequest`) are the only callers that pass `strictKeyOrder = true`.
- `PREFIX_PROBE` exists only under `cfg(kani)`. Only the proof of `common_prefix` writes it, before the call, and the loop invariant only reads it.

### Trusted Base

The [shared trusted base](README.md#trusted-base-shared-by-every-proof) applies. This specification adds entries of its own:

- the Kotlin mapping of refusal codes to messages (tested, not proved);
- the JNI slot numbers above, which are read from the NDK's `jni.h`, not from a running JVM;
- Kani's unbounded slice model (`any_slice_ref_unbounded`) and its loop contracts (CBMC's loop-invariant instrumentation), both unstable in Kani 0.68;
- the induction from the step obligations to the whole walk, and the per-frame sum of `step_counts_the_items_left`, which this specification states and no tool checks;
- `is_utf8` as the definition of UTF-8 (see P4).

### Out of Scope

- UR fragmentation and the fountain code. They are transport framing, and every fragmentation decodes to the same payload bytes.
- The pairing envelope's choice between raw and Brotli-compressed bodies. A pairing is written by Lensly, not requested, and it has two encodings (`PairingCodec.kt`, `encode` and the Brotli branch). The pairing, crypto-account and signature-response payloads keep the shortest-form rule and not the key order.

### Status

- Proved for every input that JNI can pass, of any length up to 2^31 − 1: POST-1 to POST-6 and INV-1 to INV-3, by the harnesses of the traceability table and the induction of Proof Structure. The step harnesses replace the earlier bounded ones: the four-byte walk with a stubbed `decode_head` (POST-2 up to four bytes) and the two-pair map of 5 bytes (POST-4).
- Bite checks, each reverted: accepting a one-byte non-shortest head in `step` fails `step_refuses_only_for_the_named_condition` (`code == refusal`, 314 s); dropping the key comparison from `step` fails `step_records_only_increasing_map_keys` (`ge` was not asked about the two keys, 420 s); dropping the byte comparison from `common_prefix` fails its loop invariant (4 s).
- Harness times and results are in the PR description.
- Fixed by this proof: #1806, with the examples of its unit tests and `CborTest`.
