#!/usr/bin/env bash
# Runs one CI step (scripts/ci/README.md). ci.yml runs the gate steps in this order, in one job: static, manifest, compile, unit,
# fuzz. nightly.yml runs lint, apk and android-tests. Every Gradle call runs --offline except `resolve`, the one online step, and
# none runs --continue: the first failing task stops the step, and a test task stops at its first failing test (--fail-fast).
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$ROOT"

usage() {
    cat >&2 <<'USAGE_END'
usage: scripts/ci/run-step.sh <step>

steps:
  resolve        the one online step: ./gradlew resolveAll, retried only on network errors
  static         no Gradle: bash -n on every script, the test-network, workflow, cleartext, Java-source, release-log-identifier, short-address, mnemonic, vault-entry-caller, unlock-stretch, key-access-caller and chain-dependency guards, the vendored brotli checksums, the guard self-test
  manifest       merged manifests: no INTERNET or ACCESS_NETWORK_STATE in :app, Lumio's allow-list, OkHttp off :app's release classpath
  compile        the main and unit-test code of :app, :lumio, :shared and of every pure JVM module with tests
  unit           every unit test except the Roborazzi pixel tests of :app and :lumio and the fuzz targets
  fuzz           the Jazzer seed replays (app.lensly.fuzz.*), in their own JVM with -PfuzzLane
  kani           the Kani proofs of the Rust islands in parallel, without the slow harnesses in islands/kani-nightly.txt and the heavy
                 ones in islands/kani-heavy.txt; no Gradle; ci.yml runs it only when islands/ or its scripts changed, and it fails when cargo kani lists a harness that islands/kani-gate.txt does not name
                 or when the proofs take longer than KANI_GATE_BUDGET_SECONDS
  kani-nightly   the slow Kani proofs that islands/kani-nightly.txt lists, KANI_NIGHTLY_JOBS at a time (nightly.yml, after kani)
  kani-heavy     the heavy Kani proofs that islands/kani-heavy.txt lists, one at a time, on a machine with 32 GB or more; no workflow runs it
  lean           the Lean 4 proofs of islands/lean/: the FS-658 ceilings the Kani proofs build on, the FS-656 texts, and the FS-660 describers' effect choice;
                 no Gradle; ci.yml runs it on every push, and nightly.yml before kani
  lint           lintReportDebug of the main sources of :app, :lumio and :shared (nightly)
  apk            the Lumio debug APK, :lumio:assembleDebug (nightly)
  android-tests  androidTest and benchmark compile of :app and :lumio (nightly)
USAGE_END
}

if [ "$#" -ne 1 ]; then
    usage
    exit 2
fi
step="$1"

gradle() {
    ./gradlew --offline "$@"
}

# The pure JVM modules with a src/test set, as Gradle paths (core/model becomes :core:model).
jvm_test_modules() {
    find core chains abi tools -type d -path '*/src/test' -not -path '*/build/*' | sort \
        | sed -e 's#/src/test$##' -e 's#/#:#g' -e 's#^#:#'
}

# Runs one online Gradle call. Network errors are retried, because a dropped connection is not a defect. Any other failure
# fails at once: retrying a verification only hides it. An unreachable repository shows as "Could not find ... Searched in the
# following locations", so that message counts as a network error too.
online() {
    local attempt log
    for attempt in 1 2 3; do
        log="$(mktemp)"
        if "$@" 2>&1 | tee "$log"; then
            rm -f "$log"
            return 0
        fi
        if ! grep -q -E 'Could not GET|Could not HEAD|Connect timed out|Read timed out|Connection reset|failed: timeout|Received status code|status code (429|50[0-9])|Searched in the following locations|Could not parse POM' "$log"; then
            rm -f "$log"
            echo "run-step: $1 failed without a network error, so it is not retried" >&2
            exit 1
        fi
        rm -f "$log"
        echo "::warning::run-step: $1 hit a network error (attempt $attempt of 3); retrying in 30 s"
        sleep 30
    done
    echo "run-step: $1 failed after 3 attempts" >&2
    exit 1
}

