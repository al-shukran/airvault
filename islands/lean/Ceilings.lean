/-!
# FS-658: the ceilings of the fee islands, at full width

`ceil_div` (`islands/src/fee.rs`, u64) and `lamports_rounded_up` (`islands/src/solana_fee.rs`, u128) round a division up from
its quotient and remainder. CBMC's divider does not finish at these widths, so the Kani harnesses of FS-658 replace each function
by its specification, some `q` with `n ≤ q · d < n + d`, and this file proves that each function returns such a `q`, without
wrapping, for every input. For `d ≥ 1` only the ceiling satisfies the specification, so the stubs admit exactly the value the
function returns, and what Kani proves with a stub holds for the function.

Each function is transcribed below in Lean's machine integers: Rust's `/`, `%` and `+` on u64 are `UInt64`'s, and on u128 they
are `BitVec 128`'s (unsigned division and remainder, addition modulo 2^128). A Rust `+` that wraps panics instead, so the proofs
also show that the sum is below 2^64 or 2^128. `u64::from(b)` and `u128::from(b)` of a `bool` are 1 for true and 0 for false.
The last command of this file reads the two Rust files and fails if they no longer contain the transcribed lines verbatim.

Check, from `islands/`: `lean lean/Ceilings.lean`. Core Lean 4 only (`scripts/ci/run-step.sh` pins the release); no Mathlib.
-/

set_option warningAsError true

/-! ## The rounding, over the naturals -/

/-- The quotient, plus one when the remainder is not zero. -/
def ceilNat (n d : Nat) : Nat := n / d + if n % d ≠ 0 then 1 else 0

/-- For `d ≥ 1` the rounding is the ceiling, `n ≤ c · d < n + d`, and it is at most `n`, so it fits wherever `n` fits. -/
theorem ceilNat_spec (n d : Nat) (hd : 0 < d) :
    n ≤ ceilNat n d * d ∧ ceilNat n d * d < n + d ∧ ceilNat n d ≤ n := by
  have he := Nat.div_add_mod n d
  have hr := Nat.mod_lt n hd
  have hq := Nat.le_mul_of_pos_right (n / d) hd
  unfold ceilNat
  generalize n / d = q at *
  generalize n % d = r at *
  rw [Nat.mul_comm] at he
  by_cases h : r = 0
  · simp [h] at *
    omega
  · simp [h, Nat.add_mul]
    omega

/-! ## `ceil_div`, u64 (`islands/src/fee.rs`) -/

/-- `ceil_div` of `islands/src/fee.rs`. -/
def ceilDiv (n d : UInt64) : UInt64 :=
  let (quotient, remainder) := (n / d, n % d)
  quotient + (if remainder ≠ 0 then 1 else 0)

/-- The sum in `ceil_div` never wraps, so the Rust `+` never panics and `ceil_div` is `ceilNat` of its inputs. -/
theorem ceil_div_never_wraps (n d : UInt64) (hd : d ≠ 0) :
    (n / d).toNat + (if n % d ≠ 0 then 1 else 0) < 2 ^ 64 ∧ (ceilDiv n d).toNat = ceilNat n.toNat d.toNat := by
  have hd' : 0 < d.toNat := by
    have : d.toNat ≠ 0 := fun h => hd (UInt64.toNat_inj.mp (by simpa using h))
    omega
  have hle := (ceilNat_spec n.toNat d.toNat hd').2.2
  have hn := n.toNat_lt
  have hmod : (n % d ≠ 0) ↔ (n.toNat % d.toNat ≠ 0) := by
    rw [← UInt64.toNat_mod]
    exact ⟨fun h h' => h (UInt64.toNat_inj.mp (by simpa using h')), fun h h' => h (by simp [h'])⟩
  have hsum : (n / d).toNat + (if n % d ≠ 0 then 1 else 0) = ceilNat n.toNat d.toNat := by
    unfold ceilNat
    rw [UInt64.toNat_div]
    by_cases h : n % d ≠ 0 <;> simp_all
  refine ⟨by omega, ?_⟩
  have hb : (n / d).toNat + (if n % d ≠ 0 then 1 else 0) < 2 ^ 64 := by omega
  show (n / d + (if n % d ≠ 0 then 1 else 0)).toNat = _
  rw [UInt64.toNat_add, ← hsum]
  by_cases h : n % d ≠ 0
  · rw [ite_eq_left h, ite_eq_left h] at *
    exact Nat.mod_eq_of_lt hb
  · rw [ite_eq_right h, ite_eq_right h] at *
    exact Nat.mod_eq_of_lt hb

/-- POST-5 and POST-6 rest on this: for every `n` and every `d ≥ 1`, `ceil_div n d` is `⌈n / d⌉`, the one `q` with
`n ≤ q · d < n + d`. That is `is_ceiling` of `ceil_div_spec`, the Kani stub of `fee.rs`. -/
theorem ceil_div_is_the_ceiling (n d : UInt64) (hd : d ≠ 0) :
    n.toNat ≤ (ceilDiv n d).toNat * d.toNat ∧ (ceilDiv n d).toNat * d.toNat < n.toNat + d.toNat := by
  have hd' : 0 < d.toNat := by
    have : d.toNat ≠ 0 := fun h => hd (UInt64.toNat_inj.mp (by simpa using h))
    omega
  rw [(ceil_div_never_wraps n d hd).2]
  exact ⟨(ceilNat_spec _ _ hd').1, (ceilNat_spec _ _ hd').2.1⟩

