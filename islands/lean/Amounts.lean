/-!
# FS-656-P2: the amount text of a review row

`decimalText` (`core/model/.../Review.kt`) writes an amount of base units with a fixed number of decimal places, and `scaled`
appends the unit's symbol. Every review row of type `DisplayValue.Amount` with decimals shows this text. This file proves, for
every integer amount and every number of places, that a reader who reads the text the usual decimal way gets back exactly the
amount the signature commits to (`read_amountText`), so two different amounts never show the same text (`amountText_injective`).

`trimmedText` (the same file) writes the same amount with its trailing zeros dropped: `Amounts.format` (chains/evm), `trimmedAmount` and
the Solana amount text. `read_trimmedText` proves that reading it gives back the same amount, and `read_amountsFormat` and
`amountsFormat_injective` prove it of `Amounts.format`, whose whole object is pinned.

The step-line displays that write a number this way (`Display.Amount`, `Native`, `Wrapped`, `Allowance`, `Percent`, `Portion`,
`PoolFee` and `Raw` in `chains/evm/signer/.../registry/Display.kt`) show each value by its own text (FS-660 property 2, #2565): see the
section "The amount displays of a step line".

The Kotlin is transcribed below over lists of characters. `BigInteger.toString()` of a number that is not negative is its decimal
digits with no leading zero (`dec`), `divideAndRemainder` of a number that is not negative is `/` and `%` on the naturals, and
`padStart(d, '0')` puts zeros in front up to length `d` (`pad`). Those three JDK functions are the trusted base of this proof.
A whole number of base units is written by `BigInteger.toString()` or by `unsignedText` of `core/model/.../DisplayText.kt`
(`Long.toUnsignedString`, `Integer.toUnsignedString`): both are `decimalText 0 z`, so `read_suffixedDecimal 0` covers every row that
shows a whole number, then a space and more.
The last command of this file reads the Kotlin file and fails if it no longer contains the transcribed lines exactly once outside comments, in place (`pinCheck`).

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

/-! ## Grouped amounts

`groupDigits` (`chains/evm/signer/.../registry/StepCall.kt`) puts a comma before each group of three digits of the whole part, counted
from the right, and keeps a leading minus sign in front. `read_groupedAmount` proves that the grouped text of an amount that
`Amounts.format` returns reads back to that amount, with `readGrouped` reading a comma exactly before every third integer digit from
the right and nowhere else. The call sites group only amounts that are not negative (`Amounts.format` refuses a negative one), so the
proof covers that domain; a leading minus sign is handled by `groupDigits` and `readGrouped` alone. -/

/-- `chunked(3)` of Kotlin: the groups of three from the front, the last one shorter when the length is not a multiple of three. -/
def chunk3 : List Char → List (List Char)
  | a :: b :: c :: l => [a, b, c] :: chunk3 l
  | [] => []
  | [a] => [[a]]
  | [a, b] => [[a, b]]

/-- `joinToString(",")` of Kotlin: a comma between each two consecutive groups. -/
def joinComma : List (List Char) → List Char
  | [] => []
  | [g] => g
  | g :: h :: t => g ++ ',' :: joinComma (h :: t)

/-- The whole part `w` with a comma before each group of three digits counted from the right, as
`reversed().chunked(3).joinToString(",").reversed()` of Kotlin. -/
def groupWhole (w : List Char) : List Char := (joinComma (chunk3 w.reverse)).reverse

/-- The text without its commas. -/
def stripCommas (l : List Char) : List Char := l.filter (fun c => c != ',')

/-- The text with its whole part grouped and its point and fraction kept, as `groupDigits` of Kotlin without its sign. An empty
fraction goes with its point. -/
def groupText (s : List Char) : List Char :=
  match splitDot s with
  | none => groupWhole s
  | some (whole, []) => groupWhole whole
  | some (whole, c :: cs) => groupWhole whole ++ '.' :: c :: cs

/-- `groupDigits(decimal)` of Kotlin: a leading minus sign stays in front of the grouped text. -/
def groupDigits (s : List Char) : List Char :=
  if s.head? = some '-' then '-' :: groupText s.tail else groupText s

/-- Grouped text with no sign is accepted when every comma is one that `groupWhole` puts in the whole part, and no comma follows the point. -/
def groupedOk (s : List Char) : Bool :=
  match splitDot s with
  | none => decide (groupWhole (stripCommas s) = s)
  | some (whole, fraction) => decide (groupWhole (stripCommas whole) = whole) && fraction.all (fun c => c != ',')

/-- A reader of grouped text with no sign: `readUnsigned` of the text without its commas, when `groupedOk` accepts it. -/
def readGroupedUnsigned (d : Nat) (s : List Char) : Option Nat :=
  if groupedOk s then readUnsigned d (stripCommas s) else none

/-- `readDecimal` for grouped text: a leading minus sign makes the amount negative, and the commas are read as `groupedOk` allows. -/
def readGrouped (d : Nat) (s : List Char) : Option Int :=
  if s.head? = some '-' then (readGroupedUnsigned d s.tail).map (fun n => -(n : Int))
  else (readGroupedUnsigned d s).map (fun n => (n : Int))

theorem digitChar_ne_comma : ∀ d, d < 10 → digitChar d ≠ ',' := by decide

theorem dec_no_comma (n : Nat) : ',' ∉ dec n := by
  induction n using dec.induct with
  | case1 n h =>
    rw [dec, ite_eq_left h]
    simpa [eq_comm] using digitChar_ne_comma n h
  | case2 n h ih =>
    rw [dec, ite_eq_right h]
    simp only [List.mem_append, List.mem_singleton, not_or]
    exact ⟨ih, fun e => digitChar_ne_comma _ (Nat.mod_lt _ (by decide)) e.symm⟩

theorem pad_no_comma (d : Nat) (l : List Char) (h : ',' ∉ l) : ',' ∉ pad d l := by
  simp only [pad, List.mem_append, not_or]
  exact ⟨fun hm => by simp [List.mem_replicate] at hm, h⟩

theorem trimZeros_no_dot (l : List Char) (h : '.' ∉ l) : '.' ∉ trimZeros l := by
  intro hm
  apply h
  obtain ⟨k, hk⟩ := trimZeros_decomp l
  rw [hk]
  exact List.mem_append_left _ hm

theorem trimZeros_no_comma (l : List Char) (h : ',' ∉ l) : ',' ∉ trimZeros l := by
  intro hm
  apply h
  obtain ⟨k, hk⟩ := trimZeros_decomp l
  rw [hk]
  exact List.mem_append_left _ hm

theorem chunk3_flatten : ∀ l : List Char, (chunk3 l).flatten = l
  | a :: b :: c :: l => by simp [chunk3, chunk3_flatten l]
  | [] => rfl
  | [a] => rfl
  | [a, b] => rfl

theorem chunk3_no_comma : ∀ l : List Char, ',' ∉ l → ∀ g ∈ chunk3 l, ',' ∉ g
  | a :: b :: c :: l, h, g, hg => by
    simp only [chunk3, List.mem_cons] at hg
    rcases hg with rfl | hg
    · intro m
      simp only [List.mem_cons] at m
      rcases m with e | e | e | e
      · exact h (List.mem_cons.mpr (Or.inl e))
      · exact h (List.mem_cons.mpr (Or.inr (List.mem_cons.mpr (Or.inl e))))
      · exact h (List.mem_cons.mpr (Or.inr (List.mem_cons.mpr (Or.inr (List.mem_cons.mpr (Or.inl e))))))
      · cases e
    · exact chunk3_no_comma l (fun m => h (by simp [m])) g hg
  | [], _, g, hg => by simp [chunk3] at hg
  | [a], h, g, hg => by
    simp [chunk3] at hg
    subst hg
    simpa using h
  | [a, b], h, g, hg => by
    simp [chunk3] at hg
    subst hg
    simpa using h

theorem strip_of_no_comma (g : List Char) (h : ',' ∉ g) : stripCommas g = g := by
  unfold stripCommas
  exact List.filter_eq_self.mpr (fun c hc => by
    have hne : c ≠ ',' := fun e => by subst e; exact h hc
    simpa using hne)

theorem stripCommas_append (a b : List Char) : stripCommas (a ++ b) = stripCommas a ++ stripCommas b := by
  unfold stripCommas
  exact List.filter_append a b

theorem stripCommas_comma_cons (l : List Char) : stripCommas (',' :: l) = stripCommas l := by
  simp [stripCommas]

theorem stripCommas_dot_cons (l : List Char) : stripCommas ('.' :: l) = '.' :: stripCommas l := by
  simp [stripCommas]

theorem stripCommas_reverse (l : List Char) : stripCommas l.reverse = (stripCommas l).reverse :=
  List.filter_reverse

theorem joinComma_strip : ∀ gs : List (List Char), (∀ g ∈ gs, ',' ∉ g) → stripCommas (joinComma gs) = gs.flatten
  | [], _ => rfl
  | [g], h => by
    simp only [joinComma, List.flatten_singleton]
    exact strip_of_no_comma g (h g (by simp))
  | g :: h :: t, hs => by
    have ih := joinComma_strip (h :: t) (fun x hx => hs x (by simp [hx]))
    have hg := strip_of_no_comma g (hs g (by simp))
    show stripCommas (g ++ ',' :: joinComma (h :: t)) = (g :: h :: t).flatten
    rw [stripCommas_append, stripCommas_comma_cons, ih, hg]
    rfl

theorem stripCommas_groupWhole (w : List Char) (h : ',' ∉ w) : stripCommas (groupWhole w) = w := by
  have hg : ∀ g ∈ chunk3 w.reverse, ',' ∉ g := chunk3_no_comma w.reverse (fun m => h (List.mem_reverse.mp m))
  unfold groupWhole
  rw [stripCommas_reverse, joinComma_strip _ hg, chunk3_flatten, List.reverse_reverse]

theorem groupWhole_not_mem (w : List Char) (c : Char) (hw : ',' ∉ w) (h : c ∉ w) (hc : c ≠ ',') : c ∉ groupWhole w := by
  intro m
  apply h
  rw [← stripCommas_groupWhole w hw]
  simp only [stripCommas, List.mem_filter]
  exact ⟨m, by simpa using hc⟩

theorem groupText_nodot (W : List Char) (h : '.' ∉ W) : groupText W = groupWhole W := by
  simp [groupText, splitDot_none W h]

theorem groupText_dot_nil (W : List Char) (h : '.' ∉ W) : groupText (W ++ ['.']) = groupWhole W := by
  simp [groupText, splitDot_append W [] h]

theorem groupText_dot_cons (W : List Char) (c : Char) (cs : List Char) (h : '.' ∉ W) :
    groupText (W ++ '.' :: c :: cs) = groupWhole W ++ '.' :: c :: cs := by
  simp [groupText, splitDot_append W (c :: cs) h]

theorem readUnsigned_snoc_dot (d : Nat) (W : List Char) (h : '.' ∉ W) : readUnsigned d (W ++ ['.']) = readUnsigned d W := by
  unfold readUnsigned
  rw [splitDot_append W [] h, splitDot_none W h]
  simp [val]

theorem readGroupedUnsigned_nodot (d : Nat) (W : List Char) (hW : ',' ∉ W) (hW2 : '.' ∉ W) :
    readGroupedUnsigned d (groupWhole W) = readUnsigned d W := by
  have hn : '.' ∉ groupWhole W := groupWhole_not_mem W '.' hW hW2 (by decide)
  have hs : stripCommas (groupWhole W) = W := stripCommas_groupWhole W hW
  unfold readGroupedUnsigned groupedOk
  rw [splitDot_none _ hn]
  simp [hs]

theorem readGroupedUnsigned_dot (d : Nat) (W F : List Char) (hW : ',' ∉ W) (hW2 : '.' ∉ W) (hF : ',' ∉ F) :
    readGroupedUnsigned d (groupWhole W ++ '.' :: F) = readUnsigned d (W ++ '.' :: F) := by
  have hn : '.' ∉ groupWhole W := groupWhole_not_mem W '.' hW hW2 (by decide)
  have hs : stripCommas (groupWhole W) = W := stripCommas_groupWhole W hW
  have hstrip : stripCommas (groupWhole W ++ '.' :: F) = W ++ '.' :: F := by
    rw [stripCommas_append, hs, stripCommas_dot_cons, strip_of_no_comma F hF]
  have hall : F.all (fun c => c != ',') = true := List.all_eq_true.mpr (fun c hc => by
    have hne : c ≠ ',' := fun e => by subst e; exact hF hc
    simpa using hne)
  unfold readGroupedUnsigned groupedOk
  rw [splitDot_append _ _ hn, hstrip]
  simp [hs, hall]

theorem readGroupedUnsigned_shape (d : Nat) (W F : List Char) (hW : ',' ∉ W) (hW2 : '.' ∉ W) (hF : ',' ∉ F) :
    readGroupedUnsigned d (groupText (W ++ '.' :: F)) = readUnsigned d (W ++ '.' :: F) := by
  cases F with
  | nil =>
    rw [groupText_dot_nil W hW2, readGroupedUnsigned_nodot d W hW hW2, readUnsigned_snoc_dot d W hW2]
  | cons c cs =>
    rw [groupText_dot_cons W c cs hW2]
    exact readGroupedUnsigned_dot d W (c :: cs) hW hW2 hF

theorem minus_not_mem_groupText (W F : List Char) (hW1 : '-' ∉ W) (hW2 : '.' ∉ W) (hW3 : ',' ∉ W) (hF : '-' ∉ F) :
    '-' ∉ groupText (W ++ '.' :: F) := by
  have hg : '-' ∉ groupWhole W := groupWhole_not_mem W '-' hW3 hW1 (by decide)
  cases F with
  | nil =>
    rw [groupText_dot_nil W hW2]
    exact hg
  | cons c cs =>
    rw [groupText_dot_cons W c cs hW2]
    intro m
    rcases List.mem_append.mp m with m | m
    · exact hg m
    · rcases List.mem_cons.mp m with e | m
      · exact absurd e (by decide)
      · exact hF m

theorem head_ne_minus (G : List Char) (h : '-' ∉ G) : G.head? ≠ some '-' := by
  intro e
  cases G with
  | nil => simp at e
  | cons c cs =>
    simp only [List.head?_cons, Option.some.injEq] at e
    exact h (by simp [e])

theorem groupText_trimmed_no_minus (d v : Nat) : '-' ∉ groupText (trimmedUnsigned d v) := by
  by_cases hr : v % 10 ^ d = 0
  · unfold trimmedUnsigned
    rw [ite_eq_left hr, groupText_nodot _ (dec_no_dot _)]
    exact groupWhole_not_mem _ '-' (dec_no_comma _) (dec_no_minus _) (by decide)
  · have hshape : trimmedUnsigned d v = dec (v / 10 ^ d) ++ '.' :: trimZeros (pad d (dec (v % 10 ^ d))) := by
      unfold trimmedUnsigned
      rw [ite_eq_right hr, List.append_assoc, List.singleton_append]
    rw [hshape]
    exact minus_not_mem_groupText _ _ (dec_no_minus _) (dec_no_dot _) (dec_no_comma _)
      (trimZeros_no_minus _ (pad_no_minus _ _ (dec_no_minus _)))

theorem readGroupedUnsigned_trimmed (d v : Nat) : readGroupedUnsigned d (groupText (trimmedUnsigned d v)) = some v := by
  by_cases hr : v % 10 ^ d = 0
  · have hread : readUnsigned d (dec (v / 10 ^ d)) = some v := by
      have h := readUnsigned_trimmedUnsigned d v
      unfold trimmedUnsigned at h
      rwa [ite_eq_left hr] at h
    unfold trimmedUnsigned
    rw [ite_eq_left hr, groupText_nodot _ (dec_no_dot _), readGroupedUnsigned_nodot d _ (dec_no_comma _) (dec_no_dot _)]
    exact hread
  · have hshape : trimmedUnsigned d v = dec (v / 10 ^ d) ++ '.' :: trimZeros (pad d (dec (v % 10 ^ d))) := by
      unfold trimmedUnsigned
      rw [ite_eq_right hr, List.append_assoc, List.singleton_append]
    have hread : readUnsigned d (dec (v / 10 ^ d) ++ '.' :: trimZeros (pad d (dec (v % 10 ^ d)))) = some v := by
      rw [← hshape]
      exact readUnsigned_trimmedUnsigned d v
    rw [hshape, readGroupedUnsigned_shape d _ _ (dec_no_comma _) (dec_no_dot _)
      (trimZeros_no_comma _ (pad_no_comma _ _ (dec_no_comma _)))]
    exact hread

theorem readGrouped_trimmed (d v : Nat) : readGrouped d (groupDigits (trimmedUnsigned d v)) = some (v : Int) := by
  have hs : (trimmedUnsigned d v).head? ≠ some '-' := head_ne_minus _ (trimmedUnsigned_no_minus d v)
  have hg : (groupText (trimmedUnsigned d v)).head? ≠ some '-' := head_ne_minus _ (groupText_trimmed_no_minus d v)
  unfold groupDigits readGrouped
  rw [ite_eq_right hs, ite_eq_right hg]
  simp [readGroupedUnsigned_trimmed]

/-- What `Amounts.format` returns for an amount that is not negative reads back, grouped, to that amount. -/
theorem read_groupedAmount (d : Nat) (z : Int) (s : List Char) (h : amountsFormat d z = some s) :
    readGrouped d (groupDigits s) = some z := by
  unfold amountsFormat at h
  split at h
  · exact absurd h (by simp)
  · rename_i hz
    have hz0 : 0 ≤ z := by omega
    rw [← Option.some.inj h]
    have ht : trimmedText d z = trimmedUnsigned d z.natAbs := by
      simp [trimmedText, hz]
    rw [ht, readGrouped_trimmed, Int.natAbs_of_nonneg hz0]

/-- Two amounts that are not negative never get the same grouped text from `Amounts.format` at the same places. -/
theorem groupedAmount_injective (d : Nat) (z₁ z₂ : Int) (s₁ s₂ : List Char)
    (h₁ : amountsFormat d z₁ = some s₁) (h₂ : amountsFormat d z₂ = some s₂) (h : groupDigits s₁ = groupDigits s₂) :
    z₁ = z₂ := by
  have := read_groupedAmount d z₁ s₁ h₁
  rw [h, read_groupedAmount d z₂ s₂ h₂] at this
  exact (Option.some.inj this).symm

/-! ## The amount displays of a step line (FS-660 property 2, #2565)

A step line shows a decoded word through a `Display.Identifying` (`chains/evm/signer/.../registry/Display.kt`), whose text must tell the
word apart from every other word that display can show. The theorems below prove that of every display that writes a number with
`Amounts.format` or `BigInteger.toString()`: equal text of one display means an equal word, for every integer word (a decoded word is
never negative and is below 2^256, but no bound is needed), every number of places, every symbol and every full address. Where the
Kotlin throws there is no text, so the model gives `none` and the theorems speak of the texts it writes.

* `Amount` writes `StepCall.amount(raw, token)`: with the token's decimals, its grouped quantity, a space and the token's name
  (`symbolOf`); without them, the raw integer, " base units of " and the token's full address. The text gives back the raw integer and the
  name or full address (`stepAmount_identifies`), so one display, one token, shows each word by its own text (`stepAmount_injective`).
  The places are not read back: "1.5 USDC" is 15 at 1 place and 1500000 at 6. One display has one token, so one number of places, and
  the name in the text tells the token apart (`TokenText.lean`).
* `Native` and `Wrapped` write the grouped quantity at the native coin's places, a space and the native symbol, or W and it.
* `Allowance` writes "unlimited" for the field's largest value and `StepCall.quantity` for any other: the grouped quantity, or the raw
  integer and " base units" when the decimals are unknown. No quantity holds an `l`, so no other value shows "unlimited".
* `Percent` writes basis points at 2 places and `%`, `Portion` a portion at 16 places and `%`, and `PoolFee` a fee at 4 places and `%`
  after it refuses a word of more than 24 bits (`bitLength() > 24`), so the 32-bit `toInt()` before `feeText` keeps the fee exactly.
* `Raw` writes `BigInteger.toString()`, which is `decimalText 0` (see the header).

Trusted base besides the header's: `BigInteger.bitLength()` of a number is at most 24 exactly when it is at least -2^24 and below 2^24,
`BigInteger.toInt()` is its low 32 bits read as a signed number (`javaToInt`), and `Int.toLong()` and `BigInteger.valueOf` keep a
number; that `decimalsOf(token)` gives one answer for one token is proved below (section "One token, one number of places",
`decimalsOf_one_answer`); and the Kotlin compiler resolves each call in the pinned lines to the
declaration of that name pinned here (no member or import of the same name shadows it). Each display is pinned whole, so its own
members are pinned too. -/

/-- A text that `splitDot` splits is the part before its first point, the point, and the part after it. -/
theorem splitDot_some : ∀ (s w f : List Char), splitDot s = some (w, f) → s = w ++ '.' :: f
  | [], w, f, h => by simp [splitDot] at h
  | c :: cs, w, f, h => by
    by_cases hc : c = '.'
    · simp only [splitDot, hc, ite_true, Option.some.injEq, Prod.mk.injEq] at h
      obtain ⟨rfl, rfl⟩ := h
      simp [hc]
    · simp only [splitDot, hc, ite_false] at h
      cases hs : splitDot cs with
      | none => simp [hs] at h
      | some p =>
        simp only [hs, Option.map_some, Option.some.injEq, Prod.mk.injEq] at h
        obtain ⟨rfl, rfl⟩ := h
        rw [splitDot_some cs p.1 p.2 (by simp [hs])]
        simp

/-- A character other than a comma is in the grouped text only if it is in the text. -/
theorem groupText_not_mem (s : List Char) (c : Char) (hs : ',' ∉ s) (h : c ∉ s) (hc : c ≠ ',') : c ∉ groupText s := by
  unfold groupText
  split
  · exact groupWhole_not_mem s c hs h hc
  · rename_i w heq
    have hsw := splitDot_some s w [] heq
    subst hsw
    exact groupWhole_not_mem w c (fun m => hs (by simp [m])) (fun m => h (by simp [m])) hc
  · rename_i w x xs heq
    have hsw := splitDot_some s w (x :: xs) heq
    subst hsw
    intro m
    rcases List.mem_append.mp m with m | m
    · exact groupWhole_not_mem w c (fun m => hs (by simp [m])) (fun m => h (by simp [m])) hc m
    · exact h (List.mem_append_right _ m)

theorem dec_not_mem (c : Char) (hc : ∀ k, k < 10 → digitChar k ≠ c) (n : Nat) : c ∉ dec n := by
  induction n using dec.induct with
  | case1 n h =>
    rw [dec, ite_eq_left h]
    simpa [eq_comm] using hc n h
  | case2 n h ih =>
    rw [dec, ite_eq_right h]
    simp only [List.mem_append, List.mem_singleton, not_or]
    exact ⟨ih, fun e => hc _ (Nat.mod_lt _ (by decide)) e.symm⟩

theorem trimmedUnsigned_not_mem (c : Char) (hc : ∀ k, k < 10 → digitChar k ≠ c) (hdot : c ≠ '.') (d v : Nat) :
    c ∉ trimmedUnsigned d v := by
  have h0 : c ≠ '0' := fun e => hc 0 (by decide) e.symm
  unfold trimmedUnsigned
  split
  · exact dec_not_mem c hc _
  · simp only [List.mem_append, List.mem_singleton, not_or]
    refine ⟨⟨dec_not_mem c hc _, hdot⟩, fun m => ?_⟩
    obtain ⟨k, hk⟩ := trimZeros_decomp (pad d (dec (v % 10 ^ d)))
    have m' : c ∈ pad d (dec (v % 10 ^ d)) := hk ▸ List.mem_append_left _ m
    rcases List.mem_append.mp m' with m' | m'
    · exact h0 (List.eq_of_mem_replicate m')
    · exact dec_not_mem c hc _ m'

theorem decimalText_not_mem (c : Char) (hc : ∀ k, k < 10 → digitChar k ≠ c) (hminus : c ≠ '-') (z : Int) :
    c ∉ decimalText 0 z := by
  unfold decimalText unsignedText
  simp only [ite_true, List.mem_append, not_or]
  refine ⟨fun m => ?_, dec_not_mem c hc _⟩
  split at m
  · exact hminus (List.mem_singleton.mp m)
  · simp at m

/-- What `Amounts.format` returns is the trimmed text of the amount, with no sign. -/
theorem amountsFormat_unsigned (d : Nat) (z : Int) (q : List Char) (h : amountsFormat d z = some q) :
    q = trimmedUnsigned d z.natAbs := by
  unfold amountsFormat at h
  split at h
  · exact absurd h (by simp)
  · rename_i hz
    rw [← Option.some.inj h]
    simp [trimmedText, hz]

/-- A character that is no digit, point, comma or minus sign is not in the grouped text of an amount. -/
theorem grouped_not_mem (c : Char) (hc : ∀ k, k < 10 → digitChar k ≠ c) (hdot : c ≠ '.') (hcomma : c ≠ ',') (d : Nat) (z : Int)
    (q : List Char) (h : amountsFormat d z = some q) : c ∉ groupDigits q := by
  rw [amountsFormat_unsigned d z q h]
  have hs : (trimmedUnsigned d z.natAbs).head? ≠ some '-' := head_ne_minus _ (trimmedUnsigned_no_minus d z.natAbs)
  unfold groupDigits
  rw [ite_eq_right hs]
  exact groupText_not_mem _ c (trimmedUnsigned_not_mem ',' (fun k hk => digitChar_ne_comma k hk) (by decide) _ _)
    (trimmedUnsigned_not_mem c hc hdot _ _) hcomma

/-- Two texts that each run up to their first space and then go on are equal only with equal parts. -/
theorem space_split (a b x y : List Char) (ha : ' ' ∉ a) (hb : ' ' ∉ b) (h : a ++ ' ' :: x = b ++ ' ' :: y) : a = b ∧ x = y := by
  have hab : a = b := by
    have h' := congrArg beforeSpace h
    rwa [beforeSpace_suffix _ _ ha, beforeSpace_suffix _ _ hb] at h'
  subst hab
  exact ⟨rfl, (List.cons.inj (List.append_cancel_left h)).2⟩

/-- `BigInteger.toString()` gives each integer its own text. -/
theorem decimalText0_injective (z₁ z₂ : Int) (h : decimalText 0 z₁ = decimalText 0 z₂) : z₁ = z₂ := by
  have := read_decimalText 0 z₁
  rw [h, read_decimalText 0 z₂] at this
  exact (Option.some.inj this).symm

/-- The text `Amounts.format` gives an amount, grouped, then a space and a name: equal texts have equal amounts and names. -/
theorem named_identifies (d : Nat) (n₁ n₂ : List Char) (z₁ z₂ : Int) (q₁ q₂ : List Char)
    (h₁ : amountsFormat d z₁ = some q₁) (h₂ : amountsFormat d z₂ = some q₂)
    (h : groupDigits q₁ ++ ' ' :: n₁ = groupDigits q₂ ++ ' ' :: n₂) : z₁ = z₂ ∧ n₁ = n₂ := by
  have hsp : ∀ (z : Int) (q : List Char), amountsFormat d z = some q → ' ' ∉ groupDigits q :=
    fun z q hq => grouped_not_mem ' ' (fun k hk => digitChar_ne_space k hk) (by decide) (by decide) d z q hq
  obtain ⟨hq, hn⟩ := space_split _ _ _ _ (hsp z₁ q₁ h₁) (hsp z₂ q₂ h₂) h
  exact ⟨groupedAmount_injective d z₁ z₂ q₁ q₂ h₁ h₂ hq, hn⟩

/-! ### The Kotlin of each display, transcribed -/

/-- The text that `StepCall.quantity` and `StepCall.amount` add to a raw integer when the token's decimals are unknown. -/
def baseUnitsWords : String := "base units"

/-- `StepCall.quantity(raw, token)`, given `decimalsOf(token)`: the raw integer and " base units" when the decimals are unknown,
and otherwise `groupDigits(Amounts.format(raw, decimals))`, which is `none` where `Amounts.format` throws. -/
def stepQuantity (decimals : Option Nat) (z : Int) : Option (List Char) :=
  match decimals with
  | none => some (decimalText 0 z ++ ' ' :: baseUnitsWords.toList)
  | some d => (amountsFormat d z).map groupDigits

/-- `StepCall.amount(raw, token)`, given `decimalsOf(token)`, the token's full address (`fullAddress(token)`) and its name
(`symbolOf(token)`). -/
def stepAmount (decimals : Option Nat) (full name : List Char) (z : Int) : Option (List Char) :=
  match decimals with
  | none => some (decimalText 0 z ++ ' ' :: (baseUnitsWords ++ " of ").toList ++ full)
  | some _ => (stepQuantity decimals z).map (fun q => q ++ ' ' :: name)

/-- `StepCall.nativeAmount(raw)` on a network whose native coin has `d` places and the symbol `symbol`. -/
def nativeAmount (d : Nat) (symbol : List Char) (z : Int) : Option (List Char) :=
  (amountsFormat d z).map (fun q => groupDigits q ++ ' ' :: symbol)

/-- `StepCall.wrappedSymbol`: W and the native symbol. -/
def wrappedSymbol (symbol : List Char) : List Char := 'W' :: symbol

/-- `StepCall.wrappedAmount(raw)`. -/
def wrappedAmount (d : Nat) (symbol : List Char) (z : Int) : Option (List Char) :=
  (amountsFormat d z).map (fun q => groupDigits q ++ ' ' :: wrappedSymbol symbol)

/-- The word `Display.Allowance` shows for the field's largest value. -/
def unlimitedWord : String := "unlimited"

/-- `Display.Allowance(call, token, unlimited).text`, given `decimalsOf(token)`. -/
def allowanceText (decimals : Option Nat) (unlimited z : Int) : Option (List Char) :=
  if z = unlimited then some unlimitedWord.toList else stepQuantity decimals z

/-- The places of `percentOf` (basis points), of `Display.Portion` (`PERCENT_PLACES`) and of `feeText` (hundredths of a bip). -/
def percentPlaces : Nat := 2
def portionPlaces : Nat := 16
def feePlaces : Nat := 4

/-- An amount at `d` places and a percent sign: `percentOf`, `Display.Portion` and `feeText`. -/
def percentText (d : Nat) (z : Int) : Option (List Char) := (amountsFormat d z).map (fun q => q ++ ['%'])

/-- The bits `Display.PoolFee` allows (`UINT24_BITS`). -/
def poolFeeBits : Nat := 24

/-- `BigInteger.toInt()`: the low 32 bits of the two's complement, read as a signed 32-bit number. -/
def javaToInt (z : Int) : Int := z.bmod 4294967296

/-- `Display.PoolFee.text`: `bitLength() <= 24`, which holds exactly for `-2^24 ≤ fee < 2^24`, else it throws; then
`feeText(fee.toInt())`, whose `toLong()` and `BigInteger.valueOf` keep the number. -/
def poolFeeText (z : Int) : Option (List Char) :=
  if -(2 ^ poolFeeBits : Int) ≤ z ∧ z < 2 ^ poolFeeBits then percentText feePlaces (javaToInt z) else none

/-- `Display.Raw.text`: `BigInteger.toString()`. -/
def rawText (z : Int) : List Char := decimalText 0 z

/-! ### Equal text means equal value -/

/-- The text of `Display.Amount` gives back its raw integer, and the token's name when its decimals are known or its full address when
they are not. -/
theorem stepAmount_identifies (decimals : Option Nat) (full₁ full₂ name₁ name₂ : List Char) (z₁ z₂ : Int) (t : List Char)
    (h₁ : stepAmount decimals full₁ name₁ z₁ = some t) (h₂ : stepAmount decimals full₂ name₂ z₂ = some t) :
    z₁ = z₂ ∧ (decimals = none → full₁ = full₂) ∧ (decimals ≠ none → name₁ = name₂) := by
  cases decimals with
  | none =>
    simp only [stepAmount, Option.some.injEq, List.append_assoc, List.cons_append] at h₁ h₂
    rw [← h₂] at h₁
    have hs := decimalText_not_mem ' ' (fun k hk => digitChar_ne_space k hk) (by decide)
    obtain ⟨hz, hrest⟩ := space_split _ _ _ _ (hs z₁) (hs z₂) h₁
    exact ⟨decimalText0_injective z₁ z₂ hz, fun _ => List.append_cancel_left hrest, fun h => absurd rfl h⟩
  | some d =>
    simp only [stepAmount, stepQuantity, Option.map_map] at h₁ h₂
    cases hq₁ : amountsFormat d z₁ with
    | none => simp [hq₁] at h₁
    | some q₁ =>
      cases hq₂ : amountsFormat d z₂ with
      | none => simp [hq₂] at h₂
      | some q₂ =>
        simp only [hq₁, hq₂, Option.map_some, Option.some.injEq, Function.comp_apply] at h₁ h₂
        rw [← h₂] at h₁
        obtain ⟨hz, hn⟩ := named_identifies d name₁ name₂ z₁ z₂ q₁ q₂ hq₁ hq₂ h₁
        exact ⟨hz, fun h => absurd h (by simp), fun _ => hn⟩

/-- One `Display.Amount` (one token, so one `decimalsOf`, full address and name) never shows two words by one text. -/
theorem stepAmount_injective (decimals : Option Nat) (full name : List Char) (z₁ z₂ : Int) (t : List Char)
    (h₁ : stepAmount decimals full name z₁ = some t) (h₂ : stepAmount decimals full name z₂ = some t) : z₁ = z₂ :=
  (stepAmount_identifies decimals full full name name z₁ z₂ t h₁ h₂).1

/-- The text of `Display.Native` gives back its raw integer and the native symbol. -/
theorem nativeAmount_identifies (d : Nat) (s₁ s₂ : List Char) (z₁ z₂ : Int) (t : List Char)
    (h₁ : nativeAmount d s₁ z₁ = some t) (h₂ : nativeAmount d s₂ z₂ = some t) : z₁ = z₂ ∧ s₁ = s₂ := by
  unfold nativeAmount at h₁ h₂
  cases hq₁ : amountsFormat d z₁ with
  | none => simp [hq₁] at h₁
  | some q₁ =>
    cases hq₂ : amountsFormat d z₂ with
    | none => simp [hq₂] at h₂
    | some q₂ =>
      simp only [hq₁, hq₂, Option.map_some, Option.some.injEq] at h₁ h₂
      rw [← h₂] at h₁
      exact named_identifies d s₁ s₂ z₁ z₂ q₁ q₂ hq₁ hq₂ h₁

/-- The text of `Display.Wrapped` gives back its raw integer and the wrapped symbol. -/
theorem wrappedAmount_identifies (d : Nat) (s₁ s₂ : List Char) (z₁ z₂ : Int) (t : List Char)
    (h₁ : wrappedAmount d s₁ z₁ = some t) (h₂ : wrappedAmount d s₂ z₂ = some t) : z₁ = z₂ ∧ s₁ = s₂ := by
  unfold wrappedAmount at h₁ h₂
  cases hq₁ : amountsFormat d z₁ with
  | none => simp [hq₁] at h₁
  | some q₁ =>
    cases hq₂ : amountsFormat d z₂ with
    | none => simp [hq₂] at h₂
    | some q₂ =>
      simp only [hq₁, hq₂, Option.map_some, Option.some.injEq] at h₁ h₂
      rw [← h₂] at h₁
      obtain ⟨hz, hs⟩ := named_identifies d _ _ z₁ z₂ q₁ q₂ hq₁ hq₂ h₁
      exact ⟨hz, (List.cons.inj hs).2⟩

/-- A quantity never holds an `l`: digits, a point and commas, or digits, a minus sign, a space and "base units". -/
theorem stepQuantity_no_l (decimals : Option Nat) (z : Int) (t : List Char) (h : stepQuantity decimals z = some t) : 'l' ∉ t := by
  have hl : ∀ k, k < 10 → digitChar k ≠ 'l' := by decide
  cases decimals with
  | none =>
    simp only [stepQuantity, Option.some.injEq] at h
    subst h
    simp only [List.mem_append, List.mem_cons, not_or]
    exact ⟨decimalText_not_mem 'l' hl (by decide) z, by decide, by decide⟩
  | some d =>
    simp only [stepQuantity] at h
    cases hq : amountsFormat d z with
    | none => simp [hq] at h
    | some q =>
      simp only [hq, Option.map_some, Option.some.injEq] at h
      subst h
      exact grouped_not_mem 'l' hl (by decide) (by decide) d z q hq

/-- One `Display.Allowance` never shows two words by one text: "unlimited" only the largest value, and a quantity exactly. -/
theorem allowance_injective (decimals : Option Nat) (unlimited z₁ z₂ : Int) (t : List Char)
    (h₁ : allowanceText decimals unlimited z₁ = some t) (h₂ : allowanceText decimals unlimited z₂ = some t) : z₁ = z₂ := by
  have hu : 'l' ∈ unlimitedWord.toList := by decide
  unfold allowanceText at h₁ h₂
  by_cases e₁ : z₁ = unlimited <;> by_cases e₂ : z₂ = unlimited
  · rw [e₁, e₂]
  · rw [ite_eq_left e₁] at h₁
    rw [ite_eq_right e₂] at h₂
    exact absurd (Option.some.inj h₁ ▸ hu) (stepQuantity_no_l decimals z₂ t h₂)
  · rw [ite_eq_right e₁] at h₁
    rw [ite_eq_left e₂] at h₂
    exact absurd (Option.some.inj h₂ ▸ hu) (stepQuantity_no_l decimals z₁ t h₁)
  · rw [ite_eq_right e₁] at h₁
    rw [ite_eq_right e₂] at h₂
    cases decimals with
    | none =>
      simp only [stepQuantity, Option.some.injEq] at h₁ h₂
      rw [← h₂] at h₁
      exact decimalText0_injective z₁ z₂ (List.append_cancel_right h₁)
    | some d =>
      simp only [stepQuantity] at h₁ h₂
      cases hq₁ : amountsFormat d z₁ with
      | none => simp [hq₁] at h₁
      | some q₁ =>
        cases hq₂ : amountsFormat d z₂ with
        | none => simp [hq₂] at h₂
        | some q₂ =>
          simp only [hq₁, hq₂, Option.map_some, Option.some.injEq] at h₁ h₂
          rw [← h₂] at h₁
          exact groupedAmount_injective d z₁ z₂ q₁ q₂ hq₁ hq₂ h₁

/-- An amount at any places, then a percent sign, never shows two numbers by one text. -/
theorem percentText_injective (d : Nat) (z₁ z₂ : Int) (t : List Char)
    (h₁ : percentText d z₁ = some t) (h₂ : percentText d z₂ = some t) : z₁ = z₂ := by
  unfold percentText at h₁ h₂
  cases hq₁ : amountsFormat d z₁ with
  | none => simp [hq₁] at h₁
  | some q₁ =>
    cases hq₂ : amountsFormat d z₂ with
    | none => simp [hq₂] at h₂
    | some q₂ =>
      simp only [hq₁, hq₂, Option.map_some, Option.some.injEq] at h₁ h₂
      rw [← h₂] at h₁
      exact amountsFormat_injective d z₁ z₂ q₁ hq₁ (List.append_cancel_right h₁ ▸ hq₂)

/-- `Display.Percent` (`percentOf`) never shows two words by one text. -/
theorem percent_injective (z₁ z₂ : Int) (t : List Char)
    (h₁ : percentText percentPlaces z₁ = some t) (h₂ : percentText percentPlaces z₂ = some t) : z₁ = z₂ :=
  percentText_injective percentPlaces z₁ z₂ t h₁ h₂

/-- `Display.Portion` never shows two words by one text. -/
theorem portion_injective (z₁ z₂ : Int) (t : List Char)
    (h₁ : percentText portionPlaces z₁ = some t) (h₂ : percentText portionPlaces z₂ = some t) : z₁ = z₂ :=
  percentText_injective portionPlaces z₁ z₂ t h₁ h₂

/-- `toInt()` keeps every number of 24 bits or fewer. -/
theorem javaToInt_of_bits (z : Int) (h : -(2 ^ poolFeeBits : Int) ≤ z ∧ z < 2 ^ poolFeeBits) : javaToInt z = z := by
  have h1 : (2 ^ poolFeeBits : Int) = 16777216 := by decide
  rw [h1] at h
  unfold javaToInt Int.bmod
  dsimp only
  split <;> omega

/-- `Display.PoolFee` never shows two words by one text. -/
theorem poolFee_injective (z₁ z₂ : Int) (t : List Char)
    (h₁ : poolFeeText z₁ = some t) (h₂ : poolFeeText z₂ = some t) : z₁ = z₂ := by
  unfold poolFeeText at h₁ h₂
  split at h₁
  · split at h₂
    · rename_i r₁ r₂
      rw [javaToInt_of_bits z₁ r₁] at h₁
      rw [javaToInt_of_bits z₂ r₂] at h₂
      exact percentText_injective feePlaces z₁ z₂ t h₁ h₂
    · exact absurd h₂ (by simp)
  · exact absurd h₁ (by simp)

/-- `Display.Raw` never shows two words by one text. -/
theorem raw_injective (z₁ z₂ : Int) (h : rawText z₁ = rawText z₂) : z₁ = z₂ := decimalText0_injective z₁ z₂ h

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
"#),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepCall.kt", r#"internal fun groupDigits(decimal: String): String {
    val sign = if (decimal.startsWith('-')) "-" else ""
    val whole = decimal.removePrefix(sign).substringBefore('.').reversed().chunked(3).joinToString(",").reversed()
    val fraction = decimal.substringAfter('.', "")
    return sign + if (fraction.isEmpty()) whole else "$whole.$fraction"
}
"#),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepCall.kt", s!"    fun quantity(raw: BigInteger, token: String): String \{
        val decimals = decimalsOf(token) ?: return \"$raw {baseUnitsWords}\"
        return groupDigits(Amounts.format(raw, decimals))
    }
