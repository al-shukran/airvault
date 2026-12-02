/-!
# FS-656 L6: the AbiRows word texts read back to the signed words

`AbiRows.wordText` (`chains/evm/signer/.../AbiRows.kt`) shows one 32-byte word of call data as text, by the type of the argument.
This file works on the word's 64-digit hex text `h` (`h = hexText bytes`; the hex definitions are copied from `QuotedText.lean`):

- `intN`: the word read as a 256-bit two's complement integer, printed in decimal (`signedOf`);
- `bool`: `boolText (value != 0)`, and the decoder admits only the words 0 and 1 (`boolOf`);
- `bytesN`: `0x` and the first `2N` digits (`bytesText`); the decoder refuses a non-zero byte after the N-th;
- `address`: `0x` and the last 40 digits, checksummed (`List.takeLast`); the decoder refuses a non-zero byte in the first 12;
- `string` (`dynamicText`): the bytes `hexBytesOrNull` reads back from the hex (`pairsOf`), shown as a double quote, their UTF-8 text, a double quote (`quoted`, `stringText`).

The read-back theorems say that a reader who reads the text gets back the word (for a string, the bytes). The `*_injective`
theorems say that two different values of the type never show the same text. The padding the decoder checks is a hypothesis on
the digits, and `hexText_zero_bytes` shows that zero bytes have zero digits, which is why that check gives the hypothesis.

Trusted base, entering as arguments and not as axioms: the JDK integer reading and printing (`BigInteger(hex, 16)`, `testBit`,
`toString`); the UTF-8 decoder `utf8TextOf` with its encoder, under the round trip `hround` (strict JDK decoding of valid UTF-8);
and web3j's EIP-55 checksum, which changes only the letter case of the digits.

Check, from `islands/`: `lean lean/AbiText.lean`. Core Lean 4 only (`scripts/ci/run-step.sh` pins the release); no Mathlib.
A Lean file cannot import another, so the hex definitions are copied from `QuotedText.lean`. The Kotlin they transcribe is pinned
again at the end, and so are the constants and helpers that the numbers in a statement come from (`ADDRESS_HEX`, `TWO_POW_256`,
`WORD_BYTES`, `ADDRESS_BYTES`, `widthOf`).
-/

set_option warningAsError true

/-! ## The hex text of bytes (copied from `QuotedText.lean`) -/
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

/-! ## Integers: the word read as two's complement (the `int` branch of `wordText`) -/
def signedOf (top : Bool) (w : Nat) : Int := if top then (w : Int) - 2 ^ 256 else w

def wordOf (z : Int) : Nat := if z < 0 then (z + 2 ^ 256).toNat else z.toNat

theorem read_signedOf (w : Nat) (hw : w < 2 ^ 256) (top : Bool) (htop : top = decide (2 ^ 255 ≤ w)) :
    wordOf (signedOf top w) = w := by
  subst htop
  by_cases h : 2 ^ 255 ≤ w
  · simp only [signedOf, h, decide_true, ite_true, wordOf]
    have : (w : Int) - 2 ^ 256 < 0 := by omega
    simp only [this, ite_true]
    omega
  · simp only [signedOf, h, decide_false, Bool.false_eq_true, ite_false, wordOf]
    have : ¬ ((w : Int) < 0) := by omega
    simp only [this, ite_false]
    omega

theorem signedOf_injective (v w : Nat) (hv : v < 2 ^ 256) (hw : w < 2 ^ 256)
    (h : signedOf (decide (2 ^ 255 ≤ v)) v = signedOf (decide (2 ^ 255 ≤ w)) w) : v = w := by
  have h1 := read_signedOf v hv _ rfl
  have h2 := read_signedOf w hw _ rfl
  rw [h] at h1
  exact h1.symm.trans h2

/-! ## Booleans: `boolText (value != 0)`; the decoder admits only the words 0 and 1 -/

/-- The value `wordText` shows for a bool word `w`, as a Bool: `true` when the word is not zero. -/
def boolOf (w : Nat) : Bool := decide (w ≠ 0)

/-- The two words the decoder admits, 0 and 1, show different values, so the text gives the word back. -/
theorem boolOf_injective (v w : Nat) (hv : v = 0 ∨ v = 1) (hw : w = 0 ∨ w = 1) (h : boolOf v = boolOf w) : v = w := by
  rcases hv with rfl | rfl <;> rcases hw with rfl | rfl <;> simp_all [boolOf]

/-! ## `bytesN`: `0x` and the first `2N` digits of the word -/

