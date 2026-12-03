/-!
# FS-660 properties 2 and 3: the effect the Universal Router describer chooses for each command

`UniversalRouterSteps` (`chains/evm/signer/src/main/kotlin/app/lensly/core/registry/UniversalRouterSteps.kt`) reads each command
of an `execute(bytes,bytes[],uint256)` call on an approved Universal Router deployment. For each command type it chooses the ABI
layout it decodes the command's input with, and the effect or line it builds: a `RouterEffect`, an approval line or a balance
check, and which decoded value fills each field of it. This file proves that choice equal to the router's own, for every command
type and each approved dialect: V1.2, V2, and 2.1.x for the 2.1.1 and 2.1.2 deployments (#2302):

- `every_command_chooses_the_routers_effect`: for each dialect and each of the 128 command types the widest mask reaches, the
  describer reads the command exactly when the router runs it and Lensly reads it (`spec`), with the ABI types the router decodes,
  the effect or line `spec` names, and each field filled by the value the router uses for it, SWEEP's minimum read as the `uint160`
  the router reads (#2324), and each 2.1.x v2 and v3 swap decoded with its sixth argument, `uint256[] minHopPriceX36`. The v4 swap
  (0x10) is read on V2 and 2.1.x; `V4SwapSteps.lean` proves its outer decode, the pairing of each action with the router's params
  (#2372), and each action's effect on every v4-periphery (#2302).
- `the_v4_peripheries_are_the_routers`: each deployment that runs the v4 swap hands it the v4-periphery its source pins as
  `lib/v4-periphery`, and exactly those deployments have one, so `V4_PERIPHERIES.getValue` finds one wherever `decode` reads 0x10.
- `the_refusals_are_the_routers_reverts`: the commands the describer shows as raw input with the reason the router reverts
  (#2331, #2364, #2367, #2302) are refused at the router's own bounds: a v2 exact input paid by the signer above what Permit2 moves
  (`toUint160`), a PAY_PORTION exactly when the router reverts on its bips, for every bips value on each dialect (above
  `BPS_DENOMINATOR` on all, and 0 on V1.2 only), a v3 swap exactly when the router reverts on it whatever pools exist, whatever
  balance it holds and whatever its input pool asks (`the_v3_swap_is_refused_where_the_router_always_reverts`, #2367: 0, or 2^255 or
  more but for an exact input of CONTRACT_BALANCE; #2469: a path that names the zero address at any token, whose pool cannot exist,
  which covers #2450's exact input of all the ETH the router holds; #2478: a path with a hop from a token to itself, whose pool cannot
  exist either; #2451: an exact output whose maximum input is 0; #2482: an exact input whose minimum output is 2^255 or more, which
  the router never reads from a pool, whatever its last pool pays out), a TRANSFER of 2^255 wei of ETH or more, CONTRACT_BALANCE
  among them, which `pay` sends as it is (`the_native_transfer_is_refused_where_the_router_always_reverts`),
  a PAY_PORTION_FULL_PRECISION above 10^18, and a 2.1.x swap whose minimum prices are not one per hop of its route; any other
  non-empty list of minimum prices is shown as raw input, since Lensly does not show them yet
  (`the_hop_prices_are_refused_where_the_router_reverts`). A swap the router reverts on for two reasons gets the one the router
  checks first: the length of its minimum prices before its amount (#2416). Each guard reads the value that fills the field the router
  checks, by the index of that field in the proved choice.
- `the_v2_line_says_what_the_router_pays` (#2439): for every amount, limit, direction and payer of a v2 swap, the describer refuses it and
  its payment reverts, or its line has words for the amount and the payer, and any payment `V2SwapRouter` makes is the one they say: at
  most the limit for an exact output, nothing for ALREADY_PAID, all the router holds for CONTRACT_BALANCE paid by the router, and exactly
  the amount otherwise, by the user or by the router. `the_v2_swap_is_already_paid_exactly_where_the_router_pays_nothing`: ALREADY_PAID
  is exactly an exact input of 0. `the_v2_swap_is_refused_where_its_payment_always_reverts`: the refusal is exact.
- `the_permit2_batch_says_what_permit2_moves` (#2439): a PERMIT2_TRANSFER_FROM_BATCH of no details says "nothing", and any other has one
  step for each detail.
- `permitBatchSteps_length`, `permitBatchSteps_by_index`, `transferBatchSteps_length` and `transferBatchSteps_by_index` (#2564): a
  PERMIT2_PERMIT_BATCH or PERMIT2_TRANSFER_FROM_BATCH of one detail or more is a batch of one step per detail, in order, and step `i` is
  the step of detail `i`.
- `noted_batch_one_step_per_item`, `batchMap_one_step_per_item`, `noted_keeps_the_kind`, `noted_leaves` and
  `the_allow_revert_batch_has_one_step_per_command` (#2572): the allow-revert note keeps one step per command, and `noted` keeps the
  kind of each step: a line stays a line with the note after its text and the same warnings, address rows, unread commands and shown
  values; an unread step stays the same step; a batch, through `Step.Batch.map(::noted)`, stays a batch with one step per item, step `i`
  the note of step `i`; so the review reads the same leaves, each noted.
- `the_execute_call_is_the_routers` (#2439): the call the describer reads has the signature of the router's `execute`, and its selector is
  the first four bytes of the signature's Keccak-256 hash, computed here (`selectorOf`) and checked by the kernel.
- `the_allow_revert_note_is_the_routers`: the commands whose step says the batch still runs when they fail are exactly those the
  router may answer with success = false for.
- `the_describer_knows_the_listed_deployments` and `the_command_byte_is_read_as_the_router_reads_it`: the dialect of each address
  the describer reads (`specDeployments`; that the shipped registry approves them is checked by `ShippedRegistryDataTest`, not proved
  here), the command mask of each dialect (0x3f on V1.2 and V2, 0x7f on 2.1.x) and the allow-revert flag 0x80. Each step shows
  the command type, masked as the router masks it; the bits above the mask are left unshown with an exemption, since the router reads only the allow-revert flag among them.

`spec` is a model of the router contracts, written from their source at the commits FS-660 pins: Uniswap/universal-router
b122a8d2a5d5cdd616252e62cc5c112cb99b432d (V2, `contracts/base/Dispatcher.sol` `dispatch`, `contracts/libraries/Commands.sol`,
`contracts/UniversalRouter.sol` `successRequired`), 95f11c086593f5c45a6c0bf2fd22ae8e8b6ba764 (V1.2, the same files) and
999d561c3ad58fb5cab91b602911f3c75591a9c7 (2.1.1, the same files with `contracts/modules/Payments.sol`, `contracts/libraries/Constants.sol`
and the minimum-price checks of `contracts/modules/uniswap/v3/V3SwapRouter.sol` and `contracts/modules/uniswap/v2/V2SwapRouter.sol`;
2.1.2, 802fe4c18f47300e0f183e2a42e9146ec2ea9fc3, has the same `contracts/`), and
Uniswap/permit2 `src/interfaces/IAllowanceTransfer.sol` (`PermitDetails`, `PermitSingle`, `PermitBatch`,
`AllowanceTransferDetails`), and for the v3 swap's bounds `contracts/modules/uniswap/v3/V3SwapRouter.sol` at the three commits with
Uniswap/v3-core v1.0.0 `contracts/libraries/SafeCast.sol` and `contracts/UniswapV3Pool.sol`, and for a v2 swap's payment
`contracts/modules/uniswap/v2/V2SwapRouter.sol`, `contracts/modules/uniswap/v2/UniswapV2Library.sol` (`getAmountIn`),
`contracts/modules/Permit2Payments.sol`, `contracts/modules/Payments.sol` (`pay`) and `contracts/libraries/Constants.sol` at the three
commits, with the uint112 reserves of a Uniswap v2 pair and fewer than 2^255 wei of ETH in the router. It is TRUSTED as that model (FS-660 Trusted Base): each entry cites the lines it models. A field of
an effect means what the KDoc of that `RouterEffect` class says, and `spec` names the router's value with that meaning.

`model` is the describer, transcribed. The last command of this file renders the Kotlin of every transcribed piece from `model`
(the command `when`, each helper, each layout, each `RouterEffect` constructor, the whole `UniversalRouterV2Swap` and the `tail` of its
line) and fails unless the Kotlin source contains each
piece exactly once outside comments, inside the declaration it transcribes (`pinCheck`, #2328), so a change on either side fails
the check, and a stray copy in a comment or in another declaration does not satisfy it. Every index into the decoded values in the pinned Kotlin is rendered
from `model`; the text around it is copied.

Trusted base, not proved here: the Kotlin semantics of `when` on an `Int`, of `and`, of a positional constructor call and of
destructuring (`val (a, b) = list` binds `list[0]`, `list[1]`); `mapIndexed`, which `Step.Batch.each` calls (pinned) and which passes
each item with its index, in order; `map` and `flatMap` on a list, and `is` on the sealed `Step`; `StepValue.arguments` and `items`, which give the decoded values
of a layout and of a tuple or array in ABI order (FS-656); `takeUnless` and `signum`; `ByteArray.addressAt(0)`, which reads a v3
path's first 20 bytes as the token `path.decodeFirstToken()` reads, and `addressAt(at + FEE_BYTES)` each next token as the router's
`skipToken` and `decodeFirstPool` read it, each as the same lowercase hex for the same 20 bytes; `zipWithNext` and `any`; the factory's
rule that no Uniswap v3 pool holds the zero address or one token twice (`specFactoryRule`, v3-core e3589b19 `UniswapV3Factory.sol`
:40-42 and `UniswapV3PoolDeployer.sol` :35), and that a call to an address with no code,
the zero address among them, reverts when its return data is decoded (Solidity 0.8.10 and later); and what a line's displays print:
`Display.Amount` the amount of its token, `Display.Choice` its words for the value it names and no other, and `Display.Empty` its words
only for an empty list.

Check, from `islands/`: `lean lean/UniversalRouterSteps.lean`. Core Lean 4 only (`scripts/ci/run-step.sh` pins the release).
-/

set_option warningAsError true

/-! ## ABI layouts and paths into them -/

/-- An ABI type, with the name the contract gives each part of a tuple. -/
inductive Abi where
  | leaf (type : String)
  | tuple (parts : List (String × Abi))
  | array (item : Abi)

/-- The canonical ABI type of a layout (`(address,uint160)[]`). -/
def Abi.type : Abi → String
  | .leaf t => t
  | .tuple ps => "(" ++ joinTypes ps ++ ")"
  | .array a => a.type ++ "[]"
where
  joinTypes : List (String × Abi) → String
    | [] => ""
    | [(_, a)] => a.type
    | (_, a) :: rest => a.type ++ "," ++ joinTypes rest

/-- One step into a decoded value: part `n` of a tuple or of the argument list, or each item of an array. -/
inductive Seg where
  | at (n : Nat)
  | each
deriving DecidableEq

/-- The contract's name of the value at `path` inside a value of type `a`, as a suffix (`.spender`, `[].token`). -/
def Abi.nameAt : Abi → List Seg → Option String
  | _, [] => some ""
  | .tuple ps, .at n :: rest => match ps[n]? with
    | some (name, a) => (a.nameAt rest).map (fun s => "." ++ name ++ s)
    | none => none
  | .array a, .each :: rest => (a.nameAt rest).map (fun s => "[]" ++ s)
  | _, _ => none

/-- The contract's name of the value at `path` in an argument list (`permitBatch.details[].token`). -/
def nameIn (params : List (String × Abi)) : List Seg → Option String
  | .at n :: rest => match params[n]? with
    | some (name, a) => (a.nameAt rest).map (fun s => name ++ s)
    | none => none
  | _ => none

def address : Abi := .leaf "address"
def uint256 : Abi := .leaf "uint256"
def uint160 : Abi := .leaf "uint160"
def uint48 : Abi := .leaf "uint48"
def boolean : Abi := .leaf "bool"
def bytes : Abi := .leaf "bytes"

/-! ## Selectors: Keccak-256 of the signature

A function's selector is the first four bytes of the Keccak-256 hash of its signature (the Solidity ABI specification). Keccak-f[1600]
over 64-bit lanes held as `Nat`, for a message of one block (at most 134 bytes, which the signature here is). -/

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

/-! ## What a choice is -/

/-- Where a field's value comes from: the command's type (its byte with the flags masked off, `commandType`), the command's whole
input, a fixed flag, or a decoded value at a path. -/
inductive Src where
  | command
  | input
  | flag (b : Bool)
  | value (path : List Seg)

/-- The choice made for one command: the ABI type of each argument the input is decoded with, the effect or line built, and each
of its fields with the name of the value that fills it. -/
structure Choice where
  layout : List String
  kind : String
  uses : List (String × String)
deriving DecidableEq

/-- The router's side: the layout it decodes, with its names, the effect, and the router's name for each field's value. -/
structure Spec where
  params : List (String × Abi)
  kind : String
  uses : List (String × String)

def Spec.choice (s : Spec) : Choice := ⟨s.params.map (·.2.type), s.kind, s.uses⟩

/-- The describer's side: the layout it decodes (its labels and types), the effect, and where each field's value comes from. -/
structure Model where
  layout : List (String × String)
  kind : String
  uses : List (String × Src)

/-- The name of a source, read through the router's names for the layout. -/
def Src.name (params : List (String × Abi)) : Src → String
  | .command => "command type"
  | .input => "input"
  | .flag b => if b then "true" else "false"
  | .value p => (nameIn params p).getD "?"

def Model.choice (m : Model) (params : List (String × Abi)) : Choice :=
  ⟨m.layout.map (·.2), m.kind, m.uses.map fun (r, s) => (r, s.name params)⟩

/-- The two sides agree: both read the command, with the same choice, or neither does. -/
def agree : Option Model → Option Spec → Bool
  | none, none => true
  | some m, some s => m.choice s.params == s.choice
  | _, _ => false

/-! ## The router: Dispatcher.sol `dispatch` -/

inductive Dialect where
  | v1_2
  | v2
  /-- 2.1.1 and 2.1.2, whose `contracts/` are the same (2.1.2 changes only `lib/v4-periphery`, which the v4 swap uses). -/
  | v2_1
deriving DecidableEq, Repr

/-- `IAllowanceTransfer.PermitDetails`: (token, amount, expiration, nonce). -/
def permitDetails : Abi := .tuple [("token", address), ("amount", uint160), ("expiration", uint48), ("nonce", uint48)]

/-- The fields of an approval line, filled from a permit whose details are at `details` and whose spender is `spender`. -/
def approvalUses (details spender : String) : List (String × String) :=
  [("command", "command type"), ("spender", spender), ("token", details ++ ".token"), ("amount", details ++ ".amount"),
   ("expiration", details ++ ".expiration")]

/-- The sixth argument of each v2 and v3 swap on 2.1.x (Dispatcher.sol at 999d561c :81, :98, :192, :209:
`inputs.toUint256Array(5)`), and the use Lensly makes of it: a non-empty list is refused (`specHopOutcome`), and an empty one sets
no price and holds no value. V1.2 and V2 read five arguments. -/
def specHopPrices : Dialect → List (String × Abi)
  | .v2_1 => [("minHopPriceX36", .array uint256)]
  | _ => []

def specHopUses : Dialect → List (String × String)
  | .v2_1 => [("hop prices refused unless empty", "minHopPriceX36")]
  | _ => []

/-- The router, command by command. Each layout is the one the cited lines decode (`calldataload` of word i is argument i; `toBytes(i)`,
`toAddressArray(i)` and `toUint256Array(i)` read the dynamic argument i; `toLengthOffset(0)` the array at argument 0), and each field
is filled by the value the cited call passes in that role. V2 lines are Dispatcher.sol at b122a8d2; V1.2 lines at 95f11c08; 2.1.x
lines at 999d561c (2.1.1; 2.1.2, 802fe4c1, has the same `contracts/`). -/
def spec (d : Dialect) : Nat → Option Spec
  -- V3_SWAP_EXACT_IN, V2 :59-73, V1.2 :44-59, 2.1.x :67-83: v3SwapExactInput(map(recipient), amountIn, amountOutMin, path, payer),
  -- and on 2.1.x minHopPriceX36.
  | 0x00 => some ⟨[("recipient", address), ("amountIn", uint256), ("amountOutMin", uint256), ("path", bytes), ("payerIsUser", boolean)] ++
        specHopPrices d,
      "UniversalRouterV3Swap", [("command", "command type"), ("path", "path"), ("recipient", "recipient"), ("amount", "amountIn"),
        ("limit", "amountOutMin"), ("exactIn", "true"), ("payerIsUser", "payerIsUser")] ++ specHopUses d⟩
  -- V3_SWAP_EXACT_OUT, V2 :74-88, V1.2 :60-75, 2.1.x :84-100: v3SwapExactOutput(map(recipient), amountOut, amountInMax, path, payer),
  -- and on 2.1.x minHopPriceX36.
  | 0x01 => some ⟨[("recipient", address), ("amountOut", uint256), ("amountInMax", uint256), ("path", bytes), ("payerIsUser", boolean)] ++
        specHopPrices d,
      "UniversalRouterV3Swap", [("command", "command type"), ("path", "path"), ("recipient", "recipient"), ("amount", "amountOut"),
        ("limit", "amountInMax"), ("exactIn", "false"), ("payerIsUser", "payerIsUser")] ++ specHopUses d⟩
  -- PERMIT2_TRANSFER_FROM, V2 :89-98, V1.2 :76-86, 2.1.x :101-111: permit2TransferFrom(token, msgSender(), map(recipient), amount), amount uint160.
  | 0x02 => some ⟨[("token", address), ("recipient", address), ("amount", uint160)], "UniversalRouterPermit2Transfer",
      [("command", "command type"), ("token", "token"), ("recipient", "recipient"), ("amount", "amount")]⟩
  -- PERMIT2_PERMIT_BATCH, V2 :99-115, V1.2 :87-91, 2.1.x :112-128: permit(msgSender(), permitBatch, data). One approval line per detail; the
  -- details' nonces, the signature deadline and the signature are checked by Permit2; a batch of no details approves nothing.
  | 0x03 => some ⟨[("permitBatch", .tuple [("details", .array permitDetails), ("spender", address), ("sigDeadline", uint256)]),
        ("data", bytes)],
      "permitLine", approvalUses "permitBatch.details[]" "permitBatch.spender" ++
        [("nonce exempt", "permitBatch.details[].nonce"), ("signature deadline exempt", "permitBatch.sigDeadline"),
         ("signature exempt", "data"), ("no details default", "permitBatch")]⟩
  -- SWEEP, V2 :116-126, V1.2 :92-102, 2.1.x :129-139: Payments.sweep(token, map(recipient), amountMin), amountMin declared uint160.
  | 0x04 => some ⟨[("token", address), ("recipient", address), ("amountMin", uint160)], "UniversalRouterSweep",
      [("command", "command type"), ("token", "token"), ("recipient", "recipient"), ("minimum", "amountMin")]⟩
  -- TRANSFER, V2 :127-137, V1.2 :103-113, 2.1.x :140-150: Payments.pay(token, map(recipient), value).
  | 0x05 => some ⟨[("token", address), ("recipient", address), ("value", uint256)], "UniversalRouterTransfer",
      [("command", "command type"), ("token", "token"), ("recipient", "recipient"), ("value", "value")]⟩
  -- PAY_PORTION, V2 :138-148, V1.2 :114-124, 2.1.x :151-161: Payments.payPortion(token, map(recipient), bips).
  | 0x06 => some ⟨[("token", address), ("recipient", address), ("bips", uint256)], "UniversalRouterPayPortion",
      [("command", "command type"), ("token", "token"), ("recipient", "recipient"), ("bips", "bips")]⟩
  -- PAY_PORTION_FULL_PRECISION, 2.1.x only, :162-172: Payments.payPortionFullPrecision(token, map(recipient), portion). V1.2 and V2
  -- revert on 0x07 (a placeholder).
  | 0x07 => if d = .v2_1 then
      some ⟨[("token", address), ("recipient", address), ("portion", uint256)], "UniversalRouterPayPortionFullPrecision",
        [("command", "command type"), ("token", "token"), ("recipient", "recipient"), ("portion", "portion")]⟩
    else none
  -- V2_SWAP_EXACT_IN, V2 :156-171, V1.2 :131-146, 2.1.x :178-194: v2SwapExactInput(map(recipient), amountIn, amountOutMin, path,
  -- payer), and on 2.1.x minHopPriceX36; the path is an address[], each item a token in trade order.
  | 0x08 => some ⟨[("recipient", address), ("amountIn", uint256), ("amountOutMin", uint256), ("path", .array address),
        ("payerIsUser", boolean)] ++ specHopPrices d,
      "UniversalRouterV2Swap", [("command", "command type"), ("path", "path[]"), ("recipient", "recipient"), ("amount", "amountIn"),
        ("limit", "amountOutMin"), ("exactIn", "true"), ("payerIsUser", "payerIsUser")] ++ specHopUses d⟩
  -- V2_SWAP_EXACT_OUT, V2 :172-186, V1.2 :147-162, 2.1.x :195-211: v2SwapExactOutput(map(recipient), amountOut, amountInMax, path,
  -- payer), and on 2.1.x minHopPriceX36.
  | 0x09 => some ⟨[("recipient", address), ("amountOut", uint256), ("amountInMax", uint256), ("path", .array address),
        ("payerIsUser", boolean)] ++ specHopPrices d,
      "UniversalRouterV2Swap", [("command", "command type"), ("path", "path[]"), ("recipient", "recipient"), ("amount", "amountOut"),
        ("limit", "amountInMax"), ("exactIn", "false"), ("payerIsUser", "payerIsUser")] ++ specHopUses d⟩
  -- PERMIT2_PERMIT, V2 :187-202, V1.2 :163-170, 2.1.x :212-227: permit(msgSender(), permitSingle, data), PermitSingle the first six words.
  | 0x0a => some ⟨[("permitSingle", .tuple [("details", permitDetails), ("spender", address), ("sigDeadline", uint256)]),
        ("data", bytes)],
      "permitLine", approvalUses "permitSingle.details" "permitSingle.spender" ++
        [("nonce exempt", "permitSingle.details.nonce"), ("signature deadline exempt", "permitSingle.sigDeadline"),
         ("signature exempt", "data")]⟩
  -- WRAP_ETH, V2 :203-211, V1.2 :171-179, 2.1.x :228-236: Payments.wrapETH(map(recipient), amount).
  | 0x0b => some ⟨[("recipient", address), ("amount", uint256)], "UniversalRouterWrapEth",
      [("command", "command type"), ("recipient", "recipient"), ("amount", "amount")]⟩
  -- UNWRAP_WETH, V2 :212-220, V1.2 :180-188, 2.1.x :237-245: Payments.unwrapWETH9(map(recipient), amountMin).
  | 0x0c => some ⟨[("recipient", address), ("amountMin", uint256)], "UniversalRouterUnwrapWeth",
      [("command", "command type"), ("recipient", "recipient"), ("minimum", "amountMin")]⟩
  -- PERMIT2_TRANSFER_FROM_BATCH, V2 :221-228, V1.2 :189-192, 2.1.x :246-253: permit2TransferFrom(batchDetails, msgSender()); Permit2 moves each
  -- detail's amount of its token from `from` to `to`, so an input of no details, which holds no value of its own, moves nothing
  -- (`specPermit2BatchMoves`).
  | 0x0d => some ⟨[("batchDetails", .array (.tuple [("from", address), ("to", address), ("amount", uint160), ("token", address)]))],
      "UniversalRouterPermit2TransferBatchItem", [("command", "command type"), ("from", "batchDetails[].from"),
        ("to", "batchDetails[].to"), ("amount", "batchDetails[].amount"), ("token", "batchDetails[].token"), ("no details", "input")]⟩
  -- BALANCE_CHECK_ERC20, V2 :229-240, V1.2 :193-204, 2.1.x :254-265: success = ERC20(token).balanceOf(owner) >= minBalance.
  | 0x0e => some ⟨[("owner", address), ("token", address), ("minBalance", uint256)], "balanceCheck",
      [("command", "command type"), ("owner", "owner"), ("token", "token"), ("minimum", "minBalance")]⟩
  -- V4_SWAP, V2 :247-249 and 2.1.x :273-275 (Commands.sol 2.1.1 :35, 0x10): _executeActions(inputs), whose outer decode and pairing
  -- `V4SwapSteps.lean` proves (#2372), each with its own v4-periphery (`specV4Peripheries`, #2302). V1.2 runs SEAPORT_V1_5 at 0x10
  -- (Commands.sol :42), which Lensly does not read.
  | 0x10 => if d ≠ .v1_2 then some ⟨[], "v4Swap", [("command", "command type")]⟩ else none
  -- Every other type: a placeholder that reverts (0x0f, and 0x07 on V1.2 and V2), or a command Lensly does not read (on 2.1.x up to
  -- 0x7f, which the seven-bit mask reaches: 0x21 EXECUTE_SUB_PLAN, 0x40 ACROSS_V4_DEPOSIT_V3 and the position-manager commands).
  | _ => none

/-- The bounds the router reverts above: Permit2Payments.sol `payOrPermit2Transfer` (V2 :42-45, V1.2 :42-45) passes a signer's
payment to Permit2 through `toUint160` (Uniswap/permit2 `src/libraries/SafeCast160.sol`), which reverts above 2^160 - 1; PAY_PORTION
reverts above 10,000 bips (V2 Payments.sol :41-51 through v4-periphery `src/libraries/BipsLibrary.sol` `calculatePortion`, V1.2
Payments.sol :59-60 `FEE_BIPS_BASE`). -/
def specPermit2Bits : Nat := 160
def specBps : Nat := 10000

/-- Whether PAY_PORTION of `bips` reverts. V1.2 Payments.sol :60: `if (bips == 0 || bips > FEE_BIPS_BASE) revert InvalidBips()`. V2
Payments.sol :41-51 calls v4-periphery `BipsLibrary.calculatePortion`, which reverts only when `bips > BPS_DENOMINATOR` and pays
`balance * 0 / BPS_DENOMINATOR = 0` for 0 bips. -/
def specPortionReverts : Dialect → Nat → Bool
  | .v1_2, bips => bips == 0 || bips > specBps
  | .v2, bips => bips > specBps
  -- 2.1.x Payments.sol :42-52 calls BipsLibrary.calculatePortion of its own lib/v4-periphery (3231810e on 2.1.1, 545a5d2a on 2.1.2),
  -- whose `src/libraries/BipsLibrary.sol` is the same as at 4d85e047.
  | .v2_1, bips => bips > specBps

/-- PAY_PORTION_FULL_PRECISION (2.1.x Payments.sol :58-69): `if (portion > 1e18) revert InvalidPortion()`, and it pays
`balance * portion / 1e18`, so 1e18 is the whole balance and 0 pays nothing without reverting. -/
def specPortionWhole : Nat := 10 ^ 18

/-- The 2.1.x per-hop minimum prices. V3SwapRouter.sol :109-112 (exact input) and :179-182 (exact output) revert with
`V3HopPriceAndPathLengthMismatch` when `minHopPriceX36.length != 0 && path.length != minHopPriceX36.length * NEXT_V3_POOL_OFFSET +
ADDR_SIZE` (Constants.sol :14 and :20: 23 and 20); V2SwapRouter.sol :76-78 and :113-115 revert with `V2InvalidHopPriceLength` when
`minHopPriceX36.length != 0 && minHopPriceX36.length != path.length - 1`. -/
def specV3HopReverts (pathBytes prices : Nat) : Bool := prices != 0 && pathBytes != prices * 23 + 20
def specV2HopReverts (pathTokens prices : Nat) : Bool := prices != 0 && prices != pathTokens - 1

/-- What Lensly does with a swap, by its minimum prices per hop and by whether the router reverts on its amount (`refused`): refuse it
with the router's reason for the list when the router reverts on the list, which it checks first (V3SwapRouter.sol :109-112 and
:179-182 come before the swap casts or pays its amount, V2SwapRouter.sol :76-78 and :113-115 before it pays, :85 and :121); else
refuse it with the reason for the amount when the router reverts on that; else leave it unread when it sets prices, since Lensly does
not show them yet; and else read it (V1.2 and V2 have no such argument, and an empty list sets none). -/
inductive HopOutcome where
  | read
  | reverts
  | refused
  | unread
deriving DecidableEq, Repr

def specHopOutcome (d : Dialect) (reverts : Nat → Bool) (refused : Bool) (prices : Nat) : HopOutcome :=
  if d = .v2_1 ∧ prices ≠ 0 ∧ reverts prices = true then .reverts
  else if refused then .refused
  else if d = .v2_1 ∧ prices ≠ 0 then .unread
  else .read

/-- CONTRACT_BALANCE, 0x8000…0000 = 2^255 (V2 and 2.1.x: v4-periphery `src/libraries/ActionConstants.sol` :13, at 4d85e047, 3231810e
and 545a5d2a; V1.2: `contracts/libraries/Constants.sol` :11). -/
def specContractBalance : Nat := 0x8000000000000000000000000000000000000000000000000000000000000000

/-- `ERC20(tokenIn).balanceOf(address(this))` when the router holds `balance` of `tokenIn`, or `none` when the call reverts: for the
zero address (`native`, ETH), which holds no code, the call returns no data, and decoding its `uint256` reverts (Solidity 0.8.10 and
later; the three sources compile with ^0.8.17 and ^0.8.24) (#2450). -/
def specBalanceOf (native : Bool) (balance : Nat) : Option Nat :=
  if native then none else some balance

/-- The amount a v3 swap passes on (V3SwapRouter.sol, the same on each dialect), or `none` when finding it reverts: an exact input of
CONTRACT_BALANCE swaps the router's `balanceOf` its input token, the first token of the path (`path.decodeFirstToken()`,
`v3SwapExactInput`, V2 :78-82, V1.2 :83-87, 2.1.x :114-117), and any other amount is swapped as it is. -/
def specSwapped (exactIn native : Bool) (amount balance : Nat) : Option Nat :=
  if exactIn && amount == specContractBalance then specBalanceOf native balance else some amount

/-- Whether `uniswapV3SwapCallback` reverts when the input pool asks the router to pay `ask`: it reverts when the pool asks for nothing
(V2 :36, V1.2 :41, 2.1.x :40, `amount0Delta <= 0 && amount1Delta <= 0`), and, on an exact output, when the pool asks more than the
maximum input `limit` (V2 :58 `amountToPay > MaxInputAmount.get()` with :125 `MaxInputAmount.set(amountInMaximum)`; V1.2 :63
`maxAmountInCached` with :130; 2.1.x :78 with :187), which the input pool's callback checks on a path of any length (#2451). -/
def specCallbackReverts (exactIn : Bool) (limit ask : Nat) : Bool :=
  ask == 0 || (!exactIn && decide (ask > limit))

/-- The pools that hold code, in one state of the chain: `pools a b fee` when the Uniswap v3 pool of tokens `a` and `b` and fee `fee`,
at the address the router computes for them (`computePoolAddress`: the CREATE2 address of the factory, the sorted tokens and the fee,
V2 :155-171, V1.2 :160-176, 2.1.x :230-246), holds code. Only the factory deploys there (`UniswapV3PoolDeployer.sol` :35, salt
`keccak256(abi.encode(token0, token1, fee))`), and `createPool` requires two different tokens and, once it sorts them, the lower,
`token0`, not to be the zero address (Uniswap/v3-core v1.0.0 e3589b19 `contracts/UniswapV3Factory.sol` :40-42), so in every state no
pool holds the zero address (#2469) or one token twice (#2478): `computePoolAddress` does not check the tokens differ, so for a token
and itself it computes an address where no pool is. Its other rule (an enabled fee) is not modelled. -/
def specFactoryRule (pools : Nat → Nat → Nat → Bool) : Prop := ∀ a b fee, pools a b fee = true → min a b ≠ 0 ∧ a ≠ b

/-- Whether the router's calls to the pools of a path revert, the path being its first token `tokenIn` and then each pool's fee and next
token (`hops`): the router calls `swap` on the pool of each hop in turn (`_swap`, V2 :146, V1.2 :151, 2.1.x :220-221; an exact input
in its loop, V2 :85, V1.2 :90, 2.1.x :124, an exact output from `v3SwapExactOutput`, V2 :127, V1.2 :132, 2.1.x :196, and then from the
callback for each next pool, V2 :53-56, V1.2 :58-61, 2.1.x :58-68), unless an earlier call reverts, and a call to a pool that holds no code reverts: the
sources compile with ^0.8.17 and ^0.8.24, where a call that expects return data skips the code check and decoding the empty return
data of `swap`'s two `int256`s reverts (Solidity 0.8.10 and later). -/
def specPoolCallsRevert (pools : Nat → Nat → Nat → Bool) (tokenIn : Nat) : List (Nat × Nat) → Bool
  | [] => false
  | (fee, tokenOut) :: rest => !pools tokenIn tokenOut fee || specPoolCallsRevert pools tokenOut rest

/-- The first output the router never receives from a Uniswap v3 pool, 2^255. The router reads a pool's output as
`uint256(-(zeroForOne ? amount1Delta : amount0Delta))` of the `int256` deltas `swap` returns (`v3SwapExactInput`, V2 :97, V1.2 :102,
2.1.x :138), and its minus is checked (the sources compile with ^0.8.17 and ^0.8.24), so it reverts on `type(int256).min` and every
output it reads is at most 2^255 - 1. -/
def specPoolPayLimit : Nat := 2 ^ 255

/-- Whether the router's minimum check reverts when the last pool of an exact input pays out `out` and the minimum output is `limit`:
`if (amountOut < amountOutMinimum) revert V3TooLittleReceived()` (V2 :109, V1.2 :114, 2.1.x :159). An exact output has no such check. -/
def specTooLittleReceived (exactIn : Bool) (limit out : Nat) : Bool := exactIn && decide (out < limit)

/-- Whether a v3 swap of `amount` with limit `limit` along the path `tokenIn`, `hops` reverts when the pools that hold code are
`pools`, the router holds `balance` of the path's first token, the input pool asks it to pay `ask`, and the last pool pays out
`out`: finding the amount reverts
(`specSwapped`; the first token is ETH when it is the zero address), or the
router casts the swapped amount with v3-core `SafeCast.toInt256` (exact input `amountIn.toInt256()`, V2 :90, V1.2 :95, 2.1.x :129;
exact output `-amountOut.toInt256()`, V2 :127, V1.2 :132, 2.1.x :196), which reverts unless `y < 2**255` (Uniswap/v3-core v1.0.0
`contracts/libraries/SafeCast.sol` :24-27), or the pool reverts on an amount of 0 (`UniswapV3Pool.sol` :603, `require(amountSpecified
!= 0, 'AS')`; the minus of an exact output keeps 0 at 0), or a call to a pool reverts (`specPoolCallsRevert`), or the callback reverts
(`specCallbackReverts`); the pool calls it on every swap (`UniswapV3Pool.sol` :776 and :782), or an exact input receives less than
its minimum (`specTooLittleReceived`, #2482). -/
def specV3SwapReverts (exactIn : Bool) (pools : Nat → Nat → Nat → Bool) (tokenIn : Nat) (hops : List (Nat × Nat))
    (amount limit balance ask out : Nat) : Bool :=
  match specSwapped exactIn (tokenIn == 0) amount balance with
  | none => true
  | some swapped =>
    !decide (swapped < 2 ^ 255) || swapped == 0 || specPoolCallsRevert pools tokenIn hops || specCallbackReverts exactIn limit ask ||
      specTooLittleReceived exactIn limit out

/-! ### What a v2 swap pays (#2439)

V2SwapRouter.sol, with the payment of Permit2Payments.sol and Payments.sol, which are the same on the three sources. Line numbers are
V2's (b122a8d2), then V1.2's (95f11c08) and 2.1.x's (999d561c) where they differ. -/

/-- The payment a v2 swap makes to its first pair: none, or `amount` of its first token by the user or by the router. -/
inductive V2Payment where
  | nothing
  | pays (byUser : Bool) (amount : Nat)
deriving DecidableEq

/-- `pay(token, recipient, value)` (Payments.sol :25-35, V1.2 :28-38, 2.1.x :26-36), when the router holds `held` of the token: ETH
(`native`, the zero address) is sent as the value it is, which reverts (`none`) when the router holds less, and of any other token
CONTRACT_BALANCE pays `held` and any other value itself. -/
def specPay (native : Bool) (value held : Nat) : Option V2Payment :=
  if native then (if held < value then none else some (.pays false value))
  else some (.pays false (if value = specContractBalance then held else value))

/-- `payOrPermit2Transfer(token, payer, recipient, amount)` (Permit2Payments.sol :42-45): the router pays by `pay`, and the user through
Permit2 the amount that `toUint160` casts, which reverts above 2^160 - 1. The dispatcher sets the payer by `payerIsUser` (Dispatcher.sol
:170, :186, V1.2 :145, :161, 2.1.x :193, :210). -/
def specPayOrPermit2 (payerIsUser native : Bool) (amount held : Nat) : Option V2Payment :=
  if payerIsUser then (if amount < 2 ^ specPermit2Bits then some (.pays true amount) else none)
  else specPay native amount held

/-- `Constants.ALREADY_PAID` (Constants.sol, V1.2 :14, V2 and 2.1.x :8). -/
def specAlreadyPaid : Nat := 0

/-- `getAmountIn(amountOut, reserveIn, reserveOut)` (UniswapV2Library.sol :107-116), in checked arithmetic: an empty reserve reverts, and
so does an amount of the whole output reserve or more. -/
def specAmountIn (amountOut reserveIn reserveOut : Nat) : Option Nat :=
  if reserveIn = 0 ∨ reserveOut = 0 then none
  else if reserveOut ≤ amountOut then none
  else some (reserveIn * amountOut * 1000 / ((reserveOut - amountOut) * 997) + 1)

/-- What a v2 swap pays its first pair, whose reserves are `reserveIn` and `reserveOut`, or `none` when the payment reverts. An exact
input pays `amount`, unless it is ALREADY_PAID, which pays nothing (`v2SwapExactInput` :61-65, V1.2 :62-66, 2.1.x :82-86). An exact output
pays what `getAmountIn` asks of the first pair for the `out` that the rest of the path takes of it (the amount itself on a path of one
pair), and reverts when that is above `limit` (`v2SwapExactOutput` :89-93, V1.2 :90-94, 2.1.x :117-121). -/
def specV2Pays (exactIn payerIsUser native : Bool) (amount limit held out reserveIn reserveOut : Nat) : Option V2Payment :=
  if exactIn then (if amount ≠ specAlreadyPaid then specPayOrPermit2 payerIsUser native amount held else some .nothing)
  else match specAmountIn out reserveIn reserveOut with
    | some amountIn => if limit < amountIn then none else specPayOrPermit2 payerIsUser native amountIn held
    | none => none

/-- What PERMIT2_TRANSFER_FROM_BATCH moves: each detail, in order (Permit2Payments.sol :27-35 hands them to Permit2, whose
`transferFrom(AllowanceTransferDetails[])` in `src/AllowanceTransfer.sol` transfers each), so none for an empty list. -/
def specPermit2BatchMoves {Detail : Type} (details : List Detail) : List Detail := details

/-- `execute` (UniversalRouter.sol :35, V1.2 :20, 2.1.x :40): `execute(bytes calldata commands, bytes[] calldata inputs, uint256
deadline)`. -/
def specExecuteSignature : String := "execute(bytes,bytes[],uint256)"

/-- `successRequired` (UniversalRouter.sol :64-66, 2.1.x :95-97) reverts on success = false unless the allow-revert flag is set. Of
the commands Lensly reads, `dispatch` answers success = false only for BALANCE_CHECK_ERC20 (V2 :238, V1.2 :202, 2.1.x :264), and in
V2 and 2.1.x for the two permits, which it makes as a low-level `.call` (V2 :104, :195; 2.1.x :120, :219); V1.2 calls Permit2
directly (:91, :170), which reverts. PAY_PORTION_FULL_PRECISION reverts on failure. -/
def specMayFail (d : Dialect) (t : Nat) : Bool :=
  t == 0x0e || (d != .v1_2 && (t == 0x03 || t == 0x0a))

/-- Commands.sol :8-9: FLAG_ALLOW_REVERT and COMMAND_TYPE_MASK, 0x3f on V1.2 and V2 and 0x7f on 2.1.x. `execute` (UniversalRouter.sol)
reads the command type as `command & COMMAND_TYPE_MASK` (Dispatcher.sol `dispatch`, 2.1.x :57), and of the bits above it only
FLAG_ALLOW_REVERT (`successRequired`). -/
def specFlag : Nat := 0x80
def specMask : Dialect → Nat
  | .v2_1 => 0x7f
  | _ => 0x3f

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

/-! ## The describer: UniversalRouterSteps.kt -/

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
  /-- `detail[i]`: part `i` of each item of `values[0]`. -/
  | detail (i : Nat)

def Arg.kotlin : Arg → String
  | .part => "part"
  | .exactIn => "exactIn"
  | .values i => s!"values[{i}]"
  | .items _ => "path"
  | .detail i => s!"detail[{i}]"

def Arg.src (exactIn : Bool) : Arg → Src
  | .part => .command
  | .exactIn => .flag exactIn
  | .values i => .value [.at i]
  | .items i => .value [.at i, .each]
  | .detail i => .value [.at 0, .each, .at i]

/-- A `RouterEffect` class: its name, its fields in constructor order with their Kotlin types, and whether its constructor is
written one field to a line. -/
structure Effect where
  name : String
  fields : List (String × String)
  multiline : Bool

def sv : String := "StepValue"

def v3SwapEffect : Effect := ⟨"UniversalRouterV3Swap",
  [("command", sv), ("path", sv), ("recipient", sv), ("amount", sv), ("limit", sv), ("exactIn", "Boolean"), ("payerIsUser", sv)], true⟩
def v2SwapEffect : Effect := ⟨"UniversalRouterV2Swap",
  [("command", sv), ("path", "List<StepValue>"), ("recipient", sv), ("amount", sv), ("limit", sv), ("exactIn", "Boolean"),
   ("payerIsUser", sv)], true⟩
def permit2TransferEffect : Effect :=
  ⟨"UniversalRouterPermit2Transfer", [("command", sv), ("token", sv), ("recipient", sv), ("amount", sv)], false⟩
def batchItemEffect : Effect :=
  ⟨"UniversalRouterPermit2TransferBatchItem", [("command", sv), ("from", sv), ("to", sv), ("amount", sv), ("token", sv)], true⟩
def sweepEffect : Effect := ⟨"UniversalRouterSweep", [("command", sv), ("token", sv), ("recipient", sv), ("minimum", sv)], false⟩
def transferEffect : Effect := ⟨"UniversalRouterTransfer", [("command", sv), ("token", sv), ("recipient", sv), ("value", sv)], false⟩
def payPortionEffect : Effect := ⟨"UniversalRouterPayPortion", [("command", sv), ("token", sv), ("recipient", sv), ("bips", sv)], false⟩
def payPortionFullEffect : Effect :=
  ⟨"UniversalRouterPayPortionFullPrecision", [("command", sv), ("token", sv), ("recipient", sv), ("portion", sv)], false⟩
def wrapEthEffect : Effect := ⟨"UniversalRouterWrapEth", [("command", sv), ("recipient", sv), ("amount", sv)], false⟩
def unwrapWethEffect : Effect := ⟨"UniversalRouterUnwrapWeth", [("command", sv), ("recipient", sv), ("minimum", sv)], false⟩

/-- `call.apply(RouterEffect.<effect>(<args>))`: the effect's fields, each filled by the argument at its position. -/
def ctorUses (e : Effect) (args : List Arg) (exactIn : Bool) : List (String × Src) :=
  (e.fields.zip args).map fun ((f, _), a) => (f, a.src exactIn)

def ctorText (e : Effect) (args : List Arg) : String :=
  s!"call.apply(RouterEffect.{e.name}(" ++ ", ".intercalate (args.map Arg.kotlin) ++ "))"

/-- The layouts, as `params(...)` writes them: each label and type. -/
def v3ExactIn : List (String × String) :=
  [("recipient", "address"), ("amountIn", "uint256"), ("amountOutMin", "uint256"), ("path", "bytes"), ("payerIsUser", "bool")]
def v3ExactOut : List (String × String) :=
  [("recipient", "address"), ("amountOut", "uint256"), ("amountInMax", "uint256"), ("path", "bytes"), ("payerIsUser", "bool")]
def v2ExactIn : List (String × String) :=
  [("recipient", "address"), ("amountIn", "uint256"), ("amountOutMin", "uint256"), ("path", "address[]"), ("payerIsUser", "bool")]
def v2ExactOut : List (String × String) :=
  [("recipient", "address"), ("amountOut", "uint256"), ("amountInMax", "uint256"), ("path", "address[]"), ("payerIsUser", "bool")]
def permit2TransferLayout : List (String × String) := [("token", "address"), ("recipient", "address"), ("amount", "uint160")]
def permit2BatchLayout : List (String × String) :=
  [("permitBatch", "((address,uint160,uint48,uint48)[],address,uint256)"), ("signature", "bytes")]
def permit2SingleLayout : List (String × String) :=
  [("permitSingle", "((address,uint160,uint48,uint48),address,uint256)"), ("signature", "bytes")]
def permit2TransferBatchLayout : List (String × String) := [("batchDetails", "(address,address,uint160,address)[]")]
def tokenRecipientAmount : List (String × String) := [("token", "address"), ("recipient", "address"), ("amount", "uint256")]
def tokenRecipientMinimum : List (String × String) := [("token", "address"), ("recipient", "address"), ("amountMin", "uint160")]
def recipientAmount : List (String × String) := [("recipient", "address"), ("amount", "uint256")]
def balanceCheckLayout : List (String × String) := [("owner", "address"), ("token", "address"), ("minBalance", "uint256")]
def minHopPrices : List (String × String) := [("minHopPriceX36", "uint256[]")]

/-- The deployment whose swaps read `MIN_HOP_PRICES` as a sixth argument (`swapLayout`, `hopPrices`: `Dialect.V2_1`). -/
def hopPricesDialect : Dialect := .v2_1

/-- `swapLayout(dialect, layout)`: the layout, with `MIN_HOP_PRICES` after it on `hopPricesDialect`. -/
def swapLayout (d : Dialect) (l : List (String × String)) : List (String × String) :=
  if d = hopPricesDialect then l ++ minHopPrices else l

/-- The index into the decoded values that `hopPrices` reads the prices from (`values[5]`). -/
def hopPricesIndex : Nat := 5

def hopUses (d : Dialect) : List (String × Src) :=
  if d = hopPricesDialect then [("hop prices refused unless empty", .value [.at hopPricesIndex])] else []

/-- The constructor arguments of each helper that builds a `RouterEffect`. -/
def v3SwapArgs : List Arg := [.part, .values 3, .values 0, .values 1, .values 2, .exactIn, .values 4]
def v2SwapArgs : List Arg := [.part, .items 3, .values 0, .values 1, .values 2, .exactIn, .values 4]
def permit2TransferArgs : List Arg := [.part, .values 0, .values 1, .values 2]
def sweepArgs : List Arg := [.part, .values 0, .values 1, .values 2]
def transferArgs : List Arg := [.part, .values 0, .values 1, .values 2]
def payPortionArgs : List Arg := [.part, .values 0, .values 1, .values 2]
def payPortionFullArgs : List Arg := [.part, .values 0, .values 1, .values 2]

/-- The deployment on which `payPortion` also refuses a portion of 0 bips (`dialect == Dialect.V1_2`). -/
def zeroBipsDialect : Dialect := .v1_2

def Dialect.kotlin : Dialect → String
  | .v1_2 => "V1_2"
  | .v2 => "V2"
  | .v2_1 => "V2_1"
def wrapEthArgs : List Arg := [.part, .values 0, .values 1]
def unwrapWethArgs : List Arg := [.part, .values 0, .values 1]
def batchItemArgs : List Arg := [.part, .detail 0, .detail 1, .detail 2, .detail 3]

/-- The approval line of one permit detail (`permitLine`): the names it destructures the detail into, in order, and the index of
the detail's nonce, which it exempts. -/
def permitLineBinds : List String := ["token", "amount", "expiration"]
def permitNonce : Nat := 3

/-- The permit of PERMIT2_PERMIT_BATCH and PERMIT2_PERMIT (`batch` or `single`, the items of `values[0]`): the index of its
details, of its spender and of its signature deadline, and the index in `values` of the signature. -/
structure Permit where
  details : Nat
  spender : Nat
  sigDeadline : Nat
  signature : Nat

def batchPermit : Permit := ⟨0, 1, 2, 1⟩
def singlePermit : Permit := ⟨0, 1, 2, 1⟩

/-- The uses of an approval line, its details at `base` (the path of one detail) and its permit `p`. -/
def permitUses (p : Permit) (base : List Seg) : List (String × Src) :=
  let bound (n : String) : List Seg := base ++ [.at (permitLineBinds.idxOf n)]
  [("command", .command), ("spender", .value [.at 0, .at p.spender]), ("token", .value (bound "token")),
   ("amount", .value (bound "amount")), ("expiration", .value (bound "expiration")),
   ("nonce exempt", .value (base ++ [.at permitNonce])), ("signature deadline exempt", .value [.at 0, .at p.sigDeadline]),
   ("signature exempt", .value [.at p.signature])]

/-- `balanceCheck`: the names it destructures the input into, in order. -/
def balanceCheckBinds : List String := ["owner", "token", "minimum"]

def balanceCheckUses : List (String × Src) :=
  ("command", .command) :: balanceCheckBinds.map fun n => (n, .value [.at (balanceCheckBinds.idxOf n)])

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

/-- `NO_DETAILS`, a `Display.Empty`: the words an empty list is shown by. -/
def noDetailsWords : String := "nothing"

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

/-- Whether a payment is the one a line says, when the router holds `held` of the swap's first token. -/
def fits (held : Nat) : V2Says × Option Bool → V2Payment → Bool
  | (.alreadyPaid, none), .nothing => true
  | (.allHeld, some false), .pays false n => n == held
  | (.exactly amount, some byUser), .pays payer n => payer == byUser && n == amount
  | (.upTo limit, some byUser), .pays payer n => payer == byUser && decide (n ≤ limit)
  | _, _ => false

/-- `permit2TransferBatch`'s line for an input of no details, or `none` for no such branch; any other input gets one step per detail. -/
def emptyBatchPieces : Option (List Piece) := some [.shown .input .empty, .text " via Permit2"]

def emptyBatchUses : List (String × Src) :=
  (emptyBatchPieces.getD []).filterMap fun | .shown .input _ => some ("no details", .input) | _ => none

/-- The details a batch's steps say Permit2 moves: none when the empty line says "nothing", and the details of the steps otherwise; with
no empty line, a batch of no details says nothing at all. -/
def batchSays {Detail : Type} (details : List Detail) : Option (List Detail) :=
  if details.isEmpty then
    match emptyBatchPieces with
    | some [.shown .input .empty, .text after] => if noDetailsWords = "nothing" ∧ after = " via Permit2" then some [] else none
    | _ => none
  else some details

/-- `EXECUTE_SELECTOR` and `EXECUTE_SIGNATURE`, which `describe` requires of a call it reads. -/
def executeSelector : Nat := 0x3593564c
def executeSignature : String := "execute(bytes,bytes[],uint256)"

/-- The helper each arm of `decode` calls. -/
inductive Helper where
  | v3Swap (exactIn : Bool)
  | v2Swap (exactIn : Bool)
  | permit2Transfer
  | permitBatch
  | sweep
  | transfer
  | payPortion
  | payPortionFull
  | permitSingle
  | wrapEth
  | unwrapWeth
  | permit2TransferBatch
  | balanceCheck
  | v4

def Helper.call : Helper → String
  | .v3Swap b => s!"v3Swap(dialect, part, input, call, exactIn = {b})"
  | .v2Swap b => s!"v2Swap(dialect, part, input, call, exactIn = {b})"
  | .permit2Transfer => "permit2Transfer(part, input, call)"
  | .permitBatch => "permitBatch(part, input, call)"
  | .sweep => "sweep(part, input, call)"
  | .transfer => "transfer(part, input, call)"
  | .payPortion => "payPortion(dialect, part, input, call)"
  | .payPortionFull => "payPortionFullPrecision(part, input, call)"
  | .permitSingle => "permitSingle(part, input, call)"
  | .wrapEth => "wrapEth(part, input, call)"
  | .unwrapWeth => "unwrapWeth(part, input, call)"
  | .permit2TransferBatch => "permit2TransferBatch(part, input, call)"
  | .balanceCheck => "balanceCheck(part, input, call)"
  | .v4 => "V4SwapSteps.describe(part, input, call, V4_PERIPHERIES.getValue(call.chainId to call.contract))"

/-- What each helper decodes and builds on deployment `d`. -/
def Helper.model (d : Dialect) : Helper → Model
  | .v3Swap b => ⟨swapLayout d (if b then v3ExactIn else v3ExactOut), v3SwapEffect.name, ctorUses v3SwapEffect v3SwapArgs b ++ hopUses d⟩
  | .v2Swap b => ⟨swapLayout d (if b then v2ExactIn else v2ExactOut), v2SwapEffect.name, ctorUses v2SwapEffect v2SwapArgs b ++ hopUses d⟩
  | .permit2Transfer => ⟨permit2TransferLayout, permit2TransferEffect.name, ctorUses permit2TransferEffect permit2TransferArgs false⟩
  | .permitBatch => ⟨permit2BatchLayout, "permitLine",
      permitUses batchPermit [.at 0, .at batchPermit.details, .each] ++ [("no details default", .value [.at 0])]⟩
  | .sweep => ⟨tokenRecipientMinimum, sweepEffect.name, ctorUses sweepEffect sweepArgs false⟩
  | .transfer => ⟨tokenRecipientAmount, transferEffect.name, ctorUses transferEffect transferArgs false⟩
  | .payPortion => ⟨tokenRecipientAmount, payPortionEffect.name, ctorUses payPortionEffect payPortionArgs false⟩
  | .payPortionFull => ⟨tokenRecipientAmount, payPortionFullEffect.name, ctorUses payPortionFullEffect payPortionFullArgs false⟩
  | .permitSingle => ⟨permit2SingleLayout, "permitLine", permitUses singlePermit [.at 0, .at singlePermit.details]⟩
  | .wrapEth => ⟨recipientAmount, wrapEthEffect.name, ctorUses wrapEthEffect wrapEthArgs false⟩
  | .unwrapWeth => ⟨recipientAmount, unwrapWethEffect.name, ctorUses unwrapWethEffect unwrapWethArgs false⟩
  | .permit2TransferBatch => ⟨permit2TransferBatchLayout, batchItemEffect.name,
      ctorUses batchItemEffect batchItemArgs false ++ emptyBatchUses⟩
  | .balanceCheck => ⟨balanceCheckLayout, "balanceCheck", balanceCheckUses⟩
  | .v4 => ⟨[], "v4Swap", [("command", .command)]⟩

/-- The arms of `decode`, in order. -/
def arms : List (Nat × Helper) :=
  [(0x00, .v3Swap true), (0x01, .v3Swap false), (0x02, .permit2Transfer), (0x03, .permitBatch), (0x04, .sweep), (0x05, .transfer),
   (0x06, .payPortion), (0x07, .payPortionFull), (0x08, .v2Swap true), (0x09, .v2Swap false), (0x0a, .permitSingle), (0x0b, .wrapEth), (0x0c, .unwrapWeth),
   (0x0d, .permit2TransferBatch), (0x0e, .balanceCheck), (0x10, .v4)]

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

/-- The describer, command by command: none for a command it shows as unknown. -/
def model (d : Dialect) (t : Nat) : Option Model :=
  if known d t then (arms.lookup t).map (Helper.model d) else none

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

/-- `BPS_DENOMINATOR`, which the describer refuses above (`reverts`). -/
def bps : Nat := 10000

/-- `PORTION_WHOLE`, `BigInteger.TEN.pow(portionDigits)`, which `payPortionFullPrecision` refuses above. -/
def portionDigits : Nat := 18
def portionWhole : Nat := 10 ^ portionDigits

/-- The bytes of a v3 path that `hopPrices` checks the prices against: the first token, and each hop after it. -/
def v3TokenBytes : Nat := 20
def v3HopBytes : Nat := 23

/-- The index into the decoded values of the argument that fills field `f` of effect `e`, built from `args`. -/
def valueIndex (e : Effect) (args : List Arg) (f : String) : Option Nat :=
  match args[e.fields.findIdx (·.1 == f)]? with
  | some (.values i) => some i
  | _ => none

/-- Each guard reads the decoded value at an index of `values`: the v2 swap its payer flag and its amount, PAY_PORTION its bips. -/
def v2PayerIndex : Option Nat := valueIndex v2SwapEffect v2SwapArgs "payerIsUser"
def v2AmountIndex : Option Nat := valueIndex v2SwapEffect v2SwapArgs "amount"
def portionIndex : Option Nat := valueIndex payPortionEffect payPortionArgs "bips"
def fullPortionIndex : Option Nat := valueIndex payPortionFullEffect payPortionFullArgs "portion"
/-- The v3 swap's mismatch reads the path's bytes at the index of the effect's path. -/
def v3PathIndex : Option Nat := valueIndex v3SwapEffect v3SwapArgs "path"

/-- `transfer`'s guard reads the decoded values that fill the effect's `token` and `value`. -/
def transferTokenIndex : Option Nat := valueIndex transferEffect transferArgs "token"
def transferValueIndex : Option Nat := valueIndex transferEffect transferArgs "value"

/-- `transfer`'s guard: a token that is `NATIVE_COIN` (`native`) and a value of `CONTRACT_BALANCE` or more. -/
def transferRefused (native : Bool) (value : Nat) : Bool := native && decide (value ≥ 2 ^ contractBalanceBits)

/-- `payPortion`'s two guards on its bips: above `BPS_DENOMINATOR`, or 0 on `zeroBipsDialect`. -/
def portionRefused (d : Dialect) (bips : Nat) : Bool := decide (bips > bps) || (d == zeroBipsDialect && bips == 0)

/-- `INT256_LIMIT`, 2^`int256Bits`, as the Kotlin writes it. -/
def int256Bits : Nat := 255

/-- `v3Swap`'s guard reads the decoded value that fills the effect's `amount`. -/
def v3AmountIndex : Option Nat := valueIndex v3SwapEffect v3SwapArgs "amount"

/-- `v3Swap`'s guard on the maximum input reads the decoded value that fills the effect's `limit`. -/
def v3LimitIndex : Option Nat := valueIndex v3SwapEffect v3SwapArgs "limit"

/-- An arm of `v3Swap`'s refusal `when`, in order: an amount of 0; `INT256_LIMIT` or more but for an exact input of
`CONTRACT_BALANCE`; a route that names `NATIVE_COIN`, the zero address, at any token (#2469, which covers #2450); a route with a
hop from a token to itself (#2478); an exact output whose maximum input is 0 (#2451); an exact input whose minimum output is
`INT256_LIMIT` or more (#2482). -/
inductive V3Guard where
  | zero
  | int256
  | zeroAddress
  | sameToken
  | noMaximum
  | unpayable

/-- The arms of `v3Swap`'s refusal `when`, in order (`v3SwapText` renders them). -/
def v3Guards : List V3Guard := [.zero, .int256, .zeroAddress, .sameToken, .noMaximum, .unpayable]

/-- Whether two tokens next to each other in `tokens` are the same, `tokens.zipWithNext().any { (a, b) -> a == b }`. -/
def sameTokenHop : List Nat → Bool
  | a :: b :: rest => a == b || sameTokenHop (b :: rest)
  | _ => false

/-- Whether a route names a token no pool holds, the zero address, or swaps a token for itself, which no pool does. -/
def noPool (tokens : List Nat) : Bool := tokens.contains 0 || sameTokenHop tokens

/-- The tokens of `v3Route`'s route of a path whose first token is `tokenIn` and whose pools' fee and next token are `hops`, in order
(`tokens = arrayListOf(path.addressAt(0))`, then `tokens += path.addressAt(at + FEE_BYTES)` for each pool); `v3Route` reads no path
without a pool (`V3_ONE_POOL_BYTES`), so `hops` is not empty. A token is its 20 bytes as a number, `NATIVE_COIN` being 0. -/
def v3RouteTokens (tokenIn : Nat) (hops : List (Nat × Nat)) : List Nat := tokenIn :: hops.map (·.2)

/-- Whether an arm applies to a swap whose route's tokens are `tokens`, of `amount` with limit `limit`. -/
def V3Guard.applies (exactIn : Bool) (tokens : List Nat) (amount limit : Nat) : V3Guard → Bool
  | .zero => amount == 0
  | .int256 => decide (amount ≥ 2 ^ int256Bits) && !(exactIn && amount == 2 ^ contractBalanceBits)
  | .zeroAddress => tokens.contains 0
  | .sameToken => sameTokenHop tokens
  | .noMaximum => !exactIn && limit == 0
  | .unpayable => exactIn && decide (limit ≥ 2 ^ int256Bits)

/-- `v3Swap`'s guards: whether any arm of its refusal `when` applies. -/
def v3Refused (exactIn : Bool) (tokens : List Nat) (amount limit : Nat) : Bool :=
  v3Guards.any (·.applies exactIn tokens amount limit)

/-- `payPortionFullPrecision`'s guard on its portion. -/
def fullPortionRefused (portion : Nat) : Bool := decide (portion > portionWhole)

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

/-- The two `mismatches` the swaps pass: the v3 path's byte count, and the v2 path's token count, which has one token more than hops. -/
def v2HopOffset : Nat := 1
def v3Mismatches (pathBytes prices : Nat) : Bool := pathBytes != prices * v3HopBytes + v3TokenBytes
def v2Mismatches (pathTokens prices : Nat) : Bool := prices != pathTokens - v2HopOffset

/-! ## The theorems -/

set_option maxRecDepth 8192 in
/-- The choice the describer makes for command type `t` on deployment `d` is the router's, for every type the widest mask reaches
(`the_command_byte_is_read_as_the_router_reads_it`). -/
theorem every_command_chooses_the_routers_effect :
    ∀ d : Dialect, ∀ t, t < 128 → agree (model d t) (spec d t) = true := by
  intro d; cases d <;> decide

/-- PAY_PORTION is refused exactly when the router reverts on its bips, for every bips value on each deployment. -/
theorem the_portion_is_refused_where_the_router_reverts : ∀ d bips, portionRefused d bips = specPortionReverts d bips := by
  intro d bips
  cases d <;> simp [portionRefused, specPortionReverts, zeroBipsDialect, bps, specBps, Bool.or_comm]

/-- A state of the chain the factory allows where every pool it allows holds code: the pool of `a` and `b` exists unless the lower is
the zero address or the two are one token. -/
def factoryPools : Nat → Nat → Nat → Bool := fun a b _ => min a b != 0 && a != b

theorem factoryPools_rule : specFactoryRule factoryPools := by
  intro a b fee h
  simpa [factoryPools] using h

/-- A route of one pool or more names the zero address or swaps a token for itself at its first hop, or else in the route after it. -/
theorem noPool_cons (tokenIn fee tokenOut : Nat) (rest : List (Nat × Nat)) :
    noPool (v3RouteTokens tokenIn ((fee, tokenOut) :: rest)) =
      (tokenIn == 0 || tokenIn == tokenOut || noPool (v3RouteTokens tokenOut rest)) := by
  simp only [noPool, v3RouteTokens, List.map_cons, List.contains_cons, sameTokenHop]
  have e : (0 == tokenIn) = (tokenIn == 0) := by cases tokenIn <;> rfl
  rw [e]
  cases (tokenIn == 0) <;> cases (tokenIn == tokenOut) <;> cases (0 == tokenOut) <;> simp

/-- A route of one token names no pool only when that token is the zero address. -/
theorem noPool_single (t : Nat) : noPool (v3RouteTokens t []) = (t == 0) := by
  cases t <;> rfl

/-- Under the factory's rule, the router's calls to the pools of a path with a pool revert when the path names the zero address or
swaps a token for itself. -/
theorem the_poolless_hop_reverts (pools : Nat → Nat → Nat → Bool) (hf : specFactoryRule pools) :
    ∀ tokenIn hops, hops ≠ [] → noPool (v3RouteTokens tokenIn hops) = true → specPoolCallsRevert pools tokenIn hops = true := by
  intro tokenIn hops
  induction hops generalizing tokenIn with
  | nil => intro h; exact absurd rfl h
  | cons hop rest ih =>
    intro _ hz
    obtain ⟨fee, tokenOut⟩ := hop
    simp only [specPoolCallsRevert, Bool.or_eq_true, Bool.not_eq_true']
    cases hp : pools tokenIn tokenOut fee
    · exact Or.inl rfl
    · right
      have hm := hf tokenIn tokenOut fee hp
      rw [noPool_cons] at hz
      simp only [Bool.or_eq_true, beq_iff_eq] at hz
      rcases hz with (h | h) | h
      · omega
      · omega
      · cases rest with
        | nil => rw [noPool_single] at h; simp only [beq_iff_eq] at h; omega
        | cons next more => exact ih tokenOut (List.cons_ne_nil _ _) h

/-- Where every pool the factory allows exists, the router's calls to the pools of a path that names neither the zero address nor a
hop from a token to itself do not revert. -/
theorem the_pooled_hops_pass :
    ∀ tokenIn hops, noPool (v3RouteTokens tokenIn hops) = false → specPoolCallsRevert factoryPools tokenIn hops = false := by
  intro tokenIn hops
  induction hops generalizing tokenIn with
  | nil => intro _; rfl
  | cons hop rest ih =>
    intro hz
    obtain ⟨fee, tokenOut⟩ := hop
    rw [noPool_cons] at hz
    simp only [Bool.or_eq_false_iff, beq_eq_false_iff_ne, ne_eq] at hz
    obtain ⟨⟨hi, hio⟩, hr⟩ := hz
    have ho : tokenOut ≠ 0 := by
      intro h; subst h
      cases rest with
      | nil => simp [noPool_single] at hr
      | cons next more => simp [noPool, v3RouteTokens] at hr
    simp only [specPoolCallsRevert, ih tokenOut hr, Bool.or_false, Bool.not_eq_false']
    simp only [factoryPools, Bool.and_eq_true, bne_iff_ne, ne_eq]
    omega

/-- A v3 swap is refused exactly when the router reverts on it whatever pools exist, whatever it holds and whatever its input pool
asks: for every amount, limit, exact input or output, and path of one pool or more, the describer refuses it if and only if the
router reverts in every state of the chain the factory allows, for every balance of the path's first token it may hold and every
payment the input pool may ask. A path that names the zero address at any token swaps through a pool that cannot exist, so it is
refused (#2469); that covers an exact input of CONTRACT_BALANCE whose first token is ETH, whose balance the router cannot read (#2450).
A path with a hop from a token to itself swaps through a pool that cannot exist too, so it is refused (#2478). An exact output is
refused when its maximum input is 0, below any payment a pool asks (#2451), and an exact input when its minimum output is more than
any output the router reads from a pool (`specPoolPayLimit`, #2482). -/
theorem the_v3_swap_is_refused_where_the_router_always_reverts :
    ∀ exactIn tokenIn hops amount limit, hops ≠ [] →
      (v3Refused exactIn (v3RouteTokens tokenIn hops) amount limit = true ↔
        ∀ pools balance ask out, specFactoryRule pools → balance < 2 ^ 256 → out < specPoolPayLimit →
          specV3SwapReverts exactIn pools tokenIn hops amount limit balance ask out = true) := by
  intro exactIn tokenIn hops amount limit hne
  have hc : specContractBalance = 2 ^ 255 := by decide
  by_cases hz : noPool (v3RouteTokens tokenIn hops) = true
  · constructor
    · intro _ pools balance ask out hf _ _
      have hp := the_poolless_hop_reverts pools hf tokenIn hops hne hz
      unfold specV3SwapReverts
      split <;> simp [hp]
    · intro _
      simp only [noPool, Bool.or_eq_true] at hz
      rcases hz with hz | hz <;>
        simp only [v3Refused, v3Guards, List.any_cons, V3Guard.applies, hz, Bool.or_true, Bool.true_or]
  · have hz' : noPool (v3RouteTokens tokenIn hops) = false := by simpa using hz
    have hp := the_pooled_hops_pass tokenIn hops hz'
    simp only [noPool, Bool.or_eq_false_iff] at hz'
    obtain ⟨hz0, hzs⟩ := hz'
    have hn : (tokenIn == 0) = false := by
      cases h : (tokenIn == 0)
      · rfl
      · simp only [beq_iff_eq] at h; subst h; simp [v3RouteTokens] at hz0
    by_cases h : (exactIn && amount == specContractBalance) = true
    · have ha : amount = 2 ^ 255 := by
        simp only [Bool.and_eq_true, beq_iff_eq] at h
        omega
      have he : exactIn = true := by
        simp only [Bool.and_eq_true] at h
        exact h.1
      subst ha he
      have hv : v3Refused true (v3RouteTokens tokenIn hops) (2 ^ 255) limit = decide (limit ≥ 2 ^ 255) := by
        simp only [v3Refused, v3Guards, List.any_cons, List.any_nil, V3Guard.applies, hz0, hzs]
        simp [int256Bits, contractBalanceBits]
      rw [hv]
      constructor
      · intro hr pools balance ask out _ _ ho
        unfold specPoolPayLimit at ho
        simp only [decide_eq_true_eq] at hr
        simp only [specV3SwapReverts, specSwapped, specBalanceOf, specTooLittleReceived, hc, hn]
        simp
        omega
      · intro hall
        have := hall factoryPools 1 1 (2 ^ 255 - 1) factoryPools_rule (by decide) (by unfold specPoolPayLimit; omega)
        simp [specV3SwapReverts, specSwapped, specBalanceOf, specCallbackReverts, specTooLittleReceived, hc, hn, hp] at this
        simp
        omega
    · have hs : ∀ balance, specSwapped exactIn (tokenIn == 0) amount balance = some amount := by
        intro balance
        simp [specSwapped, h]
      have hv : v3Refused exactIn (v3RouteTokens tokenIn hops) amount limit =
          (!decide (amount < 2 ^ 255) || amount == 0 || (!exactIn && limit == 0) || (exactIn && decide (limit ≥ 2 ^ 255))) := by
        rw [hc] at h
        simp only [v3Refused, v3Guards, List.any_cons, List.any_nil, V3Guard.applies, int256Bits, contractBalanceBits, hz0, hzs]
        rw [Bool.eq_iff_iff]
        cases exactIn <;> simp at h ⊢ <;> constructor <;> intro <;> omega
      rw [hv]
      constructor
      · intro hr pools balance ask out _ _ ho
        unfold specPoolPayLimit at ho
        simp only [specV3SwapReverts, hs, specCallbackReverts, specTooLittleReceived]
        cases exactIn <;> simp at hr ⊢ <;> omega
      · intro hall
        have := hall factoryPools 0 1 (2 ^ 255 - 1) factoryPools_rule (by decide) (by unfold specPoolPayLimit; omega)
        simp only [specV3SwapReverts, hs, hp, specCallbackReverts, specTooLittleReceived] at this
        cases exactIn <;> simp at this ⊢ <;> omega

/-- A TRANSFER is refused exactly when its payment reverts whatever the router holds, below 2^255 wei: for every token, ETH or another,
and every value, the describer refuses it if and only if `pay` (Dispatcher.sol :127-137, V1.2 :103-113, 2.1.x :140-150) reverts for
every balance the router may hold. `pay` sends ETH as the value it is, CONTRACT_BALANCE among them, so a value of 2^255 or more of ETH
always reverts, and the allow-revert flag cannot save it, as `pay` reverts rather than answering success = false. -/
theorem the_native_transfer_is_refused_where_the_router_always_reverts :
    ∀ native value, transferRefused native value = true ↔ ∀ held, held < 2 ^ 255 → specPay native value held = none := by
  intro native value
  cases native
  · constructor
    · intro h
      simp [transferRefused] at h
    · intro h
      have := h 0 (by decide)
      simp [specPay] at this
  · constructor
    · intro h held hh
      simp [transferRefused, contractBalanceBits] at h
      simp only [specPay, ite_true]
      have hl : held < value := by omega
      simp [hl]
    · intro h
      by_cases hv : value ≥ 2 ^ 255
      · simp [transferRefused, contractBalanceBits, hv]
      · have := h value (by omega)
        simp [specPay] at this

/-- PAY_PORTION_FULL_PRECISION is refused exactly when the router reverts on its portion, for every portion. -/
theorem the_full_portion_is_refused_where_the_router_reverts : ∀ portion, fullPortionRefused portion = decide (portion > specPortionWhole) := by
  intro portion
  simp [fullPortionRefused, portionWhole, portionDigits, specPortionWhole]

/-- `hopPrices` in closed form: the first arm of `hopArms` that applies, for any `mismatches`. -/
theorem hopPrices_closed (d : Dialect) (m : Nat → Bool) (r : Bool) (p : Nat) :
    hopPrices d m r p = if d != hopPricesDialect then (if r then .refused else .read)
      else if (p != 0 && m p) then .reverts else if r then .refused else if p == 0 then .read else .unread := by
  unfold hopPrices
  cases hm : (p != 0 && m p) <;> cases hp : (p == 0) <;>
    simp only [hopArms, List.find?_cons, HopArm.applies, hm, hp] <;> cases r <;> simp [HopArm.outcome]

/-- A swap is read, refused for its minimum prices per hop, refused for its amount or left unread as `specHopOutcome` says, in the
router's order, for every deployment, price count, v3 path length or v2 path token count, and whether the amount is refused (which
`the_v3_swap_is_refused_where_the_router_always_reverts` and the Permit2 bound tie to the router's reverts). -/
theorem the_hop_prices_are_refused_where_the_router_reverts :
    ∀ d len refused prices, hopPrices d (v3Mismatches len) refused prices = specHopOutcome d (specV3HopReverts len) refused prices ∧
      hopPrices d (v2Mismatches len) refused prices = specHopOutcome d (specV2HopReverts len) refused prices := by
  intro d len refused prices
  rw [hopPrices_closed, hopPrices_closed]
  cases d <;> cases refused <;> by_cases h : prices = 0 <;>
    simp [specHopOutcome, hopPricesDialect, v3Mismatches, v2Mismatches, specV3HopReverts, specV2HopReverts, v3HopBytes, v3TokenBytes,
      v2HopOffset, h]

/-- The describer refuses at the router's bounds, and each guard reads the value the router checks: by the router's names for the
layout, the v2 exact input's payer flag is `payerIsUser` and its amount `amountIn`, PAY_PORTION's bips are `bips`, which it
refuses exactly where the router reverts on each deployment (`the_portion_is_refused_where_the_router_reverts`), and a v3 swap's
amount is `amountIn` or `amountOut` and its limit an exact output's `amountInMax` or an exact input's `amountOutMin`, which with the
path's tokens it refuses exactly where the router reverts whatever pools exist, it holds, its input pool asks and its last pool pays
out (`the_v3_swap_is_refused_where_the_router_always_reverts`),
a TRANSFER's token and value are `token` and `value`, which it refuses exactly where `pay` reverts whatever the router holds
(`the_native_transfer_is_refused_where_the_router_always_reverts`), PAY_PORTION_FULL_PRECISION's portion is `portion`, which it refuses
exactly above the router's 10^18, and a 2.1.x v3 swap's path is `path`, whose minimum prices per hop it reads, refuses or leaves
unread as the router's checks say (`the_hop_prices_are_refused_where_the_router_reverts`). -/
theorem the_refusals_are_the_routers_reverts :
    permit2Bits = specPermit2Bits ∧ bps = specBps ∧
      (v2PayerIndex.map fun i => Src.name ((spec .v2 0x08).map (·.params) |>.getD []) (.value [.at i])) = some "payerIsUser" ∧
      (v2AmountIndex.map fun i => Src.name ((spec .v2 0x08).map (·.params) |>.getD []) (.value [.at i])) = some "amountIn" ∧
      (portionIndex.map fun i => Src.name ((spec .v2 0x06).map (·.params) |>.getD []) (.value [.at i])) = some "bips" ∧
      (∀ d bips, portionRefused d bips = specPortionReverts d bips) ∧
      (∀ d : Dialect, (v3AmountIndex.map fun i => Src.name ((spec d 0x00).map (·.params) |>.getD []) (.value [.at i])) = some "amountIn" ∧
        (v3AmountIndex.map fun i => Src.name ((spec d 0x01).map (·.params) |>.getD []) (.value [.at i])) = some "amountOut") ∧
      (∀ d : Dialect, (v3LimitIndex.map fun i => Src.name ((spec d 0x01).map (·.params) |>.getD []) (.value [.at i])) = some "amountInMax" ∧
        (v3LimitIndex.map fun i => Src.name ((spec d 0x00).map (·.params) |>.getD []) (.value [.at i])) = some "amountOutMin") ∧
      (∀ exactIn tokenIn hops amount limit, hops ≠ [] →
        (v3Refused exactIn (v3RouteTokens tokenIn hops) amount limit = true ↔
          ∀ pools balance ask out, specFactoryRule pools → balance < 2 ^ 256 → out < specPoolPayLimit →
            specV3SwapReverts exactIn pools tokenIn hops amount limit balance ask out = true)) ∧
      (∀ d : Dialect, (transferTokenIndex.map fun i => Src.name ((spec d 0x05).map (·.params) |>.getD []) (.value [.at i])) = some "token" ∧
        (transferValueIndex.map fun i => Src.name ((spec d 0x05).map (·.params) |>.getD []) (.value [.at i])) = some "value") ∧
      (∀ native value, transferRefused native value = true ↔ ∀ held, held < 2 ^ 255 → specPay native value held = none) ∧
      (fullPortionIndex.map fun i => Src.name ((spec .v2_1 0x07).map (·.params) |>.getD []) (.value [.at i])) = some "portion" ∧
      (∀ portion, fullPortionRefused portion = decide (portion > specPortionWhole)) ∧
      (v3PathIndex.map fun i => Src.name ((spec .v2_1 0x00).map (·.params) |>.getD []) (.value [.at i])) = some "path" ∧
      (∀ d len refused prices, hopPrices d (v3Mismatches len) refused prices = specHopOutcome d (specV3HopReverts len) refused prices ∧
        hopPrices d (v2Mismatches len) refused prices = specHopOutcome d (specV2HopReverts len) refused prices) :=
  ⟨by decide, by decide, by decide, by decide, by decide, the_portion_is_refused_where_the_router_reverts,
   by intro d; cases d <;> decide, by intro d; cases d <;> decide, the_v3_swap_is_refused_where_the_router_always_reverts,
   by intro d; cases d <;> decide, the_native_transfer_is_refused_where_the_router_always_reverts, by decide,
   the_full_portion_is_refused_where_the_router_reverts, by decide, the_hop_prices_are_refused_where_the_router_reverts⟩

set_option maxRecDepth 8192 in
theorem the_allow_revert_note_is_the_routers : ∀ d : Dialect, ∀ t, t < 128 → mayFail d t = specMayFail d t := by
  intro d; cases d <;> decide

/-- The describer shows the command type, masked as the router masks it, and leaves the bits above it unshown with an exemption
(`commandType`): of those bits the router reads only the allow-revert flag, which lies among them and which the note shows where it
lets the batch run on. -/
theorem the_command_byte_is_read_as_the_router_reads_it :
    ∀ d : Dialect, commandMask d = specMask d ∧ allowRevertFlag = specFlag ∧ allowRevertFlag &&& commandMask d = 0 ∧ commandMask d < 128 := by
  intro d; cases d <;> decide

/-- The describer knows the listed deployments, each with the dialect of the source it runs. That Lensly's shipped registry approves
them is not proved here: `ShippedRegistryDataTest` checks the bundle. -/
theorem the_describer_knows_the_listed_deployments : deployments = specDeployments := rfl

/-- Each deployment's v4 swap runs the v4-periphery its source pins, and `decode` reads 0x10 exactly on the deployments that have one,
so `V4_PERIPHERIES.getValue` never fails. -/
theorem the_v4_peripheries_are_the_routers :
    v4Peripheries = specV4Peripheries.map (fun (a, c) => (a, "AT_" ++ String.ofList ((c.toList.take 8).map Char.toUpper))) ∧
    deployments.all (fun (a, d) => known d 0x10 == (v4Peripheries.lookup a).isSome) = true := by
  decide

/-- The call the describer reads is `execute`: its signature is the router's, and its selector is the first four bytes of that
signature's Keccak-256 hash. -/
theorem the_execute_call_is_the_routers :
    executeSignature = specExecuteSignature ∧ executeSelector = selectorOf specExecuteSignature := by
  decide +kernel

/-- A Permit2 batch's steps say what Permit2 moves, for every list of details: one step for each, and for none a line of "nothing". -/
theorem the_permit2_batch_says_what_permit2_moves {Detail : Type} (details : List Detail) :
    batchSays details = some (specPermit2BatchMoves details) := by
  cases details <;> simp [batchSays, emptyBatchPieces, noDetailsWords, specPermit2BatchMoves]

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

/-- The first pair of an exact output never asks for as much as CONTRACT_BALANCE. -/
theorem specAmountIn_lt {out reserveIn reserveOut amountIn : Nat} (hin : reserveIn < 2 ^ 112) (hout : reserveOut < 2 ^ 112)
    (h : specAmountIn out reserveIn reserveOut = some amountIn) : amountIn < 2 ^ 255 := by
  unfold specAmountIn at h
  split at h
  · cases h
  · split at h
    · cases h
    · cases h
      have hmul : reserveIn * out ≤ 2 ^ 112 * 2 ^ 112 := Nat.mul_le_mul (by omega) (by omega)
      have hdiv := Nat.div_le_self (reserveIn * out * 1000) ((reserveOut - out) * 997)
      omega

/-- The line of a v2 swap says what the router's payment rule does (#2439), for every amount, limit, direction and payer: an exact input
that Permit2 cannot move for the user is refused, and its payment reverts; every other swap has a line, whose words for the amount and
the payer are the payment the router makes, whatever balance `held` it has of the swap's first token, and whatever the first pair's
reserves (below 2^112, the pair's uint112) are and the rest of the path asks for. ETH (the zero address) is the one token whose
CONTRACT_BALANCE is not read as the balance: the router cannot hold the 2^255 wei it would send (`heth`), so that payment reverts. -/
theorem the_v2_line_says_what_the_router_pays (exactIn payerIsUser native : Bool) (amount limit held out reserveIn reserveOut : Nat)
    (hin : reserveIn < 2 ^ 112) (hout : reserveOut < 2 ^ 112) (heth : native = true → held < 2 ^ 255) :
    if v2Refused exactIn payerIsUser amount then
      specV2Pays exactIn payerIsUser native amount limit held out reserveIn reserveOut = none
    else ∃ says, v2Line exactIn payerIsUser amount limit = some says ∧
      ∀ payment, specV2Pays exactIn payerIsUser native amount limit held out reserveIn reserveOut = some payment →
        fits held says payment = true := by
  have hc : specContractBalance = 2 ^ 255 := by decide
  rw [v2Refused_closed, v2Line_closed]
  cases exactIn
  · refine ⟨_, rfl, fun payment hp => ?_⟩
    simp only [specV2Pays, Bool.false_eq_true, ite_false] at hp
    cases ha : specAmountIn out reserveIn reserveOut with
    | none => rw [ha] at hp; cases hp
    | some amountIn =>
      have hlt := specAmountIn_lt hin hout ha
      rw [ha] at hp
      have hne : amountIn ≠ specContractBalance := by omega
      simp only [specPayOrPermit2, specPay, hne, ite_false] at hp
      cases payerIsUser <;> cases native <;> simp only [Bool.false_eq_true, ite_true, ite_false] at hp ⊢ <;> (repeat' split at hp) <;>
        cases hp <;> simp [fits] <;> omega
  · by_cases h0 : amount = 0
    · subst h0
      rw [ite_eq_right (by simp)]
      refine ⟨_, rfl, fun payment hp => ?_⟩
      simp [specV2Pays, specAlreadyPaid] at hp
      subst hp
      simp [fits]
    · have hp' : specV2Pays true payerIsUser native amount limit held out reserveIn reserveOut =
          specPayOrPermit2 payerIsUser native amount held := by
        simp [specV2Pays, specAlreadyPaid, h0]
      rw [hp']
      cases payerIsUser
      · refine ⟨_, rfl, fun payment hp => ?_⟩
        simp only [specPayOrPermit2, specPay, hc] at hp
        cases native <;> by_cases h1 : amount = 2 ^ 255 <;>
          simp only [Bool.false_eq_true, Bool.true_eq_false, ite_true, ite_false, h0, h1] at hp ⊢
        · cases hp; simp [fits]
        · cases hp; simp [fits]
        · have := heth rfl
          simp [show held < 2 ^ 255 from this] at hp
        · split at hp <;> cases hp; simp [fits]
      · by_cases hb : 2 ^ 160 ≤ amount
        · rw [ite_eq_left (by simp [hb])]
          have hp : ¬ amount < 2 ^ specPermit2Bits := by unfold specPermit2Bits; omega
          simp only [specPayOrPermit2, ite_true, hp, ite_false]
        · rw [ite_eq_right (by simp; omega)]
          refine ⟨_, rfl, fun payment hp => ?_⟩
          have h1 : amount ≠ 2 ^ 255 := by omega
          have hl : amount < 2 ^ specPermit2Bits := by unfold specPermit2Bits; omega
          simp only [specPayOrPermit2, hl, Bool.true_eq_false, ite_true, ite_false, h0, h1] at hp ⊢
          cases hp; simp [fits]

/-- The line says "already paid" exactly where the router pays nothing: ALREADY_PAID is an exact input of 0, whoever the payer. -/
theorem the_v2_swap_is_already_paid_exactly_where_the_router_pays_nothing
    (exactIn payerIsUser native : Bool) (amount limit held out reserveIn reserveOut : Nat) :
    (v2Line exactIn payerIsUser amount limit = some (.alreadyPaid, none) ↔
      specV2Pays exactIn payerIsUser native amount limit held out reserveIn reserveOut = some .nothing) ∧
    (alreadyPaid exactIn amount = true ↔
      specV2Pays exactIn payerIsUser native amount limit held out reserveIn reserveOut = some .nothing) := by
  have hpay : ∀ user amountIn, specPayOrPermit2 user native amountIn held ≠ some .nothing := by
    intro user amountIn
    unfold specPayOrPermit2 specPay
    repeat' split
    all_goals simp
  rw [v2Line_closed, alreadyPaid_closed]
  cases exactIn
  · simp only [specV2Pays, Bool.false_eq_true, ite_false]
    cases specAmountIn out reserveIn reserveOut with
    | none => simp
    | some amountIn =>
      have := hpay payerIsUser amountIn
      by_cases hl : limit < amountIn <;> simp [hl, this]
  · by_cases h0 : amount = 0
    · simp [specV2Pays, specAlreadyPaid, h0]
    · have := hpay payerIsUser amount
      simp only [specV2Pays, specAlreadyPaid, ite_true, ne_eq, h0, not_false_eq_true, this]
      by_cases h1 : amount = 2 ^ 255 <;> simp [h0, h1]

/-- The describer refuses a v2 swap exactly where its payment reverts whatever the router holds and the pair asks for. -/
theorem the_v2_swap_is_refused_where_its_payment_always_reverts (exactIn payerIsUser : Bool) (amount : Nat) :
    v2Refused exactIn payerIsUser amount = true ↔
      ∀ native limit held out reserveIn reserveOut,
        specV2Pays exactIn payerIsUser native amount limit held out reserveIn reserveOut = none := by
  rw [v2Refused_closed]
  constructor
  · intro h native limit held out reserveIn reserveOut
    simp only [Bool.and_eq_true, decide_eq_true_eq] at h
    have h0 : amount ≠ 0 := by omega
    have hp : ¬ amount < 2 ^ specPermit2Bits := by unfold specPermit2Bits; omega
    simp only [specV2Pays, specAlreadyPaid, specPayOrPermit2, h.1.1, h.1.2, ne_eq, h0, not_false_eq_true, hp, ite_true, ite_false]
  · intro h
    have := h false 2 0 1 1 2
    cases exactIn <;> cases payerIsUser <;> by_cases h0 : amount = 0 <;> by_cases hb : amount < 2 ^ specPermit2Bits <;>
      simp [specV2Pays, specAlreadyPaid, specAmountIn, specPayOrPermit2, specPay, h0, hb] at this ⊢
    all_goals first | exact Nat.not_lt.1 hb | simp [specPermit2Bits] at this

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

/-- `n` below 1000 as three digits, as Kotlin writes the group after `_` in `10_000`. -/
def pad3 (n : Nat) : String := String.ofList (List.replicate (3 - (toString n).length) '0') ++ toString n

def paramsText (l : List (String × String)) : String :=
  "params(" ++ ", ".intercalate (l.map fun (n, t) => s!"\"{n}\" to \"{t}\"") ++ ")"

def effectHeader (e : Effect) : String :=
  if e.multiline then
    s!"    class {e.name}(\n" ++ String.join (e.fields.map fun (n, t) => s!"        val {n}: {t},\n") ++ "    ) : RouterEffect {"
  else
    s!"    class {e.name}(" ++ ", ".intercalate (e.fields.map fun (n, t) => s!"val {n}: {t}") ++ ")"

def decodeText : String :=
  "    private fun decode(dialect: Dialect, type: Int, part: StepValue, input: StepValue, call: StepCall): Step? = when (type) {\n" ++
  String.join (arms.map fun (t, h) => s!"        {hex2 t} -> {h.call}\n") ++
  "        else -> null\n    }"

def KnownTerm.kotlin : KnownTerm → String
  | .range lo hi => s!"type in {hex2 lo}..{hex2 hi}"
  | .notOn d t => s!"(dialect != Dialect.{d.kotlin} && type == {hex2 t})"
  | .onlyOn d t => s!"(dialect == Dialect.{d.kotlin} && type == {hex2 t})"

def knownText : String := "        val known = " ++ " || ".intercalate (knownTerms.map KnownTerm.kotlin)

/-- The fallback of `stepOf`: a known command whose input does not decode, or that the router reverts on, shows its raw input and gets
the unread-command check, as an unknown command does (#2381). -/
def fallbackText : String :=
  "        return step ?: line {\n" ++
  "            text(\"Command \")\n" ++
  "            shown(part, numbered(part))\n" ++
  "            text(\" could not be read: raw input \")\n" ++
  "            shown(input, Display.Hex)\n" ++
  "            reasons.forEach { warning(it) }\n" ++
  "            unreadCommand(\"command $command in this router call\")\n" ++
  "        }"

/-- `Dialect`, each deployment with the mask its commands are read with. -/
def dialectText : String :=
  "    private enum class Dialect(val mask: Int) { " ++
    ", ".intercalate ([Dialect.v1_2, .v2, .v2_1].map fun d => s!"{d.kotlin}({hex2 (commandMask d)})") ++ " }"

/-- `commandType`: the command byte itself when it has no bit above the mask, else its masked type, split from the flags, which
it exempts. -/
def commandTypeText : String :=
  "    private fun commandType(part: StepValue, mask: Int): StepValue {\n" ++
  "        if (part.peekWord().toInt() and mask.inv() == 0) return part\n" ++
  "        val (type, flags) = part.split(BigInteger.valueOf(mask.toLong()))\n" ++
  "        flags.exempt(COMMAND_FLAGS_EXEMPTION)\n" ++
  "        return type\n    }"

def mayFailText : String :=
  "    private fun failsWithoutRevert(dialect: Dialect, type: Int): Boolean = when (type) {\n" ++
  String.join (mayFailArms.map fun (ts, e) =>
    s!"        {", ".intercalate (ts.map hex2)} -> " ++ (match e with | some d => s!"dialect != Dialect.{d.kotlin}" | none => "true") ++ "\n") ++
  "        else -> false\n    }"

def idx (a : Arg) : String := a.kotlin

/-- An arm of `v3Swap`'s refusal `when`: its condition on the amount, the limit and the route, read at the indices the model gives,
and the reason it refuses with. -/
def V3Guard.kotlin (g : V3Guard) : String :=
  let amount := s!"values[{v3AmountIndex.getD 99}].peekWord()"
  let limit := s!"values[{v3LimitIndex.getD 99}].peekWord()"
  match g with
  | .zero => s!"{amount}.signum() == 0 -> reverts(part, \"swaps an amount of 0\")"
  | .int256 =>
    s!"{amount} >= INT256_LIMIT && !(exactIn && {amount} == CONTRACT_BALANCE) -> reverts(part, \"swaps more than a Uniswap v3 pool can take\")"
  | .zeroAddress => "NATIVE_COIN in route.tokens -> reverts(part, \"swaps through a pool with the zero address, which cannot exist\")"
  | .sameToken => "route.tokens.zipWithNext().any { (a, b) -> a == b } -> reverts(part, \"swaps a token for itself, which no pool allows\")"
  | .noMaximum => s!"!exactIn && {limit}.signum() == 0 -> reverts(part, \"sets a maximum input of 0\")"
  | .unpayable => s!"exactIn && {limit} >= INT256_LIMIT -> reverts(part, \"asks for more than a Uniswap v3 pool can ever pay out\")"

def v3SwapText : String :=
  "    private fun v3Swap(dialect: Dialect, part: StepValue, input: StepValue, call: StepCall, exactIn: Boolean): Step? {\n" ++
  "        val values = input.arguments(swapLayout(dialect, if (exactIn) V3_EXACT_IN else V3_EXACT_OUT)) ?: return null\n" ++
  s!"        val route = v3Route({idx (v3SwapArgs.getD 1 .part)}.peekBytes()) ?: return null\n" ++
  "        // The pool reverts on an amount of 0, and the router's cast to int256 on 2^255 or more, but for an exact input of CONTRACT_BALANCE, which it swaps as its balance.\n" ++
  "        // No pool holds the zero address, or one token twice, so the router's call to a pool of a path that names it or swaps a token for\n" ++
  "        // itself reverts (#2469, #2478). An exact output reverts when the input pool asks for more than its maximum input, and a pool always\n" ++
  "        // asks for more than 0. An exact input reverts when its minimum output is 2^255 or more, which no pool ever pays out (#2482).\n" ++
  "        val refusal = when {\n" ++
  String.join (v3Guards.map fun g => "            " ++ g.kotlin ++ "\n") ++
  "            else -> null\n        }\n" ++
  "        // Before it swaps, the router reverts unless the path is a 20-byte token and 23 bytes per hop (V3SwapRouter.sol :109-112, :179-182).\n" ++
  s!"        hopPrices(dialect, part, values, refusal) \{ prices -> values[{v3PathIndex.getD 99}].peekBytes().size != prices * {v3HopBytes} + {v3TokenBytes} }?.let \{ return it }\n" ++
  s!"        return {ctorText v3SwapEffect v3SwapArgs}\n    }"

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
  s!"        hopPrices(dialect, part, values, refusal) \{ prices -> prices != path.size - {v2HopOffset} }?.let \{ return it }\n" ++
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

def swapLayoutText : String :=
  "    private fun swapLayout(dialect: Dialect, layout: List<WhitelistParam>): List<WhitelistParam> =\n" ++
  s!"        if (dialect == Dialect.{hopPricesDialect.kotlin}) layout + MIN_HOP_PRICES else layout"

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

/-- The whole `transfer`, with its guard rendered from `transferRefused`'s indices. -/
def transferText : String :=
  "    private fun transfer(part: StepValue, input: StepValue, call: StepCall): Step? {\n" ++
  "        val values = input.arguments(TOKEN_RECIPIENT_AMOUNT) ?: return null\n" ++
  "        // The router sends ETH as the value it is, CONTRACT_BALANCE among them, and it never holds 2^255 wei, so a larger value reverts.\n" ++
  s!"        if (values[{transferTokenIndex.getD 99}].peekAddress() == NATIVE_COIN && values[{transferValueIndex.getD 99}].peekWord() >= CONTRACT_BALANCE) " ++
  "return reverts(part, \"sends more ${call.symbolOf(NATIVE_COIN)} than the router can ever hold\")\n" ++
  s!"        return {ctorText transferEffect transferArgs}\n    }"

def payPortionFullText : String :=
  "    private fun payPortionFullPrecision(part: StepValue, input: StepValue, call: StepCall): Step? {\n" ++
  "        val values = input.arguments(TOKEN_RECIPIENT_AMOUNT) ?: return null\n" ++
  s!"        if (values[{fullPortionIndex.getD 99}].peekWord() > PORTION_WHOLE) return reverts(part, \"pays more than 100% of the router's balance\")\n" ++
  s!"        return {ctorText payPortionFullEffect payPortionFullArgs}\n    }"

def payPortionText : String :=
  "    private fun payPortion(dialect: Dialect, part: StepValue, input: StepValue, call: StepCall): Step? {\n" ++
  "        val values = input.arguments(TOKEN_RECIPIENT_AMOUNT) ?: return null\n" ++
  s!"        if (values[{portionIndex.getD 99}].peekWord() > BPS_DENOMINATOR) return reverts(part, \"pays more than 100% of the router's balance\")\n" ++
  "        // V1.2 also reverts on a portion of 0 bips; V2 pays 0 of the balance.\n" ++
  s!"        if (dialect == Dialect.{zeroBipsDialect.kotlin} && values[{portionIndex.getD 99}].peekWord().signum() == 0) " ++
  "return reverts(part, \"pays 0% of the router's balance, which this router version does not accept\")\n" ++
  s!"        return {ctorText payPortionEffect payPortionArgs}\n    }"

def simpleText (name layout : String) (e : Effect) (args : List Arg) : String :=
  s!"    private fun {name}(part: StepValue, input: StepValue, call: StepCall): Step? \{\n" ++
  s!"        val values = input.arguments({layout}) ?: return null\n" ++
  s!"        return {ctorText e args}\n    }"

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

def permitSingleText : String :=
  "    private fun permitSingle(part: StepValue, input: StepValue, call: StepCall): Step? {\n" ++
  "        val values = input.arguments(PERMIT2_SINGLE) ?: return null\n" ++
  "        // The single permit is (details, spender, sigDeadline), and the details are (token, amount, expiration, nonce).\n" ++
  "        val single = values[0].items()\n" ++
  s!"        single[{singlePermit.sigDeadline}].exempt(SIG_DEADLINE_EXEMPTION)\n" ++
  s!"        values[{singlePermit.signature}].exempt(PERMIT_SIGNATURE_EXEMPTION)\n" ++
  s!"        return permitLine(call, part, single[{singlePermit.spender}], single[{singlePermit.details}].items(), inBatch = false)\n    }"

def permitLineText : String :=
  "    private fun permitLine(call: StepCall, part: StepValue, spender: StepValue, detail: List<StepValue>, inBatch: Boolean): Step {\n" ++
  s!"        detail[{permitNonce}].exempt(nonceExemption())\n" ++
  s!"        val ({", ".intercalate permitLineBinds}) = detail\n" ++
  "        return line {\n" ++
  "            shown(part, commandVerb(part))\n" ++
  "            shown(spender, Display.Spender(call))\n" ++
  "            text(\" to spend \")\n" ++
  "            shown(token, Display.Symbol(call))\n" ++
  "            text(\" amount \")\n" ++
  "            shown(amount, Display.Allowance(call, token.peekAddress(), unlimited = MAX_UINT160))\n" ++
  "            text(\" until \")\n" ++
  "            shown(expiration, Display.Date)\n"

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
  s!"            {ctorText batchItemEffect batchItemArgs}\n        }\n    }\n"

def balanceCheckText : String :=
  "    private fun balanceCheck(part: StepValue, input: StepValue, call: StepCall): Step? {\n" ++
  "        val values = input.arguments(BALANCE_CHECK) ?: return null\n" ++
  s!"        val ({", ".intercalate balanceCheckBinds}) = values\n" ++
  "        return line {\n" ++
  "            shown(part, commandVerb(part))\n" ++
  "            shown(owner, Display.Who(call))\n" ++
  "            text(\" to hold at least \")\n" ++
  "            shown(minimum, Display.Amount(call, token))\n" ++
  "        }\n    }"

def layoutText (name : String) (l : List (String × String)) : String := s!"    private val {name} = {paramsText l}"

/-- `V3_EXACT_IN` and the others are written over three lines. -/
def layoutText3 (name : String) (l : List (String × String)) : String :=
  s!"    private val {name} = params(\n        " ++ ", ".intercalate (l.map fun (n, t) => s!"\"{n}\" to \"{t}\"") ++ ",\n    )"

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
def stepCallKt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepCall.kt"
def swapRoutesKt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/SwapRoutes.kt"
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
   (kt, none, s!"    private const val EXECUTE_SELECTOR = \"{hexOf 8 executeSelector}\"\n"),
   (kt, none, s!"    private const val EXECUTE_SIGNATURE = \"{executeSignature}\"\n"),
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
   (kt, none, commandTypeText),
   (kt, none, mayFailText), (kt, some stepOfHead, knownText), (kt, some stepOfHead, fallbackText), (kt, none, decodeText),
   (kt, none, layoutText3 "V3_EXACT_IN" v3ExactIn), (kt, none, layoutText3 "V3_EXACT_OUT" v3ExactOut),
   (kt, none, layoutText3 "V2_EXACT_IN" v2ExactIn), (kt, none, layoutText3 "V2_EXACT_OUT" v2ExactOut),
   (kt, none, layoutText "PERMIT2_TRANSFER" permit2TransferLayout), (kt, none, layoutText "PERMIT2_BATCH" permit2BatchLayout),
   (kt, none, layoutText "PERMIT2_SINGLE" permit2SingleLayout),
   (kt, none, layoutText "PERMIT2_TRANSFER_BATCH" permit2TransferBatchLayout),
   (kt, none, layoutText "TOKEN_RECIPIENT_AMOUNT" tokenRecipientAmount),
   (kt, none, layoutText "TOKEN_RECIPIENT_MINIMUM" tokenRecipientMinimum), (kt, none, layoutText "RECIPIENT_AMOUNT" recipientAmount),
   (kt, none, s!"    private val MAX_UINT160: BigInteger = BigInteger.ONE.shiftLeft({permit2Bits}).subtract(BigInteger.ONE)"),
   (kt, none, s!"    private val INT256_LIMIT: BigInteger = BigInteger.ONE.shiftLeft({int256Bits})"),
   (effects, none, s!"internal val CONTRACT_BALANCE: BigInteger = BigInteger.ONE.shiftLeft({contractBalanceBits})"),
   (effects, none, s!"internal val BPS_DENOMINATOR: BigInteger = BigInteger.valueOf({bps / 1000}_{pad3 (bps % 1000)})"),
   (kt, none, layoutText "BALANCE_CHECK" balanceCheckLayout), (kt, none, layoutText "MIN_HOP_PRICES" minHopPrices),
   (kt, none, swapLayoutText), (kt, none, hopPricesText), (kt, none, payPortionFullText),
   (effects, none, s!"internal val PORTION_WHOLE: BigInteger = BigInteger.TEN.pow({portionDigits})"),
   (kt, none, v3SwapText),
   -- `.zeroAddress` reads each token of the route, `v3RouteTokens`, against the zero address, and `.sameToken` each two next to each other.
   (stepCallKt, none, s!"internal const val NATIVE_COIN = \"0x{String.ofList (List.replicate 40 '0')}\"\n"),
   (swapRoutesKt, some "internal fun v3Route(path: ByteArray): Route? {",
    "    if (path.size < V3_ONE_POOL_BYTES || (path.size - ADDRESS_BYTES_LENGTH) % V3_POOL_BYTES != 0) return null\n" ++
    "    val tokens = arrayListOf(path.addressAt(0))\n"),
   (swapRoutesKt, some "internal fun v3Route(path: ByteArray): Route? {", "        tokens += path.addressAt(at + FEE_BYTES)\n"),
   (swapRoutesKt, none, "private const val V3_ONE_POOL_BYTES = ADDRESS_BYTES_LENGTH + V3_POOL_BYTES\n"),
   (kt, none, v2SwapText), (effects, none, v2SwapClassText), (effects, none, tailText),
   (effects, none, alreadyPaidWording.text), (effects, none, allBalanceWording.text), (effects, none, paidByWording.text),
   (ledgerKt, none, payerRouterText),
   (kt, none, simpleText "permit2Transfer" "PERMIT2_TRANSFER" permit2TransferEffect permit2TransferArgs),
   (kt, none, simpleText "sweep" "TOKEN_RECIPIENT_MINIMUM" sweepEffect sweepArgs),
   (kt, none, transferText),
   (kt, none, payPortionText),
   (kt, none, simpleText "wrapEth" "RECIPIENT_AMOUNT" wrapEthEffect wrapEthArgs),
   (kt, none, simpleText "unwrapWeth" "RECIPIENT_AMOUNT" unwrapWethEffect unwrapWethArgs),
   (kt, none, permitBatchText), (kt, none, permitSingleText), (kt, none, permitLineText),
   (kt, none, s!"    private val NO_DETAILS = Display.Empty(\"{noDetailsWords}\", Display.Empty.EMPTY_LIST)\n"),
   (kt, none, permit2TransferBatchText), (kt, none, balanceCheckText)] ++
  [v3SwapEffect, permit2TransferEffect, batchItemEffect, sweepEffect, transferEffect, payPortionEffect,
   payPortionFullEffect, wrapEthEffect, unwrapWethEffect].map fun e => (effects, none, effectHeader e)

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

/-! ## The op a multi-hop Uniswap v3 exact input appends for each middle token, in StepCall.kt (#2405, #2414) -/

/-- The helper that makes that choice: a part of each middle token may stay in the router, and nothing the router held before is taken
(`MAY_KEEP`), since the next pool takes at most what the pool before it paid out (#2414). -/
def middleTokensOp : String :=
  "for (token in route.tokens.drop(1).dropLast(1)) router.append(RouterOp.MAY_KEEP, token)"

/-- The ops of `StepCall.apply`'s V3 swap branch, in order (#2420): an exact input the router pays (not the user, `payerIsUser` false)
spends up to its amount of what the router holds, and an exact output the router pays up to its amountInMaximum, unflagged, as
`specCallbackReverts` reverts above it (#2571); then each middle token may stay; then the output is kept for the recipient, as a sure
leftover in the router only when every run pays a positive amount, and otherwise as a part that may stay (#2571). -/
def urMiddleCallOp : String := "\n".intercalate [
  "            if (effect.exactIn && !effect.payerIsUser.peekBool()) spendUpTo(effect.tokenIn, effect.amount.peekWord())",
  "            if (!effect.exactIn && !effect.payerIsUser.peekBool()) router.append(RouterOp.SPEND_UP_TO, effect.tokenIn, amount = effect.limit.peekWord())",
  "            if (effect.exactIn) middleTokensMayStay(effect.route)",
  "            keepOutputInRouter(effect.tokenOut, effect.recipient.peekAddress(), positive = (if (effect.exactIn) effect.limit else effect.amount).peekWord().signum() > 0)",
  "            effect.line(this)"]

/-- The ops of `StepCall.apply`'s V2 swap branch, in order: an exact input the router pays spends its amount, or all of the token for
CONTRACT_BALANCE, and an exact input of ALREADY_PAID spends nothing; an exact output the router pays spends up to its amountInMaximum, unflagged, as the router
reverts above it (`V2TooMuchRequested`, #2571); then the output is kept for the recipient, as a sure leftover in the router only when
every run pays a positive amount, and otherwise as a part that may stay (#2571). -/
def urV2CallOps : String := "\n".intercalate [
  "            if (effect.exactIn && !effect.alreadyPaid && !effect.payerIsUser.peekBool()) spendOrEmpty(effect.tokenIn, effect.amount.peekWord())",
  "            if (!effect.exactIn && !effect.payerIsUser.peekBool()) router.append(RouterOp.SPEND_UP_TO, effect.tokenIn, amount = effect.limit.peekWord())",
  "            keepOutputInRouter(effect.tokenOut, effect.recipient.peekAddress(), positive = (if (effect.exactIn) effect.limit else effect.amount).peekWord().signum() > 0)",
  "            effect.line(this)"]

/-- The op `spendUpTo` appends for a v3 exact input the router pays: `SPEND_UP_TO` of its amount, which the pool may leave a part of in the
router, or `TAKE_UP_TO_ALL` of CONTRACT_BALANCE, which takes all the router holds (#2368). -/
def spendUpToOp : String :=
  "        if (amount == CONTRACT_BALANCE) router.append(RouterOp.TAKE_UP_TO_ALL, token) " ++
  "else router.append(RouterOp.SPEND_UP_TO, token, amount = amount)\n"

/- Fails unless each snippet above occurs once outside comments, inside the declaration it names (`pinCheck`), so reverting the op choice
fails this file. -/
#eval show IO Unit from do
  for (head, snippet) in [("private fun middleTokensMayStay(route: Route) {", middleTokensOp),
      ("is RouterEffect.UniversalRouterV3Swap -> {", urMiddleCallOp),
      ("is RouterEffect.UniversalRouterV2Swap -> {", urV2CallOps),
      ("    private fun spendUpTo(token: String, amount: BigInteger) {", spendUpToOp)] do
    match pinCheck stepCallKt (some head) snippet (← IO.FS.readFile stepCallKt) with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/UniversalRouterSteps.lean proves."

/-! ## What PAY_PORTION and PAY_PORTION_FULL_PRECISION append to the router log, in StepCall.kt (#2459) -/

/-- The two portion commands. The router pays `balance * value / whole` of the token it holds, rounded down, on a run that does not
revert: the whole is 10,000 bips for PAY_PORTION (V1.2 Payments.sol :63 and :67, `(balance * bips) / FEE_BIPS_BASE`; V2 :41-51 and
2.1.x :42-52 through v4-periphery `src/libraries/BipsLibrary.sol` `calculatePortion`, `(amount * bips) / BPS_DENOMINATOR`, the same at
4d85e047, 3231810e and 545a5d2a) and 10^18 for PAY_PORTION_FULL_PRECISION (2.1.x Payments.sol :62 and :66,
`balance * portion / 1e18`). -/
inductive PortionCommand where
  | bips
  | full

/-- The router's whole for each command, which pays all it holds. -/
def PortionCommand.specWhole : PortionCommand → Nat
  | .bips => specBps
  | .full => specPortionWhole

/-- What the router pays of `balance` for the command's `value`, on a run that does not revert (`value` at most the whole). -/
def PortionCommand.specPays (c : PortionCommand) (balance value : Nat) : Nat := balance * value / c.specWhole

/-- The parts of `PORTION_WHOLE` that `StepCall.apply` passes `payPortion` for one unit of the command's value. -/
def PortionCommand.scale : PortionCommand → Nat
  | .bips => portionWhole / bps
  | .full => 1

/-- The Kotlin argument that carries those parts: the decoded value, times the scale. -/
def PortionCommand.kotlin : PortionCommand → String
  | .bips => "effect.bips.peekWord() * (PORTION_WHOLE / BPS_DENOMINATOR)"
  | .full => "effect.portion.peekWord()"

/-- The code of the router ledger's PAY_PORTION, in `RouterOp` and in `islands/src/router.rs`. -/
def payPortionOpCode : Nat := 10

/-- What the ledger's PAY_PORTION of `parts` takes out of a known amount `known` (`portion_of` of `islands/src/router.rs`, which
lean/RouterPortion.lean proves exact at every width and Kani proves `change` applies, so a known amount keeps exactly the rest). -/
def opPays (known parts : Nat) : Nat := known * parts / portionWhole

/-- The ledger's PAY_PORTION takes out exactly what the router pays, for every balance and every value of either command; the whole,
and only the whole or more (which reverts), is at least `PORTION_WHOLE` parts, which `payPortion` appends as a TAKE_ALL, as the router
then pays all it holds. -/
theorem the_portion_op_takes_out_what_the_router_pays : ∀ (c : PortionCommand) (balance value : Nat),
    opPays balance (value * c.scale) = c.specPays balance value ∧ (value * c.scale ≥ portionWhole ↔ value ≥ c.specWhole) ∧
      c.specPays balance c.specWhole = balance := by
  intro c balance value
  have hscale : portionWhole / bps = 10 ^ 14 := by decide
  cases c
  · simp only [opPays, PortionCommand.specPays, PortionCommand.scale, PortionCommand.specWhole, hscale]
    have hw : portionWhole = specBps * 10 ^ 14 := by decide
    have hb : 0 < specBps := by decide
    refine ⟨?_, ?_, Nat.mul_div_cancel balance hb⟩
    · rw [← Nat.mul_assoc, hw, Nat.mul_div_mul_right _ _ (by decide)]
    · rw [hw]
      exact ⟨fun h => Nat.le_of_mul_le_mul_right h (by decide), fun h => Nat.mul_le_mul_right _ h⟩
  · simp only [opPays, PortionCommand.specPays, PortionCommand.scale, PortionCommand.specWhole, Nat.mul_one]
    have hw : portionWhole = specPortionWhole := by decide
    have hb : 0 < specPortionWhole := by decide
    exact ⟨by rw [hw], by rw [hw], Nat.mul_div_cancel balance hb⟩

/-- The Kotlin the theorem above is about: each branch passes its command's parts to `payPortion`, which appends a TAKE_ALL from
`PORTION_WHOLE` parts, nothing when the router pays itself, and PAY_PORTION otherwise; and the op's code in `RouterOp` and in
`islands/src/router.rs`. -/
def portionPins : List (String × Option String × String) :=
  [PortionCommand.bips, PortionCommand.full].map (fun c =>
    (stepCallKt,
     some (match c with
       | .bips => "        is RouterEffect.UniversalRouterPayPortion -> {"
       | .full => "        is RouterEffect.UniversalRouterPayPortionFullPrecision -> {"),
     s!"            payPortion(effect.token.peekAddress(), effect.recipient.peekAddress(), {c.kotlin})\n            effect.line(this)\n")) ++
  [(stepCallKt, none,
     "    private fun payPortion(token: String, recipient: String, portion: BigInteger) {\n" ++
     "        if (portion >= PORTION_WHOLE) takeFromRouter(token, recipient)\n" ++
     "        else if (paid(recipient) != ADDRESS_THIS) router.append(RouterOp.PAY_PORTION, token, amount = portion)\n    }\n"),
   (stepCallKt, some "internal enum class RouterOp(val code: Int) {", s!"    PAY_PORTION({payPortionOpCode}),\n"),
   ("src/router.rs", none, s!"pub const PAY_PORTION: u32 = {payPortionOpCode};\n")]

/- Fails unless each piece above occurs once outside comments, inside the declaration it names (`pinCheck`), so reverting either
branch to master, or changing the op or its code on one side, fails this file. -/
#eval show IO Unit from do
  for (file, within, snippet) in portionPins do
    match pinCheck file within snippet (← IO.FS.readFile file) with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/UniversalRouterSteps.lean proves."
