/-!
# FS-656-P2: the amount text of a review row

`decimalText` (`core/model/.../Review.kt`) writes an amount of base units with a fixed number of decimal places, and `scaled`
appends the unit's symbol. Every review row of type `DisplayValue.Amount` with decimals shows this text. This file proves, for
every integer amount and every number of places, that a reader who reads the text the usual decimal way gets back exactly the
amount the signature commits to (`read_amountText`), so two different amounts never show the same text (`amountText_injective`).

The Kotlin is transcribed below over lists of characters. `BigInteger.toString()` of a number that is not negative is its decimal
digits with no leading zero (`dec`), `divideAndRemainder` of a number that is not negative is `/` and `%` on the naturals, and
`padStart(d, '0')` puts zeros in front up to length `d` (`pad`). Those three JDK functions are the trusted base of this proof.
The last command of this file reads the Kotlin file and fails if it no longer contains the transcribed lines verbatim.

Check, from `islands/`: `lean lean/Amounts.lean`. Core Lean 4 only (`scripts/ci/run-step.sh` pins the release); no Mathlib.
-/

set_option warningAsError true

/-! ## Digits -/

/-- The character of a decimal digit `d < 10`. -/
def digitChar (d : Nat) : Char := Char.ofNat (48 + d)

/-- The digit a reader reads from a character. -/
def digitVal (c : Char) : Nat := c.toNat - 48

theorem digitVal_digitChar : ∀ d, d < 10 → digitVal (digitChar d) = d := by decide

theorem digitChar_ne_dot : ∀ d, d < 10 → digitChar d ≠ '.' := by decide

theorem digitChar_ne_minus : ∀ d, d < 10 → digitChar d ≠ '-' := by decide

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

theorem dec_no_dot (n : Nat) : '.' ∉ dec n := by
  induction n using dec.induct with
  | case1 n h =>
    rw [dec, ite_eq_left h]
    simpa [eq_comm] using digitChar_ne_dot n h
  | case2 n h ih =>
    rw [dec, ite_eq_right h]
    simp only [List.mem_append, List.mem_singleton, not_or]
    exact ⟨ih, fun e => digitChar_ne_dot _ (Nat.mod_lt _ (by decide)) e.symm⟩

theorem dec_no_minus (n : Nat) : '-' ∉ dec n := by
  induction n using dec.induct with
  | case1 n h =>
    rw [dec, ite_eq_left h]
    simpa [eq_comm] using digitChar_ne_minus n h
  | case2 n h ih =>
    rw [dec, ite_eq_right h]
    simp only [List.mem_append, List.mem_singleton, not_or]
    exact ⟨ih, fun e => digitChar_ne_minus _ (Nat.mod_lt _ (by decide)) e.symm⟩

/-- A number below `10^d`, for `d ≥ 1`, has at most `d` digits. -/
theorem dec_length_le (n : Nat) : ∀ d, 1 ≤ d → n < 10 ^ d → (dec n).length ≤ d := by
  induction n using dec.induct with
  | case1 n h =>
    intro d hd _
    rw [dec, ite_eq_left h]
    simpa using hd
  | case2 n h ih =>
    intro d _ hn
    rw [dec, ite_eq_right h]
    match d with
    | 0 => simp at hn; omega
    | 1 => simp at hn; omega
    | e + 2 =>
      have hq : n / 10 < 10 ^ (e + 1) := by
        rw [Nat.div_lt_iff_lt_mul (by decide)]
        simpa [Nat.pow_succ] using hn
      have := ih (e + 1) (by omega) hq
      simp
      omega

/-! ## Zeros in front -/

/-- `padStart(d, '0')`: zeros in front up to length `d`. A text already that long is unchanged. -/
def pad (d : Nat) (l : List Char) : List Char := List.replicate (d - l.length) '0' ++ l

