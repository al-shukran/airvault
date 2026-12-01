/-!
# FS-656-P2: the Solana row text of a lookup-table account, a removed authority and instruction data

`accountText` (`chains/solana/signer/.../SolanaReview.kt`) shows an account that an address lookup table supplies as
`lookup table <address>, index <n> (can't be checked offline)`. The New Authority row of a removal shows
`None (the authority is removed for good)`. An instruction the decoder does not read shows its data as `0x` and the hex text
of its bytes (`Instruction Data`, from `SolanaInstruction.Raw.dataHex`, which is `toHex()` of the bytes).

This file proves that a reader who reads the lookup-table text the way it is written gets back its address and its index
(`read_lookupText`), that the data text reads back to the data bytes (`read_rawData`), and that no two lookup-table accounts show
the same text (`lookupText_injective`). `lookup_not_address` and `noAuthority_not_address` show that neither of the other two
texts is the text of a plain address: a base58 address has no space, and both of these texts have one.

Trusted base, not proved here: the base58 alphabet, which has neither a comma nor a space, so an address is read back as it is
written (the TRUSTED codec, given as the hypothesis `',' ∉ a ∧ ' ' ∉ a`); the JDK's decimal text of an index that is not negative
(`dec`, as in `Amounts.lean`); the hex text of `hexText` (`Review.kt`, proved in `Hex.lean`). These enter the theorems as
hypotheses, not as axioms.

The last command of this file reads the Kotlin files and fails if they no longer contain the transcribed lines verbatim. The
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

/-- The New Authority text of a removal. -/
def noAuthorityText : String := "None (the authority is removed for good)"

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
    "?: textRow(\"New Authority\", \"" ++ noAuthorityText ++ "\", Fields.newAuthority),"),
  ("../chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/SolanaReview.kt",
    r#"add(textRow("Instruction Data", "0x" + raw.dataHex, Fields.data))"#),
  ("../chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/SolanaInstructionDecoder.kt",
    r#"return decoded ?: SolanaInstruction.Raw(program, instruction.accountIndices, accounts, data.toHex(), knownProgram = readProgram)"#)]

/- Fails the check when a Kotlin file no longer contains, verbatim, the lines proved above: a change to any of them must change its
transcription here, and then its proof must still go through. -/
#eval show IO Unit from do
  for (file, kotlin) in transcribed do
    let source ← IO.FS.readFile file
    unless (source.splitOn kotlin).length > 1 do
      throw <| IO.userError s!"{file} no longer contains these lines, which lean/RowText.lean proves:\n{kotlin}"
