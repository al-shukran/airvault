/-!
# FS-660 property 3: a router command is read whole or not at all (#2558)

A Universal Router command is read inside `StepCall.nested` (`stepOf` in `UniversalRouterSteps.kt`). While it is read, its
describer adds tokens to and removes tokens from the call's held set (`StepCall.RouterHeld`: the names of the tokens the steps may
leave in the router, and the flag `overflow`, set when a step needs room for more than `SLOTS` of them). When the command is then
not read (its input does not decode, the describer returns null or a `Step.Unread`, or it throws a `RuntimeException`), the command
is shown as raw input, and what it did to the held set must not count: `StepCall.nested` takes a mark of the held set before the
command and puts it back. This file proves:

- `unread_command_leaves_the_held_set`: for every held set and every describer, whatever it does to the held set, a command that is
  not read leaves the held set and its overflow flag exactly as they were before the command.
- `read_command_keeps_its_changes`: a command that is read keeps every change its describer made.
- `rollBack_of_mark`: `RouterHeld.rollBack` of the mark of a held set gives that held set back, whatever it became since; so a nested
  read inside a read is covered too.
- `command_throws_only_other` and `described_escapes_only_other` (#2573): the read of a command throws only what is not a
  `RuntimeException`, and only such a throw leaves `CallSteps.describe`, which then shows no steps.
- `commandValues_nodup` (#2573): no two commands of one router call share a command value.

The model is the two fields of `RouterHeld`: `tokens`, a `LinkedHashSet` read here as the list of its names in the order they were
added, and `overflow`.

Trusted base, not proved here: the Kotlin semantics of `LinkedHashSet` (`toList` gives its names in the order they were added,
`clear` empties it, and `+=` of a list of distinct names adds them in that order); that only `RouterHeld`'s own methods change its
fields (`tokens` is private and `overflow` has a private setter, COMPILED); that a describer reaches the held set only through its
`StepCall` (`RouterHeld` is private to `StepCall`, COMPILED); and the JVM's exception semantics: a `catch (e: RuntimeException)`
catches exactly the throwables whose class extends `RuntimeException` (`require`, `check`, `checkNotNull`, an index past the end
and a failed cast all throw one), and a throwable no `catch` on the way matches leaves every frame it passes, so an `Error` or a
checked exception thrown in a describer leaves the review, which `guardedDecode` turns into a refusal (section "The catches a throw
passes", pinned); and that a JVM constructor call returns an object distinct from every object made before it.

The last command of this file checks, with the shared `pinCheck` (#2328), that the Kotlin still holds each transcribed piece:
the whole of `RouterHeld`, so no other method of it can change its fields; `StepCall.nested` and `StepLedger.nested`; the only
call of `rollBack`; and the read of a command in `stepOf`, whose null, unread and thrown outcomes all reach the rollback.

Check, from `islands/`: `lean lean/UnreadRollback.lean`. Core Lean 4 only; no Mathlib.
-/

set_option warningAsError true

namespace UnreadRollback

/-! ## The held set -/

/-- The fields of `RouterHeld`: the names of the tokens held, in the order they were added, and the overflow flag. -/
structure Held where
  tokens : List String
  overflow : Bool
deriving DecidableEq, Repr

/-- `RouterHeld.SLOTS`. -/
def SLOTS : Nat := 8

/-- `RouterHeld.keep`: a name already held changes nothing; a new one is added, or sets `overflow` when `SLOTS` names are held. -/
def keep (token : String) (g : Held) : Held :=
  if token ∈ g.tokens then g
  else if g.tokens.length = SLOTS then { g with overflow := true } else { g with tokens := g.tokens ++ [token] }

/-- `RouterHeld.empty`: the name is no longer held. -/
def empty (token : String) (g : Held) : Held := { g with tokens := g.tokens.erase token }

/-- `RouterHeld.Mark`, which `RouterHeld.mark` takes: the names held and the overflow flag. -/
structure Mark where
  tokens : List String
  overflow : Bool

/-- `RouterHeld.mark`: `Mark(tokens.toList(), overflow)`. -/
def mark (g : Held) : Mark := ⟨g.tokens, g.overflow⟩

/-- `RouterHeld.rollBack`: `tokens` cleared and given the names of the mark, and `overflow` set to the flag of the mark, whatever the
held set holds now. -/
def rollBack (m : Mark) (_ : Held) : Held := ⟨m.tokens, m.overflow⟩

/-- How a piece of Kotlin that touches the held set ends: it returns a value (`some`) or null (`none`) with the held set it leaves, or
it throws with the held set as it was when it threw (a throw undoes nothing). -/
inductive Result (α : Type) where
  | done (value : Option α) (held : Held)
  | threw (held : Held)
deriving DecidableEq

def Result.held : Result α → Held
  | .done _ g => g
  | .threw g => g

/-- `StepLedger.nested(describe)`: it returns what `describe` returns (null when that is null), and rolls back only ledger values,
never the held set. -/
def ledgerNested (r : Result α) : Result α := r

/-- `StepCall.nested(describe)`: the mark of the held set, then `ledger.nested(describe)`; when that is null, `router.rollBack(mark)`
puts the held set back. A throw of `describe` passes through, as no `nested` catches. -/
def nested (d : Held → Result α) (g : Held) : Result α :=
  match ledgerNested (d g) with
  | .done (some v) g' => .done (some v) g'
  | .done none g' => .done none (rollBack (mark g) g')
  | .threw g' => .threw g'

/-- What `decode` gives `stepOf` for one command: a step that is read, or a `Step.Unread`; a null return is `Result.done none`. -/
inductive Decoded where
  | step
  | unread
deriving DecidableEq

/-- The describe `stepOf` passes to `call.nested`: `try { decode(...) } catch (e: RuntimeException) { null }`, then a
`Step.Unread` is null (its warnings kept for the raw line) and any other step is itself. -/
def readCommand (decode : Held → Result Decoded) (g : Held) : Result Unit :=
  match decode g with
  | .done (some .step) g' => .done (some ()) g'
  | .done (some .unread) g' => .done none g'
  | .done none g' => .done none g'
  | .threw g' => .done none g'

/-- The step of one command in `stepOf`: `val step = call.nested { ... }`; the command is shown raw when it is null. -/
def stepOf (decode : Held → Result Decoded) (g : Held) : Result Unit := nested (readCommand decode) g

/-! ## The property -/

/-- `RouterHeld.rollBack` of the mark of a held set gives that held set back exactly, whatever it holds now. -/
theorem rollBack_of_mark (g g' : Held) : rollBack (mark g) g' = g := by
  cases g
  rfl

/-- FS-660 property 3 (#2558): a command that is not read (its describe returns null or a `Step.Unread`, or throws) leaves the held
set and its overflow flag exactly as they were before the command, for every held set and every describer. -/
theorem unread_command_leaves_the_held_set (decode : Held → Result Decoded) (g : Held)
    (hr : ∀ g', decode g ≠ .done (some .step) g') : stepOf decode g = .done none g := by
  unfold stepOf nested ledgerNested readCommand
  cases h : decode g with
  | done v g' =>
    cases v with
    | none => simp [rollBack_of_mark]
    | some d =>
      cases d with
      | step => exact absurd h (hr g')
      | unread => simp [rollBack_of_mark]
  | threw g' => simp [rollBack_of_mark]

/-- A command that is read keeps every change its describe made: nothing is rolled back. -/
theorem read_command_keeps_its_changes (decode : Held → Result Decoded) (g g' : Held) (hs : decode g = .done (some .step) g') :
    stepOf decode g = .done (some ()) g' := by
  simp only [stepOf, nested, ledgerNested, readCommand, hs]

/-- The eight tokens of the case below. -/
def eight : List String := ["t1", "t2", "t3", "t4", "t5", "t6", "t7", "t8"]

/-- The case of `anUnreadCommandLeavesTheHeldSetAsItWas` (`RouterDescribeTest`): eight tokens are held; a V4_SWAP command empties
the first (a SETTLE of all the router holds of it) and then holds an action Lensly does not read, so the command is null. The command
leaves the eight tokens held, so a ninth sets the overflow flag. -/
example :
    let before : Held := ⟨eight, false⟩
    let after := stepOf (fun g => .done none (empty "t1" g)) before
    after = .done none before ∧ (keep "t9" after.held).overflow = true := by decide

/-! ## One command, one command value (#2573)

The ledger compares values by identity (`StepValue` has no `equals`, `LedgerFeed.lean`), so a command value one command marks is not
another command's only when they have two command values. This section proves that no two commands of one router call share a command
value. The Universal Router
describer makes `parts = commands.eachByte()`, one `Value(...)` constructor call per byte (`StepLedger.kt`, inside the pinned `Value`
class), and then, for command `index` of the batch (`Step.Batch.each`, a `mapIndexed`), takes its command value from
`commandType(parts[index], mask)`: `parts[index]` itself, or the first of the two values `parts[index].split(mask)` makes, two more
constructor calls. `stepOf` passes it on as `part`, `decode` hands it to `V4SwapSteps.describe` as `command` for 0x10, and that makes every
`V4Parts` of the command with it. The last command of this file pins each of these lines and checks that `UniversalRouterSteps.kt` calls
`eachByte` once and that the registry calls `V4SwapSteps.describe` and makes a `V4Parts` only there.

The model numbers objects in the order they are made: the JVM makes every object with a constructor call, distinct from every object
made before (trusted), so a later object has a larger number. `ps` are the numbers of the `eachByte` values, all distinct and made
before the batch's counter `c`; each command either takes its own part or, after `m` other objects (the steps of earlier commands),
makes two values by `split` and takes the first. -/

/-- The command value of each command of a router call, in order: command `i` takes `ps[i]`, or, when its byte has flags (`s`), the
first of the two values `split` makes after `m` other objects. -/
def commandValues : List Nat → List (Bool × Nat) → Nat → List Nat
  | p :: ps, (s, m) :: rest, c => if s then (c + m) :: commandValues ps rest (c + m + 2) else p :: commandValues ps rest (c + m)
  | _, _, _ => []

theorem commandValues_from : ∀ (ps : List Nat) (rest : List (Bool × Nat)) (c x : Nat),
    x ∈ commandValues ps rest c → x ∈ ps ∨ c ≤ x
  | p :: ps, (s, m) :: rest, c, x, hx => by
    cases s with
    | true =>
      simp only [commandValues, ite_true, List.mem_cons] at hx
      rcases hx with rfl | hx
      · right; omega
      · rcases commandValues_from ps rest _ x hx with h | h
        · left; exact List.mem_cons_of_mem p h
        · right; omega
    | false =>
      simp only [commandValues, Bool.false_eq_true, ite_false, List.mem_cons] at hx
      rcases hx with rfl | hx
      · left; exact List.mem_cons_self
      · rcases commandValues_from ps rest _ x hx with h | h
        · left; exact List.mem_cons_of_mem p h
        · right; omega
  | [], _, _, _, hx => by simp [commandValues] at hx
  | _ :: _, [], _, _, hx => by simp [commandValues] at hx

/-- No two commands of one router call share a command value. -/
theorem commandValues_nodup : ∀ (ps : List Nat) (rest : List (Bool × Nat)) (c : Nat),
    ps.Nodup → (∀ p ∈ ps, p < c) → (commandValues ps rest c).Nodup
  | p :: ps, (s, m) :: rest, c, hn, hc => by
    rw [List.nodup_cons] at hn
    have hc' : ∀ q ∈ ps, q < c := fun q hq => hc q (List.mem_cons_of_mem p hq)
    have hp := hc p List.mem_cons_self
    cases s with
    | true =>
      simp only [commandValues, ite_true, List.nodup_cons]
      refine ⟨fun hx => ?_, commandValues_nodup ps rest _ hn.2 (fun q hq => by have := hc' q hq; omega)⟩
      rcases commandValues_from ps rest _ _ hx with h | h
      · have := hc' _ h; omega
      · omega
    | false =>
      simp only [commandValues, Bool.false_eq_true, ite_false, List.nodup_cons]
      refine ⟨fun hx => ?_, commandValues_nodup ps rest _ hn.2 (fun q hq => by have := hc' q hq; omega)⟩
      rcases commandValues_from ps rest _ _ hx with h | h
      · exact hn.1 h
      · omega
  | [], _, _, _, _ => by simp [commandValues]
  | _ :: _, [], _, _, _ => by simp [commandValues]

/-! ## What a throw leaves (#2573)

A describer can throw anywhere: `keepSent` refuses a native value wider than 256 bits with `require`, which throws an
`IllegalArgumentException`, and any other code may throw a `RuntimeException`, an `Error` or a checked exception. The registry
package catches only a `RuntimeException`, in `stepOf` and in `CallSteps.describe` (the last command of this file checks that no
other catch exists in it). A throw of any other kind leaves `CallSteps.describe`, which then returns no `ShownSteps`. This section
proves that the read of a command throws only such a throw, and that only such a throw leaves `CallSteps.describe`. -/

/-- A throw, as the catches of the registry package see it: a `RuntimeException`, which the catches of `stepOf` and
`CallSteps.describe` match, or any other throwable (an `Error` or a checked exception), which no catch in the package matches. -/
inductive Thrown where
  | runtime
  | other
deriving DecidableEq

/-- How a piece of a describe ends: it returns, with a value (`true`) or null (`false`), and the held set it leaves, or it throws
`t` with the held set as it was when it threw. -/
inductive Ends where
  | returned (read : Bool) (held : Held)
  | threw (t : Thrown) (held : Held)
deriving DecidableEq

def Ends.held : Ends → Held
  | .returned _ g => g
  | .threw _ g => g

/-- A `Result` of the model above as an `Ends`. -/
def Ends.ofResult : Result Unit → Ends
  | .done (some _) g => .returned true g
  | .done none g => .returned false g
  | .threw g => .threw .runtime g

/-- A describer of a call as it touches the held set: any change of it (`keep`, `empty` or several of them), two pieces one after
the other, a nested read (`StepCall.nested`) whose describe returns a value or null (`read`), the read of a Universal Router
command (`stepOf`), whose describe is read (`read`) or a `Step.Unread` or null, or a throw of either kind. -/
inductive Desc where
  | change (f : Held → Held)
  | seq (first rest : Desc)
  | nested (body : Desc) (read : Bool)
  | command (body : Desc) (read : Bool)
  | throw (t : Thrown)

/-- The held set a describer leaves, and how it ends. A throw stops it. `StepCall.nested` (`nested` above) catches nothing, so any
throw passes through it; `stepOf` catches a `RuntimeException` as null (`readCommand` above), which `nested` then rolls back, and
any other throw leaves it. -/
def Desc.run : Desc → Held → Ends
  | .change f, g => .returned true (f g)
  | .seq a b, g => match a.run g with
    | .returned _ g' => b.run g'
    | .threw t g' => .threw t g'
  | .nested body read, g => match body.run g with
    | .returned _ g' => .ofResult (UnreadRollback.nested (fun _ => .done (if read then some () else none) g') g)
    | .threw t g' => .threw t g'
  | .command body read, g => match body.run g with
    | .returned _ g' => .ofResult (stepOf (fun _ => .done (some (if read then .step else .unread)) g') g)
    | .threw .runtime g' => .ofResult (stepOf (fun _ => .threw g') g)
    | .threw .other g' => .threw .other g'
  | .throw t, g => .threw t g

/-- The read of a Universal Router command throws only what is not a `RuntimeException`: its catch takes every
`RuntimeException` of its describe, and the rollback after it does not throw. -/
theorem command_throws_only_other (body : Desc) (read : Bool) (g g' : Held) (t : Thrown)
    (h : (Desc.command body read).run g = .threw t g') : t = .other := by
  simp only [Desc.run] at h
  split at h
  · cases read <;> simp [stepOf, UnreadRollback.nested, ledgerNested, readCommand, Ends.ofResult] at h
  · simp [stepOf, UnreadRollback.nested, ledgerNested, readCommand, Ends.ofResult] at h
  · simp only [Ends.threw.injEq] at h; exact h.1.symm

/-- A command whose describe is not read, or throws a `RuntimeException` anywhere, nested reads included, returns null with the held
set as it was before the command; only a throw that is not a `RuntimeException` passes it. -/
theorem unread_described_command_leaves_the_held_set (body : Desc) (read : Bool) (g : Held) :
    (Desc.command body read).run g = .returned false g ∨ (Desc.command body read).run g = .returned true (body.run g).held ∨
      ∃ g', (Desc.command body read).run g = .threw .other g' := by
  simp only [Desc.run]
  split
  · rename_i r g' heq
    cases read
    · left; simp [stepOf, UnreadRollback.nested, ledgerNested, readCommand, Ends.ofResult, rollBack_of_mark]
    · right; left; simp [stepOf, UnreadRollback.nested, ledgerNested, readCommand, Ends.ofResult, heq, Ends.held]
  · left; simp [stepOf, UnreadRollback.nested, ledgerNested, readCommand, Ends.ofResult, rollBack_of_mark]
  · right; right; exact ⟨_, rfl⟩

/-- What `CallSteps.describe` gives for a call whose describers run as `d` from the held set `g` of its new `StepCall`: the steps a
describer returned, with the held set `ShownSteps.of` then reads; none (`ShownSteps.of(call, null)`, which is `UNREADABLE` by
`IslandAnswers.lean` `shown_iff`) when the describers return null or one throws a `RuntimeException`; or a throw that leaves it,
which is not a `RuntimeException`. -/
inductive Described where
  | steps (held : Held)
  | unreadable
  | escaped
deriving DecidableEq

def describeCall (d : Desc) (g : Held) : Described :=
  match d.run g with
  | .returned true g' => .steps g'
  | .returned false _ => .unreadable
  | .threw .runtime _ => .unreadable
  | .threw .other _ => .escaped

/-- A throw leaves `CallSteps.describe` only when it is not a `RuntimeException`: then the call has no `ShownSteps`, and the throw
goes on to `review`, whose only catch is of its own `Refusal`, a `RuntimeException`, and on to `guardedDecode`, which refuses
the request as one that could not be reviewed (the last command of this file checks each of these catches). -/
theorem described_escapes_only_other (d : Desc) (g : Held) :
    describeCall d g = .escaped ↔ ∃ g', d.run g = .threw .other g' := by
  unfold describeCall
  split <;> simp_all

end UnreadRollback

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

def stepCallKt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepCall.kt"
def stepLedgerKt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepLedger.kt"
def universalRouterKt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/UniversalRouterSteps.kt"

def callNestedHead : String := "    fun <T : Any> nested(describe: () -> T?): T? {"
def stepOfHead : String :=
  "    private fun stepOf(dialect: Dialect, type: Int, part: StepValue, input: StepValue, call: StepCall): Step {"

/-- The Kotlin the model above transcribes: each file, the declaration the piece must lie in (none: the piece is whole
declarations), and the piece. -/
def transcribed : List (String × Option String × String) := [
  -- The whole of `RouterHeld`: `keep`, `empty`, `mark`, `rollBack` and `Mark` as modelled, and no other method that changes its
  -- fields.
  (stepCallKt, none,
  "    private class RouterHeld {\n" ++
  "        private val tokens = LinkedHashSet<String>()\n" ++
  "\n" ++
  "        /** Whether a step needed room for one more token than [SLOTS]. It stays set, and the call is then unreadable. */\n" ++
  "        var overflow = false\n" ++
  "            private set\n" ++
  "\n" ++
  "        /** [token] may now be in the router. A token beyond [SLOTS] is not added: it sets [overflow]. */\n" ++
  "        fun keep(token: String) {\n" ++
  "            if (token in tokens) return\n" ++
  "            if (tokens.size == SLOTS) overflow = true else tokens += token\n" ++
  "        }\n" ++
  "\n" ++
  "        /** All of [token] leaves the router. */\n" ++
  "        fun empty(token: String) {\n" ++
  "            tokens -= token\n" ++
  "        }\n" ++
  "\n" ++
  "        /** Whether [token] may be in the router. */\n" ++
  "        fun holds(token: String): Boolean = token in tokens\n" ++
  "\n" ++
  "        /** What is held now, which [rollBack] puts back. */\n" ++
  "        fun mark(): Mark = Mark(tokens.toList(), overflow)\n" ++
  "\n" ++
  "        /** Puts back what was held when [mark] was taken, and the overflow flag as it was then. */\n" ++
  "        fun rollBack(mark: Mark) {\n" ++
  "            tokens.clear()\n" ++
  "            tokens += mark.tokens\n" ++
  "            overflow = mark.overflow\n" ++
  "        }\n" ++
  "\n" ++
  "        /** The tokens held and the overflow flag when [mark] took them. */\n" ++
  "        class Mark(val tokens: List<String>, val overflow: Boolean)\n" ++
  "\n" ++
  "        companion object {\n" ++
  "            /** The most different tokens the steps of a call may leave in the router at once. */\n" ++
  "            const val SLOTS = 8\n" ++
  "        }\n" ++
  "    }\n"),
  -- `StepCall.nested`, `nested` above.
  (stepCallKt, none,
  "    fun <T : Any> nested(describe: () -> T?): T? {\n" ++
  "        val mark = router.mark()\n" ++
  "        return ledger.nested(describe) ?: run {\n" ++
  "            router.rollBack(mark)\n" ++
  "            null\n" ++
  "        }\n" ++
  "    }\n"),
  -- The only call of `rollBack` in `StepCall.kt`, inside `StepCall.nested`: no other code puts a mark back.
  (stepCallKt, some callNestedHead, ".rollBack("),
  -- `StepLedger.nested`, `ledgerNested` above: it returns what `describe` returns and touches only the ledger's values.
  (stepLedgerKt, none,
  "    fun <T : Any> nested(describe: () -> T?): T? {\n" ++
  "        val mark = leaves.size\n" ++
  "        return describe() ?: run {\n" ++
  "            leaves.subList(mark, leaves.size).clear()\n" ++
  "            null\n" ++
  "        }\n" ++
  "    }\n"),
  -- The read of a command in `stepOf`, `readCommand` and `stepOf` above: a null, a `Step.Unread` and a thrown `RuntimeException`
  -- are all null for `call.nested`, which then rolls the command back, and a null step is shown raw.
  (universalRouterKt, some stepOfHead,
     "        val step = call.nested {\n" ++
     "            when (val read = try { decode(dialect, type, part, input, call) } catch (e: RuntimeException) { null }) {\n" ++
     "                is Step.Unread -> {\n" ++
     "                    reasons = read.warnings\n" ++
     "                    null\n" ++
     "                }\n" ++
     "                else -> read\n" ++
     "            }\n" ++
     "        }\n" ++
     "        return step ?: line {\n")]

/- Fails the check unless each piece transcribed above occurs exactly once outside comments in its file, inside the declaration
it transcribes (`pinCheck`, #2328): a change to any of it must change its transcription here, and then the proofs above must still
go through. -/
#eval show IO Unit from do
  for (file, within, snippet) in transcribed do
    match pinCheck file within snippet (← IO.FS.readFile file) with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/UnreadRollback.lean proves."

/-! ## The catches a throw passes (#2573)

The section "What a throw leaves" models the catches of the registry package as two, both of a `RuntimeException`. The commands
below check that `CallSteps.describe` is as modelled, and that the registry package holds no other catch. They
also check the way a throw that leaves `CallSteps.describe` takes: its only call is in `EvmReview.kt`'s `whitelisted`, a private
function of the private class `Build`, which only `review` makes; `EvmReview.kt` catches only `review`'s own `Refusal`, a
`RuntimeException`, and the decoding error of `utf8OrNull`, which runs no review; `SignPipeline.prepare` calls `review` and
catches nothing; and `guardedDecode`, which wraps that call in `VaultSignPorts.evmPrepare`, turns every other throw into the
refusal "This Ethereum request could not be reviewed. Nothing was signed." -/

def callStepsKt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/CallSteps.kt"
def registryDir : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry"
def evmReviewKt : String := "../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/EvmReview.kt"
def signPipelineKt : String := "../app/src/main/java/app/lensly/app/sign/SignPipeline.kt"
def vaultSignPortsKt : String := "../app/src/main/java/app/lensly/ui/flow/VaultSignPorts.kt"

def callStepsDescribe : String := "\n".intercalate [
  "        fun describe(",
  "            registry: Registry,",
  "            chainId: Long,",
  "            contract: String,",
  "            selector: String,",
  "            signature: String,",
  "            from: String,",
  "            value: BigInteger,",
  "            params: List<DecodedParam>,",
  "            caller: String = from,",
  "        ): ShownSteps {",
  "            val network = registry.network(chainId) ?: return ShownSteps.UNREADABLE",
  "            // An approved call whose arguments do not have the shape its entry names is unreadable, not a crash in the sign flow.",
  "            val call = try {",
  "                StepCall(registry, network, contract.lowercase(), from.lowercase(), value, params, caller.lowercase())",
  "            } catch (e: RuntimeException) {",
  "                null",
  "            } ?: return ShownSteps.UNREADABLE",
  "            val steps = try {",
  "                UniversalRouterSteps.describe(call, selector.lowercase(), signature)?.let(::CallSteps)",
  "                    ?: SwapRouterSteps.describe(call, selector.lowercase(), signature)?.let(::CallSteps)",
  "                    ?: ProtocolSteps.describe(call, selector.lowercase(), signature)",
  "                    ?: BulkerSteps.describe(call, selector.lowercase(), signature)?.let(::CallSteps)",
  "                    ?: CowSteps.describe(call, selector.lowercase(), signature)",
  "            } catch (e: RuntimeException) {",
  "                null",
  "            }",
  "            return ShownSteps.of(call, steps)",
  "        }"
] ++ "\n"
def reviewDecl : String := "\n".intercalate [
  "    fun review(parsed: ParsedRequest, sender: String, derivationPath: String? = null): EvmReviewResult = try {",
  "        val request = parsed.request",
  "        // The size and origin checks come first, in the order the sign pipeline runs them, so a request is refused for the same reason.",
  "        if (request.signData.size > EthSignRequest.MAX_SIGN_DATA_BYTES) throw Refusal(SIGN_DATA_TOO_LARGE)",
  "        val origin = request.origin",
  "        if (origin != null && !isSingleLinePrintable(origin)) throw Refusal(UNREADABLE_ORIGIN)",
  "        // Typed data is reviewed on the chain its domain names (see reviewChainId). A request that names no chain is refused.",
  "        val chainId = reviewChainId(parsed) ?: throw Refusal(noChainRefusal(parsed))",
  "        EvmReviewResult.Ok(Build(parsed, sender, derivationPath, chainId).build().checked())",
  "    } catch (refusal: Refusal) {",
  "        EvmReviewResult.Refused(refusal.reason, refusal.rows)",
  "    }"
] ++ "\n"
def utf8OrNullDecl : String := "\n".intercalate [
  "private fun utf8OrNull(bytes: ByteArray): String? = try {",
  "    StandardCharsets.UTF_8.newDecoder()",
  "        .onMalformedInput(CodingErrorAction.REPORT)",
  "        .onUnmappableCharacter(CodingErrorAction.REPORT)",
  "        .decode(ByteBuffer.wrap(bytes))",
  "        .toString()",
  "} catch (e: CharacterCodingException) {",
  "    null",
  "}"
] ++ "\n"
def guardedDecodeDecl : String := "\n".intercalate [
  "internal inline fun <T> guardedDecode(failed: T, decode: () -> T): T = try {",
  "    decode()",
  "} catch (e: CancellationException) {",
  "    throw e",
  "} catch (e: WalletUnavailable) {",
  "    throw e",
  "} catch (e: ReviewNotSaved) {",
  "    throw e",
  "} catch (e: Throwable) {",
  "    failed",
  "}"
] ++ "\n"
def evmPrepareGuard : String := "\n".intercalate [
  "        val prepared = guardedDecode(Prepared.Refused(EVM_UNREADABLE)) {",
  "            SignPipeline(RegistryHolder.get(context), parser, settings.proxyPolicy, settings.unknownCallPolicy).prepare(parsed, wallet)",
  "        }"
] ++ "\n"

def buildHead : String := "    private inner class Build("
def whitelistedHead : String :=
  "        private fun whitelisted(contract: String, calldata: ByteArray, value: BigInteger, caller: String = sender): Gap {"
def evmPrepareHead : String :=
  "    private suspend fun evmPrepare(walletId: String, appRequest: AppRequest): AppPrepared = withContext(Dispatchers.IO) {"

/-- The Kotlin the section "What a throw leaves" transcribes, and the path a throw that leaves `CallSteps.describe` takes. -/
def throwPins : List (String × Option String × String) := [
  -- `CallSteps.describe`, `describeCall` above: a `RuntimeException` of a describer is null steps, and `ShownSteps.of` is outside
  -- the catch.
  (callStepsKt, none, callStepsDescribe),
  -- `review` catches only its `Refusal`, which is a `RuntimeException`.
  (evmReviewKt, none, reviewDecl),
  (evmReviewKt, none,
     "    private class Refusal(val reason: String, val rows: List<ReviewRow> = emptyList()) : RuntimeException(reason, null, false, false)\n"),
  -- The other catch of `EvmReview.kt`, around a charset decode only.
  (evmReviewKt, none, utf8OrNullDecl),
  -- The only call of `CallSteps.describe`, in the private `whitelisted` of the private `Build`.
  (evmReviewKt, some "class EvmReviewBuilder(", buildHead ++ "\n"),
  (evmReviewKt, some buildHead, whitelistedHead ++ "\n"),
  (evmReviewKt, some whitelistedHead, "            val steps = CallSteps.describe("),
  (evmReviewKt, some "    fun review(parsed: ParsedRequest, sender: String, derivationPath: String? = null): EvmReviewResult = try {",
     "        EvmReviewResult.Ok(Build(parsed, sender, derivationPath, chainId).build().checked())\n"),
  -- `prepare` calls `review` with no catch, and `evmPrepare` calls `prepare` inside `guardedDecode`.
  (signPipelineKt, some "    fun prepare(parsed: ParsedRequest, wallet: WalletView): Prepared {",
     "        val built = when (val result = reviews.review(parsed, address, path)) {\n"),
  (vaultSignPortsKt, none, guardedDecodeDecl),
  (vaultSignPortsKt, some evmPrepareHead, evmPrepareGuard),
  (vaultSignPortsKt, none,
     "private const val EVM_UNREADABLE = \"This Ethereum request could not be reviewed. Nothing was signed.\"\n")]

/-- The positions at which the name `name` occurs as code in `t`: as a whole word, outside comments, strings and templates. -/
def nameAt (t : PinText) (name : String) : Nat := Id.run do
  let pat := name.toList.toArray
  let ident (k : Nat) : Bool := (t.chars.getD k ' ').isAlphanum || t.chars.getD k ' ' == '_'
  let mut count := 0
  if pat.size > t.chars.size then return 0
  for i in [0:t.chars.size - pat.size + 1] do
    if (List.range pat.size).all (fun k => t.chars[i + k]! == pat[k]! && t.code[i + k]!) && (i == 0 || !ident (i - 1))
        && !ident (i + pat.size) then
      count := count + 1
  return count

/- Fails the check unless each piece above occurs exactly once outside comments in its file, inside the declaration it names;
unless the registry package catches only in the two catches of `CallSteps.describe` and the one of `stepOf`, with no
`runCatching`; unless `EvmReview.kt` holds only the two catches pinned above and `SignPipeline.kt` none; and unless
`CallSteps.describe` is called only once in the shipped Kotlin of the signer module and the app. -/
#eval show IO Unit from do
  for (file, within, snippet) in throwPins do
    match pinCheck file within snippet (← IO.FS.readFile file) with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/UnreadRollback.lean proves."
  let catches : List (String × Nat) := [("CallSteps.kt", 2), ("UniversalRouterSteps.kt", 1)]
  for f in ← System.FilePath.walkDir registryDir do
    if f.extension == some "kt" || f.extension == some "java" then
      let code := pinScan (← IO.FS.readFile f)
      let expected := (catches.lookup (f.fileName.getD "")).getD 0
      unless nameAt code "catch" == expected && nameAt code "runCatching" == 0 do
        throw <| IO.userError s!"{f}: the registry package catches only in CallSteps.describe (2) and stepOf (1), which lean/UnreadRollback.lean proves."
  for (file, expected) in [(evmReviewKt, 2), (signPipelineKt, 0)] do
    let code := pinScan (← IO.FS.readFile file)
    unless nameAt code "catch" == expected && nameAt code "runCatching" == 0 do
      throw <| IO.userError s!"{file}: holds a catch that lean/UnreadRollback.lean does not list."
  let mut calls := 0
  for dir in ["../chains/evm/signer/src/main", "../app/src/main"] do
    for f in ← System.FilePath.walkDir dir do
      if f.extension == some "kt" || f.extension == some "java" then
        calls := calls + nameAt (pinScan (← IO.FS.readFile f)) "CallSteps.describe"
  unless calls == 1 do
    throw <| IO.userError s!"CallSteps.describe is called {calls} times in the shipped code, not once (in EvmReview.kt's whitelisted), which lean/UnreadRollback.lean proves."

/-! ## One command, one command value: the pins (#2573)

The lines the section "One command, one command value" reads, from `eachByte` to the `V4Parts` of each action. -/

def stepKt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/Step.kt"
def v4SwapStepsKt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/V4SwapSteps.kt"
def routerEffectKt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/RouterEffect.kt"
def urDescribeHead : String := "    fun describe(call: StepCall, selector: String, signature: String): Step? {"
def urDecodeHead : String :=
  "    private fun decode(dialect: Dialect, type: Int, part: StepValue, input: StepValue, call: StepCall): Step? = when (type) {"
def v4DescribeHead : String := "    fun describe(command: StepValue, input: StepValue, call: StepCall, periphery: Periphery): Step? {"
def commandTypeDecl : String := "\n".intercalate [
  "    private fun commandType(part: StepValue, mask: Int): StepValue {",
  "        if (part.peekWord().toInt() and mask.inv() == 0) return part",
  "        val (type, flags) = part.split(BigInteger.valueOf(mask.toLong()))",
  "        flags.exempt(commandFlagsExemption())",
  "        return type",
  "    }"
] ++ "\n"
def eachByteDecl : String := "\n".intercalate [
  "        fun eachByte(): List<Value> =",
  "            peekBytes().map { Value(ledger, AbiValue.Word(\"%064x\".format(it.toInt() and BYTE_MASK)), topLevel = false, decodedFrom = this) }"
] ++ "\n"
def splitDecl : String := "\n".intercalate [
  "        fun split(mask: BigInteger): Pair<Value, Value> {",
  "            val word = peekWord()",
  "            fun part(bits: BigInteger) = Value(ledger, AbiValue.Word(\"%064x\".format(bits)), topLevel = false, decodedFrom = this)",
  "            return part(word.and(mask)) to part(word.andNot(mask))",
  "        }"
] ++ "\n"

/-- The positions at which `name` occurs as code in `t` as a whole word directly followed by `(`: a call or a constructor call, or a
declaration's header. -/
def callsAt (t : PinText) (name : String) : Nat := Id.run do
  let pat := name.toList.toArray
  let ident (k : Nat) : Bool := (t.chars.getD k ' ').isAlphanum || t.chars.getD k ' ' == '_'
  let mut count := 0
  if pat.size + 1 > t.chars.size then return 0
  for i in [0:t.chars.size - pat.size] do
    if (List.range pat.size).all (fun k => t.chars[i + k]! == pat[k]! && t.code[i + k]!) && (i == 0 || !ident (i - 1))
        && t.chars[i + pat.size]! == '(' then
      count := count + 1
  return count

def commandPins : List (String × Option String × String) := [
  (universalRouterKt, some urDescribeHead,
     "        val parts = commands.eachByte()\n" ++
     "        return Step.Batch.each(inputs) { index, input ->\n" ++
     "            val command = parts[index].peekWord().toInt()\n" ++
     "            val type = commandType(parts[index], dialect.mask)\n" ++
     "            val step = stepOf(dialect, command and dialect.mask, type, input, call)\n"),
  (stepKt, none, "            fun each(values: List<StepValue>, describe: (Int, StepValue) -> Step): Batch = Batch(values.mapIndexed(describe))\n"),
  (universalRouterKt, none, commandTypeDecl),
  (universalRouterKt, some stepOfHead,
     "            when (val read = try { decode(dialect, type, part, input, call) } catch (e: RuntimeException) { null }) {\n"),
  (universalRouterKt, some urDecodeHead,
     "        0x10 -> V4SwapSteps.describe(part, input, call, V4_PERIPHERIES.getValue(call.chainId to call.contract))\n"),
  (v4SwapStepsKt, some v4DescribeHead,
     "        val steps = params.mapIndexed { index, param -> action(V4Parts(command, parts[index]), param, call, periphery) ?: return null }\n"),
  (routerEffectKt, none, "internal class V4Parts(val command: StepValue, val action: StepValue)\n"),
  (stepLedgerKt, none, eachByteDecl),
  (stepLedgerKt, none, splitDecl)]

/-! Fails unless each pin holds; unless `UniversalRouterSteps.kt` names `eachByte` once, `commandType` twice (its declaration and its
call) and `stepOf` twice; and unless the registry package names `V4SwapSteps.describe` once and makes a `V4Parts` once (`V4Parts(`
twice, with the class header). -/
#eval show IO Unit from do
  for (file, within, snippet) in commandPins do
    match pinCheck file within snippet (← IO.FS.readFile file) with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/UnreadRollback.lean proves."
  let ur := pinScan (← IO.FS.readFile universalRouterKt)
  for (name, expected) in [("eachByte", 1), ("commandType", 2), ("stepOf", 2)] do
    unless nameAt ur name == expected do
      throw <| IO.userError s!"UniversalRouterSteps.kt names `{name}` {nameAt ur name} times, not {expected}, which lean/UnreadRollback.lean proves."
  let mut describes := 0
  let mut parts := 0
  for f in ← System.FilePath.walkDir registryDir do
    if f.extension == some "kt" || f.extension == some "java" then
      let code := pinScan (← IO.FS.readFile f)
      describes := describes + nameAt code "V4SwapSteps.describe"
      parts := parts + callsAt code "V4Parts"
  unless describes == 1 && parts == 2 do
    throw <| IO.userError s!"the registry names V4SwapSteps.describe {describes} times and V4Parts( {parts} times, not 1 and 2, which lean/UnreadRollback.lean proves."
