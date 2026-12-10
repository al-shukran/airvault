#!/usr/bin/env bash
# Checks every FS document of docs/formal-verification against the claims format and the evidence ladder (#660, plan 3.7).
#
# The ladder: done words COMPILED, PROVED, EXECUTED; not-done words TESTED, GUARDED, ARGUED, ASSUMED, in that order from highest
# to lowest. A converted FS document holds, between "## Claims" and "## Notes", only the headings "### Scope", "### Our Code",
# "### Copies" and "### Outside Facts" and claim lines:
#   - P<n> <the issue's sentence> — FULL | PART: <what is not covered> | NOT: <why>      [OPEN] or [accepted YYYY-MM-DD] for PART and NOT
#   - P<n>.<k> <sentence> [WORD: name, name]                                          [OPEN] or [accepted YYYY-MM-DD] when the word is not done and names no evidence
#   - C<k> (P<n>, …) <file> is a copy of <shipped function or file>. [GUARDED: pinCheck] or [EXECUTED: <agreement file>]
#   - <ID> (P<n>, …) <the thing and its version or address>: <sentence> [EXECUTED: <cases or test>] or [ASSUMED]
# accepted-gaps.md holds one line per accepted item: "- <document> <ID> <YYYY-MM-DD> <the sentence>".
#
# It fails when (the rule numbers of plan 3.7):
#   1. a document is neither converted (it has "## Claims") nor on LEGACY below; a converted document is on LEGACY; LEGACY names a
#      missing document; scripts/ci/fs-claims-legacy.txt names a document LEGACY does not. A name leaves LEGACY and never joins it.
#   2. a converted document has a line between "## Claims" and "## Notes" that is not a heading or a claim line, a repeated ID, a
#      sentence over 200 characters, no word, two words, a word outside the ladder, EXECUTED outside Copies and Outside Facts, or
#      ASSUMED outside Outside Facts;
#   3. a name does not exist: PROVED names a function under #[kani::proof] in islands/src/ or a theorem in islands/lean/; COMPILED,
#      TESTED and GUARDED name a whole word in the source, test or scripts/ci trees (Markdown and docs/ are not searched), or a
#      name ending in .sh that is an existing script under scripts/;
#      EXECUTED names a script under scripts/ that scripts/ci/run-step.sh or a file of .github/workflows runs (#2618), a test (a class
#      or function declared at the start of a line of a Kotlin or Java
#      file under src/test or src/androidTest, or a Rust #[test] function; a mention in a comment or a string is not one), or
#      the start of a case name in a *-cases.tsv under src/test/resources, up to the end of a part of that name;
#      a Rust #[test] function is TESTED or EXECUTED evidence only while scripts/ci/run-step.sh or a file of .github/workflows has
#      `cargo test` on a line that is not a comment: no CI step runs it otherwise (PR #2644);
#   4. a PROVED line names a theorem of a Lean file that calls pinCheck, and the document has no copy line for that file;
#   5. a line that is not done and names no evidence (ARGUED, ASSUMED, or a scope line with PART or NOT) has neither [OPEN] nor
#      [accepted DATE]; a not-done line that names its evidence needs no tag, since its word states what that evidence checks
#      (Decision 2026-12-10); an [accepted DATE] has no line with that document, ID and date in accepted-gaps.md; a done line
#      carries either tag;
#   6. the README status of a converted document is not the text this script makes from its list: per property the lowest word of
#      all its lines, accepted ones included (R1), then the counts of open lines, accepted lines and outside facts;
#   7. the README status of a legacy document is not exactly the LEGACY_ROW text below;
#   8. a legacy document has more lines with a universal word (never, always, every, no, only, whole words outside code spans)
#      than its number in fs-claims-legacy.txt; with fewer, it prints the new number and fails until the file is lowered;
#   9. a converted document fs-<n>-*.md has no issue text docs/formal-verification/issues/<n>.md, a claim ID of it is cited in no
#      sentence of that text, or the text cites an ID the document does not have. A citation is a list of IDs in parentheses, as
#      " (P1.1, P1.2, O3)" at the end of a rule or a Limits bullet.
#
# Names are looked up in the source, test and scripts/ci trees without their comments: a name that only a comment mentions is not
#   evidence (#2617).
# Usage: scripts/ci/check-fs-claims.sh [--write | --closable <document>] [root]
#   --write                  rewrites the README status of every FS document, then checks
#   --closable <document>    exits 0 only when the checks pass, the document is converted and it has no [OPEN] line
set -euo pipefail

