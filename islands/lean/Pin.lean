/-!
# Source pins (#2328): the check that ties each Lean proof to the shipped source

Each file of `islands/lean` that proves a property of Kotlin or Rust code transcribes that code, and its last command checks that
the shipped file still holds the transcription with `pinCheck`, below. A pin passes only when the transcribed piece occurs exactly
once as code (outside comments, and not starting inside a string, raw string, template or character literal), and lies inside the
declaration it transcribes: directly in the one `within` names, not in a declaration nested in it, or, when it names none, the piece
starts a line and is whole declarations named by their own first lines. A copy in a comment or a string, a second copy, or, for a
`within` pin, a copy in another declaration or in one nested in the named one fails it (#2465).

A Lean file cannot import another here, so each file carries a copy of the helper between the `BEGIN PIN HELPER` and `END PIN
HELPER` lines. This file holds the copy the others must equal, its tests, and the check that every other file of `islands/lean`
carries it unchanged. The selector proofs (`SwapRouterSteps.lean`, `BulkerSteps.lean`, `CowSteps.lean`, `UniversalRouterSteps.lean`)
also carry a Keccak-256 block between `BEGIN KECCAK` and `END KECCAK`, which the last check of this file holds identical across the four.

Trusted base, not proved here: the scanner reads comments, strings, raw strings, `${…}` templates and character literals as
Kotlin and Rust do. A misread can make a pin pass wrongly as well as fail: text it wrongly reads as code counts as a match, so a
stale copy in such a string would satisfy a pin (#2465). The indentation rule for the end of a declaration holds for the formatted
sources (ktlint and rustfmt). A nested declaration is recognised by its keyword (`pinDeclares`), so a copy in a lambda, a closure or
an unreachable branch inside the named declaration still satisfies its pin; and a pin with no `within` is satisfied by a stale copy
of its whole declarations, at the same indentation, in another declaration (a second object, say) once the shipped one changed.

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

/-- A Kotlin or Rust text as the scanner reads it. `chars` is the text with every comment (`//` to the end of the line, and
`/* … */`, which nests) replaced by spaces, newlines kept, so a snippet in a comment matches nothing. `code` marks each character
read as code outside every string, raw string, `${…}` template and character literal (an opening quote counts as code). -/
structure PinText where
  chars : Array Char := #[]
  code : Array Bool := #[]

def PinText.push (t : PinText) (c : Char) (code : Bool) : PinText :=
  { chars := t.chars.push c, code := t.code.push code }

/-- The text `s` as the scanner reads it. Strings, Kotlin raw strings (closed by the last three quotes of a run), `${…}` templates,
character literals and Rust raw strings (`r"…"`, `r#"…"#`, `br#"…"#`) are read as Kotlin and Rust read them, so `//` or `/*` inside
a string is not a comment, and a quote inside a raw string does not end it. -/
def pinScan (s : String) : PinText := Id.run do
  let cs := s.toList.toArray
  let n := cs.size
  let ch (k : Nat) : Char := cs.getD k ' '
  let ident (k : Nat) : Bool := (ch k).isAlphanum || ch k == '_'
  let mut out : PinText := {}
  let mut i := 0
  let mut stack : List PinFrame := []
  for _ in [0:n] do
    if i ≥ n then break
    let c := ch i
    match stack with
    | .str :: rest =>
      if c == '\\' then out := (out.push c false).push (ch (i + 1)) false; i := i + 2
      else if c == '"' then out := out.push c false; stack := rest; i := i + 1
      else if c == '$' && ch (i + 1) == '{' then
        out := (out.push c false).push '{' false; stack := .tmpl 0 :: stack; i := i + 2
      else out := out.push c false; i := i + 1
    | .raw :: rest =>
      if c == '"' && ch (i + 1) == '"' && ch (i + 2) == '"' then
        while i < n && ch i == '"' do out := out.push '"' false; i := i + 1
        stack := rest
      else if c == '$' && ch (i + 1) == '{' then
        out := (out.push c false).push '{' false; stack := .tmpl 0 :: stack; i := i + 2
      else out := out.push c false; i := i + 1
    | _ =>
      let top := stack.isEmpty
      let mut hashes := 0
      while ch (i + 1 + hashes) == '#' do hashes := hashes + 1
      if c == '/' && ch (i + 1) == '/' then
        while i < n && ch i != '\n' do out := out.push ' ' top; i := i + 1
      else if c == '/' && ch (i + 1) == '*' then
        let mut nest := 0
        repeat
          if i ≥ n then break
          if ch i == '/' && ch (i + 1) == '*' then nest := nest + 1; out := (out.push ' ' top).push ' ' top; i := i + 2
          else if ch i == '*' && ch (i + 1) == '/' then
            nest := nest - 1; out := (out.push ' ' top).push ' ' top; i := i + 2
            if nest == 0 then break
          else out := out.push (if ch i == '\n' then '\n' else ' ') top; i := i + 1
      else if c == '"' && ch (i + 1) == '"' && ch (i + 2) == '"' then
        out := ((out.push c top).push c top).push c top; stack := .raw :: stack; i := i + 3
      else if c == '"' then out := out.push c top; stack := .str :: stack; i := i + 1
      else if c == '\'' && (ch (i + 1) == '\\' || ch (i + 2) == '\'') then
        -- A character literal; a quote that does not close one at once is a Rust lifetime, read as code.
        out := out.push c top; i := i + 1
        while i < n && ch i != '\'' do
          if ch i == '\\' then out := out.push '\\' false; i := i + 1
          out := out.push (ch i) false; i := i + 1
        if i < n then out := out.push '\'' false; i := i + 1
      else if c == 'r' && ch (i + 1 + hashes) == '"'
          && (i == 0 || !ident (i - 1) || (ch (i - 1) == 'b' && (i == 1 || !ident (i - 2)))) then
        -- A Rust raw string: no escapes, closed by a quote and as many `#` as opened it.
        for _ in [0:hashes + 2] do out := out.push (ch i) top; i := i + 1
        repeat
          if i ≥ n then break
          if ch i == '"' && (List.range hashes).all (fun k => ch (i + 1 + k) == '#') then
            for _ in [0:hashes + 1] do out := out.push (ch i) false; i := i + 1
            break
          out := out.push (ch i) false; i := i + 1
      else
        match stack with
        | .tmpl d :: rest =>
          if c == '{' then stack := .tmpl (d + 1) :: rest
          else if c == '}' then stack := if d == 0 then rest else .tmpl (d - 1) :: rest
        | _ => pure ()
        out := out.push c top; i := i + 1
  return out

/-- `t` without its trailing spaces. -/
def PinText.trimEnd (t : PinText) : PinText := Id.run do
  let mut m := t.chars.size
  while m > 0 && t.chars[m - 1]! == ' ' do m := m - 1
  return { chars := t.chars.extract 0 m, code := t.code.extract 0 m }

/-- The positions at which `pat` occurs in `text`, overlapping ones included: the same characters, each read as code exactly where
the pattern's is, so a copy that starts inside a string, a raw string, a template or a character literal is no match. -/
def pinFind (text pat : PinText) : List Nat := Id.run do
  let mut found : List Nat := []
  let m := pat.chars.size
  if m == 0 || m > text.chars.size then return found
  for i in [0:text.chars.size - m + 1] do
    if (List.range m).all fun k => text.chars[i + k]! == pat.chars[k]! && text.code[i + k]! == pat.code[k]! then
      found := found ++ [i]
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

/-- Whether the code of `t` from position `a` to `b` declares something: holds the word `fun`, `class`, `object` (other than a
`companion object`) or `interface` (Kotlin), or `fn`, `impl`, `mod` or `trait` (Rust). -/
def pinDeclares (t : PinText) (a b : Nat) : Bool := Id.run do
  let mut word := ""
  let mut prev := ""
  for k in [a:b + 1] do
    let c := t.chars.getD k ' '
    if k < b && t.code.getD k false && (c.isAlphanum || c == '_') then word := word.push c
    else if word != "" then
      if ["fun", "class", "interface", "fn", "impl", "mod", "trait"].contains word || (word == "object" && prev != "companion") then
        return true
      prev := word
      word := ""
  return false

/-- Fails unless the Kotlin or Rust `source` holds `snippet` exactly once as code (outside comments, and not starting inside a
string, raw string, template or character literal), and either `within` names the first line of the declaration that holds it
(itself exactly once as code) and no declaration nested in that one holds the snippet: after that first line, neither a brace block
still open at the snippet nor the statement the snippet starts in has a `pinDeclares` word between the last brace or `;` before it
and its start; or, with no `within`, the snippet starts a line: it
is then whole declarations, named by their own first lines. Comments inside `snippet` are ignored the same way. -/
def pinCheck (file : String) (within : Option String) (snippet source : String) : Except String Unit := do
  let src := pinScan source
  let code := src.chars
  let pat := (pinScan snippet).trimEnd
  match pinFind src pat, within with
  | [p], none =>
    unless p == 0 || code[p - 1]! == '\n' do
      throw s!"{file}: these lines do not start a line, and no declaration is named to hold them:\n{snippet}"
  | [p], some head => match pinFind src (pinScan head) with
    | [q] =>
      unless q ≤ p && p + pat.chars.size ≤ pinBlockEnd code q do
        throw s!"{file}: these lines are not inside the declaration `{head}`:\n{snippet}"
      let mut headEnd := q
      while headEnd < code.size && code[headEnd]! != '\n' do headEnd := headEnd + 1
      if headEnd < p then
        -- The braces still open at `p` that the declaration opened after its first line.
        let mut opened : List Nat := []
        for k in [headEnd:p] do
          if src.code[k]! && code[k]! == '{' then opened := k :: opened
          else if src.code[k]! && code[k]! == '}' then opened := opened.tail
        -- Each such block, and the statement that holds the snippet, starts after the last brace or `;` before it.
        for b in p :: opened do
          let mut a := b
          while a > headEnd && !(src.code[a - 1]! && (code[a - 1]! == '{' || code[a - 1]! == '}' || code[a - 1]! == ';')) do
            a := a - 1
          if pinDeclares src a b then
            throw s!"{file}: these lines are in a declaration nested in `{head}`, not in it directly:\n{snippet}"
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
   ("a Rust lifetime is code", none, "fn f<'a>(x: &'a u8) -> u8 {\n    *x\n}\n", "fn f<'a>(x: &'a u8) -> u8 {\n    *x\n}\n", true),
   ("changed, the old text in a raw string at column 0", none, body,
      "object O {\n" ++ changed ++ "}\nprivate val stale = \"\"\"\n" ++ body ++ "\"\"\"\n", false),
   ("changed, the old text in a declaration nested in the named one", some "    fun f(a: Int): Int {", "        return a + 1",
      "object O {\n    fun f(a: Int): Int {\n        fun stale(a: Int): Int {\n            return a + 1\n        }\n" ++
      "        return a + 2\n    }\n}\n", false),
   ("changed, the old text in a string inside the named declaration", some "    fun f(a: Int): Int {", "        return a + 1",
      "object O {\n    fun f(a: Int): Int {\n        val stale = \"        return a + 1\"\n        return a + 2\n    }\n}\n", false),
   ("changed, the old text in a Rust string", none, "fn f() -> u8 {\n    1\n}\n",
      "fn f() -> u8 {\n    2\n}\nconst STALE: &str = \"\nfn f() -> u8 {\n    1\n}\n\";\n", false),
   ("changed, the old text in a Rust raw string after a quote", none, "fn f() -> u8 {\n    1\n}\n",
      "fn f() -> u8 {\n    2\n}\nconst STALE: &str = r#\"x\" \nfn f() -> u8 {\n    1\n}\n\"#;\n", false),
   ("a declaration after a Rust raw string that holds a quote", none, "fn f() -> u8 {\n    1\n}\n",
      "const S: &str = r#\"say \"hi\"#;\nfn f() -> u8 {\n    1\n}\n", true),
   ("a declaration after a Kotlin raw string that ends in a quote", none, body,
      "object O {\n    val q = \"\"\"say \"hi\"\"\"\"\n" ++ body ++ "}\n", true),
   ("changed, the old text in the expression body of a nested declaration", some "    fun f(a: Int): Int {", "listOf(a + 1)",
      "object O {\n    fun f(a: Int): Int {\n        fun stale(a: Int) =\n            listOf(a + 1)\n        return listOf(a + 2).size\n    }\n}\n",
      false),
   ("changed, the old text in a nested class", some "    fun f(a: Int): Int {", "        return a + 1",
      "object O {\n    fun f(a: Int): Int {\n        class Stale {\n            fun g(a: Int): Int {\n        return a + 1\n            }\n" ++
      "        }\n        return a + 2\n    }\n}\n", false),
   ("a fragment in a block of the named declaration", some "    fun f(a: Int): Int {", "            return a + 1",
      "object O {\n    fun f(a: Int): Int {\n        if (a > 0) {\n            return a + 1\n        }\n        return 0\n    }\n}\n", true),
   ("a fragment in the companion object of the named class", some "class C private constructor(", "        val ONE = 1",
      "class C private constructor(\n    val a: Int,\n) {\n    companion object {\n        val ONE = 1\n    }\n}\n", true),
   ("a fragment on the named declaration's first line", some "    fun f(a: Int): Int =", "    fun f(a: Int): Int =\n        a + 1",
      "object O {\n    fun f(a: Int): Int =\n        a + 1\n}\n", true),
   ("a fragment in a body that opens no brace", some "    fun f(a: Int): Int =", "        a + 1",
      "object O {\n    fun f(a: Int): Int =\n        a + 1\n}\n", true)]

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