# A configuration-cache store resolves the plugins' detached configurations (AGP's aapt2, KSP's symbol processor), which no
# project lists. The offline steps store the same entries, so their stores need those artifacts cached. A dry run with the
# configuration cache on stores the entry, online, for the tasks the offline steps run.
prime_tasks=(
    :app:testDebugUnitTest :app:processReleaseMainManifest :app:verifyRoborazziDebug
    :app:compileDebugAndroidTestKotlin :app:compileBenchmarkKotlin :app:compileBenchmarkAndroidTestKotlin
    :lumio:testDebugUnitTest :lumio:verifyRoborazziDebug :lumio:compileDebugAndroidTestKotlin :lumio:compileBenchmarkKotlin
    :lumio:assembleDebug :shared:testDebugUnitTest :vault:testDebugUnitTest :vault-gate:testDebugUnitTest lintDebug
)

run_resolve() {
    online ./gradlew --no-configuration-cache resolveAll
    online ./gradlew --dry-run --configuration-cache "${prime_tasks[@]}"
}

run_static() {
    local scripts=0 script
    while IFS= read -r script; do
        bash -n "$script"
        scripts=$((scripts + 1))
    done < <(find "$ROOT/scripts" -type f -name '*.sh' | sort)
    echo "run-step: bash -n passed for $scripts script(s)"
    scripts/ci/check-test-network.sh
    scripts/ci/check-mnemonics.sh
    scripts/ci/check-cleartext-sources.sh
    scripts/ci/check-java-sources.sh
    scripts/ci/check-release-log-identifiers.sh
    scripts/ci/check-address-short.sh
    scripts/ci/check-vault-entry-callers.sh
    scripts/ci/check-unlock-stretch.sh
    scripts/ci/check-key-access-callers.sh
    scripts/ci/check-chains-dependencies.sh
    scripts/ci/check-fs-claims.sh
    # The vendored brotli tree matches the checksums recorded for upstream v1.2.1 (app/src/main/cpp/brotli/UPSTREAM.sha256).
    (cd app/src/main/cpp/brotli && shasum -a 256 -c --quiet UPSTREAM.sha256)
    scripts/ci/check-workflow-guards.sh
    scripts/ci/selftest-guards.sh
}

run_manifest() {
    # The merged debug manifests of :app and :lumio (check-manifest.sh runs its own Gradle task, offline).
    scripts/ci/check-manifest.sh
    # Lensly (:app) is offline in release too. check-manifest.sh reads only the debug merge, so the release merge is read here.
    gradle :app:processReleaseMainManifest
    local merged
    merged="$(find app/build/intermediates -path '*merged_manifest*/release/*' -name AndroidManifest.xml | head -n 1)"
    if [ -z "$merged" ]; then
        echo "error: merged release manifest of :app not found under app/build/intermediates" >&2
        exit 1
    fi
    for permission in android.permission.INTERNET android.permission.ACCESS_NETWORK_STATE; do
        if grep -q "\"$permission\"" "$merged"; then
            echo "error: $permission is in the merged release manifest of :app; Lensly is offline by design" >&2
            exit 1
        fi
    done
    echo "ok: the merged release manifest of :app has no INTERNET and no ACCESS_NETWORK_STATE permission"
    # R56: web3j brings OkHttp, the HTTP client, and shared excludes it from web3j. :app never calls it.
    local deps
    deps="$(gradle :app:dependencies --configuration releaseRuntimeClasspath -q)"
    if printf '%s\n' "$deps" | grep -q 'com\.squareup\.okhttp3'; then
        echo "error: OkHttp is on the release runtime classpath of :app; Lensly is offline by design (see shared/build.gradle.kts)" >&2
        exit 1
    fi
    echo "ok: no OkHttp on the release runtime classpath of :app"
}

run_compile() {
    local -a tasks=(:app:compileDebugUnitTestKotlin :lumio:compileDebugUnitTestKotlin :shared:compileDebugUnitTestKotlin
        :vault:compileDebugUnitTestKotlin :vault-gate:compileDebugUnitTestKotlin)
    local m
    while IFS= read -r m; do
        tasks+=("$m:testClasses")
    done < <(jvm_test_modules)
    gradle "${tasks[@]}"
}

# Gradle reports NO-SOURCE, and passes, for a module whose src/test folder was renamed or removed, so the unit step would go green
# with no tests. Each of the five Android library and app modules must keep a test source file.
require_unit_tests() {
    local module
    for module in app lumio shared vault vault-gate; do
        if [ -z "$(find "$module/src/test/java" "$module/src/test/kotlin" -type f -name '*Test.kt' -print -quit 2>/dev/null)" ]; then
            echo "error: no *Test.kt file under $module/src/test/java or $module/src/test/kotlin; the unit step would pass with no $module tests" >&2
            exit 1
        fi
    done
}

