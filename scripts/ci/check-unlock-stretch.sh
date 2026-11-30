#!/usr/bin/env bash
# Checks the password-stretch rules of the vault (FS-655) by reading the tokens of Vault.kt, not by compiling it:
#   (a) a name that reaches a password stretch (RAW in the script) is named only inside a Vault function on the allowed list, each with a
#       reason; unlockSoftKey may name only deriveSoftKey;
#   (b) every unlockSoftKey takes FailureChecked or FailureCheck.Refused first, so only the check can start a stretch;
#   (c) FailureChecked is made by one factory, FailureChecked.of, which only checkFailureStateLocked calls;
#   (d) the functions reached from checkPasswordLocked stop at unlockSoftKey and reach no non-unlock function on the allowed list;
#   (e) every Vault function that takes a password opens no session (openSessionLocked) before it reaches checkPasswordLocked. Only a
#       function on the allowed list or the non-unlock list is excused from reaching the check, with a reason; it is never excused from
#       this order. A function that opens a session from a vault key with no password (unlockWithVaultKey) takes no password, so (e)
#       does not check it.
# Declarations are found from their keywords at any indentation, annotated or not, and bodies are read by their braces. Comments and
# plain string text are ignored; the code inside a string template (${...}) is read. The guard reads names. It does not type-check, and
# it cannot see a stretch under a name it does not list, or one that another file defines. The type token is the primary guarantee.
#
# Usage: scripts/ci/check-unlock-stretch.sh [Vault.kt]   (the file defaults to the vault of the repository)
set -euo pipefail

root=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
vault=${1:-$root/shared/src/main/java/app/lensly/core/vault/Vault.kt}

python3 -I - "$vault" <<'PY'
import bisect
import re
import sys

path = sys.argv[1]
source = open(path, encoding="utf-8").read()
errors = []

# The names that reach a password stretch: the primitives, the KDF classes, and the reflection that could call one. A use of one of
# them must sit inside a function on the allowed list.
RAW = re.compile(
    r"(?:deriveSoftKey|deriveStoredKey|opensSlot|calibrateKdf|KdfCalibration|argon2\w*|bouncycastle\w*|pbkdf2\w*|scrypt\w*|bcrypt\w*"
    r"|SecretKeyFactory|PBEKeySpec|getDeclaredMethod|getDeclaredField|isAccessible)$",
    re.IGNORECASE,
)
# The Vault declarations that may name a RAW stretch, each with its reason. Each is declared at most once inside Vault. Listing one says
# a stretch is allowed, not that a session may open before the check (rule e still applies).
# unlockSoftKey is allowed as well, but only with FailureChecked or FailureCheck.Refused as its first parameter (rule b).
ALLOWED = {
    "deriveSoftKey": "the primitive: Argon2, then the Keystore slot MAC, then HKDF",
    "deriveStoredKey": "the stretch of a new or changed password (creation, rekey, duress), never an unlock",
    "opensSlot": "checks whether a new password would open the other slot (rekey, duress), never an unlock",
    "calibrateKdf": "creation calibration on a fixed probe input, never an unlock",
    "createLocked": "vault creation: stretches the new password and calibrates the KDF",
    "rekeyLocked": "password change after unlock",
    "setDuressLocked": "duress password set after unlock",
    "argon2": "the injected KDF; its constructor default is Argon2Kdf::derive",
}
# The Vault functions that take a password and are not unlocks, each with its reason. Rule (e) does not require them to reach the check,
# but a session one of them opens is still checked: it may open only after checkPasswordLocked is reached.
NON_UNLOCK = {
    "create": "vault creation: a new password, with no session to open",
    "rekey": "password change after unlock: it takes the open session, so it opens nothing",
    "setDuress": "duress password set after unlock: it takes the open session, so it opens nothing",
}
PASSWORD = re.compile(r"pass|^pin$", re.IGNORECASE)
ENTRY = "checkPasswordLocked"
OPENS = "openSessionLocked"
STRETCH = "unlockSoftKey"
CHECK = "checkFailureStateLocked"
TOKEN = "FailureChecked"
FACTORY = "of"
TOKENS = re.compile(
    r'(?P<ws>\s+)|(?P<line>//[^\n]*)|(?P<block>/\*.*?\*/)|(?P<raw>""".*?""")|(?P<str>"(?:\\.|[^"\\\n])*")'
    + r"|(?P<char>'(?:\\.|[^\\'\n])+')|(?P<id>[A-Za-z_]\w*)|(?P<num>\d\w*)|(?P<op>::|->|\S)",
    re.S,
)
TEMPLATE = re.compile(r"\$\{([^}]*)\}|\$([A-Za-z_]\w*)")
DECLARES = ("fun", "class", "object", "interface", "init")
TYPES = ("class", "object", "interface")
VALUES = ("val", "var")
STOPS = DECLARES + VALUES + ("constructor",)

