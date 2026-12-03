/-!
# FS-656-P1: one number per field

`Review.uncoveredCount` (`core/model/src/main/kotlin/app/airvault/core/model/Review.kt`) gives each field of a review a number
and passes three lists of numbers to the coverage island: the decoded fields, the fields the rows show, and the excluded fields.
The island counts the decoded numbers that neither of the other two lists holds, and returns zero exactly when there is none
(FS-656-P1 POST-1, proved by Kani). This file proves that the numbering keeps that decision about fields:

- `same_field_same_number`: the three lists are the decoded, shown and excluded fields mapped through one function from field to
  number, so a field gets the same number wherever it occurs in them.
- `different_fields_different_numbers`: two different fields of the review never get the same number.
- `numbers_covered_iff_fields_covered`: every decoded number is a shown or an excluded number exactly when every decoded field is
  shown by a row or excluded. With POST-1, the island returns zero exactly when every decoded field is accounted for.

`numberOf` is `numbers.getOrPut(field) { numbers.size }` on a `HashMap<FieldPath, Int>`. The map is modelled as a list of field
and number pairs in the order `put` added them. `getOrPut` returns the number of a field the list holds, and otherwise appends
the field with the list's length. The list never holds a field twice (`WF.keys`), so its length is the map's size. The decoded
and excluded fields are any lists (the iteration order of the two sets), and the shown fields are the rows' optional fields.

Trusted base, not proved here: Kotlin's `MutableMap.getOrPut` (stdlib: `get(key)`, and when that is null, `defaultValue()` and
then `put(key, it)`); `HashMap`'s `get`, `put` and `size` as a finite map keyed by `equals`; `FieldPath.equals`, which is
`String.equals` of its value (a value class); `map`, `mapNotNull`, `?.let` and `toIntArray`, which keep the elements in order;
and Kotlin's evaluation of the call's arguments in the order they are written.

The last command of this file reads `Review.kt` and fails if it no longer contains the transcribed function exactly once outside comments, in place (`pinCheck`).

Check, from `islands/`: `lean lean/Coverage.lean`. Core Lean 4 only (`scripts/ci/run-step.sh` pins the release); no Mathlib.
-/

set_option warningAsError true

namespace Coverage

variable {α : Type} [DecidableEq α]

/-! ## The model -/

/-- The `numbers` map: each field with its number, in the order `put` added them. -/
abbrev Numbers (α : Type) := List (α × Nat)

/-- `numbers[field]`: the number of `f`, if the map holds `f`. -/
def numberIn : Numbers α → α → Option Nat
  | [], _ => none
  | (k, n) :: rest, f => if k = f then some n else numberIn rest f

/-- `numbers.getOrPut(field) { numbers.size }`: the number of `f`, and the map after the call. A field the map does not hold
gets the map's size, which is put for it. -/
def getOrPut (m : Numbers α) (f : α) : Nat × Numbers α :=
  match numberIn m f with
  | some n => (n, m)
  | none => (m.length, m ++ [(f, m.length)])

/-- `fields.map(::numberOf)`, from the first field to the last: the numbers, and the map after the last call. -/
def numberAll : Numbers α → List α → List Nat × Numbers α
  | m, [] => ([], m)
  | m, f :: fs =>
    let p := getOrPut m f
    let q := numberAll p.2 fs
    (p.1 :: q.1, q.2)

/-- `rows.mapNotNull { it.field?.let(::numberOf) }`: a row with no field is skipped and gets no number. -/
def numberSome : Numbers α → List (Option α) → List Nat × Numbers α
  | m, [] => ([], m)
  | m, none :: fs => numberSome m fs
  | m, some f :: fs =>
    let p := getOrPut m f
    let q := numberSome p.2 fs
    (p.1 :: q.1, q.2)

/-- The three arguments of `Islands.coverageUncovered` in `uncoveredCount`, numbered in the order of the call from an empty map:
the decoded, shown and excluded numbers, and the map after the last call. -/
def numbered (decoded : List α) (shown : List (Option α)) (excluded : List α) :
    (List Nat × List Nat × List Nat) × Numbers α :=
  let d := numberAll [] decoded
  let s := numberSome d.2 shown
  let e := numberAll s.2 excluded
  ((d.1, s.1, e.1), e.2)

/-- The number a map gives `f` (0 when it holds no number for `f`; the theorems use it only on fields the map holds). -/
def numberOf (m : Numbers α) (f : α) : Nat := (numberIn m f).getD 0

/-- `f` is a field of the review: decoded, the field of a row, or excluded. -/
def InReview (decoded : List α) (shown : List (Option α)) (excluded : List α) (f : α) : Prop :=
  f ∈ decoded ∨ some f ∈ shown ∨ f ∈ excluded

/-! ## The map -/

