# Accepted Gaps

- fs-660-registry-step-coverage.md P1 2026-12-01 Every supported contract call produces exactly one review step.

## Question 1: scope lines (PART and NOT), answer A, 2026-12-05

- fs-655-vault-fail-closed-wipe.md P1 2026-12-05 If any part of the vault's saved state cannot be checked, the vault never unlocks.
- superseded 2026-12-05, new text waits for the owner: fs-655-vault-fail-closed-wipe.md P2 2026-12-05 When that happens, the vault wipes itself on the next unlock attempt, before any password is checked.
- superseded 2026-12-05, new text waits for the owner: fs-655-vault-fail-closed-wipe.md P3 2026-12-05 Nothing a remote app, QR code, or network message sends can cause the wipe.
- fs-655-vault-fail-closed-wipe.md P4 2026-12-05 Wrong tries wipe the vault at the user's chosen limit, and changing the phone clock or reboot count cannot prevent it.
- fs-656-shown-equals-signed.md P1 2026-12-05 Every field in the bytes that get signed appears in the review rows, or is explicitly excluded with a reason.
- fs-656-shown-equals-signed.md P2 2026-12-07 Every row shows the correct value for its field, not just the correct field name. Two different texts that look the same on screen are not detected.
- fs-656-shown-equals-signed.md P3 2026-12-05 A request cannot be signed unless that same request was reviewed and approved.
- fs-657-key-scope-boundaries.md P1 2026-12-05 A chain app can only request signatures under account paths that belong to its own blockchain.
- fs-657-key-scope-boundaries.md P2 2026-12-05 No request can make a chain app reach a key at a path outside its allowed range, or on the wrong curve.
- fs-657-key-scope-boundaries.md P3 2026-12-05 No chain app can obtain raw private key bytes, the seed, or the mnemonic.
- fs-657-key-scope-boundaries.md P4 2026-12-05 Only the core can produce a signature, and it signs only the request that was approved.
- fs-658-fee-and-amount-arithmetic.md P1 2026-12-05 No calculation overflows or wraps around to a wrong amount.
- fs-658-fee-and-amount-arithmetic.md P2 2026-12-05 Rounding never favours the fee over the user.
- superseded 2026-12-05, new text waits for the owner: fs-658-fee-and-amount-arithmetic.md P3 2026-12-05 The fee can never be larger than the amount being sent.
- fs-658-fee-and-amount-arithmetic.md P4 2026-12-05 Fee limits and warnings appear at the correct thresholds.
- superseded 2026-12-05, new text waits for the owner: fs-659-canonical-encodings.md P1 2026-12-05 Every valid request has exactly one correct encoding.
- fs-659-canonical-encodings.md P2 2026-12-05 Decoding then encoding the same request gives back the same bytes.
- fs-659-canonical-encodings.md P3 2026-12-05 No second, different encoding can describe the same request.
- superseded 2026-12-05, new text waits for the owner: fs-659-canonical-encodings.md P4 2026-12-05 Invalid or unusual bytes are rejected, not reinterpreted as something else.
- superseded 2026-12-05, new text waits for the owner: fs-660-registry-step-coverage.md P2 2026-12-05 No amount, token, or recipient is left out of the steps.
- fs-661-pairing-and-transport.md P1 2026-12-05 A pairing can be read back correctly after it is created.
- fs-661-pairing-and-transport.md P2 2026-12-05 A message from a different pairing is rejected.
- fs-661-pairing-and-transport.md P3 2026-12-05 A changed or forged message is rejected.
- fs-661-pairing-and-transport.md P4 2026-12-05 No message is accepted without the pairing it claims to belong to.

## Question 3: copy lines, answer A, 2026-12-05

