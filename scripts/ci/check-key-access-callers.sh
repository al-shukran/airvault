#!/usr/bin/env bash
# Fails when a file that ships reaches raw private key bytes, builds or returns an unscoped KeyAccess, or, under chains/, uses a
# signing primitive, or, under chains/bitcoin/, casts or tests a key holder for a KeyAccess type, and the file is not listed in
# scripts/ci/key-access-callers.txt (FS-657, properties 3 and 4; FS-656 P3.5). It also fails when WalletStore.bitcoinReview takes
# its key holder from anywhere but bitcoinReviewKeys (rule bitcoin-review-keys, FS-657 P2.6, FS-656 P3.5a).
#
# What is scanned: every .kt and .java file of the repository (the extension is matched case-insensitively), except files under a test
# source set: src/test, src/androidTest, src/testFixtures and their Debug, Release and Benchmark variants. A build directory or a dot
# directory is skipped only outside a src directory. A symbolic link is refused, since the walk cannot tell what it leads to.
#
# Before matching, the text is decoded (\uXXXX escapes, which Java applies before it tokenises), its comments are blanked, and the
# whitespace around each '.' is removed, so a member chain split over lines still matches. The chain-key-type name and a Kotlin return
# type are read with the contents of string literals blanked, so UI text such as "Signature Deadline" is not a use; a ${...} template
# keeps its code. Line numbers in a failure refer to the file.
#
# Rules. A rule's name is printed with each match and is the name selftest-guards.sh uses for its fixtures:
#   raw-key              withPrivateKey, the raw-key call KeyAccess no longer declares; a key holder must not add it back
#   keyaccess-supertype  a class, object or interface whose supertypes include KeyAccess: ': KeyAccess' or 'extends' or 'implements',
#                        with generics or a fully qualified name
#   keyaccess-return     a Kotlin function, whose return type follows the balanced parameter list (so default values and wrapped lines
#                        do not hide it), or a Java method that returns a KeyAccess
#   keyaccess-new       a Java anonymous 'new KeyAccess(' ...
#   holder-construct     a construction of WalletKeyAccess, SingleKeyAccess or StoredKeyAccess, the unscoped holders of a seed or a key
#   alias                an import alias or a typealias of a KeyAccess type (everywhere) or of a signing type (under chains/, core/ and abi/)
#   reflection           every shipped file: java.lang.reflect, Class.forName, getDeclared*, getMethod(s), getField(s), setAccessible,
#                        isAccessible =, kotlin.reflect.full, KClass.members: a reflective lookup can reach a key holder by name
#   chain-primitive      under chains/, core/ and abi/: web3j's ECKeyPair and Bip32ECKeyPair, bouncycastle's Ed25519 and ECDSA signers and private key
#                        parameters, every Sign.sign* (web3j) and every Crypto.sign* (bitcoin-kmp): a chain signs only through KeyAccess
#   chain-secp256k1      under chains/: any use of Secp256k1, the raw-key signer, whatever the member or the call form
#   chain-key-type       under chains/: the simple names PrivateKey, Signature, KeyPairGenerator, KeyFactory, ECPrivateKey, Cipher and
#                        PKCS8EncodedKeySpec, in every form (simple, qualified, imported, wildcard or aliased)
#   keyaccess-cast       under chains/bitcoin/: 'as', 'as?', 'is', '!is' or 'instanceof' with a KeyAccess type, or its class literal
#                        ('KeyAccess::class'), where a KeyAccess type is any name ending in KeyAccess except PublicKeyAccess. The Bitcoin
#                        review holds its keys as PublicKeyAccess, and a cast would give it the signing members back (#2658)
#   chain-library        under chains/: the web3j Credentials, ECKeyPair, Bip32ECKeyPair and TransactionEncoder types, bouncycastle signers
#                        and private key parameters, java.security signatures and keys, javax.crypto, and a wildcard java.security import.
#                        The bare web3j Sign and bitcoin-kmp Crypto are not listed: their non-signing members (recovery, message hashes,
#                        curve parameters, Taproot tweaks) are used by chain code, and their signing members are listed above
#   bitcoin-review-keys  in app/src/main/java/app/lensly/app/WalletStore.kt, the body of fun bitcoinReview must take its key holder from
#                        'val keys = bitcoinReviewKeys(' and must not construct WalletKeyAccess, SingleKeyAccess or StoredKeyAccess. The
#                        file is allowlisted, and no test can tell scoped from unscoped keys there, since the review asks only for keys
#                        under the stored account path (FS-657 P2.6, FS-656 P3.5a, #2656). A missing bitcoinReview fails too
#
# Known limits. An allowlisted file is exempt as a whole, so a new use inside it passes; its review is the control. A reflective lookup
# built from a computed name, and a raw key read through an accessor other than withPrivateKey (such as HdWallet.privateKey, outside
# chains/), are not matched. This is a guard, not a proof: FS-657 property 3 also rests on the chain modules' dependency boundary
# (scripts/ci/check-chains-dependencies.sh), which keeps a chain from reaching the key holders at all. A Kotlin parameter list is found
# after the optional type-parameter list, so a bound's parentheses do not hide the return type; a receiver with parentheses (a function
# type receiver) still does.
#
# KEY_ACCESS_GUARD_SKIP_RULE=<rule> is read only by selftest-guards.sh, to show that one rule's fixture fails only because of that rule.
#
# Usage: scripts/ci/check-key-access-callers.sh [root]   (root defaults to the repository root)
set -euo pipefail

