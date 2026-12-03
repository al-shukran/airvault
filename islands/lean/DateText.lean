/-!
# FS-656-P2: the date text of a typed-data review row and of a #660 step; FS-660 property 2 for `Display.Date` and `Display.CowOrder`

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

FS-660 property 2 (#2565): `Display.Date` shows a word as `untilText` writes it, and two integers never show the same text
(`until_injective`). That needs one more trusted property of the JDK's `UNTIL` fields (`UntilClock`): the month, day, hour, minute and
second are each written with two characters, and a UTC year, month, day, hour, minute and second name one second;
`untilClock_consistent` shows some clock has both trusted properties. `Display.CowOrder` shows a 56-byte CoW Protocol order UID as
`CowSteps.orderText` writes it, and two UIDs never show the same text (`orderText_injective`); its section below says how, and copies
the grouping of `AddressText.lean` and the hex text and account names of `TokenText.lean` with their proofs.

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

/-! ## `Display.Date`: two seconds never show one `UNTIL` text (FS-660 property 2, #2565)

`Display.Date` shows a word as `untilText` writes it. Two integers that show the same text are one integer (`until_injective`): a date
and a fallback never share a text (`until_forms_prefix_disjoint`), the reader gets the integer back from a fallback
(`until_readback_fallback`), and two dates with one text have the same six fields, which name one second (`UntilClock`). -/

/-- The trusted properties of the JDK's `UNTIL` clock: the month, day, hour, minute and second are each written with two characters
(`MM`, `dd`, `HH`, `mm` and `ss` are numbers below 100 written with two digits), and two seconds from 0 to `lastDateSecond` whose year,
month, day, hour, minute and second texts are the same are one second (a UTC date and time to the second names one instant). -/
def UntilClock (field : Nat → Char → Nat → List Char) : Prop :=
  (∀ t, (field t 'M' 2).length = 2 ∧ (field t 'd' 2).length = 2 ∧ (field t 'H' 2).length = 2 ∧ (field t 'm' 2).length = 2 ∧
    (field t 's' 2).length = 2) ∧
  ∀ t u, t ≤ lastDateSecond → u ≤ lastDateSecond → field t 'y' 4 = field u 'y' 4 → field t 'M' 2 = field u 'M' 2 →
    field t 'd' 2 = field u 'd' 2 → field t 'H' 2 = field u 'H' 2 → field t 'm' 2 = field u 'm' 2 → field t 's' 2 = field u 's' 2 →
    t = u

/-- Two texts that start with parts of the same length, then the same character, are those parts and the same rest. -/
theorem split_two {a b r s : List Char} {x y : Char} (hl : a.length = b.length) (h : a ++ x :: r = b ++ y :: s) :
    a = b ∧ x = y ∧ r = s := by
  obtain ⟨h1, h2⟩ := List.append_inj h hl
  exact ⟨h1, (List.cons.inj h2).1, (List.cons.inj h2).2⟩

/-- `Display.Date`: two integers never show the same `untilText`. -/
theorem until_injective (field : Nat → Char → Nat → List Char) (hf : UntilFields field) (hc : UntilClock field) (z w : Int)
    (h : untilText field z = untilText field w) : z = w := by
  by_cases hz : 0 ≤ z ∧ z ≤ (lastDateSecond : Int) <;> by_cases hw : 0 ≤ w ∧ w ≤ (lastDateSecond : Int)
  · rw [until_date_branch field z hz, until_date_branch field w hw, until_shape, until_shape] at h
    obtain ⟨hM, hd, hH, hm, hs⟩ := hc.1 z.toNat
    obtain ⟨hM', hd', hH', hm', hs'⟩ := hc.1 w.toNat
    have hy : (field z.toNat 'y' 4).length = (field w.toNat 'y' 4).length := by
      have := congrArg List.length h
      simp only [List.length_append, List.length_cons, hM, hd, hH, hm, hs, hM', hd', hH', hm', hs'] at this
      omega
    obtain ⟨e1, -, h⟩ := split_two hy h
    obtain ⟨e2, -, h⟩ := split_two (hM.trans hM'.symm) h
    obtain ⟨e3, -, h⟩ := split_two (hd.trans hd'.symm) h
    obtain ⟨e4, -, h⟩ := split_two (hH.trans hH'.symm) h
    obtain ⟨e5, -, h⟩ := split_two (hm.trans hm'.symm) h
    have e6 := (List.append_inj h (hs.trans hs'.symm)).1
    have := hc.2 z.toNat w.toNat (by omega) (by omega) e1 e2 e3 e4 e5 e6
    omega
  · exact absurd (h ▸ List.prefix_refl _) (until_forms_prefix_disjoint field hf z w hz (by omega)).1
  · exact absurd (h ▸ List.prefix_refl _) (until_forms_prefix_disjoint field hf w z hw (by omega)).2
  · have h1 := until_readback_fallback field z (by omega)
    rw [h, until_readback_fallback field w (by omega)] at h1
    exact (Option.some.inj h1).symm

/-- Some clock has both trusted properties (one whose year is the second's own digits), so `until_injective` does not hold vacuously. -/
theorem untilClock_consistent : ∃ field, UntilFields field ∧ UntilClock field := by
  refine ⟨fun t c _ => if c = 'y' then dec t else ['0', '0'],
    fun t => ⟨[], dec t, by simp, Or.inl rfl, dec_ne_nil t, dec_isDigitText t⟩, fun t => by simp, ?_⟩
  intro t u _ _ hy _ _ _ _ _
  simp only [ite_true] at hy
  rw [← val_dec t, ← val_dec u, hy]

/-! ## `Display.CowOrder`: two order UIDs never show one text (FS-660 property 2, #2565)

`Display.CowOrder` shows the bytes of a CoW Protocol order UID as `CowSteps.orderText` writes them: the digest (bytes 0 to 31) as `0x`
and its 64 hex digits in groups of four, " for ", the owner (bytes 32 to 51) as `StepCall.who` names that address, ", valid until ",
and the expiry (bytes 52 to 55, big-endian) as `untilText` writes it. Any other length fails (`require`), so the domain is the UIDs of
56 bytes. Two UIDs that show the same text are one UID (`orderText_injective`): the digest holds no "o", so the first "o" ends it; the
owner's name holds no ",", so the first "," after it ends it; and each part gives back its bytes: the digest by `group_lossless` and
`hexText_injective`, the owner by `who_injective` (as `TokenText.lean` proves it), the expiry by `until_injective`.

The grouping (`AddressText.lean`), the hex text and the names of accounts (`TokenText.lean`) are copied here, with their proofs.
Trusted, besides `UntilFields` and `UntilClock`: `Keys.toChecksumAddress` sets the letter case of an address (`IsChecksum`, FS-660
Trusted Base); `copyOfRange(from, to)` gives bytes `from` to `to - 1`; `BigInteger(1, bytes)` is the big-endian value of the bytes;
`HEX[(b shr 4) and 15]` and `HEX[b and 15]` are the high and low digits of the byte `b`. -/

/-- `chunked(GROUP)` with `GROUP` of 4. -/
def chunks : List Char → List (List Char)
  | [] => []
  | a :: b :: c :: d :: rest => [a, b, c, d] :: chunks rest
  | [a] => [[a]]
  | [a, b] => [[a, b]]
  | [a, b, c] => [[a, b, c]]

/-- `joinToString(" ")`. -/
def joinSpace : List (List Char) → List Char
  | [] => []
  | [g] => g
  | g :: h :: rest => g ++ ' ' :: joinSpace (h :: rest)

def prefixOf (s : List Char) : List Char := if s.take 2 = ['0', 'x'] then ['0', 'x'] else []

def groupsOf (s : List Char) : List (List Char) := chunks (s.drop (prefixOf s).length)

/-- `AddressGroups.group`. -/
def group (s : List Char) : List Char := prefixOf s ++ joinSpace (groupsOf s)

theorem joinSpace_filter (gs : List (List Char)) :
    (joinSpace gs).filter (· != ' ') = (gs.flatten).filter (· != ' ') := by
  induction gs with
  | nil => rfl
  | cons g rest ih =>
    cases rest with
    | nil => simp [joinSpace]
    | cons h t => simp [joinSpace, ih]

theorem chunks_flatten : ∀ s : List Char, (chunks s).flatten = s
  | [] => rfl
  | [_] => rfl
  | [_, _] => rfl
  | [_, _, _] => rfl
  | _ :: _ :: _ :: _ :: rest => by simp [chunks, chunks_flatten rest]

theorem take_prefixOf (s : List Char) : s.take (prefixOf s).length = prefixOf s := by
  unfold prefixOf
  split
  next h => simpa using h
  next => simp

/-- Removing the spaces from `group s` leaves the characters of `s`, in order. -/
theorem group_lossless (s : List Char) : (group s).filter (· != ' ') = s.filter (· != ' ') := by
  have h1 : (groupsOf s).flatten = s.drop (prefixOf s).length := chunks_flatten _
  have h4 : prefixOf s ++ s.drop (prefixOf s).length = s := by
    have h := List.take_append_drop (prefixOf s).length s
    rwa [take_prefixOf] at h
  unfold group
  rw [List.filter_append, joinSpace_filter, h1, ← List.filter_append, h4]

/-- `HEX` of `Review.kt`: the digit of each value from 0 to 15. -/
def hexTable : List Char := ['0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'a', 'b', 'c', 'd', 'e', 'f']

def hexDigit (n : Nat) : Char := hexTable.getD n '0'

def hexVal (c : Char) : Option Nat :=
  if 48 ≤ c.toNat ∧ c.toNat ≤ 57 then some (c.toNat - 48)
  else if 97 ≤ c.toNat ∧ c.toNat ≤ 102 then some (c.toNat - 87)
  else if 65 ≤ c.toNat ∧ c.toNat ≤ 70 then some (c.toNat - 55)
  else none

theorem hexVal_hexDigit : ∀ n, n < 16 → hexVal (hexDigit n) = some n := by decide

/-- The two digits `hexText` writes for a byte `b < 256`: the high digit, then the low one. -/
def byteHex (b : Nat) : List Char := [hexDigit (b / 16 % 16), hexDigit (b % 16)]

/-- `hexText(bytes)` (`toHex`): the two digits of each byte, the first byte first. -/
def hexText : List Nat → List Char
  | [] => []
  | b :: bs => byteHex b ++ hexText bs

def readHex : List Char → Option (List Nat)
  | [] => some []
  | [_] => none
  | h :: l :: rest => do
    let hi ← hexVal h
    let lo ← hexVal l
    let bs ← readHex rest
    return (hi * 16 + lo) :: bs

theorem readHex_pair (hi lo : Nat) (hhi : hi < 16) (hlo : lo < 16) (rest : List Char) :
    readHex (hexDigit hi :: hexDigit lo :: rest) = (readHex rest).map (fun bs => (hi * 16 + lo) :: bs) := by
  rw [readHex, hexVal_hexDigit hi hhi, hexVal_hexDigit lo hlo]
  cases readHex rest <;> rfl

def Bytes (bs : List Nat) : Prop := ∀ b ∈ bs, b < 256

theorem read_hexText (bs : List Nat) (h : Bytes bs) : readHex (hexText bs) = some bs := by
  induction bs with
  | nil => rfl
  | cons b rest ih =>
    have hb : b < 256 := h b (by simp)
    have hrest : readHex (hexText rest) = some rest := ih fun c hc => h c (by simp [hc])
    have hsum : b / 16 % 16 * 16 + b % 16 = b := by omega
    show readHex (hexDigit (b / 16 % 16) :: hexDigit (b % 16) :: hexText rest) = some (b :: rest)
    rw [readHex_pair (b / 16 % 16) (b % 16) (by omega) (by omega) (hexText rest), hrest, hsum]
    rfl

/-- Two different lists of bytes never have the same hex text. -/
theorem hexText_injective (bs cs : List Nat) (hb : Bytes bs) (hc : Bytes cs) (h : hexText bs = hexText cs) : bs = cs := by
  have h1 := read_hexText bs hb
  have h2 := read_hexText cs hc
  rw [h] at h1
  exact Option.some.inj (h1.symm.trans h2)

theorem hexText_length : ∀ bs : List Nat, (hexText bs).length = 2 * bs.length
  | [] => rfl
  | b :: bs => by simp only [hexText, byteHex, List.length_append, List.length_cons, List.length_nil, hexText_length bs]; omega

/-- The digits of a lowercase hex text. -/
def hexChars : List Char := "0123456789abcdef".toList

theorem hexDigit_mem : ∀ n, n < 16 → hexDigit n ∈ hexChars := by decide

theorem hexText_chars : ∀ (bs : List Nat) (c : Char), c ∈ hexText bs → c ∈ hexChars
  | [], _, h => by simp [hexText] at h
  | b :: bs, c, h => by
    simp only [hexText, byteHex, List.mem_append, List.mem_cons, List.not_mem_nil, or_false] at h
    rcases h with (rfl | rfl) | h
    · exact hexDigit_mem _ (Nat.mod_lt _ (by decide))
    · exact hexDigit_mem _ (Nat.mod_lt _ (by decide))
    · exact hexText_chars bs c h

/-- A lowercase address: `0x` and 40 lowercase hex digits. -/
def IsAddress (a : List Char) : Prop := ∃ h : List Char, a = '0' :: 'x' :: h ∧ h.length = 40 ∧ ∀ c ∈ h, c ∈ hexChars

theorem address_chars (a : List Char) (h : IsAddress a) (c : Char) (hc : c ∈ a) : c ∈ 'x' :: hexChars := by
  obtain ⟨t, rfl, _, ht⟩ := h
  rcases List.mem_cons.1 hc with rfl | hc
  · decide
  rcases List.mem_cons.1 hc with rfl | hc
  · decide
  · exact List.mem_cons_of_mem _ (ht c hc)

/-- `"0x" + bytes.toHex()`, as `ownerOf` writes the owner. -/
def addressText (bs : List Nat) : List Char := '0' :: 'x' :: hexText bs

theorem addressText_isAddress (bs : List Nat) (h : bs.length = 20) : IsAddress (addressText bs) :=
  ⟨hexText bs, rfl, by rw [hexText_length, h], hexText_chars bs⟩

/-- What the checksum of web3j is trusted for (`Keys.toChecksumAddress`, FS-660 Trusted Base): it sets the letter case of an address. -/
def IsChecksum (checksum : List Char → List Char) : Prop := ∀ a, IsAddress a → (checksum a).map Char.toLower = a

def addressChar (c : Char) : Bool := ('x' :: hexChars).contains c.toLower

/-- What the names of accounts read of a `StepCall`: the signer and the message sender. -/
structure Call where
  from_ : List Char
  caller : List Char

section Accounts

variable (checksum : List Char → List Char) (hck : IsChecksum checksum) (isMulticall : List Char → Bool)

/-- `fullAddress(address)` of `StepCall.kt`. -/
def fullAddress (a : List Char) : List Char := group (checksum a)

include hck in
theorem checksum_no_char (a : List Char) (h : IsAddress a) (c : Char) (hc : addressChar c = false) : c ∉ checksum a := fun m => by
  have h1 : c.toLower ∈ a := by rw [← hck a h]; exact List.mem_map_of_mem m
  have h2 : addressChar c = true := by simpa [addressChar] using address_chars a h _ h1
  rw [hc] at h2
  exact absurd h2 (by decide)

include hck in
theorem fullAddress_injective (a b : List Char) (ha : IsAddress a) (hb : IsAddress b)
    (h : fullAddress checksum a = fullAddress checksum b) : a = b := by
  have key (x : List Char) (hx : IsAddress x) : (fullAddress checksum x).filter (· != ' ') = checksum x := by
    unfold fullAddress
    rw [group_lossless]
    apply List.filter_eq_self.2
    intro c hc
    have hne : c ≠ ' ' := fun e => checksum_no_char checksum hck x hx ' ' (by decide) (e ▸ hc)
    simpa using hne
  have h2 := key a ha
  rw [h, key b hb] at h2
  rw [← hck a ha, ← hck b hb, h2]

include hck in
theorem fullAddress_no_char (a : List Char) (h : IsAddress a) (c : Char) (hc : addressChar c = false) (hs : c ≠ ' ') :
    c ∉ fullAddress checksum a := fun m => by
  have h1 : c ∈ (group (checksum a)).filter (· != ' ') := List.mem_filter.2 ⟨m, by simpa using hs⟩
  rw [group_lossless] at h1
  exact checksum_no_char checksum hck a h c hc (List.mem_filter.1 h1).1

include hck in
theorem fullAddress_ne (a s : List Char) (ha : IsAddress a) (c : Char) (hc : addressChar c = false) (hs : c ≠ ' ') (hm : c ∈ s) :
    fullAddress checksum a ≠ s := fun e => fullAddress_no_char checksum hck a ha c hc hs (e ▸ hm)

/-- `callerName`. `isMulticall` is `equals(MULTICALL3_ADDRESS, ignoreCase = true)`, of which nothing is assumed. -/
def Call.callerName (c : Call) : List Char :=
  if c.caller = c.from_ then "you".toList
  else if isMulticall c.caller then "Multicall3".toList else fullAddress checksum c.caller

/-- `who(address)`. -/
def Call.who (c : Call) (address : List Char) : List Char :=
  if address = c.from_ then "you".toList
  else if address = c.caller then c.callerName checksum isMulticall else fullAddress checksum address

/-- The three ways `who` names an account. -/
theorem who_cases (c : Call) (a : List Char) :
    (a = c.from_ ∧ c.who checksum isMulticall a = "you".toList) ∨
    (a = c.caller ∧ c.who checksum isMulticall a = "Multicall3".toList) ∨
    c.who checksum isMulticall a = fullAddress checksum a := by
  unfold Call.who
  by_cases h1 : a = c.from_
  · exact Or.inl ⟨h1, by rw [ite_eq_left h1]⟩
  · rw [ite_eq_right h1]
    by_cases h2 : a = c.caller
    · rw [ite_eq_left h2]
      unfold Call.callerName
      rw [ite_eq_right (fun e => h1 (h2.trans e))]
      cases hm : isMulticall c.caller with
      | true => exact Or.inr (Or.inl ⟨h2, by simp⟩)
      | false => exact Or.inr (Or.inr (by simp [h2]))
    · exact Or.inr (Or.inr (by rw [ite_eq_right h2]))

include hck in
/-- `who` names two accounts alike only when they are one. -/
theorem who_injective (c : Call) (a b : List Char) (ha : IsAddress a) (hb : IsAddress b)
    (h : c.who checksum isMulticall a = c.who checksum isMulticall b) : a = b := by
  have ny (x : List Char) (hx : IsAddress x) : fullAddress checksum x ≠ "you".toList :=
    fullAddress_ne checksum hck x _ hx 'o' (by decide) (by decide) (by decide)
  have nm (x : List Char) (hx : IsAddress x) : fullAddress checksum x ≠ "Multicall3".toList :=
    fullAddress_ne checksum hck x _ hx 'M' (by decide) (by decide) (by decide)
  have ym : "you".toList ≠ "Multicall3".toList := by decide
  rcases who_cases checksum isMulticall c a with ⟨h1, e1⟩ | ⟨h1, e1⟩ | e1 <;>
    rcases who_cases checksum isMulticall c b with ⟨h2, e2⟩ | ⟨h2, e2⟩ | e2 <;> rw [e1, e2] at h
  · exact h1.trans h2.symm
  · exact absurd h ym
  · exact absurd h.symm (ny b hb)
  · exact absurd h.symm ym
  · exact h1.trans h2.symm
  · exact absurd h.symm (nm b hb)
  · exact absurd h (ny a ha)
  · exact absurd h (nm a ha)
  · exact fullAddress_injective checksum hck a b ha hb h

include hck in
/-- The name of an account never holds a comma. -/
theorem who_no_comma (c : Call) (a : List Char) (ha : IsAddress a) : ',' ∉ c.who checksum isMulticall a := by
  rcases who_cases checksum isMulticall c a with ⟨_, e⟩ | ⟨_, e⟩ | e <;> rw [e]
  · decide
  · decide
  · exact fullAddress_no_char checksum hck a ha ',' (by decide) (by decide)

end Accounts

/-- Bytes of a CoW Protocol order UID: the digest, the owner, then the expiry (`DIGEST_BYTES`, `OWNER_BYTES`, `UID_BYTES`). -/
def digestBytes : Nat := 32
def ownerBytes : Nat := 20
def uidBytes : Nat := 56

/-- `BigInteger(1, bytes)`: the big-endian value of the bytes. -/
def bigEndian (bs : List Nat) : Nat := bs.foldl (fun acc b => acc * 256 + b) 0

/-- The words between the parts of the text. -/
def forWords : String := " for "
def validUntilWords : String := ", valid until "

/-- `ownerOf(uid)`: the owner's bytes, `copyOfRange(DIGEST_BYTES, DIGEST_BYTES + OWNER_BYTES)`, as an address. -/
def ownerOf (uid : List Nat) : List Char := addressText ((uid.drop digestBytes).take ownerBytes)

/-- `orderText(call, uid)`: none where `require` throws. -/
def orderText (field : Nat → Char → Nat → List Char) (checksum : List Char → List Char) (isMulticall : List Char → Bool) (c : Call)
    (uid : List Nat) : Option (List Char) :=
  if uid.length = uidBytes then
    some (group ('0' :: 'x' :: hexText (uid.take digestBytes)) ++ (forWords.toList ++ (c.who checksum isMulticall (ownerOf uid) ++
      (validUntilWords.toList ++ untilText field (bigEndian (uid.drop (digestBytes + ownerBytes)) : Int)))))
  else none

/-- Two texts that are a part without the character `m`, then `m`, then a rest, split at the same place. -/
theorem split_mark {m : Char} : ∀ {x y r s : List Char}, m ∉ x → m ∉ y → x ++ m :: r = y ++ m :: s → x = y ∧ r = s
  | [], [], _, _, _, _, h => ⟨rfl, (List.cons.inj h).2⟩
  | [], b :: _, _, _, _, hy, h => absurd (List.mem_cons.2 (Or.inl (List.cons.inj h).1)) hy
  | a :: _, [], _, _, hx, _, h => absurd (List.mem_cons.2 (Or.inl (List.cons.inj h).1.symm)) hx
  | a :: x, b :: y, _, _, hx, hy, h => by
    obtain ⟨hab, h⟩ := List.cons.inj h
    obtain ⟨e1, e2⟩ := split_mark (fun hm => hx (List.mem_cons_of_mem _ hm)) (fun hm => hy (List.mem_cons_of_mem _ hm)) h
    exact ⟨by rw [hab, e1], e2⟩

/-- A text without "o", then " for ", then a rest: the first "o" splits two such texts at the same place. -/
theorem split_for {d1 d2 r1 r2 : List Char} (h1 : 'o' ∉ d1) (h2 : 'o' ∉ d2)
    (h : d1 ++ (forWords.toList ++ r1) = d2 ++ (forWords.toList ++ r2)) : d1 = d2 ∧ r1 = r2 := by
  have hw : forWords.toList = [' ', 'f', 'o', 'r', ' '] := by decide
  rw [hw] at h
  have := split_mark (m := 'o') (x := d1 ++ [' ', 'f']) (y := d2 ++ [' ', 'f']) (r := 'r' :: ' ' :: r1) (s := 'r' :: ' ' :: r2)
    (by simp [h1]) (by simp [h2]) (by simpa using h)
  exact ⟨List.append_cancel_right this.1, (List.cons.inj (List.cons.inj this.2).2).2⟩

/-- A text without ",", then ", valid until ", then a rest: the first "," splits two such texts at the same place. -/
theorem split_valid {w1 w2 r1 r2 : List Char} (h1 : ',' ∉ w1) (h2 : ',' ∉ w2)
    (h : w1 ++ (validUntilWords.toList ++ r1) = w2 ++ (validUntilWords.toList ++ r2)) : w1 = w2 ∧ r1 = r2 := by
  have hw : validUntilWords.toList = ',' :: " valid until ".toList := by decide
  rw [hw] at h
  obtain ⟨e1, e2⟩ := split_mark h1 h2 h
  exact ⟨e1, List.append_cancel_left e2⟩

/-- The digest text holds no "o", and without its spaces it is `0x` and the digest's hex. -/
theorem digest_parts (bs : List Nat) :
    'o' ∉ group ('0' :: 'x' :: hexText bs) ∧ (group ('0' :: 'x' :: hexText bs)).filter (· != ' ') = '0' :: 'x' :: hexText bs := by
  have hns : ∀ c ∈ ('0' :: 'x' :: hexText bs), c ≠ ' ' := by
    intro c hc
    rcases List.mem_cons.1 hc with rfl | hc
    · decide
    rcases List.mem_cons.1 hc with rfl | hc
    · decide
    · intro e; subst e; exact absurd (hexText_chars bs ' ' hc) (by decide)
  have hf : ('0' :: 'x' :: hexText bs).filter (· != ' ') = '0' :: 'x' :: hexText bs :=
    List.filter_eq_self.2 fun c hc => by simpa using hns c hc
  refine ⟨fun ho => ?_, by rw [group_lossless, hf]⟩
  have h1 : 'o' ∈ (group ('0' :: 'x' :: hexText bs)).filter (· != ' ') := List.mem_filter.2 ⟨ho, by decide⟩
  rw [group_lossless, hf] at h1
  rcases List.mem_cons.1 h1 with h | h
  · exact absurd h (by decide)
  rcases List.mem_cons.1 h with h | h
  · exact absurd h (by decide)
  · exact absurd (hexText_chars bs 'o' h) (by decide)

/-- Four bytes are their big-endian value. -/
theorem bigEndian_four (a b c d : Nat) : bigEndian [a, b, c, d] = ((a * 256 + b) * 256 + c) * 256 + d := by
  simp [bigEndian]

/-- `Display.CowOrder`: two order UIDs that show the same text are one UID. -/
theorem orderText_injective (field : Nat → Char → Nat → List Char) (hf : UntilFields field) (hc : UntilClock field)
    (checksum : List Char → List Char) (hck : IsChecksum checksum) (isMulticall : List Char → Bool) (c : Call) (u v : List Nat)
    (hu : Bytes u) (hv : Bytes v) (t : List Char) (h1 : orderText field checksum isMulticall c u = some t)
    (h2 : orderText field checksum isMulticall c v = some t) : u = v := by
  unfold orderText at h1 h2
  split at h1
  · split at h2
    · rename_i lu lv
      injection h1 with h1
      injection h2 with h2
      rw [← h2] at h1
      -- The digest ends at the first "o", the one of " for "; the owner's name at the first ",", the one of ", valid until ".
      have hd1 := digest_parts (u.take digestBytes)
      have hd2 := digest_parts (v.take digestBytes)
      have ou : IsAddress (ownerOf u) :=
        addressText_isAddress _ (by simp [lu, digestBytes, ownerBytes, uidBytes])
      have ov : IsAddress (ownerOf v) :=
        addressText_isAddress _ (by simp [lv, digestBytes, ownerBytes, uidBytes])
      obtain ⟨eD, h1⟩ := split_for hd1.1 hd2.1 h1
      obtain ⟨eW, eU⟩ := split_valid (who_no_comma checksum hck isMulticall c _ ou) (who_no_comma checksum hck isMulticall c _ ov) h1
      -- Each part gives back its bytes.
      have hbu (n : Nat) : Bytes (u.take n) := fun b hb => hu b (List.mem_of_mem_take hb)
      have hbv (n : Nat) : Bytes (v.take n) := fun b hb => hv b (List.mem_of_mem_take hb)
      have p1 : u.take digestBytes = v.take digestBytes := by
        have := congrArg (List.filter (· != ' ')) eD
        rw [hd1.2, hd2.2] at this
        exact hexText_injective _ _ (hbu _) (hbv _) (List.cons.inj (List.cons.inj this).2).2
      have p2 : (u.drop digestBytes).take ownerBytes = (v.drop digestBytes).take ownerBytes := by
        have := who_injective checksum hck isMulticall c _ _ ou ov eW
        exact hexText_injective _ _ (fun b hb => hu b (List.mem_of_mem_drop (List.mem_of_mem_take hb)))
          (fun b hb => hv b (List.mem_of_mem_drop (List.mem_of_mem_take hb))) (List.cons.inj (List.cons.inj this).2).2
      have p3 : u.drop (digestBytes + ownerBytes) = v.drop (digestBytes + ownerBytes) := by
        have e := until_injective field hf hc _ _ eU
        have e : bigEndian (u.drop (digestBytes + ownerBytes)) = bigEndian (v.drop (digestBytes + ownerBytes)) := by exact_mod_cast e
        have lu4 : (u.drop (digestBytes + ownerBytes)).length = 4 := by
          simp [lu, digestBytes, ownerBytes, uidBytes]
        have lv4 : (v.drop (digestBytes + ownerBytes)).length = 4 := by
          simp [lv, digestBytes, ownerBytes, uidBytes]
        have bu : Bytes (u.drop (digestBytes + ownerBytes)) := fun b hb => hu b (List.mem_of_mem_drop hb)
        have bv : Bytes (v.drop (digestBytes + ownerBytes)) := fun b hb => hv b (List.mem_of_mem_drop hb)
        match hU : u.drop (digestBytes + ownerBytes), hV : v.drop (digestBytes + ownerBytes), lu4, lv4, e, bu, bv with
        | [a1, b1, c1, d1], [a2, b2, c2, d2], _, _, e, bu, bv =>
          rw [bigEndian_four, bigEndian_four] at e
          have := bu a1 (by simp); have := bu b1 (by simp); have := bu c1 (by simp); have := bu d1 (by simp)
          have := bv a2 (by simp); have := bv b2 (by simp); have := bv c2 (by simp); have := bv d2 (by simp)
          have : a1 = a2 ∧ b1 = b2 ∧ c1 = c2 ∧ d1 = d2 := by omega
          rw [this.1, this.2.1, this.2.2.1, this.2.2.2]
      calc u = u.take digestBytes ++ ((u.drop digestBytes).take ownerBytes ++ u.drop (digestBytes + ownerBytes)) := by
            rw [← List.drop_drop, List.take_append_drop, List.take_append_drop]
        _ = v.take digestBytes ++ ((v.drop digestBytes).take ownerBytes ++ v.drop (digestBytes + ownerBytes)) := by rw [p1, p2, p3]
        _ = v := by rw [← List.drop_drop, List.take_append_drop, List.take_append_drop]
    · cases h2
  · cases h1

/-! ## The Kotlin the definitions above transcribe -/

def cowStepsKt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/CowSteps.kt"
def stepCallKt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepCall.kt"
def addressGroupsKt : String := "../core/model/src/main/kotlin/app/airvault/core/model/AddressGroups.kt"

/-- Each Kotlin file, and the lines of it that the definitions above transcribe. Their patterns, fallback text, bound, byte counts and
words are the ones above. -/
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
"#),
  (cowStepsKt, s!"    private const val DIGEST_BYTES = {digestBytes}\n"),
  (cowStepsKt, s!"    private const val OWNER_BYTES = {ownerBytes}\n"),
  (cowStepsKt, s!"    private const val UID_BYTES = {uidBytes}\n"),
  (cowStepsKt, "    private fun ownerOf(uid: ByteArray): String = \"0x\" + uid.copyOfRange(DIGEST_BYTES, DIGEST_BYTES + OWNER_BYTES).toHex()\n"),
  (cowStepsKt, "    internal fun orderText(call: StepCall, uid: ByteArray): String {
        require(uid.size == UID_BYTES) { \"not an order UID\" }
        val digest = AddressGroups.group(\"0x\" + uid.copyOfRange(0, DIGEST_BYTES).toHex())
        val validTo = BigInteger(1, uid.copyOfRange(DIGEST_BYTES + OWNER_BYTES, UID_BYTES))
        return \"$digest" ++ forWords ++ "${call.who(ownerOf(uid))}" ++ validUntilWords ++ "${untilText(validTo)}\"
    }
"),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/Display.kt", r#"    class CowOrder(private val call: StepCall) : Identifying {
        override fun text(value: StepValue): String = CowSteps.orderText(call, value.peekBytes())
    }
"#),
  (stepCallKt, r#"    fun who(address: String): String = when (address) {
        from -> "you"
        caller -> callerName
        else -> fullAddress(address)
    }
"#),
  (stepCallKt, r#"    val callerName: String get() = when {
        caller == from -> "you"
        caller.equals(MULTICALL3_ADDRESS, ignoreCase = true) -> "Multicall3"
        else -> fullAddress(caller)
    }
"#),
  (stepCallKt, "internal fun fullAddress(address: String): String = AddressGroups.group(Keys.toChecksumAddress(address))\n"),
  (addressGroupsKt, "    private const val GROUP = 4\n"),
  (addressGroupsKt, r#"    fun group(address: String): String {
        val prefix = if (address.startsWith("0x")) "0x" else ""
        return prefix + address.removePrefix(prefix).chunked(GROUP).joinToString(" ")
    }
"#),
  ("../core/signer-api/src/main/kotlin/app/lensly/core/wallet/Hex.kt", "fun ByteArray.toHex(): String = hexText(this)\n"),
  ("../core/model/src/main/kotlin/app/airvault/core/model/Review.kt", "private const val HEX = \"" ++ String.ofList hexTable ++ "\"\n"),
  ("../core/model/src/main/kotlin/app/airvault/core/model/Review.kt", r#"fun hexText(bytes: ByteArray): String {
    val text = CharArray(2 * bytes.size)
    for ((index, byte) in bytes.withIndex()) {
        val b = byte.toInt()
        text[2 * index] = HEX[(b shr 4) and 15]
        text[2 * index + 1] = HEX[b and 15]
    }
    return String(text)
}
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