kinds, texts, positions, occurrences = [], [], [], []
for found in TOKENS.finditer(source):
    kind = found.lastgroup
    if kind in ("ws", "line", "block"):
        continue
    index, text = len(texts), found.group()
    if kind in ("str", "raw"):
        # A template reads code: every name in ${...} or $name is an occurrence at the string's place.
        for template in TEMPLATE.finditer(text):
            code = template.group(1) if template.group(1) is not None else template.group(2)
            occurrences.extend((index, name) for name in re.findall(r"[A-Za-z_]\w*", code))
        kind = "str"
    elif kind == "id":
        occurrences.append((index, text))
    kinds.append(kind)
    texts.append(text)
    positions.append(found.start())
count = len(texts)


def line_of(index):
    return source.count("\n", 0, positions[index]) + 1


def problem(message):
    errors.append(f"check-unlock-stretch: error: {path}: {message}")


def is_op(index, *words):
    return kinds[index] == "op" and texts[index] in words


def keyword(index, words):
    # An identifier that is a keyword here, not a qualified name such as Foo::class or value.val.
    return kinds[index] == "id" and texts[index] in words and not (index > 0 and is_op(index - 1, "::", "."))


# Braces are paired, so a body is the text between its opening and closing brace.
match, opened = {}, []
for i in range(count):
    if is_op(i, "{"):
        opened.append(i)
    elif is_op(i, "}"):
        if not opened:
            problem(f"line {line_of(i)}: a closing brace has no opening brace")
            break
        match[opened[-1]] = i
        match[i] = opened.pop()
for i in opened:
    problem(f"line {line_of(i)}: this opening brace is never closed")
if errors:
    print("\n".join(errors), file=sys.stderr)
    sys.exit(1)


def sibling_stop(start):
    # The token that ends a declaration without a block: the next declaration in its block, or the bracket closing that block.
    depth_brace = depth_paren = 0
    for i in range(start + 1, count):
        if kinds[i] == "op":
            if is_op(i, "{"):
                depth_brace += 1
            elif is_op(i, "}"):
                if depth_brace == 0:
                    return i
                depth_brace -= 1
            elif is_op(i, "("):
                depth_paren += 1
            elif is_op(i, ")"):
                if depth_paren == 0:
                    return i
                depth_paren -= 1
        elif depth_brace == 0 and depth_paren == 0 and keyword(i, STOPS):
            return i
    return count


def body_of(start):
    # ("block", index of its opening brace), or ("end", index where the declaration ends) when it has no block or expression body.
    depth_paren = 0
    for i in range(start + 1, count):
        if kinds[i] == "op":
            if is_op(i, "("):
                depth_paren += 1
            elif is_op(i, ")"):
                if depth_paren == 0:
                    return "end", i
                depth_paren -= 1
            elif depth_paren == 0 and is_op(i, "{"):
                return "block", i
            elif depth_paren == 0 and is_op(i, "="):
                return "end", sibling_stop(start)
            elif depth_paren == 0 and is_op(i, "}"):
                return "end", i
        elif depth_paren == 0 and keyword(i, DECLARES + VALUES):
            return "end", i
    return "end", count


