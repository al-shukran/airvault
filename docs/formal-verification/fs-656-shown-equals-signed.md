# FS-656: Shown Equals Signed

Issue #656 asks that a user sees exactly what they sign. It has three properties. Property 1 (every signed field is shown or excluded with a reason) has its mechanical part proved: the coverage decision (FS-656-P1). Whether each chain decodes every signed field is tested, not proved. Property 2 (every row shows the correct value) is not yet proved (FS-656-P2). Property 3 (a request is signed only when that same request was reviewed and approved) is proved for the approval check (FS-656-P3), and its encoding and wiring are tested, as specified below.

## FS-656-P1 Field Coverage

### Purpose

Every field of the bytes a signature covers is shown in a row of the review, or is excluded with a stated reason. A review that leaves a decoded field unaccounted for is blocked. The coverage decision is proved here, and it covers the mechanical part of #656 property 1.

### State

- `coverage::uncovered(decoded, shown, excluded)` (islands/src/coverage.rs) takes three lists of field numbers and returns how many distinct numbers in `decoded` are in neither `shown` nor `excluded`.
- Kotlin numbers the fields of one review and calls `Islands.coverageUncovered` (`Review.uncoveredCount`, core/model). `Review.checked` adds the BLOCK warning when the count is not zero. The review screen's approval gate reads the same count.
- The rule has no state: the same three lists always give the same count.

### Preconditions

- None. The lists may have any length, in any order, and may repeat a number. The proofs bound each list (see Verification Criteria).

### Postconditions

- POST-1: the count is zero exactly when every number in `decoded` is in `shown` or in `excluded`.
- POST-2: the count is the number of distinct numbers in `decoded` that neither `shown` nor `excluded` holds. The proof states that count a second way.
- POST-3: the function returns, with no panic and no overflow.

### Invariants

- INV-1: adding a number to `shown` or to `excluded` never raises the count.
- INV-2: adding to `decoded` a number that neither `shown` nor `excluded` holds makes the count positive.

### Verification Criteria

- Each POST and INV has a Kani harness that reports VERIFIED, with no `kani::assume` beyond the list bounds and the premise of each INV.
- Bounds: each list is a symbolic array of four numbers with a symbolic length of at most four. A harness that adds a number to a list first bounds that list at three, so the extended list still has at most four. The rule judges each decoded number only by its membership in the other two lists, and the code runs one loop body for every decoded number. A bounded check over four numbers therefore covers every branch. This is an argument for longer lists, not a proof of them: a longer list runs the same body.

### Verification Method

- Kani bounded model checking: `cd islands && cargo kani --output-format=terse -j`. CI: the `kani` step of pr-ok runs every harness that `islands/kani-nightly.txt` does not list, when `islands/` changes. The six coverage harnesses are listed there, so nightly.yml's `kani` job runs them and the pull request gate does not.
- Tested, not proved: the JNI export reads the three `int[]` arguments through the JNI function table (islands/src/jni.rs). `CoverageUncoveredTest` checks the island against the Kotlin set difference on 2,000 generated number sets. `ReviewCoverageTest` checks `checked()` with and without an unshown field.

#### P1 Chain Decoded Sets (Tested, Not Proved)

Each chain's decoded set should hold every field its signed bytes carry. Only the Bitcoin case has a test of the fields themselves:

- Bitcoin: `BitcoinReviewTest.theVersionAndEachInputsPreviousOutputSighashAndScriptAreDecodedAndExcluded` checks that the version and each input's previous output and sighash type are decoded and excluded, and that removing the exclusions blocks the review. `BtcSignedBytesFromReviewTest` (`shared/src/test/java/app/lensly/core/btc/BtcSignedBytesFromReviewTest.kt`) checks the Bitcoin decoded set against real PSBT bytes: every field a signed digest commits to is shown or excluded, the spent script included, and removing any one exclusion blocks the review.
- EVM (`EvmReviewTest`, `EvmTypedReviewTest`), Solana (`SolanaReviewRowsTest`, `SolanaOriginTest`) and Algorand (`AlgorandReviewTest`) check that every decoded field of their reviews is shown or excluded. They do not check that the decoded set equals the signed fields.

### Traceability