default_root=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)

python3 -I - "$default_root" "$@" <<'PY'
import os
import re
import sys

# The documents not yet in the claims format. A name leaves this list when its document is converted and never joins it.
LEGACY = ()
LEGACY_ROW = "LEGACY: not yet in the claims format. Its status words do not follow the evidence ladder."
LADDER = ("COMPILED", "PROVED", "EXECUTED", "TESTED", "GUARDED", "ARGUED", "ASSUMED")
DONE = {"COMPILED", "PROVED", "EXECUTED"}
UNNAMED = {"ARGUED", "ASSUMED"}
ALLOWED = {
    "Our Code": {"COMPILED", "PROVED", "TESTED", "GUARDED", "ARGUED"},
    "Copies": {"GUARDED", "EXECUTED"},
    "Outside Facts": {"EXECUTED", "ASSUMED"},
}
HEADINGS = ("Scope", "Our Code", "Copies", "Outside Facts")
MAX_SENTENCE = 200
FV = "docs/formal-verification"
LEGACY_FILE = "scripts/ci/fs-claims-legacy.txt"
GAPS = FV + "/accepted-gaps.md"
README = FV + "/README.md"
ISSUES = FV + "/issues"
SELF = {"scripts/ci/check-fs-claims.sh", LEGACY_FILE, "scripts/ci/selftest-guards.sh"}  # the self-test names made-up words on purpose
SKIP_DIRS = {".git", ".gradle", ".lake", ".idea", ".claude", "build", "target", "node_modules"}
TEXT = (".kt", ".kts", ".java", ".rs", ".lean", ".sh", ".py", ".tsv", ".toml", ".yml", ".yaml", ".gradle")
UNIVERSAL = re.compile(r"\b(?:never|always|every|no|only)\b", re.I)
CODE_SPAN = re.compile(r"(`+).+?\1")
TAIL_TAGS = re.compile(r"(?:\s*\[[^\[\]]*\])+\s*$")
DATE = r"\d{4}-\d{2}-\d{2}"
PROPS = r"\((P\d+(?:,\s*P\d+)*)\)"
CITED_ID = r"[A-Z]+\d+(?:\.\d+)?[a-z]?"
CITATION = re.compile(r"\((" + CITED_ID + r"(?:,\s*" + CITED_ID + r")*)\)")
SCOPE_LINE = re.compile(r"(P\d+) (.+?) — (FULL\b.*|PART: .+|NOT: .+)")
CODE_LINE = re.compile(r"(P(\d+)\.\d+[a-z]?) (.+)")
COPY_LINE = re.compile(r"(C\d+[a-z]?) " + PROPS + r" (`?([^\s`]+)`?.*)")
FACT_LINE = re.compile(r"([A-Z]+\d+[a-z]?) " + PROPS + r" (.+)")
KANI = re.compile(r"#\[kani::proof\]\s*(?:#\[[^\n]*\]\s*|//[^\n]*\n\s*)*(?:pub(?:\([^)]*\))?\s+)?fn\s+(\w+)")
THEOREM = re.compile(r"^[ \t]*(?:@\[[^\]\n]*\][ \t]*)?(?:(?:private|protected|nonrec)[ \t]+)*theorem[ \t]+([^\s:({\[⦃]+)", re.M)
LEAN_COMMENT = re.compile(r"/-.*?-/|--[^\n]*", re.S)
HASH_COMMENT = re.compile(r"(?:^|(?<=\s))#[^\n]*", re.M)
C_COMMENT = re.compile(r"/\*.*?\*/|//[^\n]*", re.S)
TEST_DIRS = ("/src/test/", "/src/androidTest/")
TEST_DECLARED = re.compile(
    r"^[ \t]*(?:(?:@[\w.]+(?:\([^)\n]*\))?|public|private|internal|protected|open|abstract|final|sealed|data|inner|suspend|override)[ \t]+)*"
    r"(?:class|object|interface|fun)[ \t]+(?:<[^>\n]*>[ \t]*)?(`[^`\n]+`|\w+)", re.M)
