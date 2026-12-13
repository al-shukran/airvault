#!/usr/bin/env bash
# Checks the release that the publish job of .github/workflows/release.yml has just published (#3827). Release immutability is a
# repository setting that no workflow token can read (the API needs admin access), so publish cannot refuse before it publishes.
# This script reads the published release instead: it must be immutable, and its assets must be exactly the given files with the
# same SHA-256. Once a release is immutable no token can change its assets, so the digests read here are the ones every download
# gets, and an asset replaced in the draft inside `gh release create` is found.
#
# A release that is not immutable, or whose assets differ, is deleted again and the script fails. A deleted release keeps its tag, so
# once immutability is on a new run of publish can create it; a deleted immutable release's tag name cannot be used again. A release
# that cannot be read, or an asset with no digest, fails the job without deleting anything.
#
# Usage: scripts/ci/check-published-release.sh <file>...   Environment: GH_REPO, TAG and GH_TOKEN (for gh).

set -euo pipefail

: "${GH_REPO:?GH_REPO is not set}" "${TAG:?TAG is not set}"
if [ "$#" -eq 0 ]; then
    echo "::error::check-published-release.sh needs the files of release $TAG."
    exit 1
fi

if ! release=$(gh api "repos/$GH_REPO/releases/tags/$TAG"); then
    echo "::error::Release $TAG cannot be read, so it is not checked: check by hand that it is immutable and holds the verified files."
    exit 1
fi
# The verdict: nothing when the release is right, "delete <why>" when it is wrong, "fail <why>" when it cannot be checked.
verdict=$(python3 -I -c '
import hashlib, json, os, sys
release = json.loads(sys.argv[1])
want = {os.path.basename(p): "sha256:" + hashlib.sha256(open(p, "rb").read()).hexdigest() for p in sys.argv[2:]}
have = {a.get("name"): a.get("digest") for a in release.get("assets") or []}
if release.get("draft") is not False:
    print("fail is still a draft")
elif release.get("immutable") is not True:
    print("delete was published as mutable (immutable: %s): turn on release immutability (Settings > General > Releases), then run publish again" % json.dumps(release.get("immutable")))
elif sorted(have) != sorted(want):
    print("delete has the assets %s, not %s" % (", ".join(sorted(map(str, have))), ", ".join(sorted(want))))
elif any(not have[n] for n in want):
    print("fail has an asset with no digest")
else:
    wrong = [n for n in sorted(want) if have[n] != want[n]]
    if wrong:
        print("delete has assets that are not the verified files: %s" % ", ".join("%s is %s, not %s" % (n, have[n], want[n]) for n in wrong))
' "$release" "$@") || verdict="fail cannot be compared with the verified files"

case "$verdict" in
    "")
        echo "Release $TAG is immutable and its assets are the verified files."
        ;;
    delete\ *)
        echo "::error::Release $TAG ${verdict#delete }. The release is deleted again; its tag stays (docs/releasing.md, Release Immutability)."
        gh release delete "$TAG" --yes || echo "::error::Release $TAG could not be deleted: delete it by hand."
        exit 1
        ;;
    *)
        echo "::error::Release $TAG ${verdict#fail }: check by hand that it is immutable and holds the verified files."
        exit 1
        ;;
esac
