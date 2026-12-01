/-!
# FS-656 P2 (L2): the note and the EVM personal message read back to the signed bytes

The Algorand note (`noteValue` of `AlgorandReview.kt`) and the EVM personal message (`messageValue` of `EvmReview.kt`) each show one
row: the text, when the bytes decode as UTF-8 and the printable test accepts the text, under a label that names the text form
(`Note (Text)`, `Message (Text)`); otherwise `0x` and the hex text of the bytes (`hexText` of `Review.kt`, proved in `QuotedText.lean`),
under a label that names the hex form (`Note (Hex)`, `Message (Hex)`). `labelledRow` is that row: the pair of label and text.

This file proves that a reader who reads the row by its label gets back exactly the signed bytes (`read_labelledRow`, and for the two
rows `read_noteRow` and `read_messageRow`), and that two different byte strings never give the same row (`labelledRow_injective`,
`noteRow_injective`, `messageRow_injective`).

Trusted base, not proved here: the strict UTF-8 decoder `dec` (`StandardCharsets.UTF_8` with `REPORT` on malformed input) and the
encoder `enc` (`toByteArray(UTF_8)`), with `hround : ∀ b s, dec b = some s → enc s = b`, the round trip of a decoder that accepts only
valid UTF-8. Both enter the theorems as arguments, not as axioms. The printable test is kept abstract: `printable` stands for
`isPrintableText` (`Printable.kt`, a predicate on the whole string). A note uses `fun s => !s.isEmpty && printable s`, which is
`printableText` of `Printable.kt`. Every theorem holds for both answers of `printable`; the pin at the end checks the Kotlin branches.

Check, from `islands/`: `lean lean/LabelledText.lean`. Core Lean 4 only (`scripts/ci/run-step.sh` pins the release); no Mathlib.
A Lean file cannot import another, so the hex definitions and `map_toNat_injective` of `QuotedText.lean` are copied below, and their
Kotlin is pinned again at the end.
-/

set_option warningAsError true

/-! ## The hex text of bytes, as `QuotedText.lean` proves it -/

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

/-! ## A row of a label and a text, the label naming the form (Feasibility 1 of the P2 closure plan) -/

/-- `(label, text)` of the row: the text form when the bytes decode and `printable` accepts the text, else `0x` and the hex text. -/
def labelledRow (textLabel hexLabel : List Char) (dec : List UInt8 → Option (List Char)) (printable : List Char → Bool)
    (b : List UInt8) : List Char × List Char :=
  match dec b with
  | some s => if printable s then (textLabel, s) else (hexLabel, '0' :: 'x' :: hexText (b.map UInt8.toNat))
  | none => (hexLabel, '0' :: 'x' :: hexText (b.map UInt8.toNat))

def readLabelled (textLabel : List Char) (enc : List Char → List UInt8) : List Char × List Char → Option (List Nat)
  | (l, t) => if l = textLabel then some ((enc t).map UInt8.toNat) else
      match t with
      | '0' :: 'x' :: rest => readHex rest
      | _ => none

theorem read_labelledRow (textLabel hexLabel : List Char) (hne : hexLabel ≠ textLabel)
    (dec : List UInt8 → Option (List Char)) (enc : List Char → List UInt8)
    (hround : ∀ b s, dec b = some s → enc s = b) (printable : List Char → Bool) (b : List UInt8) :
    readLabelled textLabel enc (labelledRow textLabel hexLabel dec printable b) = some (b.map UInt8.toNat) := by
  have hb : ∀ x ∈ b.map UInt8.toNat, x < 256 := by
    intro x hx
    obtain ⟨u, -, rfl⟩ := List.mem_map.1 hx
    exact u.toNat_lt
  unfold labelledRow
  cases hd : dec b with
  | none => simp [readLabelled, hne, read_hexText _ hb]
  | some s =>
    cases hp : printable s
    · simp [readLabelled, hp, hne, read_hexText _ hb]
    · simp [readLabelled, hp, hround b s hd]