theorem numberIn_append_some {m : Numbers α} {f : α} {n : Nat} (l : Numbers α) (h : numberIn m f = some n) :
    numberIn (m ++ l) f = some n := by
  induction m with
  | nil => simp [numberIn] at h
  | cons kv rest ih =>
    obtain ⟨k, v⟩ := kv
    by_cases hk : k = f
    · subst hk
      simpa [numberIn] using h
    · simp only [List.cons_append, numberIn, hk, ite_false] at h ⊢
      exact ih h

theorem numberIn_append_none {m : Numbers α} {f g : α} {v : Nat} (h : numberIn m g = none) :
    numberIn (m ++ [(f, v)]) g = if f = g then some v else none := by
  induction m with
  | nil => simp [numberIn]
  | cons kv rest ih =>
    obtain ⟨k, w⟩ := kv
    by_cases hk : k = g
    · simp [numberIn, hk] at h
    · simp only [List.cons_append, numberIn, hk, ite_false] at h ⊢
      exact ih h

theorem numberIn_none_iff {m : Numbers α} {f : α} : numberIn m f = none ↔ f ∉ m.map Prod.fst := by
  induction m with
  | nil => simp [numberIn]
  | cons kv rest ih =>
    obtain ⟨k, v⟩ := kv
    by_cases hk : k = f
    · simp [numberIn, hk]
    · have hf : f ≠ k := fun e => hk e.symm
      simp only [numberIn, hk, ite_false, List.map_cons, List.mem_cons, hf, false_or]
      exact ih

/-- What every map `getOrPut` builds satisfies: each number is below the map's size, two fields never share a number, and no
field is held twice. -/
structure WF (m : Numbers α) : Prop where
  bound : ∀ f n, numberIn m f = some n → n < m.length
  inj : ∀ f g n, numberIn m f = some n → numberIn m g = some n → f = g
  keys : (m.map Prod.fst).Nodup

theorem wf_nil : WF ([] : Numbers α) :=
  ⟨by simp [numberIn], by simp [numberIn], by simp⟩

