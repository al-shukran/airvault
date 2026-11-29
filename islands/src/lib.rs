//! AirVault's verified islands: decisions that Kani proves for every input (`fee`), reached from Kotlin through hand-written
//! JNI (`jni`). The crate has no dependencies. See islands/README.md.
mod fee;
mod jni;