def name_of(start):
    word = texts[start]
    if word == "init":
        return "init"
    if word == "object":
        if start > 0 and kinds[start - 1] == "id" and texts[start - 1] == "companion":
            return "Companion"
        if start + 1 < count and is_op(start + 1, ":"):
            return "object"
    j = start + 1
    if j < count and is_op(j, "<"):
        depth = 0
        while j < count:
            if is_op(j, "<"):
                depth += 1
            elif is_op(j, ">"):
                depth -= 1
                if depth == 0:
                    j += 1
                    break
            j += 1
    if j + 2 < count and kinds[j] == "id" and is_op(j + 1, ".") and kinds[j + 2] == "id":
        return texts[j + 2]
    if j < count and kinds[j] == "id":
        return texts[j]
    if j < count and is_op(j, "("):
        return "("
    return "?"


class Unit:
    def __init__(self, name, kind, start, end):
        self.name, self.kind, self.start, self.end = name, kind, start, end


# A declaration with a block is a body of the kind its keyword gives; a brace that opens no declaration is "other".
bodies, brace_kind = {}, {}
for start in range(count):
    if keyword(start, DECLARES):
        bodies[start] = body_of(start)
        mode, where = bodies[start]
        if mode == "block":
            brace_kind[where] = "class" if texts[start] in TYPES else "fun"
enclosing, open_braces = [], []
for i in range(count):
    enclosing.append(brace_kind.get(open_braces[-1], "other") if open_braces else "top")
    if is_op(i, "{"):
        open_braces.append(i)
    elif is_op(i, "}") and open_braces:
        open_braces.pop()

# The units: declarations at any depth, so a nested function or an annotated one counts. A value is a unit only where it is a member,
# a top-level value or a constructor parameter, so a local value does not split the function that holds it.
units = []
for start in range(count):
    if keyword(start, DECLARES):
        mode, where = bodies[start]
        end = match[where] + 1 if mode == "block" else where
        units.append(Unit(name_of(start), "type" if texts[start] in TYPES else "fun", start, end))
    elif keyword(start, VALUES) and enclosing[start] in ("top", "class"):
        units.append(Unit(name_of(start), "prop", start, sibling_stop(start)))
by_name = {}
for unit in units:
    by_name.setdefault(unit.name, []).append(unit)


def innermost(index):
    best = None
    for unit in units:
        if unit.start <= index < unit.end and (best is None or unit.start > best.start):
            best = unit
    return best


def inside(unit, outer):
    return outer.start <= unit.start and unit.end <= outer.end and unit is not outer


def first_parameter_type(unit):
    j = unit.start + 1
    while j < unit.end and not is_op(j, "("):
        j += 1
    if j + 2 >= count or not is_op(j + 2, ":"):
        return "?"
    parts, depth = [], 0
    for i in range(j + 3, count):
        if is_op(i, "(", "<", "["):
            depth += 1
        elif is_op(i, ")", ">", "]"):
            if depth == 0:
                break
            depth -= 1
        elif depth == 0 and is_op(i, ","):
            break
        parts.append(texts[i])
    return "".join(parts)


def takes_password(unit):
    # A parameter named like a password (password, newPassword, duressPassword) and typed CharArray or String.
    j = unit.start + 1
    while j < unit.end and not is_op(j, "("):
        j += 1
    parameters, current, depth = [], [], 0
    for i in range(j + 1, count):
        if is_op(i, "(", "<", "[", "{"):
            depth += 1
        elif is_op(i, ")", ">", "]", "}"):
            if depth == 0:
                break
            depth -= 1
        elif depth == 0 and is_op(i, ","):
            parameters.append(current)
            current = []
            continue
        current.append(i)
    parameters.append(current)
    for parameter in parameters:
        colons = [pos for pos, k in enumerate(parameter) if is_op(k, ":")]
        if colons and colons[0] > 0 and PASSWORD.search(texts[parameter[colons[0] - 1]]) and \
                {texts[k] for k in parameter[colons[0] + 1:] if kinds[k] == "id"} & {"CharArray", "String"}:
            return True
    return False


vaults = [u for u in by_name.get("Vault", []) if u.kind == "type"]
if len(vaults) != 1:
    problem("Vault must be declared exactly once")
