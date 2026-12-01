/-!
# FS-656 L1: the Bitcoin script text reads back to the signed script

`scriptText` (`chains/bitcoin/signer/.../BitcoinReview.kt`) shows the script of an output that is not shown as an address
(`BtcOutputScript.Raw`). A script that is exactly `OP_RETURN` followed by one canonical push shows `OP_RETURN ` and the hex text of
the pushed data, then the data in brackets when every byte is printable ASCII. Any other script shows the hex text of all its bytes, with no prefix.

This file proves that a reader who reads that text the way it is written gets back exactly the signed script (`read_scriptText`), and
that no two different scripts show the same text (`scriptText_injective`). `opReturn_not_hex` says the hex form never starts with
`OP_RETURN`, so the reader takes the right form.

Two Kotlin facts enter as arguments, not as axioms:
- `sp` stands for `singlePushData`. Its hypothesis `hsp` is the run-time `takeIf` of that function: a push is returned only when the
  script is exactly `OP_RETURN`, the canonical push prefix of the data's length, and the data.
- `prefixOf` stands for `canonicalPushPrefix`, and `asc` for the bracketed ASCII part, which is empty or starts with a space (`hasc`).

The hex digits are `HEX` and `hexText` of `Review.kt`, proved in `Hex.lean`. They are copied below with their Kotlin pinned again.

Check, from `islands/`: `lean lean/ScriptText.lean` (no output, exit 0). Core Lean 4 only; no Mathlib. A Lean file cannot import another,
so the hex definitions of `QuotedText.lean` are copied, and their Kotlin is pinned again at the end.
-/

set_option warningAsError true

/-! ## The hex text of bytes, as `Hex.lean` proves it -/