root=${1:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}

python3 -I - "$root" <<'PY'
import bisect
import os
import re
import sys

root = sys.argv[1]
allowlist = "scripts/ci/key-access-callers.txt"
spec = "docs/formal-verification/fs-657-key-scope-boundaries.md"
skipped = set(os.environ.get("KEY_ACCESS_GUARD_SKIP_RULE", "").split(",")) - {""}
TEST_SETS = {"test", "androidTest", "testFixtures"} | {
    f"{base}{variant}" for base in ("test", "androidTest", "testFixtures") for variant in ("Debug", "Release", "Benchmark")
}
KEY_HOLDERS = {"KeyAccess", "WalletKeyAccess", "SingleKeyAccess", "StoredKeyAccess"}
SIGNING_PATHS = ("chains/", "core/", "abi/")
BITCOIN_PATHS = ("chains/bitcoin/",)
SIGNING_TYPES = {
    "ECKeyPair", "Bip32ECKeyPair", "Credentials", "Sign", "TransactionEncoder", "Secp256k1", "Crypto", "Ed25519Signer",
    "Ed25519PrivateKeyParameters", "ECDSASigner", "ECPrivateKeyParameters", "Signature", "PrivateKey", "KeyFactory",
    "KeyPairGenerator", "ECPrivateKey", "Cipher", "PKCS8EncodedKeySpec",
}
RULES = {
    "raw-key": re.compile(r"\bwithPrivateKey\b"),
    "keyaccess-return": re.compile(r"\b(?:[\w.]+\.)?KeyAccess\s+\w+\s*\("),
    "keyaccess-new": re.compile(r"\bnew\s+(?:[\w.]+\.)?KeyAccess\s*\("),
    "holder-construct": re.compile(r"\b(?:WalletKeyAccess|SingleKeyAccess|StoredKeyAccess)\s*\("),
    "reflection": re.compile(
        r"\bjava\.lang\.reflect\b|\bClass\.forName\b|\bgetDeclared(?:Method|Field|Constructor)s?\b|\bgetMethods?\b|\bgetFields?\b"
        r"|\bsetAccessible\b|\bisAccessible\s*=|\bkotlin\.reflect\.full\b|\bKClass\.members\b"
    ),
}
CHAIN_RULES = {
    "chain-primitive": re.compile(
        r"\b(?:ECKeyPair|Bip32ECKeyPair|Ed25519Signer|Ed25519PrivateKeyParameters|ECDSASigner|ECPrivateKeyParameters)\b"
        r"|\bSign\.sign\w*|\bCrypto\.sign\w*"
    ),
    "chain-secp256k1": re.compile(r"\bSecp256k1\b"),
    "chain-library": re.compile(
        r"\borg\.web3j\.crypto\.(?:Credentials|ECKeyPair|Bip32ECKeyPair|TransactionEncoder)\b"
        r"|\borg\.bouncycastle\.crypto\.(?:signers\.|params\.\w*PrivateKeyParameters\b)"
        r"|\bjava\.security\.(?:Signature|PrivateKey|KeyFactory)\b"
        r"|\bimport\s+java\.security\.\*"
        r"|\bjavax\.crypto\."
    ),
}
BITCOIN_RULES = {
    "keyaccess-cast": re.compile(
        r"(?:\bas\?|\b(?:as|is|instanceof)(?=[\s(]))[\s(]*(?:[\w.]+\.)?(?!PublicKeyAccess\b)\w*KeyAccess\b"
        r"|\b(?!PublicKeyAccess\b)\w*KeyAccess::class\b"
    ),
}
IMPORT_ALIAS = re.compile(r"\bimport\s+(?:[\w.]+\.)?(\w+)\s+as\s+\w+")
TYPEALIAS = re.compile(r"\btypealias\s+\w+\s*=\s*(?:[\w.]+\.)?(\w+)\b")
DECLARATION = re.compile(r"\b(?:class|interface|object)\b")
TOKEN = re.compile(r"->|[A-Za-z_$][\w$]*|\s+|.", re.S)
UNICODE = re.compile(r"\\u+([0-9a-fA-F]{4})")
DOTS = re.compile(r"\s*\.\s*")
COMMENT = re.compile(r'//[^\n]*|/\*.*?\*/|"""(?:.|\n)*?"""|"(?:\\.|[^"\\\n])*"|\'(?:\\.|[^\\\'\n])\'', re.S)
KEY_TYPE_NAME = re.compile(r"\b(?:PrivateKey|Signature|KeyPairGenerator|KeyFactory|ECPrivateKey|Cipher|PKCS8EncodedKeySpec)\b")
CHAR_LITERAL = re.compile(r"'(?:\\.|[^'\\\n])'")
RAW_QUOTES = re.compile(r'"""+')
KOTLIN_FUN = re.compile(r"\bfun\b")
PARAMETERS_START = re.compile(r"[({;=]")
TYPE_PARAMETERS_START = re.compile(r"\s*<")
KOTLIN_KEY_ACCESS_RETURN = re.compile(r"\s*:\s*(?:\w+\s*\.\s*)*KeyAccess\b")
errors = []