run_unit() {
    require_unit_tests
    # -PskipScreenshotTests leaves out the pixel tests of :app and :lumio (root build.gradle.kts); nightly records their goldens.
    # :shared leaves out the fuzz targets unless -PfuzzLane is set (shared/build.gradle.kts), so the fuzz step runs them alone.
    local -a tasks=(
        :app:testDebugUnitTest --fail-fast
        :lumio:testDebugUnitTest --fail-fast
        :shared:testDebugUnitTest --fail-fast
        :vault:testDebugUnitTest --fail-fast
        :vault-gate:testDebugUnitTest --fail-fast
    )
    local m
    while IFS= read -r m; do
        tasks+=("$m:test" --fail-fast)
    done < <(jvm_test_modules)
    gradle -PskipScreenshotTests "${tasks[@]}"
}

run_fuzz() {
    # Jazzer and Robolectric cannot share a JVM, so the fuzz targets run in their own Gradle invocation.
    gradle :shared:testDebugUnitTest --tests 'app.lensly.fuzz.*' --fail-fast -PfuzzLane
}

# Kani proves the islands' decisions (islands/src/), in islands/, where rust-toolchain.toml pins the toolchain. A harness that
# islands/kani-nightly.txt lists is too slow for the pull request gate, and one that islands/kani-heavy.txt lists is too heavy for the
# 16 GB runner: `kani` leaves both out, `kani-nightly` runs only the first and `kani-heavy` only the second.
# ci.yml caches Kani by KANI_VERSION (~/.kani and the cargo-kani binaries), and a cache miss installs it here.
KANI_VERSION=0.68.0
# The CBMC release bundle that `cargo kani setup` unpacks. Setup would download it unchecked, so run_kani downloads it, checks this
# SHA-256 (the digest GitHub publishes for the asset) and hands the file to setup with --use-local-bundle (#1943).
KANI_BUNDLE_URL="https://github.com/model-checking/kani/releases/download/kani-$KANI_VERSION/kani-$KANI_VERSION-x86_64-unknown-linux-gnu.tar.gz"
KANI_BUNDLE_SHA256=32e2b484d73ede0bbf64a2cf0879c4259422497d8aec4ee67d448de9ae7843d3
KANI_NIGHTLY="$ROOT/islands/kani-nightly.txt"
KANI_HEAVY="$ROOT/islands/kani-heavy.txt"
# How many slow harnesses `kani-nightly` runs at once. One alone peaks at several GB (registry 5.6 GB); four at once (-j on four
# CPUs), and then two, starved the 16 GB nightly runner until GitHub lost it (#2037).
KANI_NIGHTLY_JOBS=1
# How many harnesses the pull request gate runs at once: one per CPU of the runner (4 vCPU, 16 GB). A bare -j also started four, but
# with a harness that peaked at 11.6 GB, and GitHub lost the runner during the gate (#2579). That harness now runs nightly. The gate
# harnesses peak at 3.1 GB or less each, and the four largest together at 10.4 GB (islands/kani-nightly.txt holds the larger ones).
KANI_GATE_JOBS=4
# The longest the gate's cargo kani call may take, in seconds. Setup and the harness list take about a minute more, and the Kani step
# of pr-ok must end within 10 minutes. A longer call fails the step (kani-gate.sh budget).
KANI_GATE_BUDGET_SECONDS=540

# The harness names of the islands, one per line: the Harness column of `cargo kani list`. The list build needs -Z stubbing (cbor.rs
# stubs is_utf8 and bytes_ge), which the metadata in islands/Cargo.toml does not reach; the runs read that metadata.
kani_listed() {
    (cd "$ROOT/islands" && cargo kani list -Z stubbing) | awk -F'|' '$3 ~ /^ *airvault_islands *$/ { gsub(/^ +| +$/, "", $4); print $4 }'
}

# The names in the list file $1 (islands/kani-nightly.txt or islands/kani-heavy.txt), one per line. Blank lines and # comments are left out.
kani_names() {
    grep -v -E '^[[:space:]]*(#|$)' "$1" | sed -e 's/^[[:space:]]*//' -e 's/[[:space:]]*$//' || true
}

