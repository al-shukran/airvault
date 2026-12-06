#!/usr/bin/env bash
# The cargo-kani on PATH is the Kani release that run-step.sh pins (#2240). Fails when cargo-kani is missing, or when its --version
# does not report the version given: a binary left on the runner or restored from a cache of another version must not run setup or
# prove anything. run-step.sh kani reinstalls the pinned version then.
#
# Usage: scripts/ci/kani-version.sh <version>
set -euo pipefail

version=${1:?usage: scripts/ci/kani-version.sh <version>}
if ! command -v cargo-kani >/dev/null 2>&1; then
    echo "error: cargo-kani is not on PATH" >&2
    exit 1
fi
report=$(cargo-kani --version 2>/dev/null || true)
if ! grep -qw -- "$version" <<<"$report"; then
    echo "error: cargo-kani reports '$report', not Kani $version" >&2
    exit 1
fi
