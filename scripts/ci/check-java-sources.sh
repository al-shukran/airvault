#!/usr/bin/env bash
# Java source may not be added to the build (#2329). Kotlin compiles `internal` to public bytecode, so a Java file in any module could call
# the declarations the compile-time proofs keep to their own module (FS-660: `line`, `Step.Line.Builder`, `Display`, `CallSteps`,
# `ShownSteps.of`). Fails when the tree holds a .java file (any case of the extension, in any directory) that java-sources.sha256 does not
# list with its exact SHA-256, or when a listed file is missing. Today the list is the vendored Brotli decoder in shared/src/main/java/org/brotli.
# Build output (a build/ or .gradle/ directory outside any src/ directory), .git/ and the agent worktrees under .claude/worktrees/ are skipped.
#
# Usage: scripts/ci/check-java-sources.sh [root]   (root defaults to the repository root; the list is always this script's own)
set -euo pipefail

here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
root=${1:-$(cd "$here/../.." && pwd)}

python3 -I - "$root" "$here/java-sources.sha256" <<'PY'
import hashlib
import os
import sys

root, listing = sys.argv[1], sys.argv[2]
SKIP_DIRS = {".git", ".gradle", "build", "node_modules"}
allowed = {}
with open(listing, encoding="utf-8") as f:
    for line in f:
        line = line.strip()
        if line and not line.startswith("#"):
            digest, path = line.split(maxsplit=1)
            allowed[path.lstrip("*")] = digest

found = {}
for directory, subdirs, files in os.walk(root):
    rel = os.path.relpath(directory, root)
    parts = [] if rel == "." else rel.split(os.sep)
    if parts == [".claude"]:
        subdirs[:] = [d for d in subdirs if d != "worktrees"]
    # Build output is skipped outside a src/ tree only; a build directory inside src/ is a source directory like any other.
    if "src" not in parts:
        subdirs[:] = [d for d in subdirs if d not in SKIP_DIRS]
    for name in files:
        if name.lower().endswith(".java"):
            path = os.path.join(directory, name)
            with open(path, "rb") as f:
                found[os.path.relpath(path, root).replace(os.sep, "/")] = hashlib.sha256(f.read()).hexdigest()

unlisted = sorted(p for p in found if p not in allowed)
changed = sorted(p for p in found if p in allowed and found[p] != allowed[p])
missing = sorted(p for p in allowed if p not in found)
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
if unlisted or changed or missing:
    sys.exit(1)
print(f"check-java-sources: {len(found)} Java file(s), all allowlisted")
PY
