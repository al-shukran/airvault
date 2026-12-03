/-!
# FS-660 properties 2 and 3: the ledger feed and the router log plumbing

`StepLedger` (`chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepLedger.kt`) registers each decoded word and bytes value
of a call and asks the step island (`islands/src/steps.rs`) whether the steps account for them; `StepCall`'s `RouterLog`
(`StepCall.kt`) carries the router ops that `StepCall.apply` chooses to the router island (`islands/src/router.rs`); and
`FundedBatch.of` (`chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/Checked.kt`) asks the router island whether a
batch's values sum to the value it receives. The islands' rules are proved by Kani. This file proves, for every input, that the
Kotlin between them passes the islands what the call holds:

- The ledger: a value registers exactly its word and bytes values, in decode order, each with the next id (`make_spec`,
  `makeAll_spec`), and a rollback of `nested` restores the ledger it started from (`nested_rolls_back`). `StepLedger.verdict` passes
  as decoded the ids of every value in the ledger (`verdict_decoded`), as consumed exactly the ids of the values a line shows or
  whose own bytes the ledger holds values decoded from (`verdict_consumed`), and as exempt exactly the ids of the values with an
  `Exemption` or a `Default` (`verdict_exempt`).
- The values decoded from a value's own bytes: `eachByte` registers one word per byte holding exactly that byte, in order
  (`eachByte_registers_its_bytes`); `split` registers two words, the bits of the word in the mask and the rest, which share no bit
  and together are the word (`split_registers_two_parts`, `split_disjoint`, `split_union`); `arguments` registers exactly the
  values of its bytes' decode that `CheckedArguments` accepts, and nothing when it returns null
  (`arguments_registers_exactly_its_decode`, `arguments_refused_registers_nothing`); `call` registers the word of its first four
  bytes and then exactly those values, and nothing when it returns null (`call_registers_exactly_its_selector_and_decode`,
  `call_refused_registers_nothing`). Each is decoded from the value it is called on. The decoder and the check are any functions.
