/-!
# FS-656-P2: the locktime text of a Bitcoin review row

`lockTimeText` (`chains/bitcoin/signer/src/main/kotlin/app/airvault/chains/bitcoin/signer/BitcoinReview.kt`) writes a transaction's
locktime in the Transaction section: "None" for zero, "Block N" for a block height below `LOCK_TIME_THRESHOLD` (500,000,000), and
otherwise the UTC date and time to the second of a Unix time. This file proves, for every locktime (naturals, which include every
32-bit locktime), that:

* the three forms are prefix-disjoint: the text of one form is never a prefix of the text of another (`forms_prefix_disjoint`),
  because the first letter tells them apart: N for None, B for Block, a decimal digit for the date;
* the threshold is exact: the block form is used for every locktime below 500,000,000 and the date form from 500,000,000 up
  (`threshold_block`, `threshold_date`);
* a reader gets the locktime back from "None" and from "Block N" (`readback_below_threshold`), and refuses the date text, so a date
  is never read as a block height (`date_not_read`).

Trusted base: the JDK formatter `LOCK_TIME_DATE` is the function `date`. The only property used is that its text starts with the day
of the month, a decimal digit (`hDate`), which the pattern `d MMM yyyy HH:mm:ss 'UTC'` guarantees. `dec` is `BigInteger.toString()`
of a number that is not negative, as in `Amounts.lean`, and its digit lemmas are the same as there.
The last command of this file reads the Kotlin files and fails if they no longer contain the transcribed lines verbatim.

Check, from `islands/`: `lean lean/LockTime.lean`. Core Lean 4 only (`scripts/ci/run-step.sh` pins the release); no Mathlib.
-/

set_option warningAsError true

/-! ## Digits, as `Amounts.lean` has them -/

/-- The character of a decimal digit `d < 10`. -/
def digitChar (d : Nat) : Char := Char.ofNat (48 + d)

/-- The digit a reader reads from a character. -/
def digitVal (c : Char) : Nat := c.toNat - 48

theorem digitVal_digitChar : ∀ d, d < 10 → digitVal (digitChar d) = d := by decide

theorem digitChar_is_digit : ∀ d, d < 10 → 48 ≤ (digitChar d).toNat ∧ (digitChar d).toNat ≤ 57 := by decide

theorem digitChar_ne_N : ∀ d, d < 10 → digitChar d ≠ 'N' := by decide

theorem digitChar_ne_B : ∀ d, d < 10 → digitChar d ≠ 'B' := by decide

theorem digitChar_upper : ∀ d, d < 10 → Char.toUpper (digitChar d) = digitChar d := by decide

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

/-! ## How a reader reads it -/

/-- A reader's locktime from the Transaction section's text: "None" is zero, "Block " then decimal digits is that height, and any
other text is refused. -/
def readLockTime : List Char → Option Nat
  | ['N', 'o', 'n', 'e'] => some 0
  | 'B' :: 'l' :: 'o' :: 'c' :: 'k' :: ' ' :: rest => if isDigitText rest then some (val rest) else none
  | _ => none

/-- A text that starts with neither N nor B is refused. -/
theorem readLockTime_refuses {c : Char} (hN : c ≠ 'N') (hB : c ≠ 'B') (cs : List Char) :
    readLockTime (c :: cs) = none := by
  unfold readLockTime
  split <;> simp_all

/-! ## The text, as `BitcoinReview.kt` writes it -/

/-- `LOCK_TIME_THRESHOLD` (`BtcReview.kt`): a locktime below it is a block height, and from it up a Unix time. -/
def lockTimeThreshold : Nat := 500000000

/-- `lockTimePoint(lockTime)`: "block N" below the threshold, and the JDK's date text (`date`) from it up. -/
def lockTimePoint (date : Nat → List Char) (t : Nat) : List Char :=
  if t < lockTimeThreshold then 'b' :: 'l' :: 'o' :: 'c' :: 'k' :: ' ' :: dec t else date t