/-- The text `wordText` shows for a `bytesN` word `h`: `0x`, then the first `2 * n` digits (`"0x" + hex.take(2 * N)`). -/
def bytesText (n : Nat) (h : List Char) : List Char := '0' :: 'x' :: h.take (2 * n)

/-- Zero bytes have zero digits. The decoder's padding check (every byte after the N-th is zero) gives the digit hypothesis of
`read_bytesText` through this lemma. -/
theorem hexText_zero_bytes (bs : List Nat) (hz : ∀ b ∈ bs, b = 0) :
    hexText bs = List.replicate (2 * bs.length) '0' := by
  induction bs with
  | nil => rfl
  | cons b rest ih =>
    have hb : b = 0 := hz b (by simp)
    have hrest : hexText rest = List.replicate (2 * rest.length) '0' := ih fun c hc => hz c (by simp [hc])
    subst hb
    have h0 : byteHex 0 = ['0', '0'] := rfl
    show byteHex 0 ++ hexText rest = List.replicate (2 * (rest.length + 1)) '0'
    rw [hrest, h0, show 2 * (rest.length + 1) = (2 * rest.length + 1) + 1 by omega, List.replicate_succ, List.replicate_succ]
    rfl

/-- A `bytesN` word shows its first `N` bytes. With the other digits zero, the reader gets the whole word back. -/
theorem read_bytesText (n : Nat) (h : List Char) (hz : h.drop (2 * n) = List.replicate (64 - 2 * n) '0') :
    h = (bytesText n h).drop 2 ++ List.replicate (64 - 2 * n) '0' := by
  have hd : (bytesText n h).drop 2 = h.take (2 * n) := by simp [bytesText]
  rw [hd, ← hz, List.take_append_drop]

/-! ## `address`: the last 40 digits, checksummed; the decoder refuses a non-zero byte in the first 12 -/

/-- `hex.takeLast(n)` of `AbiRows.kt`: the last `n` characters of the text. -/
def List.takeLast (n : Nat) (l : List α) : List α := l.drop (l.length - n)

/-- The address digits of a 64-digit word are its last 40, which are the digits after the first 24. -/
theorem takeLast_40 (h : List Char) (hlen : h.length = 64) : h.takeLast 40 = h.drop 24 := by
  simp [List.takeLast, hlen]

/-- The word is its first 24 digits, all zero (the padding the decoder checks), and then the address digits. -/
theorem read_address (h : List Char) (hz : h.take 24 = List.replicate 24 '0') :
    h = List.replicate 24 '0' ++ h.drop 24 := by
  rw [← hz, List.take_append_drop]

/-! ## `string`: a double quote, the UTF-8 text of the bytes, a double quote -/

/-- The text `dynamicText` shows for a string `t`: a double quote, the text, a double quote. -/
def quoted (t : List Char) : List Char := '"' :: (t ++ ['"'])

/-- The text between the two quotes. -/
def unquote (l : List Char) : List Char := (l.drop 1).dropLast

/-- A reader who takes the quotes off gets the text back. -/
theorem read_quoted (t : List Char) : unquote (quoted t) = t := by
  simp [unquote, quoted]

/-- Two texts show the same quoted text only when they are the same text. -/
theorem quoted_injective (s t : List Char) (h : quoted s = quoted t) : s = t := by
  have h1 := congrArg unquote h
  rwa [read_quoted, read_quoted] at h1

/-- Reading the quoted text gives back the bytes. `dec` is the decoder `utf8TextOf` (the text of the bytes `b` is `s`), `enc` the
UTF-8 encoder, and `hround` the round trip. -/
theorem read_quoted_bytes (dec : List UInt8 → Option (List Char)) (enc : List Char → List UInt8)
    (hround : ∀ b s, dec b = some s → enc s = b) (b : List UInt8) (s : List Char) (hd : dec b = some s) :
    enc (unquote (quoted s)) = b := by
  rw [read_quoted]
  exact hround b s hd

/-- Two rows that show the same quoted text came from the same bytes. -/
theorem quoted_bytes_injective (dec : List UInt8 → Option (List Char)) (enc : List Char → List UInt8)
    (hround : ∀ b s, dec b = some s → enc s = b) (b c : List UInt8) (s t : List Char)
    (hb : dec b = some s) (hc : dec c = some t) (h : quoted s = quoted t) : b = c := by
  have hst := quoted_injective s t h
  subst hst
  exact (hround b s hb).symm.trans (hround c s hc)

/-! ## `hexBytesOrNull`: the bytes a string argument's hex spells (the string branch of `dynamicText`) -/

