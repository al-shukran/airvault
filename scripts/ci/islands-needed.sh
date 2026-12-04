#!/usr/bin/env bash
# Decides whether the Kani step of the pull request gate (ci.yml) runs. Prints true or false on stdout and one log line on stderr.
#
# Usage: scripts/ci/islands-needed.sh <base-sha>   the files changed since <base-sha> (git diff base...HEAD)
#        scripts/ci/islands-needed.sh --files      the changed file names on stdin, one per line (the self-test uses this)
#
# Kani runs (true) when a changed file is under islands/, the Rust islands whose decisions it proves, except Lean files (islands/lean/,
# checked by the Lean step) and Markdown (.md) files, which cannot change a Kani verdict. It also runs when scripts/ci/run-step.sh,
# kani-gate.sh, scope.py (which picks the harnesses of a pull request), this script or .github/workflows/ci.yml changes, because those
# files define the Kani step and decide whether and what it runs (#2596). It also runs
# when the base is empty (a push with no earlier commit) or when the diff fails: any doubt runs the proof. The result is never an error.
set -uo pipefail

root=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
cd "$root" || exit 0

if [ "${1:-}" = "--files" ]; then
    files=$(cat)
elif [ -n "${1:-}" ]; then
    if ! files=$(git diff --name-only --no-renames "$1...HEAD" 2>/dev/null); then
        echo "islands-needed: the diff against $1 failed, so Kani runs" >&2
        echo true
        exit 0
    fi
else
    echo "islands-needed: no base commit (a push), so Kani runs" >&2
    echo true
    exit 0
fi

kani_files=$(grep -E '^(islands/|scripts/ci/(run-step\.sh|islands-needed\.sh|kani-gate\.sh|scope\.py)$|\.github/workflows/ci\.yml$)' <<<"$files" | grep -v -E '^islands/lean/|\.md$' || true)
if [ -n "$kani_files" ]; then
    echo "islands-needed: a file under islands/ or the Kani step (scripts/ci/run-step.sh, kani-gate.sh, islands-needed.sh or scope.py, .github/workflows/ci.yml) changed, so Kani runs" >&2
    echo true
else
    echo "Kani skipped: no file under islands/ (except Lean and docs), and none of scripts/ci/run-step.sh, kani-gate.sh, islands-needed.sh, scope.py or .github/workflows/ci.yml, changed" >&2
    echo false
fi
