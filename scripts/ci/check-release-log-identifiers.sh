#!/usr/bin/env bash
# A Log call in a source set's main code must not name an account identifier (a wallet id, account key, derivation path, address, xpub,
# txid or amount) unless it sits under BuildConfig.DEBUG, because release logs can be read through adb and shared bug reports (#1905).
# Fails when a Kotlin or Java file under any module's src/main, src/release or src/benchmark has a Log.v/d/i/w/e/wtf/println call whose
# message interpolates an identifier whose name ends in key, walletId, path, address, xpub, txid, amount, identity, sats or balance ("${snapshot.key}" and
# "$walletId" are hits, "${keystore}" is not). The call is checked across its continuation lines, and it is exempt when an enclosing
# block or the same statement is gated by "if (BuildConfig.DEBUG)". Log is also matched through an import alias
# (import android.util.Log as X) or a variable alias (val X = Log). A fun with a block body that passes one of its parameters to an
# ungated Log call is a helper: a call to it with such a literal is a hit too (#2018).
# Limits: a sensitive value concatenated with + rather than interpolated is not seen; a fun with an expression body is not a helper;
# a helper that only forwards to another helper is not followed.
#
# Usage: scripts/ci/check-release-log-identifiers.sh [root]   (root defaults to the repository root)
set -euo pipefail

root=${1:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}

python3 -I - "$root" <<'PY'
import os
import re
import sys

SKIP_DIRS = {".git", ".gradle", "build", "node_modules"}
LOG_CALL = r"(?:v|d|i|w|e|wtf|println)"
GATE = re.compile(r"\bif\s*\(\s*BuildConfig\.DEBUG\s*\)")
FUN = re.compile(r"\bfun\s+(?:<[^>]*>\s*)?(?:[\w.]+\.)?(\w+)\s*\(([^)]*)\)")
ALIAS = re.compile(r"^\s*import\s+android\.util\.Log\s+as\s+(\w+)\s*$|^\s*(?:(?:private|internal)\s+)?(?:val|var)\s+(\w+)\s*=\s*(?:android\.util\.)?Log\s*$", re.M)
STRING = re.compile(r'"(?:\\.|[^"\\])*"')
TEMPLATE = re.compile(r"\$\{([^}]*)\}|\$([A-Za-z_]\w*)")
IDENTIFIER = re.compile(r"[A-Za-z_]\w*")
SENSITIVE = re.compile(r"(?i)(key|walletid|path|address|xpub|txid|amount|identity|sats|balance)$")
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
    """Walks the argument list from begin with parens open. Returns the parentheses still open at the end of the line, the string literals
    of the call on this line and the identifiers of its arguments."""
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
    return max(parens, 0), literals, IDENTIFIER.findall(code[begin:end])


def logs_in(text):
    names = {"Log"}
    for alias, variable in ALIAS.findall(text):
        names.add(alias or variable)
    return names


def scan(lines, logs, helpers):
    """Returns (hits, forwarders). A hit is (line number, name) for each ungated call that interpolates a sensitive identifier in a literal
    argument. A forwarder is the name of a fun whose parameter an ungated Log call writes."""
    alternatives = [r"\b(?:%s)\.%s\(" % ("|".join(sorted(logs)), LOG_CALL)]
    if helpers:
        alternatives.append(r"\b(?:%s)\(" % "|".join(sorted(helpers)))
    call = re.compile("|".join(alternatives))
    hits = []
    forwarders = set()
    depth = 0
    gates = []  # the brace depth outside each open BuildConfig.DEBUG block
    funs = []  # (name, parameter names, brace depth outside the body) of each open fun with a block body
    parens = 0  # open parentheses of a call that continues from an earlier line
    parens_log = False  # whether that call is a Log call
    gated = False
    for number, raw in enumerate(lines, 1):
        if raw.lstrip().startswith(("//", "/*", "*")):
            continue
        code = blank(raw)
        gate = GATE.search(code)
        fun = FUN.search(code)
        if fun and code.find("{", fun.end()) >= 0:
            brace = code.find("{", fun.end())
            opened = depth + code[:brace].count("{") - code[:brace].count("}")
            funs.append((fun.group(1), set(re.findall(r"(\w+)\s*:", fun.group(2))), opened))
        parts = []
        if parens > 0:
            parens, literals, tokens = arguments(raw, code, 0, parens)
            parts.append((gated, literals, tokens, parens_log))
        for match in call.finditer(code):
            gated = bool(gates) or (gate is not None and gate.start() < match.start())
            is_log = match.group().split(".")[0] in logs
            parens, literals, tokens = arguments(raw, code, match.end() - 1, 0)
            parens_log = is_log
            parts.append((gated, literals, tokens, is_log))
        for is_gated, literals, tokens, is_log in parts:
            if is_gated:
                continue
            hits += [(number, name) for literal in literals for name in sensitive_names(literal)]
            if is_log and funs and funs[-1][1] & set(tokens):
                forwarders.add(funs[-1][0])
        if gate is not None and code[gate.end():].lstrip().startswith("{"):
            gates.append(depth)
        for char in code:
            if char == "{":
                depth += 1
            elif char == "}":
                depth -= 1
                while gates and depth <= gates[-1]:
                    gates.pop()
        while funs and depth <= funs[-1][2]:
            funs.pop()
    return hits, forwarders


files = []
for directory, subdirs, names in os.walk(root):
    parts = os.path.relpath(directory, root).split(os.sep)
    if "src" not in parts:
        subdirs[:] = [d for d in subdirs if d not in SKIP_DIRS]
    if "src" not in parts or parts[parts.index("src") + 1:][:1] not in (["main"], ["release"], ["benchmark"]):
        continue
    for name in names:
        if not name.endswith((".kt", ".java")):
            continue
        path = os.path.join(directory, name)
        with open(path, encoding="utf-8", errors="replace") as source:
            text = source.read()
        files.append((os.path.relpath(path, root), text.splitlines(), logs_in(text)))

# Pass 1 finds the helpers; pass 2 checks every Log call and every call of a helper.
helpers = set()
for _, lines, logs in files:
    helpers |= scan(lines, logs, set())[1]
hits = []
for path, lines, logs in files:
    for number, identifier in scan(lines, logs, helpers)[0]:
        hits.append(f"{path}:{number}: ${{{identifier}}}")

if hits:
    print("check-release-log-identifiers: error: a release Log call names an account identifier outside BuildConfig.DEBUG (#1905):", file=sys.stderr)
    for hit in sorted(set(hits)):
        print(hit, file=sys.stderr)
sys.exit(1 if hits else 0)
PY
