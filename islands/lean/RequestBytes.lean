/-!
# FS-656-P3: the request encoding and the approval contract are injective

An approval is bound to the SHA-256 of a contract (`contractOf`, `core/model/.../Approval.kt`): a fixed tag, the wallet ID, the account
index and the request's encoding (`canonicalBytes`, `core/signer-api/.../AppRequestBytes.kt`). The binding is only as strong as the two
encodings: if two different requests, or two different (wallet, account, request) triples, had the same bytes, an approval for one
would sign the other. This file proves that they never do.

The Kotlin is transcribed below over lists of naturals, one natural a byte. A Kotlin `Int` is modelled by the unsigned value of its 32
bits, so every value a field can hold is a natural below `2^32`, and so is every size (a JVM array or list holds at most `Int.MAX_VALUE`
items); `Fits` states that bound. `DataOutputStream.writeInt` writes the four bytes of an `Int`, the most significant first;
`writeBoolean` writes 1 for true and 0 for false; `write(bytes)` writes the bytes unchanged; `ByteArrayOutputStream.write(b)` writes the
low eight bits of `b`. Those are the JDK's documented behaviours. `fourBytes` of `Approval.kt` is transcribed from its shifts: the byte
`(number ushr k).toByte()` is bits `k` to `k + 7` of `number`, which is `number / 2^k % 256` for its unsigned value. The app ID, the
chain ID and the wallet ID enter as their UTF-8 bytes (see FS-656-P3 Trusted Base for why that step loses nothing).

For each writer there is a reader that never looks at the writer: it reads a length or count and then that many items, a presence flag
and then the value when there is one, and a kind by its wire number. `read_canonicalBytes` proves that the reader gets back every field
of every request from its encoding, whatever bytes follow it, so `canonicalBytes_injective`: two requests that differ in any field of
the header or the body have different encodings. `read_contractOf` and `contractOf_injective` do the same for the contract, and
`approval_contract_injective` puts the two together: two different (wallet, account, request) triples never have the same contract.

The last command of this file reads the Kotlin files and fails if they no longer contain the transcribed lines verbatim.

Check, from `islands/`: `lean lean/RequestBytes.lean`. Core Lean 4 only (`scripts/ci/run-step.sh` pins the release); no Mathlib.
-/

set_option warningAsError true

/-! ## Numbers and flags -/

/-- A Kotlin `Int`, and every size the encodings write, read as an unsigned 32-bit number. -/
def Fits (n : Nat) : Prop := n < 4294967296

/-- `DataOutputStream.writeInt`, and `fourBytes` of `Approval.kt`: the four bytes of `n`, the most significant first. -/
def int32 (n : Nat) : List Nat := [n / 16777216 % 256, n / 65536 % 256, n / 256 % 256, n % 256]

/-- `DataOutputStream.writeBoolean`. -/
def flag (b : Bool) : List Nat := [if b then 1 else 0]

/-- `writeBlock`: the size, then the bytes. -/
def block (bs : List Nat) : List Nat := int32 bs.length ++ bs

/-- `writeOptionalBlock`: a presence flag, then the block when there is one. -/
def optionalBlock : Option (List Nat) → List Nat
  | none => flag false
  | some bs => flag true ++ block bs

/-- `writeOptionalInt`: a presence flag, then the number when there is one. -/
def optionalInt : Option Nat → List Nat
  | none => flag false
  | some v => flag true ++ int32 v

/-- The items of a list, each with the same writer, the first first (a Kotlin `for` loop over the list). -/
def each {α : Type} (write : α → List Nat) : List α → List Nat
  | [] => []
  | x :: xs => write x ++ each write xs

/-! ## The request -/

/-- `PathStep`: the index's 32 bits, and whether the step is hardened. -/
structure PathStep where
  index : Nat
  hardened : Bool

/-- `SignerRef`: the master fingerprint the wallet named, or none, and the derivation path. -/
structure SignerRef where
  fingerprint : Option Nat
  path : List PathStep