def error(message):
    errors.append(f"check-key-access-callers: error: {message}")


def is_test(relative):
    parts = relative.split("/")
    return any(parts[i] == "src" and parts[i + 1] in TEST_SETS for i in range(len(parts) - 1))


def scanned_files():
    for directory, subdirs, names in os.walk(root):
        inside_src = "src" in os.path.relpath(directory, root).split(os.sep)
        for name in sorted(subdirs):
            path = os.path.join(directory, name)
            if os.path.islink(path):
                error(f"{os.path.relpath(path, root)} is a symbolic link. The guard cannot judge what it leads to, so a link is refused")
            elif not inside_src and (name == "build" or name.startswith(".")):
                subdirs.remove(name)
        for name in sorted(names):
            path = os.path.join(directory, name)
            if os.path.islink(path):
                error(f"{os.path.relpath(path, root)} is a symbolic link. The guard cannot judge what it leads to, so a link is refused")
            elif name.lower().endswith((".kt", ".java")):
                yield os.path.relpath(path, root).replace(os.sep, "/"), path


def strip_comments(text):
    return COMMENT.sub(lambda m: re.sub(r"[^\n]", " ", m.group()) if m.group().startswith(("//", "/*")) else m.group(), text)


def collapse_dots(text):
    """The text without the whitespace around each '.', and the offsets that map its positions back to the input."""
    pieces, starts, origins = [], [], []
    length = position = 0
    for match in DOTS.finditer(text):
        piece = text[position:match.start()]
        starts.append(length)
        origins.append(position)
        pieces.append(piece)
        length += len(piece)
        starts.append(length)
        origins.append(match.start())
        pieces.append(".")
        length += 1
        position = match.end()
    starts.append(length)
    origins.append(position)
    pieces.append(text[position:])
    return "".join(pieces), starts, origins


def supertype_span(code, start):
    """The text that names a declaration's supertypes: after ':' (Kotlin) or 'extends' or 'implements' (Java), up to its body."""
    depth = 0
    for token in TOKEN.finditer(code, start):
        word = token.group()
        if word.isspace():
            continue
        if depth == 0 and word in ("{", ";"):
            return ""
        if depth == 0 and word in (":", "extends", "implements"):
            body = re.search(r"[{;]|\n\s*\n", code[token.end():token.end() + 1000])
            return code[token.end():token.end() + (body.start() if body else 1000)]
        if word in ("(", "[", "<"):
            depth += 1
        elif word in (")", "]", ">"):
            depth = max(0, depth - 1)
    return ""