RUST_TEST = re.compile(r"#\[(?:\w+::)?test\]\s*(?:#\[[^\n]*\]\s*|//[^\n]*\n\s*)*(?:pub(?:\([^)]*\))?\s+)?(?:async\s+)?fn\s+(\w+)")

args = sys.argv[2:]
mode, target, root = "check", None, sys.argv[1]
while args:
    arg = args.pop(0)
    if arg == "--write":
        mode = "write"
    elif arg == "--closable" and args:
        mode, target = "closable", os.path.basename(args.pop(0))
    elif arg.startswith("-"):
        print("check-fs-claims: error: usage: check-fs-claims.sh [--write | --closable <document>] [root]", file=sys.stderr)
        sys.exit(2)
    else:
        root = arg

errors = []


def err(rule, where, message):
    errors.append(f"{where}: {message} (rule {rule})")


def read(relative):
    with open(os.path.join(root, relative), encoding="utf-8") as source:
        return source.read()


def exists(relative):
    return os.path.isfile(os.path.join(root, relative))


class Claim:
    def __init__(self, doc, where, section, ident, props, sentence, word, names, state, date, status=None, copy_of=None):
        self.doc, self.where, self.section, self.ident, self.props = doc, where, section, ident, props
        self.sentence, self.word, self.names, self.state, self.date = sentence, word, names, state, date
        self.status, self.copy_of = status, copy_of


def parse_line(doc, where, section, body):
    tail = TAIL_TAGS.search(body)
    tags = [tag.strip() for tag in re.findall(r"\[([^\[\]]*)\]", tail.group())] if tail else []
    head = body[: tail.start()] if tail else body
    states, words = [], []
    for tag in tags:
        accepted = re.fullmatch(r"accepted (" + DATE + ")", tag)
        if tag == "OPEN" or accepted:
            states.append(("accepted", accepted.group(1)) if accepted else ("OPEN", None))
        else:
            words.append(tag)
    status = copy_of = word = None
    names = []
    if section == "Scope":
        match = SCOPE_LINE.fullmatch(head)
        if not match:
            err(2, where, "a scope line is not 'P<n> <sentence> — FULL | PART: <what> | NOT: <why>'")
            return None
        ident, sentence, status = match.group(1), match.group(2), match.group(3)
        props = [ident]
        if words:
            err(2, where, f"a scope line carries a word ([{words[0]}]); it is FULL, PART or NOT")
    else:
        if section == "Our Code":
            match = CODE_LINE.fullmatch(head)
            shape = "P<n>.<k> <sentence> [WORD: names]"
        elif section == "Copies":
            match = COPY_LINE.fullmatch(head)
            shape = "C<k> (P<n>, …) <file> is a copy of <shipped code>. [WORD: names]"
        else:
            match = FACT_LINE.fullmatch(head)
            shape = "<ID> (P<n>, …) <the thing>: <sentence> [WORD: names]"
        if not match:
            err(2, where, f"a line under '### {section}' is not '{shape}'")
            return None
        ident = match.group(1)
        if section == "Our Code":
            props, sentence = ["P" + match.group(2)], match.group(3)
        else:
            props = [p.strip() for p in match.group(2).split(",")]
            sentence = match.group(3)
            if section == "Copies":
                copy_of = os.path.basename(match.group(4))
        if not words:
            err(2, where, "the line has no word of the ladder")
        elif len(words) > 1:
            err(2, where, f"the line has two words ({', '.join('[' + w + ']' for w in words)}); a claim has exactly one")
        else:
            parsed = re.fullmatch(r"([A-Z]+)(?::\s*(.*))?", words[0])
            if not parsed or parsed.group(1) not in LADDER:
                err(2, where, f"[{words[0]}] is not a word of the ladder ({', '.join(LADDER)})")
            else:
                word = parsed.group(1)
                names = [n.strip().strip("`") for n in (parsed.group(2) or "").split(",") if n.strip()]
                if word not in ALLOWED[section]:
                    err(2, where, f"{word} is not allowed under '### {section}' (a copy is GUARDED or EXECUTED, an outside fact EXECUTED or ASSUMED)")
    if len(sentence.strip()) > MAX_SENTENCE:
        err(2, where, f"the sentence has {len(sentence.strip())} characters, more than {MAX_SENTENCE}")
    state, date = (states[0] if states else (None, None))
    if len(states) > 1:
        err(5, where, "the line carries more than one of [OPEN] and [accepted DATE]")
    return Claim(doc, where, section, ident, props, sentence.strip(), word, names, state, date, status, copy_of)