/-- `RequestKind`. -/
inductive RequestKind where
  | transaction
  | message
  | typedData

/-- `RequestKind.wire`. -/
def RequestKind.wire : RequestKind → Nat
  | .transaction => 1
  | .message => 2
  | .typedData => 3

/-- `RequestHeader`: the UTF-8 bytes of the app ID and of the CAIP-2 chain ID, the kind, the signers and the request ID. -/
structure RequestHeader where
  app : List Nat
  chain : List Nat
  kind : RequestKind
  signers : List SignerRef
  requestId : Option (List Nat)

/-- `AppRequest`: the header and the body. -/
structure AppRequest where
  header : RequestHeader
  body : List Nat

/-- Every number of a request is a Kotlin `Int` and every size fits in one, as it does for every request Kotlin can hold. -/
def SignerRef.Fits (s : SignerRef) : Prop :=
  (∀ v, s.fingerprint = some v → _root_.Fits v) ∧ _root_.Fits s.path.length ∧ ∀ p ∈ s.path, _root_.Fits p.index

def AppRequest.Fits (r : AppRequest) : Prop :=
  _root_.Fits r.header.app.length ∧ _root_.Fits r.header.chain.length ∧ _root_.Fits r.header.signers.length ∧
  (∀ s ∈ r.header.signers, s.Fits) ∧ (∀ id, r.header.requestId = some id → _root_.Fits id.length) ∧ _root_.Fits r.body.length

/-- The two writes of each path step. -/
def stepBytes (step : PathStep) : List Nat := int32 step.index ++ flag step.hardened

/-- The writes of each signer: its fingerprint, the step count, then each step. -/
def signerBytes (signer : SignerRef) : List Nat :=
  optionalInt signer.fingerprint ++ int32 signer.path.length ++ each stepBytes signer.path

/-- `AppRequest.canonicalBytes`. -/
def canonicalBytes (r : AppRequest) : List Nat :=
  block r.header.app ++ block r.header.chain ++ int32 r.header.kind.wire ++ int32 r.header.signers.length ++
  each signerBytes r.header.signers ++ optionalBlock r.header.requestId ++ block r.body

/-! ## The contract -/

/-- `CONTRACT_TAG`: the US-ASCII bytes of `airvault-approval-v1`, one byte a character. The check at the end of this file spells the
Kotlin text from these bytes. -/
def contractTag : List Nat := [97, 105, 114, 118, 97, 117, 108, 116, 45, 97, 112, 112, 114, 111, 118, 97, 108, 45, 118, 49]

/-- `contractOf(walletId, accountIndex, requestBytes)`, with the wallet ID as its UTF-8 bytes. -/
def contractOf (wallet : List Nat) (account : Option Nat) (request : List Nat) : List Nat :=
  contractTag ++ int32 wallet.length ++ wallet ++
  (match account with
    | none => [0]
    | some a => [1] ++ int32 a) ++
  request

/-! ## How a reader reads them -/

/-- A reader takes bytes and returns what it read and the bytes after it, or none when the bytes are not in its form. -/
abbrev Reader (α : Type) := List Nat → Option (α × List Nat)

def readInt : Reader Nat
  | a :: b :: c :: d :: rest => some (a * 16777216 + b * 65536 + c * 256 + d, rest)
  | _ => none

def readBool : Reader Bool
  | 0 :: rest => some (false, rest)
  | 1 :: rest => some (true, rest)
  | _ => none

/-- `n` bytes, unchanged. -/
def readBytes : Nat → Reader (List Nat)
  | 0, l => some ([], l)
  | _ + 1, [] => none
  | n + 1, b :: l => (readBytes n l).map fun (bs, rest) => (b :: bs, rest)

def readBlock : Reader (List Nat) := fun l =>
  (readInt l).bind fun (n, l) => readBytes n l

