# FS-656: Shown Equals Signed

## Claims
### Scope
- P1 Every field in the bytes that get signed appears in the review rows, or is explicitly excluded with a reason. — PART: restated as "every value of Lensly's own signed-field list is shown or excluded with a reason, and the bytes a key signs are built from that list alone". That a chain reads those bytes field for field as Lensly's list names them is not claimed. The coverage decision carries its bound. [accepted 2026-12-05]
- P2 Every row shows the correct value for its field, not just the correct field name. — PART: restated as "a row's text is the value Lensly put in the signed list, or reads back to it". Integer and date texts made by the JDK, base58 and address texts made by a library, and Lensly's encoders against any outside standard (RLP, EIP-712, msgpack, the Solana message, base32) are not claimed. [accepted 2026-12-05]
- P3 A request cannot be signed unless that same request was reviewed and approved. — PART: the sign-time digest check is proved for digests of up to 32 bytes; that the digest is the SHA-256 of a contract naming the wallet, the account and the whole request, and that the approval is made from the reviewed request, are tested. [accepted 2026-12-05]
### Our Code
- P1.1 The coverage count is positive exactly when a decoded field number is in neither the shown nor the excluded list, for lists of any length. [PROVED: a_decoded_id_in_neither_list_makes_the_count_positive, the_count_is_zero_when_every_decoded_id_is_in_a_list, the_count_is_the_number_of_ids_that_count, an_id_counts_exactly_when_it_is_first_and_in_neither_list, the_search_ends_at_the_first_entry_that_is_the_id]
- P1.2 In the Lean copy C11, the same field always takes the same number, and different fields of one review (decoded, shown or excluded) take different numbers. [PROVED: same_field_same_number, different_fields_different_numbers, numbers_covered_iff_fields_covered]
- P1.3 The coverage export passes its three arrays unchanged and answers the largest count for a null array. [PROVED: coverage_export_passes_the_three_arrays_unchanged, coverage_export_blocks_a_null_array]
- P1.4 The Bitcoin, Algorand and Solana decoded sets are the signed list's paths by an exhaustive `when`, plus Algorand's origin and Solana's signer, origin, cluster and instructions. [TESTED: DecodedSetSnapshotTest, SolanaReviewSnapshotTest] [accepted 2026-12-05]
- P1.5 The EVM transaction decoded set is computed from the signed list by an exhaustive `when`. [TESTED: EvmDecodedPathsTest] [accepted 2026-12-05]
- P1.6 The EVM message decoded set is computed from the signed field by an exhaustive `when`, and the typed-data set by the fold that hashes it. [TESTED: EvmDecodedPathsTest] [accepted 2026-12-05]
- P1.7 The Bitcoin exclusions (previous output, sighash, spent script) are made only for the stated reasons. [TESTED: BitcoinReviewTest, DecodedSetSnapshotTest] [OPEN]
- P1.8 A review whose coverage count is positive carries the coverage BLOCK, and Approve refuses it even with its check ticked. [TESTED: aCoverageBlockRefusesApproveEvenWithItsCheckTicked] [accepted 2026-12-05]
- P1.9 For the reviews of the named tests, `ReviewScreen` draws each fact, the network row, each section row and each warning with its label and its whole text. [TESTED: eachFactAndTheNetworkRowIsDrawnWithItsLabelAndItsWholeValue, aStepsSectionNumbersEachStepInOrder, aMessageShowsItsLabelAndItsTextWhole, aWhitelistedCallOpensWithItsApprovedMeaningItsArgumentsAndItsCheck] [accepted 2026-12-05]
- P2.1 The bytes a key signs are built from one sealed list per chain; Bitcoin P2SH and nested P2WPKH inputs also hash the PSBT's redeem script, checked against the signed spent script. [ARGUED] [accepted 2026-12-05]
- P2.2 For the fixtures of the four row-text tests, the signed bytes (Bitcoin: the digest of each owned input) are rebuilt from the texts of the review rows and the named exclusions. [TESTED: BtcSignedBytesFromRowTextTest, AlgoSignedBytesFromRowTextTest, SolanaSignedBytesFromRowTextTest, EvmSignedBytesFromRowTextTest] [accepted 2026-12-05]
- P2.3 In the Lean copy C1, amount texts read back to the amount, and equal texts mean equal amounts. [PROVED: read_decimalText, amountText_injective, read_trimmedText, read_amountsFormat, amountsFormat_injective, read_groupedAmount, groupedAmount_injective, read_suffixedDecimal, read_suffixedTrimmed]
- P2.3b An Algorand asset with no catalog entry shows its amount in base units with no decimal count, because the signed bytes hold no decimals. [TESTED: anUnknownAssetShowsItsIdAndItsAmountInBaseUnitsWithAWarning] [accepted 2026-12-07]
- P2.4 In the Lean copy C2, hex texts read back to the bytes. [PROVED: read_hexText, hexText_injective, read_hex32Upper, hex32Upper_injective]
- P2.5 In the Lean copies C3 to C5, quoted, labelled, note, message and script texts read back to their bytes, given O5 and that `singlePushData` answers only an OP_RETURN, its push prefix and the data. [ARGUED] [accepted 2026-12-05]
- P2.6 In the Lean copies C6 and C7, a lock time below the threshold and a date text have the stated form, and a date text outside its bound is the number; which calendar date the text names is not claimed. [PROVED: threshold_block, readback_below_threshold, date_branch, fallback_branch, date_shape, readback_fallback]
- P2.7 In the Lean copy C8, the fixed tables (transaction types, call names, call signatures, formats, authority types, booleans) hold no two equal texts. [PROVED: txTypes_nodup, names_nodup, signatures_nodup, formats_nodup, authorityTypeText_injective, boolText_injective]
- P2.8 In the Lean copies C9 and C10, given O1, texts of `intN` words, `bytesN` words with zero digits after the first 2N, and Solana row texts whose address has no comma or space read back to their values. [PROVED: read_signedOf, signedOf_injective, read_bytesText, read_lookupText, lookupText_injective, read_rawData]
- P2.8b `AbiDecoder.decode` refuses as non-zero padding a `bytesN` word, N from 1 to 31, in which one byte after the first N is 0x01 or 0x80, for each such byte. [TESTED: aBytesNWordWithAnyNonZeroByteAfterItsFirstNBytesIsRefused, bytesNIsFullHexAndNonZeroPaddingIsRefused] [accepted 2026-12-05]
- P2.9 The island's Solana off-chain signer rule holds for lists of at most three signers and refuses malformed input of at most three keys and one byte. [PROVED: a_well_formed_list_follows_the_first_signer_rule, malformed_input_is_refused]
- P3.1 The island's digest check answers approved exactly when the two digests are equal byte for byte, for digests of up to 32 bytes. [PROVED: approved_exactly_when_the_digests_are_equal, a_single_differing_byte_is_refused, digests_of_different_lengths_are_refused, never_panics_and_returns_a_defined_verdict]
- P3.2 The `approvalVerdict` and `solanaOffchainSigners` exports pass their arrays unchanged. [PROVED: approval_export_passes_its_arguments_unchanged, approval_export_refuses_a_null_or_unreadable_array, solana_offchain_signers_export_passes_its_arguments_unchanged, solana_offchain_signers_export_refuses_a_null_or_unreadable_array]
- P3.3 The approved digest is the SHA-256 of a contract that names the wallet, the account and the whole request. [TESTED: anApprovalSignsOnlyTheRequestBytesItWasGivenFor, anApprovalForOneWalletRefusesTheSameRequestOfAnotherWallet, anApprovalForOneAccountRefusesTheSameRequestOfAnotherAccount, theApprovedDigestIsTheSha256OfTheDomainSeparatedContract, everyFieldOfTheHeaderAndTheBodyChangesTheEncoding, aByteMovedFromTheBodyIntoTheRequestIdChangesTheEncoding] [accepted 2026-12-05]
- P3.4 The approval is made from the reviewed request, and `appSign` checks it before `appSign` opens any key. [ARGUED] [accepted 2026-12-05]
- P3.5 `WalletStore.bitcoinReview` opens the seed and gives `BtcSigner.review` keys that can sign, before any approval exists; `review` calls no signing member of `KeyAccess`. [ARGUED] [accepted 2026-12-05]
- P3.6 `WalletStore.addresses` reads a Single Key wallet's private key and derives its address, also while a review is built and no approval exists; it builds no `KeyAccess` and makes no signature. [ARGUED] [accepted 2026-12-05]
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
- O5 (P2) The JDK UTF-8 codec (`StandardCharsets.UTF_8` decoding with `REPORT`, and `toByteArray(UTF_8)`): a text it decodes encodes back to the same bytes, and an encoded text decodes back to the text. [ASSUMED] [accepted 2026-12-05]

