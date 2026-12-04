#!/usr/bin/env bash
# The checks of the Kani gate (scripts/ci/run-step.sh kani), in five commands.
#
#   kani-gate.sh check <islands-dir> <listed-file>
#       <listed-file> holds the harness names that cargo kani lists for the islands, one per line. They must be exactly the names
#       that <islands-dir>/kani-gate.txt commits (one "class name" per line, class gate, nightly or heavy), so a harness deleted,
#       renamed, disabled or added fails the gate until that file changes too. The names of kani-nightly.txt and kani-heavy.txt
#       must be exactly the ones the committed file gives the classes nightly and heavy, so moving a harness between classes is a
#       visible edit of that file (#2596). Prints "error:" lines and exits 1 otherwise.
#
#   kani-gate.sh source <islands-dir> <module>...
#       The pull request form of check, for a run of some modules only, without cargo kani list: the functions under #[kani::proof]
#       in <islands-dir>/src/<module>.rs must be exactly the harnesses <islands-dir>/kani-gate.txt names for that module, in any
#       class. Prints "error:" lines and exits 1 otherwise. The master push and nightly.yml still run check on the real list.
#
#   kani-gate.sh extra <islands-dir> <module>...
#       Prints "run <harness>" for each nightly harness of those modules (islands/kani-nightly.txt) whose recorded time is at most
#       240 s, and "slow <harness>" for the other nightly harnesses of them. A change to islands/src/<module>.rs runs the "run" ones in
#       the pull request gate too (run-step.sh kani, #2615, #2616). A time is recorded by a line "# time <harness> <seconds>" of
#       kani-nightly.txt; a harness without one stays nightly.
#
#   kani-gate.sh watch <pid> <low-file>
#       While the process <pid> lives, reads MemAvailable from /proc/meminfo every 2 s and keeps the least value (kB) in <low-file>.
#       MemAvailable counts every process of the runner. GNU time reports only the largest single process, and the gate runs several
#       CBMC processes at once (#2579). Without /proc/meminfo (macOS) it writes nothing and exits 0.
#
#   kani-gate.sh low <low-file>
#       Prints the least free memory that watch saw, and warns below 2 GB. With an empty or missing file it prints nothing and exits 0.
#
#   kani-gate.sh budget <seconds> <limit>
#       Prints "error:" and exits 1 when the gate's cargo kani call took more than <limit> seconds: the Kani step of pr-ok must end
#       within 10 minutes, so a gate that grew past its budget fails until its slowest harnesses move to kani-nightly.txt.
#
# Usage: scripts/ci/kani-gate.sh check <islands-dir> <listed-file> | source <islands-dir> <module>... | extra <islands-dir> <module>... | watch <pid> <low-file> | low <low-file> | budget <seconds> <limit>
set -euo pipefail

usage() {
    echo "usage: kani-gate.sh check <islands-dir> <listed-file> | source <islands-dir> <module>... | extra <islands-dir> <module>... | watch <pid> <low-file> | low <low-file> | budget <seconds> <limit>" >&2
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

source_check() {
    local islands=$1 module failed=0
    shift
    for module in "$@"; do
        [ -f "$islands/src/$module.rs" ] || { echo "kani-gate: error: $islands/src/$module.rs is missing" >&2; return 1; }
        if ! diff <(awk '/#\[kani::proof/ { proof = 1; next } proof && match($0, /fn [A-Za-z0-9_]+/) { print substr($0, RSTART + 3, RLENGTH - 3); proof = 0 }' "$islands/src/$module.rs" | sort) \
            <(awk -v m="$module" 'NF && $1 !~ /^#/ && index($2, m "::") == 1 { name = $2; sub(/.*::/, "", name); print name }' "$islands/kani-gate.txt" | sort) >&2; then
            echo "kani-gate: error: the proofs of $islands/src/$module.rs are not the harnesses $islands/kani-gate.txt names for $module (< the source only, > named only): name each harness there with its class" >&2
            failed=1
        fi
    done
    return "$failed"
}

extra() {
    local islands=$1 nightly
    shift
    nightly="$islands/kani-nightly.txt"
    [ -f "$nightly" ] || { echo "kani-gate: error: $nightly is missing" >&2; return 1; }
    awk -v modules=" $* " '
        $1 == "#" && $2 == "time" && NF == 4 { seconds[$3] = $4 + 0; next }
        NF && $1 !~ /^#/ { count++; names[count] = $1 }
        END {
            for (i = 1; i <= count; i++) {
                module = names[i]
                sub(/::.*/, "", module)
                if (index(modules, " " module " ") == 0) continue
                if ((names[i] in seconds) && seconds[names[i]] <= 240) print "run " names[i]
                else print "slow " names[i]
            }
        }' "$nightly"
}

watch() {
    local pid=$1 file=$2 low="" now
    [ -r /proc/meminfo ] || return 0
    while kill -0 "$pid" 2>/dev/null; do
        now=$(awk '/^MemAvailable:/ { print $2 }' /proc/meminfo)
        if [ -z "$low" ] || [ "$now" -lt "$low" ]; then
            low=$now
            echo "$low" >"$file"
        fi
        sleep 2
    done
}

low() {
    local file=$1 kb
    [ -s "$file" ] || return 0
    kb=$(cat "$file")
    echo "kani-gate: least free memory of the runner during the gate, every process counted (MemAvailable): $((kb / 1000)) MB" >&2
    if [ "$kb" -lt 2000000 ]; then
        echo "::warning::kani-gate: the runner had less than 2 GB of memory free during the gate; lower KANI_GATE_JOBS or move a harness to kani-nightly.txt (#2579)" >&2
    fi
}

budget() {
    local seconds=$1 limit=$2
    echo "kani-gate: the gate's cargo kani call took $seconds s (budget $limit s)" >&2
    if [ "$seconds" -gt "$limit" ]; then
        echo "kani-gate: error: the Kani gate took $seconds s, over its budget of $limit s: move its slowest harnesses (Verification Time, above) to islands/kani-nightly.txt and islands/kani-gate.txt" >&2
        return 1
    fi
}

case "${1:-}" in
    check)
        [ "$#" -eq 3 ] || usage
        check "$2" "$3"
        ;;
    source)
        [ "$#" -ge 3 ] || usage
        shift
        source_check "$@"
        ;;
    extra)
        [ "$#" -ge 3 ] || usage
        shift
        extra "$@"
        ;;
    watch)
        [ "$#" -eq 3 ] || usage
        watch "$2" "$3"
        ;;
    low)
        [ "$#" -eq 2 ] || usage
        low "$2"
        ;;
    budget)
        [ "$#" -eq 3 ] || usage
        budget "$2" "$3"
        ;;
    *) usage ;;
esac
