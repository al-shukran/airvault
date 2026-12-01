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

The last command of this file reads `Review.kt` and fails if it no longer contains the transcribed function verbatim.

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

/- Fails the check when a Kotlin file no longer contains, verbatim, the lines proved above: a change to any of them must change its
transcription here, and then its proof must still go through. -/
#eval show IO Unit from do
  for (file, kotlin) in transcribed do
    let source ← IO.FS.readFile file
    unless (source.splitOn kotlin).length > 1 do
      throw <| IO.userError s!"{file} no longer contains these lines, which lean/Coverage.lean proves:\n{kotlin}"
