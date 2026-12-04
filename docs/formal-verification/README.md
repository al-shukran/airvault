# Formal Verification

## The Evidence Ladder

Every claim carries exactly one of 7 words.

- Done: `COMPILED` (the compiler or the build refuses the opposite). `PROVED` (a tool checks the claim's own sentence, with its bounds, for every input, on the shipped code; every step of the argument is checked by the tool; CI runs it again). `EXECUTED` (a kept check, repeated by CI or the nightly run, runs the real thing on named cases; allowed only for an outside fact, R4, and for "this copy agrees with the shipped code", R3).
- Not done: `TESTED`. `GUARDED` (a text or pattern check; a text pin is one). `ARGUED` (any step no tool checks: an induction or loop argument in words, "by construction", "holds by the code", a review, a run that was not kept). `ASSUMED` (taken as given; only for an outside fact).
- A property takes the lowest word among the claims it needs. No other status word is used: not "partly proved", "trusted", "reviewed" or "verified".

## Method

The apps stay Kotlin. Each property's decision lives in a small Rust island in `islands/`, proved with Kani, and Kotlin calls it through hand-written JNI that decides nothing. Verified Rust already ships in Android apps (Signal's hax-verified ratchet), and Kani is bit-precise and complete for loop-free code over every input.

## Trusted Base Shared by Every Proof

A proof holds only if each of these is correct: rustc and LLVM, the NDK linker, the JNI binding and the Kotlin mapping of results (tested, not proved, except where a specification proves them, as FS-660 does for its exports and the mapping of their answers), kotlinc, D8/R8, ART, and the specification itself.

## Specifications

| Issue | Specification | Status |
| :--- | :--- | :--- |
| #657 | [FS-657: Key Scope Boundaries](fs-657-key-scope-boundaries.md) | LEGACY: not yet in the claims format. Its status words do not follow the evidence ladder. |
| #658 | [FS-658: Fee and Amount Arithmetic](fs-658-fee-and-amount-arithmetic.md) | LEGACY: not yet in the claims format. Its status words do not follow the evidence ladder. |
| #661 | [FS-661: Pairing and Transport Acceptance](fs-661-pairing-and-transport.md) | LEGACY: not yet in the claims format. Its status words do not follow the evidence ladder. |
| #655 | [FS-655: Vault Fail-Closed Wipe](fs-655-vault-fail-closed-wipe.md) | LEGACY: not yet in the claims format. Its status words do not follow the evidence ladder. |
| #656 | [FS-656: Shown Equals Signed](fs-656-shown-equals-signed.md) | LEGACY: not yet in the claims format. Its status words do not follow the evidence ladder. |
| #659 | [FS-659: Canonical Encodings](fs-659-canonical-encodings.md) | LEGACY: not yet in the claims format. Its status words do not follow the evidence ladder. |
| #660 | [FS-660: Registry Step Coverage](fs-660-registry-step-coverage.md) | LEGACY: not yet in the claims format. Its status words do not follow the evidence ladder. |
