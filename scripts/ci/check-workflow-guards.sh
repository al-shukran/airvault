#!/usr/bin/env bash
# Fails when a workflow guard that stops a bad run is removed or reordered. The group check compares the concurrency expression
# as a string, and the release check reads the steps parsed to JSON, so a YAML comment never counts. Neither evaluates the GitHub
# expressions.
#
# comment-run.yml: the concurrency group keeps the trusted-/run- gate, so a comment that is not a trusted /run- command cannot
# cancel a running command (#1209, #1407).
# release.yml: the step that refuses a tag whose commit is not on master comes before the first step that reads any secret other
# than GITHUB_TOKEN, in the same job, so an off-master tag is never signed (#624, #1408). Every job that reads a signing secret
# also has environment: release (whose tag rules keep a branch workflow from reading the secrets), contents: read as its only
# permission, no Gradle, the secrets of one app only (#1493, GitHub advisory on repository-level signing secrets) and no step
# other than the seven of SIGN_STEPS (#1531, #1532, #3651). The build job checks the APK it built for android.util.Log calls with
# scripts/ci/check-release-dex-log.sh, before any job signs it (check_dex_log). release-needs-rebuild (check_rebuild): each sign job needs build, rebuild and
# verify_rebuild; rebuild repeats build's steps on its own runner, and both hold only what the allow-list in check_rebuild names (no
# cache, artifact, container, token or other run's output); verify_rebuild fails unless both reported the same unsigned SHA-256 (#1944). CMakeLists.txt keeps the prefix-map and build-id flags the rebuild match needs (check (d)).
#
# ci.yml: the secrets scan reads .gitleaks.toml from a base commit, never the checkout (#3670). codeql-command.yml: the on-demand gate
# refuses a pull request head outside this repository (#3674, #3662), and the case of its trust step lists only OWNER, MEMBER and
# COLLABORATOR. codeql-command.yml and comment-run.yml: the case on the repository permission in each gate step lets through admin,
# maintain and write only, and refuses everyone else.
# ci.yml: the required check pr-ok never ends as skipped. It runs with if: always() and passes only when both gate jobs succeed, because
# GitHub counts a skipped required check as passing and matches checks by name and commit, so a skipped pr-ok would count as verified for
# any pull request or push with its head commit (#1604). The checks job keeps its Kani scope step and its Kani step (#2596). check_ci pins
# the shape of pr-ok and of both gate jobs, and runs the step of pr-ok on each pair of results.
#
# nightly.yml: the screenshots job needs changes, not build, so it runs beside build (check_screenshots). The reproducible job runs
# scripts/ci/check-reproducible-build.sh on the schedule only, and report reads its result (check_reproducible, #1944). ci.yml: a push to master
# has its own concurrency group (its run id), so master runs never queue behind each other (check (c)).
#
# scripts/ci/sign-release.sh, the one script a sign job runs with the keystore and its password, must hash to SIGN_SCRIPT_SHA256 (#1581).
# Each sign job also refuses to run it unless it hashes to the variable SIGN_SCRIPT_SHA256 of the release environment, which a pull
# request cannot change (#3651). How a deliberate script change lands: scripts/ci/README.md.
#
# release.yml pins one Android build-tools version in its only env key, and publish runs exactly that version (check_build_tools, #3826);
# build and rebuild install the NDK with scripts/ci/install-ndk.sh before Gradle, and that script's NDK version is the ndkVersion of
# both apps (check_ndk, #3826). publish's "Verify the signature and the permissions" step also pins each app's signing-certificate
# SHA-256 digest: it runs apksigner with --print-certs-pem and scripts/ci/check-release-cert.sh hashes the DER bytes of the one PEM
# certificate, refusing v3.1 rotation and multiple signers without reading digest lines from free-form signer text (GHSA-4f29-vvrj-jc8w).
# check_cert_pin runs the step and the script against build-tools 37.0.0 single, rotated, multiple-signer and injected-DN fixtures.
# Every release.yml job with a write permission (or the default ones) runs only after approve_publish,
# the job that waits for the release environment approval and holds nothing, and has no environment itself, so the keystore secrets
# never reach it; publish ends with scripts/ci/check-published-release.sh, unchanged (check_writers, check_published, #3827). In a
# workflow with workflow_dispatch every job with contents: write runs for master only (check_writers, #3827). These are checks of the files in the
# pull request: a branch that edits a workflow runs its own copy, so they keep master's files right and stop nothing on that branch.
#
# comment-run.yml: /run-perf runs on the reference device only for a merged pull request (#3647). Every setup-gradle step is
# cache-disabled or cache-read-only (#3650). The signing script must hash to the pin on the base branch as well, and CODEOWNERS names
# the signing script and this guard (#3651).
#
# Every non-local uses: of every workflow file (a job's reusable workflow or a step's action) is pinned by a 40-character commit SHA
# (check_pinned_uses, #4257). A ./ path names a workflow of this repository and needs no pin.
#
# dependabot.yml: every updates entry has a cooldown of at least 7 days that no dependency or version level skips (check_cooldown).
#
# Usage: scripts/ci/check-workflow-guards.sh   (the static step: scripts/ci/run-step.sh static, in ci.yml)
# WORKFLOWS_DIR names another directory of workflows, SIGN_SCRIPT another sign script, NDK_SCRIPT another NDK install script and CMAKE_LISTS
# another CMakeLists.txt and DEPENDABOT_CONFIG another dependabot.yml; scripts/ci/selftest-guards.sh uses them to
# check the guard against broken copies.

set -euo pipefail

root=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
cd "$root"
workflows=${WORKFLOWS_DIR:-.github/workflows}
sign_script=${SIGN_SCRIPT:-scripts/ci/sign-release.sh}
ndk_script=${NDK_SCRIPT:-scripts/ci/install-ndk.sh}
dependabot=${DEPENDABOT_CONFIG:-.github/dependabot.yml}

failed=0
fail() {
    echo "error: $*" >&2
    failed=1
}

# (a) comment-run.yml: the concurrency group is exactly the trusted-/run- gate: the /run- prefix, the exact trusted-association
# list, and the per-run fallback. Any other text in the expression (a bare author_association, a "true ||" prefix) fails.
group=$(yq '.concurrency.group' "$workflows/comment-run.yml")
gate="startsWith(github.event.comment.body, '/run-') && contains(fromJSON('[\"OWNER\",\"MEMBER\",\"COLLABORATOR\"]'), github.event.comment.author_association) && 'command' || github.run_id"
expected="comment-run-\${{ github.event.issue.number }}-\${{ $gate }}"
[ "$group" = "$expected" ] || fail "comment-run.yml concurrency.group is not exactly: $expected"

# (c) ci.yml: a push to master has a concurrency group of its own (its run id), so no master run waits for another one, and a pull
# request keeps its pr-<number> group.
ci_group=$(yq '.concurrency.group' "$workflows/ci.yml")
ci_expected="ci-\${{ github.event_name == 'pull_request' && format('pr-{0}', github.event.pull_request.number) || github.run_id }}"
[ "$ci_group" = "$ci_expected" ] || fail "ci.yml concurrency.group is not exactly: $ci_expected (a push that shares a group with another push waits behind it)"

# (d) app/src/main/cpp/CMakeLists.txt keeps the flags that make the native library the same bytes from any folder (#1944): both
# prefix-map pairs and the content build id. Without them the rebuild differs and verify_rebuild blocks every release. Comment
# lines do not count.
cmake_lists=${CMAKE_LISTS:-app/src/main/cpp/CMakeLists.txt}
for flag in '-ffile-prefix-map=${CMAKE_CURRENT_SOURCE_DIR}=.' '-fdebug-prefix-map=${CMAKE_CURRENT_SOURCE_DIR}=.' \
    '-ffile-prefix-map=${CMAKE_CURRENT_BINARY_DIR}=.' '-fdebug-prefix-map=${CMAKE_CURRENT_BINARY_DIR}=.' '-Wl,--build-id=sha1'; do
    if ! sed 's/#.*//' "$cmake_lists" 2>/dev/null | tr -s ' \t()' '\n' | grep -qxF -- "$flag"; then
        fail "$cmake_lists lacks $flag outside a comment: without it the native library depends on the build folder and the release rebuild cannot match (#1944)"
    fi
done

# (e) ci.yml: the secrets scan names the base-commit copy of .gitleaks.toml and passes that copy to gitleaks, never the checkout's (#3670).
scan_run=$(yq '.jobs.checks.steps[] | select(.name == "Scan the commits of the event for secrets") | .run' "$workflows/ci.yml")
if ! grep -qF 'git show "$config_sha:.gitleaks.toml" > "$config"' <<<"$scan_run"; then
    fail "ci.yml: the secrets scan does not read .gitleaks.toml from a base commit (#3670)"
fi
if ! grep -qF -- '--config "$config"' <<<"$scan_run" || grep -qF -- '--config .gitleaks.toml' <<<"$scan_run"; then
    fail "ci.yml: the secrets scan passes a config other than the base-commit copy (#3670)"
fi

# (f) codeql-command.yml: the on-demand gate refuses a pull request head that is not in this repository, so fork code never reaches
# the job that writes the CodeQL check (#3674, #3662).
gate_run=$(yq '.jobs.gate.steps[] | select(.id == "trust") | .run' "$workflows/codeql-command.yml")
gate_trimmed=$(sed 's/^[[:space:]]*//' <<<"$gate_run")
if ! grep -qxF '[ "$head_repo" = "$GH_REPO" ] || deny "the pull request head is not in this repository"' <<<"$gate_trimmed"; then
    fail "codeql-command.yml: the on-demand gate does not refuse a pull request head outside this repository (#3674, #3662)"
fi
trust_case=$(sed -n '/^case "$ASSOCIATION" in$/,/^esac$/p' <<<"$gate_trimmed")
expected_case='case "$ASSOCIATION" in
OWNER|MEMBER|COLLABORATOR) ;;
*) deny "no repository permission was looked up" ;;
esac'
[ "$trust_case" = "$expected_case" ] || fail "codeql-command.yml: the case of the on-demand gate's trust step is not exactly: $expected_case"
permission_case=$(sed -n '/^case "$permission" in$/,/^esac$/p' <<<"$gate_trimmed")
expected_case='case "$permission" in
admin|maintain|write) ;;
*) deny "repository permission is $permission" ;;
esac'
[ "$permission_case" = "$expected_case" ] || fail "codeql-command.yml: the permission case of the on-demand gate's trust step is not exactly: $expected_case"

# (f) codeql-command.yml: the concurrency group is exactly the trusted-/run-codeql gate, as comment-run.yml's is in (a). The
# trusted-association list stays in it: a commenter outside the list gets a group of its own and cannot cancel a running request.
codeql_group=$(yq '.concurrency.group' "$workflows/codeql-command.yml")
codeql_gate="github.event.comment.body == '/run-codeql' && contains(fromJSON('[\"OWNER\",\"MEMBER\",\"COLLABORATOR\"]'), github.event.comment.author_association) && 'command' || github.run_id"
codeql_expected="codeql-command-\${{ github.event.issue.number }}-\${{ $codeql_gate }}"
[ "$codeql_group" = "$codeql_expected" ] || fail "codeql-command.yml concurrency.group is not exactly: $codeql_expected"

