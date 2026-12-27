#!/usr/bin/env bash
# Fails when a release APK still calls an android.util.Log write method (#4318, #4319).
#
# app/proguard-rules.pro and lumio/proguard-rules.pro have R8 remove Log.v, d, i, w, e, wtf and println from the release build. This reads every
# classes*.dex of each APK with dexdump and fails on an invoke of one of those seven that is left, naming the calling class and method as the
# DEX names them (the mapping.txt of the same build maps them back). It looks for android.util.Log only: System.out, System.err,
# printStackTrace, java.util.logging and native code can still write to logcat.
#
# It fails closed: no APK, an APK that is missing or holds no classes*.dex, no dexdump, or a dexdump that fails or dumps no class.
#
# Usage: scripts/ci/check-release-dex-log.sh <apk>...   (nightly full and release.yml build and rebuild, after the release builds)
# dexdump: $DEXDUMP, else the one of the newest build-tools under $ANDROID_HOME.

set -euo pipefail

# dexdump prints the DEX strings byte for byte, not all of them UTF-8, and macOS awk stops on those in a UTF-8 locale.
export LC_ALL=C

die() {
    echo "error: check-release-dex-log: $*" >&2
    exit 1
}

[ "$#" -gt 0 ] || die "no APK given"
dexdump=${DEXDUMP:-}
if [ -z "$dexdump" ] && [ -d "${ANDROID_HOME:-}/build-tools" ]; then
    dexdump=$(find "$ANDROID_HOME/build-tools" -mindepth 2 -maxdepth 2 -name dexdump | sort -V | tail -n 1)
fi
[ -n "$dexdump" ] && [ -x "$dexdump" ] || die "no dexdump: set DEXDUMP, or ANDROID_HOME with build-tools"

work=$(mktemp -d "${TMPDIR:-/tmp}/release-dex-log.XXXXXX")
trap 'rm -rf "$work"' EXIT

failed=0
for apk in "$@"; do
    [ -f "$apk" ] || die "$apk: no such file"
    entries=$(unzip -Z1 "$apk") || die "$apk: not a readable APK"
    dexes=$(grep -E '^classes[0-9]*\.dex$' <<<"$entries") || die "$apk: no classes*.dex"
    : >"$work/hits"
    for dex in $dexes; do
        unzip -p "$apk" "$dex" >"$work/dex" || die "$apk: cannot read $dex"
        "$dexdump" -d "$work/dex" >"$work/dump" || die "$apk: dexdump failed on $dex"
        grep -q 'Class descriptor' "$work/dump" || die "$apk: dexdump dumped no class of $dex"
        # A method's code starts with "|[address] package.Class.method:(signature)", and each instruction reads "|offset: invoke-...".
        awk -v dex="$dex" '
            /\|\[[0-9a-f]+\] / { caller = $0; sub(/^.*\|\[[0-9a-f]+\] /, "", caller); sub(/:\(.*$/, "", caller) }
            /\|[0-9a-f]+: invoke-.*Landroid\/util\/Log;\.(v|d|i|w|e|wtf|println):\(/ {
                match($0, /Landroid\/util\/Log;\.[a-z]+/)
                print "  " dex ": " (caller == "" ? "(unknown method)" : caller) " calls Log." substr($0, RSTART + 19, RLENGTH - 19)
            }' "$work/dump" >>"$work/hits"
    done
    if [ -s "$work/hits" ]; then
        failed=1
        echo "error: check-release-dex-log: $apk calls android.util.Log $(($(wc -l <"$work/hits"))) time(s):" >&2
        cat "$work/hits" >&2
    else
        echo "check-release-dex-log: $apk calls no android.util.Log write method"
    fi
done
if [ "$failed" -ne 0 ]; then
    echo "error: check-release-dex-log: see the Log rule in app/proguard-rules.pro and lumio/proguard-rules.pro" >&2
    exit 1
fi
