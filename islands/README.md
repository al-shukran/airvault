# Islands

The Rust islands behind AirVault's proved decisions. The crate is `airvault-islands` (library `airvault_islands`) and has no
dependencies. What a proof means here, and the specifications, are in
[docs/formal-verification/README.md](../docs/formal-verification/README.md).

| File | What it holds |
| :--- | :--- |
| `src/fee.rs` | The Bitcoin fee warnings of `BtcFeeThresholds.warnings`, and the Kani proofs in `#[cfg(kani)] mod proofs`. |
| `src/transport.rs` | The acceptance rules of a sign request on Lensly and of a signature answering it on Lumio (FS-661), and their Kani proofs. |
| `src/vault.rs` | The vault's wipe decision (FS-655): `before_password`, `after_wrong_try` and `next_failures`, and the Kani proofs in `#[cfg(kani)] mod proofs`. |
| `src/jni.rs` | The JNI exports, one per island function: `btcFeeWarnings`, `acceptRequest`, `acceptResponse`, `beforePassword`, `afterWrongTry` and `nextFailures`. They marshal values and decide nothing. |
| `src/lib.rs` | The crate root. |
| `rust-toolchain.toml` | Pins rustc 1.98.1 and the two Android targets. rustup reads the pin from the working directory, so run cargo here. |

## Build

Run cargo from this directory, so that rustup applies the pin:

```sh
cargo build --release --locked
```

Gradle builds the host library for the JVM unit tests (`cargoHostBuild` in the root `build.gradle.kts`). Each app builds its Android
libraries (`cargoAndroidBuild` and `copyIslandsJniLibs`, from `gradle/islands-android.gradle.kts`) with the NDK clang of its pinned
`ndkVersion`, for `arm64-v8a` and `x86_64`.

## Prove

Kani 0.68.0 checks the proofs. Install it once, then run the proofs from this directory:

```sh
cargo install --locked kani-verifier --version 0.68.0
cargo kani setup
cargo kani
```

Seventeen harnesses run. For the fee decision (`fee.rs`): the bits equal the rules for every input, only the two defined bits are set, no input panics or overflows, a value exactly on a limit never warns, and a higher fee never removes a warning. For the vault's wipe decision (`vault.rs`, FS-655): the answers equal their rules for every input, an unverified fact or the tamper count erases before the password, an erase count erases exactly when the count reaches it, an erase count outside 3 to 20 erases, the n-th wrong try erases and no earlier one does, the count only grows up to its cap, and no input panics or overflows. For the acceptance rules (`transport.rs`, FS-661): a request or a response is accepted exactly when every fact holds, each false fact sets its own bit, and only the defined bits are set. The property that a higher limit never adds a warning (INV-4) is not machine-checked yet (#1811).
Each one reports VERIFIED. `scripts/ci/run-step.sh kani` runs the same commands in CI, when a file under `islands/` changes.

## Rules

- **No island logic in Kotlin.** Kotlin only maps the bits of an island to the values it shows. A new decision goes into an island,
  with a proof, and the Kotlin side calls it.
- **A rule change changes its proof in the same commit.** The spec in `fee.rs` states the rule; the implementation must match it for
  every input.
- **No dependencies.** The crate has no registry dependency, so the proofs cover this code alone and the build needs no network. The
  JNI export is written by hand.
