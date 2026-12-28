#!/usr/bin/env python3
"""Fails a pull request that changes code shipped in Lensly unless the pull request carries the label touches-lensly.

Usage: scripts/ci/check-touches-lensly.py --base <sha> [--head <sha>] [--root <dir>]
  Runs in ci.yml (job checks, step "Touches-Lensly label"). It reads GITHUB_EVENT_NAME, GITHUB_REPOSITORY, PR_NUMBER and GH_TOKEN
  from the environment. Any event other than pull_request (a push to master, a schedule, a local run) prints a skip line and passes.
  The changed files are the names listed by git diff --no-renames base...HEAD in --root (default: the working directory), so a
  rename or a delete out of a protected path counts through its old name. When HEAD is the merge of --head into a base branch
  commit (the merge commit GitHub checks out), that first parent replaces --base: the base the event records can be older, and
  would count the base branch's own commits as changes of the pull request. The labels come from the API (gh api, with the job's
  pull-requests: read permission). An unreadable diff or unreadable labels fail the check.

Protected: under app/, shared/, vault/, vault-gate/ and abi/, the files in src/ and the module's build.gradle.kts; under core/<module>/
and chains/<chain>/common/ or chains/<chain>/signer/, the same; under islands/, the files in src/ and the Cargo.toml and Cargo.lock
files. Free: the test source sets (src/test*, src/androidTest*), chains/<chain>/wallet/, lumio/, lumio-gate/, chains/_template/
and everything else.
"""
import os
import re
import subprocess
import sys

LABEL = "touches-lensly"
MESSAGE = "This pull request changes code that ships in Lensly. Add the label touches-lensly if that is intended."
MODULES = ("app", "shared", "vault", "vault-gate", "abi")
FREE_PREFIXES = ("lumio/", "lumio-gate/", "chains/_template/")
TEST_SET = re.compile(r"(^|/)src/(test|androidTest)[^/]*/")
WALLET = re.compile(r"chains/[^/]+/wallet/")
CORE_OR_CHAIN = re.compile(r"(core/[^/]+|chains/[^/]+/(?:common|signer))/(.*)")
REPOSITORY = re.compile(r"[\w.-]+/[\w.-]+")


class Unreadable(Exception):
    pass


def module_source(rel):
    return rel.startswith("src/") or rel == "build.gradle.kts"


def protected(path):
    if path.startswith(FREE_PREFIXES) or WALLET.match(path) or TEST_SET.search(path):
        return False
    if path.startswith("islands/"):
        return path.startswith("islands/src/") or os.path.basename(path) in ("Cargo.toml", "Cargo.lock")
    for module in MODULES:
        if path.startswith(module + "/"):
            return module_source(path[len(module) + 1:])
    match = CORE_OR_CHAIN.match(path)
    return match is not None and module_source(match.group(2))


def run(argv):
    try:
        done = subprocess.run(argv, capture_output=True, text=True, check=False)
    except OSError as error:
        raise Unreadable("%s cannot run: %s" % (argv[0], error))
    if done.returncode != 0:
        raise Unreadable("%s failed: %s" % (argv[0], done.stderr.strip() or "exit %d" % done.returncode))
    return done.stdout


def merged_into(root, head):
    """The first parent of HEAD when HEAD is a merge whose second parent is head, else None."""
    parents = run(["git", "-C", root, "rev-list", "--parents", "-n", "1", "HEAD"]).split()[1:]
    return parents[0] if len(parents) == 2 and parents[1] == head else None


def changed_files(root, base, head):
    if not base:
        raise Unreadable("no base commit")
    base = merged_into(root, head) or base
    listing = run(["git", "-C", root, "diff", "--no-renames", "--name-only", "-z", base + "...HEAD"])
    return [name for name in listing.split("\0") if name]


def labels(repo, number):
    if not REPOSITORY.fullmatch(repo) or not number.isdigit():
        raise Unreadable("the repository or the pull request number is not set")
    listing = run(["gh", "api", "--paginate", "repos/%s/issues/%s/labels" % (repo, number), "--jq", ".[].name"])
    return {line.strip() for line in listing.splitlines() if line.strip()}


def option(argv, name, default):
    if name not in argv:
        return default
    index = argv.index(name)
    if index + 1 >= len(argv):
        raise SystemExit("usage: check-touches-lensly.py --base <sha> [--head <sha>] [--root <dir>]")
    return argv[index + 1]


def main(argv):
    base = option(argv, "--base", "")
    head = option(argv, "--head", "")
    root = option(argv, "--root", ".")
    if os.environ.get("GITHUB_EVENT_NAME") != "pull_request":
        print("touches-lensly: skipped, the event is not a pull request")
        return 0
    try:
        files = changed_files(root, base, head)
        names = labels(os.environ.get("GITHUB_REPOSITORY", ""), os.environ.get("PR_NUMBER", ""))
    except Unreadable as error:
        print("error: the changed files or the labels cannot be read, so the check fails: %s" % error, file=sys.stderr)
        return 1
    hits = sorted(path for path in files if protected(path))
    if not hits:
        print("touches-lensly: ok, no protected file changed")
        return 0
    if LABEL in names:
        print("touches-lensly: ok, %d protected file(s) and the label %s" % (len(hits), LABEL))
        return 0
    print("error: " + MESSAGE, file=sys.stderr)
    print("Protected files:", file=sys.stderr)
    for path in hits:
        print("  " + path, file=sys.stderr)
    return 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