theorem labelledRow_injective (textLabel hexLabel : List Char) (hne : hexLabel ≠ textLabel)
    (dec : List UInt8 → Option (List Char)) (enc : List Char → List UInt8)
    (hround : ∀ b s, dec b = some s → enc s = b) (printable : List Char → Bool) (b c : List UInt8)
    (h : labelledRow textLabel hexLabel dec printable b = labelledRow textLabel hexLabel dec printable c) : b = c := by
  have h1 := read_labelledRow textLabel hexLabel hne dec enc hround printable b
  have h2 := read_labelledRow textLabel hexLabel hne dec enc hround printable c
  rw [h] at h1
  exact map_toNat_injective _ _ (Option.some.inj (h1.symm.trans h2))

/-! ## The note and the message rows, with the labels the Kotlin writes -/

/-- The label of a note shown as text, and of a note shown as hex (`AlgorandReview.kt`). -/
def noteTextLabel : String := "Note (Text)"
def noteHexLabel : String := "Note (Hex)"

/-- The label of a message shown as text, and of a message shown as hex (`EvmReview.kt`). -/
def messageTextLabel : String := "Message (Text)"
def messageHexLabel : String := "Message (Hex)"

/-- The note row: `printableText` of `Printable.kt` takes the text only when it is not empty and `printable` accepts it. -/
def noteRow (dec : List UInt8 → Option (List Char)) (printable : List Char → Bool) (b : List UInt8) : List Char × List Char :=
  labelledRow noteTextLabel.toList noteHexLabel.toList dec (fun s => !s.isEmpty && printable s) b

/-- The message row: `printableMessage` of `EvmReview.kt` takes the text when `printable` accepts it, an empty text included. -/
def messageRow (dec : List UInt8 → Option (List Char)) (printable : List Char → Bool) (b : List UInt8) : List Char × List Char :=
  labelledRow messageTextLabel.toList messageHexLabel.toList dec printable b

theorem read_noteRow (dec : List UInt8 → Option (List Char)) (enc : List Char → List UInt8)
    (hround : ∀ b s, dec b = some s → enc s = b) (printable : List Char → Bool) (b : List UInt8) :
    readLabelled noteTextLabel.toList enc (noteRow dec printable b) = some (b.map UInt8.toNat) :=
  read_labelledRow noteTextLabel.toList noteHexLabel.toList (by decide) dec enc hround (fun s => !s.isEmpty && printable s) b

theorem noteRow_injective (dec : List UInt8 → Option (List Char)) (enc : List Char → List UInt8)
    (hround : ∀ b s, dec b = some s → enc s = b) (printable : List Char → Bool) (b c : List UInt8)
    (h : noteRow dec printable b = noteRow dec printable c) : b = c :=
  labelledRow_injective noteTextLabel.toList noteHexLabel.toList (by decide) dec enc hround (fun s => !s.isEmpty && printable s) b c h

theorem read_messageRow (dec : List UInt8 → Option (List Char)) (enc : List Char → List UInt8)
    (hround : ∀ b s, dec b = some s → enc s = b) (printable : List Char → Bool) (b : List UInt8) :
    readLabelled messageTextLabel.toList enc (messageRow dec printable b) = some (b.map UInt8.toNat) :=
  read_labelledRow messageTextLabel.toList messageHexLabel.toList (by decide) dec enc hround printable b

theorem messageRow_injective (dec : List UInt8 → Option (List Char)) (enc : List Char → List UInt8)
    (hround : ∀ b s, dec b = some s → enc s = b) (printable : List Char → Bool) (b c : List UInt8)
    (h : messageRow dec printable b = messageRow dec printable c) : b = c :=
  labelledRow_injective messageTextLabel.toList messageHexLabel.toList (by decide) dec enc hround printable b c h

/-! ## The Kotlin the definitions above transcribe -/

