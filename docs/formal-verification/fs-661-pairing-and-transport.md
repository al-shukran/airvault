# FS-661: Pairing and Transport Acceptance

#661 asks that four properties of the pairing hold. This specification restates each one against the checks that exist, says which of them Kani proves and which tests guard, and records what is open.

## FS-661-ACC Acceptance of Pairing Messages

### Restated Properties

#661 asks for four properties. Here is each one, as the code checks it.

- **P1, read-back.** A pairing decodes to the pairing that was encoded. The codec is Kotlin with Brotli compression, which is outside a Kani proof. It is tested by the round-trip tests of `PairingCodecTest` and `PairImportRoundTripTest`.
- **P2, a message from a different pairing is rejected.** On Lensly, a sign request is refused when it names another wallet, an account the wallet does not have, or an address that is not the account's. On Lumio, a signature is refused when it is not by the paired account. The acceptance rule is proved. Each chain's wallet, account and signer facts are tested.
- **P3, a changed or forged message is rejected.** On Lumio, a signature is refused when it answers another request or does not verify over the bytes it signs. The acceptance rule is proved. A changed signed transaction fails the signature check, or the check that it equals the plan.
- **P4, no message is accepted without the pairing it claims to belong to.** Lumio builds each send plan from its stored pair record, and checks each response against that plan only. A wallet with no record has no plan, so it cannot start a send. This is structural, and the tests of each send flow exercise it. It is not proved.

### State

- The island is a pure, stateless, deterministic function, `transport::accept_request(w, a, m)` and `transport::accept_response(q, v, p)`, in `islands/src/transport.rs`. It returns `ACCEPT` (0) or a set of reason bits.
- The inputs are facts that Kotlin computes, each a boolean:
  - for a sign request: `w`, the wallet is this one; `a`, the account is one of this wallet's; `m`, the requested address, if the request names one, is the account's address;
  - for a signature answering a request: `q`, it answers this request; `v`, it verifies over the bytes it signs; `p`, its signer is the paired account.
- The storage of the pair record and the crypto that computes the facts are outside the island.

### Preconditions

- None. Each function is total on booleans.

#### Guaranteed by Callers, Not Relied on by the Proof

- The facts are computed by the Kotlin call sites listed under Assumptions, and they hold as those call sites describe.

### Postconditions

- POST-1: `accept_request` returns `ACCEPT` exactly when `w`, `a` and `m` all hold.
- POST-2: `accept_response` returns `ACCEPT` exactly when `q`, `v` and `p` all hold.
- POST-3: each false fact sets exactly its own bit, and no other bit: `DIFFERENT_WALLET`, `UNKNOWN_ACCOUNT` and `ADDRESS_MISMATCH` for a request, `OTHER_REQUEST`, `BAD_SIGNATURE` and `NOT_PAIRED_ACCOUNT` for a response.
- POST-4: the result sets only the defined bits.

### Invariants

Each invariant holds for every input.

- INV-1: a reason bit is set exactly when its fact is false. Each fact has one bit.
- INV-2: a result is `ACCEPT` exactly when no reason bit is set, which is when every fact holds.

### Verification Criteria

- Each POST and INV has a Kani harness that reports VERIFIED over all inputs, with no `kani::assume`.
- pr-ok fails if any harness fails.

### Verification Method

- Kani bit-precise bounded model checking. The island has no loops, so the check is complete for every input.
- Command: `cd islands && cargo kani`. CI: the `kani` step of pr-ok, which runs when `islands/` changes.
- Supporting evidence, which is not proof: the per-chain rejection tests of Lumio (`EvmSendTest`, `SolanaSendTest`, `AlgorandSendTest`) and of Lensly (`SignPipelineTest`, `VaultSignPortsTest`), and the round-trip tests of `PairingCodecTest` and `PairImportRoundTripTest`.

### Traceability

| Item | Harness | Code |
| :--- | :--- | :--- |
| POST-1, POST-3 (request), INV-1, INV-2 (request) | `request_is_accepted_iff_every_fact_holds` | `islands/src/transport.rs` |
| POST-4 (request) | `request_sets_only_defined_bits` | `islands/src/transport.rs` |
| POST-2, POST-3 (response), INV-1, INV-2 (response) | `response_is_accepted_iff_every_fact_holds` | `islands/src/transport.rs` |
| POST-4 (response) | `response_sets_only_defined_bits` | `islands/src/transport.rs` |

