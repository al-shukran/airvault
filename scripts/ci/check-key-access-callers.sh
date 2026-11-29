#!/usr/bin/env bash
# Fails when a shipped source file reaches raw private key bytes, builds or returns a KeyAccess that no core scope wraps, or signs
# with a primitive under chains/, and the file is not listed in scripts/ci/key-access-callers.txt (FS-657, properties 3 and 4). Every
# source set counts except the test sets: test, androidTest and testFixtures. testFixtures holds test-only helpers that a module's
# tests share (chains/evm/signer/src/testFixtures holds Secp256k1), so the guard never scans it as production. Debug and benchmark
# source sets do count, since they ship. The patterns:
#   withPrivateKey                     the only KeyAccess call that hands raw private key bytes to a caller (KeyAccess.kt)
#   ": KeyAccess", "KeyAccess by"      a class, object or function that implements or returns a KeyAccess, which no core scope wraps
#   WalletKeyAccess(, SingleKeyAccess(, StoredKeyAccess(   constructions of the unscoped holders of a seed or a private key
#   a signing primitive under chains/  web3j's ECKeyPair, Bip32ECKeyPair and Sign.signMessage, bouncycastle's Ed25519 and ECDSA signers and
#                                      private key parameters, bitcoin-kmp's Crypto.signSchnorr, and Secp256k1.sign, which takes raw key
#                                      bytes. A chain app signs only through KeyAccess.signEcdsaSecp256k1, signSchnorrBip340 and signEd25519.
#
# Usage: scripts/ci/check-key-access-callers.sh [root]   (root defaults to the repository root)
set -euo pipefail

root=${1:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}

python3 -I - "$root" <<'PY'
import os
import re
import sys

root = sys.argv[1]
allowlist = "scripts/ci/key-access-callers.txt"
spec = "docs/formal-verification/fs-657-key-scope-boundaries.md"
RAW_KEY = re.compile(r"\bwithPrivateKey\b")
UNSCOPED = re.compile(
    r"(?:\bclass\s+\w+|\bobject|\))\s*:\s*KeyAccess\b|:\s*KeyAccess\s+by\b|\b(?:WalletKeyAccess|SingleKeyAccess|StoredKeyAccess)\s*\("
)
CHAIN_PRIMITIVE = re.compile(
    r"\b(?:ECKeyPair|Bip32ECKeyPair|Ed25519Signer|Ed25519PrivateKeyParameters|ECDSASigner|ECPrivateKeyParameters|Secp256k1\.sign)\b"
    r"|\bSign\.signMessage\b|\bCrypto\.signSchnorr\b"
)
COMMENT = re.compile(r'//[^\n]*|/\*.*?\*/|"""(?:.|\n)*?"""|"(?:\\.|[^"\\\n])*"|\'(?:\\.|[^\\\'\n])\'', re.S)
errors = []


def error(message):
    errors.append(f"check-key-access-callers: error: {message}")


def files(name_test):
    for directory, subdirs, names in os.walk(root):
        # Hidden directories (.git, .claude, .gradle) and build outputs are not source.
        subdirs[:] = sorted(d for d in subdirs if not d.startswith(".") and d not in ("build", "node_modules"))
        for name in sorted(names):
            if name_test(name):
                path = os.path.join(directory, name)
                yield os.path.relpath(path, root).replace(os.sep, "/"), path


def shipped(relative):
    # <module>/src/<source set>/...: every source set except the test ones (test, testFixtures, androidTest and their variants).
    parts = relative.split("/")
    if "src" not in parts:
        return False
    index = parts.index("src")
    return index + 2 < len(parts) and not parts[index + 1].startswith(("test", "androidTest"))


def strip_comments(text):
    return COMMENT.sub(lambda m: re.sub(r"[^\n]", " ", m.group()) if m.group().startswith(("//", "/*")) else m.group(), text)


# Each entry is "<path> # <reason>".
entries = {}
with open(os.path.join(root, allowlist), encoding="utf-8") as listing:
    for number, raw in enumerate(listing, 1):
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        path, _, reason = line.partition("#")
        if not reason.strip():
            error(f"{allowlist}:{number}: the entry for {path.strip()} has no reason after '#'")
        entries[path.strip()] = reason.strip()

callers = {}
for relative, path in files(lambda name: name.endswith((".kt", ".java"))):
    if not shipped(relative):
        continue
    with open(path, encoding="utf-8") as source:
        code = strip_comments(source.read())
    patterns = [RAW_KEY, UNSCOPED]
    if relative.startswith("chains/"):
        patterns.append(CHAIN_PRIMITIVE)
    found = []
    for pattern in patterns:
        for match in pattern.finditer(code):
            found.append((code.count("\n", 0, match.start()) + 1, " ".join(match.group().split())))
    if found:
        callers[relative] = sorted(found)

for relative in sorted(callers.keys() - entries.keys()):
    where = ", ".join(f"line {number} {text}" for number, text in callers[relative])
    error(f"{relative} reaches raw key material, builds or returns an unscoped KeyAccess, or signs with a primitive ({where}) and is "
          f"not in {allowlist}. A new use needs a review under FS-657 ({spec}) and a line in {allowlist} with its reason")
for relative in sorted(entries.keys() - callers.keys()):
    error(f"{relative} is in {allowlist}, but no shipped file there matches a key access pattern. Remove its line")

if errors:
    print("\n".join(errors), file=sys.stderr)
    sys.exit(1)
print(f"check-key-access-callers: {len(callers)} shipped file(s) match a key access pattern, all listed in {allowlist}")
PY
