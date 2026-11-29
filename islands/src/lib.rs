//! AirVault's verified islands: decisions that Kani proves (`fee`, `steps` and `vault` for every input, `scope` within the bounds stated
//! in its proofs), reached from Kotlin through hand-written JNI (`jni`). The crate has no dependencies. See islands/README.md.
mod fee;
mod jni;
mod scope;
mod steps;
mod vault;
