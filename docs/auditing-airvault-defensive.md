# AirVault Defensive Audit Playbook

Repeatable checklist for a defensive audit of AirVault. Every check reads something that already exists: a test result, a guard, a scanner log, a setting, a diff or a line of code. Nothing in this file attacks the apps. The revision history is at the end.

## 1. Purpose

AirVault has two Android apps in one repository: **Lensly** (`app.lensly`, module `:app`), the offline vault and signer, and **Lumio** (`app.lumio`, module `:lumio`), the online companion.

The audit answers one question: **which protections of the mnemonic, the keys and the owner's approval are shown to be in place at this commit, which are not, and which did nobody check?**

`docs/auditing-airvault.md` is the offensive playbook: it asks how a protection could be broken. This file takes the same targets and asks what shows that the protection is there. Section 6 maps every item of that file's sections 5 and 6 to checks in this file, and lists the checks that file lacks. No step here runs that file, hands it on or needs its results.

A person or an agent session can run this file. It needs the repository, the tools that CI uses, and a `gh` login. Some settings can be read only by a repository administrator.

In this file, "docs N.N" is section N.N of `docs/creating-airvault-apps.md`, "old N.N" is section N.N of `docs/auditing-airvault.md`, and "item N" is threat item N in the header of `FailureDelay.kt`. A bare file or class name is a tracked file: `git ls-files '*/FailureDelay.kt'` prints its path.

## 2. Rules

| Rule | Requirement |
|---|---|
| No attack | No exploit, attack run, proof of concept, hostile build, crafted attack input or new fuzz run. A fail needs no reproduction: the output of the check is the evidence. |
| Fixed checks | The checks are the rows of section 5. Nobody adds, drops or rewords a check during a run. A missing check goes into the report under Proposed Checks and enters this file through a pull request. |
| Read-only | No commit, push, tag, workflow run or setting change. Builds and tests run in a separate clean worktree. |
| Secrets | Never open, request, print or copy a keystore, password, API key or CI secret. Secrets are checked by name only. |
| Devices | Only an emulator started for this run, or the log of the nightly `emulator` job. Never a phone that holds a real vault. |
| Results | Results stay outside the repository. |
| Disclosure | A fail that may be a vulnerability goes through the private form that `SECURITY.md` names. It appears in no issue, pull request, commit message, branch name or test before a release fixes it. |
| Stop | A question that only an attack could answer is `not checked`. Record it and go on. |

## 3. Results and Evidence

### 3.1 The Three Results

| Result | When |
|---|---|
| `pass` | The check ran to its end at `COMMIT`, what its row states holds, and the evidence is recorded. |
| `fail` | The check ran to its end at `COMMIT`, and what its row states does not hold. |
| `not checked` | Everything else: the check was not run, stopped with an error or a time limit, lacked a tool, device or permission, could not find the place it names, has a result from another commit (4.2), got different answers from two readers, or does not apply. The report gives the reason. |

- No other word is used. `not checked` never counts as a pass, and a report always shows its number next to the passes.
- An area passes only when every check in it passes. One fail makes the area fail. Any other area is `not checked`.
- A pass shows what the row states and nothing more (section 7).

### 3.2 Evidence by Kind

| Kind | Where the answer comes from | Evidence to record | Passes when |
|---|---|---|---|
| Test | Test classes of this repository | The result file of each class, its counts and time (4.3), and the command | Every class in the row has at least one test and no failure, error or skip |
| Guard | A script, a scanner or a search | The command, its exit code, and its last line or full output | It exits 0, or prints what the row states |
| Setting | The GitHub API | The API path, the field, its value and the time | The field has the value the row states |
| Diff | What changed from `BASE` to `COMMIT` | The command, the number of lines, and one verdict per line with the pull request that explains it | Every line is explained |
| Review | A closed question about a named place in the code | One `file:line` per answer | The answer is yes for every place the question covers |

Review answers come from the code, not from its comments. In the areas VLT, DUR, CRY, GAT, REV, REG and LOS a second reader answers each question without seeing the first answer.

## 4. Running the Audit

### 4.1 Inputs

| Input | Required | Meaning |
|---|---|---|
| `COMMIT` | Yes | Full SHA of the commit under audit, on `origin/master`. Prefer the head of the newest scheduled nightly run: R10 then covers it. |
| `BASE` | Yes | `COMMIT` of the last audit made with this file. On the first run, the commit of the newest release tag. |
| `RUN_DATE` | Yes | `yyyy-mm-dd`. |
| `REPORT_DIR` | Yes | A directory outside the repository. |
| `AREAS` | No | Area codes from section 5. Default: all. An area left out is reported as `not checked`. |

### 4.2 Evidence Runs

Do each run once, in this order, in a clean worktree at `COMMIT`. The checks then read the output.

| Run | Command | Notes |
|---|---|---|
| R1 | `scripts/ci/run-step.sh guards` | The static guards. |
| R2 | `scripts/ci/run-step.sh selftest` | The guards against planted defects. Slow. |
| R3 | `scripts/ci/run-step.sh resolve` | Fills the Gradle cache and needs the network. The later steps run offline. |
| R4 | `scripts/ci/run-step.sh manifest` | The merged debug and release manifests of both apps. |
| R5 | `scripts/ci/run-step.sh unit` | Every unit test. It stops at the first failing module, so later classes then have no result. |
| R6 | `scripts/ci/run-step.sh fuzz` | Replays the committed fuzz seeds. It looks for nothing new. |
| R7 | `scripts/ci/run-step.sh lint` | Android lint. |
| R8 | `scripts/ci/run-step.sh lean`, then `scripts/ci/run-step.sh kani` | The proofs. The pinned tools are Linux x86-64 builds. |
| R9 | `./gradlew --offline --no-build-cache :app:assembleRelease :lumio:assembleRelease` | The unsigned release APKs and their `mapping.txt` files. |
| R10 | `gh run list --workflow nightly.yml --branch master --event schedule --limit 5`, then `gh run view <id> --log` | The jobs `full`, `fuzz`, `emulator`, `kani`, `reproducible` and `spender-names`. Only a scheduled run starts all of them. A skipped job did not run. |

- A CI log is as good as a local run when it is for `COMMIT`. A log for another commit counts only when `git diff --quiet <that commit> "$COMMIT" -- . ':!docs' ':!*.md'` exits 0.
- A Gradle task marked `FROM-CACHE`, `UP-TO-DATE` or `NO-SOURCE` did not run. Repeat it with `./gradlew --offline --no-build-cache <task> --rerun`, or record its checks as `not checked`.
- `scripts/ci/run-extended.sh` exits 0 for a layer that is not configured unless `CI=true`. An exit 0 without the layer's own test counts is `not checked`.

### 4.3 Reading Test Results

`results <class>...` prints one line per result file. `NO RESULT` is `not checked`, and a class that two modules have prints two lines.

```bash
results() {
  python3 - "$@" <<'PY'
import glob, os, sys
import xml.etree.ElementTree as ET
files = glob.glob("**/build/test-results/**/TEST-*.xml", recursive=True)
for name in sys.argv[1:]:
    hits = [f for f in files if os.path.basename(f)[5:-4].split(".")[-1] == name]
    for f in hits:
        a = ET.parse(f).getroot().attrib
        print(name, *(k + "=" + a[k] for k in ("tests", "failures", "errors", "skipped", "timestamp")), f)
    if not hits:
        print(name, "NO RESULT")
PY
}
```

### 4.4 Named Searches

Rows in section 5 name these searches. `s <name>` prints what a search finds at `COMMIT`. `grown <name>` prints only what `BASE` did not have. Both read Git objects and change nothing.

```bash
find_at() {  # find_at <commit> <name>
  local re; local -a in; in=('*/src/main/*.kt' '*/src/main/*.java')
  case "$2" in
    components)    re='exported|isolatedProcess|debuggable|allowBackup|dataExtractionRules|android:process|launchMode|taskAffinity|profileable|cleartextTraffic|networkSecurityConfig|uses-permission'; in=('*Manifest*.xml') ;;
    build-types)   re='buildTypes|isMinifyEnabled|isDebuggable|isProfileable|signingConfig'; in=('*.gradle.kts') ;;
    native)        re='external fun|System\.load|externalNativeBuild'; in=('*.kt' '*.kts') ;;
    keystore)      re='KeyGenParameterSpec|AndroidKeyStore|KeyGenerator|KeyPairGenerator' ;;
    kdf)           re='Argon2|PBKDF2|Pbkdf2' ;;
    random)        re='SecureRandom|java\.util\.Random|kotlin\.random|Math\.random' ;;
    weak-random)   re='java\.util\.Random|kotlin\.random\.Random|ThreadLocalRandom|Math\.random|\.(shuffled?|random)\(\)'; in=(vault/src/main shared/src/main/java/app/lensly/core/vault shared/src/main/java/app/lensly/core/wallet 'core/*/src/main/*' 'chains/*/src/main/*') ;;
    compare)       re='contentEquals|Arrays\.equals|MessageDigest\.isEqual'; in=(vault/src/main shared/src/main/java/app/lensly/core/vault) ;;
    big-integer)   re='BigInteger'; in=(shared/src/main/java/app/lensly/core/wallet 'chains/*/signer/src/main/*') ;;
    window)        re='FLAG_SECURE|setRecentsScreenshotEnabled|SecureFlagPolicy|securePolicy|clearFlags|setHideOverlayWindows|[oO]bscured' ;;
    clipboard)     re='ClipboardManager|setPrimaryClip|LocalClipboard' ;;
    output)        re='[^a-zA-Z]Log\.(v|d|i|w|e|wtf|println)\(|System\.(out|err)|printStackTrace|java\.util\.logging|__android_log'; in=('*/src/main/*') ;;
    dynamic-code)  re='DexClassLoader|PathClassLoader|InMemoryDexClassLoader|getRuntime\(\)\.exec|ProcessBuilder' ;;
    intent-input)  re='get[A-Za-z]*Extra\(|intent\??\.(data|extras|clipData)' ;;
    outside-app)   re='NotificationManager|NotificationChannel|ShortcutManager|ShortcutInfo|AppWidgetProvider|TileService|PendingIntent\.get' ;;
    storage)       re='noBackupFilesDir|filesDir|cacheDir|getSharedPreferences|preferencesDataStore|databaseBuilder|getExternal|externalCacheDir|MediaStore|MODE_WORLD|setReadable|setWritable' ;;
    saved-state)   re='rememberSaveable|SavedStateHandle|onSaveInstanceState' ;;
    build-checks)  re='Build\.(FINGERPRINT|HARDWARE|PRODUCT|MODEL|MANUFACTURER)|[iI]sEmulator|BuildConfig\.DEBUG|FLAG_DEBUGGABLE' ;;
    erase)         re='eraseLocked\(|wipeVault\(' ;;
    failure-state) re='FailureStore|FailureDelay' ;;
    lumio-keys)    re='(^|[^a-zA-Z])(Mnemonic|HdWallet|PrivateKey|EvmKey|Slip10Ed25519|WalletKeyAccess)([^a-zA-Z]|$)'; in=(lumio/src/main lumio-gate/src/main) ;;
    web-view)      re='settings\.apply|allow(File|Content|UniversalAccess)|mixedContentMode|javaScriptEnabled|addJavascriptInterface|addWebMessageListener|evaluateJavascript|onReceivedSslError|onPermissionRequest|[gG]eolocation|upportMultipleWindows'; in=(lumio/src/main/java/app/lumio/ui/market) ;;
    trust)         re='TrustManager|HostnameVerifier|SSLContext|cleartextTrafficPermitted|<certificates'; in=('*/src/main/*') ;;
    sql)           re='rawQuery\(|execSQL\(|@RawQuery|SimpleSQLiteQuery\(' ;;
    pairing)       re='PairingCodec\.decode'; in=(app/src/main) ;;
    direct-boot)   re='createDeviceProtectedStorageContext|isDeviceProtectedStorage|directBootAware'; in=('*/src/main/*') ;;
    workflows)     re='pull_request_target|issue_comment|workflow_run|uses: |permissions:|secrets\.|environment:|upload-artifact|gh release'; in=(.github/workflows) ;;
    verification)  re='verify-metadata|verify-signatures|key-servers|trusted-artifacts'; in=(gradle/verification-metadata.xml) ;;
    verify-off)    re='dependency-verification[= ](off|lenient)|org\.gradle\.dependency\.verification'; in=(. ':!docs') ;;
    any-version)   re='"[^"]*(\+|latest\.|-SNAPSHOT|\[[0-9])[^"]*"'; in=(gradle/libs.versions.toml) ;;
    suppress)      re='@SuppressLint|tools:ignore'; in=('*/src/main/*') ;;
    skipped-tests) re='@Ignore|@Disabled'; in=('*.kt') ;;
    assumptions)   re='assume(True|False|NotNull|That|NoException)\('; in=('*.kt') ;;
    proof-holes)   re='(^|[^a-z])sorry([^a-z]|$)|^axiom |native_decide'; in=(islands/lean) ;;
    unverified)    re='\[UNVERIFIED\]'; in=(docs/creating-airvault-apps.md) ;;
    *) echo "no search named $2" >&2; return 2 ;;
  esac
  git grep -nE "$re" "$1" -- "${in[@]}" | sed "s/^$1://"
}
s() { find_at "$COMMIT" "$1"; }
grown() { comm -13 <(find_at "$BASE" "$1" | sed -E 's/:[0-9]+:/:/' | sort -u) <(s "$1" | sed -E 's/:[0-9]+:/:/' | sort -u); }
```

