#!/usr/bin/env bash
# Fails when a shipped source file calls a vault entry point or the failure store, and the file is not listed in
# scripts/ci/vault-entry-callers.txt (FS-655, property 3 and the order of an unlock). The entry points are Vault.wipe, unlock,
# unlockWithVaultKey, verify, setFailureLimits and finishPendingWipe, called on a receiver whose name ends in "vault" (holder.vault.wipe(),
# vault?.unlock(), vault::wipe). In a file that names the Vault type, the names only Vault declares are called on any receiver, and
# wipe, unlock and verify are called on a receiver declared as a Vault in that file. The failure store is its constructor, its mutators
# recordKeyFile, recordFailure, recordSuccess and recordLimits, and FailureStore.forget. A listed file also fails when it declares an
# exported component of an AndroidManifest, or lies under a QR, UR or network package that the allowlist header names. An exported
# component's file must not name a class that a listed file declares, unless scripts/ci/vault-entry-exemptions.txt exempts it, and only a
# debug source set may be exempted. Every source set counts except the test sets, since debug and benchmark builds ship.
#
# Usage: scripts/ci/check-vault-entry-callers.sh [root]   (root defaults to the repository root)
set -euo pipefail

root=${1:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}

python3 -I - "$root" <<'PY'
import os
import re
import sys
import xml.etree.ElementTree as ET

root = sys.argv[1]
allowlist = "scripts/ci/vault-entry-callers.txt"
exemption_list = "scripts/ci/vault-entry-exemptions.txt"
spec = "docs/formal-verification/fs-655-vault-fail-closed-wipe.md"
ENTRY = r"(?:wipe|unlock|unlockWithVaultKey|verify|setFailureLimits|finishPendingWipe)"
# Names that only Vault declares in shipped code: any receiver calls them in a file that names the Vault type (imports it or lies in
# its package). The shared names are declared by other classes too, so they count only on a receiver declared as a Vault in the file.
VAULT_ONLY = r"(?:unlockWithVaultKey|setFailureLimits|finishPendingWipe)"
SHARED = r"(?:wipe|unlock|verify)"
VAULT_CALL = re.compile(r"\b\w*[Vv]ault\b\s*\??\.\s*" + ENTRY + r"\b")
VAULT_REF = re.compile(r"\b\w*[Vv]ault\b\s*::\s*" + ENTRY + r"\b")
VAULT_TYPE = re.compile(r"\bVault\b")
TYPED = re.compile(r"\b(\w+)\s*(?::\s*Vault\b|=\s*Vault\s*\()")
ANY_CALL = re.compile(r"\b\w+\s*\??\.\s*" + VAULT_ONLY + r"\b")
ANY_REF = re.compile(r"\b\w+\s*::\s*" + VAULT_ONLY + r"\b")
STORE_USE = re.compile(
    r"(?<!class )\bFailureStore\s*\(|\.(?:recordKeyFile|recordFailure|recordSuccess|recordLimits)\s*\(|\bFailureStore\s*\.\s*forget\b"
)
COMMENT = re.compile(r'//[^\n]*|/\*.*?\*/|"""(?:.|\n)*?"""|"(?:\\.|[^"\\\n])*"|\'(?:\\.|[^\\\'\n])\'', re.S)
DECLARED = re.compile(r"\b(?:class|object|interface)\s+([A-Za-z_]\w*)")
ANDROID = "{http://schemas.android.com/apk/res/android}"
COMPONENTS = ("activity", "activity-alias", "service", "receiver", "provider")
errors = []


def error(message):
    errors.append(f"check-vault-entry-callers: error: {message}")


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


def reasoned_entries(name, text):
    # Each line is "<path> # <reason>"; blank lines and "#" lines are skipped.
    found = {}
    for number, raw in enumerate(text.splitlines(), 1):
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        path, _, reason = line.partition("#")
        if not reason.strip():
            error(f"{name}:{number}: the entry for {path.strip()} has no reason after '#'")
        found[path.strip()] = reason.strip()
    return found


# The allowlist header names the QR, UR and network packages, one "#   <dir>/" line each. Each entry is "<path> # <reason>".
with open(os.path.join(root, allowlist), encoding="utf-8") as listing:
    text = listing.read()
packages = re.findall(r"^#\s+(\S+/)\s*$", text, re.M)
entries = reasoned_entries(allowlist, text)
if not packages:
    error(f"{allowlist}: the header lists no QR, UR or network package")