## Notes
Notes explain. They are not claims, and nothing below is evidence.

The islands this document rests on:
- `coverage::uncovered(decoded: &[u32], shown: &[u32], excluded: &[u32]) -> u32` (islands/src/coverage.rs), called by `Review.uncoveredCount` through `Islands.coverageUncovered`.
- `approval::verdict(approved: &[u8], requested: &[u8]) -> u32` (islands/src/approval.rs), called by `Approval.approves` through `Islands.approvalVerdict`.
- `solana_offchain::offchain_signers(account: &[u8], signers: &[u8]) -> u32` (islands/src/solana_offchain.rs), called through `Islands.solanaOffchainSigners`.

Lines P1.2 and P2.3 to P2.8 are proofs about the Lean copies; that each copy agrees with the shipped code is its copy line (C1 to C11).

P1.2: `different_fields_different_numbers` holds for two fields of the same review; a field outside it has no number of its own.

P2.6 no longer names `threshold_date` of LockTime.lean. That theorem holds only if the JDK's date text starts with a digit, which no outside fact states, so no line claims that a lock time from the threshold up shows the date text unchanged.

P2.2: the compiler makes the `when` over each sealed list exhaustive, so every kind of signed field has an outcome. It does not tie the value of a row to that field: a row built from the parsed request, which is in scope, compiles. The four tests rebuild the signed bytes from the row texts of their fixtures and fail on such a row.

