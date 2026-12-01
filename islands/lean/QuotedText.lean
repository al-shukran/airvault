/-!
# FS-656 T9: the typed-data string text reads back to the signed string

`quotedOrHex` (`chains/evm/signer/.../EvmTypedReview.kt`) shows a string of typed data in straight double quotes when
`isPrintableText` accepts it, with its backslash, line breaks, tab and the U+2028 and U+2029 separators escaped
(`printableEscaped`). Otherwise it shows `0x` and the hex text of the string's UTF-8 bytes (`utf8Hex`, which calls `toHex()`,
that is `hexText` of `core/model/.../Review.kt`, proved in `Hex.lean`).

This file proves that a reader who reads the text the way it is written gets back exactly the string (`read_quoted`), or
exactly its UTF-8 bytes (`read_hex_branch`), and that no two different strings show the same text (`quotedOrHex_injective`).
`forms_disjoint` says the quoted form starts with a quote and the hex form with `0`; the injectivity proof needs that fact.

`typedText` adds the text of the empty typed string, `(empty)` (the `TextValue` branch of `EvmTypedReview.kt`), to these forms:
`empty_not_other` and `typedText_injective` show that no other string shows that text.

The printable test is kept abstract: `printable` stands for `isPrintableText` (`core/model/.../Printable.kt:46`), a predicate on
the whole string (code point categories and a run of at most four marks). Every theorem holds for both answers of `printable`,
so the proof only uses that the Kotlin branches on it, and the pin below checks that.

Trusted base, not proved here: the classification behind `printable` (the JDK `Character.getType` table and the rule of
`Printable.kt`); the UTF-8 encoding `utf8` of `toByteArray(UTF_8)` with its decoder `decodeUtf8`, which satisfies
`decodeUtf8 (utf8 s) = s` (JDK decoding of a valid encoding). Both enter the theorems as arguments, not as axioms.

`escapeChar` is the per-character form of the sequential `replace` calls of `printableEscaped`: no call's output holds a
character that a later call matches, so the calls together replace each character on its own.

Check, from `islands/`: `lean lean/QuotedText.lean`. Core Lean 4 only (`scripts/ci/run-step.sh` pins the release); no Mathlib.
A Lean file cannot import another, so the digit and hex definitions of `Hex.lean` are copied below, and their Kotlin is pinned
again at the end.
-/

set_option warningAsError true

/-! ## Escapes -/

/-- What `printableEscaped` writes for one character: the backslash, the line break, the tab and the U+2028 and U+2029
separators are escaped, every other character is written as it is. -/
def escapeChar : Char → List Char
  | '\\' => ['\\', '\\']
  | '\n' => ['\\', 'n']
  | '\r' => ['\\', 'r']
  | '\t' => ['\\', 't']
  | '\u2028' => ['\\', 'u', '2', '0', '2', '8']
  | '\u2029' => ['\\', 'u', '2', '0', '2', '9']
  | c => [c]

/-- The text `printableEscaped` writes for a string: `escapeChar` of each character, in order. -/
def escapeText : List Char → List Char
  | [] => []
  | c :: cs => escapeChar c ++ escapeText cs

/-- The text a reader reads from an escaped text: each escape reads as the character it stands for, every other character reads
as itself. A backslash that begins none of the escapes is not text the writer makes, so the reader gives none. -/
def unescapeText : List Char → Option (List Char)
  | [] => some []
  | '\\' :: '\\' :: rest => Option.map (List.cons '\\') (unescapeText rest)
  | '\\' :: 'n' :: rest => Option.map (List.cons '\n') (unescapeText rest)
  | '\\' :: 'r' :: rest => Option.map (List.cons '\r') (unescapeText rest)
  | '\\' :: 't' :: rest => Option.map (List.cons '\t') (unescapeText rest)
  | '\\' :: 'u' :: '2' :: '0' :: '2' :: '8' :: rest => Option.map (List.cons '\u2028') (unescapeText rest)
  | '\\' :: 'u' :: '2' :: '0' :: '2' :: '9' :: rest => Option.map (List.cons '\u2029') (unescapeText rest)
  | '\\' :: _ => none
  | c :: rest => Option.map (List.cons c) (unescapeText rest)

theorem unescapeText_escapeChar (c : Char) (t : List Char) :
    unescapeText (escapeChar c ++ t) = Option.map (List.cons c) (unescapeText t) := by
  by_cases h1 : c = '\\'
  · subst h1; simp [escapeChar, unescapeText]
  by_cases h2 : c = '\n'
  · subst h2; simp [escapeChar, unescapeText]
  by_cases h3 : c = '\r'
  · subst h3; simp [escapeChar, unescapeText]
  by_cases h4 : c = '\t'
  · subst h4; simp [escapeChar, unescapeText]
  by_cases h5 : c = '\u2028'
  · subst h5; simp [escapeChar, unescapeText]
  by_cases h6 : c = '\u2029'
  · subst h6; simp [escapeChar, unescapeText]
  simp [escapeChar, unescapeText, h1]

