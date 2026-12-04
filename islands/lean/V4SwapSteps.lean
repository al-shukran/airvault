/-!
# FS-660: the actions of a V4_SWAP command, each paired with its params, and the step they become

`V4SwapSteps` (`chains/evm/signer/src/main/kotlin/app/lensly/core/registry/V4SwapSteps.kt`) reads each action of a V4_SWAP command
(Universal Router command 0x10). This file proves how `describe` pairs the actions with their params, and which step it returns:

- `pairUp_pairs_by_index`: the pairing of action bytes and params, for lists of any length, by induction: params `j` is paired with the
  action byte at index `j`, in order. The `example`s after it run the whole outer read (`Outer.run`): 0x00 and 0x0a, alone or after a swap,
  are read as nothing, and 0x06 and 0x10 are read, with stand-in params that the model takes as decoded. `Outer.run` takes each params
  value as decoded, and a params value that does not decode fails closed through the pinned guard `param.arguments(...) ?: return null` in
  `action` (`actionBlock`), which makes `describe` null, shown as raw input.
- `v4_describe_is_the_first_unread_action_or_the_batch` (#2572): the step `describe` returns for a command of one action or more, when no
  action is null, holds one step per action, step `i` the step of action `i` with params `i`; when one of them is `Step.Unread`, the whole
  command is the first such step, with its own reason, every action before it being read; otherwise it is the batch of those steps, in
  order. So one unread action makes the whole command that one unread step, and the readable actions' lines are not shown.
  `v4Steps_none_iff`: `describe` is null exactly when some action is.

The model is the describer, transcribed. The last command of this file renders the Kotlin of each transcribed block from it (the `ACTIONS`
map, the dispatch in `action`, `describe` and its constants) and fails unless the Kotlin source holds each block exactly once outside
comments, whole (`pinCheck`, #2328). A change on either side fails it. Each arm of `ACTIONS` is pinned as text: what its helper builds is
not modelled.

Trusted base, not proved here: the Kotlin semantics of `map`, `mapIndexed`, `firstOrNull` and `?:`; `StepValue.arguments`, `items`,
`eachByte` and `peekWord`, which give the decoded values of a layout, a tuple, an array and a byte list in ABI order (FS-656); and that
`CallSteps.describe` shows a call whose describer throws (`peekBytes` or `items` on a value of another type, `parts[i]` past the end) as
unreadable.

Check, from `islands/`: `lean lean/V4SwapSteps.lean`. Core Lean 4 only.
-/

set_option warningAsError true

/-! ## The describer: V4SwapSteps.kt -/

/-- How an action's params layout is written in the Kotlin: two named constants of ABI types, one for each struct shape, or `params(...)`
with its parts written out. -/
inductive Lay where
  | konst (name hopName : String)
  | fields (parts : List (String × String))

/-- The layout as the ACTIONS arm writes it. -/
def Lay.kotlin : Lay → String
  | .konst n hn => s!"params(\"params\" to {n}), params(\"params\" to {hn})"
  | .fields ps => "params(" ++ ", ".intercalate (ps.map fun (n, t) => s!"\"{n}\" to \"{t}\"") ++ ")"

/-- One ACTIONS arm: the layout its params decode with, the name the lambda gives the periphery (`_` when unused) and the helper call it
makes. -/
structure Arm where
  lay : Lay
  binder : String
  helper : String

/-- The describer's ACTIONS map, arm by arm. -/
def arms : List (Nat × Arm) :=
  [(0x06, ⟨.konst "SINGLE" "SINGLE_HOP_PRICE", "d", "singlePool(c, p, v, d, exactIn = true)"⟩),
   (0x07, ⟨.konst "PATH" "PATH_HOP_PRICES", "d", "path(c, p, v, d, exactIn = true)"⟩),
   (0x08, ⟨.konst "SINGLE" "SINGLE_HOP_PRICE", "d", "singlePool(c, p, v, d, exactIn = false)"⟩),
   (0x09, ⟨.konst "PATH" "PATH_HOP_PRICES", "d", "path(c, p, v, d, exactIn = false)"⟩),
   (0x0b, ⟨.fields [("currency", "address"), ("amount", "uint256"), ("payerIsUser", "bool")], "_", "settle(c, p, v)"⟩),
   (0x0c, ⟨.fields [("currency", "address"), ("maxAmount", "uint256")], "_", "settleAll(c, p, v)"⟩),
   (0x0e, ⟨.fields [("currency", "address"), ("recipient", "address"), ("amount", "uint256")], "_", "take(c, p, v)"⟩),
   (0x0f, ⟨.fields [("currency", "address"), ("minAmount", "uint256")], "_", "takeAll(c, p, v)"⟩),
   (0x10, ⟨.fields [("currency", "address"), ("recipient", "address"), ("bips", "uint256")], "_", "takePortion(c, p, v)"⟩)]

/-! ## The outer decode and the pairing: which action is read with which params -/

/-- A decoded value of the V4_SWAP input: a bytes value (its bytes, each from 0 to 255), or an array (its items). -/
inductive Val where
  | bytes (bs : List Nat)
  | array (items : List Val)
deriving Inhabited

/-- MAX_ACTIONS in the Kotlin: the most actions Lensly reads in one command. A longer list is shown as raw input. -/
def maxActions : Nat := 16

/-- A guard of `describe` that returns null before any action is read. -/
inductive Refusal where
  | tooMany
  | countDiffers

/-- Whether the guard refuses `actions` of `count` bytes with `size` params. -/
def Refusal.holds (count size : Nat) : Refusal → Bool
  | .tooMany => count > maxActions
  | .countDiffers => count != size

/-- The guard as the Kotlin writes it. -/
def Refusal.kotlin : Refusal → String
  | .tooMany => "count > MAX_ACTIONS"
  | .countDiffers => "count != params.size"

/-- The describer's outer decode (V4SwapSteps.kt `describe`): the layout `INPUT` it decodes the input with, the positions it reads
`actions` (`values[actionsAt]`) and `params` (`values[paramsAt].items()`) from, its guards, and the action it pairs with params `index`
(`parts[index + shift]`). -/
structure Outer where
  input : List (String × String)
  actionsAt : Nat
  paramsAt : Nat
  refusals : List Refusal
  shift : Nat

def outer : Outer := ⟨[("actions", "bytes"), ("params", "bytes[]")], 0, 1, [.tooMany, .countDiffers], 0⟩

/-- `params.mapIndexed { index, param -> … parts[index + shift] … ?: return null }` from `index = i`: each params with the action byte at
its index, or none when an index has no action byte (`parts[…]` throws, and `CallSteps.describe` shows the call as unreadable). -/
def pairUp (actions : List Nat) (shift : Nat) : Nat → List Val → Option (List (Nat × Val))
  | _, [] => some []
  | i, p :: ps => match actions[i + shift]?, pairUp actions shift (i + 1) ps with
    | some a, some rest => some ((a, p) :: rest)
    | _, _ => none

/-- `describe`'s decode, guards and pairing on its decoded values: the pairs of action byte and params it hands to `action`, in the
batch's order, or none when it returns null first. An empty list is the "No actions" line. A value of another type than the layout's
makes `peekBytes` or `items` throw, read as none. -/
def Outer.pairs (o : Outer) (vs : List Val) : Option (List (Nat × Val)) :=
  match vs[o.actionsAt]?, vs[o.paramsAt]? with
  | some (.bytes actions), some (.array params) =>
    if o.refusals.any (·.holds actions.length params.length) then none
    else if actions.length = 0 then some []
    else pairUp actions o.shift 0 params
  | _, _ => none

/-- Whether `action` reads action byte `a` at all: `ACTIONS[parts.action.peekWord().toInt()] ?: return null` (`actionBlock`, pinned)
finds an arm only for a byte the ACTIONS map holds, which is `arms`, rendered and pinned whole (`actionsBlock`). -/
def reads (a : Nat) : Bool := (arms.lookup a).isSome

/-- `describe` on its decoded values: the pairs it reads, or none when it returns null. `params.mapIndexed { … ?: return null }` returns
null when `action` does for any one pair, so a byte the ACTIONS map lacks makes the whole command unread, wherever it stands. -/
def Outer.run (o : Outer) (vs : List Val) : Option (List (Nat × Val)) :=
  (o.pairs vs).filter (·.all fun (a, _) => reads a)

/-- `pairUp` with no shift, on params that all have an action byte, pairs params j with the action byte at `i + j`. -/
theorem pairUp_pairs_by_index (actions : List Nat) :
    ∀ (ps : List Val) (i : Nat), i + ps.length ≤ actions.length →
      pairUp actions 0 i ps = some ((List.range ps.length).map fun j => (actions[i + j]!, ps[j]!)) := by
  intro ps
  induction ps with
  | nil => intro i _; rfl
  | cons p ps ih =>
    intro i h
    have hi : i < actions.length := by simp at h; omega
    have hrest := ih (i + 1) (by simp at h; omega)
    rw [pairUp, Nat.add_zero, List.getElem?_eq_getElem hi, hrest, List.length_cons, List.range_succ_eq_map]
    simp only [List.map_cons, List.map_map, Option.some.injEq, List.cons.injEq, Prod.mk.injEq]
    refine ⟨⟨?_, rfl⟩, ?_⟩
    · rw [Nat.add_zero, getElem!_pos actions i hi]
    · apply List.map_congr_left
      intro j _
      simp only [Function.comp, List.getElem!_cons_succ, Prod.mk.injEq, and_true]
      congr 1
      omega

/-- One action byte 0x00, or 0x0a, a byte between the ones `ACTIONS` holds: the describer reads nothing, as V4SwapStepsTest pins 0x00 as
raw input. 0x06 and 0x10 are read. -/
example : outer.run [.bytes [0x00], .array [.bytes []]] = none := rfl
example : outer.run [.bytes [0x0a], .array [.bytes []]] = none := rfl
example : outer.run [.bytes [0x06, 0x00], .array [.bytes [], .bytes []]] = none := rfl
example : outer.run [.bytes [0x06], .array [.bytes [1]]] = some [(0x06, .bytes [1])] := rfl
example : outer.run [.bytes [0x06, 0x10], .array [.bytes [], .bytes [2]]] = some [(0x06, .bytes []), (0x10, .bytes [2])] := rfl

/-! ## The step `describe` returns: the first unread action, or the batch (#2572)

`describe`, after its guards and for one action or more (pinned whole, `describeBlock`), makes the step of each action in order,
`val steps = params.mapIndexed { index, param -> action(V4Parts(command, parts[index]), param, call, periphery) ?: return null }`, and
returns `steps.firstOrNull { it is Step.Unread } ?: Step.Batch.each(params) { index, _ -> steps[index] }` (`returnText`). Here `action`
is any function of the index and the params value: the step of action byte `index` (paired as `pairUp_pairs_by_index` proves) with
that params value, or none for null. -/

/-- `Step.Batch.each(values, describe)`, pinned in Step.kt: `Batch(values.mapIndexed(describe))`, whose item `i` is `describe` of index
`i` and item `i` of `values` (Kotlin's `mapIndexed`, trusted). -/
def each {V S : Type} (values : List V) (describe : Nat → V → S) : List S := values.mapIdx describe

/-- Every value of the list, or none when one is none: `mapIndexed { … ?: return null }` returns null at the first null. -/
def allSome {S : Type} : List (Option S) → Option (List S)
  | [] => some []
  | o :: os => o.bind fun s => (allSome os).map (s :: ·)

/-- `val steps = params.mapIndexed { index, param -> action(…) ?: return null }`: the step of each params value with its index, or none
(`describe` returns null) when `action` gives none for any. -/
def v4Steps {P S : Type} (action : Nat → P → Option S) (params : List P) : Option (List S) := allSome (params.mapIdx action)

/-- `steps.firstOrNull { it is Step.Unread } ?: whole` (Kotlin's `firstOrNull`, trusted): the first of `steps` that `isUnread` holds for
(`is Step.Unread`), and `whole` when there is none. -/
def firstUnreadOr {S : Type} (isUnread : S → Bool) (steps : List S) (whole : S) : S := (steps.find? isUnread).getD whole

/-- `describe` from `val steps` on: none when an action is null, and otherwise `returnText`, with `batch` the `Step.Batch` that
`Step.Batch.each` makes of its items. -/
def v4Describe {P S : Type} [Inhabited S] (action : Nat → P → Option S) (isUnread : S → Bool) (batch : List S → S) (params : List P) :
    Option S :=
  (v4Steps action params).map fun steps => firstUnreadOr isUnread steps (batch (each params fun index _ => steps[index]!))

theorem allSome_some {S : Type} : ∀ {os : List (Option S)} {xs : List S}, allSome os = some xs →
    ∃ hl : xs.length = os.length, ∀ i, ∀ hi : i < os.length, os[i] = some (xs[i]'(by omega))
  | [], xs, h => by
    simp only [allSome, Option.some.injEq] at h
    subst h
    exact ⟨rfl, fun _ hi => absurd hi (Nat.not_lt_zero _)⟩
  | o :: os, xs, h => by
    cases o with
    | none => simp [allSome] at h
    | some s =>
      cases hr : allSome os with
      | none => simp [allSome, hr] at h
      | some rest =>
        simp only [allSome, hr, Option.bind_some, Option.map_some, Option.some.injEq] at h
        subst h
        have ⟨hl, hx⟩ := allSome_some hr
        refine ⟨by simp [hl], fun i hi => ?_⟩
        cases i with
        | zero => rfl
        | succ k => simpa using hx k (by simp at hi; omega)

theorem allSome_none {S : Type} : ∀ {os : List (Option S)}, allSome os = none ↔ ∃ i, ∃ hi : i < os.length, os[i] = none
  | [] => by simp [allSome]
  | o :: os => by
    cases o with
    | none => exact ⟨fun _ => ⟨0, by simp, rfl⟩, fun _ => rfl⟩
    | some s =>
      have ih := @allSome_none S os
      constructor
      · intro h
        cases hr : allSome os with
        | none =>
          have ⟨i, hi, he⟩ := ih.1 hr
          exact ⟨i + 1, by simp; omega, by simpa using he⟩
        | some _ => simp [allSome, hr] at h
      · rintro ⟨i, hi, he⟩
        cases i with
        | zero => simp at he
        | succ k =>
          have hr : allSome os = none := ih.2 ⟨k, by simp at hi; omega, by simpa using he⟩
          simp [allSome, hr]

/-- `describe` returns null exactly when `action` is null for some action, wherever it stands. -/
theorem v4Steps_none_iff {P S : Type} (action : Nat → P → Option S) (params : List P) :
    v4Steps action params = none ↔ ∃ i, ∃ hi : i < params.length, action i params[i] = none := by
  unfold v4Steps
  rw [allSome_none]
  constructor
  · rintro ⟨i, hi, he⟩
    exact ⟨i, by simpa using hi, by simpa using he⟩
  · rintro ⟨i, hi, he⟩
    exact ⟨i, by simpa using hi, by simpa using he⟩

/-- The batch `Step.Batch.each(params) { index, _ -> steps[index] }` holds `steps` itself, when there is one step per params value. -/
theorem each_index_is_the_steps {P S : Type} [Inhabited S] (params : List P) (steps : List S) (hl : steps.length = params.length) :
    each params (fun index _ => steps[index]!) = steps := by
  apply List.ext_getElem
  · simp [each, hl]
  · intro i h1 h2
    simp [each, List.getElem?_eq_getElem h2]

/-- `firstUnreadOr` is the first unread step, every step before it being read, or, when no step is unread, `whole`. -/
theorem firstUnreadOr_cases {S : Type} (isUnread : S → Bool) (whole : S) : ∀ steps : List S,
    (∃ i, ∃ hi : i < steps.length, isUnread steps[i] = true ∧ (∀ j, ∀ hj : j < i, isUnread (steps[j]'(by omega)) = false) ∧
      firstUnreadOr isUnread steps whole = steps[i]) ∨
    ((∀ s ∈ steps, isUnread s = false) ∧ firstUnreadOr isUnread steps whole = whole)
  | [] => .inr ⟨by simp, rfl⟩
  | s :: rest => by
    cases hs : isUnread s with
    | true => exact .inl ⟨0, by simp, hs, fun _ hj => absurd hj (Nat.not_lt_zero _), by simp [firstUnreadOr, hs]⟩
    | false =>
      have hf : firstUnreadOr isUnread (s :: rest) whole = firstUnreadOr isUnread rest whole := by
        simp [firstUnreadOr, hs]
      rcases firstUnreadOr_cases isUnread whole rest with ⟨i, hi, hu, hb, he⟩ | ⟨hn, he⟩
      · refine .inl ⟨i + 1, by simp; omega, by simpa using hu, fun j hj => ?_, by rw [hf, he]; simp⟩
        cases j with
        | zero => simpa using hs
        | succ k => simpa using hb k (by omega)
      · exact .inr ⟨by simp [hs]; exact hn, by rw [hf, he]⟩

/-- The step a V4_SWAP command of one action or more returns, when no action is null (any actions, any params, whatever each action's
step is): there is one step per action, step `i` the step of action `i` with params `i`; when one of them is unread (`Step.Unread`), the
whole command is the first such step, with its own reason and nothing else, every action before it being read; otherwise it is the
batch of those steps, one per action, in order. -/
theorem v4_describe_is_the_first_unread_action_or_the_batch {P S : Type} [Inhabited S] (action : Nat → P → Option S)
    (isUnread : S → Bool) (batch : List S → S) {params : List P} {r : S} (h : v4Describe action isUnread batch params = some r) :
    ∃ steps : List S, ∃ hl : steps.length = params.length,
      (∀ i, ∀ hi : i < params.length, action i params[i] = some (steps[i]'(by omega))) ∧
      ((∃ i, ∃ hi : i < steps.length, isUnread steps[i] = true ∧ (∀ j, ∀ hj : j < i, isUnread (steps[j]'(by omega)) = false) ∧
          r = steps[i]) ∨
        ((∀ s ∈ steps, isUnread s = false) ∧ r = batch steps)) := by
  unfold v4Describe at h
  cases hs : v4Steps action params with
  | none => simp [hs] at h
  | some steps =>
    simp only [hs, Option.map_some, Option.some.injEq] at h
    have ⟨hl, hx⟩ := allSome_some hs
    have hl' : steps.length = params.length := by simpa using hl
    refine ⟨steps, hl', fun i hi => ?_, ?_⟩
    · have hm := hx i (by simpa using hi)
      rw [List.getElem_mapIdx] at hm
      exact hm
    · rw [each_index_is_the_steps params steps hl'] at h
      rcases firstUnreadOr_cases isUnread (batch steps) steps with ⟨i, hi, hu, hp, he⟩ | ⟨hu, he⟩
      · exact .inl ⟨i, hi, hu, hp, h.symm.trans he⟩
      · exact .inr ⟨hu, h.symm.trans he⟩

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

def hex2 (n : Nat) : String :=
  let digit (k : Nat) : Char := "0123456789abcdef".toList.getD k '0'
  String.ofList ['0', 'x', digit (n / 16), digit (n % 16)]

/-- One ACTIONS arm, as the map writes it. -/
def armText (t : Nat) (a : Arm) : String :=
  s!"        {hex2 t} to Action({a.lay.kotlin}) \{ c, p, v, {a.binder} -> {a.helper} },"

def kt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/V4SwapSteps.kt"
def stepKt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/Step.kt"

/-- `Step.Batch.each`, whole, which `each` models (#2572). -/
def eachLine : String :=
  "            fun each(values: List<StepValue>, describe: (Int, StepValue) -> Step): Batch = Batch(values.mapIndexed(describe))\n"

/-- The ACTIONS map: its head, its nine arms and its closing line. -/
def actionsBlock : String :=
  "\n".intercalate (["    private val ACTIONS: Map<Int, Action> = mapOf("] ++ arms.map (fun (t, a) => armText t a) ++ ["    )"])

def actionBlock : String := "\n".intercalate [
  "    private fun action(parts: V4Parts, param: StepValue, call: StepCall, periphery: Periphery): Step? {",
  "        val known = ACTIONS[parts.action.peekWord().toInt()] ?: return null",
  "        val values = param.arguments(if (periphery.hopPrices) known.hopLayout else known.layout) ?: return null",
  "        return known.describe(call, parts, values, periphery)",
  "    }"]

def maxActionsLine : String := s!"    private const val MAX_ACTIONS = {maxActions}"

def inputLine : String := s!"    private val INPUT = {(Lay.fields outer.input).kotlin}"

/-- `parts[index]`, or `parts[index + k]` for a model that pairs params `index` with a later action. -/
def partAt (shift : Nat) : String := if shift = 0 then "parts[index]" else s!"parts[index + {shift}]"

/-- The step `describe` returns, which `v4Describe` models as `firstUnreadOr` (#2572): the first action whose step is `Step.Unread`, or the
batch of every action's step. -/
def returnText : String :=
  "        return steps.firstOrNull { it is Step.Unread } ?: Step.Batch.each(params) { index, _ -> steps[index] }"

/-- `describe`, with its decode, guards and pairing rendered from `outer`. The empty branch is copied: it is the empty list of pairs. -/
def describeBlock : String := "\n".intercalate [
  "    fun describe(command: StepValue, input: StepValue, call: StepCall, periphery: Periphery): Step? {",
  "        val values = input.arguments(INPUT) ?: return null",
  s!"        val actions = values[{outer.actionsAt}]",
  s!"        val params = values[{outer.paramsAt}].items()",
  "        val count = actions.peekBytes().size",
  "        if (" ++ " || ".intercalate (outer.refusals.map Refusal.kotlin) ++ ") return null",
  "        if (count == 0) {",
  "            // No action names the pool manager, so the command part is shown by the first words of the line its branch writes.",
  "            return line {",
  "                shown(command, Display.Choice(mapOf(command.peekWord() to \"No actions\")))",
  "                shown(actions, NOTHING_TO_DO)",
  "            }",
  "        }",
  "        // Each action is a part of its own, which the step of that action shows, so the steps show every byte of `actions`.",
  "        val parts = actions.eachByte()",
  "        // Every action is read before the batch is made, so one action Lensly cannot read makes the whole command unreadable.",
  s!"        val steps = params.mapIndexed \{ index, param -> action(V4Parts(command, {partAt outer.shift}), param, call, periphery) ?: return null }",
  returnText,
  "    }"]

/-- Each file, and the Kotlin rendered from the model that it must contain exactly once outside comments, whole (`pinCheck`). -/
def transcribed : List (String × String) :=
  [(kt, maxActionsLine), (kt, inputLine), (kt, describeBlock), (kt, actionsBlock), (kt, actionBlock), (stepKt, eachLine)]

/- Fails the check unless each Kotlin block rendered from the model above occurs exactly once outside comments, whole, as `pinCheck`
requires. A change to any of it must change the model here, and then the theorem must still go through. -/
#eval show IO Unit from do
  for (file, kotlin) in transcribed do
    match pinCheck file none kotlin (← IO.FS.readFile file) with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/V4SwapSteps.lean proves."