"),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepCall.kt", r#"    fun nativeAmount(raw: BigInteger): String = "${groupDigits(Amounts.format(raw, network.nativeDecimals))} ${network.nativeSymbol}"
"#),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepCall.kt", r#"    fun wrappedAmount(raw: BigInteger): String = "${groupDigits(Amounts.format(raw, network.nativeDecimals))} $wrappedSymbol"
"#),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepCall.kt", s!"    val wrappedSymbol: String get() = \"{String.ofList (wrappedSymbol [])}$\{network.nativeSymbol}\"
"),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepCall.kt", s!"internal fun percentOf(bips: BigInteger): String = Amounts.format(bips, {percentPlaces}) + \"%\"
"),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/SwapRoutes.kt", s!"internal fun feeText(fee: Int): String = Amounts.format(BigInteger.valueOf(fee.toLong()), {feePlaces}) + \"%\"
"),
  ("../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/EvmTypedReview.kt", r#"    is TypedValue.IntValue -> value.value.toString()
"#),
  ("../core/model/src/main/kotlin/app/airvault/core/model/DisplayText.kt", r#"fun unsignedText(value: ULong): String = java.lang.Long.toUnsignedString(value.toLong())
"#),
  ("../core/model/src/main/kotlin/app/airvault/core/model/DisplayText.kt", r#"fun unsignedText(value: UInt): String = java.lang.Integer.toUnsignedString(value.toInt())
"#),
  ("../core/model/src/main/kotlin/app/airvault/core/model/DisplayText.kt", r#"fun unsignedBig(value: ULong): BigInteger = BigInteger(unsignedText(value))
"#),
  ("../core/model/src/main/kotlin/app/airvault/core/model/Review.kt", r#"fun trimmedAmount(baseUnits: BigInteger, decimals: Int): String = trimmedText(baseUnits, decimals)
"#),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/Display.kt", r#"        override fun text(value: StepValue): String = call.amount(value.peekWord(), token)
"#),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepCall.kt", s!"    fun amount(raw: BigInteger, token: String): String = if (decimalsOf(token) == null) \{
        \"$raw {baseUnitsWords} of $\{fullAddress(token)}\"
    } else \{
        \"$\{quantity(raw, token)} $\{symbolOf(token)}\"
    }
"),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/Display.kt", r#"    class Native(private val call: StepCall) : Identifying {
        override fun text(value: StepValue): String = call.nativeAmount(value.peekWord())
    }
"#),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/Display.kt", r#"    class Wrapped(private val call: StepCall) : Identifying {
        override fun text(value: StepValue): String = call.wrappedAmount(value.peekWord())
    }
"#),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/Display.kt", s!"    class Allowance(private val call: StepCall, private val token: String, private val unlimited: BigInteger) : Identifying \{
        override fun text(value: StepValue): String =
            value.peekWord().let \{ if (it == unlimited) \"{unlimitedWord}\" else call.quantity(it, token) }
    }
"),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/Display.kt", r#"    object Percent : Identifying {
        override fun text(value: StepValue): String = percentOf(value.peekWord())
    }
"#),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/Display.kt", s!"    object Portion : Identifying \{
        private const val PERCENT_PLACES = {portionPlaces}

        override fun text(value: StepValue): String = Amounts.format(value.peekWord(), PERCENT_PLACES) + \"%\"
    }
