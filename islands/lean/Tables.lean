/-!
# FS-656-P2: the fixed texts of the review name the value they show

The review shows some texts from fixed tables, and each one names a value that the signature commits to. This file covers:
`boolText` (`core/model/.../DisplayText.kt`), the name of each transaction type (`txTypeText`, `EvmReview.kt`), the name and
signature of each contract call (`ContractCall.kt`), the name and signature of each batch shape (`Multicall.kt`), the text of each
Solana offchain format (`formatText`, `SolanaReview.kt`), the three texts of the Create Token Account row (`createFormText`, `SolanaReview.kt`), and the
text of each Solana authority type, with its numbered fallback (`authorityTypeText`, `SolanaReview.kt`).

The tables have no two entries that a reader could confuse: the call names and the call signatures are pairwise distinct, and so are
the batch shape signatures, the pairs of batch function name and deadline flag, the transaction type texts, the offchain format texts
and the three Create Token Account texts. `boolText_injective` says that the two booleans show different texts.
`authorityTypeText_injective` says that two different type numbers never show the same text, so the four named types and the
numbered fallback are told apart. `permit2RevokeTitle_not_name` says that the title of Permit2's revoke is no call's name. `tokenOrNft_not_name` says that the title `transferFrom (token or NFT)`, which `EvmReview.kt` gives
an unknown contract's `transferFrom`, is no call's name.

The tables are transcribed below. The last command of this file reads the Kotlin files and fails if they no longer contain the
transcribed lines exactly once outside comments, in place (`pinCheck`). Those lines are built from the table entries, so a change on either side fails the check.

Trusted base, not proved here: the Kotlin `when` on an enum or on an Int, which takes the arm of the value; and the decoder's
`data[1].toUByte().toInt()`, which reads the authority type byte as a number from 0 to 255 (Kotlin semantics).

Check, from `islands/`: `lean lean/Tables.lean`. Core Lean 4 only (`scripts/ci/run-step.sh` pins the release); no Mathlib.
A Lean file cannot import another, so the digit definitions of `Amounts.lean` are copied below, and their Kotlin is pinned again.
-/

set_option warningAsError true

/-! ## Booleans -/

/-- `boolText` of `DisplayText.kt`: the text of a boolean. -/
def boolText : Bool → List Char
  | true => "true".toList
  | false => "false".toList

theorem boolText_injective : ∀ a b : Bool, boolText a = boolText b → a = b := by decide

-- The shown text of each value, checked: a wrong string fails the file.
example : String.ofList (boolText true) = "true" := by decide

example : String.ofList (boolText false) = "false" := by decide

/-! ## Transaction types -/

/-- The transaction types of `txTypeText` in `EvmReview.kt`, each with its text, in the order of its `when`. -/
def txTypes : List (String × String) :=
  [("LEGACY_EIP155", "Legacy"), ("EIP2930", "EIP-2930"), ("EIP1559", "EIP-1559")]

theorem txTypes_nodup : (txTypes.map (·.2)).Nodup := by decide

/-! ## Contract calls -/

/-- One `ContractCall` of `ContractCall.kt`: the constant of its selector, its ABI name, its signature and its selector. -/
structure CallRow where
  constant : String
  name : String
  signature : String
  selector : String

/-- The seven calls that `ContractCall.decode` reads, in the order of `ContractCall.kt`. -/
def contractCalls : List CallRow :=
  [⟨"TRANSFER", "transfer", "transfer(address,uint256)", "a9059cbb"⟩,
   ⟨"APPROVE", "approve", "approve(address,uint256)", "095ea7b3"⟩,
   ⟨"TRANSFER_FROM", "transferFrom", "transferFrom(address,address,uint256)", "23b872dd"⟩,
   ⟨"INCREASE_ALLOWANCE", "increaseAllowance", "increaseAllowance(address,uint256)", "39509351"⟩,
   ⟨"DECREASE_ALLOWANCE", "decreaseAllowance", "decreaseAllowance(address,uint256)", "a457c2d7"⟩,
   ⟨"SET_APPROVAL_FOR_ALL", "setApprovalForAll", "setApprovalForAll(address,bool)", "a22cb465"⟩,
   ⟨"SAFE_TRANSFER_FROM", "safeTransferFrom", "safeTransferFrom(address,address,uint256)", "42842e0e"⟩]

theorem names_nodup : (contractCalls.map (·.name)).Nodup := by decide

theorem signatures_nodup : (contractCalls.map (·.signature)).Nodup := by decide

/-- `EvmReview.kt` titles Permit2's revoke (#3407, `Permit2Revoke.kt`) `approve (Permit2)`, a call that `ContractCall.decode` does not read. -/
def permit2RevokeTitle : String := "approve (Permit2)"