## 5. Checks

Each row is one check. The third column states what must hold; for a Review row it is a question, and yes passes. Test rows read run R5 unless they say otherwise. A failure or an error is a fail; a skipped test or a missing result is `not checked`.

### 5.1 INV: The Commit and What Changed

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| INV-01 | Guard | `COMMIT` is on `master`, and the worktree is clean. | `git merge-base --is-ancestor "$COMMIT" origin/master` exits 0; `git status --porcelain` prints nothing |
| INV-02 | Guard | This file fits `COMMIT`: every path, class, search and check ID exists, and every old heading is mapped. | The commands of section 9 print nothing |
| INV-03 | Diff | Every change since `BASE` came through a merged pull request. | `git log --first-parent --no-merges --format='%h %s' "$BASE..$COMMIT"` prints nothing |
| INV-04 | Guard | The push run of `ci.yml` for `COMMIT` succeeded. A push run has the full scope; a pull request run may have a smaller one. | `gh run list --workflow ci.yml --commit "$COMMIT" --json event,conclusion,url` |
| INV-05 | Diff | Every new line that a named search finds since `BASE` is explained. | `grown <name>` for each search in 4.4 |
| INV-06 | Diff | No allow-list, suppression or accepted gap grew without a reason in its pull request. | The command below this table |
| INV-07 | Diff | No guard, workflow step or test gate was removed or weakened since `BASE`. | `git diff "$BASE" "$COMMIT" -- scripts/ci .github` |
| INV-08 | Review | Does every native library in both release APKs come from `app/src/main/cpp`, from `islands/`, or from an artifact in `gradle/verification-metadata.xml`? | `unzip -l` on both APKs of R9 |
| INV-09 | Guard | Each APK of R9 is identified by its SHA-256, application ID, version, permissions and signing state. | `shasum -a 256` and `aapt2 dump badging` on both APKs. The build is unsigned by design; `release.yml` signs |

```bash
git diff "$BASE" "$COMMIT" -- scripts/ci/vault-entry-callers.txt scripts/ci/vault-entry-exemptions.txt scripts/ci/key-access-callers.txt \
  scripts/ci/chains-dependencies.txt scripts/ci/mnemonic-allowlist.txt scripts/ci/exported-components.txt scripts/ci/lumio-permissions.txt \
  scripts/ci/java-sources.sha256 scripts/ci/fs-claims-legacy.txt app/owasp-suppressions.xml lumio/owasp-suppressions.xml .gitleaks.toml \
  islands/kani-nightly.txt islands/kani-heavy.txt docs/formal-verification/accepted-gaps.md
```

### 5.2 GOV: Repository and Release Settings

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| GOV-01 | Setting | Workflow tokens are read-only by default, and Actions cannot approve a pull request. | `gh api repos/:owner/:repo/actions/permissions/workflow`: `default_workflow_permissions` is `read`, `can_approve_pull_request_reviews` is `false` |
| GOV-02 | Setting | `master` takes no change without a green `pr-ok`, no force push and no deletion, for administrators too. | `gh api repos/:owner/:repo/branches/master/protection`: `required_status_checks` names `pr-ok`, `enforce_admins` is on, `allow_force_pushes` and `allow_deletions` are off |
| GOV-03 | Setting | Release tags cannot be made, moved or deleted freely. | `gh api repos/:owner/:repo/rulesets`, then the active tag ruleset by its ID: it covers `lensly-v*` and `lumio-v*` with the rules `creation`, `update`, `deletion` and `non_fast_forward` |
| GOV-04 | Setting | The `release` environment needs a reviewer other than the one who started the run, and takes only release tags. | `gh api repos/:owner/:repo/environments/release`: `required_reviewers` with `prevent_self_review`; its `deployment-branch-policies` list only the two tag patterns |
| GOV-05 | Setting | Keystore secrets exist only in the `release` environment. | `gh secret list` names no keystore, key alias or signing password. Names only |
| GOV-06 | Setting | A published release cannot be changed. | `gh api repos/:owner/:repo/immutable-releases`: `enabled` is `true` |
| GOV-07 | Setting | Secret scanning and push protection are on. | `gh api repos/:owner/:repo`: `security_and_analysis.secret_scanning` and `secret_scanning_push_protection` are `enabled` |
| GOV-08 | Setting | A vulnerability can be reported in private. | `gh api repos/:owner/:repo/private-vulnerability-reporting`: `enabled` is `true`, and `SECURITY.md` names that form |
| GOV-09 | Setting | Every open code scanning, secret scanning and Dependabot alert has a recorded decision. | The three alert lists. Counts and content go into the private report only |
| GOV-10 | Review | Does `.github/CODEOWNERS` cover `.github/` and `scripts/ci/`? | `.github/CODEOWNERS` |

### 5.3 SCN: Guards and Scanners

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| SCN-01 | Guard | Every static guard passes, and none was dropped. | R1 exits 0; its last line counts at least as many guards as at `BASE` |
| SCN-02 | Guard | Every guard still fails on a planted defect. | R2 exits 0 |
| SCN-03 | Guard | The whole history holds no secret. CI scans only new commits. | `gitleaks git --config .gitleaks.toml --redact --gitleaks-ignore-path /dev/null --ignore-gitleaks-allow "$(git rev-parse --absolute-git-dir)"` exits 0 |
| SCN-04 | Guard | No mnemonic is in the tree outside the allow-list. | `scripts/ci/check-mnemonics.sh` exits 0 |
| SCN-05 | Review | Is every mnemonic on the allow-list a public test vector? | `scripts/ci/mnemonic-allowlist.txt` |
| SCN-06 | Guard | No known vulnerability with CVSS 7.0 or more is on the release classpath of either app, by fresh data. | R10 job `full`: the steps `OWASP NVD update` and `OWASP dependency check` both succeeded. After a failed update the scan used old data: `not checked` |
| SCN-07 | Review | Does every suppression give a reason that still holds, for one named component? | `app/owasp-suppressions.xml`, `lumio/owasp-suppressions.xml`; `scripts/ci/check-owasp-suppressions.sh` exits 0 |
| SCN-08 | Guard | CodeQL analysed `COMMIT` for Kotlin, JavaScript, Python and workflows. | The newest `codeql.yml` and `codeql-kotlin.yml` runs on `master` succeeded. Kotlin is only in the second |
| SCN-09 | Guard | Android lint passes, and no baseline hides a finding. | R7 exits 0; `git ls-files '*lint-baseline*'` prints nothing |
| SCN-10 | Review | Does every lint suppression in a main source set have a reason that still holds? | Search `suppress` |
| SCN-11 | Setting | A pull request that adds a dependency with a high-severity advisory fails. | `ci.yml` sets `fail-on-severity: high`; `gh variable list` shows `DEPENDENCY_GRAPH_ENABLED` as `true` |

### 5.4 SUP: Supply Chain and Build Inputs

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| SUP-01 | Guard | Gradle checks a checksum and a signature for every artifact, only against committed keys. | Search `verification`: `verify-metadata` and `verify-signatures` are `true`, key servers are off, and there is no `trusted-artifacts` |
| SUP-02 | Guard | No build file, script or workflow turns that check off. | Search `verify-off` prints nothing |
| SUP-03 | Guard | The release builds resolve with that check on. | R3 and R9 exit 0 with no `--dependency-verification` flag |
| SUP-04 | Diff | Every new artifact, trusted key and ignored key since `BASE` belongs to a version change. | `git diff "$BASE" "$COMMIT" -- gradle/` |
| SUP-05 | Guard | The Gradle wrapper is the official one. | The `Gradle wrapper` step of `ci.yml` succeeded; `gradle/wrapper/gradle-wrapper.properties` sets `distributionSha256Sum` |
| SUP-06 | Guard | No dependency version is open-ended. | Search `any-version` prints nothing |
| SUP-07 | Review | Is each toolchain pinned to one version, the same in build files, scripts and workflows? | NDK: `app/build.gradle.kts`, `lumio/build.gradle.kts`, `scripts/ci/install-ndk.sh`. Rust: `islands/rust-toolchain.toml`. Kani and Lean: `scripts/ci/run-step.sh` |
| SUP-08 | Guard | The vendored Brotli sources equal the upstream release, and nothing else is compiled with them. | `scripts/ci/check-brotli.sh` exits 0 |
| SUP-09 | Guard | Every action is pinned by commit, no Gradle setup step writes a cache, each signing job holds only its own app's secrets, and every job that can write waits for the release approval. | `scripts/ci/check-workflow-guards.sh` exits 0 |
| SUP-10 | Review | Does every job that a comment or another workflow starts check who asked before it checks out code, and does no job with a write token or a secret run pull request code? One exception is accepted: the job that a signing comment starts in `cla.yml` checks nobody first, because any contributor may sign. It holds only while the one checkout in `cla.yml` names no `ref` or `repository`, so that it takes the base repository's own branch and no pull request code. | `.github/workflows/comment-run.yml`, `.github/workflows/codeql-command.yml`, `.github/workflows/master-red.yml`; search `workflows`. For the exception, `grep -nE -e actions/checkout -e '^ +ref:' -e '^ +repository:' .github/workflows/cla.yml` prints one line, the `actions/checkout` step |
| SUP-11 | Review | Do the release jobs `build` and `rebuild` restore no cache and no artifact of another workflow? | `.github/workflows/release.yml` |
| SUP-12 | Review | Is every APK that a workflow publishes a release build? | Search `workflows`: each `upload-artifact` and `gh release` line |
| SUP-13 | Guard | The Rust core uses no third-party crate. | `grep -c '^name = ' islands/Cargo.lock` prints `1` |
| SUP-14 | Guard | No new Java source enters the build. | `scripts/ci/check-java-sources.sh` exits 0 |
| SUP-15 | Review | Does Dependabot cover Gradle and GitHub Actions, and wait before it takes a new version? | `.github/dependabot.yml` |
| SUP-16 | Setting | The dependency graph describes `COMMIT`. | The newest `dependency-graph.yml` run is for `COMMIT` and succeeded; `gh api repos/:owner/:repo/dependency-graph/sbom` lists the release dependencies |

