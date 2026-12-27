#!/usr/bin/env bash
# Runs one CI step (scripts/ci/README.md). ci.yml runs the gate steps in two jobs side by side: checks runs guards, selftest, lean and
# kani; tests runs manifest, compile, unit (or selected) and fuzz, the unit and selected steps in one part of the test classes
# (CI_TEST_PART, 1 or 2). In order, the steps are guards, selftest, lean, kani, manifest, then compile, unit and fuzz on a push, or selected and fuzz on a pull request. scripts/ci/scope.py decides which of
# them a pull request runs, and passes what it selected in CI_GUARDS, CI_LEAN_FILES, CI_GRADLE_ARGS and CI_FUZZ_TESTS; without
# those variables each step checks everything. nightly.yml runs lint, apk and android-tests. Every Gradle call runs --offline except `resolve`, the one online step, and
# none runs --continue: the first failing task stops the step, and a test task stops at its first failing test (--fail-fast).
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$ROOT"

usage() {
    cat >&2 <<'USAGE_END'
usage: scripts/ci/run-step.sh <step>

steps:
  resolve        the one online step: ./gradlew resolveAll, retried only on network errors
  static         no Gradle: guards, then selftest
  guards         no Gradle: bash -n on every script, the test-network, workflow, cleartext, Java-source, release-log-identifier, short-address, mnemonic, vault-entry-caller, unlock-stretch, key-access-caller, chain-dependency, FS-claims and design-index guards, the OWASP suppression pin guard, the v1 Compose test rule guard, the dependency-verification guard, the vendored brotli checksums; CI_GUARDS names the ones to run
  selftest       no Gradle: the guard self-test (scripts/ci/selftest-guards.sh)
  manifest       merged manifests: no INTERNET or ACCESS_NETWORK_STATE in :app, Lumio's allow-list, OkHttp off :app's release classpath
  compile        the main and unit-test code of :app, :lumio, :shared and of every pure JVM module with tests
  unit           every unit test except the Roborazzi pixel tests of :app and :lumio and the fuzz targets;
                 CI_TEST_PART (1 or 2, ci.yml's tests matrix) runs only that part of the test classes
  selected       the compile and test tasks in CI_GRADLE_ARGS: what scripts/ci/scope.py selected for a pull request
  fuzz           the Jazzer seed replays (app.lensly.fuzz.*, or the targets in CI_FUZZ_TESTS), in their own JVM with -PfuzzLane
  kani           the Kani proofs of the Rust islands in parallel, without the slow harnesses in islands/kani-nightly.txt and the heavy
                 ones in islands/kani-heavy.txt; no Gradle; ci.yml runs it only when islands/ or its scripts changed, and it fails when cargo kani lists a harness that islands/kani-gate.txt does not name;
                 CI_KANI_MODULES names the islands modules whose gate harnesses run (a pull request that changed only those sources);
                 CI_KANI_OWN names those whose own islands/src/<module>.rs changed, which also run their nightly harnesses of at most 240 s
                 or when the proofs take longer than KANI_GATE_BUDGET_SECONDS
  kani-nightly   the slow Kani proofs that islands/kani-nightly.txt lists, KANI_NIGHTLY_JOBS at a time (nightly.yml, after kani)
  kani-heavy     the heavy Kani proofs that islands/kani-heavy.txt lists, one at a time, on a machine with 32 GB or more; no workflow runs it
  lean           the Lean 4 proofs of islands/lean/: the FS-658 ceilings the Kani proofs build on, the FS-656 texts, and the FS-660 describers' effect choice;
                 no Gradle; CI_LEAN_FILES names the files to check; nightly.yml runs it before kani
  lint           lintDebug of the main sources of the Android app and library modules; a lint error fails it (nightly)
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

# Puts the words of the variable named $1 into SELECTED, each checked against the pattern $2. scripts/ci/scope.py writes these
# variables from the names of changed files, so a word outside the pattern stops the step.
SELECTED=()
selected_words() {
    local word
    SELECTED=()
    read -r -a SELECTED <<< "${!1}"
    for word in ${SELECTED[@]+"${SELECTED[@]}"}; do
        [[ "$word" =~ $2 ]] || { echo "error: $1 holds the unexpected word '$word'" >&2; exit 1; }
    done
}

# The static guards, by the names scripts/ci/scope.py selects them with (its GUARDS table names the files each one reads).
GUARD_NAMES=(bash-n test-network mnemonics cleartext-sources java-sources release-log-identifiers address-short vault-entry-callers
    unlock-stretch key-access-callers chains-dependencies fs-claims refusal-echo brotli workflow-guards design-index owasp-suppressions
    compose-test-rule dependency-verification)

run_guard() {
    case "$1" in
        bash-n)
            local scripts=0 script
            while IFS= read -r script; do
                bash -n "$script"
                scripts=$((scripts + 1))
            done < <(find "$ROOT/scripts" -type f -name '*.sh' | sort)
            echo "run-step: bash -n passed for $scripts script(s)"
            ;;
        # The vendored brotli tree matches the checksums recorded for upstream v1.2.1, with no unlisted file (app/src/main/cpp/brotli/UPSTREAM.sha256, #2094).
        brotli) "$ROOT/scripts/ci/check-brotli.sh" "$ROOT" ;;
        test-network | mnemonics | cleartext-sources | java-sources | release-log-identifiers | address-short | vault-entry-callers | \
            unlock-stretch | key-access-callers | chains-dependencies | fs-claims | refusal-echo | workflow-guards | owasp-suppressions | \
            compose-test-rule | dependency-verification)
            "scripts/ci/check-$1.sh"
            ;;
        design-index) python3 -I scripts/ci/check-design-index.py ;;
        *) echo "run-step: unknown guard: $1" >&2; exit 1 ;;
    esac
}

