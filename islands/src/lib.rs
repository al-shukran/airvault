//! AirVault's verified islands: decisions that Kani proves (`fee`, `solana_fee`, `transport` and `vault` for every input, `scope`, `steps`,
//! `coverage`, `approval` and `registry` within the bounds stated in their proofs, and `cbor` for the canonical check), reached from Kotlin
//! through hand-written JNI (`jni`). The crate has no dependencies. See islands/README.md.
mod approval;
mod cbor;
mod coverage;
mod fee;
mod jni;
mod registry;
mod scope;
mod solana_fee;
mod steps;
mod transport;
mod vault;
