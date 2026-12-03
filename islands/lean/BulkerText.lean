/-!
# FS-660 property 2: the market and action names of a Compound V3 bulker line (#2565)

Two displays of `chains/evm/signer/.../registry/Display.kt` name a word of a Compound V3 bulker call:

- `Display.CompoundMarketSymbol` shows a market address by the symbol `ProtocolSteps.compoundMarket` finds for it on the call's
  network, such as cWETHv3, and fails (a describer error, which shows the call as unreadable) for a market Lensly does not know.
- `Display.BulkerAction` shows an action word as `BulkerSteps.actionLabel` names it: its ASCII name when the word is a name
  (`actionName`: printable ASCII bytes, then zero bytes), and otherwise `0x` and its 64 hex digits.

Proved, for every network and every two addresses: two markets Lensly knows on one network never show the same symbol
(`marketSymbol_injective`). Proved, for every two 32-byte words: two words never show the same action label (`actionLabel_injective`).
A name is at most 32 characters and the hex form is 66, so the two forms never meet; a name gives back its word, as the word is the
name's bytes and then zero bytes up to 32; and the hex form shows every digit of the word.

Trusted, not modelled: Kotlin's `Map.get` on `mapOf` gives the value of the pair whose key equals the one asked for (`Pair` equality,
of a `Long` and a `String`), and the keys of `COMPOUND_MARKETS` are distinct (`markets_keys_distinct`), so it is that pair's;
`String(bytes, US_ASCII)` reads bytes 0x20 to 0x7e as the characters with those codes; `takeWhile`, `drop`, `any` and `isEmpty` are
the list functions below, and `(it.toInt() and 0xff)` and `it != 0.toByte()` read a byte as its unsigned value; `substring(…)
.toInt(16)` of two hex digits is their value (`hexVal`), and `HEX[(b shr 4) and 15]` and `HEX[b and 15]` are the high and low digits
of the byte `b` (`byteHex`). The decoder reads an atomic word as 32 bytes (`slice(at, WORD_BYTES)`, which gives `WORD_BYTES` bytes)
and writes it with `toHex` (FS-656), which is `hexText`; `peekHex` gives that text.

