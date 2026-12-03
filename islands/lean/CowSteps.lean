/-!
# FS-660 properties 2 and 3: the step the CoW Protocol describer chooses for a pre-signature

`CowSteps` (`chains/evm/signer/src/main/kotlin/app/lensly/core/registry/CowSteps.kt`) reads a `setPreSignature(bytes,bool)` call on
the approved CoW Protocol settlement contract. It chooses when to read the call, and which part of the order UID fills each part of
the line it builds: the order's digest, its owner and its expiry, and the owner it checks against the caller. This file proves that
choice equal to the settlement's own:

- `the_pre_signature_chooses_the_settlements_effect`: for every value of the signed flag and whether the UID's owner is the caller,
  the describer reads the call exactly when the settlement runs it and Lensly reads it (`spec`), with the ABI types the settlement
  decodes, the effect `spec` names, and each part filled by the bytes of the UID the settlement reads for it.
- `the_uid_parts_are_the_settlements`: the UID is 56 bytes, and the settlement's three parts are whole values that cover it.
- `the_signature_is_the_settlements` and `the_deployment_is_the_approved_one`: the signature, the arguments the describer reads the
  UID and the flag from, and the approved address.
- `the_selector_is_the_settlements`: the selector `setPreSignature` is called with is the first four bytes of the Keccak-256 hash of
  its signature, checked by the kernel; the Kotlin constant `SELECTOR` is pinned to the same value, and so is the guard of `describe`
  that compares the call's selector with it (#2448).

`spec` is a model of the settlement, written from its source at the commit FS-660 pins: cowprotocol/contracts
ea0c36591b6da73b9ba4e2e2107897080c7f9b68, `src/contracts/mixins/GPv2Signing.sol` (`setPreSignature`) and
`src/contracts/libraries/GPv2Order.sol` (`UID_LENGTH`, `extractOrderUidParams`). It is TRUSTED as that model (FS-660 Trusted Base):
each entry cites the lines it models.