| Item | Harness or test | Code |
| :--- | :--- | :--- |
| POST-1 | `zero_exactly_when_every_decoded_id_is_shown_or_excluded` (nightly) | `islands/src/coverage.rs` |
| POST-2 | `count_equals_spec_for_every_bounded_input` (nightly) | `islands/src/coverage.rs` |
| POST-3 | `never_panics_and_counts_at_most_the_decoded_ids` (nightly) | `islands/src/coverage.rs` |
| INV-1 | `adding_a_shown_id_never_raises_the_count` (nightly), `adding_an_excluded_id_never_raises_the_count` (nightly) | `islands/src/coverage.rs` |
| INV-2 | `a_decoded_id_nothing_covers_makes_the_count_positive` (nightly) | `islands/src/coverage.rs` |
| The Kotlin decision | `CoverageUncoveredTest`, `ReviewCoverageTest` | `core/model/src/main/kotlin/app/airvault/core/model/Review.kt` (`uncoveredCount`, `checked`) |
| The Bitcoin fields (P1 chain set) | `BitcoinReviewTest.theVersionAndEachInputsPreviousOutputSighashAndScriptAreDecodedAndExcluded`, `BtcSignedBytesFromReviewTest` | `chains/bitcoin/signer/src/main/kotlin/app/airvault/chains/bitcoin/signer/BitcoinReview.kt` (`decodedFields`, `excludedFields`) |
| The EVM message and typed-data fields (P1 chain set) | `EvmPersonalMessageSignedBytesFromReviewTest`, `EvmTypedDataSignedBytesFromReviewTest` | `chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/EvmReview.kt` (`message`, `typed`), `EvmTypedReview.kt` (`typedPart`) |

### Assumptions

- Kotlin gives one number to each field of one review, and the same field gets the same number in all three lists (`Review.uncoveredCount`, tested by `ReviewCoverageTest`).
- The JNI array reads pass the three lists unchanged (islands/src/jni.rs). They are tested, not proved, and the function-table indexes they use are those of the JDK's `jni.h`.
- The Bitcoin sighash exclusion holds because the signer refuses every sighash type other than ALL (DEFAULT on taproot) for each input it signs, and signs only inputs it owns (`BtcSigner.review` and `BtcSigner.sign`). The refusal is tested by `BtcSignerRefusalTest.sighashOtherThanAllIsRefusedForAnOwnedInput`, not proved.
- The Bitcoin spent-script exclusion holds because the signer signs an owned input only when its spent script is the script of the account's own key at its derivation path (`BtcSigner.ownerOf`, which runs before any signature is made), and it signs no input the wallet does not own (`BtcSigner.sign`). A nested input's redeem script is fixed by its spent script, which commits to it by hash. The exclusion is tested by `BtcSignedBytesFromReviewTest`, not proved.

### Trusted Base

