/-!
# FS-656 T9: the typed-data string text reads back to the signed string

`quotedOrHex` (`chains/evm/signer/.../EvmTypedReview.kt`) shows a string of typed data in straight double quotes when
`isPrintableText` accepts it, with its backslash, line breaks, tab and the U+2028 and U+2029 separators escaped
(`printableEscaped`, `core/model/.../Printable.kt`) and then each quote written as a backslash and a quote. Otherwise it shows `0x`
and the hex text of the string's UTF-8 bytes (`utf8Hex`, `core/model/.../Printable.kt`, which calls `hexText` of
`core/model/.../Review.kt`, proved in `Hex.lean`).

This file proves that a reader who reads the quoted text from the left, and stops at the first quote that is not escaped, gets back
exactly the string and stops at its closing quote, whatever text follows (`read_quoted`); that the quoted form is therefore
prefix-free (`quoted_prefix_free`); that the hex form reads back to exactly the UTF-8 bytes (`read_hex_branch`); and that no two
different strings show the same text (`quotedOrHex_injective`). `forms_disjoint` says the quoted form starts with a quote and the hex
form with `0`; the injectivity proof needs that fact.

`typedText` adds the text of the empty typed string, `(empty)` (the `TextValue` branch of `EvmTypedReview.kt`), to these forms:
`empty_not_other` and `typedText_injective` show that no other string shows that text.

The printable test is kept abstract: `printable` stands for `isPrintableText` (`core/model/.../Printable.kt:46`), a predicate on
the whole string (code point categories and a run of at most four marks). Every theorem holds for both answers of `printable`,
so the proof only uses that the Kotlin branches on it, and the pin below checks that.

Trusted base, not proved here: the classification behind `printable` (the JDK `Character.getType` table and the rule of
`Printable.kt`); the UTF-8 encoding `utf8` of `toByteArray(UTF_8)` with its decoder `decodeUtf8`, which satisfies
`decodeUtf8 (utf8 s) = s` (JDK decoding of a valid encoding). Both enter the theorems as arguments, not as axioms.

`escapeChar` is the per-character form of the sequential `replace` calls of `printableEscaped`: no call's output holds a
character that a later call matches, so the calls together replace each character on its own. `quoteText` is the `replace` of the
quote that `quotedOrHex` applies to that output.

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

/-! ## The quote layer and the reader that stops at the first quote

`quotedOrHex` writes `printableEscaped(text)` with `replace("\"", "\\\"")` applied, between two quotes: a quote of the string is
written as a backslash and a quote, so the only quote that is not escaped is the closing one. A reader who reads from the left and
stops at the first quote that is not escaped therefore stops exactly at the closing quote, whatever text follows it. -/

/-- What `replace("\"", "\\\"")` writes for one character: a backslash before a quote, every other character as it is. -/
def quoteChar : Char → List Char
  | '"' => ['\\', '"']
  | c => [c]

/-- `replace("\"", "\\\"")` over a whole text: `quoteChar` of each character, in order. -/
def quoteText : List Char → List Char
  | [] => []
  | c :: cs => quoteChar c ++ quoteText cs

theorem quoteText_append (a b : List Char) : quoteText (a ++ b) = quoteText a ++ quoteText b := by
  induction a with
  | nil => rfl
  | cons c cs ih => simp [quoteText, ih]

/-- The body a reader reads after an opening quote, from the left: each escape reads as its character, and the first quote that is not
escaped ends the body. The rest of the text, after that quote, is returned beside the body. None when the text ends first or holds a
backslash that begins none of the escapes. -/
def readBody : List Char → Option (List Char × List Char)
  | [] => none
  | '"' :: rest => some ([], rest)
  | '\\' :: '"' :: rest => Option.map (fun p => ('"' :: p.1, p.2)) (readBody rest)
  | '\\' :: '\\' :: rest => Option.map (fun p => ('\\' :: p.1, p.2)) (readBody rest)
  | '\\' :: 'n' :: rest => Option.map (fun p => ('\n' :: p.1, p.2)) (readBody rest)
  | '\\' :: 'r' :: rest => Option.map (fun p => ('\r' :: p.1, p.2)) (readBody rest)
  | '\\' :: 't' :: rest => Option.map (fun p => ('\t' :: p.1, p.2)) (readBody rest)
  | '\\' :: 'u' :: '2' :: '0' :: '2' :: '8' :: rest => Option.map (fun p => (' ' :: p.1, p.2)) (readBody rest)
  | '\\' :: 'u' :: '2' :: '0' :: '2' :: '9' :: rest => Option.map (fun p => (' ' :: p.1, p.2)) (readBody rest)
  | '\\' :: _ => none
  | c :: rest => Option.map (fun p => (c :: p.1, p.2)) (readBody rest)