if errors:
    print("\n".join(errors), file=sys.stderr)
    sys.exit(1)
vault = vaults[0]

# Rule (a) and the allowed list: each allowed name is declared at most once inside Vault, and each unlockSoftKey must pass rule (b).
allowed = set()
for name in ALLOWED:
    found = [u for u in by_name.get(name, []) if inside(u, vault)]
    if len(found) > 1:
        problem(f"{name} is declared {len(found)} times inside Vault; each name on the allowed list is declared at most once (FS-655)")
    allowed.update(found)

# Rule (b): every unlockSoftKey takes FailureChecked or FailureCheck.Refused first.
stretches = [u for u in by_name.get(STRETCH, []) if inside(u, vault)]
if not stretches:
    problem(f"{STRETCH} is not declared inside Vault, so there is no unlock stretch to check (FS-655)")
for unit in stretches:
    first = first_parameter_type(unit)
    if first in ("FailureChecked", "FailureCheck.Refused"):
        allowed.add(unit)
    else:
        problem(f"line {line_of(unit.start)}: {STRETCH} takes {first} first. Every {STRETCH} must take FailureChecked or "
                f"FailureCheck.Refused first, so only the check can start a stretch (FS-655)")

# Rule (a): a RAW name is named only inside an allowed function. unlockSoftKey's own bodies may name only deriveSoftKey.
for index, name in occurrences:
    if not RAW.match(name):
        continue
    unit = innermost(index)
    if unit is None or unit not in allowed:
        where = "the top level" if unit is None else f"{unit.kind} {unit.name}"
        problem(f"line {line_of(index)}: {name} is named in {where}, which is not an allowed Vault function. Only the functions on the "
                f"allowed list may name a password stretch, and {STRETCH} may name only deriveSoftKey (FS-655)")
    elif unit.name == STRETCH and name != "deriveSoftKey":
        problem(f"line {line_of(index)}: {STRETCH} names {name}. Its bodies may stretch only through deriveSoftKey (FS-655)")

# Rule (c): FailureChecked has a private constructor, and one factory builds it, called only by checkFailureStateLocked.
token_units = [u for u in by_name.get(TOKEN, []) if inside(u, vault) and u.kind == "type"]
if len(token_units) != 1:
    problem(f"{TOKEN} must be declared exactly once inside Vault (FS-655)")
else:
    token_unit = token_units[0]
    private_constructor = token_unit.start + 3 < count and texts[token_unit.start + 2] == "private" and \
        texts[token_unit.start + 3] == "constructor"
    if not private_constructor:
        problem(f"line {line_of(token_unit.start)}: the constructor of {TOKEN} must be private, so that {FACTORY} is the only way to make "
                f"one (FS-655)")
    factories = [u for u in by_name.get(FACTORY, []) if inside(u, token_unit)]
    if len(factories) != 1:
        problem(f"{TOKEN} must declare exactly one {FACTORY} function, and it declares {len(factories)} (FS-655)")
    constructions, factory_calls = [], []
    for i in range(count):
        if kinds[i] != "id" or texts[i] != TOKEN or (i > 0 and texts[i - 1] == "class"):
            continue
        if i + 1 < count and is_op(i + 1, "("):
            constructions.append(i)
        elif i + 3 < count and is_op(i + 1, ".") and texts[i + 2] == FACTORY and is_op(i + 3, "("):
            factory_calls.append(i)
    for index, name in occurrences:
        if name == TOKEN and kinds[index] == "str":
            problem(f"line {line_of(index)}: {TOKEN} is named in a string template. Only {FACTORY} may make one (FS-655)")
    if len(constructions) != 1 or innermost(constructions[0]) not in factories:
        problem(f"{TOKEN}( is called {len(constructions)} time(s) and must be called once, inside {FACTORY} (FS-655)")
    caller = innermost(factory_calls[0]) if len(factory_calls) == 1 else None
    if len(factory_calls) != 1 or caller is None or caller.name != CHECK or not inside(caller, vault):
        problem(f"{TOKEN}.{FACTORY}( must be called exactly once, from {CHECK} (FS-655): found {len(factory_calls)} call(s)")