/-- `HEX` of `Review.kt`: the digit of each value from 0 to 15. -/
def hexTable : List Char := ['0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'a', 'b', 'c', 'd', 'e', 'f']

theorem hexTable_spells : hexTable = "0123456789abcdef".toList := rfl

/-- `HEX[n]` for `n < 16`. -/
def hexDigit (n : Nat) : Char := hexTable.getD n '0'

/-- The value a reader reads from one hex digit, `0`-`9`, `a`-`f` or `A`-`F`; none for any other character. -/
def digitVal (c : Char) : Option Nat :=
  if 48 ≤ c.toNat ∧ c.toNat ≤ 57 then some (c.toNat - 48)
  else if 97 ≤ c.toNat ∧ c.toNat ≤ 102 then some (c.toNat - 87)
  else if 65 ≤ c.toNat ∧ c.toNat ≤ 70 then some (c.toNat - 55)
  else none

theorem digitVal_hexDigit : ∀ n, n < 16 → digitVal (hexDigit n) = some n := by decide

/-- The two digits `hexText` writes for a byte `b < 256`: the high digit, then the low one. -/
def byteHex (b : Nat) : List Char := [hexDigit (b / 16 % 16), hexDigit (b % 16)]

/-- `hexText(bytes)`: the two digits of each byte, the first byte first. -/
def hexText : List Nat → List Char
  | [] => []
  | b :: bs => byteHex b ++ hexText bs

/-- The bytes a reader reads from hex text: two digits a byte, the high digit first. None when a character is not a digit or the count is odd. -/
def readHex : List Char → Option (List Nat)
  | [] => some []
  | [_] => none
  | h :: l :: rest => do
    let hi ← digitVal h
    let lo ← digitVal l
    let bs ← readHex rest
    return (hi * 16 + lo) :: bs

theorem readHex_pair (hi lo : Nat) (hhi : hi < 16) (hlo : lo < 16) (rest : List Char) :
    readHex (hexDigit hi :: hexDigit lo :: rest) = (readHex rest).map (fun bs => (hi * 16 + lo) :: bs) := by
  rw [readHex, digitVal_hexDigit hi hhi, digitVal_hexDigit lo hlo]
  cases readHex rest <;> rfl

/-- What the review shows is what is signed: reading the hex text of any bytes gives back those bytes. -/
theorem read_hexText (bs : List Nat) (h : ∀ b ∈ bs, b < 256) : readHex (hexText bs) = some bs := by
  induction bs with
  | nil => rfl
  | cons b rest ih =>
    have hb : b < 256 := h b (by simp)
    have hrest : readHex (hexText rest) = some rest := ih fun c hc => h c (by simp [hc])
    have hsum : b / 16 % 16 * 16 + b % 16 = b := by omega
    show readHex (hexDigit (b / 16 % 16) :: hexDigit (b % 16) :: hexText rest) = some (b :: rest)
    rw [readHex_pair (b / 16 % 16) (b % 16) (by omega) (by omega) (hexText rest), hrest, hsum]
    rfl

/-! ## A number, then a space and more: the reader takes the number up to the first space -/

/-- The reader's number text: everything before the first space. -/
def beforeSpace (l : List Char) : List Char := l.takeWhile (fun c => c != ' ')

theorem beforeSpace_suffix (a s : List Char) (ha : ' ' ∉ a) : beforeSpace (a ++ ' ' :: s) = a := by
  unfold beforeSpace
  rw [List.takeWhile_append_of_pos (fun x hx => by
    have : x ≠ ' ' := fun e => ha (e ▸ hx)
    simpa using this)]
  simp

/-- Hex text never holds a space. -/
theorem hexDigit_ne_space : ∀ n, n < 16 → hexDigit n ≠ ' ' := by decide

theorem hexText_no_space (bs : List Nat) : ' ' ∉ hexText bs := by
  induction bs with
  | nil => simp [hexText]
  | cons b rest ih =>
    simp only [hexText, byteHex, List.cons_append, List.nil_append, List.mem_cons, not_or]
    exact ⟨fun e => hexDigit_ne_space _ (by omega) e.symm, fun e => hexDigit_ne_space _ (by omega) e.symm, ih⟩

/-! ## The Bitcoin script text with the OP_RETURN form -/

def opReturnWord : List Char := ['O', 'P', '_', 'R', 'E', 'T', 'U', 'R', 'N']

/-- `scriptText`: `sp` stands for `singlePushData`; the `(ascii)` part is any suffix `asc`. -/
def scriptText (sp : List Nat → Option (List Nat)) (asc : List Nat → List Char) (s : List Nat) : List Char :=
  match sp s with
  | some d => if d.isEmpty then hexText s else opReturnWord ++ ' ' :: (hexText d ++ asc d)
  | none => hexText s

def readScript (prefixOf : Nat → List Nat) (t : List Char) : Option (List Nat) :=
  if opReturnWord.isPrefixOf t then
    (readHex (beforeSpace (t.drop (opReturnWord.length + 1)))).map (fun d => [0x6a] ++ prefixOf d.length ++ d)
  else readHex t

theorem opReturn_not_hex (bs : List Nat) : opReturnWord.isPrefixOf (hexText bs) = false := by
  cases bs with
  | nil => rfl
  | cons b rest =>
    have hlt : b / 16 % 16 < 16 := by omega
    have : hexDigit (b / 16 % 16) ≠ 'O' := by
      generalize b / 16 % 16 = n at hlt
      revert n; decide
    simp only [opReturnWord, hexText, byteHex, List.cons_append, List.isPrefixOf, beq_iff_eq, Bool.and_eq_false_imp]
    intro h; exact absurd h.symm this

theorem read_scriptText (sp : List Nat → Option (List Nat)) (asc : List Nat → List Char) (prefixOf : Nat → List Nat)
    (hsp : ∀ s d, sp s = some d → s = [0x6a] ++ prefixOf d.length ++ d)
    (hasc : ∀ d, asc d = [] ∨ ∃ r, asc d = ' ' :: r)
    (s : List Nat) (hs : ∀ b ∈ s, b < 256) : readScript prefixOf (scriptText sp asc s) = some s := by
  unfold scriptText
  cases hd : sp s with
  | none => simp [readScript, opReturn_not_hex, read_hexText _ hs]
  | some d =>
    have hseq := hsp s d hd
    have hdlt : ∀ b ∈ d, b < 256 := fun b hb => hs b (by rw [hseq]; simp [hb])
    by_cases he : d.isEmpty
    · simp [he, readScript, opReturn_not_hex, read_hexText _ hs]
    · have hbs : beforeSpace (hexText d ++ asc d) = hexText d := by
        rcases hasc d with h0 | ⟨r, hr⟩
        · rw [h0, List.append_nil]
          unfold beforeSpace
          have h := List.takeWhile_append_of_pos (p := fun c => c != ' ') (l₂ := []) (fun x hx => by
            have : x ≠ ' ' := fun e => hexText_no_space d (e ▸ hx)
            simpa using this)
          simpa using h
        · rw [hr]; exact beforeSpace_suffix _ _ (hexText_no_space d)
      simp only [he, Bool.false_eq_true, ite_false]
      simp [readScript, opReturnWord, List.isPrefixOf, hbs, read_hexText _ hdlt, hseq]

/-- Two different scripts never show the same text. -/
theorem scriptText_injective (sp : List Nat → Option (List Nat)) (asc : List Nat → List Char) (prefixOf : Nat → List Nat)
    (hsp : ∀ s d, sp s = some d → s = [0x6a] ++ prefixOf d.length ++ d)
    (hasc : ∀ d, asc d = [] ∨ ∃ r, asc d = ' ' :: r)
    (s t : List Nat) (hs : ∀ b ∈ s, b < 256) (ht : ∀ b ∈ t, b < 256)
    (h : scriptText sp asc s = scriptText sp asc t) : s = t := by
  have h1 := read_scriptText sp asc prefixOf hsp hasc s hs
  have h2 := read_scriptText sp asc prefixOf hsp hasc t ht
  rw [h] at h1
  exact Option.some.inj (h1.symm.trans h2)

/-! ## The Kotlin the definitions above transcribe -/

/-- Each file, and the lines of it that a definition above transcribes. -/
def transcribed : List (String × String) := [
  ("../core/model/src/main/kotlin/app/airvault/core/model/Review.kt", r#"private const val HEX = "0123456789abcdef"
"#),
  ("../core/model/src/main/kotlin/app/airvault/core/model/Review.kt", r#"fun hexText(bytes: ByteArray): String {
    val text = CharArray(2 * bytes.size)
    for ((index, byte) in bytes.withIndex()) {
        val b = byte.toInt()
        text[2 * index] = HEX[(b shr 4) and 15]
        text[2 * index + 1] = HEX[b and 15]
    }
    return String(text)
}
"#),
  ("../core/signer-api/src/main/kotlin/app/lensly/core/wallet/Hex.kt", r#"fun ByteArray.toHex(): String = hexText(this)
"#),
  ("../chains/bitcoin/signer/src/main/kotlin/app/airvault/chains/bitcoin/signer/BitcoinReview.kt", r#"internal fun scriptText(script: ByteArray): String {
    val pushed = singlePushData(script)
    if (pushed == null || pushed.isEmpty()) return script.toHex()
    val hex = "OP_RETURN ${pushed.toHex()}"
    return if (pushed.all { it.toInt() in ASCII_PRINTABLE }) "$hex (${String(pushed, Charsets.US_ASCII)})" else hex
}
"#),
  ("../chains/bitcoin/signer/src/main/kotlin/app/airvault/chains/bitcoin/signer/BitcoinReview.kt", r#"        data?.takeIf { script.contentEquals(byteArrayOf(OP_RETURN_OPCODE) + canonicalPushPrefix(it.size) + it) }
"#),
  ("../chains/bitcoin/signer/src/main/kotlin/app/airvault/chains/bitcoin/signer/BitcoinReview.kt", r#"private const val OP_RETURN_OPCODE: Byte = 0x6a
"#),
  ("../chains/bitcoin/signer/src/main/kotlin/app/airvault/chains/bitcoin/signer/BitcoinReview.kt", r#"private fun scriptRow(field: BtcSignedField.OutputScript, output: BtcReviewOutput, chain: ChainId): ReviewRow = when (val paid = field.paid) {
    is BtcOutputScript.Raw -> ReviewRow("Script", DisplayValue.Text(scriptText(paid.script.toByteArray())), outputField(output.index, "script"))
    is BtcOutputScript.Paid -> ReviewRow(
        "Address",
        DisplayValue.Address(chain, paid.address),
"#)]

/- Fails the check when a Kotlin file no longer contains, verbatim, the lines proved above: a change to any of them must change its
transcription here, and then its proof must still go through. -/
#eval show IO Unit from do
  for (file, kotlin) in transcribed do
    let source ← IO.FS.readFile file
    unless (source.splitOn kotlin).length > 1 do
      throw <| IO.userError s!"{file} no longer contains these lines, which lean/ScriptText.lean proves:\n{kotlin}"