def parse_claims(doc, text):
    lines = text.split("\n")
    start = next(i for i, line in enumerate(lines) if re.fullmatch(r"## Claims[ \t]*", line))
    end = next((i for i in range(start + 1, len(lines)) if re.fullmatch(r"## Notes[ \t]*", lines[i])), None)
    if end is None:
        err(2, doc, "has '## Claims' but no '## Notes' after it")
        end = len(lines)
    claims, seen_headings, ids, section = [], set(), {}, None
    for index in range(start + 1, end):
        line, where = lines[index].rstrip(), f"{doc}:{index + 1}"
        if not line.strip():
            continue
        heading = re.fullmatch(r"### (.+)", line)
        if heading and heading.group(1) in HEADINGS:
            if heading.group(1) in seen_headings:
                err(2, where, f"'### {heading.group(1)}' appears twice")
            seen_headings.add(heading.group(1))
            section = heading.group(1)
            continue
        if not line.startswith("- ") or section is None:
            err(2, where, "between '## Claims' and '## Notes' a line is neither one of the four headings nor a claim line")
            continue
        claim = parse_line(doc, where, section, line[2:].strip())
        if claim is None:
            continue
        if claim.ident in ids:
            err(2, where, f"the ID {claim.ident} repeats (first at line {ids[claim.ident]})")
        else:
            ids[claim.ident] = index + 1
        claims.append(claim)
    return claims


def universal_lines(text):
    return sum(1 for line in text.split("\n") if UNIVERSAL.search(CODE_SPAN.sub(" ", line)))


_index = None


def strip_comments(name, text):
    # The text of a file without its comments: # lines (shell, Python, YAML, TOML), // and /* */ (Kotlin, Java, Rust, Gradle),
    # -- and /- -/ (Lean). A '#' counts only after a space, so $# and ${#x} stay.
    if name.endswith((".sh", ".py", ".yml", ".yaml", ".toml")):
        return HASH_COMMENT.sub(" ", text)
    if name.endswith((".kt", ".kts", ".java", ".rs", ".gradle")):
        return C_COMMENT.sub(" ", text)
    if name.endswith(".lean"):
        return LEAN_COMMENT.sub(" ", text)
    return text


def index():
    # The names the evidence can point at: Kani harnesses, Lean theorems (with the Lean files that call pinCheck), the words of
    # the source, test and scripts/ci trees outside their comments, the declared tests, and the case names of the *-cases.tsv files under src/test/resources.
    global _index
    if _index is not None:
        return _index
    harnesses, theorems, pinned, words, texts, cases, tests, rust_tests = set(), {}, set(), set(), [], [], set(), set()
    for directory, subdirs, files in os.walk(root):
        relative_dir = os.path.relpath(directory, root).replace(os.sep, "/")
        subdirs[:] = [d for d in subdirs if d not in SKIP_DIRS and not (relative_dir == "." and d == "docs")]
        for name in files:
            relative = (name if relative_dir == "." else relative_dir + "/" + name)
            if not name.endswith(TEXT) or relative in SELF:
                continue
            try:
                text = read(relative)
            except (UnicodeDecodeError, OSError):
                continue
            indexed = strip_comments(name, text)
            texts.append(indexed)
            words.update(re.findall(r"\w+", indexed))
            if relative.startswith("islands/src/") and name.endswith(".rs"):
                harnesses.update(KANI.findall(indexed))
            if relative.startswith("islands/lean/") and name.endswith(".lean"):
                code = LEAN_COMMENT.sub(" ", text)
                for theorem in THEOREM.findall(code):
                    theorems.setdefault(theorem, set()).add(name)
                if len(re.findall(r"\bpinCheck\b", code)) > len(re.findall(r"\bdef\s+pinCheck\b", code)):
                    pinned.add(name)
            if name.endswith((".kt", ".java")) and any(d in "/" + relative for d in TEST_DIRS):
                tests.update(found.strip("`") for found in TEST_DECLARED.findall(indexed))
            if name.endswith(".rs"):
                rust_tests.update(RUST_TEST.findall(indexed))
            if name.endswith("-cases.tsv") and "/src/test/resources/" in "/" + relative:
                cases.extend(line.split("\t")[0] for line in text.split("\n") if line.strip() and not line.startswith("#"))
    _index = (harnesses, theorems, pinned, words, texts, cases, tests, rust_tests)
    return _index