"),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/Display.kt", s!"    object PoolFee : Identifying \{
        private const val UINT24_BITS = {poolFeeBits}

        override fun text(value: StepValue): String \{
            val fee = value.peekWord()
            require(fee.bitLength() <= UINT24_BITS) \{ \"not a pool fee\" }
            return feeText(fee.toInt())
        }
    }
"),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/Display.kt", r#"    object Raw : Identifying {
        override fun text(value: StepValue): String = value.peekWord().toString()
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
  [("is DisplayValue.Amount -> if (decimals == null) \"$baseUnits base units\" else scaled(baseUnits, decimals, symbol)",
   "fun DisplayValue?.text(): String = when (this) {"),
  ("if (shape.hasValue) inner.value?.let { add(ParamRow(\"value (uint256)\", DisplayValue.Text(nativeAmount(it)), \"callValue\")) }",
   "        private fun flagsOf(shape: MulticallShape, inner: InnerCall): List<ParamRow> = buildList {"),
  ("private fun nativeAmount(wei: BigInteger): String =",
   "        private fun nativeAmount(wei: BigInteger): String ="),
  ("\"chainId\" -> ReviewRow(\"Chain ID\", DisplayValue.Text(\"$text ($domainNetworkName)\"), field)",
   "private fun domainRow(chain: ChainId, domainNetworkName: String, path: String, type: String, value: TypedValue): ReviewRow {"),
  ("return if (token == null) \"$number ${unknownTokenText(decimals)}\" else \"$number ${token.symbol}\"",
   "private fun tokenAmountText(amount: ULong, decimals: Int, token: SolanaToken?): String {"),
  ("textRow(\"SOL Transfer\", \"${lamportsText(instruction.lamports)} SOL\", Fields.lamports),",
   "private fun SolanaRequestReview.detailRows(instruction: SolanaInstruction, chain: ChainId): List<ReviewRow> = when (instruction) {"),
  ("textRow(\"Deposit\", \"${lamportsText(instruction.lamports)} SOL\", Fields.lamports),",
   "private fun SolanaRequestReview.detailRows(instruction: SolanaInstruction, chain: ChainId): List<ReviewRow> = when (instruction) {"),
  ("textRow(\"Nonce Withdrawal\", \"${lamportsText(instruction.lamports)} SOL\", Fields.lamports),",
   "private fun SolanaRequestReview.detailRows(instruction: SolanaInstruction, chain: ChainId): List<ReviewRow> = when (instruction) {"),
  ("add(textRow(\"Deposit\", \"${lamportsText(instruction.lamports)} SOL\", Fields.lamports))",
   "private fun nonceSetupRows(instruction: SolanaInstruction.CreateNonceAccount, chain: ChainId): List<ReviewRow> = buildList {"),
  ("textRow(\"Token Transfer\", \"${unsignedText(instruction.amount)} base units, decimals unknown\", Fields.amount),",
   "private fun SolanaRequestReview.detailRows(instruction: SolanaInstruction, chain: ChainId): List<ReviewRow> = when (instruction) {"),
  ("instruction.decimals?.let { tokenAmountText(instruction.amount, it, token) } ?: \"${unsignedText(instruction.amount)} base units, decimals unknown\",",
   "private fun SolanaRequestReview.detailRows(instruction: SolanaInstruction, chain: ChainId): List<ReviewRow> = when (instruction) {"),
  ("approval.decimals?.let { tokenAmountText(approval.amount, it, token) } ?: \"${unsignedText(approval.amount)} base units, decimals unknown\"",
   "private fun approvalAmountText(approval: SolanaInstruction.TokenApprove, token: SolanaToken?): String ="),
  ("textRow(\"Space\", \"${unsignedText(instruction.space)} bytes\", Fields.space),",
   "private fun SolanaRequestReview.detailRows(instruction: SolanaInstruction, chain: ChainId): List<ReviewRow> = when (instruction) {"),
  ("textRow(\"Compute Limit\", \"${unsignedText(instruction.units)} units\", Fields.units))",
   "private fun SolanaRequestReview.detailRows(instruction: SolanaInstruction, chain: ChainId): List<ReviewRow> = when (instruction) {"),
  ("textRow(\"Compute Price\", \"${unsignedText(instruction.microLamports)} micro-lamports per unit\", Fields.microLamports))",
   "private fun SolanaRequestReview.detailRows(instruction: SolanaInstruction, chain: ChainId): List<ReviewRow> = when (instruction) {"),
  ("textRow(\"Heap Size\", \"${unsignedText(instruction.bytes)} bytes\", Fields.heapBytes))",
   "private fun SolanaRequestReview.detailRows(instruction: SolanaInstruction, chain: ChainId): List<ReviewRow> = when (instruction) {"),
  ("textRow(\"Account Data Limit\", \"${unsignedText(instruction.bytes)} bytes\", Fields.dataLimitBytes))",
   "private fun SolanaRequestReview.detailRows(instruction: SolanaInstruction, chain: ChainId): List<ReviewRow> = when (instruction) {"),
  (r#"    is TypedValue.IntValue -> value.value.toString()"#,
   r#"private fun valueText(type: String, value: TypedValue): String = when (value) {"#),
  (r#"        override fun text(value: StepValue): String = call.amount(value.peekWord(), token)"#,
   r#"    class Amount private constructor(private val call: StepCall, private val token: String, override val alsoShown: List<StepValue>) : Identifying {"#)]

/- Fails the check unless each piece transcribed above occurs exactly once outside comments in its file, inside the declaration
it transcribes (`pinCheck`, #2328): a change to any of it must change its transcription here, and then its proof must still go
through, and a stray copy in a comment or in another declaration does not satisfy it. -/
#eval show IO Unit from do
  for (file, text) in transcribed do
    let within := pinWithin.lookup (text.splitOn "\n" |>.headD "")
    match pinCheck file within text (← IO.FS.readFile file) with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/Amounts.lean proves."

/-! ## One token, one number of places (#2573)

`Display.Amount` holds one call and one token (its constructor, pinned whole above), and each of its texts writes
`call.amount(raw, token)`, which reads `decimalsOf(token)` (`StepCall.kt`). `stepAmount_injective` takes one number of places for both
texts; this section proves that `decimalsOf` gives it: its answer is a function of the token and of values fixed when the call is made,
so every text of one display has the same places.

`decimalsOf(token)` is the native coin's places for the zero address and otherwise `registry.token(chainId, token)?.decimals`. It reads
`network` and `registry`, `val`s of `StepCall`'s constructor; `chainId`, a getter of `network.chainId`; `NetworkEntry.chainId`,
`NetworkEntry.nativeDecimals` and `TokenEntry.decimals`, `val`s of data classes' constructors; and `Registry.token`, a lookup in
`tokensByKey`, a private `val` built once from the token list. Each of these lines is pinned below, and the last command checks that
`Registry.kt` names `tokensByKey` only in its declaration, the size check of `init` and `token`, and that none of `Registry.kt`,
`NetworkEntry.kt` and `TokenEntry.kt` declares a `var`: no state that `decimalsOf` reads changes after the call is made. The model takes
the registry's lookup for the call's chain as a function (`tokenDecimals`), which these facts make it.

Trusted base besides the header's: a Kotlin `val` of a final class is set once, a data class is final, and the JDK `HashMap.get` that a
Kotlin `Map` of `associateBy` answers with gives one answer per key. -/

/-- What `decimalsOf` reads, fixed when a `StepCall` is made: the native coin's places (`network.nativeDecimals`) and, for each other
token, `registry.token(chainId, token)?.decimals`. -/
structure CallTokens where
  nativeDecimals : Nat
  tokenDecimals : String → Option Nat

/-- `NATIVE_COIN` (`StepCall.kt`), the zero address. -/
def nativeCoin : String := "0x0000000000000000000000000000000000000000"

/-- `StepCall.decimalsOf(token)`. -/
def decimalsOf (c : CallTokens) (token : String) : Option Nat :=
  if token = nativeCoin then some c.nativeDecimals else c.tokenDecimals token

/-- `Display.Amount(call, token).text(word)`: `call.amount(raw, token)`, with the places `decimalsOf(token)` of the display's one call. -/
def amountDisplay (c : CallTokens) (token : String) (full name : List Char) (z : Int) : Option (List Char) :=
  stepAmount (decimalsOf c token) full name z

/-- `decimalsOf` gives one answer for one token of one call: the native coin's places for the zero address, and the registry's for any
other token. -/
theorem decimalsOf_one_answer (c : CallTokens) (token : String) :
    decimalsOf c token = if token = nativeCoin then some c.nativeDecimals else c.tokenDecimals token := rfl

/-- One `Display.Amount`, one call and one token, never shows two words by one text, with the places its call's `decimalsOf` gives. -/
theorem amountDisplay_injective (c : CallTokens) (token : String) (full name : List Char) (z₁ z₂ : Int) (t : List Char)
    (h₁ : amountDisplay c token full name z₁ = some t) (h₂ : amountDisplay c token full name z₂ = some t) : z₁ = z₂ :=
  stepAmount_injective (decimalsOf c token) full name z₁ z₂ t h₁ h₂

/-- The Kotlin that `decimalsOf` and what it reads come from: the file, the first line of the declaration that holds the piece (none for a
whole declaration), and the piece. -/
def decimalsPins : List (String × Option String × String) :=
  let stepCall := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepCall.kt"
  let registry := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/Registry.kt"
  [(stepCall, none,
     "    private fun decimalsOf(token: String): Int? = if (token == NATIVE_COIN) {\n" ++
     "        network.nativeDecimals\n" ++
     "    } else {\n" ++
     "        registry.token(chainId, token)?.decimals\n" ++
     "    }\n"),
   (stepCall, none, "internal const val NATIVE_COIN = \"" ++ nativeCoin ++ "\"\n"),
   (stepCall, some "internal class StepCall private constructor(", "    val registry: Registry,\n    val network: NetworkEntry,\n"),
   (stepCall, some "internal class StepCall private constructor(", "    val chainId: Long get() = network.chainId\n"),
   (registry, none, "class Registry constructor(\n"),
   (registry, some "class Registry constructor(",
     "    private val tokensByKey: Map<Pair<Long, String>, TokenEntry> =\n" ++
     "        tokenList.associateBy { it.chainId to it.contract }\n"),
   (registry, none,
     "    fun token(chainId: Long, contract: String): TokenEntry? =\n" ++
     "        tokensByKey[chainId to contract.lowercase()]\n"),
   ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/NetworkEntry.kt", some "data class NetworkEntry(",
     "    val chainId: Long,\n"),
   ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/NetworkEntry.kt", some "data class NetworkEntry(",
     "    val nativeDecimals: Int = 18,\n"),
   ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/TokenEntry.kt", some "data class TokenEntry(",
     "    val decimals: Int,\n")]

/- Fails unless each piece above occurs exactly once as code in its file, inside the declaration it names (`pinCheck`), unless
`Registry.kt` names `tokensByKey` exactly three times as code (its declaration, the size check of `init`, and `token`), and unless
`Registry.kt`, `NetworkEntry.kt` and `TokenEntry.kt` declare no `var`. -/
#eval show IO Unit from do
  for (file, within, snippet) in decimalsPins do
    match pinCheck file within snippet (← IO.FS.readFile file) with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/Amounts.lean proves."
  let dir := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/"
  let words (file : String) : IO (List String) := do
    let t := pinScan (← IO.FS.readFile (dir ++ file))
    let cs := (List.range t.chars.size).map fun k => if t.code[k]! && (t.chars[k]!.isAlphanum || t.chars[k]! == '_') then t.chars[k]! else ' '
    pure ((String.ofList cs).splitOn " " |>.filter (· ≠ ""))
  let uses := (← words "Registry.kt").filter (· == "tokensByKey") |>.length
  unless uses == 3 do
    throw <| IO.userError s!"Registry.kt names tokensByKey {uses} times, not 3, so decimalsOf may read a changed map, which lean/Amounts.lean proves it does not."
  for file in ["Registry.kt", "NetworkEntry.kt", "TokenEntry.kt"] do
    if (← words file).contains "var" then
      throw <| IO.userError s!"{file} declares a var, so decimalsOf may read changing state, which lean/Amounts.lean proves it does not."