theorem readBody_char (c : Char) (t : List Char) :
    readBody (quoteText (escapeChar c) ++ t) = Option.map (fun p => (c :: p.1, p.2)) (readBody t) := by
  by_cases h0 : c = '"'
  · subst h0; simp [escapeChar, quoteText, quoteChar, readBody]
  by_cases h1 : c = '\\'
  · subst h1; simp [escapeChar, quoteText, quoteChar, readBody]
  by_cases h2 : c = '\n'
  · subst h2; simp [escapeChar, quoteText, quoteChar, readBody]
  by_cases h3 : c = '\r'
  · subst h3; simp [escapeChar, quoteText, quoteChar, readBody]
  by_cases h4 : c = '\t'
  · subst h4; simp [escapeChar, quoteText, quoteChar, readBody]
  by_cases h5 : c = ' '
  · subst h5; simp [escapeChar, quoteText, quoteChar, readBody]
  by_cases h6 : c = ' '
  · subst h6; simp [escapeChar, quoteText, quoteChar, readBody]
  have he : escapeChar c = [c] := by
    unfold escapeChar; split <;> simp_all
  have hq : quoteText [c] = [c] := by
    simp only [quoteText, List.append_nil]; unfold quoteChar; split <;> simp_all
  rw [he, hq]
  show readBody (c :: t) = _
  rw [readBody.eq_def]
  split <;> simp_all

/-- Reading from the left, the body of `"` + the quoted escape of `s` + `"` is `s`, and the reader stops at that closing quote: the
text `r` after it is never read as part of the value. -/
theorem readBody_quoted (s r : List Char) : readBody (quoteText (escapeText s) ++ '"' :: r) = some (s, r) := by
  induction s with
  | nil => simp [escapeText, quoteText, readBody]
  | cons c cs ih =>
    rw [escapeText, quoteText_append, List.append_assoc, readBody_char, ih]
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
  if printable s then '"' :: (quoteText (escapeText s) ++ ['"']) else '0' :: 'x' :: hexText ((utf8 s).map UInt8.toNat)

/-- A reader's value from a quoted form, read from the left: the opening quote, then the body up to the first quote that is not
escaped. The text after that quote is returned beside the value. -/
def readQuoted : List Char → Option (List Char × List Char)
  | '"' :: rest => readBody rest
  | _ => none

/-- A reader's bytes from a hex form: the `0x` prefix, then the hex text. -/
def readHexText : List Char → Option (List Nat)
  | '0' :: 'x' :: rest => readHex rest
  | _ => none

/-- Read from the left, the quoted form of a printable string gives back exactly that string and stops at its closing quote, whatever
text `r` follows: no text after the value can be read as part of it, and no part of the value reads as a closed value followed by
other text. -/
theorem read_quoted (printable : List Char → Bool) (utf8 : List Char → List UInt8) (s r : List Char)
    (hp : printable s = true) : readQuoted (quotedOrHex printable utf8 s ++ r) = some (s, r) := by
  have hq : quotedOrHex printable utf8 s ++ r = '"' :: (quoteText (escapeText s) ++ '"' :: r) := by
    simp [quotedOrHex, hp]
  rw [hq]
  exact readBody_quoted s r

/-- Two printable strings whose quoted forms, each followed by any text, read the same are the same string followed by the same
text: the quoted form is prefix-free. -/
theorem quoted_prefix_free (printable : List Char → Bool) (utf8 : List Char → List UInt8) (s t r r' : List Char)
    (hs : printable s = true) (ht : printable t = true)
    (h : quotedOrHex printable utf8 s ++ r = quotedOrHex printable utf8 t ++ r') : s = t ∧ r = r' := by
  have h1 := read_quoted printable utf8 s r hs
  have h2 := read_quoted printable utf8 t r' ht
  rw [h] at h1
  have := Option.some.inj (h1.symm.trans h2)
  exact ⟨(Prod.mk.inj this).1, (Prod.mk.inj this).2⟩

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
    exact ⟨quoteText (escapeText s) ++ ['"'], by simp [quotedOrHex, hp]⟩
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
  · have h' : quotedOrHex printable utf8 s ++ [] = quotedOrHex printable utf8 t ++ [] := by rw [h]
    exact (quoted_prefix_free printable utf8 s t [] [] hs ht h').1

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
  ("../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/EvmTypedReview.kt", r#"private fun quotedOrHex(text: String): String = printableEscaped(text)?.let { "\"" + it.replace("\"", "\\\"") + "\"" } ?: utf8Hex(text)
"#),
  ("../core/model/src/main/kotlin/app/airvault/core/model/Printable.kt", r#"fun printableEscaped(text: String): String? =
    if (isPrintableText(text)) {
        text.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")
            .replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")
    } else {
        null
    }
"#),
  ("../core/model/src/main/kotlin/app/airvault/core/model/Printable.kt", r#"fun utf8Hex(text: String): String = "0x" + hexText(text.toByteArray(StandardCharsets.UTF_8))
"#),
  ("../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/EvmTypedReview.kt", r#"    is TypedValue.TextValue -> if (value.value.isEmpty()) "(empty)" else quotedOrHex(value.value)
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
def pinWithin : List (String × String) := []

/- Fails the check unless each piece transcribed above occurs exactly once outside comments in its file, inside the declaration
it transcribes (`pinCheck`, #2328): a change to any of it must change its transcription here, and then its proof must still go
through, and a stray copy in a comment or in another declaration does not satisfy it. -/
#eval show IO Unit from do
  for (file, text) in transcribed do
    let within := pinWithin.lookup (text.splitOn "\n" |>.headD "")
    match pinCheck file within text (← IO.FS.readFile file) with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/QuotedText.lean proves."
