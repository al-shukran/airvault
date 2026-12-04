# FS-656: Shown Equals Signed

## Claims
### Scope
- P1 Every field in the bytes that get signed appears in the review rows, or is explicitly excluded with a reason. — PART: restated as "every value of Lensly's own signed-field list is shown or excluded with a reason, and the bytes a key signs are built from that list alone". That a chain reads those bytes field for field as Lensly's list names them is not claimed. The coverage decision carries its bound. [accepted 2026-12-05]
- P2 Every row shows the correct value for its field, not just the correct field name. — PART: restated as "a row's text is the value Lensly put in the signed list, or reads back to it". Integer and date texts made by the JDK, base58 and address texts made by a library, and Lensly's encoders against any outside standard (RLP, EIP-712, msgpack, the Solana message, base32) are not claimed. [accepted 2026-12-05]
- P3 A request cannot be signed unless that same request was reviewed and approved. — PART: the sign-time digest check is proved for digests of up to 32 bytes; that the digest is the SHA-256 of a contract naming the wallet, the account and the whole request, and that the approval is made from the reviewed request, are tested. [accepted 2026-12-05]
### Our Code
- P1.1 A review with a decoded field that is neither shown nor excluded is blocked, for lists of at most four field numbers each. [PROVED: zero_exactly_when_every_decoded_id_is_shown_or_excluded, count_equals_spec_for_every_bounded_input, never_panics_and_counts_at_most_the_decoded_ids, adding_a_shown_id_never_raises_the_count, adding_an_excluded_id_never_raises_the_count, a_decoded_id_nothing_covers_makes_the_count_positive]
- P1.2 The same field always takes the same number and different fields take different numbers. [PROVED: same_field_same_number, different_fields_different_numbers, numbers_covered_iff_fields_covered]
- P1.3 The coverage export passes its three arrays unchanged and blocks a null array. [PROVED: coverage_export_passes_the_three_arrays_unchanged, coverage_export_blocks_a_null_array]
- P1.4 The Bitcoin, Algorand and Solana decoded sets are computed from the signed list by an exhaustive `when`. [COMPILED: BtcSignedField, AlgoSignedField, SolanaSignedField, SolanaOffchainField]
- P1.5 The EVM transaction decoded set is computed from the signed list by an exhaustive `when`. [COMPILED: EvmTxField]
- P1.6 The EVM message decoded set is computed from the signed field by an exhaustive `when`, and the typed-data set by the fold that hashes it. [COMPILED: EvmMessageField, TypedAlgebra]
- P1.7 The Bitcoin exclusions (version, previous output, sighash, spent script) are made only for the stated reasons. [TESTED: BitcoinReviewTest, DecodedSetSnapshotTest] [accepted 2026-12-05]
- P2.1 The bytes a key signs are built from one sealed list per chain and nothing else. [COMPILED: BtcSigned, AlgoSigned, EvmSigned, SolanaSigned, OffchainSigned, EvmMessageField]
- P2.2 The rows of the signed values are built from the same list. [COMPILED: BtcSignedField, AlgoSignedField, SolanaSignedField, EvmTxField]
- P2.3 Amount texts read back to the amount, and equal texts mean equal amounts. [PROVED: read_decimalText, amountText_injective, read_trimmedText, read_amountsFormat, amountsFormat_injective, read_groupedAmount, groupedAmount_injective, read_suffixedDecimal, read_suffixedTrimmed]
- P2.4 Hex texts read back to the bytes. [PROVED: read_hexText, hexText_injective, read_hex32Upper, hex32Upper_injective]
- P2.5 Quoted, labelled, note, message and script texts read back to their bytes. [PROVED: read_quoted, read_hex_branch, quotedOrHex_injective, forms_disjoint, read_labelledRow, labelledRow_injective, read_noteRow, noteRow_injective, read_messageRow, messageRow_injective, read_scriptText, scriptText_injective]
- P2.6 A lock time or date text has the stated form and bound and falls back to the number outside it; which calendar date the text names is not claimed. [PROVED: threshold_block, threshold_date, readback_below_threshold, date_branch, fallback_branch, date_shape, readback_fallback]
- P2.7 The fixed tables (transaction types, call names, selectors, formats, authority types, booleans) hold no two equal texts. [PROVED: txTypes_nodup, names_nodup, signatures_nodup, formats_nodup, authorityTypeText_injective, boolText_injective]
- P2.8 ABI word texts and Solana row texts read back to their values. [PROVED: read_signedOf, signedOf_injective, read_bytesText, read_address, read_lookupText, lookupText_injective, read_rawData]
- P2.9 The Solana off-chain signer rule holds for lists of at most three signers, and malformed input of at most three keys and one byte is refused. [PROVED: a_well_formed_list_follows_the_first_signer_rule, malformed_input_is_refused]
- P3.1 The sign-time check approves exactly when the two digests are equal byte for byte, for digests of up to 32 bytes. [PROVED: approved_exactly_when_the_digests_are_equal, a_single_differing_byte_is_refused, digests_of_different_lengths_are_refused, never_panics_and_returns_a_defined_verdict]
- P3.2 The `approvalVerdict` and `solanaOffchainSigners` exports pass their arrays unchanged. [PROVED: approval_export_passes_its_arguments_unchanged, approval_export_refuses_a_null_or_unreadable_array, solana_offchain_signers_export_passes_its_arguments_unchanged, solana_offchain_signers_export_refuses_a_null_or_unreadable_array]
- P3.3 The approved digest is the SHA-256 of a contract that names the wallet, the account and the whole request. [TESTED: anApprovalSignsOnlyTheRequestBytesItWasGivenFor, anApprovalForOneWalletRefusesTheSameRequestOfAnotherWallet, anApprovalForOneAccountRefusesTheSameRequestOfAnotherAccount, theApprovedDigestIsTheSha256OfTheDomainSeparatedContract, everyFieldOfTheHeaderAndTheBodyChangesTheEncoding, aByteMovedFromTheBodyIntoTheRequestIdChangesTheEncoding] [accepted 2026-12-05]
- P3.4 The approval is made from the reviewed request and `appSign` checks it before any key is opened. [ARGUED] [accepted 2026-12-05]
### Copies
- C1 (P2) Amounts.lean is a copy of the amount text code it pins, `decimalText`, `trimmedText` and `scaled` of Review.kt and the rows that call them. [GUARDED: pinCheck] [accepted 2026-12-05]
- C2 (P2) Hex.lean is a copy of `hexText`, `HEX` and `HEX_UPPER` of Review.kt and the hex texts that call them. [GUARDED: pinCheck] [accepted 2026-12-05]
- C3 (P2) QuotedText.lean is a copy of `quotedOrHex` of EvmTypedReview.kt and the Printable.kt functions it calls. [GUARDED: pinCheck] [accepted 2026-12-05]
- C4 (P2) LabelledText.lean is a copy of `noteValue` of AlgorandReview.kt and `messageValue` of EvmReview.kt. [GUARDED: pinCheck] [accepted 2026-12-05]
- C5 (P2) ScriptText.lean is a copy of `scriptText` of BitcoinReview.kt. [GUARDED: pinCheck] [accepted 2026-12-05]
- C6 (P2) LockTime.lean is a copy of `lockTimeText` of BitcoinReview.kt and `LOCK_TIME_THRESHOLD` of BtcReview.kt. [GUARDED: pinCheck] [accepted 2026-12-05]
- C7 (P2) DateText.lean is a copy of `dateText` of Review.kt and `untilText` of StepCall.kt. [GUARDED: pinCheck] [accepted 2026-12-05]
- C8 (P2) Tables.lean is a copy of the fixed text tables it pins, in DisplayText.kt, EvmReview.kt, Multicall.kt and SolanaReview.kt. [GUARDED: pinCheck] [accepted 2026-12-05]
- C9 (P2) AbiText.lean is a copy of `AbiRows.wordText` of AbiRows.kt and `hexBytesOrNull` of AbiDecoder.kt. [GUARDED: pinCheck] [accepted 2026-12-05]
- C10 (P2) RowText.lean is a copy of `accountText` and the row texts it pins in SolanaReview.kt. [GUARDED: pinCheck] [accepted 2026-12-05]
- C11 (P1) Coverage.lean is a copy of `Review.uncoveredCount` of Review.kt. [GUARDED: pinCheck] [accepted 2026-12-05]
- C12 (P2) BulkerText.lean is a copy of the bulker display texts it pins in Display.kt; it also holds a `read_hexText` and a `hexText_injective`. [GUARDED: pinCheck] [accepted 2026-12-05]
- C13 (P2) TokenText.lean is a copy of the token-name and route texts it pins in Display.kt; it also holds a `read_hexText` and a `hexText_injective`. [GUARDED: pinCheck] [accepted 2026-12-05]
### Outside Facts
- O1 (P2) JDK `BigInteger`, `Long.toUnsignedString`, `String.padStart` and `DateTimeFormatter`: Lensly calls them and takes their answer. [ASSUMED] [accepted 2026-12-05]
- O2 (P3) JDK `MessageDigest` SHA-256: Lensly calls it and takes its answer. [ASSUMED] [accepted 2026-12-05]
- O3 (P1, P2) bitcoin-kmp, the hashing and address calls Lensly's code makes: Lensly calls them and takes their answer. [ASSUMED] [accepted 2026-12-05]
- O4 (P1, P2) web3j 6.1.0 `FunctionEncoder`, `Hash.sha3` and `Keys.toChecksumAddress`: Lensly calls them and takes their answer. [ASSUMED] [accepted 2026-12-05]

