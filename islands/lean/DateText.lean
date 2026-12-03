/-!
# FS-656-P2: the date text of a typed-data review row and of a #660 step

`dateText` (`core/model/src/main/kotlin/app/airvault/core/model/Review.kt`) writes a typed-data deadline or expiry, a number of seconds
since the epoch, as its UTC date and time to the second, such as "17 Mar 2030, 17:46:40 UTC", or as "N (not a date)" when the JDK
formatter cannot write it: below zero, or after `LocalDateTime.MAX` in UTC (second 31,556,889,832,780,799). This file proves, for every
integer (a `BigInteger`), that:

* the bound is exact: every second from 0 to `lastDateSecond` shows the date text, and every other value the fallback (`date_branch`,
  `fallback_branch`);
* the date text shows the second: it is the day, month, year, hour, minute and second, in that order, then " UTC" (`date_shape`);
* the two forms are prefix-disjoint: the text of one is never a prefix of the text of the other (`forms_prefix_disjoint`). Both can
  start with a digit, so the first letter does not tell them apart as it does in `LockTime.lean`. What does is the first character after
  the leading digits and the space: a capital letter, the month's, in the date, and "(" in the fallback. A negative fallback starts with
  "-", which a date never does;
* a reader gets the integer back from the fallback (`readback_fallback`) and refuses the date text, which ends in "UTC" and not in
  "(not a date)" (`date_not_read`).

`untilText` (`chains/evm/signer/.../registry/StepCall.kt`), the deadline and expiry text of the #660 steps, has the same properties with
its own pattern, `UNTIL` (`until_date_branch`, `until_fallback_branch`, `until_shape`, `until_forms_prefix_disjoint`,
`until_readback_fallback`, `until_date_not_read`).

Trusted base: the JDK. `DateTimeFormatter.ofPattern` reads the pattern the way `segments` spells it (a run of one letter is a field,
quoted text and other characters are written as they are), and `format` writes field `letter` of width `width` of the instant `t` as
`field t letter width`. The only properties of `field` the proofs use (`Fields`) are that the day `d` is one or more decimal digits and
that the month `MMM` (Locale.ENGLISH) starts with a capital letter, and of `UNTIL`'s fields (`UntilFields`) that the year is one or more
digits, with or without "+" in front. The values of the fields (which day, month, year, hour, minute and second the text shows for an
instant) are TRUSTED to the JDK and not proved: no theorem here reads a date back. `LocalDateTime.MAX` =
+999999999-12-31T23:59:59.999999999 is the JDK's too, and `lastDateSecond_is_max` computes `lastDateSecond` from it; the fixtures in
`DateTextTest.kt` and `StepCallTest.kt` check the JDK formats that second and falls back at the next. `dec` is `BigInteger.toString()` of a number that is
not negative, as in `Amounts.lean`, and its digit lemmas are the same as there.
The last command of this file reads the Kotlin file and fails if it no longer contains the transcribed lines exactly once outside comments, in place (`pinCheck`); the pattern, the
fallback text and the bound in those lines are built from the definitions the proofs use.

Check, from `islands/`: `lean lean/DateText.lean`. Core Lean 4 only (`scripts/ci/run-step.sh` pins the release); no Mathlib.
-/

set_option warningAsError true

/-! ## Digits, as `Amounts.lean` has them -/

/-- The character of a decimal digit `d < 10`. -/
def digitChar (d : Nat) : Char := Char.ofNat (48 + d)

/-- The digit a reader reads from a character. -/
def digitVal (c : Char) : Nat := c.toNat - 48

theorem digitVal_digitChar : ∀ d, d < 10 → digitVal (digitChar d) = d := by decide

theorem digitChar_is_digit : ∀ d, d < 10 → 48 ≤ (digitChar d).toNat ∧ (digitChar d).toNat ≤ 57 := by decide

