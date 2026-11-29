# FS-656: Shown Equals Signed

Issue #656 asks that a user sees exactly what they sign. It has three properties. Property 1 (every signed field is shown or excluded with a reason) and property 2 (every row shows the correct value) are not yet proved. Property 3 (a request is signed only when that same request was reviewed and approved) is in force and tested, as specified below.

## FS-656-P1 Field Coverage

### Purpose

Every field of the bytes a signature covers appears in the review rows, or is excluded with a stated reason.

### Status

Partly proved: tested, not proved. The signed bytes are rebuilt from the covered fields for every fixture of these tests:

- Algorand, `AlgoSignedBytesFromReviewTest` (`shared/src/test/java/app/lensly/core/algorand/AlgoSignedBytesFromReviewTest.kt`): the py-algorand-sdk vectors, and two transactions the review tests build (a payment with a lease, a group, a note and a close-to, and an opt-in with a lease and a group). The four vectors the review refuses are checked against their refusal reasons.
- EVM, `EvmSignedBytesFromReviewTest` (`chains/evm/signer/src/test/kotlin/app/airvault/chains/evm/signer/EvmSignedBytesFromReviewTest.kt`): legacy, EIP-2930 and EIP-1559 transfers, the seven decoded calls, and an unknown call under the Warn policy.
- Solana, `SolanaSignedBytesFromReviewTest` (`shared/src/test/java/app/lensly/core/solana/SolanaSignedBytesFromReviewTest.kt`, encoder `SolanaTestEncoder` beside it): the ten reviewed vectors of `vectors/solana` that the review tests use, covering a SOL transfer, SPL and Token-2022 transfers, a compute-budget and priority-fee message, a v0 message, an unknown program and a maximum-size message. The two v0 vectors that send to a lookup-table account are refused by design, and the test checks that refusal. Every signed field of each message is shown by a row or excluded with its reason. The exclusions, each with its reason in `SolanaReview.kt`, are: the version byte (same meaning, encoding only); the two read-only header counts and each account's writable flag (they decide only whether an account may be modified, and a wrong flag makes the transaction fail, not redirect it); an account no instruction uses; the key table order and the instruction indices (each key is shown by address); a v0 message's lookup structure (each slot is shown by table and index); an instruction's kind and layout (its row names the kind); the sysvar accounts of the nonce instructions (the decoder reads them only as those sysvars); and the System and token program accounts of an associated token account create (the decoder reads the create only with those). The writable flags and the read-only counts are the exclusion for owner review. A test removes each exclusion in turn and checks that the review blocks the request.

Not yet tested: EVM multicalls, registry steps, personal messages and typed data; and Bitcoin, whose review tests carry no signed bytes and whose decoded set has no version, outpoint, sighash or spent script.

## FS-656-P2 Row Values

### Purpose

Every review row shows the correct value for its field, not only the correct field name.

### Status

Not yet proved — field-coverage island in a follow-up PR.

## FS-656-P3 Approval Binding

### Purpose

A signature is made only for the request that was reviewed and approved. The approval is bound to the whole request its review was built from, its header and its body, and the signing call checks that binding before any key is opened. It covers #656 property 3.

### State