### Assumptions

The facts of each call site are as follows. A fact that does not apply at a call site is passed as true, and the reason is given.

- **Lensly, EVM sign request** (`app/src/main/java/app/lensly/app/sign/SignPipeline.kt`). `w` is the request's source fingerprint equal to the wallet's master fingerprint. `a` is the derivation path naming a key of the wallet. `m` is the requested address, when the request names one, equal to the key's address. A Single Key wallet has no fingerprint or account, so it passes `w` and `a` as true, and `m` is the requested address against its only address.
- **Lensly, Solana and Algorand sign requests** (`app/src/main/java/app/lensly/ui/flow/VaultSignPorts.kt`). Only `w` is decided at the gate. Passes `a` and `m` as true, because the account and address are checked by `SolanaRequestCheck` and `AlgorandRequestCheck`, which the gate precedes.
- **Lumio, EVM response** (`lumio/src/main/java/app/lumio/evm/EvmSend.kt`). `q` is the request ID equal to the request's. `v` is that the signature recovers to an address, and it is checked only after `encodeSigned` accepts the signature's form. `p` is the recovered address equal to the sending account.
- **Lumio, Algorand response** (`lumio/src/main/java/app/lumio/send/algorand/AlgorandSend.kt`). `q` is the request ID equal to the request's. `v` is `AlgoSignedTxn.verify` of the signature over the transaction bytes, with the plan's signer. `p` is true when the answer names no public key, and otherwise that key equals the plan's signer.
- **Lumio, Solana response** (`lumio/src/main/java/app/lumio/send/solana/SolanaSend.kt`). `q` is the request ID equal to the plan's. `v` is `Ed25519Signer.verify` against the plan's account key. `p` is true, because `v` is checked against the paired account's own key, so a valid signature is by the paired account.
- The pair record is the source of the signer and address of each plan (`lumio/src/main/java/app/lumio/pair/PairRecords.kt`). Lensly's EVM signer checks `m` against the key it derives from the request's path.

### Trusted Base

The [shared trusted base](README.md#trusted-base-shared-by-every-proof) applies. This specification adds these entries of its own:

- the secp256k1 public key recovery and the Ed25519 and Algorand signature verification of the libraries each chain uses;
- the BIP32 derivation of the account keys and addresses;
- the PSBT parser and the script interpreter that `BtcPsbt.finalizeAndExtract` runs;
- the Kotlin computation of the facts above (tested, not proved).

### Out of Scope

- A MAC or a pairing ID. The released format has neither, and adding one changes the format. Without one, P2 and P3 rest on the signer and the request ID alone.
- A Kani proof of the codec (P1). The codec is Kotlin with Brotli, and it is tested instead.
- Bitcoin, as described under Status.

### Status

Proved: POST-1 to POST-4 and INV-1 to INV-2, for the acceptance rules. Routed through the island: the Lensly EVM sign request; the Lensly Solana and Algorand sign request gates; the Lumio EVM, Algorand and Solana responses. Tested by the existing suites: the per-chain rejections of a different request ID and of a signature by another key (EVM, Solana and Algorand), the Algorand rejection of a signature over another transaction, the Lensly refusals of another wallet (EVM and Solana), and the round trip of the pairing (`PairingCodecTest`, `PairImportRoundTripTest`).

Open, and not yet routed through the island:

- The Lumio Bitcoin response. `BtcSend.signed` checks the transaction ID, the finalized signatures and the outpoints and outputs. It does not compare the previous outputs (script and amount) that the response carries with the plan's. `BtcPsbt.finalizeAndExtract` verifies each signature against the response's own previous outputs, so a signature over other previous outputs passes these checks. The binding of P2 and P3 for Bitcoin is therefore not proved, and not yet checked.
- The Lensly Bitcoin sign request. Its wallet refusals come from `BtcAccountSelection` (`NoStoredAccount` and `NetworkMismatch`), not from a wallet gate, so the island's three facts do not express them yet.

#661 remains open for these two Bitcoin paths. Its P1 is tested, its P2 and P3 hold for the other chains, and P4 is structural.
