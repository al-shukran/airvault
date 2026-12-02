/-!
# Source pins (#2328): the check that ties each Lean proof to the shipped source

Each file of `islands/lean` that proves a property of Kotlin or Rust code transcribes that code, and its last command checks that
the shipped file still holds the transcription with `pinCheck`, below. A pin passes only when the transcribed piece occurs exactly
once outside comments, and lies inside the declaration it transcribes: the one `within` names, or, when it names none, the piece
starts a line and is whole declarations named by their own first lines. A copy in a comment, a second copy, or a copy in another
declaration fails it.

A Lean file cannot import another here, so each file carries a copy of the helper between the `BEGIN PIN HELPER` and `END PIN
HELPER` lines. This file holds the copy the others must equal, its tests, and the check that every other file of `islands/lean`
carries it unchanged. The selector proofs (`SwapRouterSteps.lean`, `BulkerSteps.lean`, `CowSteps.lean`, `UniversalRouterSteps.lean`)
also carry a Keccak-256 block between `BEGIN KECCAK` and `END KECCAK`, which the last check of this file holds identical across the four.

Trusted base, not proved here: the scanner reads comments, strings, raw strings, `${…}` templates and character literals as
Kotlin does, and Rust the same way except its raw strings (`r#"…"#`), which no pinned Rust uses; a misread can only make a pin
fail, since the transcription is scanned the same way. The indentation rule for the end of a declaration holds for the formatted
sources (ktlint and rustfmt).

Check, from `islands/`: `lean lean/Pin.lean`. Core Lean 4 only.
-/

set_option warningAsError true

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

/-! ## Tests: each case and whether its pin must pass -/

def pinCases : List (String × Option String × String × String × Bool) :=
  let body := "    fun f(a: Int): Int {\n        return a + 1\n    }\n"
  let changed := "    fun f(a: Int): Int {\n        return a + 2\n    }\n"
  [("the shipped declaration", none, body, "object O {\n" ++ body ++ "}\n", true),
   ("changed, the old text in a block comment", none, body, "object O {\n    /*\n" ++ body ++ "    */\n" ++ changed ++ "}\n", false),
   ("changed, the old text in line comments", none, body,
      "object O {\n    // fun f(a: Int): Int {\n    //     return a + 1\n    // }\n" ++ changed ++ "}\n", false),
   ("changed, the old text in a nested block comment", none, body,
      "object O {\n    /* /* */\n" ++ body ++ "    */\n" ++ changed ++ "}\n", false),
   ("two copies", none, body, "object O {\n" ++ body ++ "}\nobject P {\n" ++ body ++ "}\n", false),
   ("a fragment of a line", none, "return a + 1", "object O {\n" ++ body ++ "}\n", false),
   ("a fragment inside its declaration", some "    fun f(a: Int): Int {", "        return a + 1",
      "object O {\n" ++ body ++ "}\n", true),
   ("a fragment moved to another declaration", some "    fun f(a: Int): Int {", "        return a + 1",
      "object O {\n" ++ changed ++ "    fun g(a: Int): Int {\n        return a + 1\n    }\n}\n", false),
   ("a declaration named twice", some "    fun f(a: Int): Int {", "        return a + 1",
      "object O {\n" ++ body ++ "}\nobject P {\n    fun f(a: Int): Int {\n        return 0\n    }\n}\n", false),
   ("a // inside a string is not a comment", none, "    val u = \"https://x\"\n",
      "object O {\n    val u = \"https://x\"\n}\n", true),
   ("a comment after a string that holds a quote", none, "    val q = \"\\\"\"\n",
      "object O {\n    // val q = \"\\\"\"\n}\n", false),
   ("a template inside a string", none, "    val t = \"${if (b) \"/*\" else \"x\"}\"\n",
      "object O {\n    val t = \"${if (b) \"/*\" else \"x\"}\"\n}\n", true),
   ("a Rust lifetime is code", none, "fn f<'a>(x: &'a u8) -> u8 {\n    *x\n}\n", "fn f<'a>(x: &'a u8) -> u8 {\n    *x\n}\n", true)]

#eval show IO Unit from do
  for (name, within, snippet, source, ok) in pinCases do
    let passed := (pinCheck "case" within snippet source).toBool
    unless passed == ok do
      throw <| IO.userError s!"pinCheck case `{name}`: expected {if ok then "pass" else "fail"}"

/-- The text of the helper in a file: from its `BEGIN` line to its `END` line. -/
def helperIn (text : String) : Option String :=
  match text.splitOn ("-- BEGIN " ++ "PIN HELPER") with
  | [_, rest] => match rest.splitOn ("-- END " ++ "PIN HELPER") with
    | [inner, _] => some inner
    | _ => none
  | _ => none

/- Fails unless every other file of `islands/lean` carries the helper above, unchanged. -/
#eval show IO Unit from do
  let own ← IO.FS.readFile "lean/Pin.lean"
  let some canonical := helperIn own | throw <| IO.userError "lean/Pin.lean has no helper"
  for entry in (← System.FilePath.readDir "lean") do
    let name := entry.fileName
    if name.endsWith ".lean" && name != "Pin.lean" then
      unless helperIn (← IO.FS.readFile entry.path) == some canonical do
        throw <| IO.userError s!"lean/{name} does not carry the pin helper of lean/Pin.lean unchanged"

/-- The text of the Keccak block in a file: from its `BEGIN` line to its `END` line. -/
def keccakIn (text : String) : Option String :=
  match text.splitOn ("-- BEGIN " ++ "KECCAK") with
  | [_, rest] => match rest.splitOn ("-- END " ++ "KECCAK") with
    | [inner, _] => some inner
    | _ => none
  | _ => none

/- Fails unless each selector proof of `islands/lean` carries the Keccak block of lean/SwapRouterSteps.lean, unchanged. -/
#eval show IO Unit from do
  let some canonical := keccakIn (← IO.FS.readFile "lean/SwapRouterSteps.lean") | throw <| IO.userError "lean/SwapRouterSteps.lean has no KECCAK block"
  for name in ["BulkerSteps.lean", "CowSteps.lean", "UniversalRouterSteps.lean"] do
    unless keccakIn (← IO.FS.readFile s!"lean/{name}") == some canonical do
      throw <| IO.userError s!"lean/{name} does not carry the KECCAK block of lean/SwapRouterSteps.lean unchanged"
