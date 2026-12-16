/-!
# FS-656-P2: the Solana row text of a lookup-table account, a removed authority and instruction data

`accountText` (`chains/solana/signer/.../SolanaReview.kt`) shows an account that an address lookup table supplies as
`lookup table <address>, index <n> (can't be checked offline)`. The New Authority row of a removal shows
`None (the authority is removed for good)` for a mint or freeze authority and `None (the authority is removed)` for any other. An instruction the decoder does not read shows its data as `0x` and the hex text
of its bytes (`Instruction Data`, from `SolanaInstruction.Raw.dataHex`, which is `toHex()` of the bytes).

This file proves that a reader who reads the lookup-table text the way it is written gets back its address and its index
(`read_lookupText`), that the data text reads back to the data bytes (`read_rawData`), and that no two lookup-table accounts show
the same text (`lookupText_injective`). `lookup_not_address`, `noAuthority_not_address` and `removed_not_address` show that none of the other
texts is the text of a plain address: a base58 address has no space, and each of these texts has one.

Trusted base, not proved here: the base58 alphabet, which has neither a comma nor a space, so an address is read back as it is
written (the TRUSTED codec, given as the hypothesis `',' ∉ a ∧ ' ' ∉ a`); the JDK's decimal text of an index that is not negative
(`dec`, as in `Amounts.lean`); the hex text of `hexText` (`Review.kt`, proved in `Hex.lean`). These enter the theorems as
hypotheses, not as axioms.

The last command of this file reads the Kotlin files and fails if they no longer contain the transcribed lines exactly once outside comments, in place (`pinCheck`). The
lookup-table text and the removed-authority row are built from the Lean strings they show, so a change on either side fails it.

Check, from `islands/`: `lean lean/RowText.lean`. Core Lean 4 only (`scripts/ci/run-step.sh` pins the release); no Mathlib.
A Lean file cannot import another, so the digit and hex definitions are copied below, and their Kotlin is pinned again at the end.
-/

set_option warningAsError true

/-! ## Digits (copied from `Amounts.lean`; its `digitVal` is `decDigitVal` here, since the hex reader below has a `digitVal`) -/

/-- The character of a decimal digit `d < 10`. -/
def digitChar (d : Nat) : Char := Char.ofNat (48 + d)

/-- The digit a reader reads from a decimal digit character. -/
def decDigitVal (c : Char) : Nat := c.toNat - 48

theorem decDigitVal_digitChar : ∀ d, d < 10 → decDigitVal (digitChar d) = d := by decide

theorem digitChar_ne_space : ∀ d, d < 10 → digitChar d ≠ ' ' := by decide

/-- `BigInteger.toString()` of `n ≥ 0`: its decimal digits, most significant first, with no leading zero. -/
def dec (n : Nat) : List Char :=
  if n < 10 then [digitChar n] else dec (n / 10) ++ [digitChar (n % 10)]
termination_by n
decreasing_by omega

/-- A reader's value of a run of decimal digits. -/
def val (l : List Char) : Nat := l.foldl (fun acc c => acc * 10 + decDigitVal c) 0

theorem foldl_val_append (a : Nat) (l : List Char) (c : Char) :
    (l ++ [c]).foldl (fun acc c => acc * 10 + decDigitVal c) a =
      l.foldl (fun acc c => acc * 10 + decDigitVal c) a * 10 + decDigitVal c := by
  simp [List.foldl_append]

theorem val_dec (n : Nat) : val (dec n) = n := by
  induction n using dec.induct with
  | case1 n h =>
    unfold dec val
    simp [h, decDigitVal_digitChar n h]
  | case2 n h ih =>
    unfold val at *
    rw [dec, ite_eq_right h, foldl_val_append, ih, decDigitVal_digitChar _ (Nat.mod_lt _ (by decide))]
    omega

theorem dec_no_space (n : Nat) : ' ' ∉ dec n := by
  induction n using dec.induct with
  | case1 n h =>
    rw [dec, ite_eq_left h]
    simpa [eq_comm] using digitChar_ne_space n h
  | case2 n h ih =>
    rw [dec, ite_eq_right h]
    simp only [List.mem_append, List.mem_singleton, not_or]
    exact ⟨ih, fun e => digitChar_ne_space _ (Nat.mod_lt _ (by decide)) e.symm⟩

