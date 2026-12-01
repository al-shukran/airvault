/-!
# FS-656-P2: the fixed texts of the review name the value they show

The review shows some texts from fixed tables, and each one names a value that the signature commits to. This file covers:
`boolText` (`core/model/.../DisplayText.kt`), the name of each transaction type (`txTypeText`, `EvmReview.kt`), the name and
signature of each contract call (`ContractCall.kt`), the name and signature of each batch shape (`Multicall.kt`), the text of each
Solana offchain format (`formatText`, `SolanaReview.kt`), the two texts of the Create Token Account row (`SolanaReview.kt`), and the
text of each Solana authority type, with its numbered fallback (`authorityTypeText`, `SolanaReview.kt`).

The tables have no two entries that a reader could confuse: the call names and the call signatures are pairwise distinct, and so are
the batch shape signatures, the pairs of batch function name and deadline flag, the transaction type texts, the offchain format texts
and the two Create Token Account texts. `boolText_injective` says that the two booleans show different texts.
`authorityTypeText_injective` says that two different type numbers never show the same text, so the four named types and the
numbered fallback are told apart. `tokenOrNft_not_name` says that the title `transferFrom (token or NFT)`, which `EvmReview.kt` gives
an unknown contract's `transferFrom`, is no call's name.

The tables are transcribed below. The last command of this file reads the Kotlin files and fails if they no longer contain the
transcribed lines verbatim. Those lines are built from the table entries, so a change on either side fails the check.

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

/-- The two texts of the Create Token Account row: `if (instruction.idempotent) "only if missing" else "fails if it exists"`. -/
def onlyIfMissing : String := "only if missing"

def failsIfExists : String := "fails if it exists"

theorem createTokenAccount_nodup : [onlyIfMissing, failsIfExists].Nodup := by decide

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
      s!"fun boolText(value: Boolean): String = if (value) \"{String.ofList (boolText true)}\" else \"{String.ofList (boolText false)}\""),
    ("../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/EvmReview.kt", txTypeWhen),
    ("../chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/SolanaReview.kt", formatWhen),
    ("../chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/SolanaReview.kt",
      s!"textRow(\"Create Token Account\", if (instruction.idempotent) \"{onlyIfMissing}\" else \"{failsIfExists}\", Fields.idempotent),"),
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

/- Fails the check when a Kotlin file no longer contains, verbatim, the lines proved above: a change to any of them must change its
transcription here, and then its proof must still go through. -/
#eval show IO Unit from do
  for (file, kotlin) in transcribed do
    let source ← IO.FS.readFile file
    unless (source.splitOn kotlin).length > 1 do
      throw <| IO.userError s!"{file} no longer contains these lines, which lean/Tables.lean proves:\n{kotlin}"
