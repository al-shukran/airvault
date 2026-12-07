#!/usr/bin/env bash
# A refusal text of a request or response reader carries no value read from the scanned data (#2021). Fails when a refusal text in the
# shipped Kotlin of chains/, core/, shared/src/main or app/src/main interpolates anything but a compile-time limit or a field name, or when a
# refusal in chains/ passes on an exception text. PrivateKey.kt is left out: it counts what was typed on the device, not a scan.
#
# Usage: scripts/ci/check-refusal-echo.sh [root]   (root defaults to the repository root)
set -euo pipefail

root=${1:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}

python3 -I - "$root" <<'PY'
import os
import re
import sys

root = sys.argv[1]
CALL = re.compile(r'(Refusal|Refused|Rejected|malformed)\(\s*"[^"\n]*\$')
ALLOWED = re.compile(r'\$\{?(effective\.max[A-Za-z]+|limits\.max[A-Za-z]+|ParserLimits\.[A-Z_]+|[A-Z][A-Z0-9_]+|name)\}?')
LEFT = re.compile(r'"[^"]*\$')
PASS_ON = re.compile(r'Refus(al|ed)\(e\.message')
EXEMPT = {"shared/src/main/java/app/lensly/core/wallet/PrivateKey.kt"}


def sources(top):
    for base, dirs, files in os.walk(os.path.join(root, top)):
        dirs[:] = sorted(d for d in dirs if d not in ("build", ".gradle") and not d.startswith("."))
        for name in sorted(files):
            path = os.path.relpath(os.path.join(base, name), root).replace(os.sep, "/")
            if name.endswith(".kt") and "/src/test/" not in "/" + path and path not in EXEMPT:
                yield path


def lines_of(path):
    with open(os.path.join(root, path), encoding="utf-8") as f:
        return f.read()


echo = []
for top in ("chains", "core", "shared/src/main", "app/src/main"):
    for path in sources(top):
        text = lines_of(path)
        for match in CALL.finditer(text):
            first = text.count("\n", 0, match.start())
            for number, line in enumerate(text[match.start():match.end()].split("\n"), start=first + 1):
                whole = text.split("\n")[number - 1]
                if LEFT.search(ALLOWED.sub("", whole)):
                    echo.append(f"{path}:{number}:{whole.strip()}")
passed_on = [
    f"{path}:{number}:{line.strip()}"
    for path in sources("chains")
    for number, line in enumerate(lines_of(path).split("\n"), start=1)
    if PASS_ON.search(line)
]
if echo:
    print("error: a refusal text repeats a value read from the request:", *sorted(set(echo)), sep="\n", file=sys.stderr)
if passed_on:
    print("error: a refusal passes on an exception text:", *passed_on, sep="\n", file=sys.stderr)
if echo or passed_on:
    sys.exit(1)
print("check-refusal-echo: no refusal text repeats a value read from the request")
PY
