/-!
# FS-660 property 3: a router command is read whole or not at all (#2558)

A Universal Router command is read inside `StepCall.nested` (`stepOf` in `UniversalRouterSteps.kt`). While it is read, its
describer appends router ops to the call's router log (`StepCall.RouterLog`), one for each readable action of a V4_SWAP. When the
command is then not read (its input does not decode, the describer returns null or a `Step.Unread`, or it throws a
`RuntimeException`), the command is shown as raw input, and its ops must not count: `StepCall.nested` takes a mark of the log
before the command and cuts the log back to it. This file proves:

- `unread_command_leaves_the_log`: for every log and every describer that only appends to the log (`Grows`), a command that is not
  read leaves the log exactly as it was before the command: the same op kinds, tokens, flags and amount bytes, list by list,
  wherever its first unread action stands and also when an op was half appended (an amount `toUint256` refuses throws after the
  kind, token and flag are appended).
- `read_command_keeps_its_ops`: a command that is read keeps every op its describer appended.
- `every_program_grows`: every describer that reaches the log only through `RouterLog.append`, `StepCall.nested` and throws, in
  any order and nested to any depth (`Prog`), only appends to the log, so the first theorem holds for each of them.
- `rollBack_of_grows`: `RouterLog.rollBack` of the mark of a log, on any log that grew from it, gives that log back, and
  `nested_grows`: a nested read only appends, so a read inside a read is covered too.