# (e) comment-run.yml: /run-perf runs on the self-hosted reference device only for a merged pull request (#3647). The gate step reads the
# merge commit (mergeCommit) of the pull request, which is the commit the device checks out for perf.
gate_run=$(yq '.jobs.gate.steps[] | select(.id == "gate") | .run' "$workflows/comment-run.yml")
case "$gate_run" in
    *'--json mergeCommit'*) ;;
    *) fail "comment-run.yml gate step does not read the merge commit: /run-perf would run an unmerged pull request on the self-hosted reference device (#3647)" ;;
esac

# comment-run.yml: the gate step lets through repository write access only, with the same exact-case check as (f).
permission_case=$(sed 's/^[[:space:]]*//' <<<"$gate_run" | sed -n '/^case "$perm" in$/,/^esac$/p')
expected_case='case "$perm" in
admin|maintain|write) ;;
*)
echo "::error::$ACTOR has '"'"'$perm'"'"' permission; only write access may trigger /run-*."
exit 1
;;
esac'
[ "$permission_case" = "$expected_case" ] || fail "comment-run.yml: the permission case of the gate step is not exactly: $expected_case"

# (f) Every setup-gradle step in every workflow is cache-disabled or cache-read-only, so a build of a pull request head never saves an
# entry that a trusted job restores (#3650; ci.yml, release.yml, nightly.yml and record-goldens.yml already do this).
for wf in "$workflows"/*.yml; do
    unsafe=$(yq '[.jobs[].steps[]? | select((.uses // "") | test("^gradle/actions/setup-gradle@")) | select(((.with."cache-disabled" == true) or (.with."cache-read-only" == true)) | not)] | length' "$wf")
    [ "$unsafe" = 0 ] || fail "$(basename "$wf") has a setup-gradle step with neither cache-disabled nor cache-read-only: its build would save cache entries that trusted jobs restore (#3650)"
done

# (g) CODEOWNERS names an owner for the signing script and for this guard, so a change to either asks for a code-owner review (#3651).
for path in scripts/ci/sign-release.sh scripts/ci/check-workflow-guards.sh; do
    awk -v p="/$path" '$1 == p && NF >= 2 { found = 1 } END { exit !found }' .github/CODEOWNERS \
        || fail ".github/CODEOWNERS has no owner line for /$path: a change to it would not ask for a code-owner review (#3651)"
done

# (h) #3651: the signing script must hash to a pin the base branch accepts (origin/${GITHUB_BASE_REF:-master}): its SIGN_SCRIPT_SHA256
# line or a hash on its SIGN_SCRIPT_ACCEPTED line. A deliberate script change lands in two pull requests: the first adds the new hash to
# SIGN_SCRIPT_ACCEPTED with the script unchanged, the second changes the script. One pull request that changes the script and its pin
# together fails, because its hash is not accepted on the base yet.
base_pins=""
if base_guard=$(git show "origin/${GITHUB_BASE_REF:-master}:scripts/ci/check-workflow-guards.sh" 2>/dev/null); then
    base_pins=$(printf '%s\n' "$base_guard" | sed -n -e 's/^SIGN_SCRIPT_SHA256 = "\([0-9a-f]*\)"$/\1/p' -e 's/^SIGN_SCRIPT_ACCEPTED = "\([0-9a-f ]*\)"$/\1/p' | tr '\n' ' ')
fi
[ -n "$base_pins" ] || fail "cannot read SIGN_SCRIPT_SHA256 from origin/${GITHUB_BASE_REF:-master}: fetch the base branch, the signing-script pin is checked against it (#3651)"

# (b) Secrets, in every workflow file, and the refusal order in release.yml (the python below; #624, #1408, #1451, #1465, #1470, #1481).
# Every secret a workflow may read is listed here, one "file expression" per line. Anything else that mentions the secrets context
# fails: secrets.*, secrets['x'], toJSON(secrets), a name not listed, a keystore name outside release.yml.
secret_allow='
cache-cleanup.yml secrets.GITHUB_TOKEN
cla.yml secrets.GITHUB_TOKEN
nightly.yml secrets.NVD_API_KEY
release.yml secrets.LENSLY_KEYSTORE_B64
release.yml secrets.LENSLY_KEYSTORE_PASS
release.yml secrets.LUMIO_KEYSTORE_B64
release.yml secrets.LUMIO_KEYSTORE_PASS
'
# For each workflow file, as raw text and as the parsed YAML (every string, keys included, so "${{ \x73ecrets.X }}" and a quoted
# "secrets": inherit are seen as written), a ${{ }} expression is allowed only when it is exactly a listed expression. Text after a
# ${{ that still names secrets (NFKC, case-folded) fails, so a join(secrets.*, ''), a secrets['x'], a toJSON(secrets) or a "}}" inside
# a string literal cannot hide. A mapping key named secrets fails anywhere (any letter case directly under the workflow or a job)
# except as a job id: no workflow uses a reusable workflow.
#
# release.yml also needs, and checks on the parsed steps (never on text, so a YAML comment never counts):
#  - The refusal is a step with only the keys name, run and id (no if, env, shell, continue-on-error) whose run is exactly the
#    canonical form, line for line (lines split at "\n" only, as bash does; blank lines aside): `set -euo pipefail`, the `git fetch` of origin/master, the top-level
#    `if ! git merge-base --is-ancestor "$GITHUB_SHA" origin/master; then`, any number of `echo "::error::..."` lines that use
#    no expansion but $GITHUB_REF_NAME and $GITHUB_SHA, `exit 1`, `fi`. Any other statement (an earlier `exit 0`, a trap, an alias,
#    a change to GITHUB_SHA or to origin/master) or an operator the shell could read differently is refused, so the shell cannot
#    skip, swallow or redirect the exit.
#  - Only the checkout, pinned by SHA with persist-credentials false and fetch-depth 0, may run before the refusal: no other step can write
#    BASH_ENV or PATH to $GITHUB_ENV / $GITHUB_PATH or run a local action ahead of it.
#  - A secret expression appears only in the env of a step that has a run and no uses, never in a uses: step (its with or env: a remote
#    action's pre script runs before every step, so it would get the secret before the refusal) and never in the run text.
#  - on: is exactly a push of the tags lensly-v* and lumio-v* (no pull_request_target, workflow_dispatch, workflow_run, workflow_call,
#    schedule, branches).
#  - No workflow file has a YAML merge key (<<) or merge tag, which yq drops, so keys hidden in one are never checked.
#  - Names are compared NFKC-normalised and case-folded, so a long s or a full-width letter cannot spell secrets past the check.
#  - The first step that mentions the secrets context comes after the refusal, in the same job. Job-level env, a job-level secrets: key,
#    and workflow-level text count as before step 0.
#  - The workflow and each job have only the keys name, on, permissions, concurrency, jobs / name, needs, if, runs-on, timeout-minutes,
#    environment, permissions, outputs, steps, so no defaults.run.shell, defaults.run.working-directory or env (BASH_ENV, PATH, GIT_DIR)
#    reaches the refusal step, and no continue-on-error can let a job pass after its refusal failed. A job-level if is one of JOB_IF
#    only (the app of the tag, or publish after a sign job succeeded); the refusal is a step of the same job, so it still runs.
#  - A job that reads a secret has environment exactly "release", permissions exactly contents: read (no id-token, no attestations,
#    no write), no Gradle (the word gradle or gradlew as a token, after quotes, backslashes and invisible characters are removed, so
#    gr""adlew counts and an unrelated word does not), and secrets of one app only (LENSLY_ or LUMIO_), so a poisoned build step never
#    shares a runner with a key, and a Lensly release never exposes the Lumio key.
#  - Such a job has exactly the steps of SIGN_STEPS, in that order, and each has exactly the keys and values the script expects. The
#    only run steps are the refusal, the signing-script pin, `bash scripts/ci/sign-release.sh` and the keystore cleanup, so no extra
#    step can send the decoded keystore (in $RUNNER_TEMP) anywhere, and the two artifact steps move only the unsigned and the signed APK.
#    The bytes of sign-release.sh are pinned by SIGN_SCRIPT_SHA256 here and, at run time, by the pin step (#3651), so a command added
#    to the script cannot send it either.
#  - Every step after the refusal has only the keys name, id, run, env, uses and with, so no if (in any letter case), continue-on-error
#    or timeout-minutes can make a step run, or keep running, after the refusal failed. The one exception is the keystore cleanup
#    step: name "Delete the decoded keystore", only name, if and run, with if exactly "always()", which reads no secret.
SECRET_ALLOW=$secret_allow BASE_SIGN_PINS=$base_pins python3 -I - "$workflows" "$sign_script" "$ndk_script" "$dependabot" <<'PY' || failed=1
import fnmatch
import gzip
import hashlib
import json
import os
import re
import subprocess
import sys
import tempfile
import unicodedata
from pathlib import Path

ALLOW = {}
for line in os.environ["SECRET_ALLOW"].splitlines():
    if line.strip():
        name, expression = line.split(None, 1)
        ALLOW.setdefault(name, set()).add(expression.strip())
EXPRESSION = re.compile(r"\$\{\{(.*?)\}\}", re.S)
# A YAML merge key (<<: ..., "<<": ..., ? <<) or a merge tag in a line that is not a comment. yq drops an inline merge, so its keys
# (an if, a continue-on-error) would never be checked.
MERGE = re.compile(r"(?:^|[\s{,\[])[\"']?<<[\"']?\s*:(?:\s|$)|\?\s*[\"']?<<|!!merge|tag:yaml\.org,2002:merge")
# release.yml runs on a push of one of these tags and on nothing else: any other trigger could give the refusal a master commit.
TRIGGER = {"push": {"tags": ["lensly-v*", "lumio-v*"]}}
COMMAND = "git merge-base --is-ancestor \"$GITHUB_SHA\" origin/master"
HEAD = ["set -euo pipefail", "git fetch --no-tags origin '+refs/heads/master:refs/remotes/origin/master'", "if ! " + COMMAND + "; then"]
ERROR = re.compile(r"echo \"::error::(?:[^\"$`\\!]|\$GITHUB_REF_NAME|\$GITHUB_SHA)*\"")
TAIL = ["exit 1", "fi"]
CHECKOUT = re.compile(r"actions/checkout@[0-9a-f]{40}")
WORKFLOW_KEYS = {"name", "on", "permissions", "concurrency", "jobs"}
# The one workflow env key release.yml may have (#3826): the build-tools version, a plain version number, which no shell reads as code.
BUILD_TOOLS_ENV = "ANDROID_BUILD_TOOLS_VERSION"
BUILD_TOOLS_VERSION = re.compile(r"[0-9]+\.[0-9]+\.[0-9]+")
BUILD_TOOLS_STEP = "Use the pinned Android build-tools"
NDK_RUN = "bash scripts/ci/install-ndk.sh"
# build's check of the APK it made, before anything signs it; rebuild repeats it (check_rebuild).
DEX_LOG_STEP = {
    "name": "Check the release APK for Log calls",
    "env": {"MODULE": "$" + "{{ steps.tag.outputs.module }}"},
    "run": 'bash scripts/ci/check-release-dex-log.sh "$MODULE/build/outputs/apk/release/$MODULE-release-unsigned.apk"',
}
# The job that waits for the release environment approval before any job that can write runs (#3827). It has no permissions and no
# code, so the environment's keystore secrets reach no job that writes.
APPROVE_JOB = "approve_publish"
PUBLISH_IF = "${{ !cancelled() && (needs.sign_lensly.result == 'success' || needs.sign_lumio.result == 'success') }}"
APPROVE = {"needs": ["sign_lensly", "sign_lumio"], "if": PUBLISH_IF, "environment": "release", "permissions": {}, "steps": [{"run": "exit 0"}]}
# publish's last step (#3827): the published release must be immutable and hold exactly the verified files, or it is deleted again.
CHECK_STEP = {
    "name": "Check the published release",
    "env": {"GH_TOKEN": "${{ github.token }}", "GH_REPO": "${{ github.repository }}", "TAG": "${{ github.ref_name }}", "APK": "${{ steps.tag.outputs.apk }}"},
    "run": 'bash scripts/ci/check-published-release.sh "dist/$APK" dist/SHA256SUMS "sbom/$TAG-sbom.json"',
}
# The signing-certificate SHA-256 digest of each app's release keystore. Every published release names the same digest per app
# (Lensly v1.0.0 to v2.0.1 and Lumio v1.0.0 to v2.1.0), and apksigner verify --print-certs reports it on a published APK. publish's
# "Verify the signature and the permissions" step pins the same two digests and fails on any other single certificate or more than one.
RELEASE_CERT_SHA256 = {
    "lensly": "e4ace20c2032943a7eea79e45815e62318b7c7fb425beb3ac2c06bc77fefa8c2",
    "lumio": "095140f494f79fdb842de6497c0811068fdd70d0076c55934fd341dfe3b0de65",
}
VERIFY_STEP = "Verify the signature and the permissions"
VERIFY_ENV = {
    "APP": "$" + "{{ steps.tag.outputs.app }}",
    "APK": "$" + "{{ steps.tag.outputs.apk }}",
    "EXPECTED_CERT_SHA256_LENSLY": RELEASE_CERT_SHA256["lensly"],
    "EXPECTED_CERT_SHA256_LUMIO": RELEASE_CERT_SHA256["lumio"],
}
JOB_KEYS = {"name", "needs", "if", "runs-on", "timeout-minutes", "environment", "permissions", "outputs", "steps"}
# A job after approve_publish needs this if: one sign job is always skipped, and without a status function GitHub skips every job
# that has a skipped job anywhere before it (the 2.0.0 releases published nothing).
APPROVED_IF = "${{ !cancelled() && needs.approve_publish.result == 'success' }}"
# The only job-level if expressions: the sign job of the tagged app, and approve_publish once one of them succeeded.
JOB_IF = {
    "startsWith(github.ref_name, 'lensly-v')",
    "startsWith(github.ref_name, 'lumio-v')",
    PUBLISH_IF,
    APPROVED_IF,
}
SECRET_OF_APP = re.compile(r"secrets\.([a-z]+)_")
STEP_KEYS = {"name", "id", "run", "env", "uses", "with"}
CLEANUP = "Delete the decoded keystore"
CLEANUP_RUN = 'rm -f "$RUNNER_TEMP/release.keystore"'
# The steps of a job that reads a signing secret, in order. release.yml's sign jobs are exactly this list (#1531).
SIGN_STEPS = ["checkout", "refusal", "pin", "download", "sign", "cleanup", "upload"]
# The pin step (#3651): before the download, it refuses a signing script whose SHA-256 is not the variable SIGN_SCRIPT_SHA256 of the
# release environment, which no pull request can change; an empty or missing variable fails too. Its env is exactly PIN_ENV and its run
# is exactly PIN_RUN, line for line (blank lines and indentation aside), so removing or weakening it fails this guard.
PIN_ENV = {"SIGN_SCRIPT_SHA256": "${{ vars.SIGN_SCRIPT_SHA256 }}"}
PIN_RUN = [
    "set -euo pipefail",
    "actual=$(sha256sum scripts/ci/sign-release.sh | cut -d ' ' -f 1)",
    'if [ -z "${SIGN_SCRIPT_SHA256:-}" ] || [ "$actual" != "$SIGN_SCRIPT_SHA256" ]; then',
    'echo "::error::scripts/ci/sign-release.sh has SHA-256 $actual, not the SIGN_SCRIPT_SHA256 variable of the release environment (empty or another hash). A script change is signed only after a maintainer sets that variable."',
    "exit 1",
    "fi",
]
SIGN_RUN = "bash scripts/ci/sign-release.sh"
# The SHA-256 of scripts/ci/sign-release.sh (#1581). The script runs with the keystore and its password, so its bytes are as much part
# of the trust boundary as the workflow. After a deliberate edit of the script, replace this with `shasum -a 256 scripts/ci/sign-release.sh`.
SIGN_SCRIPT_SHA256 = "25c4b4f7f18e4ca9f4d2bf396e5b145bffad38b1c3649d37c6b099c59a545555"
# Hashes the base branch accepts on top of SIGN_SCRIPT_SHA256 (#3651). The bash base-branch check reads this line. A deliberate change adds its
# new hash here in one pull request, with the script unchanged, and changes the script in a second one.
SIGN_SCRIPT_ACCEPTED = ""
SIGN_ENV = {"APP", "EXPECTED_SHA256", "KEYSTORE_B64", "KEYSTORE_PASS"}
# A sign job runs on the GitHub-hosted runner image and needs build, rebuild and verify_rebuild, as release.yml does today; a
# self-hosted runner would keep the decoded keystore. The env values of its sign step are exactly these, with the app and the secret names of the job.
SIGN_RUNS_ON = "ubuntu-24.04"
SIGN_NEEDS = ["build", "rebuild", "verify_rebuild"]
# release-needs-rebuild (#1944): rebuild repeats the steps of build, without its upload, on a fresh hosted runner, and verify_rebuild
# passes only when both jobs reported the same unsigned SHA-256. verify_rebuild's step is run here with each pair of hashes in HASH_CASES.
BUILD_HASH = "$" + "{{ needs.build.outputs.sha256 }}"
REBUILD_HASH = "$" + "{{ needs.rebuild.outputs.sha256 }}"
# What may pass between build and rebuild is an allow-list (Decision 2026-12-08 in #1944), checked on rebuild and on build without its
# upload. rebuild has only the job keys REBUILD_KEYS. A step is a run step (keys REBUILD_RUN_KEYS) or one of REBUILD_ACTIONS pinned by a
# 40-character SHA (keys REBUILD_USES_KEYS) with exactly the inputs listed there; str stands for any literal string. Its
# expressions are only github.ref_name and its own steps' outputs, and the only runner variables its text names are RUNNER_NAMES (no
# GITHUB_ENV or GITHUB_PATH, which change what later steps and actions run with outside their with:). Anything else (a cache input,
# another action, a container, needs, a token, vars) fails, so a new channel cannot pass unnoticed: adding one means editing this list.
REBUILD_KEYS = {"name", "runs-on", "timeout-minutes", "permissions", "outputs", "steps"}
REBUILD_RUN_KEYS = {"name", "id", "env", "run"}
# verify_rebuild has only these job keys (no environment, container or if), runs on SIGN_RUNS_ON and has exactly contents: read.
VERIFY_KEYS = {"name", "needs", "runs-on", "timeout-minutes", "permissions", "steps"}
REBUILD_USES_KEYS = {"name", "uses", "with"}
REBUILD_ACTIONS = {
    "actions/checkout": {"persist-credentials": False, "fetch-depth": 0},
    "actions/setup-java": {"distribution": "temurin", "java-version": str},
    "gradle/actions/setup-gradle": {"cache-disabled": True},
}
PINNED = re.compile(r"([^@]+)@[0-9a-f]{40}")
REBUILD_EXPRESSION = re.compile(r"github\.ref_name|steps\.[A-Za-z_][\w-]*\.outputs\.[A-Za-z_][\w-]*")
RUNNER_NAME = re.compile(r"(?:GITHUB|ACTIONS|RUNNER)_\w+")
RUNNER_NAMES = {"GITHUB_OUTPUT", "GITHUB_SHA", "GITHUB_REF_NAME"}
# Two 64-character hashes that share their first 60 or 63 characters, or differ only in the first, must fail too, so a step that
# compares a prefix or a suffix of the hashes is refused.
HASH_CASES = [
    ("a" * 64, "a" * 64), ("a" * 64, "b" * 64), ("b" * 64, "a" * 64), ("", ""), ("a" * 64, ""), ("", "a" * 64),
    ("a" * 64, "a" * 60 + "b" * 4), ("a" * 60 + "b" * 4, "a" * 64), ("a" * 64, "a" * 63 + "b"), ("a" * 64, "b" + "a" * 63),
]
DOWNLOAD = re.compile(r"actions/download-artifact@[0-9a-f]{40}")
UPLOAD = re.compile(r"actions/upload-artifact@[0-9a-f]{40}")
DOWNLOAD_WITH = {"name": "unsigned-apk", "path": "unsigned"}
UPLOAD_WITH = {"name": "signed-apk", "path": "signed/", "if-no-files-found": "error", "retention-days": 3}
# gradle or gradlew as a token: not inside a longer word, so gradle/actions, setup-gradle, ./gradlew and gradlew.bat match and an
# unrelated word does not. Quotes, backslashes and invisible characters are removed first, so ./gr""adlew and gr\adlew match too.
GRADLE = re.compile(r"(?<!\w)gradlew?(?!\w)")
errors = []


def fold(text):
    # The form names are compared in: NFKC (a full-width or long s becomes s), then case-folded.
    return unicodedata.normalize("NFKC", text).casefold()


def runs_gradle(text):
    plain = "".join(c for c in fold(text) if c not in "\"'`\\" and unicodedata.category(c) != "Cf")
    return bool(GRADLE.search(plain))


class Duplicate(ValueError):
    pass


def no_duplicates(pairs):
    keys = [key for key, _ in pairs]
    if len(keys) != len(set(keys)):
        raise Duplicate("a mapping repeats a key")
    return dict(pairs)


def parse(path):
    out = subprocess.run(["yq", "-o=json", "explode(.)", str(path)], capture_output=True, text=True, check=True).stdout
    decoder, pos, docs = json.JSONDecoder(object_pairs_hook=no_duplicates), 0, []
    while pos < len(out):
        if out[pos].isspace():
            pos += 1
        else:
            doc, pos = decoder.raw_decode(out, pos)
            docs.append(doc)
    return docs


def strings(obj):
    if isinstance(obj, dict):
        for key, value in obj.items():
            yield str(key)
            yield from strings(value)
    elif isinstance(obj, list):
        for item in obj:
            yield from strings(item)
    elif isinstance(obj, str):
        yield obj


def unlisted(text, allowed, per_line=False):
    # The text without its listed expressions: a ${{ followed by secrets (on the same line, for raw text) is a read that is not listed.
    rest = EXPRESSION.sub(lambda m: "" if m.group(1).strip() in allowed else m.group(0), text)
    parts = [fold(part) for part in (rest.split("\n") if per_line else [rest])]
    return any("${{" in part and "secrets" in part[part.index("${{") :] for part in parts)


def reads_secret(obj):
    return any(unlisted(text, ()) for text in strings(obj))


def secret_keys(doc):
    jobs = doc.get("jobs") if isinstance(doc, dict) else None
    # Directly under the workflow or a job, any letter case; anywhere else only the exact key (env: SECRETS is a variable name).
    top = [doc] + (list(jobs.values()) if isinstance(jobs, dict) else [])
    found = []

    def walk(obj):
        if isinstance(obj, dict):
            found.extend(key for key in obj if obj is not jobs and (key == "secrets" or (any(obj is t for t in top) and fold(str(key)) == "secrets")))
            for value in obj.values():
                walk(value)
        elif isinstance(obj, list):
            for item in obj:
                walk(item)

    walk(doc)
    return found


def early_ok(step):
    return set(step) <= {"name", "uses", "with"} and bool(CHECKOUT.fullmatch(str(step.get("uses", "")))) and step.get("with") == {"persist-credentials": False, "fetch-depth": 0}


def refuses(step):
    if not isinstance(step, dict) or not set(step) <= {"name", "run", "id"}:
        return False
    lines = [line.strip(" \t") for line in str(step.get("run", "")).split("\n") if line.strip(" \t")]
    return (
        lines[: len(HEAD)] == HEAD
        and lines[len(lines) - len(TAIL) :] == TAIL
        and all(ERROR.fullmatch(line) for line in lines[len(HEAD) : len(lines) - len(TAIL)])
    )


def sign_env(app):
    return {
        "APP": app,
        "EXPECTED_SHA256": "${{ needs.build.outputs.sha256 }}",
        "KEYSTORE_B64": "${{ secrets.%s_KEYSTORE_B64 }}" % app.upper(),
        "KEYSTORE_PASS": "${{ secrets.%s_KEYSTORE_PASS }}" % app.upper(),
    }


def step_kind(step):
    keys = set(step)
    if early_ok(step):
        return "checkout"
    if refuses(step):
        return "refusal"
    uses = str(step.get("uses", ""))
    if keys == {"name", "uses", "with"} or keys == {"uses", "with"}:
        if DOWNLOAD.fullmatch(uses) and step["with"] == DOWNLOAD_WITH:
            return "download"
        if UPLOAD.fullmatch(uses) and step["with"] == UPLOAD_WITH:
            return "upload"
    if keys - {"name"} == {"env", "run"} and step["env"] == PIN_ENV and [line.strip(" \t") for line in str(step["run"]).split("\n") if line.strip(" \t")] == PIN_RUN:
        return "pin"
    if keys - {"name"} == {"env", "run"} and step["run"] == SIGN_RUN and isinstance(step["env"], dict) and set(step["env"]) == SIGN_ENV:
        return "sign"
    if keys == {"name", "if", "run"} and step["name"] == CLEANUP and step["if"] == "always()" and step["run"] == CLEANUP_RUN:
        return "cleanup"
    return "other"


def check_build_tools(jobs, version):
    # publish's build-tools step runs against two fake SDKs (#3826): with the pinned version and a newer one it must choose the pinned
    # one, and without the pinned version it must fail and name it. So no step can pick the newest version the runner image installs.
    publish = jobs.get("publish") if isinstance(jobs.get("publish"), dict) else {}
    found = [s for s in publish.get("steps") or [] if isinstance(s, dict) and s.get("name") == BUILD_TOOLS_STEP]
    if len(found) != 1 or set(found[0]) != {"name", "run"} or not isinstance(found[0]["run"], str):
        errors.append("release.yml publish must have one step %r with only name and run, which sets BUILD_TOOLS to the pinned build-tools (#3826)" % BUILD_TOOLS_STEP)
        return
    newer = "%d.0.0" % (int(version.split(".")[0]) + 1)
    for installed, expect_ok in (([version, newer], True), ([newer], False)):
        with tempfile.TemporaryDirectory() as tmp:
            for v in installed:
                tools = Path(tmp, "sdk", "build-tools", v)
                tools.mkdir(parents=True)
                for tool in ("zipalign", "apksigner", "aapt2"):
                    Path(tools, tool).write_text("#!/bin/sh\n")
                    Path(tools, tool).chmod(0o755)
            env_file = Path(tmp, "github_env")
            env_file.write_text("")
            run_env = {"PATH": os.environ.get("PATH", ""), "ANDROID_HOME": str(Path(tmp, "sdk")), BUILD_TOOLS_ENV: version, "GITHUB_ENV": str(env_file)}
            try:
                proc = subprocess.run(["bash", "-e", "-c", found[0]["run"]], env=run_env, cwd=tmp, capture_output=True, text=True, timeout=30)
            except subprocess.TimeoutExpired:
                errors.append("release.yml publish step %r did not end within 30 s" % BUILD_TOOLS_STEP)
                return
            chosen = env_file.read_text().strip()
            pinned = "BUILD_TOOLS=%s" % Path(tmp, "sdk", "build-tools", version)
            if expect_ok and (proc.returncode != 0 or chosen != pinned):
                errors.append("release.yml publish step %r with build-tools %s installed exits %d and writes %r to GITHUB_ENV, not exactly %r: it must use the pinned version, never the newest (#3826)" % (BUILD_TOOLS_STEP, " and ".join(installed), proc.returncode, chosen, pinned))
            if not expect_ok and (proc.returncode == 0 or version not in proc.stdout + proc.stderr):
                errors.append("release.yml publish step %r without build-tools %s installed exits %d: it must fail with an error that names %s (#3826)" % (BUILD_TOOLS_STEP, version, proc.returncode, version))
    # No other step may set BUILD_TOOLS (its env, or BUILD_TOOLS= in its run text, quotes and backslashes removed), so the tools the
    # later steps run are the ones the step above chose.
    for i, step in enumerate(publish.get("steps") or []):
        if step is found[0] or not isinstance(step, dict):
            continue
        plain = "".join(c for c in fold(str(step.get("run", ""))) if c not in "\"'`\\")
        if (isinstance(step.get("env"), dict) and "BUILD_TOOLS" in step["env"]) or "build_tools=" in plain:
            errors.append("release.yml publish step %d sets BUILD_TOOLS; only the step %r may (#3826)" % (i, BUILD_TOOLS_STEP))


CERT_SCRIPT = os.environ.get("RELEASE_CERT_SCRIPT", "scripts/ci/check-release-cert.sh")
CERT_FIXTURES = Path("scripts/ci/fixtures/release-certs")
CERT_STEP_LINES = [
    'verify=$("$BUILD_TOOLS/apksigner" verify --verbose --print-certs-pem --min-sdk-version 24 "$apk")',
    'cert=$(bash scripts/ci/check-release-cert.sh "$APP" "$APK" <<<"$verify")',
    'echo "CERT_SHA256=$cert" >> "$GITHUB_ENV"',
]


def check_cert_pin(jobs):
    # publish pins each app's signing-certificate SHA-256 digest. The verification step must read apksigner's PEM certificate and
    # pass its output to scripts/ci/check-release-cert.sh; that script hashes the DER certificate bytes and refuses rotation or
    # multiple signers. The fixtures are real build-tools 37.0.0 apksigner outputs (published Lensly/Lumio APKs, a single throwaway
    # key, a rotated APK with two keys, a two-signer APK) and a rotated APK whose crafted DN injects a pinned digest line that the
    # previous text parser accepted, each stored gzip-compressed so the generic-api-key secret scan does not flag the public key
    # digest text lines. Every case is run against the step and the script, so weakening either fails the guard.
    publish = jobs.get("publish") if isinstance(jobs.get("publish"), dict) else {}
    found = [s for s in publish.get("steps") or [] if isinstance(s, dict) and s.get("name") == VERIFY_STEP]
    if len(found) != 1:
        errors.append("release.yml publish must have exactly one step %r that checks the pinned signing-certificate digest with the signatures and permissions" % VERIFY_STEP)
        return
    step = found[0]
    if set(step) != {"name", "env", "run"} or not isinstance(step.get("run"), str):
        errors.append("release.yml publish step %r must have only name, env and run (an if, continue-on-error or another key could skip or weaken the pinned-certificate check)" % VERIFY_STEP)
        return
    if step.get("env") != VERIFY_ENV:
        errors.append("release.yml publish step %r env must be exactly APP, APK and the pinned signing-certificate SHA-256 digests of both apps %r (it has %r)" % (VERIFY_STEP, VERIFY_ENV, step.get("env")))
        return
    missing = [line for line in CERT_STEP_LINES if line not in step["run"]]
    if missing:
        errors.append("release.yml publish step %r must verify with `--verbose --print-certs-pem --min-sdk-version 24`, pass the output to `scripts/ci/check-release-cert.sh` and write only its digest to GITHUB_ENV (missing lines are %r): a certificate digest read from free-form apksigner text can be injected through the certificate subject DN" % (VERIFY_STEP, missing))
        return
    try:
        script_text = Path(CERT_SCRIPT).read_text()
        fixtures = {p.name[:-3]: gzip.decompress(p.read_bytes()).decode() for p in sorted(CERT_FIXTURES.glob("*.verify.txt.gz"))}
    except (OSError, EOFError) as e:
        errors.append("cannot read %s or the release certificate fixtures: %s" % (CERT_SCRIPT, e))
        return
    pins = RELEASE_CERT_SHA256
    lensly = fixtures.get("lensly-v2.0.1.verify.txt")
    lumio = fixtures.get("lumio-v2.1.0.verify.txt")
    other = fixtures.get("other.verify.txt")
    rotated = fixtures.get("rotated.verify.txt")
    multi = fixtures.get("multi-signer.verify.txt")
    injected = fixtures.get("injected-dn.verify.txt")
    v32 = fixtures.get("v3.2.verify.txt")
    signer_count = fixtures.get("multi-signer-count.verify.txt")
    extra_pem = fixtures.get("extra-cert-block.verify.txt")
    if not all((lensly, lumio, other, rotated, multi, injected, v32, signer_count, extra_pem)):
        errors.append("scripts/ci/fixtures/release-certs must hold the gzip-compressed build-tools 37 lensly, lumio, other, rotated, multi-signer and injected-dn outputs plus the synthetic v3.2, signer-count and extra-certificate-block outputs")
        return
    last_diff = pins["lensly"][:-1] + ("3" if pins["lensly"][-1] != "3" else "4")
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        (root / "dist").mkdir()
        (root / "scripts" / "ci").mkdir(parents=True)
        (root / "scripts" / "ci" / "lumio-permissions.txt").write_text(Path("scripts/ci/lumio-permissions.txt").read_text())
        (root / "scripts" / "ci" / "check-release-cert.sh").write_text(script_text)
        tools = root / "tools"
        tools.mkdir()
        for tool, body in {
            "zipalign": "#!/bin/sh\nexit 0\n",
            "apksigner": '#!/bin/sh\ncat "$VERIFY_OUTPUT"\n',
            "aapt2": '#!/bin/sh\ncat "$PERMISSIONS_OUTPUT"\n',
        }.items():
            path = tools / tool
            path.write_text(body)
            path.chmod(0o755)
        verify_out = root / "verify.txt"
        perms_out = root / "permissions.txt"
        perms_out.write_text("")

        def run_step(app, text, overrides=None):
            apk = app + ".apk"
            (root / "dist" / apk).write_bytes(b"apk")
            verify_out.write_text(text)
            env_file = root / "github_env"
            env_file.write_text("")
            env = {
                "PATH": os.environ.get("PATH", ""),
                "BUILD_TOOLS": str(tools),
                "APP": app,
                "APK": apk,
                "EXPECTED_CERT_SHA256_LENSLY": pins["lensly"],
                "EXPECTED_CERT_SHA256_LUMIO": pins["lumio"],
                "VERIFY_OUTPUT": str(verify_out),
                "PERMISSIONS_OUTPUT": str(perms_out),
                "GITHUB_ENV": str(env_file),
            }
            if overrides:
                env.update(overrides)
            try:
                proc = subprocess.run(["bash", "-e", "-c", step["run"]], env=env, cwd=root, capture_output=True, text=True, timeout=30)
            except subprocess.TimeoutExpired:
                return None, "", ""
            return proc.returncode, env_file.read_text(), proc.stdout + proc.stderr

        full_cases = [
            ("the pinned Lensly certificate", "lensly", lensly, None, True, ""),
            ("the crafted DN injection on a rotated APK", "lensly", injected, None, False, "v3.1 key rotation"),
        ]
        for label, app, text, overrides, should_pass, expected_error in full_cases:
            rc, recorded, output = run_step(app, text, overrides)
            if rc is None:
                errors.append("release.yml publish step %r did not end within 30 s" % VERIFY_STEP)
                return
            if should_pass and (rc != 0 or recorded != "CERT_SHA256=%s\n" % pins[app]):
                errors.append("release.yml publish step %r failed for %s (exit %d, GITHUB_ENV %r): %s" % (VERIFY_STEP, label, rc, recorded, output.strip()[-300:]))
            elif not should_pass and rc == 0:
                errors.append("release.yml publish step %r accepted %s: a crafted certificate subject DN or a rotated APK must fail" % (VERIFY_STEP, label))
            elif not should_pass and expected_error not in output:
                errors.append("release.yml publish step %r rejected %s for another reason than %r: %s" % (VERIFY_STEP, label, expected_error, output.strip()[-300:]))
            elif not should_pass and "CERT_SHA256=" in recorded:
                errors.append("release.yml publish step %r wrote CERT_SHA256 for %s" % (VERIFY_STEP, label))

        def run_script(app, text, overrides=None):
            env = os.environ.copy()
            env["EXPECTED_CERT_SHA256_LENSLY"] = pins["lensly"]
            env["EXPECTED_CERT_SHA256_LUMIO"] = pins["lumio"]
            if overrides:
                env.update(overrides)
            try:
                return subprocess.run(["bash", CERT_SCRIPT, app, app + ".apk"], input=text, env=env, capture_output=True, text=True, timeout=30)
            except subprocess.TimeoutExpired:
                return None

        script_cases = [
            ("the pinned Lumio certificate", "lumio", lumio, None, True, ""),
            ("another single certificate as Lensly", "lensly", other, None, False, "not the pinned lensly signing certificate"),
            ("another single certificate as Lumio in the build-tools 37 output format", "lumio", other, None, False, "not the pinned lumio signing certificate"),
            ("a v3.1 rotated APK with two attacker certificates", "lensly", rotated, None, False, "v3.1 key rotation"),
            ("a v3.2 rotation or hybrid APK", "lensly", v32, None, False, "v3.2 key rotation or hybrid signing"),
            ("a real two-signer APK without v3", "lensly", multi, None, False, "not signed with the v3 scheme"),
            ("a two-signer count with v2, v3 and one PEM block", "lensly", signer_count, None, False, "no single signer"),
            ("two PEM certificate blocks with one signer count", "lensly", extra_pem, None, False, "not one"),
            ("the Lensly pin with its last hex character changed", "lensly", lensly, {"EXPECTED_CERT_SHA256_LENSLY": last_diff}, False, "not the pinned lensly signing certificate"),
            ("a 63-character Lensly pin truncated from the end", "lensly", lensly, {"EXPECTED_CERT_SHA256_LENSLY": pins["lensly"][:-1]}, False, "not the pinned lensly signing certificate"),
        ]
        for label, app, text, overrides, should_pass, expected_error in script_cases:
            proc = run_script(app, text, overrides)
            if proc is None:
                errors.append("%s did not end within 30 s" % CERT_SCRIPT)
                return
            output = proc.stdout + proc.stderr
            if should_pass and (proc.returncode != 0 or proc.stdout.strip() != pins[app]):
                errors.append("%s failed for %s: %s" % (CERT_SCRIPT, label, output.strip()[-300:]))
            elif not should_pass and proc.returncode == 0:
                errors.append("%s accepted %s: it must fail on another certificate, rotation, multiple signers or a pin that only shares a prefix" % (CERT_SCRIPT, label))
            elif not should_pass and expected_error not in output:
                errors.append("%s rejected %s for another reason than %r: %s" % (CERT_SCRIPT, label, expected_error, output.strip()[-300:]))


def check_ndk(jobs):
    # build and rebuild install the pinned NDK before their first Gradle step (#3826).
    for name in ("build", "rebuild"):
        job = jobs.get(name) if isinstance(jobs.get(name), dict) else {}
        steps = [s for s in job.get("steps") or [] if isinstance(s, dict)]
        ndk = next((i for i, s in enumerate(steps) if s.get("run") == NDK_RUN), None)
        gradle = next((i for i, s in enumerate(steps) if "gradlew" in str(s.get("run", ""))), None)
        if ndk is None or gradle is None or ndk > gradle or set(steps[ndk]) != {"name", "run"}:
            errors.append("release.yml %s must run `%s` (a step with only name and run) before its first Gradle step, so the native libraries are built with the NDK of the recorded archive hash (#3826)" % (name, NDK_RUN))


def check_dex_log(jobs):
    build = jobs.get("build") if isinstance(jobs.get("build"), dict) else {}
    steps = build.get("steps") or []
    built = next((i for i, s in enumerate(steps) if isinstance(s, dict) and "gradlew" in str(s.get("run", ""))), len(steps))
    if DEX_LOG_STEP not in steps[built + 1 :]:
        errors.append("release.yml build must run the step %r after its Gradle step, so no APK that calls Log is signed" % (DEX_LOG_STEP,))


def check_ndk_script(path):
    # The NDK version install-ndk.sh records is the ndkVersion of both apps, so a bump of the pin cannot skip the archive hash (#3826).
    try:
        recorded = re.findall(r"^NDK_VERSION=([0-9.]+)$", Path(path).read_text(), re.M)
    except OSError as e:
        errors.append("%s cannot be read: %s" % (path, e))
        return
    for module in ("app", "lumio"):
        pins = re.findall(r'^\s*ndkVersion = "([^"]*)"\s*$', Path(module, "build.gradle.kts").read_text(), re.M)
        if len(recorded) != 1 or pins != recorded:
            errors.append("%s/build.gradle.kts pins ndkVersion %s, but %s records NDK_VERSION %s: record the archive and SHA-256 of the new NDK there (#3826)" % (module, pins, path, recorded))


def can_write_contents(job, doc):
    # No permissions key at all leaves the repository default, which can be write.
    perms = job["permissions"] if "permissions" in job else doc.get("permissions")
    return perms is None or perms == "write-all" or (isinstance(perms, dict) and perms.get("contents") == "write")


def check_writers(name, doc, release=False):
    # release.yml: a job with a write permission, or the default ones, runs only after approve_publish, which waits for the release
    # environment approval, and has no environment itself, so the keystore secrets never reach it. Elsewhere: in a workflow that a
    # manual run can start on any branch, a job with contents: write runs for master only (#3827).
    on = doc.get("on")
    dispatch = "workflow_dispatch" in (on if isinstance(on, (dict, list)) else [on])
    jobs = doc.get("jobs") if isinstance(doc.get("jobs"), dict) else {}
    approve = jobs.get(APPROVE_JOB)
    if release and not (isinstance(approve, dict) and {k: approve.get(k) for k in APPROVE} == APPROVE):
        errors.append("release.yml job %s must have exactly %r, so the release environment approval comes before any write and that job holds nothing (#3827)" % (APPROVE_JOB, APPROVE))
    for job_name, job in jobs.items():
        if not isinstance(job, dict):
            continue
        perms = job["permissions"] if "permissions" in job else doc.get("permissions")
        writes = perms is None or perms == "write-all" or (isinstance(perms, dict) and "write" in perms.values())
        if release and writes and (job.get("needs") not in (APPROVE_JOB, [APPROVE_JOB]) or job.get("if") != APPROVED_IF or "environment" in job):
            errors.append("release.yml job %s can write (permissions %r) but it does not have exactly needs %s, if %s and no environment, so it can run without the release approval, next to the keystore secrets, or be skipped (#3827)" % (job_name, perms, APPROVE_JOB, APPROVED_IF))
        if dispatch and can_write_contents(job, doc):
            terms = [t.strip() for t in str(job.get("if") or "").replace("${{", "").replace("}}", "").split("&&")]
            if "||" in str(job.get("if") or "") or "github.ref == 'refs/heads/master'" not in terms:
                errors.append("%s job %s has contents: write and the workflow has workflow_dispatch, so its if must hold github.ref == 'refs/heads/master' as one && term (no ||): a manual run on a branch would get a token that can replace a release asset (#3827)" % (name, job_name))


def check_published(jobs):
    # publish ends with the check of the published release, unchanged: no if, no continue-on-error, no step after it (#3827).
    publish = jobs.get("publish") if isinstance(jobs.get("publish"), dict) else {}
    steps = publish.get("steps") if isinstance(publish.get("steps"), list) else []
    if not steps or steps[-1] != CHECK_STEP:
        errors.append("release.yml publish must end with exactly the step %r, so a release that is not immutable or holds other files than the verified ones is deleted again and fails the job (#3827)" % (CHECK_STEP,))


def check_release(doc):
    if set(doc) - WORKFLOW_KEYS - {"env"}:
        errors.append("release.yml has workflow keys outside %s (defaults change how the refusal step runs; env is checked below): %s" % (sorted(WORKFLOW_KEYS | {"env"}), sorted(set(doc) - WORKFLOW_KEYS - {"env"})))
    env = doc.get("env")
    if not (isinstance(env, dict) and set(env) == {BUILD_TOOLS_ENV} and isinstance(env[BUILD_TOOLS_ENV], str) and BUILD_TOOLS_VERSION.fullmatch(env[BUILD_TOOLS_ENV])):
        errors.append("release.yml env must be exactly %s with one build-tools version such as '37.0.0' (#3826; any other env key changes how the refusal step runs): it is %r" % (BUILD_TOOLS_ENV, env))
    else:
        check_build_tools(doc.get("jobs", {}), env[BUILD_TOOLS_ENV])
    check_ndk(doc.get("jobs", {}))
    check_dex_log(doc.get("jobs", {}))
    check_cert_pin(doc.get("jobs", {}))
    check_writers("release.yml", doc, release=True)
    check_published(doc.get("jobs", {}))
    if doc.get("on") != TRIGGER:
        errors.append("release.yml on: is not exactly a push of the tags %s (any other trigger, a branch or a second event could run the release from a master commit)" % TRIGGER["push"]["tags"])
    if reads_secret({k: v for k, v in doc.items() if k != "jobs"}):
        errors.append("release.yml reads a secret outside its jobs, before any step can refuse")
    refused = False
    for name, job in doc.get("jobs", {}).items():
        steps = job.get("steps", [])
        if not all(isinstance(step, dict) for step in steps):
            errors.append("release.yml job %s has a step that is not a mapping" % name)
            continue
        refuse = next((i for i, step in enumerate(steps) if refuses(step)), None)
        secret = next((i for i, step in enumerate(steps) if reads_secret(step)), None)
        if set(job) - JOB_KEYS:
            errors.append("release.yml job %s has keys outside %s (defaults and env change how the refusal step runs): %s" % (name, sorted(JOB_KEYS), sorted(set(job) - JOB_KEYS)))
        if refuse is not None and not all(early_ok(step) for step in steps[:refuse]):
            errors.append("release.yml job %s runs a step other than the SHA-pinned checkout (persist-credentials false, fetch-depth 0) before the refusal" % name)
        if job.get("if") is not None and job["if"] not in JOB_IF:
            errors.append("release.yml job %s has an if that is not one of the expressions listed in JOB_IF in check-workflow-guards.sh: %s" % (name, job["if"]))
        if reads_secret(job):
            apps = {m for text in strings(job) for m in SECRET_OF_APP.findall(fold(text))}
            if job.get("environment") != "release":
                errors.append("release.yml job %s reads a signing secret without environment: release (a workflow on any branch could read repository-level secrets; the environment's tag rules cannot be reached from a branch)" % name)
            if job.get("permissions") != {"contents": "read"}:
                errors.append("release.yml job %s reads a signing secret but its permissions are not exactly contents: read (no id-token, attestations or write)" % name)
            kinds = [step_kind(step) for step in steps]
            if kinds != SIGN_STEPS:
                errors.append("release.yml job %s reads a signing secret, so its steps must be exactly %s (a SHA-pinned checkout, the refusal, the signing-script pin against the release variable SIGN_SCRIPT_SHA256, download-artifact of the unsigned APK, `%s`, the keystore cleanup, upload-artifact of the signed APK), but they are %s" % (name, SIGN_STEPS, SIGN_RUN, kinds))
            if any(runs_gradle(text) for text in strings(job)):
                errors.append("release.yml job %s reads a signing secret and runs Gradle (build dependencies would share a runner with the key)" % name)
            if len(apps) > 1:
                errors.append("release.yml job %s reads the secrets of more than one app (%s)" % (name, ", ".join(sorted(apps))))
            if len(apps) == 1:
                app = next(iter(apps))
                for step, kind in zip(steps, kinds):
                    if kind == "sign" and step["env"] != sign_env(app):
                        errors.append("release.yml job %s sign step env is not exactly %s (the app and the keystore secrets of one app, the hash of the build job)" % (name, sign_env(app)))
            if job.get("runs-on") != SIGN_RUNS_ON or job.get("needs") != SIGN_NEEDS:
                errors.append("release.yml job %s reads a signing secret, so its runs-on must be %s and its needs %s" % (name, SIGN_RUNS_ON, SIGN_NEEDS))
        if reads_secret({k: v for k, v in job.items() if k != "steps"}):
            errors.append("release.yml job %s reads a secret outside its steps (job env, secrets:, a reusable workflow), before any step can refuse" % name)
        elif secret is not None and refuse is None:
            errors.append("release.yml job %s reads a secret in step %d and has no valid step that refuses a tag not on master" % (name, secret))
        elif secret is not None and refuse >= secret:
            errors.append("release.yml job %s refuses a tag not on master in step %d, not before the secret in step %d" % (name, refuse, secret))
        for i, step in enumerate(steps):
            if reads_secret(step) and not ("run" in step and "uses" not in step and isinstance(step.get("env"), dict) and not reads_secret({k: v for k, v in step.items() if k != "env"})):
                errors.append("release.yml job %s step %d reads a secret outside the env of a run step (a uses: step, its with or env, or a run text; a remote action's pre script runs before the refusal)" % (name, i))
        for i, step in enumerate(steps[refuse + 1 :] if refuse is not None else [], (refuse or 0) + 1):
            if step.get("name") == CLEANUP:
                if set(step) != {"name", "if", "run"} or step["if"] != "always()" or reads_secret(step):
                    errors.append("release.yml job %s step %d (%s) is not exactly name, if: always() and a run that reads no secret" % (name, i, CLEANUP))
            elif set(step) - STEP_KEYS:
                errors.append("release.yml job %s step %d, after the refusal, has keys outside %s (an if of any letter case, continue-on-error or timeout-minutes can run it after the refusal fails): %s" % (name, i, sorted(STEP_KEYS), sorted(set(step) - STEP_KEYS)))
        refused = refused or refuse is not None
    if not refused:
        errors.append("release.yml has no valid step that refuses a tag not on master (only name, run and id keys; if ! git merge-base --is-ancestor against origin/master, then exit 1)")
    check_rebuild(doc.get("jobs", {}))


def text_problems(obj):
    # The expressions and runner variables in obj that the rebuild allow-list does not name.
    problems = []
    for text in strings(obj):
        problems += ["reads $" + "{{ %s }}" % e.strip() for e in EXPRESSION.findall(text) if not REBUILD_EXPRESSION.fullmatch(e.strip())]
        problems += ["names %s" % n for n in RUNNER_NAME.findall(text) if n not in RUNNER_NAMES]
    return problems


def literal(value, allowed):
    return isinstance(value, str) and "$" + "{{" not in value if allowed is str else type(value) is type(allowed) and value == allowed


def step_problems(step):
    # Why a step of build or rebuild is outside the allow-list; empty when it is inside.
    if not isinstance(step, dict):
        return ["has a step that is not a mapping"]
    problems = text_problems(step)
    if "uses" not in step:
        if set(step) - REBUILD_RUN_KEYS or not isinstance(step.get("run"), str):
            problems.append("has a run step with keys outside %s: %s" % (", ".join(sorted(REBUILD_RUN_KEYS)), ", ".join(sorted(map(str, step)))))
        return problems
    uses, inputs = str(step["uses"]), step.get("with") or {}
    pinned = PINNED.fullmatch(uses)
    spec = REBUILD_ACTIONS.get(pinned.group(1)) if pinned else None
    if spec is None:
        problems.append("uses %s, which is not one of %s pinned by a 40-character SHA" % (uses, ", ".join(sorted(REBUILD_ACTIONS))))
    elif not isinstance(inputs, dict) or set(inputs) != set(spec) or not all(literal(inputs[key], spec[key]) for key in spec):
        problems.append("uses %s with the inputs %r, not exactly %r" % (uses, inputs, {key: "any literal" if value is str else value for key, value in spec.items()}))
    if set(step) - REBUILD_USES_KEYS:
        problems.append("uses %s in a step with keys outside %s: %s" % (uses, ", ".join(sorted(REBUILD_USES_KEYS)), ", ".join(sorted(map(str, step)))))
    return problems


def check_rebuild(jobs):
    def bad(message):
        errors.append("release-needs-rebuild: release.yml " + message)

    build, rebuild, verify = (jobs.get(name) for name in ("build", "rebuild", "verify_rebuild"))
    if not all(isinstance(job, dict) for job in (build, rebuild, verify)):
        bad("must have the jobs build, rebuild and verify_rebuild, so no APK is signed before a second runner built the same bytes")
        return
    if set(rebuild) - REBUILD_KEYS:
        bad("rebuild has the job keys %s outside %s: it starts from nothing another job, run, container or environment made" % (", ".join(sorted(set(rebuild) - REBUILD_KEYS)), ", ".join(sorted(REBUILD_KEYS))))
    for problem in text_problems({key: value for key, value in rebuild.items() if key != "steps"}):
        bad("rebuild " + problem)
    if rebuild.get("runs-on") != SIGN_RUNS_ON:
        bad("rebuild must run on the GitHub-hosted image %s, a fresh runner of its own (it has %r)" % (SIGN_RUNS_ON, rebuild.get("runs-on")))
    if rebuild.get("permissions") != {"contents": "read"}:
        bad("rebuild's permissions must be exactly contents: read")
    if reads_secret(rebuild):
        bad("rebuild reads a secret")
    if rebuild.get("outputs") != build.get("outputs"):
        bad("rebuild's outputs must be build's (%r), so its hash is the one its own steps computed" % (build.get("outputs"),))
    build_steps = [step for step in build.get("steps") or [] if not (isinstance(step, dict) and UPLOAD.fullmatch(str(step.get("uses", ""))))]
    if rebuild.get("steps") != build_steps:
        bad("rebuild's steps must be exactly build's steps without its upload-artifact step")
    for name, steps in (("build", build_steps), ("rebuild", rebuild.get("steps") or [])):
        for step in steps if isinstance(steps, list) else [steps]:
            for problem in step_problems(step):
                bad("%s %s: only the allow-list in check_rebuild may run in build and rebuild, so no cache, artifact or other run's output reaches them" % (name, problem))
    if set(verify) - VERIFY_KEYS:
        bad("verify_rebuild has the job keys %s outside %s" % (", ".join(sorted(set(verify) - VERIFY_KEYS)), ", ".join(sorted(VERIFY_KEYS))))
    if verify.get("runs-on") != SIGN_RUNS_ON:
        bad("verify_rebuild must run on the GitHub-hosted image %s (it has %r)" % (SIGN_RUNS_ON, verify.get("runs-on")))
    if verify.get("permissions") != {"contents": "read"}:
        bad("verify_rebuild's permissions must be exactly contents: read")
    needs = verify.get("needs")
    needs = [needs] if isinstance(needs, str) else needs
    if not isinstance(needs, list) or sorted(needs) != ["build", "rebuild"]:
        bad("verify_rebuild must need exactly build and rebuild (it needs %r)" % (verify.get("needs"),))
    if reads_secret(verify):
        bad("verify_rebuild reads a secret")
    steps = verify.get("steps")
    step = steps[0] if isinstance(steps, list) and len(steps) == 1 else None
    env = step.get("env") if isinstance(step, dict) else None
    if not isinstance(env, dict) or set(step) != {"name", "env", "run"} or not isinstance(step["run"], str) or sorted(env.values()) != sorted([BUILD_HASH, REBUILD_HASH]):
        bad("verify_rebuild must have exactly one step, with the keys name, env and run, whose env holds only %s and %s" % (BUILD_HASH, REBUILD_HASH))
        return
    names = {value: key for key, value in env.items()}
    for built, rebuilt in HASH_CASES:
        run_env = {"PATH": os.environ.get("PATH", ""), names[BUILD_HASH]: built, names[REBUILD_HASH]: rebuilt}
        try:
            proc = subprocess.run(["bash", "-e", "-c", step["run"]], env=run_env, capture_output=True, text=True, timeout=30)
        except subprocess.TimeoutExpired:
            bad("verify_rebuild's step did not end within 30 s")
            return
        if (proc.returncode == 0) != (built != "" and built == rebuilt):
            bad("verify_rebuild's step exits %d for the hashes '%s' and '%s': it must pass only when both are the same and not empty" % (proc.returncode, built, rebuilt))
            return


GATE_RESULTS = ("success", "failure", "cancelled", "skipped", "")


def job_steps(job):
    steps = job.get("steps") if isinstance(job, dict) else None
    return [s for s in steps or [] if isinstance(s, dict)]


def check_result_step(step):
    # The step of pr-ok reads the results of both gate jobs. It is run with each pair of results (an empty result included), and it
    # must pass for success and success only.
    env = step.get("env") if isinstance(step.get("env"), dict) else {}
    names = {}
    for key, value in env.items():
        if value == "$" + "{{ needs.checks.result }}":
            names["checks"] = key
        elif value == "$" + "{{ needs.tests.result }}":
            names["tests"] = key
    if set(names) != {"checks", "tests"} or len(env) != 2 or set(step) != {"name", "env", "run"} or not isinstance(step.get("run"), str):
        errors.append("ci.yml pr-ok's step must have exactly the keys name, env and run, and its env must hold only needs.checks.result and needs.tests.result")
        return
    for checks in GATE_RESULTS:
        for tests in GATE_RESULTS:
            run_env = {"PATH": os.environ.get("PATH", "")}
            run_env[names["checks"]] = checks
            run_env[names["tests"]] = tests
            try:
                proc = subprocess.run(["bash", "-e", "-c", step["run"]], env=run_env, capture_output=True, text=True, timeout=30)
            except subprocess.TimeoutExpired:
                errors.append("ci.yml pr-ok's step did not end within 30 s")
                return
            if (proc.returncode == 0) != (checks == "success" and tests == "success"):
                errors.append("ci.yml pr-ok's step exits %d for checks '%s' and tests '%s', so it must pass only for success and success" % (proc.returncode, checks, tests))
                return


def check_ci(doc):
    jobs = doc.get("jobs") if isinstance(doc, dict) else None
    jobs = jobs if isinstance(jobs, dict) else {}
    pr_ok = jobs.get("pr-ok")
    if not isinstance(pr_ok, dict):
        errors.append("ci.yml has no pr-ok job, the required check")
    else:
        if pr_ok.get("if") != "always()":
            errors.append("ci.yml pr-ok must have exactly 'if: always()', so it runs after a failed or skipped gate job (it has %r)" % (pr_ok.get("if"),))
        needs = pr_ok.get("needs")
        needs = [needs] if isinstance(needs, str) else needs
        if not isinstance(needs, list) or sorted(needs) != ["checks", "tests"]:
            errors.append("ci.yml pr-ok must need exactly checks and tests (it needs %r)" % (pr_ok.get("needs"),))
        if "continue-on-error" in pr_ok:
            errors.append("ci.yml pr-ok job sets continue-on-error, so a failed gate job would still pass the required check")
        steps = pr_ok.get("steps")
        if not isinstance(steps, list) or len(steps) != 1 or not isinstance(steps[0], dict):
            errors.append("ci.yml pr-ok must have exactly one step, the result check")
        else:
            check_result_step(steps[0])
    types = (doc.get("on") or {}).get("pull_request", {}).get("types") or []
    if "closed" in types:
        errors.append("ci.yml has the pull_request type closed: closing a pull request would write a skipped, therefore passing, pr-ok onto its head commit")
    tests = jobs.get("tests") if isinstance(jobs.get("tests"), dict) else {}
    strategy = tests.get("strategy") if isinstance(tests.get("strategy"), dict) else {}
    if strategy.get("matrix") != {"part": [1, 2]}:
        errors.append("ci.yml tests must run a matrix of exactly part: [1, 2] (it has %r)" % (strategy.get("matrix"),))
    for name in ("checks", "tests"):
        job = jobs.get(name)
        if not isinstance(job, dict):
            errors.append("ci.yml has no %s job" % name)
            continue
        if "if" in job:
            errors.append("ci.yml %s has a job-level if (%s): a gate job always runs, so a skip cannot pass for it" % (name, job["if"]))
        if "continue-on-error" in job:
            errors.append("ci.yml %s job sets continue-on-error, so its failure would still pass the required check" % name)
        steps = job_steps(job)
        if not any(s.get("id") == "scope" and "scripts/ci/scope.py" in str(s.get("run", "")) for s in steps):
            errors.append("ci.yml %s has no scope step that runs scripts/ci/scope.py, so nothing decides what a pull request checks" % name)
        for s in steps:
            for output, no in re.findall(r"steps\.scope\.outputs\.(\w+)\s*==\s*'([^']*)'", str(s.get("if", ""))):
                if (output, no) != ("gradle", "selected"):
                    errors.append("ci.yml %s step %s runs only when the scope output %s is '%s', so it skips when the scope step gave no answer; compare with != instead" % (name, s.get("name") or s.get("id") or s.get("uses"), output, no))
            if "continue-on-error" in s:
                errors.append("ci.yml %s step %s sets continue-on-error, so its failure passes the required check" % (name, s.get("name") or s.get("id") or s.get("uses")))
    checks_steps = job_steps(jobs.get("checks"))
    if not any(s.get("id") == "kani-scope" and "scripts/ci/islands-needed.sh" in str(s.get("run", "")) for s in checks_steps):
        errors.append("ci.yml checks has no kani-scope step that runs scripts/ci/islands-needed.sh, so nothing decides whether Kani runs")
    if not any(s.get("name") == "DCO" and 'python3 -I "$RUNNER_TEMP/dco_check.py"' in str(s.get("run", "")) for s in checks_steps):
        errors.append("ci.yml checks has no DCO step that runs the base copy of scripts/dco_check.py, so a pull request could drop the Signed-off-by check (#2092)")
    if not any(s.get("run") == "scripts/ci/run-step.sh kani" for s in checks_steps):
        errors.append("ci.yml checks has no step that runs scripts/ci/run-step.sh kani, so the Kani proofs never run")
    for s in checks_steps:
        if s.get("run") == "scripts/ci/run-step.sh kani" and s.get("if") != "steps.kani-scope.outputs.islands == 'true'":
            errors.append("ci.yml checks Kani step has if %r, not the kani-scope output check, so Kani can be skipped when it is needed" % (s.get("if"),))


# The wrapper step validates the jar against the action's own checksum list, which lacks this Gradle version, so without allow-checksums
# the action fetches services.gradle.org on every run (#2093). The step must allow the SHA-256 of the committed jar.
def check_wrapper(doc):
    jobs = doc.get("jobs") if isinstance(doc, dict) else None
    job = jobs.get("checks") if isinstance(jobs, dict) else None
    steps = job.get("steps") if isinstance(job, dict) else None
    uses = [s for s in steps or [] if isinstance(s, dict) and str(s.get("uses", "")).startswith("gradle/actions/wrapper-validation@")]
    jar = Path("gradle/wrapper/gradle-wrapper.jar")
    jar_hash = hashlib.sha256(jar.read_bytes()).hexdigest() if jar.is_file() else None
    if len(uses) != 1 or jar_hash is None or (uses[0].get("with") or {}).get("allow-checksums") != jar_hash:
        errors.append("ci.yml's wrapper-validation step must set with.allow-checksums to the SHA-256 of gradle/wrapper/gradle-wrapper.jar (%s), so validation needs no network (#2093)" % jar_hash)


# Every non-local uses: of a job (its reusable workflow) or of a step (its action) is pinned by a 40-character commit SHA (#4257). The
# action runs with the job's token, so a tag or a branch could change it without a change to the workflow. A ./ path is local.
def check_pinned_uses(name, doc):
    jobs = doc.get("jobs") if isinstance(doc, dict) else None
    for job in (jobs.values() if isinstance(jobs, dict) else []):
        if not isinstance(job, dict):
            continue
        refs = [job.get("uses")] + [step.get("uses") for step in job.get("steps") or [] if isinstance(step, dict)]
        for ref in refs:
            if ref is None or str(ref).startswith("./"):
                continue
            if not PINNED.fullmatch(str(ref)):
                errors.append("%s uses %s, which is not pinned by a 40-character commit SHA (#4257)" % (name, ref))


directory = Path(sys.argv[1])
files = sorted(p for p in directory.iterdir() if p.suffix in (".yml", ".yaml") and p.is_file())
if not (directory / "release.yml").is_file():
    errors.append("release.yml is missing from %s" % directory)
if not (directory / "ci.yml").is_file():
    errors.append("ci.yml is missing from %s" % directory)
# The build-cache prune lists the caches in a pipe. A run step with no shell: bash runs as `bash -e {0}`, which does not set pipefail,
# so a failed listing passes the step and prunes nothing (#2099). The step needs shell: bash or its own set -o pipefail.
def check_prune(doc):
    jobs = doc.get("jobs") if isinstance(doc, dict) else None
    job = jobs.get("prune-build-cache") if isinstance(jobs, dict) else None
    for step in (job.get("steps") or []) if isinstance(job, dict) else []:
        run = step.get("run") if isinstance(step, dict) else None
        if isinstance(run, str) and "gh cache list" in run and step.get("shell") != "bash" and "pipefail" not in run:
            errors.append("nightly.yml prune-build-cache lists the caches in a pipe without shell: bash, so a failed listing passes the step (#2099)")


# nightly.yml: the screenshots job runs beside build, so it needs changes (the skip that build also needs) and not build.
def check_screenshots(doc):
    jobs = doc.get("jobs") if isinstance(doc, dict) else None
    job = jobs.get("screenshots") if isinstance(jobs, dict) else None
    if not isinstance(job, dict):
        errors.append("nightly.yml has no screenshots job")
        return
    needs = job.get("needs") or []
    if "build" in ([needs] if isinstance(needs, str) else needs):
        errors.append("nightly.yml screenshots needs build, so it waits for build's lint and compile: it must need changes and run beside build")
    # The job pushes goldens-refresh and writes its compare link to the run summary. Actions may not create pull requests (#4168,
    # #4219), so the job holds no pull-requests write and runs no gh pr create (#4263).
    permissions = job.get("permissions", doc.get("permissions"))
    if permissions == "write-all" or (isinstance(permissions, dict) and permissions.get("pull-requests") == "write"):
        errors.append("nightly.yml screenshots grants pull-requests: write, but Actions may not create pull requests (#4168, #4219)")
    runs = [step["run"] for step in job.get("steps") or [] if isinstance(step, dict) and isinstance(step.get("run"), str)]
    if any("gh pr create" in run for run in runs):
        errors.append("nightly.yml screenshots runs gh pr create; it pushes goldens-refresh and writes the compare link to the run summary instead (#4168, #4219)")
    compare = "compare/master...goldens-refresh"
    if not any("git push" in run and "goldens-refresh" in run and compare in run and "GITHUB_STEP_SUMMARY" in run for run in runs):
        errors.append("nightly.yml screenshots has no step that pushes goldens-refresh and writes %s to $GITHUB_STEP_SUMMARY" % compare)


# codeql-kotlin.yml writes no result to code scanning (#4251): its Analyze step sets upload: never, and its job grants no
# security-events write. Without upload: never the step uploads its SARIF file, which the daily issue of codeql.yml then counts.
def check_codeql_kotlin(doc):
    jobs = doc.get("jobs") if isinstance(doc, dict) else None
    job = jobs.get("analyze") if isinstance(jobs, dict) else None
    if not isinstance(job, dict):
        errors.append("codeql-kotlin.yml has no analyze job")
        return
    analyze = [s for s in job.get("steps") or [] if isinstance(s, dict) and str(s.get("uses", "")).startswith("github/codeql-action/analyze@")]
    with_ = analyze[0].get("with") if len(analyze) == 1 else None
    if not isinstance(with_, dict) or with_.get("upload") != "never":
        errors.append("codeql-kotlin.yml Analyze step lacks upload: never, so its SARIF file goes to code scanning (#4251)")
    permissions = job.get("permissions", doc.get("permissions"))
    if permissions == "write-all" or (isinstance(permissions, dict) and permissions.get("security-events") == "write"):
        errors.append("codeql-kotlin.yml job analyze grants security-events: write, but the workflow writes no result to code scanning (#4251)")


# An action used under more than one path (github/codeql-action/init and /analyze, for one) is a family. Every pin of a family in
# .github/workflows has one SHA, and the github-actions entry of dependabot.yml has a group that covers every path, so a half-merged
# pair never runs two versions of one action in one workflow run (#4252). A pin is a uses: value with an @; a local path (./) or a
# docker:// image is not one.
def uses_values(obj):
    if isinstance(obj, dict):
        for key, value in obj.items():
            if key == "uses" and isinstance(value, str):
                yield value
            else:
                yield from uses_values(value)
    elif isinstance(obj, list):
        for item in obj:
            yield from uses_values(item)


def check_action_families(dependabot):
    pins = {}
    for path in files:
        try:
            docs = parse(path)
        except (OSError, subprocess.CalledProcessError, ValueError):
            continue  # the loop above reports a file it cannot parse
        for doc in docs:
            for value in uses_values(doc):
                if "@" in value and not value.startswith(("./", "docker://")):
                    name, sha = value.split("@", 1)
                    pins.setdefault(name, set()).add(sha)
    families = {}
    for name in pins:
        families.setdefault("/".join(name.split("/")[:2]), []).append(name)
    try:
        config = parse(dependabot)
    except (OSError, subprocess.CalledProcessError, ValueError) as e:
        errors.append("%s cannot be read: %s" % (dependabot, e))
        return
    entries = [u for doc in config if isinstance(doc, dict) for u in (doc.get("updates") or []) if isinstance(u, dict) and u.get("package-ecosystem") == "github-actions"]
    if len(entries) != 1:
        errors.append("%s needs exactly one github-actions entry, found %d" % (dependabot, len(entries)))
        return
    groups = entries[0].get("groups") if isinstance(entries[0].get("groups"), dict) else {}
    patterns = [p for group in groups.values() if isinstance(group, dict) for p in (group.get("patterns") or [])]
    for family, names in sorted(families.items()):
        if len(names) < 2:
            continue
        shas = set().union(*(pins[name] for name in names))
        if len(shas) > 1:
            errors.append("the %s actions are pinned at more than one SHA (%s): one SHA per action keeps a pair of its steps on one version (#4252)" % (family, ", ".join(sorted(shas))))
        uncovered = [name for name in sorted(names) if not any(fnmatch.fnmatchcase(name, p) for p in patterns)]
        if uncovered:
            errors.append("%s is used under more than one path, but no group of the github-actions entry in %s covers %s, so Dependabot opens separate pull requests for them (#4252)" % (family, dependabot, ", ".join(uncovered)))


# Every updates entry of dependabot.yml waits at least COOLDOWN_DAYS after a release before it proposes it. cooldown holds default-days
# and, at most, the per-level day keys, none below that. include and exclude limit which dependencies wait, so they and any other key
# are refused. A merge key is refused because yq drops what it merges in.
COOLDOWN_DAYS = 7
COOLDOWN_KEYS = ("default-days", "semver-major-days", "semver-minor-days", "semver-patch-days")
def check_cooldown(dependabot):
    try:
        text = Path(dependabot).read_text()
        config = parse(dependabot)
    except (OSError, subprocess.CalledProcessError, ValueError):
        return  # check_action_families reports a file that cannot be read
    if any(MERGE.search(line) for line in text.split("\n") if not line.lstrip().startswith("#")):
        errors.append("%s has a YAML merge key (<<) or merge tag, which yq drops, so a cooldown could be hidden in it" % dependabot)
    updates = config[0].get("updates") if len(config) == 1 and isinstance(config[0], dict) else None
    if not isinstance(updates, list) or not updates:
        errors.append("%s is not a single YAML mapping with a list of updates, so its cooldowns cannot be checked" % dependabot)
        return
    for number, entry in enumerate(updates, 1):
        name = "%s updates entry %d (%s)" % (dependabot, number, entry.get("package-ecosystem") if isinstance(entry, dict) else entry)
        cooldown = entry.get("cooldown") if isinstance(entry, dict) else None
        if not isinstance(cooldown, dict) or "default-days" not in cooldown:
            errors.append("%s sets no cooldown default-days: a release must be %d days old before it is proposed" % (name, COOLDOWN_DAYS))
            continue
        for key, value in cooldown.items():
            if key not in COOLDOWN_KEYS:
                errors.append("%s has the cooldown key %s: only %s are allowed, so that no dependency skips the wait" % (name, key, ", ".join(COOLDOWN_KEYS)))
            elif type(value) is not int or value < COOLDOWN_DAYS:
                errors.append("%s has cooldown %s %r: it must be a number of days of at least %d" % (name, key, value, COOLDOWN_DAYS))


# nightly.yml: a job runs scripts/ci/check-reproducible-build.sh (#1944), so a build that depends on its folder fails the night it
# lands and not the next release, whose verify_rebuild would refuse it. It never runs on a push (two cold release builds), and report
# needs it, so its failure opens an issue. A comment line in the run text does not count.
REPRODUCIBLE = "scripts/ci/check-reproducible-build.sh"
def check_reproducible(doc):
    jobs = doc.get("jobs") if isinstance(doc, dict) else None
    jobs = jobs if isinstance(jobs, dict) else {}
    runners = [name for name, job in jobs.items() if isinstance(job, dict) and any(
        isinstance(step, dict) and isinstance(step.get("run"), str)
        and any(line.strip().startswith(REPRODUCIBLE) for line in step["run"].split("\n"))
        for step in job.get("steps") or [])]
    if not runners:
        errors.append("nightly.yml has no job that runs %s, so a release build that depends on its folder is found only by the next release's verify_rebuild (#1944)" % REPRODUCIBLE)
    report = jobs.get("report") if isinstance(jobs.get("report"), dict) else {}
    report_needs = report.get("needs") or []
    report_needs = [report_needs] if isinstance(report_needs, str) else report_needs
    for name in runners:
        if "github.event_name != 'push'" not in str(jobs[name].get("if") or ""):
            errors.append("nightly.yml %s runs %s without if: github.event_name != 'push': two cold release builds run on the schedule only" % (name, REPRODUCIBLE))
        if name not in report_needs:
            errors.append("nightly.yml report does not need %s, so a failed %s opens no issue" % (name, REPRODUCIBLE))
        steps = [s for s in jobs[name].get("steps") or [] if isinstance(s, dict)]
        call = next((i for i, s in enumerate(steps) if any(line.strip().startswith(REPRODUCIBLE) for line in str(s.get("run", "")).split("\n"))), None)
        ndk = next((i for i, s in enumerate(steps) if s.get("run") == NDK_RUN), None)
        if call is None or ndk is None or ndk > call:
            errors.append("nightly.yml %s must run `%s` before %s, so the check compares builds made with the NDK that release.yml installs (#3837)" % (name, NDK_RUN, REPRODUCIBLE))


for path in files:
    allowed = ALLOW.get(path.name, set())
    try:
        text = path.read_text()
        if any(MERGE.search(line) for line in text.split("\n") if not line.lstrip().startswith("#")):
            errors.append("%s has a YAML merge key (<<) or merge tag, which yq drops and GitHub does not document" % path.name)
        docs = parse(path)
    except (OSError, UnicodeDecodeError, subprocess.CalledProcessError, ValueError) as e:
        errors.append("%s cannot be scanned for secret reads: %s" % (path.name, e))
        continue
    if unlisted(text, allowed, per_line=True) or any(unlisted(s, allowed) for doc in docs for s in strings(doc)):
        errors.append("%s mentions the secrets context in a way that is not an expression listed for it in secret_allow in check-workflow-guards.sh (secrets.*, secrets['x'], toJSON(secrets), another name, a keystore name outside release.yml)" % path.name)
    for doc in docs:
        for key in secret_keys(doc):
            errors.append("%s has a mapping key named %s (a reusable workflow passes secrets with it; none is used)" % (path.name, key))
    if path.name == "release.yml":
        if len(docs) == 1 and isinstance(docs[0], dict):
            check_release(docs[0])
        else:
            errors.append("release.yml is not a single YAML mapping")
    if path.name != "release.yml" and len(docs) == 1 and isinstance(docs[0], dict):
        check_writers(path.name, docs[0])
    if path.name == "nightly.yml" and len(docs) == 1:
        check_prune(docs[0])
        check_screenshots(docs[0])
        check_reproducible(docs[0])
    if path.name == "codeql-kotlin.yml" and len(docs) == 1:
        check_codeql_kotlin(docs[0])
    if path.name == "ci.yml":
        check_ci(docs[0] if len(docs) == 1 else None)
        check_wrapper(docs[0] if len(docs) == 1 else None)
    for doc in docs:
        if isinstance(doc, dict):
            check_pinned_uses(path.name, doc)
check_ndk_script(sys.argv[3])
check_action_families(sys.argv[4])
check_cooldown(sys.argv[4])
try:
    sign_hash = hashlib.sha256(Path(sys.argv[2]).read_bytes()).hexdigest()
except OSError as e:
    errors.append("%s cannot be read to check its SHA-256: %s" % (sys.argv[2], e))
else:
    if sign_hash != SIGN_SCRIPT_SHA256:
        errors.append("%s has SHA-256 %s, not the SIGN_SCRIPT_SHA256 pinned in check-workflow-guards.sh. It runs with the signing keystore: review the change, then replace the constant with this hash" % (sys.argv[2], sign_hash))
    if sign_hash not in os.environ.get("BASE_SIGN_PINS", "").split():
        errors.append("%s has SHA-256 %s, which the base branch does not accept (SIGN_SCRIPT_SHA256 or SIGN_SCRIPT_ACCEPTED there). A script change cannot land in the pull request that makes it: first add its hash to SIGN_SCRIPT_ACCEPTED in one pull request, then change the script in a second (#3651)" % (sys.argv[2], sign_hash))
for message in errors:
    print("error: " + message, file=sys.stderr)
sys.exit(1 if errors else 0)
PY

# (e) The CVE scan covers :lumio. nightly.yml and the local security gate (run-extended.sh security) each make one Gradle call of
# dependencyCheckAnalyze that names :app and :lumio with --continue (one failing scan does not hide the other) and --no-parallel (the
# two analyses share one NVD database and run one after the other). lumio/build.gradle.kts applies the plugin, so the :lumio task exists (#3681).
# Both calls also pass --no-configuration-cache: the Analyze task cannot be stored in the configuration cache (#4260).
check_owasp_call() {
    local file=$1 calls count flag
    calls=$(grep -E '\./gradlew .*dependencyCheckAnalyze' "$file" || true)
    count=$(grep -c . <<<"$calls" || true)
    if [ "$count" -ne 1 ]; then
        fail "$file must have exactly one Gradle call of dependencyCheckAnalyze, found $count"
        return
    fi
    for flag in --continue --no-parallel --no-configuration-cache ' :app:dependencyCheckAnalyze' ' :lumio:dependencyCheckAnalyze'; do
        case "$calls" in *"$flag"*) ;; *) fail "$file: its OWASP Gradle call lacks '$flag'" ;; esac
    done
}
check_owasp_call "$workflows/nightly.yml"
check_owasp_call scripts/ci/run-extended.sh
grep -q 'id("org.owasp.dependencycheck")' lumio/build.gradle.kts || fail "lumio/build.gradle.kts does not apply org.owasp.dependencycheck, so :lumio:dependencyCheckAnalyze does not exist"

if [ "$failed" -ne 0 ]; then
    exit 1
fi
echo "check-workflow-guards: comment-run concurrency gate, release refusal order, signing environment, release-needs-rebuild, the always-run pr-ok hold, the ci.yml push groups, the nightly screenshots needs, the nightly reproducible-build job, the pinned build-tools, NDK and signing-certificate digests, the release and branch writers, the reproducible native build flags, the OWASP scan of :app and :lumio, the nightly screenshots push, the codeql-kotlin upload, the action families and the commit SHA pins of every workflow action"
