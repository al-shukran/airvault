# FS-661: Pairing and Transport Acceptance

## Claims

### Scope

- P1 A pairing can be read back correctly after it is created. — PART: Lensly writes the code and Lumio reads it; the round trip is tested. This changes the 2026-12-02 decision "P1 is proved for Lensly 1.4.0 and later": the read-back-before-show work (#2506, size L) is cut. [accepted 2026-12-05]
- P2 A message from a different pairing is rejected. — PART: restated for Lensly as "Lensly reviews a request as Ready only with an acceptance that the island gave". The rule is proved. The compiler refuses a Ready without the token; which answer of the island makes the token is tested; the facts Kotlin hands the island (account number of a path, address bytes, the Algorand named key) are tested. This is existing behaviour, described as it is. Lumio's handling of signatures is not claimed. [accepted 2026-12-05]
- P3 A changed or forged message is rejected. — NOT: for transport, the released format has no MAC and no pairing ID. By the 2026-12-02 ruling the guarantee is #656 (shown is signed, and the approval binds the request). [accepted 2026-12-05]
- P4 No message is accepted without the pairing it claims to belong to. — PART: on Lensly, as P2. Lumio's send plan is not claimed. [accepted 2026-12-05]

### Our Code

- P1.1 The run-continuation, run-fit and canonical-UUID decisions follow their rules and never panic, for run fits on the decoder's domain and ids of up to 40 bytes. [PROVED: continues_run_is_the_rule, run_fits_is_exact_on_the_decoder_domain, canonical_uuid_is_the_rule, never_panics]
- P1.2 For up to 4 names, `names_fit` answers yes exactly when the wallet name, the base and every name are at most `MAX_NAME_BYTES` bytes long. [PROVED: names_fit_is_the_record_size_rule]
- P1.2b `record_bytes` of w, b, the three chains' counts and text is at most `META_CAPACITY` when w, b ≤ 96, each count ≤ 100, named ≤ bitcoin, text ≤ 96·named and 9 + 9·bitcoin + 4·named + text ≤ 8192. [PROVED: every_name_lensly_can_send_fits]
- P1.2c A wallet of 100 Bitcoin accounts takes 96-byte names until its record refuses one past 8192 bytes; those names, with 200 Auto-Names under a 96-byte wallet name and base, fit `pairingNamesFit`. [TESTED: theNamesTheBitcoinRecordTakesFitLumiosWalletRecord] [accepted 2026-12-05]
- P1.2d `pairingNamesFit` answers yes for a record of exactly 8192 bytes, counting 19 fixed bytes, the wallet name, the base and each name with one length byte, and no for one byte more. [TESTED: PairingNamesFitTest] [accepted 2026-12-05]
- P1.3 A generated pairing decodes to the fields it was made from. [TESTED: PairingCodecTest] [accepted 2026-12-05]
- P1.4 The `continuesRun`, `runFits` and `isCanonicalUuid` exports pass their values unchanged. [PROVED: continues_run_export_passes_its_arguments_unchanged, continues_run_export_refuses_a_null_unreadable_or_mis_sized_array, run_fits_export_passes_its_arguments_unchanged, is_canonical_uuid_export_passes_its_arguments_unchanged, is_canonical_uuid_export_refuses_a_null_or_unreadable_array]
- P2.1 The request rule accepts exactly when the wallet, account and address facts all hold, and only defined reason bits are set. [PROVED: request_is_accepted_iff_every_fact_holds, request_sets_only_defined_bits]
- P2.2 For Solana and Algorand requests the island decides the account and the address from the stored keys and the named key. [PROVED: key_request_is_the_request_rule_of_its_facts]
- P2.3 For EVM and Bitcoin requests the island decides from the account number, count, derived and named address, and paths (Bitcoin: up to 2 stored accounts and 3 claims). [PROVED: address_request_is_the_request_rule_of_its_facts, path_request_is_the_request_rule_of_its_facts]
- P2.4 Every `Prepared.Ready`, `AppPrepared.Ready` and `BitcoinReviewed` takes a `RequestAcceptance`, whose constructor is private. [ARGUED] [accepted 2026-12-05]
- P2.5 Kotlin computes the path's account number, the address bytes and the Algorand named key. [TESTED: EvmKeyTest, KeyRequestFactsDifferentialTest, EvmRequestFactsDifferentialTest, theAccountPathIsExactlyPurposeCoinAndHardenedAccount, accountIndexOfReadsOnlyTheAlgorandPath] [accepted 2026-12-05]
- P2.6 The `acceptKeyRequest`, `acceptAddressRequest` and `acceptPathRequest` exports pass their arrays unchanged. [PROVED: accept_key_request_export_passes_its_arguments_unchanged, accept_key_request_export_refuses_a_null_or_unreadable_array, accept_address_request_export_passes_its_arguments_unchanged, accept_address_request_export_refuses_an_unreadable_array, accept_path_request_export_passes_its_arguments_unchanged, accept_path_request_export_refuses_a_null_or_unreadable_array]
- P2.7 The response rule accepts exactly when every fact holds (island code Lumio calls). [PROVED: response_is_accepted_iff_every_fact_holds, response_sets_only_defined_bits]
- P2.8 A `RequestAcceptance` is made only when the island answers 0; `decideForKeys` and `decideForAddress` take the wallet match as a Kotlin Boolean (P4.1). [TESTED: KeyRequestFactsDifferentialTest, EvmRequestFactsDifferentialTest, BitcoinRequestFactsDifferentialTest] [accepted 2026-12-05]
- P4.1 A request with no matching wallet is refused, for 200 seeds per chain. [TESTED: VaultSignPortsTest] [accepted 2026-12-05]

### Outside Facts

- O1 (P1, P2) The secp256k1, Ed25519, BIP-32, PSBT and Brotli code of the libraries Lensly calls: it computes what it is called for. [ASSUMED] [accepted 2026-12-05]

## Notes

Notes explain. They are not claims, and nothing below is evidence.

- Out of scope: Lumio's code (its pairing import and records, its response checks and send plans); a MAC or pairing ID, which the released format does not have; a Kani proof of the pairing codec, which is Kotlin with Brotli and is tested.
- Island signatures, in `islands/src/transport.rs`, each returning `ACCEPT` (0) or a set of reason bits: `accept_request(w, a, m)`, `accept_response(q, v, p)`, `accept_key_request(w, n, K, x)`, `accept_address_request(w, n, c, d, x)` and `accept_path_request(f, P, C)`. In `islands/src/pairing.rs`: `continues_run`, `run_fits`, `is_canonical_uuid` and `names_fit`.
- Bounds: the key and address request harnesses take key lists, names and addresses of any length up to 2^31 − 1 bytes (Kani's unbounded slice; JNI passes a Java `byte[]`, which is no longer). The path request harness takes up to 2 stored accounts and 3 claims of any words, and every malformed length below those. `names_fit_is_the_record_size_rule` takes up to 4 names (see P1.2); `canonical_uuid_is_the_rule` takes ids of up to 40 bytes; `run_fits` is checked on first indexes up to `INDEX_MASK` and counts up to `MAX_RUN`.
- P1.2 to P1.2d: `names_fit` decides whether the names of a pairing fit a record of `META_CAPACITY` (8192) bytes; Lumio calls it. Up to 4 names never fill that record (at most 599 bytes), so `names_fit_is_the_record_size_rule` proves the length limits only, and the size comparison is tested at the record's last byte (P1.2d). P1.2b is arithmetic on `record_bytes`: the inequality it starts from describes Lensly's Bitcoin record (9 bytes, at least 9 for each account, at least 4 more and its name for a named one, at most 8192 in all), and no tool ties that description to the Kotlin. P1.2c is the test on Lensly's own code: `WalletStore.saveBitcoinProfile` refuses a name that takes the record past 8192 bytes (9 of 100 accounts take the longest name, since each account takes 72 bytes with its 65-byte account key, #3103), and the names it keeps fit. `aBitcoinRecordTakesTheBytesThatLumiosNameRoomProofCounts` pins the record's layout, which takes at least the bytes the inequality counts. That Solana and Algorand accounts are sent with their Auto-Names only, and that Lumio's record is laid out as `record_bytes` counts it (Lumio's `PairNamesFitTest`), are not claimed. Lumio's record keeps the version of Lensly like one more name, of at most 17 bytes: P1.2b does not count it, and the test of P1.2c does. `without_the_lensly_limit_the_names_would_not_fit` still runs; no line names it.
- P2.4 is read from the types: `Prepared.Ready`, `AppPrepared.Ready` and `BitcoinReviewed` take a non-null `RequestAcceptance`. The three
  differential tests of P2.8 call the `decideFor*` factories and compare reason bits; none builds a Ready or touches the constructor.
- P2.5: `KeyRequestFactsDifferentialTest` computes the account number once for both of its sides, so the Solana and Algorand account
  numbers are tested by `SolanaRequestCheckTest` and `AlgorandRequestCheckTest`. `EvmRequestFactsDifferentialTest` reads the EVM number
  through `EvmAccountPath` on both of its sides too, so the EVM number is tested by `EvmKeyTest`, with fixed expected values. The wallet
  match of P2.8 is P4.1's test.
- P2.7: `accept_response` is island code that only Lumio calls; its proof is kept as it is.
- The five Lensly call sites, each reached only through a `RequestAcceptance` factory: `SignPipeline.prepare`, single key and mnemonic (`decideForAddress`); `WalletStore.bitcoinReview` (`decideForPaths`); `VaultSignPorts.algorandPrepare` and `VaultSignPorts.solanaPrepare` (`decideForKeys`).
- P4.1: `VaultSignPortsTest` generates an Ethereum, Solana, Algorand and Bitcoin request without its pairing for 200 seeds each, with a positive control.
- #2252: two tests in `VaultSignPortsTest` run an Algorand request that names only another wallet's fingerprint through `SignFlow` with the real ports, in a vault that holds one mnemonic wallet with every App installed. `aScanNotTiedToAWalletOfARequestForAnotherWalletMatchesNoWallet`: the flow is not tied to a wallet and ends with "No wallet in this vault can sign this request". `aFlowTiedToOneWalletRefusesARequestForAnotherWalletAsForADifferentWallet`: the flow is tied to that wallet and ends with "This request is for a different wallet". This note states no outcome for another wallet kind, another App, a wallet without the App, or another request; an earlier check of the flow can end it with another refusal.
- Bite checks, each reverted: flipping `!wallet_matches` in `accept_request` or `!signature_verifies` in `accept_response`; comparing the named key by length; giving a malformed key list the address match; no key from account 3 on; a named address over 4096 bytes accepted; the named address without its length check; the account without its lower bound; a Bitcoin branch of up to 2. Each makes its harness fail; the runs are recorded in the merged PRs of #661.
- Earlier prose (Restated Properties, State, Postconditions, Invariants, Verification, Traceability, Assumptions, the call-site list, Trusted Base, Status) is deleted; git history keeps it.