/-- `m'` keeps the number of every field `m` holds. -/
def Keeps (m m' : Numbers α) : Prop := ∀ f n, numberIn m f = some n → numberIn m' f = some n

theorem keeps_refl (m : Numbers α) : Keeps m m := fun _ _ h => h

theorem keeps_trans {a b c : Numbers α} (hab : Keeps a b) (hbc : Keeps b c) : Keeps a c :=
  fun f n h => hbc f n (hab f n h)

theorem getOrPut_spec {m : Numbers α} (hm : WF m) (f : α) :
    WF (getOrPut m f).2 ∧ Keeps m (getOrPut m f).2 ∧ numberIn (getOrPut m f).2 f = some (getOrPut m f).1 := by
  unfold getOrPut
  split
  · next n h => exact ⟨hm, keeps_refl m, h⟩
  · next h =>
    refine ⟨⟨?_, ?_, ?_⟩, fun g n hg => numberIn_append_some _ hg, ?_⟩
    · intro g n hg
      simp only [List.length_append, List.length_cons, List.length_nil]
      cases hm' : numberIn m g with
      | some x =>
        rw [numberIn_append_some _ hm'] at hg
        have := hm.bound g x hm'
        simp only [Option.some.injEq] at hg
        omega
      | none =>
        rw [numberIn_append_none hm'] at hg
        by_cases hfg : f = g
        · simp only [hfg, ite_true, Option.some.injEq] at hg
          omega
        · simp [hfg] at hg
    · intro g₁ g₂ n h₁ h₂
      cases e₁ : numberIn m g₁ with
      | some x₁ =>
        cases e₂ : numberIn m g₂ with
        | some x₂ =>
          rw [numberIn_append_some _ e₁] at h₁
          rw [numberIn_append_some _ e₂] at h₂
          simp only [Option.some.injEq] at h₁ h₂
          exact hm.inj g₁ g₂ n (h₁ ▸ e₁) (h₂ ▸ e₂)
        | none =>
          rw [numberIn_append_some _ e₁] at h₁
          rw [numberIn_append_none e₂] at h₂
          have := hm.bound g₁ x₁ e₁
          by_cases hf : f = g₂
          · simp only [hf, ite_true, Option.some.injEq] at h₂
            simp only [Option.some.injEq] at h₁
            omega
          · simp [hf] at h₂
      | none =>
        rw [numberIn_append_none e₁] at h₁
        by_cases hf₁ : f = g₁
        · cases e₂ : numberIn m g₂ with
          | some x₂ =>
            rw [numberIn_append_some _ e₂] at h₂
            have := hm.bound g₂ x₂ e₂
            simp only [hf₁, ite_true, Option.some.injEq] at h₁
            simp only [Option.some.injEq] at h₂
            omega
          | none =>
            rw [numberIn_append_none e₂] at h₂
            by_cases hf₂ : f = g₂
            · exact hf₁.symm.trans hf₂
            · simp [hf₂] at h₂
        · simp [hf₁] at h₁
    · rw [List.map_append, List.nodup_append]
      refine ⟨hm.keys, by simp, ?_⟩
      intro a ha b hb
      simp only [List.map_cons, List.map_nil, List.mem_cons, List.not_mem_nil, or_false] at hb
      subst hb
      intro e
      subst e
      exact (numberIn_none_iff.mp h) ha
    · rw [numberIn_append_none h]
      simp

/-! ## The numbered lists -/

theorem numberAll_spec : ∀ (fs : List α) {m : Numbers α}, WF m →
    WF (numberAll m fs).2 ∧ Keeps m (numberAll m fs).2 ∧
    ∀ m', Keeps (numberAll m fs).2 m' →
      (numberAll m fs).1 = fs.map (numberOf m') ∧ ∀ f ∈ fs, numberIn m' f ≠ none
  | [], m, hm => by
    refine ⟨hm, keeps_refl m, fun m' _ => ?_⟩
    simp [numberAll]
  | f :: fs, m, hm => by
    obtain ⟨hp, kp, np⟩ := getOrPut_spec hm f
    obtain ⟨hq, kq, rest⟩ := numberAll_spec fs hp
    refine ⟨hq, keeps_trans kp kq, fun m' km' => ?_⟩
    have hf : numberIn m' f = some (getOrPut m f).1 := km' _ _ (kq _ _ np)
    obtain ⟨hs, hn⟩ := rest m' km'
    refine ⟨?_, ?_⟩
    · simp only [numberAll, List.map_cons, numberOf, hf, Option.getD_some, hs]
    · intro g hg
      simp only [List.mem_cons] at hg
      rcases hg with hg | hg
      · subst hg
        simp [hf]
      · exact hn g hg

theorem numberSome_spec : ∀ (fs : List (Option α)) {m : Numbers α}, WF m →
    WF (numberSome m fs).2 ∧ Keeps m (numberSome m fs).2 ∧
    ∀ m', Keeps (numberSome m fs).2 m' →
      (numberSome m fs).1 = fs.filterMap (Option.map (numberOf m')) ∧ ∀ f, some f ∈ fs → numberIn m' f ≠ none
  | [], m, hm => by
    refine ⟨hm, keeps_refl m, fun m' _ => ?_⟩
    simp [numberSome]
  | none :: fs, m, hm => by
    obtain ⟨hq, kq, rest⟩ := numberSome_spec fs hm
    refine ⟨hq, kq, fun m' km' => ?_⟩
    obtain ⟨hs, hn⟩ := rest m' km'
    refine ⟨?_, ?_⟩
    · simp only [numberSome, List.filterMap_cons, Option.map_none, hs]
    · intro g hg
      simp only [List.mem_cons, reduceCtorEq, false_or] at hg
      exact hn g hg
  | some f :: fs, m, hm => by
    obtain ⟨hp, kp, np⟩ := getOrPut_spec hm f
    obtain ⟨hq, kq, rest⟩ := numberSome_spec fs hp
    refine ⟨hq, keeps_trans kp kq, fun m' km' => ?_⟩
    have hf : numberIn m' f = some (getOrPut m f).1 := km' _ _ (kq _ _ np)
    obtain ⟨hs, hn⟩ := rest m' km'
    refine ⟨?_, ?_⟩
    · simp only [numberSome, List.filterMap_cons, Option.map_some, numberOf, hf, Option.getD_some, hs]
    · intro g hg
      simp only [List.mem_cons, Option.some.injEq] at hg
      rcases hg with hg | hg
      · subst hg
        simp [hf]
      · exact hn g hg

/-- The three lists are numbered by the final map, which is well formed and holds every field of the review. -/
theorem numbered_spec (decoded : List α) (shown : List (Option α)) (excluded : List α) :
    let r := numbered decoded shown excluded
    WF r.2 ∧
    r.1 = (decoded.map (numberOf r.2), shown.filterMap (Option.map (numberOf r.2)), excluded.map (numberOf r.2)) ∧
    ∀ f, InReview decoded shown excluded f → numberIn r.2 f ≠ none := by
  obtain ⟨hd, _, rd⟩ := numberAll_spec decoded (wf_nil (α := α))
  obtain ⟨hs, ks, rs⟩ := numberSome_spec shown hd
  obtain ⟨he, ke, re⟩ := numberAll_spec excluded hs
  obtain ⟨ed, nd⟩ := rd _ (keeps_trans ks ke)
  obtain ⟨es, ns⟩ := rs _ ke
  obtain ⟨ee, ne⟩ := re _ (keeps_refl _)
  refine ⟨he, ?_, ?_⟩
  · simp only [numbered, ed, es, ee]
  · intro f hf
    rcases hf with hf | hf | hf
    · exact nd f hf
    · exact ns f hf
    · exact ne f hf

/-! ## The theorems -/

/-- A field gets the same number wherever it occurs: the decoded, shown and excluded numbers are the review's fields mapped
through one function, the final map's `numberOf`. -/
theorem same_field_same_number (decoded : List α) (shown : List (Option α)) (excluded : List α) :
    let r := numbered decoded shown excluded
    r.1 = (decoded.map (numberOf r.2), shown.filterMap (Option.map (numberOf r.2)), excluded.map (numberOf r.2)) :=
  (numbered_spec decoded shown excluded).2.1

/-- Two different fields of the review never get the same number. -/
theorem different_fields_different_numbers (decoded : List α) (shown : List (Option α)) (excluded : List α) (f g : α)
    (hf : InReview decoded shown excluded f) (hg : InReview decoded shown excluded g)
    (h : numberOf (numbered decoded shown excluded).2 f = numberOf (numbered decoded shown excluded).2 g) : f = g := by
  obtain ⟨wf, _, holds⟩ := numbered_spec decoded shown excluded
  cases ef : numberIn (numbered decoded shown excluded).2 f with
  | none => exact absurd ef (holds f hf)
  | some a =>
    cases eg : numberIn (numbered decoded shown excluded).2 g with
    | none => exact absurd eg (holds g hg)
    | some b =>
      simp only [numberOf, ef, eg, Option.getD_some] at h
      subst h
      exact wf.inj f g a ef eg

/-- The island's question about numbers (FS-656-P1 POST-1: it returns zero exactly when every decoded number is a shown or an
excluded number) has the same answer as the question about fields: is every decoded field shown by a row or excluded. -/
theorem numbers_covered_iff_fields_covered (decoded : List α) (shown : List (Option α)) (excluded : List α) :
    let r := numbered decoded shown excluded
    (∀ n ∈ r.1.1, n ∈ r.1.2.1 ∨ n ∈ r.1.2.2) ↔ (∀ f ∈ decoded, some f ∈ shown ∨ f ∈ excluded) := by
  intro r
  have hr : r.1 = (decoded.map (numberOf r.2), shown.filterMap (Option.map (numberOf r.2)),
      excluded.map (numberOf r.2)) := same_field_same_number decoded shown excluded
  have inj : ∀ f g, InReview decoded shown excluded f → InReview decoded shown excluded g →
      numberOf r.2 f = numberOf r.2 g → f = g :=
    different_fields_different_numbers decoded shown excluded
  rw [hr]
  constructor
  · intro h f hf
    have hfr : InReview decoded shown excluded f := Or.inl hf
    rcases h (numberOf r.2 f) (List.mem_map_of_mem hf) with hs | he
    · obtain ⟨o, ho, hmap⟩ := List.mem_filterMap.mp hs
      obtain ⟨g, rfl, hgf⟩ := Option.map_eq_some_iff.mp hmap
      have : g = f := inj g f (Or.inr (Or.inl ho)) hfr hgf
      subst this
      exact Or.inl ho
    · obtain ⟨g, hg, hgf⟩ := List.mem_map.mp he
      have : g = f := inj g f (Or.inr (Or.inr hg)) hfr hgf
      subst this
      exact Or.inr hg
  · intro h n hn
    obtain ⟨f, hf, rfl⟩ := List.mem_map.mp hn
    rcases h f hf with hs | he
    · exact Or.inl (List.mem_filterMap.mpr ⟨some f, hs, rfl⟩)
    · exact Or.inr (List.mem_map_of_mem he)

end Coverage

/-! ## The Kotlin source -/

/-- `Review.uncoveredCount` of `Review.kt`, transcribed above: `numbers` is `Numbers`, `numberOf` is `getOrPut`, the three
arguments are `numbered`, in the order of the call. -/
def uncoveredCountKotlin : String := "fun Review.uncoveredCount(): Int {
    val numbers = HashMap<FieldPath, Int>()
    fun numberOf(field: FieldPath): Int = numbers.getOrPut(field) { numbers.size }
    val shown = facts + sections.flatMap { it.rows } + listOfNotNull(network.row)
    return Islands.coverageUncovered(
        decoded = coverage.decoded.map(::numberOf).toIntArray(),
        shown = shown.mapNotNull { it.field?.let(::numberOf) }.toIntArray(),
        excluded = coverage.excluded.keys.map(::numberOf).toIntArray(),
    )
}
"

/-- Each file, and the lines of it that a definition above transcribes. -/
def transcribed : List (String × String) :=
  [("../core/model/src/main/kotlin/app/airvault/core/model/Review.kt", uncoveredCountKotlin)]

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
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/Coverage.lean proves."