- fs-656-shown-equals-signed.md C1 2026-12-05 Amounts.lean is a copy of the amount text code it pins, `decimalText`, `trimmedText` and `scaled` of Review.kt and the rows that call them.
- fs-656-shown-equals-signed.md C2 2026-12-05 Hex.lean is a copy of `hexText`, `HEX` and `HEX_UPPER` of Review.kt and the hex texts that call them.
- fs-656-shown-equals-signed.md C3 2026-12-05 QuotedText.lean is a copy of `quotedOrHex` of EvmTypedReview.kt and the Printable.kt functions it calls.
- fs-656-shown-equals-signed.md C4 2026-12-05 LabelledText.lean is a copy of `noteValue` of AlgorandReview.kt and `messageValue` of EvmReview.kt.
- fs-656-shown-equals-signed.md C5 2026-12-05 ScriptText.lean is a copy of `scriptText` of BitcoinReview.kt.
- fs-656-shown-equals-signed.md C6 2026-12-05 LockTime.lean is a copy of `lockTimeText` of BitcoinReview.kt and `LOCK_TIME_THRESHOLD` of BtcReview.kt.
- fs-656-shown-equals-signed.md C7 2026-12-05 DateText.lean is a copy of `dateText` of Review.kt and `untilText` of StepCall.kt.
- fs-656-shown-equals-signed.md C8 2026-12-05 Tables.lean is a copy of the fixed text tables it pins, in DisplayText.kt, EvmReview.kt, Multicall.kt and SolanaReview.kt.
- fs-656-shown-equals-signed.md C9 2026-12-05 AbiText.lean is a copy of `AbiRows.wordText` of AbiRows.kt and `hexBytesOrNull` of AbiDecoder.kt.
- fs-656-shown-equals-signed.md C10 2026-12-05 RowText.lean is a copy of `accountText` and the row texts it pins in SolanaReview.kt.
- fs-656-shown-equals-signed.md C11 2026-12-05 Coverage.lean is a copy of `Review.uncoveredCount` of Review.kt.
- fs-656-shown-equals-signed.md C12 2026-12-05 BulkerText.lean is a copy of the bulker display texts it pins in Display.kt; it also holds a `read_hexText` and a `hexText_injective`.
- fs-656-shown-equals-signed.md C13 2026-12-05 TokenText.lean is a copy of the token-name and route texts it pins in Display.kt; it also holds a `read_hexText` and a `hexText_injective`.
- fs-658-fee-and-amount-arithmetic.md C1 2026-12-05 `islands/lean/Ceilings.lean` is a copy of `ceil_div`, `lamports_rounded_up` and their Kani specifications.
- fs-660-registry-step-coverage.md C3 2026-12-05 `islands/lean/SwapRouterSteps.lean` is a copy of the multicall batch of `SwapRouterSteps.kt` and of `StepCall.keepSent`.
- fs-660-registry-step-coverage.md C4 2026-12-05 `islands/lean/UniversalRouterSteps.lean` is a copy of the command, Permit2 batch and allow-revert code of `UniversalRouterSteps.kt` and `Step.kt`.
- fs-660-registry-step-coverage.md C5 2026-12-05 `islands/lean/V4SwapSteps.lean` is a copy of the action pairing and unread rule of `V4SwapSteps.kt`.
- fs-660-registry-step-coverage.md C6 2026-12-05 `islands/lean/BulkerSteps.lean` is a copy of the batch, unread rule and unread checks of `BulkerSteps.kt`.
- fs-660-registry-step-coverage.md C7 2026-12-05 `islands/lean/ProtocolSteps.lean` is a copy of the Lido withdrawal request batch of `ProtocolSteps.kt`.
- fs-660-registry-step-coverage.md C8 2026-12-05 `islands/lean/TokenText.lean` is a copy of the token, path and account texts of `StepCall.kt`, `Registry.kt` and `SwapRoutes.kt`.
- fs-660-registry-step-coverage.md C9 2026-12-05 `islands/lean/LineShown.lean` is a copy of `Step.Line.Builder` and every `Default` of `StepLedger.kt`.
- fs-660-registry-step-coverage.md C10 2026-12-05 `islands/lean/Amounts.lean` is a copy of the amount, percentage, portion, pool fee and raw displays of `Display.kt` and `StepCall.kt`.
- fs-660-registry-step-coverage.md C11 2026-12-05 `islands/lean/Hex.lean` is a copy of `toHex` and `Display.Hex`.
- fs-660-registry-step-coverage.md C12 2026-12-05 `islands/lean/AddressText.lean` is a copy of `Display.FullAddress`, `Display.Spender` and the address grouping.
- fs-660-registry-step-coverage.md C13 2026-12-05 `islands/lean/DateText.lean` is a copy of `Display.Date` and `Display.CowOrder`.
- fs-660-registry-step-coverage.md C14 2026-12-05 `islands/lean/BulkerText.lean` is a copy of the market symbol and action label displays of `Display.kt`, `ProtocolSteps.kt` and `BulkerSteps.kt`.
- fs-660-registry-step-coverage.md C15 2026-12-05 `islands/lean/ChoiceText.lean` is a copy of `Display.Choice`, every `Display.Choice` site and `Display.Empty`.

## Question 4: outside facts, answer A, 2026-12-05

