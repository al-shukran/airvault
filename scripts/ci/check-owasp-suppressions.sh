#!/usr/bin/env bash
# Every OWASP suppression pin in app/owasp-suppressions.xml and lumio/owasp-suppressions.xml must match a dependency that the build resolves (#4279, #4278). A pin that
# matches none leaves its CVE reported again, and the nightly full check fails for it. A coordinate that gradle/libs.versions.toml declares
# resolves to the version the catalog declares. Any other coordinate resolves to the components of gradle/verification-metadata.xml. The
# metadata keeps the versions that a bump replaced (the zxing-cpp 3.1.1 component stays after the move to 3.2.2), so it is not read for a
# declared coordinate. A packageUrl with regex="true" matches a coordinate when the whole regex matches its pkg:maven URL, as OWASP does.
# A file that cannot be read, a regex that does not compile and a file with no packageUrl fail too, because no pin can then be checked.
#
# Usage: scripts/ci/check-owasp-suppressions.sh [root]   (root defaults to the repository root)
set -euo pipefail

root=${1:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}

python3 -I - "$root" <<'PY'
import re
import sys
import tomllib
import xml.etree.ElementTree as ET
from pathlib import Path

root = Path(sys.argv[1])


def fail(message):
    print(f"check-owasp-suppressions: error: {message}", file=sys.stderr)
    sys.exit(1)


def local(tag):
    return tag.rsplit("}", 1)[-1]


def read_xml(relative):
    try:
        return ET.parse(root / relative).getroot()
    except (OSError, ET.ParseError) as error:
        fail(f"{relative} cannot be read: {error}")


def read_toml(relative):
    try:
        with (root / relative).open("rb") as handle:
            return tomllib.load(handle)
    except (OSError, tomllib.TOMLDecodeError) as error:
        fail(f"{relative} cannot be read: {error}")


catalog = read_toml("gradle/libs.versions.toml")
versions = catalog.get("versions", {})
declared = {}  # (group, name) -> the version that the catalog declares
for entry in catalog.get("libraries", {}).values():
    if isinstance(entry, str):
        parts = entry.split(":") + [None, None]
        group, name, version = parts[0], parts[1], parts[2]
    else:
        if "module" in entry:
            group, _, name = entry["module"].partition(":")
        else:
            group, name = entry.get("group"), entry.get("name")
        version = entry.get("version")
        if isinstance(version, dict):
            ref = version.get("ref")
            if ref is not None and ref not in versions:
                fail(f"gradle/libs.versions.toml: version ref {ref} is not in [versions]")
            version = versions[ref] if ref is not None else (version.get("strictly") or version.get("require"))
    if group and name and version:
        declared[(group, name)] = version

resolved = set()
components = [e for e in read_xml("gradle/verification-metadata.xml").iter() if isinstance(e.tag, str) and local(e.tag) == "component"]
if not components:
    fail("gradle/verification-metadata.xml lists no component, so no dependency can be checked")
for component in components:
    key = (component.get("group"), component.get("name"))
    if key not in declared:
        resolved.add(f"pkg:maven/{key[0]}/{key[1]}@{component.get('version')}")
for (group, name), version in declared.items():
    resolved.add(f"pkg:maven/{group}/{name}@{version}")

checked, unmatched = 0, []
for rel in ("app/owasp-suppressions.xml", "lumio/owasp-suppressions.xml"):
    file_checked = 0
    for element in read_xml(rel).iter():
        if not isinstance(element.tag, str) or local(element.tag) != "packageUrl":
            continue
        file_checked += 1
        pattern = (element.text or "").strip()
        if element.get("regex") == "true":
            try:
                compiled = re.compile(pattern)
            except re.error as error:
                fail(f"{rel} packageUrl {pattern} is not a regex: {error}")
            matched = any(compiled.fullmatch(purl) for purl in resolved)
        else:
            matched = pattern in resolved
        if not matched:
            unmatched.append((rel, pattern))
    if file_checked == 0:
        fail(f"{rel} holds no packageUrl, so no pin can be checked")
    checked += file_checked

for rel, pattern in unmatched:
    print(f"check-owasp-suppressions: error: {rel} packageUrl {pattern} matches no resolved dependency (gradle/libs.versions.toml or gradle/verification-metadata.xml), so its CVE is reported again", file=sys.stderr)
if unmatched:
    sys.exit(1)
print(f"check-owasp-suppressions: {checked} packageUrl pin(s) match a resolved dependency")
PY
