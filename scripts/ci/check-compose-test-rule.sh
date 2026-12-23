#!/usr/bin/env bash
# Fails when a unit test uses the v1 Compose test rule (#4346).
#
# The v1 rule (androidx.compose.ui.test.junit4.createComposeRule, createAndroidComposeRule) resumes effects on an unconfined test
# dispatcher, so a continuation after a background dispatcher writes Compose state off the main thread and the test fails at
# random (#3300, #3707, #4346). The v2 rule, androidx.compose.ui.test.junit4.v2, queues it on the test thread.
#
# Scope: the .kt and .java files of every src/test* source set (test, testDebug, testFixtures), outside design/. Instrumented
# tests (src/androidTest) are not scanned. A wildcard import of junit4 is a hit, because it brings in the v1 functions.
#
# Usage: scripts/ci/check-compose-test-rule.sh

set -euo pipefail

root=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
cd "$root"

pattern='androidx\.compose\.ui\.test\.junit4\.(create[A-Za-z]*ComposeRule|\*)'

hits=$(find . \( \( -name build -o -name '.?*' -o -path ./design \) ! -path '*/src/*' \) -prune -o \
    -type f -path '*/src/test*' \( -name '*.kt' -o -name '*.java' \) -exec grep -HnE "$pattern" {} + || true)

if [ -n "$hits" ]; then
    printf '%s\n' "$hits" | sed 's|^\./|v1 Compose test rule: |'
    echo
    echo "check-compose-test-rule: error: a unit test uses the v1 Compose test rule." >&2
    echo "Import createComposeRule and createAndroidComposeRule from androidx.compose.ui.test.junit4.v2."
    exit 1
fi

echo "check-compose-test-rule: ok"