## Notes
Notes explain. They are not claims, and nothing below is evidence.

The islands this document rests on:
- `coverage::uncovered(decoded: &[u32], shown: &[u32], excluded: &[u32]) -> u32` (islands/src/coverage.rs), called by `Review.uncoveredCount` through `Islands.coverageUncovered`.
- `approval::verdict(approved: &[u8], requested: &[u8]) -> u32` (islands/src/approval.rs), called by `Approval.approves` through `Islands.approvalVerdict`.
- `solana_offchain::offchain_signers(account: &[u8], signers: &[u8]) -> u32` (islands/src/solana_offchain.rs), called through `Islands.solanaOffchainSigners`.

Out of scope:
- That a chain, a standard or an SDK reads Lensly's signed bytes as Lensly's list names them; that Lensly's encoders (RLP, EIP-712, msgpack, the Solana message, base32, base58, addresses) match an outside standard. No claim line is written for #2521, #2522, #2523 and #2524.
- Which calendar date a date text names, and the integer and date texts the JDK writes (outside fact O1).
- Lumio code is not claimed here.

Bite checks: each PROVED and COMPILED line's bite check is recorded in the pull request that added its evidence. The text this document had before the claims rewrite (Purpose, State, Postconditions, Traceability, Trusted Base, Status, Known Gaps) is in git history.
