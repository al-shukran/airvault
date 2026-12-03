#!/usr/bin/env bash
# Java source may not be added to the build (#2329). Kotlin compiles `internal` to public bytecode, so a Java file in any module could call
# the declarations the compile-time proofs keep to their own module (FS-660: `line`, `Step.Line.Builder`, `Display`, `CallSteps`,
# `ShownSteps.of`). Fails when the tree holds a .java file (any case of the extension, in any directory) that java-sources.sha256 does not
# list with its exact SHA-256, when a listed file is missing, or when a symbolic link sits in the scanned tree (a link can point a Java
# source outside the scan, #2454). Today the list is the vendored Brotli decoder in shared/src/main/java/org/brotli.
# A .java file under a build/ directory outside any src/ directory is exempt only when git ignores it and does not track it (#2454).
# .gradle/, node_modules/, .git/ and the agent worktrees under .claude/worktrees/ are skipped.
#
# Usage: scripts/ci/check-java-sources.sh [root]   (root defaults to the repository root; the list is always this script's own)
set -euo pipefail

here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
root=${1:-$(cd "$here/../.." && pwd)}

python3 -I - "$root" "$here/java-sources.sha256" <<'PY'
import hashlib
import os
import subprocess
import sys

root, listing = sys.argv[1], sys.argv[2]
SKIP_DIRS = {".git", ".gradle", "node_modules"}
allowed = {}
with open(listing, encoding="utf-8") as f:
    for line in f:
        line = line.strip()
        if line and not line.startswith("#"):
            digest, path = line.split(maxsplit=1)
            allowed[path.lstrip("*")] = digest

# Untracked paths that git ignores. Outside a git repository git fails and the set stays empty, so no build output is exempt.
ignored = set()
listed = subprocess.run(["git", "-C", root, "ls-files", "-z", "--others", "--ignored", "--exclude-standard"], capture_output=True)
if listed.returncode == 0:
    ignored = {p for p in listed.stdout.decode("utf-8", "surrogateescape").split("\0") if p}

found = {}
symlinks = []
for directory, subdirs, files in os.walk(root):
    rel = os.path.relpath(directory, root)
    parts = [] if rel == "." else rel.split(os.sep)
    if parts == [".claude"]:
        subdirs[:] = [d for d in subdirs if d != "worktrees"]
    # Skipped directories are not scanned outside a src/ tree; a build directory inside src/ is a source directory like any other.
    if "src" not in parts:
        subdirs[:] = [d for d in subdirs if d not in SKIP_DIRS]
    for name in subdirs:
        if os.path.islink(os.path.join(directory, name)):
            symlinks.append(os.path.relpath(os.path.join(directory, name), root).replace(os.sep, "/"))
    for name in files:
        path = os.path.join(directory, name)
        rel_path = os.path.relpath(path, root).replace(os.sep, "/")
        if os.path.islink(path):
            symlinks.append(rel_path)
        elif name.lower().endswith(".java"):
            # Build output is exempt outside a src/ tree, and only the untracked files that git ignores (#2454).
            if "src" not in parts and "build" in parts and rel_path in ignored:
                continue
            with open(path, "rb") as f:
                found[rel_path] = hashlib.sha256(f.read()).hexdigest()

unlisted = sorted(p for p in found if p not in allowed)
changed = sorted(p for p in found if p in allowed and found[p] != allowed[p])
missing = sorted(p for p in allowed if p not in found)
symlinks = sorted(symlinks)
if unlisted:
    print("check-java-sources: error: Java source outside the allowlist; Java reaches Kotlin internal declarations (FS-660, #2329):", file=sys.stderr)
    for path in unlisted:
        print(path, file=sys.stderr)
if changed:
    print("check-java-sources: error: an allowlisted Java file changed; its SHA-256 differs from scripts/ci/java-sources.sha256:", file=sys.stderr)
    for path in changed:
        print(path, file=sys.stderr)
if missing:
    print("check-java-sources: error: scripts/ci/java-sources.sha256 lists a Java file that is not in the tree; remove its line:", file=sys.stderr)
    for path in missing:
        print(path, file=sys.stderr)
if symlinks:
    print("check-java-sources: error: symbolic link in the scanned tree; a link can point a Java source outside the scan (#2454):", file=sys.stderr)
    for path in symlinks:
        print(path, file=sys.stderr)
if unlisted or changed or missing or symlinks:
    sys.exit(1)
print(f"check-java-sources: {len(found)} Java file(s), all allowlisted")
PY
