/-!
# FS-660: the Kotlin mapping of the step answer

The step check answers Kotlin with a 32-bit number through JNI (`islands/src/jni.rs`, whose Kani proofs show the export returns the
island's answer with the same bits). Kotlin reads the answer only through `StepsVerdict.of` of `Islands.kt`
(`core/islands/src/main/kotlin/app/airvault/core/islands/Islands.kt`). The JNI method is private to `Islands`, so no other Kotlin code
sees the number (COMPILED). This file proves:

- `shown_iff_zero`: the steps are `Shown` exactly when the island answers 0, which `steps::check` answers exactly when every condition
  of FS-660 POST-1 to POST-4 holds (Kani, `zero_exactly_when_every_condition_holds`).
- `shown_iff`: `ShownSteps.of` shows a call as described exactly when a describer produced its steps, the step verdict is `Shown` and
  the held set did not overflow (`StepCall.routerOverflows`); `unreadable_when_the_answer_is_not_zero` and
  `unreadable_when_the_held_set_overflows` give the unreadable line for every other case.

A Kotlin `Int` has the bits of the `u32` the island answers (`as i32` keeps them), so the transcription uses `UInt32`, and `== 0`
compares the same bits with zero. The last command of this file checks, with the shared `pinCheck` (#2328), that the Kotlin files still
hold each transcribed piece exactly once outside comments. The pins also cover the function that calls `StepsVerdict.of`
(`stepsVerdict`), `StepCall.routerOverflows`, the whole of `ShownSteps.of`, the `UNREADABLE` value and the private constructor of
`ShownSteps`, so a change to any of them fails the check.

Check, from `islands/`: `lean lean/IslandAnswers.lean`. Core Lean 4 only (`scripts/ci/run-step.sh` pins the release); no Mathlib.
-/

set_option warningAsError true

/-! ## The Kotlin mapping, as `Islands.kt` and `CallSteps.kt` write it -/

/-- `StepsVerdict` of `Islands.kt`. -/
inductive StepsVerdict where
  | shown
  | refused (reasons : UInt32)

/-- `StepsVerdict.of`. -/
def stepsVerdictOf (answer : UInt32) : StepsVerdict := if answer == 0 then .shown else .refused answer

/-- The result of `ShownSteps.of` in `CallSteps.kt`: the call is shown as described, or it is the unreadable line and no steps. -/
inductive ShownSteps where
  | shown
  | unreadable

/-- `ShownSteps.of`: a call is shown as described only when the held set did not overflow (`overflows`, `call.routerOverflows()`), the
step verdict is `Shown` and a describer produced its steps (`hasSteps`); every other case is the unreadable line. -/
def shownStepsOf (hasSteps : Bool) (verdict : StepsVerdict) (overflows : Bool) : ShownSteps :=
  if overflows then .unreadable else
    match verdict with
    | .refused _ => .unreadable
    | .shown => if hasSteps then .shown else .unreadable

/-! ## The proofs -/

/-- The steps are shown exactly when the island answers 0. -/
theorem shown_iff_zero (answer : UInt32) : stepsVerdictOf answer = .shown ↔ answer = 0 := by
  unfold stepsVerdictOf
  by_cases h : answer = 0 <;> simp [h]

/-- `ShownSteps.of` shows the call as described exactly when a describer produced its steps, the step verdict is `Shown` and the held
set did not overflow. -/
theorem shown_iff (hasSteps : Bool) (verdict : StepsVerdict) (overflows : Bool) :
    shownStepsOf hasSteps verdict overflows = .shown ↔ hasSteps = true ∧ verdict = .shown ∧ overflows = false := by
  cases overflows <;> cases verdict <;> cases hasSteps <;> simp [shownStepsOf]

/-- An island step answer other than 0 is refused, so the call is the unreadable line whatever the held set and the steps. -/
theorem unreadable_when_the_answer_is_not_zero (hasSteps overflows : Bool) (answer : UInt32) (h : answer ≠ 0) :
    shownStepsOf hasSteps (stepsVerdictOf answer) overflows = .unreadable := by
  have refused : stepsVerdictOf answer = .refused answer := by
    unfold stepsVerdictOf
    simp [h]
  rw [refused]
  cases overflows <;> rfl

/-- A call whose steps may leave more different tokens in the router than the held set holds is the unreadable line, whatever the step
verdict and the steps. -/
theorem unreadable_when_the_held_set_overflows (hasSteps : Bool) (verdict : StepsVerdict) :
    shownStepsOf hasSteps verdict true = .unreadable := rfl

/-! ## The pins -/

/-- The Kotlin lines transcribed above, verbatim. -/
def transcribed : List (String × String) := [
  ("../core/islands/src/main/kotlin/app/airvault/core/islands/Islands.kt", "        internal fun of(answer: Int): StepsVerdict = if (answer == 0) Shown else Refused(answer)
"),
  ("../core/islands/src/main/kotlin/app/airvault/core/islands/Islands.kt", "    fun stepsVerdict(
        decoded: IntArray,
        consumed: IntArray,
        exempt: IntArray,
        lineCount: Int,
        warningCount: Int,
        described: Boolean,
    ): StepsVerdict = StepsVerdict.of(stepsCheck(decoded, consumed, exempt, lineCount, warningCount, described))
"),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepCall.kt", "    internal fun routerOverflows(): Boolean = router.overflow
"),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/CallSteps.kt", "        internal fun of(call: StepCall, steps: CallSteps?): ShownSteps {
            val verdict = call.ledger.verdict(
                described = steps != null,
                lineCount = steps?.lines?.size ?: 0,
                // An unread command is one warning for the island, even though the review shows it apart from [CallSteps.warnings].
                warningCount = steps?.let { it.warnings.size + it.unreadCommands.size } ?: 0,
                shown = steps?.shown.orEmpty(),
            )
            if (call.routerOverflows()) return UNREADABLE
            when (verdict) {
                is StepsVerdict.Refused -> return UNREADABLE
                StepsVerdict.Shown -> {}
            }
            if (steps == null) return UNREADABLE
            return ShownSteps(steps, call.ledger.unshownRows(), described = steps.lines.isNotEmpty())
        }
"),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/CallSteps.kt", "        val UNREADABLE =
            ShownSteps(CallSteps(line { text(UNREADABLE_CALL) }), emptyList(), described = false)
"),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/CallSteps.kt", "class ShownSteps private constructor(
")]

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

/- Fails the check unless each piece transcribed above occurs exactly once outside comments in its file, as a whole declaration
(`pinCheck`, #2328): a change to any of it must change its transcription here, and then its proof must still go through, and a stray
copy in a comment or in another declaration does not satisfy it. -/
#eval show IO Unit from do
  for (file, text) in transcribed do
    match pinCheck file none text (← IO.FS.readFile file) with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/IslandAnswers.lean proves."
