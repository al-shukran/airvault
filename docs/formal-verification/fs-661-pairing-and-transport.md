# FS-661: Pairing and Transport Acceptance

#661 asks that four properties of the pairing hold. This specification restates each one against the checks that exist, says which of them Kani proves and which tests guard, and records what is not proved.

## FS-661-ACC Acceptance of Pairing Messages

### Restated Properties

#661 asks for four properties. Here is each one, as the code checks it.

- **P1, read-back.** For every pairing that the codec accepts, with Address Book addresses canonical, decoding the code gives back, in its wire encoding (0 for every generated seed, and 2 for the fixed subset of seeds that have Brotli fixtures):
  - the wallet's fingerprint, name and Auto-Name base;
  - for each account, its chain, signer (fingerprint and path), key curve, kind, public key bytes, chain code when Lensly sent one, name (its custom name, or its Auto-Name when it has none), label and group;
  - for each Address Book entry, its id, address, name, label and group.

  Address Book notes are not carried, by decision of 2026-11-30 (#1989). The format carries no pairing ID or MAC, and no parent fingerprint for an xpub. Lumio keeps no label or group for a Bitcoin, Solana or Algorand account. Lumio stores every account name exactly as Lensly sent it and never replaces one (#2048): an Ethereum account keeps its name, label, group and address in its own account record, and the wallet's META record keeps the names of the Bitcoin, Solana and Algorand accounts, an Auto-Name as no text, and an Auto-Name that Lensly cut to 96 bytes (a base of 94 bytes or more) as one byte that reads back as the same cut text. Whether the META record holds the names is decided by `islands/src/pairing.rs` (`names_fit`, called by `PairImport` through `Islands.pairingNamesFit`); a code whose names do not fit is refused whole. Kani proves that `names_fit` is the record's size rule (`names_fit_is_the_record_size_rule`, up to four names; a longer list repeats the same loop step) and that every pairing Lensly can make fits (`every_name_lensly_can_send_fits`), so no code Lensly makes is refused. That proof trusts Lensly's limits: names, the wallet name and the base of at most 96 bytes (`PairingCodec.MAX_NAME_BYTES`); at most 100 accounts of each chain; Solana and Algorand accounts named only by their Auto-Names (`PairingKeys.kt`, no profile); and Bitcoin names kept in Lensly's Bitcoin record, at most 8192 bytes, where each account takes at least 9 bytes and a named one 4 more and its name (`WalletRecords.encodeBitcoinRecord`, pinned by `WalletRecordsTest.aBitcoinRecordTakesTheBytesThatLumiosNameRoomProofCounts`). `PairNamesFitTest` checks that the island agrees with the record `PairRecords.encodeMeta` writes, and `PairReadBackPropertyTest.theMostNamesLenslyCanSendReadBackAsSent` reads back the pairing with the most names Lensly can send. Lumio 1.1.0's records (META version 4 with the addresses, account version 4) still read (`PairedWalletsV1_1RecordsTest`). The property is tested: `PairingCodecTest` round-trips fixed pairings and, as a property, 100 generated pairings (`generatedPairingsDecodeToWhatWasEncoded`); `PairImportRoundTripTest` round-trips the import of a pairing on Lumio; and `PairReadBackPropertyTest` reads 200 generated pairings back through Lumio's import and wallet records, asserting the carried fields one by one. Its Brotli fixtures (`lumio/src/test/resources/pair-brotli`, 20 seeds, encoding 2: the largest body, the most Address Book entries, a name at Lensly's 96-byte maximum, and then the first compressible seeds) are written by `scripts/fixtures/make-pairing-brotli-fixtures.sh` with the repo's own Brotli encoder, and read back the same way; a fixture that no longer matches the generator fails. Lumio runs no encoder in its tests. Residual trust, not proved: the CBOR framing and key numbers (FS-659 proves only the canonical check); the Brotli library (encoding 2 is read back for the fixed seeds only, not for every generated seed); the UTF-8 and hidden-character checks; the EIP-55 checksum; the Auto-Name string equality and dictionary indexes; Lumio's records, whose save requirement is enforced at run time; and the canonical-address precondition.
- **P2, a message from a different pairing is rejected.** On Lensly, a sign request is refused when it names another wallet, an account the wallet does not have, or an address that is not the account's. On Lumio, a signature is refused when it is not by the paired account, which for Bitcoin means that it spends the account's coins. The acceptance rule is proved, and each chain's facts are tested. For the Solana and Algorand requests the island also decides the account and the address from the wallet's stored keys (P2-SA, POST-5 and POST-6). For the EVM and Bitcoin requests the island decides the account and the address too, and for Bitcoin the wallet (P2-EB, POST-7 to POST-9).
  - **P2-SA, Solana and Algorand requests on Lensly.** Every Solana or Algorand request that Lensly reviews Ready holds a `RequestAcceptance` that the island gave for (w, n, K, x): w, the request's source fingerprint equals the wallet's master fingerprint; n, the account number its path names, or none for a path not of the chain's form; K, the wallet's stored public keys in account order; x, the public key of the address the request names, or none. The island accepts exactly when w holds, K has a key n, and x is none or equals key n byte for byte (POST-5). A K whose length is not a multiple of 32 bytes knows no account and matches no address (POST-6). DIFFERENT_WALLET is set exactly when w fails, whatever the other facts, and Lensly then shows the wallet reason. The binding to the token is COMPILED (`AppPrepared.Ready` requires it, #2054); POST-5 and POST-6 are PROVED (Kani). Tested, not proved (trusted base): n (`accountIndexOf`), x for Algorand (`AlgorandRequestCheck.namedKey`, i.e. `AlgoAddress.decode`), and K (the WalletStore record read).
  - **P2-EB, EVM and Bitcoin requests on Lensly.** Every EVM request that Lensly reviews Ready holds a `RequestAcceptance` that the island gave for (w, n, c, d, x): w, the request's source fingerprint equals the wallet's master fingerprint (true for a Single Key); n, the number its path names in one of the wallet's two key forms, or none (0 for a Single Key); c, the wallet's account count (1 for a Single Key); d, the 20-byte address Lensly derives for that key, or none; x, the 20-byte address the request names, or none. The island accepts exactly when w holds, 0 <= n < c, and x is none or is 20 bytes equal to d byte for byte (POST-7). Every Bitcoin request that Lensly reviews Ready holds a `RequestAcceptance` that the island gave for (f, P, C): f, the wallet's master fingerprint; P, the path of each stored Bitcoin account; C, every (fingerprint, key path) that an input's ECDSA or taproot derivation names. The island accepts exactly when some claim has fingerprint f, exactly one account of P starts the path of a claim with fingerprint f, and every claim with fingerprint f is an address path of that account (its path, branch 0 or 1, an unhardened index) (POST-8); a malformed list sets every reason (POST-9). After P6-4, `RequestAcceptance` has no factory that takes an account or address fact from Kotlin, so every Lensly request token comes from island-decided `a` and `m` (COMPILED). POST-7 to POST-9 are PROVED (Kani). Tested, not proved (trusted base): n (`EvmKey.numberOf`), d (BIP32 + keccak, `AccountAddresses.addressAt`, and the text-to-bytes `addressBytes`), the PSBT parse and the claim encoding (`pathRequestClaims`, `pathRequestAccounts`), each pinned by a differential test; and the Bitcoin key-to-script check (`InconsistentOwnership`), which stays in `BtcSigner`.
- **P3, a changed or forged message is rejected.** On Lumio, a signature is refused when it answers another request, or does not verify over the bytes it signs. For Bitcoin, the previous outputs it carries must also be the coins of the plan, so a signature over a forged amount or script is refused. The acceptance rule is proved, and the cases are tested.
- **P4, no message is accepted without the pairing it claims to belong to.** Lumio builds each send plan from its stored pair record, and checks each response against that plan only. A wallet with no record has no plan, so it cannot start a send. This is structural. It is not proved. It is tested as a generated property at each acceptance point, for the pairing each one checks (see Status).

**Identity of a pairing.** A pairing has two wire encodings, and both stay readable. The encoder stores the body compressed (envelope encoding 2) when that is smaller, and as it is (encoding 0) otherwise. Lumio must import every pairing Lensly wrote, so the decoder accepts both, and the encoder's choice is not changed. A pairing's identity is its decoded body, never its wire bytes, so anything that compares, hashes or deduplicates pairings must use the decoded fields. `PairingPayload` is not compared with `==`, because `AccountExport` and `PublicKey` are plain classes that compare by reference. `theCompressedAndTheStoredWireFormsOfOneBodyDecodeToTheSamePayload` in `PairingCodecTest` pins that both encodings decode to the same payload.

### State

- The island is a pure, stateless, deterministic function, `transport::accept_request(w, a, m)` and `transport::accept_response(q, v, p)`, in `islands/src/transport.rs`. It returns `ACCEPT` (0) or a set of reason bits.
- For a Solana or Algorand sign request, `transport::accept_key_request(w, n, K, x)`, in the same file: `n` is the account number the path names (-1 for none), `K` the wallet's stored 32-byte public keys in account order, and `x` the public key of the named address, or none. The island computes `a` and `m` from `n`, `K` and `x`.
- For an EVM sign request, `transport::accept_address_request(w, n, c, d, x)`: `n` the number the path names in one of the wallet's key forms (-1 for none), `c` the account count, `d` the derived 20-byte address or none, `x` the named address or none. For a Bitcoin sign request, `transport::accept_path_request(f, P, C)`: `f` the master fingerprint, `P` the stored account paths (3 words each), `C` the input claims (7 words each: fingerprint, path length, first five child numbers). The island computes `a` and `m` from them, and for Bitcoin also `w`.
- The inputs are facts that Kotlin computes, each a boolean:
  - for a sign request: `w`, the request names this wallet's master fingerprint; `a`, the request names an account of this wallet; `m`, the requested address, if the request names one, is the account's address;
  - for a signature answering a request: `q`, it answers this request; `v`, it verifies over the bytes it signs; `p`, its signer is the paired account.
- The storage of the pair record and the crypto that computes the facts are outside the island.

### Preconditions

- None. Each function is total on booleans.

#### Guaranteed by Callers, Not Relied on by the Proof

- The facts are computed by the call sites listed under Assumptions, and they hold as those call sites describe.

### Postconditions

- POST-1: `accept_request` returns `ACCEPT` exactly when `w`, `a` and `m` all hold.
- POST-2: `accept_response` returns `ACCEPT` exactly when `q`, `v` and `p` all hold.
- POST-3: each false fact sets exactly its own bit, and no other bit: `DIFFERENT_WALLET`, `UNKNOWN_ACCOUNT` and `ADDRESS_MISMATCH` for a request, `OTHER_REQUEST`, `BAD_SIGNATURE` and `NOT_PAIRED_ACCOUNT` for a response.
- POST-4: the result sets only the defined bits.
- POST-5: `accept_key_request(w, n, K, x)` equals `accept_request(w, a, m)`, with `a` true exactly when `K` is well formed (its length is a multiple of 32) and has key `n`, and `m` true exactly when `K` is well formed and `x` is none, or `a` is false, or `x` equals key `n` byte for byte.
- POST-6: a `K` whose length is not a multiple of 32 sets `UNKNOWN_ACCOUNT` and `ADDRESS_MISMATCH`, and `DIFFERENT_WALLET` exactly when `w` fails.
- POST-7: `accept_address_request(w, n, c, d, x) = accept_request(w, a, m)` with `a` = 0 <= n < c, and `m` = x none, or not `a`, or x and d both 20 bytes and equal byte for byte.
- POST-8: for well-formed P and C, `accept_path_request(f, P, C) = accept_request(w, a, m)` with `w` = some claim has fingerprint f; `a` = exactly one account of P is the first three steps of a claim with fingerprint f and at least three steps; `m` = not `a`, or every claim with fingerprint f has exactly five steps, starts with that account's path, has branch 0 or 1 and an unhardened index.
- POST-9: a P whose length is not a multiple of 3, or a C whose length is not a multiple of 7, sets all three bits.

### Invariants

Each invariant holds for every input.

- INV-1: a reason bit is set exactly when its fact is false. Each fact has one bit.
- INV-2: a result is `ACCEPT` exactly when no reason bit is set, which is when every fact holds.

### Verification Criteria

- Each POST and INV has a Kani harness that reports VERIFIED over all inputs, with no `kani::assume`.
- A mutation check on a scratch copy of the crate, not committed: flipping `!wallet_matches` in `accept_request`, and flipping `!signature_verifies` in `accept_response`, each makes its harness FAIL.
- Two bites of `key_request_is_the_request_rule_of_its_facts`, each applied and reverted on the branch (the PR records the runs): comparing the named key by length instead of byte for byte, and giving a malformed key list the address match (`accept_request(wallet_matches, false, true)`). Each makes the harness FAIL.
- Two bites that only the any-length harnesses catch, each applied and reverted on the branch (the PR records the runs): no key from account 3 on (`if n >= 3 { return None; }` in `key_of`), and a named address longer than 4096 bytes accepted (`named.len() > 4096 ||`). The earlier bounded harnesses verified with the first bite in place; each any-length harness FAILS.
- Three bites of the EVM and Bitcoin request harnesses, each applied and reverted on the branch (the PR records the runs): the named address without its length check (`Some(named) => !account_known || address == Some(named)`), the account without its lower bound (`account < account_count`), and a Bitcoin branch of up to 2 (`claim[5] <= 2`). Each makes its harness FAIL.
- pr-ok fails if any harness fails.

### Verification Method

- Kani bit-precise bounded model checking. `accept_request` and `accept_response` have no loops, so their check is complete for every input. `accept_key_request` is checked for key lists and names of any length up to 2^31 − 1 bytes (Kani's unbounded slice; JNI passes a Java `byte[]`, which is no longer), and any account number. `accept_address_request` is checked for any account number and count and addresses of any length up to 2^31 − 1 bytes. So both checks are complete for every input JNI can pass. `accept_path_request` is checked for up to 2 stored accounts and 3 claims of any words, and every malformed length below those; a longer list repeats the same step.
- Command: `cd islands && cargo kani`. CI: the `kani` step of pr-ok, which runs when `islands/` changes.
- Supporting evidence, which is not proof: the per-chain tests. On Lumio, `EvmSendTest`, `SolanaSendTest`, `AlgorandSendTest` and `BtcSendRoundTripTest` (the rejections of another request, of a signature by another key, and, for Bitcoin, of a previous output of another amount and of another account's script). On Lensly, `SignPipelineTest` and `VaultSignPortsTest` (another wallet, another address, an unknown account), and `BtcSendRoundTripTest` for the Bitcoin selection. The round trips are `PairingCodecTest`, `PairImportRoundTripTest` and `PairReadBackPropertyTest`.

### Traceability

| Item | Harness | Code |
| :--- | :--- | :--- |
| POST-1, POST-3 (request), INV-1, INV-2 (request) | `request_is_accepted_iff_every_fact_holds` | `islands/src/transport.rs` |
| POST-4 (request) | `request_sets_only_defined_bits` | `islands/src/transport.rs` |
| POST-2, POST-3 (response), INV-1, INV-2 (response) | `response_is_accepted_iff_every_fact_holds` | `islands/src/transport.rs` |
| POST-4 (response) | `response_sets_only_defined_bits` | `islands/src/transport.rs` |
| POST-5, POST-6 | `key_request_is_the_request_rule_of_its_facts` | `islands/src/transport.rs` |
| POST-7 | `address_request_is_the_request_rule_of_its_facts` | `islands/src/transport.rs` |
| POST-8, POST-9 | `path_request_is_the_request_rule_of_its_facts` | `islands/src/transport.rs` |

### Properties to Proof Obligations

Each #661 property maps to the obligations below. A property with no obligation listed under it is not proved by a POST or INV.

- **P1, read-back: tested (generated round trip), with its run and id decisions proved.** No POST or INV. The run continuation, the run fit and the canonical UUID are proved by `continues_run_is_the_rule`, `run_fits_is_exact_on_the_decoder_domain` and `canonical_uuid_is_the_rule` in `islands/src/pairing.rs`, and their Kotlin call sites are checked by `PairingIslandsDifferentialTest`. The rest of the codec is outside Kani (see Out of Scope). Lumio's room for the names is proved: `names_fit_is_the_record_size_rule` and `every_name_lensly_can_send_fits` (`islands/src/pairing.rs`).
- **P2, a message from a different pairing is rejected.**
  - Sign request (Lensly): POST-1 (accepted only when all three facts hold), POST-3 for `DIFFERENT_WALLET`, `UNKNOWN_ACCOUNT` and `ADDRESS_MISMATCH`, and INV-2 for the request. All are in `request_is_accepted_iff_every_fact_holds`.
  - Signature (Lumio): POST-2 (accepted only when `p` holds), POST-3 for `NOT_PAIRED_ACCOUNT`, and INV-2 for the response. All are in `response_is_accepted_iff_every_fact_holds`.
  - Limits: For the Lensly Solana and Algorand requests, the island decides `a` and `m` from the account number the path names, the wallet's stored keys and the named key (`accept_key_request`, POST-5). The account number (`accountIndexOf`) and the Algorand address decoding (`AlgorandRequestCheck.namedKey`) are Kotlin, tested by `KeyRequestFactsDifferentialTest`; the refusal words still come from `SolanaRequestCheck` and `AlgorandRequestCheck`. For the Lumio Solana response, `p` is passed as true, so a signature by another key is refused by `v` (`BAD_SIGNATURE`), not by `NOT_PAIRED_ACCOUNT`. For the Lensly EVM request, the number of the path (`EvmKey.numberOf`), the derived address and its text to bytes (`addressBytes`) are Kotlin, tested by `EvmRequestFactsDifferentialTest`. For the Lensly Bitcoin request, the PSBT parse and the claim encoding (`pathRequestClaims`, `pathRequestAccounts`) are Kotlin, tested by `BitcoinRequestFactsDifferentialTest`; the words come from `BtcAccountSelection` and `BtcSigner`.
- **P3, a changed or forged message is rejected.**
  - Signature (Lumio): POST-2 (accepted only when `q` and `v` hold), POST-3 for `OTHER_REQUEST` (`q`) and `BAD_SIGNATURE` (`v`), and INV-2 for the response. All are in `response_is_accepted_iff_every_fact_holds`.
  - Bitcoin forged amount or script: the island receives `q`, which Kotlin computes in `lumio/src/main/java/app/lumio/btc/BtcSend.kt` (`signed`) by comparing the answer with the plan, including each input's previous output. POST-2 and POST-3 prove that a false `q` is refused. The computation of `q` is tested (`BtcSendRoundTripTest`), not proved.
  - Gap: no POST or INV covers P3 for a Lensly sign request. The facts `w`, `a` and `m` say which wallet, account and address a request names, not whether its bytes were changed. The Lensly tests listed under Verification Method cover another wallet, address or account, which is P2, not a changed request.
- **P4, no message is accepted without the pairing it claims to belong to: tested as a generated property; holds by construction; not proved.** No POST or INV. See Status.

### Assumptions

The facts of each call site are as follows. A fact that does not apply at a call site is passed as true, and the reason is given.

- **Lensly, EVM sign request** (`app/src/main/java/app/lensly/app/sign/SignPipeline.kt`). `RequestAcceptance.decideForAddress`. `w` is the request's source fingerprint equal to the wallet's master fingerprint (true for a Single Key). The island decides `a` and `m` from the number the path names (`EvmKey.numberOf`), the account count, the address Lensly derives for that key (`addressBytes` of `AccountAddresses.addressAt`) and the named address (POST-7). A Single Key passes account 0 of 1 and its one address. The refusal words come from the bits, in the order wallet, account, address.
- **Lensly, Solana and Algorand sign requests** (`app/src/main/java/app/lensly/ui/flow/VaultSignPorts.kt`). `RequestAcceptance.decideForKeys`. `w` is the request's source fingerprint equal to the wallet's master fingerprint. The island decides `a` and `m` from the account number of the path, the stored public keys and the key of the named address (none when the request names no address; an Algorand address that does not decode names a key that matches none). A refusal for another wallet shows that reason first; any other refusal shows the request check's words, and a request the check would accept is refused all the same.
- **Lensly, Bitcoin sign request** (`app/src/main/java/app/lensly/app/WalletStore.kt`, `bitcoinReview`). `RequestAcceptance.decideForPaths`. The island decides `w`, `a` and `m` from the wallet's master fingerprint, the stored account paths and every (fingerprint, key path) the inputs name (POST-8), encoded by `pathRequestAccounts` and `pathRequestClaims`. A refusal for the wallet or the account raises `BtcAccountSelection`'s own refusal (`NoStoredAccount`, `NetworkMismatch`, `SeveralAccounts`); a refusal for the address raises the first refusal of `BtcSigner.review` (`InputOutsideAccount` or `InconsistentOwnership`, unless an earlier rule refuses first), so the owner sees the same reason as before. That the key at a claimed path produces the spent script stays a `BtcSigner` rule (`InconsistentOwnership`), tested, not proved. The check that several wallets of the vault claim the request stays at the gate, before the review, because it spans wallets and the island is per wallet.
- **Lumio, EVM response** (`lumio/src/main/java/app/lumio/evm/EvmSend.kt`). `q` is the request ID equal to the request's. `v` is that the signature recovers to an address, and it is checked only after `encodeSigned` accepts the signature's form. `p` is the recovered address equal to the sending account.
- **Lumio, Algorand response** (`lumio/src/main/java/app/lumio/send/algorand/AlgorandSend.kt`). `q` is the request ID equal to the request's. `v` is `AlgoSignedTxn.verify` of the signature over the transaction bytes, with the plan's signer. `p` is true when the answer names no public key, and otherwise that key equals the plan's signer.
- **Lumio, Solana response** (`lumio/src/main/java/app/lumio/send/solana/SolanaSend.kt`). `q` is the request ID equal to the plan's. `v` is `Ed25519Signer.verify` against the plan's account key. `p` is true, because `v` is checked against the paired account's own key, so a valid signature is by the paired account.
- **Lumio, Bitcoin response** (`lumio/src/main/java/app/lumio/btc/BtcSend.kt`, `signed`). `q` is that the answer's transaction ID, inputs, outputs and every input's previous output (script and amount, `BtcPsbt.spentOutputs`) equal the plan's. The previous outputs are those the plan's coins fix, so they are the stored account's. `v` is that `BtcPsbt.finalizeAndExtract` succeeds, which checks each signature against the previous outputs the answer carries. `p` is that every input's previous output script equals the plan's, so the signed inputs spend the stored account's coins. A `q` or `p` that fails refuses with "This signature is for a different transaction." before the signatures are checked. A `v` that fails keeps the words that finalizing gives.
- The pair record is the source of the signer and address of each plan. Lensly's EVM signer checks `m` against the key it derives from the request's path.

### Consumers Require an Accepted Verdict (#661(b))

No code acts on a message that the island did not accept. The Kotlin request factories are `RequestAcceptance.decideForKeys`, `decideForAddress` and `decideForPaths`, which call `Islands.acceptKeyRequest`, `acceptAddressRequest` and `acceptPathRequest`, and `ResponseAcceptance.decide`, which calls `Islands.acceptResponse`. Each returns `Verdict.Accepted`, holding its token, only when the island answers ACCEPT. Otherwise it returns `Verdict.Refused` with the reason bits, and the caller refuses in the order the reasons have always been reported. In the repository, only the two factories call the island's accept rules, and only they build a `Verdict.Accepted`; the rules stay public, so this is a convention that a review checks. The file is `core/islands/src/main/kotlin/app/airvault/core/islands/PairingAcceptance.kt`.

Why the compiler gives the guarantee. `RequestAcceptance` and `ResponseAcceptance` have private constructors, and each is built only in its own companion factory. `PairedSignature<T>` also has a private constructor, and its companion `of` takes a `ResponseAcceptance`, so a paired signature can exist only after the island accepted its response. Kotlin rejects a direct construction from any other file or module, with "it is private in", and the factory tests check that the constructors stay private. Then the types carry the rule:

- Every Lensly `Prepared.Ready`, `AppPrepared.Ready` and `BitcoinReviewed` takes a `RequestAcceptance` as a required constructor argument, so none can be built without one.
- `RequestAcceptance` has no factory that takes the account or the address fact as a boolean, so no Lensly request token can be made from Kotlin-computed `a` and `m`.
- Every Lumio `broadcast` takes a `PairedSignature<T>`, so no broadcast can run without an accepted response.

The compiler does not check that the facts were computed from the stored pairing. That binding is by construction: each call computes its facts in the function that holds the plan, from the pair record the plan was built from (P4, Status). A token carries no data, so the binding relies on that structure, not on the types. The repository has no compile-fail harness. The visibility argument is the guarantee, and `PairingAcceptanceTest` checks the factories and the constructor modifiers.

The nine island call sites, each now reached only through a factory:

1. `SignPipeline.prepare`, single key: `RequestAcceptance.decideForAddress` (`app/src/main/java/app/lensly/app/sign/SignPipeline.kt`).
2. `SignPipeline.prepare`, mnemonic: `RequestAcceptance.decideForAddress` (the same file).
3. `WalletStore.bitcoinReview`: `RequestAcceptance.decideForPaths` (`app/src/main/java/app/lensly/app/WalletStore.kt`).
4. `VaultSignPorts.algorandPrepare`: `RequestAcceptance.decideForKeys` (`app/src/main/java/app/lensly/ui/flow/VaultSignPorts.kt`).
5. `VaultSignPorts.solanaPrepare`: `RequestAcceptance.decideForKeys` (the same file).
6. `EvmSend.signed`: `ResponseAcceptance.decide` (`lumio/src/main/java/app/lumio/evm/EvmSend.kt`).
7. `BtcSend.signed`: `ResponseAcceptance.decide` (`lumio/src/main/java/app/lumio/btc/BtcSend.kt`).
8. `AlgorandSend.signed`: `ResponseAcceptance.decide` (`lumio/src/main/java/app/lumio/send/algorand/AlgorandSend.kt`).
9. `SolanaSend.signed`: `ResponseAcceptance.decide` (`lumio/src/main/java/app/lumio/send/solana/SolanaSend.kt`).

### Trusted Base

The [shared trusted base](README.md#trusted-base-shared-by-every-proof) applies. This specification adds these entries of its own:

- the secp256k1 public key recovery and the Ed25519 and Algorand signature verification of the libraries each chain uses;
- the BIP32 derivation of the account keys and addresses;
- the PSBT parser and the script interpreter that `BtcPsbt.finalizeAndExtract` runs;
- the account number of a Solana or Algorand path (`accountIndexOf`) and the Algorand address decoding (`AlgoAddress.decode`);
- the number an Ethereum path names (`EvmKey.numberOf`) and the address text to bytes (`addressBytes`);
- the Kotlin computation of the facts above (tested, not proved).

### Out of Scope

- A MAC or a pairing ID. The released format has neither, and adding one changes the format. Without one, P2 and P3 rest on the signer and the request ID alone.
- A Kani proof of the codec (P1). The codec is Kotlin with Brotli, and it is tested instead.

### Status

Proved: POST-1 to POST-9 and INV-1 to INV-2, for the acceptance rules. Routed through the island: the Lensly EVM sign request; the Lensly Solana, Algorand and Bitcoin sign requests; the Lumio EVM, Algorand, Solana and Bitcoin responses.

Proved for P1: Lumio's wallet record holds every name of every pairing Lensly can make, and a code is kept with all its names or refused.

Tested: the per-chain rejections listed under Verification Method, the generated-pairing round trip (P1), and the Bitcoin regressions of a previous output of another amount and of another account's script, which the code before this specification accepted and which are now refused.

Not proved: P4, which holds by construction of the send plan.

Tested as a generated property: P4 at each acceptance point. Each test runs 200 seeds and has a positive control. On Lensly, `VaultSignPortsTest` covers the EVM, Solana, Algorand and Bitcoin sign requests (`anEthereumRequestWithoutItsPairingIsRefusedForEverySeed`, `aSolanaRequestWithoutItsPairingIsRefusedForEverySeed`, `anAlgorandRequestWithoutItsPairingIsRefusedForEverySeed`, `aBitcoinRequestWithoutItsPairingIsRefusedForEverySeed`). On Lumio, `EvmSendTest`, `SolanaSendTest`, `AlgorandSendTest` and `BtcSendRoundTripTest` cover the EVM, Solana, Algorand and Bitcoin responses, each with `aSignatureWithoutItsPairingIsRefusedForEverySeed`. `BtcSendRoundTripTest` also generates a Bitcoin answer with each input's previous output taken out, both its witness and its non-witness UTXO (`aSignatureWithoutThePreviousOutputOfItsPairingIsRefusedForEverySeed`). The absent and removed pairing cases are generated on Lensly, and on Lumio at the EVM route lookup that reads the stored pair record (`loadSend` in `SendRoutes.kt`): `SendLoadPairingTest` covers `aSendWithNoPairingStoredLoadsNoSend`, `aSendNamingAnotherWalletOrAnotherAccountLoadsNoSend` and `aSendNamingARemovedPairingLoadsNoSend`, with `theStoredPairingLoadsForTheAccountItNamesOnEverySupportedChain` as the control. The Solana, Algorand and Bitcoin routes read their stored records in loaders of their own: `SendLoadSolanaPairingTest` (`loadSolanaSend` in `SolanaSendRoute.kt`), `SendLoadAlgorandPairingTest` (`loadAlgorandSend`) and `SendLoadBitcoinPairingTest` each generate the same three cases with a control, so every Lumio send route's lookup of its stored pairing is covered.
