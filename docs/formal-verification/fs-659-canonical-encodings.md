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
- POST-2 (no panic): `check` returns, and never panics, for every input of up to three bytes, at the production limits and in both key modes. This is established by enumerating every such input in a unit test. Kani does not check `check` for longer inputs (see Status).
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

- Kani bit-precise bounded model checking, with Kani 0.68.0 and rustc 1.98.1. The head harnesses cover every buffer of 0 to 9 bytes, and a head is at most nine bytes, so they cover every head of every input. The two-pair harness covers the 5-byte maps (POST-4). Kani did not finish a harness over symbolic `check` inputs of 4 bytes within 30 minutes, so POST-2 and POST-3 rest on the enumeration test of inputs of up to three bytes.
- Why the head proofs cover every input: `check` reads each head only through `decode_head`, and a head is at most nine bytes. So POST-1 and INV-1 to INV-3 hold for every head of an input of any length. The bounded harnesses cover the structure of containers, key order and the trailing rule only for the sizes stated above.
- Command: `cd islands && cargo kani`. CI reruns it when a file under `islands/` changes.
- Supporting evidence, not proof: the Rust unit tests; the Kotlin differential test over the CBOR fuzz seeds, which checks `encode(decode(b)) == b` for every accepted seed (#659 P2); and the Keystone vectors.

### Traceability

| Item | Harness or test | Code |
| :--- | :--- | :--- |
| POST-1, INV-1 | `head_never_panics`, `accepted_head_is_its_shortest_encoding`, `each_admitted_value_has_one_encoding` | `islands/src/cbor.rs` |
| INV-2 | `non_shortest_head_is_refused` | `islands/src/cbor.rs` |
| INV-3 | `indefinite_and_reserved_heads_are_refused` | `islands/src/cbor.rs` |
| POST-2, POST-3 (enumeration, not Kani) | `check_on_every_input_of_up_to_three_bytes` | `islands/src/cbor.rs` |
| POST-4 | `accepted_two_pair_maps_have_increasing_keys` | `islands/src/cbor.rs` |
| Refusals of #1806 | `non_shortest_arguments_are_refused_in_every_size`, `map_keys_must_strictly_increase_by_encoded_bytes`, `CborTest` | `islands/src/cbor.rs`, `core/signer-api/.../Cbor.kt` |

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
- Established by enumeration, not by Kani, for inputs of up to three bytes: POST-2 and POST-3.
- Open: POST-2 and POST-3 for longer inputs. A Kani harness over symbolic 4-byte inputs of `check` did not finish within 30 minutes on the shared machine, and the bounded harnesses for larger inputs were not attempted.
- Harness times and results are in the PR description.
- Fixed by this proof: #1806, with the examples of its unit tests and `CborTest`.
