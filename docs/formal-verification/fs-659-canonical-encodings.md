# FS-659: Canonical Encodings

## FS-659-CBOR Canonical CBOR of Request Payloads

### Purpose

A request that Lensly signs must be exactly the bytes the owner approves, and two encodings of one request must not decode to two different requests. For the request payloads, the island accepts only the RFC 8949 section 4.2.1 core deterministic encoding: every argument in its shortest form, and every map's keys in strictly increasing bytewise order. It covers the CBOR part of #659 and fixes #1806, where the reader accepted the argument 5 written as `0x18 0x05`, map keys in any order, and repeated keys.

### State

- The island is a pure, stateless, deterministic function: `cbor::check(bytes, max_depth, max_items, strict_key_order) -> code`. It allocates nothing; its stack is a fixed array of nine frames.
- Inputs: `bytes`, a byte string of any length; `max_depth`, a `u32` that must be at most 8; `max_items`, a `u32`, the most heads allowed; `strict_key_order`, a `bool`.
- Output: `code`, a `u32`. Zero accepts the input. Any other value names the first rule the input breaks: `NOT_SHORTEST` (1), `KEY_ORDER` (2), `UNSUPPORTED_TYPE` (3), `INDEFINITE` (4), `UINT_TOO_LARGE` (5), `TRUNCATED` (6), `TRAILING` (7), `DEPTH` (8), `ITEMS` (9), `BAD_UTF8` (10), `BAD_ARGUMENT` (11).
- `decode_head` reads one head, and `encode_head` writes the shortest form of a major type and argument. Both are used by the proofs.

### Accepted Subset

`check` accepts one item that fills its input, in the subset that Lensly's reader reads: major types 0 (unsigned integers), 2 (byte strings), 3 (text), 4 (arrays), 5 (maps) and 6 (tags), and the simple values false (20) and true (21). It refuses negative integers, the other simple values and floats, indefinite lengths, the reserved additional information 28 to 30, arguments of 2^63 or more, text that is not UTF-8, items nested deeper than `max_depth`, more than `max_items` heads, and bytes after the item. Every argument must be in its shortest form. With `strict_key_order`, the keys of every map must be strictly increasing by the bytewise order of their encodings, which refuses a repeated key as well.

### Preconditions

- `max_depth` is at most 8. A larger value is refused with `BAD_ARGUMENT`, because the fixed stack holds nine frames.
- `Cbor.decode` passes the reader's depth limit (`ParserLimits.MAX_CBOR_DEPTH`, 8) and the item limit of its decode budget (`MAX_CBOR_ITEMS`, 256, for requests).

### Postconditions

- POST-1 (heads, every length): every head that `check` accepts is the shortest encoding of its value, and the only accepted encoding of that value. A head is at most nine bytes, so this holds for every head of an input of any length.
- POST-2 (no panic): `check` returns, and never panics, for every input of up to four bytes, at the production limits and in both key modes. Kani proves the four-byte bound by a walk over `check` in which `decode_head` is replaced by a stub that the head step lemmas justify (see Verification Method). Every input of up to three bytes is also enumerated in a unit test. Kani does not check `check` for longer inputs (see Status).
- POST-3 (exact item): an accepted item fills its input. One more byte after it makes the input trailing. Established by enumeration for inputs of up to two bytes followed by any byte.
- POST-4 (key order, bounded): among maps of two keys and two values that are single-byte unsigned integers (5 bytes), an accepted map has its first key below its second. A repeated key is refused.

### Invariants

- INV-1: no buffer of up to nine bytes makes `decode_head` panic.
- INV-2: a head whose argument is below the minimum of its size, in 1, 2, 4 or 8 bytes, is refused with `NOT_SHORTEST`.
- INV-3: indefinite lengths and the reserved additional information 28 to 31 are refused for every major type.

### Verification Criteria

- Each harness in the traceability table reports VERIFIED, with the bounds stated in this specification.
- `cargo test` passes the unit tests, which cover the #1806 examples, the RFC 8949 key order, and the Keystone request vectors, in both key modes.
- The Kotlin tests in `CborTest`, `CanonicalRequestTest` and `PairingCodecTest` pass. The pairing test checks that a labeled Address Book entry is written in ascending key order.

### Verification Method