/-- `BigInteger.toString()` of `n ≥ 0`: its decimal digits, most significant first, with no leading zero. -/
def dec (n : Nat) : List Char :=
  if n < 10 then [digitChar n] else dec (n / 10) ++ [digitChar (n % 10)]
termination_by n
decreasing_by omega

/-- A reader's value of a run of decimal digits. -/
def val (l : List Char) : Nat := l.foldl (fun acc c => acc * 10 + digitVal c) 0

theorem foldl_val_append (a : Nat) (l : List Char) (c : Char) :
    (l ++ [c]).foldl (fun acc c => acc * 10 + digitVal c) a = l.foldl (fun acc c => acc * 10 + digitVal c) a * 10 + digitVal c := by
  simp [List.foldl_append]

theorem val_dec (n : Nat) : val (dec n) = n := by
  induction n using dec.induct with
  | case1 n h =>
    unfold dec val
    simp [h, digitVal_digitChar n h]
  | case2 n h ih =>
    unfold val at *
    rw [dec, ite_eq_right h, foldl_val_append, ih, digitVal_digitChar _ (Nat.mod_lt _ (by decide))]
    omega

/-- Every character of the text is a decimal digit. -/
def isDigitText (l : List Char) : Bool := l.all fun c => decide (48 ≤ c.toNat ∧ c.toNat ≤ 57)

theorem dec_isDigitText (n : Nat) : isDigitText (dec n) = true := by
  induction n using dec.induct with
  | case1 n h =>
    rw [dec, ite_eq_left h]
    simp only [isDigitText, List.all_cons, List.all_nil, Bool.and_true, decide_eq_true_eq]
    exact digitChar_is_digit n h
  | case2 n h ih =>
    rw [dec, ite_eq_right h]
    unfold isDigitText at ih ⊢
    rw [List.all_append, ih, Bool.true_and]
    simp only [List.all_cons, List.all_nil, Bool.and_true, decide_eq_true_eq]
    exact digitChar_is_digit _ (Nat.mod_lt _ (by decide))

theorem dec_ne_nil (n : Nat) : dec n ≠ [] := by
  rw [dec]
  split <;> simp

/-! ## The text, as `Review.kt` writes it -/

/-- One part of a `DateTimeFormatter` pattern: a field, a letter repeated `width` times, or text written as it is. -/
inductive Seg where
  | field (letter : Char) (width : Nat)
  | text (cs : List Char)

/-- The pattern of `DATE`, part by part: day, month, year, hour, minute, second, then " UTC". -/
def segments : List Seg :=
  [.field 'd' 1, .text [' '], .field 'M' 3, .text [' '], .field 'y' 4, .text [',', ' '], .field 'H' 2, .text [':'],
    .field 'm' 2, .text [':'], .field 's' 2, .text [' '], .text ['U', 'T', 'C']]

/-- A part as a pattern spells it: a field as its letter `width` times, and text that holds a letter in single quotes. -/
def Seg.spell : Seg → List Char
  | .field c w => List.replicate w c
  | .text cs => if cs.any Char.isAlpha then '\'' :: cs ++ ['\''] else cs

/-- The pattern string `DATE` is made from; the pin below checks that `Review.kt` passes exactly this string. -/
def pattern : String := String.ofList (segments.flatMap Seg.spell)

/-- What `DATE.format` writes for the instant `t`: each field as the JDK writes it (`field t letter width`), each text as it is. -/
def formatAt (field : Nat → Char → Nat → List Char) (t : Nat) : List Seg → List Char
  | [] => []
  | .field c w :: rest => field t c w ++ formatAt field t rest
  | .text cs :: rest => cs ++ formatAt field t rest

/-- The trusted properties of the JDK's fields: the day is one or more decimal digits, and the month starts with a capital letter. -/
def Fields (field : Nat → Char → Nat → List Char) : Prop :=
  ∀ t, (field t 'd' 1 ≠ [] ∧ isDigitText (field t 'd' 1) = true) ∧
    ∃ c cs, field t 'M' 3 = c :: cs ∧ 65 ≤ c.toNat ∧ c.toNat ≤ 90