# Every guard, or the ones CI_GUARDS names (set and empty: none).
run_guards() {
    local -a picked=("${GUARD_NAMES[@]}")
    local guard
    if [ -n "${CI_GUARDS+set}" ]; then
        selected_words CI_GUARDS '^[a-z-]+$'
        picked=(${SELECTED[@]+"${SELECTED[@]}"})
    fi
    for guard in ${picked[@]+"${picked[@]}"}; do
        run_guard "$guard"
    done
    echo "run-step: ${#picked[@]} of ${#GUARD_NAMES[@]} static guard(s) ran"
}

run_static() {
    (unset CI_GUARDS; run_guards)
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
    if ! grep -q 'android:allowBackup="false"' "$merged"; then
        echo "error: android:allowBackup is not \"false\" in the merged release manifest of :app" >&2
        exit 1
    fi
    echo "ok: allowBackup=false in the merged release manifest of :app"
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

# CI_TEST_PART is 1 or 2 in ci.yml's tests job: the unit and selected steps then run only that part of the test classes (-PtestPart,
# build.gradle.kts). Unset, they run every test, as they do locally and in nightly.yml.
PART_FLAG=()
test_part_flag() {
    PART_FLAG=()
    [ -n "${CI_TEST_PART+set}" ] || return 0
    case "$CI_TEST_PART" in
        1 | 2) PART_FLAG=("-PtestPart=$CI_TEST_PART") ;;
        *) echo "error: CI_TEST_PART holds '$CI_TEST_PART', not 1 or 2" >&2; exit 1 ;;
    esac
}

run_unit() {
    require_unit_tests
    test_part_flag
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
    gradle -PskipScreenshotTests ${PART_FLAG[@]+"${PART_FLAG[@]}"} "${tasks[@]}"
}