P2.7 does not claim the selectors: Tables.lean has no theorem over them. A selector changed in Kotlin alone fails the pin of C8.

P2.8: `read_signedOf` and `signedOf_injective` take the sign bit as `BigInteger.testBit` answers it (O1). `read_bytesText` takes as its hypothesis that the digits after the first 2N are zero; without it two different `bytes4` words show one text. No Lean definition models `wordRefusal` of AbiDecoder.kt (AbiText.lean pins its text only), so that the shipped decoder gives the row no other word is not proved: P2.8b tests it, one padding byte at a time. With the padding check of `wordRefusal` removed the decoder still refuses such a word, as not canonical; the tests see the padding reason. An `address` word is shown through web3j's checksum (O4), a text made by a library, which Scope P2 does not claim; P2.8 no longer names `read_address`, which says nothing of that text. `read_lookupText` and `lookupText_injective` hold for an address text with no comma and no space; that a base58 text is one is not claimed.

P1.1 and P1.3 prove the island's count; the BLOCK warning (`Review.checked`) and the refusal of Approve (`ReviewScreen`) are Kotlin, which P1.8 tests.

P1.9 is the step from the review model to the screen. `Review.uncoveredCount` counts the facts, the section rows and the network row of the model as shown; `ReviewScreen` draws them (`ReviewSummary`, `ReviewHeader`, `ReviewRowView`) and the warnings (`riskItems`). No Lean file copies `ReviewScreen.kt`, `ReviewBlocks.kt` or the UI file `AddressText.kt`, which writes an address row in groups (`groupAddress`). The tests find each text in the screen's semantics tree; they do not measure whether a text is clipped. Bites (2026-12-05): with the last row of each section, the first section, a fact, the network row or a warning not drawn, or with one character cut from a row value, a fact value, a step, a message, a warning or the grouped address, a named test fails. The summary sentence (`summarySentence`) shows a counterparty by its name or shortened; no line claims it. Rows that restate or combine other values (the Bitcoin fee, fee rate and total, the EVM Max Fee, step lines) stand for no value of the signed list, and Scope P2 does not speak of them.

P1.4 to P1.6 are accepted under Question 5 of 2026-12-05: their session-2 task did not reach COMPILED, so they keep TESTED.

