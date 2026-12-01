# Formal Verification

## What Counts as a Proof

A property is proved only when Kani checks the shipped island against the specification, and CI reruns that check. Where CBMC cannot finish a division, Kani checks the island with that function replaced by its specification, and Lean 4 proves that the function meets the specification for every input (FS-658, The Exact Ceilings); CI reruns both. A Lean proof of Kotlin or Rust code counts only through its pin: the file's last command fails unless the shipped source holds the transcribed code exactly once outside comments, inside the declaration it transcribes (`islands/lean/Pin.lean`, #2328). Tests and fuzzing are supporting evidence. They do not prove a property.

## Method

The apps stay Kotlin. Each property's decision lives in a small Rust island in `islands/`, proved with Kani, and Kotlin calls it through hand-written JNI that decides nothing. Verified Rust already ships in Android apps (Signal's hax-verified ratchet), and Kani is bit-precise and complete for loop-free code over every input.

## Trusted Base Shared by Every Proof

A proof holds only if each of these is correct: rustc and LLVM, the NDK linker, the JNI binding and the Kotlin mapping of results (tested, not proved), kotlinc, D8/R8, ART, and the specification itself.

## Specifications

| Issue | Specification | Status |
| :--- | :--- | :--- |
| #657 | [FS-657: Key Scope Boundaries](fs-657-key-scope-boundaries.md) | Partly proved; property 2 proved; property 1: its rules and their predicates proved at full width, and the composition over apps and sets tested, not proved; property 3 compiled (no key bytes in `KeyAccess`, key holders off the chain classpath), reflection guarded; property 4 guarded by static checks |
| #658 | [FS-658: Fee and Amount Arithmetic](fs-658-fee-and-amount-arithmetic.md) | Bitcoin fee warnings and the exact tenths ceilings (POST-5, POST-6) are proved, and Solana's base fee, priority fee and max fee; the two divisions are proved in Lean 4 and the rest in Kani; property 3 (fee never above amount) is out of scope for every chain; EVM and Algorand arithmetic has no island and is covered by unit tests (see its Status) |
| #661 | [FS-661: Pairing and Transport Acceptance](fs-661-pairing-and-transport.md) | Partly proved |
| #655 | [FS-655: Vault Fail-Closed Wipe](fs-655-vault-fail-closed-wipe.md) | Partly proved: properties 1, 2 and 4 for the decision, with the clock and boot-count rules of the failure delay; property 3 compiled for `:shared`, `core/*`, `chains/*`, `abi`, `:app` and `:lumio` (the vault is its own module, which they cannot reach, and the root `build.gradle.kts` fails the build on an edge that would reach it; `:app` reaches it only through `:vault-gate`, and `:lumio` through `:vault-gate` and `:lumio-gate`, whose Reset only `:lumio` can reach; the vault's Keystore owner and every call that deletes or replaces a vault key are in `:vault` too); the order guarded. The unlock stretch takes a token only the failure check makes (type-enforced); no unlock path names a raw stretch outside `unlockSoftKey`, and every password-taking Vault function checks the password first (text-based static guard, a limit of its own). A key-only unlock (biometric) is not covered (see its Out of Scope). |
| #656 | [FS-656: Shown Equals Signed](fs-656-shown-equals-signed.md) | Partly proved: property 3 (the sign-time approval check) and the field-coverage decision of property 1, with its field numbering, are proved, and the Solana, Bitcoin and Algorand decoded sets are compiled from their signed lists. Property 2 (row values): every chain's signed values are compiled into its signed bytes and rows, and their texts are proved (amounts, hex, strings, the form and bound of dates, Bitcoin scripts, Algorand notes and messages, ABI values, Solana structure and tables), except the integer text and the date field values, which are trusted (JDK). The Solana off-chain signer rule is proved (the Q1 decision). The open parts (#2079; #2106) are listed in FS-656-P2 Known Gaps |
| #659 | [FS-659: Canonical Encodings](fs-659-canonical-encodings.md) | CBOR part proved for every input that JNI can pass: no panic, exactly one item, shortest heads, the decode-then-encode round trip (P2), strict key order, and each refusal naming its rule, by Kani proofs of one step of the walk and the induction stated in FS-659; the Kotlin reader's agreement with the check is tested, not proved |
| #660 | [FS-660: Registry Step Coverage](fs-660-registry-step-coverage.md) | Proved: property 1 is COMPILED (one step per action) and POST-1 PROVED; property 2's island rule is proved for lists of any length and its read marking is COMPILED; property 3 is proved for the island's ledger, and its registry wiring is COMPILED (router ops are appended only by `StepCall.apply`) with the command-to-effect table TRUSTED; property 4 is proved for the island and its unreadable line is COMPILED. |