/-- The title of Permit2's revoke is no call's name, so it is not read as the ERC-20 `approve` or any other decoded call. -/
theorem permit2RevokeTitle_not_name : permit2RevokeTitle ∉ contractCalls.map (·.name) := by decide

/-- `EvmReview.kt` titles a `TransferFrom` of a contract it does not know `${call.name} (token or NFT)`. For `transferFrom` that
title is no call's name. -/
theorem tokenOrNft_not_name : "transferFrom (token or NFT)" ∉ contractCalls.map (·.name) := by decide

/-! ## Batch shapes -/

/-- One `MulticallShape` of `Multicall.kt`: the constant of its entry, its selector, function and signature, and whether it has
a deadline. -/
structure ShapeRow where
  constant : String
  selector : String
  function : String
  signature : String
  hasDeadline : Bool

def bytesArray : ShapeRow := ⟨"BYTES_ARRAY", "ac9650d8", "multicall", "multicall(bytes[])", false⟩

def deadlineBytesArray : ShapeRow := ⟨"DEADLINE_BYTES_ARRAY", "5ae401dc", "multicall", "multicall(uint256,bytes[])", true⟩

def aggregate : ShapeRow := ⟨"AGGREGATE", "252dba42", "aggregate", "aggregate((address,bytes)[])", false⟩

def aggregate3 : ShapeRow := ⟨"AGGREGATE3", "82ad56cb", "aggregate3", "aggregate3((address,bool,bytes)[])", false⟩

def aggregate3Value : ShapeRow :=
  ⟨"AGGREGATE3_VALUE", "174dea71", "aggregate3Value", "aggregate3Value((address,bool,uint256,bytes)[])", false⟩

/-- The five shapes of `MulticallShape`, in the order of the enum. -/
def shapes : List ShapeRow := [bytesArray, deadlineBytesArray, aggregate, aggregate3, aggregate3Value]

theorem shape_signatures_nodup : (shapes.map (·.signature)).Nodup := by decide

theorem shape_function_deadline_nodup : (shapes.map fun s => (s.function, s.hasDeadline)).Nodup := by decide

/-! ## Solana texts -/

/-- The offchain formats of `formatText` in `SolanaReview.kt`, each with its text, in the order of its `when`. -/
def formats : List (String × String) :=
  [("RESTRICTED_ASCII", "Restricted ASCII"), ("LIMITED_UTF8", "Limited UTF-8")]

theorem formats_nodup : (formats.map (·.2)).Nodup := by decide

/-- The data forms of an Associated Token Account create in `createFormText` of `SolanaReview.kt`, each with the text of its Create Token
Account row, in the order of its `when`: no data, the Create tag 0, the CreateIdempotent tag 1. -/
def createForms : List (String × String) :=
  [("BARE", "fails if it exists"), ("CREATE", "fails if it exists (form 0)"), ("IDEMPOTENT", "only if missing")]

theorem createTokenAccount_nodup : (createForms.map (·.2)).Nodup := by decide

/-! ## Authority types -/

/-- The character of a decimal digit `d < 10`. -/
def digitChar (d : Nat) : Char := Char.ofNat (48 + d)

/-- The digit a reader reads from a character. -/
def digitVal (c : Char) : Nat := c.toNat - 48

theorem digitVal_digitChar : ∀ d, d < 10 → digitVal (digitChar d) = d := by decide

/-- `BigInteger.toString()` of `n ≥ 0`: its decimal digits, most significant first, with no leading zero. -/
def dec (n : Nat) : List Char :=
  if n < 10 then [digitChar n] else dec (n / 10) ++ [digitChar (n % 10)]
termination_by n
decreasing_by omega

/-- A reader's value of a run of decimal digits. -/
def val (l : List Char) : Nat := l.foldl (fun acc c => acc * 10 + digitVal c) 0

theorem foldl_val_append (a : Nat) (l : List Char) (c : Char) :
    (l ++ [c]).foldl (fun acc c => acc * 10 + digitVal c) a = l.foldl (fun acc c => acc * 10 + digitVal c) a * 10 + digitVal c := by
  simp [List.foldl_append]

theorem val_dec (n : Nat) : val (dec n) = n := by
  induction n using dec.induct with
  | case1 n h =>
    unfold dec val
    simp [h, digitVal_digitChar n h]
  | case2 n h ih =>
    unfold val at *
    rw [dec, ite_eq_right h, foldl_val_append, ih, digitVal_digitChar _ (Nat.mod_lt _ (by decide))]
    omega

def fallbackWord : List Char := "Authority type ".toList