# The compile and test tasks that scripts/ci/scope.py selected for the change (CI_GRADLE_ARGS), in one Gradle call. A test task
# carries one --tests per selected class; selected-tests.init.gradle lets a class that holds no test pass.
run_selected() {
    require_unit_tests
    test_part_flag
    selected_words CI_GRADLE_ARGS '^(:[A-Za-z0-9_:-]+|--tests|--fail-fast|[A-Za-z0-9_.]+)$'
    [ "${#SELECTED[@]}" -gt 0 ] || { echo "error: CI_GRADLE_ARGS names no task" >&2; exit 1; }
    gradle -PskipScreenshotTests ${PART_FLAG[@]+"${PART_FLAG[@]}"} --init-script scripts/ci/selected-tests.init.gradle "${SELECTED[@]}"
}

run_fuzz() {
    # Jazzer and Robolectric cannot share a JVM, so the fuzz targets run in their own Gradle invocation.
    local -a targets=(--tests 'app.lensly.fuzz.*')
    local word
    if [ -n "${CI_FUZZ_TESTS:-}" ]; then
        targets=()
        selected_words CI_FUZZ_TESTS '^app\.lensly\.fuzz\.[A-Za-z0-9_.*]+$'
        for word in "${SELECTED[@]}"; do targets+=(--tests "$word"); done
    fi
    gradle :shared:testDebugUnitTest "${targets[@]}" --fail-fast -PfuzzLane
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
    local mode="$1" all nightly heavy excluded name extra="" slow="" extra_lines=""
    local -a modules=() own=()
    if [ "$mode" = kani ] && [ -n "${CI_KANI_MODULES:-}" ]; then
        selected_words CI_KANI_MODULES '^[a-z0-9_]+$'
        modules=("${SELECTED[@]}")
    fi
    # A cargo-kani of another version (on the runner, or restored from a cache) is reinstalled at the pinned version before setup (#2240).
    if ! "$ROOT/scripts/ci/kani-version.sh" "$KANI_VERSION"; then
        cargo install --locked --force kani-verifier --version "$KANI_VERSION"
        "$ROOT/scripts/ci/kani-version.sh" "$KANI_VERSION"
    fi
    # Setup unpacks the CBMC bundle into ~/.kani/kani-<version> and installs Kani's Rust toolchain, which that directory links to.
    # ci.yml caches both, so a restored install whose toolchain link resolves needs no download and no setup.
    if [ -x "$HOME/.kani/kani-$KANI_VERSION/toolchain/bin/rustc" ]; then
        echo "run-step: Kani $KANI_VERSION and its toolchain restored from the cache, not set up again"
    else
        local bundle_dir bundle
        bundle_dir="${RUNNER_TEMP:-$(mktemp -d)}"
        bundle="$bundle_dir/kani-$KANI_VERSION-x86_64-unknown-linux-gnu.tar.gz"
        curl -sSfL -o "$bundle" "$KANI_BUNDLE_URL"
        echo "$KANI_BUNDLE_SHA256  $bundle" | sha256sum -c -
        cargo kani setup --use-local-bundle "$bundle"
    fi
    [ -f "$KANI_NIGHTLY" ] || { echo "run-step: $KANI_NIGHTLY is missing" >&2; exit 1; }
    [ -f "$KANI_HEAVY" ] || { echo "run-step: $KANI_HEAVY is missing" >&2; exit 1; }
    # A pull request that changed only islands/src/<module>.rs files runs the gate harnesses of the modules scripts/ci/scope.py
    # names in CI_KANI_MODULES. It skips cargo kani list: the proofs written in those source files must be the ones
    # islands/kani-gate.txt names (kani-gate.sh source), and --exact fails for a named harness that does not exist. Every other
    # run (a push to master, nightly, any other change) lists the harnesses and checks them all (kani-gate.sh check).
    if [ "${#modules[@]}" -gt 0 ]; then
        "$ROOT/scripts/ci/kani-gate.sh" source "$ROOT/islands" "${modules[@]}"
        all="$(awk -v modules="${modules[*]}" 'BEGIN { split(modules, m, " "); for (i in m) want[m[i]] = 1 }
            $1 == "gate" { name = $2; sub(/::.*/, "", name); if (name in want) print $2 }' "$ROOT/islands/kani-gate.txt")"
        # A change to islands/src/<module>.rs also runs that module's nightly harnesses that record at most 240 s (kani-gate.sh
        # extra, #2615, #2616). The slower ones stay nightly, and the step names them.
        if [ -n "${CI_KANI_OWN:-}" ]; then
            selected_words CI_KANI_OWN '^[a-z0-9_]+$'
            own=("${SELECTED[@]}")
        fi
        if [ "${#own[@]}" -gt 0 ]; then
            extra_lines="$("$ROOT/scripts/ci/kani-gate.sh" extra "$ROOT/islands" "${own[@]}")"
            extra="$(awk '$1 == "run" { print $2 }' <<< "$extra_lines")"
            slow="$(awk '$1 == "slow" { print $2 }' <<< "$extra_lines")"
            if [ -n "$slow" ]; then
                echo "run-step: nightly harness(es) of ${own[*]} that stay nightly (recorded time over 240 s, or none): $(tr '\n' ' ' <<< "$slow")"
            fi
            if [ -n "$extra" ]; then
                echo "run-step: nightly harness(es) of ${own[*]} with a recorded time of at most 240 s, run in the gate: $(tr '\n' ' ' <<< "$extra")"
                all="$(printf '%s\n%s\n' "$all" "$extra" | awk 'NF')"
            fi
        fi
        if [ -z "$all" ]; then
            echo "run-step: the changed modules (${modules[*]}) have no gate harness; nightly.yml runs their slow ones"
            return 0
        fi
        echo "run-step: $(wc -l <<< "$all" | tr -d ' ') gate harness(es) of the changed modules: ${modules[*]}"
    else
        all="$(kani_listed)"
        [ -n "$all" ] || { echo "run-step: cargo kani list names no harness" >&2; exit 1; }
        "$ROOT/scripts/ci/kani-gate.sh" check "$ROOT/islands" <(printf '%s\n' "$all")
    fi
    nightly="$(kani_names "$KANI_NIGHTLY")"
    heavy="$(kani_names "$KANI_HEAVY")"
    excluded="$(printf '%s\n%s\n' "$nightly" "$heavy" | grep -vxF -f <(printf '%s\n' "$extra") || true)"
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
    # Every file of islands/lean, or the ones CI_LEAN_FILES names. Each file is checked on its own, so they run side by side, one
    # per CPU; a failing file prints its output and stops the rest.
    local -a files=()
    local file logs
    if [ -n "${CI_LEAN_FILES:-}" ]; then
        selected_words CI_LEAN_FILES '^[A-Za-z0-9_]+\.lean$'
        files=("${SELECTED[@]}")
    else
        for file in "$ROOT"/islands/lean/*.lean; do files+=("$(basename "$file")"); done
    fi
    logs="$(mktemp -d "${RUNNER_TEMP:-${TMPDIR:-/tmp}}/lean-logs.XXXXXX")"
    (cd "$ROOT/islands" && printf '%s\n' "${files[@]}" | xargs -P "$(getconf _NPROCESSORS_ONLN)" -I '{}' \
        sh -c '"$0" "lean/$2" > "$1/$2.log" 2>&1 || { cat "$1/$2.log"; echo "run-step: lean/$2 failed" >&2; exit 255; }' "$lean_bin" "$logs" '{}')
    cat "$logs"/*.log
    echo "run-step: Lean checked ${#files[@]} file(s)"
}

# Lint analyses the main sources of each module; the unit-test, androidTest and test-fixture analyses are left out. Lint still
# compiles each module and the modules it depends on, because it analyses the compiled classes.
run_lint() {
    gradle :app:lintDebug :lumio:lintDebug :shared:lintDebug :vault:lintDebug :vault-gate:lintDebug \
        :lumio-gate:lintDebug \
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
    guards) run_guards ;;
    selftest) scripts/ci/selftest-guards.sh ;;
    selected) run_selected ;;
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