def is_word(name):
    _, _, _, words, texts, _, _, _ = index()
    if re.fullmatch(r"\w+", name):
        return name in words
    pattern = re.compile(r"(?<!\w)" + re.escape(name) + r"(?!\w)")
    return any(pattern.search(text) for text in texts)


def is_script(name):
    # A name ending in .sh is the script itself when the file exists under scripts/: a path, or a file name somewhere under it (#2617).
    if not name.endswith(".sh"):
        return False
    if "/" in name:
        return name.startswith("scripts/") and exists(name)
    return any(name in files for _, _, files in os.walk(os.path.join(root, "scripts")))


def runs_in_gate(name):
    """Whether scripts/ci/run-step.sh or a file of .github/workflows runs the script: its path on a line that is not a comment, or
    the check-<guard>.sh that run-step.sh builds from a guard's name (#2618)."""
    run_step = read("scripts/ci/run-step.sh") if exists("scripts/ci/run-step.sh") else ""
    workflows = os.path.join(root, ".github", "workflows")
    texts = [run_step]
    if os.path.isdir(workflows):
        texts += [read(".github/workflows/" + leaf) for leaf in sorted(os.listdir(workflows)) if leaf.endswith((".yml", ".yaml"))]
    if any(re.search(r"^[^#\n]*" + re.escape(name) + r"(?![\w./-])", text, re.M) for text in texts):
        return True
    guard = re.fullmatch(r"scripts/ci/check-([\w-]+)\.sh", name)
    return bool(guard) and re.search(r"(?<![\w-])" + re.escape(guard.group(1)) + r"(?![\w-])", run_step) is not None


def runs_cargo_test():
    """Whether scripts/ci/run-step.sh or a file of .github/workflows has `cargo test` on a line that is not a comment. No CI step runs
    a Rust #[test] function without it, so such a function is then no TESTED or EXECUTED evidence."""
    texts = [read("scripts/ci/run-step.sh")] if exists("scripts/ci/run-step.sh") else []
    workflows = os.path.join(root, ".github", "workflows")
    if os.path.isdir(workflows):
        texts += [read(".github/workflows/" + leaf) for leaf in sorted(os.listdir(workflows)) if leaf.endswith((".yml", ".yaml"))]
    return any(re.search(r"^[^#\n]*\bcargo\s+test\b", text, re.M) for text in texts)


def check_names(claim):
    if claim.word is None or claim.word in UNNAMED:
        return
    if not claim.names:
        err(3, claim.where, f"[{claim.word}] names no evidence")
    harnesses, theorems, _, _, _, cases, tests, rust_tests = index()
    cargo_test = runs_cargo_test()
    for name in claim.names:
        if claim.word == "PROVED":
            if name not in harnesses and name not in theorems:
                err(3, claim.where, f"PROVED names {name}, which is neither a #[kani::proof] function in islands/src/ nor a theorem in islands/lean/")
        elif claim.word == "EXECUTED":
            kept_script = name.startswith("scripts/") and exists(name) and runs_in_gate(name)
            # A case name is named whole or by its start up to the end of a part ("m1-" or "ur-sweep", not "m" or "ur-sw").
            kept_case = any(c == name or (c.startswith(name) and not (name[-1].isalnum() and c[len(name)].isalnum())) for c in cases)
            if not (kept_script or name in tests or (name in rust_tests and cargo_test) or kept_case):
                err(3, claim.where, f"EXECUTED names {name}, which is not a test, a script under scripts/ that run-step.sh or .github/workflows runs, or the start of a case name in a *-cases.tsv under src/test/resources")
        elif claim.word == "TESTED" and name in rust_tests and name not in tests and not cargo_test:
            err(3, claim.where, f"TESTED names {name}, a Rust #[test] function, and no step of scripts/ci/run-step.sh or .github/workflows runs cargo test; name a test that CI runs")
        elif not (is_script(name) or is_word(name)):
            err(3, claim.where, f"{claim.word} names {name}, which is not a whole word in the source, test or scripts/ci trees")