def readOptionalBlock : Reader (Option (List Nat)) := fun l =>
  (readBool l).bind fun (present, l) =>
    if present then (readBlock l).map fun (bs, l) => (some bs, l) else some (none, l)

def readOptionalInt : Reader (Option Nat) := fun l =>
  (readBool l).bind fun (present, l) =>
    if present then (readInt l).map fun (v, l) => (some v, l) else some (none, l)

/-- `n` items, each with the same reader. -/
def readEach {α : Type} (read : Reader α) : Nat → Reader (List α)
  | 0, l => some ([], l)
  | n + 1, l => (read l).bind fun (x, l) => (readEach read n l).map fun (xs, l) => (x :: xs, l)

def readStep : Reader PathStep := fun l =>
  (readInt l).bind fun (index, l) => (readBool l).map fun (hardened, l) => (⟨index, hardened⟩, l)

def readSigner : Reader SignerRef := fun l =>
  (readOptionalInt l).bind fun (fingerprint, l) =>
    (readInt l).bind fun (n, l) => (readEach readStep n l).map fun (path, l) => (⟨fingerprint, path⟩, l)

/-- The kind of a wire number; none for a number that names no kind. -/
def readKind : Nat → Option RequestKind
  | 1 => some .transaction
  | 2 => some .message
  | 3 => some .typedData
  | _ => none

def readRequest : Reader AppRequest := fun l =>
  (readBlock l).bind fun (app, l) =>
  (readBlock l).bind fun (chain, l) =>
  (readInt l).bind fun (wire, l) =>
  (readKind wire).bind fun kind =>
  (readInt l).bind fun (n, l) =>
  (readEach readSigner n l).bind fun (signers, l) =>
  (readOptionalBlock l).bind fun (requestId, l) =>
  (readBlock l).map fun (body, l) => (⟨⟨app, chain, kind, signers, requestId⟩, body⟩, l)

/-- The bytes after a fixed prefix; none when they do not start with it. -/
def readPrefix : List Nat → List Nat → Option (List Nat)
  | [], l => some l
  | _ :: _, [] => none
  | t :: ts, b :: l => if b = t then readPrefix ts l else none

/-- The wallet's bytes, the account and the request's bytes of a contract: the tag, the wallet block, the account flag (0 none, 1 a
number follows), and every byte after that is the request. -/
def readContract (l : List Nat) : Option (List Nat × Option Nat × List Nat) :=
  (readPrefix contractTag l).bind fun l =>
  (readBlock l).bind fun (wallet, l) =>
  (readBool l).bind fun (present, l) =>
  if present then (readInt l).map fun (a, request) => (wallet, some a, request) else some (wallet, none, l)

/-! ## Each reader reads back what its writer wrote -/

theorem read_int32 (n : Nat) (h : Fits n) (rest : List Nat) : readInt (int32 n ++ rest) = some (n, rest) := by
  unfold Fits at h
  simp only [int32, List.cons_append, List.nil_append, readInt]
  congr 2
  omega

theorem read_bool (b : Bool) (rest : List Nat) : readBool (flag b ++ rest) = some (b, rest) := by
  cases b <;> rfl

theorem read_bytes (bs rest : List Nat) : readBytes bs.length (bs ++ rest) = some (bs, rest) := by
  induction bs with
  | nil => rfl
  | cons b bs ih => simp [readBytes, ih]

theorem read_block (bs : List Nat) (h : Fits bs.length) (rest : List Nat) :
    readBlock (block bs ++ rest) = some (bs, rest) := by
  simp only [readBlock, block, List.append_assoc, read_int32 _ h, Option.bind_some, read_bytes]

theorem read_optionalBlock (o : Option (List Nat)) (h : ∀ bs, o = some bs → Fits bs.length) (rest : List Nat) :
    readOptionalBlock (optionalBlock o ++ rest) = some (o, rest) := by
  cases o with
  | none => rfl
  | some bs =>
    unfold readOptionalBlock optionalBlock
    rw [List.append_assoc, read_bool, Option.bind_some]
    show Option.map _ (readBlock (block bs ++ rest)) = _
    rw [read_block _ (h bs rfl)]
    rfl