/-- `replaceFirstChar { it.uppercaseChar() }`. -/
def capitalise : List Char → List Char
  | [] => []
  | c :: cs => Char.toUpper c :: cs

/-- `lockTimeText(lockTime)`: "None" for zero, otherwise its point with a capital first letter. -/
def lockTimeText (date : Nat → List Char) (t : Nat) : List Char :=
  if t = 0 then ['N', 'o', 'n', 'e'] else capitalise (lockTimePoint date t)

/-- The form a locktime shows: 0 for "None", 1 for "Block N", 2 for the date. -/
def shownForm (t : Nat) : Nat := if t = 0 then 0 else if t < lockTimeThreshold then 1 else 2

/-! ## The threshold is exact -/

/-- Below the threshold, a locktime above zero shows "Block N", with N in decimal. -/
theorem threshold_block (date : Nat → List Char) (t : Nat) (h0 : 0 < t) (ht : t < lockTimeThreshold) :
    lockTimeText date t = 'B' :: 'l' :: 'o' :: 'c' :: 'k' :: ' ' :: dec t := by
  have hb : Char.toUpper 'b' = 'B' := by decide
  have hne : t ≠ 0 := by omega
  simp [lockTimeText, lockTimePoint, capitalise, hne, ht, hb]

/-- From the threshold up, a locktime shows the date text, unchanged. -/
theorem threshold_date (date : Nat → List Char) (hDate : ∀ t, ∃ d cs, d < 10 ∧ date t = digitChar d :: cs)
    (t : Nat) (ht : lockTimeThreshold ≤ t) : lockTimeText date t = date t := by
  obtain ⟨d, cs, hd, hdate⟩ := hDate t
  have hthr : lockTimeThreshold = 500000000 := rfl
  have hne : t ≠ 0 := by omega
  have hnlt : ¬ t < lockTimeThreshold := by omega
  simp [lockTimeText, lockTimePoint, capitalise, hne, hnlt, hdate, digitChar_upper d hd]

/-! ## The forms are prefix-disjoint -/

/-- Each form's text starts with its own letter: N for None, B for Block, and a digit for the date. -/
theorem first_letter (date : Nat → List Char) (hDate : ∀ t, ∃ d cs, d < 10 ∧ date t = digitChar d :: cs) (t : Nat) :
    ((lockTimeText date t).head? = some 'N' ∧ shownForm t = 0) ∨
      ((lockTimeText date t).head? = some 'B' ∧ shownForm t = 1) ∨
      (∃ d, d < 10 ∧ (lockTimeText date t).head? = some (digitChar d) ∧ shownForm t = 2) := by
  by_cases h0 : t = 0
  · subst h0
    left
    simp [lockTimeText, shownForm]
  · by_cases hlt : t < lockTimeThreshold
    · right; left
      refine ⟨?_, by simp [shownForm, h0, hlt]⟩
      rw [threshold_block date t (Nat.pos_of_ne_zero h0) hlt]
      rfl
    · right; right
      obtain ⟨d, cs, hd, hdate⟩ := hDate t
      refine ⟨d, hd, ?_, by simp [shownForm, h0, hlt]⟩
      rw [threshold_date date hDate t (by omega), hdate]
      rfl

/-- A prefix keeps the first letter of its longer text. -/
theorem prefix_head {a b : List Char} (h : List.IsPrefix a b) {x : Char} (ha : a.head? = some x) :
    b.head? = some x := by
  obtain ⟨r, rfl⟩ := h
  cases a with
  | nil => simp at ha
  | cons y ys =>
    simp only [List.head?_cons, Option.some.injEq] at ha
    subst ha
    rfl