# Runs the harnesses named in $1, one per line, $2 at a time.
run_kani_listed() {
    local -a picked=()
    local name
    while IFS= read -r name; do
        [ -n "$name" ] || continue
        picked+=(--harness "$name")
    done <<< "$1"
    [ "${#picked[@]}" -gt 0 ] || { echo "run-step: the Kani list names no harness" >&2; exit 1; }
    (cd "$ROOT/islands" && cargo kani --exact --output-format=terse -j "$2" "${picked[@]}")
}

# $1 is kani (the pull request gate: every harness but the slow and the heavy ones), kani-nightly (only the slow ones) or
# kani-heavy (only the heavy ones).
run_kani() {
    local mode="$1" all nightly heavy excluded name
    if ! command -v cargo-kani >/dev/null 2>&1; then
        cargo install --locked kani-verifier --version "$KANI_VERSION"
    fi
    # Idempotent and quick once Kani's CBMC and toolchain are present, so a cache hit runs it as well. It needs the bundle file, so
    # the download happens here, each time setup runs.
    local bundle_dir bundle
    bundle_dir="${RUNNER_TEMP:-$(mktemp -d)}"
    bundle="$bundle_dir/kani-$KANI_VERSION-x86_64-unknown-linux-gnu.tar.gz"
    curl -sSfL -o "$bundle" "$KANI_BUNDLE_URL"
    echo "$KANI_BUNDLE_SHA256  $bundle" | sha256sum -c -
    cargo kani setup --use-local-bundle "$bundle"
    [ -f "$KANI_NIGHTLY" ] || { echo "run-step: $KANI_NIGHTLY is missing" >&2; exit 1; }
    [ -f "$KANI_HEAVY" ] || { echo "run-step: $KANI_HEAVY is missing" >&2; exit 1; }
    all="$(kani_listed)"
    [ -n "$all" ] || { echo "run-step: cargo kani list names no harness" >&2; exit 1; }
    "$ROOT/scripts/ci/kani-gate.sh" check "$ROOT/islands" <(printf '%s\n' "$all")
    nightly="$(kani_names "$KANI_NIGHTLY")"
    heavy="$(kani_names "$KANI_HEAVY")"
    excluded="$(printf '%s\n%s\n' "$nightly" "$heavy")"
    # Kani 0.68 runs --jobs only with the terse output format.
    case "$mode" in
        kani-nightly) run_kani_listed "$nightly" "$KANI_NIGHTLY_JOBS"; return 0 ;;
        kani-heavy) run_kani_listed "$heavy" 1; return 0 ;;
    esac
    local -a gate=()
    while IFS= read -r name; do
        [ -n "$name" ] || continue
        grep -qxF -- "$name" <<< "$excluded" || gate+=(--harness "$name")
    done <<< "$all"
    [ "${#gate[@]}" -gt 0 ] || { echo "run-step: every harness is slow or heavy, so the pull request gate has none" >&2; exit 1; }
    # GNU time -v prints the peak resident memory of this call on stderr ("Maximum resident set size"). That is the largest single
    # process of the call (cargo or one CBMC run), so it is an upper limit for every harness. BSD time (macOS) has no -v: no timing.
    local time_version
    time_version="$(/usr/bin/time --version 2>&1 || true)"
    local -a timed=(cargo)
    if [[ "$time_version" == *GNU* ]]; then timed=(/usr/bin/time -v cargo); fi
    # The least free memory of the whole runner during the call, beside the per-process figure above (#2579). The watcher ends
    # within 2 s of this script, however the script ends.
    local low_file started=$SECONDS
    low_file="$(mktemp)"
    "$ROOT/scripts/ci/kani-gate.sh" watch "$$" "$low_file" >/dev/null 2>&1 &
    (cd "$ROOT/islands" && "${timed[@]}" kani --exact --output-format=terse -j "$KANI_GATE_JOBS" "${gate[@]}")
    "$ROOT/scripts/ci/kani-gate.sh" low "$low_file"
    "$ROOT/scripts/ci/kani-gate.sh" budget "$((SECONDS - started))" "$KANI_GATE_BUDGET_SECONDS"
}

