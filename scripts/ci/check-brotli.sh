#!/usr/bin/env bash
# The vendored Brotli encoder sources match upstream v1.2.1, and no other file sits in the tree (#2094). Fails when a file under
# app/src/main/cpp/brotli (other than UPSTREAM.sha256) is not listed in UPSTREAM.sha256, when a listed file is missing or differs from its
# SHA-256, or when CMakeLists.txt compiles a C file the manifest does not list. The compiled files are the expansion of the brotli/
# globs in CMakeLists.txt, so the list comes from the build itself.
#
# Usage: scripts/ci/check-brotli.sh [root]   (root defaults to the repository root)
set -euo pipefail

here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
root=${1:-$(cd "$here/../.." && pwd)}
export LC_ALL=C
cpp="$root/app/src/main/cpp"
vendored="$cpp/brotli"
manifest="$vendored/UPSTREAM.sha256"
cmake="$cpp/CMakeLists.txt"

fail() {
    echo "error: $*" >&2
    exit 1
}
[ -f "$manifest" ] || fail "$manifest is missing"
[ -f "$cmake" ] || fail "$cmake is missing"

# Every listed file exists and has its upstream SHA-256.
(cd "$vendored" && shasum -a 256 -c --quiet UPSTREAM.sha256) || fail "a file under $vendored does not match UPSTREAM.sha256"

# The names the manifest lists: the second field of each checksum line, relative to brotli/.
listed=$(awk 'NF == 2 && $1 !~ /^#/ { print $2 }' "$manifest" | sort)

# Every file on disk under brotli/ is listed, except the manifest itself.
on_disk=$(cd "$vendored" && find . -type f ! -name UPSTREAM.sha256 | sed 's|^\./||' | sort)
unlisted=$(comm -13 <(printf '%s\n' "$listed") <(printf '%s\n' "$on_disk"))
[ -z "$unlisted" ] || fail "brotli/ holds files UPSTREAM.sha256 does not list: $unlisted"

# Every C file CMake compiles is listed: expand the brotli/ globs of its GLOB call, in the directory CMake runs in.
globs=$(sed -n '/file(GLOB/,/)/p' "$cmake" | grep -o 'brotli/[^ )]*')
compiled=""
shopt -s nullglob
while IFS= read -r glob; do
    for file in "$cpp"/$glob; do
        compiled+="${file#"$vendored"/}"$'\n'
    done
done <<< "$globs"
shopt -u nullglob
[ -n "$compiled" ] || fail "$cmake compiles no brotli/ source"
unlisted=$(comm -23 <(printf '%s' "$compiled" | sort) <(printf '%s\n' "$listed"))
[ -z "$unlisted" ] || fail "CMakeLists.txt compiles files UPSTREAM.sha256 does not list: $unlisted"
