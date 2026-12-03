#!/usr/bin/env bash
# Fails when a chain module (chains/**) declares a dependency that scripts/ci/chains-dependencies.txt does not list, or reaches a module
# outside chains/, core/ and abi/ through the project graph (FS-657, property 3). A chain can then reach the key holders in shared/,
# app/ or lumio/ only by a new edge, and that edge fails here.
#
# It reads every build.gradle.kts of the repository (build outputs skipped) and checks:
#   1. each dependency of a chain module, a project(":path") or a libs.<name> catalog entry, is listed for that module with a reason;
#   2. a chain module's project dependency lies under chains/, core/ or abi/;
#   3. a chain module's dependencies, followed transitively through every module's project(":path") edges, stay under chains/, core/ or abi/;
#   4. no chain module uses a literal coordinate ("group:name:version") or a dependency form the guard cannot read;
#   5. testFixtures(...) is used only in a test configuration (name starting with test, androidTest or testFixtures): test-only classes
#      must not reach the main, debug or release classpath of any module.
# A listed entry whose dependency no longer exists fails too, so the list matches the build.
#
# Known limits: dependencies added through a version-catalog entry keep their name, so a catalog change that points an existing name at
# another artifact passes; review changes to gradle/libs.versions.toml. A project(...) built at run time (for example a forEach loop, as in
# core/conformance) is not read, so its edges are not followed.
#
# Usage: scripts/ci/check-chains-dependencies.sh [root]   (root defaults to the repository root)
set -euo pipefail

root=${1:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}

python3 -I - "$root" <<'PY'
import os
import re
import sys
from collections import deque

root = sys.argv[1]
allowlist = "scripts/ci/chains-dependencies.txt"
errors = []


def error(message):
    errors.append(f"check-chains-dependencies: error: {message}")


CONFIGURATIONS = (
    "api|implementation|compileOnly|runtimeOnly|testImplementation|testCompileOnly|testRuntimeOnly|testFixturesApi|"
    "testFixturesImplementation|testFixturesCompileOnly|testFixturesRuntimeOnly|androidTestImplementation|androidTestCompileOnly|"
    "debugImplementation|releaseImplementation|kapt|ksp|annotationProcessor"
)
DECLARATION = re.compile(rf"^\s*(?:{CONFIGURATIONS})\s*\(")
CALL = re.compile(r"^\s*([A-Za-z]\w*)\s*\(")
TEST_CONFIGURATIONS = ("test", "androidTest", "testFixtures")
ANY_PROJECT = re.compile(r"\bproject\s*\(")
PROJECT = re.compile(r'\bproject\(\s*"(:[^"]+)"\s*\)')
TEST_FIXTURES = re.compile(r"\btestFixtures\s*\(")
LIBRARY = re.compile(r"\blibs\.[A-Za-z]\w*(?:\.\w+)*")
COORDINATE = re.compile(r'"(?!:)[^"\n]*:[^"\n]*"')


def build_files():
    for directory, subdirs, names in os.walk(root):
        subdirs[:] = sorted(d for d in subdirs if d != "build" and not d.startswith("."))
        for name in sorted(names):
            if name in ("build.gradle.kts", "build.gradle"):
                path = os.path.join(directory, name)
                yield os.path.relpath(path, root).replace(os.sep, "/"), path


def directory_of(gradle):
    return gradle[1:].replace(":", "/")


def allowed_tree(module):
    return module.startswith(("chains/", "core/")) or module == "abi" or module.startswith("abi/")