# Lean 4 proves the arithmetic that Kani's divider cannot finish: islands/lean/Ceilings.lean proves the ceilings of fee.rs and
# solana_fee.rs at full width, and the Kani harnesses of FS-658 replace those functions by the specification it proves. Core Lean
# only, so the check is the one release below. run_lean downloads it on a cache miss and checks this SHA-256 (the digest GitHub publishes for the asset).
LEAN_VERSION=4.35.0
LEAN_BUNDLE_URL="https://github.com/leanprover/lean4/releases/download/v$LEAN_VERSION/lean-$LEAN_VERSION-linux.tar.zst"
LEAN_BUNDLE_SHA256=7289597a44543246c9227b8cae501767e095ce17f6d448b95fc4a8dc97268f6d

# ci.yml and nightly.yml cache ~/.cache/lean-<version> by version. A hit skips the download, but its binary must still report
# LEAN_VERSION; otherwise the bundle is downloaded, its SHA-256 checked, and extracted there.
run_lean() {
    local home="$HOME/.cache/lean-$LEAN_VERSION" lean_bin
    lean_bin="$home/lean-$LEAN_VERSION-linux/bin/lean"
    if [ -x "$lean_bin" ] && "$lean_bin" --version | grep -q "version $LEAN_VERSION,"; then
        echo "run-step: Lean $LEAN_VERSION restored from the cache, not downloaded"
    else
        local dir
        dir="$(mktemp -d "${RUNNER_TEMP:-${TMPDIR:-/tmp}}/lean.XXXXXX")"
        echo "run-step: downloading Lean $LEAN_VERSION"
        curl -sSfL -o "$dir/lean.tar.zst" "$LEAN_BUNDLE_URL"
        echo "$LEAN_BUNDLE_SHA256  $dir/lean.tar.zst" | sha256sum -c -
        rm -rf "$home"
        mkdir -p "$home"
        tar --zstd -xf "$dir/lean.tar.zst" -C "$home"
    fi
    local file
    for file in "$ROOT"/islands/lean/*.lean; do
        (cd "$ROOT/islands" && "$lean_bin" "lean/$(basename "$file")")
    done
}

# Lint analyses the main sources of each module; the unit-test, androidTest and test-fixture analyses are left out. Lint still
# compiles each module and the modules it depends on, because it analyses the compiled classes.
run_lint() {
    gradle :app:lintReportDebug :lumio:lintReportDebug :shared:lintReportDebug :vault:lintReportDebug :vault-gate:lintReportDebug \
        :lumio-gate:lintReportDebug \
        -x :app:lintAnalyzeDebugUnitTest -x :app:lintAnalyzeDebugAndroidTest \
        -x :lumio:lintAnalyzeDebugUnitTest -x :lumio:lintAnalyzeDebugAndroidTest \
        -x :shared:lintAnalyzeDebugUnitTest -x :shared:lintAnalyzeDebugAndroidTest -x :shared:lintAnalyzeDebugTestFixtures \
        -x :vault:lintAnalyzeDebugUnitTest -x :vault:lintAnalyzeDebugAndroidTest -x :vault:lintAnalyzeDebugTestFixtures \
        -x :vault-gate:lintAnalyzeDebugUnitTest -x :vault-gate:lintAnalyzeDebugAndroidTest -x :vault-gate:lintAnalyzeDebugTestFixtures \
        -x :lumio-gate:lintAnalyzeDebugUnitTest -x :lumio-gate:lintAnalyzeDebugAndroidTest
}

run_apk() {
    gradle :lumio:assembleDebug
}

run_android_tests() {
    gradle :app:compileDebugAndroidTestKotlin :app:compileBenchmarkKotlin :app:compileBenchmarkAndroidTestKotlin \
        :lumio:compileDebugAndroidTestKotlin :lumio:compileBenchmarkKotlin
}

case "$step" in
    resolve) run_resolve ;;
    static) run_static ;;
    manifest) run_manifest ;;
    compile) run_compile ;;
    unit) run_unit ;;
    fuzz) run_fuzz ;;
    kani) run_kani kani ;;
    kani-nightly) run_kani kani-nightly ;;
    kani-heavy) run_kani kani-heavy ;;
    lean) run_lean ;;
    lint) run_lint ;;
    apk) run_apk ;;
    android-tests) run_android_tests ;;
    *)
        echo "run-step: unknown step: $step" >&2
        usage
        exit 2
        ;;
esac