def blank_strings(text):
    """The text with the contents of each string literal blanked and its quotes kept. A ${...} template keeps its code, and every
    character keeps its place, so offsets and line numbers are those of the input."""
    out = []
    frames = [["code", 0, False]]  # [kind, open braces, is a ${...} template], the innermost last
    i = 0
    while i < len(text):
        kind, depth, template = frames[-1]
        if kind == "code":
            char = CHAR_LITERAL.match(text, i)
            if text.startswith('"""', i):
                frames.append(["raw", 0, False])
                out.append('"""')
                i += 3
            elif text[i] == '"':
                frames.append(["str", 0, False])
                out.append('"')
                i += 1
            elif char:
                out.append(char.group())
                i = char.end()
            else:
                if text[i] == "{":
                    frames[-1][1] += 1
                elif text[i] == "}" and template and depth == 0:
                    frames.pop()
                elif text[i] == "}" and depth:
                    frames[-1][1] -= 1
                out.append(text[i])
                i += 1
        elif text.startswith("${", i):
            frames.append(["code", 0, True])
            out.append("${")
            i += 2
        elif kind == "raw" and text.startswith('"""', i):
            run = RAW_QUOTES.match(text, i).group()  # the closing delimiter is the run of quotes, so '""""' ends a string of one quote
            frames.pop()
            out.append(run)
            i += len(run)
        elif kind == "str" and text[i] == '"':
            frames.pop()
            out.append('"')
            i += 1
        elif kind == "str" and text[i] == "\n":
            frames.pop()  # a regular string does not span lines, so an unclosed one ends with its line
            out.append("\n")
            i += 1
        elif kind == "str" and text[i] == "\\":
            out.append(re.sub(r"[^\n]", " ", text[i:i + 2]))
            i += 2
        else:
            out.append("\n" if text[i] == "\n" else " ")
            i += 1
    return "".join(out)


def after_type_parameters(text, index):
    """The index after the type-parameter list that follows 'fun' at index, or index when there is none. A bound may hold parentheses,
    an arrow or nested angle brackets, so each '->' is skipped as one token and the list is read to its balancing '>'."""
    opening = TYPE_PARAMETERS_START.match(text, index)
    if opening is None:
        return index
    depth = 0
    position = opening.end() - 1
    while position < len(text):
        if text.startswith("->", position):
            position += 2
            continue
        if text[position] == "<":
            depth += 1
        elif text[position] == ">":
            depth -= 1
            if depth == 0:
                return position + 1
        position += 1
    return index


def after_receiver(text, index):
    """The index after the receiver of the Kotlin function declared at index: a parenthesised receiver type and the '.' after it, or index
    when there is none. A function-type receiver such as (() -> Unit) holds parentheses of its own, so the parameter list is read after it."""
    opening = re.compile(r"\s*\(").match(text, index)
    if opening is None:
        return index
    depth = 0
    for position in range(opening.end() - 1, len(text)):
        if text[position] == "(":
            depth += 1
        elif text[position] == ")":
            depth -= 1
            if depth == 0:
                dot = re.compile(r"\s*\.").match(text, position + 1)
                return dot.end() if dot else index
    return index


def kotlin_key_access_returns(text):
    """The (start, end) of each Kotlin function whose return type is KeyAccess. The return type follows the parameter list, which is
    read to its balancing ')', so a default value or a wrapped line inside the list does not hide it."""
    found = []
    for match in KOTLIN_FUN.finditer(text):
        opening = PARAMETERS_START.search(text, after_receiver(text, after_type_parameters(text, match.end())))
        if opening is None or opening.group() != "(":
            continue
        depth = 0
        for index in range(opening.start(), len(text)):
            if text[index] == "(":
                depth += 1
            elif text[index] == ")":
                depth -= 1
                if depth == 0:
                    returned = KOTLIN_KEY_ACCESS_RETURN.match(text, index + 1)
                    if returned:
                        found.append((match.start(), returned.end()))
                    break
    return found


def scan(relative, text):
    stage = strip_comments(UNICODE.sub(lambda m: chr(int(m.group(1), 16)), text))
    code, starts, origins = collapse_dots(stage)
    unquoted = blank_strings(stage)  # the same offsets and lines as stage, with string literal contents blanked

    def line_of(offset):
        index = bisect.bisect_right(starts, offset) - 1
        return stage.count("\n", 0, origins[index] + offset - starts[index]) + 1

    rules = dict(RULES)
    if relative.startswith(SIGNING_PATHS):
        rules.update(CHAIN_RULES)
    if relative.startswith(BITCOIN_PATHS):
        rules.update(BITCOIN_RULES)
    found = []

    def add(offset, rule, shown):
        if rule not in skipped:
            found.append((line_of(offset), rule, shown))

    def add_unquoted(offset, rule, shown):
        if rule not in skipped:
            found.append((stage.count("\n", 0, offset) + 1, rule, shown))

    for rule, pattern in rules.items():
        for match in pattern.finditer(code):
            add(match.start(), rule, " ".join(match.group().split()))
    if relative.startswith(SIGNING_PATHS):
        for match in KEY_TYPE_NAME.finditer(unquoted):
            add_unquoted(match.start(), "chain-key-type", match.group())
    for start, end in kotlin_key_access_returns(unquoted):
        add_unquoted(start, "keyaccess-return", " ".join(stage[start:end].split()))
    for match in DECLARATION.finditer(code):
        if code[max(0, match.start() - 2):match.start()].endswith(("::", ".")):
            continue
        if re.search(r"\bKeyAccess\b", supertype_span(code, match.end())):
            add(match.start(), "keyaccess-supertype", "a supertype is KeyAccess")
    for pattern in (IMPORT_ALIAS, TYPEALIAS):
        for match in pattern.finditer(code):
            name = match.group(1)
            if name in KEY_HOLDERS or (relative.startswith(SIGNING_PATHS) and name in SIGNING_TYPES):
                add(match.start(), "alias", " ".join(match.group().split()))
    return sorted(found)


