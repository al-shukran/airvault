#!/usr/bin/env python3
"""Fails when design/design-index.html gives a SHA-256 that a file it lists does not have (#4271).

A row that names a file and gives its digest in the title of its last cell must match the file's SHA-256.
"""
import hashlib
import os
import re
import sys

DESIGN = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "design"))
ROW = re.compile(r'<a href="([^"]+)">[^<]*</a></td><td class=n>[^<]*</td><td class=h title="([0-9a-f]{64})">')


def main() -> int:
    with open(os.path.join(DESIGN, "design-index.html"), encoding="utf-8") as index:
        rows = ROW.findall(index.read())
    if not rows:
        print("check-design-index: no row with a SHA-256 in design/design-index.html", file=sys.stderr)
        return 1
    bad = []
    for href, listed in rows:
        path = os.path.join(DESIGN, href)
        if not os.path.isfile(path):
            bad.append(f"{href}: listed but missing")
            continue
        with open(path, "rb") as f:
            actual = hashlib.sha256(f.read()).hexdigest()
        if actual != listed:
            bad.append(f"{href}: index says {listed}, file is {actual}")
    for line in bad:
        print(f"check-design-index: {line}", file=sys.stderr)
    if bad:
        return 1
    print(f"check-design-index: {len(rows)} listed files match their SHA-256")
    return 0


if __name__ == "__main__":
    sys.exit(main())