/-- `authorityTypeText` of `SolanaReview.kt`: the four named types, and the number of any other type. -/
def authorityTypeText (n : Nat) : List Char :=
  match n with
  | 0 => "Mint tokens".toList
  | 1 => "Freeze account".toList
  | 2 => "Account owner".toList
  | 3 => "Close account".toList
  | k => fallbackWord ++ dec k

theorem table_not_fallback : ∀ n, n < 4 → ∀ r, authorityTypeText n ≠ fallbackWord ++ r := by
  intro n hn r h
  have h' := congrArg (List.take 15) h
  rcases (by omega : n = 0 ∨ n = 1 ∨ n = 2 ∨ n = 3) with rfl | rfl | rfl | rfl <;>
    simp [authorityTypeText, fallbackWord] at h' <;> (revert h'; decide)

theorem fallback_eq (n : Nat) (h : 4 ≤ n) : authorityTypeText n = fallbackWord ++ dec n := by
  unfold authorityTypeText; split <;> first | omega | rfl

theorem authorityTypeText_injective (m n : Nat) (h : authorityTypeText m = authorityTypeText n) : m = n := by
  by_cases hm : m < 4 <;> by_cases hn : n < 4
  · rcases (by omega : m = 0 ∨ m = 1 ∨ m = 2 ∨ m = 3) with rfl | rfl | rfl | rfl <;>
    rcases (by omega : n = 0 ∨ n = 1 ∨ n = 2 ∨ n = 3) with rfl | rfl | rfl | rfl <;>
    first | rfl | (revert h; decide)
  · have := fallback_eq n (by omega)
    exact absurd (h.trans this) (table_not_fallback m hm _)
  · have := fallback_eq m (by omega)
    exact absurd (h.symm.trans this) (table_not_fallback n hn _)
  · have e1 := fallback_eq m (by omega)
    have e2 := fallback_eq n (by omega)
    rw [e1, e2] at h
    have := congrArg val (List.append_cancel_left h)
    rwa [val_dec, val_dec] at this

/-! ## The Kotlin the tables transcribe -/

/-- `txTypeText` of `EvmReview.kt`, whole. -/
def txTypeWhen : String :=
  "private fun txTypeText(type: TxType): String = when (type) {\n" ++
    String.join (txTypes.map fun (c, t) => s!"    TxType.{c} -> \"{t}\"\n") ++ "}"

/-- `formatText` of `SolanaReview.kt`, whole. -/
def formatWhen : String :=
  "private fun formatText(format: SolanaOffchainMessage.Format): String = when (format) {\n" ++
    String.join (formats.map fun (c, t) => s!"    SolanaOffchainMessage.Format.{c} -> \"{t}\"\n") ++ "}"

/-- `createFormText` of `SolanaReview.kt`, whole. -/
def createFormWhen : String :=
  "private fun createFormText(form: CreateForm): String = when (form) {\n" ++
    String.join (createForms.map fun (c, t) => s!"    CreateForm.{c} -> \"{t}\"\n") ++ "}"

/-- `authorityTypeText` of `SolanaReview.kt`, whole: the arms are the function's own texts. -/
def authorityWhen : String :=
  "private fun authorityTypeText(type: Int): String = when (type) {\n" ++
    String.join ((List.range 4).map fun k => s!"    {k} -> \"{String.ofList (authorityTypeText k)}\"\n") ++
    s!"    else -> \"{String.ofList fallbackWord}$type\"\n}"

/-- The entry of a shape in the enum of `Multicall.kt`. `other` holds the flags that the proof does not read; the deadline flag
comes from the table. -/
def shapeLine (r : ShapeRow) (other : String) : String :=
  let deadline := if r.hasDeadline then ", hasDeadline = true" else ""
  s!"    {r.constant}(\"{r.selector}\", \"{r.function}\", \"{r.signature}\"{deadline}{other}),"

/-- The `AGGREGATE3_VALUE` entry of `Multicall.kt`, whole: its arguments are one to a line. -/
def aggregate3ValueLines : String :=
  s!"    {aggregate3Value.constant}(\n        \"{aggregate3Value.selector}\",\n        \"{aggregate3Value.function}\",\n        \"{aggregate3Value.signature}\",\n        hasTarget = true,\n        hasAllowFailure = true,\n        hasValue = true,\n    ),"

/-- The supertype call of each subclass of `ContractCall.kt`, and the constant of each selector. -/
def contractCallLines : List (String × String) :=
  let kt := "../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/ContractCall.kt"
  contractCalls.map (fun c => (kt, s!"ContractCall(\"{c.name}\", \"{c.signature}\")")) ++
    contractCalls.map (fun c => (kt, s!"private const val {c.constant} = \"{c.selector}\""))