theorem foldl_val_zeros (k : Nat) : (List.replicate k '0').foldl (fun acc c => acc * 10 + digitVal c) 0 = 0 := by
  induction k with
  | zero => rfl
  | succ k ih =>
    rw [List.replicate_succ', List.foldl_append, ih]
    decide

theorem val_pad (d : Nat) (l : List Char) : val (pad d l) = val l := by
  unfold val pad
  rw [List.foldl_append, foldl_val_zeros]

theorem pad_length (d : Nat) (l : List Char) (h : l.length ≤ d) : (pad d l).length = d := by
  simp [pad]
  omega

theorem pad_no_dot (d : Nat) (l : List Char) (h : '.' ∉ l) : '.' ∉ pad d l := by
  simp only [pad, List.mem_append, not_or]
  exact ⟨fun hm => by simp [List.mem_replicate] at hm, h⟩

theorem pad_no_minus (d : Nat) (l : List Char) (h : '-' ∉ l) : '-' ∉ pad d l := by
  simp only [pad, List.mem_append, not_or]
  exact ⟨fun hm => by simp [List.mem_replicate] at hm, h⟩

/-! ## The text of an amount -/

/-- The text of `v ≥ 0` base units at `d` places: `decimalText` for a number that is not negative. -/
def unsignedText (d v : Nat) : List Char :=
  if d = 0 then dec v else dec (v / 10 ^ d) ++ ['.'] ++ pad d (dec (v % 10 ^ d))

/-- `decimalText(units, decimals)` of `Review.kt`: a minus sign for a negative amount, then the text of its size. -/
def decimalText (d : Nat) (z : Int) : List Char :=
  (if z < 0 then ['-'] else []) ++ unsignedText d z.natAbs

/-- `scaled(units, decimals, symbol)` of `Review.kt`: the number, then a space and the symbol when there is one. -/
def amountText (d : Nat) (symbol : Option (List Char)) (z : Int) : List Char :=
  decimalText d z ++ (match symbol with | some s => ' ' :: s | none => [])

/-! ## How a reader reads it -/

/-- The text before the first `.`, and the text after it, or nothing when the text has no `.`. -/
def splitDot : List Char → Option (List Char × List Char)
  | [] => none
  | c :: cs => if c = '.' then some ([], cs) else (splitDot cs).map (fun p => (c :: p.1, p.2))

theorem splitDot_append (a b : List Char) (h : '.' ∉ a) : splitDot (a ++ '.' :: b) = some (a, b) := by
  induction a with
  | nil => simp [splitDot]
  | cons c cs ih =>
    have hc : c ≠ '.' := fun e => h (by simp [e])
    have hcs : '.' ∉ cs := fun m => h (List.mem_cons_of_mem _ m)
    simp [splitDot, hc, ih hcs]

/-- The number of base units a reader reads at `d` places: whole units, then each place after the point worth a tenth of the one
before it. The places after the point may be fewer than `d` (a missing place is a zero), never more. -/
def readUnsigned (d : Nat) (s : List Char) : Option Nat :=
  match splitDot s with
  | none => some (val s * 10 ^ d)
  | some (whole, part) => if part.length ≤ d then some (val whole * 10 ^ d + val part * 10 ^ (d - part.length)) else none

/-- A reader's amount: a leading minus sign makes it negative. -/
def readDecimal (d : Nat) : List Char → Option Int
  | '-' :: s => (readUnsigned d s).map (fun n => -(n : Int))
  | s => (readUnsigned d s).map (fun n => (n : Int))

theorem unsignedText_no_minus (d v : Nat) : '-' ∉ unsignedText d v := by
  unfold unsignedText
  split
  · exact dec_no_minus v
  · simp only [List.mem_append, List.mem_singleton, not_or]
    exact ⟨⟨dec_no_minus _, by decide⟩, pad_no_minus _ _ (dec_no_minus _)⟩

theorem readUnsigned_unsignedText (d v : Nat) : readUnsigned d (unsignedText d v) = some v := by
  unfold unsignedText readUnsigned
  by_cases hd : d = 0
  · subst hd
    have : splitDot (dec v) = none := by
      generalize hs : dec v = s
      have hn : '.' ∉ s := hs ▸ dec_no_dot v
      clear hs
      induction s with
      | nil => rfl
      | cons c cs ih =>
        have hc : c ≠ '.' := fun e => hn (by simp [e])
        simp [splitDot, hc, ih (fun m => hn (List.mem_cons_of_mem _ m))]
    simp [this, val_dec]
  · have hpos : 1 ≤ d := by omega
    have hlt : v % 10 ^ d < 10 ^ d := Nat.mod_lt _ (Nat.pow_pos (by decide : 0 < 10))
    have hlen := pad_length d _ (dec_length_le _ d hpos hlt)
    rw [ite_eq_right hd, List.append_assoc, List.singleton_append, splitDot_append _ _ (dec_no_dot _)]
    simp only [hlen, Nat.le_refl, ite_true, Nat.sub_self, Nat.pow_zero, Nat.mul_one, val_pad, val_dec]
    rw [Nat.mul_comm]
    exact congrArg some (Nat.div_add_mod v (10 ^ d))

/-- What the review shows is what is signed: reading the text of any amount at `d` places gives back that amount. -/
theorem read_decimalText (d : Nat) (z : Int) : readDecimal d (decimalText d z) = some z := by
  unfold decimalText
  by_cases hz : z < 0
  · simp only [hz, ite_true, List.singleton_append, readDecimal, readUnsigned_unsignedText]
    simp
    rcases Int.natAbs_eq z with h | h <;> omega
  · simp only [hz, ite_false, List.nil_append]
    have hm := unsignedText_no_minus d z.natAbs
    generalize hs : unsignedText d z.natAbs = s at hm
    have hr : readUnsigned d s = some z.natAbs := hs ▸ readUnsigned_unsignedText d z.natAbs
    match s, hm, hr with
    | [], _, hr => simp [readDecimal, hr]; rcases Int.natAbs_eq z with h | h <;> omega
    | c :: cs, hm, hr =>
      have hc : c ≠ '-' := fun e => hm (by simp [e])
      unfold readDecimal
      split
      · rename_i heq
        exact absurd (List.cons.inj heq).1 hc
      · simp [hr]; rcases Int.natAbs_eq z with h | h <;> omega

/-- Two different amounts never show the same text, at the same places and with the same symbol. -/
theorem amountText_injective (d : Nat) (symbol : Option (List Char)) (z₁ z₂ : Int)
    (h : amountText d symbol z₁ = amountText d symbol z₂) : z₁ = z₂ := by
  unfold amountText at h
  have h' := List.append_cancel_right h
  have := read_decimalText d z₁
  rw [h', read_decimalText d z₂] at this
  exact (Option.some.inj this).symm

/-! ## The Kotlin the definitions above transcribe -/

/-- Each file, and the lines of it that a definition above transcribes. -/
def transcribed : List (String × String) := [
  ("../core/model/src/main/kotlin/app/airvault/core/model/Review.kt", "internal fun decimalText(units: BigInteger, decimals: Int): String {
    require(decimals >= 0) { \"decimals is negative\" }
    val sign = if (units.signum() < 0) \"-\" else \"\"
    val (whole, part) = units.abs().divideAndRemainder(BigInteger.TEN.pow(decimals))
    return if (decimals == 0) \"$sign$whole\" else \"$sign$whole.\" + part.toString().padStart(decimals, '0')
}
"),
  ("../core/model/src/main/kotlin/app/airvault/core/model/Review.kt", "private fun scaled(baseUnits: BigInteger, decimals: Int, symbol: String?): String =
    decimalText(baseUnits, decimals) + (symbol?.let { \" $it\" } ?: \"\")
")]

/- Fails the check when the Kotlin file no longer contains, verbatim, the lines proved above: a change to either function must
change its transcription here, and then its proof must still go through. -/
#eval show IO Unit from do
  for (file, kotlin) in transcribed do
    let source ← IO.FS.readFile file
    unless (source.splitOn kotlin).length > 1 do
      throw <| IO.userError s!"{file} no longer contains these lines, which lean/Amounts.lean proves:\n{kotlin}"