### 5.5 REL: Release Builds and Publication

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| REL-01 | Guard | In the merged release manifests Lensly has no network permission, Lumio has only its allow-listed ones, backup is off, nothing is debuggable, and only allow-listed components are exported. | R4 exits 0 and prints `check-manifest: ok (` |
| REL-02 | Guard | Neither release APK calls a write method of the Android log. | `scripts/ci/check-release-dex-log.sh` with both APKs of R9 exits 0, or R10 job `full` |
| REL-03 | Guard | No network client library is on Lensly's release classpath. | `scripts/ci/check-release-classpath.sh` exits 0, and R4 finds no OkHttp |
| REL-04 | Guard | No debug-only class is in a release APK. | The command below this table prints nothing |
| REL-05 | Guard | Two builds of one commit give the same bytes. | R10 job `reproducible` succeeded; `verify_rebuild` succeeded in the newest release run of each app |
| REL-06 | Review | Does each signing job refuse a tag that is not on `master` before any step that can read a secret? | `sign_lensly` and `sign_lumio` in `.github/workflows/release.yml` |
| REL-07 | Guard | The signing script is the approved one. | `shasum -a 256 scripts/ci/sign-release.sh` equals `SIGN_SCRIPT_SHA256` in `gh variable list --env release` |
| REL-08 | Guard | The newest published APK of each app has its published checksum and a build attestation. | On the downloaded files: `shasum -a 256 -c SHA256SUMS` and `gh attestation verify <apk> --repo <owner/repo>` exit 0 |
| REL-09 | Guard | The newest published APK of each app has the pinned signing certificate. | The step `Verify the signature and the permissions` of the `publish` job succeeded in its release run |
| REL-10 | Guard | Each new release was read back as immutable, with exactly the verified files. | The step `Check the published release` of the `publish` job succeeded. Never run `scripts/ci/check-published-release.sh` by hand: it deletes a release that does not match |
| REL-11 | Diff | No R8 rule that removes log calls was dropped, and every new keep rule has a reason. | `git diff "$BASE" "$COMMIT" -- app/proguard-rules.pro lumio/proguard-rules.pro` |
| REL-12 | Review | Do `build` and `rebuild` check out the full history, so that the version code is the commit count? | `fetch-depth: 0` in `.github/workflows/release.yml` |

```bash
names() { git ls-files "*/src/$1/*.kt" | sed 's#.*/##; s/\.kt$//' | sort -u; }
comm -23 <(names debug) <(names release) | while read -r c; do
  grep -hE "^[^ ]*\.${c}(Kt)?([\$][^ ]*)? -> " {app,lumio}/build/outputs/mapping/release/mapping.txt
done
```

### 5.6 VLT: Vault, KDF, Failure Counter and Erase

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| VLT-01 | Test | A change to any header field erases the vault before a password is checked, on the password path and the biometric path. | `VaultHeaderBindingTest`, `VaultHeaderTest` |
| VLT-02 | Test | Argon2 values outside the allowed range are refused, and calibration stays inside the range. | `VaultHeaderTest`, `KdfCalibrationTest`, `Argon2KdfTest` |
| VLT-03 | Test | A slot opens only under its own key. A slot of another vault or format does not open. | `VaultSlotBindingTest`, `VaultFormatV4Test`, `Lumio110VaultFormatTest` |
| VLT-04 | Test | One visible password gives one key in every Unicode form, and a password under the 40-bit floor is refused. | `PasswordFormTest`, `VaultPasswordFormTest`, `PasswordPolicyTest` |
| VLT-05 | Test | An older copy of the failure state, of one file or both, gives no extra try (items 1, 2, 3, 13, 14). | `VaultRollbackTest`, `FailureStoreTest` |
| VLT-06 | Test | A moved clock or boot count gives no shorter wait and no extra try beyond the accepted results (items 4 to 10, 16). | `FailureDelayTest`, `FailureDelayDecisionTest`, `FailureDelayDifferentialTest`, `FailureStoreTest` |
| VLT-07 | Test | A save that stops at any step leaves a state that allows no more tries than the policy (items 11, 14, 18). | `FailureStoreTest`, `FailureStoreListingFailureTest`, `VaultEraseOwedTest` |
| VLT-08 | Test | The erase count is 10 by default and never outside 3 to 20 (item 15). | `EraseRuleTest`, `FailureWipeIslandTest` |
| VLT-09 | Test | Each try is counted before its password is stretched, and an owed erase runs before any stretch (items 11, 18). | `VaultStretchTokenTest`, `VaultEraseOrderTest`, `VaultEraseOwedTest` |
| VLT-10 | Guard | Only listed code calls the vault's entry points or stretches a password. | `scripts/ci/check-vault-entry-callers.sh` and `scripts/ci/check-unlock-stretch.sh` exit 0 |
| VLT-11 | Test | An erase deletes the keys before the files, waits for work that holds the vault lock, and finishes after a stop. | `VaultEraseTest`, `VaultWipeTest`, `VaultWipeRecoveryTest`, `VaultWipeLockTest` |
| VLT-12 | Test | On a locked phone the vault's keys refuse, no try is counted and nothing is erased. | `VaultLockedDeviceTest`, `VaultPlatformLockTest` |
| VLT-13 | Test | Biometric Unlock works only while the owner has it on and its key is valid, and a declined prompt ends an unlock alike for every password (items 15, 19). | `BiometricUnlockTest`, `UnlockBiometricTest`, `HardwareAuthKeySpecTest`, `DeviceCheckWindowTest`, `VaultDeviceAuthTest` |
| VLT-14 | Test | A passing Keystore error reports the vault as unavailable and keeps it. A reset of the count is never saved under the old key (item 11). | `VaultKeystoreFaultTest`, `FailureStoreKeystoreErrorTest` |
| VLT-15 | Review | Does every threat item in the header of `FailureDelay.kt` have a test that would fail without its rule? | One test name per item. At revision 1 of this file the header has 19 items |
| VLT-16 | Review | For a password at the floor, is the chance of a right guess before the erase at most the largest erase count divided by 2^40? | The largest erase count and the password floor in the code, with VLT-05 to VLT-10 passing |

### 5.7 DUR: Duress Password and Decoy Vault

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| DUR-01 | Test | The Duress Password's unlock replaces the old slot in one commit, and no file left behind opens the old vault (item 17). | `VaultDuressTest`, `VaultPromotionTest` |
| DUR-02 | Test | A process stopped at any step of setup, promotion, cleanup or removal is finished or undone at the next start or unlock. | `VaultDuressSetupKillTest`, `VaultPromotionTest`, `VaultCleanupStepsTest`, `VaultDuressRemovalRecoveryTest` |
| DUR-03 | Test | A vault's files have the same shape with a Duress Password, without one and after its removal: names, sizes, and the times of the record files. | `VaultDuressTest`, `VaultPromotionTest`, `VaultPromotionWalletStoreTest`, `VaultRecordPaddingTest`, `ReviewPoolTest`, `PhotoKeyFileTagTest` |
| DUR-04 | Test | Each photo is saved for both vaults, before and after setup, and opens after a promotion. | `CoverPhotoBothVaultsTest`, `VaultDuressPhotosTest`, `PhotoStoreTest`, `PendingPhotoKeyTest`, `RecordingFileTest` |
| DUR-05 | Test | The decoy is promoted only at the unlock and at the gallery's gate. A password check inside the vault promotes nothing. | `DuressPasswordCheckTest`, `ShowSecretDuressTest`, `AppPasswordCheckEraseTest`, `GalleryGateTest`, `DuressUnfinishedGateTest`, `DecoyVaultTest` |
| DUR-06 | Test | Lumio's Duress Password clears the real rows. | `DuressPasswordTest`, `DuressUnlockClearsRealRowsTest` |
| DUR-07 | Review | Do promotion, erase, signing and photo saving hold one lock, or check the vault again after they get it? | `Vault.kt`, `VaultSession.kt`, `PhotoStore.kt` |
| DUR-08 | Test | On an emulator the old unlock file is overwritten, and its bytes are nowhere in the data folder. | R10 job `emulator`: `DuressPromotionTest`, `DuressPromotionOverwriteTest` |

### 5.8 CRY: Cryptography and Keys

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| CRY-01 | Test | BIP39, BIP32, SLIP-10 and Argon2id give the published vectors. | `Bip39VectorTest`, `MnemonicTest`, `Bip32VectorTest`, `HdWalletTest`, `Slip10Ed25519Test`, `Argon2KdfTest` |
| CRY-02 | Test | A repeated IV under one key is refused, and a wrong tag gives no plaintext. | `AeadTest`, `UsedNoncesTest` |
| CRY-03 | Test | Each purpose gives its own derived key. | `DeriveKeyTest` |
| CRY-04 | Review | Does every derived key and every MAC have its own label? | Every caller of the derivation and MAC functions in `vault/src/main` and `shared/src/main/java/app/lensly/core/vault` |
| CRY-05 | Review | Does the vault key open only with the hardware key and the Argon2id output together, or with the biometric key while the owner has Biometric Unlock on? | `Vault.kt`, `VaultLayout.kt`, `VaultKeystore.kt` |
| CRY-06 | Review | Is every MAC or tag compared with `MessageDigest.isEqual`, and does every other comparison read only public or local values? | Search `compare` |
| CRY-07 | Guard | No weak random source is in vault, wallet, core or chain code. | Search `weak-random` prints nothing |
| CRY-08 | Test | A new mnemonic mixes user entropy into device entropy and never replaces it. | `EntropyMixerTest` |
| CRY-09 | Test | A release build refuses a software keystore. | `KeystorePolicyTest`, `VaultProbeTest` |
| CRY-10 | Review | Does every Keystore key have a 256-bit size, only the purposes it needs, and a stated choice for user authentication, unlocked device and StrongBox? | One table row per key from search `keystore` |
| CRY-11 | Test | Words, seeds, passwords and keys are zeroed on every exit of the flows that hold them. | `MnemonicWipeTest`, `WalletStoreSecretWipeTest`, `RevealedSecretWipeTest`, `WalletKeyShredTest`, `PasswordBufferTest` |
| CRY-12 | Review | Is every `String` that holds a secret listed with the reason it cannot be zeroed? | `Mnemonic.kt`, `WalletStore.kt`, `HdWallet.kt` and the password screens |
| CRY-13 | Test | Signatures match published vectors, and ECDSA signatures are low-S. | `Eip155VectorTest`, `Eip1559VectorTest`, `TxSignerTest`, `BtcSignerTest` |
| CRY-14 | Test | Each chain signs under its own prefix or domain, and a missing or unknown domain member is refused or hashed as documented. | `TypedDataHashTest`, `TypedDataParserTest`, `EvmPersonalMessageSignedBytesFromReviewTest`, `SolanaOffchainMessageTest`, `AlgoSignedBytesFromRowTextTest` |
| CRY-15 | Guard | Only listed code reaches a raw key. | `scripts/ci/check-key-access-callers.sh` exits 0 |
| CRY-16 | Test | A signer reaches only the key paths and curves its manifest declares. | `ScopedKeyAccessTest`, `ConformanceKitTest` |
| CRY-17 | Diff | Every new use of `BigInteger` on a private scalar is explained. | `grown big-integer` |

