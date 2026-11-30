# Formal Verification

## What Counts as a Proof

A property is proved only when Kani checks the shipped island against the specification, and CI reruns that check. Where CBMC cannot finish a division, Kani checks the island with that function replaced by its specification, and Lean 4 proves that the function meets the specification for every input (FS-658, The Exact Ceilings); CI reruns both. Tests and fuzzing are supporting evidence. They do not prove a property.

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
| #655 | [FS-655: Vault Fail-Closed Wipe](fs-655-vault-fail-closed-wipe.md) | Partly proved: properties 1, 2 and 4 for the decision, with the clock and boot-count rules of the failure delay; property 3 and the order guarded. The unlock stretch takes a token only the failure check makes (type-enforced); no unlock path names a raw stretch outside `unlockSoftKey`, and every password-taking Vault function checks the password first (text-based static guard, a limit of its own). A key-only unlock (biometric) is not covered (see its Out of Scope). |
| #656 | [FS-656: Shown Equals Signed](fs-656-shown-equals-signed.md) | Partly proved: property 3 (the sign-time approval check) and the field-coverage decision of property 1 are proved. Rebuild-from-review tests exist for Algorand, EVM (transactions, messages, typed data), Solana and Bitcoin. Property 2 (row values) is tested, not proved, for EVM transactions, Algorand, Solana and Bitcoin, where the values are read back from the displayed rows by `EvmSignedBytesFromRowTextTest`, `AlgoSignedBytesFromRowTextTest`, `SolanaSignedBytesFromRowTextTest` and `BtcSignedBytesFromRowTextTest`; the other rebuild tests mostly read decoded values, which is property 1 evidence only |
| #659 | [FS-659: Canonical Encodings](fs-659-canonical-encodings.md) | CBOR part proved for every input that JNI can pass: no panic, exactly one item, shortest heads, the decode-then-encode round trip (P2), strict key order, and each refusal naming its rule, by Kani proofs of one step of the walk and the induction stated in FS-659; the Kotlin reader's agreement with the check is tested, not proved |
| #660 | [FS-660: Registry Step Coverage](fs-660-registry-step-coverage.md) | Partly proved: property 1 is proved as at least one step, not exactly one; property 2's island rule is proved; property 3 (no amount counted twice) is tested, not proved; property 4 is proved for the island |