/-- `LAST_DATE_SECOND`: `LocalDateTime.MAX.toEpochSecond(ZoneOffset.UTC)`, the last second `DATE` can write. -/
def lastDateSecond : Nat := 31556889832780799

/-- Days from 1970-01-01 to the date `y`-`m`-`d` of the proleptic Gregorian calendar, for a year `y ≥ 1` (H. Hinnant's days_from_civil). -/
def daysFromCivil (y m d : Nat) : Int :=
  let y := if m ≤ 2 then y - 1 else y
  let era := y / 400
  let yoe := y - era * 400
  let mp := if m > 2 then m - 3 else m + 9
  let doy := (153 * mp + 2) / 5 + d - 1
  let doe := yoe * 365 + yoe / 4 - yoe / 100 + doy
  ((era * 146097 + doe : Nat) : Int) - 719468

theorem daysFromCivil_epoch : daysFromCivil 1970 1 1 = 0 := by decide

/-- `lastDateSecond` is the last second of +999999999-12-31, the date of `LocalDateTime.MAX`. -/
theorem lastDateSecond_is_max : (lastDateSecond : Int) = daysFromCivil 999999999 12 31 * 86400 + 86399 := by decide

/-- The text after the number of the fallback. -/
def notADate : List Char := [' ', '(', 'n', 'o', 't', ' ', 'a', ' ', 'd', 'a', 't', 'e', ')']

/-- `BigInteger.toString()`: "-" and the digits of the magnitude below zero, the digits otherwise. -/
def intText (z : Int) : List Char := if z < 0 then '-' :: dec z.natAbs else dec z.natAbs

/-- `dateText(seconds)`: the fallback below zero or after `lastDateSecond`, and the date text of the instant otherwise. -/
def dateText (field : Nat → Char → Nat → List Char) (z : Int) : List Char :=
  if z < 0 ∨ (lastDateSecond : Int) < z then intText z ++ notADate else formatAt field z.toNat segments

/-! ## The bound is exact, and the date text shows the second -/

/-- Every second from 0 to `lastDateSecond` shows the date text of its instant. -/
theorem date_branch (field : Nat → Char → Nat → List Char) (z : Int) (hz : 0 ≤ z ∧ z ≤ (lastDateSecond : Int)) :
    dateText field z = formatAt field z.toNat segments := by
  have h : (z < 0 ∨ (lastDateSecond : Int) < z) = False := eq_false (by omega)
  rw [dateText, ite_eq_right_of_eq_false _ _ h]

/-- Every other integer shows itself and " (not a date)". -/
theorem fallback_branch (field : Nat → Char → Nat → List Char) (z : Int) (hz : z < 0 ∨ (lastDateSecond : Int) < z) :
    dateText field z = intText z ++ notADate := by
  rw [dateText, ite_eq_left_of_eq_true _ _ (eq_true hz)]

/-- The date text is the day, month, year, hour, minute and second of the instant, then " UTC". -/
theorem date_shape (field : Nat → Char → Nat → List Char) (t : Nat) :
    formatAt field t segments =
      field t 'd' 1 ++ ' ' :: (field t 'M' 3 ++ ' ' :: (field t 'y' 4 ++ ',' :: ' ' :: (field t 'H' 2 ++ ':' ::
        (field t 'm' 2 ++ ':' :: (field t 's' 2 ++ [' ', 'U', 'T', 'C']))))) := by
  simp [formatAt, segments]

/-! ## The forms are prefix-disjoint -/

/-- Two texts that each start with a run of digits and then a character that is not a digit: if one is a prefix of the other, the runs
end at the same place, so the characters after them are the same. -/
theorem digits_then_prefix (D₁ D₂ r₁ r₂ : List Char) (x y : Char) (h₁ : isDigitText D₁ = true) (h₂ : isDigitText D₂ = true)
    (hx : ¬ (48 ≤ x.toNat ∧ x.toNat ≤ 57)) (hy : ¬ (48 ≤ y.toNat ∧ y.toNat ≤ 57))
    (hp : List.IsPrefix (D₁ ++ x :: r₁) (D₂ ++ y :: r₂)) : x = y ∧ List.IsPrefix r₁ r₂ := by
  induction D₁ generalizing D₂ with
  | nil =>
    cases D₂ with
    | nil => simpa using hp
    | cons d D₂ =>
      simp only [List.nil_append, List.cons_append, List.cons_prefix_cons] at hp
      simp only [isDigitText, List.all_cons, Bool.and_eq_true, decide_eq_true_eq] at h₂
      exact absurd (hp.1 ▸ h₂.1) hx
  | cons d D₁ ih =>
    cases D₂ with
    | nil =>
      simp only [List.nil_append, List.cons_append, List.cons_prefix_cons] at hp
      simp only [isDigitText, List.all_cons, Bool.and_eq_true, decide_eq_true_eq] at h₁
      exact absurd (hp.1 ▸ h₁.1) hy
    | cons e D₂ =>
      simp only [List.cons_append, List.cons_prefix_cons] at hp
      simp only [isDigitText, List.all_cons, Bool.and_eq_true] at h₁ h₂
      exact ih D₂ h₁.2 h₂.2 hp.2

/-- Digits, a space, then `c₁`, as a prefix of digits, a space, then `c₂`: `c₁ = c₂`. -/
theorem after_digits {D₁ D₂ r₁ r₂ : List Char} {c₁ c₂ : Char} (h₁ : isDigitText D₁ = true) (h₂ : isDigitText D₂ = true)
    (hp : List.IsPrefix (D₁ ++ ' ' :: c₁ :: r₁) (D₂ ++ ' ' :: c₂ :: r₂)) : c₁ = c₂ :=
  (List.cons_prefix_cons.mp (digits_then_prefix D₁ D₂ _ _ ' ' ' ' h₁ h₂ (by decide) (by decide) hp).2).1

/-- The date text is one or more digits (the day), a space, then a capital letter (the month's), and it starts with a digit. -/
theorem date_form (field : Nat → Char → Nat → List Char) (hf : Fields field) (z : Int) (hz : 0 ≤ z ∧ z ≤ (lastDateSecond : Int)) :
    ∃ d D c r, dateText field z = (d :: D) ++ ' ' :: c :: r ∧ isDigitText (d :: D) = true ∧ 48 ≤ d.toNat ∧ 65 ≤ c.toNat ∧
      c.toNat ≤ 90 := by
  obtain ⟨⟨hne, hdig⟩, c, cs, hm, hc₁, hc₂⟩ := hf z.toNat
  rw [date_branch field z hz, date_shape, hm]
  cases hd : field z.toNat 'd' 1 with
  | nil => exact absurd hd hne
  | cons d D =>
    rw [hd] at hdig
    have h48 : 48 ≤ d.toNat := by
      simp only [isDigitText, List.all_cons, Bool.and_eq_true, decide_eq_true_eq] at hdig
      exact hdig.1.1
    exact ⟨d, D, c, _, rfl, hdig, h48, hc₁, hc₂⟩

/-- The text of the date form is never a prefix of the fallback's, nor the fallback's of the date's, so the forms are prefix-disjoint. -/
theorem forms_prefix_disjoint (field : Nat → Char → Nat → List Char) (hf : Fields field) (z w : Int)
    (hz : 0 ≤ z ∧ z ≤ (lastDateSecond : Int)) (hw : w < 0 ∨ (lastDateSecond : Int) < w) :
    ¬ List.IsPrefix (dateText field z) (dateText field w) ∧ ¬ List.IsPrefix (dateText field w) (dateText field z) := by
  obtain ⟨d, D, c, r, hdate, hD, h48, hc₁, hc₂⟩ := date_form field hf z hz
  rw [hdate, fallback_branch field w hw, intText]
  by_cases hneg : w < 0
  · -- The fallback starts with "-", and the date with a digit.
    rw [ite_eq_left_of_eq_true _ _ (eq_true hneg)]
    have hd : d ≠ '-' := by
      intro h
      subst h
      exact absurd h48 (by decide)
    constructor
    · intro hp
      exact hd (List.cons_prefix_cons.mp hp).1
    · intro hp
      exact hd (List.cons_prefix_cons.mp hp).1.symm
  · -- Both start with digits and a space; then the date has a capital letter and the fallback "(".
    rw [ite_eq_right_of_eq_false _ _ (eq_false hneg)]
    have hfall : dec w.natAbs ++ notADate = dec w.natAbs ++ ' ' :: '(' :: notADate.drop 2 := rfl
    have hc : c ≠ '(' := by
      intro h
      subst h
      exact absurd hc₁ (by decide)
    rw [hfall]
    constructor
    · intro hp
      exact hc (after_digits hD (dec_isDigitText _) hp)
    · intro hp
      exact hc (after_digits (dec_isDigitText _) hD hp).symm

/-! ## The reader gets the integer back from the fallback -/

/-- A reader's integer from a decimal text: "-" then digits is below zero, digits alone are not; any other text is refused. -/
def readInt : List Char → Option Int
  | [] => none
  | c :: cs =>
    if c = '-' then (if cs ≠ [] ∧ isDigitText cs = true then some (-(val cs : Int)) else none)
    else if isDigitText (c :: cs) = true then some (val (c :: cs) : Int) else none

/-- A reader's integer from a row: the integer before " (not a date)", and nothing from a text that does not end so. -/
def readNotADate (l : List Char) : Option Int :=
  if notADate.reverse.isPrefixOf l.reverse then readInt (l.reverse.drop notADate.length).reverse else none

theorem readInt_intText (z : Int) : readInt (intText z) = some z := by
  by_cases hneg : z < 0
  · rw [intText, ite_eq_left_of_eq_true _ _ (eq_true hneg)]
    have hcond : (dec z.natAbs ≠ [] ∧ isDigitText (dec z.natAbs) = true) = True :=
      eq_true ⟨dec_ne_nil _, dec_isDigitText _⟩
    simp only [readInt, ite_true, hcond, val_dec, Option.some.injEq]
    rcases Int.natAbs_eq z with h | h <;> omega
  · rw [intText, ite_eq_right_of_eq_false _ _ (eq_false hneg)]
    have hdig := dec_isDigitText z.natAbs
    have hval := val_dec z.natAbs
    cases hd : dec z.natAbs with
    | nil => exact absurd hd (dec_ne_nil _)
    | cons c cs =>
      rw [hd] at hdig hval
      have hc : c ≠ '-' := by
        intro h
        subst h
        simp only [isDigitText, List.all_cons, Bool.and_eq_true, decide_eq_true_eq] at hdig
        exact absurd hdig.1 (by decide)
      simp only [readInt, hc, ite_false, hdig, ite_true, hval, Option.some.injEq]
      rcases Int.natAbs_eq z with h | h <;> omega

/-- The reader gets every fallback's integer back, so two fallbacks never show the same text. -/
theorem readback_fallback (field : Nat → Char → Nat → List Char) (w : Int) (hw : w < 0 ∨ (lastDateSecond : Int) < w) :
    readNotADate (dateText field w) = some w := by
  rw [fallback_branch field w hw, readNotADate, List.reverse_append]
  have hpre : notADate.reverse.isPrefixOf (notADate.reverse ++ (intText w).reverse) = true :=
    List.isPrefixOf_iff_prefix.mpr (List.prefix_append _ _)
  rw [List.drop_left' List.length_reverse, List.reverse_reverse, readInt_intText]
  simp [hpre]

/-- The reader refuses the date text: it ends in " UTC", not in " (not a date)", so a date is never read as a number. -/
theorem date_not_read (field : Nat → Char → Nat → List Char) (z : Int) (hz : 0 ≤ z ∧ z ≤ (lastDateSecond : Int)) :
    readNotADate (dateText field z) = none := by
  rw [date_branch field z hz, date_shape]
  simp [readNotADate, notADate, List.isPrefixOf]

/-! ## `untilText`: the deadline text of a #660 step

`untilText(seconds)` (`chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepCall.kt`) writes a step's deadline or expiry the
same way with another pattern, `UNTIL`, such as "2027-01-15 08:00:59 UTC", or "N (not a date)" with the same bound and fallback text.
The year of `UNTIL` is `yyyy`, which the JDK writes as four or more digits, with "+" in front after year 9999 ("+999999999-12-31
23:59:59 UTC"). The only property of its fields the proofs use (`UntilFields`) is that: the year is one or more decimal digits, with or
without "+" in front. `UNTIL` has no locale; its fields are all numbers, which the JDK writes in ASCII digits for every locale. -/

/-- The pattern of `UNTIL`, part by part: year, month, day, hour, minute, second, then " UTC". -/
def untilSegments : List Seg :=
  [.field 'y' 4, .text ['-'], .field 'M' 2, .text ['-'], .field 'd' 2, .text [' '], .field 'H' 2, .text [':'], .field 'm' 2,
    .text [':'], .field 's' 2, .text [' '], .text ['U', 'T', 'C']]

/-- The pattern string `UNTIL` is made from; the pin below checks that `StepCall.kt` passes exactly this string. -/
def untilPattern : String := String.ofList (untilSegments.flatMap Seg.spell)

/-- The trusted property of the JDK's `yyyy`: one or more decimal digits, with or without "+" in front. -/
def UntilFields (field : Nat → Char → Nat → List Char) : Prop :=
  ∀ t, ∃ p D, field t 'y' 4 = p ++ D ∧ (p = [] ∨ p = ['+']) ∧ D ≠ [] ∧ isDigitText D = true

/-- `untilText(seconds)`: the fallback below zero or after `lastDateSecond`, and the `UNTIL` text of the instant otherwise. -/
def untilText (field : Nat → Char → Nat → List Char) (z : Int) : List Char :=
  if z < 0 ∨ (lastDateSecond : Int) < z then intText z ++ notADate else formatAt field z.toNat untilSegments

/-- Every second from 0 to `lastDateSecond` shows the `UNTIL` text of its instant. -/
theorem until_date_branch (field : Nat → Char → Nat → List Char) (z : Int) (hz : 0 ≤ z ∧ z ≤ (lastDateSecond : Int)) :
    untilText field z = formatAt field z.toNat untilSegments := by
  have h : (z < 0 ∨ (lastDateSecond : Int) < z) = False := eq_false (by omega)
  rw [untilText, ite_eq_right_of_eq_false _ _ h]

/-- Every other integer shows itself and " (not a date)". -/
theorem until_fallback_branch (field : Nat → Char → Nat → List Char) (z : Int) (hz : z < 0 ∨ (lastDateSecond : Int) < z) :
    untilText field z = intText z ++ notADate := by
  rw [untilText, ite_eq_left_of_eq_true _ _ (eq_true hz)]

/-- The `UNTIL` text is the year, month, day, hour, minute and second of the instant, then " UTC": it shows the second. -/
theorem until_shape (field : Nat → Char → Nat → List Char) (t : Nat) :
    formatAt field t untilSegments =
      field t 'y' 4 ++ '-' :: (field t 'M' 2 ++ '-' :: (field t 'd' 2 ++ ' ' :: (field t 'H' 2 ++ ':' ::
        (field t 'm' 2 ++ ':' :: (field t 's' 2 ++ [' ', 'U', 'T', 'C']))))) := by
  simp [formatAt, untilSegments]

/-- Two texts whose first characters differ are not prefixes of each other. -/
theorem head_ne_not_prefix {a b : Char} {r s : List Char} (h : a ≠ b) :
    ¬ List.IsPrefix (a :: r) (b :: s) ∧ ¬ List.IsPrefix (b :: s) (a :: r) :=
  ⟨fun hp => h (List.cons_prefix_cons.mp hp).1, fun hp => h (List.cons_prefix_cons.mp hp).1.symm⟩

/-- The text of the date form is never a prefix of the fallback's, nor the fallback's of the date's. A year with "+" starts with "+",
which a fallback never does. A year without it is digits then "-", and a fallback is "-" then digits, or digits then " ". -/
theorem until_forms_prefix_disjoint (field : Nat → Char → Nat → List Char) (hf : UntilFields field) (z w : Int)
    (hz : 0 ≤ z ∧ z ≤ (lastDateSecond : Int)) (hw : w < 0 ∨ (lastDateSecond : Int) < w) :
    ¬ List.IsPrefix (untilText field z) (untilText field w) ∧ ¬ List.IsPrefix (untilText field w) (untilText field z) := by
  obtain ⟨p, D, hy, hp, hD, hdig⟩ := hf z.toNat
  rw [until_date_branch field z hz, until_shape, hy, until_fallback_branch field w hw, intText]
  generalize field z.toNat 'M' 2 ++ _ = rest
  have hdec := dec_isDigitText w.natAbs
  cases hdw : dec w.natAbs with
  | nil => exact absurd hdw (dec_ne_nil _)
  | cons e E =>
    rw [hdw] at hdec
    have he : ¬ (48 ≤ e.toNat ∧ e.toNat ≤ 57) → False := by
      intro hne
      simp only [isDigitText, List.all_cons, Bool.and_eq_true, decide_eq_true_eq] at hdec
      exact hne hdec.1
    rcases hp with rfl | rfl
    · cases D with
      | nil => exact absurd rfl hD
      | cons d D' =>
        have hd : 48 ≤ d.toNat ∧ d.toNat ≤ 57 := by
          simp only [isDigitText, List.all_cons, Bool.and_eq_true, decide_eq_true_eq] at hdig
          exact hdig.1
        by_cases hneg : w < 0
        · rw [ite_eq_left_of_eq_true _ _ (eq_true hneg)]
          simp only [List.nil_append, List.cons_append]
          exact head_ne_not_prefix (fun h => by subst h; exact absurd hd (by decide))
        · rw [ite_eq_right_of_eq_false _ _ (eq_false hneg)]
          have hfall : (e :: E) ++ notADate = (e :: E) ++ ' ' :: notADate.drop 1 := rfl
          rw [hfall, List.nil_append]
          constructor
          · intro hpre
            exact absurd (digits_then_prefix _ _ _ _ '-' ' ' hdig hdec (by decide) (by decide) hpre).1 (by decide)
          · intro hpre
            exact absurd (digits_then_prefix _ _ _ _ ' ' '-' hdec hdig (by decide) (by decide) hpre).1 (by decide)
    · by_cases hneg : w < 0
      · rw [ite_eq_left_of_eq_true _ _ (eq_true hneg)]
        simp only [List.cons_append]
        exact head_ne_not_prefix (by decide)
      · rw [ite_eq_right_of_eq_false _ _ (eq_false hneg)]
        simp only [List.cons_append]
        exact head_ne_not_prefix (fun h => he (by subst h; decide))

/-- The reader gets every fallback's integer back, so two fallbacks never show the same text. -/
theorem until_readback_fallback (field : Nat → Char → Nat → List Char) (w : Int) (hw : w < 0 ∨ (lastDateSecond : Int) < w) :
    readNotADate (untilText field w) = some w := by
  rw [until_fallback_branch field w hw, ← fallback_branch field w hw]
  exact readback_fallback field w hw

/-- The reader refuses the `UNTIL` text: it ends in " UTC", not in " (not a date)", so a date is never read as a number. -/
theorem until_date_not_read (field : Nat → Char → Nat → List Char) (z : Int) (hz : 0 ≤ z ∧ z ≤ (lastDateSecond : Int)) :
    readNotADate (untilText field z) = none := by
  rw [until_date_branch field z hz, until_shape]
  simp [readNotADate, notADate, List.isPrefixOf]

/-! ## The Kotlin the definitions above transcribe -/

/-- `Review.kt` and `StepCall.kt`, and the lines of them that the definitions above transcribe. Their patterns, fallback text and bound
are the ones above. -/
def transcribed : List (String × String) := [
  ("../core/model/src/main/kotlin/app/airvault/core/model/Review.kt",
    "private val LAST_DATE_SECOND: BigInteger = BigInteger.valueOf(LocalDateTime.MAX.toEpochSecond(ZoneOffset.UTC))
private val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern(\"" ++ pattern ++ "\", Locale.ENGLISH).withZone(ZoneOffset.UTC)
"),
  ("../core/model/src/main/kotlin/app/airvault/core/model/Review.kt",
    "fun dateText(seconds: BigInteger): String =
    if (seconds.signum() < 0 || seconds > LAST_DATE_SECOND) \"$seconds" ++ String.ofList notADate ++ "\"
    else DATE.format(Instant.ofEpochSecond(seconds.toLong()))
"),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepCall.kt",
    "private val UNTIL: DateTimeFormatter = DateTimeFormatter.ofPattern(\"" ++ untilPattern ++ "\").withZone(ZoneOffset.UTC)
"),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepCall.kt",
    "private val LAST_DATE_SECOND: BigInteger = BigInteger.valueOf(LocalDateTime.MAX.toEpochSecond(ZoneOffset.UTC))
"),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepCall.kt",
    "internal fun untilText(seconds: BigInteger): String =
    if (seconds.signum() < 0 || seconds > LAST_DATE_SECOND) \"$seconds" ++ String.ofList notADate ++ "\"
    else UNTIL.format(Instant.ofEpochSecond(seconds.toLong()))
"),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/Display.kt", r#"        override fun text(value: StepValue): String = untilText(value.peekWord())
"#),
  ("../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/EvmTypedReview.kt", r#"        text(label, dateText(seconds), field)
"#),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/UniversalRouterSteps.kt", r#"                warning("${ContractCall.UNLIMITED_APPROVAL_PREFIX} $who can spend all of your ${call.symbolOf(token.peekAddress())} until ${untilText(expiration.peekWord())}")
"#)]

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
def pinWithin : List (String × String) :=
  [(r#"        override fun text(value: StepValue): String = untilText(value.peekWord())"#,
   r#"    object Date : Identifying {"#),
  (r#"        text(label, dateText(seconds), field)"#,
   r#"    fun date(label: String, seconds: BigInteger, field: FieldPath?) {"#),
  (r#"                warning("${ContractCall.UNLIMITED_APPROVAL_PREFIX} $who can spend all of your ${call.symbolOf(token.peekAddress())} until ${untilText(expiration.peekWord())}")"#,
   r#"    private fun permitLine(call: StepCall, part: StepValue, spender: StepValue, detail: List<StepValue>, inBatch: Boolean): Step {"#)]

/- Fails the check unless each piece transcribed above occurs exactly once outside comments in its file, inside the declaration
it transcribes (`pinCheck`, #2328): a change to any of it must change its transcription here, and then its proof must still go
through, and a stray copy in a comment or in another declaration does not satisfy it. -/
#eval show IO Unit from do
  for (file, text) in transcribed do
    let within := pinWithin.lookup (text.splitOn "\n" |>.headD "")
    match pinCheck file within text (← IO.FS.readFile file) with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/DateText.lean proves."
