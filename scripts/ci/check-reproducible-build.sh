#!/usr/bin/env bash
# Builds the unsigned release APKs of Lensly (:app) and Lumio (:lumio) twice from one commit, in two folders with separate Gradle
# homes and no build cache, and compares the bytes (#1944). release.yml signs an APK only when its rebuild job, on a second runner,
# reported the same SHA-256 as the build job. This script shows the build allows that: no folder path reaches an APK.
#
# Usage: scripts/ci/check-reproducible-build.sh [<commit>]   (default HEAD)
# Needs what a release build needs: the Android SDK with the pinned NDK and CMake (sdk.dir in local.properties, or ANDROID_HOME), the
# Rust toolchain of islands/ with the Android targets, and a JDK in JAVA_HOME (CI pins Temurin 21.0.13+9: use it). Each build starts
# from an empty Gradle home, so it downloads every dependency; the two builds take about 15 min each.
# KEEP=1 keeps the two folders (under build/reproducible-build) for a closer look; a failed build or comparison keeps them too.

set -euo pipefail

root=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
cd "$root"
rev=$(git rev-parse --verify "${1:-HEAD}^{commit}")
work=$root/build/reproducible-build
# Two folder names of different lengths, so a path that reaches the APK changes its bytes, not only its text.
folders=(first second-folder)
apks=("app/build/outputs/apk/release/app-release-unsigned.apk" "lumio/build/outputs/apk/release/lumio-release-unsigned.apk")

cleanup() {
    if [ "${KEEP:-0}" = 1 ]; then
        echo "check-reproducible-build: kept $work (the next run removes it)"
        return
    fi
    for name in "${folders[@]}"; do
        git worktree remove --force "$work/$name/src" 2>/dev/null || true
    done
    git worktree prune
    rm -rf "$work"
}
KEEP=0 cleanup
trap cleanup EXIT
mkdir -p "$work"

echo "check-reproducible-build: commit $rev, $(java -version 2>&1 | head -n 1)"
for name in "${folders[@]}"; do
    dir=$work/$name
    # A worktree, not an archive: versionCode is the commit count of HEAD (app/build.gradle.kts).
    git worktree add --quiet --detach "$dir/src" "$rev"
    if [ -f local.properties ]; then cp local.properties "$dir/src/"; fi
    echo "check-reproducible-build: building in $dir/src (log: $dir/gradle.log)"
    if ! (cd "$dir/src" && GRADLE_USER_HOME=$dir/gradle-home ./gradlew --no-daemon --no-build-cache --no-configuration-cache \
        :app:assembleRelease :lumio:assembleRelease) >"$dir/gradle.log" 2>&1; then
        tail -n 40 "$dir/gradle.log" >&2
        echo "error: the release build in $dir/src failed" >&2
        KEEP=1
        exit 1
    fi
done

failed=0
for apk in "${apks[@]}"; do
    first=$work/${folders[0]}/src/$apk
    second=$work/${folders[1]}/src/$apk
    if cmp -s "$first" "$second"; then
        echo "identical: $apk (sha256 $(shasum -a 256 "$first" | cut -d' ' -f1))"
    else
        failed=1
        echo "error: $apk differs between the two builds; entries that differ:" >&2
        python3 -I - "$first" "$second" >&2 <<'PY'
import sys
import zipfile

a, b = (zipfile.ZipFile(p) for p in sys.argv[1:3])
ia, ib = ({i.filename: i for i in z.infolist()} for z in (a, b))
for name in sorted(set(ia) | set(ib)):
    if name not in ia or name not in ib:
        print("  only in one build: " + name)
    elif a.read(name) != b.read(name):
        print("  content: " + name)
if [i.filename for i in a.infolist()] != [i.filename for i in b.infolist()]:
    print("  the entry order differs")
PY
    fi
done
if [ "$failed" -ne 0 ]; then
    KEEP=1
    exit 1
fi
echo "check-reproducible-build: both APKs identical"
