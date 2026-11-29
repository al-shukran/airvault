# ADR 0001: Rust Islands Proved with Kani, Called through Hand-Written JNI

Status: accepted for the Bitcoin fee warnings (issue #1807, part of #658 and #1805).

## Context

Issue #658 asks for machine-checked proof that fee arithmetic never overflows and that the warnings fire at the right thresholds.
The Kotlin check in `BtcFeeThresholds.warnings` multiplies `Long` values: a fee rate times a size, and a fee times 100. Those products
can wrap (issue #1807): at a rate of 10,000 sat/vB and a size of 922,337,203,685,478 vbytes, a fee of 0 raises a false warning, and a
fee of 92,233,720,368,547,759 sat with one sat paid hides a share warning. Tests cover the cases someone thought of. A proof has to
cover every input.

## Decision

- Each decision that needs a proof lives in a Rust **island** in `islands/` (crate `airvault-islands`). An island is one function with
  plain integer inputs and one integer result.
- The island is proved with **Kani** for every input. The harnesses use `kani::any()` for every input and no `kani::assume`.
- Kotlin calls the island through **hand-written JNI**: one `extern "system"` export in `islands/src/jni.rs`, and one `external fun`
  in `core/islands` (`app.airvault.core.islands.Islands`). The crate has **no dependencies**, so the build needs no registry and no
  network, and nothing outside the crate's own code is in scope for the proof.
- Each app packages the library for its two ABIs with the NDK clang of its pinned NDK (`gradle/islands-android.gradle.kts`). The
  JVM unit tests load a host build of the same crate.
- Kotlin holds no decision of an island. It maps the returned bits to the existing notices and computes the displayed values as before.

## Why

- Signal ships hax-verified Rust on Android, so a verified Rust core called through JNI is an established pattern on this platform.
- Kani is bit-precise: it reasons about each integer operation at its machine width, overflow included. The fee check has no loops, so
  its harnesses cover the whole input space and the result is a proof, not a bounded search.
- Zero dependencies keeps the proof's scope to this crate. A JNI crate would bring its own code and `unsafe` into the trusted base for
  no benefit here: the export only marshals five integers.
- A hand-written export is one function with one signature, which is cheaper to review than generated bindings.

## Residual Trusted Base

The proofs establish the island's rule for its inputs, given that the following are correct:

- rustc and LLVM that compile the island, and the Rust standard library linked into the library;
- the NDK linker (clang and lld) that links the Android libraries;
- the JNI binding: the export's name and signature, and the Kotlin `external` declaration. These are tested, not proved, by
  `BtcFeeThresholdsTest` and `BtcFeeWarningsDifferentialTest`;
- the Kotlin mapping of the returned bits to `BtcWarning` (tested, not proved), and the Kotlin compiler;
- D8, R8 (the keep rule for `Islands` in both apps' ProGuard files), and ART, which loads the library;
- the specification itself: the two rules written out in `islands/src/fee.rs`, which a reviewer reads against the issue.

## Consequences

- Every Bitcoin fee decision that is proved moves into an island. Other chains' fee arithmetic and the decimal display are not in
  this decision and come in follow-up work.
- CI runs the Kani proofs whenever a file under `islands/` changes (`scripts/ci/run-step.sh kani`), and the Gradle steps build the host
  library. Nightly and release builds add the two Android Rust targets.
- Each app builds its library with its own minSdk and NDK. Both apps pin the same NDK version.