modules = {}
edges = {}
libraries = {}
for relative, path in build_files():
    module = os.path.dirname(relative)
    chain = module.startswith("chains/")
    modules[module] = relative
    if chain and relative.endswith("build.gradle"):
        error(f"{relative} is a Groovy build script. Chain modules use build.gradle.kts, which this guard reads")
    with open(path, encoding="utf-8") as source:
        lines = source.read().splitlines()
    for number, raw in enumerate(lines, 1):
        code = re.sub(r"//.*", "", raw)
        where = f"{relative}:{number}"
        if chain and len(ANY_PROJECT.findall(code)) != len(PROJECT.findall(code)):
            error(f'{where} has a project(...) call this guard cannot read; write project(":path") with a literal path')
        call = CALL.match(code)
        if call and TEST_FIXTURES.search(code) and not call.group(1).startswith(TEST_CONFIGURATIONS):
            error(f"{where} puts testFixtures on {call.group(1)}, so test-only classes reach a non-test classpath. "
                  "Use testImplementation or androidTestImplementation")
        if not DECLARATION.match(code):
            continue
        targets = PROJECT.findall(code) + LIBRARY.findall(code)
        for gradle in PROJECT.findall(code):
            edges.setdefault(module, []).append((gradle, where))
        for name in LIBRARY.findall(code):
            libraries.setdefault(module, []).append((name, where))
        if chain:
            for coordinate in COORDINATE.findall(code):
                error(f"{where} declares the literal coordinate {coordinate}. Use the version catalog (libs.<name>) so the list can see it")
            if not targets:
                error(f"{where} declares a dependency this guard cannot read. Use project(\":path\") or a libs.<name> entry")

entries = {}
try:
    with open(os.path.join(root, allowlist), encoding="utf-8") as listing:
        for number, raw in enumerate(listing, 1):
            line = raw.strip()
            if not line or line.startswith("#"):
                continue
            spec, _, reason = line.partition("#")
            parts = spec.split()
            if len(parts) != 2:
                error(f"{allowlist}:{number}: expected '<module> <dependency> # <reason>'")
                continue
            if not reason.strip():
                error(f"{allowlist}:{number}: the entry for {parts[0]} {parts[1]} has no reason after '#'")
            entries[(parts[0], parts[1])] = reason.strip()
except FileNotFoundError:
    error(f"{allowlist} is missing")

used = set()
chain_modules = sorted(m for m in modules if m.startswith("chains/"))
for module in chain_modules:
    for gradle, where in edges.get(module, []):
        if not allowed_tree(directory_of(gradle)):
            error(f"{where} depends on {gradle}, which is outside chains/, core/ and abi/. A chain module reaches only those trees")
        key = (module, gradle)
        if key in entries:
            used.add(key)
        else:
            error(f"{where} depends on {gradle}, which {allowlist} does not list for {module}. A new dependency of a chain module needs "
                  f"a review and a line in {allowlist} with its reason")
    for name, where in libraries.get(module, []):
        key = (module, name)
        if key in entries:
            used.add(key)
        else:
            error(f"{where} uses the library {name}, which {allowlist} does not list for {module}. A new library in a chain module "
                  f"needs a review (a crypto library is a signing surface) and a line in {allowlist} with its reason")
for module, name in sorted(entries.keys() - used):
    error(f"{allowlist} lists {name} for {module}, but {module} has no such dependency. Remove its line")

graph = {}
for module, declared in edges.items():
    graph[module] = [directory_of(gradle) for gradle, _ in declared]
for module in chain_modules:
    parent = {module: None}
    queue = deque([module])
    while queue:
        current = queue.popleft()
        for target in graph.get(current, []):
            if target in parent:
                continue
            parent[target] = current
            if target not in modules:
                error(f"{module} depends on a project with no build file: {target}")
                continue
            if not allowed_tree(target):
                path = [target]
                while parent[path[-1]] is not None:
                    path.append(parent[path[-1]])
                route = " -> ".join(":" + step.replace("/", ":") for step in reversed(path))
                error(f"{module} reaches {':' + target.replace('/', ':')} outside chains/, core/ and abi/ ({route})")
                continue
            queue.append(target)

if errors:
    print("\n".join(errors), file=sys.stderr)
    sys.exit(1)
print(f"check-chains-dependencies: {len(chain_modules)} chain module(s), {len(entries)} allowlisted dependencies, no edge outside "
      "chains/, core/ and abi/, no unlisted library, and no testFixtures outside a test configuration")
PY