- The router log: `append` adds exactly one op after the ops before it (`append_inv`, from `inv_empty`), and `RouterLog.report`
  passes the island every op in order: its kind's code, its token's number, its flag and its amount as 32 big-endian bytes, with the
  native coin as number 0, and two tokens get one number exactly when they are the same token (`report_passes_every_op`).
  `spendFromRouter`, `emptyRouterOf`, `spendUnknownFromRouter` and `wrapEthInstead` append exactly one op of their kind with the
  stated amount or flag; `keepInRouter` appends exactly one KEEP of the stated amount when the router keeps the tokens (`paid` is
  ADDRESS_THIS, `paid_router_iff`) and the amount is not 0, and nothing otherwise; `mayKeepInRouter` one MAY_KEEP on the same condition
  (`mayKeepInRouter_appends_one_may_keep`), and `keepOutputInRouter` that MAY_KEEP and then the KEEP of the least its caller names
  (`keepOutputInRouter_appends_may_keep_then_keep`, #2571). `leastHeld` halves over uint256 on the report's bound, and finds the
  greatest amount the bound holds for (`halving_finds_the_greatest`, #2571).
- The `RouterOp` codes are 1 to 10, one per op (`op_codes_are_one_to_ten`, `op_codes_differ`), and the Kotlin enum and the Rust
  constants are both rendered from the one table `Op.name`/`Op.code`, so they hold the same code for each name.
- `toUint256` refuses exactly the amounts outside 0 to 2^256 - 1 (`toUint256_none_iff`) and writes every other as its 32 big-endian
  bytes (`toUint256_some`), and `toUint256Words` writes a list of amounts as their words one after another (`toUint256Words_spec`).
- The batch sum: the island's answer reaches Kotlin only as a `BatchSum` (`routerSumsTo` is private to `Islands`, COMPILED), and
  `FundedBatch.of` makes a batch whose calls name their values exactly when every value and the total are uint256 amounts and the
  island answers that their words sum to the total's word (`equal_iff_island_true`, `funded_batch_made_iff`).

Which op `StepCall.apply` appends for a router command, and the helpers it chooses them with (`takeFromRouter`, `payPortion`,
`spendOrEmpty`, `spendUpTo`, `middleTokensMayStay`, `mayHoldEth` and the v4 debt), are the command-to-effect table, TRUSTED (FS-660
Trusted Base, #2139); the Universal Router WRAP_ETH branch is part of it. This file covers what carries the chosen ops to the island.

Trusted base, not proved here: the JDK's `BigInteger` (`signum`, `bitLength`, `toByteArray`, which writes a non-negative number as its
`bitLength / 8 + 1` big-endian two's-complement bytes, `and` and `andNot` of non-negative numbers as bitwise operations, and
`BigInteger(text, 16)`), `String.format("%064x", n)` for 0 <= n < 2^256, which writes the 64 hex digits that `BigInteger(text, 16)`
reads back as n, `ByteArrayOutputStream` (`write` appends, `toByteArray` returns what was written), and `ByteArray(n)` (n zero
bytes), `copyInto`, `copyOf`, `takeLast` and `+`; Kotlin's `ArrayList`, `HashMap` and `getOrPut` (as in `Coverage.lean`),
`HashSet`, `filter`, `map`, `mapNotNullTo`, `subList(...).clear()` and `toIntArray`, which keep the elements in order; Kotlin's
`==` and `in` on a class that declares no `equals` and extends no class but `Any`, which compare object identity (the section "A
`StepValue` is equal only to itself" pins the whole class `StepValue.Value`, which declares neither `equals` nor `hashCode` and
extends nothing); that `toHex().padStart(64, '0')` of four bytes is the hex text
`BigInteger(text, 16)` reads as their big-endian number (`Hex.lean` proves `toHex` reads back to the bytes); Kotlin's evaluation of
arguments in the order they are written, and of a class's initializers in declaration order (`items` before `id`). An amount
`toUint256` refuses throws, which the model reads as no log; UnreadRollback.lean proves that such a throw leaves no half-appended op
in any log whose steps are shown (`described_steps_read_a_whole_log`). The `topLevel` flag of a value orders only the caution rows,
so the model leaves it out.

The last command of this file checks, with the shared `pinCheck` (#2328), that the Kotlin and Rust files still hold each transcribed
piece exactly once as code, inside the declaration it names; the op helpers, the `RouterOp` entries, the Rust op constants and the
router address constants are rendered from the model's own names and values.

Check, from `islands/`: `lean lean/LedgerFeed.lean`. Core Lean 4 only (`scripts/ci/run-step.sh` pins the release); no Mathlib.
-/

set_option warningAsError true

namespace LedgerFeed

/-- A decoded value: a word, a bytes value, or an array or tuple of values. -/
inductive AbiVal where
  | word (n : Nat)
  | bytes (b : List Nat)
  | items (vs : List AbiVal)

mutual
/-- The word and bytes values `v` holds, in decode order. -/
def leavesOf : AbiVal → List AbiVal
  | .word n => [.word n]
  | .bytes b => [.bytes b]
  | .items vs => leavesOfAll vs

def leavesOfAll : List AbiVal → List AbiVal
  | [] => []
  | v :: vs => leavesOf v ++ leavesOfAll vs
end

structure Leaf where
  ref : Nat
  id : Nat
  val : AbiVal
  decodedFrom : Option Nat
  exempt : Bool := false
  dflt : Bool := false

def Leaf.key (l : Leaf) : AbiVal × Option Nat := (l.val, l.decodedFrom)

structure Ledger where
  leaves : List Leaf
  next : Nat

def Ledger.Indexed (L : Ledger) : Prop := L.leaves.map Leaf.id = List.range L.leaves.length

/-- `add`. -/
def Ledger.add (L : Ledger) (ref : Nat) (v : AbiVal) (p : Option Nat) : Ledger :=
  { L with leaves := L.leaves ++ [{ ref, id := L.leaves.length, val := v, decodedFrom := p }] }

mutual
/-- The constructor of `Value`. -/
def make (L : Ledger) : AbiVal → Option Nat → Ledger
  | .word n, p => (({ L with next := L.next + 1 } : Ledger)).add L.next (.word n) p
  | .bytes b, p => (({ L with next := L.next + 1 } : Ledger)).add L.next (.bytes b) p
  | .items vs, p => makeAll { L with next := L.next + 1 } vs p

def makeAll (L : Ledger) : List AbiVal → Option Nat → Ledger
  | [], _ => L
  | v :: vs, p => makeAll (make L v p) vs p
end

/-- What `make` and `makeAll` do to the ledger. -/
def Appends (L L' : Ledger) (vs : List AbiVal) (p : Option Nat) : Prop :=
  L'.Indexed ∧ ∃ new, L'.leaves = L.leaves ++ new ∧ new.map Leaf.key = vs.map (fun v => (v, p))

theorem add_spec (L : Ledger) (h : L.Indexed) (r : Nat) (v : AbiVal) (p : Option Nat) (n : Nat) :
    Appends L ((({ L with next := n } : Ledger)).add r v p) [v] p := by
  refine ⟨?_, [_], rfl, rfl⟩
  unfold Ledger.Indexed Ledger.add at *
  simp only [List.map_append, List.length_append, List.length_cons, List.length_nil, List.range_succ, List.map_cons,
    List.map_nil] at *
  rw [h]

theorem appends_trans {L₁ L₂ L₃ : Ledger} {a b : List AbiVal} {p : Option Nat} (h₁ : Appends L₁ L₂ a p)
    (h₂ : Appends L₂ L₃ b p) : Appends L₁ L₃ (a ++ b) p := by
  obtain ⟨_, n₁, e₁, k₁⟩ := h₁
  obtain ⟨i₃, n₂, e₂, k₂⟩ := h₂
  refine ⟨i₃, n₁ ++ n₂, by rw [e₂, e₁, List.append_assoc], ?_⟩
  rw [List.map_append, k₁, k₂, List.map_append]

mutual
theorem make_spec : ∀ (v : AbiVal) (L : Ledger) (p : Option Nat), L.Indexed → Appends L (make L v p) (leavesOf v) p
  | .word n, L, p, h => by simpa [make, leavesOf] using add_spec L h L.next (.word n) p (L.next + 1)
  | .bytes b, L, p, h => by simpa [make, leavesOf] using add_spec L h L.next (.bytes b) p (L.next + 1)
  | .items vs, L, p, h => by
    have := makeAll_spec vs { L with next := L.next + 1 } p h
    simpa [make, leavesOf, Appends] using this

theorem makeAll_spec : ∀ (vs : List AbiVal) (L : Ledger) (p : Option Nat), L.Indexed →
    Appends L (makeAll L vs p) (leavesOfAll vs) p
  | [], L, p, h => ⟨h, [], by simp [makeAll], by simp [leavesOfAll]⟩
  | v :: vs, L, p, h => by
    have h₁ := make_spec v L p h
    have h₂ := makeAll_spec vs (make L v p) p h₁.1
    simpa [makeAll, leavesOfAll] using appends_trans h₁ h₂
end

/-! ## verdict -/

def readOf (leaves : List Leaf) (shown : List Nat) : List Leaf :=
  leaves.filter (fun l => shown.contains l.ref || (leaves.filterMap Leaf.decodedFrom).contains l.ref)

structure StepsArgs where
  decoded : List Nat
  consumed : List Nat
  exempt : List Nat
  lineCount : Nat
  warningCount : Nat
  described : Bool

def verdictArgs (L : Ledger) (described : Bool) (lineCount warningCount : Nat) (shown : List Nat) : StepsArgs :=
  { decoded := L.leaves.map Leaf.id,
    consumed := (readOf L.leaves shown).map Leaf.id,
    exempt := (L.leaves.filter (fun l => l.exempt || l.dflt)).map Leaf.id,
    lineCount, warningCount, described }

theorem mem_ids_filter (L : Ledger) (h : L.Indexed) (q : Leaf → Bool) (i : Nat) :
    i ∈ (L.leaves.filter q).map Leaf.id ↔ ∃ hi : i < L.leaves.length, q L.leaves[i] = true := by
  have hid : ∀ (j : Nat) (hj : j < L.leaves.length), L.leaves[j].id = j := by
    intro j hj
    have := congrArg (fun l => l[j]?) h
    simp only [List.getElem?_map, List.getElem?_range hj, List.getElem?_eq_getElem hj, Option.map_some,
      Option.some.injEq] at this
    exact this
  rw [List.mem_map]
  constructor
  · rintro ⟨l, hl, rfl⟩
    obtain ⟨hl, hq⟩ := List.mem_filter.1 hl
    obtain ⟨j, hj, rfl⟩ := List.getElem_of_mem hl
    rw [hid j hj]
    exact ⟨hj, hq⟩
  · rintro ⟨hi, hq⟩
    exact ⟨L.leaves[i], List.mem_filter.2 ⟨List.getElem_mem hi, hq⟩, hid i hi⟩

theorem verdict_decoded (L : Ledger) (h : L.Indexed) (d : Bool) (lc wc : Nat) (shown : List Nat) :
    (verdictArgs L d lc wc shown).decoded = List.range L.leaves.length := h

theorem verdict_consumed (L : Ledger) (h : L.Indexed) (d : Bool) (lc wc : Nat) (shown : List Nat) (i : Nat) :
    i ∈ (verdictArgs L d lc wc shown).consumed ↔
      ∃ hi : i < L.leaves.length, L.leaves[i].ref ∈ shown ∨ ∃ l ∈ L.leaves, l.decodedFrom = some L.leaves[i].ref := by
  simp only [verdictArgs, readOf]
  rw [mem_ids_filter L h]
  simp [List.mem_filterMap]

theorem verdict_exempt (L : Ledger) (h : L.Indexed) (d : Bool) (lc wc : Nat) (shown : List Nat) (i : Nat) :
    i ∈ (verdictArgs L d lc wc shown).exempt ↔ ∃ hi : i < L.leaves.length, L.leaves[i].exempt ∨ L.leaves[i].dflt := by
  simp only [verdictArgs]
  rw [mem_ids_filter L h]
  simp

/-! ## nested -/

def nested (L : Ledger) (describe : Ledger → Option α × Ledger) : Option α × Ledger :=
  match describe L with
  | (some r, L') => (some r, L')
  | (none, L') => (none, { L' with leaves := L'.leaves.take L.leaves.length })

theorem nested_rolls_back (L : Ledger) (describe : Ledger → Option α × Ledger) (L' : Ledger) (new : List Leaf)
    (hd : describe L = (none, L')) (ha : L'.leaves = L.leaves ++ new) : (nested L describe).2.leaves = L.leaves := by
  simp [nested, hd, ha]

/-! ## eachByte, split -/

def lowByte (u : Nat) : Nat := ((BitVec.ofNat 8 u).signExtend 32 &&& BitVec.ofNat 32 0xff).toNat

set_option maxRecDepth 8192 in
theorem lowByte_eq : ∀ u, u < 256 → lowByte u = u := by decide

def eachByte (L : Ledger) (self : Nat) (bytes : List Nat) : List AbiVal × Ledger :=
  let vs := bytes.map (fun u => AbiVal.word (lowByte u))
  (vs, makeAll L vs (some self))

theorem leavesOfAll_words (ns : List Nat) : leavesOfAll (ns.map AbiVal.word) = ns.map AbiVal.word := by
  induction ns with
  | nil => rfl
  | cons n ns ih => simp [leavesOfAll, leavesOf, ih]

theorem eachByte_registers_its_bytes (L : Ledger) (h : L.Indexed) (self : Nat) (bytes : List Nat) (hb : ∀ u ∈ bytes, u < 256) :
    Appends L (eachByte L self bytes).2 (bytes.map AbiVal.word) (some self) := by
  have e : bytes.map (fun u => AbiVal.word (lowByte u)) = bytes.map AbiVal.word :=
    List.map_congr_left (fun u hu => by rw [lowByte_eq u (hb u hu)])
  have := makeAll_spec (bytes.map (fun u => AbiVal.word (lowByte u))) L (some self) h
  rw [e, leavesOfAll_words] at this
  simpa [eachByte, e] using this

def andNot (w m : Nat) : Nat := Nat.bitwise (fun a b => a && !b) w m

theorem split_disjoint (w m : Nat) : (w &&& m) &&& andNot w m = 0 := by
  apply Nat.eq_of_testBit_eq
  intro i
  simp only [Nat.testBit_and, andNot, Nat.testBit_bitwise (f := fun a b => a && !b) rfl, Nat.zero_testBit]
  cases w.testBit i <;> cases m.testBit i <;> rfl

theorem split_union (w m : Nat) : (w &&& m) ||| andNot w m = w := by
  apply Nat.eq_of_testBit_eq
  intro i
  simp only [Nat.testBit_or, Nat.testBit_and, andNot, Nat.testBit_bitwise (f := fun a b => a && !b) rfl]
  cases w.testBit i <;> cases m.testBit i <;> rfl

def split (L : Ledger) (self w m : Nat) : (AbiVal × AbiVal) × Ledger :=
  let a := make L (.word (w &&& m)) (some self)
  ((.word (w &&& m), .word (andNot w m)), make a (.word (andNot w m)) (some self))

theorem split_registers_two_parts (L : Ledger) (h : L.Indexed) (self w m : Nat) :
    Appends L (split L self w m).2 [.word (w &&& m), .word (andNot w m)] (some self) := by
  have h₁ := make_spec (.word (w &&& m)) L (some self) h
  have h₂ := make_spec (.word (andNot w m)) _ (some self) h₁.1
  simpa [split, leavesOf] using appends_trans h₁ h₂

/-! ## arguments, call -/

def beNum (bs : List Nat) : Nat := bs.foldl (fun acc b => acc * 256 + b) 0

/-- `ByteArray(SELECTOR_BYTES) + peekBytes()`: four zero bytes, then the value's bytes. -/
def withZeroSelector (bytes : List Nat) : List Nat := List.replicate 4 0 ++ bytes

def arguments (decode : List Nat → Option (List AbiVal)) (checked : List AbiVal → List Nat → Bool)
    (L : Ledger) (self : Nat) (bytes : List Nat) : Option (List AbiVal) × Ledger :=
  match decode (withZeroSelector bytes) with
  | none => (none, L)
  | some ps => if checked ps (withZeroSelector bytes) then (some ps, makeAll L ps (some self)) else (none, L)

theorem arguments_registers_exactly_its_decode (decode : List Nat → Option (List AbiVal))
    (checked : List AbiVal → List Nat → Bool) (L L' : Ledger) (h : L.Indexed) (self : Nat) (bytes : List Nat) (ps : List AbiVal)
    (hr : arguments decode checked L self bytes = (some ps, L')) :
    decode (withZeroSelector bytes) = some ps ∧ checked ps (withZeroSelector bytes) = true ∧
      Appends L L' (leavesOfAll ps) (some self) := by
  unfold arguments at hr
  cases hd : decode (withZeroSelector bytes) with
  | none => simp [hd] at hr
  | some qs =>
    cases hc : checked qs (withZeroSelector bytes) with
    | false => simp [hd, hc] at hr
    | true =>
      simp only [hd, hc, ite_true, Prod.mk.injEq, Option.some.injEq] at hr
      obtain ⟨rfl, rfl⟩ := hr
      exact ⟨rfl, hc, makeAll_spec qs L (some self) h⟩

theorem arguments_refused_registers_nothing (decode : List Nat → Option (List AbiVal))
    (checked : List AbiVal → List Nat → Bool) (L L' : Ledger) (self : Nat) (bytes : List Nat)
    (hr : arguments decode checked L self bytes = (none, L')) : L' = L := by
  unfold arguments at hr
  cases hd : decode (withZeroSelector bytes) with
  | none => simp only [hd, Prod.mk.injEq] at hr; exact hr.2.symm
  | some qs =>
    cases hc : checked qs (withZeroSelector bytes) with
    | false => simp only [hd, hc, Bool.false_eq_true, ite_false, Prod.mk.injEq] at hr; exact hr.2.symm
    | true => simp [hd, hc] at hr

def call (decode : List Nat → Option (List AbiVal)) (checked : List AbiVal → List Nat → Bool)
    (L : Ledger) (self : Nat) (bytes : List Nat) : Option (AbiVal × List AbiVal) × Ledger :=
  if bytes.length < 4 then (none, L) else
  match decode bytes with
  | none => (none, L)
  | some ps =>
    if checked ps bytes then
      let sel := AbiVal.word (beNum (bytes.take 4))
      (some (sel, ps), makeAll (make L sel (some self)) ps (some self))
    else (none, L)

theorem call_registers_exactly_its_selector_and_decode (decode : List Nat → Option (List AbiVal))
    (checked : List AbiVal → List Nat → Bool) (L L' : Ledger) (h : L.Indexed) (self : Nat) (bytes : List Nat) (sel : AbiVal)
    (ps : List AbiVal) (hr : call decode checked L self bytes = (some (sel, ps), L')) :
    4 ≤ bytes.length ∧ sel = .word (beNum (bytes.take 4)) ∧ decode bytes = some ps ∧ checked ps bytes = true ∧
      Appends L L' (sel :: leavesOfAll ps) (some self) := by
  unfold call at hr
  by_cases hl : bytes.length < 4
  · simp [hl] at hr
  · cases hd : decode bytes with
    | none => simp [hl, hd] at hr
    | some qs =>
      cases hc : checked qs bytes with
      | false => simp [hl, hd, hc] at hr
      | true =>
        simp only [hl, hd, hc, ite_true, ite_false, Prod.mk.injEq, Option.some.injEq] at hr
        obtain ⟨⟨rfl, rfl⟩, rfl⟩ := hr
        have h₁ := make_spec (.word (beNum (bytes.take 4))) L (some self) h
        have h₂ := makeAll_spec qs _ (some self) h₁.1
        exact ⟨by omega, rfl, rfl, hc, by simpa [leavesOf] using appends_trans h₁ h₂⟩

theorem call_refused_registers_nothing (decode : List Nat → Option (List AbiVal))
    (checked : List AbiVal → List Nat → Bool) (L L' : Ledger) (self : Nat) (bytes : List Nat)
    (hr : call decode checked L self bytes = (none, L')) : L' = L := by
  unfold call at hr
  by_cases hl : bytes.length < 4
  · simp only [hl, ite_true, Prod.mk.injEq] at hr; exact hr.2.symm
  · cases hd : decode bytes with
    | none => simp only [hl, hd, ite_false, Prod.mk.injEq] at hr; exact hr.2.symm
    | some qs =>
      cases hc : checked qs bytes with
      | false => simp only [hl, hd, hc, Bool.false_eq_true, ite_false, Prod.mk.injEq] at hr; exact hr.2.symm
      | true => simp [hl, hd, hc] at hr

/-! ## toUint256 -/

/-- `n` as `k` big-endian bytes, the high bytes first: its value mod 256^k. -/
def be : Nat → Nat → List Nat
  | 0, _ => []
  | k + 1, n => be k (n / 256) ++ [n % 256]

theorem be_length (k n : Nat) : (be k n).length = k := by
  induction k generalizing n with
  | zero => rfl
  | succ k ih => simp [be, ih]

theorem be_add (k m n : Nat) : be (k + m) n = be k (n / 256 ^ m) ++ be m n := by
  induction m generalizing n with
  | zero => simp [be]
  | succ m ih =>
    rw [← Nat.add_assoc, be, ih, be, Nat.pow_succ, Nat.div_div_eq_div_mul, List.append_assoc, Nat.mul_comm 256]

theorem be_zero (k : Nat) : be k 0 = List.replicate k 0 := by
  induction k with
  | zero => rfl
  | succ k ih => simp [be, ih, List.replicate_succ']

theorem be_pad (k m n : Nat) (h : n < 256 ^ m) : be (k + m) n = List.replicate k 0 ++ be m n := by
  rw [be_add, Nat.div_eq_of_lt h, be_zero]

/-- `takeLast(k)`. -/
def takeLast (l : List α) (k : Nat) : List α := l.drop (l.length - k)

/-- `BigInteger.bitLength` of `n ≥ 0`. -/
def bitLength (n : Nat) : Nat := if n = 0 then 0 else n.log2 + 1

theorem bitLength_le_iff (n k : Nat) : bitLength n ≤ k ↔ n < 2 ^ k := by
  unfold bitLength
  split
  · next h => subst h; simp [Nat.two_pow_pos]
  · next h =>
    have := (Nat.log2_lt (k := k) h)
    omega

theorem lt_two_pow_bitLength (n : Nat) : n < 2 ^ bitLength n := (bitLength_le_iff n _).1 (Nat.le_refl _)

/-- `toByteArray` of `n ≥ 0`: its `bitLength / 8 + 1` big-endian bytes. -/
def toByteArray (n : Nat) : List Nat := be (bitLength n / 8 + 1) n

/-- `toUint256`. -/
def toUint256 (n : Int) : Option (List Nat) :=
  if n ≥ 0 ∧ bitLength n.toNat ≤ 256 then
    let bytes := takeLast (toByteArray n.toNat) 32
    some (List.replicate (32 - bytes.length) 0 ++ bytes)
  else none

theorem toUint256_none_iff (n : Int) : toUint256 n = none ↔ n < 0 ∨ n ≥ 2 ^ 256 := by
  have hb := bitLength_le_iff n.toNat 256
  unfold toUint256
  by_cases h : n ≥ 0 ∧ bitLength n.toNat ≤ 256
  · simp only [h, and_self, ite_true, reduceCtorEq, false_iff]
    omega
  · simp only [h, ite_false, true_iff]
    omega

theorem toUint256_some (n : Int) (h0 : 0 ≤ n) (h1 : n < 2 ^ 256) : toUint256 n = some (be 32 n.toNat) := by
  have hn : n.toNat < 2 ^ 256 := by omega
  have hb : bitLength n.toNat ≤ 256 := (bitLength_le_iff _ _).2 hn
  have hc : n ≥ 0 ∧ bitLength n.toNat ≤ 256 := ⟨h0, hb⟩
  simp only [toUint256, hc, and_self, ite_true, toByteArray, takeLast, be_length, Option.some.injEq]
  generalize hL : bitLength n.toNat / 8 + 1 = L
  by_cases hl : 32 ≤ L
  · have e : L = (L - 32) + 32 := by omega
    rw [e, be_add, List.drop_append_of_le_length (by simp [be_length]), Nat.add_sub_cancel]
    simp [be_length]
  · have hlt : n.toNat < 256 ^ L := by
      have h2 := lt_two_pow_bitLength n.toNat
      have h3 : 2 ^ bitLength n.toNat ≤ 2 ^ (8 * L) := Nat.pow_le_pow_right (by decide) (by omega)
      rw [Nat.pow_mul, show (2 : Nat) ^ 8 = 256 by decide] at h3
      omega
    have e : (32 : Nat) = (32 - L) + L := by omega
    rw [show L - 32 = 0 by omega, List.drop_zero, be_length, e, be_pad _ _ _ hlt, Nat.add_sub_cancel]

/-! ## The token numbers of the router log, as `Coverage.lean` proves them for the fields of a review -/

section Numbers
variable {α : Type} [DecidableEq α]

/-- The `ids` map: each token with its number, in the order `getOrPut` added them. -/
abbrev Numbers (α : Type) := List (α × Nat)

/-- `numbers[field]`: the number of `f`, if the map holds `f`. -/
def numberIn : Numbers α → α → Option Nat
  | [], _ => none
  | (k, n) :: rest, f => if k = f then some n else numberIn rest f

/-- `numbers.getOrPut(field) { numbers.size }`: the number of `f`, and the map after the call. A field the map does not hold
gets the map's size, which is put for it. -/
def getOrPut (m : Numbers α) (f : α) : Nat × Numbers α :=
  match numberIn m f with
  | some n => (n, m)
  | none => (m.length, m ++ [(f, m.length)])

/-- The number a map gives `f` (0 when it holds no number for `f`; the theorems use it only on tokens the map holds). -/
def numberOf (m : Numbers α) (f : α) : Nat := (numberIn m f).getD 0

/-! ## The map -/

theorem numberIn_append_some {m : Numbers α} {f : α} {n : Nat} (l : Numbers α) (h : numberIn m f = some n) :
    numberIn (m ++ l) f = some n := by
  induction m with
  | nil => simp [numberIn] at h
  | cons kv rest ih =>
    obtain ⟨k, v⟩ := kv
    by_cases hk : k = f
    · subst hk
      simpa [numberIn] using h
    · simp only [List.cons_append, numberIn, hk, ite_false] at h ⊢
      exact ih h

theorem numberIn_append_none {m : Numbers α} {f g : α} {v : Nat} (h : numberIn m g = none) :
    numberIn (m ++ [(f, v)]) g = if f = g then some v else none := by
  induction m with
  | nil => simp [numberIn]
  | cons kv rest ih =>
    obtain ⟨k, w⟩ := kv
    by_cases hk : k = g
    · simp [numberIn, hk] at h
    · simp only [List.cons_append, numberIn, hk, ite_false] at h ⊢
      exact ih h

theorem numberIn_none_iff {m : Numbers α} {f : α} : numberIn m f = none ↔ f ∉ m.map Prod.fst := by
  induction m with
  | nil => simp [numberIn]
  | cons kv rest ih =>
    obtain ⟨k, v⟩ := kv
    by_cases hk : k = f
    · simp [numberIn, hk]
    · have hf : f ≠ k := fun e => hk e.symm
      simp only [numberIn, hk, ite_false, List.map_cons, List.mem_cons, hf, false_or]
      exact ih

/-- What every map `getOrPut` builds satisfies: each number is below the map's size, two fields never share a number, and no
field is held twice. -/
structure WF (m : Numbers α) : Prop where
  bound : ∀ f n, numberIn m f = some n → n < m.length
  inj : ∀ f g n, numberIn m f = some n → numberIn m g = some n → f = g
  keys : (m.map Prod.fst).Nodup

theorem wf_nil : WF ([] : Numbers α) :=
  ⟨by simp [numberIn], by simp [numberIn], by simp⟩

/-- `m'` keeps the number of every field `m` holds. -/
def Keeps (m m' : Numbers α) : Prop := ∀ f n, numberIn m f = some n → numberIn m' f = some n

theorem keeps_refl (m : Numbers α) : Keeps m m := fun _ _ h => h

theorem keeps_trans {a b c : Numbers α} (hab : Keeps a b) (hbc : Keeps b c) : Keeps a c :=
  fun f n h => hbc f n (hab f n h)

theorem getOrPut_spec {m : Numbers α} (hm : WF m) (f : α) :
    WF (getOrPut m f).2 ∧ Keeps m (getOrPut m f).2 ∧ numberIn (getOrPut m f).2 f = some (getOrPut m f).1 := by
  unfold getOrPut
  split
  · next n h => exact ⟨hm, keeps_refl m, h⟩
  · next h =>
    refine ⟨⟨?_, ?_, ?_⟩, fun g n hg => numberIn_append_some _ hg, ?_⟩
    · intro g n hg
      simp only [List.length_append, List.length_cons, List.length_nil]
      cases hm' : numberIn m g with
      | some x =>
        rw [numberIn_append_some _ hm'] at hg
        have := hm.bound g x hm'
        simp only [Option.some.injEq] at hg
        omega
      | none =>
        rw [numberIn_append_none hm'] at hg
        by_cases hfg : f = g
        · simp only [hfg, ite_true, Option.some.injEq] at hg
          omega
        · simp [hfg] at hg
    · intro g₁ g₂ n h₁ h₂
      cases e₁ : numberIn m g₁ with
      | some x₁ =>
        cases e₂ : numberIn m g₂ with
        | some x₂ =>
          rw [numberIn_append_some _ e₁] at h₁
          rw [numberIn_append_some _ e₂] at h₂
          simp only [Option.some.injEq] at h₁ h₂
          exact hm.inj g₁ g₂ n (h₁ ▸ e₁) (h₂ ▸ e₂)
        | none =>
          rw [numberIn_append_some _ e₁] at h₁
          rw [numberIn_append_none e₂] at h₂
          have := hm.bound g₁ x₁ e₁
          by_cases hf : f = g₂
          · simp only [hf, ite_true, Option.some.injEq] at h₂
            simp only [Option.some.injEq] at h₁
            omega
          · simp [hf] at h₂
      | none =>
        rw [numberIn_append_none e₁] at h₁
        by_cases hf₁ : f = g₁
        · cases e₂ : numberIn m g₂ with
          | some x₂ =>
            rw [numberIn_append_some _ e₂] at h₂
            have := hm.bound g₂ x₂ e₂
            simp only [hf₁, ite_true, Option.some.injEq] at h₁
            simp only [Option.some.injEq] at h₂
            omega
          | none =>
            rw [numberIn_append_none e₂] at h₂
            by_cases hf₂ : f = g₂
            · exact hf₁.symm.trans hf₂
            · simp [hf₂] at h₂
        · simp [hf₁] at h₁
    · rw [List.map_append, List.nodup_append]
      refine ⟨hm.keys, by simp, ?_⟩
      intro a ha b hb
      simp only [List.map_cons, List.map_nil, List.mem_cons, List.not_mem_nil, or_false] at hb
      subst hb
      intro e
      subst e
      exact (numberIn_none_iff.mp h) ha
    · rw [numberIn_append_none h]
      simp

end Numbers

/-! ## RouterOp -/

inductive Op where
  | keep | keepUnknown | takeAll | spend | spendUnknown | wrapEth | spendUpTo | takeUpToAll | mayKeep | payPortion
  deriving DecidableEq

def Op.all : List Op := [.keep, .keepUnknown, .takeAll, .spend, .spendUnknown, .wrapEth, .spendUpTo, .takeUpToAll, .mayKeep, .payPortion]

def Op.name : Op → String
  | .keep => "KEEP" | .keepUnknown => "KEEP_UNKNOWN" | .takeAll => "TAKE_ALL" | .spend => "SPEND"
  | .spendUnknown => "SPEND_UNKNOWN" | .wrapEth => "WRAP_ETH" | .spendUpTo => "SPEND_UP_TO" | .takeUpToAll => "TAKE_UP_TO_ALL"
  | .mayKeep => "MAY_KEEP" | .payPortion => "PAY_PORTION"

def Op.code : Op → Nat
  | .keep => 1 | .keepUnknown => 2 | .takeAll => 3 | .spend => 4 | .spendUnknown => 5 | .wrapEth => 6 | .spendUpTo => 7
  | .takeUpToAll => 8 | .mayKeep => 9 | .payPortion => 10

theorem op_all (o : Op) : o ∈ Op.all := by cases o <;> decide

theorem op_codes_are_one_to_ten : Op.all.map Op.code = List.range' 1 10 := by decide

theorem op_codes_differ (a b : Op) (h : a.code = b.code) : a = b := by
  cases a <;> cases b <;> first | rfl | (simp [Op.code] at h)

/-! ## RouterLog -/

def NATIVE_COIN : String := "0x0000000000000000000000000000000000000000"

structure Entry where
  op : Op
  token : String
  flag : Bool
  amount : Int

def flagBit (b : Bool) : Nat := if b then 1 else 0

structure Log where
  ids : Numbers String
  kinds : List Nat
  tokens : List Nat
  flags : List Nat
  amounts : List Nat

def Log.empty : Log := { ids := [(NATIVE_COIN, 0)], kinds := [], tokens := [], flags := [], amounts := [] }

def Log.append (g : Log) (e : Entry) : Option Log :=
  let p := getOrPut g.ids e.token
  match toUint256 e.amount with
  | none => none
  | some w =>
    some { ids := p.2, kinds := g.kinds ++ [e.op.code], tokens := g.tokens ++ [p.1], flags := g.flags ++ [flagBit e.flag],
           amounts := g.amounts ++ w }

def InRange (n : Int) : Prop := 0 ≤ n ∧ n < 2 ^ 256

structure Inv (g : Log) (pre : List Entry) : Prop where
  wf : WF g.ids
  native : numberIn g.ids NATIVE_COIN = some 0
  kinds : g.kinds = pre.map (fun e => e.op.code)
  flags : g.flags = pre.map (fun e => flagBit e.flag)
  amounts : g.amounts = pre.flatMap (fun e => be 32 e.amount.toNat)
  inRange : ∀ e ∈ pre, InRange e.amount
  tokens : ∀ m', Keeps g.ids m' → g.tokens = pre.map (fun e => numberOf m' e.token) ∧ ∀ e ∈ pre, numberIn m' e.token ≠ none

theorem inv_empty : Inv Log.empty [] where
  wf := by
    refine ⟨?_, ?_, by decide⟩
    · intro f n h
      simp only [Log.empty, numberIn] at h
      split at h
      · simp only [Option.some.injEq] at h
        subst h
        decide
      · cases h
    · intro f g n hf hg
      simp only [Log.empty, numberIn] at hf hg
      split at hf <;> split at hg <;> simp_all
  native := by simp [Log.empty, numberIn]
  kinds := rfl
  flags := rfl
  amounts := rfl
  inRange := by simp
  tokens := fun _ _ => by simp [Log.empty]

theorem toUint256_inRange {n : Int} {w : List Nat} (h : toUint256 n = some w) : InRange n ∧ w = be 32 n.toNat := by
  have hr : InRange n := by
    cases hn : decide (n < 0 ∨ n ≥ 2 ^ 256) with
    | true => rw [(toUint256_none_iff n).2 (of_decide_eq_true hn)] at h; cases h
    | false =>
      have := of_decide_eq_false hn
      exact ⟨by omega, by omega⟩
  refine ⟨hr, ?_⟩
  rw [toUint256_some n hr.1 hr.2] at h
  exact (Option.some.inj h).symm

/-- `append` adds exactly one op to the log: its kind, its token's number, its flag and its amount, after every op before it. -/
theorem append_inv {g g' : Log} {pre : List Entry} {e : Entry} (h : Inv g pre) (ha : g.append e = some g') :
    Inv g' (pre ++ [e]) := by
  unfold Log.append at ha
  cases hw : toUint256 e.amount with
  | none => simp [hw] at ha
  | some w =>
    simp only [hw, Option.some.injEq] at ha
    subst ha
    have hr := (toUint256_inRange hw).1
    have hw' := (toUint256_inRange hw).2
    obtain ⟨wf', keeps, num⟩ := getOrPut_spec h.wf e.token
    refine ⟨wf', keeps _ _ h.native, by simp [h.kinds], by simp [h.flags], by simp [h.amounts, hw'], ?_, ?_⟩
    · intro x hx
      simp only [List.mem_append, List.mem_cons, List.not_mem_nil, or_false] at hx
      rcases hx with hx | rfl
      · exact h.inRange x hx
      · exact hr
    · intro m' km'
      obtain ⟨ht, hn⟩ := h.tokens m' (keeps_trans keeps km')
      have he : numberIn m' e.token = some (getOrPut g.ids e.token).1 := km' _ _ num
      refine ⟨by simp [ht, numberOf, he], ?_⟩
      intro x hx
      simp only [List.mem_append, List.mem_cons, List.not_mem_nil, or_false] at hx
      rcases hx with hx | rfl
      · exact hn x hx
      · simp [he]

/-- What `report` passes to `Islands.routerLogReport`. -/
structure ReportArgs where
  native : Nat
  kinds : List Nat
  tokens : List Nat
  flags : List Nat
  amounts : List Nat
  queryToken : Nat
  queryAmount : List Nat

def NATIVE_ID : Nat := 0

def Log.report (g : Log) (queryToken : String) (queryAmount : Int) : Option (ReportArgs × Log) :=
  let p := getOrPut g.ids queryToken
  match toUint256 queryAmount with
  | none => none
  | some w =>
    some ({ native := NATIVE_ID, kinds := g.kinds, tokens := g.tokens, flags := g.flags, amounts := g.amounts,
            queryToken := p.1, queryAmount := w }, { g with ids := p.2 })

/-- `report` passes the island every op of the log in order: its kind's code, its token's number, its flag (1 or 0) and its
amount as 32 big-endian bytes, with the native coin's number 0 and the query token's number and amount. Two tokens get the same
number exactly when they are the same token. The log after it keeps every op. -/
theorem report_passes_every_op (g : Log) (pre : List Entry) (h : Inv g pre) (qt : String) (qa : Int) (a : ReportArgs) (g' : Log)
    (hr : g.report qt qa = some (a, g')) :
    ∃ m : Numbers String, a.native = 0 ∧ numberOf m NATIVE_COIN = 0 ∧
      a.kinds = pre.map (fun e => e.op.code) ∧ a.tokens = pre.map (fun e => numberOf m e.token) ∧
      a.flags = pre.map (fun e => flagBit e.flag) ∧ a.amounts = pre.flatMap (fun e => be 32 e.amount.toNat) ∧
      (∀ e ∈ pre, InRange e.amount) ∧ a.queryToken = numberOf m qt ∧ InRange qa ∧ a.queryAmount = be 32 qa.toNat ∧
      (∀ s ∈ qt :: NATIVE_COIN :: pre.map Entry.token, ∀ t ∈ qt :: NATIVE_COIN :: pre.map Entry.token,
        numberOf m s = numberOf m t ↔ s = t) ∧
      Inv g' pre := by
  unfold Log.report at hr
  cases hw : toUint256 qa with
  | none => simp [hw] at hr
  | some w =>
    simp only [hw, Option.some.injEq, Prod.mk.injEq] at hr
    obtain ⟨rfl, rfl⟩ := hr
    have hq := (toUint256_inRange hw).1
    have hw' := (toUint256_inRange hw).2
    obtain ⟨wf', keeps, num⟩ := getOrPut_spec h.wf qt
    obtain ⟨ht, hn⟩ := h.tokens _ keeps
    have hnat := keeps _ _ h.native
    refine ⟨(getOrPut g.ids qt).2, rfl, by simp [numberOf, hnat], h.kinds, ht, h.flags, h.amounts, h.inRange,
      by simp [numberOf, num], hq, hw', ?_, ⟨wf', hnat, h.kinds, h.flags, h.amounts, h.inRange,
        fun m' km' => h.tokens m' (keeps_trans keeps km')⟩⟩
    have held : ∀ s ∈ qt :: NATIVE_COIN :: pre.map Entry.token, ∃ n, numberIn (getOrPut g.ids qt).2 s = some n := by
      intro s hs
      simp only [List.mem_cons, List.mem_map] at hs
      rcases hs with rfl | rfl | ⟨e, he, rfl⟩
      · exact ⟨_, num⟩
      · exact ⟨_, hnat⟩
      · cases hx : numberIn (getOrPut g.ids qt).2 e.token with
        | none => exact absurd hx (hn e he)
        | some n => exact ⟨n, rfl⟩
    intro s hs t ht'
    obtain ⟨ns, hns⟩ := held s hs
    obtain ⟨nt, hnt⟩ := held t ht'
    simp only [numberOf, hns, hnt, Option.getD_some]
    constructor
    · intro e
      subst e
      exact wf'.inj s t ns hns hnt
    · intro e
      subst e
      rw [hns] at hnt
      exact Option.some.inj hnt

/-! ## The op helpers of StepCall -/

def MSG_SENDER : String := "0x0000000000000000000000000000000000000001"
def ADDRESS_THIS : String := "0x0000000000000000000000000000000000000002"

/-- `paid`. -/
def paid (caller contract recipient : String) : String :=
  if recipient = MSG_SENDER then caller else if recipient = contract then ADDRESS_THIS else recipient

theorem paid_router_iff (caller contract r : String) :
    paid caller contract r = ADDRESS_THIS ↔
      (r = MSG_SENDER ∧ caller = ADDRESS_THIS) ∨ (r ≠ MSG_SENDER ∧ (r = contract ∨ r = ADDRESS_THIS)) := by
  unfold paid
  by_cases h1 : r = MSG_SENDER
  · simp [h1]
  · by_cases h2 : r = contract
    · subst h2
      simp [h1]
    · simp [h1, h2]

def keepInRouterAmount (caller contract : String) (g : Log) (token : String) (amount : Int) (recipient : String) : Option Log :=
  if paid caller contract recipient = ADDRESS_THIS ∧ amount ≠ 0 then g.append ⟨.keep, token, false, amount⟩ else some g

def emptyRouterOf (g : Log) (token : String) : Option Log := g.append ⟨.takeAll, token, false, 0⟩

def spendFromRouter (g : Log) (token : String) (amount : Int) : Option Log := g.append ⟨.spend, token, false, amount⟩

def spendUnknownFromRouter (g : Log) (token : String) : Option Log := g.append ⟨.spendUnknown, token, false, 0⟩

def wrapEthInstead (g : Log) (token : String) (strands : Bool) : Option Log := g.append ⟨.wrapEth, token, strands, 0⟩

theorem spendFromRouter_appends_one_spend {g g' : Log} {pre : List Entry} (h : Inv g pre) (t : String) (a : Int)
    (hs : spendFromRouter g t a = some g') : Inv g' (pre ++ [⟨.spend, t, false, a⟩]) := append_inv h hs

/-- A step that keeps a stated amount in the router appends exactly one KEEP of that amount... -/
theorem keepInRouterAmount_appends_one_keep {g g' : Log} {pre : List Entry} (h : Inv g pre) (caller contract t r : String)
    (a : Int) (hc : paid caller contract r = ADDRESS_THIS ∧ a ≠ 0) (hs : keepInRouterAmount caller contract g t a r = some g') :
    Inv g' (pre ++ [⟨.keep, t, false, a⟩]) := by
  unfold keepInRouterAmount at hs
  split at hs
  · exact append_inv h hs
  · contradiction

/-- ...and nothing when the router does not keep it, or the amount is 0. -/
theorem keepInRouterAmount_appends_nothing_else (caller contract : String) (g : Log) (t : String) (a : Int) (r : String)
    (hc : ¬(paid caller contract r = ADDRESS_THIS ∧ a ≠ 0)) : keepInRouterAmount caller contract g t a r = some g := by
  unfold keepInRouterAmount
  split
  · contradiction
  · rfl

def mayKeepInRouter (caller contract : String) (g : Log) (token recipient : String) : Option Log :=
  if paid caller contract recipient = ADDRESS_THIS then g.append ⟨.mayKeep, token, false, 0⟩ else some g

theorem mayKeepInRouter_appends_one_may_keep {g g' : Log} {pre : List Entry} (h : Inv g pre)
    (caller contract t r : String) (hc : paid caller contract r = ADDRESS_THIS)
    (hs : mayKeepInRouter caller contract g t r = some g') : Inv g' (pre ++ [⟨.mayKeep, t, false, 0⟩]) := by
  unfold mayKeepInRouter at hs
  split at hs
  · exact append_inv h hs
  · contradiction

theorem mayKeepInRouter_appends_nothing_else (caller contract : String) (g : Log) (t r : String)
    (hc : ¬paid caller contract r = ADDRESS_THIS) : mayKeepInRouter caller contract g t r = some g := by
  unfold mayKeepInRouter
  split
  · contradiction
  · rfl

/-- `keepOutputInRouter`: the MAY_KEEP of `mayKeepInRouter`, then the KEEP of `least` of `keepInRouter` (#2571). -/
def keepOutputInRouter (caller contract : String) (g : Log) (token recipient : String) (least : Int) : Option Log :=
  (mayKeepInRouter caller contract g token recipient).bind (keepInRouterAmount caller contract · token least recipient)

/-- Kept in the router, an output of a positive least appends exactly a MAY_KEEP and then a KEEP of that least, which the island reads as
a part that may stay with the least surely added (`router.rs` `change`, MAY_KEEP then KEEP)... -/
theorem keepOutputInRouter_appends_may_keep_then_keep {g g' : Log} {pre : List Entry} (h : Inv g pre) (caller contract t r : String)
    (a : Int) (hc : paid caller contract r = ADDRESS_THIS ∧ a ≠ 0) (hs : keepOutputInRouter caller contract g t r a = some g') :
    Inv g' (pre ++ [⟨.mayKeep, t, false, 0⟩, ⟨.keep, t, false, a⟩]) := by
  unfold keepOutputInRouter at hs
  rcases hm : mayKeepInRouter caller contract g t r with _ | g1
  · simp [hm] at hs
  · simp only [hm, Option.bind_some] at hs
    have := keepInRouterAmount_appends_one_keep (mayKeepInRouter_appends_one_may_keep h caller contract t r hc.1 hm) caller contract t r a
      hc hs
    simpa using this

/-- ...of a least of 0 only the MAY_KEEP, a part that may stay... -/
theorem keepOutputInRouter_of_zero_appends_one_may_keep {g g' : Log} {pre : List Entry} (h : Inv g pre) (caller contract t r : String)
    (hc : paid caller contract r = ADDRESS_THIS) (hs : keepOutputInRouter caller contract g t r 0 = some g') :
    Inv g' (pre ++ [⟨.mayKeep, t, false, 0⟩]) := by
  unfold keepOutputInRouter at hs
  rcases hm : mayKeepInRouter caller contract g t r with _ | g1
  · simp [hm] at hs
  · simp only [hm, Option.bind_some] at hs
    rw [keepInRouterAmount_appends_nothing_else caller contract g1 t 0 r (by simp)] at hs
    cases hs
    exact mayKeepInRouter_appends_one_may_keep h caller contract t r hc hm

/-- ...and nothing when the router does not keep it. -/
theorem keepOutputInRouter_appends_nothing_else (caller contract : String) (g : Log) (t r : String) (a : Int)
    (hc : ¬paid caller contract r = ADDRESS_THIS) : keepOutputInRouter caller contract g t r a = some g := by
  unfold keepOutputInRouter
  rw [mayKeepInRouter_appends_nothing_else caller contract g t r hc, Option.bind_some,
    keepInRouterAmount_appends_nothing_else caller contract g t a r (fun h => hc h.1)]

/-! ## `leastHeld`: the greatest amount the report's bound holds for (#2571)

The island's report says, for an amount `q`, whether a known or at-least entry is at least `q` (`KNOWN_AT_LEAST`): a bound `P` closed
downward, true at 0. `leastHeld` keeps `low`, where `P` holds, and `high`, `2 ^ 256` or where it does not, and halves between them while
they are more than 1 apart. Each step keeps both, and brings them closer; once they are 1 apart, `P q` holds below `2 ^ 256` exactly for
`q` up to `low`. A refused report reads as `P` false, which only lowers the least. -/

/-- One step of the loop: `val middle = (low + high).shiftRight(1)`, then `low = middle` where `P` holds and `high = middle` otherwise. -/
def halve (P : Nat → Bool) (low high : Nat) : Nat × Nat :=
  if P ((low + high) / 2) then ((low + high) / 2, high) else (low, (low + high) / 2)

theorem halve_keeps (P : Nat → Bool) (top low high : Nat) (hl : P low = true) (hh : high = top ∨ P high = false)
    (gap : low + 1 < high) :
    P (halve P low high).1 = true ∧ ((halve P low high).2 = top ∨ P (halve P low high).2 = false) ∧
      (halve P low high).1 < (halve P low high).2 ∧ (halve P low high).2 - (halve P low high).1 < high - low := by
  unfold halve
  split <;> simp_all <;> omega

theorem halving_finds_the_greatest (P : Nat → Bool) (down : ∀ a b, a ≤ b → P b = true → P a = true) (top low : Nat)
    (hl : P low = true) (hh : low + 1 = top ∨ P (low + 1) = false) (q : Nat) (hq : q < top) : P q = true ↔ q ≤ low := by
  constructor
  · intro hp
    refine Nat.le_of_not_lt fun big => ?_
    rcases hh with e | f
    · omega
    · have := down (low + 1) q (by omega) hp
      simp_all
  · intro le
    exact down q low le hl

theorem emptyRouterOf_appends_one_take_all {g g' : Log} {pre : List Entry} (h : Inv g pre) (t : String)
    (hs : emptyRouterOf g t = some g') : Inv g' (pre ++ [⟨.takeAll, t, false, 0⟩]) := append_inv h hs

theorem spendUnknownFromRouter_appends_one_spend_unknown {g g' : Log} {pre : List Entry} (h : Inv g pre) (t : String)
    (hs : spendUnknownFromRouter g t = some g') : Inv g' (pre ++ [⟨.spendUnknown, t, false, 0⟩]) := append_inv h hs

theorem wrapEthInstead_appends_one_wrap_eth {g g' : Log} {pre : List Entry} (h : Inv g pre) (t : String) (strands : Bool)
    (hs : wrapEthInstead g t strands = some g') : Inv g' (pre ++ [⟨.wrapEth, t, strands, 0⟩]) := append_inv h hs

/-! ## toUint256Words -/

def copyInto (src dst : List Nat) (off : Nat) : List Nat := dst.take off ++ src ++ dst.drop (off + src.length)

def wordsLoop (words : List Nat) (index : Nat) : List Int → Option (List Nat)
  | [] => some words
  | v :: rest => match toUint256 v with
    | none => none
    | some w => wordsLoop (copyInto w words (index * 32)) (index + 1) rest

def toUint256Words (vs : List Int) : Option (List Nat) := wordsLoop (List.replicate (vs.length * 32) 0) 0 vs

theorem flatMap_be_length (l : List Int) : (l.flatMap (fun v => be 32 v.toNat)).length = l.length * 32 := by
  induction l with
  | nil => rfl
  | cons x xs ih => rw [List.flatMap_cons, List.length_append, be_length, ih, List.length_cons, Nat.succ_mul]; omega

theorem wordsLoop_spec : ∀ (rest pre : List Int), (∀ v ∈ pre ++ rest, InRange v) →
    wordsLoop (pre.flatMap (fun v => be 32 v.toNat) ++ List.replicate (rest.length * 32) 0) pre.length rest =
      some ((pre ++ rest).flatMap (fun v => be 32 v.toNat))
  | [], pre, _ => by simp [wordsLoop]
  | v :: rest, pre, hr => by
    have hv : InRange v := hr v (by simp)
    have hlen := flatMap_be_length pre
    have step : copyInto (be 32 v.toNat) (pre.flatMap (fun v => be 32 v.toNat) ++ List.replicate ((rest.length + 1) * 32) 0)
        (pre.length * 32) = (pre ++ [v]).flatMap (fun v => be 32 v.toNat) ++ List.replicate (rest.length * 32) 0 := by
      unfold copyInto
      rw [← hlen, List.take_append_length, be_length, List.drop_length_add_append, List.drop_replicate,
        show (rest.length + 1) * 32 - 32 = rest.length * 32 by rw [Nat.succ_mul]; omega]
      simp
    simp only [wordsLoop, List.length_cons, toUint256_some v hv.1 hv.2]
    have := wordsLoop_spec rest (pre ++ [v]) (by simpa using hr)
    rw [step]
    simpa using this

theorem toUint256Words_spec (vs : List Int) (hr : ∀ v ∈ vs, InRange v) :
    toUint256Words vs = some (vs.flatMap (fun v => be 32 v.toNat)) := by
  simpa [toUint256Words] using wordsLoop_spec vs [] (by simpa using hr)

theorem wordsLoop_refuses : ∀ (vs : List Int) (words : List Nat) (index : Nat), (∃ v ∈ vs, ¬InRange v) →
    wordsLoop words index vs = none
  | [], _, _, ⟨_, hv, _⟩ => by cases hv
  | v :: rest, words, index, ⟨x, hx, hbad⟩ => by
    unfold wordsLoop
    cases hw : toUint256 v with
    | none => rfl
    | some w =>
      simp only
      apply wordsLoop_refuses rest
      simp only [List.mem_cons] at hx
      rcases hx with rfl | hx
      · exact absurd (toUint256_inRange hw).1 hbad
      · exact ⟨x, hx, hbad⟩

theorem toUint256_none_of_not_inRange {n : Int} (h : ¬InRange n) : toUint256 n = none :=
  (toUint256_none_iff n).2 (by unfold InRange at h; omega)

/-! ## BatchSum and FundedBatch.of -/

inductive BatchSum where
  | equal
  | notEqual

/-- `BatchSum.of`. -/
def batchSumOf (equal : Bool) : BatchSum := if equal then .equal else .notEqual

/-- `FundedBatch.of`, given the island's `sums_to_flat` as `island`: none when it throws, `some none` when it returns null, and
`some (some ())` when it makes the batch. -/
def fundedBatchOf (island : List Nat → List Nat → Bool) (hasValue : Bool) (values : List Int) (value : Int) :
    Option (Option Unit) :=
  if hasValue then
    match toUint256Words values with
    | none => none
    | some ws =>
      match toUint256 value with
      | none => none
      | some t =>
        match batchSumOf (island ws t) with
        | .equal => some (some ())
        | .notEqual => some none
  else some (some ())

theorem equal_iff_island_true (b : Bool) : batchSumOf b = .equal ↔ b = true := by
  cases b <;> simp [batchSumOf]

/-- `FundedBatch.of` makes a batch whose calls name their values exactly when every value and the total are uint256 amounts and
the island answers that the values, as 32 big-endian bytes each, sum exactly to the total; a batch whose calls name none is
always made. -/
theorem funded_batch_made_iff (island : List Nat → List Nat → Bool) (hasValue : Bool) (values : List Int) (value : Int) :
    fundedBatchOf island hasValue values value = some (some ()) ↔
      hasValue = false ∨ ((∀ v ∈ values, InRange v) ∧ InRange value ∧
        island (values.flatMap (fun v => be 32 v.toNat)) (be 32 value.toNat) = true) := by
  unfold fundedBatchOf
  cases hasValue with
  | false => simp
  | true =>
    simp only [ite_true, Bool.true_eq_false, false_or]
    by_cases hvs : ∀ v ∈ values, InRange v
    · rw [toUint256Words_spec values hvs]
      by_cases hv : InRange value
      · rw [toUint256_some value hv.1 hv.2]
        simp only [hv, true_and, batchSumOf]
        cases island (values.flatMap (fun v => be 32 v.toNat)) (be 32 value.toNat)
        · simp
        · simpa using hvs
      · rw [toUint256_none_of_not_inRange hv]
        simp [hv]
    · have : ∃ v ∈ values, ¬InRange v := by
        apply Classical.byContradiction
        intro hn
        exact hvs (fun v hv => Classical.byContradiction (fun hb => hn ⟨v, hv, hb⟩))
      rw [toUint256Words, wordsLoop_refuses values _ 0 this]
      simp [hvs]

/-! ## The pins -/

def stepLedgerKt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepLedger.kt"
def stepCallKt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepCall.kt"
def islandsKt : String := "../core/islands/src/main/kotlin/app/airvault/core/islands/Islands.kt"
def checkedKt : String := "../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/Checked.kt"
def routerRs : String := "src/router.rs"

/-- The Kotlin transcribed above, verbatim: the file, the first line of the declaration that holds the piece (none for a whole
top-level declaration), and the piece. -/
def transcribed : List (String × Option String × String) := [
  (stepLedgerKt, some "internal class StepLedger {",
     "    private val leaves = ArrayList<StepValue>()\n"),
  (stepLedgerKt, some "internal class StepLedger {",
     "    fun register(params: List<DecodedParam>, topLevel: Boolean = false): List<StepValue> = params.map { StepValue(this, it.value, topLevel) }\n"),
  (stepLedgerKt, some "internal class StepLedger {",
     "    fun <T : Any> nested(describe: () -> T?): T? {\n" ++
     "        val mark = leaves.size\n" ++
     "        return describe() ?: run {\n" ++
     "            leaves.subList(mark, leaves.size).clear()\n" ++
     "            null\n" ++
     "        }\n" ++
     "    }\n"),
  (stepLedgerKt, some "internal class StepLedger {",
     "    fun verdict(described: Boolean, lineCount: Int, warningCount: Int, shown: List<StepValue> = emptyList()): StepsVerdict = Islands.stepsVerdict(\n" ++
     "        decoded = leaves.map { it.id }.toIntArray(),\n" ++
     "        consumed = read(shown).map { it.id }.toIntArray(),\n" ++
     "        exempt = leaves.filter { it.exemption != null || it.default != null }.map { it.id }.toIntArray(),\n" ++
     "        lineCount = lineCount,\n" ++
     "        warningCount = warningCount,\n" ++
     "        described = described,\n" ++
     "    )\n"),
  (stepLedgerKt, some "internal class StepLedger {",
     "    private fun read(shown: List<StepValue>): List<StepValue> {\n" ++
     "        val inLines = shown.toHashSet()\n" ++
     "        val decoded = leaves.mapNotNullTo(HashSet()) { it.decodedFrom }\n" ++
     "        return leaves.filter { it in inLines || it in decoded }\n" ++
     "    }\n"),
  (stepLedgerKt, some "internal class StepLedger {",
     "    private fun add(value: Value): Int = leaves.size.also { leaves += value }\n"),
  (stepLedgerKt, some "    class Value private constructor(",
     "        internal constructor(ledger: StepLedger, value: AbiValue, topLevel: Boolean) : this(ledger, value, topLevel, decodedFrom = null)\n"),
  (stepLedgerKt, some "    class Value private constructor(",
     "        private val items: List<Value> = when (value) {\n" ++
     "            is AbiValue.Items -> value.items.map { Value(ledger, it, topLevel, decodedFrom) }\n" ++
     "            is AbiValue.Word, is AbiValue.Dynamic -> emptyList()\n" ++
     "        }\n"),
  (stepLedgerKt, some "    class Value private constructor(",
     "        val id: Int = when (value) {\n" ++
     "            is AbiValue.Items -> NOT_A_VALUE\n" ++
     "            is AbiValue.Word, is AbiValue.Dynamic -> ledger.add(this)\n" ++
     "        }\n"),
  (stepLedgerKt, some "    class Value private constructor(",
     "        fun peekWord(): BigInteger = BigInteger(peekHex(), 16)\n"),
  (stepLedgerKt, none,
     "        fun peekBytes(): ByteArray = checkNotNull(hexBytesOrNull((value as AbiValue.Dynamic).hex)) { \"not bytes\" }\n"),
  (stepLedgerKt, some "    class Value private constructor(",
     "        fun peekHex(): String = (value as AbiValue.Word).hex\n"),
  (stepLedgerKt, none,
     "        fun arguments(layout: List<WhitelistParam>): List<Value>? {\n" ++
     "            val calldata = ByteArray(SELECTOR_BYTES) + peekBytes()\n" ++
     "            val decoded = AbiDecoder.decode(calldata, layout) as? CallDecode.Ok ?: return null\n" ++
     "            val checked = CheckedArguments.of(decoded.params, calldata) ?: return null\n" ++
     "            return checked.arguments.map { Value(ledger, it.value, topLevel = false, decodedFrom = this) }\n" ++
     "        }\n"),
  (stepLedgerKt, some "    class Value private constructor(",
     "        fun call(layout: List<WhitelistParam>): InnerCall? {\n" ++
     "            val calldata = peekBytes()\n" ++
     "            if (calldata.size < SELECTOR_BYTES) return null\n" ++
     "            val decoded = AbiDecoder.decode(calldata, layout) as? CallDecode.Ok ?: return null\n" ++
     "            val checked = CheckedArguments.of(decoded.params, calldata) ?: return null\n" ++
     "            val selector = AbiValue.Word(calldata.copyOf(SELECTOR_BYTES).toHex().padStart(WORD_HEX, '0'))\n" ++
     "            return InnerCall(\n" ++
     "                Value(ledger, selector, topLevel = false, decodedFrom = this),\n" ++
     "                checked.arguments.map { Value(ledger, it.value, topLevel = false, decodedFrom = this) },\n" ++
     "            )\n" ++
     "        }\n"),
  (stepLedgerKt, some "    class Value private constructor(",
     "        fun eachByte(): List<Value> =\n" ++
     "            peekBytes().map { Value(ledger, AbiValue.Word(\"%064x\".format(it.toInt() and BYTE_MASK)), topLevel = false, decodedFrom = this) }\n"),
  (stepLedgerKt, some "    class Value private constructor(",
     "        fun split(mask: BigInteger): Pair<Value, Value> {\n" ++
     "            val word = peekWord()\n" ++
     "            fun part(bits: BigInteger) = Value(ledger, AbiValue.Word(\"%064x\".format(bits)), topLevel = false, decodedFrom = this)\n" ++
     "            return part(word.and(mask)) to part(word.andNot(mask))\n" ++
     "        }\n"),
  (stepLedgerKt, some "        private companion object {",
     "            const val WORD_HEX = 64\n" ++
     "            const val BYTE_MASK = 0xff\n"),
  (stepLedgerKt, none,
     "private const val NOT_A_VALUE = -1\n"),
  (stepLedgerKt, none,
     "private const val SELECTOR_BYTES = 4\n"),
  (stepCallKt, some "    private class RouterLog {",
     "        private val ids = hashMapOf(NATIVE_COIN to NATIVE_ID)\n" ++
     "        private val kinds = ArrayList<Int>()\n" ++
     "        private val tokens = ArrayList<Int>()\n" ++
     "        private val flags = ArrayList<Int>()\n" ++
     "        private val amounts = ByteArrayOutputStream()\n"),
  (stepCallKt, some "    private class RouterLog {",
     "        fun append(op: RouterOp, token: String, flag: Boolean = false, amount: BigInteger = BigInteger.ZERO) {\n" ++
     "            kinds += op.code\n" ++
     "            tokens += idOf(token)\n" ++
     "            flags += if (flag) 1 else 0\n" ++
     "            amounts.write(amount.toUint256())\n" ++
     "        }\n"),
  (stepCallKt, some "    private class RouterLog {",
     "        fun report(queryToken: String, queryAmount: BigInteger = BigInteger.ZERO): RouterReport = Islands.routerLogReport(\n" ++
     "            NATIVE_ID,\n" ++
     "            kinds.toIntArray(),\n" ++
     "            tokens.toIntArray(),\n" ++
     "            flags.toIntArray(),\n" ++
     "            amounts.toByteArray(),\n" ++
     "            idOf(queryToken),\n" ++
     "            queryAmount.toUint256(),\n" ++
     "        )\n"),
  (stepCallKt, none,
     "        private fun idOf(token: String): Int = ids.getOrPut(token) { ids.size }\n"),
  (stepCallKt, some "internal class StepCall private constructor(",
     "    private fun paid(recipient: String): String = when (recipient) {\n" ++
     "        MSG_SENDER -> caller\n" ++
     "        contract -> ADDRESS_THIS\n" ++
     "        else -> recipient\n" ++
     "    }\n"),
  (stepCallKt, none,
     "internal fun BigInteger.toUint256(): ByteArray {\n" ++
     "    require(signum() >= 0 && bitLength() <= 256) { \"$this is not a uint256\" }\n" ++
     "    // toByteArray puts a sign byte first, so an amount with bit 255 set has 33 bytes, and the first of them is zero.\n" ++
     "    val bytes = toByteArray().takeLast(UINT256_BYTES).toByteArray()\n" ++
     "    return ByteArray(UINT256_BYTES - bytes.size) + bytes\n" ++
     "}\n"),
  (stepCallKt, none,
     "internal fun List<BigInteger>.toUint256Words(): ByteArray {\n" ++
     "    val words = ByteArray(size * UINT256_BYTES)\n" ++
     "    forEachIndexed { index, amount -> amount.toUint256().copyInto(words, index * UINT256_BYTES) }\n" ++
     "    return words\n" ++
     "}\n"),
  (stepCallKt, none,
     "private const val UINT256_BYTES = 32\n"),
  (islandsKt, none,
     "    fun routerBatchSum(values: ByteArray, total: ByteArray): BatchSum = BatchSum.of(routerSumsTo(values, total))\n"),
  (islandsKt, none,
     "    @JvmStatic\n" ++
     "    private external fun routerSumsTo(values: ByteArray, total: ByteArray): Boolean\n"),
  (islandsKt, none,
     "sealed interface BatchSum {\n" ++
     "    /** The amounts sum exactly to the total. */\n" ++
     "    data object Equal : BatchSum\n" ++
     "\n" ++
     "    /** The amounts do not sum exactly to the total, their sum does not fit in 320 bits, or the input is malformed: the batch is refused. */\n" ++
     "    data object NotEqual : BatchSum\n" ++
     "\n" ++
     "    companion object {\n" ++
     "        internal fun of(equal: Boolean): BatchSum = if (equal) Equal else NotEqual\n" ++
     "    }\n" ++
     "}\n"),
  (checkedKt, some "class FundedBatch private constructor(val checked: CheckedBatch, val value: BigInteger) {",
     "        fun of(checked: CheckedBatch, value: BigInteger): FundedBatch? {\n" ++
     "            if (checked.shape.hasValue) {\n" ++
     "                val values = checked.batch.calls.map { it.value ?: BigInteger.ZERO }\n" ++
     "                when (Islands.routerBatchSum(values.toUint256Words(), value.toUint256())) {\n" ++
     "                    BatchSum.Equal -> Unit\n" ++
     "                    BatchSum.NotEqual -> return null\n" ++
     "                }\n" ++
     "            }\n" ++
     "            return FundedBatch(checked, value)\n" ++
     "        }\n")]


/-- The Kotlin and Rust rendered from the model: each op helper of `StepCall` with the op the model appends, each `RouterOp` entry
and each Rust op constant with the op's name and code, and the router's address constants. -/
def rendered : List (String × Option String × String) :=
  let helper (head : String) (body : String) : String × Option String × String := (stepCallKt, none, head ++ body ++ "    }\n")
  [helper "    private fun mayKeepInRouter(token: String, recipient: String) {\n"
     ("        if (paid(recipient) == ADDRESS_THIS) router.append(RouterOp." ++ Op.mayKeep.name ++ ", token)\n"),
   helper "    private fun keepOutputInRouter(token: String, recipient: String, least: BigInteger) {\n"
     "        mayKeepInRouter(token, recipient)\n        keepInRouter(token, least, recipient)\n",
   helper "    private fun leastHeld(token: String): BigInteger {\n"
     ("        val any = router.report(token) as? RouterReport.Read ?: return BigInteger.ZERO\n" ++
      "        if (!any.present) return BigInteger.ZERO\n" ++
      "        if (!any.knownAtLeast) return BigInteger.ONE\n" ++
      "        var low = BigInteger.ZERO\n" ++
      "        var high = BigInteger.ONE.shiftLeft(256)\n" ++
      "        while (high - low > BigInteger.ONE) {\n" ++
      "            val middle = (low + high).shiftRight(1)\n" ++
      "            if ((router.report(token, middle) as? RouterReport.Read)?.knownAtLeast == true) low = middle else high = middle\n" ++
      "        }\n" ++
      "        return low\n"),
   helper "    private fun keepInRouter(token: String, amount: BigInteger, recipient: String) {\n"
     ("        if (paid(recipient) == ADDRESS_THIS && amount.signum() != 0) router.append(RouterOp." ++ Op.keep.name ++
       ", token, amount = amount)\n"),
   helper "    private fun emptyRouterOf(token: String) {\n" ("        router.append(RouterOp." ++ Op.takeAll.name ++ ", token)\n"),
   helper "    private fun spendFromRouter(token: String, amount: BigInteger) {\n"
     ("        router.append(RouterOp." ++ Op.spend.name ++ ", token, amount = amount)\n"),
   helper "    private fun spendUnknownFromRouter(token: String) {\n"
     ("        router.append(RouterOp." ++ Op.spendUnknown.name ++ ", token)\n"),
   helper "    private fun wrapEthInstead(token: String, strands: Boolean) {\n"
     ("        router.append(RouterOp." ++ Op.wrapEth.name ++ ", token, flag = strands)\n"),
   (stepCallKt, none, "internal const val NATIVE_COIN = \"" ++ NATIVE_COIN ++ "\"\n"),
   (stepCallKt, none, "internal const val MSG_SENDER = \"" ++ MSG_SENDER ++ "\"\n"),
   (stepCallKt, none, "internal const val ADDRESS_THIS = \"" ++ ADDRESS_THIS ++ "\"\n"),
   (stepCallKt, some "        companion object {", "            private const val NATIVE_ID = " ++ toString NATIVE_ID ++ "\n")] ++
  Op.all.map (fun o => (stepCallKt, some "internal enum class RouterOp(val code: Int) {",
    "    " ++ o.name ++ "(" ++ toString o.code ++ "),\n")) ++
  Op.all.map (fun o => (routerRs, none, "pub const " ++ o.name ++ ": u32 = " ++ toString o.code ++ ";\n"))

/-! ## A `StepValue` is equal only to itself (#2573)

`read` holds the values a line shows, and the values others were decoded from, in `HashSet`s and asks `in` of each ledger value
(`verdict_consumed`); the model tells values apart by their place in the ledger (`Leaf.ref`). Kotlin's `in` on a `HashSet` calls
`hashCode` and `equals`, which a final class that neither declares them nor names a supertype inherits from `Any`: identity. `StepValue`
is `StepLedger.Value` (the typealias, pinned), and the whole of `class Value` is pinned below with `within = none`, so a class that
declares `equals` or `hashCode`, becomes a `data` or `value` class, or names a supertype fails the pin. The last command of this file
checks the pinned text itself: read as code with its comments blanked, it holds neither word, its first line is the plain
`class Value private constructor(` and its constructor closes with `) {`, naming no supertype. -/

/-- The whole of `StepLedger.Value`, verbatim. -/
def valueDecl : String := "\n".intercalate [
  "    class Value private constructor(",
  "        private val ledger: StepLedger,",
  "        private val value: AbiValue,",
  "        /** Whether this value is an argument of the call itself rather than one nested in an array or tuple. */",
  "        val topLevel: Boolean,",
  "        /** The value whose bytes this value was decoded from by [arguments], [call], [eachByte] or [split], or null for a value of the call's own arguments. */",
  "        internal val decodedFrom: Value?,",
  "    ) {",
  "        internal constructor(ledger: StepLedger, value: AbiValue, topLevel: Boolean) : this(ledger, value, topLevel, decodedFrom = null)",
  "",
  "        private val items: List<Value> = when (value) {",
  "            is AbiValue.Items -> value.items.map { Value(ledger, it, topLevel, decodedFrom) }",
  "            is AbiValue.Word, is AbiValue.Dynamic -> emptyList()",
  "        }",
  "",
  "        /** The ledger id of a word or bytes value, its position in decode order, or -1 for an array or tuple. */",
  "        val id: Int = when (value) {",
  "            is AbiValue.Items -> NOT_A_VALUE",
  "            is AbiValue.Word, is AbiValue.Dynamic -> ledger.add(this)",
  "        }",
  "",
  "        /** What the steps leave this value unshown for, or null when it is not exempt. */",
  "        var exemption: Exemption? = null",
  "            private set",
  "",
  "        /** The no-effect value this value holds, which the steps leave unshown with no caution row, or null (see [unshownAsDefault]). */",
  "        var default: Default? = null",
  "            private set",
  "",
  "        /** A word, for a decision or a [Display]. Reading it marks nothing: only a line that shows the value counts it as read. */",
  "        fun peekWord(): BigInteger = BigInteger(peekHex(), 16)",
  "",
  "        /** A word as an address, in lowercase 0x form, without marking it read (see [peekWord]). */",
  "        fun peekAddress(): String = \"0x\" + peekHex().takeLast(ADDRESS_HEX)",
  "",
  "        /** A word as a flag, true for 1, without marking it read (see [peekWord]). */",
  "        fun peekBool(): Boolean = peekWord() == BigInteger.ONE",
  "",
  "        /** The bytes of a bytes value, without marking it read (see [peekWord]). */",
  "        fun peekBytes(): ByteArray = checkNotNull(hexBytesOrNull((value as AbiValue.Dynamic).hex)) { \"not bytes\" }",
  "",
  "        /** A word as its 64 hex digits, without marking it read (see [peekWord]). */",
  "        fun peekHex(): String = (value as AbiValue.Word).hex",
  "",
  "        /**",
  "         * The values this bytes value holds as the ABI arguments of [layout], such as one action's data in a batch, registered in the ledger",
  "         * as values decoded from it; or null when its bytes are not exactly the canonical encoding of [layout]'s arguments.",
  "         *",
  "         * While those values are in the ledger, this value counts as read: they are checked one by one, and its bytes are exactly their",
  "         * encoding ([CheckedArguments], which only compares the encoding with these bytes), so a step that shows each of them shows all its",
  "         * bytes. Call it inside [StepLedger.nested] when the step can still fail: the rollback removes the values, and this value is again",
  "         * unread.",
  "         */",
  "        fun arguments(layout: List<WhitelistParam>): List<Value>? {",
  "            val calldata = ByteArray(SELECTOR_BYTES) + peekBytes()",
  "            val decoded = AbiDecoder.decode(calldata, layout) as? CallDecode.Ok ?: return null",
  "            val checked = CheckedArguments.of(decoded.params, calldata) ?: return null",
  "            return checked.arguments.map { Value(ledger, it.value, topLevel = false, decodedFrom = this) }",
  "        }",
  "",
  "        /**",
  "         * The call this bytes value holds, such as one call of a multicall: its 4-byte selector and its arguments read with [layout], each",
  "         * registered in the ledger as a value decoded from this one; or null when the bytes are shorter than a selector, or the rest is not",
  "         * exactly the canonical encoding of [layout]'s arguments.",
  "         *",
  "         * While those values are in the ledger, this value counts as read, as for [arguments]: the selector part is the first 4 bytes and",
  "         * the arguments are exactly the rest ([CheckedArguments]), so a step that shows the selector and each argument shows all its bytes.",
  "         * The selector part is always a value of its own, so a call with no arguments still counts only while its selector is shown.",
  "         */",
  "        fun call(layout: List<WhitelistParam>): InnerCall? {",
  "            val calldata = peekBytes()",
  "            if (calldata.size < SELECTOR_BYTES) return null",
  "            val decoded = AbiDecoder.decode(calldata, layout) as? CallDecode.Ok ?: return null",
  "            val checked = CheckedArguments.of(decoded.params, calldata) ?: return null",
  "            val selector = AbiValue.Word(calldata.copyOf(SELECTOR_BYTES).toHex().padStart(WORD_HEX, '0'))",
  "            return InnerCall(",
  "                Value(ledger, selector, topLevel = false, decodedFrom = this),",
  "                checked.arguments.map { Value(ledger, it.value, topLevel = false, decodedFrom = this) },",
  "            )",
  "        }",
  "",
  "        /**",
  "         * One part per byte of this bytes value, such as one command of a Universal Router batch: each a word that holds its byte, in",
  "         * order, registered in the ledger as a value decoded from this one.",
  "         *",
  "         * While those parts are in the ledger, this value counts as read, as for [arguments]: the low byte of each part, in order, is",
  "         * exactly its bytes, so a step that shows each part shows all its bytes. An empty value has no parts, so it never counts this way.",
  "         */",
  "        fun eachByte(): List<Value> =",
  "            peekBytes().map { Value(ledger, AbiValue.Word(\"%064x\".format(it.toInt() and BYTE_MASK)), topLevel = false, decodedFrom = this) }",
  "",
  "        /**",
  "         * This word as two parts: its bits in [mask], then the rest of its bits, each a word registered in the ledger as a value decoded from",
  "         * this one, such as a router command byte as its command type and its flags. While the parts are in the ledger, this value counts as",
  "         * read, as for [arguments]: the two parts hold disjoint bits whose union is exactly this word, so a step that shows or exempts each",
  "         * part accounts for all of it.",
  "         */",
  "        fun split(mask: BigInteger): Pair<Value, Value> {",
  "            val word = peekWord()",
  "            fun part(bits: BigInteger) = Value(ledger, AbiValue.Word(\"%064x\".format(bits)), topLevel = false, decodedFrom = this)",
  "            return part(word.and(mask)) to part(word.andNot(mask))",
  "        }",
  "",
  "        /** The fields of a tuple, or the items of an array. Reading them marks nothing: each value they hold is read on its own. */",
  "        fun items(): List<Value> {",
  "            check(value is AbiValue.Items) { \"not a list\" }",
  "            return items",
  "        }",
  "",
  "        /**",
  "         * Leaves this value unshown, with [exemption] the step states for not reading it (for example, a field the router checks but does not",
  "         * show). An array or tuple exempts every value in it.",
  "         */",
  "        fun exempt(exemption: Exemption) {",
  "            if (id == NOT_A_VALUE) items.forEach { it.exempt(exemption) } else this.exemption = exemption",
  "        }",
  "",
  "        /**",
  "         * Leaves this value unshown as [default], the one value that changes nothing, with no caution row. It throws when the value does not",
  "         * hold that value in [call], so a value that changes the action is never left unshown this way: the step shows it instead. An array",
  "         * or tuple leaves every value in it unshown, when [default] holds for the whole of it.",
  "         */",
  "        fun unshownAsDefault(default: Default, call: StepCall) {",
  "            require(default.holds(call, this)) { \"${default.name} does not hold for this value\" }",
  "            leaveAs(default)",
  "        }",
  "",
  "        private fun leaveAs(default: Default) {",
  "            if (id == NOT_A_VALUE) items.forEach { it.leaveAs(default) } else this.default = default",
  "        }",
  "",
  "        private companion object {",
  "            const val ADDRESS_HEX = 40",
  "            const val WORD_HEX = 64",
  "            const val BYTE_MASK = 0xff",
  "        }",
  "    }"
] ++ "\n"

/-- The pins of this section: the typealias and the whole class. -/
def identityPins : List (String × Option String × String) := [
  (stepLedgerKt, none, "internal typealias StepValue = StepLedger.Value\n"),
  (stepLedgerKt, none, valueDecl)]

end LedgerFeed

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

/- Fails unless each piece above occurs exactly once as code in its file, inside the declaration it names (`pinCheck`, #2328): a
change to any of it must change its transcription here, and then its proof must still go through. -/
#eval show IO Unit from do
  for (file, within, snippet) in LedgerFeed.transcribed ++ LedgerFeed.rendered ++ LedgerFeed.identityPins do
    match pinCheck file within snippet (← IO.FS.readFile file) with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/LedgerFeed.lean proves."

/- `StepValue` is compared by identity (#2573): the pinned `class Value`, read as code with its comments blanked, declares and calls
no `equals` and no `hashCode`, its first line is `class Value private constructor(` (no `data`, `value`, `open` or `abstract`), and the
first line after it at the class's indent is `) {`, so its constructor names no supertype. -/
#eval show IO Unit from do
  let code := String.ofList (pinScan LedgerFeed.valueDecl).chars.toList
  for word in ["equals", "hashCode"] do
    unless (code.splitOn word).length == 1 do
      throw <| IO.userError s!"StepLedger.kt: class Value names `{word}`, so `in` may not compare a StepValue by identity, which lean/LedgerFeed.lean proves."
  let lines := code.splitOn "\n"
  let atIndent (l : String) : Bool := l.toList.take 4 == "    ".toList && l.toList[4]? != some ' '
  unless lines.head? == some "    class Value private constructor(" && (lines.drop 1).find? atIndent == some "    ) {" do
    throw <| IO.userError "StepLedger.kt: class Value is not a plain final class with no supertype, which lean/LedgerFeed.lean proves."
