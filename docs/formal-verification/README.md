# Formal Verification

## The Evidence Ladder

Four rules hold for every FS document, and `scripts/ci/check-fs-claims.sh` checks them. A document whose status below reads LEGACY is not yet in this form.

- **R1. One evidence ladder.** Every claim carries exactly one of 7 words.
  - Done: `COMPILED` (the compiler or the build refuses the opposite). `PROVED` (a tool checks the claim's own sentence, with its bounds, for every input, on the shipped code; every step of the argument is checked by the tool; CI runs it again). `EXECUTED` (a kept check, repeated by CI or the nightly run, runs the real thing on named cases; allowed only for an outside fact, R4, and for "this copy agrees with the shipped code", R3).
  - Not done: `TESTED`. `GUARDED` (a text or pattern check; a text pin is one). `ARGUED` (any step no tool checks: an induction or loop argument in words, "by construction", "holds by the code", a review, a run that was not kept). `ASSUMED` (taken as given; only for an outside fact).
  - A property takes the lowest word among the claims it needs; the order from highest to lowest is the order above. No other status word is used: not "partly proved", "trusted", "reviewed" or "verified".
- **R2. One claims list per FS document.** Each claim is one line of at most 200 characters, with its word and the names of its evidence. Text outside the list explains; it is evidence for nothing. The status table below is made from the lists by `scripts/ci/check-fs-claims.sh`. The script checks every FS document and fails the build on a line without a word, a name that does not exist, or a README row written by hand.
- **R3. A proof covers what the tool ran on.** A proof about a copy (a transcription into another language, a second implementation, a description by hand) is a proof about the copy. "The copy agrees with the shipped code" is its own claim: `GUARDED` with a text pin alone, `EXECUTED` with a kept run of both on the same cases.
- **R4. Outside facts.** A fact about a thing we do not own (a contract, a library, a platform, a standard, a tool) is one numbered line that names the thing and its version or address. It is `EXECUTED` on the real thing (the deployed bytecode, the pinned release, each supported platform level, the standard's published vectors) or `ASSUMED`. A description of the thing written by hand is never evidence. Keep the list short: report what the input says, do not predict what the outside thing will do, and where safety cannot be shown, warn or refuse. A finding against an outside fact is fixed by relying on it less, not by a finer description.

A claim that names its evidence carries the word of that evidence and needs no tag. A claim that is not done and names no evidence (`ARGUED`, `ASSUMED`, or a scope line marked PART or NOT) is marked `[OPEN]` or `[accepted DATE]`, and each accepted line is recorded in [accepted-gaps.md](accepted-gaps.md). Decision (2026-12-10): a claim states only what its evidence checks, with that evidence's word; a claim no tool checks is deleted, so no line stays open.

## Method

The apps stay Kotlin. Where a decision could be moved out of Kotlin, it lives in a small Rust island in `islands/` that Kani checks, and Kotlin calls it through hand-written JNI exports. Each FS claims list says which parts a tool checks and which are tested, guarded, argued or assumed. Verified Rust already ships in Android apps (Signal's hax-verified ratchet), and Kani is bit-precise and complete for loop-free code over every input.

## Shared Outside Facts

- rustc and LLVM [ASSUMED]
- the NDK linker [ASSUMED]
- the JNI functions the exports call [ASSUMED]
- kotlinc [ASSUMED]
- D8/R8 [ASSUMED]
- ART [ASSUMED]
- Kani 0.68 and CBMC 6.11 [ASSUMED]
- the Lean 4.35 kernel [ASSUMED]

## Specifications

| Issue | Specification | Status |
| :--- | :--- | :--- |
| #657 | [FS-657: Key Scope Boundaries](fs-657-key-scope-boundaries.md) | P1 ARGUED; P2 ASSUMED; P3 ASSUMED; P4 ASSUMED. Open lines: 0. Accepted lines: 15. Outside facts: 2. |
| #658 | [FS-658: Fee and Amount Arithmetic](fs-658-fee-and-amount-arithmetic.md) | P1 ASSUMED; P2 GUARDED; P3 none; P4 TESTED. Open lines: 0. Accepted lines: 15. Outside facts: 1. |
| #661 | [FS-661: Pairing and Transport Acceptance](fs-661-pairing-and-transport.md) | P1 ASSUMED; P2 ASSUMED; P3 none; P4 TESTED. Open lines: 0. Accepted lines: 12. Outside facts: 1. |
| #655 | [FS-655: Vault Fail-Closed Wipe](fs-655-vault-fail-closed-wipe.md) | P1 ASSUMED; P2 ASSUMED; P3 ASSUMED; P4 ASSUMED. Open lines: 0. Accepted lines: 21. Outside facts: 3. |
| #656 | [FS-656: Shown Equals Signed](fs-656-shown-equals-signed.md) | P1 ASSUMED; P2 ASSUMED; P3 ASSUMED. Open lines: 0. Accepted lines: 34. Outside facts: 6. |
| #659 | [FS-659: Canonical Encodings](fs-659-canonical-encodings.md) | P1 ASSUMED; P2 ASSUMED; P3 ASSUMED; P4 ASSUMED. Open lines: 0. Accepted lines: 14. Outside facts: 2. |
| #660 | [FS-660: Registry Step Coverage](fs-660-registry-step-coverage.md) | P1 ASSUMED; P2 ASSUMED; P3 ARGUED; P4 GUARDED. Open lines: 0. Accepted lines: 34. Outside facts: 4. |