def row_text(claims):
    props = sorted({p for c in claims for p in c.props}, key=lambda p: int(p[1:]))
    parts = []
    for prop in props:
        serving = [c.word for c in claims if prop in c.props and c.section != "Scope" and c.word]
        parts.append(f"{prop} {max(serving, key=LADDER.index) if serving else 'none'}")
    opened = sum(1 for c in claims if c.state == "OPEN")
    accepted = sum(1 for c in claims if c.state == "accepted")
    facts = sum(1 for c in claims if c.section == "Outside Facts")
    head = "; ".join(parts) + ". " if parts else ""
    return f"{head}Open lines: {opened}. Accepted lines: {accepted}. Outside facts: {facts}."


# --- The documents and the legacy list.
docs = sorted(n for n in os.listdir(os.path.join(root, FV)) if re.fullmatch(r"fs-.*\.md", n))
for name in LEGACY:
    if name not in docs:
        err(1, name, "is on the legacy list but does not exist; remove it from LEGACY and " + LEGACY_FILE)
counts = {}
if not exists(LEGACY_FILE):
    err(8, LEGACY_FILE, "is missing")
else:
    for number, line in enumerate(read(LEGACY_FILE).split("\n"), 1):
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        entry = re.fullmatch(r"(\S+)\s+(\d+)", line)
        if not entry:
            err(8, f"{LEGACY_FILE}:{number}", "a line is not '<document> <count>'")
        elif entry.group(1) not in LEGACY:
            err(1, f"{LEGACY_FILE}:{number}", f"{entry.group(1)} is not on the legacy list of check-fs-claims.sh; a name never joins it")
        elif entry.group(1) in counts:
            err(8, f"{LEGACY_FILE}:{number}", f"{entry.group(1)} is listed twice")
        else:
            counts[entry.group(1)] = int(entry.group(2))
gaps = set()
if not exists(GAPS):
    err(5, GAPS, "is missing")
else:
    for line in read(GAPS).split("\n"):
        gap = re.match(r"-\s+`?(fs-[^\s`]+\.md)`?\s+(\S+)\s+(" + DATE + r")\b", line)
        if gap:
            gaps.add(gap.groups())

converted = {}
for name in docs:
    text = read(f"{FV}/{name}")
    if re.search(r"^## Claims[ \t]*$", text, re.M):
        if name in LEGACY:
            err(1, name, "is converted (it has '## Claims') and still on the legacy list; remove it from LEGACY and " + LEGACY_FILE)
        converted[name] = parse_claims(name, text)
    elif name in LEGACY:
        found = universal_lines(text)
        if name not in counts:
            err(8, name, f"has no number in {LEGACY_FILE}; it has {found} lines with a universal word")
        elif found > counts[name]:
            err(8, name, f"has {found} lines with a universal word (never, always, every, no, only), more than the {counts[name]} in {LEGACY_FILE}; a legacy document cannot gain one")
        elif found < counts[name]:
            err(8, name, f"has {found} lines with a universal word, fewer than the {counts[name]} in {LEGACY_FILE}; lower its number to {found}")
    else:
        err(1, name, "is neither converted (no '## Claims') nor on the legacy list; a new FS document is born converted")