P2.1: the lists are `BtcSigned`, `AlgoSigned`, `EvmSigned`, `SolanaSigned`, `OffchainSigned` and `EvmMessageField`. The compiler does not stop a signer from reading the PSBT, which is in scope in every Bitcoin sign function (`BtcSigner.signNonWitness`, `signWitness`).

P3.4 and P3.5: `appSign` (`VaultSignPorts`) compares the approval with the request and only then calls `WalletStore.withKeys`, which builds the wallet's `KeyAccess`. That order is inside `appSign`; it is not the first time a seed is opened for a request. `appPrepare` calls `WalletStore.bitcoinReview`, which runs `seedOf`, derives the Bitcoin accounts (`BtcAccount.fromSeed`) and passes `WalletKeyAccess(seed)` to `BtcSigner.review` before an `Approval` exists. `KeyAccess` has three signing members; `review` calls `publicKey` only, which is read in the code and checked by no tool: with a signing call added to `review`, `check-key-access-callers.sh` and `VaultSignPortsTest.theOwnersSavedFeeLimitsDecideTheFeeWarningsOfTheBitcoinReview` pass (sixth review, 2026-12-05). The unscoped keys of the same call are the FS-657 note on `WalletStore.bitcoinReview`. Every other `seedOf` call of `WalletStore` that a shipped caller reaches runs with no request and no approval (`deriveEthereumAccounts`, `addBitcoinAccounts`, `addSolanaAccounts`, `addAlgorandAccounts`, `pairingParts`, `accountKeyOf`) or inside `withKeys`; a `KeyAccess` is built only in `bitcoinReview` and `withKeys` (search for `WalletKeyAccess(` and `SingleKeyAccess(` in the shipped sources, 2026-12-05).

P3.6: `WalletStore.addresses` has three callers, `VaultSignPorts.viewOf`, `accountAddress` and `ethereumAccounts`, each for a Single Key wallet only, so its Mnemonic branch (a `seedOf` call) is reached by no shipped caller. Its Single Key branch reads the private key from the vault, derives the address (`AccountAddresses.addressOfPrivateKey`) and zeroes the key. `viewOf` runs in the four prepare functions of `VaultSignPorts`, and `internalAccountsOf` (called by `addressNotesFor` and `bitcoinReview`, among others) runs `ethereumAccounts` for every wallet of the vault. So the key is read while a review is built, before an `Approval` exists, also for a Single Key wallet the request does not name. Run (review of the round-6 fixes, 2026-12-05; a print in that branch and one before the approval check of `appSign`, then reverted): `VaultSignPortsTest.aSingleKeyWalletSignsAnEthereumTransactionWithItsOnlyKey` prints the read twice, from `viewOf` and from `ethereumAccounts`, before the check. That the read makes no signature is read in the code and checked by no tool. The secret record is read in four places: `withKeys`, `mnemonicSecret` (every `seedOf` call above), `addresses` and `VaultRevealPorts` (the owner asks to see the words or the key); search for `secret(` and `WalletRecords.SECRET` in the shipped sources, 2026-12-05.

P2.5's theorems are `read_quoted`, `read_hex_branch`, `quotedOrHex_injective`, `forms_disjoint`, `read_labelledRow`, `labelledRow_injective`, `read_noteRow`, `noteRow_injective`, `read_messageRow`, `messageRow_injective`, `read_scriptText` and `scriptText_injective`. They take the UTF-8 round trip (`hround` in LabelledText.lean, `hdec` in QuotedText.lean, outside fact O5) and the push rule `hsp` (ScriptText.lean) as hypotheses. `hsp` is Lensly's own `singlePushData`, tied to the theorem only by a text pin, so the line is ARGUED.

Out of scope:
- That a chain, a standard or an SDK reads Lensly's signed bytes as Lensly's list names them; that Lensly's encoders (RLP, EIP-712, msgpack, the Solana message, base32, base58, addresses) match an outside standard. No claim line is written for #2521, #2522, #2523 and #2524.
- Which calendar date a date text names, and the integer and date texts the JDK writes (outside fact O1).
- Lumio code is not claimed here.

Bite checks: each PROVED and COMPILED line's bite check is recorded in the pull request that added its evidence. The text this document had before the claims rewrite (Purpose, State, Postconditions, Traceability, Trusted Base, Status, Known Gaps) is in git history.
