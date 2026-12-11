#!/usr/bin/env python3
"""Writes the SBOM of one app's release runtime classpath, for the GitHub release of its tag (AV-002).

Usage: release-sbom.py <module> <tag> <commit> <out-dir>

  module   the Gradle project that builds the release APK: app (Lensly) or lumio (Lumio)
  tag      the release tag, lensly-v<version> or lumio-v<version>
  commit   the commit the tag points at, GITHUB_SHA in release.yml
  out-dir  the folder the file <tag>-sbom.json is written to

The components are read from Gradle's own dependency report of releaseRuntimeClasspath, so they are the libraries the APK is built
from. The file is CycloneDX 1.5 JSON and records the commit under the metadata property git:commit. The report lists each resolved
coordinate once per place it is used; the SBOM keeps each group:name:version once.
"""

import json
import re
import subprocess
import sys
from pathlib import Path

CONFIGURATION = "releaseRuntimeClasspath"
# A coordinate line of the report: "+--- group:name:version", optionally "-> resolved" and a marker such as "(*)" or "FAILED".
LINE = re.compile(r"(?:\+---|\\---) ([A-Za-z0-9_.\-]+):([A-Za-z0-9_.\-]+):(\S+)(.*)$")
TAG = re.compile(r"^(lensly|lumio)-v(.+)$")


def report(module: str) -> str:
    done = subprocess.run(
        ["./gradlew", "--no-daemon", "-q", f":{module}:dependencies", "--configuration", CONFIGURATION],
        capture_output=True,
        text=True,
        check=False,
    )
    if done.returncode != 0:
        sys.exit(f"release-sbom: Gradle could not write the dependency report of :{module}:\n{done.stderr}")
    return done.stdout


def components(text: str) -> list[tuple[str, str, str]]:
    found = set()
    for line in text.splitlines():
        match = LINE.search(line)
        if match is None:
            continue
        group, name, version, rest = match.groups()
        if "FAILED" in rest:
            sys.exit(f"release-sbom: {group}:{name} does not resolve, so the SBOM would be incomplete")
        resolved = re.search(r"-> (\S+)", rest)
        found.add((group, name, resolved.group(1) if resolved else version))
    return sorted(found)


def main() -> None:
    if len(sys.argv) != 5:
        sys.exit(__doc__)
    module, tag, commit, out_dir = sys.argv[1:]
    match = TAG.fullmatch(tag)
    if match is None:
        sys.exit(f"release-sbom: {tag} is neither lensly-v<version> nor lumio-v<version>")
    if re.fullmatch(r"[0-9a-f]{40}", commit) is None:
        sys.exit(f"release-sbom: {commit} is not a full commit SHA")
    app, version = match.groups()
    listed = components(report(module))
    if not listed:
        sys.exit(f"release-sbom: the report of :{module}:{CONFIGURATION} lists no dependency")
    bom = {
        "bomFormat": "CycloneDX",
        "specVersion": "1.5",
        "version": 1,
        "metadata": {
            "component": {"type": "application", "name": app, "version": version, "bom-ref": tag},
            "properties": [
                {"name": "git:commit", "value": commit},
                {"name": "gradle:configuration", "value": CONFIGURATION},
            ],
        },
        "components": [
            {
                "type": "library",
                "group": group,
                "name": name,
                "version": ver,
                "purl": f"pkg:maven/{group}/{name}@{ver}",
                "bom-ref": f"pkg:maven/{group}/{name}@{ver}",
            }
            for group, name, ver in listed
        ],
    }
    out = Path(out_dir) / f"{tag}-sbom.json"
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(bom, indent=2) + "\n")
    print(f"release-sbom: {out} records commit {commit} and {len(listed)} components")


if __name__ == "__main__":
    main()