theorem read_optionalInt (o : Option Nat) (h : ∀ v, o = some v → Fits v) (rest : List Nat) :
    readOptionalInt (optionalInt o ++ rest) = some (o, rest) := by
  cases o with
  | none => rfl
  | some v =>
    simp only [readOptionalInt, optionalInt, List.append_assoc, read_bool, Option.bind_some, ite_true,
      read_int32 _ (h v rfl), Option.map_some]

theorem read_each {α : Type} (read : Reader α) (write : α → List Nat) (P : α → Prop)
    (hread : ∀ x, P x → ∀ rest, read (write x ++ rest) = some (x, rest)) (xs : List α) (hxs : ∀ x ∈ xs, P x)
    (rest : List Nat) : readEach read xs.length (each write xs ++ rest) = some (xs, rest) := by
  induction xs with
  | nil => rfl
  | cons x xs ih =>
    have hx := hread x (hxs x (by simp)) (each write xs ++ rest)
    have hrest := ih (fun y hy => hxs y (by simp [hy]))
    simp only [List.length_cons, readEach, each, List.append_assoc, hx, Option.bind_some, hrest, Option.map_some]

theorem read_step (step : PathStep) (h : Fits step.index) (rest : List Nat) :
    readStep (stepBytes step ++ rest) = some (step, rest) := by
  simp only [readStep, stepBytes, List.append_assoc, read_int32 _ h, Option.bind_some, read_bool, Option.map_some]

theorem read_signer (signer : SignerRef) (h : signer.Fits) (rest : List Nat) :
    readSigner (signerBytes signer ++ rest) = some (signer, rest) := by
  obtain ⟨hfp, hn, hpath⟩ := h
  have hsteps := read_each readStep stepBytes (fun s => Fits s.index) (fun s hs r => read_step s hs r) signer.path hpath rest
  unfold readSigner signerBytes
  rw [List.append_assoc, List.append_assoc, read_optionalInt _ hfp, Option.bind_some]
  dsimp only
  rw [read_int32 _ hn, Option.bind_some]
  dsimp only
  rw [hsteps, Option.map_some]

theorem read_kind (kind : RequestKind) : readKind kind.wire = some kind := by
  cases kind <;> rfl

/-- The reader gets back every field of the header and the body from a request's encoding, whatever bytes follow it. -/
theorem read_canonicalBytes (r : AppRequest) (h : r.Fits) (rest : List Nat) :
    readRequest (canonicalBytes r ++ rest) = some (r, rest) := by
  obtain ⟨⟨app, chain, kind, signers, requestId⟩, body⟩ := r
  obtain ⟨happ, hchain, hn, hsigners, hid, hbody⟩ := h
  have hkind : Fits kind.wire := by cases kind <;> (unfold Fits; decide)
  have heach := read_each readSigner signerBytes SignerRef.Fits read_signer signers hsigners
  unfold canonicalBytes readRequest
  simp only [List.append_assoc]
  rw [read_block _ happ, Option.bind_some]
  dsimp only
  rw [read_block _ hchain, Option.bind_some]
  dsimp only
  rw [read_int32 _ hkind, Option.bind_some]
  dsimp only
  rw [read_kind, Option.bind_some]
  rw [read_int32 _ hn, Option.bind_some]
  dsimp only
  rw [heach, Option.bind_some]
  dsimp only
  rw [read_optionalBlock _ hid, Option.bind_some]
  dsimp only
  rw [read_block _ hbody, Option.map_some]

/-- INV-3: two requests that differ in any field of the header or the body have different encodings. -/
theorem canonicalBytes_injective (r s : AppRequest) (hr : r.Fits) (hs : s.Fits) (h : canonicalBytes r = canonicalBytes s) :
    r = s := by
  have h1 := read_canonicalBytes r hr []
  have h2 := read_canonicalBytes s hs []
  rw [h] at h1
  have := h1.symm.trans h2
  simp only [Option.some.injEq, Prod.mk.injEq] at this
  exact this.1