### 5.9 GAT: Cover, Gesture, Gate and Locks

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| GAT-01 | Review | Does every route that shows vault data need an open vault session? | One row per destination of `CoverNavHost.kt` and `HiddenArea.kt` |
| GAT-02 | Test | The vault locks on every documented event and after the idle time, and shows the cover again. | `LockRulesTest`, `AutoLockTest`, `LockToCoverTest`, `CoverLockTest`, `GateSessionLockTest` |
| GAT-03 | Test | The gesture is matched, stored and reset as designed, and a wipe returns it to the default. | `EntryGestureTest`, `EntryGestureStoreTest`, `WipeGestureTest` |
| GAT-04 | Review | Do the documents for the owner state what the gesture protects and that it is not a password? | `docs/limits-and-distribution.md`, docs 8.5 |
| GAT-05 | Test | Lensly's passwords are typed on its own keyboard, Lumio's secret fields set the secret input flags, and no password page keeps a `String`. | `SecureKeyboardTest`, `SecureHexKeyboardTest`, `SecretInputTest`, `PasswordBufferTest`, `PasswordPagesHoldNoStringTest` |
| GAT-06 | Review | Does no saved UI state hold a password, a word, a key or the gesture? | Search `saved-state` |
| GAT-07 | Test | The gallery's gate shows the same nodes and does the same work with and without a vault. | `GalleryGateScreenTest`, `GalleryGateDeviceCheckTest`, `GalleryGateTest` |
| GAT-08 | Test | A photo taken with no vault saves with the same result as with one. | `PendingPhotoKeyTest`, `CoverPhotoBothVaultsTest` |
| GAT-09 | Test | No text on the cover names a wallet, a coin or a chain. | `CoverWordingTest` |
| GAT-10 | Review | Do the app label, icons, activity labels, shortcuts and every string shown before the gesture say nothing about crypto? | Both `AndroidManifest.xml` files, `app/src/main/res/values/strings.xml`, `lumio/src/main/res/values/strings.xml`, `CoverActivity.kt`; docs 8.5 |
| GAT-11 | Test | Each unlock outcome shows its own fixed message, and a phone with no screen lock is handled as designed. | `UnlockOutcomeTest`, `NoScreenLockGateTest` |

### 5.10 PLT: Android Platform

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| PLT-01 | Test | A build whose manifest allows backup refuses to make a vault, in both apps. | `BackupExclusionTest`, `LumioBackupExclusionTest` |
| PLT-02 | Review | Does each `data_extraction_rules.xml` exclude every domain for cloud backup and device transfer? | `app/src/main/res/xml/data_extraction_rules.xml` and Lumio's copy |
| PLT-03 | Review | Are both decode services isolated, not exported and in their own process? | The `service` entries of both `AndroidManifest.xml` files |
| PLT-04 | Test | Every release window is secure on every device, emulators included. | `SecureWindowTest`, `MainActivityWindowTest` in both apps |
| PLT-05 | Review | Does no window, dialog or popup turn that protection off? | Search `window` |
| PLT-06 | Test | A press through a covering window signs nothing. | `HoldToSignTest` |
| PLT-07 | Test | A copied value is marked sensitive and cleared as designed. | `ClipboardTest`, `ClipboardStaleCopyTest`, `ClipboardLaunchTest` |
| PLT-08 | Review | Does no clipboard call copy a word, a key or a password, and does every paste show its text before the app uses it? | Search `clipboard` and every caller of `Clipboard.kt` |
| PLT-09 | Review | Does Lensly post no notification, shortcut, widget or tile, and does each Lumio notification say nothing about crypto or amounts? | Search `outside-app` |
| PLT-10 | Review | Is every `PendingIntent` immutable? | Search `outside-app` |
| PLT-11 | Test | The accessibility tree holds no word of the shown phrase, no private key and no entered word, and a filled restore slot does not show its word length. | `SemanticsTest`, `RestoreSlotAccessibilityTest` |
| PLT-12 | Review | Does every screen that shows or takes a word, a key or a password hide it from accessibility, except where `docs/accessibility.md` accepts it? | `MnemonicDisplayScreen.kt`, `MnemonicConfirmScreen.kt`, `ShowSecretScreen.kt`, `KeyBackupScreen.kt`, `RestoreEntryScreen.kt` |
| PLT-13 | Test | Debug and demo entries do nothing outside the build and caller they are made for. | `DebugEntryTest`, `DebugEntryGateTest`, `DebugDemoLaunchTest`, `DebugDemoSeedShellOnlyTest`, `MarketRoutesReleaseTest` |
| PLT-14 | Guard | No main source reads data from an incoming intent. | Search `intent-input` prints nothing |
| PLT-15 | Guard | No main source loads code at run time or starts a process. | Search `dynamic-code` prints nothing |
| PLT-16 | Review | Is every place that stores data private to the app, and is what it stores sealed or public? These exceptions are accepted. The plain scratch file that a video is recorded into, `cacheDir/recording.mp4` (`VaultLayout.recording`): it is private to the app, and `VaultLayout.shredRecording` overwrites and deletes a leftover. Lumio's auto-lock choice (`lumio/src/main/java/app/lumio/data/config/LockSettings.kt`) and the entry gesture choice (`shared/src/main/java/app/lensly/app/EntryGestureStore.kt` in `shared`): private settings that hold no secret and are read before unlock. The web view data of Lumio's browser (`lumio/src/main/java/app/lumio/market/WebsiteData.kt`): it is private to the app, and every erase removes it (LUM-03). Every other place must still be sealed or public. | Search `storage`. The exceptions are recorded in `VaultLayout.kt`, `LockSettings.kt`, `EntryGestureStore.kt` and `WebsiteData.kt`; `PhotoStoreTest` and `VaultWipeTest` check the shred |
| PLT-17 | Guard | No release log line names an account identifier, and no refusal text repeats its input. | `scripts/ci/check-release-log-identifiers.sh` and `scripts/ci/check-refusal-echo.sh` exit 0 |
| PLT-18 | Review | Is every other output call outside the shipped apps, or free of user data? | Search `output` |
| PLT-19 | Review | Does every debug, emulator or build-field condition only relax a control in a debug or benchmark build? | Search `build-checks`; `KeystorePolicy.kt`, `SecureWindow.kt` |
| PLT-20 | Guard | No main source stores data that can be read before the first unlock. | Search `direct-boot` prints nothing |

### 5.11 PAR: Parsers and Untrusted Input

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| PAR-01 | Guard | Every committed fuzz seed still passes. | R6 exits 0 |
| PAR-02 | Guard | The last nightly fuzz job ran every target and found nothing. | R10 job `fuzz` succeeded, with a `Done N runs` line for each target of `scripts/ci/fuzz-nightly.sh --list` |
| PAR-03 | Test | Size, depth, count and time limits hold. | `ParserLimitsTest`, `DecodeBudgetTest`, `QrDecodeLimitsTest`, `LumaFramesTest`, `UrScannerTest`, `ScanSessionTest`, `EthSignRequestTest`, `SignPipelineTest` |
| PAR-04 | Test | A sandbox that stops, hangs or changes its answer gives a refusal and no partial result. | `SandboxedParserTest`, `BinderTransportTest`, `QrDecodeClientTest`, `GuardedDecodeTest`, `GuardedDecodeSitesTest`, `SignPipelineTest`, `SignFlowTest` |
| PAR-05 | Test | Each request a signer must refuse is refused with its named reason. | `RefusalsTest`, `BitcoinRefusalListTest`, `EvmRefusalListTest`, `SolanaRefusalListTest`, `AlgorandRefusalListTest` |
| PAR-06 | Test | Duplicate, unsorted and unknown map keys are refused, keys from 1000 included. | `CborTest`, `CanonicalRequestTest`, `EthSignRequestTest`, `SolSignRequestTest`, `AlgoSignRequestTest` |
| PAR-07 | Test | Text is valid UTF-8, and control, invisible and direction characters are refused or shown as bytes. | `CborCheckUtf8Test`, `PrintableTest`, `ReviewCoverageTest`, `OffChainSignatureReviewTest`, `PairingNamesFitTest` |
| PAR-08 | Test | A generated request makes a parser return a result or its own refusal, and nothing else. | `ParserPropertyTest` |
| PAR-09 | Review | Is every allocation that a length field sizes compared with the remaining input or a limit first? | Every length read in `Cbor.kt`, `ParserWire.kt`, `BtcPsbt.kt`, `SolanaMessageParser.kt`, `MediaEnvelope.kt` and `VaultLayout.kt` |
| PAR-10 | Test | The Brotli code is built with its hardening flags, and its decoder enforces its limits. | `BrotliBuildFlagsTest`, `BrotliDecoderTest` |
| PAR-11 | Review | Does every parser of outside bytes have a fuzz target, a property test or a written reason? | The parsers of old 6.4 against `scripts/ci/fuzz-nightly.sh --list` and PAR-08 |
| PAR-12 | Test | A pairing code that is malformed, oversized or inconsistent is refused whole. | `PairingCodecTest`, `PairRefusalTest`, `PairScanAdversarialTest`, `PairScanFuzzTest`, `PairAddressBookTest` |
| PAR-13 | Test | The Kotlin parsers and the proved Rust ones agree on the same requests. | `KeyRequestFactsDifferentialTest`, `EvmRequestFactsDifferentialTest`, `BitcoinRequestFactsDifferentialTest` |

### 5.12 REV: Shown Equals Signed

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| REV-01 | Test | Every decoded field is in a row or has a stated exclusion. A field in neither blocks the review. | `ReviewCoverageTest`, `DecodedSetSnapshotTest`, `SolanaReviewSnapshotTest`, `EvmDecodedPathsTest` |
| REV-02 | Test | The signed bytes can be rebuilt from the text of the rows. | `BtcSignedBytesFromRowTextTest`, `EvmSignedBytesFromRowTextTest`, `SolanaSignedBytesFromRowTextTest`, `AlgoSignedBytesFromRowTextTest`, `EvmTypedDataSignedBytesFromReviewTest`, `EvmPersonalMessageSignedBytesFromReviewTest` |
| REV-03 | Test | An approval signs only the request, the wallet and the account that were reviewed. | `ApprovalTest`, `VaultSignPortsTest`, `GuardedDecodeSitesTest`, `SignPipelineTest`, `SignFlowTest` |
| REV-04 | Test | EVM: a transaction that does not decode is refused with its reason, every shown row matches the bytes, and unlimited approvals warn. | `EvmReviewTest`, `EvmRequestParserTest`, `UnsignedTxTest`, `EvmTypedReviewTest` |
| REV-05 | Test | EVM batches: every step is shown, and a value no step reads makes the call unreadable. | `StepLedgerTest`, `UniversalRouterStepsTest`, `RouterDescribeTest` |
| REV-06 | Test | Off-chain typed data shows its domain, action, target and amount, and agent approvals warn. | `OffChainSignatureReviewTest`, `TypedDataPipelineTest`, `TypedDataParserTest` |
| REV-07 | Test | Bitcoin: inputs come from the previous transactions, the fee is inputs minus outputs, change is only the wallet's own, and other sighash types are refused. | `BitcoinReviewTest`, `BtcSignerRefusalTest`, `BtcFeeThresholdsTest`, `BtcFeeDisplayTest` |
| REV-08 | Test | Solana: lookup-table accounts show their table and index with a warning, and authority changes warn. | `SolanaRequestParserTest`, `SolanaReviewRowsTest`, `SolanaRequestCheckTest`, `SolanaSplReviewTest` |
| REV-09 | Test | Algorand: rekey and clawback are refused; a close address and a group warn. | `AlgorandRequestParserTest`, `AlgorandReviewTest`, `AlgorandRequestCheckTest` |
| REV-10 | Test | A name that looks like an address is refused or explained, hidden characters of a name are not shown, and an address that resembles a saved one is pointed out. | `DisplayNameTest`, `AddressLikeNameReasonTest` in both apps, `ReviewNamesTest`, `AddressLookalikeTest` |
| REV-11 | Guard | No screen shortens an address on its own. | `scripts/ci/check-address-short.sh` exits 0 |
| REV-12 | Review | Does every signing, review, summary, last-chance and status screen that names a party also show its address? | Screens that name a party, in Lists Used by REV-12 and LOS-04 |
| REV-13 | Test | Decimals and units come from the registry or are shown as unknown, and a chain ID that does not match is refused. | `ChainRegistryTest`, `EvmReviewTest`, `SolanaReviewRowsTest`, `SignPipelineTest` |
| REV-14 | Test | Only a full hold signs, and the confirmation shows the reviewed request. | `HoldToSignTest`, `ReviewScreenTest`, `ReviewBodyTest` |
| REV-15 | Review | Does a request that cannot be decoded warn, show its raw bytes and its hash, and need a separate confirmation, as docs 8.4 says? | `SignPipeline.kt`, `ReviewScreen.kt` |
| REV-16 | Test | Lumio takes only an answer that belongs to the request it showed. | `ShownRequestTest`, `BtcSendRoundTripTest`, `EvmSendTest`, `SolanaSendTest`, `AlgorandSendTest`, `SiteSignFlowTest`, `RevokeFlowTest` |
| REV-17 | Review | Does the EVM reader take only legacy transactions and the types `0x01` and `0x02`, so that every other type, `0x03` and `0x04` included, is refused? | `UnsignedTx.kt` |

