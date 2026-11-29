//! AirVault's verified islands: decisions that Kani proves (`fee`, `solana_fee`, `transport` and `vault` for every input, `scope` within
//! the bounds stated in its proofs), reached from Kotlin through hand-written JNI (`jni`). The crate has no dependencies. See islands/README.md.
mod fee;
mod jni;
mod scope;
mod solana_fee;
mod transport;
mod vault;
