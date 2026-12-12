#!/usr/bin/env bash
# The reason shown for a refused request is a member of a closed list of fixed sentences (#2021). Fails when:
#  1. a refusal text in the shipped Kotlin of chains/, core/, shared/src/main or app/src/main interpolates anything but a compile-time limit or
#     a field name, or a refusal in chains/ passes on an exception text;
#  2. a refusal handed on in chains/*/signer or in the sign flow of app/src/main reads the text of a reader result or exception (.reason or
#     .message) other than through the mapping function shownRefusal or a chain's <Chain>Refusals.shown, except at the sites named in HANDED_ON
#     below, each with its reason;
#  3. a member of a closed list interpolates anything but a compile-time limit;
#  4. a reader's fixed sentence (a literal refusal text with no interpolation) is missing from its chain's closed list, so it would
#     be shown as the fallback sentence.
# PrivateKey.kt is left out of 1: it counts what was typed on the device, not a scan.
#
# Usage: scripts/ci/check-refusal-echo.sh [root]   (root defaults to the repository root)
set -euo pipefail

root=${1:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}

python3 -I - "$root" <<'PY'
import os
import re
import sys

root = sys.argv[1]
CALL = re.compile(r'(Refusal|Refused|Rejected|malformed)\(\s*"[^"\n]*\$')
ALLOWED = re.compile(r'\$\{?(effective\.max[A-Za-z]+|limits\.max[A-Za-z]+|ParserLimits\.[A-Z_]+|[A-Z][A-Z0-9_]+|name)\}?')
LEFT = re.compile(r'"[^"]*\$')
PASS_ON = re.compile(r'Refus(al|ed)\(e\.message')
EXEMPT = {"shared/src/main/java/app/lensly/core/wallet/PrivateKey.kt"}

# Rule 2. In a file that hands a refusal on, every read of .reason or .message is checked; elsewhere, one inside a refusal constructor.
HAND_ON_FILE = re.compile(r'^chains/[^/]+/signer/src/main/.*/(\w*RequestParser|\w*RequestReview|\w*Signer|EvmReview)\.kt$'
                          r'|^app/src/main/java/app/lensly/(ui/flow/(VaultSignPorts|SignFlow)|app/sign/SignPipeline)\.kt$')
# A reader result's .reason, or an exception's .message (a field named message that holds a message to sign is not a refusal text).
READS_TEXT = re.compile(r'\.reason\b|\b(e|ex|error|exception|cause)\.message\b')
MAPPED = re.compile(r'\b(shownRefusal|[A-Z][A-Za-z]*Refusals\.shown)\(')
CONSTRUCTOR = re.compile(r'\b(Refused|Refusal)\(')
# Sites that hand on a text that is not a reader's, by file name and the text of the site. Each says why it may.
HANDED_ON = [
    # The reason of a denylist BLOCK entry is signed registry text, not a value of the scan (ruling 2026-12-07).
    ("EvmReview.kt", "throw Refusal(it.reason"),
    # The review's own refusal, which holds a member of the list or a denylist reason.
    ("EvmReview.kt", "EvmReviewResult.Refused(refusal.reason"),
    # A denylist WARN entry's reason, shown as a warning, not as a refusal.
    ("EvmReview.kt", "CODE_DENYLIST, entry.reason"),
    # The EVM review's refusal.
    ("SignPipeline.kt", "Prepared.Refused(result.reason"),
    ("VaultSignPorts.kt", "AppPrepared.Refused(prepared.reason"),
    ("SignFlow.kt", "prepared.reason"),
    # The refusal of a chain's check, which maps every reader text it meets.
    ("VaultSignPorts.kt", "(checked as? AlgorandRequestCheck.Result.Refused)?.reason"),
    ("VaultSignPorts.kt", "(checked as? SolanaRequestCheck.Result.Refused)?.reason"),
    ("VaultSignPorts.kt", "AppPrepared.Refused(checked.reason)"),
    ("SolanaSigner.kt", "throw IllegalArgumentException(checked.reason)"),
    ("AlgorandSigner.kt", "throw IllegalArgumentException(checked.reason)"),
    # A Bitcoin rule names the position of an input, the number the review shows, not a value the request wrote (ruling 2026-12-07).
    ("VaultSignPorts.kt", "AppPrepared.Refused(e.refusal.reason)"),
    ("VaultSignPorts.kt", "throw IllegalArgumentException(e.refusal.reason)"),
    ("VaultSignPorts.kt", "BtcRefusal.NoStoredAccount.reason"),
    ("VaultSignPorts.kt", "BtcRefusal.SeveralAccounts.reason"),
    # The sign-time prepare (#2192) repeats the reason appPrepare gave at prepare time, which is already mapped there: Algorand and Solana
    # through their Refusals.shown, Bitcoin and Ethereum by the entries above.
    ("VaultSignPorts.kt", "throw IllegalArgumentException(again.reason)"),
    # The parser's refusal, which each chain's parser maps before it leaves the Parser Sandbox, and which crosses the boundary only as a
    # member of the fixed list SANDBOX_REFUSALS (#3672).
    ("SignFlow.kt", "reply.reason"),
    # A refusal at signing: the signers map every reader text, and a Bitcoin rule names an input position.
    ("SignFlow.kt", "e.message ?: SIGN_REFUSED"),
]

