//! AirVault's verified islands: decisions that Kani proves (`fee`, `solana_fee`, `transport`, `vault` and `delay` for every input, `scope`,
//! `steps`, `coverage` and `approval` within the bounds stated in their proofs), reached from Kotlin through hand-written JNI (`jni`). The crate
//! has no dependencies. See islands/README.md.
mod approval;
mod coverage;
mod delay;
mod fee;
mod jni;
mod scope;
mod solana_fee;
mod steps;
mod transport;
mod vault;