callers = {}
declared = {}
sources = {}
for relative, path in files(lambda name: name.endswith((".kt", ".java"))):
    if not shipped(relative):
        continue
    with open(path, encoding="utf-8") as source:
        code = strip_comments(source.read())
    sources[relative] = code
    declared[relative] = set(DECLARED.findall(code))
    patterns = [VAULT_CALL, VAULT_REF, STORE_USE]
    if VAULT_TYPE.search(code):
        patterns += [ANY_CALL, ANY_REF]
    typed = sorted(set(TYPED.findall(code)))
    if typed:
        receivers = "(?:" + "|".join(map(re.escape, typed)) + ")"
        patterns += [re.compile(r"\b" + receivers + r"\s*\??\.\s*" + SHARED + r"\b"), re.compile(r"\b" + receivers + r"\s*::\s*" + SHARED + r"\b")]
    found = []
    for pattern in patterns:
        for match in pattern.finditer(code):
            found.append((code.count("\n", 0, match.start()) + 1, " ".join(match.group().split())))
    if found:
        callers[relative] = sorted(found)

# An exported component is an Activity, Service, BroadcastReceiver or ContentProvider with android:exported="true", or with an intent
# filter and no android:exported="false". Only the simple class name is kept, which the allowlisted file's declarations are matched by.
exported = {}
for relative, path in files(lambda name: name == "AndroidManifest.xml"):
    if not shipped(relative):
        continue
    try:
        manifest = ET.parse(path)
    except ET.ParseError as failure:
        error(f"{relative} does not parse as XML: {failure}")
        continue
    for tag in COMPONENTS:
        for element in manifest.iter(tag):
            name = element.get(ANDROID + "name")
            flag = element.get(ANDROID + "exported")
            if name and (flag == "true" or (flag != "false" and element.find("intent-filter") is not None)):
                exported.setdefault(name.rsplit(".", 1)[-1], relative)

for relative in sorted(callers.keys() - entries.keys()):
    where = ", ".join(f"line {number} {text}" for number, text in callers[relative])
    error(f"{relative} calls a vault entry point or the failure store ({where}) and is not in {allowlist}. A new caller needs a review "
          f"under FS-655 ({spec}) and a line in {allowlist} with its reason")
for relative in sorted(entries.keys() - callers.keys()):
    error(f"{relative} is in {allowlist}, but no shipped file there calls a vault entry point or the failure store. Remove its line")
for relative in sorted(callers.keys() & entries.keys()):
    for name in sorted(declared[relative] & exported.keys()):
        error(f"{relative} is listed in {allowlist} and declares {name}, an exported component of {exported[name]}. An exported "
              f"component must not call the vault (FS-655 property 3)")
    for package in packages:
        if relative.startswith(package):
            error(f"{relative} is listed in {allowlist} and lies in {package}, a package that decodes QR or UR codes or talks to the "
                  f"network. A caller there could be driven by a remote message (FS-655 property 3)")

# A reviewed exemption from the exported-component rule below: only a debug source set may be exempted, because a debug build is the
# only place a shell-only component ships.
with open(os.path.join(root, exemption_list), encoding="utf-8") as listing:
    exemptions = reasoned_entries(exemption_list, listing.read())
for relative in sorted(exemptions):
    if "/src/debug/" not in "/" + relative:
        error(f"{exemption_list}: {relative} is not in a debug source set. Only a debug-only component may be exempted (FS-655 property 3)")
    elif relative not in sources:
        error(f"{exemption_list}: {relative} is not a shipped source file. Remove its line")

# An exported component's file must not name a class declared in a listed caller: the component would reach that caller (FS-655 property 3).
listed = {relative: declared[relative] for relative in callers.keys() & entries.keys()}
for relative in sorted(sources):
    if not declared[relative] & exported.keys() or relative in exemptions:
        continue
    for owner in sorted(listed):
        for name in sorted(listed[owner]):
            if owner != relative and re.search(r"\b" + re.escape(name) + r"\b", sources[relative]):
                error(f"{relative} declares an exported component and names {name}, which {owner} declares. {owner} is listed in "
                      f"{allowlist}, so an exported component must not reach the vault through it (FS-655 property 3)")

if errors:
    print("\n".join(errors), file=sys.stderr)
    sys.exit(1)
print(f"check-vault-entry-callers: {len(callers)} shipped file(s) call a vault entry point or the failure store, all listed in {allowlist}")
PY