The last command of this file reads the Kotlin files and fails unless each transcribed piece occurs exactly once outside comments,
inside the declaration it transcribes (`pinCheck`, #2328). The market table and the ASCII bounds are rendered from the definitions
the proofs use.

Check, from `islands/`: `lean lean/BulkerText.lean`. Core Lean 4 only (`scripts/ci/run-step.sh` pins the release); no Mathlib.
-/

set_option warningAsError true

abbrev Text := List Char

/-! ## The market symbol -/

/-- `COMPOUND_MARKETS`: each market by network and address, with its symbol and base token. -/
def compoundMarkets : List ((Nat × String) × String × String) :=
  [((1, "0xc3d688b66703497daa19211eedff47f25384cdc3"), "cUSDCv3", "0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48"),
   ((1, "0xa17581a9e3356d9a858b789d68b4d866e593ae94"), "cWETHv3", "0xc02aaa39b223fe8d0a0e5c4f27ead9083c756cc2"),
   ((10, "0x2e44e174f7d53f0212823acc11c01a11d58c5bcb"), "cUSDCv3", "0x0b2c639c533813f4aa9d7837caf62653d097ff85"),
   ((137, "0xf25212e676d1f7f89cd72ffee66158f541246445"), "cUSDCv3", "0x2791bca1f2de4661ed88a30c99a7a9449aa84174"),
   ((8453, "0xb125e6687d4313864e53df431d5425969c15eb2f"), "cUSDCv3", "0x833589fcd6edb6e08f4c7c32d4f71b54bda02913"),
   ((42161, "0x9c4ec768c28520b50860ea7a15bd7213a9ff58bf"), "cUSDCv3", "0xaf88d065e77c8cc2239327c5edb3a432268e5831")]

/-- No two pairs of `COMPOUND_MARKETS` have one key, so `mapOf` keeps every pair, and `get` gives the value of the pair with the key. -/
theorem markets_keys_distinct : (compoundMarkets.map (·.1)).Nodup := by decide

/-- `compoundMarket(chainId, comet)`: the symbol and base token of the market with that key, or none (Kotlin's `null`). -/
def compoundMarket (chain : Nat) (comet : String) : Option (String × String) :=
  (compoundMarkets.find? (fun e => e.1 == (chain, comet))).map (·.2)

/-- What `Display.CompoundMarketSymbol` shows for the market `comet` on the network `chain`; none where `requireNotNull` throws. -/
def marketSymbol (chain : Nat) (comet : String) : Option String := (compoundMarket chain comet).map (·.1)

/-- On one network, the markets of the table have distinct symbols. -/
theorem table_symbols_distinct : ∀ e ∈ compoundMarkets, ∀ f ∈ compoundMarkets, e.1.1 = f.1.1 → e.2.1 = f.2.1 → e.1.2 = f.1.2 := by
  decide

/-- A symbol the display shows is that of a pair of the table with the key asked for. -/
theorem marketSymbol_some (chain : Nat) (comet s : String) (h : marketSymbol chain comet = some s) :
    ∃ e ∈ compoundMarkets, e.1 = (chain, comet) ∧ e.2.1 = s := by
  unfold marketSymbol compoundMarket at h
  cases hf : compoundMarkets.find? (fun e => e.1 == (chain, comet)) with
  | none => rw [hf] at h; cases h
  | some e =>
    rw [hf] at h
    refine ⟨e, List.mem_of_find?_eq_some hf, ?_, ?_⟩
    · simpa using List.find?_some hf
    · simpa using h

/-- `Display.CompoundMarketSymbol`: two markets that show the same symbol on one network are one market. -/
theorem marketSymbol_injective (chain : Nat) (a b s : String) (ha : marketSymbol chain a = some s) (hb : marketSymbol chain b = some s) :
    a = b := by
  obtain ⟨e, he, hek, hes⟩ := marketSymbol_some chain a s ha
  obtain ⟨f, hf, hfk, hfs⟩ := marketSymbol_some chain b s hb
  have := table_symbols_distinct e he f hf (by rw [hek, hfk]) (hes.trans hfs.symm)
  rw [hek, hfk] at this
  exact this

/-! ## Hex text, as `TokenText.lean` has it -/

/-- `HEX` of `Review.kt`: the digit of each value from 0 to 15. -/
def hexTable : List Char := ['0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'a', 'b', 'c', 'd', 'e', 'f']

/-- `HEX[n]` for `n < 16`. -/
def hexDigit (n : Nat) : Char := hexTable.getD n '0'

/-- The value a reader reads from one hex digit, `0`-`9`, `a`-`f` or `A`-`F`; none for any other character. -/
def hexVal (c : Char) : Option Nat :=
  if 48 ≤ c.toNat ∧ c.toNat ≤ 57 then some (c.toNat - 48)
  else if 97 ≤ c.toNat ∧ c.toNat ≤ 102 then some (c.toNat - 87)
  else if 65 ≤ c.toNat ∧ c.toNat ≤ 70 then some (c.toNat - 55)
  else none

theorem hexVal_hexDigit : ∀ n, n < 16 → hexVal (hexDigit n) = some n := by decide

/-- The two digits `hexText` writes for a byte `b < 256`: the high digit, then the low one. -/
def byteHex (b : Nat) : List Char := [hexDigit (b / 16 % 16), hexDigit (b % 16)]

/-- `hexText(bytes)`: the two digits of each byte, the first byte first. -/
def hexText : List Nat → List Char
  | [] => []
  | b :: bs => byteHex b ++ hexText bs

/-- `hexBytesOrNull(hex)`: two digits a byte, the high digit first; none when a character is not a digit or the count is odd. -/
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

/-- Reading the hex text of any bytes gives back those bytes. -/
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

/-! ## The action label -/

def asciiFrom : Nat := 0x20
def asciiTo : Nat := 0x7e
def wordBytes : Nat := 32

/-- `actionName` on the bytes `hexBytesOrNull` reads: the name in an action word, as the ASCII codes of its bytes, or none when the
word is not a name. -/
def actionName (bytes : List Nat) : Option (List Nat) :=
  let name := bytes.takeWhile (· != 0)
  if name.isEmpty || name.any (fun b => !(asciiFrom ≤ b && b ≤ asciiTo)) then none
  else if (bytes.drop name.length).any (· != 0) then none
  else some name

/-- `actionLabel(word)` of the word `w` (its hex text): the name, as the characters of its codes, or `0x` and the word. -/
def actionLabel (w : Text) : Text :=
  match (readHex w).bind actionName with
  | some name => name.map Char.ofNat
  | none => '0' :: 'x' :: w

/-- A name `actionName` reads is the word's bytes up to the first zero, every later byte is zero, and each of its bytes is at most
`asciiTo`. -/
theorem actionName_some {w c : List Nat} (h : actionName w = some c) :
    w = c ++ List.replicate (w.length - c.length) 0 ∧ ∀ b ∈ c, b ≤ asciiTo := by
  unfold actionName at h
  dsimp only at h
  obtain ⟨t, ht⟩ := List.takeWhile_prefix (p := (· != 0)) (l := w)
  have hd : w.drop (w.takeWhile (· != 0)).length = t := by
    calc w.drop (w.takeWhile (· != 0)).length
        = (w.takeWhile (· != 0) ++ t).drop (w.takeWhile (· != 0)).length := by rw [ht]
      _ = t := List.drop_left
  have hl : w.length = (w.takeWhile (· != 0)).length + t.length := by
    calc w.length = (w.takeWhile (· != 0) ++ t).length := by rw [ht]
      _ = _ := List.length_append
  split at h
  · cases h
  rename_i hn
  split at h
  · cases h
  rename_i hz
  injection h with h
  subst h
  rw [hd] at hz
  have hr : t = List.replicate t.length 0 := by
    rw [List.eq_replicate_iff]
    refine ⟨rfl, fun b hb => ?_⟩
    simp only [List.any_eq_true, bne_iff_ne, ne_eq, not_exists, not_and, Decidable.not_not] at hz
    exact hz b hb
  refine ⟨by rw [hl, Nat.add_sub_cancel_left, ← hr, ht], fun b hb => ?_⟩
  simp only [Bool.or_eq_true, List.any_eq_true, Bool.not_eq_eq_eq_not, Bool.not_true, Bool.and_eq_false_imp,
    decide_eq_true_eq, decide_eq_false_iff_not, not_or, not_exists, not_and] at hn
  exact Decidable.byContradiction fun h2 => hn.2 b hb (fun _ => h2)

/-- The character of each code up to `asciiTo` has that code. -/
theorem ofNat_toNat_ascii : ∀ n, n ≤ asciiTo → (Char.ofNat n).toNat = n := by decide

/-- Two names whose characters are the same are the same codes. -/
theorem names_injective : ∀ (a b : List Nat), (∀ x ∈ a, x ≤ asciiTo) → (∀ x ∈ b, x ≤ asciiTo) →
    a.map Char.ofNat = b.map Char.ofNat → a = b
  | [], [], _, _, _ => rfl
  | [], _ :: _, _, _, h => by simp at h
  | _ :: _, [], _, _, h => by simp at h
  | x :: a, y :: b, ha, hb, h => by
    simp only [List.map_cons, List.cons.injEq] at h
    have hx := ofNat_toNat_ascii x (ha x (by simp))
    have hy := ofNat_toNat_ascii y (hb y (by simp))
    have hxy : x = y := by rw [← hx, ← hy, h.1]
    rw [hxy, names_injective a b (fun z hz => ha z (by simp [hz])) (fun z hz => hb z (by simp [hz])) h.2]

/-- `Display.BulkerAction`: two 32-byte words never show the same action label. -/
theorem actionLabel_injective (bs cs : List Nat) (hb : Bytes bs) (hc : Bytes cs) (hbl : bs.length = wordBytes)
    (hcl : cs.length = wordBytes) (h : actionLabel (hexText bs) = actionLabel (hexText cs)) : bs = cs := by
  unfold actionLabel at h
  rw [read_hexText bs hb, read_hexText cs hc] at h
  simp only [Option.bind_some] at h
  cases hn : actionName bs with
  | some n =>
    obtain ⟨hn1, hn2⟩ := actionName_some hn
    cases hm : actionName cs with
    | some m =>
      obtain ⟨hm1, hm2⟩ := actionName_some hm
      rw [hn, hm] at h
      have hnm := names_injective n m hn2 hm2 h
      rw [hn1, hm1, hbl, hcl, hnm]
    | none =>
      rw [hn, hm] at h
      have := congrArg List.length h
      have hle : n.length ≤ bs.length := by rw [hn1]; simp
      simp only [List.length_map, List.length_cons, hexText_length] at this
      omega
  | none =>
    cases hm : actionName cs with
    | some m =>
      obtain ⟨hm1, _⟩ := actionName_some hm
      rw [hn, hm] at h
      have := congrArg List.length h
      have hle : m.length ≤ cs.length := by rw [hm1]; simp
      simp only [List.length_map, List.length_cons, hexText_length] at this
      omega
    | none =>
      rw [hn, hm] at h
      exact hexText_injective bs cs hb hc (List.cons.inj (List.cons.inj h).2).2

/-! ## Checked examples -/

/- The bulker's own constant names the action, and a word that is not a name shows its hex. -/
example : actionLabel (hexText ("ACTION_SUPPLY_ASSET".toList.map Char.toNat ++ List.replicate 13 0)) =
    "ACTION_SUPPLY_ASSET".toList := by decide
example : actionLabel (hexText (List.replicate 31 0 ++ [1])) = ('0' :: 'x' :: List.replicate 62 '0') ++ ['0', '1'] := by decide
example : marketSymbol 1 "0xa17581a9e3356d9a858b789d68b4d866e593ae94" = some "cWETHv3" := by decide

/-! ## The Kotlin the definitions above transcribe -/

def protocolStepsKt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/ProtocolSteps.kt"
def bulkerStepsKt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/BulkerSteps.kt"
def displayKt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/Display.kt"
def stepLedgerKt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepLedger.kt"
def abiDecoderKt : String := "../abi/src/main/kotlin/app/airvault/abi/AbiDecoder.kt"
def reviewKt : String := "../core/model/src/main/kotlin/app/airvault/core/model/Review.kt"
def hexKt : String := "../core/signer-api/src/main/kotlin/app/lensly/core/wallet/Hex.kt"

def lines (ls : List String) : String := String.join (ls.map (· ++ "\n"))

/-- `COMPOUND_MARKETS`, rendered from `compoundMarkets`. -/
def marketsText : String :=
  lines (["    private val COMPOUND_MARKETS: Map<Pair<Long, String>, CompoundMarket> = mapOf("] ++
    compoundMarkets.map (fun ((c, a), sym, base) =>
      "        (" ++ toString c ++ "L to \"" ++ a ++ "\") to CompoundMarket(\"" ++ sym ++ "\", \"" ++ base ++ "\"),") ++ ["    )"])

/-- A byte as Kotlin's `0x` hex literal of two digits. -/
def hex2 (n : Nat) : String := "0x" ++ String.ofList [hexDigit (n / 16 % 16), hexDigit (n % 16)]

/-- Each file, and the lines of it that a definition above transcribes. -/
def transcribed : List (String × String) := [
  (protocolStepsKt, marketsText),
  (protocolStepsKt, "    internal class CompoundMarket(val symbol: String, val base: String)\n"),
  (protocolStepsKt, "    internal fun compoundMarket(chainId: Long, comet: String): CompoundMarket? = COMPOUND_MARKETS[chainId to comet]\n"),
  (displayKt, r#"    class CompoundMarketSymbol(private val call: StepCall) : Identifying {
        override fun text(value: StepValue): String =
            requireNotNull(ProtocolSteps.compoundMarket(call.chainId, value.peekAddress())) { "not a known market" }.symbol
    }
"#),
  (displayKt, r#"    object BulkerAction : Identifying {
        override fun text(value: StepValue): String = BulkerSteps.actionLabel(value.peekHex())
    }
"#),
  (bulkerStepsKt, s!"    private const val ASCII_FROM = {hex2 asciiFrom}\n"),
  (bulkerStepsKt, s!"    private const val ASCII_TO = {hex2 asciiTo}\n"),
  (bulkerStepsKt, "    internal fun actionLabel(word: String): String = actionName(word) ?: \"0x$word\"\n"),
  (bulkerStepsKt,
    "    private fun actionName(word: String): String? {\n" ++
    "        val bytes = hexBytesOrNull(word) ?: return null\n" ++
    "        val name = bytes.takeWhile { it != 0.toByte() }.toByteArray()\n" ++
    "        if (name.isEmpty() || name.any { (it.toInt() and 0xff) !in ASCII_FROM..ASCII_TO }) return null\n" ++
    "        if (bytes.drop(name.size).any { it != 0.toByte() }) return null\n" ++
    "        return String(name, Charsets.US_ASCII)\n    }\n"),
  (stepLedgerKt, "        fun peekHex(): String = (value as AbiValue.Word).hex\n"),
  (abiDecoderKt, s!"    private const val WORD_BYTES = {wordBytes}\n"),
  (abiDecoderKt, "                    val word = slice(at, WORD_BYTES)\n"),
  (abiDecoderKt, "                    AbiValue.Word(word.toHex())\n"),
  (abiDecoderKt, r#"fun hexBytesOrNull(hex: String): ByteArray? {
    if (hex.length % 2 != 0 || !hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
    return ByteArray(hex.length / 2) { hex.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
}
"#),
  (hexKt, "fun ByteArray.toHex(): String = hexText(this)\n"),
  (reviewKt, "private const val HEX = \"" ++ String.ofList hexTable ++ "\"\n"),
  (reviewKt, r#"fun hexText(bytes: ByteArray): String {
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
  [("                    val word = slice(at, WORD_BYTES)", "        private fun value(type: AbiType, at: Long): AbiValue {"),
   ("                    AbiValue.Word(word.toHex())", "        private fun value(type: AbiType, at: Long): AbiValue {")]

/- Fails the check unless each piece transcribed above occurs exactly once outside comments in its file, inside the declaration
it transcribes (`pinCheck`, #2328): a change to any of it must change its transcription here, and then its proof must still go
through, and a stray copy in a comment or in another declaration does not satisfy it. -/
#eval show IO Unit from do
  for (file, text) in transcribed do
    let within := pinWithin.lookup (text.splitOn "\n" |>.headD "")
    match pinCheck file within text (← IO.FS.readFile file) with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/BulkerText.lean proves."
