# FS-656: Shown Equals Signed

Issue #656 asks that a user sees exactly what they sign. It has three properties. Property 1 (every signed field is shown or excluded with a reason) and property 2 (every row shows the correct value) are not yet proved. Property 3 (a request is signed only when that same request was reviewed and approved) is in force and tested, as specified below.

## FS-656-P1 Field Coverage

### Purpose

Every field of the bytes a signature covers appears in the review rows, or is excluded with a stated reason.

### Status

Not yet proved — field-coverage island in a follow-up PR.

## FS-656-P2 Row Values

### Purpose

Every review row shows the correct value for its field, not only the correct field name.

### Status

Not yet proved — field-coverage island in a follow-up PR.

## FS-656-P3 Approval Binding

### Purpose

A signature is made only for the request that was reviewed and approved. The approval is bound to the exact request bytes its review was built from, and the signing call checks that binding before any key is opened. It covers #656 property 3.

### State

- `Approval` (core/model) holds the review, the acknowledged checks and `requestDigest`, the SHA-256 of the request body the review was built from. Only `Approval.of` creates one. It exists only in memory: the sign flow holds it in `SignStep.AppConfirming` and passes it to `VaultSignPorts.appSign`. Only its `acknowledged` list is recorded.
- `AppRequest` (core/signer-api) carries the `body` bytes that the signer receives.

### Preconditions

- The approval is made with `Approval.of(review, ticked, requestBody)`, where `review` was built from `requestBody`. `SignFlow.approve` passes the body of the reviewed step's request.
- The sign call receives the `AppPrepared.Ready` that holds the reviewed request.

### Postconditions

- POST-1: `VaultSignPorts.appSign(ready, approval)` signs only when `approval.approves(ready.request.body)`. Otherwise it throws `IllegalArgumentException` before `WalletStore.withKeys` opens any key, so no signature is produced. The sign flow records that refusal under the request's wallet, as it records other refusals before signing.
- POST-2: `approves(b)` holds if and only if `b` is byte for byte the body the approval was made from, up to a SHA-256 collision.

### Invariants

- INV-1: `requestDigest` is computed once, when the approval is made, and never changes.
- INV-2: no signature is made except through `appSign`, which runs the check first (see Traceability).

### Verification Criteria

- `ApprovalTest` shows that an approval signs the exact bytes it was given for and refuses a one-byte change, a longer body and an empty body, and that the digest is SHA-256 (the test vector for `abc`).
- `VaultSignPortsTest.anApprovalSignsNoOtherRequestOfTheSameAccountAndChain` approves one transfer, refuses a second transfer from the same account on the same chain, and still signs the approved one.
- The second test fails on the code before the check existed, which signed the second transfer.

### Verification Method

- Verified by construction and by unit tests, not by Kani. The check is one comparison, in core, at the single place that calls `SignerApp.sign`. No island is involved, so property 3 has no machine-checked proof yet.
- Run the test classes named in Verification Criteria with the unit tests of `:core:model`, `:app` and `:shared`.

### Traceability

| Item | Test | Code |
| :--- | :--- | :--- |
| POST-1 | `anApprovalSignsNoOtherRequestOfTheSameAccountAndChain` | `app/src/main/java/app/lensly/ui/flow/VaultSignPorts.kt` (`appSign`) |
| POST-2, INV-1 | `anApprovalSignsOnlyTheRequestBytesItWasGivenFor`, `theRequestDigestIsTheSha256OfTheRequestBytes` | `core/model/src/main/kotlin/app/airvault/core/model/Approval.kt` |
| The approval is made from the reviewed request | Covered by the sign flow tests | `app/src/main/java/app/lensly/ui/flow/SignFlow.kt` (`approve`) |
| INV-2: the only caller of `SignerApp.sign` | Covered by the test above | `app/src/main/java/app/lensly/ui/flow/VaultSignPorts.kt` (`appSign`) |

### Assumptions

- The sign call receives the same `AppPrepared.Ready` the approval was made from. The sign flow holds both in `SignStep.AppConfirming`, and `appSign` reads `ready.request.body`.
- No code persists or sends an `Approval`. The sign flow records only its `acknowledged` list.
- A chain app's `sign` receives the request unchanged. `AppRequest` is an immutable data class.

### Trusted Base

The [shared trusted base](README.md#trusted-base-shared-by-every-proof) applies. This specification adds two entries of its own:

- SHA-256 as `java.security.MessageDigest` implements it on the JVM and on Android (trusted, not proved);
- `MessageDigest.isEqual`, which compares the two digests.

### Out of Scope

- The request header is not in the digest. The digest covers the body bytes only, as this specification decides. The header holds the signer path, the chain, the kind and the request ID, and each chain app checks them against the body or the review. EVM compares the signing key's address with the review's From row. Algorand requires the header path to equal the body's derivation path and the key to be the transaction's sender. Solana signs with the stored key of the reviewed account. Bitcoin requires exactly one named account on the request's chain. A change to the header alone is therefore not covered by the digest. `VaultSignPortsTest.aRequestForAKeyOutsideTheEvmScopeIsRefusedWhenItIsSigned` shows such a change. Whether the digest should also cover the header is open.
- Property 1 and property 2 (see their sections above).
- The chain apps' own checks, which are unchanged.

### Status

Property 3 is in force: `appSign` refuses any request other than the approved one, before any key is opened, and the tests above check it. Property 1 and property 2 are not yet proved: field-coverage island in a follow-up PR.
