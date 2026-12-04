/-!
# FS-660: the selector and the address the CoW Protocol describer checks

`CowSteps` (`chains/evm/signer/src/main/kotlin/app/lensly/core/registry/CowSteps.kt`) reads a `setPreSignature(bytes,bool)` call on
the approved CoW Protocol settlement contract. This file proves two facts about the constants `describe` checks a call with:

- `the_selector_is_the_settlements`: the selector `setPreSignature` is called with is the first four bytes of the Keccak-256 hash of
  its signature, checked by the kernel; the Kotlin constant `SELECTOR` is pinned to the same value, and so is the guard of `describe`
  that compares the call's selector with it (#2448).
- `the_deployment_is_the_approved_one`: the address and chain the describer reads.

The last command of this file renders the Kotlin of those constants and of the guard from the values below and fails unless the Kotlin
source contains each piece exactly once outside comments, inside the declaration it transcribes (`pinCheck`, #2328), so a change on
either side fails the check. The text that shows the order UID is proved in `lean/DateText.lean`.

Trusted base, not proved here: the Kotlin semantics of `!=`, `||` and `if`.

Check, from `islands/`: `lean lean/CowSteps.lean`. Core Lean 4 only (`scripts/ci/run-step.sh` pins the release).
-/

set_option warningAsError true

/-! ## The describer: CowSteps.kt -/

/-- `SIGNATURE` and its argument types. -/
def types : List String := ["bytes", "bool"]
def signature : String := "setPreSignature(" ++ ",".intercalate types ++ ")"

/-- The selector `setPreSignature` is called with, as the shipped Kotlin writes it (`SELECTOR`, pinned below). -/
def selector : Nat := 0xec6cb13f

/-! ## Selectors: Keccak-256 of the signature

A function's selector is the first four bytes of the Keccak-256 hash of its signature (the Solidity ABI specification). Keccak-f[1600]
over 64-bit lanes held as `Nat`, for a message of one block (at most 134 bytes, which every signature here is). -/

-- BEGIN KECCAK
def lane64 : Nat := 2 ^ 64

def rotl (x n : Nat) : Nat := if n == 0 then x else ((x <<< n) % lane64) ||| (x >>> (64 - n))

def roundConstants : List Nat :=
  [0x0000000000000001, 0x0000000000008082, 0x800000000000808A, 0x8000000080008000, 0x000000000000808B, 0x0000000080000001,
   0x8000000080008081, 0x8000000000008009, 0x000000000000008A, 0x0000000000000088, 0x0000000080008009, 0x000000008000000A,
   0x000000008000808B, 0x800000000000008B, 0x8000000000008089, 0x8000000000008003, 0x8000000000008002, 0x8000000000000080,
   0x000000000000800A, 0x800000008000000A, 0x8000000080008081, 0x8000000000008080, 0x0000000080000001, 0x8000000080008008]

/-- The rotation of lane x + 5 y (rho). -/
def rotations : List Nat :=
  [0, 1, 62, 28, 27, 36, 44, 6, 55, 20, 3, 10, 43, 25, 39, 41, 45, 15, 21, 8, 18, 2, 61, 56, 14]

def lane (a : List Nat) (x y : Nat) : Nat := a.getD (x % 5 + 5 * (y % 5)) 0

/-- One round: theta, rho and pi, chi, iota. Pi moves lane (x, y) to (y, 2x + 3y), so lane (X, Y) comes from (3 (Y - 3X), X). -/
def keccakRound (a : List Nat) (rc : Nat) : List Nat :=
  let c := (List.range 5).map fun x => lane a x 0 ^^^ lane a x 1 ^^^ lane a x 2 ^^^ lane a x 3 ^^^ lane a x 4
  let d := (List.range 5).map fun x => c.getD ((x + 4) % 5) 0 ^^^ rotl (c.getD ((x + 1) % 5) 0) 1
  let theta := (List.range 25).map fun i => a.getD i 0 ^^^ d.getD (i % 5) 0
  let b := (List.range 25).map fun j =>
    let y := j % 5
    let x := ((j / 5 + 15 - 3 * y) * 3) % 5
    rotl (lane theta x y) (rotations.getD (x + 5 * y) 0)
  let chi := (List.range 25).map fun i =>
    lane b (i % 5) (i / 5) ^^^ ((lane64 - 1 - lane b (i % 5 + 1) (i / 5)) &&& lane b (i % 5 + 2) (i / 5))
  chi.set 0 (chi.getD 0 0 ^^^ rc)

/-- The little-endian lanes of a block. -/
def lanesOf : List Nat → List Nat
  | b0 :: b1 :: b2 :: b3 :: b4 :: b5 :: b6 :: b7 :: rest =>
    (b0 + 256 * (b1 + 256 * (b2 + 256 * (b3 + 256 * (b4 + 256 * (b5 + 256 * (b6 + 256 * b7))))))) :: lanesOf rest
  | _ => []

/-- The selector of `signature` (its ASCII bytes), or 0 for a signature longer than one block. -/
def selectorOf (signature : String) : Nat :=
  let msg := signature.toList.map Char.toNat
  if msg.length > 134 then 0 else
  let block := msg ++ [0x01] ++ List.replicate (134 - msg.length) 0 ++ [0x80]
  let out := (roundConstants.foldl keccakRound (lanesOf block ++ List.replicate 8 0)).getD 0 0
  ((out % 256 * 256 + (out >>> 8) % 256) * 256 + (out >>> 16) % 256) * 256 + (out >>> 24) % 256
-- END KECCAK

/-! ## The theorems -/

/-- The selector `setPreSignature` is called with is the first four bytes of the Keccak-256 hash of its signature. -/
theorem the_selector_is_the_settlements : selectorOf signature = selector := by decide +kernel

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

/-! ## The Kotlin, rendered from the model -/

def hexDigits (width n : Nat) : String :=
  String.ofList ((List.range width).reverse.map fun k => "0123456789abcdef".toList.getD (n / 16 ^ k % 16) '0')

def hex8 (n : Nat) : String := "0x" ++ hexDigits 8 n

/-- The approved settlement on Ethereum (chain 1). -/
def specDeployment : Nat × String := (1, "0x9008d19f58aabd9ed0d60971565aa8510560ab41")
def deployment : Nat × String := (1, "0x9008d19f58aabd9ed0d60971565aa8510560ab41")

theorem the_deployment_is_the_approved_one : deployment = specDeployment := rfl

def kt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/CowSteps.kt"

def describeHead : String := "    fun describe(call: StepCall, selector: String, signature: String): CallSteps? {"

/-- The guard of `describe`: it reads only a call to the approved settlement on mainnet with the selector and the signature of
`setPreSignature`, so the selector the proofs above cover is the one it checks (#2448). -/
def guardText : String :=
  "        if (call.chainId != MAINNET || call.contract != SETTLEMENT || selector != SELECTOR || signature != SIGNATURE) return null\n"

/-- Each file, the declaration each piece must lie in (`none`: the piece's own first line), and the Kotlin rendered from the model
that it must contain. -/
def transcribed : List (String × Option String × String) :=
  [(kt, none, s!"    private const val SETTLEMENT = \"{deployment.2}\""),
   (kt, none, s!"    private const val MAINNET = {deployment.1}L"),
   (kt, none, s!"    private const val SIGNATURE = \"{signature}\""),
   (kt, none, s!"    private const val SELECTOR = \"{hex8 selector}\""),
   (kt, some describeHead, guardText)]

/- Fails the check unless each Kotlin piece rendered from the model above occurs exactly once outside comments, inside the
declaration it transcribes (`pinCheck`): a change to any of it must change the model here, and then the theorems must still go
through. -/
#eval show IO Unit from do
  for (file, within, kotlin) in transcribed do
    match pinCheck file within kotlin (← IO.FS.readFile file) with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/CowSteps.lean proves."
