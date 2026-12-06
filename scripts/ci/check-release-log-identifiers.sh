#!/usr/bin/env bash
# A Log call in a source set's main code must not name an account identifier (a wallet id, account key, derivation path, address, xpub,
# txid or amount) unless it sits under BuildConfig.DEBUG, because release logs can be read through adb and shared bug reports (#1905).
# Fails when a Kotlin or Java file under any module's src/main, src/release or src/benchmark has a Log.v/d/i/w/e/wtf call whose message interpolates an identifier whose
# name ends in key, walletId, path, address, xpub, txid or amount ("${snapshot.key}" and "$walletId" are hits, "${keystore}" is not). The
# call is checked across its continuation lines, and it is exempt when an enclosing block or the same statement is gated by
# "if (BuildConfig.DEBUG)". Limit: a sensitive value concatenated with + rather than interpolated is not seen.
#
# Usage: scripts/ci/check-release-log-identifiers.sh [root]   (root defaults to the repository root)
set -euo pipefail

root=${1:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}

python3 -I - "$root" <<'PY'
import os
import re
import sys

SKIP_DIRS = {".git", ".gradle", "build", "node_modules"}
LOG = re.compile(r"\bLog\.(?:v|d|i|w|e|wtf)\(")
GATE = re.compile(r"\bif\s*\(\s*BuildConfig\.DEBUG\s*\)")
STRING = re.compile(r'"(?:\\.|[^"\\])*"')
TEMPLATE = re.compile(r"\$\{([^}]*)\}|\$([A-Za-z_]\w*)")
IDENTIFIER = re.compile(r"[A-Za-z_]\w*")
SENSITIVE = re.compile(r"(?i)(key|walletid|path|address|xpub|txid|amount)$")
root = sys.argv[1]


def sensitive_names(raw):
    names = []
    for braced, bare in TEMPLATE.findall(raw):
        names += IDENTIFIER.findall(braced or bare)
    return [name for name in names if SENSITIVE.search(name)]


def blank(raw):
    # A copy of the line with string literals and a // comment blanked to spaces, so an index in it is an index in raw.
    code = STRING.sub(lambda m: '"' + " " * (len(m.group()) - 2) + '"', raw)
    cut = code.find("//")
    return code if cut < 0 else code[:cut] + " " * (len(code) - cut)


def arguments(raw, code, begin, parens):
    """Walks the argument list from begin with parens open. Returns the parentheses still open at the end of the line and the string literals of the call on this line."""
    end = len(code)
    for index in range(begin, len(code)):
        if code[index] == "(":
            parens += 1
        elif code[index] == ")":
            parens -= 1
            if parens == 0:
                end = index + 1
                break
    literals = [m.group() for m in STRING.finditer(raw) if begin <= m.start() < end and code[m.start()] == '"']
    return max(parens, 0), literals


def scan(lines):
    """Returns (line number, name) for each ungated Log call that interpolates a sensitive identifier in its own message."""
    hits = []
    depth = 0
    gates = []  # the brace depth outside each open BuildConfig.DEBUG block
    parens = 0  # open parentheses of a Log call that continues from an earlier line
    gated = False
    for number, raw in enumerate(lines, 1):
        if raw.lstrip().startswith(("//", "/*", "*")):
            continue
        code = blank(raw)
        gate = GATE.search(code)
        parts = []
        if parens > 0:
            parens, literals = arguments(raw, code, 0, parens)
            parts.append((gated, literals))
        for log in LOG.finditer(code):
            gated = bool(gates) or (gate is not None and gate.start() < log.start())
            parens, literals = arguments(raw, code, log.end() - 1, 0)
            parts.append((gated, literals))
        for is_gated, literals in parts:
            if not is_gated:
                hits += [(number, name) for literal in literals for name in sensitive_names(literal)]
        if gate is not None and code[gate.end():].lstrip().startswith("{"):
            gates.append(depth)
        for char in code:
            if char == "{":
                depth += 1
            elif char == "}":
                depth -= 1
                while gates and depth <= gates[-1]:
                    gates.pop()
    return hits


hits = []
for directory, subdirs, files in os.walk(root):
    parts = os.path.relpath(directory, root).split(os.sep)
    if "src" not in parts:
        subdirs[:] = [d for d in subdirs if d not in SKIP_DIRS]
    if "src" not in parts or parts[parts.index("src") + 1:][:1] not in (["main"], ["release"], ["benchmark"]):
        continue
    for name in files:
        if not name.endswith((".kt", ".java")):
            continue
        path = os.path.join(directory, name)
        with open(path, encoding="utf-8", errors="replace") as source:
            for number, identifier in scan(source.read().splitlines()):
                hits.append(f"{os.path.relpath(path, root)}:{number}: ${{{identifier}}}")

if hits:
    print("check-release-log-identifiers: error: a release Log call names an account identifier outside BuildConfig.DEBUG (#1905):", file=sys.stderr)
    for hit in sorted(set(hits)):
        print(hit, file=sys.stderr)
sys.exit(1 if hits else 0)
PY
