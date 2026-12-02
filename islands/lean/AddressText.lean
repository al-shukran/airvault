/-!
# FS-660: the full address of `fullAddress` (#2452)

`fullAddress` (`chains/evm/signer/.../registry/StepCall.kt`) shows an address in full as `AddressGroups.group`
(`core/model/.../AddressGroups.kt`) writes its EIP-55 checksum: groups of four characters separated by spaces, after a `0x` prefix
that is not counted in the groups, as `0x1a2B 3c4D …`. The checksum is computed by `Keys.toChecksumAddress` (web3j). That is trusted
and not modelled here: it fixes the letter case of the text.

This file transcribes `group` over lists of characters and proves, for every text, that every character of it is shown once and in
order, with only spaces added (`group_lossless`), and that every group has one to four characters and every group but the last has four
(`groupsOf_groups`). Checked `example`s show a real 42-character checksummed address in ten groups, and a short text whose last group is
short. The last command of this file reads the Kotlin files and fails unless each transcribed piece occurs exactly once outside comments,
inside the declaration it transcribes (`pinCheck`, #2328).

Check, from `islands/`: `lean lean/AddressText.lean`. Core Lean 4 only (`scripts/ci/run-step.sh` pins the release); no Mathlib.
-/

set_option warningAsError true

/-! ## The grouping -/

/-- `chunked(GROUP)` of Kotlin over the characters of a text, with `GROUP` of 4: the groups of four from the front, and the last one
shorter when the length is not a multiple of four. -/
def chunks : List Char → List (List Char)
  | [] => []
  | a :: b :: c :: d :: rest => [a, b, c, d] :: chunks rest
  | [a] => [[a]]
  | [a, b] => [[a, b]]
  | [a, b, c] => [[a, b, c]]

/-- `joinToString(" ")` of Kotlin: a space between each two consecutive groups. -/
def joinSpace : List (List Char) → List Char
  | [] => []
  | [g] => g
  | g :: h :: rest => g ++ ' ' :: joinSpace (h :: rest)

/-- The `0x` prefix that `group` keeps in front: `0x` when the text starts with it, and nothing otherwise. -/
def prefixOf (s : List Char) : List Char :=
  if s.take 2 = ['0', 'x'] then ['0', 'x'] else []

/-- `chunked(GROUP)` of Kotlin over the text after its prefix: the groups that `group` writes. -/
def groupsOf (s : List Char) : List (List Char) :=
  chunks (s.drop (prefixOf s).length)

/-- `AddressGroups.group` of Kotlin: the prefix, then the groups joined by spaces. -/
def group (s : List Char) : List Char :=
  prefixOf s ++ joinSpace (groupsOf s)

/-! ## Every character is shown, in order -/

/-- Joining the groups with spaces and taking the spaces out gives back the characters of the groups, in order. -/
theorem joinSpace_filter (gs : List (List Char)) :
    (joinSpace gs).filter (· != ' ') = (gs.flatten).filter (· != ' ') := by
  induction gs with
  | nil => rfl
  | cons g rest ih =>
    cases rest with
    | nil => simp [joinSpace]
    | cons h t => simp [joinSpace, ih]

/-- Joining the groups of `chunks` gives back the text. -/
theorem chunks_flatten : ∀ s : List Char, (chunks s).flatten = s
  | [] => rfl
  | [_] => rfl
  | [_, _] => rfl
  | [_, _, _] => rfl
  | _ :: _ :: _ :: _ :: rest => by simp [chunks, chunks_flatten rest]

/-- The prefix `group` keeps is the first characters of the text. -/
theorem take_prefixOf (s : List Char) : s.take (prefixOf s).length = prefixOf s := by
  unfold prefixOf
  split
  next h => simpa using h
  next => simp

/-- Removing the spaces from `group s` leaves the characters of `s`, in order: `group` adds only spaces and drops no character. -/
theorem group_lossless (s : List Char) : (group s).filter (· != ' ') = s.filter (· != ' ') := by
  have h1 : (groupsOf s).flatten = s.drop (prefixOf s).length := chunks_flatten _
  have h4 : prefixOf s ++ s.drop (prefixOf s).length = s := by
    have h := List.take_append_drop (prefixOf s).length s
    rwa [take_prefixOf] at h
  unfold group
  rw [List.filter_append, joinSpace_filter, h1, ← List.filter_append, h4]

/-! ## Every group is full but the last -/

/-- Every group has one to four characters, and every group but the last has four: `chunks` cuts a text into full groups and one
short group at its end. -/
theorem chunks_groups : ∀ s : List Char,
    (∀ g ∈ chunks s, 0 < g.length ∧ g.length ≤ 4) ∧ ∀ g ∈ (chunks s).dropLast, g.length = 4
  | [] => by simp [chunks]
  | [_] => by simp [chunks]
  | [_, _] => by simp [chunks]
  | [_, _, _] => by simp [chunks]
  | _ :: _ :: _ :: _ :: rest => by
    obtain ⟨h1, h2⟩ := chunks_groups rest
    simp only [chunks]
    refine ⟨?_, ?_⟩
    · intro g hg
      rcases List.mem_cons.1 hg with rfl | hg
      · simp
      · exact h1 g hg
    · cases hT : chunks rest with
      | nil => simp
      | cons t ts =>
        rw [hT] at h2
        rw [List.dropLast_cons_cons]
        intro g hg
        rcases List.mem_cons.1 hg with rfl | hg
        · simp
        · exact h2 g hg

/-- The groups `group` writes after its prefix: every group has one to four characters, and every group but the last has four. -/
theorem groupsOf_groups (s : List Char) :
    (∀ g ∈ groupsOf s, 0 < g.length ∧ g.length ≤ 4) ∧ ∀ g ∈ (groupsOf s).dropLast, g.length = 4 :=
  chunks_groups (s.drop (prefixOf s).length)

/-! ## Checked examples

Each `example` is a checked statement (`decide` fails when it is false), not a printed value. -/

/- The EIP-55 test vector `0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed`: 42 characters, ten groups of four. -/
example : group ("0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed".toList) =
    "0x5aAe b605 3F3E 94C9 b9A0 9f33 6694 35E7 Ef1B eAed".toList := by decide

/- A short text whose last group has two characters. -/
example : group ("0x1a2B3c".toList) = "0x1a2B 3c".toList := by decide

/-! ## The Kotlin the definitions above transcribe -/

/-- Each file, and the lines of it that a definition above transcribes. -/
def transcribed : List (String × String) := [
  ("../core/model/src/main/kotlin/app/airvault/core/model/AddressGroups.kt", "    private const val GROUP = 4
"),
  ("../core/model/src/main/kotlin/app/airvault/core/model/AddressGroups.kt", "    fun group(address: String): String {
        val prefix = if (address.startsWith(\"0x\")) \"0x\" else \"\"
        return prefix + address.removePrefix(prefix).chunked(GROUP).joinToString(\" \")
    }
"),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepCall.kt", "internal fun fullAddress(address: String): String = AddressGroups.group(Keys.toChecksumAddress(address))
")]

/-! ## Source pins (FS-660, #2328): each pinned snippet occurs exactly once outside comments, inside the declaration it names -/
-- BEGIN PIN HELPER (identical in every file of islands/lean; Pin.lean checks the copies)

/-- What the scanner is inside: a string, a raw string, or the code of a `${…}` template at a brace depth. -/
inductive PinFrame where
  | str
  | raw
  | tmpl (depth : Nat)

/-- The Kotlin or Rust text `s` with every comment (`//` to the end of the line, and `/* … */`, which nests) replaced by spaces, newlines
kept, so a snippet in a comment matches nothing. Strings, Kotlin raw strings, `${…}` templates and character literals are read as Kotlin
reads them, so `//` or `/*` inside a string is not a comment. -/
def pinCode (s : String) : Array Char := Id.run do
  let cs := s.toList.toArray
  let n := cs.size
  let ch (k : Nat) : Char := cs.getD k ' '
  let mut out : Array Char := Array.mkEmpty n
  let mut i := 0
  let mut stack : List PinFrame := []
  for _ in [0:n] do
    if i ≥ n then break
    let c := ch i
    match stack with
    | .str :: rest =>
      if c == '\\' then out := out.push c |>.push (ch (i + 1)); i := i + 2
      else if c == '"' then out := out.push c; stack := rest; i := i + 1
      else if c == '$' && ch (i + 1) == '{' then out := out.push c |>.push '{'; stack := .tmpl 0 :: stack; i := i + 2
      else out := out.push c; i := i + 1
    | .raw :: rest =>
      if c == '"' && ch (i + 1) == '"' && ch (i + 2) == '"' then
        out := out.push c |>.push c |>.push c; stack := rest; i := i + 3
      else if c == '$' && ch (i + 1) == '{' then out := out.push c |>.push '{'; stack := .tmpl 0 :: stack; i := i + 2
      else out := out.push c; i := i + 1
    | _ =>
      if c == '/' && ch (i + 1) == '/' then
        while i < n && ch i != '\n' do out := out.push ' '; i := i + 1
      else if c == '/' && ch (i + 1) == '*' then
        let mut depth := 0
        repeat
          if i ≥ n then break
          if ch i == '/' && ch (i + 1) == '*' then depth := depth + 1; out := out.push ' ' |>.push ' '; i := i + 2
          else if ch i == '*' && ch (i + 1) == '/' then
            depth := depth - 1; out := out.push ' ' |>.push ' '; i := i + 2
            if depth == 0 then break
          else out := out.push (if ch i == '\n' then '\n' else ' '); i := i + 1
      else if c == '"' && ch (i + 1) == '"' && ch (i + 2) == '"' then
        out := out.push c |>.push c |>.push c; stack := .raw :: stack; i := i + 3
      else if c == '"' then out := out.push c; stack := .str :: stack; i := i + 1
      else if c == '\'' && (ch (i + 1) == '\\' || ch (i + 2) == '\'') then
        -- A character literal; a quote that does not close one at once is a Rust lifetime, read as code.
        out := out.push c; i := i + 1
        while i < n && ch i != '\'' do
          if ch i == '\\' then out := out.push '\\'; i := i + 1
          out := out.push (ch i); i := i + 1
        if i < n then out := out.push '\''; i := i + 1
      else
        match stack with
        | .tmpl d :: rest =>
          if c == '{' then stack := .tmpl (d + 1) :: rest
          else if c == '}' then stack := if d == 0 then rest else .tmpl (d - 1) :: rest
        | _ => pure ()
        out := out.push c; i := i + 1
  return out

/-- The positions at which `pat` occurs in `text`, overlapping ones included. -/
def pinFind (text pat : Array Char) : List Nat := Id.run do
  let mut found : List Nat := []
  if pat.size == 0 || pat.size > text.size then return found
  for i in [0:text.size - pat.size + 1] do
    if (List.range pat.size).all fun k => text[i + k]! == pat[k]! then found := found ++ [i]
  return found

/-- The end of the declaration whose first line holds position `q`: the start of the first later line that is not blank and is
indented less than that line, or as much and does not start with `}`, `)` or `]` (the declaration's own closing line). -/
def pinBlockEnd (code : Array Char) (q : Nat) : Nat := Id.run do
  let mut start := q
  while start > 0 && code[start - 1]! != '\n' do start := start - 1
  let indentAt (k : Nat) : Nat := Id.run do
    let mut j := k
    while j < code.size && code[j]! == ' ' do j := j + 1
    return j - k
  let width := indentAt start
  let mut line := q
  while line < code.size && code[line]! != '\n' do line := line + 1
  repeat
    if line ≥ code.size then return code.size
    line := line + 1
    let ind := indentAt line
    let first := code.getD (line + ind) '\n'
    if first != '\n' && (ind < width || (ind == width && first != '}' && first != ')' && first != ']')) then return line
    while line < code.size && code[line]! != '\n' do line := line + 1
  return code.size

/-- Fails unless the Kotlin or Rust `source` holds `snippet` exactly once outside comments, and either `within` names the first
line of the declaration that holds it (itself exactly once outside comments), or, with no `within`, the snippet starts a line: it
is then whole declarations, named by their own first lines. Comments inside `snippet` are ignored the same way. -/
def pinCheck (file : String) (within : Option String) (snippet source : String) : Except String Unit := do
  let code := pinCode source
  let pat := (pinCode snippet).toList.reverse.dropWhile (· == ' ') |>.reverse.toArray
  match pinFind code pat, within with
  | [p], none =>
    unless p == 0 || code[p - 1]! == '\n' do
      throw s!"{file}: these lines do not start a line, and no declaration is named to hold them:\n{snippet}"
  | [p], some head => match pinFind code (pinCode head) with
    | [q] =>
      unless q ≤ p && p + pat.size ≤ pinBlockEnd code q do
        throw s!"{file}: these lines are not inside the declaration `{head}`:\n{snippet}"
    | hs => throw s!"{file}: the declaration `{head}` occurs {hs.length} times outside comments, not once"
  | ps, _ => throw s!"{file}: these lines occur {ps.length} times outside comments, not once:\n{snippet}"

-- END PIN HELPER

/-- The declaration that holds each pinned piece that does not start one: the piece's first line, and the declaration's first line. -/
def pinWithin : List (String × String) := []

/- Fails the check unless each piece transcribed above occurs exactly once outside comments in its file, inside the declaration
it transcribes (`pinCheck`, #2328): a change to any of it must change its transcription here, and then its proof must still go
through, and a stray copy in a comment or in another declaration does not satisfy it. -/
#eval show IO Unit from do
  for (file, text) in transcribed do
    let within := pinWithin.lookup (text.splitOn "\n" |>.headD "")
    match pinCheck file within text (← IO.FS.readFile file) with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/AddressText.lean proves."