# Each entry is "<path> # <reason>".
entries = {}
with open(os.path.join(root, allowlist), encoding="utf-8") as listing:
    for number, raw in enumerate(listing, 1):
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        path, _, reason = line.partition("#")
        if not reason.strip():
            error(f"{allowlist}:{number}: the entry for {path.strip()} has no reason after '#'")
        entries[path.strip()] = reason.strip()

callers = {}
for relative, path in scanned_files():
    if is_test(relative):
        continue
    with open(path, encoding="utf-8") as source:
        found = scan(relative, source.read())
    if found:
        callers[relative] = found

BITCOIN_REVIEW_FILE = "app/src/main/java/app/lensly/app/WalletStore.kt"
BITCOIN_REVIEW_FUN = re.compile(r"\bfun\s+bitcoinReview\s*\(")
BITCOIN_REVIEW_KEYS = re.compile(r"\bval\s+keys\s*=\s*bitcoinReviewKeys\s*\(")


def function_body(text, start):
    """The body of the Kotlin function whose parameter list opens at start: the text inside its balanced braces, or None."""
    depth = 0
    for index in range(start, len(text)):
        if text[index] == "(":
            depth += 1
        elif text[index] == ")":
            depth -= 1
            if depth == 0:
                break
    else:
        return None
    opening = text.find("{", index)
    if opening < 0:
        return None
    depth = 0
    for close in range(opening, len(text)):
        if text[close] == "{":
            depth += 1
        elif text[close] == "}":
            depth -= 1
            if depth == 0:
                return text[opening + 1:close]
    return None


review_path = os.path.join(root, BITCOIN_REVIEW_FILE)
if "bitcoin-review-keys" not in skipped and os.path.isfile(review_path):
    with open(review_path, encoding="utf-8") as source:
        review_text = DOTS.sub(".", blank_strings(strip_comments(UNICODE.sub(lambda m: chr(int(m.group(1), 16)), source.read()))))
    declared = BITCOIN_REVIEW_FUN.search(review_text)
    body = function_body(review_text, review_text.index("(", declared.start())) if declared else None
    if body is None:
        error(f"{BITCOIN_REVIEW_FILE}: bitcoin-review-keys: no fun bitcoinReview with a body was found, so its key holder cannot be checked")
    else:
        if not BITCOIN_REVIEW_KEYS.search(body):
            error(f"{BITCOIN_REVIEW_FILE}: bitcoin-review-keys: bitcoinReview does not take its keys from 'val keys = bitcoinReviewKeys('")
        for match in RULES["holder-construct"].finditer(body):
            error(f"{BITCOIN_REVIEW_FILE}: bitcoin-review-keys: bitcoinReview constructs {match.group().rstrip('( ')}, an unscoped key holder")

for relative in sorted(callers.keys() - entries.keys()):
    where = ", ".join(f"line {line} {rule} {shown}" for line, rule, shown in callers[relative])
    error(f"{relative} reaches raw key material, builds or returns an unscoped KeyAccess, or signs with a primitive ({where}) and is "
          f"not in {allowlist}. A new use needs a review under FS-657 ({spec}) and a line in {allowlist} with its reason")
for relative in sorted(entries.keys() - callers.keys()):
    error(f"{relative} is in {allowlist}, but no shipped file there matches a key access pattern. Remove its line")

if errors:
    print("\n".join(errors), file=sys.stderr)
    sys.exit(1)
print(f"check-key-access-callers: {len(callers)} shipped file(s) match a key access pattern, all listed in {allowlist}")
PY
