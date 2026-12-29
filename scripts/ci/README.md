# CI scripts

Thin wrappers over the Gradle commands in `docs/testing/guideline.md`. Workflows call them; you can run the same commands locally,
after one `./gradlew resolveAll` (online) fills the Gradle module cache.

## Gate steps — `run-step.sh <step>`

`.github/workflows/ci.yml` is the gate for pull requests and master, so what a pull request verifies is what master builds after
it lands. It has two gate jobs that run side by side, `checks` (no Gradle) and `tests` (two matrix parts), and `pr-ok`, the single
required check, which passes only when both succeed. Each job runs its steps in this order and stops at its first failure, so the
cheapest checks that catch the most mistakes report first. These are the steps of `checks`:

`pr-ok` is never skipped: a skipped required check counts as passing, so it runs with `if: always()` and passes only when `checks`
and `tests` both succeed. The gate jobs have no `if`, and `ci.yml` does not run on `closed` (`check-workflow-guards.sh` enforces these). A gate still running when its pull request closes runs to its end, and a retarget to
master starts no run, so push a commit to start the gate.

0. The scope decision (`scope.py`, below): what the change needs. Every later step reads it.
1. DCO (`scripts/dco_check.py`, pull requests only).
2. `guards`, then `selftest`: no Gradle. Then `lean`.
3. `kani` (`islands-needed.sh` decides): only when a file under `islands/` changed, except Lean files (`islands/lean/`) and `.md`
   files, which skip it, or when `scripts/ci/run-step.sh` (the step itself) changed. It installs Kani on a cache miss and proves the
   islands' decisions, every harness except the slow ones in `islands/kani-nightly.txt` and `islands/kani-heavy.txt`, four at a time
   (`KANI_GATE_JOBS`). It needs no Gradle. The step must end within 10 minutes: it fails when the proofs alone take over 9
   (`KANI_GATE_BUDGET_SECONDS`), and the `ci.yml` step times out after 15. It prints the peak memory of the call and the least free memory of the runner.
4. The secrets scan (gitleaks over the commits of the event) and dependency review (pull requests only, once
   `DEPENDENCY_GRAPH_ENABLED=true`).
5. The dependency cache, and `resolve` on a miss.
6. `tests`, after its own scope decision: `manifest` in part 2, `compile`, `unit` or `selected` for its part, `fuzz` in part 1.

`tests` is a matrix of two parts that run side by side. Each part compiles the Gradle modules and runs its half of the test classes:
`-PtestPart=1|2` (root `build.gradle.kts`) excludes the class files of the other part. A class's part is the parity of the hash of its
class-file path, so a nested class stays with its outer class and every class is in exactly one part. `run-step.sh` passes the
property from `CI_TEST_PART`, which `ci.yml` sets from the matrix. A local or nightly run has no property and runs every test. Each
part uploads its JUnit results as `junit-1` or `junit-2`.

## What a Pull Request Runs

A pull request runs only the checks whose inputs it changes. Whoever touches a file answers for that file; nothing else is checked
again on the pull request. A push to master runs everything, and so does nightly. `scope.py --base <sha>` reads the changed files
once (`git diff base...HEAD`) and writes the answers that the later steps of `pr-ok` read; a skipped check is a skipped step, and
`pr-ok` itself always runs.

| The change | What runs |
|---|---|
| Markdown, `docs/`, changelog fragments | DCO, the secrets scan, the mnemonic guard (and the FS-claims guard for an FS document). No build, test, Lean or Kani |
| A Kotlin or Java source of a module | The guards that read sources; the Lean files that pin or scan it; one Gradle call (`selected`) that compiles the module and the modules that depend on it, and runs the test classes that name one of the file's declarations, also through test helpers and fixtures |
| A test class | That class |
| A file that a test reads by path (a literal such as `src/main/...` or `../<module>/...`) | Also that test, or the tests that use the helper or fixture that reads it |
| A Kotlin or Java source of a shipped source set | Also each test that scans the tree from the repository root (`File("..")` or `airvault.repoRoot`) |
| A test resource | The test classes of the module that name the file; all tests of the module when none does |
| A module build file, a resource value, an asset | All tests of that module, and the compile of the modules that depend on it; a build file or a manifest also runs `manifest` |
| A drawable, font or icon | The compile only |
| `islands/src/<module>.rs` | Kani for the gate harnesses of that module and of the modules that use it (`crate::<module>`), without `cargo kani list`: `kani-gate.sh source` checks that the proofs in those files are the ones `islands/kani-gate.txt` names. The Lean files that pin the file, and the unit tests that name the Kotlin bindings of `:core:islands` |
| Another file of `islands/` (the manifest, a harness list), `kani-gate.sh`, `islands-needed.sh` | Kani for every gate harness, with `cargo kani list` and `kani-gate.sh check` |
| `islands/lean/<file>.lean` | That file and the Lean files that read it |
| `scripts/`, `.github/` | Every guard and the guard self-test |
| `gradle/`, `gradlew`, `gradle.properties`, a root build or settings file, `licenses/` | Every Gradle step |
| `ci.yml`, `run-step.sh`, `scope.py` (the gate itself), no base, a failed diff, an empty list | Everything |

The pixel tests, androidTest, the benchmarks and the release source sets are nightly's. The selection reaches `run-step.sh` in
`CI_GUARDS`, `CI_LEAN_FILES`, `CI_KANI_MODULES`, `CI_GRADLE_ARGS` and `CI_FUZZ_TESTS`; without them each step checks everything,
which is what a local run does. The first log line of the "Decide what the change needs" step says what was selected and why.
`selftest-guards.sh` holds the cases, on a fixture tree.

