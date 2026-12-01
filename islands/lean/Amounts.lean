/-!
# FS-656-P2: the amount text of a review row

`decimalText` (`core/model/.../Review.kt`) writes an amount of base units with a fixed number of decimal places, and `scaled`
appends the unit's symbol. Every review row of type `DisplayValue.Amount` with decimals shows this text. This file proves, for
every integer amount and every number of places, that a reader who reads the text the usual decimal way gets back exactly the
amount the signature commits to (`read_amountText`), so two different amounts never show the same text (`amountText_injective`).

`trimmedText` (the same file) writes the same amount with its trailing zeros dropped: `Amounts.format` (chains/evm), `trimmedAmount` and
the Solana amount text. `read_trimmedText` proves that reading it gives back the same amount, and `read_amountsFormat` and
`amountsFormat_injective` prove it of `Amounts.format`, whose whole object is pinned.

The Kotlin is transcribed below over lists of characters. `BigInteger.toString()` of a number that is not negative is its decimal
digits with no leading zero (`dec`), `divideAndRemainder` of a number that is not negative is `/` and `%` on the naturals, and
`padStart(d, '0')` puts zeros in front up to length `d` (`pad`). Those three JDK functions are the trusted base of this proof.
A whole number of base units is written by `BigInteger.toString()` or by `unsignedText` of `core/model/.../DisplayText.kt`
(`Long.toUnsignedString`, `Integer.toUnsignedString`): both are `decimalText 0 z`, so `read_suffixedDecimal 0` covers every row that
shows a whole number, then a space and more.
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

/-! ## The trimmed text of an amount -/

/-- The text without its trailing zeros: `trimEnd('0')` of `trimmedText` in `Review.kt`. -/
def trimZeros (l : List Char) : List Char := (l.reverse.dropWhile (fun c => c == '0')).reverse

/-- `v ≥ 0` base units at `d` places with no trailing zeros: `trimmedText` for a number that is not negative. With no non-zero
place there is no point. -/
def trimmedUnsigned (d v : Nat) : List Char :=
  if v % 10 ^ d = 0 then dec (v / 10 ^ d) else dec (v / 10 ^ d) ++ ['.'] ++ trimZeros (pad d (dec (v % 10 ^ d)))

/-- `trimmedText(units, decimals)` of `Review.kt`: a minus sign for a negative amount, then the trimmed text of its size. -/
def trimmedText (d : Nat) (z : Int) : List Char :=
  (if z < 0 then ['-'] else []) ++ trimmedUnsigned d z.natAbs

/-- The zeros that `trimEnd('0')` removes come last: the text is its trimmed text followed by zeros. -/
theorem trimZeros_decomp (l : List Char) : ∃ k, l = trimZeros l ++ List.replicate k '0' := by
  have hsplit := List.takeWhile_append_dropWhile (p := fun c : Char => c == '0') (l := l.reverse)
  have hl : l = (l.reverse.dropWhile fun c => c == '0').reverse ++ (l.reverse.takeWhile fun c => c == '0').reverse := by
    rw [← List.reverse_append, hsplit, List.reverse_reverse]
  have hz : ∀ c ∈ (l.reverse.takeWhile fun c => c == '0').reverse, c = '0' := by
    intro c hc
    rw [List.mem_reverse] at hc
    have hall := List.all_takeWhile (p := fun c : Char => c == '0') (l := l.reverse)
    exact beq_iff_eq.mp (List.all_eq_true.mp hall c hc)
  have hrep := List.eq_replicate_of_mem hz
  rw [List.length_reverse] at hrep
  refine ⟨(l.reverse.takeWhile fun c => c == '0').length, ?_⟩
  rw [hrep] at hl
  exact hl

theorem trimZeros_no_minus (l : List Char) (h : '-' ∉ l) : '-' ∉ trimZeros l := by
  intro hm
  apply h
  obtain ⟨k, hk⟩ := trimZeros_decomp l
  rw [hk]
  exact List.mem_append_left _ hm