/-- Each file, and the lines of it that a definition above transcribes. The two label lines are built from the label strings above,
so a label changed on one side breaks the check. -/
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
  ("../core/model/src/main/kotlin/app/airvault/core/model/Review.kt", r#"    is DisplayValue.Text -> text
    is DisplayValue.Message -> text
    is DisplayValue.Bytes -> "0x" + hexText(bytes)
"#),
  ("../core/model/src/main/kotlin/app/airvault/core/model/Printable.kt", r#"fun printableText(bytes: ByteArray): String? = try {
    val text = StandardCharsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes))
        .toString()
    text.takeIf { it.isNotEmpty() && isPrintableText(text) }
} catch (e: CharacterCodingException) {
    null
}
"#),
  ("../chains/algorand/signer/src/main/kotlin/app/airvault/chains/algorand/signer/AlgorandReview.kt", r#"private fun noteValue(note: ByteArray): DisplayValue? = when {
    note.isEmpty() -> null
    else -> printableText(note)?.let { DisplayValue.Text(it) } ?: DisplayValue.Bytes(note)
}
"#),
  ("../chains/algorand/signer/src/main/kotlin/app/airvault/chains/algorand/signer/AlgorandReview.kt",
    "listOfNotNull(noteValue(field.note)?.let { ReviewRow(if (it is DisplayValue.Text) \"" ++ noteTextLabel ++
      "\" else \"" ++ noteHexLabel ++ "\", it, Fields.note) }),"),
  ("../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/EvmReview.kt", r#"private fun messageValue(bytes: ByteArray): DisplayValue =
    printableMessage(bytes)?.let { DisplayValue.Message(it) } ?: DisplayValue.Bytes(bytes)
"#),
  ("../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/EvmReview.kt", r#"private fun printableMessage(bytes: ByteArray): String? =
    utf8OrNull(bytes)?.takeIf { text -> isPrintableText(text) }
"#),
  ("../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/EvmReview.kt", r#"private fun utf8OrNull(bytes: ByteArray): String? = try {
    StandardCharsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes))
        .toString()
} catch (e: CharacterCodingException) {
    null
}
"#),
  ("../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/EvmReview.kt",
    "val label = if (value is DisplayValue.Message) \"" ++ messageTextLabel ++ "\" else \"" ++ messageHexLabel ++ "\"")]

/-! ## Source pins (FS-660, #2328): each pinned snippet occurs exactly once outside comments, inside the declaration it names -/
-- BEGIN PIN HELPER (identical in every file of islands/lean; Pin.lean checks the copies)

/-- What the scanner is inside: a string, a raw string, or the code of a `${…}` template at a brace depth. -/
inductive PinFrame where
  | str
  | raw
  | tmpl (depth : Nat)

/-- The Kotlin or Rust text `s` with every comment (`//` to the end of the line, and `/* … */`, which nests) replaced by spaces, newlines
kept, so a snippet in a comment matches nothing. Strings, Kotlin raw strings, `${…}` templates and character literals are read as Kotlin
reads them, so `//` or `/*` inside a string is not a comment. -/
def pinCode (s : String) : Array Char := Id.run do
  let cs := s.toList.toArray
  let n := cs.size
  let ch (k : Nat) : Char := cs.getD k ' '
  let mut out : Array Char := Array.mkEmpty n
  let mut i := 0
  let mut stack : List PinFrame := []
  for _ in [0:n] do
    if i ≥ n then break
    let c := ch i
    match stack with
    | .str :: rest =>
      if c == '\\' then out := out.push c |>.push (ch (i + 1)); i := i + 2
      else if c == '"' then out := out.push c; stack := rest; i := i + 1
      else if c == '$' && ch (i + 1) == '{' then out := out.push c |>.push '{'; stack := .tmpl 0 :: stack; i := i + 2
      else out := out.push c; i := i + 1
    | .raw :: rest =>
      if c == '"' && ch (i + 1) == '"' && ch (i + 2) == '"' then
        out := out.push c |>.push c |>.push c; stack := rest; i := i + 3
      else if c == '$' && ch (i + 1) == '{' then out := out.push c |>.push '{'; stack := .tmpl 0 :: stack; i := i + 2
      else out := out.push c; i := i + 1
    | _ =>
      if c == '/' && ch (i + 1) == '/' then
        while i < n && ch i != '\n' do out := out.push ' '; i := i + 1
      else if c == '/' && ch (i + 1) == '*' then
        let mut depth := 0
        repeat
          if i ≥ n then break
          if ch i == '/' && ch (i + 1) == '*' then depth := depth + 1; out := out.push ' ' |>.push ' '; i := i + 2
          else if ch i == '*' && ch (i + 1) == '/' then
            depth := depth - 1; out := out.push ' ' |>.push ' '; i := i + 2
            if depth == 0 then break
          else out := out.push (if ch i == '\n' then '\n' else ' '); i := i + 1
      else if c == '"' && ch (i + 1) == '"' && ch (i + 2) == '"' then
        out := out.push c |>.push c |>.push c; stack := .raw :: stack; i := i + 3
      else if c == '"' then out := out.push c; stack := .str :: stack; i := i + 1
      else if c == '\'' && (ch (i + 1) == '\\' || ch (i + 2) == '\'') then
        -- A character literal; a quote that does not close one at once is a Rust lifetime, read as code.
        out := out.push c; i := i + 1
        while i < n && ch i != '\'' do
          if ch i == '\\' then out := out.push '\\'; i := i + 1
          out := out.push (ch i); i := i + 1
        if i < n then out := out.push '\''; i := i + 1
      else
        match stack with
        | .tmpl d :: rest =>
          if c == '{' then stack := .tmpl (d + 1) :: rest
          else if c == '}' then stack := if d == 0 then rest else .tmpl (d - 1) :: rest
        | _ => pure ()
        out := out.push c; i := i + 1
  return out