- `Approval` (core/model) holds the review, the acknowledged checks and `requestDigest`, the SHA-256 of the canonical encoding of the request its review was built from. Only `Approval.of` creates one. It exists only in memory: the sign flow holds it in `SignStep.AppConfirming` and passes it to `VaultSignPorts.appSign`. Only its `acknowledged` list is recorded.
- `AppRequest.canonicalBytes` (core/signer-api) is that encoding. It writes the header field by field (the app, the chain, the kind, and each signer's fingerprint and derivation path, then the request ID), then the body. Each text or byte field is preceded by its length, each count by a number, and each optional value by a presence flag.

### Preconditions

- The approval is made with `Approval.of(review, ticked, requestBytes)`, where `requestBytes` is the canonical encoding of the request the review was built from. `SignFlow.approve` passes the encoding of the reviewed step's request.
- The sign call receives the `AppPrepared.Ready` that holds the reviewed request.

### Postconditions

- POST-1: `VaultSignPorts.appSign(ready, approval)` signs only when `approval.approves(ready.request.canonicalBytes())`. Otherwise it throws `IllegalArgumentException` before `WalletStore.withKeys` opens any key, so no signature is produced. The sign flow records that refusal under the request's wallet, as it records other refusals before signing.
- POST-2: `approves(e)` holds if and only if `e` is the encoding the approval was made from, up to a SHA-256 collision.

### Invariants

- INV-1: `requestDigest` is computed once, when the approval is made, and never changes.
- INV-2: no signature is made except through `appSign`, which runs the check first (see Traceability).
- INV-3: the encoding covers every field of the header (`RequestHeader`, `SignerRef` and `PathStep`) and the body, and distinct requests have distinct encodings, because every variable-length part is length-prefixed.

### Verification Criteria

- `AppRequestBytesTest` changes each field of the header and the body in turn, and finds no two equal encodings. It also shows that a byte moved from the body into the request ID changes the encoding.
- `ApprovalTest` shows that an approval signs exactly the bytes it was given for and refuses a one-byte change, a longer input and an empty input, and that the digest is SHA-256 (the test vector for `abc`).
- `VaultSignPortsTest.anApprovalSignsNoOtherRequestOfTheSameAccountAndChain` approves one transfer, refuses a second transfer from the same account on the same chain, and still signs the approved one.
- `VaultSignPortsTest.anApprovalSignsNoOtherFingerprintOfTheSameRequest` and `VaultSignPortsTest.anApprovalSignsNoOtherSignerPathOfTheSameRequest` refuse a request that differs from the approved one only in its header. The fingerprint test fails on the body-only binding, which signed that request.
- `VaultSignPortsTest.aRequestForAKeyOutsideTheEvmScopeIsRefusedWhenItIsSigned` shows that a forged header is refused before any key is derived. `VaultSignPortsTest.aRequestForAKeyOutsideTheEvmScopeIsRefusedByTheKeyAccessWhenItWasApproved` shows that the key scope still refuses an out-of-scope key once the owner has approved that request.

### Verification Method

- Verified by construction and by unit tests, not by Kani. The encoding and the check are plain code, and the check sits at the one place that calls `SignerApp.sign`. No island is involved, so property 3 has no machine-checked proof yet.
- Run the test classes named in Verification Criteria with the unit tests of `:core:signer-api`, `:core:model`, `:app` and `:shared`.

### Traceability

| Item | Test | Code |
| :--- | :--- | :--- |
| POST-1, INV-2 | `anApprovalSignsNoOtherRequestOfTheSameAccountAndChain`, `anApprovalSignsNoOtherFingerprintOfTheSameRequest`, `anApprovalSignsNoOtherSignerPathOfTheSameRequest` | `app/src/main/java/app/lensly/ui/flow/VaultSignPorts.kt` (`appSign`) |
| POST-2, INV-1 | `anApprovalSignsOnlyTheRequestBytesItWasGivenFor`, `theRequestDigestIsTheSha256OfTheRequestBytes` | `core/model/src/main/kotlin/app/airvault/core/model/Approval.kt` |
| INV-3 | `everyFieldOfTheHeaderAndTheBodyChangesTheEncoding`, `aByteMovedFromTheBodyIntoTheRequestIdChangesTheEncoding` | `core/signer-api/src/main/kotlin/app/airvault/core/signer/AppRequestBytes.kt` (`canonicalBytes`) |
| The approval is made from the reviewed request | Covered by the sign flow tests | `app/src/main/java/app/lensly/ui/flow/SignFlow.kt` (`approve`) |

### Assumptions

- The sign call receives the same `AppPrepared.Ready` the approval was made from. The sign flow holds both in `SignStep.AppConfirming`, and `appSign` reads `ready.request`.
- No code persists or sends an `Approval`. The sign flow records only its `acknowledged` list.
- A chain app's `sign` receives the request unchanged. `AppRequest` is an immutable data class.

### Trusted Base

The [shared trusted base](README.md#trusted-base-shared-by-every-proof) applies. This specification adds three entries of its own:

- SHA-256 as `java.security.MessageDigest` implements it on the JVM and on Android (trusted, not proved);
- `MessageDigest.isEqual`, which compares the two digests;
- the encoding in `canonicalBytes` is tested, not proved, to cover every field it is meant to cover.

### Out of Scope

- Property 1 and property 2 (see their sections above).
- The chain apps' own checks, which are unchanged. They still run after the approval check, for example EVM's check that the signing key is the review's From row.

### Status

Property 3 is in force: `appSign` refuses any request whose header or body differs from the one approved, before any key is opened, and the tests above check it. Property 1 is partly tested (FS-656-P1 names the fixtures) and not proved. Property 2 is not yet proved: field-coverage island in a follow-up PR.