/-! ## `lamports_rounded_up`, u128 (`islands/src/solana_fee.rs`) -/

/-- `MICRO_LAMPORTS_PER_LAMPORT` of `islands/src/solana_fee.rs`. -/
def microLamportsPerLamport : BitVec 128 := 1000000#128

/-- `lamports_rounded_up` of `islands/src/solana_fee.rs`. -/
def lamportsRoundedUp (microLamports : BitVec 128) : BitVec 128 :=
  let (quotient, remainder) := (microLamports / microLamportsPerLamport, microLamports % microLamportsPerLamport)
  quotient + (if remainder ≠ 0 then 1#128 else 0#128)

/-- The sum in `lamports_rounded_up` never wraps, so the Rust `+` never panics and the function is `ceilNat x 10⁶`. -/
theorem lamports_rounded_up_never_wraps (x : BitVec 128) :
    (x / microLamportsPerLamport).toNat + (if x % microLamportsPerLamport ≠ 0 then 1 else 0) < 2 ^ 128 ∧
      (lamportsRoundedUp x).toNat = ceilNat x.toNat 1000000 := by
  have hm : microLamportsPerLamport.toNat = 1000000 := by decide
  have hle := (ceilNat_spec x.toNat 1000000 (by decide)).2.2
  have hx := x.isLt
  have hmod : (x % microLamportsPerLamport ≠ 0) ↔ (x.toNat % 1000000 ≠ 0) := by
    rw [← hm, ← BitVec.toNat_umod]
    exact ⟨fun h h' => h (BitVec.eq_of_toNat_eq (by simpa using h')), fun h h' => h (by simp [h'])⟩
  have hsum : (x / microLamportsPerLamport).toNat + (if x % microLamportsPerLamport ≠ 0 then 1 else 0) =
      ceilNat x.toNat 1000000 := by
    unfold ceilNat
    rw [BitVec.toNat_udiv, hm]
    by_cases h : x % microLamportsPerLamport ≠ 0 <;> simp_all
  refine ⟨by omega, ?_⟩
  have hb : (x / microLamportsPerLamport).toNat + (if x % microLamportsPerLamport ≠ 0 then 1 else 0) < 2 ^ 128 := by omega
  show (x / microLamportsPerLamport + (if x % microLamportsPerLamport ≠ 0 then 1#128 else 0#128)).toNat = _
  rw [BitVec.toNat_add, ← hsum]
  by_cases h : x % microLamportsPerLamport ≠ 0
  · rw [ite_eq_left h, ite_eq_left h] at *
    exact Nat.mod_eq_of_lt hb
  · rw [ite_eq_right h, ite_eq_right h] at *
    exact Nat.mod_eq_of_lt hb

/-- SOL-POST-2 rests on this: for every u128 `x`, `lamports_rounded_up x` is `⌈x / 10⁶⌉`, the one `q` with
`x ≤ q · 10⁶ < x + 10⁶`. That is the assumption of `lamports_rounded_up_spec`, the Kani stub of `solana_fee.rs`. For the `x`
that stub admits (`x ≤ 2^128 − 1 − 10⁶`), `q · 10⁶ < x + 10⁶ < 2^128`, so its checked product does not overflow. -/
theorem lamports_rounded_up_is_the_ceiling (x : BitVec 128) :
    x.toNat ≤ (lamportsRoundedUp x).toNat * 1000000 ∧ (lamportsRoundedUp x).toNat * 1000000 < x.toNat + 1000000 := by
  rw [(lamports_rounded_up_never_wraps x).2]
  exact ⟨(ceilNat_spec _ _ (by decide)).1, (ceilNat_spec _ _ (by decide)).2.1⟩

/-! ## The Rust the definitions above transcribe -/

/-- Each file, and the lines of it that a definition above transcribes. -/
def transcribed : List (String × String) := [
  ("src/fee.rs", "fn ceil_div(n: u64, d: u64) -> u64 {
    let (quotient, remainder) = (n / d, n % d);
    quotient + u64::from(remainder != 0)
}
"),
  ("src/solana_fee.rs", "const MICRO_LAMPORTS_PER_LAMPORT: u128 = 1_000_000;
"),
  ("src/solana_fee.rs", "fn lamports_rounded_up(micro_lamports: u128) -> u128 {
    let (quotient, remainder) = (micro_lamports / MICRO_LAMPORTS_PER_LAMPORT, micro_lamports % MICRO_LAMPORTS_PER_LAMPORT);
    quotient + u128::from(remainder != 0)
}
")]

/- Fails the check when a Rust file no longer contains, verbatim, the lines proved above: a change to either function must
change its transcription here, and then its proof must still go through. -/
#eval show IO Unit from do
  for (file, rust) in transcribed do
    let source ← IO.FS.readFile file
    unless (source.splitOn rust).length > 1 do
      throw <| IO.userError s!"{file} no longer contains these lines, which lean/Ceilings.lean proves:\n{rust}"