/-- The bytes of a text of digit pairs, the high digit first, each pair read as `toInt(16)` reads it. A last digit with no pair is
dropped; `hexBytesOrNull` refuses an odd count before it gets here. -/
def pairsOf : List Char → List Nat
  | h :: l :: rest => ((digitVal h).getD 0 * 16 + (digitVal l).getD 0) :: pairsOf rest
  | _ => []

/-- `hexBytesOrNull(hex)` of `AbiDecoder.kt`: none when the text has an odd number of characters or one that is not a hex digit (both
are checked before any byte is read), otherwise the bytes of its digit pairs. Either case of a letter is a digit; no `0x` is stripped. -/
def hexBytesOrNull (hex : List Char) : Option (List Nat) :=
  if hex.length % 2 != 0 || !hex.all (fun c => (digitVal c).isSome) then none else some (pairsOf hex)

theorem hexText_length (bs : List Nat) : (hexText bs).length = 2 * bs.length := by
  induction bs with
  | nil => rfl
  | cons b rest ih =>
    show (byteHex b ++ hexText rest).length = 2 * (rest.length + 1)
    rw [List.length_append, ih]
    show 2 + 2 * rest.length = 2 * (rest.length + 1)
    omega

theorem hexText_digits (bs : List Nat) : (hexText bs).all (fun c => (digitVal c).isSome) = true := by
  induction bs with
  | nil => rfl
  | cons b rest ih =>
    show (byteHex b ++ hexText rest).all (fun c => (digitVal c).isSome) = true
    simp [byteHex, digitVal_hexDigit (b / 16 % 16) (by omega), digitVal_hexDigit (b % 16) (by omega), ih]

theorem pairsOf_pair (hi lo : Nat) (hhi : hi < 16) (hlo : lo < 16) (rest : List Char) :
    pairsOf (hexDigit hi :: hexDigit lo :: rest) = (hi * 16 + lo) :: pairsOf rest := by
  simp [pairsOf, digitVal_hexDigit hi hhi, digitVal_hexDigit lo hlo]

theorem pairsOf_hexText (bs : List Nat) (h : ∀ b ∈ bs, b < 256) : pairsOf (hexText bs) = bs := by
  induction bs with
  | nil => rfl
  | cons b rest ih =>
    have hb : b < 256 := h b (by simp)
    have hrest : pairsOf (hexText rest) = rest := ih fun c hc => h c (by simp [hc])
    have hsum : b / 16 % 16 * 16 + b % 16 = b := by omega
    show pairsOf (hexDigit (b / 16 % 16) :: hexDigit (b % 16) :: hexText rest) = b :: rest
    rw [pairsOf_pair (b / 16 % 16) (b % 16) (by omega) (by omega) (hexText rest), hrest, hsum]

/-- What the review shows is what is read: `hexBytesOrNull` reads back exactly the bytes whose hex text `hexText` writes. -/
theorem hexBytesOrNull_hexText (bs : List Nat) (h : ∀ b ∈ bs, b < 256) : hexBytesOrNull (hexText bs) = some bs := by
  have hlen : (hexText bs).length % 2 = 0 := by
    rw [hexText_length]
    omega
  simp [hexBytesOrNull, hlen, hexText_digits bs, pairsOf_hexText bs h]

/-- An odd number of characters is refused: no byte is read from a half pair. -/
theorem hexBytesOrNull_odd (hex : List Char) (hodd : hex.length % 2 = 1) : hexBytesOrNull hex = none := by
  simp [hexBytesOrNull, hodd]

/-- The text `dynamicText` shows for a string argument with hex `hex`: a double quote, the UTF-8 text of the bytes `hexBytesOrNull`
reads, a double quote. `dec` is `utf8TextOf`; none where the Kotlin's `checkNotNull` throws. -/
def stringText (dec : List UInt8 → Option (List Char)) (hex : List Char) : Option (List Char) := do
  let bs ← hexBytesOrNull hex
  let s ← dec (bs.map UInt8.ofNat)
  return quoted s

/-- The string read-back composes: for the bytes `bs` whose hex text the review shows, the text shown is the quoted `s` decoded from
them, and reading that text back encodes to exactly `bs`. `enc` and `hround` as in `read_quoted_bytes`. -/
theorem stringText_hexText (dec : List UInt8 → Option (List Char)) (enc : List Char → List UInt8)
    (hround : ∀ b s, dec b = some s → enc s = b) (bs : List Nat) (hb : ∀ b ∈ bs, b < 256) (s : List Char)
    (hd : dec (bs.map UInt8.ofNat) = some s) :
    stringText dec (hexText bs) = some (quoted s) ∧ enc (unquote (quoted s)) = bs.map UInt8.ofNat := by
  refine ⟨?_, read_quoted_bytes dec enc hround (bs.map UInt8.ofNat) s hd⟩
  simp [stringText, hexBytesOrNull_hexText bs hb, hd]