`model` is the describer, transcribed. The last command of this file renders the Kotlin of every transcribed piece from `model`
(the constants, the guard of `describe`, the reads of the UID and the flag, the owner check, the line, and the byte ranges of the UID's parts) and fails
unless the Kotlin source contains each piece exactly once outside comments, inside the declaration it transcribes (`pinCheck`,
#2328), so a change on either side fails the check. Every argument index and byte bound in the pinned Kotlin is rendered from
`model`; the text around it is copied.

Trusted base, not proved here: the Kotlin semantics of `copyOfRange(from, to)` (bytes `from` to `to - 1`), of `!=` on strings and of
`if`; `StepCall.arg`, which gives the decoded arguments in ABI order, and `peekBytes` and `peekBool` (FS-656); `call.caller`, the
settlement's message sender (FS-660); `toHex`, `BigInteger(1, bytes)` and `untilText`, which write the owner, read the expiry
big-endian and write it as a date, which are wording.

Check, from `islands/`: `lean lean/CowSteps.lean`. Core Lean 4 only (`scripts/ci/run-step.sh` pins the release).
-/

set_option warningAsError true

/-! ## ABI layouts and paths into them -/

/-- An ABI type, with the name the contract gives each part: a plain type, or a `bytes` value the contract reads as packed parts,
each with its name and the bytes `[first, after)` it reads. -/
inductive Abi where
  | leaf (type : String)
  | packed (parts : List (String × Nat × Nat))

def Abi.type : Abi → String
  | .leaf t => t
  | .packed _ => "bytes"

/-- One step into a decoded value: argument `n`, or bytes `[first, after)` of a `bytes` value. -/
inductive Seg where
  | at (n : Nat)
  | bytes (first after : Nat)
deriving DecidableEq

/-- The contract's name of the value at `path` inside a value of type `a`, as a suffix (`.owner`): bytes name a part only when they
are exactly the bytes the contract reads for it. -/
def Abi.nameAt : Abi → List Seg → Option String
  | _, [] => some ""
  | .packed ps, [.bytes a b] => (ps.find? fun (_, a', b') => a' == a && b' == b).map fun (name, _) => "." ++ name
  | _, _ => none

/-- The contract's name of the value at `path` in an argument list (`orderUid.owner`). -/
def nameIn (params : List (String × Abi)) : List Seg → Option String
  | .at n :: rest => match params[n]? with
    | some (name, a) => (a.nameAt rest).map (fun s => name ++ s)
    | none => none
  | _ => none

/-! ## What a choice is -/

/-- Where a part's value comes from: a decoded value, or bytes of it, at a path. -/
inductive Src where
  | value (path : List Seg)

/-- The choice made for a call: the ABI type of each argument, the effect, and each part of the line with the name of the value
that fills it. -/
structure Choice where
  layout : List String
  kind : String
  uses : List (String × String)
deriving DecidableEq

/-- The settlement's side: the arguments it decodes, with their names, the effect, and its name for each part's value. -/
structure Spec where
  params : List (String × Abi)
  kind : String
  uses : List (String × String)

def Spec.choice (s : Spec) : Choice := ⟨s.params.map (·.2.type), s.kind, s.uses⟩

/-- The describer's side: the types it decodes, the effect, and where each part's value comes from. -/
structure Model where
  layout : List String
  kind : String
  uses : List (String × Src)

def Src.name (params : List (String × Abi)) : Src → String
  | .value p => (nameIn params p).getD "?"

def Model.choice (m : Model) (params : List (String × Abi)) : Choice :=
  ⟨m.layout, m.kind, m.uses.map fun (r, s) => (r, s.name params)⟩

/-- The two sides agree: both read the call, with the same choice, or neither does. -/
def agree : Option Model → Option Spec → Bool
  | none, none => true
  | some m, some s => m.choice s.params == s.choice
  | _, _ => false

/-! ## The settlement: GPv2Signing.sol `setPreSignature`, GPv2Order.sol `extractOrderUidParams` -/

/-- `extractOrderUidParams` (GPv2Order.sol :226-242): each part's name, type, the calldata offset of the word it loads, and the
bits it shifts that word right by (`orderDigest := calldataload(orderUid.offset)`, `owner := shr(96, calldataload(add(orderUid.offset,
32)))`, `validTo := shr(224, calldataload(add(orderUid.offset, 52)))`). A part is the top `(256 - shift) / 8` bytes of its word. -/
def specUidParts : List (String × String × Nat × Nat) :=
  [("orderDigest", "bytes32", 0, 0), ("owner", "address", 32, 96), ("validTo", "uint32", 52, 224)]

/-- `UID_LENGTH` (GPv2Order.sol :110), which `extractOrderUidParams` requires (:233). -/
def specUidLength : Nat := 56

def specPart (p : String × String × Nat × Nat) : String × Nat × Nat :=
  let (name, _, offset, shift) := p
  (name, offset, offset + (256 - shift) / 8)

/-- `setPreSignature(bytes calldata orderUid, bool signed)` (GPv2Signing.sol :88). -/
def specName : String := "setPreSignature"
def specParams : List (String × Abi) := [("orderUid", .packed (specUidParts.map specPart)), ("signed", .leaf "bool")]

/-- The settlement, for the signed flag and whether the UID's owner is the message sender: it reverts unless the owner is the
sender (:89-90), and then pre-signs the order (`signed`, :91-92) or revokes its pre-signature (:93-94). Lensly reads the
pre-signature; a revocation it shows as unreadable. The line shows the flag, and the order as its digest, owner and expiry, and
the describer checks the owner against the caller as the settlement checks it against the sender. -/
def spec (signed ownerIsSender : Bool) : Option Spec :=
  if ownerIsSender && signed then
    some ⟨specParams, "pre-sign",
      [("signed", "signed"), ("order", "orderUid"), ("order digest", "orderUid.orderDigest"), ("order owner", "orderUid.owner"),
       ("order expiry", "orderUid.validTo"), ("checked against the sender", "orderUid.owner")]⟩
  else none

/-- The bytes of each ABI type a part of the UID is. -/
def typeBytes : String → Nat
  | "bytes32" => 32
  | "address" => 20
  | "uint32" => 4
  | _ => 0

/-! ## The describer: CowSteps.kt -/

/-- `SIGNATURE` and its argument types, and the arguments `describe` reads the UID and the flag from. -/
def types : List String := ["bytes", "bool"]
def signature : String := "setPreSignature(" ++ ",".intercalate types ++ ")"
def uidArg : Nat := 0
def signedArg : Nat := 1

/-- The selector `setPreSignature` is called with, as the shipped Kotlin writes it (`SELECTOR`, pinned below). -/
def selector : Nat := 0xec6cb13f

/-- `DIGEST_BYTES`, `OWNER_BYTES` and `UID_BYTES`. -/
def digestBytes : Nat := 32
def ownerBytes : Nat := 20
def uidBytes : Nat := 56

/-- A bound of a `copyOfRange`, as the Kotlin writes it. -/
inductive Bound where
  | zero
  | digest
  | digestOwner
  | uid

def Bound.kotlin : Bound → String
  | .zero => "0"
  | .digest => "DIGEST_BYTES"
  | .digestOwner => "DIGEST_BYTES + OWNER_BYTES"
  | .uid => "UID_BYTES"

def Bound.value : Bound → Nat
  | .zero => 0
  | .digest => digestBytes
  | .digestOwner => digestBytes + ownerBytes
  | .uid => uidBytes

/-- The bytes each part is read from: the digest and the expiry in `orderText`, the owner in `ownerOf`. -/
def digestRange : Bound × Bound := (.zero, .digest)
def ownerRange : Bound × Bound := (.digest, .digestOwner)
def validToRange : Bound × Bound := (.digestOwner, .uid)

def part (r : Bound × Bound) : Src := .value [.at uidArg, .bytes r.1.value r.2.value]

/-- The value of the flag the describer reads: `PRE_SIGN` shows it, and any other value is shown as unreadable. -/
def readsSigned : Bool := true

/-- The describer, for the flag and whether the UID's owner is the caller: none when it shows the call as unreadable or as a
warning. -/
def model (signed ownerIsCaller : Bool) : Option Model :=
  if ownerIsCaller && signed == readsSigned then
    some ⟨types, if readsSigned then "pre-sign" else "revoke",
      [("signed", .value [.at signedArg]), ("order", .value [.at uidArg]), ("order digest", part digestRange),
       ("order owner", part ownerRange), ("order expiry", part validToRange), ("checked against the sender", part ownerRange)]⟩
  else none

/-! ## Selectors: Keccak-256 of the signature

A function's selector is the first four bytes of the Keccak-256 hash of its signature (the Solidity ABI specification). Keccak-f[1600]
over 64-bit lanes held as `Nat`, for a message of one block (at most 134 bytes, which every signature here is). -/

-- BEGIN KECCAK
def lane64 : Nat := 2 ^ 64

def rotl (x n : Nat) : Nat := if n == 0 then x else ((x <<< n) % lane64) ||| (x >>> (64 - n))

def roundConstants : List Nat :=
  [0x0000000000000001, 0x0000000000008082, 0x800000000000808A, 0x8000000080008000, 0x000000000000808B, 0x0000000080000001,
   0x8000000080008081, 0x8000000000008009, 0x000000000000008A, 0x0000000000000088, 0x0000000080008009, 0x000000008000000A,
   0x000000008000808B, 0x800000000000008B, 0x8000000000008089, 0x8000000000008003, 0x8000000000008002, 0x8000000000000080,
   0x000000000000800A, 0x800000008000000A, 0x8000000080008081, 0x8000000000008080, 0x0000000080000001, 0x8000000080008008]

/-- The rotation of lane x + 5 y (rho). -/
def rotations : List Nat :=
  [0, 1, 62, 28, 27, 36, 44, 6, 55, 20, 3, 10, 43, 25, 39, 41, 45, 15, 21, 8, 18, 2, 61, 56, 14]

def lane (a : List Nat) (x y : Nat) : Nat := a.getD (x % 5 + 5 * (y % 5)) 0

/-- One round: theta, rho and pi, chi, iota. Pi moves lane (x, y) to (y, 2x + 3y), so lane (X, Y) comes from (3 (Y - 3X), X). -/
def keccakRound (a : List Nat) (rc : Nat) : List Nat :=
  let c := (List.range 5).map fun x => lane a x 0 ^^^ lane a x 1 ^^^ lane a x 2 ^^^ lane a x 3 ^^^ lane a x 4
  let d := (List.range 5).map fun x => c.getD ((x + 4) % 5) 0 ^^^ rotl (c.getD ((x + 1) % 5) 0) 1
  let theta := (List.range 25).map fun i => a.getD i 0 ^^^ d.getD (i % 5) 0
  let b := (List.range 25).map fun j =>
    let y := j % 5
    let x := ((j / 5 + 15 - 3 * y) * 3) % 5
    rotl (lane theta x y) (rotations.getD (x + 5 * y) 0)
  let chi := (List.range 25).map fun i =>
    lane b (i % 5) (i / 5) ^^^ ((lane64 - 1 - lane b (i % 5 + 1) (i / 5)) &&& lane b (i % 5 + 2) (i / 5))
  chi.set 0 (chi.getD 0 0 ^^^ rc)

/-- The little-endian lanes of a block. -/
def lanesOf : List Nat → List Nat
  | b0 :: b1 :: b2 :: b3 :: b4 :: b5 :: b6 :: b7 :: rest =>
    (b0 + 256 * (b1 + 256 * (b2 + 256 * (b3 + 256 * (b4 + 256 * (b5 + 256 * (b6 + 256 * b7))))))) :: lanesOf rest
  | _ => []

/-- The selector of `signature` (its ASCII bytes), or 0 for a signature longer than one block. -/
def selectorOf (signature : String) : Nat :=
  let msg := signature.toList.map Char.toNat
  if msg.length > 134 then 0 else
  let block := msg ++ [0x01] ++ List.replicate (134 - msg.length) 0 ++ [0x80]
  let out := (roundConstants.foldl keccakRound (lanesOf block ++ List.replicate 8 0)).getD 0 0
  ((out % 256 * 256 + (out >>> 8) % 256) * 256 + (out >>> 16) % 256) * 256 + (out >>> 24) % 256
-- END KECCAK

/-! ## The theorems -/

/-- The choice the describer makes is the settlement's, for every flag and every owner. -/
theorem the_pre_signature_chooses_the_settlements_effect :
    ∀ signed owner : Bool, agree (model signed owner) (spec signed owner) = true := by
  decide

/-- The UID the describer requires is the settlement's length, and the settlement reads it as three whole values (each part as
many bytes as its type), one after another from byte 0 to the end. -/
theorem the_uid_parts_are_the_settlements :
    uidBytes = specUidLength ∧
      (specUidParts.all fun (_, t, _, shift) => (256 - shift) / 8 == typeBytes t) = true ∧
      (specUidParts.map specPart).map (fun (_, a, b) => (a, b)) = [(0, 32), (32, 52), (52, specUidLength)] := by
  decide

/-- The signature is the settlement's function, and the describer reads the UID and the flag from the settlement's arguments. -/
theorem the_signature_is_the_settlements :
    signature = specName ++ "(" ++ ",".intercalate (specParams.map (·.2.type)) ++ ")" ∧
      nameIn specParams [.at uidArg] = some "orderUid" ∧ nameIn specParams [.at signedArg] = some "signed" := by
  decide

/-- The selector `setPreSignature` is called with is the first four bytes of the Keccak-256 hash of its signature. -/
theorem the_selector_is_the_settlements : selectorOf signature = selector := by decide +kernel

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

/-! ## The Kotlin, rendered from the model -/

def hexDigits (width n : Nat) : String :=
  String.ofList ((List.range width).reverse.map fun k => "0123456789abcdef".toList.getD (n / 16 ^ k % 16) '0')

def hex8 (n : Nat) : String := "0x" ++ hexDigits 8 n

def range (r : Bound × Bound) : String := s!"uid.copyOfRange({r.1.kotlin}, {r.2.kotlin})"

/-- The approved settlement on Ethereum (chain 1), which runs the source `spec` models (FS-660 Trusted Base). -/
def specDeployment : Nat × String := (1, "0x9008d19f58aabd9ed0d60971565aa8510560ab41")
def deployment : Nat × String := (1, "0x9008d19f58aabd9ed0d60971565aa8510560ab41")

theorem the_deployment_is_the_approved_one : deployment = specDeployment := rfl

def kt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/CowSteps.kt"
def display : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/Display.kt"

def describeHead : String := "    fun describe(call: StepCall, selector: String, signature: String): CallSteps? {"
def orderTextHead : String := "    internal fun orderText(call: StepCall, uid: ByteArray): String {"

/-- The guard of `describe`: it reads only a call to the approved settlement on mainnet with the selector and the signature of
`setPreSignature`, so the selector the proofs above cover is the one it checks (#2448). -/
def guardText : String :=
  "        if (call.chainId != MAINNET || call.contract != SETTLEMENT || selector != SELECTOR || signature != SIGNATURE) return null\n"

/-- Each file, the declaration each piece must lie in (`none`: the piece's own first line), and the Kotlin rendered from the model
that it must contain. -/
def transcribed : List (String × Option String × String) :=
  [(kt, none, s!"    private const val SETTLEMENT = \"{deployment.2}\""),
   (kt, none, s!"    private const val MAINNET = {deployment.1}L"),
   (kt, none, s!"    private const val SIGNATURE = \"{signature}\""),
   (kt, none, s!"    private const val SELECTOR = \"{hex8 selector}\""),
   (kt, none, s!"    private const val DIGEST_BYTES = {digestBytes}"),
   (kt, none, s!"    private const val OWNER_BYTES = {ownerBytes}"),
   (kt, none, s!"    private const val UID_BYTES = {uidBytes}"),
   (kt, some describeHead,
     guardText ++
     s!"        val uid = call.arg({uidArg})\n" ++
     "        val bytes = uid.peekBytes()\n" ++
     "        if (bytes.size != UID_BYTES) return CallSteps(Step.Unread(listOf(UNREADABLE_CALL)))\n" ++
     "        val owner = ownerOf(bytes)"),
   (kt, some describeHead, "        if (owner != call.caller) {"),
   (kt, some describeHead,
     s!"        val signed = call.arg({signedArg})\n" ++
     s!"        if ({if readsSigned then "!" else ""}signed.peekBool()) return CallSteps(Step.Unread(listOf(UNREADABLE_CALL)))"),
   (kt, some describeHead,
     "                shown(signed, PRE_SIGN)\n                text(\" CoW order \")\n                shown(uid, Display.CowOrder(call))"),
   (kt, none,
     s!"    private val PRE_SIGN = Display.Choice(mapOf(BigInteger.{if readsSigned then "ONE" else "ZERO"} to \"Pre-sign\"))"),
   (kt, none, s!"    private fun ownerOf(uid: ByteArray): String = \"0x\" + {range ownerRange}.toHex()"),
   (kt, some orderTextHead,
     "        require(uid.size == UID_BYTES) { \"not an order UID\" }\n" ++
     s!"        val digest = AddressGroups.group(\"0x\" + {range digestRange}.toHex())\n" ++
     s!"        val validTo = BigInteger(1, {range validToRange})\n" ++
     "        return \"$digest for ${call.who(ownerOf(uid))}, valid until ${untilText(validTo)}\""),
   (display, some "    class CowOrder(private val call: StepCall) : Identifying {",
     "        override fun text(value: StepValue): String = CowSteps.orderText(call, value.peekBytes())")]

/- Fails the check unless each Kotlin piece rendered from the model above occurs exactly once outside comments, inside the
declaration it transcribes (`pinCheck`): a change to any of it must change the model here, and then the theorems must still go
through. -/
#eval show IO Unit from do
  for (file, within, kotlin) in transcribed do
    match pinCheck file within kotlin (← IO.FS.readFile file) with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/CowSteps.lean proves."