# Rules 3 and 4: each closed list, and the readers whose fixed sentences it must hold.
CORE_LIST = "core/signer-api/src/main/kotlin/app/lensly/core/parse/Refusals.kt"
EVM = "chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/"
SOLANA = "chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/"
ALGORAND = "chains/algorand/signer/src/main/kotlin/app/airvault/chains/algorand/signer/"
LISTS = {
    CORE_LIST: ["core/signer-api/src/main/kotlin/app/lensly/core/ur/Cbor.kt", "core/signer-api/src/main/kotlin/app/lensly/core/ur/KeyPath.kt"],
    EVM + "EvmRefusals.kt": [EVM + "EthSignRequest.kt", EVM + "UnsignedTx.kt", EVM + "Rlp.kt", EVM + "TypedDataParser.kt"],
    SOLANA + "SolanaRefusals.kt": [SOLANA + "SolSignRequest.kt", SOLANA + "SolanaMessage.kt", SOLANA + "SolanaMessageParser.kt",
                                   SOLANA + "SolanaMessageReader.kt"],
    ALGORAND + "AlgorandRefusals.kt": ["chains/algorand/common/src/main/kotlin/app/airvault/chains/algorand/AlgoSignRequest.kt",
                                       ALGORAND + "AlgoTxnDecoder.kt", ALGORAND + "CanonicalMsgpack.kt"],
    "chains/bitcoin/signer/src/main/kotlin/app/airvault/chains/bitcoin/signer/BitcoinRefusals.kt": [],
}
MEMBER = re.compile(r'^\s+"((?:[^"\\]|\\.)*)",\s*$')
LIMIT = re.compile(r'\$\{?(ParserLimits\.[A-Z_]+|[A-Za-z]+\.MAX_[A-Z_]+|DEFAULT_LIMITS\.max[A-Za-z]+|ParserLimits\(\)\.max[A-Za-z]+|MAX_[A-Z_]+)\}?')
READER_SENTENCE = re.compile(r'\b(malformed\w*|AlgoTxnException|FixedTypedDataRefusal|Rejected)\(\s*"((?:[^"\\$]|\\.)+)"')


def sources(top):
    for base, dirs, files in os.walk(os.path.join(root, top)):
        dirs[:] = sorted(d for d in dirs if d not in ("build", ".gradle") and not d.startswith("."))
        for name in sorted(files):
            path = os.path.relpath(os.path.join(base, name), root).replace(os.sep, "/")
            if name.endswith(".kt") and "/src/test/" not in "/" + path:
                yield path


def text_of(path):
    with open(os.path.join(root, path), encoding="utf-8") as f:
        return f.read()


def exists(path):
    return os.path.exists(os.path.join(root, path))


def is_comment(line):
    stripped = line.strip()
    return stripped.startswith("//") or stripped.startswith("*") or stripped.startswith("/*")


errors = []

# 1. A refusal text that interpolates a value, or a refusal in chains/ that passes on an exception text.
echo = []
for top in ("chains", "core", "shared/src/main", "app/src/main"):
    for path in sources(top):
        if path in EXEMPT:
            continue
        text = text_of(path)
        lines = text.split("\n")
        for match in CALL.finditer(text):
            first = text.count("\n", 0, match.start())
            for number in range(first + 1, first + 2 + text.count("\n", match.start(), match.end())):
                whole = lines[number - 1]
                if LEFT.search(ALLOWED.sub("", whole)):
                    echo.append(f"{path}:{number}:{whole.strip()}")
if echo:
    errors.append(("a refusal text repeats a value read from the request:", sorted(set(echo))))
passed_on = [
    f"{path}:{number}:{line.strip()}"
    for path in sources("chains")
    for number, line in enumerate(text_of(path).split("\n"), start=1)
    if PASS_ON.search(line)
]
if passed_on:
    errors.append(("a refusal passes on an exception text:", passed_on))

# 2. A reader's text handed on without the closed list.
handed = []
SIGN_FLOW = ("app/src/main/java/app/lensly/ui/flow/", "app/src/main/java/app/lensly/app/sign/")
for top in ("chains", "app/src/main"):
    for path in sources(top):
        if top == "chains" and "/signer/src/main/" not in path or top != "chains" and not path.startswith(SIGN_FLOW):
            continue
        name = path.rsplit("/", 1)[-1]
        hand_on = bool(HAND_ON_FILE.match(path))
        for number, line in enumerate(text_of(path).split("\n"), start=1):
            if is_comment(line) or not READS_TEXT.search(line) or MAPPED.search(line):
                continue
            if not hand_on and not CONSTRUCTOR.search(line):
                continue
            if any(name == site_file and site in line for site_file, site in HANDED_ON):
                continue
            handed.append(f"{path}:{number}:{line.strip()}")
if handed:
    errors.append(("a refusal is built from a reader's text without its closed list (use <Chain>Refusals.shown):", handed))

# 3 and 4. Each closed list holds fixed sentences only, and every fixed sentence of its readers.
core_members = set()
if exists(CORE_LIST):
    core_members = {m.group(1) for line in text_of(CORE_LIST).split("\n") for m in [MEMBER.match(line)] if m}
for list_path, readers in LISTS.items():
    if not exists(list_path):
        continue
    members = set()
    for number, line in enumerate(text_of(list_path).split("\n"), start=1):
        member = MEMBER.match(line)
        if not member:
            continue
        members.add(member.group(1))
        if "$" in LIMIT.sub("", member.group(1)):
            errors.append(("a member of a closed list is not a fixed sentence:", [f"{list_path}:{number}:{line.strip()}"]))
    missing = [
        f"{reader}: \"{match.group(2)}\" is not in {list_path}"
        for reader in readers
        if exists(reader)
        for match in READER_SENTENCE.finditer(text_of(reader))
        if match.group(2) not in members and match.group(2) not in core_members
    ]
    if missing:
        errors.append(("a reader's fixed sentence is missing from its closed list:", missing))

for title, hits in errors:
    print("error: " + title, *hits, sep="\n", file=sys.stderr)
if errors:
    sys.exit(1)
print("check-refusal-echo: every reader refusal is shown as a member of its closed list")
PY