/-- The text of one form is never a prefix of the text of another form, so the forms are prefix-disjoint. -/
theorem forms_prefix_disjoint (date : Nat → List Char) (hDate : ∀ t, ∃ d cs, d < 10 ∧ date t = digitChar d :: cs)
    (t u : Nat) (hform : shownForm t ≠ shownForm u) :
    ¬ List.IsPrefix (lockTimeText date t) (lockTimeText date u) := by
  intro hp
  rcases first_letter date hDate t with ⟨h1, f1⟩ | ⟨h1, f1⟩ | ⟨d1, hd1, h1, f1⟩ <;>
    rcases first_letter date hDate u with ⟨h2, f2⟩ | ⟨h2, f2⟩ | ⟨d2, hd2, h2, f2⟩
  all_goals
    have e := Option.some.inj ((prefix_head hp h1).symm.trans h2)
    first
    | exact hform (f1.trans f2.symm)
    | exact absurd e (by decide)
    | exact digitChar_ne_N _ hd2 e.symm
    | exact digitChar_ne_B _ hd2 e.symm
    | exact digitChar_ne_N _ hd1 e
    | exact digitChar_ne_B _ hd1 e

/-! ## The reader gets the locktime back -/

/-- Below the threshold the reader gets the locktime back: zero from "None", the height from "Block N". -/
theorem readback_below_threshold (date : Nat → List Char) (t : Nat) (ht : t < lockTimeThreshold) :
    readLockTime (lockTimeText date t) = some t := by
  by_cases h0 : t = 0
  · subst h0
    simp [lockTimeText, readLockTime]
  · rw [threshold_block date t (Nat.pos_of_ne_zero h0) ht]
    simp [readLockTime, dec_isDigitText t, val_dec t]

/-- From the threshold up the reader refuses the date text: it is neither "None" nor a "Block N" text. -/
theorem date_not_read (date : Nat → List Char) (hDate : ∀ t, ∃ d cs, d < 10 ∧ date t = digitChar d :: cs)
    (t : Nat) (ht : lockTimeThreshold ≤ t) : readLockTime (lockTimeText date t) = none := by
  obtain ⟨d, cs, hd, hdate⟩ := hDate t
  rw [threshold_date date hDate t ht, hdate]
  exact readLockTime_refuses (digitChar_ne_N d hd) (digitChar_ne_B d hd) cs

/-! ## The Kotlin the definitions above transcribe -/

/-- Each file, and the lines of it that a definition above transcribes. -/
def transcribed : List (String × String) := [
  ("../chains/bitcoin/signer/src/main/kotlin/app/airvault/chains/bitcoin/signer/BtcReview.kt",
    "const val LOCK_TIME_THRESHOLD = 500_000_000L\n"),
  ("../chains/bitcoin/signer/src/main/kotlin/app/airvault/chains/bitcoin/signer/BitcoinReview.kt",
    "private val LOCK_TIME_DATE: DateTimeFormatter =
    DateTimeFormatter.ofPattern(\"d MMM yyyy HH:mm:ss 'UTC'\", Locale.ROOT).withZone(ZoneOffset.UTC)
"),
  ("../chains/bitcoin/signer/src/main/kotlin/app/airvault/chains/bitcoin/signer/BitcoinReview.kt",
    "internal fun lockTimePoint(lockTime: Long): String =
    if (lockTime < LOCK_TIME_THRESHOLD) \"block $lockTime\" else LOCK_TIME_DATE.format(Instant.ofEpochSecond(lockTime))
"),
  ("../chains/bitcoin/signer/src/main/kotlin/app/airvault/chains/bitcoin/signer/BitcoinReview.kt",
    "internal fun lockTimeText(lockTime: Long): String =
    if (lockTime == 0L) \"None\" else lockTimePoint(lockTime).replaceFirstChar { it.uppercaseChar() }
")]

/- Fails the check when a Kotlin file no longer contains, verbatim, the lines proved above: a change to one of them must change its
transcription here, and then its proof must still go through. -/
#eval show IO Unit from do
  for (file, kotlin) in transcribed do
    let source ← IO.FS.readFile file
    unless (source.splitOn kotlin).length > 1 do
      throw <| IO.userError s!"{file} no longer contains these lines, which lean/LockTime.lean proves:\n{kotlin}"
