# Releasing

GitHub Actions builds, signs and publishes every release: `.github/workflows/release.yml`. Nothing is built or uploaded from a
laptop, and the signing keys never enter the repository.

## Cut a Release

1. Set `versionName` in `app/build.gradle.kts` (Lensly) or `lumio/build.gradle.kts` (Lumio), and merge that change to master.
2. Tag the master commit you are releasing, then push only that tag:

   ```sh
   git tag lensly-v1.3.0      # or lumio-v1.1.0
   git push origin lensly-v1.3.0
   ```

3. The workflow runs these jobs on separate runners:
   - `build` builds `:app:assembleRelease` or `:lumio:assembleRelease` with R8. It has no secrets and read-only permissions, and
     uploads the unsigned APK with its SHA-256 and the release SBOM. Before Gradle runs, `scripts/ci/install-ndk.sh` installs the NDK
     from its archive and fails unless the archive has the SHA-256 the script records (#3826).
   - `rebuild` runs the same steps as `build` on a fresh runner of its own, with no cache, no artifact and no secrets, and reports the
     SHA-256 of the unsigned APK it built. It uploads nothing.
   - `verify_rebuild` fails unless `build` and `rebuild` reported the same SHA-256. Nothing is signed after it fails.
   - `sign_lensly` or `sign_lumio` (the one for the tag) needs `build`, `rebuild` and `verify_rebuild`, and runs no Gradle. It checks the APK against that SHA-256, refuses version
     code 1, then aligns and signs it with the keystore of the `release` environment, using `scripts/ci/sign-release.sh`.
   - `approve_publish` waits for the approval of the `release` environment after the sign job's, and does nothing else: it has
     no permissions and runs no code (#3827).
   - `publish` runs only after `approve_publish`. It is the one job that writes a release. It reads no secret and has no
     environment, so the keystore secrets never reach it. It verifies the signed APK against the app's pinned signing-certificate
     digest and creates a GitHub release with the APK, `SHA256SUMS`, a build provenance attestation, the SBOM `<tag>-sbom.json`,
     and the APK and signing-certificate SHA-256 digests in the notes. `gh release create` makes a draft, attaches every asset to
     it, then publishes it. The last step, `scripts/ci/check-published-release.sh`, checks the published release (see Release
     Immutability).

The SBOM lists the libraries of the app's `releaseRuntimeClasspath`, as CycloneDX 1.5 JSON, written by
`scripts/ci/release-sbom.py` from Gradle's dependency report. Its `metadata.properties` records the commit the tag points at under
`git:commit`, so `jq -r '.metadata.properties[] | select(.name == "git:commit") | .value' lensly-v1.3.0-sbom.json` must print the
tag's commit.

The workflow fails before it builds if the tag version differs from the module's `versionName`. A version that starts with `0.`
or has a suffix such as `-rc.1` is published as a prerelease. Lensly's APK must not request `android.permission.INTERNET`, so
the workflow fails if it does.

The version code is the commit count of HEAD, so the workflow clones the full history. Do not change its `fetch-depth`.

The release notes come from `.github/release-notes/lensly.md` and `.github/release-notes/lumio.md`.

## Pinned Build Tools

- **Android build-tools.** `ANDROID_BUILD_TOOLS_VERSION`, the one `env` key of `release.yml`, names the build-tools version
  whose `zipalign`, `apksigner` and `aapt2` sign the APK (`scripts/ci/sign-release.sh`) and check it in `publish`. When
  the runner image does not install that version, the sign job or `publish` fails and names it. A new version is a reviewed
  change of that line.
- **NDK.** `scripts/ci/install-ndk.sh` records the NDK version, its linux archive and the archive's SHA-256. The build and
  rebuild jobs download that archive from `dl.google.com`, refuse any other hash and replace the runner image's copy with it.
  `scripts/ci/check-workflow-guards.sh` fails a pull request whose `ndkVersion` in `app/build.gradle.kts` or
  `lumio/build.gradle.kts` differs from the version the script records. To change the NDK, download the new archive, check
  its SHA-1 against the `ndk;<version>` entry of `https://dl.google.com/android/repository/repository2-3.xml`, and record
  its SHA-256 in the script.

## Release Immutability

Release immutability is a repository setting (Settings > General > Releases). No workflow token can read that setting (the API
needs admin access), so `publish` cannot refuse before it publishes. Its last step reads the published release instead. A
release that is not immutable, or whose assets are not exactly the verified files with the same SHA-256, is deleted again and the
job fails. The tag stays, so once immutability is on, a new run of `publish` can create the release. A release that cannot be
read, a draft, or an asset with no digest fails the job without deleting anything. GitHub documents what immutability locks and
what it leaves open:

- Locked once the release is published: every attached asset (no change, no deletion) and the tag (no move, no deletion while
  the release exists). A deleted immutable release's tag name cannot be used again.
- Not locked: the title, the release notes (which state the APK and certificate SHA-256), and the prerelease and latest marks.
  A token with `contents: write` can still edit those or delete the whole release.
- Not locked: a draft. Between the draft and the publication, inside `gh release create`, a token with `contents: write`
  can change the draft's assets. The last step of `publish` compares the published assets with the verified files, so such a
  change fails the job and the release is deleted (an immutable release's tag name cannot be used again).

Every job outside `release.yml` that has `contents: write` in a workflow with `workflow_dispatch` runs only for master
(`nightly.yml` `screenshots`, `dependency-graph.yml` `submit`), and the guard requires that. These conditions sit in the
workflow files, so they hold for runs of master's files only. A branch that edits a workflow runs its own copy and can ask for
`contents: write`. For such a run, release immutability is what keeps a published asset from changing, and nothing in this
repository stops it from editing the notes or deleting a release.

## Signing Secrets

The four secrets are secrets of the `release` environment (Settings > Environments > release), not repository secrets. The
environment allows deployments only from the tags `lensly-v*` and `lumio-v*`, so a workflow pushed on any branch cannot read
them. Do not add them as repository secrets: every workflow run on a branch would receive those. The sign jobs read them and
never print them, and each sign job gets the two secrets of its own app only.

| Secret | Contents |
| --- | --- |
| `LENSLY_KEYSTORE_B64` | The Lensly keystore, base64 encoded (`base64 -i lensly.keystore`). Its key alias is `lensly`. |
| `LENSLY_KEYSTORE_PASS` | The Lensly keystore password, with no trailing newline. The key password must be the same. |
| `LUMIO_KEYSTORE_B64` | The Lumio keystore, base64 encoded. Its key alias is `lumio`. |
| `LUMIO_KEYSTORE_PASS` | The Lumio keystore password, with no trailing newline. The key password must be the same. |

`scripts/ci/check-workflow-guards.sh` fails a pull request when a sign job does not need `build`, `rebuild` and `verify_rebuild`, when
a job that reads one of these secrets lacks `environment: release`,
has more than `contents: read`, names Gradle, reads the secrets of both apps, or has any step other than these seven, in this order:
a checkout pinned by SHA, the refusal of a tag that is not on master, the check of the signing script against the `release`
environment variable `SIGN_SCRIPT_SHA256`, `actions/download-artifact` of the unsigned APK,
`bash scripts/ci/sign-release.sh`, the keystore cleanup and `actions/upload-artifact` of the signed APK. Changing a sign job
means changing the allowlist in the guard (`SIGN_STEPS`) in the same pull request. Changing `scripts/ci/sign-release.sh`
needs the same scrutiny, because it runs with the signing secrets: it takes two pull requests and an update of the `release`
environment variable `SIGN_SCRIPT_SHA256` by a maintainer, as `scripts/ci/README.md` describes (#3651).

The guard holds `rebuild`, and `build` without its upload, to an allow-list, so no cache, artifact or output of another job or run
reaches the rebuild. `rebuild` has only the job keys `name`, `runs-on`, `timeout-minutes`, `permissions`, `outputs` and
`steps`. Each step is a run step or one of `actions/checkout`, `actions/setup-java` and `gradle/actions/setup-gradle`, pinned by
SHA, with exactly the inputs of `REBUILD_ACTIONS` (`cache-disabled: true` for Gradle, no cache input for Java). The only expressions
are `github.ref_name` and step outputs, and the only runner variables are `GITHUB_OUTPUT`, `GITHUB_SHA` and `GITHUB_REF_NAME`.
A new action, input, expression or variable in the release build means changing that list in the same pull request.

## What the Build and Sign Split Protects

The split keeps the signing keys away from project build code. Gradle, the build plugins and every dependency run in the `build`
job, which has no secrets. A sign job reads the keys but runs no Gradle and only the allowlisted steps above (its one script is
`scripts/ci/sign-release.sh`), so a poisoned dependency or build script cannot read a keystore.

The rebuild match protects the APK against one tampered build runner, and nothing more:

- The `build` job controls both the unsigned APK and the SHA-256 it reports. The sign job compares the two, which catches a
  swap in transit. `verify_rebuild` compares that SHA-256 with the one `rebuild` computed from the same commit on a second runner,
  so a runner that changed the APK, or reported a hash of its own, is caught and nothing is signed.
- Malicious code in the commit's own source or in a dependency it resolves is not caught: both runners build it, both APKs carry
  it, and the hashes match. The sign job signs that APK.
- The match needs a build whose bytes do not depend on the build folder. `app/src/main/cpp/CMakeLists.txt` maps the source and
  build folders to `.` and uses a content build id; `scripts/ci/check-workflow-guards.sh` fails a pull request that removes
  those flags, and `scripts/ci/check-reproducible-build.sh` builds both APKs twice and compares them, by hand or in the scheduled `reproducible`
  job of `nightly.yml`, which opens an issue when they differ. A build from a git worktree differs from a fresh clone of the same commit in
  `META-INF/version-control-info.textproto` alone, so it does not match the release APK: check a release only against a fresh
  clone. The nightly check builds both sides in worktrees, so it compares them with each other and cannot see this difference.
- `aapt2`, `zipalign` and `apksigner` parse that APK. A malicious APK reaches those tools on the runner
  that holds the keys.
- The `publish` job checks, with the pinned build-tools, that the APK is signed with the v2 and v3 schemes by a single certificate,
  and fails unless that certificate's SHA-256 digest equals the expected digest pinned for the tagged app in `release.yml`
  (`EXPECTED_CERT_SHA256_LENSLY` or `EXPECTED_CERT_SHA256_LUMIO`). `scripts/ci/check-release-cert.sh` hashes the DER bytes of the
  one PEM certificate that `apksigner verify --print-certs-pem` prints, refuses v3.1 and v3.2 key rotation/hybrid signing and
  multiple signers, and never reads a digest line from apksigner's free-form signer text, where a crafted certificate subject (DN)
  can inject newlines and fake lines. A different single certificate fails too, so the release notes name only the expected key's
  digest. Both pins equal the signing-certificate SHA-256 digest every published release reports. The guard
  `scripts/ci/check-workflow-guards.sh` pins the same two digests and runs the step and the script against real build-tools 37.0.0
  outputs for the published certificates, a rotated APK, a two-signer APK and a rotated APK whose crafted DN injects a pinned
  digest line, plus synthetic v3.2, signer-count and extra-certificate-block outputs.

What keeps the source and its dependencies honest is review: only commits on master are released, and the refusal step refuses a
tag whose commit is not.

Keep the keystore files and their passwords in a password manager or another secure store, never in the repository, a
release note, an issue or a pull request. A lost keystore means installed copies can never be updated, because Android
accepts an update only when it carries the same signing key.