theorem unescapeText_escapeText (s : List Char) : unescapeText (escapeText s) = some s := by
  induction s with
  | nil => rfl
  | cons c cs ih =>
    rw [escapeText, unescapeText_escapeChar, ih]
    rfl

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

/-! ## The quoted and hex forms -/

/-- `quotedOrHex` of `EvmTypedReview.kt`: the quoted text when `printable` accepts the string, otherwise `0x` and the hex text
of its UTF-8 bytes `utf8 s` (each byte as a value below 256). -/
def quotedOrHex (printable : List Char → Bool) (utf8 : List Char → List UInt8) (s : List Char) : List Char :=
  if printable s then '"' :: (escapeText s ++ ['"']) else '0' :: 'x' :: hexText ((utf8 s).map UInt8.toNat)

/-- A reader's text from a quoted form: the first and the last character are the quotes, and everything between them is read back
by `unescapeText`, inner quotes included. -/
def readQuoted : List Char → Option (List Char)
  | '"' :: rest => if rest.getLast? = some '"' then unescapeText rest.dropLast else none
  | _ => none

/-- A reader's bytes from a hex form: the `0x` prefix, then the hex text. -/
def readHexText : List Char → Option (List Nat)
  | '0' :: 'x' :: rest => readHex rest
  | _ => none

theorem readQuoted_quoted (s : List Char) : readQuoted ('"' :: (escapeText s ++ ['"'])) = some s := by
  have hlast : (escapeText s ++ ['"']).getLast? = some '"' := by simp
  have hdrop : (escapeText s ++ ['"']).dropLast = escapeText s := by simp
  simp [readQuoted, hlast, hdrop, unescapeText_escapeText]

/-- Reading the quoted form gives back the string, for a string the printable test accepts. -/
theorem read_quoted (printable : List Char → Bool) (utf8 : List Char → List UInt8) (s : List Char)
    (hp : printable s = true) : readQuoted (quotedOrHex printable utf8 s) = some s := by
  have hq : quotedOrHex printable utf8 s = '"' :: (escapeText s ++ ['"']) := by simp [quotedOrHex, hp]
  rw [hq]
  exact readQuoted_quoted s

/-- Reading the hex form gives back the UTF-8 bytes, for a string the printable test refuses. -/
theorem read_hex_branch (printable : List Char → Bool) (utf8 : List Char → List UInt8) (s : List Char)
    (hp : printable s = false) :
    readHexText (quotedOrHex printable utf8 s) = some ((utf8 s).map UInt8.toNat) := by
  have hq : quotedOrHex printable utf8 s = '0' :: 'x' :: hexText ((utf8 s).map UInt8.toNat) := by
    simp [quotedOrHex, hp]
  rw [hq]
  show readHex (hexText ((utf8 s).map UInt8.toNat)) = _
  exact read_hexText _ fun b hb => by
    obtain ⟨u, -, rfl⟩ := List.mem_map.1 hb
    exact u.toNat_lt

/-- The quoted form starts with a quote and the hex form with `0`, so the two never show the same text. -/
theorem forms_disjoint (printable : List Char → Bool) (utf8 : List Char → List UInt8) (s : List Char) :
    (printable s = true → ∃ r, quotedOrHex printable utf8 s = '"' :: r) ∧
      (printable s = false → ∃ r, quotedOrHex printable utf8 s = '0' :: r) := by
  constructor
  · intro hp
    exact ⟨escapeText s ++ ['"'], by simp [quotedOrHex, hp]⟩
  · intro hp
    exact ⟨'x' :: hexText ((utf8 s).map UInt8.toNat), by simp [quotedOrHex, hp]⟩

/-- Two lists of bytes that have the same values are the same bytes. -/
theorem map_toNat_injective (xs ys : List UInt8) (h : xs.map UInt8.toNat = ys.map UInt8.toNat) : xs = ys := by
  induction xs generalizing ys with
  | nil =>
    cases ys with
    | nil => rfl
    | cons y ys => simp at h
  | cons x xs ih =>
    cases ys with
    | nil => simp at h
    | cons y ys =>
      simp only [List.map_cons, List.cons.injEq] at h
      rw [UInt8.toNat_inj.mp h.1, ih ys h.2]

