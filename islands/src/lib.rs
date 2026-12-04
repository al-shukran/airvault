//! AirVault's verified islands: decisions that Kani proves (`fee`, `solana_fee`, `transport`, `vault`, `delay`, `steps` and `coverage` for
//! every input, `scope` for every scope list of any length, `approval`, `registry`, `batch_sum`, `pairing` and `solana_offchain` within the bounds stated in their proofs, and `cbor` for the canonical
//! check), reached from Kotlin through hand-written JNI (`jni`). The crate has no dependencies. See islands/README.md.
// Loop contracts (`#[kani::loop_invariant]`) sit on expressions, which Kani 0.68 gates behind the first two nightly features; the proofs of
// `coverage` keep their specification in a `#[thread_local]` static. Only `cargo kani`
// sets `cfg(kani)`, so the stable build never sees them.
#![cfg_attr(kani, feature(stmt_expr_attributes, proc_macro_hygiene, thread_local))]
mod approval;
mod batch_sum;
mod cbor;
mod coverage;
mod delay;
mod fee;
mod jni;
mod pairing;
mod registry;
mod scope;
mod solana_fee;
mod solana_offchain;
mod steps;
mod transport;
mod vault;
