/-!
# FS-660: the steps of a SwapRouter02 multicall, and the coin sent with a router call

`SwapRouterSteps` (`chains/evm/signer/src/main/kotlin/app/lensly/core/registry/SwapRouterSteps.kt`) reads the calls of the approved
SwapRouter02 deployment: a call made on its own, and each call inside a `multicall`. This file proves:

- `multicallSteps_length` and `multicallSteps_by_index` (#2564): a multicall of one call or more is a batch of one step per call, in
  order, and step `i` is the step of call `i`.
- `the_sent_coin_is_kept_once` and `nothing_is_kept_when_nothing_is_sent` (#2536): `keepSent` adds the native coin to the held set at
  most once, however many times it runs, and only when value is sent; the model is pinned to `StepCall.keepSent`, its `sentKept`
  declaration, `StepCall.inner` (which sends no coin) and the two statements of `SwapRouterSteps.describe` that call it.
- `the_deployment_is_the_approved_one`: the address and chain the describer reads.

The model is the describer, transcribed. The `#eval`s of this file render the Kotlin of every transcribed piece from it (the multicall
constants and arms, the multicall's batch, and `keepSent` with what calls it) and fail unless the Kotlin source contains each piece exactly
once outside comments, inside the declaration it transcribes (`pinCheck`, #2328), so a change on either side fails the check. The step of
one call is not modelled.

Trusted base, not proved here: the Kotlin semantics of `when` on a `String` and of `if`; `StepCall.items`, which gives the items of a
decoded array in ABI order (FS-656); and `mapIndexed`, which `Step.Batch.each` calls (pinned) and which passes each item with its index,
in order.

Check, from `islands/`: `lean lean/SwapRouterSteps.lean`. Core Lean 4 only (`scripts/ci/run-step.sh` pins the release).
-/

set_option warningAsError true

/-! ## Selectors: Keccak-256 of the signature

No theorem of this file uses the block below. `Pin.lean` compares the copies in the other files with this one. -/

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

/-! ## The describer: SwapRouterSteps.kt -/

/-- The approved deployment: SwapRouter02 on Ethereum (chain 1). -/
def specDeployment : Nat × String := (1, "0x68b3465833fb72a70ecdf485e0e4c7bd8665fc45")
def deployment : Nat × String := (1, "0x68b3465833fb72a70ecdf485e0e4c7bd8665fc45")

theorem the_deployment_is_the_approved_one : deployment = specDeployment := rfl

/-- The multicall arms of `describe`: the selector, the signature's argument types, the index of the deadline it exempts, if any,
and the index of the calls. -/
structure Multicall where
  sel : Nat
  types : List String
  deadline : Option Nat
  items : Nat

def multicall : Multicall := ⟨0xac9650d8, ["bytes[]"], none, 0⟩
def multicallDeadline : Multicall := ⟨0x5ae401dc, ["uint256", "bytes[]"], some 0, 1⟩

def Multicall.signature (m : Multicall) : String := "multicall(" ++ ",".intercalate m.types ++ ")"

/-! ## A multicall's steps: one step per call, in order (#2564) -/

/-- `Step.Batch.each(values, describe)`, pinned in Step.kt: `Batch(values.mapIndexed(describe))`, whose item `i` is `describe` of index
`i` and item `i` of `values` (Kotlin's `mapIndexed`, trusted). -/
def each {V S : Type} (values : List V) (describe : Nat → V → S) : List S := values.mapIdx describe

/-- The steps `multicall(call, items)` makes, pinned whole: `none` for no calls (its line "No calls: the router does nothing"), and
otherwise `Step.Batch.each(items) { _, item -> callStep(call, item) }`, with `callStep` the step of one call. `items` is
`call.items(m.items)` in the multicall arm of `describe` (pinned by `describeArmsText`). -/
def multicallSteps {V S : Type} (callStep : V → S) (items : List V) : Option (List S) :=
  if items.isEmpty then none else some (each items fun _ item => callStep item)

/-- A multicall of one call or more is a batch, and a multicall of none is its line. -/
theorem multicallSteps_isSome {V S : Type} (callStep : V → S) (items : List V) :
    (multicallSteps callStep items).isSome = !items.isEmpty := by
  cases items <;> simp [multicallSteps]

/-- The batch has one step per call of the multicall. -/
theorem multicallSteps_length {V S : Type} (callStep : V → S) {items : List V} {steps : List S}
    (h : multicallSteps callStep items = some steps) : steps.length = items.length := by
  unfold multicallSteps at h
  split at h
  · cases h
  · cases h; simp [each]

/-- Step `i` of the batch is the step of call `i`, at every index the multicall has a call for. -/
theorem multicallSteps_by_index {V S : Type} (callStep : V → S) {items : List V} {steps : List S}
    (h : multicallSteps callStep items = some steps) {i : Nat} (hi : i < items.length) :
    steps[i]? = some (callStep items[i]) := by
  unfold multicallSteps at h
  split at h
  · cases h
  · cases h; simp [each, List.getElem?_eq_getElem hi]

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

def multicallArmText (m : Multicall) (name : String) : String :=
  match m.deadline with
  | none => s!"            {name} -> if (signature == {name}_SIGNATURE) multicall(call, call.items({m.items})) else null\n"
  | some d =>
    s!"            {name} -> if (signature == {name}_SIGNATURE) \{\n" ++
    s!"                call.exempt({d}, deadlineExemption())\n" ++
    s!"                multicall(call, call.items({m.items}))\n" ++
    "            } else {\n                null\n            }\n"

def describeArmsText : String :=
  "        return when (selector) {\n" ++ multicallArmText multicall "MULTICALL" ++
  multicallArmText multicallDeadline "MULTICALL_DEADLINE" ++
  "            else -> CALLS[selector]?.takeIf { it.signature == signature }?.let { known ->\n" ++
  "                known.describe(call, null) ?: Step.Unread(listOf(UNREADABLE_CALL))\n" ++
  "            }\n        }"

def kt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/SwapRouterSteps.kt"
def stepKt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/Step.kt"
def stepCallKt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepCall.kt"

def describeHead : String := "    fun describe(call: StepCall, selector: String, signature: String): Step? {"

/-- Each file, the declaration each piece must lie in (`none`: the piece's own first line), and the Kotlin rendered from the model
that it must contain. -/
def transcribed : List (String × Option String × String) :=
  [(kt, none, s!"    private const val ROUTER = \"{deployment.2}\""), (kt, none, s!"    private const val MAINNET = {deployment.1}L"),
   (kt, none, s!"    private const val MULTICALL = \"{hex8 multicall.sel}\""),
   (kt, none, s!"    private const val MULTICALL_DEADLINE = \"{hex8 multicallDeadline.sel}\""),
   (kt, none, s!"    private const val MULTICALL_SIGNATURE = \"{multicall.signature}\""),
   (kt, none, s!"    private const val MULTICALL_DEADLINE_SIGNATURE = \"{multicallDeadline.signature}\""),
   (kt, some describeHead, "        if (call.chainId != MAINNET || call.contract != ROUTER) return null"),
   (kt, some describeHead, describeArmsText),
   (kt, none, "    private fun multicall(call: StepCall, items: List<StepValue>): Step {\n" ++
     "        if (items.isEmpty()) return line { text(\"No calls: the router does nothing\") }\n" ++
     "        return Step.Batch.each(items) { _, item -> callStep(call, item) }\n    }"),
   (stepKt, none, "            fun each(values: List<StepValue>, describe: (Int, StepValue) -> Step): Batch = Batch(values.mapIndexed(describe))\n")]

/- Fails the check unless each Kotlin piece rendered from the model above occurs exactly once outside comments, inside the
declaration it transcribes (`pinCheck`): a change to any of it must change the model here, and then the theorems must still go
through. -/
#eval show IO Unit from do
  for (file, within, kotlin) in transcribed do
    match pinCheck file within kotlin (← IO.FS.readFile file) with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/SwapRouterSteps.lean proves."

/-- [kotlin] up to the end of its last line, so nothing can follow it there. -/
def wholeLines (kotlin : String) : String := if kotlin.endsWith "\n" then kotlin else kotlin ++ "\n"

/-! ## The native coin sent with a router call is kept once, in StepCall.kt (#2536) -/

/-- What `StepCall.keepSent` leaves of one call: whether `keepSent` has run (`sentKept`), and how many times it added the native coin
to the held set (`router.keep(NATIVE_COIN)`). -/
structure KeepState where
  kept : Bool
  adds : Nat

/-- A call before any `keepSent`: `sentKept = false` and no add. -/
def freshKeep : KeepState := ⟨false, 0⟩

/-- `StepCall.keepSent` on the sent coin `sent`: it does nothing once it has run; otherwise it runs, refuses a value of 2^256 or more (the
`require` throws before the add, so the call is unreadable), and adds the native coin once when `sent > 0`. -/
def keepSent (sent : Nat) (s : KeepState) : KeepState :=
  if s.kept then s else ⟨true, if 0 < sent ∧ sent < 2 ^ 256 then s.adds + 1 else s.adds⟩

/-- `n` calls to `keepSent sent` on the log `s`, one after another. -/
def keepSentN (sent : Nat) : Nat → KeepState → KeepState
  | 0, s => s
  | n + 1, s => keepSent sent (keepSentN sent n s)

theorem keepSent_of_kept (sent : Nat) (s : KeepState) (h : s.kept = true) : keepSent sent s = s := by
  simp [keepSent, h]

theorem keepSent_kept (sent : Nat) (s : KeepState) : (keepSent sent s).kept = true := by
  unfold keepSent
  split <;> simp_all

theorem keepSentN_kept (sent n : Nat) (s : KeepState) : (keepSentN sent (n + 1) s).kept = true := by
  rw [keepSentN]
  exact keepSent_kept sent _

theorem keepSent_zero_adds (s : KeepState) : (keepSent 0 s).adds = s.adds := by
  unfold keepSent
  split <;> simp

/-- After `n + 1` calls, `keepSent` has added the native coin once when value is sent (a uint256 above 0), and never otherwise. -/
theorem the_sent_coin_is_kept_once (sent n : Nat) :
    (keepSentN sent (n + 1) freshKeep).adds = if 0 < sent ∧ sent < 2 ^ 256 then 1 else 0 := by
  induction n with
  | zero => simp [keepSentN, keepSent, freshKeep]
  | succ n ih =>
    rw [keepSentN, keepSent_of_kept sent _ (keepSentN_kept sent n freshKeep)]
    exact ih

/-- With no sent coin, any number of calls adds nothing. -/
theorem nothing_is_kept_when_nothing_is_sent (n : Nat) : (keepSentN 0 n freshKeep).adds = 0 := by
  induction n with
  | zero => rfl
  | succ n ih =>
    rw [keepSentN, keepSent_zero_adds]
    exact ih

/-- The statements of `StepCall.kt` and `SwapRouterSteps.kt` that the model above transcribes: `keepSent` with its KDoc, the `sentKept`
declaration with its initial value, `inner` (the call a router call makes inside a multicall, which sends no coin), and the two
statements of `describe` that stop an unapproved call and keep the sent coin. -/
def keepSentKt : String := wholeLines ("\n".intercalate [
  "    /**",
  "     * The native coin sent with the call is in the router until a step spends or takes it out. A router step calls this first; a call",
  "     * inside another sends none. It adds the native coin the first time and nothing after.",
  "     */",
  "    fun keepSent() {",
  "        if (sentKept) return",
  "        sentKept = true",
  "        // A native amount wider than a uint256 is no amount a call can send, so the call is unreadable.",
  "        require(sent.bitLength() <= UINT256_BYTES * Byte.SIZE_BITS) { \"$sent is not a uint256\" }",
  "        if (sent.signum() > 0) router.keep(NATIVE_COIN)",
  "    }"])

def sentKeptKt : String := wholeLines "    private var sentKept = false"

def innerKt : String := wholeLines ("\n".intercalate [
  "    /**",
  "     * The call [call] that the same contract makes, read from a bytes value of this one ([StepValue.call]), sharing what the steps so far",
  "     * left in the router. Its arguments are the values decoded from that bytes value, and it sends no native coin.",
  "     */",
  "    fun inner(call: StepLedger.InnerCall): StepCall =",
  "        StepCall(registry, network, contract, from, BigInteger.ZERO, caller, router, ledger, call.arguments)"])

def describeKeepKt : String := wholeLines ("\n".intercalate [
  "        if (call.chainId != MAINNET || call.contract != ROUTER) return null",
  "        call.keepSent()"])

def keepPieces : List (String × Option String × String) :=
  [(stepCallKt, none, keepSentKt), (stepCallKt, none, sentKeptKt), (stepCallKt, none, innerKt),
   (kt, some describeHead, describeKeepKt)]

/- Fails unless each piece above occurs once outside comments, inside the declaration it names (`pinCheck`), so a change to any of them
must change the model above, and then the theorems must still go through. -/
#eval show IO Unit from do
  for (file, within, kotlin) in keepPieces do
    match pinCheck file within kotlin (← IO.FS.readFile file) with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/SwapRouterSteps.lean proves."