/-- Two different strings never show the same text. -/
theorem quotedOrHex_injective (printable : List Char → Bool) (utf8 : List Char → List UInt8)
    (decodeUtf8 : List UInt8 → List Char) (hdec : ∀ s, decodeUtf8 (utf8 s) = s) (s t : List Char)
    (h : quotedOrHex printable utf8 s = quotedOrHex printable utf8 t) : s = t := by
  cases hs : printable s <;> cases ht : printable t
  · have h1 := read_hex_branch printable utf8 s hs
    have h2 := read_hex_branch printable utf8 t ht
    rw [h] at h1
    have h3 : (utf8 s).map UInt8.toNat = (utf8 t).map UInt8.toNat := Option.some.inj (h1.symm.trans h2)
    have h4 : utf8 s = utf8 t := map_toNat_injective _ _ h3
    exact ((hdec s).symm.trans (congrArg decodeUtf8 h4)).trans (hdec t)
  · obtain ⟨r, hr⟩ := (forms_disjoint printable utf8 s).2 hs
    obtain ⟨r', hr'⟩ := (forms_disjoint printable utf8 t).1 ht
    rw [hr, hr'] at h
    exact absurd (List.cons.inj h).1 (by decide)
  · obtain ⟨r, hr⟩ := (forms_disjoint printable utf8 s).1 hs
    obtain ⟨r', hr'⟩ := (forms_disjoint printable utf8 t).2 ht
    rw [hr, hr'] at h
    exact absurd (List.cons.inj h).1 (by decide)
  · have h1 := read_quoted printable utf8 s hs
    have h2 := read_quoted printable utf8 t ht
    rw [h] at h1
    exact Option.some.inj (h1.symm.trans h2)

/-! ## The typed string: `(empty)`, or the quoted or hex form -/

/-- The text of the empty typed string: the `TextValue` branch of `EvmTypedReview.kt` shows `(empty)` for it. -/
def emptyText : List Char := "(empty)".toList

/-- The text of a typed string: `(empty)` for the empty string, `quotedOrHex` for any other. -/
def typedText (printable : List Char → Bool) (utf8 : List Char → List UInt8) (s : List Char) : List Char :=
  if s = [] then emptyText else quotedOrHex printable utf8 s

theorem emptyText_head : emptyText = '(' :: "empty)".toList := rfl

theorem typedText_nil (printable : List Char → Bool) (utf8 : List Char → List UInt8) :
    typedText printable utf8 [] = emptyText := by
  simp [typedText]

theorem typedText_of_ne (printable : List Char → Bool) (utf8 : List Char → List UInt8) (s : List Char)
    (hs : s ≠ []) : typedText printable utf8 s = quotedOrHex printable utf8 s := by
  simp [typedText, hs]

/-- A non-empty string never shows as `(empty)`: its quoted or hex form starts with `"` or `0`, and `(empty)` with `(`. -/
theorem empty_not_other (printable : List Char → Bool) (utf8 : List Char → List UInt8) (s : List Char)
    (hs : s ≠ []) : typedText printable utf8 s ≠ emptyText := by
  intro h
  rw [typedText_of_ne printable utf8 s hs] at h
  cases hp : printable s
  · obtain ⟨r, hr⟩ := (forms_disjoint printable utf8 s).2 hp
    rw [hr, emptyText_head] at h
    exact absurd (List.cons.inj h).1 (by decide)
  · obtain ⟨r, hr⟩ := (forms_disjoint printable utf8 s).1 hp
    rw [hr, emptyText_head] at h
    exact absurd (List.cons.inj h).1 (by decide)

/-- Two different typed strings never show the same text. -/
theorem typedText_injective (printable : List Char → Bool) (utf8 : List Char → List UInt8)
    (decodeUtf8 : List UInt8 → List Char) (hdec : ∀ s, decodeUtf8 (utf8 s) = s) (s t : List Char)
    (h : typedText printable utf8 s = typedText printable utf8 t) : s = t := by
  by_cases hs : s = [] <;> by_cases ht : t = []
  · exact hs.trans ht.symm
  · rw [hs, typedText_nil] at h
    exact absurd h.symm (empty_not_other printable utf8 t ht)
  · rw [ht, typedText_nil] at h
    exact absurd h (empty_not_other printable utf8 s hs)
  · rw [typedText_of_ne printable utf8 s hs, typedText_of_ne printable utf8 t ht] at h
    exact quotedOrHex_injective printable utf8 decodeUtf8 hdec s t h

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
  ("../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/EvmTypedReview.kt", r#"private fun quotedOrHex(text: String): String = printableEscaped(text)?.let { "\"$it\"" } ?: utf8Hex(text)
"#),
  ("../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/EvmTypedReview.kt", r#"private fun printableEscaped(text: String): String? =
    if (isPrintableText(text)) {
        text.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")
            .replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")
    } else {
        null
    }
"#),
  ("../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/EvmTypedReview.kt", r#"private fun utf8Hex(text: String): String = "0x" + text.toByteArray(StandardCharsets.UTF_8).toHex()
"#),
  ("../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/EvmTypedReview.kt", r#"    is TypedValue.TextValue -> if (value.value.isEmpty()) "(empty)" else quotedOrHex(value.value)
"#)]

/- Fails the check when a Kotlin file no longer contains, verbatim, the lines proved above: a change to any of them must change its
transcription here, and then its proof must still go through. -/
#eval show IO Unit from do
  for (file, kotlin) in transcribed do
    let source ← IO.FS.readFile file
    unless (source.splitOn kotlin).length > 1 do
      throw <| IO.userError s!"{file} no longer contains these lines, which lean/QuotedText.lean proves:\n{kotlin}"
