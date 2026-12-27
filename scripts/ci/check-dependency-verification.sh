#!/usr/bin/env bash
# Fails when a tracked file switches Gradle dependency verification off or to lenient (#4397), so gradle/verification-metadata.xml
# stays enforced: a properties file, the flag of a Gradle call in a workflow or a script (long or short form), or the build-file API.
#
# Scope: every tracked file outside docs/ and Markdown, which describe the flags. The patterns below are written so that this file
# does not match them.
#
# Usage: scripts/ci/check-dependency-verification.sh

set -euo pipefail

root=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
cd "$root"

# The value ends there, so that a longer word, such as official, is not read as it.
mode='([Oo][Ff][Ff]|[Ll][Ee][Nn][Ii][Ee][Nn][Tt])([^[:alnum:]_]|$)'
quote="[\"']?"
flag="(dependency-verification|(^|[[:space:]\"'])-F)${quote}[[:space:]=]*${quote}${mode}"
property="org[.]gradle[.]dependency[.]verification[[:space:]]*[=:[:space:]][[:space:]]*${mode}"
api="disableDependency[V]erification|DependencyVerificationMode[.]${mode}"

status=0
git grep -I -n -E "$flag|$property|$api" -- . ':!docs' ':!*.md' || status=$?
case "$status" in
    0)
        echo "check-dependency-verification: error: a tracked file switches Gradle dependency verification off or to lenient." >&2
        exit 1
        ;;
    1) echo "check-dependency-verification: ok" ;;
    *)
        echo "check-dependency-verification: error: git grep failed with status $status." >&2
        exit 1
        ;;
esac
