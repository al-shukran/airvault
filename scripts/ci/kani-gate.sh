#!/usr/bin/env bash
# The checks of the Kani gate (scripts/ci/run-step.sh kani), in two commands.
#
#   kani-gate.sh check <islands-dir> <listed-file>
#       <listed-file> holds the harness names that cargo kani lists for the islands, one per line. They must be exactly the names
#       that <islands-dir>/kani-gate.txt commits (one "class name" per line, class gate, nightly or heavy), so a harness deleted,
#       renamed, disabled or added fails the gate until that file changes too. The names of kani-nightly.txt and kani-heavy.txt
#       must be exactly the ones the committed file gives the classes nightly and heavy, so moving a harness between classes is a
#       visible edit of that file (#2596). Prints "error:" lines and exits 1 otherwise.
#
#   kani-gate.sh peak [memory.peak-file]
#       Prints the peak memory of the whole runner from the cgroup v2 file, which counts every process of the job. GNU time reports only
#       the largest single process, and the gate runs two CBMC processes at once (#2579). Warns above 14 GB. Without the file (macOS)
#       it prints nothing and exits 0.
#
# Usage: scripts/ci/kani-gate.sh check <islands-dir> <listed-file>   or   scripts/ci/kani-gate.sh peak [memory.peak-file]
set -euo pipefail

usage() {
    echo "usage: kani-gate.sh check <islands-dir> <listed-file> | peak [memory.peak-file]" >&2
    exit 2
}

# The names of the list file $1, without blank lines and # comments, sorted.
names_of() {
    grep -v -E '^[[:space:]]*(#|$)' "$1" | sed -e 's/^[[:space:]]*//' -e 's/[[:space:]]*$//' | sort || true
}

check() {
    local islands=$1 listed=$2 gate cls file failed=0
    gate="$islands/kani-gate.txt"
    for file in "$gate" "$islands/kani-nightly.txt" "$islands/kani-heavy.txt"; do
        [ -f "$file" ] || { echo "kani-gate: error: $file is missing" >&2; return 1; }
    done
    if awk 'NF && $1 !~ /^#/ && $1 !~ /^(gate|nightly|heavy)$/ { bad = 1 } END { exit !bad }' "$gate"; then
        echo "kani-gate: error: $gate has a line whose class is not gate, nightly or heavy" >&2
        failed=1
    fi
    if ! diff <(sort "$listed") <(awk 'NF && $1 !~ /^#/ { print $2 }' "$gate" | sort) >&2; then
        echo "kani-gate: error: cargo kani lists other harnesses than $gate names (< listed only, > named only): name each harness there with its class" >&2
        failed=1
    fi
    for cls in nightly heavy; do
        case "$cls" in
            nightly) file="$islands/kani-nightly.txt" ;;
            heavy) file="$islands/kani-heavy.txt" ;;
        esac
        if ! diff <(awk -v c="$cls" 'NF && $1 == c { print $2 }' "$gate" | sort) <(names_of "$file") >&2; then
            echo "kani-gate: error: $file does not name the harnesses that $gate gives the class $cls (< the gate file, > the list)" >&2
            failed=1
        fi
    done
    return "$failed"
}

peak() {
    local file=$1 bytes
    if [ ! -r "$file" ]; then
        return 0
    fi
    bytes=$(cat "$file")
    echo "kani-gate: runner peak memory, all processes of this job (cgroup memory.peak): $((bytes / 1000000)) MB" >&2
    if [ "$bytes" -gt 14000000000 ]; then
        echo "::warning::kani-gate: the runner peaked above 14 GB of its 16 GB; lower KANI_GATE_JOBS or move a harness to kani-heavy.txt (#2579)" >&2
    fi
}

case "${1:-}" in
    check)
        [ "$#" -eq 3 ] || usage
        check "$2" "$3"
        ;;
    peak)
        [ "$#" -le 2 ] || usage
        peak "${2:-/sys/fs/cgroup/memory.peak}"
        ;;
    *) usage ;;
esac