for name, claims in converted.items():
    copies = {c.copy_of for c in claims if c.section == "Copies"}
    _, theorems, pinned, _, _, _, _, _ = index()
    for claim in claims:
        check_names(claim)
        if claim.word == "PROVED":
            for theorem in claim.names:
                for lean in sorted(theorems.get(theorem, set()) & pinned):
                    if lean not in copies:
                        err(4, claim.where, f"PROVED names {theorem} of {lean}, which calls pinCheck, and {name} has no copy line for {lean}")
        not_done = claim.status.startswith(("PART", "NOT")) if claim.section == "Scope" else claim.word not in DONE
        if claim.section != "Scope" and claim.word is None:
            continue
        if not_done and claim.state is None and (claim.section == "Scope" or not claim.names):
            err(5, claim.where, f"{claim.ident} is not done and has neither [OPEN] nor [accepted DATE]")
        if claim.section != "Scope" and not not_done and claim.state is not None:
            err(5, claim.where, f"{claim.ident} is done ({claim.word}) and carries [{'OPEN' if claim.state == 'OPEN' else 'accepted ' + claim.date}]")
        if claim.state == "accepted" and (name, claim.ident, claim.date) not in gaps:
            err(5, claim.where, f"{claim.ident} is [accepted {claim.date}] and {GAPS} has no line '- {name} {claim.ident} {claim.date} …'")

# --- Rule 9: the issue text of each converted document cites every claim ID of its list, and no other ID.
for name, claims in converted.items():
    number = re.match(r"fs-(\d+)-", name)
    issue = f"{ISSUES}/{number.group(1)}.md" if number else None
    if issue is None or not exists(issue):
        err(9, name, f"has no issue text {issue or ISSUES + '/<number>.md'}; each of its claim IDs is cited there")
        continue
    cited = {}
    for line_number, line in enumerate(read(issue).split("\n"), 1):
        for group in CITATION.findall(line):
            for ident in re.split(r",\s*", group):
                cited.setdefault(ident, line_number)
    for claim in claims:
        if claim.ident not in cited:
            err(9, claim.where, f"{claim.ident} is cited in no sentence of {issue}; append ' ({claim.ident})' to the sentence it covers")
    known = {claim.ident for claim in claims}
    for ident, line_number in sorted(cited.items(), key=lambda item: item[1]):
        if ident not in known:
            err(9, f"{issue}:{line_number}", f"cites {ident}, which is not a claim ID of {name}")

# --- The README status rows.
wanted = {name: (row_text(converted[name]) if name in converted else LEGACY_ROW) for name in docs}
readme = read(README).split("\n")
rows = {}
for number, line in enumerate(readme):
    link = re.match(r"\|.*\]\((fs-[^)\s]+\.md)\)", line)
    if link and line.rstrip().endswith("|"):
        rows.setdefault(link.group(1), []).append(number)
if mode == "write":
    for name, numbers in rows.items():
        if name in wanted:
            for number in numbers:
                cells = readme[number].rstrip().rstrip("|").split("|")
                readme[number] = "|".join(cells[:-1]) + f"| {wanted[name]} |"
    with open(os.path.join(root, README), "w", encoding="utf-8") as out:
        out.write("\n".join(readme))
    print(f"check-fs-claims: wrote the status of {sum(len(v) for n, v in rows.items() if n in wanted)} README row(s)")
for name in docs:
    rule = 7 if name in LEGACY and name not in converted else 6
    numbers = rows.get(name, [])
    if len(numbers) != 1:
        err(rule, README, f"has {len(numbers)} rows for {name}; it needs exactly one")
        continue
    status = readme[numbers[0]].rstrip().rstrip("|").split("|")[-1].strip()
    if status != wanted[name]:
        if rule == 6:
            err(6, f"{README}:{numbers[0] + 1}", f"the status of {name} is not the text made from its claims list (run check-fs-claims.sh --write): '{wanted[name]}'")
        else:
            err(7, f"{README}:{numbers[0] + 1}", f"the status of legacy {name} is not exactly '{LEGACY_ROW}'")

for error in errors:
    print(f"check-fs-claims: error: {error}", file=sys.stderr)
if mode == "closable":
    if target not in converted:
        print(f"check-fs-claims: error: {target} is not converted to the claims format, so it is not closable", file=sys.stderr)
        sys.exit(1)
    opened = [c for c in converted[target] if c.state == "OPEN"]
    for claim in opened:
        print(f"check-fs-claims: error: {claim.where}: {claim.ident} is [OPEN]", file=sys.stderr)
    if errors or opened:
        sys.exit(1)
    print(f"check-fs-claims: {target} has no [OPEN] line and is closable")
    sys.exit(0)
if errors:
    sys.exit(1)
print(f"check-fs-claims: {len(converted)} converted and {len(docs) - len(converted)} legacy FS document(s) follow the claims rules")
PY