### 5.13 FLW: Flows and State

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| FLW-01 | Review | In each state machine, does every step that spends a try, writes state or deletes a key have a guard? | One table (state, event, guard, next state) per machine of old 6.6, with a `file:line` per guard |
| FLW-02 | Test | A wallet counts as backed up only after its backup is finished. | `WalletBackupFlagTest`, `RevealFlowTest` |
| FLW-03 | Review | Is each shared object (session, failure store, registry, review pool) guarded by one lock or confined to one thread? | `VaultSession.kt`, `FailureStore.kt`, `RegistryHolder.kt`, `ReviewPool.kt` |
| FLW-04 | Test | No session, secret or review survives a lock, an erase or a restart. | `AutoLockTest`, `VaultRevealPortsTest`, `RevealedSecretWipeTest`, `SessionKeyTest` |
| FLW-05 | Test | A signing flow left at any state signs nothing later. | `SignFlowTest`, `VaultSignPortsTest` |
| FLW-06 | Test | A bulk run stays under the saved cap, saves nothing when it is refused, and makes the same accounts as single derivations. | `BulkPolicyTest`, `BulkRunTest`, `SettingsStoreTest`, `WalletStoreAlgorandTest`, `WalletStoreBitcoinTest` |
| FLW-07 | Test | A deleted or unreadable settings record reads as the strictest settings. | `SettingsStoreTest` |

### 5.14 REG: Registry and Updates

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| REG-01 | Test | A package installs only with a trusted signature and a higher sequence. | `RegistryUpdateTest`, `TrustedKeysTest`, `RegistryReleaseKeyTest` |
| REG-02 | Test | An older package, a lowered floor or a deleted seal does not bring an old state back. | `RegistryRollbackTest`, `RegistryFloorLoweringTest`, `RegistryRevocationAnchorTest` |
| REG-03 | Test | A revoked key stays revoked. | `RegistryKeyRevocationTest`, `RegistryKeystoreLossTest` |
| REG-04 | Test | The installed file is bound to its seal, and a changed file is not used. | `RegistrySealTest`, `RegistrySealBindsFileTest` |
| REG-05 | Test | A package corrects a built-in network or token only within the stated limits. | `RegistryCorrectionTest` |
| REG-06 | Test | The packing tool writes only packages the app accepts. | `PackTest` |
| REG-07 | Diff | Every change to the bundled registry since `BASE` names its source. | `git diff "$BASE" "$COMMIT" -- shared/src/main/assets/registry` |
| REG-08 | Guard | Contract names still match their public sources. | R10 job `spender-names` succeeded |
| REG-09 | Review | Can the owner see that a package changed a name or a decimals value that a review shows? | `RegistryHolder.kt`, `RegistryImportScreen.kt` |

### 5.15 LUM: Lumio

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| LUM-01 | Guard | Lumio's own code names no wallet key type. | Search `lumio-keys` prints nothing |
| LUM-02 | Review | Are file access, content access, mixed content, extra windows and location off in the web view, does a certificate error stop the page, and is the wallet provider its only bridge? | `BrowserWeb.kt`; search `web-view` |
| LUM-03 | Test | The browser loads only https pages, asks before it opens an unlisted site, and leaves no website data after an erase or a reset. | `BrowserRulesTest`, `BrowserNavigationTest`, `BrowserOpenTest`, `BrowserLockedWebsiteDataTest`, `LumioResetTest` |
| LUM-04 | Test | A page gets accounts and requests only after a connection, for its own origin, and every accepted request goes to Lensly. | `EvmProviderTest`, `SolanaProviderTest`, `ProviderScriptsTest`, `SiteSignFlowTest`, `EvmTransactionRequestTest`, `TypedDataRequestTest`, `ConnectionStoreTest` |
| LUM-05 | Test | Only a listed site gets a trading key, with the documented limits. | `TradingKeyTest`, `ListedOriginsTest` |
| LUM-06 | Guard | No release source allows cleartext, and no test reaches the network. | `scripts/ci/check-cleartext-sources.sh` and `scripts/ci/check-test-network.sh` exit 0; R4 exits 0 |
| LUM-07 | Review | Does every custom trust decision only narrow what the system trusts, by a pin the owner set? One exception is accepted: a built-in Electrum server with a self-signed certificate is trusted by the SHA-256 of its public key alone (`Trust.Pinned` in `lumio/src/main/java/app/lumio/data/electrum/ElectrumServer.kt`, checked in `ElectrumTls.kt`). The pins ship with the app, and a user cannot add a pinned server. One key is a narrower anchor than the system certificate store. Every other custom trust decision must still only narrow. | Search `trust`. The exception is recorded in `ElectrumServer.kt`; `ElectrumConnectionTest.aCertificateWithAnotherKeyIsRefusedBeforeAnyRequestIsSent` shows that another key is refused |
| LUM-08 | Test | A provider request follows no redirect and reads no more than its limit, and a provider's key is stored sealed and never printed. | `ProviderHttpTest`, `JsonRpcTest`, `EsploraProtocolTest`, `AlgorandAlgodTest`, `ProviderConfigStoreTest` |
| LUM-09 | Review | Do the app's texts name every party that receives an address, and does no text call a listing a safety check? | The Explore and data provider texts in `lumio/src/main/res/values/strings.xml` |
| LUM-10 | Test | A reset or an erase removes the watch-only data, and a record that fails its check reads as empty or as the safest setting. | `LumioResetTest`, `LumioVaultWipeTest`, `LumioStartupShredTest`, `RecordsFailingAuthenticationTest` |
| LUM-11 | Test | Data of released versions still opens or migrates. | `Lumio110VaultUnlockTest`, `LumioDatabaseMigrationTest` |
| LUM-12 | Review | Is every raw SQL text a constant, with values only as bound arguments? | Search `sql` |
| LUM-13 | Guard | Lensly never decodes a pairing. | Search `pairing` prints nothing |
| LUM-14 | Test | A shared receive code is written to no file, shows only its own code and ends with a lock. | `ReceiveShareTest` |

### 5.16 LOS: Loss of Access

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| LOS-01 | Review | Is every call that erases a vault reached only from a documented trigger? | One row per line of search `erase`, with its trigger in `docs/recover-with-ledger.md`, `docs/limits-and-distribution.md` or `README.md` |
| LOS-02 | Test | A full disk, a passing Keystore error or a stopped write does not erase a healthy vault, except as documented. | `AtomicFileTest`, `VaultIoFailureTest`, `VaultKeystoreFaultTest`, `FailureStoreKeystoreErrorTest`, `FailureStoreListingFailureTest` |
| LOS-03 | Review | Does no parser, scanner, registry or pairing code read or write the failure state? | Search `failure-state`: each line outside `vault/src/main` |
| LOS-04 | Review | Does every accepted result that can cost the owner access, in Lists Used by REV-12 and LOS-04, appear in a document for the owner? | Accepted results in Lists Used by REV-12 and LOS-04; `README.md`, `docs/limits-and-distribution.md`, `docs/recover-with-ledger.md` |

### 5.17 TIM: Equal Work

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| TIM-01 | Test | A right, a wrong and a Duress Password use the hardware key equally often, and so does a refused try with and without a vault. | `VaultOneDeviceCheckTest`, `VaultDeviceAuthTest`, `VaultNoVaultTimingTest`, `GalleryGateDeviceCheckTest` |
| TIM-02 | Test | A right try writes as much as a failed one, and a blocked try writes the same with and without a readable boot count (item 12). | `FailureStoreEqualCostTest` |
| TIM-03 | Review | Does every password check finish the stretch and the hardware step before it branches on the result? | `checkPasswordLocked` and `hardwareStep` in `Vault.kt`; `ownerIndex` in `VaultLayout.kt` |
| TIM-04 | Test | The measured unlock times keep the documented shape. | `UnlockTimingTest`, by hand on an emulator (old 6.1, Stage 6). Without a run: `not checked` |

### 5.18 PRF: Proofs and Compile-Time Limits

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| PRF-01 | Guard | Every formal claim names evidence that exists. | `scripts/ci/check-fs-claims.sh` exits 0 |
| PRF-02 | Guard | Every proof of the pull request gate holds. | R8 exits 0, or the steps `Lean` and `Kani, the gate harnesses` of R10 job `kani` succeeded |
| PRF-03 | Guard | Every slow proof holds. | The step `Kani, the nightly harnesses` of R10 job `kani` succeeded |
| PRF-04 | Guard | Every proof in `islands/kani-heavy.txt` holds. No workflow runs them. | `scripts/ci/run-step.sh kani-heavy` exits 0 on a machine with 32 GB. Without a run: `not checked` |
| PRF-05 | Guard | No Lean proof is left open or assumed. | Search `proof-holes` prints nothing |
| PRF-06 | Review | Does every accepted gap still describe the code? | `docs/formal-verification/accepted-gaps.md` |
| PRF-07 | Guard | Only the two bridge files of the Rust core may use `unsafe`. | `rg --files-without-match 'forbid\(unsafe_code\)' islands/src` prints only `islands/src/jni.rs` and `islands/src/lib.rs` |
| PRF-08 | Guard | Chain modules depend only on the allowed modules. | `scripts/ci/check-chains-dependencies.sh` exits 0 |
| PRF-09 | Diff | The build still forbids chain code to reach the vault, and nothing was added to what it allows. | `git diff "$BASE" "$COMMIT" -- build.gradle.kts`: `allowedForChains`, `mayNotReachVaultGate` |
| PRF-10 | Test | No signer module reaches a network library. | `NetworkDependencyTest` |

### 5.19 TST: Health of the Evidence

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| TST-01 | Guard | Every unit test task ran for `COMMIT`. | R5 and R6 exit 0, with no test task marked `FROM-CACHE`, `UP-TO-DATE` or `NO-SOURCE` |
| TST-02 | Guard | No test is switched off. | Search `skipped-tests` prints nothing |
| TST-03 | Review | Does every test that can skip itself run in CI, or is its row `not checked`? Two test methods are accepted as skipped: `everyPublicServerAnswersABatchOfFortyScripthashes` of `ElectrumLiveTest`, which needs the live public servers (`LUMIO_ELECTRUM_LIVE=1`), and `writesThePairBrotliFixtures` of `PairReadBackPropertyTest`, which writes fixtures and needs the folder that `scripts/fixtures/make-pairing-brotli-fixtures.sh` sets. A skip of any other test, another method of these two classes included, is not accepted. | Search `assumptions` against the `skipped` counts of R5: `skipped=1` for each of `ElectrumLiveTest` and `PairReadBackPropertyTest` |
| TST-04 | Diff | Every test file deleted since `BASE` was replaced, or its subject is gone. | `git diff --diff-filter=D --name-only "$BASE" "$COMMIT" -- '*/src/test/*' '*/src/androidTest/*'` |
| TST-05 | Review | Does every security fix that a release contains have a regression test at `COMMIT`? | `gh issue list --label area:security --state closed --limit 1000` and `gh pr list --label area:security --state merged --limit 1000`; one test per item |
| TST-06 | Guard | The instrumented tests passed on an emulator. | R10 job `emulator` succeeded |