/-- The positions at which `pat` occurs in `text`, overlapping ones included. -/
def pinFind (text pat : Array Char) : List Nat := Id.run do
  let mut found : List Nat := []
  if pat.size == 0 || pat.size > text.size then return found
  for i in [0:text.size - pat.size + 1] do
    if (List.range pat.size).all fun k => text[i + k]! == pat[k]! then found := found ++ [i]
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

/-- Fails unless the Kotlin or Rust `source` holds `snippet` exactly once outside comments, and either `within` names the first
line of the declaration that holds it (itself exactly once outside comments), or, with no `within`, the snippet starts a line: it
is then whole declarations, named by their own first lines. Comments inside `snippet` are ignored the same way. -/
def pinCheck (file : String) (within : Option String) (snippet source : String) : Except String Unit := do
  let code := pinCode source
  let pat := (pinCode snippet).toList.reverse.dropWhile (· == ' ') |>.reverse.toArray
  match pinFind code pat, within with
  | [p], none =>
    unless p == 0 || code[p - 1]! == '\n' do
      throw s!"{file}: these lines do not start a line, and no declaration is named to hold them:\n{snippet}"
  | [p], some head => match pinFind code (pinCode head) with
    | [q] =>
      unless q ≤ p && p + pat.size ≤ pinBlockEnd code q do
        throw s!"{file}: these lines are not inside the declaration `{head}`:\n{snippet}"
    | hs => throw s!"{file}: the declaration `{head}` occurs {hs.length} times outside comments, not once"
  | ps, _ => throw s!"{file}: these lines occur {ps.length} times outside comments, not once:\n{snippet}"

-- END PIN HELPER

/-- The declaration that holds each pinned piece that does not start one: the piece's first line, and the declaration's first line. -/
def pinWithin : List (String × String) :=
  [("listOfNotNull(noteValue(field.note)?.let { ReviewRow(if (it is DisplayValue.Text) \"Note (Text)\" else \"Note (Hex)\", it, Fields.note) }),",
   "private fun AlgorandRequestReview.accounted(field: AlgoSignedField, chain: ChainId): Accounted = when (field) {"),
  ("val label = if (value is DisplayValue.Message) \"Message (Text)\" else \"Message (Hex)\"",
   "        private fun message(): Review {")]

/- Fails the check unless each piece transcribed above occurs exactly once outside comments in its file, inside the declaration
it transcribes (`pinCheck`, #2328): a change to any of it must change its transcription here, and then its proof must still go
through, and a stray copy in a comment or in another declaration does not satisfy it. -/
#eval show IO Unit from do
  for (file, text) in transcribed do
    let within := pinWithin.lookup (text.splitOn "\n" |>.headD "")
    match pinCheck file within text (← IO.FS.readFile file) with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/LabelledText.lean proves."