- `described_steps_read_a_whole_log` (#2573): when a describer throws anywhere, a `toUint256` refusal in the middle of
  `RouterLog.append` included, the log of every call whose steps `CallSteps.describe` returns holds only whole ops; and
  `described_escapes_only_other`: only a throw no catch of the registry package matches leaves `CallSteps.describe`.
- `commandValues_nodup` (#2573): no two commands of one router call share a command value, so `v4Debt`, which compares them by
  identity, never reads one V4_SWAP command's debt for another.

The model is the four lists of `RouterLog` that `report` passes to the island: `kinds`, `tokens`, `flags` and the bytes of
`amounts`. The token numbering (`ids`) is not rolled back: a number given in a rolled-back command names no op left in the log,
and the island compares token numbers only with each other (`islands/src/router.rs`), so it changes no report.

Trusted base, not proved here: the Kotlin semantics of `ArrayList.subList(from, size).clear()` (keeps the first `from` items, and
throws when `from` is past the end), `ByteArray.copyOf(n)` (the first `n` bytes, padded with zeros), `ByteArrayOutputStream`
(`reset` empties it, `write` appends, `size` and `toByteArray` read it); that only `RouterLog`'s own methods touch its private
lists (COMPILED); that a describer reaches the log only through its `StepCall` (`RouterLog` is private to `StepCall`, COMPILED);
and the JVM's exception semantics: a `catch (e: RuntimeException)` catches exactly the throwables whose class extends
`RuntimeException` (`require`, `check`, `checkNotNull`, an index past the end and a failed cast all throw one), and a throwable no
`catch` on the way matches leaves every frame it passes, so an `Error` or a checked exception thrown in a describer leaves the
review, which `guardedDecode` turns into a refusal (section "The catches a throw passes", pinned); and that a JVM constructor call
returns an object distinct from every object made before it.

The last command of this file checks, with the shared `pinCheck` (#2328), that the Kotlin still holds each transcribed piece:
the whole of `RouterLog`, so no other method of it can change the lists; `StepCall.nested` and `StepLedger.nested`; the only
call of `rollBack`; and the read of a command in `stepOf`, whose null, unread and thrown outcomes all reach the rollback.

Check, from `islands/`: `lean lean/UnreadRollback.lean`. Core Lean 4 only; no Mathlib.
-/

set_option warningAsError true

namespace UnreadRollback

/-! ## The router log -/

/-- The lists of `RouterLog` that `report` passes to the island: one kind, token number and flag per op, and the 32-byte words of
the amounts, one after another. -/
structure Log where
  kinds : List Nat
  tokens : List Nat
  flags : List Nat
  amounts : List Nat
deriving DecidableEq, Repr

/-- `RouterLog.Mark`, which `RouterLog.mark` takes: the length of each list. -/
structure Mark where
  kinds : Nat
  tokens : Nat
  flags : Nat
  amounts : Nat

/-- `RouterLog.mark`: `Mark(kinds.size, tokens.size, flags.size, amounts.size())`. -/
def mark (g : Log) : Mark := ⟨g.kinds.length, g.tokens.length, g.flags.length, g.amounts.length⟩

/-- `l.subList(n, l.size).clear()`: the first `n` items, or a throw (none) when `n` is past the end. -/
def cut (l : List Nat) (n : Nat) : Option (List Nat) := if n ≤ l.length then some (l.take n) else none

/-- `ByteArray.copyOf(n)`: the first `n` bytes, padded with zeros up to `n`. -/
def copyOf (b : List Nat) (n : Nat) : List Nat := b.take n ++ List.replicate (n - b.length) 0

/-- `RouterLog.rollBack`: each list cut back to its length in the mark, and `amounts` reset and written with the first
`mark.amounts` bytes it held; none when a `subList` throws. -/
def rollBack (m : Mark) (g : Log) : Option Log := do
  let kinds ← cut g.kinds m.kinds
  let tokens ← cut g.tokens m.tokens
  let flags ← cut g.flags m.flags
  pure ⟨kinds, tokens, flags, copyOf g.amounts m.amounts⟩

/-- How a piece of Kotlin that touches the log ends: it returns a value (`some`) or null (`none`) with the log it leaves, or it
throws with the log as it was when it threw (the lists are not undone by the throw). -/
inductive Result (α : Type) where
  | done (value : Option α) (log : Log)
  | threw (log : Log)
deriving DecidableEq

def Result.log : Result α → Log
  | .done _ g => g
  | .threw g => g

/-- `RouterLog.append` of an op whose kind, token number and flag are `kind`, `token` and `flag`, and whose amount's word is
`word`: `none` when `toUint256` refuses the amount and throws, after the first three lists were appended to. -/
def append (kind token flag : Nat) (word : Option (List Nat)) (g : Log) : Result Unit :=
  let g₁ : Log := ⟨g.kinds ++ [kind], g.tokens ++ [token], g.flags ++ [flag], g.amounts⟩
  match word with
  | some w => .done (some ()) ⟨g₁.kinds, g₁.tokens, g₁.flags, g₁.amounts ++ w⟩
  | none => .threw g₁

/-- `StepLedger.nested(describe)`: it returns what `describe` returns (null when that is null), and rolls back only ledger values,
never the router log. -/
def ledgerNested (r : Result α) : Result α := r

/-- `StepCall.nested(describe)`: the mark of the log, then `ledger.nested(describe)`; when that is null, `router.rollBack(mark)`
cuts the log back (a throw of `rollBack` is a throw). A throw of `describe` passes through, as no `nested` catches. -/
def nested (d : Log → Result α) (g : Log) : Result α :=
  match ledgerNested (d g) with
  | .done (some v) g' => .done (some v) g'
  | .done none g' => match rollBack (mark g) g' with
    | some g'' => .done none g''
    | none => .threw g'
  | .threw g' => .threw g'

/-- What `decode` gives `stepOf` for one command: a step that is read, or a `Step.Unread`; a null return is `Result.done none`. -/
inductive Decoded where
  | step
  | unread
deriving DecidableEq

/-- The describe `stepOf` passes to `call.nested`: `try { decode(...) } catch (e: RuntimeException) { null }`, then a
`Step.Unread` is null (its warnings kept for the raw line) and any other step is itself. -/
def readCommand (decode : Log → Result Decoded) (g : Log) : Result Unit :=
  match decode g with
  | .done (some .step) g' => .done (some ()) g'
  | .done (some .unread) g' => .done none g'
  | .done none g' => .done none g'
  | .threw g' => .done none g'

/-- The step of one command in `stepOf`: `val step = call.nested { ... }`; the command is shown raw when it is null. -/
def stepOf (decode : Log → Result Decoded) (g : Log) : Result Unit := nested (readCommand decode) g

/-! ## Growth: a log only grows while a command is read -/

/-- Each list of `g'` starts with the same list of `g`. -/
def Grows (g g' : Log) : Prop :=
  g.kinds <+: g'.kinds ∧ g.tokens <+: g'.tokens ∧ g.flags <+: g'.flags ∧ g.amounts <+: g'.amounts

theorem grows_refl (g : Log) : Grows g g :=
  ⟨List.prefix_refl _, List.prefix_refl _, List.prefix_refl _, List.prefix_refl _⟩

theorem grows_trans {a b c : Log} (h₁ : Grows a b) (h₂ : Grows b c) : Grows a c :=
  ⟨h₁.1.trans h₂.1, h₁.2.1.trans h₂.2.1, h₁.2.2.1.trans h₂.2.2.1, h₁.2.2.2.trans h₂.2.2.2⟩

/-- A piece of Kotlin that only appends to the log, whatever log it starts from and however it ends. -/
def Growing (d : Log → Result α) : Prop := ∀ g, Grows g (d g).log

theorem cut_of_prefix {l l' : List Nat} (h : l <+: l') : cut l' l.length = some l := by
  have ht := List.prefix_iff_eq_take.1 h
  simp only [cut, h.length_le, ↓reduceIte]
  exact congrArg some ht.symm

theorem copyOf_of_prefix {b b' : List Nat} (h : b <+: b') : copyOf b' b.length = b := by
  have ht := List.prefix_iff_eq_take.1 h
  have hn : b.length - b'.length = 0 := Nat.sub_eq_zero_of_le h.length_le
  simp only [copyOf, hn, List.replicate_zero, List.append_nil]
  exact ht.symm

/-- `RouterLog.rollBack` of the mark of a log, on any log that grew from it, gives that log back exactly. -/
theorem rollBack_of_grows {g g' : Log} (h : Grows g g') : rollBack (mark g) g' = some g := by
  obtain ⟨hk, ht, hf, ha⟩ := h
  simp only [rollBack, mark, cut_of_prefix hk, cut_of_prefix ht, cut_of_prefix hf, copyOf_of_prefix ha]
  rfl

theorem append_grows (kind token flag : Nat) (word : Option (List Nat)) : Growing (append kind token flag word) := by
  intro g
  cases word with
  | some w =>
    exact ⟨List.prefix_append _ _, List.prefix_append _ _, List.prefix_append _ _, List.prefix_append _ _⟩
  | none =>
    exact ⟨List.prefix_append _ _, List.prefix_append _ _, List.prefix_append _ _, List.prefix_refl _⟩

/-- A nested read only appends to the log: what it keeps grew from the log it started from, and what it rolls back is that log. -/
theorem nested_grows {d : Log → Result α} (hd : Growing d) : Growing (nested d) := by
  intro g
  have h := hd g
  unfold nested ledgerNested
  split
  · rename_i heq; rw [heq] at h; exact h
  · rename_i g' heq
    rw [heq] at h
    rw [rollBack_of_grows (g' := g') h]
    exact grows_refl g
  · rename_i heq; rw [heq] at h; exact h

theorem readCommand_grows {decode : Log → Result Decoded} (hd : Growing decode) : Growing (readCommand decode) := by
  intro g
  have h := hd g
  unfold readCommand
  split <;> (rename_i heq; rw [heq] at h; exact h)

/-- Each command of a call is read by `stepOf` in turn, and each only appends to the log, so the mark the next command takes is
valid however the commands before it were read. -/
theorem stepOf_grows {decode : Log → Result Decoded} (hd : Growing decode) : Growing (stepOf decode) :=
  nested_grows (readCommand_grows hd)

/-! ## The property -/

/-- FS-660 property 3 (#2558): a command that is not read (its describe returns null or a `Step.Unread`, or throws) leaves the
router log exactly as it was before the command, for every log and every describer that only appends to it. -/
theorem unread_command_leaves_the_log (decode : Log → Result Decoded) (hd : Growing decode) (g : Log)
    (hr : ∀ g', decode g ≠ .done (some .step) g') : stepOf decode g = .done none g := by
  have h := hd g
  unfold stepOf nested ledgerNested readCommand
  split
  · rename_i v g' heq
    split at heq
    · rename_i g₁ h₁; exact absurd h₁ (hr g₁)
    all_goals simp at heq
  · rename_i g' heq
    have hg : Grows g g' := by
      split at heq <;> (rename_i heq'; rw [heq'] at h; simp only [Result.done.injEq] at heq) <;> simp_all [Result.log]
    rw [rollBack_of_grows hg]
  · rename_i g' heq
    split at heq <;> simp at heq

/-- A command that is read keeps every op its describe appended: nothing is rolled back. -/
theorem read_command_keeps_its_ops (decode : Log → Result Decoded) (g g' : Log) (hs : decode g = .done (some .step) g') :
    stepOf decode g = .done (some ()) g' := by
  simp only [stepOf, nested, ledgerNested, readCommand, hs]

/-- The case of #2558: a log that holds the KEEP of 100 USDC (kind 1, token 1), then a V4_SWAP whose readable SETTLE appends a
SPEND_UP_TO (kind 7) of 100 USDC before an action Lensly does not read makes the command null. The command leaves the log as it was. -/
example :
    let before : Log := ⟨[1], [1], [0], List.replicate 31 0 ++ [100]⟩
    stepOf (fun g => match append 7 1 0 (some (List.replicate 31 0 ++ [100])) g with
      | .done _ g' => .done none g'
      | .threw g' => .threw g') before = .done none before := by decide

/-! ## Every describer only appends -/

/-- A describer as it touches the router log: an append of one op, two pieces one after the other, a nested read whose describe
returns a value or null (`read`), or a throw. -/
inductive Prog where
  | append (kind token flag : Nat) (word : Option (List Nat))
  | seq (first rest : Prog)
  | nested (body : Prog) (read : Bool)
  | throw

/-- The log a describer leaves, and how it ends. A throw stops it; a nested read catches nothing. -/
def Prog.run : Prog → Log → Result Unit
  | .append k t f w, g => UnreadRollback.append k t f w g
  | .seq a b, g => match a.run g with
    | .done _ g' => b.run g'
    | .threw g' => .threw g'
  | .nested body read, g => UnreadRollback.nested (fun g₀ => match body.run g₀ with
      | .done _ g' => .done (if read then some () else none) g'
      | .threw g' => .threw g') g
  | .throw, g => .threw g

theorem every_program_grows : ∀ p : Prog, Growing p.run
  | .append k t f w => append_grows k t f w
  | .seq a b => by
    intro g
    have ha := every_program_grows a g
    simp only [Prog.run]
    split
    · rename_i g' heq; rw [heq] at ha; exact grows_trans ha (every_program_grows b g')
    · rename_i g' heq; rw [heq] at ha; exact ha
  | .nested body read => by
    apply nested_grows
    intro g
    have hb := every_program_grows body g
    cases hrun : body.run g <;> simp only [hrun, Result.log] at hb ⊢ <;> exact hb
  | .throw => fun g => grows_refl g

/-- The property for every describer: whichever ops it appends, nested reads it makes and where it throws, and whichever of a step,
a `Step.Unread`, null or a throw it ends with, a command that is not read leaves the router log exactly as it was. -/
theorem every_unread_program_leaves_the_log (p : Prog) (outcome : Log → Option Decoded) (g : Log)
    (hr : ∀ g', outcome g' ≠ some .step) :
    stepOf (fun g₀ => match p.run g₀ with
      | .done _ g' => .done (outcome g') g'
      | .threw g' => .threw g') g = .done none g := by
  apply unread_command_leaves_the_log
  · intro g₀
    have hp := every_program_grows p g₀
    cases hrun : p.run g₀ <;> simp only [hrun, Result.log] at hp ⊢ <;> exact hp
  · intro g' h
    split at h
    · rename_i g₁ _; simp only [Result.done.injEq] at h; exact hr g₁ h.1
    · simp at h

/-! ## The v4 debts of a command that is not read -/

/-- `StepCall.V4Debt`: the command value it was made for (`command`, compared by identity, here a number per object), and what is
owed, `none` when it is not known. -/
structure Debt where
  command : Nat
  owed : Option Int
deriving DecidableEq

/-- `StepCall.v4Debt`: the debt `v4Debts` holds for the currency (`stored`, any value) when it was made for this command (`takeIf
{ it.command === parts.command }`), else a new debt for this command that owes 0 (`some 0`), which replaces it. -/
def v4Debt (stored : Option Debt) (command : Nat) : Debt :=
  match stored.filter (fun d => d.command == command) with
  | some d => d
  | none => ⟨command, some 0⟩

/-- A V4_SWAP command reads only a debt made for its own command value, or a new one that owes 0: so whatever debts a command that
is not read left in `v4Debts`, no later command, whose command value is another object, reads them (#2558). -/
theorem v4Debt_is_its_own_commands (stored : Option Debt) (command : Nat) :
    (v4Debt stored command).command = command ∧
      (v4Debt stored command = ⟨command, some 0⟩ ∨ stored = some (v4Debt stored command)) := by
  unfold v4Debt
  cases stored with
  | none => simp
  | some d =>
    by_cases h : d.command = command
    · simp [Option.filter, h]
    · simp [Option.filter, h]

/-! ## One command, one command value (#2573)

`v4Debt` compares command values by identity, so `v4Debt_is_its_own_commands` keeps the debts of two V4_SWAP commands apart only when
they have two command values. This section proves that no two commands of one router call share a command value. The Universal Router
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

/-- No two commands of one router call share a command value: `v4Debt` never reads one command's debt for another. -/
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

A describer can throw anywhere: `toUint256` refuses an amount with `require`, which throws an `IllegalArgumentException`, in the
middle of `RouterLog.append` (after the kind, token and flag are appended), and any other code may throw a `RuntimeException`, an
`Error` or a checked exception. The registry package catches only a `RuntimeException`, in `stepOf` and in `CallSteps.describe`
(the last command of this file checks that no other catch exists in it). A throw of any other kind leaves `CallSteps.describe`,
which then returns no `ShownSteps`. This section proves that the router log of every call whose steps `CallSteps.describe` hands
to `ShownSteps.of` holds no half-appended op, so the island never reads one. -/

/-- A throw, as the catches of the registry package see it: a `RuntimeException`, which the catches of `stepOf` and
`CallSteps.describe` match, or any other throwable (an `Error` or a checked exception), which no catch in the package matches. -/
inductive Thrown where
  | runtime
  | other
deriving DecidableEq

/-- How a piece of a describe ends: it returns, with a value (`true`) or null (`false`), and the log it leaves, or it throws `t`
with the log as it was when it threw. -/
inductive Ends where
  | returned (read : Bool) (log : Log)
  | threw (t : Thrown) (log : Log)
deriving DecidableEq

def Ends.log : Ends → Log
  | .returned _ g => g
  | .threw _ g => g

/-- A `Result` of the model above as an `Ends`: its throws are `RuntimeException`s (the refusal of `toUint256` and a `subList`
that throws). -/
def Ends.ofResult : Result Unit → Ends
  | .done (some _) g => .returned true g
  | .done none g => .returned false g
  | .threw g => .threw .runtime g

/-- A describer of a call as it touches the router log: an append of one op, two pieces one after the other, a nested read
(`StepCall.nested`) whose describe returns a value or null (`read`), the read of a Universal Router command (`stepOf`), whose
describe is read (`read`) or a `Step.Unread` or null, or a throw of either kind. -/
inductive Desc where
  | append (kind token flag : Nat) (word : Option (List Nat))
  | seq (first rest : Desc)
  | nested (body : Desc) (read : Bool)
  | command (body : Desc) (read : Bool)
  | throw (t : Thrown)

/-- The log a describer leaves, and how it ends. A throw stops it. `StepCall.nested` (`nested` above) catches nothing, so any
throw passes through it; `stepOf` catches a `RuntimeException` as null (`readCommand` above), which `nested` then rolls back, and
any other throw leaves it. -/
def Desc.run : Desc → Log → Ends
  | .append k t f w, g => .ofResult (UnreadRollback.append k t f w g)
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

/-- Every append of `d` writes a 32-byte amount word when it writes one (`toUint256` writes 32 bytes, `LedgerFeed.lean`). -/
def Desc.Words : Desc → Prop
  | .append _ _ _ w => ∀ x, w = some x → x.length = 32
  | .seq a b => a.Words ∧ b.Words
  | .nested body _ => body.Words
  | .command body _ => body.Words
  | .throw _ => True

/-- A log with no half-appended op: one kind, token number and flag per op, and a 32-byte amount word for each. -/
def Whole (g : Log) : Prop :=
  g.tokens.length = g.kinds.length ∧ g.flags.length = g.kinds.length ∧ g.amounts.length = 32 * g.kinds.length

theorem ofResult_log (r : Result Unit) : (Ends.ofResult r).log = r.log := by
  cases r with
  | done v g => cases v <;> rfl
  | threw g => rfl

/-- `StepCall.nested` and `stepOf` keep or roll back a describe that only appended: either way the log only grew. -/
theorem stepOf_after_grows {g g₁ : Log} (hb : Grows g g₁) (x : Result Decoded) (hx : x.log = g₁) :
    Grows g (stepOf (fun _ => x) g).log := by
  cases x with
  | done v g₂ =>
    simp only [Result.log] at hx; subst hx
    rcases v with _ | _ | _ <;> simp [stepOf, UnreadRollback.nested, ledgerNested, readCommand, rollBack_of_grows hb, Result.log, hb, grows_refl]
  | threw g₂ =>
    simp only [Result.log] at hx; subst hx
    simp [stepOf, UnreadRollback.nested, ledgerNested, readCommand, rollBack_of_grows hb, Result.log, grows_refl]

theorem nested_after_grows {g g₁ : Log} (hb : Grows g g₁) (v : Option Unit) :
    Grows g (UnreadRollback.nested (fun _ => (Result.done v g₁ : Result Unit)) g).log := by
  cases v <;> simp [UnreadRollback.nested, ledgerNested, rollBack_of_grows hb, Result.log, hb, grows_refl]

theorem desc_grows : ∀ (d : Desc) (g : Log), Grows g (d.run g).log
  | .append k t f w, g => by
    simp only [Desc.run, ofResult_log]; exact append_grows k t f w g
  | .seq a b, g => by
    have ha := desc_grows a g
    simp only [Desc.run]
    split
    · rename_i g' heq; rw [heq] at ha; exact grows_trans ha (desc_grows b g')
    · rename_i g' heq; rw [heq] at ha; exact ha
  | .nested body read, g => by
    have hb := desc_grows body g
    simp only [Desc.run]
    split
    · rename_i g' heq
      rw [heq] at hb; simp only [Ends.log] at hb
      rw [ofResult_log]; exact nested_after_grows hb _
    · rename_i g' heq; rw [heq] at hb; exact hb
  | .command body read, g => by
    have hb := desc_grows body g
    simp only [Desc.run]
    split
    · rename_i g' heq
      rw [heq] at hb; simp only [Ends.log] at hb
      rw [ofResult_log]; exact stepOf_after_grows hb _ rfl
    · rename_i g' heq
      rw [heq] at hb; simp only [Ends.log] at hb
      rw [ofResult_log]; exact stepOf_after_grows hb _ rfl
    · rename_i g' heq; rw [heq] at hb; exact hb
  | .throw t, g => grows_refl g

/-- The read of a Universal Router command throws only what is not a `RuntimeException`: its catch takes every
`RuntimeException` of its describe, and the rollback after it does not throw, as the log only grew. -/
theorem command_throws_only_other (body : Desc) (read : Bool) (g g' : Log) (t : Thrown)
    (h : (Desc.command body read).run g = .threw t g') : t = .other := by
  have hb := desc_grows body g
  simp only [Desc.run] at h
  split at h
  · rename_i g₁ heq
    rw [heq] at hb; simp only [Ends.log] at hb
    cases read <;> simp [stepOf, UnreadRollback.nested, ledgerNested, readCommand, Ends.ofResult, rollBack_of_grows hb] at h
  · rename_i g₁ heq
    rw [heq] at hb; simp only [Ends.log] at hb
    simp [stepOf, UnreadRollback.nested, ledgerNested, readCommand, Ends.ofResult, rollBack_of_grows hb] at h
  · simp only [Ends.threw.injEq] at h; exact h.1.symm

theorem whole_of_rollBack {g g₁ g' : Log} (hg : Whole g) (hb : Grows g g₁) (h : rollBack (mark g) g₁ = some g') : Whole g' := by
  rw [rollBack_of_grows hb] at h
  cases h
  exact hg

/-- Every describer that returns leaves a log with no half-appended op, when it started from one: an op whose amount
`toUint256` refused is either rolled back by the command that read it or ends the describe with a throw. -/
theorem returned_whole : ∀ (d : Desc), d.Words → ∀ (g : Log), Whole g → ∀ (r : Bool) (g' : Log), d.run g = .returned r g' → Whole g'
  | .append k t f w, hw, g, hg, r, g', h => by
    cases w with
    | none => simp [Desc.run, UnreadRollback.append, Ends.ofResult] at h
    | some x =>
      simp only [Desc.run, UnreadRollback.append, Ends.ofResult, Ends.returned.injEq] at h
      obtain ⟨-, rfl⟩ := h
      obtain ⟨h1, h2, h3⟩ := hg
      have hx := hw x rfl
      refine ⟨?_, ?_, ?_⟩ <;> simp only [List.length_append, List.length_cons, List.length_nil] <;> omega
  | .seq a b, hw, g, hg, r, g', h => by
    simp only [Desc.run] at h
    split at h
    · rename_i r₁ g₁ heq; exact returned_whole b hw.2 g₁ (returned_whole a hw.1 g hg r₁ g₁ heq) r g' h
    · cases h
  | .nested body read, hw, g, hg, r, g', h => by
    have hgr := desc_grows body g
    simp only [Desc.run] at h
    split at h
    · rename_i r₁ g₁ heq
      have h₁ := returned_whole body hw g hg r₁ g₁ heq
      rw [heq] at hgr; simp only [Ends.log] at hgr
      cases read
      · simp only [UnreadRollback.nested, ledgerNested, Bool.false_eq_true, ↓reduceIte, rollBack_of_grows hgr, Ends.ofResult,
          Ends.returned.injEq] at h
        rw [← h.2]; exact hg
      · simp only [UnreadRollback.nested, ledgerNested, ↓reduceIte, Ends.ofResult, Ends.returned.injEq] at h
        rw [← h.2]; exact h₁
    · cases h
  | .command body read, hw, g, hg, r, g', h => by
    have hgr := desc_grows body g
    simp only [Desc.run] at h
    split at h
    · rename_i r₁ g₁ heq
      have h₁ := returned_whole body hw g hg r₁ g₁ heq
      rw [heq] at hgr; simp only [Ends.log] at hgr
      cases read
      · simp only [stepOf, UnreadRollback.nested, ledgerNested, readCommand, Bool.false_eq_true, ↓reduceIte,
          rollBack_of_grows hgr, Ends.ofResult, Ends.returned.injEq] at h
        rw [← h.2]; exact hg
      · simp only [stepOf, UnreadRollback.nested, ledgerNested, readCommand, ↓reduceIte, Ends.ofResult, Ends.returned.injEq] at h
        rw [← h.2]; exact h₁
    · rename_i g₁ heq
      rw [heq] at hgr; simp only [Ends.log] at hgr
      simp only [stepOf, UnreadRollback.nested, ledgerNested, readCommand, rollBack_of_grows hgr, Ends.ofResult,
        Ends.returned.injEq] at h
      rw [← h.2]; exact hg
    · cases h
  | .throw t, _, g, _, r, g', h => by cases h

/-- What `CallSteps.describe` gives for a call whose describers run as `d` from the log `g` of its new `StepCall`: the steps a
describer returned, with the log `ShownSteps.of` then reads; none (`ShownSteps.of(call, null)`, which is `UNREADABLE` by
`IslandAnswers.lean` `shown_iff`, or a throw of its island read, which also shows no steps) when the describers return null or
one throws a `RuntimeException`; or a throw that leaves it, which is not a `RuntimeException`. -/
inductive Described where
  | steps (log : Log)
  | unreadable
  | escaped
deriving DecidableEq

def describeCall (d : Desc) (g : Log) : Described :=
  match d.run g with
  | .returned true g' => .steps g'
  | .returned false _ => .unreadable
  | .threw .runtime _ => .unreadable
  | .threw .other _ => .escaped

/-- The log of a new `StepCall` is empty, so it holds no half-appended op. -/
theorem whole_empty : Whole ⟨[], [], [], []⟩ := ⟨rfl, rfl, rfl⟩

/-- FS-660 (#2573): the router log the island reads for steps `CallSteps.describe` shows holds no half-appended op, for every
describer: an amount `toUint256` refuses throws in the middle of `RouterLog.append`, and that op is then rolled back by the
command that read it (`stepOf`), or the call shows no steps (`CallSteps.describe`'s catch), or the throw leaves the describe. -/
theorem described_steps_read_a_whole_log (d : Desc) (hw : d.Words) (g g' : Log) (hg : Whole g)
    (h : describeCall d g = .steps g') : Whole g' := by
  unfold describeCall at h
  split at h
  · rename_i g₁ heq; cases h; exact returned_whole d hw g hg true _ heq
  all_goals cases h

/-- A throw leaves `CallSteps.describe` only when it is not a `RuntimeException`: then the call has no `ShownSteps`, and the throw
goes on to `review`, whose only catch is of its own `Refusal`, a `RuntimeException`, and on to `guardedDecode`, which refuses
the request as one that could not be reviewed (the last command of this file checks each of these catches). -/
theorem described_escapes_only_other (d : Desc) (g : Log) :
    describeCall d g = .escaped ↔ ∃ g', d.run g = .threw .other g' := by
  unfold describeCall
  split <;> simp_all

/-- The case of a refused amount in a command that is read: the half-appended op is rolled back with the command, which is then
shown raw, and the log is as it was. -/
example :
    let before : Log := ⟨[1], [1], [0], List.replicate 31 0 ++ [100]⟩
    (Desc.command (.seq (.append 7 1 0 (some (List.replicate 31 0 ++ [100]))) (.append 3 2 0 none)) true).run before =
      .returned false before := by decide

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
  -- The whole of `RouterLog`: `append`, `mark`, `rollBack` and `Mark` as modelled, and no other method that changes the lists.
  (stepCallKt, none,
  "    private class RouterLog {\n" ++
  "        private val ids = hashMapOf(NATIVE_COIN to NATIVE_ID)\n" ++
  "        private val kinds = ArrayList<Int>()\n" ++
  "        private val tokens = ArrayList<Int>()\n" ++
  "        private val flags = ArrayList<Int>()\n" ++
  "        private val amounts = ByteArrayOutputStream()\n" ++
  "\n" ++
  "        /** Appends [op] on [token]: [flag] is read by [RouterOp.WRAP_ETH] only, and [amount] by the ops that take one (zero for the rest). */\n" ++
  "        fun append(op: RouterOp, token: String, flag: Boolean = false, amount: BigInteger = BigInteger.ZERO) {\n" ++
  "            kinds += op.code\n" ++
  "            tokens += idOf(token)\n" ++
  "            flags += if (flag) 1 else 0\n" ++
  "            amounts.write(amount.toUint256())\n" ++
  "        }\n" ++
  "\n" ++
  "        /** The island's report for [queryToken] and [queryAmount] (islands/src/router.rs). */\n" ++
  "        fun report(queryToken: String, queryAmount: BigInteger = BigInteger.ZERO): RouterReport = Islands.routerLogReport(\n" ++
  "            NATIVE_ID,\n" ++
  "            kinds.toIntArray(),\n" ++
  "            tokens.toIntArray(),\n" ++
  "            flags.toIntArray(),\n" ++
  "            amounts.toByteArray(),\n" ++
  "            idOf(queryToken),\n" ++
  "            queryAmount.toUint256(),\n" ++
  "        )\n" ++
  "\n" ++
  "        /** Where the log ends now: the length of each of its lists, which [rollBack] cuts the log back to. */\n" ++
  "        fun mark(): Mark = Mark(kinds.size, tokens.size, flags.size, amounts.size())\n" ++
  "\n" ++
  "        /**\n" ++
  "         * Removes everything appended to the log since [mark] was taken, so its lists are again exactly as they were then, also the part\n" ++
  "         * of an op whose amount was refused as it was appended. Only [append] adds to the lists, so they have only grown since.\n" ++
  "         */\n" ++
  "        fun rollBack(mark: Mark) {\n" ++
  "            kinds.subList(mark.kinds, kinds.size).clear()\n" ++
  "            tokens.subList(mark.tokens, tokens.size).clear()\n" ++
  "            flags.subList(mark.flags, flags.size).clear()\n" ++
  "            val kept = amounts.toByteArray().copyOf(mark.amounts)\n" ++
  "            amounts.reset()\n" ++
  "            amounts.write(kept)\n" ++
  "        }\n" ++
  "\n" ++
  "        /** The length of each list of a log, when [mark] took it: the number of op kinds, tokens and flags, and of amount bytes. */\n" ++
  "        class Mark(val kinds: Int, val tokens: Int, val flags: Int, val amounts: Int)\n" ++
  "\n" ++
  "        private fun idOf(token: String): Int = ids.getOrPut(token) { ids.size }\n" ++
  "\n" ++
  "        companion object {\n" ++
  "            /** The number of the native coin in every log. */\n" ++
  "            private const val NATIVE_ID = 0\n" ++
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
  -- The only call of `rollBack` in `StepCall.kt`, inside `StepCall.nested`: no other code cuts the log back.
  (stepCallKt, some callNestedHead, ".rollBack("),
  -- `StepCall.v4Debt`, `v4Debt` above, and its `V4Debt`, which keeps the command value it was made for.
  (stepCallKt, none,
  "    private fun v4Debt(parts: V4Parts, currency: String): V4Debt =\n" ++
  "        v4Debts[currency]?.takeIf { it.command === parts.command } ?: V4Debt(parts.command).also { v4Debts[currency] = it }\n"),
  (stepCallKt, some "internal class StepCall private constructor(", "    private class V4Debt(val command: StepValue) {\n        var owed: BigInteger? = BigInteger.ZERO\n    }\n"),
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
below check that `CallSteps.describe` and `toUint256` are as modelled, and that the registry package holds no other catch. They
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
  "            val router = isRouter(chainId, contract)",
  "            val unreadable = if (router) ShownSteps.UNREADABLE_ROUTER else ShownSteps.UNREADABLE",
  "            val network = registry.network(chainId) ?: return unreadable",
  "            // An approved call whose arguments do not have the shape its entry names is unreadable, not a crash in the sign flow.",
  "            val call = try {",
  "                StepCall(registry, network, contract.lowercase(), from.lowercase(), value, params, caller.lowercase())",
  "            } catch (e: RuntimeException) {",
  "                null",
  "            } ?: return unreadable",
  "            val steps = try {",
  "                UniversalRouterSteps.describe(call, selector.lowercase(), signature)?.let(::CallSteps)",
  "                    ?: SwapRouterSteps.describe(call, selector.lowercase(), signature)?.let(::CallSteps)",
  "                    ?: ProtocolSteps.describe(call, selector.lowercase(), signature)",
  "                    ?: BulkerSteps.describe(call, selector.lowercase(), signature)?.let(::CallSteps)",
  "                    ?: CowSteps.describe(call, selector.lowercase(), signature)",
  "            } catch (e: RuntimeException) {",
  "                null",
  "            }",
  "            if (router) return ShownSteps.ofRouter(call, steps)",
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
  "        val chainId = reviewChainId(parsed) ?: throw Refusal(NO_NETWORK)",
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
def toUint256Decl : String := "\n".intercalate [
  "internal fun BigInteger.toUint256(): ByteArray {",
  "    require(signum() >= 0 && bitLength() <= 256) { \"$this is not a uint256\" }",
  "    // toByteArray puts a sign byte first, so an amount with bit 255 set has 33 bytes, and the first of them is zero.",
  "    val bytes = toByteArray().takeLast(UINT256_BYTES).toByteArray()",
  "    return ByteArray(UINT256_BYTES - bytes.size) + bytes",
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
  -- `toUint256`, whose refusal in `RouterLog.append` is a `RuntimeException` (`require` throws an `IllegalArgumentException`).
  (stepCallKt, none, toUint256Decl),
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
     "        return when (val result = reviews.review(parsed, address, path)) {\n"),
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

The lines the section "One command, one command value" reads, from `eachByte` to the `V4Parts` that `v4Debt` compares. -/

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
  "        flags.exempt(COMMAND_FLAGS_EXEMPTION)",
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