- Kani bit-precise bounded model checking, with Kani 0.68.0 and rustc 1.98.1. The head harnesses cover every buffer of 0 to 9 bytes, and a head is at most nine bytes, so they cover every head of every input. The two-pair harness covers the 5-byte maps (POST-4). An unstubbed harness over symbolic 4-byte inputs of `check` did not finish within 30 minutes, so POST-2 for four bytes is proved compositionally (see Lemma structure), and POST-3 rests on the enumeration test of inputs of up to two bytes followed by any byte.
- Why the head proofs cover every input: `check` reads each head only through `decode_head`, and a head is at most nine bytes. So POST-1 and INV-1 to INV-3 hold for every head of an input of any length. The bounded harnesses cover the structure of containers, key order and the trailing rule only for the sizes stated above.
- Lemma structure of the four-byte proof of POST-2. (1) The head step lemma: four harnesses, over every buffer of up to 16 bytes, for `decode_head`. `head_step_is_its_shortest_encoding` (clause a): an accepted head has a major below 8, an argument below 2^63, a length of 1 to 9 inside the buffer, and bytes equal to the shortest encoding of its value. `head_step_advances_by_its_encoded_length` (clause b): the length is the length of that encoding. `head_step_stays_in_its_buffer` (clause c): the head lies inside the buffer. `head_step_refuses_with_a_listed_code` (clause d): a refusal is one of the codes a head produces. (2) The walk, `check_never_panics_on_up_to_four_bytes`: `decode_head` is replaced by `decode_head_model`, which returns any result that the bounds of clauses a to c allow (a major below 8, a length of 1 to 9 inside the buffer, any argument), or a refusal code that clause d lists. Every real result of `decode_head` is one of these, so the walk covers `check` on every input of up to four bytes, at `MAX_DEPTH` and 256 items, in both key modes. Its unwinding bound of 7 covers the at most five steps of a four-byte input. The stub is `kani::stub`, not `kani::stub_verified`, because a verified stub needs the return type to implement `kani::Arbitrary`, and `Result<Head, u32>` does not. The stub needs Kani's unstable `stubbing` feature: `islands/Cargo.toml` enables it for `cargo kani`, and `scripts/ci/run-step.sh` passes `-Z stubbing` to `cargo kani list`, which does not read that setting.
- Command: `cd islands && cargo kani`. CI reruns it when a file under `islands/` changes.
- Supporting evidence, not proof: the Rust unit tests; the Kotlin differential test over the CBOR fuzz seeds, which checks `encode(decode(b)) == b` for every accepted seed (#659 P2); and the Keystone vectors.

### Traceability

| Item | Harness or test | Code |
| :--- | :--- | :--- |
| POST-1, INV-1 | `head_never_panics`, `accepted_head_is_its_shortest_encoding`, `each_admitted_value_has_one_encoding` | `islands/src/cbor.rs` |
| INV-2 | `non_shortest_head_is_refused` | `islands/src/cbor.rs` |
| INV-3 | `indefinite_and_reserved_heads_are_refused` | `islands/src/cbor.rs` |
| POST-2 up to three bytes, POST-3 up to two bytes and one more (enumeration, not Kani) | `check_on_every_input_of_up_to_three_bytes` | `islands/src/cbor.rs` |
| Head step lemma, clauses a to d | `head_step_is_its_shortest_encoding`, `head_step_advances_by_its_encoded_length`, `head_step_stays_in_its_buffer`, `head_step_refuses_with_a_listed_code` | `islands/src/cbor.rs` |
| POST-2 up to four bytes (walk, `decode_head_model` as the stub) | `check_never_panics_on_up_to_four_bytes` | `islands/src/cbor.rs` |
| POST-4 | `accepted_two_pair_maps_have_increasing_keys` | `islands/src/cbor.rs` |
| Refusals of #1806 | `non_shortest_arguments_are_refused_in_every_size`, `map_keys_must_strictly_increase_by_encoded_bytes`, `CborTest` | `islands/src/cbor.rs`, `core/signer-api/.../Cbor.kt` |

### Properties to Proof Obligations

Each #659 property maps to the obligations below. A property with no obligation listed under it is not proved by a POST or INV.

- **P1, one correct encoding: partly proved.** POST-1 and INV-1 (`each_admitted_value_has_one_encoding`, `accepted_head_is_its_shortest_encoding`) show that every head the check admits is the only accepted encoding of its value, at every length. Key order is proved only for two-pair maps of 5 bytes (POST-4). That the request samples have an accepted canonical encoding is tested by `keystone_requests_are_accepted_in_both_key_modes`.
- **P2, decode then encode gives the same bytes: tested, not proved.** `everyAcceptedSeedIsWrittenBackByteForByte` (the fuzz-seed differential test) and `reencodingDecodedItemIsIdentical` in `CborTest`. POST-1 proves only the head part: an accepted head is written back as the same bytes.
- **P3, no second, different encoding: partly proved.** INV-2 and INV-3 refuse every non-shortest, indefinite and reserved head (`non_shortest_head_is_refused`, `indefinite_and_reserved_heads_are_refused`). POST-4 covers two-pair maps of 5 bytes (nightly). Strict key order, duplicates included, for other maps is tested (`map_keys_must_strictly_increase_by_encoded_bytes`, `strictKeyOrderRefusesUnsortedAndDuplicateKeys`).
- **P4, invalid or unusual bytes are rejected: partly proved.**
  - Proved:
    - A head that is not the shortest form of its argument is refused, whatever input holds it, for majors 0 to 6 and arguments of 1, 2, 4 and 8 bytes (INV-2, `non_shortest_head_is_refused`).
    - An indefinite length, or additional information 28 to 31, is refused for every major (INV-3, `indefinite_and_reserved_heads_are_refused`).
    - Every head that `decode_head` accepts is in range and in its shortest form, and every head refusal carries one of the codes a head can produce (head step lemma, clauses a and d).
    - `check` returns a code and never panics, for every input of up to four bytes, in both key modes (POST-2, `check_never_panics_on_up_to_four_bytes`). This harness runs in the nightly run, not the pull request gate (`islands/kani-nightly.txt`).
  - Tested, not proved:
    - Whole-input rejection beyond those bounds: truncation, depth and item limits, invalid UTF-8, negative integers, floats, simple values other than false and true, and integers of 2^63 or more (`CborTest.rejectsUnsupportedOrTruncatedInput`, `rejectsNestingDeeperThanEight`, `refusesMoreItemsThanTheCountLimitWithAReason`, and the Rust `unsupported_and_malformed_items_are_refused` and `depth_and_item_limits_are_exact`).
    - Trailing bytes: POST-3 is enumerated only for inputs of up to two bytes followed by one more byte, and POST-2 only up to three bytes (`check_on_every_input_of_up_to_three_bytes`).
    - Key order outside the request parsers is not enforced by design (see Compatibility of Released Producers), so an unsorted map in a released pairing is read, not rejected.
    - The Kotlin mapping of refusal codes, and the JNI binding (trusted base).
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
- Kani's stubbing replaces `decode_head` by `decode_head_model` as the four-byte walk assumes. The model returns only results that the head step lemmas allow for the real `decode_head`, so the walk covers the real `check` on the inputs it names.

### Trusted Base

The [shared trusted base](README.md#trusted-base-shared-by-every-proof) applies. This specification adds two entries of its own:

- the Kotlin mapping of refusal codes to messages (tested, not proved);
- the JNI slot numbers above, which are read from the NDK's `jni.h`, not from a running JVM.

### Out of Scope

- UR fragmentation and the fountain code. They are transport framing, and every fragmentation decodes to the same payload bytes.
- The pairing envelope's choice between raw and Brotli-compressed bodies. A pairing is written by Lensly, not requested, and it has two encodings (`PairingCodec.kt`, `encode` and the Brotli branch). The pairing, crypto-account and signature-response payloads keep the shortest-form rule and not the key order.
- Key order for maps of any size. POST-4 is bounded; the general rule holds by construction, and the Rust unit tests and the fuzz-seed differential test cover larger maps.

### Status

- Kani harnesses for POST-1, INV-1 to INV-3 (the head level, every length) and POST-4 (two-pair maps of 5 bytes). The five head-level harnesses run in the pull request gate; each was verified locally by `cargo kani --exact`, in 2 to 4 s. The POST-4 harness takes 1463 s on CI, so it is listed in `islands/kani-nightly.txt` and the nightly `kani-full` run verifies it, not the pull request gate.
- Kani harnesses for the head step lemma (clauses a to d, every buffer of up to 16 bytes): four harnesses, 2 to 4 s each, in the pull request gate.
- Kani harness for POST-2 at four bytes, `check_never_panics_on_up_to_four_bytes`: 384 s to 508 s locally (the host was shared), so it is listed in `islands/kani-nightly.txt`. Three mutants fail as they should: removing the shortest-form refusal in `decode_head` fails `head_step_is_its_shortest_encoding`, writing a head one byte short fails `head_step_advances_by_its_encoded_length`, and advancing `check` one byte too far fails the walk with an overflow on `bytes.len() - pos`.
- Established by enumeration, not by Kani: POST-2 for inputs of up to three bytes, and POST-3 for inputs of up to two bytes followed by any byte.
- Open: POST-2 for inputs longer than four bytes, and POST-3 for longer inputs. POST-3 compares the walks of two prefixes of one buffer, so the stub must fix every head's value and length (clauses a and b in full). With that stub, the four-byte walk at unwinding 10 did not finish in 20 minutes, so POST-3 was not attempted.
- Harness times and results are in the PR description.
- Fixed by this proof: #1806, with the examples of its unit tests and `CborTest`.