/-! ## The hex text of bytes (copied from `QuotedText.lean`, which copies `Hex.lean`) -/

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

/-- A reader's bytes from a hex form: the `0x` prefix, then the hex text. -/
def readHexText : List Char → Option (List Nat)
  | '0' :: 'x' :: rest => readHex rest
  | _ => none

/-! ## The text of a lookup-table account, the removed authority and the instruction data -/

/-- The start of the text: `lookup table `, then the address of the table. -/
def lookupStart : String := "lookup table "

/-- The words after the address: the comma, then `index `. -/
def indexWord : String := ", index "

/-- The note after the index: Lensly cannot check the table offline. -/
def unknownNote : String := " (can't be checked offline)"

/-- The New Authority text of a removed mint or freeze authority. -/
def noAuthorityText : String := "None (the authority is removed for good)"

/-- The New Authority text of any other removed authority (#4083). -/
def removedText : String := "None (the authority is removed)"

/-- The text `accountText` writes for an account that a lookup table supplies: the table's address `a` and the index `i`. -/
def lookupText (a : List Char) (i : Nat) : List Char :=
  lookupStart.toList ++ a ++ indexWord.toList ++ dec i ++ unknownNote.toList

/-- The text before the first `c`, or all of the text when there is none. -/
def beforeChar (c : Char) (l : List Char) : List Char := l.takeWhile (· != c)

theorem beforeChar_append (c : Char) (a s : List Char) (hc : c ∉ a) : beforeChar c (a ++ c :: s) = a := by
  unfold beforeChar
  rw [List.takeWhile_append_of_pos (fun x hx => by
    have : x ≠ c := fun e => hc (e ▸ hx)
    simpa using this)]
  simp

/-- The address and the index a reader reads from a lookup-table text: the address is the text up to the comma, and the index is
the number that `val` reads up to the space that starts `unknownNote`. -/
def readLookup (t : List Char) : List Char × Nat :=
  let body := t.drop lookupStart.toList.length
  let address := beforeChar ',' body
  (address, val (beforeChar ' ' (body.drop (address.length + indexWord.toList.length))))

/-- A reader reads back the address and the index of a lookup-table text, for an address with no comma and no space. -/
theorem read_lookupText (a : List Char) (i : Nat) (ha : ',' ∉ a ∧ ' ' ∉ a) :
    readLookup (lookupText a i) = (a, i) := by
  have hbody : (lookupText a i).drop lookupStart.toList.length =
      a ++ (indexWord.toList ++ (dec i ++ unknownNote.toList)) := by
    simp only [lookupText, List.append_assoc]
    exact List.drop_left' rfl
  have hA : beforeChar ',' (a ++ (indexWord.toList ++ (dec i ++ unknownNote.toList))) = a := by
    have hc : indexWord.toList = ',' :: " index ".toList := rfl
    rw [hc, List.cons_append]
    exact beforeChar_append ',' a _ ha.1
  have hB : (a ++ (indexWord.toList ++ (dec i ++ unknownNote.toList))).drop
      (a.length + indexWord.toList.length) = dec i ++ unknownNote.toList := by
    rw [← List.length_append, ← List.append_assoc]
    exact List.drop_left' rfl
  have hC : beforeChar ' ' (dec i ++ unknownNote.toList) = dec i := by
    have hn : unknownNote.toList = ' ' :: "(can't be checked offline)".toList := rfl
    rw [hn]
    exact beforeChar_append ' ' (dec i) _ (dec_no_space i)
  simp only [readLookup]
  rw [hbody, hA, hB, hC, val_dec]

/-- Two different lookup-table accounts never show the same text. -/
theorem lookupText_injective (a b : List Char) (i j : Nat) (ha : ',' ∉ a ∧ ' ' ∉ a) (hb : ',' ∉ b ∧ ' ' ∉ b)
    (h : lookupText a i = lookupText b j) : a = b ∧ i = j := by
  have h1 := read_lookupText a i ha
  rw [h, read_lookupText b j hb] at h1
  exact ⟨(Prod.mk.inj h1).1.symm, (Prod.mk.inj h1).2.symm⟩

/-- The text of a lookup-table account is not the text of an address: an address has no space, and this text has one. -/
theorem lookup_not_address (a : List Char) (i : Nat) (b : List Char) (hb : ' ' ∉ b) : lookupText a i ≠ b := by
  intro h
  apply hb
  rw [← h]
  have hsp : ' ' ∈ lookupStart.toList := by decide
  simp only [lookupText, List.mem_append]
  exact Or.inl (Or.inl (Or.inl (Or.inl hsp)))

/-- The removed-authority text is not the text of an address either: it has a space. -/
theorem noAuthority_not_address (b : List Char) (hb : ' ' ∉ b) : noAuthorityText.toList ≠ b := by
  intro h
  apply hb
  rw [← h]
  decide

/-- The same for the text of the other removed authorities. -/
theorem removed_not_address (b : List Char) (hb : ' ' ∉ b) : removedText.toList ≠ b := by
  intro h
  apply hb
  rw [← h]
  decide

/-- The text of the data of an instruction the decoder does not read: `0x`, then the hex text of its bytes. -/
def rawDataText (d : List Nat) : List Char := "0x".toList ++ hexText d

/-- Reading the data text gives back the data bytes. -/
theorem read_rawData (d : List Nat) (h : ∀ b ∈ d, b < 256) : readHexText (rawDataText d) = some d := by
  show readHexText ('0' :: 'x' :: hexText d) = some d
  exact read_hexText d h

/-! ## The Kotlin the definitions above transcribe -/

/-- Each file, and the lines of it that a definition above transcribes. The lookup-table lines and the removed-authority row are
built from the Lean strings they show. -/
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
  ("../chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/SolanaReview.kt",
    "private fun accountText(account: SolanaMessageAccount): String = when (account) {\n" ++
    "    is SolanaMessageAccount.Static -> account.address\n" ++
    "    is SolanaMessageAccount.Lookup ->\n" ++
    "        \"" ++ lookupStart ++ "${account.tableAddress}" ++ indexWord ++ "${account.tableIndex}" ++ unknownNote ++ "\"\n" ++
    "}\n"),
  ("../chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/SolanaReview.kt",
    "?: textRow(\"New Authority\", removedAuthorityText(instruction.authorityType), Fields.newAuthority),"),
  ("../chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/SolanaReview.kt",
    "private fun removedAuthorityText(type: Int): String =\n" ++
    "    if (type == 0 || type == 1) \"" ++ noAuthorityText ++ "\" else \"" ++ removedText ++ "\"\n"),
  ("../chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/SolanaReview.kt",
    r#"add(textRow("Instruction Data", "0x" + raw.dataHex, Fields.data))"#),
  ("../chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/SolanaInstructionDecoder.kt",
    r#"return decoded ?: SolanaInstruction.Raw(program, instruction.accountIndices, accounts, data.toHex(), knownProgram = readProgram)"#)]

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
  [("?: textRow(\"New Authority\", removedAuthorityText(instruction.authorityType), Fields.newAuthority),",
   "private fun SolanaRequestReview.detailRows(instruction: SolanaInstruction, chain: ChainId): List<ReviewRow> = when (instruction) {"),
  ("add(textRow(\"Instruction Data\", \"0x\" + raw.dataHex, Fields.data))",
   "private fun SolanaRequestReview.rawRows(raw: SolanaInstruction.Raw, chain: ChainId): List<ReviewRow> = buildList {"),
  ("return decoded ?: SolanaInstruction.Raw(program, instruction.accountIndices, accounts, data.toHex(), knownProgram = readProgram)",
   "private fun SolanaMessage.decodeInstruction(instruction: SolanaMessage.CompiledInstruction, first: Boolean): SolanaInstruction {")]

/- Fails the check unless each piece transcribed above occurs exactly once outside comments in its file, inside the declaration
it transcribes (`pinCheck`, #2328): a change to any of it must change its transcription here, and then its proof must still go
through, and a stray copy in a comment or in another declaration does not satisfy it. -/
#eval show IO Unit from do
  for (file, text) in transcribed do
    let within := pinWithin.lookup (text.splitOn "\n" |>.headD "")
    match pinCheck file within text (← IO.FS.readFile file) with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/RowText.lean proves."