| Step | Runs | Where |
|---|---|---|
| `resolve` | `./gradlew resolveAll`, the only online step; retried when a repository is unreachable | `ci.yml` and nightly `build` and `screenshots`, on a dependency-cache miss |
| `guards`, `selftest`, `static` | `static` runs both. `guards`: `bash -n` on every script, `check-test-network.sh`, `check-mnemonics.sh`, `check-cleartext-sources.sh`, `check-brotli.sh`, `check-java-sources.sh`, `check-release-log-identifiers.sh`, `check-address-short.sh`, `check-vault-entry-callers.sh`, `check-unlock-stretch.sh`, `check-key-access-callers.sh`, `check-chains-dependencies.sh`, `check-owasp-suppressions.sh`, `check-compose-test-rule.sh`, `check-dependency-verification.sh`, the `shasum` check of `app/src/main/cpp/brotli/UPSTREAM.sha256`, `check-workflow-guards.sh`, `selftest-guards.sh` | `ci.yml` |
| `kani` | `cargo kani list` names the harnesses of `islands/`, and `kani-gate.sh check` fails unless they are exactly the names that `islands/kani-gate.txt` commits with their class; `cargo kani --exact --output-format=terse -j $KANI_GATE_JOBS` (4 harnesses at once, one per CPU of the runner; none peaks above 3.1 GB, #2579) runs every one except the names in `islands/kani-nightly.txt` and `islands/kani-heavy.txt`. `kani-nightly` runs only the names in `islands/kani-nightly.txt`, one at a time (`KANI_NIGHTLY_JOBS`; several at once starved the runner of memory, #2037); `kani-heavy` runs only the names in `islands/kani-heavy.txt`, one at a time, by hand (no workflow runs it); nightly `kani` runs `kani` and then `kani-nightly`. Installs Kani 0.68.0 with `cargo install --locked kani-verifier` when `cargo-kani` is missing, then runs `cargo kani setup --use-local-bundle` on the release bundle, whose SHA-256 is checked first (`KANI_BUNDLE_SHA256` in `run-step.sh`, #1943); `ci.yml` caches `~/.kani` and the cargo-kani binaries by version. Runs only when `islands-needed.sh` finds a changed file under `islands/` other than Lean (`islands/lean/`) or `.md`, or a change to `run-step.sh`, `islands-needed.sh` or `ci.yml`; the call runs under GNU `/usr/bin/time -v` when it exists, and prints `Maximum resident set size`, the peak of its largest single process, then `kani-gate.sh low` prints the least free memory of the whole runner during the call (`MemAvailable`, read every 2 s by `kani-gate.sh watch`; warning below 2 GB), and `kani-gate.sh budget` fails the step when the call took longer than `KANI_GATE_BUDGET_SECONDS` (540 s): move the slowest harnesses to `islands/kani-nightly.txt` then; `ci.yml` gives the step `timeout-minutes: 15` so a hung run fails there | `ci.yml`; `kani` and `kani-nightly` in nightly `kani` |
| `lean` | `lean` on each file of `islands/lean/`, from `islands/`: the Lean 4 proofs that the FS-658 Kani proofs build on. Downloads the Lean 4.35.0 Linux release and checks its SHA-256 first (`LEAN_BUNDLE_SHA256` in `run-step.sh`). The files run side by side, one per CPU. A pull request checks only the files `scope.py` selects. `ci.yml` saves it under `~/.cache/lean-4.35.0` by version, nightly `kani` only restores it, and a hit skips the download | `ci.yml`; nightly `kani` |
| `manifest` | merged manifests (no INTERNET or ACCESS_NETWORK_STATE in `:app`, Lumio's allow-list), no OkHttp on `:app`'s release classpath | `ci.yml` |
| `compile` | the main and unit-test code of `:app`, `:lumio`, `:shared`, `:vault`, `:vault-gate` and every pure JVM module with a `src/test` set | `ci.yml` |
| `unit` | every unit test with `--fail-fast` (it fails first when `app`, `lumio`, `shared`, `vault` or `vault-gate` has no `src/test` folder with a `*Test.kt` file, which Gradle would pass as NO-SOURCE), except the pixel tests of `:app` and `:lumio` (`-PskipScreenshotTests` leaves out `*ScreenshotTest`) and the fuzz targets | `ci.yml`; nightly `build` on the schedule |
| `selected` | one Gradle call with the compile tasks and the test classes that `scope.py` selected for a pull request (`CI_GRADLE_ARGS`); `selected-tests.init.gradle` lets a selected class that holds no test pass | `ci.yml`, pull requests |
| `fuzz` | the Jazzer seed replays, `app.lensly.fuzz.*`, with `-PfuzzLane` in their own JVM; on a pull request only the targets that name the changed code | `ci.yml` |
| `lint` | `lintDebug` of the main sources of `:app`, `:lumio`, `:shared`, `:vault`, `:vault-gate` and `:lumio-gate`; a lint error fails it | nightly `build` |
| `apk` | the Lumio debug APK, `:lumio:assembleDebug` | nightly `build` |
| `android-tests` | androidTest and benchmark compile of `:app` and `:lumio` | nightly `build` |

`islands/kani-heavy.txt` holds the Kani harnesses whose peak memory (13.7 to 14.9 GB each) is too close to the 16 GB GitHub runner's limit: the runner died on them even one at a time. No workflow runs them. `scripts/ci/run-step.sh kani-heavy` runs them by hand, one at a time, on a machine with 32 GB or more. Each passed on a 64 GB laptop on 2026-12-03; #2037 tracks reshaping them to fit the runner.

Every Gradle call runs with `--offline`, except `resolve`, and none runs with `--continue`. A missing artifact then fails by name.
The fix is in the build's `resolveAll` wiring (`build.gradle.kts`), not a rerun of the job.

New tests need no CI change: `unit` runs the whole test task of each module, `scope.py` finds test classes by their sources, and a new pure JVM module under `core`, `chains`,
`abi` or `tools` is found by its `src/test` directory.

## Load

Per pull request push: three gate jobs (`checks`, and the two `tests` parts) and the `pr-ok` job, which takes seconds, plus the `CLA`
status job. A newer push to the same pull request, or closing it, cancels the running gate. With five open pull requests that is at most
20 jobs, the account's ceiling of 20 concurrent jobs. A master push adds the `ci` run, then nightly `build` and `screenshots` side by side, CodeQL one language at a time,
and the dependency-graph submission: about four jobs at once.

Master pushes do not queue behind each other: each push has its own concurrency group, so a push starts when it arrives, and a newer push does not cancel it. Two master gates can therefore run beside the pull requests' gates, so keep the open pull requests at five or fewer, under the account's 20-job ceiling.

Runs that never start a job:

- A branch push runs no workflow except on master. A pull request branch runs through `pull_request` only.
- A comment starts `comment-run`, `codeql-command` and `CLA`, and each skips its job unless the comment is its command (for `CLA`,
  the signing sentence on a pull request).
- `master-red` starts only for `ci` runs on master.
- A scheduled `nightly` or `codeql` run on a master that the last successful run already checked skips its checks (`changes`),
  except the OWASP scan in nightly `full`.

## Dependencies and the build cache

- `deps-v3-<os>-<hash>` restores the directories in `DEPS_CACHE_PATHS` (`ci.yml`): `modules-2`, the wrapper distributions,
  and the generated directories the configuration cache names as inputs (`dependencies-accessors`, `transforms`, `kotlin-dsl`,
  `scripts`, `generated-gradle-jars`, `jars-9`). The hash covers the version catalog, `verification-metadata.xml`, the wrapper
  properties, every `*.gradle.kts`, `settings.gradle.kts` and `gradle.properties`. A miss resolves online and saves the key at the
  end of a green job, so a pull request that changes the dependency files saves its own key, which `cache-cleanup.yml` deletes when
  the pull request closes.
- `bc-master-p<part>-<run id>` entries (one per test part) hold `~/.gradle/caches/build-cache-1`. Only a push to master saves them, even
  when a step fails. A pull request and a push restore the newest entry of their own part (`bc-master-p<part>-`, then `bc-master-`), and
  a pull request saves nothing. The scheduled `prune-build-cache` job of `nightly.yml` keeps the newest entry of each part and deletes
  the rest, the only build-cache pruning job with `actions: write`. A master push saves only the entries its run
  read or stored (`prune-build-cache.sh`: every entry gets an access time of 1970 after the restore, and the entries not read since
  are deleted before the save). Unpruned, an entry grew to 2.3 GB in two days (#1115).
- GitHub evicts least recently used entries over 10 GB per repository. After an eviction the next run compiles cold, which is
  slower but correct.
- Nightly saves no build cache: its setup-gradle steps run with `cache-disabled` or `cache-read-only`. Its `build` job restores the
  dependency cache under the key master saved (#770) and saves it only on a miss. `record-goldens` runs setup-gradle with
  `cache-disabled` and restores only the dependency cache. On a push, nightly `build` and `screenshots` also restore the newest `bc-master-` entry read-only; `build` does not on the schedule, where its unit tests must really run. `screenshots` runs `--rerun` on its two test tasks: the Roborazzi plugin declares the screenshot directories as outputs of those tasks, so a cache hit would restore PNGs instead of recording them.
- The configuration cache is never saved or restored. It records the JDK home path of the runner that stored it, and runner images
  install the same Temurin build under different directories (`21.0.13-9` and `21.0.13-9.0.LTS`), so a restored entry failed
  `:shared:compileDebugKotlin` with "JDK home directory does not exist". Each run configures from scratch.
- `lintAnalyze*` tasks are cacheable (root `build.gradle.kts`). AGP leaves them uncacheable by default.
- `setup-gradle` runs with `cache-disabled: true`: its own cache cleanup purged plugin marker POMs, which made later runs fail with
  "plugin not found".

## Manifest guard — `check-manifest.sh`

Builds the merged debug and release manifests of `:app` and `:lumio` (offline), then checks them. `:app` (Lensly) must declare no
`INTERNET` and no `ACCESS_NETWORK_STATE`. `:lumio` may request only the permissions on its allow-list, in debug and in release (#3889). `android:allowBackup`
must be `"false"` in the debug manifests and Lumio's release manifest. The release manifests must export only the components on the allow-list in `exported-components.txt` (#4326).
`selftest-guards.sh` runs a copy against stub manifests. The `manifest` step also checks the release manifest of `:app` for `INTERNET` and `ACCESS_NETWORK_STATE`, and the release runtime
classpath for OkHttp. Cleartext HTTP is checked in the sources by `check-cleartext-sources.sh`, which parses every XML file under any
module's `src/` outside `src/debug/` (so quotes, spacing, case and `shared/` resources cannot hide `cleartextTrafficPermitted` or
`usesCleartextTraffic` set to true). It runs in the `static` step, with no Gradle.

## Java source guard — `check-java-sources.sh`

Runs in the `static` step, with no Gradle. Kotlin compiles `internal` to public bytecode, so Java source in any module could call the
declarations FS-660's compile-time claims keep to their own module (#2329). The check fails for every `.java` file (any case of the
extension, in any directory except `.git/` and `.claude/worktrees/`; git-ignored build output is skipped) that `java-sources.sha256` does not list with its exact
SHA-256, and for a listed file that is missing. It rejects symlinks. The list holds the vendored Brotli decoder (`shared/src/main/java/org/brotli/dec`); a change
to one of its files updates the line with `shasum -a 256 <file>`.

## Compose test rule guard — `check-compose-test-rule.sh`

Runs in the `static` step, with no Gradle. It fails when a unit test (any `src/test*` source set, outside `design/`) imports
`createComposeRule`, `createAndroidComposeRule` or another rule builder, or everything, from
`androidx.compose.ui.test.junit4`. That v1 rule resumes effects on an unconfined dispatcher, so a test can fail at random with
`CalledFromWrongThreadException`. Use `androidx.compose.ui.test.junit4.v2`. Instrumented tests are not scanned.

## Dependency-verification guard — `check-dependency-verification.sh`

Runs in the `static` step, with no Gradle. It reads each line of every tracked text file outside `docs/` and Markdown, and fails on a
line that holds one of these:

- `dependency-verification`, or a `-F` that starts a word, then `off` or `lenient`, with nothing between but spaces, `=` and at most
  one quote on each side of them;
- the property `dependency.verification` of `org.gradle`, then `=`, `:` or a space (spaces may surround it), then `off` or `lenient`;
- `disableDependencyVerification`, or `DependencyVerificationMode.OFF` or `.LENIENT`.

`off` and `lenient` match in any letter case and must end there, so `official` passes. Nothing else is matched.

## Guard self-test — `selftest-guards.sh`

Runs in the `static` step. It feeds `check-cleartext-sources.sh` and `check-workflow-guards.sh` broken copies (single quotes, upper case,
a shared resource, a bare `author_association`, a commented-out or late release refusal, an extra step in a sign job, a sign job without the signing-script pin step or with a weakened one, a changed or missing signing-certificate digest pin or a publish step that no longer compares the certificate with the pin, a quoted `gr""adlew`, a command added to `sign-release.sh`, an `if` on `pr-ok` or on a gate job, a `pr-ok` step that passes any result but success, a second `pr-ok` step, a `tests` matrix other than parts 1 and 2, a `closed` pull request type, a push group that another push shares, a screenshots job that needs build) and expects each to fail, it checks that `require_unit_tests` in `run-step.sh` fails for a module whose only `*Test.kt` is under `src/test/resources`. It runs the pin step of `release.yml` with the signing script's hash (passes), another hash, an empty and a missing variable (each fails). For #3826 and #3827 it expects the guard to reject a `release.yml` without the `ANDROID_BUILD_TOOLS_VERSION` pin or with another env key, a `publish` build-tools step that takes the newest version or goes on without the pinned one, a build without `install-ndk.sh` before Gradle, an `install-ndk.sh` whose NDK version is not the apps' `ndkVersion`, a `release.yml` job that can write (the default token permissions included) and does not run only after `approve_publish`, or runs with an `if` or an environment, an `approve_publish` with another environment, permission, `if` or step, a `publish` whose last step is not the unchanged check of the published release, a `publish` step other than the build-tools step that sets `BUILD_TOOLS`, a `rebuild` without `install-ndk.sh`, and a job with `contents: write` in a `workflow_dispatch` workflow that is not limited to master. It runs `sign-release.sh` against a fake SDK: it signs with the pinned build-tools while a newer version whose tools fail is installed, fails naming a pinned version the SDK lacks, and fails for a pin that is not one version. It runs `release.yml`'s publish verification step against stub build tools and `scripts/ci/check-release-cert.sh` against real build-tools 37.0.0 apksigner outputs for the published Lensly and Lumio certificates, a throwaway key, a rotated APK, a two-signer APK and a rotated APK whose crafted DN injects the pinned digest line the old text parser accepted, plus synthetic v3.2-scheme, two-signer-count and extra-PEM-block outputs (stored gzip-compressed under `scripts/ci/fixtures/release-certs/` so the secret scan does not flag their public key digest lines, then decoded into the temp work tree): the published certificates pass and record `CERT_SHA256`; the other single certificate, rotation, multiple signers, near-miss pins (last and first hex character changed, 63-character truncation, a changed middle character, an extra character) and an empty pin fail, and each negative fixture must be rejected with its own expected check's message. It runs `install-ndk.sh` on a small fake archive: the real script refuses it (another SHA-256), a copy that records its hash installs it, and that copy refuses an archive of another revision and replaces an NDK already installed at that path. It runs `check-published-release.sh` against a stub `gh`: an immutable release with exactly the verified files passes; a mutable release, a changed digest, an extra or a missing asset fail and delete the release; a draft, an asset with no digest or an unreadable release fail without deleting it. It runs `check-release-dex-log.sh` on small fixture APKs with a stub `dexdump`: each of the seven `Log` write methods fails and names its caller, and so does every input the script cannot check. It also expects the guard to reject a `codeql-command.yml` whose gate admits another association, a `codeql-command.yml` or `comment-run.yml` whose repository-permission case is wider, gone or no longer refuses, and a `release.yml` without the Log-call check of the built APK; `check-release-dex-log.sh` must read a dump whose strings are not UTF-8 under a UTF-8 locale; and `check-dependency-verification.sh` must fail on its cases of the flag, the property and the build-file call, and pass on `strict`, `official` and a document. Its own pin of the secrets scan step in `ci.yml` (`scan_guard`) must accept the real step and reject a step that honors inline `gitleaks:allow` comments, passes no base-commit ignore list, copies the checkout's `.gitleaksignore` or scans the checkout. Add a case here with every change to a guard.

**Changing `scripts/ci/sign-release.sh` (#3651).** Each sign job of `release.yml` runs the step "Check the signing script against the release pin" before it downloads the APK or reads a keystore secret. The step fails the job unless the SHA-256 of the checked-out script equals `SIGN_SCRIPT_SHA256`, a variable of the `release` environment; an empty or missing variable fails it too. A pull request cannot change that variable, so a script change merged to master signs nothing until a maintainer sets it. The static guard requires this step, unchanged, in every sign job. The static guard (check h) also requires the script's SHA-256 to be accepted on the base branch: the `SIGN_SCRIPT_SHA256` line or a hash on the `SIGN_SCRIPT_ACCEPTED` line of `check-workflow-guards.sh`. A change takes two pull requests. First, add the new hash (`shasum -a 256 scripts/ci/sign-release.sh`) to `SIGN_SCRIPT_ACCEPTED`, with the script unchanged, and merge it. Second, change the script and set `SIGN_SCRIPT_SHA256` to the new hash; the hash is already accepted on master, so the check passes. A pull request that changes the script and its pin together fails, because its hash is not yet accepted on the base. Both pull requests request the code-owner review that CODEOWNERS names; branch protection does not require that review. After the second one merges and before the next release tag, a maintainer reviews the script on master and sets the variable to its hash: `gh variable set SIGN_SCRIPT_SHA256 --env release --body <hash>`. Until then every release fails at the pin step.

**Pinned NDK and build-tools (#3826).** `install-ndk.sh` runs in the `build` and `rebuild` jobs of `release.yml` before Gradle. It downloads the NDK archive it records from `dl.google.com`, fails unless the archive has the recorded SHA-256 and holds one NDK of the recorded revision, and replaces the runner image's copy under `$ANDROID_HOME/ndk/<version>` (the runner image makes the SDK writable). `check-workflow-guards.sh` fails when its `NDK_VERSION` differs from `ndkVersion` in `app/build.gradle.kts` or `lumio/build.gradle.kts`, so `scope.py` selects that guard for those two files too. The build-tools version of the release is the one `env` key of `release.yml`, `ANDROID_BUILD_TOOLS_VERSION`; the guard runs the `publish` step "Use the pinned Android build-tools" against a fake SDK with that version and a newer one (it must take the pinned one) and against one without it (it must fail and name it). The nightly `reproducible` job runs `install-ndk.sh` before `check-reproducible-build.sh` (#3837), and the guard fails a job that runs the check without that install first or with the install after it.

## Release classpath guard — `check-release-classpath.sh`

Runs in the nightly workflow after `:app:assembleRelease`. It fails when Netty or Vert.x (web3j 6 declares both) is on the release
runtime classpath of `:app`. `shared/build.gradle.kts` excludes them from web3j.

## Release DEX Log calls — `check-release-dex-log.sh <apk>...`

Runs in nightly `full`, after the release builds of both apps, and in the `build` and `rebuild` jobs of `release.yml` on the APK each
built, before anything signs it (`check-workflow-guards.sh` requires that step). `app/proguard-rules.pro` and `lumio/proguard-rules.pro` have R8 remove
`android.util.Log`'s `v`, `d`, `i`, `w`, `e`, `wtf` and `println`; the script reads every `classes*.dex` of each APK with `dexdump -d`
and fails on an invoke of one of them that is left, naming the calling class and method as the DEX names them (the `mapping.txt` of
the same build maps them back). It fails closed on a missing APK, an APK with no `classes*.dex`, a `dexdump` that is missing or fails,
and a DEX of which no class is dumped. `dexdump` is `$DEXDUMP`, else the one of the newest build-tools under `$ANDROID_HOME`.

It looks for `android.util.Log` only: `System.out`, `System.err`, `printStackTrace`, `java.util.logging` and native code can still write
to logcat.

## Mnemonic guard — `check-mnemonics.sh`

Runs in the `static` step of `ci.yml`, with no Gradle and no build. It fails when a tracked text file holds 12 or more consecutive
English BIP39 words, including words split across lines by a Kotlin string concatenation (`" +` and `"`). A run passes only when it
equals a line of `mnemonic-allowlist.txt`, which holds the standard published vectors of `shared/src/test/resources/vectors/bip39`.
The vendored wordlist `bip39-english.txt` is the official English list (SHA-256 `2f5eed53…dbda`) and is not scanned. The report names
the file and line only, never the words, because CI logs of this repository are public.

Tests use the published vectors, or the words of the test's own wallet. A new vector goes in the allowlist with its source, and
nothing else is allowed.

```bash
scripts/ci/check-mnemonics.sh   # prints the count of files checked, or each file:line hit and exits 1
```

## Vault entry callers — `check-vault-entry-callers.sh`

Runs in the `static` step, with no Gradle. It fails when a shipped source file calls a vault entry point or uses the failure store, and the
file is not listed in `scripts/ci/vault-entry-callers.txt`. The entry points are `Vault.wipe`, `unlock`, `unlockWithVaultKey`, `verify`,
`setFailureLimits` and `finishPendingWipe`, called on a receiver whose name ends in `vault`. In a file that names the `Vault` type, the
names only `Vault` declares (`unlockWithVaultKey`, `setFailureLimits`, `finishPendingWipe`) are called on any receiver, and `wipe`,
`unlock` and `verify` are called on a receiver declared as a `Vault` in that file. The failure store is its constructor, `recordKeyFile`,
`recordFailure`, `recordSuccess`, `recordLimits` and `FailureStore.forget`. Each listed file needs a one-line reason. Every source set
counts except the test sets. A listed file also fails when it declares an exported component of an `AndroidManifest`, or lies under a QR,
UR or network package that the list's header names. An exported component's file must not name a class declared in a listed file. A
reviewed exception to that last rule goes in `scripts/ci/vault-entry-exemptions.txt`, and the guard refuses any path outside a debug source
set there. The one exemption today is `DebugDemoActivity.kt`: it is debug only, exported behind `android.permission.DUMP` and refusing any launch without the one-time ticket that the shell writes to Lumio's private storage with `run-as`, and starts
`DebugDemoSeed.kt`, which is a listed caller. The guard checks the callers only. FS-655 (`docs/formal-verification/fs-655-vault-fail-closed-wipe.md`)
states why the callers matter, and a new caller needs a review under it before it is listed.

## Unlock stretch — `check-unlock-stretch.sh`

Runs in the `static` step, with no Gradle. It reads the tokens of `vault/src/main/java/app/lensly/core/vault/Vault.kt` (or the file it is
given), and checks five rules. (a) A name that reaches a password stretch (`deriveSoftKey`, `deriveStoredKey`,
`calibrateKdf`, `KdfCalibration`, `argon2*`, the PBKDF2 and scrypt names, and reflection) is named only inside a Vault function on its
allowed list, each with a reason; `unlockSoftKey` names only `deriveSoftKey`. (b) Every `unlockSoftKey` takes `FailureChecked` or
`FailureCheck.Refused` first. (c) `FailureChecked` is built by one factory, `count`, which only `checkFailureStateLocked` calls. (d) The
declarations reached from `checkPasswordLocked`, by any name they contain, stop at `unlockSoftKey` and reach no allowed non-unlock
function. (e) `OpenGate.KeyOnly`, the gate of a session opened from a vault key with no password, is constructed exactly once, inside
`unlockWithVaultKey`, and no string template names it.

It is a text check, not a type check. Declarations are found from their keywords at any indentation, annotated or not, and bodies from
their braces. Comments and plain string text are ignored; the code inside a string template (`${...}`) is read. It cannot see a stretch
under a name it does not list, such as a new KDF primitive or one defined in another file. The type token is the primary guarantee; this
guard checks the names a type cannot see. FS-655 (`docs/formal-verification/fs-655-vault-fail-closed-wipe.md`) states what it establishes.
## Key access callers — `check-key-access-callers.sh`

Runs in the `static` step, with no Gradle. It fails when a file that ships reaches a raw key, an unscoped `KeyAccess`, reflects on
its classes, or, under `chains/`, `core/` or `abi/`, uses a signing primitive, and the file is not listed in `scripts/ci/key-access-callers.txt` with a one-line reason. The rules are
named in the script's header and in the failure message: `raw-key` (`withPrivateKey`), `keyaccess-supertype` (a class, object or
interface with `KeyAccess` as a supertype, in Kotlin or Java, with generics or a full name), `keyaccess-return`, `keyaccess-new`,
`holder-construct` (`WalletKeyAccess`, `SingleKeyAccess`, `StoredKeyAccess`), `alias` (an import alias or typealias of those, and of
signing types under `chains/`), `chain-primitive` (`ECKeyPair`, `Bip32ECKeyPair`, the bouncycastle signers, every `Sign.sign*` and
`Crypto.sign*`), `chain-secp256k1`, `chain-library` and `reflection` (`java.lang.reflect`, `Class.forName`, `getDeclared*`,
`getMethod`/`getField` and their plurals, `setAccessible`, `kotlin.reflect.full`, `KClass.members`; the one allowlisted use is the vendored
Brotli `Dictionary.java`). Before matching, the text is decoded and comments are blanked. The whitespace
around each `.` is removed, so a split member chain still matches.

Every `.kt` and `.java` file is scanned, case-insensitively, except files under a test source set (`test`, `androidTest`,
`testFixtures` and their `Debug`, `Release` and `Benchmark` variants). A build or dot directory is skipped only outside a `src`
directory. A symbolic link is refused.

Known limits: an allowlisted file is exempt as a whole, so a new use inside it passes, and its review is the control. A reflective
lookup built from a computed name is not matched. A raw key read through an accessor other than `withPrivateKey` (for example
`HdWallet.privateKey`, outside `chains/`) is not matched. The signing-primitive and library rules apply under `chains/`, `core/` and `abi/` only: `shared/`,
`app/` and `lumio/` are the core's modules, and `check-chains-dependencies.sh` keeps a chain module from reaching them. The guard is not
a proof. FS-657 property 3 also rests on `check-chains-dependencies.sh`, which keeps a chain module from reaching the key holders. The
`selftest-guards.sh` fixtures show that
each rule is needed: `KEY_ACCESS_GUARD_SKIP_RULE` is read only there, to clear one rule and check that its fixture passes.

## Chain dependencies — `check-chains-dependencies.sh`

Runs in the `static` step, with no Gradle. It reads every `build.gradle.kts` and fails when a chain module (`chains/**`) declares a
dependency that `scripts/ci/chains-dependencies.txt` does not list with a reason, uses a literal `group:name:version` coordinate, or
has a dependency form the guard cannot read. A chain module's project dependencies, and everything they reach through the project
graph, must lie under `chains/`, `core/` or `abi/`. A `testFixtures(...)` dependency must not sit in `api`, `implementation`,
`compileOnly` or `runtimeOnly` of any module, since test-only classes must not reach the main or release classpath.

Known limits: a version-catalog entry is checked by name, so a catalog change that points an existing name at another artifact passes,
and reviewing `gradle/libs.versions.toml` covers that. A `project(...)` built at run time is not read. Adding a chain dependency is a
review (FS-657 property 3), and its line in the list carries the reason.

## Touches-Lensly label — `check-touches-lensly.py`

The `checks` job of a pull request runs the step "Touches-Lensly label" on every pull request, whatever the change selects. The step fails when a changed file is code that ships in Lensly (under `app/`, `shared/`, `vault/`, `vault-gate/`, `abi/`, `core/<module>/` and `chains/<chain>/common/` or `chains/<chain>/signer/`: their `src/` and the module's `build.gradle.kts`; under `islands/`: `src/` and the Cargo files) and the pull request lacks the label `touches-lensly`. Test source sets, `chains/<chain>/wallet/`, `lumio/`, `lumio-gate/` and `chains/_template/` are free. A rename or delete out of a protected path counts. The labels are read through the API with the job's `pull-requests: read` permission, so adding the label and re-running the failed job passes. An unreadable diff or unreadable labels fail the step. A push or a scheduled run skips it. Its cases are in `selftest-guards.sh`.

## Extended kinds — `run-extended.sh <kind>`

`instrumented`, `e2e`, `screenshot-testing`, `perf`, `security`, `fuzz`. Layers that have not landed yet print "not configured yet"
and exit 0 locally; set `CI=true` to make that case fail.

Where each kind runs (`comment-run.yml`): `screenshot-testing`, `security` and `fuzz` on `ubuntu-latest`; `instrumented` and `e2e`
on an emulator; `perf` on the self-hosted reference device (`[self-hosted, android-ref]`), because the 10% benchmark gate only
judges that phone. `/run-perf` runs only on a merged pull request, from its merge commit on master (#3647).

```bash
scripts/ci/run-extended.sh security   # lintDebug + both dependencyCheckAnalyze, then check-manifest.sh
CI=true scripts/ci/run-extended.sh e2e
```

`security` is the on-demand trigger for guideline 2.7's "Lint (security) and OWASP" row: `:app:lintDebug`, `:app:dependencyCheckAnalyze` and `:lumio:dependencyCheckAnalyze` in one Gradle call (`--continue --no-parallel`,
so one failing scan does not hide the other), then `check-manifest.sh`, which runs only when Gradle passes. Expect 10 to 15
minutes, mostly the OWASP scan. `NVD_API_KEY` is optional: without it the NVD API is rate-limited, so the scan is slower but still runs.

`fuzz` is real fuzzing, not a replay: it calls `fuzz-nightly.sh --seconds 60`, so each of the five targets fuzzes for 60 seconds.
`perf` runs the microbenchmarks on the reference device and applies the gate when `BENCHMARK_RESULT` names the result file.

## CodeQL — `/run-codeql`

`/run-codeql` as the whole text of a pull request comment runs a full CodeQL analysis of the pull request head with its three
languages (`actions`, `javascript-typescript`, `python`), one at a time in that order on one runner, and reports as
the check `codeql / on demand`. The first language whose scan breaks stops the run. `java-kotlin` is not in the run: CodeQL rejects
the Kotlin version in use, and `codeql-kotlin.yml` retries that scan on its own schedule (#4161).

It is a separate workflow (`codeql-command.yml` → `codeql.yml`), not a command in `comment-run.yml`: the comment must be exactly
`/run-codeql`, and the gate denies anyone without repository write access. The command only works once the workflow exists on the
default branch, because GitHub reads `issue_comment` workflows from the default branch and not from the pull request the comment
is on. It is not a required check and does not block a merge, and it never runs on `pull_request`.

`codeql.yml` also runs the same three languages on a daily schedule (04:23 UTC) and on every master push, and writes the result into one open issue labelled
`codeql`, rather than into the pull request path. No local wrapper exists for it: the CodeQL CLI is not installed locally, so
`run-extended.sh` has no `codeql` kind.

## Parsers of outside input

These parsers read bytes that come from outside the app. Three of them also have a Jazzer target in `shared`'s `app.lensly.fuzz`: `LumaFrames.kt` (`LumaFramesFuzzTest`), the ABI decoder (`AbiDecoderFuzzTest`) and `PackageFormat.kt` (`RegistryPackageFuzzTest`). Each parser in the table has a seeded property test, which runs with its module's unit tests, or the reason it has none. A test draws from fixed seeds and a failure names the seed.

| Parser | Property test | Not covered by it, and why |
| --- | --- | --- |
| Camera frame path: `LumaFrames.kt`, `QrDecodeLimits.kt` | `shared`: `FramePathPropertyTest` | `QrDecodeService.kt` is an Android service that maps shared memory and calls the native zxing-cpp decoder, which a JVM test cannot load. It checks every frame with `QrDecodeLimits` before it maps it, and it runs in an isolated process, so a frame that breaks the decoder ends that process alone. |
| ABI decoder and type parser: `abi/` | `abi`: `AbiEncodingDifferentialTest` | |
| Lumio payment codes: `PaymentCode.kt` | `lumio`: `PaymentCodePropertyTest` | |
| Brotli decoder: `org/brotli/dec`, read through `BrotliDecoder` | `lumio`: `BrotliDecoderPropertyTest` | |
| Brotli encoder: `app/src/main/cpp/brotli_jni.c` | none | It reads no outside input: it compresses the pairing body that Lensly builds from its own records. It is native code, which a JVM test cannot load, and `BrotliEncoderTest` is its instrumented test. |
| Registry packages: `PackageFormat.kt` | `shared`: `PackageFormatPropertyTest` | |
| Lumio safe-version list: `SafeVersionFile.kt` | `lumio`: `SafeVersionFilePropertyTest` | |

## Nightly fuzz — `fuzz-nightly.sh`

Fuzzes each Jazzer target for 15 minutes, one Gradle invocation per target (`JAZZER_FUZZ=1`, which Jazzer's JUnit integration
reads). `--list` prints the targets. Pass one target to fuzz only that one; the nightly `fuzz` job runs all five, one after another.
`--seconds N` caps each target at N seconds.

```bash
scripts/ci/fuzz-nightly.sh          # all five targets, about 75 minutes
scripts/ci/fuzz-nightly.sh app.lensly.fuzz.CborFuzzTest   # one target, 15 minutes
scripts/ci/fuzz-nightly.sh --seconds 60                   # /run-fuzz: five minutes in total
scripts/ci/fuzz-nightly.sh --list
```

Duration comes from each `@FuzzTest` annotation: `maxDuration = "15m"`, which Jazzer passes to libFuzzer as `-max_total_time=900`.
`--seconds` passes `-PfuzzMaxSeconds=N`; `shared/build.gradle.kts` turns that into the `jazzer.internal.arg.0` JUnit configuration
parameter, and Jazzer appends it after the annotation value, so the shorter cap wins.

**Gate.** The `fuzz` step runs the same targets as ordinary JUnit tests with `-PfuzzLane`: Jazzer replays the committed seeds.
The fuzz package needs its own JVM, because Jazzer and Robolectric cannot share one (see the note in `shared/build.gradle.kts`).

**Seeds.** `shared/src/test/resources/fuzz-seeds/<target>/` holds valid and malformed inputs, named in that directory's `index.txt`;
the tests read them through `@MethodSource`. A crash a nightly run finds lands in
`shared/src/test/resources/app/lensly/fuzz/<Class>Inputs/<method>/`, which the regression run replays as soon as the file is committed.

## Nightly and comment runs — one report each

`nightly.yml` runs `build` (lint, the Lumio APK and the androidTest compile; on the schedule also the unit tests) and
`screenshots` (records the goldens, and pushes changes to the `goldens-refresh` branch, whose compare link the run summary holds) side by side with it. On the schedule `fuzz` (real
fuzzing) and `emulator` (the instrumented tests, which include the end-to-end sign flows, then the microbenchmarks, on one
emulator) also need `build`, and `full` (the R8 builds of both apps, their Log check and OWASP) runs on its own so a broken build never hides a CVE. A single `report` job
(`needs` them all, `if: failure()`) opens or comments on one issue per failing check, titled `Nightly check failing: <check>` and
labelled `area:ci`. In `comment-run.yml`, a read-only `gate` job authorizes the comment before any PR code is checked out, the
run jobs have `contents: read`, and one `report` job posts the result comment.

The instrumented run skips `app.lensly.benchmark`: those classes need `AndroidBenchmarkRunner`, which only the `benchmark` build type gets.
`perf` runs `:app:connectedBenchmarkAndroidTest` on the reference device; set `BENCHMARK_RESULT=<benchmarkData.json>` to make it
compare that run against the baseline.

## Macrobenchmarks — `:benchmark`

Cold start of `app.lensly.MainActivity` through `StartupTimingMetric` (guideline 1.7). Macrobenchmarks launch the installed
application and measure it from the outside, so they live in their own `com.android.test` module that targets `:app`'s `benchmark`
variant. Nothing in `:app` depends on it, so the gate never builds it.

```bash
./gradlew :benchmark:connectedBenchmarkAndroidTest   # needs a device or emulator
./gradlew :benchmark:assembleBenchmark               # compiles the test APK, no device needed
```

Five iterations, `CompilationMode.None`, so every run measures the same bytecode. Changing the compilation mode, iterations or
startup mode invalidates a recorded baseline. Results are written under
`benchmark/build/outputs/androidTest-results/benchmark/<run>/benchmarkData.json`; the same `benchmark-gate.sh` applies, with no
baseline numbers invented for it.

Emulator numbers are trend data only. Only a physical reference device records a baseline, and it needs the application's
`benchmark` variant installed, which `connectedBenchmarkAndroidTest` does for you.

## Benchmark gate — `benchmark-gate.sh [--record] [--reference-device] <result.json>`

Compares an AndroidX Benchmark result against `app/src/androidTest/benchmark-baselines/baselines.json` and fails above
`BENCHMARK_MAX_REGRESSION_PCT` (default 10) or when a result has no baseline entry. The gate only judges the reference device:
without `--reference-device` (or `BENCHMARK_REFERENCE_DEVICE=1`) it reports that it made no verdict and exits 0, because an emulator
run is trend data. On the reference device a missing baseline fails closed. `--record` writes the baseline and refuses `CI=true`.
No baseline numbers are committed yet; see the README in the baseline directory for how to record them on the reference device.