# Rule (d): the unlock path. Walk the declarations reached from checkPasswordLocked by the names they contain, stopping at unlockSoftKey.
entries = [u for u in by_name.get(ENTRY, []) if inside(u, vault)]
if not entries:
    problem(f"{ENTRY} is not declared inside Vault, so the unlock path cannot be checked (FS-655)")
occurrence_index = [index for index, _ in occurrences]
reached, pending = set(entries), list(entries)
while pending:
    unit = pending.pop()
    if unit in allowed and unit.name == STRETCH:
        continue
    low = bisect.bisect_left(occurrence_index, unit.start)
    high = bisect.bisect_left(occurrence_index, unit.end)
    for _, name in occurrences[low:high]:
        for other in by_name.get(name, []):
            if other not in reached:
                reached.add(other)
                pending.append(other)
for unit in sorted(reached, key=lambda u: u.start):
    if unit in allowed and unit.name in ALLOWED:
        problem(f"line {line_of(unit.start)}: {unit.name} is reached from {ENTRY}. It is a non-unlock stretch, and an unlock may stretch "
                f"only through {STRETCH} (FS-655)")
if not any(unit in allowed and unit.name == STRETCH for unit in reached):
    problem(f"{ENTRY} does not reach {STRETCH}, so no unlock stretch is checked (FS-655)")

# Rule (e): a password is checked before a session opens. The functions that reach checkPasswordLocked are found by the names they
# contain, as rule (d) finds the unlock path. A function that takes a password must not open a session before checkPasswordLocked is
# reached. Only a function on rule (a)'s list, unlockSoftKey (rule b) or NON_UNLOCK is excused from reaching checkPasswordLocked at all.
# checkPasswordLocked is the check itself, so it is not examined here.
for name in NON_UNLOCK:
    if len([u for u in by_name.get(name, []) if inside(u, vault)]) > 1:
        problem(f"{name} is declared more than once inside Vault; each name on the non-unlock list is declared at most once (FS-655)")
vault_funs = [u for u in units if u.kind == "fun" and inside(u, vault)]


def names_in(unit):
    low = bisect.bisect_left(occurrence_index, unit.start)
    high = bisect.bisect_left(occurrence_index, unit.end)
    return [other for _, name in occurrences[low:high] for other in by_name.get(name, []) if inside(other, vault)]


checkers = set(entries)
grew = True
while grew:
    grew = False
    for unit in vault_funs:
        if unit not in checkers and any(other in checkers for other in names_in(unit)):
            checkers.add(unit)
            grew = True
checked = 0
for unit in vault_funs:
    if unit.name == ENTRY or not takes_password(unit):
        continue
    excused = unit in allowed or unit.name in NON_UNLOCK
    if unit not in checkers and not excused:
        problem(f"line {line_of(unit.start)}: {unit.name} takes a password and does not reach {ENTRY}, so it verifies a password without "
                f"the failure check (FS-655). Only {ENTRY} may check a password; a function that takes one and opens nothing belongs on the "
                f"non-unlock list")
        continue
    low = bisect.bisect_left(occurrence_index, unit.start)
    high = bisect.bisect_left(occurrence_index, unit.end)
    first_open = next((index for index, name in occurrences[low:high] if name == OPENS), None)
    # The declaration's own name is not a call: a checker names itself at its head, so it is skipped here.
    first_check = next((index for index, name in occurrences[low:high]
                        if name != unit.name and any(other in checkers for other in by_name.get(name, []))), None)
    if first_open is not None and (first_check is None or first_open < first_check):
        problem(f"line {line_of(first_open)}: {unit.name} opens a session before {ENTRY} is reached. A password is checked before any "
                f"key is opened (FS-655)")
    checked += 1

if errors:
    print("\n".join(errors), file=sys.stderr)
    sys.exit(1)
print(f"check-unlock-stretch: {path}: {len(allowed)} allowed declaration(s) hold every password-stretch name; the unlock path reaches "
      f"{len(reached)} declaration(s), and none of them is a non-unlock stretch; {checked} password-taking function(s) check the "
      f"password before any session opens")
PY
