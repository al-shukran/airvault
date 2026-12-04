/-!
# FS-660: the steps the Universal Router describer makes of a call, one per command

`UniversalRouterSteps` (`chains/evm/signer/src/main/kotlin/app/lensly/core/registry/UniversalRouterSteps.kt`) reads each command
of an `execute(bytes,bytes[],uint256)` call on an approved Universal Router deployment, in the dialect `DEPLOYMENTS` gives it. This file
proves what the describer does with the commands it reads:

- `batchSteps_length`, `batchSteps_pairs_by_index` and `batchSteps_unread_when_counts_differ` (#2537): a call of as many commands as inputs
  is a batch of one step per command, step `i` the step of command `i` on input `i`, and any other call gives no batch.
- `permitBatchSteps_length`, `permitBatchSteps_by_index`, `transferBatchSteps_length` and `transferBatchSteps_by_index` (#2564): a
  PERMIT2_PERMIT_BATCH or PERMIT2_TRANSFER_FROM_BATCH of one detail or more is a batch of one step per detail, in order, and step `i` is
  the step of detail `i`.
- `noted_batch_one_step_per_item`, `batchMap_one_step_per_item`, `noted_keeps_the_kind`, `noted_leaves` and
  `the_allow_revert_batch_has_one_step_per_command` (#2572): the allow-revert note keeps one step per command, and `noted` keeps the
  kind of each step: a line stays a line with the note after its text and the same warnings, address rows, unread commands and shown
  values; an unread step stays the same step; a batch, through `Step.Batch.map(::noted)`, stays a batch with one step per item, step `i`
  the note of step `i`; so the review reads the same leaves, each noted.
- `v2Line_closed`, `alreadyPaid_closed` and `v2Refused_closed` (#2439): what the line of a v2 swap says of its amount and payer, when it
  says the swap is already paid, and when the describer refuses the swap, each in closed form for every amount, limit, direction and payer.
- `hopPrices_closed`: whether a swap is read, refused or left unread by its minimum prices per hop, in closed form.
- `the_describer_knows_the_listed_deployments` and `the_v4_peripheries_are_the_routers`: `DEPLOYMENTS` and `V4_PERIPHERIES` hold the listed
  entries, and `stepOf` knows 0x10 exactly on the deployments that have a periphery, so `V4_PERIPHERIES.getValue` finds one there.

The model is the describer, transcribed. The last commands of this file render the Kotlin of every transcribed piece from it and fail
unless the Kotlin source contains each piece exactly once outside comments, inside the declaration it transcribes (`pinCheck`, #2328), so
a change on either side fails the check, and a stray copy in a comment or in another declaration does not satisfy it.

Trusted base, not proved here: the Kotlin semantics of `when` on an `Int`, of `and` and of a positional constructor call; `mapIndexed`,
which `Step.Batch.each` calls (pinned) and which passes each item with its index, in order; `map` and `flatMap` on a list, and `is` on the
sealed `Step`; `StepValue.arguments` and `items`, which give the decoded values of a layout and of a tuple or array in ABI order (FS-656);
`takeUnless` and `signum`; and what a line's displays print: `Display.Amount` the amount of its token, `Display.Choice` its words for the
value it names and no other, and `Display.Empty` its words only for an empty list.

Check, from `islands/`: `lean lean/UniversalRouterSteps.lean`. Core Lean 4 only (`scripts/ci/run-step.sh` pins the release).
-/

set_option warningAsError true

/-! ## Selectors: Keccak-256 of the signature

No theorem of this file uses the block below. `Pin.lean` requires it here, the same in four files. -/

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

/-! ## The describer: UniversalRouterSteps.kt -/

/-- `Dialect`: how the describer reads a deployment's commands. `v2_1` is for 2.1.1 and 2.1.2. -/
inductive Dialect where
  | v1_2
  | v2
  | v2_1
deriving DecidableEq, Repr

def Dialect.kotlin : Dialect → String
  | .v1_2 => "V1_2"
  | .v2 => "V2"
  | .v2_1 => "V2_1"

/-- What `hopPrices` makes of a swap: read it, refuse it for its minimum prices per hop, refuse it with the caller's `refusal`, or leave it
unread. -/
inductive HopOutcome where
  | read
  | reverts
  | refused
  | unread
deriving DecidableEq, Repr

/-- The Universal Router deployments on Ethereum (chain 1) that Lensly reads, and the source each runs (FS-660 Trusted Base; whether
the shipped registry approves each is `ShippedRegistryDataTest`'s check, not this file's): 2.1.1 and 2.1.2 as
`deploy-addresses/mainnet.json` of Uniswap/universal-router records them (`UniversalRouterV2_1_1`, cb222d35, #478;
`UniversalRouterV2_1_2`, 64027f33, #516). -/
def specDeployments : List ((Nat × String) × Dialect) :=
  [((1, "0x3fc91a3afd70395cd496c647d5a6cc9d4b2b7fad"), .v1_2), ((1, "0x66a9893cc07d91d95644aedd05d03f95e1dba8af"), .v2),
   ((1, "0x4c82d1fbfe28c977cbb58d8c7ff8fcf9f70a2cca"), .v2_1), ((1, "0x23617e59a5925b2a4bf75d73ff6711cd0b29de85"), .v2_1)]

/-- The v4-periphery commit each deployment's v4 swap runs: its `lib/v4-periphery` submodule (`gh api
repos/Uniswap/universal-router/contents/lib/v4-periphery?ref=<commit>`) at b122a8d2a5 (V2), 999d561c (2.1.1) and 802fe4c1 (2.1.2). -/
def specV4Peripheries : List ((Nat × String) × String) :=
  [((1, "0x66a9893cc07d91d95644aedd05d03f95e1dba8af"), "4d85e047e321d0c02134fec9044879c0cd00ea7d"),
   ((1, "0x4c82d1fbfe28c977cbb58d8c7ff8fcf9f70a2cca"), "3231810e39b8c4d569b9d66907fa4ef8cd2cec22"),
   ((1, "0x23617e59a5925b2a4bf75d73ff6711cd0b29de85"), "545a5d2a87228167edde48f3b9eda122d1e3c4d6")]

/-- A field of a `RouterEffect` constructor call, as the Kotlin writes it. -/
inductive Arg where
  /-- `part`: the command's type, the value `commandType` splits from the command's byte. -/
  | part
  /-- `exactIn`: the flag the command's arm passes. -/
  | exactIn
  /-- `values[i]`: decoded argument `i` of the input. -/
  | values (i : Nat)
  /-- `path`: the items of `values[i]`, bound by `val path = values[i].items()`. -/
  | items (i : Nat)

def Arg.kotlin : Arg → String
  | .part => "part"
  | .exactIn => "exactIn"
  | .values i => s!"values[{i}]"
  | .items _ => "path"

/-- A `RouterEffect` class: its name, and its fields in constructor order with their Kotlin types. -/
structure Effect where
  name : String
  fields : List (String × String)

def sv : String := "StepValue"

def v2SwapEffect : Effect := ⟨"UniversalRouterV2Swap",
  [("command", sv), ("path", "List<StepValue>"), ("recipient", sv), ("amount", sv), ("limit", sv), ("exactIn", "Boolean"),
   ("payerIsUser", sv)]⟩

def ctorText (e : Effect) (args : List Arg) : String :=
  s!"call.apply(RouterEffect.{e.name}(" ++ ", ".intercalate (args.map Arg.kotlin) ++ "))"

/-- The deployment whose swaps read minimum prices per hop (`hopPrices`: `Dialect.V2_1`). -/
def hopPricesDialect : Dialect := .v2_1

/-- The index into the decoded values that `hopPrices` reads the prices from (`values[5]`). -/
def hopPricesIndex : Nat := 5

/-- The constructor arguments of `v2Swap`. -/
def v2SwapArgs : List Arg := [.part, .items 3, .values 0, .values 1, .values 2, .exactIn, .values 4]

/-- The permit of PERMIT2_PERMIT_BATCH (`batch`, the items of `values[0]`): the index of its details, of its spender and of its signature
deadline, and the index in `values` of the signature. -/
structure Permit where
  details : Nat
  spender : Nat
  sigDeadline : Nat
  signature : Nat

def batchPermit : Permit := ⟨0, 1, 2, 1⟩

/-- `MAX_UINT160`, 2^`permit2Bits` - 1, which the describer refuses above (`reverts`), and `CONTRACT_BALANCE`, 2^`contractBalanceBits`,
as the Kotlin writes them. -/
def permit2Bits : Nat := 160
def contractBalanceBits : Nat := 255

/-! ### The lines of a v2 swap and of an empty Permit2 batch (#2439) -/

/-- A `BigInteger` constant a line compares or shows, as the Kotlin names it. -/
inductive Const where
  | zero
  | one
  | contractBalance

def Const.value : Const → Nat
  | .zero => 0
  | .one => 1
  | .contractBalance => 2 ^ contractBalanceBits

def Const.kotlin : Const → String
  | .zero => "BigInteger.ZERO"
  | .one => "BigInteger.ONE"
  | .contractBalance => "CONTRACT_BALANCE"

/-- A `Display.Choice` of one value, which shows that value by `words` and no other value (it has no wording for it). -/
structure Wording where
  name : String
  key : Const
  words : String

def alreadyPaidWording : Wording := ⟨"ALREADY_PAID", .zero, " already sent to the Uniswap v2 pool"⟩
def allBalanceWording : Wording := ⟨"ALL_BALANCE", .contractBalance, "all "⟩
def paidByWording : Wording := ⟨"PAID_BY", .one, "paid by "⟩

/-- A value a line shows: the swap's amount, its limit, its first token or its payer flag, or the input of an empty Permit2 batch. -/
inductive Field where
  | amount
  | limit
  | tokenIn
  | payer
  | input

def Field.kotlin : Field → String
  | .amount => "amount"
  | .limit => "limit"
  | .tokenIn => "path.first()"
  | .payer => "payerIsUser"
  | .input => "input"

/-- How a line shows a value: as an amount of the first token or of the last, as a token's symbol, by a wording, or as an empty list. -/
inductive Shows where
  | amountIn
  | amountOut
  | symbol
  | wording (w : Wording)
  | empty

def Shows.kotlin : Shows → String
  | .amountIn => "amountIn"
  | .amountOut => "amountOut"
  | .symbol => "Display.Symbol(c)"
  | .wording w => w.name
  | .empty => "NO_DETAILS"

/-- A piece of a line: words, the caller's name, or a value shown. -/
inductive Piece where
  | text (words : String)
  | caller
  | shown (field : Field) (shows : Shows)

def Piece.kotlin : Piece → String
  | .text w => s!"text(\"{w}\")"
  | .caller => "text(c.callerName)"
  | .shown f d => s!"shown({f.kotlin}, {d.kotlin})"

/-- A condition of `alreadyPaid` or of `v2Swap`'s refusal, on the swap's direction, payer flag and amount. -/
inductive V2Cond where
  | exactIn
  | signum (n : Nat)
  | payerIsUser
  | aboveUint160

/-- `signum()` of an unsigned word. -/
def signumOf (n : Nat) : Nat := if n = 0 then 0 else 1

def V2Cond.holds (exactIn payerIsUser : Bool) (amount : Nat) : V2Cond → Bool
  | .exactIn => exactIn
  | .signum n => signumOf amount == n
  | .payerIsUser => payerIsUser
  | .aboveUint160 => decide (amount > 2 ^ permit2Bits - 1)

/-- `UniversalRouterV2Swap.alreadyPaid`, whose conditions the Kotlin joins with `&&`. -/
def alreadyPaidConds : List V2Cond := [.exactIn, .signum 0]
def alreadyPaid (exactIn : Bool) (amount : Nat) : Bool := alreadyPaidConds.all (·.holds exactIn false amount)

/-- `v2Swap`'s `refusal`, whose conditions the Kotlin joins with `&&`: a swap it refuses shows no swap line. -/
def v2RefusalConds : List V2Cond := [.exactIn, .payerIsUser, .aboveUint160]
def v2Refused (exactIn payerIsUser : Bool) (amount : Nat) : Bool := v2RefusalConds.all (·.holds exactIn payerIsUser amount)

/-- A guard of the `when` of `UniversalRouterV2Swap.line`. -/
inductive V2Guard where
  | notExactIn
  | paid
  | amountIs (k : Const)
  | otherwise

def V2Guard.holds (exactIn : Bool) (amount : Nat) : V2Guard → Bool
  | .notExactIn => !exactIn
  | .paid => alreadyPaid exactIn amount
  | .amountIs k => amount == k.value
  | .otherwise => true

def V2Guard.kotlin : V2Guard → String
  | .notExactIn => "!exactIn"
  | .paid => "alreadyPaid"
  | .amountIs k => s!"amount.peekWord() == {k.kotlin}"
  | .otherwise => "else"

/-- The arms of that `when`, in order: each guard, the comment above its pieces, if any, and its pieces (`v2SwapClassText`). -/
def v2Arms : List (V2Guard × Option String × List Piece) :=
  [(.notExactIn, none, [.text "up to ", .shown .limit .amountIn, .text " for exactly ", .shown .amount .amountOut]),
   (.paid, some "The input token is named, as no amount of this line names it when the path is one pool.",
    [.text "the ", .shown .tokenIn .symbol, .shown .amount (.wording alreadyPaidWording), .text " for ≥ ", .shown .limit .amountOut]),
   (.amountIs .contractBalance, none,
    [.shown .amount (.wording allBalanceWording), .shown .tokenIn .symbol, .text " the router holds for ≥ ", .shown .limit .amountOut]),
   (.otherwise, none, [.text "exactly ", .shown .amount .amountIn, .text " for ≥ ", .shown .limit .amountOut])]

/-- What the line says of the payment: at most an amount, exactly an amount, all the router holds, or already paid. -/
inductive V2Says where
  | upTo (n : Nat)
  | exactly (n : Nat)
  | allHeld
  | alreadyPaid
deriving DecidableEq

/-- What an arm's pieces say, read from their words and values: a wording is read only where it has words for the value. -/
def readAmount (amount limit : Nat) : List Piece → Option V2Says
  | [.text before, .shown .limit .amountIn, .text between, .shown .amount .amountOut] =>
    if before = "up to " ∧ between = " for exactly " then some (.upTo limit) else none
  | [.text before, .shown .amount .amountIn, .text between, .shown .limit .amountOut] =>
    if before = "exactly " ∧ between = " for ≥ " then some (.exactly amount) else none
  | [.text before, .shown .tokenIn .symbol, .shown .amount (.wording w), .text between, .shown .limit .amountOut] =>
    if before = "the " ∧ w.words = " already sent to the Uniswap v2 pool" ∧ amount = w.key.value ∧ between = " for ≥ " then
      some .alreadyPaid
    else none
  | [.shown .amount (.wording w), .shown .tokenIn .symbol, .text between, .shown .limit .amountOut] =>
    if w.words = "all " ∧ amount = w.key.value ∧ between = " the router holds for ≥ " then some .allHeld else none
  | _ => none

/-- A guard of the `when` of `tail`. -/
inductive TailGuard where
  | null
  | isTrue
  | otherwise

def TailGuard.holds (payer : Option Bool) : TailGuard → Bool
  | .null => payer.isNone
  | .isTrue => payer == some true
  | .otherwise => true

def TailGuard.kotlin : TailGuard → String
  | .null => "payerIsUser == null"
  | .isTrue => "payerIsUser.peekBool()"
  | .otherwise => "else"

/-- What an arm of `tail` does with the payer flag: nothing, show it, or leave it unshown as `Default.PAYER_ROUTER`. -/
inductive TailArm where
  | silent
  | line (pieces : List Piece)
  | payerRouter

def tailArms : List (TailGuard × TailArm) :=
  [(.null, .silent), (.isTrue, .line [.text ", ", .shown .payer (.wording paidByWording), .caller]), (.otherwise, .payerRouter)]

/-- `Default.PAYER_ROUTER` holds only for a flag whose `signum()` is this. -/
def payerRouterSignum : Nat := 0

/-- Who a tail says pays: the user (`some true`), the router (`some false`), or no one (`none`), for a flag the caller did not pass. A
wording is read only where it has words for the flag, and `Default.PAYER_ROUTER` only where it holds. -/
def readPayer (payer : Option Bool) : TailArm → Option (Option Bool)
  | .silent => if payer = none then some none else none
  | .line [.text before, .shown .payer (.wording w), .caller] =>
    if before = ", " ∧ w.words = "paid by " ∧ payer.map Bool.toNat = some w.key.value then some (some true) else none
  | .line _ => none
  | .payerRouter => if payer.map (signumOf ∘ Bool.toNat) = some payerRouterSignum then some (some false) else none

/-- The payer flag `UniversalRouterV2Swap.line` passes `tail`: `payerIsUser.takeUnless { alreadyPaid }`. -/
def payerOf (exactIn payerIsUser : Bool) (amount : Nat) : Option Bool := if alreadyPaid exactIn amount then none else some payerIsUser

/-- What the line of a v2 swap says it pays and who it says pays: each read from the pieces of the first arm whose guard holds. -/
def v2Line (exactIn payerIsUser : Bool) (amount limit : Nat) : Option (V2Says × Option Bool) :=
  match v2Arms.find? (·.1.holds exactIn amount), tailArms.find? (·.1.holds (payerOf exactIn payerIsUser amount)) with
  | some (_, _, pieces), some (_, tail) =>
    match readAmount amount limit pieces, readPayer (payerOf exactIn payerIsUser amount) tail with
    | some says, some payer => some (says, payer)
    | _, _ => none
  | _, _ => none

/-- `permit2TransferBatch`'s line for an input of no details, or `none` for no such branch; any other input gets one step per detail. -/
def emptyBatchPieces : Option (List Piece) := some [.shown .input .empty, .text " via Permit2"]

/-- A term of `stepOf`'s `known`: a range of command types, a type on every deployment but one, or a type on one deployment only. -/
inductive KnownTerm where
  | range (lo hi : Nat)
  | notOn (d : Dialect) (t : Nat)
  | onlyOn (d : Dialect) (t : Nat)

def KnownTerm.holds (d : Dialect) (t : Nat) : KnownTerm → Bool
  | .range lo hi => lo ≤ t && t ≤ hi
  | .notOn e u => d != e && t == u
  | .onlyOn e u => d == e && t == u

/-- The terms of `known`, in the order the Kotlin joins them with `||` (`knownText`). -/
def knownTerms : List KnownTerm := [.range 0x00 0x06, .range 0x08 0x0e, .notOn .v1_2 0x10, .onlyOn .v2_1 0x07]

/-- `stepOf`'s `known`: the command types it decodes, and the rest it shows as an unknown command. -/
def known (d : Dialect) (t : Nat) : Bool := knownTerms.any (·.holds d t)

/-- The arms of `failsWithoutRevert`, in order: the command types of each arm, and the deployment on which they revert instead (none:
they may fail on every deployment). -/
def mayFailArms : List (List Nat × Option Dialect) := [([0x0e], none), ([0x03, 0x0a], some .v1_2)]

/-- `failsWithoutRevert`: the commands whose step gets the allow-revert note when the flag is set. -/
def mayFail (d : Dialect) (t : Nat) : Bool :=
  match mayFailArms.find? (·.1.contains t) with
  | some (_, none) => true
  | some (_, some e) => d != e
  | none => false

/-- `Dialect.mask`: the mask each deployment's commands are read with. -/
def commandMask : Dialect → Nat
  | .v1_2 => 0x3f
  | .v2 => 0x3f
  | .v2_1 => 0x7f
def allowRevertFlag : Nat := 0x80

def deployments : List ((Nat × String) × Dialect) :=
  [((1, "0x3fc91a3afd70395cd496c647d5a6cc9d4b2b7fad"), .v1_2), ((1, "0x66a9893cc07d91d95644aedd05d03f95e1dba8af"), .v2),
   ((1, "0x4c82d1fbfe28c977cbb58d8c7ff8fcf9f70a2cca"), .v2_1), ((1, "0x23617e59a5925b2a4bf75d73ff6711cd0b29de85"), .v2_1)]

/-- `V4_PERIPHERIES`: each deployment's `V4SwapSteps.Periphery` entry, which `V4SwapSteps.lean` names after the commit it models
(`AT_` and the commit's first eight hex digits in capitals). -/
def v4Peripheries : List ((Nat × String) × String) :=
  [((1, "0x66a9893cc07d91d95644aedd05d03f95e1dba8af"), "AT_4D85E047"),
   ((1, "0x4c82d1fbfe28c977cbb58d8c7ff8fcf9f70a2cca"), "AT_3231810E"),
   ((1, "0x23617e59a5925b2a4bf75d73ff6711cd0b29de85"), "AT_545A5D2A")]

/-- The index into the decoded values of the argument that fills field `f` of effect `e`, built from `args`. -/
def valueIndex (e : Effect) (args : List Arg) (f : String) : Option Nat :=
  match args[e.fields.findIdx (·.1 == f)]? with
  | some (.values i) => some i
  | _ => none

/-- The refusal of a v2 swap reads the decoded values that fill the effect's `payerIsUser` and `amount`. -/
def v2PayerIndex : Option Nat := valueIndex v2SwapEffect v2SwapArgs "payerIsUser"
def v2AmountIndex : Option Nat := valueIndex v2SwapEffect v2SwapArgs "amount"

/-- An arm of `hopPrices`' `when`: prices that do not fit the route, the caller's `refusal` of the amount, no prices, or any other. -/
inductive HopArm where
  | mismatch
  | refusal
  | noPrices
  | notShown

/-- The arms of `hopPrices`' `when`, in order (`hopPricesText` renders them). -/
def hopArms : List HopArm := [.mismatch, .refusal, .noPrices, .notShown]

def HopArm.applies (mismatches : Nat → Bool) (refused : Bool) (prices : Nat) : HopArm → Bool
  | .mismatch => prices != 0 && mismatches prices
  | .refusal => refused
  | .noPrices => prices == 0
  | .notShown => true

def HopArm.outcome : HopArm → HopOutcome
  | .mismatch => .reverts
  | .refusal => .refused
  | .noPrices => .read
  | .notShown => .unread

/-- `hopPrices(dialect, part, values, refusal) { prices -> mismatches(prices) }`, where `refused` says whether `refusal` is not null:
the refusal, or none, on any other deployment, and on `hopPricesDialect` the outcome of the first arm that applies. -/
def hopPrices (d : Dialect) (mismatches : Nat → Bool) (refused : Bool) (prices : Nat) : HopOutcome :=
  if d != hopPricesDialect then (if refused then .refused else .read)
  else ((hopArms.find? (·.applies mismatches refused prices)).map HopArm.outcome).getD .read

/-! ## The theorems -/

/-- `hopPrices` in closed form: the first arm of `hopArms` that applies, for any `mismatches`. -/
theorem hopPrices_closed (d : Dialect) (m : Nat → Bool) (r : Bool) (p : Nat) :
    hopPrices d m r p = if d != hopPricesDialect then (if r then .refused else .read)
      else if (p != 0 && m p) then .reverts else if r then .refused else if p == 0 then .read else .unread := by
  unfold hopPrices
  cases hm : (p != 0 && m p) <;> cases hp : (p == 0) <;>
    simp only [hopArms, List.find?_cons, HopArm.applies, hm, hp] <;> cases r <;> simp [HopArm.outcome]

/-- The describer knows the listed deployments, each with the dialect of the source it runs. That Lensly's shipped registry approves
them is not proved here: `ShippedRegistryDataTest` checks the bundle. -/
theorem the_describer_knows_the_listed_deployments : deployments = specDeployments := rfl

/-- Each deployment's v4 swap runs the v4-periphery its source pins, and `decode` reads 0x10 exactly on the deployments that have one,
so `V4_PERIPHERIES.getValue` never fails. -/
theorem the_v4_peripheries_are_the_routers :
    v4Peripheries = specV4Peripheries.map (fun (a, c) => (a, "AT_" ++ String.ofList ((c.toList.take 8).map Char.toUpper))) ∧
    deployments.all (fun (a, d) => known d 0x10 == (v4Peripheries.lookup a).isSome) = true := by
  decide

/-- `alreadyPaid` and the refusal, in closed form. -/
theorem alreadyPaid_closed (exactIn : Bool) (amount : Nat) : alreadyPaid exactIn amount = (exactIn && amount == 0) := by
  by_cases h : amount = 0 <;> simp [alreadyPaid, alreadyPaidConds, V2Cond.holds, signumOf, h]

theorem v2Refused_closed (exactIn payerIsUser : Bool) (amount : Nat) :
    v2Refused exactIn payerIsUser amount = (exactIn && payerIsUser && decide (2 ^ 160 ≤ amount)) := by
  have h : decide (amount > 2 ^ permit2Bits - 1) = decide (2 ^ 160 ≤ amount) := decide_eq_decide.2 (by unfold permit2Bits; omega)
  cases exactIn <;> cases payerIsUser <;> simp [v2Refused, v2RefusalConds, V2Cond.holds, h]

/-- The line in closed form: "up to" its limit for an exact output, and for an exact input already paid for 0, all the router holds for
CONTRACT_BALANCE, and exactly the amount for any other; it names the payer the flag says, unless it is already paid. -/
theorem v2Line_closed (exactIn payerIsUser : Bool) (amount limit : Nat) :
    v2Line exactIn payerIsUser amount limit = some (
      if exactIn = false then (.upTo limit, some payerIsUser)
      else if amount = 0 then (.alreadyPaid, none)
      else if amount = 2 ^ 255 then (.allHeld, some payerIsUser)
      else (.exactly amount, some payerIsUser)) := by
  cases exactIn <;> cases payerIsUser <;> by_cases h0 : amount = 0 <;> by_cases h1 : amount = 2 ^ 255 <;>
    first
    | omega
    | simp [v2Line, v2Arms, tailArms, V2Guard.holds, TailGuard.holds, alreadyPaid_closed, payerOf, readAmount, readPayer,
        payerRouterSignum, signumOf, Const.value, contractBalanceBits, alreadyPaidWording, allBalanceWording, paidByWording, h0, h1]

/-! ## The batch of a call's commands: one step per command, paired with its input (#2537) -/

/-- The steps `describe` makes of a call's commands and inputs once it has passed its count check: `none` (`Step.Unread`, where the
router reverts) when the counts differ, and otherwise `Step.Batch.each(inputs)`, whose item `i` is `stepOf` of command `i` and input `i`
(`parts[index]` and `input`; `Step.Batch.each` maps each index with its item, `values.mapIndexed(describe)`). A call of no commands
returns a line instead (the `count == 0` branch), so an empty batch here is not a step `describe` returns. -/
def batchSteps {I S : Type} (stepOf : Nat → I → S) (commands : List Nat) (inputs : List I) : Option (List S) :=
  if commands.length = inputs.length then some ((commands.zip inputs).map fun p => stepOf p.1 p.2) else none

/-- Equal counts give one step per command: the batch has as many items as the call has commands. -/
theorem batchSteps_length {I S : Type} (stepOf : Nat → I → S) {commands : List Nat} {inputs : List I}
    (h : commands.length = inputs.length) {items : List S} (hi : batchSteps stepOf commands inputs = some items) :
    items.length = commands.length := by
  simp only [batchSteps, h, ↓reduceIte, Option.some.injEq] at hi
  subst hi
  simp [h]

/-- Item `i` of the batch is `stepOf` of command `i` and input `i`, at every index the call has a command for. -/
theorem batchSteps_pairs_by_index {I S : Type} (stepOf : Nat → I → S) {commands : List Nat} {inputs : List I}
    (h : commands.length = inputs.length) {items : List S} (hi : batchSteps stepOf commands inputs = some items)
    {i : Nat} (hc : i < commands.length) (hn : i < inputs.length) :
    items[i]? = some (stepOf commands[i] inputs[i]) := by
  simp only [batchSteps, h, ↓reduceIte, Option.some.injEq] at hi
  subst hi
  have hz : i < (commands.zip inputs).length := by simpa [h] using hn
  simp [List.getElem?_map, List.getElem?_eq_getElem hz]

/-- Unequal counts give no batch: the router reverts, and the describer returns `Step.Unread`. -/
theorem batchSteps_unread_when_counts_differ {I S : Type} (stepOf : Nat → I → S) {commands : List Nat} {inputs : List I}
    (h : commands.length ≠ inputs.length) : batchSteps stepOf commands inputs = none := by
  simp [batchSteps, h]

/-! ## The batch of a Permit2 permit or transfer: one step per detail, in order (#2564) -/

/-- `Step.Batch.each(values, describe)`, pinned in Step.kt: `Batch(values.mapIndexed(describe))`, whose item `i` is `describe` of index
`i` and item `i` of `values` (Kotlin's `mapIndexed`, trusted). -/
def each {V S : Type} (values : List V) (describe : Nat → V → S) : List S := values.mapIdx describe

/-- The steps `permitBatch` makes of its details `batch[batchPermit.details].items()`, pinned whole (`permitBatchText`): `none` for no
details (its line "nothing: the permit holds no details"), and otherwise
`Step.Batch.each(details) { _, detail -> permitLine(call, part, batch[batchPermit.spender], detail.items(), inBatch = true) }`, with
`permitLine` the line of one detail. -/
def permitBatchSteps {D S : Type} (permitLine : D → S) (details : List D) : Option (List S) :=
  if details.isEmpty then none else some (each details fun _ detail => permitLine detail)

/-- The steps `permit2TransferBatch` makes of its details `values[0].items()`, pinned whole (`permit2TransferBatchText`): `none` for no
details when `emptyBatchPieces` renders that branch (its line of no details), and otherwise `Step.Batch.each(details) { _, item -> … }`,
with `itemStep` the `UniversalRouterPermit2TransferBatchItem` step of one detail. -/
def transferBatchSteps {D S : Type} (itemStep : D → S) (details : List D) : Option (List S) :=
  if details.isEmpty && emptyBatchPieces.isSome then none else some (each details fun _ item => itemStep item)

/-- A permit batch of one detail or more is a batch, and one of none is its line. -/
theorem permitBatchSteps_isSome {D S : Type} (permitLine : D → S) (details : List D) :
    (permitBatchSteps permitLine details).isSome = !details.isEmpty := by
  cases details <;> simp [permitBatchSteps]

/-- The permit batch has one step per detail. -/
theorem permitBatchSteps_length {D S : Type} (permitLine : D → S) {details : List D} {steps : List S}
    (h : permitBatchSteps permitLine details = some steps) : steps.length = details.length := by
  unfold permitBatchSteps at h
  split at h
  · cases h
  · cases h; simp [each]

/-- Step `i` of the permit batch is the line of detail `i`, at every index the permit has a detail for. -/
theorem permitBatchSteps_by_index {D S : Type} (permitLine : D → S) {details : List D} {steps : List S}
    (h : permitBatchSteps permitLine details = some steps) {i : Nat} (hi : i < details.length) :
    steps[i]? = some (permitLine details[i]) := by
  unfold permitBatchSteps at h
  split at h
  · cases h
  · cases h; simp [each, List.getElem?_eq_getElem hi]

/-- A transfer batch of one detail or more is a batch. -/
theorem transferBatchSteps_isSome {D S : Type} (itemStep : D → S) {details : List D} (hne : details ≠ []) :
    (transferBatchSteps itemStep details).isSome := by
  cases details with
  | nil => exact absurd rfl hne
  | cons _ _ => simp [transferBatchSteps]

/-- The transfer batch has one step per detail. -/
theorem transferBatchSteps_length {D S : Type} (itemStep : D → S) {details : List D} {steps : List S}
    (h : transferBatchSteps itemStep details = some steps) : steps.length = details.length := by
  unfold transferBatchSteps at h
  split at h
  · cases h
  · cases h; simp [each]

/-- Step `i` of the transfer batch is the step of detail `i`, at every index the transfer has a detail for. -/
theorem transferBatchSteps_by_index {D S : Type} (itemStep : D → S) {details : List D} {steps : List S}
    (h : transferBatchSteps itemStep details = some steps) {i : Nat} (hi : i < details.length) :
    steps[i]? = some (itemStep details[i]) := by
  unfold transferBatchSteps at h
  split at h
  · cases h
  · cases h; simp [each, List.getElem?_eq_getElem hi]

/-! ## The allow-revert note: one step per item, each of its own kind (#2572)

A command whose failure the allow-revert flag lets the batch pass gets `noted(step)` in `describe` (pinned there), and `noted` adds the
note after the text of each line of the step: `Step.Line.noted` on a line, nothing on an unread step, and `Step.Batch.map(::noted)` on
a batch, such as the one step per permit of a PERMIT2_PERMIT_BATCH (0x03). `Step` below is `Step` of Step.kt: a line (its text,
warnings, address rows, unread commands and shown values, in the order of the constructor of `Step.Line`, pinned), an unread step (its
warnings) or a batch (its items). -/

/-- `Step` (Step.kt): a `Step.Line`, a `Step.Unread` or a `Step.Batch`. `V` stands for `StepValue`. -/
inductive Step (V : Type) where
  | line (text : String) (warnings addresses unreadCommands : List String) (shown : List V)
  | unread (warnings : List String)
  | batch (items : List (Step V))

/-- `Step.Batch.map(transform)`: `Batch(items.map(transform))`, pinned whole (`batchClass`). -/
def batchMap {V : Type} (transform : Step V → Step V) (items : List (Step V)) : Step V := .batch (items.map transform)

/-- `noted(step)` (UniversalRouterSteps.kt, pinned whole, `notedFun`) with `ALLOW_REVERT_NOTE` as `note`: a line becomes
`Line(text + note, warnings, addresses, unreadCommands, shown)` (`Step.Line.noted`, pinned, `lineNoted`), an unread step stays itself,
and a batch is `step.map(::noted)`. -/
def noted {V : Type} (note : String) : Step V → Step V
  | .line text warnings addresses unreadCommands shown => .line (text ++ note) warnings addresses unreadCommands shown
  | .unread warnings => .unread warnings
  | .batch items => .batch (items.map (noted note))

/-- `CallSteps.leavesOf` (pinned): the lines and unread steps of a step, in order, a batch read through. -/
def leavesOf {V : Type} : Step V → List (Step V)
  | .batch items => items.flatMap leavesOf
  | s => [s]

/-- `Step.Batch.map` keeps one step per item, for any transform: the result has as many items, and item `i` is the transform of
item `i`. -/
theorem batchMap_one_step_per_item {V : Type} (transform : Step V → Step V) (items : List (Step V)) :
    ∃ out, batchMap transform items = .batch out ∧ out.length = items.length ∧
      ∀ i, ∀ hi : i < items.length, out[i]? = some (transform items[i]) :=
  ⟨items.map transform, rfl, by simp, fun i hi => by simp [List.getElem?_eq_getElem hi]⟩

/-- The allow-revert note of a batch is `Step.Batch.map(::noted)`: still one step per item, step `i` the note of step `i`. -/
theorem noted_batch_one_step_per_item {V : Type} (note : String) (items : List (Step V)) :
    noted note (.batch items) = batchMap (noted note) items ∧
      ∃ out, noted note (.batch items) = .batch out ∧ out.length = items.length ∧
        ∀ i, ∀ hi : i < items.length, out[i]? = some (noted note items[i]) := by
  have hb : noted note (.batch items) = batchMap (noted note) items := by simp [noted, batchMap]
  have ⟨out, he, hl, hx⟩ := batchMap_one_step_per_item (noted note) items
  exact ⟨hb, out, hb.trans he, hl, hx⟩

/-- `noted` keeps the kind of a step: a line stays a line, with the note after its text and the same warnings, address rows, unread
commands and shown values; an unread step stays the same step; a batch stays a batch of the same number of items. -/
theorem noted_keeps_the_kind {V : Type} (note : String) :
    (∀ text warnings addresses unreadCommands (shown : List V),
      noted note (.line text warnings addresses unreadCommands shown) = .line (text ++ note) warnings addresses unreadCommands shown) ∧
    (∀ warnings, noted note (.unread warnings : Step V) = .unread warnings) ∧
    (∀ items : List (Step V), ∃ out, noted note (.batch items) = .batch out ∧ out.length = items.length) := by
  refine ⟨fun _ _ _ _ _ => by simp [noted], fun _ => by simp [noted], fun items => ?_⟩
  have ⟨_, out, he, hl, _⟩ := noted_batch_one_step_per_item note items
  exact ⟨out, he, hl⟩

/-- Two `flatMap`s over one list agree when their functions agree on its items. -/
theorem flatMap_congr_mem {α β : Type} {f g : α → List β} : ∀ {l : List α}, (∀ x ∈ l, f x = g x) → l.flatMap f = l.flatMap g
  | [], _ => rfl
  | x :: l, h => by
    have hl : l.flatMap f = l.flatMap g := flatMap_congr_mem (l := l) fun y hy => h y (List.mem_cons_of_mem x hy)
    simp only [List.flatMap_cons, h x List.mem_cons_self, hl]

/-- The review reads a noted step as the same leaves, in order, each noted: the same lines, each with the note after its text, and the
same unread steps, so the same warnings, address rows, unread commands and shown values. -/
theorem noted_leaves {V : Type} (note : String) : ∀ s : Step V, leavesOf (noted note s) = (leavesOf s).map (noted note)
  | .line .. => by simp [noted, leavesOf]
  | .unread _ => by simp [noted, leavesOf]
  | .batch items => by
    simp only [noted, leavesOf, List.flatMap_map, List.map_flatMap]
    apply flatMap_congr_mem
    intro x hx
    have := List.sizeOf_lt_of_mem hx
    exact noted_leaves note x
termination_by s => sizeOf s

/-- `describe`'s batch, with the allow-revert note: item `i` is the step of command `i` on input `i`, noted when the command sets the
allow-revert flag and may fail without a revert (pinned in `describe`), so the note keeps one step per command. -/
theorem the_allow_revert_batch_has_one_step_per_command {I V : Type} (d : Dialect) (note : String) (stepOf : Nat → I → Step V)
    {commands : List Nat} {inputs : List I} (h : commands.length = inputs.length) {items : List (Step V)}
    (hi : batchSteps (fun c input => if c &&& allowRevertFlag != 0 && mayFail d (c &&& commandMask d) then noted note (stepOf c input)
      else stepOf c input) commands inputs = some items) {i : Nat} (hc : i < commands.length) (hn : i < inputs.length) :
    items.length = commands.length ∧
      items[i]? = some (if commands[i] &&& allowRevertFlag != 0 && mayFail d (commands[i] &&& commandMask d) then
        noted note (stepOf commands[i] inputs[i]) else stepOf commands[i] inputs[i]) :=
  ⟨batchSteps_length _ h hi, batchSteps_pairs_by_index _ h hi hc hn⟩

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

/-- `n` in `width` lowercase hex digits, after `0x`. -/
def hexOf (width n : Nat) : String :=
  "0x" ++ String.ofList ((List.range width).reverse.map fun k => "0123456789abcdef".toList.getD (n / 16 ^ k % 16) '0')

def hex2 (n : Nat) : String := hexOf 2 n

def effectHeader (e : Effect) : String :=
  s!"    class {e.name}(\n" ++ String.join (e.fields.map fun (n, t) => s!"        val {n}: {t},\n") ++ "    ) : RouterEffect {"

def KnownTerm.kotlin : KnownTerm → String
  | .range lo hi => s!"type in {hex2 lo}..{hex2 hi}"
  | .notOn d t => s!"(dialect != Dialect.{d.kotlin} && type == {hex2 t})"
  | .onlyOn d t => s!"(dialect == Dialect.{d.kotlin} && type == {hex2 t})"

def knownText : String := "        val known = " ++ " || ".intercalate (knownTerms.map KnownTerm.kotlin)

/-- `Dialect`, each deployment with the mask its commands are read with. -/
def dialectText : String :=
  "    private enum class Dialect(val mask: Int) { " ++
    ", ".intercalate ([Dialect.v1_2, .v2, .v2_1].map fun d => s!"{d.kotlin}({hex2 (commandMask d)})") ++ " }"

def mayFailText : String :=
  "    private fun failsWithoutRevert(dialect: Dialect, type: Int): Boolean = when (type) {\n" ++
  String.join (mayFailArms.map fun (ts, e) =>
    s!"        {", ".intercalate (ts.map hex2)} -> " ++ (match e with | some d => s!"dialect != Dialect.{d.kotlin}" | none => "true") ++ "\n") ++
  "        else -> false\n    }"

def V2Cond.kotlin (amount payer : String) : V2Cond → String
  | .exactIn => "exactIn"
  | .signum n => s!"{amount}.peekWord().signum() == {n}"
  | .payerIsUser => s!"{payer}.peekBool()"
  | .aboveUint160 => s!"{amount}.peekWord() > MAX_UINT160"

def condsText (amount payer : String) (conds : List V2Cond) : String := " && ".intercalate (conds.map (·.kotlin amount payer))

def v2SwapText : String :=
  let pathIndex := match v2SwapArgs.getD 1 .part with | .items i => i | _ => 99
  "    private fun v2Swap(dialect: Dialect, part: StepValue, input: StepValue, call: StepCall, exactIn: Boolean): Step? {\n" ++
  "        val values = input.arguments(swapLayout(dialect, if (exactIn) V2_EXACT_IN else V2_EXACT_OUT)) ?: return null\n" ++
  s!"        val path = values[{pathIndex}].items()\n" ++
  "        if (path.size < 2) return null\n" ++
  "        // An exact input paid by the signer goes through Permit2, which moves at most a uint160: a larger amount, CONTRACT_BALANCE among them, reverts.\n" ++
  s!"        val refusal = if ({condsText s!"values[{v2AmountIndex.getD 99}]" s!"values[{v2PayerIndex.getD 99}]" v2RefusalConds}) " ++
  "reverts(part, \"takes more from ${call.callerName} than Permit2 can move\") else null\n" ++
  "        // Before it pays, the router reverts unless there is one price per hop, a hop between each two tokens of the path (V2SwapRouter.sol :76-86, :113-121).\n" ++
  s!"        hopPrices(dialect, part, values, refusal) \{ prices -> prices != path.size - 1 }?.let \{ return it }\n" ++
  s!"        return {ctorText v2SwapEffect v2SwapArgs}\n    }"

/-- The pieces of a line, one to a line of Kotlin. -/
def piecesText (indent : String) (pieces : List Piece) : String := String.join (pieces.map fun p => s!"{indent}{p.kotlin}\n")

def Wording.text (w : Wording) : String := s!"private val {w.name} = Display.Choice(mapOf({w.key.kotlin} to \"{w.words}\"))\n"

/-- The whole `UniversalRouterV2Swap`, from its constructor to its closing `}`: the arms of `v2Arms` and the text around them. -/
def v2SwapClassText : String :=
  effectHeader v2SwapEffect ++ "\n" ++
  "        val tokenIn: String get() = path.first().peekAddress()\n" ++
  "        val tokenOut: String get() = path.last().peekAddress()\n\n" ++
  "        /** Whether the swap is an exact input of zero, Constants.ALREADY_PAID: the router makes no payment, so the payer is not used. */\n" ++
  s!"        val alreadyPaid: Boolean get() = {condsText "amount" "payerIsUser" alreadyPaidConds}\n\n" ++
  "        internal fun line(c: StepCall): Step.Line = line {\n" ++
  "            val amountIn = Display.Amount(c, path.first())\n" ++
  "            val amountOut = Display.Amount(c, path.last())\n" ++
  "            shown(command, UniversalRouterSteps.commandVerb(command))\n" ++
  "            when {\n" ++
  String.join (v2Arms.map fun (guard, comment, pieces) =>
    s!"                {guard.kotlin} -> \{\n" ++ (match comment with | some c => s!"                    // {c}\n" | none => "") ++
    piecesText "                    " pieces ++ "                }\n") ++
  "            }\n" ++
  "            // As [via] names a route with no fees: one pool by the protocol alone, and more by each token in trade order.\n" ++
  "            text(\" via Uniswap v2\")\n" ++
  "            if (path.size > 2) {\n" ++
  "                text(\": \")\n" ++
  "                path.forEachIndexed { index, token ->\n" ++
  "                    if (index > 0) text(\" → \")\n" ++
  "                    shown(token, Display.Symbol(c))\n" ++
  "                }\n" ++
  "            }\n" ++
  "            if (alreadyPaid) payerIsUser.exempt(ALREADY_PAID_PAYER)\n" ++
  "            tail(c, recipient, payerIsUser.takeUnless { alreadyPaid })\n" ++
  "        }\n    }\n"

def TailArm.kotlin : TailArm → String
  | .silent => "{}\n"
  | .line pieces => "{\n" ++ piecesText "            " pieces ++ "        }\n"
  | .payerRouter => "payerIsUser.unshownAsDefault(Default.PAYER_ROUTER, c)\n"

/-- The whole `tail`: the arms of `tailArms`, then where the output goes. -/
def tailText : String :=
  "private fun Step.Line.Builder.tail(c: StepCall, recipient: StepValue, payerIsUser: StepValue?) {\n" ++
  "    when {\n" ++
  String.join (tailArms.map fun (guard, arm) => s!"        {guard.kotlin} -> {arm.kotlin}") ++
  "    }\n" ++
  "    if (c.paysSigner(recipient.peekAddress())) {\n" ++
  "        recipient.unshownAsDefault(Default.RECIPIENT_SIGNER, c)\n" ++
  "    } else {\n" ++
  "        text(\", \")\n" ++
  "        shown(recipient, Display.Destination(c))\n" ++
  "    }\n" ++
  "    payees(c, SWAP_OUTPUT to c.payee(recipient.peekAddress()))\n}\n"

/-- `Default.PAYER_ROUTER`, which holds only for a flag whose `signum()` is `payerRouterSignum`. -/
def payerRouterText : String :=
  "    PAYER_ROUTER(\"Payer not shown. It is the router, which pays from the tokens it holds.\") {\n" ++
  s!"        override fun holds(call: StepCall, value: StepValue): Boolean = value.peekWord().signum() == {payerRouterSignum}\n" ++
  "    },\n"

def HopArm.kotlin : HopArm → String
  | .mismatch => "prices != 0 && mismatches(prices) -> reverts(part, \"sets a minimum price for $prices hops, which is not one for each hop of its route\")"
  | .refusal => "refusal != null -> refusal"
  | .noPrices => "prices == 0 -> null"
  | .notShown =>
    "else -> Step.Unread(listOf(\"Command ${hexOf(part.peekWord().toInt())} sets a minimum price for each hop, which Lensly does not show yet. Its raw input is under Details.\"))"

def hopPricesText : String :=
  "    private fun hopPrices(dialect: Dialect, part: StepValue, values: List<StepValue>, refusal: Step.Unread?, mismatches: (Int) -> Boolean): Step.Unread? {\n" ++
  s!"        if (dialect != Dialect.{hopPricesDialect.kotlin}) return refusal\n" ++
  s!"        val prices = values[{hopPricesIndex}].items().size\n" ++
  "        return when {\n" ++
  String.join (hopArms.map fun a => s!"            {a.kotlin}\n") ++
  "        }\n    }"

def permitBatchText : String :=
  "    private fun permitBatch(part: StepValue, input: StepValue, call: StepCall): Step? {\n" ++
  "        val values = input.arguments(PERMIT2_BATCH) ?: return null\n" ++
  "        // The batch is (details, spender, sigDeadline), and each detail is (token, amount, expiration, nonce).\n" ++
  "        val batch = values[0].items()\n" ++
  s!"        batch[{batchPermit.sigDeadline}].exempt(SIG_DEADLINE_EXEMPTION)\n" ++
  s!"        values[{batchPermit.signature}].exempt(PERMIT_SIGNATURE_EXEMPTION)\n" ++
  s!"        val details = batch[{batchPermit.details}].items()\n" ++
  "        if (details.isEmpty()) {\n" ++
  "            // A permit of no details approves nothing, so its spender changes nothing.\n" ++
  "            values[0].unshownAsDefault(Default.PERMIT_NO_DETAILS, call)\n" ++
  "            return line {\n" ++
  "                shown(part, commandVerb(part))\n" ++
  "                text(\"nothing: the permit holds no details\")\n" ++
  "            }\n" ++
  "        }\n" ++
  s!"        return Step.Batch.each(details) \{ _, detail -> permitLine(call, part, batch[{batchPermit.spender}], detail.items(), inBatch = true) }\n    }"

/-- The whole `permit2TransferBatch`: the line of `emptyBatchPieces` for an input of no details, and one step per detail of any other. -/
def permit2TransferBatchText : String :=
  "    private fun permit2TransferBatch(part: StepValue, input: StepValue, call: StepCall): Step? {\n" ++
  "        val values = input.arguments(PERMIT2_TRANSFER_BATCH) ?: return null\n" ++
  "        // Each detail is (from, to, amount, token). Permit2 takes the recipient as it is, so it is not mapped as the router's flags are.\n" ++
  "        val details = values[0].items()\n" ++
  (match emptyBatchPieces with
    | some pieces =>
      "        // An input of no details decodes to no value of its own, so the line shows the input itself, by the words that say it holds nothing.\n" ++
      "        if (details.isEmpty()) {\n" ++
      "            return line {\n" ++
      "                shown(part, commandVerb(part))\n" ++
      piecesText "                " pieces ++
      "            }\n        }\n"
    | none => "") ++
  "        return Step.Batch.each(details) { _, item ->\n" ++
  "            val detail = item.items()\n" ++
  "            // Permit2 takes the recipient as it is, so only the router's own address keeps the tokens there, and the flag 0x…02 does not.\n" ++
  "            call.apply(RouterEffect.UniversalRouterPermit2TransferBatchItem(part, detail[0], detail[1], detail[2], detail[3]))\n        }\n    }\n"

/-- The whole `DEPLOYMENTS` map, from its head to its closing `)`, so an entry added after the modelled ones fails the pin. -/
def deploymentsText : String :=
  "    private val DEPLOYMENTS: Map<Pair<Long, String>, Dialect> = mapOf(\n" ++
  String.join (deployments.map fun ((chain, a), d) =>
    s!"        ({chain}L to \"{a}\") to Dialect.{d.kotlin},\n") ++ "    )\n"

/-- The whole `V4_PERIPHERIES` map, from its head to its closing `)`, so an entry added after the modelled ones fails the pin. -/
def v4PeripheriesText : String :=
  "    private val V4_PERIPHERIES: Map<Pair<Long, String>, V4SwapSteps.Periphery> = mapOf(\n" ++
  String.join (v4Peripheries.map fun ((chain, a), p) =>
    s!"        ({chain}L to \"{a}\") to V4SwapSteps.Periphery.{p},\n") ++ "    )\n"

def kt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/UniversalRouterSteps.kt"
def effects : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/RouterEffect.kt"
def ledgerKt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepLedger.kt"
def stepKt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/Step.kt"

def describeHead : String := "    fun describe(call: StepCall, selector: String, signature: String): Step? {"
def stepOfHead : String :=
  "    private fun stepOf(dialect: Dialect, type: Int, part: StepValue, input: StepValue, call: StepCall): Step {"

/-- Each file, the declaration each piece must lie in (`none`: the piece's own first line), and the Kotlin rendered from the model
that it must contain. -/
def transcribed : List (String × Option String × String) :=
  [(kt, none, dialectText),
   (kt, none, s!"    private const val ALLOW_REVERT_FLAG = {hex2 allowRevertFlag}"),
   (kt, none, deploymentsText),
   (kt, none, v4PeripheriesText),
   (kt, some describeHead,
     "        val dialect = DEPLOYMENTS[call.chainId to call.contract] ?: return null\n" ++
     "        if (selector != EXECUTE_SELECTOR || signature != EXECUTE_SIGNATURE) return null\n" ++
     "        call.exempt(2, DEADLINE_EXEMPTION)\n        val commands = call.arg(0)\n        val inputs = call.items(1)\n" ++
     "        val count = commands.peekBytes().size\n"),
   -- #2537: the count check, the sent ETH (#2310) and the batch, whose item `index` is the step of command `index` on its input.
   (kt, some describeHead,
     "        if (count != inputs.size) {\n" ++
     "            return Step.Unread(listOf(\"The router call has $count commands and ${inputs.size} inputs, so the router would revert\"))\n" ++
     "        }\n" ++
     "        // After the early return above, where the router reverts: the sent ETH enters the router log, also for a call of no commands,\n" ++
     "        // which the router runs without reverting and so leaves the ETH in the router (#2310).\n" ++
     "        call.keepSent()\n" ++
     "        if (count == 0) {\n" ++
     "            return line {\n" ++
     "                shown(commands, NO_COMMANDS)\n" ++
     "                text(\": the router does nothing\")\n" ++
     "            }\n" ++
     "        }\n" ++
     "        // Each command is a part of its own, which the step of that command shows, so the steps show every byte of `commands`.\n" ++
     "        val parts = commands.eachByte()\n" ++
     "        return Step.Batch.each(inputs) { index, input ->\n" ++
     "            val command = parts[index].peekWord().toInt()\n" ++
     "            val type = commandType(parts[index], dialect.mask)\n" ++
     "            val step = stepOf(dialect, command and dialect.mask, type, input, call)\n" ++
     "            if (command and ALLOW_REVERT_FLAG != 0 && failsWithoutRevert(dialect, command and dialect.mask)) noted(step) else step\n"),
   (stepKt, none, "            fun each(values: List<StepValue>, describe: (Int, StepValue) -> Step): Batch = Batch(values.mapIndexed(describe))\n"),
   (kt, none, mayFailText), (kt, some stepOfHead, knownText),
   (kt, none, s!"    private val MAX_UINT160: BigInteger = BigInteger.ONE.shiftLeft({permit2Bits}).subtract(BigInteger.ONE)"),
   (effects, none, s!"internal val CONTRACT_BALANCE: BigInteger = BigInteger.ONE.shiftLeft({contractBalanceBits})"),
   (kt, none, hopPricesText), (kt, none, v2SwapText), (effects, none, v2SwapClassText), (effects, none, tailText),
   (effects, none, alreadyPaidWording.text), (effects, none, allBalanceWording.text), (effects, none, paidByWording.text),
   (ledgerKt, none, payerRouterText),
   (kt, none, permitBatchText), (kt, none, permit2TransferBatchText)]

/- Fails the check unless each Kotlin piece rendered from the model above occurs exactly once outside comments, inside the
declaration it transcribes (`pinCheck`): a change to any of it must change the model here, and then the theorems must still go
through. -/
#eval show IO Unit from do
  for (file, within, kotlin) in transcribed do
    match pinCheck file within kotlin (← IO.FS.readFile file) with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/UniversalRouterSteps.lean proves."

/-! ## The allow-revert note, in Step.kt, UniversalRouterSteps.kt and CallSteps.kt (#2572) -/

def callStepsKt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/CallSteps.kt"

/-- The head of `Step.Line`, its constructor parameters in order, and `Step.Line.noted`, which `noted` models on a line. -/
def lineNoted : String :=
  "    class Line private constructor(\n" ++
  "        val text: String,\n" ++
  "        val warnings: List<String>,\n" ++
  "        val addresses: List<String>,\n" ++
  "        val unreadCommands: List<String>,\n" ++
  "        /**\n" ++
  "         * The decoded values whose text this line shows, in its text or in one of its warnings. The call's ledger counts a value as read when\n" ++
  "         * a line of its steps holds it.\n" ++
  "         */\n" ++
  "        internal val shown: List<StepValue>,\n" ++
  "    ) : Step {\n" ++
  "        /** This line with [note] after its text, such as the allow-revert note of a router command. It shows the same values. */\n" ++
  "        fun noted(note: String): Line = Line(text + note, warnings, addresses, unreadCommands, shown)\n"

/-- `Step.Batch`, whole: its private constructor, `map` (`batchMap`) and `each`. -/
def batchClass : String :=
  "    class Batch private constructor(val items: List<Step>) : Step {\n" ++
  "        /** This batch with [transform] applied to each item's step, so it still has exactly one step per item. */\n" ++
  "        fun map(transform: (Step) -> Step): Batch = Batch(items.map(transform))\n" ++
  "\n" ++
  "        companion object {\n" ++
  "            fun each(values: List<StepValue>, describe: (Int, StepValue) -> Step): Batch = Batch(values.mapIndexed(describe))\n" ++
  "        }\n" ++
  "    }\n"

/-- `noted`, whole, which `noted` models. -/
def notedFun : String :=
  "    private fun noted(step: Step): Step = when (step) {\n" ++
  "        is Step.Line -> step.noted(ALLOW_REVERT_NOTE)\n" ++
  "        is Step.Unread -> step\n" ++
  "        is Step.Batch -> step.map(::noted)\n" ++
  "    }\n"

/-- `CallSteps.leavesOf`, whole, which `leavesOf` models. -/
def leavesOfFun : String :=
  "        private fun leavesOf(step: Step): List<Step> = if (step is Step.Batch) step.items.flatMap(::leavesOf) else listOf(step)\n"

/- Fails unless each piece that `batchMap`, `noted` and `leavesOf` model occurs once outside comments, as whole lines starting a line
(`pinCheck` with no `within`), so a change to any of them fails this file. -/
#eval show IO Unit from do
  for (file, kotlin) in [(stepKt, lineNoted), (stepKt, batchClass), (kt, notedFun), (callStepsKt, leavesOfFun)] do
    match pinCheck file none kotlin (← IO.FS.readFile file) with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/UniversalRouterSteps.lean proves."