theorem val_append_replicate (A : List Char) (k : Nat) : val (A ++ List.replicate k '0') = val A * 10 ^ k := by
  induction k with
  | zero => simp [val]
  | succ k ih =>
    have h0 : digitVal '0' = 0 := rfl
    rw [List.replicate_succ', ← List.append_assoc]
    unfold val at ih ⊢
    rw [foldl_val_append, ih, h0, Nat.add_zero, Nat.pow_succ, Nat.mul_assoc]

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

/-- Text with no point has nothing to split at. -/
theorem splitDot_none (l : List Char) (h : '.' ∉ l) : splitDot l = none := by
  induction l with
  | nil => rfl
  | cons c cs ih =>
    have hc : c ≠ '.' := fun e => h (by simp [e])
    simp [splitDot, hc, ih (fun m => h (List.mem_cons_of_mem _ m))]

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
    have : splitDot (dec v) = none := splitDot_none _ (dec_no_dot v)
    simp [this, val_dec]
  · have hpos : 1 ≤ d := by omega
    have hlt : v % 10 ^ d < 10 ^ d := Nat.mod_lt _ (Nat.pow_pos (by decide : 0 < 10))
    have hlen := pad_length d _ (dec_length_le _ d hpos hlt)
    rw [ite_eq_right hd, List.append_assoc, List.singleton_append, splitDot_append _ _ (dec_no_dot _)]
    simp only [hlen, Nat.le_refl, ite_true, Nat.sub_self, Nat.pow_zero, Nat.mul_one, val_pad, val_dec]
    rw [Nat.mul_comm]
    exact congrArg some (Nat.div_add_mod v (10 ^ d))

/-- A signed amount reads back when its unsigned text has no minus sign and reads back to the size of the amount. -/
theorem readDecimal_sign (d : Nat) (z : Int) (s : List Char) (hm : '-' ∉ s) (hr : readUnsigned d s = some z.natAbs) :
    readDecimal d ((if z < 0 then ['-'] else []) ++ s) = some z := by
  by_cases hz : z < 0
  · simp only [hz, ite_true, List.singleton_append, readDecimal, hr]
    simp
    rcases Int.natAbs_eq z with h | h <;> omega
  · simp only [hz, ite_false, List.nil_append]
    match s, hm, hr with
    | [], _, hr => simp [readDecimal, hr]; rcases Int.natAbs_eq z with h | h <;> omega
    | c :: cs, hm, hr =>
      have hc : c ≠ '-' := fun e => hm (by simp [e])
      unfold readDecimal
      split
      · rename_i heq
        exact absurd (List.cons.inj heq).1 hc
      · simp [hr]; rcases Int.natAbs_eq z with h | h <;> omega

/-- What the review shows is what is signed: reading the text of any amount at `d` places gives back that amount. -/
theorem read_decimalText (d : Nat) (z : Int) : readDecimal d (decimalText d z) = some z :=
  readDecimal_sign d z _ (unsignedText_no_minus d z.natAbs) (readUnsigned_unsignedText d z.natAbs)

/-- Two different amounts never show the same text, at the same places and with the same symbol. -/
theorem amountText_injective (d : Nat) (symbol : Option (List Char)) (z₁ z₂ : Int)
    (h : amountText d symbol z₁ = amountText d symbol z₂) : z₁ = z₂ := by
  unfold amountText at h
  have h' := List.append_cancel_right h
  have := read_decimalText d z₁
  rw [h', read_decimalText d z₂] at this
  exact (Option.some.inj this).symm

theorem trimmedUnsigned_no_minus (d v : Nat) : '-' ∉ trimmedUnsigned d v := by
  unfold trimmedUnsigned
  split
  · exact dec_no_minus _
  · simp only [List.mem_append, List.mem_singleton, not_or]
    exact ⟨⟨dec_no_minus _, by decide⟩, trimZeros_no_minus _ (pad_no_minus _ _ (dec_no_minus _))⟩

theorem readUnsigned_trimmedUnsigned (d v : Nat) : readUnsigned d (trimmedUnsigned d v) = some v := by
  unfold trimmedUnsigned readUnsigned
  by_cases hr : v % 10 ^ d = 0
  · have hv : v = v / 10 ^ d * 10 ^ d := by
      have h := Nat.div_add_mod v (10 ^ d)
      rw [hr, Nat.add_zero, Nat.mul_comm] at h
      exact h.symm
    rw [ite_eq_left hr, splitDot_none _ (dec_no_dot _), val_dec]
    exact congrArg some hv.symm
  · have hpos : 1 ≤ d := Nat.pos_of_ne_zero fun h => hr (by rw [h, Nat.pow_zero, Nat.mod_one])
    have hlt : v % 10 ^ d < 10 ^ d := Nat.mod_lt _ (Nat.pow_pos (by decide : 0 < 10))
    have hlen := pad_length d _ (dec_length_le _ d hpos hlt)
    obtain ⟨k, hk⟩ := trimZeros_decomp (pad d (dec (v % 10 ^ d)))
    have hval : val (trimZeros (pad d (dec (v % 10 ^ d)))) * 10 ^ k = v % 10 ^ d := by
      have h := congrArg val hk
      rw [val_pad, val_dec, val_append_replicate] at h
      exact h.symm
    have hklen : (trimZeros (pad d (dec (v % 10 ^ d)))).length + k = d := by
      have h := congrArg List.length hk
      rw [hlen, List.length_append, List.length_replicate] at h
      omega
    have hq : (trimZeros (pad d (dec (v % 10 ^ d)))).length ≤ d := by omega
    have hkd : d - (trimZeros (pad d (dec (v % 10 ^ d)))).length = k := by omega
    have hv : v / 10 ^ d * 10 ^ d + v % 10 ^ d = v := by
      rw [Nat.mul_comm]
      exact Nat.div_add_mod v (10 ^ d)
    rw [ite_eq_right hr, List.append_assoc, List.singleton_append, splitDot_append _ _ (dec_no_dot _)]
    simp only [hq, ite_true, val_dec, hkd, hval, hv]

/-- What the review shows is what is signed, for trimmed amounts: reading the trimmed text gives back the amount exactly. -/
theorem read_trimmedText (d : Nat) (z : Int) : readDecimal d (trimmedText d z) = some z :=
  readDecimal_sign d z _ (trimmedUnsigned_no_minus d z.natAbs) (readUnsigned_trimmedUnsigned d z.natAbs)

/-! ## A whole number, then a space and more

The rows of the form number, space, suffix (`"$x base units"`, `"$x SOL"`, `"$x bytes"`, `"$number ${token.symbol}"`) show a text whose
first space ends the number. Reading up to that space gives back the amount, whatever the suffix is. -/

theorem digitChar_ne_space : ∀ d, d < 10 → digitChar d ≠ ' ' := by decide

theorem dec_no_space (n : Nat) : ' ' ∉ dec n := by
  induction n using dec.induct with
  | case1 n h =>
    rw [dec, ite_eq_left h]
    simpa [eq_comm] using digitChar_ne_space n h
  | case2 n h ih =>
    rw [dec, ite_eq_right h]
    simp only [List.mem_append, List.mem_singleton, not_or]
    exact ⟨ih, fun e => digitChar_ne_space _ (Nat.mod_lt _ (by decide)) e.symm⟩

theorem pad_no_space (d : Nat) (l : List Char) (h : ' ' ∉ l) : ' ' ∉ pad d l := by
  simp only [pad, List.mem_append, not_or]
  exact ⟨fun hm => by simp [List.mem_replicate] at hm, h⟩

theorem unsignedText_no_space (d v : Nat) : ' ' ∉ unsignedText d v := by
  unfold unsignedText
  split
  · exact dec_no_space v
  · simp only [List.mem_append, List.mem_singleton, not_or]
    exact ⟨⟨dec_no_space _, by decide⟩, pad_no_space _ _ (dec_no_space _)⟩

theorem decimalText_no_space (d : Nat) (z : Int) : ' ' ∉ decimalText d z := by
  unfold decimalText
  split
  · simp only [List.mem_append, List.mem_singleton, not_or]
    exact ⟨by decide, unsignedText_no_space d z.natAbs⟩
  · simpa using unsignedText_no_space d z.natAbs

theorem trimZeros_no_space (l : List Char) (h : ' ' ∉ l) : ' ' ∉ trimZeros l := by
  intro hm
  apply h
  obtain ⟨k, hk⟩ := trimZeros_decomp l
  rw [hk]
  exact List.mem_append_left _ hm

theorem trimmedUnsigned_no_space (d v : Nat) : ' ' ∉ trimmedUnsigned d v := by
  unfold trimmedUnsigned
  split
  · exact dec_no_space _
  · simp only [List.mem_append, List.mem_singleton, not_or]
    exact ⟨⟨dec_no_space _, by decide⟩, trimZeros_no_space _ (pad_no_space _ _ (dec_no_space _))⟩

theorem trimmedText_no_space (d : Nat) (z : Int) : ' ' ∉ trimmedText d z := by
  unfold trimmedText
  split
  · simp only [List.mem_append, List.mem_singleton, not_or]
    exact ⟨by decide, trimmedUnsigned_no_space d z.natAbs⟩
  · simpa using trimmedUnsigned_no_space d z.natAbs

/-- The text before the first space: the number of a row whose suffix follows a space. -/
def beforeSpace (l : List Char) : List Char := l.takeWhile (fun c => c != ' ')

theorem beforeSpace_suffix (a s : List Char) (ha : ' ' ∉ a) : beforeSpace (a ++ ' ' :: s) = a := by
  unfold beforeSpace
  rw [List.takeWhile_append_of_pos (fun x hx => by
    have : x ≠ ' ' := fun e => ha (e ▸ hx)
    simpa using this)]
  simp

/-- What the review shows is what is signed, for a whole number, then a space and a suffix: the number reads back. -/
theorem read_suffixedDecimal (d : Nat) (z : Int) (s : List Char) :
    readDecimal d (beforeSpace (decimalText d z ++ ' ' :: s)) = some z := by
  rw [beforeSpace_suffix _ _ (decimalText_no_space d z), read_decimalText]

/-- The same for an amount without its trailing zeros, then a space and a suffix. -/
theorem read_suffixedTrimmed (d : Nat) (z : Int) (s : List Char) :
    readDecimal d (beforeSpace (trimmedText d z ++ ' ' :: s)) = some z := by
  rw [beforeSpace_suffix _ _ (trimmedText_no_space d z), read_trimmedText]

/-! ## `Amounts.format`

`Amounts.format(wei, decimals)` (`chains/evm/signer/.../registry/Amounts.kt`) refuses a negative amount and otherwise returns
`trimmedText(wei, decimals)`. The pin below holds the whole `Amounts` object and its import of `trimmedText` from `core/model`, so
the call cannot be rerouted to another function of that name, and the result is the text `read_trimmedText` proves. -/

/-- `Amounts.format(wei, decimals)`: `none` where the Kotlin throws (a negative amount), else `trimmedText`. -/
def amountsFormat (d : Nat) (z : Int) : Option (List Char) :=
  if z < 0 then none else some (trimmedText d z)

/-- What `Amounts.format` returns reads back to the amount it was given. -/
theorem read_amountsFormat (d : Nat) (z : Int) (s : List Char) (h : amountsFormat d z = some s) : readDecimal d s = some z := by
  unfold amountsFormat at h
  split at h
  · exact absurd h (by simp)
  · rw [← Option.some.inj h]
    exact read_trimmedText d z

/-- Two different amounts never get the same text from `Amounts.format` at the same places. -/
theorem amountsFormat_injective (d : Nat) (z₁ z₂ : Int) (s : List Char)
    (h₁ : amountsFormat d z₁ = some s) (h₂ : amountsFormat d z₂ = some s) : z₁ = z₂ := by
  have := read_amountsFormat d z₁ s h₁
  rw [read_amountsFormat d z₂ s h₂] at this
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
"),
  ("../core/model/src/main/kotlin/app/airvault/core/model/Review.kt", "fun trimmedText(units: BigInteger, decimals: Int): String {
    require(decimals >= 0) { \"decimals is negative\" }
    val sign = if (units.signum() < 0) \"-\" else \"\"
    val (whole, fraction) = units.abs().divideAndRemainder(BigInteger.TEN.pow(decimals))
    if (fraction.signum() == 0) return \"$sign$whole\"
    val digits = fraction.toString().padStart(decimals, '0').trimEnd('0')
    return \"$sign$whole.$digits\"
}
"),
  ("../core/model/src/main/kotlin/app/airvault/core/model/Review.kt", r#"is DisplayValue.Amount -> if (decimals == null) "$baseUnits base units" else scaled(baseUnits, decimals, symbol)
"#),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/Amounts.kt", r#"import app.airvault.core.model.trimmedText
"#),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/Amounts.kt", r#"object Amounts {
    /**
     * Formats [wei] as a decimal with [decimals] fractional digits, dropping trailing fractional zeros.
     * Examples: (0, 18) -> "0", (1, 18) -> "0.000000000000000001", (1_500_000, 6) -> "1.5".
     */
    fun format(wei: BigInteger, decimals: Int): String {
        require(wei.signum() >= 0) { "amount must not be negative" }
        require(decimals >= 0) { "decimals must not be negative" }
        return trimmedText(wei, decimals)
    }
}
"#),
  ("../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/EvmReview.kt", r#"if (shape.hasValue) inner.value?.let { add(ParamRow("value (uint256)", DisplayValue.Text(nativeAmount(it)), "callValue")) }
"#),
  ("../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/EvmReview.kt", r#"private fun nativeAmount(wei: BigInteger): String =
            network?.let { "${Amounts.format(wei, it.nativeDecimals)} ${it.nativeSymbol}" } ?: "$wei $UNKNOWN_UNIT"
"#),
  ("../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/EvmReview.kt", r#"private fun gwei(wei: BigInteger): String = "${Amounts.format(wei, GWEI_DECIMALS)} gwei"
"#),
  ("../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/EvmReview.kt", r#"private fun amountText(raw: BigInteger, token: TokenEntry?): String =
    if (token == null) "$raw $UNKNOWN_UNIT (unknown token, decimals unknown)" else "$raw (${Amounts.format(raw, token.decimals)} ${token.symbol})"
"#),
  ("../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/EvmTypedReview.kt", r#""chainId" -> ReviewRow("Chain ID", DisplayValue.Text("$text ($domainNetworkName)"), field)
"#),
  ("../chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/SolanaReview.kt", r#"private fun lamportsText(lamports: ULong): String = decimalText(lamports, LAMPORT_DECIMALS)
"#),
  ("../chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/SolanaReview.kt", r#"private fun decimalText(amount: ULong, decimals: Int): String = trimmedText(unsignedBig(amount), decimals)
"#),
  ("../chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/SolanaReview.kt", r#"return if (token == null) "$number ${unknownTokenText(decimals)}" else "$number ${token.symbol}"
"#),
  ("../chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/SolanaReview.kt", r#"textRow("SOL Transfer", "${lamportsText(instruction.lamports)} SOL", Fields.lamports),
"#),
  ("../chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/SolanaReview.kt", r#"textRow("Deposit", "${lamportsText(instruction.lamports)} SOL", Fields.lamports),
"#),
  ("../chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/SolanaReview.kt", r#"textRow("Nonce Withdrawal", "${lamportsText(instruction.lamports)} SOL", Fields.lamports),
"#),
  ("../chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/SolanaReview.kt", r#"add(textRow("Deposit", "${lamportsText(instruction.lamports)} SOL", Fields.lamports))
"#),
  ("../chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/SolanaReview.kt", r#"textRow("Token Transfer", "${unsignedText(instruction.amount)} base units, decimals unknown", Fields.amount),
"#),
  ("../chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/SolanaReview.kt", r#"instruction.decimals?.let { tokenAmountText(instruction.amount, it, token) } ?: "${unsignedText(instruction.amount)} base units, decimals unknown",
"#),
  ("../chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/SolanaReview.kt", r#"approval.decimals?.let { tokenAmountText(approval.amount, it, token) } ?: "${unsignedText(approval.amount)} base units, decimals unknown"
"#),
  ("../chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/SolanaReview.kt", r#"textRow("Space", "${unsignedText(instruction.space)} bytes", Fields.space),
"#),
  ("../chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/SolanaReview.kt", r#"textRow("Compute Limit", "${unsignedText(instruction.units)} units", Fields.units))
"#),
  ("../chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/SolanaReview.kt", r#"textRow("Compute Price", "${unsignedText(instruction.microLamports)} micro-lamports per unit", Fields.microLamports))
"#),
  ("../chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/SolanaReview.kt", r#"textRow("Heap Size", "${unsignedText(instruction.bytes)} bytes", Fields.heapBytes))
"#),
  ("../chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/SolanaReview.kt", r#"textRow("Account Data Limit", "${unsignedText(instruction.bytes)} bytes", Fields.dataLimitBytes))
"#)]

/- Fails the check when the Kotlin file no longer contains, verbatim, the lines proved above: a change to either function must
change its transcription here, and then its proof must still go through. -/
#eval show IO Unit from do
  for (file, kotlin) in transcribed do
    let source ← IO.FS.readFile file
    unless (source.splitOn kotlin).length > 1 do
      throw <| IO.userError s!"{file} no longer contains these lines, which lean/Amounts.lean proves:\n{kotlin}"