theorem read_prefix (t rest : List Nat) : readPrefix t (t ++ rest) = some rest := by
  induction t with
  | nil => rfl
  | cons b t ih => simp only [List.cons_append, readPrefix, ite_true, ih]

/-- The reader gets back the wallet's bytes, the account and the request's bytes from a contract. -/
theorem read_contractOf (wallet : List Nat) (account : Option Nat) (request : List Nat) (hw : Fits wallet.length)
    (ha : ∀ a, account = some a → Fits a) : readContract (contractOf wallet account request) = some (wallet, account, request) := by
  have hblock : ∀ rest, readBlock (int32 wallet.length ++ (wallet ++ rest)) = some (wallet, rest) := fun rest => by
    rw [← List.append_assoc]
    exact read_block wallet hw rest
  unfold readContract contractOf
  rw [List.append_assoc, List.append_assoc, List.append_assoc, read_prefix, Option.bind_some, hblock, Option.bind_some]
  cases account with
  | none => rfl
  | some a =>
    show (readBool (flag true ++ (int32 a ++ request))).bind _ = _
    rw [read_bool, Option.bind_some]
    dsimp only
    rw [read_int32 _ (ha a rfl), Option.map_some]
    rfl

/-- INV-4: two different (wallet, account, request encoding) triples never have the same contract. -/
theorem contractOf_injective (w₁ w₂ r₁ r₂ : List Nat) (a₁ a₂ : Option Nat) (hw₁ : Fits w₁.length) (hw₂ : Fits w₂.length)
    (ha₁ : ∀ a, a₁ = some a → Fits a) (ha₂ : ∀ a, a₂ = some a → Fits a) (h : contractOf w₁ a₁ r₁ = contractOf w₂ a₂ r₂) :
    w₁ = w₂ ∧ a₁ = a₂ ∧ r₁ = r₂ := by
  have h1 := read_contractOf w₁ a₁ r₁ hw₁ ha₁
  have h2 := read_contractOf w₂ a₂ r₂ hw₂ ha₂
  rw [h] at h1
  have := h1.symm.trans h2
  simp only [Option.some.injEq, Prod.mk.injEq] at this
  exact this

/-- INV-3 and INV-4 together: an approval's contract names exactly one wallet, one account and one request. -/
theorem approval_contract_injective (w₁ w₂ : List Nat) (a₁ a₂ : Option Nat) (r₁ r₂ : AppRequest) (hw₁ : Fits w₁.length)
    (hw₂ : Fits w₂.length) (ha₁ : ∀ a, a₁ = some a → Fits a) (ha₂ : ∀ a, a₂ = some a → Fits a) (hr₁ : r₁.Fits)
    (hr₂ : r₂.Fits) (h : contractOf w₁ a₁ (canonicalBytes r₁) = contractOf w₂ a₂ (canonicalBytes r₂)) :
    w₁ = w₂ ∧ a₁ = a₂ ∧ r₁ = r₂ := by
  obtain ⟨hw, ha, hr⟩ := contractOf_injective w₁ w₂ _ _ a₁ a₂ hw₁ hw₂ ha₁ ha₂ h
  exact ⟨hw, ha, canonicalBytes_injective r₁ r₂ hr₁ hr₂ hr⟩

/-! ## The Kotlin the definitions above transcribe -/

/-- The entries of `RequestKind`, built from `RequestKind.wire`, so that a change to the model's wire numbers fails the check too. -/
def kotlinKinds : String :=
  s!"    TRANSACTION({RequestKind.transaction.wire}),
    MESSAGE({RequestKind.message.wire}),
    TYPED_DATA({RequestKind.typedData.wire});
"

def requestBytesFile : String := "../core/signer-api/src/main/kotlin/app/airvault/core/signer/AppRequestBytes.kt"