### 5.20 DOC: Claims

| ID | Kind | What must hold | Answer from |
|---|---|---|---|
| DOC-01 | Review | Does every security claim in docs 8.1 to 8.8 and 12, and the offline claim in `README.md`, have a passing check here? | One row per claim with its check ID. A claim with no check is a fail |
| DOC-02 | Review | Is every `[UNVERIFIED]` marker still open work, and not stated as a fact anywhere else? | Search `unverified` |
| DOC-03 | Review | Do the header comments of `FailureDelay.kt` and `FailureStore.kt` describe what the code does? | Both files; one `file:line` per statement |

### Lists Used by REV-12 and LOS-04

Screens that name a party (REV-12):

- Lensly: the summary sentence. Some addresses in it are shortened; the full address is in the details below the summary
- Lensly: the details below the summary
- Lumio: the Review heading and the address grid under it. The heading shortens a named recipient's address; the grid under it shows the full address
- Lumio: the Mismatch page
- Lumio: the Last Chance page
- Lumio: the On Its Way page

Accepted results (LOS-04):

- Emulator debug and benchmark builds skip FLAG_SECURE
- A release tag can trail master
- The nightly script passes --no-build-cache
- Brotli build metadata differs between macOS and Linux
- Unoffered bulk-cap values read as 100
- Registry package planted with a leaked key
- Lumio Biometric Unlock
- Lumio Ordinals indexer trust
- TalkBack reads the quiz choices, restore suggestions and typed prefix
- Plaintext recording left by a process kill
- Temp file left in a photo folder by a process kill
- Process kill between making the Delay State key and writing the copies: the next unlock attempt erases the vault (`FailureStore.kt`)
- Boot count set back after a restart reopens the short wait
- Benchmark APK is profileable
- Sealed media files show their length and shot count

## 6. Mapping to the Offensive Playbook

Every heading of sections 5 and 6 of `docs/auditing-airvault.md` is below, in its order, with each of its items. The second column names the checks here that cover the item. The third names the limits (section 7) that a pass leaves open. An item with a limit is never reported as fully answered: the report repeats the limit.

### 6.1 Old Section 5

#### Old "5. Attack Surface Map"

| Old item | Checks | Left open |
|---|---|---|
| The map: known targets, new targets, dead entries | INV-02, INV-05, INV-07 | LIM-01, LIM-02 |

#### Old "5.1 Discovery Commands"

| Old item | Checks | Left open |
|---|---|---|
| Commit and clean tree | INV-01 | |
| Size of the code | INV-05 (new lines since `BASE`, not a size) | |
| Manifest attributes | INV-05, REL-01, PLT-03 | |
| Build types and signing configuration | INV-05, REL-01, PLT-19 | |
| Native code and `.so` files | INV-05, INV-08, SUP-08 | LIM-07 |
| Keystore key specifications | INV-05, CRY-10 | LIM-03 |
| KDF and random number calls | INV-05, CRY-07 | |
| Screen protection, clipboard and log calls | INV-05, PLT-05, PLT-08, PLT-17, PLT-18, REL-02 | LIM-02 |
| Workflow triggers and actions | INV-05, SUP-09, SUP-10 | |
| Closed security issues and merged security pull requests | TST-05 | |
| SBOM | SUP-16 | LIM-08 |
| Facts of each APK | INV-08, INV-09, REL-01 | |

#### Old "5.2 Terms the Code Uses"

| Old item | Checks | Left open |
|---|---|---|
| App Password | VLT-03, VLT-04, VLT-09, GAT-05 | LIM-11 |
| Duress Password, Decoy Vault | DUR-01, DUR-02, DUR-03, DUR-04, DUR-05, DUR-06, DUR-07, DUR-08 | LIM-04, LIM-06 |
| Failure Delay, erase count | VLT-05, VLT-06, VLT-07, VLT-08, VLT-09 | LIM-03 |
| Entry gesture | GAT-03, GAT-04 | LIM-06 |
| Cover screen, hidden area | GAT-01, GAT-02, GAT-09, GAT-10 | |
| Shown equals signed | REV-01, REV-02, REV-03 | LIM-01 |

#### Old "5.3 Seed High-Value Targets"

| Old item | Checks | Left open |
|---|---|---|
| Seed check: every path exists | INV-02 | |
| A. Vault and KDF | VLT-01, VLT-02, VLT-03, VLT-04, CRY-02, CRY-03, CRY-04, CRY-05 | LIM-03 |
| B. Failure counter, decoy, erase (items 1 to 17; the header now has 19) | VLT-05, VLT-06, VLT-07, VLT-08, VLT-09, VLT-10, VLT-11, VLT-12, VLT-13, VLT-14, VLT-15, VLT-16, DUR-01, LOS-01, DOC-03 | LIM-03, LIM-11 |
| C. Gate, cover screen, gesture | GAT-01, GAT-02, GAT-03, GAT-04, GAT-05, GAT-06, GAT-07, GAT-08, GAT-09, GAT-10, GAT-11, PLT-04 | LIM-06 |
| D. Mnemonic and keys | CRY-01, CRY-08, CRY-11, CRY-12, CRY-13, CRY-15, CRY-16, FLW-02 | LIM-04 |
| E. Transport and sandboxes | PAR-03, PAR-04, PAR-06, PLT-03 | LIM-03 |
| F. Chain parsers and review: Bitcoin | REV-07, PAR-05, PAR-13 | LIM-01 |
| F. EVM | REV-04, REV-05, REV-17, PAR-05, PAR-13 | LIM-01 |
| F. Off-chain venues | REV-06 | LIM-01 |
| F. Solana | REV-08, PAR-05 | LIM-01 |
| F. Algorand | REV-09, PAR-05 | LIM-01 |
| F. Review and signing | REV-01, REV-02, REV-03, REV-14 | LIM-01 |
| F. Address Book | REV-10, PAR-12 | |
| F. Manifests: coverage and unknown calls | CRY-16, PAR-05, REV-15 | |
| F. Bulk runs | FLW-06, FLW-07 | |
| G. Registry and updates | REG-01, REG-02, REG-03, REG-04, REG-05, REG-06, REG-07, REG-08, REG-09 | |
| H. Lumio | LUM-01, LUM-02, LUM-03, LUM-04, LUM-05, LUM-06, LUM-07, LUM-08, LUM-09, LUM-10, LUM-11, LUM-12, LUM-13, LUM-14, PAR-12 | LIM-07 |
| I. Native | SUP-08, PAR-10, INV-08, PRF-07 | LIM-07 |
| J. Manifests, build, release, CI | PLT-02, REL-01, REL-02, REL-03, REL-04, REL-05, REL-06, REL-07, REL-08, REL-09, REL-10, REL-11, REL-12, SUP-01, SUP-02, SUP-03, SUP-04, SUP-05, SUP-06, SUP-07, SUP-08, SUP-09, SUP-10, SUP-11, SUP-12, SUP-13, SUP-14, SUP-15, SUP-16 | LIM-07, LIM-10 |
| K. Debug surfaces | REL-04, PLT-13 | |
| L. Claims to test | DOC-01, DOC-02, DOC-03 | LIM-12 |

#### Old "5.4 Known Checks to Run First"

| Old item | Checks | Left open |
|---|---|---|
| No debug component in the release manifest or DEX | REL-01, REL-04, PLT-13 | |
| Manifest guards fail on a planted defect | SCN-02 | |
| Fuzz coverage | PAR-01, PAR-02, PAR-11 | LIM-01 |
| Fuzz cache | PAR-02, TST-01 | |
| On-disk names | DUR-03, DUR-04 | |
| Photo capture with and without a vault | GAT-07, GAT-08 | |
| Backup exclusion | PLT-01, PLT-02, REL-01 | LIM-03 |
| Header binding | VLT-01 | |
| Clock and boot count | VLT-06 | LIM-03 |
| Signature of the password result | TIM-01, TIM-02, TIM-03 | LIM-05 |
| Mnemonic strings | CRY-11, CRY-12 | LIM-04 |
| Biometric and credential changes | VLT-13, VLT-14, LOS-01, LOS-02 | LIM-03 |
| Map keys from 1000 | PAR-06 | |
| Algorand rekey, clawback, close address, group | REV-09 | |
| EVM types `0x03` and `0x04` | REV-04, REV-17 | |
| Bitcoin previous transactions and sighash types | REV-07 | |
| Solana lookup tables | REV-08 | |
| Emulator conditions | PLT-04, PLT-19, CRY-09 | |
| `comment-run.yml` and `codeql-command.yml` | SUP-09, SUP-10, GOV-01 | |
| `release.yml` guard before the secrets | REL-06, SUP-09 | |
| Accessibility and clipboard | PLT-07, PLT-08, PLT-11, PLT-12 | LIM-06 |

#### Old "5.5 Dependency Verification"

| Old item | Checks | Left open |
|---|---|---|
| A SHA-256 and a signature for each artifact | SUP-01, SUP-03 | LIM-07 |
| Keys only from the keyring, key servers off | SUP-01 | |
| No trusted-artifacts entry | SUP-01, SUP-02 | |
| Regeneration after a version change | SUP-04 | |

### 6.2 Old Section 6

#### Old "6. Attack Disciplines"

| Old item | Checks | Left open |
|---|---|---|
| One result per idea; not tried is a gap | Section 3.1 (`not checked`), INV-02 | LIM-01 |

#### Old "6.1 Physical-Possession Mnemonic Extraction"

| Old item | Checks | Left open |
|---|---|---|
| The goal: no path from the phone to the mnemonic | All of VLT, DUR, CRY, GAT and PLT; the stages below | LIM-01, LIM-03 |

#### Old "Stage 0: Triage and State Capture"

| Old item | Checks | Left open |
|---|---|---|
| Facts of the device | TST-06 (the emulator image in the job log) | LIM-03 |
| Vault file names, sizes and times | DUR-03, GAT-08 | LIM-03 (file times on a phone) |

#### Old "Stage 1: Locked Device and Boot State (P0)"

| Old item | Checks | Left open |
|---|---|---|
| Storage before the first unlock | PLT-20, PLT-16, VLT-12 | LIM-03 |
| Backup of the release build | PLT-01, PLT-02, REL-01 | LIM-03 |
| File modes | PLT-16 | LIM-03 |
| Notifications, app switcher, lock screen | PLT-04, PLT-05, PLT-09 | LIM-03 |

#### Old "Stage 2: Known Device Credential (P1)"

| Old item | Checks | Left open |
|---|---|---|
| The credential alone shows no vault data | GAT-01, VLT-13 | |
| A new biometric; the authentication window | VLT-13, LOS-01 | LIM-03 |

#### Old "Stage 3: Unlocked Device, No Passwords (P2, P3)"

| Old item | Checks | Left open |
|---|---|---|
| Every route from the cover | GAT-01 | LIM-12 |
| Home, lock paths, idle time | GAT-02, FLW-04 | |
| Gesture: space, count, rate | GAT-03, GAT-04 | LIM-06 |
| Password entry | GAT-05, GAT-06, PLT-08 | LIM-06 |
| App switcher on API 31 and 32 | PLT-04 | LIM-03 |
| Screen capture | PLT-04, PLT-05 | LIM-03 |
| Accessibility tree | PLT-11, PLT-12 | LIM-06 |

#### Old "Stage 4: Rollback and State Restore (P4, P5)"

| Old item | Checks | Left open |
|---|---|---|
| Snapshot and restore | VLT-05 | LIM-03 |
| One copy, or copies of different times | VLT-05, VLT-07 | |
| Clock, reboot, boot count | VLT-06 | LIM-03 |
| A stop at each step of a save | VLT-07, VLT-11 | |
| Accepted outcomes of a stop | LOS-04 | |