- fs-655-vault-fail-closed-wipe.md O1 2026-12-05 Android's monotonic clock and `Settings.Global.BOOT_COUNT`: they return the readings Lensly packs.
- fs-655-vault-fail-closed-wipe.md O2 2026-12-05 The Android Keystore: it keeps and deletes keys as its API states.
- fs-655-vault-fail-closed-wipe.md O3 2026-12-05 Gradle's dependency model: it keeps a module that is not a dependency off the compile classpath.
- fs-656-shown-equals-signed.md O1 2026-12-05 JDK `BigInteger`, `Long.toUnsignedString`, `String.padStart` and `DateTimeFormatter`: Lensly calls them and takes their answer.
- fs-656-shown-equals-signed.md O2 2026-12-05 JDK `MessageDigest` SHA-256: Lensly calls it and takes its answer.
- fs-656-shown-equals-signed.md O3 2026-12-05 bitcoin-kmp, the hashing and address calls Lensly's code makes: Lensly calls them and takes their answer.
- fs-656-shown-equals-signed.md O4 2026-12-05 web3j 6.1.0 `FunctionEncoder`, `Hash.sha3` and `Keys.toChecksumAddress`: Lensly calls them and takes their answer.
- fs-657-key-scope-boundaries.md O1 2026-12-05 The BIP-32, SLIP-10, secp256k1 and Ed25519 code of the libraries Lensly calls: it derives and signs as called.
- fs-657-key-scope-boundaries.md O2 2026-12-05 Gradle's dependency model: a module that is not a dependency stays off the compile classpath.
- fs-658-fee-and-amount-arithmetic.md O1 2026-12-05 JDK `BigInteger`: its arithmetic is exact.
- fs-659-canonical-encodings.md O1 2026-12-05 Kani 0.68: its unbounded slices and loop contracts are sound.
- fs-659-canonical-encodings.md O2 2026-12-05 Rust `core::str::from_utf8`: it accepts exactly the well-formed UTF-8 sequences.
- fs-660-registry-step-coverage.md O1 2026-12-05 web3j `org.web3j:abi` 6.1.0: ABI decoding as called by `AbiDecoder`; Lensly takes its answer.
- fs-661-pairing-and-transport.md O1 2026-12-05 The secp256k1, Ed25519, BIP-32, PSBT and Brotli code of the libraries Lensly calls: it computes what it is called for.

## Question 5: list G (TESTED, GUARDED and ARGUED lines this plan does not work on), answer A, 2026-12-05

- fs-655-vault-fail-closed-wipe.md P1.2 2026-12-05 A header whose MAC check fails, a failure state with no copy that passes its MAC check, or a key file whose digest is not the saved one erases the vault on the next unlock try. (Q5 answer A, list G. Sentence narrowed to what its tests show, word unchanged: final review finding FS-655 P1.2, judged reproduced.)
- fs-655-vault-fail-closed-wipe.md P1.3 2026-12-05 `FailureStore` reads, writes, MACs and locks the saved state.
- fs-655-vault-fail-closed-wipe.md P2.3 2026-12-05 An unlock try stretches no password before it erases for an unverified header, failure state or key file; a try whose key file cannot be read is not counted; each stretch sees its own try counted. (Q5 answer A, list G. Sentence narrowed to what its tests show, word unchanged: final review finding FS-655 P2.3, judged reproduced.)
- fs-655-vault-fail-closed-wipe.md P2.4 2026-12-05 No unlock path names a raw stretch outside `unlockSoftKey`.
- fs-655-vault-fail-closed-wipe.md P3.3 2026-12-05 The callers of the vault entry points are a fixed list, none in a QR, UR or network package.
- fs-655-vault-fail-closed-wipe.md P4.5 2026-12-05 `FailureDelay.packed` writes the 13 numbers in the order `delay::from_longs` reads.
- superseded 2026-12-10, reworded and accepted in the 2026-12-10 section below: fs-656-shown-equals-signed.md P1.7 2026-12-05 The Bitcoin exclusions (version, previous output, sighash, spent script) are made only for the stated reasons.
- fs-656-shown-equals-signed.md P3.3 2026-12-05 The approved digest is the SHA-256 of a contract that names the wallet, the account and the whole request.
- superseded 2026-12-05, reworded and accepted in Round 6 below: fs-656-shown-equals-signed.md P3.4 2026-12-05 The approval is made from the reviewed request and `appSign` checks it before any key is opened.
- fs-657-key-scope-boundaries.md P1.5 2026-12-05 `check_manifest` and `check_shared` apply those rules to every prefix, network and pair, and return the first one broken.
- fs-657-key-scope-boundaries.md P1.6 2026-12-05 `encodeManifest` and `encodeSet` give the island the registry's curves, masks, coin types and links.
- fs-657-key-scope-boundaries.md P2.2 2026-12-05 The `ScopedKeyAccess` encoder gives the island the app's scopes.
- fs-657-key-scope-boundaries.md P3.3 2026-12-05 No shipped chain file reaches a key holder by reflection or uses a signing primitive.
- fs-657-key-scope-boundaries.md P4.1 2026-12-05 A chain app signs only through the three `KeyAccess` signing calls, which `ScopedKeyAccess` checks before it delegates.
- fs-658-fee-and-amount-arithmetic.md P1.3 2026-12-05 The Bitcoin signer refuses a negative input or output amount, inputs or outputs that add up past the money range, and outputs worth more than the verified inputs. (Q5 answer A, list G. Sentence narrowed to what its tests show, word unchanged: final review finding FS-658 P1.3, judged reproduced.)
- fs-658-fee-and-amount-arithmetic.md P1.4 2026-12-05 The EVM Max Fee row (legacy and EIP-1559) and the fee note of an unknown chain show the exact product of gas limit and fee per gas, tested on a product above `Long.MAX_VALUE`. (Q5 answer A, list G. Sentence narrowed to what its tests show, word unchanged: final review finding FS-658 P1.4, judged reproduced.)
- fs-658-fee-and-amount-arithmetic.md P2.3 2026-12-05 The tenths text shows the tenths value.
- fs-658-fee-and-amount-arithmetic.md P4.2 2026-12-05 `BtcFeeThresholds.of` and the mapping of mask bits to `BtcWarning`.
- fs-659-canonical-encodings.md P1.3 2026-12-05 The whole walk is the loop of that step, so the step facts give: it returns, it accepts exactly one item that fills the input, and it writes back to the same bytes.
- fs-659-canonical-encodings.md P2.2 2026-12-05 The Kotlin writer gives back the bytes of every accepted seed.
- fs-659-canonical-encodings.md P4.3 2026-12-05 `Cbor.decode` reads nothing when the check answers a code other than 0.
- fs-660-registry-step-coverage.md P1.4 2026-12-05 `items` and `eachByte` give the values of a decoded list in ABI order, and `mapIndexed` passes each item with its index in order.
- fs-660-registry-step-coverage.md P2.13 2026-12-05 Two commands, calls or actions with the same effect in Lensly's describers show lines that differ in words.
- fs-661-pairing-and-transport.md P1.3 2026-12-05 A generated pairing decodes to the fields it was made from.
- fs-661-pairing-and-transport.md P2.5 2026-12-05 Kotlin computes the path's account number, the address bytes and the Algorand named key. (Q5 answer A, list G. Sentence and word unchanged; `EvmKeyTest` added to its evidence: final review finding FS-661 P2.5, judged reproduced.)
- fs-661-pairing-and-transport.md P4.1 2026-12-05 A request with no matching wallet is refused, for 200 seeds per chain.

