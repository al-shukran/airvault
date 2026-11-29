//! AirVault's verified islands: decisions that Kani proves (`fee` and `vault` for every input, `scope` within the bounds stated in its
//! proofs, and `cbor` for the canonical check), reached from Kotlin through hand-written JNI (`jni`). The crate has no dependencies.
//! See islands/README.md.
mod cbor;
mod fee;
mod jni;
mod scope;
mod vault;