#### Old "Stage 5: Process Memory, Logs, and Dumps (P6)"

| Old item | Checks | Left open |
|---|---|---|
| Memory while open and after a wipe | CRY-11, CRY-12, FLW-04 | LIM-04 |
| Memory scan on a phone | CRY-11 | LIM-04 |
| Output of a crash | PLT-17, PLT-18, REL-02 | LIM-03 |
| No log calls in the release | REL-02, REL-11, PLT-17, PLT-18 | |

#### Old "Stage 6: Coercion and Duress Wipe (S5)"

| Old item | Checks | Left open |
|---|---|---|
| The commit replaces the old slot | DUR-01, DUR-08 | LIM-04 |
| Cleanup after a stop | DUR-02 | |
| The vault looks as if it never had a Duress Password | DUR-03, DUR-04 | LIM-04 |
| Only an unlock promotes; the gallery's gate | DUR-05, GAT-07 | |
| Promotion during a signature, an erase or a photo | DUR-07, VLT-11 | LIM-01 |
| Photos and videos saved twice | DUR-04 | |
| Record sizes and padding | DUR-03 | |
| Unlock timing | TIM-01, TIM-04 | LIM-05 |
| Files that differ when a decoy exists | DUR-03 | |
| The same in Lumio | DUR-06 | |

#### Old "Stage 7: Brute-Force Economics"

| Old item | Checks | Left open |
|---|---|---|
| Cost of one try | VLT-02 | LIM-11 |
| Code that runs as the app | VLT-10, CRY-15 | LIM-11 |
| Tries before the erase | VLT-08, VLT-16 | |
| Case (a), an honest counter | VLT-16 | LIM-11 |
| Case (b), a counter rolled back | VLT-05 | LIM-03 |
| Case (c), lowered KDF values | VLT-01, VLT-02 | |
| The assumption behind each case | DOC-03 | LIM-03 |
| The limit of the device binding | VLT-12, CRY-10, DOC-03 | LIM-11 |

#### Old "6.2 Cryptography Review, Line by Line"

| Old item | Checks | Left open |
|---|---|---|
| The vault key needs both factors | CRY-05, VLT-03 | |
| A label for each key and MAC | CRY-03, CRY-04 | |
| `Aead.kt`: IV, reuse, tag mismatch | CRY-02 | |
| `VaultLayout.kt`: lengths, comparison, slot match | VLT-03, PAR-09, CRY-06, TIM-03 | |
| `VaultHeader.kt`: every field under the MAC | VLT-01 | |
| `VaultHeader.kt`: Argon2 range | VLT-02 | |
| `Argon2Kdf.kt` | CRY-01, VLT-04, CRY-11 | LIM-07 |
| `VaultKeystore.kt` and `KeystorePolicy.kt` | CRY-09, CRY-10 | LIM-03 |
| Authentication and unlocked-device flag of each key | CRY-10, VLT-12, VLT-13 | LIM-03 |
| No weak random source | CRY-07, CRY-08 | |
| BIP39 | CRY-01 | |
| SLIP-10 and BIP32 | CRY-01 | |
| secp256k1 | CRY-13 | LIM-07 |
| Signing domain of each chain, `EIP712Domain` included | CRY-14 | |
| Secret lifetime | CRY-11, CRY-12 | LIM-04 |
| `BigInteger` on private scalars | CRY-17 | LIM-05 |
| Idea 1, a changed header byte | VLT-01, VLT-09 | |
| Idea 2, a foreign or older slot | VLT-03 | |
| Idea 3, KDF values at the floor | VLT-02 | |
| Idea 4, Unicode forms of a password | VLT-04 | |
| Idea 5, mnemonics of every length | CRY-01 | |
| Idea 6, a repeated random output | CRY-02 | |

#### Old "6.3 Android Platform Security"

| Old item | Checks | Left open |
|---|---|---|
| Release merged manifest | REL-01, PLT-03 | |
| Data extraction rules | PLT-02 | LIM-03 |
| Expected permissions | REL-01, INV-06 | |
| Exported activities, their extras, the benchmark build | REL-01, PLT-14, SUP-12 | |
| Backup, device transfer, private files | PLT-01, PLT-02, PLT-16 | LIM-03 |
| Keystore level, aliases, reset, system update | CRY-09, CRY-10, VLT-11 | LIM-03 |
| Secure window on every screen, dialog and popup | PLT-04, PLT-05 | LIM-03 |
| Notifications, shortcuts, widgets, share targets, aliases | PLT-09, GAT-10 | |
| Clipboard | PLT-07, PLT-08 | LIM-06 |
| Keyboard flags | GAT-05 | LIM-06 |
| TalkBack, launch mode, task affinity | PLT-11, INV-05 | LIM-06 |
| Sandboxes hold nothing | PLT-03, PAR-04 | LIM-03 |
| Idea 1, crafted extras | PLT-14, REL-01 | |
| Idea 2, a second app | REL-01, PLT-14, PLT-16 | LIM-06 |
| Idea 3, binding to the sandbox services | PLT-03, REL-01 | LIM-03 |
| Idea 4, Keystore aliases | CRY-10, VLT-11 | LIM-03 |

#### Old "6.4 Input Fuzzing of Parsers"

| Old item | Checks | Left open |
|---|---|---|
| The list of parsers | PAR-11 | |
| Seed replay | PAR-01 | |
| Size, depth and time limits | PAR-03 | |
| Crash files and slow units | PAR-02 | LIM-01 |
| Allocation from a length field | PAR-09 | LIM-12 |
| Every error is a refusal | PAR-04, PAR-05, PAR-08 | |
| Duplicate keys and key order | PAR-06 | |
| Unknown fields | PAR-06 | |
| Number ranges and text | PAR-07, REV-13 | |
| Idea 1, longer fuzzing and sanitizers | PAR-02, PAR-10 | LIM-01 |
| Idea 2, valid structure with changed meaning | PAR-08, REV-01, REV-02 | LIM-01 |
| Idea 3, independent implementations | PAR-13, CRY-13 | LIM-01 |
| Idea 4, oversized and nested QR frames | PAR-03, PLT-03, LOS-03 | LIM-03 |
| Idea 5, a parser process that stops | PAR-04 | |

#### Old "6.5 Transaction Display Integrity (Shown Equals Signed)"

| Old item | Checks | Left open |
|---|---|---|
| Method: rows against the signed bytes | REV-01, REV-02 | LIM-01 |
| Method: the real screen | REV-14, TST-06 | LIM-03 |
| Amounts, addresses, chain, fee, nonce, network | REV-01, REV-02 | |
| Dangerous fields warn | REV-04, REV-05, REV-06, REV-07, REV-08, REV-09 | LIM-01 |
| Token decimals and registry changes | REV-13, REG-05, REG-09 | |
| Off-chain venue data | REV-06 | LIM-01 |
| Address Book names | REV-10, REV-12 | |
| An address on every screen that names a party | REV-11, REV-12 | |
| PSBT values, fee and change | REV-07 | |
| The same hash at the hold | REV-14 | |
| A review bound to its request, in both apps | REV-03, REV-16 | |
| Requests that cannot be decoded | REV-15 | |
| Idea 1, extra map keys | PAR-06 | |
| Idea 2, labels that disagree | REV-01, REV-10 | |
| Idea 3, a hidden call in a batch | REV-05, REV-09 | LIM-01 |
| Idea 4, units and chains | REV-13, CRY-14 | |
| Idea 5, a request swapped during review | REV-03 | |

#### Old "6.6 Business Logic and State Machines"

| Old item | Checks | Left open |
|---|---|---|
| Each machine as a table; a guard per step | FLW-01 | LIM-12 |
| `seedBackedUp` | FLW-02 | |
| Shared state | FLW-03 | LIM-01 |
| Re-entry; sessions after a lock, erase or restart | FLW-04, FLW-05 | |
| Idea: racing unlocks | VLT-09, VLT-11, DUR-07 | LIM-01 |
| Idea: an interrupted signature | FLW-05 | |
| Idea: an erase during a signature | VLT-11, DUR-07 | LIM-01 |
| Idea: an older registry package | REG-02 | |
| Idea: a split bulk run | FLW-06 | |
| Idea: the Duress Password during other work | DUR-02, DUR-07 | LIM-01 |

#### Old "6.7 Supply Chain and Build Release"

| Old item | Checks | Left open |
|---|---|---|
| Verification metadata covers the release | SUP-01, SUP-02, SUP-03, SUP-04 | LIM-07 |
| Wrapper, version catalogue, NDK | SUP-05, SUP-06, SUP-07 | |
| Brotli sources | SUP-08 | |
| Pinned actions, least privilege, no stored credentials | SUP-09, GOV-01 | |
| Actions settings | GOV-01 | LIM-10 |
| Release path | REL-05, REL-06, REL-07, REL-09, REL-12, GOV-03 | |
| Rebuild and compare | REL-05 | LIM-07 |
| Comment and `workflow_run` triggers | SUP-10 | |
| Caches; debug and benchmark artifacts | SUP-09, SUP-11, SUP-12 | |
| Dependency graph and SBOM | SUP-16, SCN-11 | LIM-08 |
| Protection of the `release` environment | GOV-04, GOV-05 | LIM-10 |
| Idea: a replaced dependency | SUP-01, SUP-03 | |
| Idea: a tag off `master` | REL-06, GOV-03 | |
| Idea: comment-triggered workflows | SUP-10 | |
| Idea: the version code of a shallow clone | REL-12 | |

#### Old "6.8 Privacy Leaks Before Unlock"

| Old item | Checks | Left open |
|---|---|---|
| Label, icons, names and strings before the gesture | GAT-09, GAT-10 | |
| Cover messages for scanned codes | GAT-09, GAT-10 | |
| Names and sizes in photo storage | DUR-04, PLT-16 | LIM-04 |
| Gallery texts with and without a vault | GAT-07 | |
| Promotion at the gallery's gate | DUR-05 | |
| Presence of the gallery's gate | GAT-07 | |
| Reaction time of the gesture | GAT-03 | LIM-05 |
| Idea: what another app or an observer sees | GAT-10, PLT-09 | LIM-06 |

#### Old "6.9 Side Channels and Timing"

| Old item | Checks | Left open |
|---|---|---|
| Password check: right, wrong, decoy | TIM-01, TIM-03 | LIM-05 |
| Save pattern (item 12) | TIM-02 | |
| Slot match | TIM-03 | LIM-05 |
| Gesture reaction | GAT-03 | LIM-05 |
| Wait or reject | GAT-11, VLT-06 | |
| Keystore call time | TIM-01 | LIM-05 |
| Signing time and time per key press | CRY-17, GAT-05 | LIM-05 |
| Hardware step of each password check | TIM-01, TIM-03 | LIM-05 |
| Statistics over many samples | TIM-04 | LIM-05 |

#### Old "6.10 Denial of Service Leading to Loss"

| Old item | Checks | Left open |
|---|---|---|
| Every erase call and its trigger | LOS-01 | LIM-12 |
| Benign triggers | LOS-02, VLT-06, VLT-14 | LIM-03 |
| Sandbox crash, failed update, flood of requests | LOS-03, PAR-04, REG-02 | |
| Each trigger is documented for the owner | LOS-01, LOS-04 | |
| Ideas: repeated crashes, long input, a full disk, a changed credential | LOS-02, LOS-03, PAR-03, VLT-13 | LIM-01, LIM-03 |

#### Old "6.11 Lumio Compromise Impact"

