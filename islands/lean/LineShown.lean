/-!
# FS-660 property 2: a line counts a value as shown only when its text is in the line (#2535, feasibility)

`Step.Line.Builder` (`chains/evm/signer/.../registry/Step.kt`) is the only way to make a line. `run_inv` proves, for every sequence of
calls on a builder and every display, that each value the line holds in `shown` was written into the line's text or one of its warnings:
its own text, or the text of the value whose display also shows it (`alsoShown`). Feasibility model only: the source pins, the pin
helper, `unshownAsDefault` and the `Default.holds` entries are still to be added (#2535 part (a)).

Check, from `islands/`: `lean lean/LineShown.lean`. Core Lean 4 only; no Mathlib.
-/

set_option warningAsError true

abbrev Text := List Char

/-- A `Display.Identifying`, as `Builder` uses it: its text of a value and the values it also shows. -/
structure Display (V : Type) where
  text : V → Text
  alsoShown : List V

/-- `Step.Line.Builder`'s state. -/
structure Builder (V : Type) where
  text : Text := []
  warnings : List Text := []
  shown : List V := []

inductive Op (V : Type) where
  | words (w : Text)
  | shown (v : V) (d : Display V)
  | warning (w : Text)
  | warningShowing (vs : List V) (d : Display V) (write : Text → Text)
  | other

variable {V : Type}

/-- One call on the builder; none where Kotlin throws. -/
def Builder.step (b : Builder V) : Op V → Option (Builder V)
  | .words w => some { b with text := b.text ++ w }
  | .shown v d => some { b with text := b.text ++ d.text v, shown := b.shown ++ v :: d.alsoShown }
  | .warning w => some { b with warnings := b.warnings ++ [w] }
  | .warningShowing vs d write =>
    match vs with
    | [] => none
    | v :: _ =>
      if vs.all (fun u => d.text u == d.text v) && decide (d.text v <:+: write (d.text v)) then
        some { b with warnings := b.warnings ++ [write (d.text v)], shown := b.shown ++ vs ++ d.alsoShown }
      else none
  | .other => some b

def run : Builder V → List (Op V) → Option (Builder V)
  | b, [] => some b
  | b, o :: os => (b.step o).bind (run · os)

/-- A value is shown in a builder: some display wrote, into its text or one of its warnings, the text of the value or of a value it also shows. -/
def ShownIn (b : Builder V) (v : V) : Prop :=
  ∃ (d : Display V) (u : V), (v = u ∨ v ∈ d.alsoShown) ∧ (d.text u <:+: b.text ∨ ∃ w ∈ b.warnings, d.text u <:+: w)

def Inv' (b : Builder V) : Prop := ∀ v ∈ b.shown, ShownIn b v

theorem shownIn_grow (b b' : Builder V) (ht : b.text <:+: b'.text) (hw : ∀ w ∈ b.warnings, w ∈ b'.warnings) (v : V)
    (hv : ShownIn b v) : ShownIn b' v := by
  obtain ⟨d, u, hu, hin | ⟨w, hw', hin⟩⟩ := hv
  · exact ⟨d, u, hu, Or.inl (hin.trans ht)⟩
  · exact ⟨d, u, hu, Or.inr ⟨w, hw w hw', hin⟩⟩

theorem step_inv (b b' : Builder V) (o : Op V) (h : Inv' b) (hs : b.step o = some b') : Inv' b' := by
  cases o with
  | words w =>
    cases hs
    intro v hv
    apply shownIn_grow b _ ?_ ?_ v (h v hv)
    · exact ⟨[], _, rfl⟩
    · exact fun _ m => m
  | shown x d =>
    cases hs
    intro v hv
    rcases List.mem_append.1 hv with hv | hv
    · apply shownIn_grow b _ ?_ ?_ v (h v hv)
      · exact ⟨[], _, rfl⟩
      · exact fun _ m => m
    · exact ⟨d, x, by simpa [eq_comm] using hv, Or.inl ⟨b.text, [], by simp⟩⟩
  | warning w =>
    cases hs
    intro v hv
    apply shownIn_grow b _ ?_ ?_ v (h v hv)
    · exact List.infix_refl _
    · intro w m; simp [m]
  | warningShowing vs d write =>
    match vs, hs with
    | x :: xs, hs =>
      simp only [Builder.step] at hs
      split at hs
      · rename_i hc
        cases hs
        simp only [Bool.and_eq_true, List.all_eq_true, beq_iff_eq, decide_eq_true_eq] at hc
        intro v hv
        rcases List.mem_append.1 hv with hv | hv
        · rcases List.mem_append.1 hv with hv | hv
          · apply shownIn_grow b _ ?_ ?_ v (h v hv)
            · exact List.infix_refl _
            · intro w m; simp [m]
          · exact ⟨d, v, Or.inl rfl, Or.inr ⟨write (d.text x), by simp, by rw [hc.1 v hv]; exact hc.2⟩⟩
        · exact ⟨d, x, Or.inr hv, Or.inr ⟨_, by simp, hc.2⟩⟩
      · cases hs
  | other =>
    cases hs
    exact h

/-- Every value a line built by any calls holds as shown has its text, or the text of the value whose display also shows it, in the line. -/
theorem run_inv : ∀ (b b' : Builder V) (os : List (Op V)), Inv' b → run b os = some b' → Inv' b'
  | b, b', [], h, hs => by cases hs; exact h
  | b, b', o :: os, h, hs => by
    simp only [run] at hs
    cases hb : b.step o with
    | none => rw [hb] at hs; cases hs
    | some c => rw [hb] at hs; exact run_inv c b' os (step_inv b c o h hb) hs