def approvalFile : String := "../core/model/src/main/kotlin/app/airvault/core/model/Approval.kt"

/-- Each file, and the lines of it that a definition above transcribes. -/
def transcribed : List (String × String) := [
  (requestBytesFile, "fun AppRequest.canonicalBytes(): ByteArray {
    val bytes = ByteArrayOutputStream()
    DataOutputStream(bytes).use { out ->
        out.writeBlock(header.app.value.toByteArray(Charsets.UTF_8))
        out.writeBlock(header.chain.caip2.toByteArray(Charsets.UTF_8))
        out.writeInt(header.kind.wire)
        out.writeInt(header.signers.size)
        for (signer in header.signers) {
            out.writeOptionalInt(signer.fingerprint)
            out.writeInt(signer.path.size)
            for (step in signer.path) {
                out.writeInt(step.index)
                out.writeBoolean(step.hardened)
            }
        }
        out.writeOptionalBlock(header.requestId)
        out.writeBlock(body)
    }
    return bytes.toByteArray()
}

private fun DataOutputStream.writeBlock(bytes: ByteArray) {
    writeInt(bytes.size)
    write(bytes)
}

private fun DataOutputStream.writeOptionalBlock(bytes: ByteArray?) {
    writeBoolean(bytes != null)
    if (bytes != null) writeBlock(bytes)
}

private fun DataOutputStream.writeOptionalInt(value: Int?) {
    writeBoolean(value != null)
    if (value != null) writeInt(value)
}
"),
  ("../core/signer-api/src/main/kotlin/app/airvault/core/signer/RequestParser.kt", "data class AppRequest(val header: RequestHeader, val body: ByteArray)
"),
  ("../core/signer-api/src/main/kotlin/app/airvault/core/signer/RequestParser.kt", "data class RequestHeader(
    val app: AppId,
    val chain: ChainId,
    val kind: RequestKind,
    val signers: List<SignerRef>,
    val requestId: ByteArray?,
)
"),
  ("../core/signer-api/src/main/kotlin/app/airvault/core/signer/RequestParser.kt", "enum class RequestKind(val wire: Int) {
" ++ kotlinKinds),
  ("../core/signer-api/src/main/kotlin/app/airvault/core/signer/RequestParser.kt", "data class SignerRef(val fingerprint: Int?, val path: List<PathStep>)
"),
  ("../core/signer-api/src/main/kotlin/app/lensly/core/ur/KeyPath.kt", "data class PathStep(val index: Int, val hardened: Boolean)
"),
  (approvalFile, s!"        private val CONTRACT_TAG = \"{String.ofList (contractTag.map Char.ofNat)}\".toByteArray(Charsets.US_ASCII)
"),
  (approvalFile, "        private fun contractOf(walletId: String, accountIndex: Int?, requestBytes: ByteArray): ByteArray {
            val wallet = walletId.toByteArray(Charsets.UTF_8)
            val out = ByteArrayOutputStream()
            out.write(CONTRACT_TAG)
            out.write(fourBytes(wallet.size))
            out.write(wallet)
            if (accountIndex == null) {
                out.write(0)
            } else {
                out.write(1)
                out.write(fourBytes(accountIndex))
            }
            out.write(requestBytes)
            return out.toByteArray()
        }
"),
  (approvalFile, "        private fun fourBytes(number: Int): ByteArray =
            byteArrayOf((number ushr 24).toByte(), (number ushr 16).toByte(), (number ushr 8).toByte(), number.toByte())
")]

/- Fails the check when a Kotlin file no longer contains, verbatim, the lines proved above: a change to any of them must change its
transcription here, and then its proof must still go through. -/
#eval show IO Unit from do
  for (file, kotlin) in transcribed do
    let source ← IO.FS.readFile file
    unless (source.splitOn kotlin).length > 1 do
      throw <| IO.userError s!"{file} no longer contains these lines, which lean/RequestBytes.lean proves:\n{kotlin}"
