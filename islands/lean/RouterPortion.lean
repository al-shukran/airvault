/-!
# FS-660: what a portion pays, at full width (#2459)

`portion_of` (`islands/src/router.rs`) is what the router ledger's PAY_PORTION takes out of a known amount: what the Universal
Router's PAY_PORTION and PAY_PORTION_FULL_PRECISION pay, `balance * portion / whole` rounded down, with the portion as parts of
`PORTION_WHOLE` = 10^18. The known amount is five 64-bit limbs, the least significant first, and the parts are at most 10^18 (`change`
refuses more as malformed). The function multiplies limb by limb with a u128 carry, then divides from the top limb with a u128
remainder. CBMC's multiplier and divider do not finish at this width, so the Kani harnesses of `router.rs` replace it by
`portion_of_as_proved`, which answers any amount up to the known amount, the same one when asked again about the same amount and
parts. This file proves that `portion_of` returns exactly `known * part / 10^18`, which is at most `known`, and that no u128 step
wraps, for every known amount and every `part` up to 10^18. So the stand-in admits the value the function returns, and what Kani proves
with it holds for the function.

It also proves what the ledger's rule for a known amount with a part that may stay rests on: what a portion leaves of a balance
`b`, `b - b * part / 10^18`, never shrinks as `b` grows, so a portion of a balance of at least `k` leaves at least
`k - k * part / 10^18`. And what its rule for an amount that is not known rests on (#2571): the whole pays all of any balance, and a
portion below the whole leaves some of any positive balance.

The function is transcribed below over the naturals, each machine step as Rust runs it: a u128 `*`, `+` or `<< 64` is taken modulo
2^128 (it wraps; with overflow checks on, Rust panics instead, and the proofs show that no step wraps), `as u64` modulo 2^64, and
`>> 64`, `/` and `%` are exact. Each loop is a recursion over the limbs: the product loop from the least significant limb, as
`0..5` runs, and the division loop from the most significant, as `(0..5).rev()` runs, which the recursion reaches first.
The last command of this file reads `src/router.rs` and fails unless it holds the transcribed lines exactly once outside comments, in
place (`pinCheck`).

Check, from `islands/`: `lean lean/RouterPortion.lean`. Core Lean 4 only (`scripts/ci/run-step.sh` pins the release); no Mathlib.
-/

set_option warningAsError true

/-- `PORTION_WHOLE` of `islands/src/router.rs`: 10^18 parts are all the router holds. -/
def portionWhole : Nat := 1000000000000000000

/-- The value of limbs of 64 bits, the least significant first, as an `Amount` holds them. -/
def val : List Nat → Nat
  | [] => 0
  | x :: xs => x + 2 ^ 64 * val xs

/-- The product loop of `portion_of`: each limb times `part`, plus the carry, is the u128 `wide`, whose low 64 bits are the
product limb and whose high 64 bits are the next carry. The product limbs, the least significant first, and the last carry. -/
def mulLoop (part : Nat) : List Nat → Nat → List Nat × Nat
  | [], carry => ([], carry)
  | k :: ks, carry =>
    let wide := (k * part % 2 ^ 128 + carry) % 2 ^ 128
    let next := mulLoop part ks (wide / 2 ^ 64)
    (wide % 2 ^ 64 :: next.1, next.2)

/-- The division loop of `portion_of`: the higher limbs first, then this one, whose u128 `wide` is the remainder so far shifted up
64 bits, plus the limb. The quotient limbs, the least significant first, and the last remainder. -/
def divLoop : List Nat → Nat → List Nat × Nat
  | [], remainder => ([], remainder)
  | x :: xs, remainder =>
    let high := divLoop xs remainder
    let wide := (high.2 * 2 ^ 64 % 2 ^ 128 + x) % 2 ^ 128
    (wide / portionWhole % 2 ^ 64 :: high.1, wide % portionWhole)

/-- `portion_of` of `islands/src/router.rs`: the division loop over the product limbs, starting from the product's last carry. -/
def portionOf (known : List Nat) (part : Nat) : List Nat :=
  (divLoop (mulLoop part known 0).1 (mulLoop part known 0).2).1

/-- One more limb shifts by 2^64 more. -/
theorem pow_step (n t : Nat) : 2 ^ (64 * (n + 1)) * t = 2 ^ 64 * (2 ^ (64 * n) * t) := by
  rw [Nat.mul_succ, Nat.pow_add, Nat.mul_comm (2 ^ (64 * n)) (2 ^ 64), Nat.mul_assoc]

/-- The product loop is exact: the limbs and the last carry are the product plus the first carry, each limb and the carry fit in
64 bits, and no u128 step wraps (`k * part + carry < 2^128` for limbs and a carry below 2^64). -/
theorem mulLoop_spec (part : Nat) (hp : part < 2 ^ 64) : ∀ (ks : List Nat) (carry : Nat), (∀ k ∈ ks, k < 2 ^ 64) →
    carry < 2 ^ 64 →
    val (mulLoop part ks carry).1 + 2 ^ (64 * ks.length) * (mulLoop part ks carry).2 = val ks * part + carry ∧
    (mulLoop part ks carry).2 < 2 ^ 64 ∧ (mulLoop part ks carry).1.length = ks.length ∧
    ∀ p ∈ (mulLoop part ks carry).1, p < 2 ^ 64
  | [], carry, _, hc => by simp [mulLoop, val]; exact hc
  | k :: ks, carry, hk, hc => by
    have hk0 : k < 2 ^ 64 := hk k (List.mem_cons_self ..)
    have hks : ∀ k ∈ ks, k < 2 ^ 64 := fun k h => hk k (List.mem_cons_of_mem _ h)
    have hkp : k * part ≤ (2 ^ 64 - 1) * (2 ^ 64 - 1) := Nat.mul_le_mul (by omega) (by omega)
    have hw1 : k * part % 2 ^ 128 = k * part := Nat.mod_eq_of_lt (by omega)
    have hw2 : (k * part + carry) % 2 ^ 128 = k * part + carry := Nat.mod_eq_of_lt (by omega)
    obtain ⟨ih1, ih2, ih3, ih4⟩ := mulLoop_spec part hp ks ((k * part + carry) / 2 ^ 64) hks (by omega)
    simp only [mulLoop, hw1, hw2, val, List.length_cons, pow_step, Nat.add_mul, Nat.mul_assoc]
    generalize mulLoop part ks ((k * part + carry) / 2 ^ 64) = next at *
    refine ⟨?_, ih2, by simp [ih3], ?_⟩
    · generalize k * part = kp at *
      generalize val ks * part = a at *
      generalize 2 ^ (64 * ks.length) * next.2 = t at *
      omega
    · intro p hp'
      rcases List.mem_cons.1 hp' with h | h
      · omega
      · exact ih4 p h

theorem pow_step' (n r : Nat) : r * 2 ^ (64 * (n + 1)) = 2 ^ 64 * (r * 2 ^ (64 * n)) := by
  rw [Nat.mul_comm r, pow_step, Nat.mul_comm r]

/-- The division loop is exact: for a remainder below 10^18, the quotient limbs times 10^18 plus the last remainder are the first
remainder shifted above the limbs plus the limbs, the last remainder is below 10^18, each quotient fits in 64 bits (so `as u64` cuts
nothing), and no u128 step wraps (the remainder shifted up is below 10^18 · 2^64). -/
theorem divLoop_spec : ∀ (xs : List Nat) (r : Nat), r < portionWhole → (∀ x ∈ xs, x < 2 ^ 64) →
    val (divLoop xs r).1 * portionWhole + (divLoop xs r).2 = r * 2 ^ (64 * xs.length) + val xs ∧
    (divLoop xs r).2 < portionWhole ∧ (divLoop xs r).1.length = xs.length ∧ ∀ q ∈ (divLoop xs r).1, q < 2 ^ 64
  | [], r, hr, _ => by simp [divLoop, val]; exact hr
  | x :: xs, r, hr, hx => by
    have hx0 : x < 2 ^ 64 := hx x (List.mem_cons_self ..)
    have hxs : ∀ x ∈ xs, x < 2 ^ 64 := fun x h => hx x (List.mem_cons_of_mem _ h)
    obtain ⟨ih1, ih2, ih3, ih4⟩ := divLoop_spec xs r hr hxs
    simp only [divLoop, val, List.length_cons, pow_step', Nat.add_mul, Nat.mul_assoc]
    generalize divLoop xs r = high at *
    have hw : high.2 * 2 ^ 64 % 2 ^ 128 = high.2 * 2 ^ 64 := Nat.mod_eq_of_lt (by unfold portionWhole at ih2; omega)
    have hw2 : (high.2 * 2 ^ 64 + x) % 2 ^ 128 = high.2 * 2 ^ 64 + x := Nat.mod_eq_of_lt (by unfold portionWhole at ih2; omega)
    rw [hw, hw2]
    have hq : (high.2 * 2 ^ 64 + x) / portionWhole < 2 ^ 64 := by unfold portionWhole at *; omega
    rw [Nat.mod_eq_of_lt hq]
    refine ⟨?_, by unfold portionWhole; omega, by simp [ih3], ?_⟩
    · generalize val high.1 * portionWhole = vw at *
      generalize r * 2 ^ (64 * xs.length) = rr at *
      unfold portionWhole at *
      omega
    · intro q hq'
      rcases List.mem_cons.1 hq' with h | h
      · omega
      · exact ih4 q h

/-- Limbs of 64 bits are below 2^(64 · their number). -/
theorem val_lt : ∀ (xs : List Nat), (∀ x ∈ xs, x < 2 ^ 64) → val xs < 2 ^ (64 * xs.length)
  | [], _ => by simp [val]
  | x :: xs, hx => by
    have hx0 : x < 2 ^ 64 := hx x (List.mem_cons_self ..)
    have ih := val_lt xs fun x h => hx x (List.mem_cons_of_mem _ h)
    simp only [val, List.length_cons]
    rw [Nat.mul_succ, Nat.pow_add]
    generalize 2 ^ (64 * xs.length) = b at *
    have : 2 ^ 64 * val xs + 2 ^ 64 ≤ b * 2 ^ 64 := by
      rw [Nat.mul_comm b]; exact Nat.mul_le_mul_left _ ih
    omega

set_option exponentiation.threshold 512 in
/-- POST-5 of FS-660 rests on this (#2459): for every known amount of five 64-bit limbs and every `part` up to `PORTION_WHOLE`,
`portion_of` is `known * part / 10^18` rounded down, five limbs of 64 bits, and no u128 step wraps. -/
theorem portion_of_is_exact (known : List Nat) (part : Nat) (hlen : known.length = 5) (hk : ∀ k ∈ known, k < 2 ^ 64)
    (hp : part ≤ portionWhole) :
    val (portionOf known part) = val known * part / portionWhole ∧ (portionOf known part).length = 5 ∧
      ∀ q ∈ portionOf known part, q < 2 ^ 64 := by
  have hp' : part < 2 ^ 64 := by unfold portionWhole at hp; omega
  obtain ⟨m1, m2, m3, m4⟩ := mulLoop_spec part hp' known 0 hk (by omega)
  have hv := val_lt known hk
  rw [hlen] at m1 m3 hv
  have hle : val known * part ≤ val known * portionWhole := Nat.mul_le_mul_left _ hp
  unfold portionOf
  generalize mulLoop part known 0 = product at *
  have htop : product.2 < portionWhole := by
    have : val known * portionWhole < 2 ^ (64 * 5) * portionWhole := Nat.mul_lt_mul_of_pos_right hv (by unfold portionWhole; omega)
    generalize val known * part = x at *
    generalize val known * portionWhole = y at *
    unfold portionWhole at *
    omega
  obtain ⟨d1, d2, d3, d4⟩ := divLoop_spec product.1 product.2 htop m4
  rw [m3] at d1 d3
  refine ⟨?_, by rw [d3], d4⟩
  generalize divLoop product.1 product.2 = q at *
  generalize val known * part = x at *
  generalize val q.1 = v at *
  generalize val product.1 = vp at *
  unfold portionWhole at *
  omega

/-- So what it pays is at most the known amount. -/
theorem portion_of_pays_at_most_the_known_amount (known : List Nat) (part : Nat) (hp : part ≤ portionWhole) :
    val known * part / portionWhole ≤ val known :=
  Nat.div_le_of_le_mul (by rw [Nat.mul_comm portionWhole]; exact Nat.mul_le_mul_left _ hp)

/-- The `AtLeast` rule of PAY_PORTION is sound: what a portion leaves of a balance `b` of at least `k` is at least what it leaves of
`k`, so a known amount with a part that may stay keeps at least `k - k * part / 10^18` (#2459). -/
theorem a_portion_leaves_no_less_of_more (k b part : Nat) (hkb : k ≤ b) (hp : part ≤ portionWhole) :
    k - k * part / portionWhole ≤ b - b * part / portionWhole := by
  have hsplit : b * part = k * part + (b - k) * part := by
    rw [← Nat.add_mul, Nat.add_sub_cancel' hkb]
  have hy : (b - k) * part ≤ (b - k) * portionWhole := Nat.mul_le_mul_left _ hp
  have hk : k * part ≤ k * portionWhole := Nat.mul_le_mul_left _ hp
  rw [hsplit]
  generalize k * part = x at *
  generalize (b - k) * part = y at *
  generalize hd : b - k = d at *
  unfold portionWhole at *
  omega

/-- The whole pays all of any balance, so PAY_PORTION of the whole leaves none of an amount that is not known (#2571). -/
theorem the_whole_portion_pays_all (b : Nat) : b * portionWhole / portionWhole = b :=
  Nat.mul_div_cancel b (by unfold portionWhole; omega)

/-- A portion below the whole leaves some of any positive balance, so PAY_PORTION below the whole leaves an amount that is not known
positive (#2571). -/
theorem a_portion_below_the_whole_leaves_some (b part : Nat) (hb : 0 < b) (hp : part < portionWhole) :
    b * part / portionWhole < b := by
  rw [Nat.div_lt_iff_lt_mul (by unfold portionWhole; omega)]
  exact Nat.mul_lt_mul_of_pos_left hp hb

/-! ## The Rust the definitions above transcribe -/

/-- `n` in decimal with `_` between each group of three digits, as `PORTION_WHOLE` is written. -/
def underscored (n : Nat) : String :=
  let digits := (Nat.toDigits 10 n).reverse
  String.ofList ((List.range digits.length).foldr (fun i acc => (if i > 0 && i % 3 == 0 then ['_'] else []) ++ [digits[i]!] ++ acc) []).reverse

/-- The lines of `src/router.rs` that the definitions above transcribe, the constant rendered from `portionWhole`. -/
def transcribed : List String := [
  s!"pub const PORTION_WHOLE: u64 = {underscored portionWhole};\n",
  "fn portion_of(known: Amount, part: u64) -> Amount {
    let mut product = [0u64; 5];
    let mut carry = 0u128;
    for index in 0..5 {
        let wide = u128::from(known.0[index]) * u128::from(part) + carry;
        product[index] = wide as u64;
        carry = wide >> 64;
    }
    let mut paid = [0u64; 5];
    let mut remainder = carry;
    for index in (0..5).rev() {
        let wide = (remainder << 64) + u128::from(product[index]);
        paid[index] = (wide / u128::from(PORTION_WHOLE)) as u64;
        remainder = wide % u128::from(PORTION_WHOLE);
    }
    Amount(paid)
}
"]

#guard underscored portionWhole == "1_000_000_000_000_000_000"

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

/- Fails the check unless each piece transcribed above occurs exactly once outside comments in `src/router.rs`, as whole declarations
(`pinCheck`, #2328): a change to any of it must change its transcription here, and then its proofs must still go through. -/
#eval show IO Unit from do
  for text in transcribed do
    match pinCheck "src/router.rs" none text (← IO.FS.readFile "src/router.rs") with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/RouterPortion.lean proves."

#print axioms portion_of_is_exact
#print axioms portion_of_pays_at_most_the_known_amount
#print axioms a_portion_leaves_no_less_of_more
#print axioms the_whole_portion_pays_all
#print axioms a_portion_below_the_whole_leaves_some
