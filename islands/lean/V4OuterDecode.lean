/-!
# FS-660: Lensly's outer decode of a V4_SWAP input reads what the router reads (#2573)

V4SwapSteps.lean proves `the_describer_pairs_each_action_with_the_routers_params` for any two decoders `dec` (Lensly's) and `rdec` (the
router's) that read alike where Lensly's reads at all: `same : ∀ l vs, dec l = some vs → rdec l = some vs`. This file proves `same`
for the two real decoders, so it no longer rests on trust in Lensly's code:

- Lensly's decoder is `StepValue.arguments(INPUT)` (StepLedger.kt) on the input's bytes `inp`, read as the describer reads its values
  (`peekBytes`, `items`). It is transcribed below with what it calls: `AbiDecoder.decode` and `encode`, `encodeSequence`, `web3jValue`,
  `CheckedArguments.of`, `argumentsOf`, and `AbiTypes.parse` on the two texts of `INPUT`. The `Reader` that `decode` reads values with is
  any function (`rd`): the decode keeps its values only when `encodeSequence` writes back exactly `inp`, and that check alone fixes them.
- The router's decoder is v4-periphery `CalldataDecoder.decodeActionsRouterParams` (identical at 4d85e047, 3231810e and 545a5d2a),
  transcribed from its assembly, and solc's checked access `params[i]`.

`lensly_reads_as_the_router`: whenever Lensly's decoder reads the V4_SWAP input `inp` as values `vs`, the router reads `inp`, followed
in its calldata by any bytes `rest`, as the same `vs`, for every `inp`, `rest` and `Reader` with `(inp ++ rest).length < 2^32`. The
proof shows that the values Lensly keeps are a bytes value `a` and an array of bytes values `ps` whose ABI encoding is `inp`
(`encoded_input`), and that the router reads any such encoding as `a` and `ps` (`router_reads_the_encoding`: every strict-encoding
check and the length check pass, and `params[i]` is the `i`-th item).

The bound holds for every input that reaches the router: the V4_SWAP input is `inputs[i]` of the signed transaction's calldata, which
the pool manager hands back to `unlockCallback` unchanged (V4SwapSteps.lean, `routerInput`), so it is no longer than the signed bytes,
which `EvmReview.review` refuses above `MAX_SIGN_DATA_BYTES` = 64 KiB (pinned below), and `rest` is the ABI padding of `data` in
`unlockCallback`'s calldata, under 32 bytes.

Trusted base, not proved here: web3j `FunctionEncoder.encodeConstructor` writes the ABI encoding of a `DynamicBytes` and a
`DynamicArray` of `DynamicBytes` (`WritesTheAbi`; FS-656 trusts web3j to write the ABI encoding of the shapes `AbiTypes.parse` accepts);
the EVM's `calldataload`, `add`, `and`, `or`, `xor`, `shl`, `lt`, `slt` and `sub`, and solc's `access_calldata_tail` for `params[i]`
(Solidity semantics); that the Universal Router and the pool manager pass the input to `decodeActionsRouterParams` unchanged
(V4SwapSteps.lean names the lines); the Kotlin semantics of `as?`, `?:`, `map`, `zip`, `contentEquals`, `checkNotNull` and
`copyOfRange`, and that a `ByteArray` holds bytes 0-255 that `hexBytesOrNull` reads from the same `hex` each time.

The Lean model must stay the Kotlin it transcribes: the last command pins every transcribed declaration, the layout line and the size
guard (`pinCheck`), and checks that `Val`, `Decoder`, the `same` hypothesis and the describer's layout `outer` are still written as
here in V4SwapSteps.lean.

Check, from `islands/`: `lean lean/V4OuterDecode.lean`. Core Lean 4 only.
-/

set_option warningAsError true

namespace V4OuterDecode

/-- `be k n`: the `k` big-endian bytes of `n` modulo 256^k. -/
def be : Nat → Nat → List Nat
  | 0, _ => []
  | k + 1, n => be k (n / 256) ++ [n % 256]

theorem be_length : ∀ k n, (be k n).length = k
  | 0, _ => rfl
  | k + 1, n => by simp [be, be_length k]

/-- The number a list of big-endian bytes stands for. -/
def beNum (bs : List Nat) : Nat := bs.foldl (fun acc b => acc * 256 + b) 0

theorem beNum_snoc (l : List Nat) (b : Nat) : beNum (l ++ [b]) = beNum l * 256 + b := by
  simp [beNum, List.foldl_append]

theorem beNum_be : ∀ k n, beNum (be k n) = n % 256 ^ k
  | 0, n => by simp [be, beNum, Nat.mod_one]
  | k + 1, n => by
    rw [be, beNum_snoc, beNum_be k, Nat.pow_succ, Nat.mul_comm (256 ^ k) 256, Nat.mod_mul, Nat.add_comm, Nat.mul_comm]

/-- An ABI word: 32 big-endian bytes. -/
def word (n : Nat) : List Nat := be 32 n

theorem word_length (n : Nat) : (word n).length = 32 := be_length 32 n

/-- The modulus of EVM words. -/
def M : Nat := 2 ^ 256

theorem small_lt_M {n : Nat} (h : n < 2 ^ 32) : n < M := Nat.lt_of_lt_of_le h (Nat.pow_le_pow_right (by decide) (by decide))

/-- `At cd x X`: the bytes `X` lie in `cd` from position `x`. -/
def At (cd : List Nat) (x : Nat) (X : List Nat) : Prop := ∃ R, cd.drop x = X ++ R

theorem At.left {cd : List Nat} {x : Nat} {X Y : List Nat} (h : At cd x (X ++ Y)) : At cd x X :=
  let ⟨R, h⟩ := h; ⟨Y ++ R, by rw [h, List.append_assoc]⟩

theorem At.right {cd : List Nat} {x : Nat} {X Y : List Nat} (h : At cd x (X ++ Y)) : At cd (x + X.length) Y := by
  obtain ⟨R, h⟩ := h
  refine ⟨R, ?_⟩
  rw [← List.drop_drop, h, List.append_assoc, List.drop_left]

theorem At.move {cd : List Nat} {x y : Nat} {X : List Nat} (h : At cd x X) (e : x = y) : At cd y X := e ▸ h

/-- `calldataload(x)`, relative to `_bytes.offset`: the 32 bytes from `x`, zero past the end of the calldata. -/
def load (cd : List Nat) (x : Nat) : Nat := beNum ((cd.drop x ++ List.replicate 32 0).take 32)

theorem load_word {cd : List Nat} {x n : Nat} {Y : List Nat} (h : At cd x (word n ++ Y)) (hn : n < 2 ^ 32) : load cd x = n := by
  obtain ⟨R, h⟩ := h
  unfold load
  have hl := word_length n
  rw [h, List.append_assoc, List.append_assoc, List.take_append_of_le_length (by omega), List.take_of_length_le (by omega)]
  unfold word
  rw [beNum_be, Nat.mod_eq_of_lt (Nat.lt_of_lt_of_le hn (by decide))]

attribute [local irreducible] word

/-- The `n` bytes of the calldata from position `s`: a `bytes calldata` with that offset and length. -/
def slice (cd : List Nat) (s n : Nat) : List Nat := (cd.drop s).take n

theorem slice_at {cd : List Nat} {s : Nat} {X Y : List Nat} (h : At cd s (X ++ Y)) : slice cd s X.length = X := by
  obtain ⟨R, h⟩ := h
  simp [slice, h, List.append_assoc]

theorem and_mask {x : Nat} (h : x < 2 ^ 32) : x &&& 0xffffffff = x := by
  have := Nat.and_two_pow_sub_one_eq_mod x 32
  simp only [show (2 : Nat) ^ 32 - 1 = 0xffffffff from rfl] at this
  rw [this, Nat.mod_eq_of_lt h]

theorem and_align {x : Nat} (h : x < 2 ^ 32) : x &&& 0xffffffe0 = x / 32 * 32 := by
  have hc : (0xffffffe0 : Nat) = (2 ^ 27 - 1) <<< 5 := by decide
  have hx : x / 32 * 32 = (x >>> 5) <<< 5 := by rw [Nat.shiftLeft_eq, Nat.shiftRight_eq_div_pow]
  rw [hc, hx]
  apply Nat.eq_of_testBit_eq
  intro i
  rw [Nat.testBit_and, Nat.testBit_shiftLeft, Nat.testBit_shiftLeft, Nat.testBit_two_pow_sub_one, Nat.testBit_shiftRight]
  by_cases hi : i ≥ 5
  · have e : 5 + (i - 5) = i := by omega
    rw [e]
    by_cases h32 : i < 32
    · have : i - 5 < 27 := by omega
      simp [hi, this]
    · have : x.testBit i = false := Nat.testBit_lt_two_pow (Nat.lt_of_lt_of_le h (Nat.pow_le_pow_right (by decide) (by omega)))
      simp [this]
  · simp [hi]

/-- `n` rounded up to whole words. -/
def pad32 (n : Nat) : Nat := (n + 31) / 32 * 32

/-- The ABI encoding of a `bytes` value: its length word, then its bytes padded with zeros to whole words. -/
def encBytes (b : List Nat) : List Nat := word b.length ++ (b ++ List.replicate (pad32 b.length - b.length) 0)

theorem encBytes_length (b : List Nat) : (encBytes b).length = 32 + pad32 b.length := by
  simp only [encBytes, List.length_append, word_length, List.length_replicate, pad32]; omega

/-- The heads of a `bytes[]`: the offset of each item's encoding from the end of the length word, starting at `o`. -/
def offsetsFrom : Nat → List (List Nat) → List Nat
  | _, [] => []
  | o, p :: ps => word o ++ offsetsFrom (o + (encBytes p).length) ps

theorem offsetsFrom_length : ∀ (o : Nat) (ps : List (List Nat)), (offsetsFrom o ps).length = 32 * ps.length
  | _, [] => rfl
  | o, p :: ps => by simp only [offsetsFrom, List.length_append, word_length, offsetsFrom_length _ ps, List.length_cons]; omega

/-- The tails of a `bytes[]`: each item's encoding, in order. -/
def tails (ps : List (List Nat)) : List Nat := (ps.map encBytes).flatten

theorem tails_cons (p : List Nat) (ps : List (List Nat)) : tails (p :: ps) = encBytes p ++ tails ps := by
  simp [tails]

/-- The ABI encoding of `(bytes actions, bytes[] params)`, as `abi.encode` and web3j write it: two head words (the offsets 0x40 and
0x40 + the length of `actions`' encoding), `actions`' encoding, then the array's length, heads and tails. -/
def encode (a : List Nat) (ps : List (List Nat)) : List Nat :=
  word 0x40 ++ (word (0x40 + (encBytes a).length) ++ (encBytes a ++
    (word ps.length ++ (offsetsFrom (32 * ps.length) ps ++ tails ps))))

/-- EVM `add`, modulo 2^256. -/
def add (a b : Nat) : Nat := (a + b) % M

theorem add_small {a b : Nat} (h : a + b < 2 ^ 32) : add a b = a + b := Nat.mod_eq_of_lt (small_lt_M h)

/-- One pass of the loop of `decodeActionsRouterParams` (CalldataDecoder.sol :55-63), at `offset = 32 * i`: the strict-encoding
check of item `i`'s offset, and the offset the next item is expected at. `s` is `(invalidData, expectedOffset)`. -/
def step (cd : List Nat) (po : Nat) (s : Nat × Nat) (i : Nat) : Nat × Nat :=
  let itemLengthOffset := load cd (add po (32 * i))
  let invalid := s.1 ||| (itemLengthOffset ^^^ s.2)
  let itemLengthPointer := add po itemLengthOffset
  let length := add (add (load cd itemLengthPointer) 0x1f &&& 0xffffffe0) 0x20
  (invalid, add s.2 length)

/-- `CalldataDecoder.decodeActionsRouterParams(_bytes)` (v4-periphery `src/libraries/CalldataDecoder.sol` :25-71, the same text at
4d85e047, 3231810e and 545a5d2a), transcribed line by line from its assembly over the calldata `cd` from `_bytes.offset` on, every
position relative to `_bytes.offset` (which every sum adds on both sides, and no sum wraps: the calldata is shorter than 2^32 bytes),
and `length` = `_bytes.length`. `OFFSET_OR_LENGTH_MASK` = 0xffffffff and `OFFSET_OR_LENGTH_MASK_AND_WORD_ALIGN` = 0xffffffe0
(:18-19); `shl(5, x)` is `x * 32` modulo 2^256. The result is `(actions.offset, actions.length, params.offset, params.length)`, or
none where it reverts with `SliceOutOfBounds`. -/
def decodeActionsRouterParams (cd : List Nat) (length : Nat) : Option (Nat × Nat × Nat × Nat) :=
  let invalid := load cd 0 ^^^ 0x40
  let actionsOffset := 0x60
  let actionsLength := load cd 0x40 &&& 0xffffffff
  let paramsLengthOffset := add (add actionsLength 0x1f &&& 0xffffffe0) 0x60
  let invalid := invalid ||| (load cd 0x20 ^^^ paramsLengthOffset)
  let paramsLengthPointer := paramsLengthOffset
  let paramsLength := load cd paramsLengthPointer &&& 0xffffffff
  let paramsOffset := add paramsLengthPointer 0x20
  let tailOffset := paramsLength * 32 % M
  let s := (List.range ((tailOffset + 31) / 32)).foldl (step cd paramsOffset) (invalid, tailOffset)
  if (s.1 ||| (if length < add paramsOffset s.2 then 1 else 0)) != 0 then none
  else some (actionsOffset, actionsLength, paramsOffset, paramsLength)

/-- EVM `sub`, modulo 2^256. -/
def sub (a b : Nat) : Nat := (a + (M - b % M)) % M

/-- A word read as a two's-complement integer, for `slt` and `sgt`. -/
def signed (x : Nat) : Int := if x < 2 ^ 255 then x else (x : Int) - M

/-- EVM `slt`; `sgt(a, b)` is `slt(b, a)`. -/
def slt (a b : Nat) : Bool := decide (signed a < signed b)

theorem sub_small {a b : Nat} (h : a < 2 ^ 32) (hb : b ≤ a) : sub a b = a - b := by
  unfold sub M
  have : b % 2 ^ 256 = b := Nat.mod_eq_of_lt (by omega)
  rw [this]
  have : a + (2 ^ 256 - b) = (a - b) + 2 ^ 256 := by omega
  rw [this, Nat.add_mod_right, Nat.mod_eq_of_lt (by omega)]

theorem slt_small {a b : Nat} (ha : a < 2 ^ 32) (hb : b < 2 ^ 32) : slt a b = decide (a < b) := by
  have h1 : signed a = a := by unfold signed; simp only [show a < 2 ^ 255 by omega, ite_true]
  have h2 : signed b = b := by unfold signed; simp only [show b < 2 ^ 255 by omega, ite_true]
  unfold slt; rw [h1, h2]; exact decide_eq_decide.mpr (by omega)

/-- `params[i]` for `bytes[] calldata params` at `params.offset` = `po`, as solc compiles it (`access_calldata_tail`): the item's
offset from the head at `po + 32 * i` must leave a word before the end of the calldata, its length must fit 64 bits, and its bytes
must end within the calldata, or the access reverts (none). The index is below `params.length`, which solc checks first. -/
def item (cd : List Nat) (po i : Nat) : Option (List Nat) :=
  let rel := load cd (add po (32 * i))
  if !slt rel (sub (sub cd.length po) 31) then none
  else
    let addr := add po rel
    let length := load cd addr
    if length > 0xffffffffffffffff then none
    else
      let addr := add addr 32
      if slt (sub cd.length length) addr then none
      else some (slice cd addr length)

theorem At.len {cd : List Nat} {x : Nat} {X : List Nat} (h : At cd x X) (hX : 0 < X.length) : x + X.length ≤ cd.length := by
  obtain ⟨R, e⟩ := h
  have := congrArg List.length e
  simp only [List.length_drop, List.length_append] at this
  omega

theorem loop_reads (cd : List Nat) (po : Nat) : ∀ (qs : List (List Nat)) (i o inv : Nat),
    At cd (po + 32 * i) (offsetsFrom o qs) → At cd (po + o) (tails qs) →
    po + 32 * i + 32 * qs.length < 2 ^ 32 → po + o + (tails qs).length < 2 ^ 32 →
    (List.range' i qs.length).foldl (step cd po) (inv, o) = (inv, o + (tails qs).length)
  | [], _, _, _, _, _, _, _ => by simp [tails]
  | q :: qs, i, o, inv, ho, ht, hbo, hbt => by
    rw [List.length_cons, List.range'_succ, List.foldl_cons]
    simp only [offsetsFrom] at ho
    rw [tails_cons] at ht hbt
    simp only [List.length_cons] at hbo
    have hel := encBytes_length q
    have hwl := word_length o
    have htl := List.length_append (as := encBytes q) (bs := tails qs)
    have hq : q.length ≤ pad32 q.length := by unfold pad32; omega
    have htl := List.length_append (as := encBytes q) (bs := tails qs)
    have hload : load cd (po + 32 * i) = o := load_word ho (by omega)
    have hht : At cd (po + o) (word q.length ++ ((q ++ List.replicate (pad32 q.length - q.length) 0) ++ tails qs)) := by
      unfold encBytes at ht; rwa [List.append_assoc] at ht
    have hptr : load cd (po + o) = q.length := load_word hht (by omega)
    have e1 : add po (32 * i) = po + 32 * i := add_small (by omega)
    have e2 : add po o = po + o := add_small (by omega)
    have e3 : add q.length 0x1f = q.length + 31 := add_small (by omega)
    have e4 : (q.length + 31) &&& 0xffffffe0 = pad32 q.length := by rw [and_align (by omega)]; rfl
    have e5 : add (pad32 q.length) 0x20 = pad32 q.length + 32 := add_small (by omega)
    have e6 : add o (pad32 q.length + 32) = o + (encBytes q).length := by rw [add_small (by omega), hel]; omega
    have hstep : step cd po (inv, o) i = (inv, o + (encBytes q).length) := by
      simp only [step, e1, hload, Nat.xor_self, Nat.or_zero, e2, hptr, e3, e4, e5, e6]
    rw [hstep, loop_reads cd po qs (i + 1) (o + (encBytes q).length) inv
      ((At.right ho).move (by rw [hwl]; omega)) ((At.right ht).move (by omega)) (by omega) (by omega)]
    simp only [tails_cons, List.length_append, Prod.mk.injEq, true_and]; omega

theorem items_read (cd : List Nat) (po : Nat) (hc : cd.length < 2 ^ 32) : ∀ (qs : List (List Nat)) (i o : Nat),
    At cd (po + 32 * i) (offsetsFrom o qs) → At cd (po + o) (tails qs) →
    po + 32 * i + 32 * qs.length < 2 ^ 32 → po + o + (tails qs).length < 2 ^ 32 →
    (List.range' i qs.length).mapM (item cd po) = some qs
  | [], _, _, _, _, _, _ => rfl
  | q :: qs, i, o, ho, ht, hbo, hbt => by
    rw [List.length_cons, List.range'_succ, List.mapM_cons]
    simp only [offsetsFrom] at ho
    rw [tails_cons] at ht hbt
    simp only [List.length_cons] at hbo
    have hel := encBytes_length q
    have hwl := word_length o
    have hq : q.length ≤ pad32 q.length := by unfold pad32; omega
    have htl := List.length_append (as := encBytes q) (bs := tails qs)
    have hload : load cd (po + 32 * i) = o := load_word ho (by omega)
    have hht : At cd (po + o) (word q.length ++ ((q ++ List.replicate (pad32 q.length - q.length) 0) ++ tails qs)) := by
      unfold encBytes at ht; rwa [List.append_assoc] at ht
    have hlen := hht.len (by simp only [List.length_append, word_length]; omega)
    simp only [List.length_append, word_length, List.length_replicate] at hlen
    have hptr : load cd (po + o) = q.length := load_word hht (by omega)
    have e1 : add po (32 * i) = po + 32 * i := add_small (by omega)
    have e2 : add po o = po + o := add_small (by omega)
    have e3 : add (po + o) 32 = po + o + 32 := add_small (by omega)
    have s1 : sub (sub cd.length po) 31 = cd.length - po - 31 := by
      rw [sub_small hc (by omega), sub_small (by omega) (by omega)]
    have s2 : sub cd.length q.length = cd.length - q.length := sub_small hc (by omega)
    have c1 : slt o (cd.length - po - 31) = true := by rw [slt_small (by omega) (by omega)]; simp; omega
    have c2 : slt (cd.length - q.length) (po + o + 32) = false := by rw [slt_small (by omega) (by omega)]; simp; omega
    have c3 : ¬ q.length > 0xffffffffffffffff := by omega
    have hitem : item cd po i = some q := by
      simp only [item, e1, hload, s1, c1, Bool.not_true, Bool.false_eq_true, ite_false, e2, hptr, c3, e3, s2, c2,
        Option.some.injEq]
      have h3 := At.right hht
      rw [word_length, List.append_assoc] at h3
      exact slice_at h3
    rw [hitem, items_read cd po hc qs (i + 1) (o + (encBytes q).length)
      ((At.right ho).move (by rw [hwl]; omega)) ((At.right ht).move (by omega)) (by omega) (by omega)]
    rfl

inductive Val where
  | bytes (bs : List Nat)
  | array (items : List Val)
deriving Inhabited

/-- What the router reads from the V4_SWAP input: `actions` and every `params[i]`, as values, or none where it reverts. -/
def routerDecode (cd : List Nat) (length : Nat) : Option (List Val) :=
  (decodeActionsRouterParams cd length).bind fun (ao, al, po, pl) =>
    ((List.range pl).mapM (item cd po)).map fun items => [.bytes (slice cd ao al), .array (items.map .bytes)]

/-- The router reads the ABI encoding of any `(actions, params)` as exactly those values, whatever bytes follow it in calldata, when the
calldata from it on is shorter than 2^32 bytes: every strict-encoding check passes, the length check passes, and each `params[i]` is the
`i`-th item. -/
theorem router_reads_the_encoding (a : List Nat) (ps : List (List Nat)) (rest : List Nat)
    (h : (encode a ps ++ rest).length < 2 ^ 32) :
    routerDecode (encode a ps ++ rest) (encode a ps).length = some [.bytes a, .array (ps.map .bytes)] := by
  have hea := encBytes_length a
  have hoff := offsetsFrom_length (32 * ps.length) ps
  have hlen : (encode a ps).length = 128 + pad32 a.length + 32 * ps.length + (tails ps).length := by
    simp only [encode, List.length_append, word_length, hea, hoff]; omega
  have ha : a.length ≤ pad32 a.length := by unfold pad32; omega
  have hc0 := h
  rw [List.length_append] at h
  generalize hcd : encode a ps ++ rest = cd
  have hc : cd.length < 2 ^ 32 := by rw [← hcd]; exact hc0
  have h0 : At cd 0 (encode a ps) := ⟨rest, by simp [← hcd]⟩
  unfold encode at h0
  have h1 := h0.right
  have h2 := h1.right
  simp only [word_length] at h1 h2
  have h2' : At cd 64 (word a.length ++ (a ++ (List.replicate (pad32 a.length - a.length) 0 ++
      (word ps.length ++ (offsetsFrom (32 * ps.length) ps ++ tails ps))))) := by
    unfold encBytes at h2; simp only [List.append_assoc] at h2; exact h2.move (by omega)
  have h3 := h2'.right
  simp only [word_length] at h3
  have h4 : At cd (96 + pad32 a.length) (word ps.length ++ (offsetsFrom (32 * ps.length) ps ++ tails ps)) := by
    have := h3.right.right
    simp only [List.length_replicate] at this
    exact this.move (by omega)
  have h5 := h4.right
  rw [word_length] at h5
  have h6 := h5.left
  have h7 := h5.right
  rw [hoff] at h7
  have l0 : load cd 0 = 0x40 := load_word h0 (by decide)
  have l1 : load cd 0x20 = pad32 a.length + 0x60 := by rw [load_word h1 (by omega)]; omega
  have l2 : load cd 0x40 = a.length := load_word h2' (by omega)
  have l3 : load cd (pad32 a.length + 0x60) = ps.length := load_word (h4.move (by omega)) (by omega)
  have m1 : a.length &&& 0xffffffff = a.length := and_mask (by omega)
  have m2 : add a.length 0x1f = a.length + 31 := add_small (by omega)
  have m3 : (a.length + 31) &&& 0xffffffe0 = pad32 a.length := by rw [and_align (by omega)]; rfl
  have m4 : add (pad32 a.length) 0x60 = pad32 a.length + 0x60 := add_small (by omega)
  have m5 : ps.length &&& 0xffffffff = ps.length := and_mask (by omega)
  have m6 : add (pad32 a.length + 0x60) 0x20 = 128 + pad32 a.length := by rw [add_small (by omega)]; omega
  have m7 : ps.length * 32 % M = 32 * ps.length := by rw [Nat.mod_eq_of_lt (small_lt_M (by omega))]; omega
  have m8 : (32 * ps.length + 31) / 32 = ps.length := by omega
  have hloop : (List.range ps.length).foldl (step cd (128 + pad32 a.length)) (0, 32 * ps.length) =
      (0, 32 * ps.length + (tails ps).length) := by
    rw [List.range_eq_range']
    exact loop_reads cd (128 + pad32 a.length) ps 0 (32 * ps.length) 0 (h6.move (by omega)) (h7.move (by omega)) (by omega) (by omega)
  have hitems : (List.range ps.length).mapM (item cd (128 + pad32 a.length)) = some ps := by
    rw [List.range_eq_range']
    exact items_read cd (128 + pad32 a.length) hc ps 0 (32 * ps.length) (h6.move (by omega)) (h7.move (by omega)) (by omega) (by omega)
  have m9 : add (128 + pad32 a.length) (32 * ps.length + (tails ps).length) = (encode a ps).length := by
    rw [add_small (by omega)]; omega
  have hs : slice cd 0x60 a.length = a := slice_at (h3.move (by omega))
  simp only [routerDecode, decodeActionsRouterParams, l0, l2, m1, m2, m3, m4, Nat.xor_self, l1, l3, m5, m6, m7, m8,
    hloop, m9, Nat.lt_irrefl, ite_false, Nat.or_zero, bne_self_eq_false, Bool.false_eq_true, Option.bind_some, hitems, Option.map_some, hs]

/-! ## Lensly's outer decode: `StepValue.arguments(INPUT)` -/

/-- A decoder: the values the ABI arguments of a layout (its list of ABI types) decode to, in order, or none when the input is not their
encoding. `StepValue.arguments` and the router's `abi.decode` are each one; the theorem holds for any. -/
abbrev Decoder := List String → Option (List Val)

/-- The ABI types of the describer's layout `INPUT` (V4SwapSteps.kt, `params("actions" to "bytes", "params" to "bytes[]")`). -/
def inputTypes : List String := ["bytes", "bytes[]"]

/-- An ABI type as `AbiTypes.parse` returns it (AbiType.kt): `DynamicBytes(canonical)` for `bytes` and `string`, `ArrayType(element,
length)`, and every other type (`AtomicType`, `TupleType`), which the layout `INPUT` does not hold (`parse_input`), as one case. -/
inductive AbiTy where
  | dynamicBytes (canonical : String)
  | array (element : AbiTy) (length : Option Nat)
  | other
deriving DecidableEq

/-- `canonical` of a type (AbiType.kt): `ArrayType` writes `element.canonical + "[" + (length?.toString() ?: "") + "]"`. -/
def AbiTy.canonical : AbiTy → String
  | .dynamicBytes c => c
  | .array e n => e.canonical ++ "[" ++ (match n with | some k => toString k | none => "") ++ "]"
  | .other => ""

def AbiTy.depth : AbiTy → Nat
  | .array e _ => e.depth + 1
  | _ => 0

/-- `AbiTypes.parse(text)` (AbiType.kt :72-76, with `Reader.type` :119-137 and `atomic` :150-162) on a text that does not start with
`(`: `atomic` reads the longest run of ASCII letters and digits and makes `bytes` and `string` a `DynamicBytes`; each `[` digits `]`
that follows wraps the type in an `ArrayType`, of no length when there are no digits; the text must be read to its end and equal the
type's canonical text. The other atomic words, a tuple and a fixed length are not modelled (`other`, refused): `parse_input` reads
only the two texts of `INPUT`, on which none of them is reached. -/
def parse (text : String) : Option AbiTy :=
  let cs := text.toList
  let word := cs.takeWhile fun c => c.isAlpha || c.isDigit
  let base : Option AbiTy :=
    if cs.head? = some '(' then none
    else if String.ofList word = "bytes" || String.ofList word = "string" then some (.dynamicBytes (String.ofList word)) else none
  let rec brackets (t : AbiTy) : List Char → Option (AbiTy × List Char)
    | '[' :: ']' :: r => let t' := AbiTy.array t none; if t'.depth > 8 then none else brackets t' r
    | '[' :: _ => none
    | r => some (t, r)
  match base with
  | none => none
  | some b => match brackets b (cs.drop word.length) with
    | some (t, []) => if t.canonical = text then some t else none
    | _ => none

/-- An ABI value as `AbiDecoder` returns it (AbiDecoder.kt `AbiValue`): a word, a bytes or string value, or the items of an array or
tuple. A word or a bytes value is modelled by what `hexBytesOrNull` reads from its `hex`, the one function both `peekBytes` and
`web3jValue` read it with. -/
inductive AbiVal where
  | word (bytes : Option (List Nat))
  | dynamic (bytes : Option (List Nat))
  | items (xs : List AbiVal)

/-- A web3j value as `web3jValue` builds it: `DynamicBytes(data)`, `Utf8String`, `DynamicArray(elements)`, and the others. -/
inductive W where
  | dynBytes (data : List Nat)
  | text (data : List Nat)
  | dynArray (elements : List W)
  | other

/-- `web3jValue(type, value)` (AbiDecoder.kt :199-218) on the types `parse` models: a `DynamicBytes` type takes a bytes value whose hex
reads (`hexBytesOrNull`), as `DynamicBytes` (or `Utf8String` for `string`, whose UTF-8 check is not modelled: `INPUT` holds no
`string`); an array of no length takes an `Items` value whose items each convert, as a `DynamicArray`; anything else is null. -/
def web3jValue : AbiTy → AbiVal → Option W
  | .dynamicBytes c, .dynamic (some d) => some (if c = "string" then .text d else .dynBytes d)
  | .array e none, .items xs => (xs.mapM (web3jValue e)).map .dynArray
  | _, _ => none

/-- `encodeSequence(types, values)` (AbiDecoder.kt :192-196): null unless there are as many values as types and each converts; then
the bytes web3j's `FunctionEncoder.encodeConstructor` writes for the converted values, `fe` (third-party; `hfe` below is its trust). -/
def encodeSequence (fe : List W → List Nat) (types : List AbiTy) (values : List AbiVal) : Option (List Nat) :=
  if types.length ≠ values.length then none
  else ((types.zip values).mapM fun (t, v) => web3jValue t v).map fe

/-- `StepValue.arguments(layout)` (StepLedger.kt :170-175) of a bytes value holding `inp`, on the ABI types `l` of its layout: the calldata
is four zero bytes and `inp`; `AbiDecoder.decode` (:75-93) parses each type (a type that does not parse throws, read as none), reads the
values with its `Reader` (`rd`, any function: its checks only refuse more) and returns them only when `encodeSequence` writes back exactly
the argument bytes `inp`; `CheckedArguments.of` (Checked.kt) then encodes the decoded params again with `AbiDecoder.encode` (:96-99, the
same parses and `encodeSequence`) and keeps them only when that equals `argumentsOf(calldata)` (EvmReview.kt: the bytes after the
selector, `inp`). The result is the values of the checked params, in order. -/
def arguments (fe : List W → List Nat) (rd : List AbiTy → List Nat → Option (List AbiVal)) (inp : List Nat) (l : List String) :
    Option (List AbiVal) := do
  let types ← l.mapM parse
  let values ← rd types inp
  guard (encodeSequence fe types values = some inp)
  let decoded := l.zip values
  let types' ← decoded.mapM fun (t, _) => parse t
  guard (encodeSequence fe types' (decoded.map (·.2)) = some inp)
  pure (decoded.map (·.2))

/-- A value as the describer reads it (`peekBytes`, `items`): the bytes `hexBytesOrNull` reads from a bytes value, or the items of an
array; anything else makes `peekBytes` or `items` throw, read as none. -/
def toVal : AbiVal → Option Val
  | .dynamic (some b) => some (.bytes b)
  | .items xs => (xs.mapM toVal).map .array
  | _ => none

/-- Lensly's decoder of the V4_SWAP input `inp`: `StepValue.arguments(INPUT)`, read as `Val`s. The describer calls it on `INPUT` only. -/
def lensly (fe : List W → List Nat) (rd : List AbiTy → List Nat → Option (List AbiVal)) (inp : List Nat) : Decoder := fun l =>
  if l = inputTypes then (arguments fe rd inp l).bind (·.mapM toVal) else none

/-- The router's decoder of the same input, followed in calldata by any bytes `rest`: `decodeActionsRouterParams` above. -/
def router (inp rest : List Nat) : Decoder := fun l =>
  if l = inputTypes then routerDecode (inp ++ rest) inp.length else none

theorem bytes_items :
    ∀ (xs : List AbiVal) (ws : List W), xs.mapM (web3jValue (.dynamicBytes "bytes")) = some ws →
      ∃ ps : List (List Nat), ws = ps.map .dynBytes ∧ xs.mapM toVal = some (ps.map Val.bytes)
  | [], ws, h => by
    simp only [List.mapM_nil, pure, Option.some.injEq] at h
    exact ⟨[], h.symm, rfl⟩
  | x :: xs, ws, h => by
    cases hr : xs.mapM (web3jValue (.dynamicBytes "bytes")) with
    | none => simp [List.mapM_cons, hr] at h
    | some ws' =>
      obtain ⟨ps, rfl, et⟩ := bytes_items xs ws' hr
      cases x with
      | dynamic b =>
        cases b with
        | some d =>
          simp [List.mapM_cons, hr, web3jValue] at h
          exact ⟨d :: ps, by simp [← h], by simp [List.mapM_cons, et, toVal]⟩
        | none => simp [List.mapM_cons, web3jValue] at h
      | word b => simp [List.mapM_cons, web3jValue] at h
      | items ys => simp [List.mapM_cons, web3jValue] at h

/-- The trusted spec of web3j's `FunctionEncoder.encodeConstructor` on the one shape `INPUT` converts to: for a `DynamicBytes` and a
`DynamicArray` of `DynamicBytes`, it writes their ABI encoding (FS-656 trusts web3j to write the ABI encoding of the shapes
`AbiTypes.parse` accepts). -/
def WritesTheAbi (fe : List W → List Nat) : Prop := ∀ a ps, fe [.dynBytes a, .dynArray (ps.map .dynBytes)] = encode a ps

def inputTys : List AbiTy := [.dynamicBytes "bytes", .array (.dynamicBytes "bytes") none]

/-- `AbiTypes.parse` reads the layout `INPUT` as `bytes` and an array of `bytes` of no fixed length. -/
theorem input_parses : inputTypes.mapM parse = some inputTys := by decide

/-- What `encodeSequence` accepts for `INPUT`: a bytes value and an array of bytes values, and the bytes it writes are their encoding. -/
theorem encoded_input (fe : List W → List Nat) (hfe : WritesTheAbi fe) (values : List AbiVal) (inp : List Nat)
    (h : encodeSequence fe inputTys values = some inp) :
    ∃ a ps, values.length = 2 ∧ values.mapM toVal = some [.bytes a, .array (ps.map Val.bytes)] ∧ inp = encode a ps := by
  match values with
  | [] | [_] | _ :: _ :: _ :: _ => simp [encodeSequence, inputTys] at h
  | [v0, v1] =>
    cases v0 with
    | dynamic b =>
      cases b with
      | some a =>
        cases v1 with
        | items xs =>
          cases hx : xs.mapM (web3jValue (.dynamicBytes "bytes")) with
          | none => simp [encodeSequence, inputTys, web3jValue, hx] at h
          | some ws =>
            obtain ⟨ps, rfl, et⟩ := bytes_items xs ws hx
            simp [encodeSequence, inputTys, web3jValue, hx, hfe a ps] at h
            exact ⟨a, ps, rfl, by simp [List.mapM_cons, toVal, et], h.symm⟩
        | word _ | dynamic _ => simp [encodeSequence, inputTys, web3jValue] at h
      | none => simp [encodeSequence, inputTys, web3jValue] at h
    | word _ | items _ => simp [encodeSequence, inputTys, web3jValue] at h

theorem arguments_input (fe : List W → List Nat) (rd : List AbiTy → List Nat → Option (List AbiVal)) (inp : List Nat)
    (args : List AbiVal) (h : arguments fe rd inp inputTypes = some args) : encodeSequence fe inputTys args = some inp := by
  simp only [arguments, bind, Option.bind_eq_some_iff, guard] at h
  obtain ⟨types, ht, values, -, _, hg, _, -, _, -, hp⟩ := h
  rw [input_parses, Option.some.injEq] at ht
  subst ht
  have he : encodeSequence fe inputTys values = some inp := by
    split at hg
    · assumption
    · simp [failure] at hg
  have h2 : values.length = 2 := by
    unfold encodeSequence at he
    split at he
    · simp at he
    · next hn => simp only [inputTys, List.length_cons, List.length_nil, Classical.not_not] at hn; omega
  have hz : (inputTypes.zip values).map (·.2) = values := by
    rw [List.map_snd_zip]; simp [inputTypes, h2]
  simp only [hz, pure, Option.some.injEq] at hp
  rw [← hp]; exact he

/-- For every V4_SWAP input that Lensly's outer decode reads at all, the router's `decodeActionsRouterParams` reads the same values: the
`same` hypothesis of V4SwapSteps.lean's `the_describer_pairs_each_action_with_the_routers_params`, for Lensly's decoder and the router's,
whatever the `Reader` returns and whatever bytes `rest` follow the input in the router's calldata, when the calldata from the input on is shorter than 2^32 bytes. -/
theorem lensly_reads_as_the_router (fe : List W → List Nat) (hfe : WritesTheAbi fe)
    (rd : List AbiTy → List Nat → Option (List AbiVal)) (inp rest : List Nat) (h : (inp ++ rest).length < 2 ^ 32) :
    ∀ l vs, lensly fe rd inp l = some vs → router inp rest l = some vs := by
  intro l vs hl
  unfold lensly at hl
  split at hl
  · next hi =>
    subst hi
    cases ha : arguments fe rd inp inputTypes with
    | none => simp [ha] at hl
    | some args =>
      obtain ⟨a, ps, -, ht, rfl⟩ := encoded_input fe hfe args inp (arguments_input fe rd inp args ha)
      simp only [ha, Option.bind_some, ht, Option.some.injEq] at hl
      simp only [router, ite_true]
      rw [router_reads_the_encoding a ps rest h, ← hl]
  · simp at hl

/-! ## The theorem this file instantiates, as V4SwapSteps.lean states it -/

/-- The texts this file shares with V4SwapSteps.lean, each of which must occur there exactly once: the values, the decoders, the `same`
hypothesis the theorem rests on, and the describer's layout, whose types are `inputTypes`. -/
def sharedTexts : List String := [
  "inductive Val where\n  | bytes (bs : List Nat)\n  | array (items : List Val)\nderiving Inhabited\n",
  "abbrev Decoder := List String → Option (List Val)\n",
  "    (same : ∀ l vs, dec l = some vs → rdec l = some vs) :\n",
  "    outer.describe dec = (dec (outer.input.map (·.2))).bind fun _ => (router d rdec).filter (·.length ≤ maxActions) := by\n",
  "def outer : Outer := ⟨[(\"actions\", \"bytes\"), (\"params\", \"bytes[]\")], 0, 1, [.tooMany, .countDiffers], 0⟩\n"]

/-- The types of the describer's layout `outer.input`, as the last shared text above writes it, are `inputTypes`. -/
theorem outer_types : [("actions", "bytes"), ("params", "bytes[]")].map (·.2) = inputTypes := rfl

/-! ## Source pins -/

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

def stepLedgerKt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepLedger.kt"
def v4SwapStepsKt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/V4SwapSteps.kt"
def checkedKt : String := "../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/Checked.kt"
def evmReviewKt : String := "../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/EvmReview.kt"
def abiDecoderKt : String := "../abi/src/main/kotlin/app/airvault/abi/AbiDecoder.kt"
def abiTypeKt : String := "../abi/src/main/kotlin/app/airvault/abi/AbiType.kt"
def parserLimitsKt : String := "../core/signer-api/src/main/kotlin/app/lensly/core/parse/ParserLimits.kt"
def ethSignRequestKt : String := "../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/EthSignRequest.kt"

def argumentsDecl : String := "\n".intercalate [
  "        fun arguments(layout: List<WhitelistParam>): List<Value>? {",
  "            val calldata = ByteArray(SELECTOR_BYTES) + peekBytes()",
  "            val decoded = AbiDecoder.decode(calldata, layout) as? CallDecode.Ok ?: return null",
  "            val checked = CheckedArguments.of(decoded.params, calldata) ?: return null",
  "            return checked.arguments.map { Value(ledger, it.value, topLevel = false, decodedFrom = this) }",
  "        }"
] ++ "\n"
def itemsDecl : String := "\n".intercalate [
  "        fun items(): List<Value> {",
  "            check(value is AbiValue.Items) { \"not a list\" }",
  "            return items",
  "        }"
] ++ "\n"
def decodeDecl : String := "\n".intercalate [
  "    fun decode(calldata: ByteArray, params: List<WhitelistParam>): CallDecode {",
  "        if (calldata.size < SELECTOR_BYTES) return CallDecode.Refused(LENGTH_REFUSAL)",
  "        val types = params.map { checkNotNull(AbiTypes.parse(it.type)) { \"param type ${it.type} is not canonical\" } }",
  "        val arguments = calldata.copyOfRange(SELECTOR_BYTES, calldata.size)",
  "        // Arguments of static types have one exact length. Dynamic ones are measured by their offsets and lengths instead.",
  "        if (types.none { it.dynamic } && arguments.size.toLong() != types.sumOf { it.headBytes }) {",
  "            return CallDecode.Refused(LENGTH_REFUSAL)",
  "        }",
  "        return try {",
  "            val values = Reader(arguments).sequence(types, base = 0)",
  "            if (encodeSequence(types, values)?.contentEquals(arguments) != true) {",
  "                CallDecode.Refused(CANONICAL_REFUSAL)",
  "            } else {",
  "                CallDecode.Ok(params.zip(values) { param, value -> DecodedParam(param, value) })",
  "            }",
  "        } catch (refusal: Refusal) {",
  "            CallDecode.Refused(refusal.reason)",
  "        }",
  "    }"
] ++ "\n"
def encodeDecl : String := "\n".intercalate [
  "    fun encode(decoded: List<DecodedParam>): ByteArray? {",
  "        val types = decoded.map { AbiTypes.parse(it.param.type) ?: return null }",
  "        return encodeSequence(types, decoded.map { it.value })",
  "    }"
] ++ "\n"
def encodeSequenceDecl : String := "\n".intercalate [
  "    private fun encodeSequence(types: List<AbiType>, values: List<AbiValue>): ByteArray? {",
  "        if (types.size != values.size) return null",
  "        val arguments = types.zip(values) { type, value -> web3jValue(type, value) ?: return null }",
  "        return Numeric.hexStringToByteArray(FunctionEncoder.encodeConstructor(arguments))",
  "    }"
] ++ "\n"
def web3jValueDecl : String := "\n".intercalate [
  "    private fun web3jValue(type: AbiType, value: AbiValue): Type<*>? = when (type) {",
  "        is AtomicType -> (value as? AbiValue.Word)?.let { hexBytesOrNull(it.hex) }?.takeIf {",
  "            it.size == WORD_BYTES && wordRefusal(type.canonical, it) == null",
  "        }?.let { wordValue(type.canonical, it) }",
  "        is DynamicBytes -> (value as? AbiValue.Dynamic)?.let { hexBytesOrNull(it.hex) }?.let { data ->",
  "            if (type.canonical == STRING) utf8TextOf(data)?.let(::Utf8String) else org.web3j.abi.datatypes.DynamicBytes(data)",
  "        }",
  "        is ArrayType -> (value as? AbiValue.Items)?.items?.let { items ->",
  "            val elements = items.map { web3jValue(type.element, it) ?: return null }",
  "            when (type.length) {",
  "                null -> DynamicArray(Type::class.java, elements)",
  "                elements.size -> FixedArray(elements)",
  "                else -> null",
  "            }",
  "        }",
  "        is TupleType -> (value as? AbiValue.Items)?.items?.takeIf { it.size == type.components.size }?.let { items ->",
  "            val fields = type.components.zip(items) { component, item -> web3jValue(component, item) ?: return null }",
  "            if (type.dynamic) DynamicStruct(fields) else StaticStruct(fields)",
  "        }",
  "    }"
] ++ "\n"
def hexBytesOrNullDecl : String := "\n".intercalate [
  "fun hexBytesOrNull(hex: String): ByteArray? {",
  "    if (hex.length % 2 != 0 || !hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null",
  "    return ByteArray(hex.length / 2) { hex.substring(2 * it, 2 * it + 2).toInt(16).toByte() }",
  "}"
] ++ "\n"
def parseDecl : String := "\n".intercalate [
  "    fun parse(text: String): AbiType? {",
  "        val reader = Reader(text)",
  "        val type = reader.type(depth = 0) ?: return null",
  "        return type.takeIf { reader.atEnd() && it.canonical == text }",
  "    }"
] ++ "\n"
def consumeDecl : String := "\n".intercalate [
  "        fun consume(c: Char): Boolean {",
  "            if (peek() != c) return false",
  "            pos++",
  "            return true",
  "        }"
] ++ "\n"
def typeDecl : String := "\n".intercalate [
  "        fun type(depth: Int): AbiType? {",
  "            if (depth > ParserLimits.MAX_ABI_DEPTH) return null",
  "            var type = (if (peek() == '(') tuple(depth) else atomic()) ?: return null",
  "            while (consume('[')) {",
  "                val start = pos",
  "                while (peek()?.let(::isDigit) == true) pos++",
  "                val digits = text.substring(start, pos)",
  "                val length = if (digits.isEmpty()) {",
  "                    null",
  "                } else {",
  "                    canonicalNumber(digits, 1, ParserLimits.MAX_ABI_ARRAY_LENGTH) ?: return null",
  "                }",
  "                if (!consume(']')) return null",
  "                if (length != null && (type.dynamic || type is TupleType)) return null",
  "                type = ArrayType(type, length)",
  "                if (type.depth > ParserLimits.MAX_ABI_DEPTH) return null",
  "            }",
  "            return type",
  "        }"
] ++ "\n"
def atomicDecl : String := "\n".intercalate [
  "        private fun atomic(): AbiType? {",
  "            val start = pos",
  "            while (peek()?.let { isLetter(it) || isDigit(it) } == true) pos++",
  "            val word = text.substring(start, pos)",
  "            return when {",
  "                word == \"address\" || word == \"bool\" -> AtomicType(word)",
  "                word == \"bytes\" || word == \"string\" -> DynamicBytes(word)",
  "                word.startsWith(\"uint\") && width(word.removePrefix(\"uint\")) -> AtomicType(word)",
  "                word.startsWith(\"int\") && width(word.removePrefix(\"int\")) -> AtomicType(word)",
  "                word.startsWith(\"bytes\") && canonicalNumber(word.removePrefix(\"bytes\"), 1, WORD_BYTES) != null -> AtomicType(word)",
  "                else -> null",
  "            }",
  "        }"
] ++ "\n"
def dynamicBytesDecl : String := "\n".intercalate [
  "class DynamicBytes(override val canonical: String) : AbiType {",
  "    override val dynamic: Boolean get() = true",
  "    override val headBytes: Long get() = WORD",
  "    override val depth: Int get() = 0",
  "}"
] ++ "\n"
def arrayTypeDecl : String := "\n".intercalate [
  "class ArrayType(val element: AbiType, val length: Int?) : AbiType {",
  "    override val canonical: String = element.canonical + \"[\" + (length?.toString() ?: \"\") + \"]\"",
  "    override val dynamic: Boolean = length == null || element.dynamic",
  "    override val headBytes: Long = if (length == null || element.dynamic) WORD else saturate(length.toLong() * element.headBytes)",
  "    override val depth: Int = element.depth + 1",
  "}"
] ++ "\n"
def paramsDecl : String := "\n".intercalate [
  "    private fun params(vararg fields: Pair<String, String>): List<WhitelistParam> =",
  "        fields.map { (name, type) -> WhitelistParam(name, type) }"
] ++ "\n"
def checkedDecl : String := "\n".intercalate [
  "class CheckedArguments private constructor(val arguments: List<DecodedParam>, val calldata: ByteArray) {",
  "    companion object {",
  "        /** The checked arguments of [calldata], or null when [arguments] do not encode back to exactly its argument bytes. */",
  "        fun of(arguments: List<DecodedParam>, calldata: ByteArray): CheckedArguments? =",
  "            if (AbiDecoder.encode(arguments)?.contentEquals(argumentsOf(calldata)) == true) CheckedArguments(arguments, calldata.copyOf()) else null",
  "    }",
  "}"
] ++ "\n"
def abiValueDecl : String := "\n".intercalate [
  "sealed interface AbiValue {",
  "    /** One static value, as its 32-byte word. */",
  "    data class Word(val hex: String) : AbiValue",
  "",
  "    /** The bytes of a bytes or string value. */",
  "    data class Dynamic(val hex: String) : AbiValue",
  "",
  "    /** The items of an array, or the fields of a tuple, in order. */",
  "    data class Items(val items: List<AbiValue>) : AbiValue",
  "}"
] ++ "\n"

def describeHead : String := "    fun describe(command: StepValue, input: StepValue, call: StepCall, periphery: Periphery): Step? {"
def reviewHead : String :=
  "    fun review(parsed: ParsedRequest, sender: String, derivationPath: String? = null): EvmReviewResult = try {"

/-- Every piece of Kotlin the model transcribes, with the file and the declaration it lies in (`none`: whole declarations). -/
def outerPins : List (String × Option String × String) := [
  -- The describer decodes its input with `INPUT` and nothing else.
  (v4SwapStepsKt, none, "    private val INPUT = params(\"actions\" to \"bytes\", \"params\" to \"bytes[]\")\n"),
  (v4SwapStepsKt, some describeHead, "        val values = input.arguments(INPUT) ?: return null\n"),
  (v4SwapStepsKt, none, paramsDecl),
  -- `arguments`, `lensly` and `toVal`.
  (stepLedgerKt, none, argumentsDecl),
  (stepLedgerKt, none,
    "        fun peekBytes(): ByteArray = checkNotNull(hexBytesOrNull((value as AbiValue.Dynamic).hex)) { \"not bytes\" }\n"),
  (stepLedgerKt, none, itemsDecl),
  (checkedKt, none, checkedDecl),
  (evmReviewKt, none,
    "internal fun argumentsOf(calldata: ByteArray): ByteArray = calldata.copyOfRange(minOf(SELECTOR_BYTES, calldata.size), calldata.size)\n"),
  -- `AbiVal`, `arguments`, `encodeSequence`, `web3jValue`.
  (abiDecoderKt, none, abiValueDecl),
  (abiDecoderKt, none, decodeDecl),
  (abiDecoderKt, none, encodeDecl),
  (abiDecoderKt, none, encodeSequenceDecl),
  (abiDecoderKt, none, web3jValueDecl),
  (abiDecoderKt, none, hexBytesOrNullDecl),
  -- `parse`, `AbiTy`, `canonical` and `depth`.
  (abiTypeKt, none, parseDecl),
  (abiTypeKt, none, "        fun atEnd(): Boolean = pos == text.length\n"),
  (abiTypeKt, none, "        fun peek(): Char? = text.getOrNull(pos)\n"),
  (abiTypeKt, none, consumeDecl),
  (abiTypeKt, none, typeDecl),
  (abiTypeKt, none, atomicDecl),
  (abiTypeKt, none, "        private fun isLetter(c: Char): Boolean = c in 'a'..'z' || c in 'A'..'Z'\n"),
  (abiTypeKt, none, "        private fun isDigit(c: Char): Boolean = c in '0'..'9'\n"),
  (abiTypeKt, none, dynamicBytesDecl),
  (abiTypeKt, none, arrayTypeDecl),
  (parserLimitsKt, none, "        const val MAX_ABI_DEPTH = 8\n"),
  -- The bound: the review refuses signed bytes above 64 KiB.
  (evmReviewKt, some reviewHead,
    "        if (request.signData.size > EthSignRequest.MAX_SIGN_DATA_BYTES) throw Refusal(SIGN_DATA_TOO_LARGE)\n"),
  (ethSignRequestKt, none, "        const val MAX_SIGN_DATA_BYTES = ParserLimits.MAX_SIGN_DATA_BYTES\n"),
  (parserLimitsKt, none, "        const val MAX_SIGN_DATA_BYTES = 64 * 1024\n")]

/-! Fails unless every pin holds, and unless each shared text occurs exactly once in V4SwapSteps.lean (and once here). -/
#eval show IO Unit from do
  for (file, within, snippet) in outerPins do
    match pinCheck file within snippet (← IO.FS.readFile file) with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/V4OuterDecode.lean proves."
  let theirs ← IO.FS.readFile "lean/V4SwapSteps.lean"
  let ours ← IO.FS.readFile "lean/V4OuterDecode.lean"
  for t in sharedTexts do
    unless (theirs.splitOn t).length == 2 do
      throw <| IO.userError s!"lean/V4SwapSteps.lean no longer holds exactly once:\n{t}which lean/V4OuterDecode.lean instantiates."
  for t in sharedTexts.take 2 do
    unless (ours.splitOn t).length == 2 do
      throw <| IO.userError s!"lean/V4OuterDecode.lean no longer defines, as V4SwapSteps.lean does:\n{t}"

end V4OuterDecode
