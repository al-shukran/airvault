/-!
# FS-658: the ceilings of the fee islands, at full width

`ceil_div` (`islands/src/fee.rs`, u64) and `lamports_rounded_up` (`islands/src/solana_fee.rs`, u128) round a division up from
its quotient and remainder. CBMC's divider does not finish at these widths, so the Kani harnesses of FS-658 replace each function
by its specification, some `q` with `n ≤ q · d < n + d`, and this file proves that each function returns such a `q`, without
wrapping, for every input. It also transcribes each Kani specification and proves that it admits exactly the value the function
returns (#2259), so what Kani proves with a stub holds for the function, and it ties the money domain of the harnesses to the
shipped `MAX_MONEY` and `MAX_VSIZE` (#2260).

Each function is transcribed below in Lean's machine integers: Rust's `/`, `%` and `+` on u64 are `UInt64`'s, and on u128 they
are `BitVec 128`'s (unsigned division and remainder, addition modulo 2^128). A Rust `+` that wraps panics instead, so the proofs
also show that the sum is below 2^64 or 2^128. `u64::from(b)` and `u128::from(b)` of a `bool` are 1 for true and 0 for false.
The last command of this file reads the two Rust files and `BtcSigner.kt` and fails if they no longer contain the transcribed lines
exactly once outside comments, in place (`pinCheck`): the two functions, their specifications, the stubbed harnesses' heads, the
callers and the constants.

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

/-! ## The Kani specifications the harnesses stub with (#2259)

`ceil_div_spec` (`fee.rs`) returns some `q` with `is_ceiling(q, n, d)`, and `lamports_rounded_up_spec` (`solana_fee.rs`) some `q` whose
checked product `q · 10⁶` is `p` with `x ≤ p < x + 10⁶`. Each is transcribed below, and proved to admit exactly the value that the real
function returns, so a harness that stubs the function with its specification checks exactly the runs of the real function. -/

/-- `is_ceiling` of `fee.rs`: `u128::from(q) * u128::from(d)`, and the two comparisons, in `BitVec 128`. -/
def isCeiling (q n d : UInt64) : Bool :=
  let (product, n, d) := (BitVec.ofNat 128 q.toNat * BitVec.ofNat 128 d.toNat, BitVec.ofNat 128 n.toNat, BitVec.ofNat 128 d.toNat)
  decide (n ≤ product) && decide (product < n + d)

/-- Two values that both meet `n ≤ q · d < n + d` are equal. -/
theorem ceiling_unique (n d q c : Nat) (hq1 : n ≤ q * d) (hq2 : q * d < n + d) (hc1 : n ≤ c * d) (hc2 : c * d < n + d) :
    q = c := by
  rcases Nat.lt_trichotomy q c with h | h | h
  · have := Nat.mul_le_mul_right d (Nat.succ_le_of_lt h)
    rw [Nat.succ_mul] at this
    omega
  · exact h
  · have := Nat.mul_le_mul_right d (Nat.succ_le_of_lt h)
    rw [Nat.succ_mul] at this
    omega

/-- The stub of `ceil_div` admits exactly `ceil_div n d`: for `d ≥ 1`, `is_ceiling(q, n, d)` holds exactly when `q` is `ceil_div n d`. -/
theorem ceil_div_spec_admits_exactly_ceil_div (n d q : UInt64) (hd : d ≠ 0) : isCeiling q n d = true ↔ q = ceilDiv n d := by
  have hq := q.toNat_lt
  have hn := n.toNat_lt
  have hdl := d.toNat_lt
  have hprod : q.toNat * d.toNat < 2 ^ 128 := by
    have := Nat.mul_lt_mul'' hq hdl
    omega
  have hmul : (BitVec.ofNat 128 q.toNat * BitVec.ofNat 128 d.toNat).toNat = q.toNat * d.toNat := by
    have hq' : q.toNat % 2 ^ 128 = q.toNat := Nat.mod_eq_of_lt (by omega)
    have hd' : d.toNat % 2 ^ 128 = d.toNat := Nat.mod_eq_of_lt (by omega)
    rw [BitVec.toNat_mul, BitVec.toNat_ofNat, BitVec.toNat_ofNat, hq', hd']
    exact Nat.mod_eq_of_lt hprod
  have hadd : (BitVec.ofNat 128 n.toNat + BitVec.ofNat 128 d.toNat).toNat = n.toNat + d.toNat := by
    have hn' : n.toNat % 2 ^ 128 = n.toNat := Nat.mod_eq_of_lt (by omega)
    have hd' : d.toNat % 2 ^ 128 = d.toNat := Nat.mod_eq_of_lt (by omega)
    rw [BitVec.toNat_add, BitVec.toNat_ofNat, BitVec.toNat_ofNat, hn', hd']
    exact Nat.mod_eq_of_lt (by omega)
  have hnn : (BitVec.ofNat 128 n.toNat).toNat = n.toNat := by rw [BitVec.toNat_ofNat]; exact Nat.mod_eq_of_lt (by omega)
  have hc := ceil_div_is_the_ceiling n d hd
  simp only [isCeiling, Bool.and_eq_true, decide_eq_true_eq, BitVec.le_def, BitVec.lt_def, hmul, hadd, hnn]
  constructor
  · rintro ⟨h1, h2⟩
    exact UInt64.toNat_inj.mp (ceiling_unique _ _ _ _ h1 h2 hc.1 hc.2)
  · rintro rfl
    exact hc

/-- The check of `lamports_rounded_up_spec`: the product `q · 10⁶` does not overflow u128 (`checked_mul`), and `x ≤ q · 10⁶ < x + 10⁶`. -/
def lamportsSpecAdmits (x q : BitVec 128) : Bool :=
  decide (q.toNat * microLamportsPerLamport.toNat < 2 ^ 128) &&
    decide (x.toNat ≤ q.toNat * microLamportsPerLamport.toNat) &&
    decide ((q * microLamportsPerLamport).toNat < (x + microLamportsPerLamport).toNat)

/-- The stub of `lamports_rounded_up` admits exactly `lamports_rounded_up x`, for every `x` its assertion lets through. -/
theorem lamports_spec_admits_exactly_lamports_rounded_up (x q : BitVec 128) (hx : x.toNat ≤ 2 ^ 128 - 1 - 1000000) :
    lamportsSpecAdmits x q = true ↔ q = lamportsRoundedUp x := by
  have hm : microLamportsPerLamport.toNat = 1000000 := by decide
  have hc := lamports_rounded_up_is_the_ceiling x
  have hadd : (x + microLamportsPerLamport).toNat = x.toNat + 1000000 := by
    rw [BitVec.toNat_add, hm]; exact Nat.mod_eq_of_lt (by omega)
  simp only [lamportsSpecAdmits, Bool.and_eq_true, decide_eq_true_eq, hadd, hm]
  constructor
  · rintro ⟨⟨h0, h1⟩, h2⟩
    rw [BitVec.toNat_mul, hm, Nat.mod_eq_of_lt h0] at h2
    exact BitVec.eq_of_toNat_eq (ceiling_unique _ _ _ _ h1 h2 hc.1 hc.2)
  · rintro rfl
    have hlt : (lamportsRoundedUp x).toNat * 1000000 < 2 ^ 128 := by omega
    refine ⟨⟨hlt, hc.1⟩, ?_⟩
    rw [BitVec.toNat_mul, hm, Nat.mod_eq_of_lt hlt]
    exact hc.2

/-! ## The money domain (#2260): the limits of the proofs are the FS-658 ones -/

/-- `MAX_MONEY` of FS-658: 21,000,000 BTC of 10⁸ satoshis. -/
def maxMoney : Nat := 21000000 * 100000000

/-- `MAX_VSIZE` of FS-658: the block limit of 4,000,000 weight units, at four weight units per vbyte. -/
def maxVsize : Nat := 4000000 / 4

/-- A number as Rust and Kotlin write these literals: groups of three digits joined by `_`. -/
def underscored (n : Nat) : String :=
  let ds := (Nat.toDigits 10 n).reverse
  let rec go : List Char → List Char
    | a :: b :: c :: d :: rest => a :: b :: c :: '_' :: go (d :: rest)
    | rest => rest
  String.ofList (go ds).reverse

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
"),
  ("src/fee.rs", s!"pub const MAX_MONEY: i64 = {underscored maxMoney};
"),
  ("src/fee.rs", s!"pub const MAX_VSIZE: i64 = {underscored maxVsize};
"),
  ("../chains/bitcoin/signer/src/main/kotlin/app/lensly/core/btc/BtcSigner.kt", s!"private const val MAX_MONEY = {underscored maxMoney}L
"),
  ("src/fee.rs", "pub fn fee_rate_tenths(fee: i64, vsize: i64) -> i64 {
    if in_rate_domain(fee, vsize) {
        ceil_div(10 * (fee as u64), vsize as u64) as i64
    } else {
        i64::MAX
    }
}
"),
  ("src/fee.rs", "pub fn fee_share_tenths(fee: i64, paid: i64) -> i64 {
    if in_share_domain(fee, paid) {
        ceil_div(1000 * (fee as u64), paid as u64) as i64
    } else {
        i64::MAX
    }
}
"),
  ("src/fee.rs", "fn in_rate_domain(fee: i64, vsize: i64) -> bool {
    (0..=MAX_MONEY).contains(&fee) && (1..=MAX_VSIZE).contains(&vsize)
}
"),
  ("src/fee.rs", "fn in_share_domain(fee: i64, paid: i64) -> bool {
    (0..=MAX_MONEY).contains(&fee) && (1..=MAX_MONEY).contains(&paid)
}
"),
  ("src/fee.rs", "    fn is_ceiling(q: u64, n: u64, d: u64) -> bool {
        let (product, n, d) = (u128::from(q) * u128::from(d), u128::from(n), u128::from(d));
        n <= product && product < n + d
    }
"),
  ("src/fee.rs", "    fn ceil_div_spec(n: u64, d: u64) -> u64 {
        assert!(d >= 1);
        let q: u64 = kani::any();
        kani::assume(is_ceiling(q, n, d));
        q
    }
"),
  ("src/fee.rs", "    #[kani::stub(ceil_div, ceil_div_spec)]
    fn shown_rate_is_the_exact_ceiling() {
"),
  ("src/fee.rs", "    #[kani::stub(ceil_div, ceil_div_spec)]
    fn shown_share_is_the_exact_ceiling() {
"),
  ("src/solana_fee.rs", "    fn lamports_rounded_up_spec(micro_lamports: u128) -> u128 {
        assert!(micro_lamports <= u128::MAX - MICRO_LAMPORTS_PER_LAMPORT);
        let q: u128 = kani::any();
        let product = q.checked_mul(MICRO_LAMPORTS_PER_LAMPORT);
        kani::assume(product.is_some_and(|p| micro_lamports <= p && p < micro_lamports + MICRO_LAMPORTS_PER_LAMPORT));
        q
    }
"),
  ("src/solana_fee.rs", "    #[kani::stub(lamports_rounded_up, lamports_rounded_up_spec)]
    fn priority_fee_is_the_capped_exact_ceiling() {
"),
  ("src/solana_fee.rs", "pub fn priority_fee(units: u64, micro_lamports_per_unit: u64) -> u64 {
    cap(lamports_rounded_up(micro(units, micro_lamports_per_unit)))
}
")]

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
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/Ceilings.lean proves."