/-- Each file, and the lines of it that a definition above transcribes. -/
def transcribed : List (String × String) :=
  [("../core/model/src/main/kotlin/app/airvault/core/model/DisplayText.kt",
      s!"fun boolText(value: Boolean): String = if (value) \"{String.ofList (boolText true)}\" else \"{String.ofList (boolText false)}\"\n"),
    ("../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/EvmTypedReview.kt",
      "    is TypedValue.FlagValue -> boolText(value.value)\n"),
    ("../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/EvmReview.kt",
      "            if (shape.hasAllowFailure) add(ParamRow(\"allowFailure (bool)\", DisplayValue.Text(boolText(checkNotNull(inner.allowFailure))), \"allowFailure\"))\n"),
    ("../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/EvmReview.kt", txTypeWhen),
    ("../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/EvmReview.kt",
      s!"private const val PERMIT2_REVOKE_TITLE = \"{permit2RevokeTitle}\""),
    ("../chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/SolanaReview.kt", formatWhen),
    ("../chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/SolanaReview.kt",
      "textRow(\"Create Token Account\", createFormText(instruction.form), Fields.idempotent),"),
    ("../chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/SolanaReview.kt", createFormWhen),
    ("../chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/SolanaReview.kt", authorityWhen),
    ("../chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/SolanaInstructionDecoder.kt",
      "authorityType = data[1].toUByte().toInt()"),
    ("../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/Multicall.kt", shapeLine bytesArray ""),
    ("../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/Multicall.kt", shapeLine deadlineBytesArray ""),
    ("../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/Multicall.kt", shapeLine aggregate ", hasTarget = true"),
    ("../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/Multicall.kt",
      shapeLine aggregate3 ", hasTarget = true, hasAllowFailure = true"),
    ("../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/Multicall.kt", aggregate3ValueLines)] ++
  contractCallLines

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
  [("    is TypedValue.FlagValue -> boolText(value.value)",
    "private fun valueText(type: String, value: TypedValue): String = when (value) {"),
  ("            if (shape.hasAllowFailure) add(ParamRow(\"allowFailure (bool)\", DisplayValue.Text(boolText(checkNotNull(inner.allowFailure))), \"allowFailure\"))",
    "        private fun flagsOf(shape: MulticallShape, inner: InnerCall): List<ParamRow> = buildList {"),
  ("textRow(\"Create Token Account\", createFormText(instruction.form), Fields.idempotent),",
   "private fun SolanaRequestReview.detailRows(instruction: SolanaInstruction, chain: ChainId): List<ReviewRow> = when (instruction) {"),
  ("authorityType = data[1].toUByte().toInt()",
   "private fun tokenSetAuthority(program: SolanaMessageAccount, accounts: List<SolanaMessageAccount>, data: ByteArray): SolanaInstruction? {"),
  ("ContractCall(\"transfer\", \"transfer(address,uint256)\")",
   "    class Transfer(val to: String, val value: BigInteger) : ContractCall(\"transfer\", \"transfer(address,uint256)\")"),
  ("ContractCall(\"approve\", \"approve(address,uint256)\")",
   "    class Approve(val spender: String, val value: BigInteger) : ContractCall(\"approve\", \"approve(address,uint256)\") {"),
  ("ContractCall(\"transferFrom\", \"transferFrom(address,address,uint256)\")",
   "    class TransferFrom(val from: String, val to: String, val value: BigInteger) :"),
  ("ContractCall(\"increaseAllowance\", \"increaseAllowance(address,uint256)\")",
   "    class IncreaseAllowance(val spender: String, val addedValue: BigInteger) :"),
  ("ContractCall(\"decreaseAllowance\", \"decreaseAllowance(address,uint256)\")",
   "    class DecreaseAllowance(val spender: String, val subtractedValue: BigInteger) :"),
  ("ContractCall(\"setApprovalForAll\", \"setApprovalForAll(address,bool)\")",
   "    class SetApprovalForAll(val operator: String, val approved: Boolean) :"),
  ("ContractCall(\"safeTransferFrom\", \"safeTransferFrom(address,address,uint256)\")",
   "    class SafeTransferFrom(val from: String, val to: String, val tokenId: BigInteger) :")] ++
  contractCalls.map fun c =>
    (s!"private const val {c.constant} = \"{c.selector}\"", s!"        private const val {c.constant} = \"{c.selector}\"")

/- Fails the check unless each piece transcribed above occurs exactly once outside comments in its file, inside the declaration
it transcribes (`pinCheck`, #2328): a change to any of it must change its transcription here, and then its proof must still go
through, and a stray copy in a comment or in another declaration does not satisfy it. -/
#eval show IO Unit from do
  for (file, text) in transcribed do
    let within := pinWithin.lookup (text.splitOn "\n" |>.headD "")
    match pinCheck file within text (← IO.FS.readFile file) with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/Tables.lean proves."