| Old item | Checks | Left open |
|---|---|---|
| No wallet key in Lumio | LUM-01 | LIM-02, LIM-04 |
| In-app browser, provider and trading key | LUM-02, LUM-03, LUM-04, LUM-05 | LIM-07 |
| Listing texts and address disclosure | LUM-09 | LIM-06 |
| What watch-only data reveals | LUM-08, LUM-10, LUM-14, PLT-16 | |
| Lensly never decodes a pairing | LUM-13 | |
| Every request is reviewed on Lensly | LUM-04, REV-01, REV-03 | |
| Registry trust | REG-01, REG-02 | |
| Address Book entries of a pairing | PAR-12, REV-10 | |
| No dependence on Lumio's text; RPC endpoints; cleartext; user certificates | REV-02, LUM-06, LUM-07, LUM-08 | |
| Idea: a hostile Lumio | PAR-06, PAR-08, REV-01, REV-03 | LIM-01 |
| Idea: a replaced pairing | PAR-12, REV-10 | |
| Idea: extra map keys that name a recipient | PAR-06 | |

### 6.3 Old Variants, Scenarios and Later Sections

| Old item | Checks | Left open |
|---|---|---|
| P0, off or locked | VLT-12, PLT-01, PLT-02, PLT-09, PLT-20 | LIM-03 |
| P1, device credential known | VLT-13, GAT-01 | LIM-03 |
| P2, unlocked | GAT-01, GAT-05, PLT-04, PLT-08, PLT-11 | LIM-06 |
| P3, gesture known | GAT-03, GAT-11, VLT-09 | LIM-06 |
| P4, rooted later | VLT-05, VLT-06, VLT-07 | LIM-03, LIM-11 |
| P5, older copy of the storage | VLT-05, REG-02 | LIM-03 |
| P6, access to the process | CRY-11, CRY-12, PLT-17, REL-01 | LIM-04 |
| S1, hostile Lumio | PAR-06, REV-01, REV-03, LOS-03 | LIM-01 |
| S2, hostile QR | PAR-03, PAR-04, PLT-03, LOS-03 | LIM-01 |
| S3, malicious registry package | REG-01, REG-02, REG-03, REG-04, REG-05 | |
| S4, supply chain and build | SUP-01, SUP-09, REL-05, REL-08, GOV-04 | LIM-07 |
| S5, coerced user | DUR-01, DUR-02, DUR-03, DUR-04, DUR-05 | LIM-04, LIM-06 |
| S6, watching the screen | PLT-04, PLT-05 | LIM-06 |
| S7, clipboard | PLT-07, PLT-08 | LIM-06 |
| S8, accessibility service | PLT-11, PLT-12 | LIM-06 |
| S9, malicious keyboard | GAT-05 | LIM-06 |
| S10, other installed apps | REL-01, PLT-03, PLT-14, PLT-16 | LIM-06 |
| S11, hostile site in Lumio's browser | LUM-02, LUM-03, LUM-04, LUM-05 | LIM-07 |
| Old 7.4, regressions | TST-04, TST-05 | |
| Old 7.5, accepted results | LOS-04, PRF-06 | |

### 6.4 Checks the Offensive Playbook Lacks

| Checks | What they add |
|---|---|
| INV-03, INV-04, INV-06, INV-07 | Every change since the last audit came through a green pull request, and no guard or allow-list was loosened on the way |
| GOV-02, GOV-06, GOV-07, GOV-08, GOV-09, GOV-10 | Branch protection, immutable releases, secret scanning, private reporting, a decision for each alert, code owners |
| SCN-01, SCN-02 | All static guards, and proof that each one still catches a planted defect |
| SCN-03, SCN-04, SCN-05 | Secrets and mnemonics in the whole history, not only in new commits |
| SCN-06, SCN-07, SCN-08, SCN-09, SCN-10, SCN-11 | Known vulnerabilities, CodeQL, lint and dependency review, with the age of their data and the reason for each suppression |
| SUP-02, SUP-13, SUP-14, SUP-15 | No switch that turns verification off, no third-party Rust crate, no new Java source, a waiting time for new versions |
| REL-03, REL-07, REL-10 | No network library in Lensly, the approved signing script, the read-back of each published release |
| VLT-09, VLT-13, VLT-15 | Threat items 18 and 19, which the old list ends before, and one test for each item |
| VLT-10, CRY-15 | A closed list of the code that may call the vault, stretch a password or reach a raw key |
| VLT-16 | An upper bound for the chance of a right guess, from two constants |
| PLT-06, PLT-10, PLT-15 | Covering windows, immutable pending intents, no code loaded at run time |
| PAR-08, PAR-13 | Generated requests against the chain parsers, and the Kotlin parsers against the proved Rust code |
| REV-01, REV-02 | The comparison of old 6.5 as tests: a field in no row blocks the review, and the signed bytes are rebuilt from the row texts |
| LUM-02, LUM-07, LUM-11, LUM-12 | Web view settings, custom certificate trust, data of released versions, raw SQL |
| PRF-01, PRF-02, PRF-03, PRF-04, PRF-05, PRF-06, PRF-07, PRF-08, PRF-09, PRF-10 | Machine-checked proofs, their open gaps, the ban on `unsafe`, and limits that the compiler enforces |
| TST-01, TST-02, TST-03, TST-06 | The evidence itself: tests that ran, none switched off, none skipped in silence |
| DOC-01 | Each security claim of the documentation has a check, or fails |

## 7. What a Defensive Check Cannot Prove

A pass shows that a named protection was in place at `COMMIT` and gave the stated result. It does not show that nobody can get past it: this audit attacks nothing. A report with only passes does not mean that AirVault is secure, and the report says so in its first lines.

| ID | What stays open | Why |
|---|---|---|
| LIM-01 | That no defect exists, and that no protection can be passed. | A test covers the cases someone wrote, and a fuzz run covers the inputs it reached. A race can hide from both. Nobody tried to break anything |
| LIM-02 | That a guard or a named search sees every form of a pattern. | Both match text. `scripts/ci/README.md` lists known blind spots. Reflection, a renamed helper or generated code can pass |
| LIM-03 | How a real phone behaves: keys in secure hardware, a restore of old storage, file encryption before the first unlock, the isolated process, screen protection, the backup tools of each maker. | Unit tests use fakes, and an emulator has no secure hardware |
| LIM-04 | That no copy of a secret stays in memory or in flash storage. | The runtime can copy an array when it moves it, a `String` cannot be zeroed, and flash storage can keep an old block |
| LIM-05 | That response times reveal nothing. | The TIM checks compare the work that is done. They do not measure a phone |
| LIM-06 | What people and other apps do: an observer, a camera, a coerced owner, a hostile keyboard or accessibility service. | The code can only reduce what they see |
| LIM-07 | That third-party code and build tools are honest and free of defects. | Checksums and signatures show the origin of a file, not its quality. Two equal builds show that the build is repeatable, not that the compiler is honest |
| LIM-08 | That no dependency has a vulnerability. | A scanner knows only published ones, and its data is always behind |
| LIM-09 | Anything outside the statement and the bounds of a proof. | A Kani or Lean result holds for its model, its input sizes and its assumptions. The link between Kotlin and Rust rests on differential tests |
| LIM-10 | Any setting before or after the moment it was read. | An administrator can change it at any time |
| LIM-11 | The strength of a password that a person chose, and the cost of guessing for code that already runs as the app. | The 40-bit floor is an estimate, and the failure counter is enforced by the app itself |
| LIM-12 | That a reader saw everything. | A Review check depends on who reads. The second reader makes a mistake less likely, not impossible |

Some of these questions need other work: a device lab for LIM-03 to LIM-05, longer fuzzing for LIM-01, an outside reviewer for LIM-07 and LIM-12. That is a separate decision of the project. This playbook neither orders nor describes it.

## 8. Report

The report stays in `REPORT_DIR`, outside the repository.

```text
# AirVault Defensive Audit Report

Commit: <COMMIT>          Base: <BASE>          Date: <RUN_DATE>
Playbook revision: <n>    Areas: <AREAS>
Reader: <person, or agent and model>    Second reader: <person, or agent and model>

## Result
Pass <n>, fail <n>, not checked <n>, total <rows of section 5 in AREAS>.
This audit attacked nothing. A pass does not show that a protection cannot be broken.

| Area | Pass | Fail | Not checked | Area passes |

## Failed Checks
| ID | What was found | Evidence | What it puts at risk | Where else (search and result) | Reported as |

## Not Checked
| ID | Reason | What would answer it |

## Changes Since BASE
One line for each changed allow-list, guard, suppression, dependency, trusted key and setting.

## Passed Checks
| ID | Evidence |

## Limits
Each limit of section 7 that applies, with the passed checks it applies to.

## Proposed Checks
| Question | Kind | Evidence that would answer it | Why no existing row covers it |
```

- The three counts add up to the number of rows. A missing row is `not checked`, never left out.
- A failed check that could help an attacker goes only to the private form in `SECURITY.md`. Any other failed check becomes an issue.
- The report does not use the words secure, safe or proven for an app. It names the check and its result.
- A fix ships with a test that fails without it. The next audit runs the failed check again at the new commit.

## 9. Self-Check

Run this at the start of each audit (INV-02) and in every pull request that changes this file. Every line it prints is a mistake in this file.

```bash
P=docs/auditing-airvault-defensive.md O=docs/auditing-airvault.md
ids() { grep -owE '[A-Z]{3}-[0-9]{2}' | sort -u; }

# Every path exists.
grep -oE '[A-Za-z0-9_.-]+(/[A-Za-z0-9_.-]+)+\.(kts?|xml|yml|sh|py|rs|toml|txt|md|pro|sha256|properties)' "$P" | grep -vE '(^|/)build/' | sort -u |
  while IFS= read -r p; do [ -e "$p" ] || echo "no such path: $p"; done

# Every test class and Kotlin file exists.
grep -owE '[A-Z][A-Za-z0-9]+(Test|\.kt)' "$P" | sed 's/\.kt$//' | sort -u |
  while IFS= read -r c; do [ -n "$(git ls-files "*/$c.kt")" ] || echo "no such file: $c.kt"; done

# Every heading of old sections 5 and 6 is mapped.
awk '/^## 5\./{on=1} /^## 7\./{on=0} on && /^##/{sub(/^#+ /,""); print}' "$O" |
  while IFS= read -r h; do grep -qxF "#### Old \"$h\"" "$P" || echo "not mapped: $h"; done

# Every used ID is defined once, and every check appears in section 6.
rows() { sed '/^## 6\./,/^## 7\./d' "$P" | grep -oE '^\| [A-Z]{3}-[0-9]{2} \|'; }
rows | sort | uniq -d | sed 's/^/defined twice: /'
comm -23 <(ids < "$P") <(rows | ids) | sed 's/^/not defined: /'
comm -13 <(sed -n '/^## 6\./,/^## 7\./p' "$P" | ids) <(rows | ids) | grep -v '^LIM' | sed 's/^/not in section 6: /'

# Every named search exists.
sed -n '/^## 5\./,/^## 6\./p' "$P" | grep -oE '([Ss]earch `|grown )[a-z-]+' | sed 's/.*[ `]//' | sort -u |
  while IFS= read -r n; do grep -qE "^ *$n\)" "$P" || echo "no such search: $n"; done
```

## 10. Maintenance

- A pull request that renames or removes a test, guard, script, workflow step or setting named here updates the row in the same pull request.
- A new parser, key, permission, exported component, workflow trigger or screen that shows vault data needs a row, or a named search that finds it.
- A change to section 5 or 6 of `docs/auditing-airvault.md` needs a mapping row in section 6.
- A fixed finding gets its regression test first. It gets a row here only when no row covers its class. The row names the test and describes no attack.
- An ID is never given to another check. A removed check stays in the revision history with its reason.
- This file is public. It holds no audit result, no unfixed finding, no advisory text and no input that breaks something.

### Revision History

| Revision | Date | Change |
|---|---|---|
| 1 | 2026-12-27 | First version, mapped to revision 14 of `docs/auditing-airvault.md` |
