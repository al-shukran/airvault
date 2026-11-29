#!/usr/bin/env bash
# Fails when a function on the unlock path of the vault stretches a password other than through unlockSoftKey (FS-655). The unlock
# path is Vault.checkPasswordLocked and every Vault function it reaches by a call or a "::" reference, stopping at unlockSoftKey, the
# one stretch an unlock may use. A stretch is a name in that path's code: deriveSoftKey, deriveStoredKey, opensSlot, calibrateKdf or
# argon2, qualified or not. The check is by name, inside Vault.kt. Comments are ignored; string literals are read, so a string on the
# path that names one of those words is flagged too. It also fails when the unlock path does not reach unlockSoftKey, which would
# pass without checking any stretch.
#
# Usage: scripts/ci/check-unlock-stretch.sh [Vault.kt]   (the file defaults to the vault of the repository)
set -euo pipefail

root=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
vault=${1:-$root/shared/src/main/java/app/lensly/core/vault/Vault.kt}

python3 -I - "$vault" <<'PY'
import re
import sys

path = sys.argv[1]
ENTRY = "checkPasswordLocked"
STRETCH = "unlockSoftKey"
FORBIDDEN = ("deriveSoftKey", "deriveStoredKey", "opensSlot", "calibrateKdf", "argon2")
COMMENT = re.compile(r'//[^\n]*|/\*.*?\*/|"""(?:.|\n)*?"""|"(?:\\.|[^"\\\n])*"|\'(?:\\.|[^\\\'\n])\'', re.S)
DECLARATION = re.compile(r"^    (?:(?:private|internal|public|protected|override|suspend|inline|tailrec)\s+)*fun\s+(?:<[^>]*>\s*)?([A-Za-z_]\w*)\s*\(")
# A member starts at four spaces and a character that is neither a space nor a closing bracket, or at column 0. The lines of a
# multi-line signature ("    ): T {") and of a body ("        ..." and "    }") belong to the function that started above them.
MEMBER = re.compile(r"^(?:    (?![ )}])|[^ ])")
# A call is a name followed by "(" that is not qualified by ".", and a reference is "::" followed by a name.
CALL = re.compile(r"(?<![\w.])([A-Za-z_]\w*)\s*\(|::\s*([A-Za-z_]\w*)")


def strip_comments(text):
    return COMMENT.sub(lambda m: re.sub(r"[^\n]", " ", m.group()) if m.group().startswith(("//", "/*")) else m.group(), text)


with open(path, encoding="utf-8") as source:
    lines = strip_comments(source.read()).split("\n")

# Each member function name maps to its declarations: (line number, the lines from the declaration to the next member).
bodies = {}
for index, line in enumerate(lines):
    declared = DECLARATION.match(line)
    if declared:
        end = index + 1
        while end < len(lines) and not MEMBER.match(lines[end]):
            end += 1
        bodies.setdefault(declared.group(1), []).append((index + 1, lines[index:end]))

errors = []
for name in (ENTRY, STRETCH):
    if name not in bodies:
        errors.append(f"check-unlock-stretch: error: {path}: {name} is not declared, so the unlock path cannot be checked (FS-655)")
if errors:
    print("\n".join(errors), file=sys.stderr)
    sys.exit(1)

# The functions the unlock path reaches. STRETCH is reached but not entered: its own stretch is the one an unlock may make.
reached = {ENTRY}
pending = [ENTRY]
while pending:
    name = pending.pop()
    if name == STRETCH:
        continue
    for _, body in bodies[name]:
        for call in CALL.finditer("\n".join(body)):
            callee = call.group(1) or call.group(2)
            if callee in bodies and callee not in reached:
                reached.add(callee)
                pending.append(callee)

if STRETCH not in reached:
    errors.append(f"check-unlock-stretch: error: {path}: {ENTRY} does not reach {STRETCH}, so no unlock stretch is checked (FS-655)")

for name in sorted(reached - {STRETCH}):
    for start, body in bodies[name]:
        for offset, line in enumerate(body):
            for word in FORBIDDEN:
                if re.search(r"\b" + word + r"\b", line):
                    errors.append(f"check-unlock-stretch: error: {path}:{start + offset}: {name} is on the unlock path and names {word}. "
                                  f"The unlock path may stretch only through {STRETCH}(token, ...) (FS-655)")

if errors:
    print("\n".join(errors), file=sys.stderr)
    sys.exit(1)
print(f"check-unlock-stretch: the {len(reached - {STRETCH})} function(s) on the unlock path stretch only through {STRETCH} ({path})")
PY