## Question 6: the two CBOR proofs, answer A, 2026-12-05

- fs-659-canonical-encodings.md P3.2 2026-12-05 A step counts the items left frame by frame.
- fs-659-canonical-encodings.md P3.3 2026-12-05 In strict mode a step records a map key only after it compared above the key before it.

## Question 5: lines whose session-2 task missed its box, accepted in advance (answer A), 2026-12-05

- fs-656-shown-equals-signed.md P1.4 2026-12-05 The Bitcoin, Algorand and Solana decoded sets are the signed list's paths by an exhaustive `when`, plus Algorand's origin and Solana's signer, origin, cluster and instructions.
- fs-656-shown-equals-signed.md P1.5 2026-12-05 The EVM transaction decoded set is computed from the signed list by an exhaustive `when`.
- fs-656-shown-equals-signed.md P1.6 2026-12-05 The EVM message decoded set is computed from the signed field by an exhaustive `when`, and the typed-data set by the fold that hashes it.

## Question 5: lines the round 2 review lowered or split from a higher word, accepted in advance (answer A), 2026-12-05

- fs-655-vault-fail-closed-wipe.md P2.2 2026-12-05 A password opens a session only from an `OpenedSlot` that holds the token. (Q5 answer A. COMPILED to GUARDED: lane A finding FS-655 P2.2, judged reproduced, #2635.)
- fs-655-vault-fail-closed-wipe.md P4.3b 2026-12-05 A wrong try saved after a restart that the saved failure shows writes the latch, so a boot count that reads as at creation does not bring back the learning cap; a right password clears the latch. (Q5 answer A. TESTED, split from P4.3 (PROVED): confirm finding FS-655 P4.3, reproduced by the designer's runs, split in the PR that adds this line.)
- fs-656-shown-equals-signed.md P1.8 2026-12-05 A review whose coverage count is positive carries the coverage BLOCK, and Approve refuses it even with its check ticked. (Q5 answer A. TESTED, split from P1.1 (PROVED): lane A finding FS-656 P1.1, judged reproduced, #2635.)
- fs-656-shown-equals-signed.md P2.1 2026-12-05 The bytes a key signs are built from one sealed list per chain; Bitcoin P2SH and nested P2WPKH inputs also hash the PSBT's redeem script, checked against the signed spent script. (Q5 answer A. COMPILED to ARGUED: lane A finding FS-656 P2.1, judged reproduced, #2635.)
- fs-656-shown-equals-signed.md P2.5 2026-12-05 In the Lean copies C3 to C5, quoted, labelled, note, message and script texts read back to their bytes, given O5 and that `singlePushData` answers only an OP_RETURN, its push prefix and the data. (Q5 answer A. PROVED to ARGUED: lane A finding FS-656 P2.5, judged reproduced, #2635.)
- fs-657-key-scope-boundaries.md P3.1 2026-12-05 `KeyAccess` has no member that returns a private key, the seed or the mnemonic. (Q5 answer A. COMPILED to ARGUED: lane A finding FS-657 P3.1, judged reproduced, #2635.)
- fs-659-canonical-encodings.md P4.1b 2026-12-05 `Cbor.decodeRequest` refuses a map with a key that is not above the key before it by their encoded bytes, a repeated key included, and reads a map whose keys rise in that order. (Q5 answer A. TESTED, split from P4.1 (PROVED): Kani assumptions finding FS-659 P4.1, judged reproduced, split in the PR that adds this line; the sentence and its tests follow the confirm finding FS-659 P4.1b. Sentence and word unchanged; three tests added to its evidence: third review finding FS-659 P4.1b, judged reproduced.)
- fs-660-registry-step-coverage.md P3.13d 2026-12-05 A top-level `aggregate3Value` batch whose call values do not sum to the value sent is refused. (Q5 answer A. TESTED, split from P3.13 (PROVED): second review finding FS-660 P3.13, judged reproduced, #2641. `anAggregate3ValueBatchWhoseValuesWrapPast256BitsIsRefused` added to its evidence: third review finding FS-660 P3.13d, judged reproduced.)
- fs-661-pairing-and-transport.md P2.4 2026-12-05 Every `Prepared.Ready`, `AppPrepared.Ready` and `BitcoinReviewed` takes a `RequestAcceptance`, whose constructor is private. (Q5 answer A. TESTED to ARGUED: lane B finding FS-661 P2.4, judged reproduced, #2635.)

## Question 5: lines the final review lowered or split from a higher word, accepted in advance (answer A), 2026-12-05

- fs-655-vault-fail-closed-wipe.md P3.1b 2026-12-05 `testFixtures(...)` is declared only in a configuration whose name starts with `test`, `androidTest` or `testFixtures`; the `:shared` test fixtures carry `:vault`. (Q5 answer A. GUARDED, split from P3.1 (COMPILED): final review finding FS-655 P3.1, judged reproduced.)
- fs-656-shown-equals-signed.md P2.2 2026-12-05 For the fixtures of the four row-text tests, the signed bytes (Bitcoin: the digest of each owned input) are rebuilt from the texts of the review rows and the named exclusions. (Q5 answer A. COMPILED to TESTED: final review finding FS-656 P2.2, judged reproduced.)

## Question 5: lines the third review lowered or split from a higher word, accepted in advance (answer A), 2026-12-05

- fs-656-shown-equals-signed.md P2.8b 2026-12-05 `AbiDecoder.decode` refuses as non-zero padding a `bytesN` word, N from 1 to 31, in which one byte after the first N is 0x01 or 0x80, for each such byte. (Q5 answer A. TESTED, split from P2.8 (PROVED): third review finding FS-656 P2.8, judged reproduced.)
- fs-660-registry-step-coverage.md P2.5b 2026-12-05 `Builder.shown` appends the display's text of its value to the line and records that value once; `warningShowing` throws unless its values have one text and its warning holds it. (Q5 answer A. TESTED, split from P2.5 (PROVED): third review finding FS-660 P2.5, judged reproduced.)
- fs-661-pairing-and-transport.md P1.2c 2026-12-05 A wallet of 100 Bitcoin accounts takes 96-byte names until its record refuses one past 8192 bytes; those names, with 200 Auto-Names under a 96-byte wallet name and base, fit `pairingNamesFit`. (Q5 answer A. TESTED, split from P1.2 (PROVED): third review finding FS-661 P1.2, judged reproduced.)
- fs-661-pairing-and-transport.md P1.2d 2026-12-05 `pairingNamesFit` answers yes for a record of exactly 8192 bytes, counting 19 fixed bytes, the wallet name, the base and each name with one length byte, and no for one byte more. (Q5 answer A. TESTED, split from P1.2 (PROVED): third review finding FS-661 P1.2 and the designer's Kani runs, where the size comparison of `names_fit` is never reached with 4 names.)

## Round 2 scope rulings (owner, question tool), 2026-12-05

- fs-661-pairing-and-transport.md P2 2026-12-05 A message from a different pairing is rejected. Text: the rule is proved; the compiler refuses a Ready without the token; which answer of the island makes the token is tested.
- fs-659-canonical-encodings.md P4.2 2026-12-05 Text is accepted only when it is well-formed UTF-8. (TESTED)
- fs-659-canonical-encodings.md P4.4 2026-12-05 The EVM, Solana and Algorand request parsers reach the strict check through one entry that has no key-order switch. (TESTED)

## FS-660 P3 scope line, PART to NOT, the owner's yes, 2026-12-05

- fs-660-registry-step-coverage.md P3 2026-12-05 No amount is counted twice.

## Round 3 acceptances (owner, question tool), 2026-12-05

The owner said yes to every line below with the question tool on 2026-12-05, shown on the page plans/2026-12-05-fv-issues-before-after.html ("All 19 lines are approved").

- fs-655-vault-fail-closed-wipe.md P2 2026-12-05 When that happens, the vault wipes itself on the next unlock attempt, before any password is checked. (PART)
- fs-655-vault-fail-closed-wipe.md P3 2026-12-05 Nothing a remote app, QR code, or network message sends can cause the wipe. (PART)
- fs-655-vault-fail-closed-wipe.md P2.1 2026-12-05 The unlock stretch takes a `FailureChecked` token that only the failure check makes. (GUARDED)
- fs-655-vault-fail-closed-wipe.md P3.2 2026-12-05 The direct wipe (`WipeVaultPorts.erase`, `ShredPorts.erase`) takes a `PasswordAccepted` token that only an accepted password check makes. (TESTED)
- fs-656-shown-equals-signed.md O5 2026-12-05 The JDK UTF-8 codec (`StandardCharsets.UTF_8` decoding with `REPORT`, and `toByteArray(UTF_8)`): a text it decodes encodes back to the same bytes, and an encoded text decodes back to the text. (ASSUMED)
- fs-659-canonical-encodings.md P4 2026-12-05 Invalid or unusual bytes are rejected, not reinterpreted as something else. (PART)
- fs-660-registry-step-coverage.md P2 2026-12-05 No amount, token, or recipient is left out of the steps. (PART)
- fs-660-registry-step-coverage.md P2.1 2026-12-05 `unshownAsDefault` throws for a value that does not hold its `Default`, for each of the 13 Defaults. (TESTED)
- fs-660-registry-step-coverage.md P3.9 2026-12-05 A transaction with a call or batch the signed list approves, read or not, shows the one must-tick listed-contract DANGER. (TESTED)
- fs-660-registry-step-coverage.md P3.10 2026-12-05 A call to a listed contract whose calldata is not its canonical encoding is refused with its raw data, and nothing is signed. (ARGUED)
- fs-660-registry-step-coverage.md P3.12 2026-12-05 A router call whose steps may leave more than 8 different tokens in the router at once, or that sends a value wider than 256 bits, is shown as 'cannot read'. (TESTED)
- fs-660-registry-step-coverage.md C1 2026-12-05 `islands/lean/LedgerFeed.lean` is a copy of `StepLedger.verdict`, the `StepValue` registrations, `toUint256` and `FundedBatch.of` with `BatchSum`. (GUARDED)
- fs-660-registry-step-coverage.md C2 2026-12-05 `islands/lean/UnreadRollback.lean` is a copy of `RouterHeld`, `StepCall.nested`, `StepLedger.nested` and the command read in `stepOf`. (GUARDED)
- fs-660-registry-step-coverage.md C16 2026-12-05 `islands/lean/IslandAnswers.lean` is a copy of `StepsVerdict.of` and `ShownSteps.of`. (GUARDED)
- fs-660-registry-step-coverage.md C17 2026-12-05 `islands/lean/BulkerSteps.lean` is a copy of the warning and approval code it pins in `CallSteps.kt`, `EvmReview.kt` and `Approval.kt`. (GUARDED)
- fs-660-registry-step-coverage.md O2 2026-12-05 web3j `org.web3j:crypto` 6.1.0 `Keys.toChecksumAddress`: its answer for a text of `0x` and 40 lowercase hex digits is that text with only the case of letters changed. (ASSUMED)
- fs-660-registry-step-coverage.md O3 2026-12-05 Kotlin standard library 2.4.21 on Android API 31 and later: `lowercase()` returns a text of `0x` and 40 lowercase hex digits unchanged, and `equals(ignoreCase = true)` holds of a text and itself. (ASSUMED)
- fs-660-registry-step-coverage.md O4 2026-12-05 Android API 31 and later `DateTimeFormatter`, pattern `UNTIL`: the year is digits after an optional `+`, the other five fields have 2 characters, and the six field texts name one second. (ASSUMED)
- fs-661-pairing-and-transport.md P2.8 2026-12-05 A `RequestAcceptance` is made only when the island answers 0; `decideForKeys` and `decideForAddress` take the wallet match as a Kotlin Boolean (P4.1). (TESTED)

## Round 4 and 5 acceptances (owner, question tool), 2026-12-05

The owner said yes to every line below with the question tool on 2026-12-05 at 16:12 UTC, shown on the page plans/2026-12-05-fv-round5-before-after.html ("accept all lines on the page as shown"). Each line's text equals its "exact line" on that page. FS-658 P3 and FS-659 P1 are the reworded scope lines whose old entries above are superseded.

- fs-655-vault-fail-closed-wipe.md P1.5 2026-12-05 A failure-state copy with a valid MAC and an erase count of 2 or 21 does not verify; with both copies so, `load` gives the tamper count and `FailureDelay.unverified` is true. (TESTED)
- fs-655-vault-fail-closed-wipe.md P4.6 2026-12-05 With the clock moved past the longest wait before each try, the wrong try that reaches the erase count erases the vault and no earlier one does, for erase counts 3 and 5. (TESTED)
- fs-655-vault-fail-closed-wipe.md P4.7 2026-12-05 `FailureDelay.isBlocked` is false once the island's remaining wait is zero, and a wrong try made `MAX_CAP_MS` and 1 ms after the last one is counted, not refused for the wait. (TESTED)
- fs-656-shown-equals-signed.md P1.9 2026-12-05 For the reviews of the named tests, `ReviewScreen` draws each fact, the network row, each section row and each warning with its label and its whole text. (TESTED)
- fs-657-key-scope-boundaries.md P1.7 2026-12-05 `ChainRegistry` throws when the island names a rule that a manifest or a pair of manifests breaks. (TESTED)
- fs-657-key-scope-boundaries.md P2.4 2026-12-05 `ScopedKeyAccess` throws before its delegate sees a `publicKey` or signing call whose curve and path the island does not allow. (TESTED)
- fs-657-key-scope-boundaries.md P2.5 2026-12-05 `appSign` hands a signer the wallet's keys inside a `ScopedKeyAccess` with that signer's scopes: an approved EVM request for a key outside the EVM scopes fails with `KeyScopeViolation`. (TESTED)
- superseded 2026-12-07, reworded and accepted in the #1955 section below: fs-658-fee-and-amount-arithmetic.md P3 2026-12-05 The fee can never be larger than the amount being sent. — NOT: Lensly does not stop such a fee. On Bitcoin it warns when every input amount is verified, some amount goes to others, and the fee is above the share limit of that amount (P4.1). With nothing sent to others, or an unverified input amount, there is no share warning. No other chain has a fee warning. (NOT)
- fs-658-fee-and-amount-arithmetic.md P2.4 2026-12-05 A Solana priority fee and maximum fee above the signed 64-bit range show as their exact unsigned number, and above the largest u64 as 18446744073709551615, in the review's fee rows. (TESTED)
- fs-658-fee-and-amount-arithmetic.md P2.5 2026-12-05 The Solana fees are computed from the required signatures plus those of each signature-verify instruction, and from the set unit limit or, with none, the default units. (TESTED)
- fs-658-fee-and-amount-arithmetic.md P2.6 2026-12-05 The Bitcoin fee check and the shown fee rate get the review's fee, the amount it sends to others without the owner's change, and its estimated size. (TESTED)
- fs-658-fee-and-amount-arithmetic.md P4.4 2026-12-05 The Bitcoin review that `VaultSignPorts` prepares takes its fee limits from the saved settings: saving 1 sat/vB and 100 per cent turns a fixed payment's share warning into the rate warning. (TESTED)
- fs-658-fee-and-amount-arithmetic.md P4.5 2026-12-05 A Bitcoin review with an unverified input amount has no fee warning, and `BtcFeeThresholds.warnings` gives no share warning for an amount sent to others of 0. (TESTED)
- fs-659-canonical-encodings.md P1 2026-12-05 Every valid request has exactly one correct encoding. — PART: restated as "Lensly's check accepts at most one encoding of a decoded data item". Each step of the check is proved; that the whole walk follows from the steps is argued. Covers the CBOR payload of the EVM, Solana and Algorand requests. The request parsers read more than one data item as the same request (a request ID with or without tag 37 for EVM and Solana, a keypath with or without its depth, an empty Solana address as none), so "one encoding for each request" is not claimed. Bitcoin `crypto-psbt` requests and UR framing are not claimed. (PART)
- fs-660-registry-step-coverage.md P2.14 2026-12-05 Under a described call's Details the review has one line, name and reason, for each `Exemption` and each `Default` its steps leave unshown; values with the same one share the line. (TESTED)
- fs-660-registry-step-coverage.md P2.15 2026-12-05 A describer that throws while it reads an argument makes `CallSteps.describe` answer the unreadable steps: the one line that Lensly cannot read the call. (TESTED)

## Round 6 acceptances (owner, question tool), 2026-12-05

The owner said yes to every line below with the question tool on 2026-12-05 at 16:59 UTC, shown on the page plans/2026-12-05-fv-round6-before-after.html ("accept all round-6 lines as shown"). P3.4 was reworded after its first acceptance; its old line is marked superseded in Question 5 above.

- fs-656-shown-equals-signed.md P3.4 2026-12-05 The approval is made from the reviewed request, and `appSign` checks it before `appSign` opens any key.
- superseded 2026-12-08, new text waits for the owner: fs-656-shown-equals-signed.md P3.5 2026-12-05 `WalletStore.bitcoinReview` opens the seed and gives `BtcSigner.review` keys that can sign, before any approval exists; `review` calls no signing member of `KeyAccess`.

## Decision on #2391, 2026-12-07

The owner's decision of 2026-12-07 on issue #2391 accepts this line.

- fs-656-shown-equals-signed.md P2.3b 2026-12-07 An Algorand asset with no catalog entry shows its amount in base units with no decimal count, because the signed bytes hold no decimals. (TESTED)

## #1955 Algorand fee warning, 2026-12-07

Decision (2026-12-07) on #1955: the Algorand review warns when the fee is above 0.1 ALGO, and FS-658 P3 says so. The line below replaces the P3 line of Round 4 and 5.

- fs-658-fee-and-amount-arithmetic.md P3 2026-12-07 The fee can never be larger than the amount being sent. — NOT: Lensly does not stop such a fee. On Bitcoin it warns when every input amount is verified, some amount goes to others, and the fee is above the share limit of that amount (P4.1). With nothing sent to others, or an unverified input amount, there is no share warning. Algorand warns above 0.1 ALGO. Ethereum and Solana have no fee warning. (NOT)

## FS-656 P1.7 wording, 2026-12-10

Decision (2026-12-10, question tool): FS-656 P1.7 takes the new text below and is accepted as TESTED only. Its old line is marked superseded in Question 5 above.

- fs-656-shown-equals-signed.md P1.7 2026-12-10 The Bitcoin exclusions (previous output, sighash, spent script) are made only for the stated reasons. (TESTED)

## Open lines reworded to their evidence, 2026-12-10

Decision (2026-12-10): every open line states only what its named evidence checks, with its word unchanged, or is deleted when no tool checks it. The reworded lines below are accepted with their word. FS-656 P3.5b (ARGUED, no named evidence) is deleted; its fact, that `WalletStore.bitcoinReview` runs `seedOf` before an approval exists, stays in the FS-656 notes and in issue text 656.

- fs-657-key-scope-boundaries.md P1.9 2026-12-10 For the three apps of `rejectsACoinTypeItsNamespaceDoesNotAllow`, each with a coin type `COIN_TYPES_BY_NAMESPACE` does not list for its namespace, `ChainRegistry` refuses the manifest by rule 9. (TESTED)
- fs-657-key-scope-boundaries.md P2.6 2026-12-10 The keys of `bitcoinReviewKeys` refuse the named test's keys outside the Bitcoin key scopes, and a text rule finds `val keys = bitcoinReviewKeys(` in `bitcoinReview` and no unscoped key holder. (GUARDED)
- fs-660-registry-step-coverage.md P2.12b 2026-12-10 In the named tests, a Multicall3 batch with two unread router commands and one unread Bulker action, and a Bulker call with two unread actions of one name, get a check that counts 3 and 2. (TESTED)
- fs-656-shown-equals-signed.md P3.5a 2026-12-10 The object `bitcoinReviewKeys` returns is not a `KeyAccess`, and a text rule finds `val keys = bitcoinReviewKeys(` in `WalletStore.bitcoinReview` and no unscoped key holder. (GUARDED)
- fs-656-shown-equals-signed.md P3.6 2026-12-10 In the named test, the review of an EVM request of a Single Key wallet reads no secret record, and signing the approved request reads it once. (TESTED)
- fs-656-shown-equals-signed.md P3.6a 2026-12-10 In the app's non-test sources, a text search finds `WalletStore.secret` called only by `withKeys`, `mnemonicSecret` and `VaultRevealPorts.loadSecret`, and the secret record read only in `secret`. (GUARDED)