/-! ## The Kotlin the definitions above transcribe -/

/-- Each file, and the lines of it that a definition above transcribes or that a statement above relies on. -/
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
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/AbiRows.kt", r#"    private const val ADDRESS_HEX = 40
    private const val TWO_POW_256 = 256
"#),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/AbiRows.kt", r#"    private fun wordText(type: String, hex: String): String = when {
        type == "address" -> Keys.toChecksumAddress("0x" + hex.takeLast(ADDRESS_HEX))
        type == "bool" -> boolText(BigInteger(hex, 16).signum() != 0)
        type.startsWith("uint") -> BigInteger(hex, 16).toString()
        type.startsWith("int") -> {
            val unsigned = BigInteger(hex, 16)
            val signed = if (unsigned.testBit(TWO_POW_256 - 1)) unsigned - BigInteger.ONE.shiftLeft(TWO_POW_256) else unsigned
            signed.toString()
        }
        else -> "0x" + hex.take(2 * type.removePrefix("bytes").toInt())
    }
"#),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/AbiRows.kt", r#"        if (type == "string") return "\"" + checkNotNull(utf8TextOf(checkNotNull(hexBytesOrNull(hex)))) + "\""
"#),
  ("../abi/src/main/kotlin/app/airvault/abi/AbiDecoder.kt", r#"    private const val WORD_BYTES = 32
"#),
  ("../abi/src/main/kotlin/app/airvault/abi/AbiDecoder.kt", r#"    private fun widthOf(type: String): Int = type.takeLastWhile { it in '0'..'9' }.toInt()
"#),
  ("../abi/src/main/kotlin/app/airvault/abi/AbiDecoder.kt", r#"    private const val ADDRESS_BYTES = 20
"#),
  ("../abi/src/main/kotlin/app/airvault/abi/AbiDecoder.kt", r#"    private fun wordRefusal(type: String, word: ByteArray): String? = when {
        type == "address" -> if (word.copyOfRange(0, WORD_BYTES - ADDRESS_BYTES).any { it != 0.toByte() }) PADDING_REFUSAL else null
        type == "bool" -> if (BigInteger(1, word).let { it == BigInteger.ZERO || it == BigInteger.ONE }) null else BOOL_REFUSAL
        type.startsWith("uint") -> if (BigInteger(1, word).bitLength() <= widthOf(type)) null else RANGE_REFUSAL
        type.startsWith("int") -> {
            val limit = BigInteger.ONE.shiftLeft(widthOf(type) - 1)
            val value = BigInteger(word)
            if (value >= limit.negate() && value < limit) null else RANGE_REFUSAL
        }
        else -> if (word.copyOfRange(widthOf(type), WORD_BYTES).any { it != 0.toByte() }) PADDING_REFUSAL else null
    }
"#),
  ("../abi/src/main/kotlin/app/airvault/abi/AbiDecoder.kt", r#"fun utf8TextOf(bytes: ByteArray): String? = try {
    StandardCharsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes))
        .toString()
        .takeIf(::isSingleLinePrintable)
} catch (e: CharacterCodingException) {
    null
}
"#),
  ("../abi/src/main/kotlin/app/airvault/abi/AbiDecoder.kt", r#"fun hexBytesOrNull(hex: String): ByteArray? {
    if (hex.length % 2 != 0 || !hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
    return ByteArray(hex.length / 2) { hex.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
}
"#),
  ("../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/EvmTypedReview.kt", r#"    is TypedValue.BytesValue -> if (type == "address") checksumOf(value.bytes) else "0x" + value.bytes.toHex()
"#)
]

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
  [(r#"    is TypedValue.BytesValue -> if (type == "address") checksumOf(value.bytes) else "0x" + value.bytes.toHex()"#,
   r#"private fun valueText(type: String, value: TypedValue): String = when (value) {"#)]

/- Fails the check unless each piece transcribed above occurs exactly once outside comments in its file, inside the declaration
it transcribes (`pinCheck`, #2328): a change to any of it must change its transcription here, and then its proof must still go
through, and a stray copy in a comment or in another declaration does not satisfy it. -/
#eval show IO Unit from do
  for (file, text) in transcribed do
    let within := pinWithin.lookup (text.splitOn "\n" |>.headD "")
    match pinCheck file within text (← IO.FS.readFile file) with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/AbiText.lean proves."