The [shared trusted base](README.md#trusted-base-shared-by-every-proof) applies. This specification adds one entry of its own: the JNI array reads (the function-table indexes and the copy of each `int[]`), which are tested, not proved.

### Out of Scope

- Property 2 (row values): see FS-656-P2.
- Whether the decoded sets of the EVM transaction, Solana and Algorand reviews equal their signed fields. The Bitcoin case, EVM personal messages and EVM typed data are tested field by field.

### Status

The coverage decision is proved: six harnesses over lists of at most four numbers, run nightly and not in the PR gate. The chain decoded sets are tested, not proved. The Bitcoin gap of #1816 is fixed: the version, each input's previous output and each input's sighash type are decoded, and each is excluded with a reason. The spent script of each input is decoded too and excluded with a reason, which closes the gap of #1838.

The signed bytes are rebuilt from the covered fields for every fixture of these tests:

- Algorand, `AlgoSignedBytesFromReviewTest` (`shared/src/test/java/app/lensly/core/algorand/AlgoSignedBytesFromReviewTest.kt`): the py-algorand-sdk vectors, and two transactions the review tests build (a payment with a lease, a group, a note and a close-to, and an opt-in with a lease and a group). The four vectors the review refuses are checked against their refusal reasons.
- EVM, `EvmSignedBytesFromReviewTest` (`chains/evm/signer/src/test/kotlin/app/airvault/chains/evm/signer/EvmSignedBytesFromReviewTest.kt`): legacy, EIP-2930 and EIP-1559 transfers, the seven decoded calls, and an unknown call under the Warn policy.
- EVM personal messages, `EvmPersonalMessageSignedBytesFromReviewTest` (`chains/evm/signer/src/test/kotlin/app/airvault/chains/evm/signer/EvmPersonalMessageSignedBytesFromReviewTest.kt`): nine messages, ASCII text with and without a chain, bytes that are not UTF-8 (shown as hex), an empty message, a 32-byte printable message and a 32-byte hash, multi-byte text, a line break and a tab, and a 300-byte message. The EIP-191 digest of the bytes read back from the Message row equals the digest `MessageSigner` passes to its key. The one exclusion is the header's chain ID, and removing it blocks the review.
- EVM typed data (EIP-712), `EvmTypedDataSignedBytesFromReviewTest` (`chains/evm/signer/src/test/kotlin/app/airvault/chains/evm/signer/EvmTypedDataSignedBytesFromReviewTest.kt`): ten documents: an ERC-2612 Permit, the Permit2 single, transfer and batch layouts, a permit whose domain names no chain, a mail message under a chain-only domain, an EIP-3009 transfer with a bytes32 nonce, a struct inside an array, a bytes20 value, and a domain with a salt. A test-only EIP-712 encoder, written from the standard, rebuilds the domain separator and the message hash from the decoded values of the covered fields. The rebuilt digest equals the digest `TypedDataSigner` passes to its key, and the rebuilt hashes equal the Domain Hash and Message Hash rows. Every typed field is shown in a row, and the one exclusion is the header's chain ID, which removing blocks the review.
- Solana, `SolanaSignedBytesFromReviewTest` (`shared/src/test/java/app/lensly/core/solana/SolanaSignedBytesFromReviewTest.kt`, encoder `SolanaTestEncoder` beside it): the ten reviewed vectors of `vectors/solana` that the review tests use, covering a SOL transfer, SPL and Token-2022 transfers, a compute-budget and priority-fee message, a v0 message, an unknown program and a maximum-size message. The two v0 vectors that send to a lookup-table account are refused by design, and the test checks that refusal. Every signed field of each message is shown by a row or excluded with its reason. The exclusions, each with its reason in `SolanaReview.kt`, are: the version byte (same meaning, encoding only); the two read-only header counts and each account's writable flag (these decide only whether an account may be written; the shown program, data and accounts decide what each instruction does, so another flag either makes the transaction fail or leaves its effect unchanged; it cannot change where value goes); an account no instruction uses; the key table order and the instruction indices (each key is shown by address in its row or is excluded under its own reason; the order only encodes which key a row names); a v0 message's lookup structure (each slot is shown by table and index); an instruction's kind and layout (its row names the kind); the sysvar accounts of the nonce instructions (the decoder reads them only as those sysvars); and the System and token program accounts of an associated token account create (the decoder reads the create only with those). The writable flags and the read-only counts are the exclusion for owner review. A test flips one signer from writable to read-only on a constructed TransferChecked and checks that the rows stay identical, and another removes each exclusion in turn and checks that the review blocks the request.

- Bitcoin, `BtcSignedBytesFromReviewTest` (`shared/src/test/java/app/lensly/core/btc/BtcSignedBytesFromReviewTest.kt`): eight PSBTs parsed from real bytes, one per Script Type with and without the previous transaction, and a request with two owned inputs and a foreign input. The digest of each owned input, rebuilt from the values on covered paths alone, equals the digest the signer passes to its keys.

The Bitcoin exclusions, each with its reason in `BitcoinReview.kt`:

- the version (`VERSION_REASON`), the previous output (`PREVOUT_REASON`) and the sighash type (`SIGHASH_REASON`) of every input;
- the spent script of an owned input (`OWNED_SCRIPT_REASON`): the signer signs it only when the script is the account's own key script;
- the spent script of a foreign input (`FOREIGN_SCRIPT_REASON`): the wallet does not sign that input.

Not yet tested: EVM multicalls and registry steps. Bitcoin's non-default sighash types are refused for owned inputs (`BtcRefusal.SighashNotAll`), so no signed fixture carries one.

## FS-656-P2 Row Values

### Purpose

Every review row shows the correct value for its field, not only the correct field name. It covers #656 property 2.

The property has four parts. Each chain states which of them is compiled, proved or trusted:

- P2-a, COMPILED: the bytes a key signs are built from one list of the chain's sealed signed-field values, and nothing else.
- P2-b, COMPILED: the review builds its rows for the signed values from the same list. For Bitcoin, Algorand and Solana, one exhaustive `when` maps each value to a shown row or an excluded field with a reason, so a new kind of field does not compile until it is shown or excluded. For the EVM chains, the rows read their values from the transaction or message that the list builds.
- P2-c, PROVED: each shown value's text comes from a display function. A Lean proof shows that a reader who reads the text gets back exactly the value, so two different values never show the same text.
- P2-d, TRUSTED: the chain's encoder, hash and address codec turn the list into signed bytes and addresses. These are named in the Trusted Base below.

Together, two requests whose shown rows are equal sign the same value for every shown field. Every signed field is shown or excluded with its stated reason. The read-back tests stay as regression tests. They are not the proof.

### Property Text Per Chain

| Chain | Sealed signed fields | Signed bytes built from them | Shown values | Excluded, each with its reason |
| :--- | :--- | :--- | :--- | :--- |
| Bitcoin | `BtcSignedField`: version, previous output, input amount, sequence, spent script, sighash, output amount, output script, locktime | `BtcSigned`: the transaction, the spent outputs and the sighash, hashed by bitcoin-kmp | Amounts, sequence, output address or script, locktime | Version, previous output, sighash, spent script (existing reasons) |
| EVM transaction | `EvmTxField`: type, chain ID, nonce, to, value, data, gas limit, gas price, priority fee, max fee, access list | `EvmSigned(fields).tx`, RLP-encoded, hashed with keccak | Value and fees, nonce, gas limit, chain ID, to address, data (decoded call rows, or calldata hex) | Type (implied by the fee rows), access list (existing reason) |
| EVM personal message | `EvmMessageField.Message`: the message bytes | The EIP-191 digest of those bytes | The message, as text or hex | Header chain ID (existing reason) |
| EVM typed data | One fold over the document (`TypedData.fold`), with one leaf for each `TypedValue` | The EIP-712 digest, from the hash algebra of the same fold | Integers, addresses, bytes, booleans, strings, dates | Header chain ID (existing reason) |
| Solana transaction | `SolanaSignedField`: version, required signatures, read-only counts, account keys, recent blockhash, instructions, lookups | `SolanaMessageEncoder` output, signed with Ed25519 | Amounts, addresses, raw data, instruction fields | Version byte, role flags, key order, instruction indices, lookup structure, instruction kind, sysvars, associated token account system accounts (existing reasons) |
| Solana off-chain message | None: it is not a transaction | The `sol.signData` bytes, unchanged (see Known Gaps) | Domain, format, signers, text | None |
| Algorand | `AlgoSignedField`: one object per msgpack key (type, sender, receiver, amount, fee, rounds, genesis, note, lease, group, close-to, asset ID, and the rest) | `AlgoTxnEncoder` output with the "TX" prefix, signed with Ed25519 | Amounts, round and asset IDs, addresses, note, lease and group | The existing `excludedFields()` reasons |

### Status

One line per chain. COMPILED, PROVED, TRUSTED and TESTED are used as defined above. TESTED means a test checks the value; it is not a proof.

- **Bitcoin.** COMPILED: `BtcSignedField` (sealed); `BtcSigned` builds the transaction, the spent outputs and the sighashes from the list alone; `BtcSigner.sign` refuses a PSBT whose transaction the list does not rebuild; `BitcoinReview.accounted` (exhaustive `when`) makes each row. The output address comes from the field, which carries the address its script pays (`BtcSignedField.kt`, PR #2074). PROVED: the amount text (`read_decimalText`, `amountText_injective`), the sequence text (`read_hex32Upper`, `hex32Upper_injective`), the hex form of a script (`read_hexText`, `hexText_injective`), and the locktime text (`forms_prefix_disjoint`, `threshold_block`, `threshold_date`, `readback_below_threshold`, `date_not_read`). TRUSTED: bitcoin-kmp's signing hashes and address encoder, and the JDK formatter `LOCK_TIME_DATE`. TESTED only: the `OP_RETURN` form of `scriptText`.
- **Algorand.** COMPILED: `AlgoSignedField` (sealed, one object per msgpack key) and `AlgoSigned` (the `AlgoTxnEncoder` output); `AlgorandSigner` signs those bytes and `AlgorandReview.accounted` makes each row (PR #2066). PROVED: amounts with a decimal count (`DisplayValue.Amount` through `decimalText`, `read_decimalText`), and the summary amount through `trimmedAmount` (`read_trimmedText`). TRUSTED: `AlgoAddress.encode`, and the in-house msgpack encoder `AlgoTxnEncoder`, cross-checked by vectors. TRUSTED, not proved: amounts without a decimal count, shown in base units by the JDK integer text. TESTED only: the note text (`printableText`), and the read-back of every row from the rows alone (PR #2091, issue #1984).
- **EVM transaction.** COMPILED: `EvmTxField` (sealed) and `EvmSigned`. `TxSigner.signatureOf` takes the `EvmSigned` and keeps the refusal when its bytes differ from the request, and the review builds its transaction from the same `EvmSigned` (`EvmReview.kt`). This is the signing side and the transaction rows (PR #2068). PROVED: amounts (`Amounts.format` calls `trimmedText`, `read_trimmedText`) and hex data (`hexText`, `read_hexText`). TRUSTED: the in-house RLP encoder (`Rlp.kt`) and `UnsignedTx.encode`, cross-checked by vectors; web3j's `Hash.sha3` and `Keys.toChecksumAddress`. A decoded call is shown only when it re-encodes to the signed calldata (PR #2088, issue #1999). Otherwise the calldata is shown as hex. That is a run-time check, not a compile-time fact. TESTED only: the text of names and text arguments (`printableOrHex`), the multicall batch values (issue #2089, see Known Gaps), and the shapes `multicall`, `aggregate`, `aggregate3` and nested batches, which are not yet read back.
- **EVM personal message.** COMPILED: `EvmMessageField` (sealed); `messageBytesOf` is an exhaustive `when`; `MessageSigner.signatureOf` takes the field, and the review's Message rows read the same bytes (PR #2071). PROVED: the hex form of the Message row (`hexText`, `read_hexText`). TRUSTED: keccak from web3j, for the EIP-191 digest. TESTED only: the text form of the message (`printableMessage`).
- **EVM typed data.** COMPILED: one traversal. `TypedData.fold` with `TypedAlgebra` drives both the EIP-712 hash (`HashAlgebra`) and the review rows (`TypedRows` in `EvmTypedReview.kt`), so both visit the same leaves in member order (PR #2086, merged in b3d686b1e). PROVED: strings (`quotedOrHex`: `read_quoted`, `read_hex_branch`, `quotedOrHex_injective`, `QuotedText.lean`, PR #2081); dates (`dateText`: `date_branch`, `fallback_branch`, `forms_prefix_disjoint`, `readback_fallback`, `date_not_read`, `DateText.lean`, PR #2085); bytes (`hexText`). TRUSTED: integers (`BigInteger.toString`, not `decimalText`), addresses (`Keys.toChecksumAddress`), the classification in `isPrintableText` (`Printable.kt`), UTF-8 encoding and decoding, and the JDK date formatter. TESTED only: booleans and the empty-string text.
- **Solana transaction.** COMPILED: `SolanaSignedField` (sealed, eight kinds); `SolanaSigned` builds the bytes from the list, `SolanaSigner` refuses bytes that differ from the request, and `SolanaReview.accounted` makes each row (PRs #2078, #2080, #2087; snapshot PR #2082). PROVED: amounts (`decimalText` calls `trimmedText`, `read_trimmedText`). TRUSTED: the in-house message encoder, which is byte-identical on every fixture (`SolanaMessageEncoder`), and the base58 codec (`SolanaAddressCodec`). TESTED only: the text rows, and the read-back of values from the rows (`SolanaSignedBytesFromRowTextTest`).
- **Solana off-chain message.** Not composed from fields. `SolanaSigner` signs `sol.signData` unchanged, and `offchainAccounted` makes the rows (PR #2087). PROVED: nothing. TESTED only: the rows, through the snapshot (PR #2082).

### Traceability

Each row names a theorem in the Lean file, the Kotlin function it transcribes, and the `#eval` pin that fails when that Kotlin text changes. The pin reads the Kotlin file and fails if it no longer contains the transcribed lines verbatim.

| Lean theorem | Kotlin function (file) | Pin |
| :--- | :--- | :--- |
| `read_decimalText`, `amountText_injective` | `decimalText`, `scaled` (`core/model/.../Review.kt`) | `Amounts.lean`, `#eval` at line 341 |
| `read_trimmedText` | `trimmedText` (`Review.kt`), called by `trimmedAmount`, `Amounts.format` (`chains/evm/signer/.../registry/Amounts.kt`) and `decimalText` (`chains/solana/signer/.../SolanaReview.kt`) | `Amounts.lean`, `#eval` at line 341 |
| `read_hexText`, `hexText_injective` | `hexText`, `HEX` (`Review.kt`), called by `DisplayValue.Bytes` and `ByteArray.toHex` (`core/signer-api/.../wallet/Hex.kt`) | `Hex.lean`, `#eval` at line 175 |
| `read_hex32Upper`, `hex32Upper_injective` | `hex32Upper`, `HEX_UPPER` (`Review.kt`), called by `sequenceText` (`chains/bitcoin/signer/.../BitcoinReview.kt`) | `Hex.lean`, `#eval` at line 175 |
| `threshold_block`, `threshold_date`, `forms_prefix_disjoint`, `readback_below_threshold`, `date_not_read` | `lockTimeText`, `lockTimePoint`, `LOCK_TIME_DATE` (`BitcoinReview.kt`), `LOCK_TIME_THRESHOLD` (`BtcReview.kt`) | `LockTime.lean`, `#eval` at line 226 |
| `read_quoted`, `read_hex_branch`, `quotedOrHex_injective`, `forms_disjoint` | `quotedOrHex`, `printableEscaped`, `utf8Hex` (`chains/evm/signer/.../EvmTypedReview.kt`), `hexText` (`Review.kt`) | `QuotedText.lean`, `#eval` at line 262 |
| `date_branch`, `fallback_branch`, `forms_prefix_disjoint`, `readback_fallback`, `date_not_read` | `dateText`, `LAST_DATE_SECOND`, `DATE` (`Review.kt`), called by `EvmTypedReview.kt` | `DateText.lean`, `#eval` at line 312 |

### Trusted Base

The [shared trusted base](README.md#trusted-base-shared-by-every-proof) applies. This specification adds these entries, which are trusted and not proved:

- bitcoin-kmp: `Transaction.hashForSigning`, `hashForSigningTaprootKeyPath`, `Script.parse` and `write`, and `Bitcoin.addressFromPublicKeyScript`.
- web3j: `Hash.sha3` and `Keys.toChecksumAddress`.
- In-house encoders, cross-checked by test vectors and not re-proved: `Rlp.kt` and `UnsignedTx.encode` (EVM), the EIP-712 encoder in `TypedData.kt`, the msgpack encoder `AlgoTxnEncoder` and `AlgoAddress` (Algorand), and `SolanaMessageEncoder` and `SolanaAddressCodec` (Solana). Moving an encoder between modules is allowed. Changing its output is not.
- JDK: `BigInteger.toString`, `abs`, `signum`, `divideAndRemainder` and `pow`; `String.padStart`; `DateTimeFormatter` (`LOCK_TIME_DATE` and `DATE`); `LocalDateTime.MAX`; UTF-8 encoding and decoding; and `Character.getType`, which `isPrintableText` (`Printable.kt`) uses to classify text.

### Known Gaps

- Solana off-chain messages sign `sol.signData` unchanged. Their rows are not built from a sealed field list.
- Two Solana v0 fixtures that send to a lookup-table account are refused by the review: `v0-sol-transfer-alt` and `v0-alt-readonly-raw`. The refusal is tested, not proved.
- Issue #2089 (open): a Multicall3 `aggregate3Value` call's `value` argument and its `value` flag share the review path `evm.data.call[i].value`. A read-back check that looks up that path can pass on the wrong row. PR #2104 (open) gives the batch value its own path. Until it merges, the batch value rows are not proved.
- Issue #2079 (open decision): a Universal Router batch with one command Lensly cannot read can reach Hold to Sign without the required tick. This concerns the acknowledgement tick, not the value of any row.
- The text forms that are not proved: the personal message text, EVM names and text arguments, Algorand notes, Solana text rows and the `OP_RETURN` form of a Bitcoin script.
- Booleans and integers in EIP-712 data are written by the JDK (`BigInteger.toString`), and are trusted, not proved.

## FS-656-P3 Approval Binding

### Purpose

A signature is made only for the request that was reviewed and approved, for the wallet and the account that were approved. The approval is bound to a contract that names the wallet ID, the account index and the whole request its review was built from, its header and its body, and the signing call checks that binding before any key is opened. It covers #656 property 3.

### State

- `Approval` (core/model) holds the review, the acknowledged checks and `approvedDigest`, the SHA-256 of the approved contract: a fixed tag, the wallet ID, the account index (a presence flag, then the number when there is one) and the canonical encoding of the request its review was built from (`contractOf`). Only `Approval.of` creates one. It exists only in memory: the sign flow holds it in `SignStep.AppConfirming` and passes it to `VaultSignPorts.appSign`. Only its `acknowledged` list is recorded.
- `AppRequest.canonicalBytes` (core/signer-api) is that encoding. It writes the header field by field (the app, the chain, the kind, and each signer's fingerprint and derivation path, then the request ID), then the body. Each text or byte field is preceded by its length, each count by a number, and each optional value by a presence flag.
- `approval::verdict` (islands/src/approval.rs) decides the comparison: `APPROVED` (0) when the approved digest and the digest of the contract being signed are equal byte for byte, otherwise `NOT_APPROVED_REQUEST` (bit 0). `Approval.approves` calls it through `Islands.approvalVerdict`. The SHA-256 digests are computed in Kotlin.

### Preconditions

- The approval is made with `Approval.of(review, ticked, walletId, accountIndex, requestBytes)`, where `walletId` and `accountIndex` are those of the `AppPrepared.Ready` the review was built from (`accountIndex` is null for a key that is no account's), and `requestBytes` is the canonical encoding of its request. `SignFlow.approve` passes them from the reviewed step.
- The sign call receives the `AppPrepared.Ready` that holds the reviewed request.

### Postconditions

- POST-1: `VaultSignPorts.appSign(ready, approval)` signs only when `approval.approves(ready.walletId, ready.accountIndex, ready.request.canonicalBytes())`. Otherwise it throws `IllegalArgumentException` before `WalletStore.withKeys` opens any key, so no signature is produced. The sign flow records that refusal under the request's wallet, as it records other refusals before signing.
- POST-2: `approves(w, a, e)` holds if and only if `w`, `a` and `e` are the wallet, the account and the request encoding the approval was made from, up to a SHA-256 collision.
- POST-3: `approval::verdict(approved, requested)` returns `APPROVED` exactly when the two digests are equal byte for byte, the same length and the same bytes, and `NOT_APPROVED_REQUEST` otherwise. No input panics. Kani proves it for digests of up to 32 bytes.

### Invariants

- INV-1: `approvedDigest` is computed once, when the approval is made, and never changes.
- INV-2: no signature is made except through `appSign`, which runs the check first (see Traceability).
- INV-3: the encoding covers every field of the header (`RequestHeader`, `SignerRef` and `PathStep`) and the body, and distinct requests have distinct encodings, because every variable-length part is length-prefixed.
- INV-4: the contract covers the wallet ID and the account index as well as the request, and distinct (wallet, account, request) triples have distinct contracts: the wallet is length-prefixed, the account carries a presence flag, and the request comes last.

### Verification Criteria

- Each POST-3 claim has a Kani harness in `islands/src/approval.rs` that reports VERIFIED, over digests of up to 32 bytes each (`LONGEST`, the SHA-256 length), with no `kani::assume` beyond that bound, the lengths, and the one differing byte: `approved_exactly_when_the_digests_are_equal` (POST-3, and the approved case in both directions), `a_single_differing_byte_is_refused` (a single byte in either digest), `digests_of_different_lengths_are_refused` (the length part of the one condition) and `never_panics_and_returns_a_defined_verdict`.
- `AppRequestBytesTest` changes each field of the header and the body in turn, and finds no two equal encodings. It also shows that a byte moved from the body into the request ID changes the encoding.
- `ApprovalTest` shows that an approval signs exactly the bytes it was given for and refuses a one-byte change, a longer input and an empty input. `anApprovalForOneWalletRefusesTheSameRequestOfAnotherWallet` and `anApprovalForOneAccountRefusesTheSameRequestOfAnotherAccount` refuse the same request, with identical bytes, for another wallet, another account or no account. `theApprovedDigestIsTheSha256OfTheDomainSeparatedContract` pins the layout of the contract with a test vector.
- `VaultSignPortsTest.anApprovalRefusesTheSameRequestOfAnotherWalletOrAccount` signs a ready for another wallet and a ready for another account, with the approved request's bytes, and refuses both before any key is opened.
- `VaultSignPortsTest.anApprovalSignsNoOtherRequestOfTheSameAccountAndChain` approves one transfer, refuses a second transfer from the same account on the same chain, and still signs the approved one.
- `VaultSignPortsTest.anApprovalSignsNoOtherFingerprintOfTheSameRequest` and `VaultSignPortsTest.anApprovalSignsNoOtherSignerPathOfTheSameRequest` refuse a request that differs from the approved one only in its header. The fingerprint test fails on the body-only binding, which signed that request.
- `VaultSignPortsTest.aRequestForAKeyOutsideTheEvmScopeIsRefusedWhenItIsSigned` shows that a forged header is refused before any key is derived. `VaultSignPortsTest.aRequestForAKeyOutsideTheEvmScopeIsRefusedByTheKeyAccessWhenItWasApproved` shows that the key scope still refuses an out-of-scope key once the owner has approved that request.

### Verification Method

- Kani proves the comparison: `cd islands && cargo kani --exact --harness approval::proofs::<name>` for each harness named above. The pull request gate runs them, since `islands/kani-nightly.txt` does not list them.
- Tested, not proved: the encoding, the SHA-256 digests and the JNI copy of the two digests. `ApprovalVerdictTest` checks `Islands.approvalVerdict` against `MessageDigest.isEqual` on 1,000 seeded pairs of digests. `ApprovalTest` and `VaultSignPortsTest` check the approval through `Approval.approves` and `appSign`.
- Run the test classes named in Verification Criteria with the unit tests of `:core:signer-api`, `:core:model`, `:app` and `:shared`.

### Traceability

| Item | Test | Code |
| :--- | :--- | :--- |
| POST-1, INV-2 | `anApprovalSignsNoOtherRequestOfTheSameAccountAndChain`, `anApprovalSignsNoOtherFingerprintOfTheSameRequest`, `anApprovalSignsNoOtherSignerPathOfTheSameRequest`, `anApprovalRefusesTheSameRequestOfAnotherWalletOrAccount` | `app/src/main/java/app/lensly/ui/flow/VaultSignPorts.kt` (`appSign`) |
| POST-2, INV-1, INV-4 | `anApprovalSignsOnlyTheRequestBytesItWasGivenFor`, `anApprovalForOneWalletRefusesTheSameRequestOfAnotherWallet`, `anApprovalForOneAccountRefusesTheSameRequestOfAnotherAccount`, `theApprovedDigestIsTheSha256OfTheDomainSeparatedContract` | `core/model/src/main/kotlin/app/airvault/core/model/Approval.kt` (`of`, `approves`, `contractOf`) |
| POST-3 | `approved_exactly_when_the_digests_are_equal`, `a_single_differing_byte_is_refused`, `digests_of_different_lengths_are_refused`, `never_panics_and_returns_a_defined_verdict` (Kani, `approval::proofs`); `ApprovalVerdictTest` (the JNI mapping) | `islands/src/approval.rs` (`verdict`), `islands/src/jni.rs` (`approvalVerdict`), `core/islands/src/main/kotlin/app/airvault/core/islands/Islands.kt` (`approvalVerdict`) |
| INV-3 | `everyFieldOfTheHeaderAndTheBodyChangesTheEncoding`, `aByteMovedFromTheBodyIntoTheRequestIdChangesTheEncoding` | `core/signer-api/src/main/kotlin/app/airvault/core/signer/AppRequestBytes.kt` (`canonicalBytes`) |
| The approval is made from the reviewed request | Covered by the sign flow tests | `app/src/main/java/app/lensly/ui/flow/SignFlow.kt` (`approve`) |

### Assumptions

- The sign call receives the same `AppPrepared.Ready` the approval was made from. The sign flow holds both in `SignStep.AppConfirming`, and `appSign` reads `ready.request`.
- No code persists or sends an `Approval`. The sign flow records only its `acknowledged` list.
- A chain app's `sign` receives the request unchanged. `AppRequest` is an immutable data class.
- Both digests are SHA-256 digests, 32 bytes long, which is the only length Kotlin passes. The Kani proofs cover every length up to 32, and they compare the lengths too.

### Trusted Base

The [shared trusted base](README.md#trusted-base-shared-by-every-proof) applies. This specification adds four entries of its own:

- SHA-256 as `java.security.MessageDigest` implements it on the JVM and on Android (trusted, not proved);
- the JNI copy of the two digests into the island (`copy_bytes` and `approvalVerdict` in islands/src/jni.rs), which is tested, not proved; its slots are `GetArrayLength` (171) and `GetByteArrayRegion` (200) in the JDK's jni.h;
- the encoding in `canonicalBytes` is tested, not proved, to cover every field it is meant to cover;
- the contract encoding `contractOf` (core/model, Approval.kt) is tested, not proved: its layout is pinned by `theApprovedDigestIsTheSha256OfTheDomainSeparatedContract`.

### Out of Scope

- Property 1 and property 2 (see their sections above).
- The chain apps' own checks, which are unchanged. They still run after the approval check, for example EVM's check that the signing key is the review's From row.

### Status

Property 3 is proved for the approval check: `approval::verdict` approves a request exactly when its digest equals the approved digest byte for byte, for digests of up to 32 bytes. The approved digest is the SHA-256 of the contract, which names the wallet, the account and the request, so `appSign` refuses any request whose header or body differs from the one approved, and any request for another wallet or account, before any key is opened. It does so through `Approval.approves`, which asks the island. The encoding and the JNI mapping are tested, as listed above. The coverage decision of property 1 is proved (FS-656-P1). Property 2 is not yet proved (FS-656-P2).
