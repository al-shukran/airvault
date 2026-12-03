/-!
# FS-660 properties 2 and 3: the effect the SwapRouter02 describer chooses for each call

`SwapRouterSteps` (`chains/evm/signer/src/main/kotlin/app/lensly/core/registry/SwapRouterSteps.kt`) reads the calls of the
approved SwapRouter02 deployment: a call made on its own, and each call inside a `multicall`. For each selector it chooses the
signature it accepts, the ABI layout it decodes the arguments with, and the effect it builds (a `RouterEffect`, or a multicall's
batch), and which decoded value fills each field of it. This file proves that choice equal to the router's own, for every
selector:

- `every_call_chooses_the_routers_effect`: for every selector of a call made on its own, the describer reads the call exactly when
  the router runs it and Lensly reads it (`spec`), with the router's signature for that selector, the ABI types the router
  decodes, the effect `spec` names, and each field filled by the value the router uses for it.
- `every_call_in_a_multicall_chooses_the_routers_effect`: the same for every selector of a call inside a multicall, where Lensly
  reads no multicall.
- `every_selector_is_the_routers`: each selector `spec` lists is the first four bytes of the Keccak-256 hash of the signature it
  lists, computed here (`selectorOf`) and checked by the kernel; `the_calls_have_distinct_selectors`: no selector of the
  describer's map is listed twice or is a multicall's, so the map's lookup is the one modelled.
- `every_call_lensly_cannot_read_has_its_check`: every call inside a multicall that Lensly cannot read, whatever its bytes, shows a line
  that names the call for its own check; `no_approval_without_the_check_of_every_unread_call`: no approval of the review exists until
  the owner ticked each of those checks, or, when the island refuses the steps, the check that Lensly cannot read the call (#2425).
- `multicallSteps_length` and `multicallSteps_by_index` (#2564): a multicall of one call or more is a batch of one step per call, in
  order, and step `i` is the step of call `i`.
- `the_line_says_what_pays_the_swap` and `the_line_names_eth_only_where_it_can_pay`: the line of a swap, an exact input of all the
  router holds (#2426) or of a stated amount, or an exact output (#2441), names the router's ETH exactly where `pay()` may pay the pool
  with it instead of the WETH.
- `the_fee_gate_is_the_routers` and `the_deployment_is_the_approved_one`: the describer reads a fee exactly when the router accepts its
  bips, for every bips value (#2435), and the address and chain the describer reads.
- `the_swap_is_refused_where_the_router_always_reverts` (#2469, #2478, #2482): a swap through one pool or a path of one pool or more
  is shown as raw input with its reason, on its own and inside a multicall, exactly when the router reverts on it in every state of
  the chain the factory allows, whatever it holds, whatever its input pool asks and whatever its last pool pays out: a route that
  names the zero address or a hop from a token to itself, whose pool cannot exist; an amount of 2^255 or more; an exact output of 0
  or with a maximum input of 0; or an exact input with a minimum output of 2^255 or more, which no pool pays out. An exact input of 0
  swaps the router's balance, so it is read.
- `the_sent_coin_is_kept_once` and `nothing_is_kept_when_nothing_is_sent` (#2536): the native coin a router call sends is kept by one KEEP
  op, however many times `keepSent` runs, and by no op when it sends none; the model is pinned to `StepCall.keepSent`, its `sentKept`
  declaration, `StepCall.inner` (which sends no coin) and the two statements of `SwapRouterSteps.describe` that call it.

`spec` is a model of the router, written from its source at the commits FS-660 pins: Uniswap/swap-router-contracts v1.3.0
c696aada49b33c8e764e6f0bd0a0a56bd8aa455f (`contracts/interfaces/IV3SwapRouter.sol`, `contracts/V3SwapRouter.sol`,
`contracts/base/MulticallExtended.sol`, `contracts/base/PeripheryPaymentsExtended.sol`,
`contracts/base/PeripheryPaymentsWithFeeExtended.sol`) and Uniswap/v3-periphery v1.3.0 80f26c86c57b8a5e4b913f42844d4c8bd274d058
(`contracts/base/Multicall.sol`, `contracts/base/PeripheryPayments.sol`, `contracts/base/PeripheryPaymentsWithFee.sol`). It is
TRUSTED as that model (FS-660 Trusted Base): each entry cites the lines it models. A field of an effect means what the KDoc of that
`RouterEffect` class says, and `spec` names the router's value with that meaning.

`model` is the describer, transcribed. The `#eval`s of this file render the Kotlin of every transcribed piece from `model`
(the `CALLS` map, the multicall arms, `callStep` and the lines of an unread call, each helper, the selector and layout constants, each
effect constructor, the way a check goes to the approval, and what pays a swap) and fail unless the Kotlin source
contains each piece exactly once outside comments, inside the declaration it transcribes (`pinCheck`, #2328), so a
change on either side fails the check. Every index into the decoded values in the pinned Kotlin is rendered from `model`; the text
around it is copied.

Trusted base, not proved here: the Kotlin semantics of `when` on a `String`, of `mapOf` with distinct keys, of positional, named
and default arguments, and of `?.let`; `StepCall.arg`, `items` and `StepValue.call`, which give the decoded values of a layout and
of a tuple in ABI order (FS-656); the registry decoding a call made on its own with the signature its whitelist entry names, whose
selector it checks (`WhitelistEntry`); `buildList`, `+=` on a list, `flatMap`, `distinct` and `containsAll`; `mapIndexed`, which
`Step.Batch.each` calls (pinned) and which passes each item with its index, in order; that the review's `warnings`, which are only added
to, are the ones its approval reads; `addressAt` and `peekAddress`, which read a path's tokens as the router's
`Path` library does and a struct's as its decoder does, each as the same lowercase hex for the same 20 bytes; `zipWithNext` and `any`;
the factory's rule that no Uniswap v3 pool holds the zero address (`specFactoryRule`, v3-core e3589b19
`UniswapV3Factory.sol` :41-42 and `UniswapV3PoolDeployer.sol` :35), and that the router's call to an address with no code reverts
(=0.7.6 checks the code size before an external call); and that the router log holds any ETH the calls may leave in the router (FS-660
POST-5 and POST-6, proved for its ops), so ETH in the router from before the call is not modelled.

Check, from `islands/`: `lean lean/SwapRouterSteps.lean`. Core Lean 4 only (`scripts/ci/run-step.sh` pins the release).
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

/-- The contract's name of the value at `path` inside a value of type `a`, as a suffix (`.tokenIn`, `[]`). -/
def Abi.nameAt : Abi → List Seg → Option String
  | _, [] => some ""
  | .tuple ps, .at n :: rest => match ps[n]? with
    | some (name, a) => (a.nameAt rest).map (fun s => "." ++ name ++ s)
    | none => none
  | .array a, .each :: rest => (a.nameAt rest).map (fun s => "[]" ++ s)
  | _, _ => none

/-- The contract's name of the value at `path` in an argument list (`params.tokenIn`). -/
def nameIn (params : List (String × Abi)) : List Seg → Option String
  | .at n :: rest => match params[n]? with
    | some (name, a) => (a.nameAt rest).map (fun s => name ++ s)
    | none => none
  | _ => none

def address : Abi := .leaf "address"
def uint256 : Abi := .leaf "uint256"
def uint160 : Abi := .leaf "uint160"
def uint24 : Abi := .leaf "uint24"
def bytes : Abi := .leaf "bytes"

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

/-! ## What a choice is -/

/-- Where a field's value comes from: the call's selector part, the message sender (a null recipient), no fee (a null fee), a
fixed flag, or a decoded value at a path. -/
inductive Src where
  | selector
  | sender
  | noFee
  | flag (b : Bool)
  | value (path : List Seg)

/-- The choice made for one selector: the signature accepted, the ABI type of each argument the call is decoded with, the effect
built, and each of its fields with the name of the value that fills it. -/
structure Choice where
  signature : String
  layout : List String
  kind : String
  uses : List (String × String)
deriving DecidableEq

/-- The router's side: the function's name and parameters, with their names, the effect, and the router's name for each field's
value. -/
structure Spec where
  name : String
  params : List (String × Abi)
  kind : String
  uses : List (String × String)

def Spec.signature (s : Spec) : String := s.name ++ "(" ++ Abi.type.joinTypes s.params ++ ")"

def Spec.choice (s : Spec) : Choice := ⟨s.signature, s.params.map (·.2.type), s.kind, s.uses⟩

/-- The describer's side: the signature it accepts, the layout it decodes (its labels and types), the effect, and where each
field's value comes from. -/
structure Model where
  signature : String
  layout : List (String × String)
  kind : String
  uses : List (String × Src)

/-- The name of a source, read through the router's names for the parameters. -/
def Src.name (params : List (String × Abi)) : Src → String
  | .selector => "selector"
  | .sender => "msg.sender"
  | .noFee => "no fee"
  | .flag b => if b then "true" else "false"
  | .value p => (nameIn params p).getD "?"

def Model.choice (m : Model) (params : List (String × Abi)) : Choice :=
  ⟨m.signature, m.layout.map (·.2), m.kind, m.uses.map fun (r, s) => (r, s.name params)⟩

/-- The two sides agree: both read the call, with the same choice, or neither does. -/
def agree : Option Model → Option Spec → Bool
  | none, none => true
  | some m, some s => m.choice s.params == s.choice
  | _, _ => false

/-! ## The router: SwapRouter02 -/

/-- `IV3SwapRouter.ExactInputSingleParams` (IV3SwapRouter.sol :10-18) and `ExactOutputSingleParams` (:41-49): the amount and the
limit are named by `amount` and `limit`. -/
def singleParams (amount limit : String) : Abi :=
  .tuple [("tokenIn", address), ("tokenOut", address), ("fee", uint24), ("recipient", address), (amount, uint256), (limit, uint256),
    ("sqrtPriceLimitX96", uint160)]

/-- `IV3SwapRouter.ExactInputParams` (:27-32) and `ExactOutputParams` (:57-62). -/
def pathParams (amount limit : String) : Abi :=
  .tuple [("path", bytes), ("recipient", address), (amount, uint256), (limit, uint256)]

/-- The functions of SwapRouter02 that Lensly reads, each with its selector (checked by `every_selector_is_the_routers`). Swaps are
V3SwapRouter.sol at c696aada; payments are PeripheryPayments(WithFee).sol at v3-periphery 80f26c86 and their Extended forms at
c696aada; multicall is MulticallExtended.sol at c696aada and Multicall.sol at 80f26c86. Every other function (the v2 swaps,
`approveAndCall`, `selfPermit`, `wrapETH`, `pull`, `multicall(bytes32,bytes[])` and the rest) is not read. -/
def specFns : List (Nat × Spec) :=
  -- exactInputSingle, V3SwapRouter.sol :106-129: exactInputInternal(amountIn, recipient, sqrtPriceLimitX96, path tokenIn-fee-tokenOut);
  -- amountIn 0 (CONTRACT_BALANCE) spends the router's balance; amountOut >= amountOutMinimum. A sqrtPriceLimitX96 of 0 is no limit
  -- (:96-98), the one value Lensly reads, left unshown as a default.
  [(0x04e45aaf, ⟨"exactInputSingle", [("params", singleParams "amountIn" "amountOutMinimum")], "SwapRouter02Swap",
      [("selector", "selector"), ("path.tokenIn", "params.tokenIn"), ("path.tokenOut", "params.tokenOut"), ("path.fee", "params.fee"),
       ("recipient", "params.recipient"), ("amount", "params.amountIn"), ("limit", "params.amountOutMinimum"), ("exactIn", "true"),
       ("price limit default", "params.sqrtPriceLimitX96")]⟩),
   -- exactInput, :132-168: the path from its first pool, the last pool pays params.recipient; amountOut >= amountOutMinimum.
   (0xb858183f, ⟨"exactInput", [("params", pathParams "amountIn" "amountOutMinimum")], "SwapRouter02Swap",
      [("selector", "selector"), ("path.path", "params.path"), ("recipient", "params.recipient"), ("amount", "params.amountIn"),
       ("limit", "params.amountOutMinimum"), ("exactIn", "true")]⟩),
   -- exactOutputSingle, :206-223: exactOutputInternal(amountOut, recipient, sqrtPriceLimitX96, path tokenOut-fee-tokenIn);
   -- amountIn <= amountInMaximum; a price limit of 0 is no limit (:190-192, :202).
   (0x5023b4df, ⟨"exactOutputSingle", [("params", singleParams "amountOut" "amountInMaximum")], "SwapRouter02Swap",
      [("selector", "selector"), ("path.tokenIn", "params.tokenIn"), ("path.tokenOut", "params.tokenOut"), ("path.fee", "params.fee"),
       ("recipient", "params.recipient"), ("amount", "params.amountOut"), ("limit", "params.amountInMaximum"), ("exactIn", "false"),
       ("price limit default", "params.sqrtPriceLimitX96")]⟩),
   -- exactOutput, :226-237: exactOutputInternal(amountOut, recipient, 0, path, output first); amountIn <= amountInMaximum.
   (0x09b81346, ⟨"exactOutput", [("params", pathParams "amountOut" "amountInMaximum")], "SwapRouter02Swap",
      [("selector", "selector"), ("path.path", "params.path"), ("recipient", "params.recipient"), ("amount", "params.amountOut"),
       ("limit", "params.amountInMaximum"), ("exactIn", "false")]⟩),
   -- unwrapWETH9(uint256 amountMinimum, address recipient), PeripheryPayments.sol :19-27: all WETH9 to recipient, >= amountMinimum.
   (0x49404b7c, ⟨"unwrapWETH9", [("amountMinimum", uint256), ("recipient", address)], "SwapRouter02Unwrap",
      [("selector", "selector"), ("minimum", "amountMinimum"), ("recipient", "recipient"), ("fee", "no fee")]⟩),
   -- refundETH(), PeripheryPayments.sol :44-46: the router's whole native balance to msg.sender.
   (0x12210e8a, ⟨"refundETH", [], "SwapRouter02Refund", [("selector", "selector")]⟩),
   -- sweepToken(address token, uint256 amountMinimum, address recipient), PeripheryPayments.sol :30-41.
   (0xdf2ab5bb, ⟨"sweepToken", [("token", address), ("amountMinimum", uint256), ("recipient", address)], "SwapRouter02Sweep",
      [("selector", "selector"), ("token", "token"), ("minimum", "amountMinimum"), ("recipient", "recipient"), ("fee", "no fee")]⟩),
   -- sweepToken(address token, uint256 amountMinimum), PeripheryPaymentsExtended.sol :21-23: sweepToken(token, amountMinimum, msg.sender).
   (0xe90a182f, ⟨"sweepToken", [("token", address), ("amountMinimum", uint256)], "SwapRouter02Sweep",
      [("selector", "selector"), ("token", "token"), ("minimum", "amountMinimum"), ("recipient", "msg.sender"), ("fee", "no fee")]⟩),
   -- unwrapWETH9(uint256 amountMinimum), PeripheryPaymentsExtended.sol :11-13: unwrapWETH9(amountMinimum, msg.sender).
   (0x49616997, ⟨"unwrapWETH9", [("amountMinimum", uint256)], "SwapRouter02Unwrap",
      [("selector", "selector"), ("minimum", "amountMinimum"), ("recipient", "msg.sender"), ("fee", "no fee")]⟩),
   -- unwrapWETH9WithFee(uint256 amountMinimum, address recipient, uint256 feeBips, address feeRecipient),
   -- PeripheryPaymentsWithFee.sol :17-34: feeBips of the WETH9 to feeRecipient, the rest to recipient.
   (0x9b2c0a37, ⟨"unwrapWETH9WithFee", [("amountMinimum", uint256), ("recipient", address), ("feeBips", uint256),
        ("feeRecipient", address)], "SwapRouter02Unwrap",
      [("selector", "selector"), ("minimum", "amountMinimum"), ("recipient", "recipient"), ("fee.bips", "feeBips"),
       ("fee.recipient", "feeRecipient")]⟩),
   -- unwrapWETH9WithFee(uint256 amountMinimum, uint256 feeBips, address feeRecipient), PeripheryPaymentsWithFeeExtended.sol :15-21:
   -- unwrapWETH9WithFee(amountMinimum, msg.sender, feeBips, feeRecipient).
   (0xd4ef38de, ⟨"unwrapWETH9WithFee", [("amountMinimum", uint256), ("feeBips", uint256), ("feeRecipient", address)],
      "SwapRouter02Unwrap",
      [("selector", "selector"), ("minimum", "amountMinimum"), ("recipient", "msg.sender"), ("fee.bips", "feeBips"),
       ("fee.recipient", "feeRecipient")]⟩),
   -- sweepTokenWithFee(address token, uint256 amountMinimum, address recipient, uint256 feeBips, address feeRecipient),
   -- PeripheryPaymentsWithFee.sol :37-54.
   (0xe0e189a0, ⟨"sweepTokenWithFee", [("token", address), ("amountMinimum", uint256), ("recipient", address), ("feeBips", uint256),
        ("feeRecipient", address)], "SwapRouter02Sweep",
      [("selector", "selector"), ("token", "token"), ("minimum", "amountMinimum"), ("recipient", "recipient"),
       ("fee.bips", "feeBips"), ("fee.recipient", "feeRecipient")]⟩),
   -- sweepTokenWithFee(address token, uint256 amountMinimum, uint256 feeBips, address feeRecipient),
   -- PeripheryPaymentsWithFeeExtended.sol :24-31: sweepTokenWithFee(token, amountMinimum, msg.sender, feeBips, feeRecipient).
   (0x3068c554, ⟨"sweepTokenWithFee", [("token", address), ("amountMinimum", uint256), ("feeBips", uint256),
        ("feeRecipient", address)], "SwapRouter02Sweep",
      [("selector", "selector"), ("token", "token"), ("minimum", "amountMinimum"), ("recipient", "msg.sender"),
       ("fee.bips", "feeBips"), ("fee.recipient", "feeRecipient")]⟩),
   -- multicall(bytes[] data), Multicall.sol :11-27: delegatecall(data[i]) for each i in order, reverting all if one fails.
   (0xac9650d8, ⟨"multicall", [("data", .array bytes)], "multicall", [("calls", "data[]")]⟩),
   -- multicall(uint256 deadline, bytes[] data), MulticallExtended.sol :14-22: checkDeadline(deadline), then multicall(data); the
   -- deadline is checked by the router before any call runs, so it is left unshown with a caution (an exemption).
   (0x5ae401dc, ⟨"multicall", [("deadline", uint256), ("data", .array bytes)], "multicall",
      [("deadline exempt", "deadline"), ("calls", "data[]")]⟩)]

/-- The router's function for `sel`, for a call made on its own. -/
def spec (sel : Nat) : Option Spec := (specFns.find? (·.1 == sel)).map (·.2)

/-- The router's function for `sel`, for a call inside a multicall. The router runs a multicall there too (its delegatecall to
itself, Multicall.sol :14); Lensly reads none, since no real transaction has one. -/
def specInner (sel : Nat) : Option Spec := (spec sel).filter (·.kind != "multicall")

/-- PeripheryPaymentsWithFee.sol :23 and :44: `require(feeBips > 0 && feeBips <= 100)`. -/
def specFeeAccepted (bips : Nat) : Bool := decide (bips > 0) && decide (bips ≤ 100)

/-- The approved deployment: SwapRouter02 on Ethereum (chain 1) (FS-660 Trusted Base). -/
def specDeployment : Nat × String := (1, "0x68b3465833fb72a70ecdf485e0e4c7bd8665fc45")

/-- The pools that hold code, in one state of the chain: `pools a b fee` when the Uniswap v3 pool of tokens `a` and `b` and fee `fee`,
at the address the router computes for them (`getPool`, V3SwapRouter.sol :32-37: v3-periphery `PoolAddress.computeAddress`, the CREATE2
address of the factory, the sorted tokens and the fee, PoolAddress.sol at 80f26c86 :33-47), holds code. Only the factory deploys there
(v3-core `UniswapV3PoolDeployer.sol` :35, salt `keccak256(abi.encode(token0, token1, fee))`), and `createPool` sorts the two tokens
and requires the lower, `token0`, not to be the zero address (Uniswap/v3-core v1.0.0 e3589b19 `contracts/UniswapV3Factory.sol`
:41-42), so in every state no pool holds the zero address (#2469). Its other rules (two different tokens, an enabled fee) are not
modelled. -/
def specFactoryRule (pools : Nat → Nat → Nat → Bool) : Prop := ∀ a b fee, pools a b fee = true → min a b ≠ 0

/-- Whether the router's calls to the pools of a path revert, the path being its first token `tokenIn` and then each pool's fee and next
token (`hops`), in the order of its bytes: the router calls `swap` on the pool of each hop in turn (`getPool(tokenIn, tokenOut,
fee).swap`, :92 and :186; an exact input in its loop, :143-166, an exact output from `exactOutputInternal`, :213 and :227, and then
from the callback for each next pool, :65-67), unless an earlier call reverts. Finding the pool reverts for a token and itself, as
`PoolAddress.computeAddress` requires the sorted tokens to differ (`require(key.token0 < key.token1)`, PoolAddress.sol at 80f26c86
:34, #2478), and a call to a pool that holds no code reverts: the source compiles with =0.7.6, which checks that the called address
holds code before an external call. -/
def specPoolCallsRevert (pools : Nat → Nat → Nat → Bool) (tokenIn : Nat) : List (Nat × Nat) → Bool
  | [] => false
  | (fee, tokenOut) :: rest => tokenIn == tokenOut || !pools tokenIn tokenOut fee || specPoolCallsRevert pools tokenOut rest

/-- The position of the field `name` in the struct of a swap through one pool (`singleParams`). -/
def specSingleAt (name : String) : Nat :=
  ((List.range 7).find? fun i => (singleParams "amountIn" "amountOutMinimum").nameAt [.at i] == some ("." ++ name)).getD 99

/-- The path of a swap through one pool whose struct holds `p i` at position `i`, as its first token and its one hop:
`tokenIn`-`fee`-`tokenOut` for `exactInputSingle` (:124), `tokenOut`-`fee`-`tokenIn` for `exactOutputSingle` (:217). -/
def specSingleRoute (exactIn : Bool) (p : Nat → Nat) : Nat × List (Nat × Nat) :=
  let tokenIn := p (specSingleAt "tokenIn")
  let tokenOut := p (specSingleAt "tokenOut")
  let fee := p (specSingleAt "fee")
  if exactIn then (tokenIn, [(fee, tokenOut)]) else (tokenOut, [(fee, tokenIn)])

/-- The names the router gives the amount and the limit of an exact input or output (IV3SwapRouter.sol :14-15, :30-31, :45-46,
:60-61). -/
def specAmountNames (exactIn : Bool) : String × String :=
  if exactIn then ("amountIn", "amountOutMinimum") else ("amountOut", "amountInMaximum")

/-- The position of the field `name` in the struct `a` of `n` fields. -/
def specFieldAt (a : Abi) (n : Nat) (name : String) : Nat :=
  ((List.range n).find? fun i => a.nameAt [.at i] == some ("." ++ name)).getD 99

/-- The positions of the amount and the limit in the struct of a swap through one pool, and of a swap through a path. -/
def specSingleAmountAt (exactIn : Bool) : Nat × Nat :=
  let (amount, limit) := specAmountNames exactIn
  (specFieldAt (singleParams amount limit) 7 amount, specFieldAt (singleParams amount limit) 7 limit)
def specPathAmountAt (exactIn : Bool) : Nat × Nat :=
  let (amount, limit) := specAmountNames exactIn
  (specFieldAt (pathParams amount limit) 4 amount, specFieldAt (pathParams amount limit) 4 limit)

/-- The amount a swap passes to its first pool: an exact input of `Constants.CONTRACT_BALANCE`, which is 0 (swap-router-contracts
c696aada `contracts/libraries/Constants.sol` :8), swaps the router's `balanceOf` its first token, `balance` (:114-117, :135-139), and
any other amount is swapped as it is. -/
def specSwapped (exactIn : Bool) (amount balance : Nat) : Nat := if exactIn && amount == 0 then balance else amount

/-- Whether the swap reverts when its input pool asks the router to pay `ask`: `uniswapV3SwapCallback` reverts when the pool asks for
nothing (:51), and an exact output reverts when the pool asks for more than its maximum input `limit` (`require(amountIn <=
params.amountInMaximum)`, :220, where `amountIn` is what its one pool asked, :197-199, and :235, where `amountInCached` is what the
input pool of its path asked, :69). -/
def specCallbackReverts (exactIn : Bool) (limit ask : Nat) : Bool :=
  ask == 0 || (!exactIn && decide (ask > limit))

/-- The first output SwapRouter02 never receives from a Uniswap v3 pool, 2^255 (#2482). The router reads an exact input's output as
`uint256(-(zeroForOne ? amount1 : amount0))` (:102; Solidity 0.7.6, so the minus is unchecked) of the `int256` delta the pool's
`swap` returns, which for an exact input is the pool's `amountCalculated` (Uniswap/v3-core v1.0.0 `contracts/UniswapV3Pool.sol`
:767-769): it starts at 0 and subtracts each step's output (:675), and it stays above -2^213, so the output is below 2^213. Each step's
output is `SqrtPriceMath.getAmount1Delta(…, false)`, `FullMath.mulDiv(liquidity, sqrtRatioBX96 - sqrtRatioAX96, Q96)`, below
2^128 · 2^160 / 2^96 = 2^192, or `getAmount0Delta(…, false)`, at most `(liquidity << 96) / sqrtRatioAX96`, below 2^224 / 2^32 = 2^192
(`contracts/libraries/SqrtPriceMath.sol` :172, :193; `liquidity` is a `uint128`, and every price lies between `TickMath.MIN_SQRT_RATIO`,
4295128739 > 2^32, and `MAX_SQRT_RATIO` < 2^160). Each step of the loop (:641) that does not end it reaches the next tick's price and
moves the tick strictly in the swap's direction (:725), within `MIN_TICK` - 1 to `MAX_TICK` (±887272), so a swap has fewer than 2^21
steps. This bound is a paper argument, TRUSTED with this model; it is far above any pool's real output. -/
def specPoolPayLimit : Nat := 2 ^ 255

/-- Whether the router's minimum check reverts when the last pool of an exact input pays out `out` and its minimum output is `limit`:
`require(amountOut >= params.amountOutMinimum, 'Too little received')` (`exactInputSingle` :128, `exactInput` :167, whose `amountOut`
is the last pool's output, :147-163). An exact output has no such check. -/
def specTooLittleReceived (exactIn : Bool) (limit out : Nat) : Bool := exactIn && decide (out < limit)

/-- Whether a swap of `amount` with limit `limit` along the path `tokenIn`, `hops` reverts when the pools that hold code are `pools`,
the router holds `balance` of the path's first token, the input pool asks it to pay `ask`, and the last pool pays out `out`: the
router casts the swapped amount
(`specSwapped`) with v3-core `SafeCast.toInt256` (exact input `amountIn.toInt256()`, :95; exact output `-amountOut.toInt256()`, :189),
which reverts unless `y < 2**255` (Uniswap/v3-core v1.0.0 `contracts/libraries/SafeCast.sol` :24-27), or the pool reverts on an
amount of 0 (`UniswapV3Pool.sol` :603, `require(amountSpecified != 0, 'AS')`; the minus of an exact output keeps 0 at 0), or a call to
a pool reverts (`specPoolCallsRevert`), or the payment reverts (`specCallbackReverts`); the pool calls the callback on every swap
(`UniswapV3Pool.sol` :776 and :782), or an exact input receives less than its minimum (`specTooLittleReceived`, #2482). Not modelled:
the price limit of a swap through one pool, as Lensly reads only a limit of 0 and shows any other call raw. -/
def specSwapReverts (exactIn : Bool) (pools : Nat → Nat → Nat → Bool) (tokenIn : Nat) (hops : List (Nat × Nat))
    (amount limit balance ask out : Nat) : Bool :=
  !decide (specSwapped exactIn amount balance < 2 ^ 255) || specSwapped exactIn amount balance == 0 ||
    specPoolCallsRevert pools tokenIn hops || specCallbackReverts exactIn limit ask || specTooLittleReceived exactIn limit out

/-! ## The describer: SwapRouterSteps.kt -/

/-- A `RouterEffect` class: its name, its fields in constructor order with their Kotlin types, and whether its constructor is
written one field to a line. -/
structure Effect where
  name : String
  fields : List (String × String)
  multiline : Bool

def swapEffect : Effect := ⟨"SwapRouter02Swap",
  [("selector", "StepValue?"), ("path", "SwapPath"), ("recipient", "StepValue"), ("amount", "StepValue"), ("limit", "StepValue"),
   ("exactIn", "Boolean")], true⟩
def unwrapEffect : Effect := ⟨"SwapRouter02Unwrap",
  [("selector", "StepValue?"), ("minimum", "StepValue"), ("recipient", "StepValue?"), ("fee", "RouterFee?")], false⟩
def sweepEffect : Effect := ⟨"SwapRouter02Sweep",
  [("selector", "StepValue?"), ("token", "StepValue"), ("minimum", "StepValue"), ("recipient", "StepValue?"), ("fee", "RouterFee?")], false⟩
def refundEffect : Effect := ⟨"SwapRouter02Refund", [("selector", "StepValue?")], false⟩

/-- The fields of `SwapPath.OnePool`, `SwapPath.Pools` and `RouterFee`, in constructor order. -/
def onePoolFields : List String := ["tokenIn", "tokenOut", "fee"]
def poolsFields : List String := ["path"]
def feeFields : List String := ["bips", "recipient"]

/-- An argument of an effect, as the Kotlin passes it. -/
inductive Arg where
  /-- `selector`, or `s` in `CALLS`: the selector part of a call inside a multicall, null for a call made on its own. -/
  | sel
  /-- `p[i]`: part `i` of the struct argument, `val p = c.items(0)`. -/
  | item (i : Nat)
  /-- `c.arg(i)`: decoded argument `i`. -/
  | arg (i : Nat)
  /-- `recipient = null`: the message sender. -/
  | sender
  /-- A fee left out: its default, null. -/
  | noFee
  /-- `exactIn`: the flag the `CALLS` entry passes. -/
  | exactIn
  /-- `SwapPath.OnePool(p[a], p[b], p[c])`. -/
  | onePool (a b c : Nat)
  /-- `SwapPath.Pools(p[i])`. -/
  | pools (i : Nat)
  /-- `fee(c.arg(b), c.arg(r))`, which builds `RouterFee(bips, recipient)`. -/
  | fee (b r : Nat)

def itemSrc (i : Nat) : Src := .value [.at 0, .at i]

/-- The fields an argument fills, each with its source: a struct fills its own fields, named `field.part`. -/
def Arg.uses (exactIn : Bool) (field : String) : Arg → List (String × Src)
  | .sel => [(field, .selector)]
  | .item i => [(field, itemSrc i)]
  | .arg i => [(field, .value [.at i])]
  | .sender => [(field, .sender)]
  | .noFee => [(field, .noFee)]
  | .exactIn => [(field, .flag exactIn)]
  | .onePool a b c => (onePoolFields.zip [a, b, c]).map fun (f, i) => (field ++ "." ++ f, itemSrc i)
  | .pools i => (poolsFields.zip [i]).map fun (f, i) => (field ++ "." ++ f, itemSrc i)
  | .fee b r => (feeFields.zip [b, r]).map fun (f, i) => (field ++ "." ++ f, .value [.at i])

/-- `c.apply(RouterEffect.<effect>(<args>))`: the effect's fields, each filled by the argument at its position. -/
def ctorUses (e : Effect) (args : List Arg) (exactIn : Bool) : List (String × Src) :=
  (e.fields.zip args).flatMap fun ((f, _), a) => a.uses exactIn f

/-- `singlePool`: the arguments it passes to `swap`, and the index of the price limit it leaves unshown as a default. -/
def singleArgs : List Arg := [.sel, .onePool 0 1 2, .item 3, .item 4, .item 5, .exactIn]
def priceLimit : Nat := 6

/-- `multiHop`: the arguments it passes to `swap`. -/
def multiArgs : List Arg := [.sel, .pools 0, .item 1, .item 2, .item 3, .exactIn]

/-- The struct values `singlePool` reads as its route's tokens, before anything else: the two tokens of its `SwapPath.OnePool`. -/
def singleTokens : List Nat := match singleArgs.getD 1 .sel with | .onePool a b _ => [a, b] | _ => []

/-- The struct value an argument list passes as the field `field` of the swap effect, `p[i]`, or 99 for none. -/
def itemFor (args : List Arg) (field : String) : Nat :=
  match ((swapEffect.fields.zip args).find? (·.1.1 == field)).map (·.2) with
  | some (Arg.item i) => i
  | _ => 99

/-- The struct values `singlePool` and `multiHop` pass to `reverts` as the amount and the limit: the ones they pass to `swap`. -/
def singleAmount : Nat := itemFor singleArgs "amount"
def singleLimit : Nat := itemFor singleArgs "limit"
def multiAmount : Nat := itemFor multiArgs "amount"
def multiLimit : Nat := itemFor multiArgs "limit"

/-- The tokens of `v3Route`'s route of a path whose first token is `tokenIn` and whose pools' fee and next token are `hops`, in order
(`tokens = arrayListOf(path.addressAt(0))`, then `tokens += path.addressAt(at + FEE_BYTES)` for each pool); `v3Route` reads no path
without a pool (`V3_ONE_POOL_BYTES`), so `hops` is not empty. A token is its 20 bytes as a number, `NATIVE_COIN` being 0. -/
def v3RouteTokens (tokenIn : Nat) (hops : List (Nat × Nat)) : List Nat := tokenIn :: hops.map (·.2)

/-- Whether two tokens next to each other in `tokens` are the same, `tokens.zipWithNext().any { (a, b) -> a == b }`. -/
def sameTokenHop : List Nat → Bool
  | a :: b :: rest => a == b || sameTokenHop (b :: rest)
  | _ => false

/-- Whether a route names a token no pool holds, the zero address, or swaps a token for itself, which no pool does. -/
def noPool (tokens : List Nat) : Bool := tokens.contains 0 || sameTokenHop tokens

/-- `INT256_LIMIT`, 2^`int256Bits`, as the Kotlin writes it. -/
def int256Bits : Nat := 255

/-- An arm of `reverts`' `when`, in order: a route that names `NATIVE_COIN`, the zero address, at any token (#2469); a route with a
hop from a token to itself (#2478); an amount of `INT256_LIMIT` or more; an exact output of 0 (#2478); an exact output whose maximum
input is 0 (#2478); an exact input whose minimum output is `INT256_LIMIT` or more (#2482). An exact input of 0 is not one: it swaps
the router's balance. -/
inductive V3Guard where
  | zeroAddress
  | sameToken
  | int256
  | zeroOutput
  | noMaximum
  | unpayable

/-- The arms of `reverts`' `when`, in order (`revertsText` renders them). -/
def v3Guards : List V3Guard := [.zeroAddress, .sameToken, .int256, .zeroOutput, .noMaximum, .unpayable]

/-- Whether an arm applies to a swap whose route's tokens are `tokens`, of `amount` with limit `limit`. -/
def V3Guard.applies (exactIn : Bool) (tokens : List Nat) (amount limit : Nat) : V3Guard → Bool
  | .zeroAddress => tokens.contains 0
  | .sameToken => sameTokenHop tokens
  | .int256 => decide (amount ≥ 2 ^ int256Bits)
  | .zeroOutput => !exactIn && amount == 0
  | .noMaximum => !exactIn && limit == 0
  | .unpayable => exactIn && decide (limit ≥ 2 ^ int256Bits)

/-- `singlePool`'s and `multiHop`'s refusal, `reverts(...)?.let { return it }`: whether any arm of its `when` applies. -/
def swapRefused (exactIn : Bool) (tokens : List Nat) (amount limit : Nat) : Bool :=
  v3Guards.any (·.applies exactIn tokens amount limit)

/-- The constant each arm refuses with, and its words, which the line of the call shows as its warning. -/
def V3Guard.reason : V3Guard → String × String
  | .zeroAddress => ("ZERO_ADDRESS_POOL",
      "SwapRouter02 cannot swap through a pool with the zero address, which cannot exist, so this call would revert. " ++
      "Its raw input is under Details.")
  | .sameToken => ("SAME_TOKEN_POOL",
      "SwapRouter02 cannot swap a token for itself, which no pool allows, so this call would revert. Its raw input is under Details.")
  | .int256 => ("INT256_AMOUNT",
      "SwapRouter02 cannot swap more than a Uniswap v3 pool can take, so this call would revert. Its raw input is under Details.")
  | .zeroOutput => ("ZERO_AMOUNT", "SwapRouter02 cannot swap an amount of 0, so this call would revert. Its raw input is under Details.")
  | .noMaximum => ("ZERO_MAXIMUM", "This call sets a maximum input of 0, so SwapRouter02 would revert. Its raw input is under Details.")
  | .unpayable => ("UNPAYABLE_MINIMUM",
      "This call asks for more than a Uniswap v3 pool can ever pay out, so SwapRouter02 would revert. Its raw input is under Details.")

/-- The helper each `CALLS` entry calls. -/
inductive Helper where
  | singlePool (exactIn : Bool)
  | multiHop (exactIn : Bool)
  | unwrap (minimum : Nat) (recipient : Option Nat) (fee : Option (Nat × Nat))
  | sweep (token minimum : Nat) (recipient : Option Nat) (fee : Option (Nat × Nat))
  | refund

def recipientArg : Option Nat → Arg
  | some i => .arg i
  | none => .sender

def feeArg : Option (Nat × Nat) → Arg
  | some (b, r) => .fee b r
  | none => .noFee

def Helper.kind : Helper → String
  | .singlePool _ | .multiHop _ => swapEffect.name
  | .unwrap .. => unwrapEffect.name
  | .sweep .. => sweepEffect.name
  | .refund => refundEffect.name

def Helper.uses : Helper → List (String × Src)
  | .singlePool b => ctorUses swapEffect singleArgs b ++ [("price limit default", itemSrc priceLimit)]
  | .multiHop b => ctorUses swapEffect multiArgs b
  | .unwrap m r f => ctorUses unwrapEffect [.sel, .arg m, recipientArg r, feeArg f] false
  | .sweep t m r f => ctorUses sweepEffect [.sel, .arg t, .arg m, recipientArg r, feeArg f] false
  | .refund => ctorUses refundEffect [.sel] false

/-- An ABI type as `CALLS` writes it: a literal, or the struct constant `SINGLE` or `PATH`. -/
inductive KType where
  | lit (t : String)
  | single
  | path

/-- The Kotlin constants `SINGLE` and `PATH`. -/
def singleType : String := "(address,address,uint24,address,uint256,uint256,uint160)"
def pathType : String := "(bytes,address,uint256,uint256)"

def KType.type : KType → String
  | .lit t => t
  | .single => singleType
  | .path => pathType

/-- How the entry is laid out in the Kotlin source. -/
inductive Style where
  /-- `"sel" to Call("sig", params(...)) { c, s -> body },` -/
  | oneLine
  /-- the body on its own line -/
  | bodyBelow
  /-- the signature and layout each on their own line -/
  | callBelow

/-- A `CALLS` entry: the selector, the signature's function name and argument types, the layout (each label and type), the helper,
and the layout of its text. -/
structure Call where
  sel : Nat
  name : String
  sig : List KType
  layout : List (String × KType)
  helper : Helper
  style : Style

def Call.signature (c : Call) : String := c.name ++ "(" ++ ",".intercalate (c.sig.map KType.type) ++ ")"

def Call.model (c : Call) : Model := ⟨c.signature, c.layout.map fun (n, t) => (n, t.type), c.helper.kind, c.helper.uses⟩

def u256 : KType := .lit "uint256"
def addr : KType := .lit "address"

/-- `CALLS`, in order. -/
def calls : List Call :=
  [⟨0x04e45aaf, "exactInputSingle", [.single], [("params", .single)], .singlePool true, .oneLine⟩,
   ⟨0xb858183f, "exactInput", [.path], [("params", .path)], .multiHop true, .oneLine⟩,
   ⟨0x5023b4df, "exactOutputSingle", [.single], [("params", .single)], .singlePool false, .oneLine⟩,
   ⟨0x09b81346, "exactOutput", [.path], [("params", .path)], .multiHop false, .oneLine⟩,
   ⟨0x49404b7c, "unwrapWETH9", [u256, addr], [("amountMinimum", u256), ("recipient", addr)], .unwrap 0 (some 1) none, .bodyBelow⟩,
   ⟨0x12210e8a, "refundETH", [], [], .refund, .oneLine⟩,
   ⟨0xdf2ab5bb, "sweepToken", [addr, u256, addr], [("token", addr), ("amountMinimum", u256), ("recipient", addr)],
     .sweep 0 1 (some 2) none, .callBelow⟩,
   ⟨0xe90a182f, "sweepToken", [addr, u256], [("token", addr), ("amountMinimum", u256)], .sweep 0 1 none none, .bodyBelow⟩,
   ⟨0x49616997, "unwrapWETH9", [u256], [("amountMinimum", u256)], .unwrap 0 none none, .bodyBelow⟩,
   ⟨0x9b2c0a37, "unwrapWETH9WithFee", [u256, addr, u256, addr],
     [("amountMinimum", u256), ("recipient", addr), ("feeBips", u256), ("feeRecipient", addr)], .unwrap 0 (some 1) (some (2, 3)),
     .callBelow⟩,
   ⟨0xd4ef38de, "unwrapWETH9WithFee", [u256, u256, addr], [("amountMinimum", u256), ("feeBips", u256), ("feeRecipient", addr)],
     .unwrap 0 none (some (1, 2)), .callBelow⟩,
   ⟨0xe0e189a0, "sweepTokenWithFee", [addr, u256, addr, u256, addr],
     [("token", addr), ("amountMinimum", u256), ("recipient", addr), ("feeBips", u256), ("feeRecipient", addr)],
     .sweep 0 1 (some 2) (some (3, 4)), .callBelow⟩,
   ⟨0x3068c554, "sweepTokenWithFee", [addr, u256, u256, addr],
     [("token", addr), ("amountMinimum", u256), ("feeBips", u256), ("feeRecipient", addr)], .sweep 0 1 none (some (2, 3)),
     .callBelow⟩]

/-- The multicall arms of `describe`: the selector, the signature's argument types, the index of the deadline it exempts, if any,
and the index of the calls. -/
structure Multicall where
  sel : Nat
  types : List String
  deadline : Option Nat
  items : Nat

def multicall : Multicall := ⟨0xac9650d8, ["bytes[]"], none, 0⟩
def multicallDeadline : Multicall := ⟨0x5ae401dc, ["uint256", "bytes[]"], some 0, 1⟩

def Multicall.signature (m : Multicall) : String := "multicall(" ++ ",".intercalate m.types ++ ")"

def Multicall.model (m : Multicall) : Model :=
  ⟨m.signature, m.types.map ("", ·), "multicall",
   (m.deadline.map fun i => [("deadline exempt", Src.value [.at i])]).getD [] ++ [("calls", .value [.at m.items, .each])]⟩

def modelCall (sel : Nat) : Option Model := (calls.find? (·.sel == sel)).map Call.model

/-- `describe`, for a call made on its own: the multicall arms first, then `CALLS`. -/
def model (sel : Nat) : Option Model :=
  if sel == multicall.sel then some multicall.model
  else if sel == multicallDeadline.sel then some multicallDeadline.model
  else modelCall sel

/-- `callStep`, for a call inside a multicall: a multicall is not read, then `CALLS`. -/
def modelInner (sel : Nat) : Option Model :=
  if sel == multicall.sel || sel == multicallDeadline.sel then none else modelCall sel

/-- A statement of the line of a call Lensly cannot read: words, the item's raw bytes (`Display.Hex`), a warning, the reasons of the
describer's refusal as warnings or else one warning (#2469), or the call's own check (`unreadCommand(selector)`, #2425). -/
inductive Stmt where
  | text (words : String)
  | raw
  | warning (words : String)
  | reasons (words : String)
  | check

/-- The steps a describer makes (`Step`), as far as the review's checks read them: a line with the unread calls it names, an action that
could not be read, or a batch of steps. -/
inductive Step where
  | line (unread : List String)
  | unread
  | batch (items : List Step)

/-- A function of one line, for a call Lensly cannot read: its name and its statements. -/
structure RawLine where
  fn : String
  stmts : List Stmt

/-- The phrase the check of an unread router call names, as `unknown` and `unreadable` write it (`router call $selector`). -/
def checkPhrase (selector : String) : String := "router call " ++ selector

/-- The unread calls the line names, when it is called with `selector`. -/
def RawLine.checks (l : RawLine) (selector : String) : List String := l.stmts.flatMap fun | .check => [checkPhrase selector] | _ => []

def RawLine.step (l : RawLine) (selector : String) : Step := .line (l.checks selector)

/-- `unknown` and `unreadable`. -/
def unknown : RawLine := ⟨"unknown", [.text "Unknown router call $selector: raw input ", .raw,
  .warning "Lensly cannot read router call $selector in this multicall. Its raw input is under Details.", .check]⟩
def unreadable : RawLine := ⟨"unreadable", [.text "Router call $selector could not be read: raw input ", .raw,
  .reasons "Lensly cannot read the input of router call $selector. Its raw input is under Details.", .check]⟩

def selectorBytes : Nat := 4

/-- The first four bytes of a call, as a number. -/
def selectorOfCall (input : List Nat) : Nat := (input.take selectorBytes).foldl (fun n b => 256 * n + b) 0

/-- The selector as its check names it: 0x and the hex of the first four bytes, or 0x alone for a call too short to have one. -/
def label (hex : List Nat → String) (input : List Nat) : String :=
  if input.length < selectorBytes then "0x" else "0x" ++ hex (input.take selectorBytes)

/-- `callStep`: the step of a call inside a multicall. `described` is what the call's arguments read as, none when they do not decode or
its describer refuses them (a `Step.Unread`, whose reasons the line warns with); `hex` is `toHex`. -/
def callStep (hex : List Nat → String) (input : List Nat) (described : Option Step) : Step :=
  if input.length < selectorBytes then unreadable.step "0x"
  else
    let selector := "0x" ++ hex (input.take selectorBytes)
    if selectorOfCall input == multicall.sel || selectorOfCall input == multicallDeadline.sel then unreadable.step selector
    else match modelCall (selectorOfCall input) with
      | none => unknown.step selector
      | some _ => described.getD (unreadable.step selector)

/-- Whether Lensly reads a call inside a multicall: it has a selector, the router's function for it is one Lensly reads there, and its
arguments read. -/
def isRead (input : List Nat) (described : Option Step) : Bool :=
  decide (selectorBytes ≤ input.length) && (specInner (selectorOfCall input)).isSome && described.isSome

/-- A comparison, as the Kotlin writes it. -/
inductive Cmp where
  | gt
  | ge
  | lt
  | le

def Cmp.holds : Cmp → Nat → Nat → Bool
  | .gt, a, b => decide (a > b)
  | .ge, a, b => decide (a ≥ b)
  | .lt, a, b => decide (a < b)
  | .le, a, b => decide (a ≤ b)

/-- `BigInteger.signum` of a decoded word, which is not negative. -/
def signum (bips : Nat) : Nat := if bips = 0 then 0 else 1

/-- The gate of `fee`: how it compares the sign of the bips with 0, and the bips with `MAX_FEE_BIPS`, which is `max`. -/
structure FeeGate where
  sign : Cmp
  bound : Cmp
  max : Nat

def feeGate : FeeGate := ⟨.gt, .le, 100⟩

/-- Whether `fee` reads a fee of `bips`. -/
def FeeGate.reads (g : FeeGate) (bips : Nat) : Bool := g.sign.holds (signum bips) 0 && g.bound.holds bips g.max

def deployment : Nat × String := (1, "0x68b3465833fb72a70ecdf485e0e4c7bd8665fc45")

/-! ## The theorems -/

/-- Every selector the two sides name. -/
def keys : List Nat := [multicall.sel, multicallDeadline.sel] ++ calls.map (·.sel) ++ specFns.map (·.1)

theorem every_selector_is_the_routers : specFns.all (fun (sel, s) => selectorOf s.signature == sel) = true := by
  decide +kernel

theorem the_calls_have_distinct_selectors :
    ((calls.map (·.sel)).Nodup ∧ multicall.sel ∉ calls.map (·.sel) ∧ multicallDeadline.sel ∉ calls.map (·.sel)) ∧
      (specFns.map (·.1)).Nodup := by
  decide

theorem agree_on_keys : ∀ sel ∈ keys, agree (model sel) (spec sel) = true ∧ agree (modelInner sel) (specInner sel) = true := by
  decide

theorem none_off_keys (sel : Nat) (h : sel ∉ keys) :
    model sel = none ∧ modelInner sel = none ∧ spec sel = none ∧ specInner sel = none := by
  have hc : calls.find? (·.sel == sel) = none := List.find?_eq_none.2 fun c hc he => h <| by
    simp only [keys, List.mem_append]; exact .inl (.inr (List.mem_map.2 ⟨c, hc, by simpa using he⟩))
  have hs : specFns.find? (·.1 == sel) = none := List.find?_eq_none.2 fun f hf he => h <| by
    simp only [keys, List.mem_append]; exact .inr (List.mem_map.2 ⟨f, hf, by simpa using he⟩)
  have h1 : (sel == multicall.sel) = false := by
    simp only [beq_eq_false_iff_ne]; intro e; exact h (by simp [keys, e])
  have h2 : (sel == multicallDeadline.sel) = false := by
    simp only [beq_eq_false_iff_ne]; intro e; exact h (by simp [keys, e])
  simp [model, modelInner, modelCall, spec, specInner, hc, hs, h1, h2]

/-- The choice the describer makes for a call made on its own with selector `sel` is the router's. -/
theorem every_call_chooses_the_routers_effect : ∀ sel, agree (model sel) (spec sel) = true := by
  intro sel
  by_cases h : sel ∈ keys
  · exact (agree_on_keys sel h).1
  · obtain ⟨hm, -, hs, -⟩ := none_off_keys sel h
    rw [hm, hs]; rfl

/-- The choice the describer makes for a call inside a multicall with selector `sel` is the router's. -/
theorem every_call_in_a_multicall_chooses_the_routers_effect : ∀ sel, agree (modelInner sel) (specInner sel) = true := by
  intro sel
  by_cases h : sel ∈ keys
  · exact (agree_on_keys sel h).2
  · obtain ⟨-, hm, -, hs⟩ := none_off_keys sel h
    rw [hm, hs]; rfl

/-- The describer reads a fee exactly when the router accepts its bips, for every value: any other call with a fee is not read. -/
theorem the_fee_gate_is_the_routers (bips : Nat) : feeGate.reads bips = specFeeAccepted bips := by
  by_cases h : bips = 0
  · subst h; rfl
  · have : 0 < bips := by omega
    simp [FeeGate.reads, feeGate, Cmp.holds, signum, specFeeAccepted, h, this]

theorem the_deployment_is_the_approved_one : deployment = specDeployment := rfl

/-! ## A call Lensly cannot read has its own check, which must be ticked before signing (#2425) -/

theorem agree_isSome {m : Option Model} {s : Option Spec} (h : agree m s = true) : m.isSome = s.isSome := by
  cases m <;> cases s <;> simp_all [agree]

/-- Every call inside a multicall that Lensly cannot read (too short, a multicall, a function Lensly does not read, or arguments it cannot
read) shows a line that names the call for its own check, and every other call shows the step its arguments read as. -/
theorem every_call_lensly_cannot_read_has_its_check (hex : List Nat → String) (input : List Nat) (described : Option Step) :
    if isRead input described then some (callStep hex input described) = described
    else callStep hex input described = .line [checkPhrase (label hex input)] := by
  have hs := agree_isSome (every_call_in_a_multicall_chooses_the_routers_effect (selectorOfCall input))
  by_cases hl : input.length < selectorBytes
  · have : ¬ selectorBytes ≤ input.length := by omega
    simp [isRead, callStep, label, hl, this, RawLine.step, RawLine.checks, unreadable]
  · have hl' : selectorBytes ≤ input.length := by omega
    by_cases hm : (selectorOfCall input == multicall.sel || selectorOfCall input == multicallDeadline.sel) = true
    · have : (specInner (selectorOfCall input)).isSome = false := by rw [← hs]; simp [modelInner, hm]
      simp only [isRead, callStep, label, hl, hl', hm, this]
      simp [RawLine.step, RawLine.checks, unreadable]
    · have hi : modelInner (selectorOfCall input) = modelCall (selectorOfCall input) := by simp only [modelInner, hm]; rfl
      have hm' : (selectorOfCall input == multicall.sel || selectorOfCall input == multicallDeadline.sel) = false := by simpa using hm
      rw [hi] at hs
      cases hc : modelCall (selectorOfCall input) <;> rw [hc] at hs <;> cases described <;>
        simp only [isRead, callStep, label, hl, hl', hm', hc, ← hs] <;> simp [RawLine.step, RawLine.checks, unreadable, unknown]

/-! ### From the line to the owner's tick: CallSteps.kt, EvmReview.kt and Approval.kt -/

/-- `leavesOf`: the lines and unread actions of a step, in order. -/
def leavesOf : Step → List Step
  | .batch items => go items
  | s => [s]
where
  go : List Step → List Step
    | [] => []
    | s :: rest => leavesOf s ++ go rest

/-- `CallSteps.unreadCommands`. -/
def unreadCommands (s : Step) : List String := (leavesOf s).flatMap fun | .line unread => unread | _ => []

/-- A warning of the review: whether it stops signing whatever is ticked (`stopsSigning`), and its check, if it has one. -/
structure Warning where
  stops : Bool
  acknowledge : Option String

/-- `ACK_WHITELIST`, and `unreadCommandAck` up to the check's phrase and after it. -/
def ackWhitelist : String := "I have read what this call is approved to do."
def ackBefore : String := "I understand Lensly cannot read "
def ackAfter : String := "."
def unreadAck (phrase : String) : String := ackBefore ++ phrase ++ ackAfter

/-- The steps the review holds for a call (`ShownSteps.of`): the describer's, when the island accepts them (`accepted`), or none, when the
call is UNREADABLE, whose one line names no unread call. -/
def shownUnread (accepted : Bool) (s : Step) : List String := if accepted then unreadCommands s else []

/-- `approvedWarnings`: the checks of the call's unread commands, with the whitelist's check when no step is described. The other warnings,
which are not modelled, come between (`others`). -/
def approvedWarnings (described : Bool) (others : List Warning) (unread : List String) : List Warning :=
  (if described then [] else [⟨false, some ackWhitelist⟩]) ++ others ++ unread.map fun c => ⟨false, some (unreadAck c)⟩

/-- `checkLabels`, and `Approval.of`: no approval while a warning stops signing or a check is not ticked. -/
def checkLabels (warnings : List Warning) : List String := (warnings.filterMap (·.acknowledge)).eraseDups
def approved (warnings : List Warning) (ticked : List String) : Bool :=
  !warnings.any (·.stops) && (checkLabels warnings).all (ticked.contains ·)

theorem ticked_of_approved {warnings : List Warning} {ticked : List String} {w : Warning} {a : String}
    (h : approved warnings ticked = true) (hw : w ∈ warnings) (ha : w.acknowledge = some a) : a ∈ ticked := by
  simp only [approved, checkLabels, Bool.and_eq_true, List.all_eq_true] at h
  have := h.2 a (List.mem_eraseDups.2 (List.mem_filterMap.2 ⟨w, hw, ha⟩))
  simpa using this

theorem mem_leaves {t : Step} : ∀ {items : List Step} {s : Step}, s ∈ items → t ∈ leavesOf s → t ∈ leavesOf (.batch items)
  | _ :: _, _, .head _, h => by simp only [leavesOf, leavesOf.go, List.mem_append]; exact .inl h
  | _ :: _, _, .tail _ hm, h => by
    have := mem_leaves hm h
    simp only [leavesOf] at this
    simp only [leavesOf, leavesOf.go, List.mem_append]; exact .inr this

/-- A SwapRouter02 multicall (any number of calls, any bytes, whatever each reads as) is approved for signing only when the owner ticked the
check of every call in it that Lensly cannot read, or, when the island refuses its steps, the check that Lensly cannot read the whole call.
`before`, `others` and `after` are the review's other warnings. -/
theorem no_approval_without_the_check_of_every_unread_call (hex : List Nat → String) (calls : List (List Nat × Option Step))
    (accepted : Bool) (before others after : List Warning) (ticked : List String)
    (h : approved (before ++ approvedWarnings accepted others
      (shownUnread accepted (.batch (calls.map fun (input, described) => callStep hex input described))) ++ after) ticked = true) :
    (accepted = true → ∀ c ∈ calls, isRead c.1 c.2 = false → unreadAck (checkPhrase (label hex c.1)) ∈ ticked) ∧
      (accepted = false → ackWhitelist ∈ ticked) := by
  constructor
  · rintro rfl c hc hr
    have hstep := every_call_lensly_cannot_read_has_its_check hex c.1 c.2
    simp only [hr] at hstep
    refine ticked_of_approved h (w := ⟨false, some (unreadAck (checkPhrase (label hex c.1)))⟩) ?_ rfl
    have hleaf : Step.line [checkPhrase (label hex c.1)] ∈ leavesOf (.batch (calls.map fun (input, described) => callStep hex input described)) := by
      refine mem_leaves (List.mem_map.2 ⟨c, hc, rfl⟩) ?_
      show _ ∈ leavesOf (callStep hex c.1 c.2)
      rw [show callStep hex c.1 c.2 = _ from hstep]
      simp [leavesOf]
    have hu : checkPhrase (label hex c.1) ∈ shownUnread true (.batch (calls.map fun (input, described) => callStep hex input described)) := by
      simp only [shownUnread, unreadCommands, ite_true, List.mem_flatMap]
      exact ⟨_, hleaf, by simp⟩
    simp only [approvedWarnings, List.mem_append, List.mem_map]
    exact .inl (.inr (.inr ⟨_, hu, rfl⟩))
  · rintro rfl
    refine ticked_of_approved h (w := ⟨false, some ackWhitelist⟩) ?_ rfl
    simp [approvedWarnings]

/-! ## What pays a swap, and what its line says pays it (#2426, #2441) -/

/-- Whose token pays the pool when the router's ETH does not: the router's, or the message sender's. -/
inductive Payer where
  | router
  | caller

/-- The coin that pays the pool: the router's ETH, or the input token of a payer. -/
inductive Coin where
  | native
  | token (payer : Payer)

/-- The payer V3SwapRouter.sol (c696aada) names for a swap's first payment: an exact input of CONTRACT_BALANCE (0, Constants.sol :8) pays
from the router, and any other from the message sender (:125 and :141); an exact output pays from the message sender (:217 and :231). -/
def specPayer (exactIn : Bool) (amount : Nat) : Payer := if exactIn && amount == 0 then .router else .caller

/-- PeripheryPayments.sol :52-69 (v3-periphery 80f26c86) `pay(token, payer, recipient, value)`, which the swap callback calls for an exact
input (V3SwapRouter.sol :62) and for the last pool of an exact output, its input token (:71; its other pools pay each other): `token ==
WETH9 && address(this).balance >= value` wraps and pays `value` of the router's ETH, whoever the payer is (:58-61), and otherwise the
payer's token pays (:62-67). -/
def pays (isWeth : Bool) (payer : Payer) (ethHeld value : Nat) : Coin :=
  if isWeth && decide (value ≤ ethHeld) then .native else .token payer

/-- A condition of `val wrapped` in `StepCall.apply`: the swap's input is WETH, or the router log holds ETH the calls may leave there
(`mayHoldEth`). -/
inductive Cond where
  | isWeth
  | ethPresent

def wrappedConds : List Cond := [.isWeth, .ethPresent]

def Cond.holds (isWeth ethPresent : Bool) : Cond → Bool
  | .isWeth => isWeth
  | .ethPresent => ethPresent

def wrapped (isWeth ethPresent : Bool) : Bool := wrappedConds.all (Cond.holds isWeth ethPresent)

/-- `SwapRouter02Swap.allIn`. -/
def allIn (exactIn : Bool) (amount : Nat) : Bool := exactIn && amount == 0

/-- A condition of the words that name the ETH, in `SwapRouter02Swap.line`. -/
inductive LineCond where
  | wrapped
  | allIn
  | exactIn

def LineCond.holds (wrapped allIn exactIn : Bool) : LineCond → Bool
  | .wrapped => wrapped
  | .allIn => allIn
  | .exactIn => exactIn

def clauseConds : List LineCond := [.wrapped]

/-- What the line says pays the swap: the token `payer` holds ("all WETH the router holds", or an amount, which the caller pays), and, with
`native`, the router's native coin instead when it "holds enough". -/
structure Payers where
  native : Bool
  payer : Payer

/-- The line of a swap of `amount`, given the `wrapped` that `StepCall.apply` passes it. -/
def payersOf (exactIn : Bool) (amount : Nat) (wrapped : Bool) : Payers :=
  ⟨clauseConds.all (LineCond.holds wrapped (allIn exactIn amount) exactIn), if allIn exactIn amount then .router else .caller⟩

/-- The coin the line says pays, when the router holds `ethHeld` and the pool asks for `value`. -/
def Payers.says (p : Payers) (ethHeld value : Nat) : Coin := if p.native && decide (value ≤ ethHeld) then .native else .token p.payer

/-- The line of a SwapRouter02 swap says what pays it: for an exact input or output of every amount (an exact input of zero is all the
router holds), every input token, every balance of ETH the router log accounts for (one it does not hold is zero, FS-660 POST-5 and POST-6)
and every positive amount the pool asks for (the swap callback requires one, V3SwapRouter.sol :51). -/
theorem the_line_says_what_pays_the_swap (exactIn isWeth ethPresent : Bool) (amount ethHeld value : Nat)
    (hlog : ethPresent = false → ethHeld = 0) (hvalue : 0 < value) :
    (payersOf exactIn amount (wrapped isWeth ethPresent)).says ethHeld value = pays isWeth (specPayer exactIn amount) ethHeld value := by
  have hnone : ethPresent = false → ¬ value ≤ ethHeld := fun h => by have := hlog h; omega
  cases isWeth <;> cases ethPresent <;>
    simp_all [payersOf, Payers.says, pays, specPayer, allIn, wrapped, wrappedConds, clauseConds, Cond.holds, LineCond.holds]

/-- It names the ETH only where the ETH can pay: with none in the router log, or another token, the line is unchanged. -/
theorem the_line_names_eth_only_where_it_can_pay (exactIn isWeth ethPresent : Bool) (amount : Nat) :
    (payersOf exactIn amount (wrapped isWeth ethPresent)).native = true ↔
      ethPresent = true ∧ ∃ ethHeld value, 0 < value ∧ pays isWeth (specPayer exactIn amount) ethHeld value = .native := by
  cases isWeth <;> cases ethPresent <;>
    simp [payersOf, pays, wrapped, wrappedConds, clauseConds, Cond.holds, LineCond.holds]
  exact ⟨1, 1, by omega, by omega⟩

/-! ## A multicall's steps: one step per call, in order (#2564) -/

/-- `Step.Batch.each(values, describe)`, pinned in Step.kt: `Batch(values.mapIndexed(describe))`, whose item `i` is `describe` of index
`i` and item `i` of `values` (Kotlin's `mapIndexed`, trusted). -/
def each {V S : Type} (values : List V) (describe : Nat → V → S) : List S := values.mapIdx describe

/-- The steps `multicall(call, items)` makes, pinned whole: `none` for no calls (its line "No calls: the router does nothing"), and
otherwise `Step.Batch.each(items) { _, item -> callStep(call, item) }`, with `callStep` the step of one call. `items` is
`call.items(m.items)` in the multicall arm of `describe` (pinned by `describeArmsText`), the router's `data` argument by
`every_call_chooses_the_routers_effect`. -/
def multicallSteps {V S : Type} (callStep : V → S) (items : List V) : Option (List S) :=
  if items.isEmpty then none else some (each items fun _ item => callStep item)

/-- A multicall of one call or more is a batch, and a multicall of none is its line. -/
theorem multicallSteps_isSome {V S : Type} (callStep : V → S) (items : List V) :
    (multicallSteps callStep items).isSome = !items.isEmpty := by
  cases items <;> simp [multicallSteps]

/-- The batch has one step per call of the multicall. -/
theorem multicallSteps_length {V S : Type} (callStep : V → S) {items : List V} {steps : List S}
    (h : multicallSteps callStep items = some steps) : steps.length = items.length := by
  unfold multicallSteps at h
  split at h
  · cases h
  · cases h; simp [each]

/-- Step `i` of the batch is the step of call `i`, at every index the multicall has a call for. -/
theorem multicallSteps_by_index {V S : Type} (callStep : V → S) {items : List V} {steps : List S}
    (h : multicallSteps callStep items = some steps) {i : Nat} (hi : i < items.length) :
    steps[i]? = some (callStep items[i]) := by
  unfold multicallSteps at h
  split at h
  · cases h
  · cases h; simp [each, List.getElem?_eq_getElem hi]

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

def KType.sigText : KType → String
  | .lit t => t
  | .single => "$SINGLE"
  | .path => "$PATH"

def KType.paramText : KType → String
  | .lit t => s!"\"{t}\""
  | .single => "SINGLE"
  | .path => "PATH"

def Call.sigText (c : Call) : String := c.name ++ "(" ++ ",".intercalate (c.sig.map KType.sigText) ++ ")"

def Call.layoutText (c : Call) : String :=
  if c.layout.isEmpty then "emptyList()"
  else "params(" ++ ", ".intercalate (c.layout.map fun (n, t) => s!"\"{n}\" to {t.paramText}") ++ ")"

def argText (i : Nat) : String := s!"c.arg({i})"

/-- A payment helper's call: its leading arguments, then the recipient and the fee, named once the recipient is left null. -/
def paymentText (fn : String) (lead : List Nat) (recipient : Option Nat) (fee : Option (Nat × Nat)) : String :=
  let head := ["c", "s"] ++ lead.map argText
  let rest := match recipient, fee with
    | some r, none => [argText r]
    | some r, some _ => [argText r, "it"]
    | none, none => ["recipient = null"]
    | none, some _ => ["recipient = null", "fee = it"]
  let inner := s!"{fn}(" ++ ", ".intercalate (head ++ rest) ++ ")"
  match fee with
  | some (b, r) => s!"fee({argText b}, {argText r})?.let \{ {inner} }"
  | none => inner

def Helper.text : Helper → String
  | .singlePool b => s!"singlePool(c, s, exactIn = {b})"
  | .multiHop b => s!"multiHop(c, s, exactIn = {b})"
  | .unwrap m r f => paymentText "unwrapWeth" [m] r f
  | .sweep t m r f => paymentText "sweepToken" [t, m] r f
  | .refund => s!"c.apply(RouterEffect.{refundEffect.name}(s))"

def Call.text (c : Call) : String :=
  let key := s!"        \"{hex8 c.sel}\" to "
  match c.style with
  | .oneLine => key ++ s!"Call(\"{c.sigText}\", {c.layoutText}) \{ c, s -> {c.helper.text} },\n"
  | .bodyBelow => key ++ s!"Call(\"{c.sigText}\", {c.layoutText}) \{ c, s ->\n            {c.helper.text}\n        },\n"
  | .callBelow => key ++ s!"Call(\n            \"{c.sigText}\",\n            {c.layoutText},\n        ) \{ c, s -> {c.helper.text} },\n"

def callsText : String := "    private val CALLS: Map<String, Call> = mapOf(\n" ++ String.join (calls.map Call.text) ++ "    )"

def Arg.kotlin : Arg → String
  | .sel => "selector"
  | .item i => s!"p[{i}]"
  | .arg i => argText i
  | .sender => "null"
  | .noFee => "null"
  | .exactIn => "exactIn"
  | .onePool a b c => s!"SwapPath.OnePool(p[{a}], p[{b}], p[{c}])"
  | .pools i => s!"SwapPath.Pools(p[{i}])"
  | .fee b r => s!"fee({argText b}, {argText r})"

def swapCallText (args : List Arg) : String := "swap(c, " ++ ", ".intercalate (args.map Arg.kotlin) ++ ")"

def feeIndex : Nat := match singleArgs.getD 1 .sel with | .onePool _ _ f => f | _ => 99
def pathIndex : Nat := match multiArgs.getD 1 .sel with | .pools i => i | _ => 99

def singlePoolText : String :=
  "    private fun singlePool(c: StepCall, selector: StepValue?, exactIn: Boolean): Step? {\n" ++
  "        val p = c.items(0)\n" ++
  "        reverts(listOf(" ++ ", ".intercalate (singleTokens.map fun i => s!"p[{i}].peekAddress()") ++
  s!"), p[{singleAmount}], p[{singleLimit}], exactIn)?.let \{ return it }\n" ++
  s!"        if (p[{priceLimit}].peekWord().signum() != 0) return null\n" ++
  "        // A pool fee is a uint24, so a larger value is not a fee the pool can have.\n" ++
  s!"        if (p[{feeIndex}].peekWord().bitLength() > UINT24_BITS) return null\n" ++
  s!"        p[{priceLimit}].unshownAsDefault(Default.PRICE_LIMIT_ZERO, c)\n" ++
  s!"        return {swapCallText singleArgs}\n    }"

def multiHopText : String :=
  "    private fun multiHop(c: StepCall, selector: StepValue?, exactIn: Boolean): Step? {\n" ++
  "        val p = c.items(0)\n" ++
  s!"        val route = v3Route(p[{pathIndex}].peekBytes()) ?: return null\n" ++
  s!"        reverts(route.tokens, p[{multiAmount}], p[{multiLimit}], exactIn)?.let \{ return it }\n" ++
  s!"        return {swapCallText multiArgs}\n    }"

def V3Guard.kotlin : V3Guard → String
  | .zeroAddress => "NATIVE_COIN in tokens"
  | .sameToken => "tokens.zipWithNext().any { (a, b) -> a == b }"
  | .int256 => "amount.peekWord() >= INT256_LIMIT"
  | .zeroOutput => "!exactIn && amount.peekWord().signum() == 0"
  | .noMaximum => "!exactIn && limit.peekWord().signum() == 0"
  | .unpayable => "exactIn && limit.peekWord() >= INT256_LIMIT"

/-- The whole of `reverts`, rendered from the arms in order, each with the constant it refuses with. -/
def revertsText : String :=
  "    private fun reverts(tokens: List<String>, amount: StepValue, limit: StepValue, exactIn: Boolean): Step.Unread? = when {\n" ++
  String.join (v3Guards.map fun g => "        " ++ g.kotlin ++ " -> " ++ g.reason.1 ++ "\n") ++
  "        else -> null\n    }?.let { Step.Unread(listOf(it)) }"

def ctorText (e : Effect) : String := s!"c.apply(RouterEffect.{e.name}(" ++ ", ".intercalate (e.fields.map (·.1)) ++ "))"

/-- `swap`, `unwrapWeth` and `sweepToken` pass their parameters, named and ordered as the effect's fields, to its constructor. -/
def swapText : String :=
  "    private fun swap(\n        c: StepCall,\n" ++ String.join (swapEffect.fields.map fun (n, t) => s!"        {n}: {t},\n") ++
  s!"    ): Step = {ctorText swapEffect}"

def paymentHelperText (fn : String) (e : Effect) : String :=
  s!"    private fun {fn}(c: StepCall, " ++
  ", ".intercalate (e.fields.map fun (n, t) => if n == "fee" then s!"{n}: {t} = null" else s!"{n}: {t}") ++
  s!"): Step =\n        {ctorText e}"

def Cmp.kotlin : Cmp → String
  | .gt => ">"
  | .ge => ">="
  | .lt => "<"
  | .le => "<="

def feeText : String :=
  s!"    private fun fee(bips: StepValue, recipient: StepValue): RouterFee? =\n" ++
  s!"        RouterFee({", ".intercalate feeFields}).takeIf \{ bips.peekWord().signum() {feeGate.sign.kotlin} 0 && " ++
  s!"bips.peekWord() {feeGate.bound.kotlin} MAX_FEE_BIPS }"

def multicallArmText (m : Multicall) (name : String) : String :=
  match m.deadline with
  | none => s!"            {name} -> if (signature == {name}_SIGNATURE) multicall(call, call.items({m.items})) else null\n"
  | some d =>
    s!"            {name} -> if (signature == {name}_SIGNATURE) \{\n" ++
    s!"                call.exempt({d}, DEADLINE_EXEMPTION)\n" ++
    s!"                multicall(call, call.items({m.items}))\n" ++
    "            } else {\n                null\n            }\n"

def describeArmsText : String :=
  "        return when (selector) {\n" ++ multicallArmText multicall "MULTICALL" ++
  multicallArmText multicallDeadline "MULTICALL_DEADLINE" ++
  "            else -> CALLS[selector]?.takeIf { it.signature == signature }?.let { known ->\n" ++
  "                known.describe(call, null) ?: Step.Unread(listOf(UNREADABLE_CALL))\n" ++
  "            }\n        }"

/-- The whole of `callStep`, rendered from the raw line each branch of the model shows. -/
def callStepText : String :=
  "    private fun callStep(call: StepCall, item: StepValue): Step {\n" ++
  "        val input = item.peekBytes()\n" ++
  s!"        if (input.size < SELECTOR_BYTES) return {unreadable.fn}(\"{label (fun _ => "") []}\", item)\n" ++
  "        val selector = \"0x\" + input.copyOf(SELECTOR_BYTES).toHex()\n" ++
  "        // A multicall inside a multicall has no real transaction behind it, so it is shown as raw input.\n" ++
  s!"        if (selector == MULTICALL || selector == MULTICALL_DEADLINE) return {unreadable.fn}(selector, item)\n" ++
  s!"        val known = CALLS[selector] ?: return {unknown.fn}(selector, item)\n" ++
  "        // A call the router would revert on is a [Step.Unread] of the reason, and it is shown as raw input with that reason as its warning.\n" ++
  "        var refusal: Step.Unread? = null\n" ++
  "        return call.ledger.nested {\n" ++
  "            when (val read = item.call(known.layout)?.let { inner -> known.describe(call.inner(inner), inner.selector) }) {\n" ++
  "                is Step.Unread -> {\n                    refusal = read\n                    null\n                }\n" ++
  "                else -> read\n            }\n" ++
  s!"        } ?: {unreadable.fn}(selector, item, refusal)\n    }\n"

def Stmt.kotlin : Stmt → String
  | .text words => s!"text(\"{words}\")"
  | .raw => "shown(item, Display.Hex)"
  | .warning words => s!"warning(\"{words}\")"
  | .reasons words => s!"(refusal?.warnings ?: listOf(\"{words}\")).forEach \{ warning(it) }"
  | .check => "unreadCommand(\"router call $selector\")"

/-- The whole of a raw line's function: its statements, each one a line. -/
def RawLine.kotlin (l : RawLine) : String :=
  let refusal := if l.stmts.any (fun | .reasons _ => true | _ => false) then ", refusal: Step.Unread? = null" else ""
  s!"    private fun {l.fn}(selector: String, item: StepValue{refusal}): Step = line \{\n" ++
  String.join (l.stmts.map fun st => s!"        {st.kotlin}\n") ++ "    }\n"

def effectHeader (e : Effect) : String :=
  if e.multiline then
    s!"    class {e.name}(\n" ++ String.join (e.fields.map fun (n, t) => s!"        val {n}: {t},\n") ++ "    ) : RouterEffect {"
  else
    s!"    class {e.name}(" ++ ", ".intercalate (e.fields.map fun (n, t) => s!"val {n}: {t}") ++ ")"

def valsText (fs : List String) : String := ", ".intercalate (fs.map fun f => s!"val {f}: StepValue")

def kt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/SwapRouterSteps.kt"
def effects : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/RouterEffect.kt"

def describeHead : String := "    fun describe(call: StepCall, selector: String, signature: String): Step? {"

/-- Each file, the declaration each piece must lie in (`none`: the piece's own first line), and the Kotlin rendered from the model
that it must contain. -/
def transcribed : List (String × Option String × String) :=
  [(kt, none, s!"    private const val ROUTER = \"{deployment.2}\""), (kt, none, s!"    private const val MAINNET = {deployment.1}L"),
   (kt, none, s!"    private const val MULTICALL = \"{hex8 multicall.sel}\""),
   (kt, none, s!"    private const val MULTICALL_DEADLINE = \"{hex8 multicallDeadline.sel}\""),
   (kt, none, s!"    private const val MULTICALL_SIGNATURE = \"{multicall.signature}\""),
   (kt, none, s!"    private const val MULTICALL_DEADLINE_SIGNATURE = \"{multicallDeadline.signature}\""),
   (kt, none, s!"    private const val SINGLE = \"{singleType}\""), (kt, none, s!"    private const val PATH = \"{pathType}\""),
   (kt, none, "    private const val UINT24_BITS = 24"),
   (kt, none, s!"    private val MAX_FEE_BIPS: BigInteger = BigInteger.valueOf({feeGate.max})"),
   (kt, none, feeText),
   (kt, none, "    private class Call(val signature: String, val layout: List<WhitelistParam>, val describe: (StepCall, StepValue?) -> Step?)"),
   (kt, none, callsText),
   (kt, some describeHead, "        if (call.chainId != MAINNET || call.contract != ROUTER) return null"),
   (kt, some describeHead, describeArmsText),
   (kt, none, "    private fun multicall(call: StepCall, items: List<StepValue>): Step {\n" ++
     "        if (items.isEmpty()) return line { text(\"No calls: the router does nothing\") }\n" ++
     "        return Step.Batch.each(items) { _, item -> callStep(call, item) }\n    }"),
   (kt, none, s!"    private const val SELECTOR_BYTES = {selectorBytes}\n"),
   (kt, none, s!"    private val INT256_LIMIT: BigInteger = BigInteger.ONE.shiftLeft({int256Bits})"), (kt, none, revertsText),
   (kt, none, callStepText), (kt, none, unknown.kotlin), (kt, none, unreadable.kotlin),
   (kt, none, singlePoolText), (kt, none, multiHopText), (kt, none, swapText),
   (kt, none, paymentHelperText "unwrapWeth" unwrapEffect), (kt, none, paymentHelperText "sweepToken" sweepEffect),
   (kt, none, "    private fun params(vararg fields: Pair<String, String>): List<WhitelistParam> =\n" ++
     "        fields.map { (name, type) -> WhitelistParam(name, type) }"),
   (effects, none, s!"    class OnePool({valsText onePoolFields})"), (effects, none, s!"    class Pools({valsText poolsFields})"),
   (effects, none, s!"internal class RouterFee({valsText feeFields})")] ++
  [swapEffect, unwrapEffect, sweepEffect, refundEffect].map (fun e => (effects, none, effectHeader e)) ++
  v3Guards.map fun g => (kt, none, s!"    private const val {g.reason.1} =\n        \"{g.reason.2}\"\n")

/- Fails the check unless each Kotlin piece rendered from the model above occurs exactly once outside comments, inside the
declaration it transcribes (`pinCheck`): a change to any of it must change the model here, and then the theorems must still go
through. -/
#eval show IO Unit from do
  for (file, within, kotlin) in transcribed do
    match pinCheck file within kotlin (← IO.FS.readFile file) with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/SwapRouterSteps.lean proves."

/-! ## The ops a SwapRouter02 swap appends, in StepCall.kt (#2405, #2408, #2420) -/

def stepCallKt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepCall.kt"

/-- The whole of `StepCall.apply`'s SwapRouter02 branch, in order (#2408, #2420): a swap of all the router holds takes up to all of it
(`TAKE_UP_TO_ALL`) unless ETH the router may hold stands in for the WETH; any other WETH input spends up to its amount of the ETH the
router may hold (`SPEND_UP_TO`, flagged, #2434), or for an exact output up to its amountInMaximum, unflagged (#2571); then each middle token may stay, before a middle WETH
strands the ETH; then the output is kept for the recipient, as a sure leftover in the router only when every run pays a positive amount
(an exact input of a positive amountOutMinimum, an exact output of a positive amount), and otherwise as a part that may stay (#2571). -/
def swapRouterMiddleCallOp : String := "\n".intercalate [
  "            val wrapped = effect.tokenIn == WETH_MAINNET && mayHoldEth()",
  "            when {",
  "                effect.allIn -> if (wrapped) wrapEthInstead(effect.tokenIn, strands = false) " ++
    "else router.append(RouterOp.TAKE_UP_TO_ALL, effect.tokenIn)",
  "                wrapped && effect.exactIn -> " ++
    "router.append(RouterOp.SPEND_UP_TO, NATIVE_COIN, flag = true, amount = effect.amount.peekWord())",
  "                wrapped -> router.append(RouterOp.SPEND_UP_TO, NATIVE_COIN, amount = effect.limit.peekWord())",
  "            }",
  "            if (effect.exactIn) middleTokensMayStay(effect.route)",
  "            if (effect.exactIn && WETH_MAINNET in effect.route.tokens.drop(1).dropLast(1)) wrapEthInstead(WETH_MAINNET, strands = true)",
  "            keepOutputInRouter(effect.tokenOut, effect.recipient.peekAddress(), positive = (if (effect.exactIn) effect.limit else effect.amount).peekWord().signum() > 0)",
  "            effect.line(this, wrapped)"]

/- Fails unless the snippet above occurs once outside comments, inside the declaration it names (`pinCheck`), so reverting the op choice
fails this file. -/
#eval show IO Unit from do
  match pinCheck stepCallKt (some "is RouterEffect.SwapRouter02Swap -> {") swapRouterMiddleCallOp (← IO.FS.readFile stepCallKt) with
  | .ok () => pure ()
  | .error e => throw <| IO.userError s!"{e}\nwhich lean/SwapRouterSteps.lean proves."

/-! ## The check of an unread call, from its line to the approval: Step.kt, CallSteps.kt, EvmReview.kt and Approval.kt (#2425) -/

def stepKt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/Step.kt"
def callStepsKt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/CallSteps.kt"
def reviewKt : String := "../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/EvmReview.kt"
def approvalKt : String := "../core/model/src/main/kotlin/app/airvault/core/model/Approval.kt"

/-- Each file, the declaration each piece must lie in (`none`: the piece's own first line), and the Kotlin `RawLine.step`, `leavesOf`,
`unreadCommands`, `shownUnread`, `approvedWarnings`, `checkLabels` and `approved` model. -/
def checkChain : List (String × Option String × String) :=
  [(stepKt, none, "            fun unreadCommand(command: String) {\n                unreadCommands += command\n            }"),
   (stepKt, some "        class Builder internal constructor() {",
     "            internal fun toLine(): Line = Line(text.toString(), warnings.toList(), addresses.toList(), unreadCommands.toList(), shown.toList())"),
   (stepKt, none, "internal fun line(write: Step.Line.Builder.() -> Unit): Step.Line = Step.Line.Builder().apply(write).toLine()"),
   (stepKt, none, "            fun each(values: List<StepValue>, describe: (Int, StepValue) -> Step): Batch = Batch(values.mapIndexed(describe))"),
   (callStepsKt, none, "    private val leaves: List<Step> = leavesOf(step)"),
   (callStepsKt, none, "        private fun leavesOf(step: Step): List<Step> = " ++
     "if (step is Step.Batch) step.items.flatMap(::leavesOf) else listOf(step)"),
   (callStepsKt, none, "    val unreadCommands: List<String> = leaves.filterIsInstance<Step.Line>().flatMap { it.unreadCommands }"),
   (callStepsKt, some "class ShownSteps private constructor(", "    val unreadCommands: List<String> = steps.unreadCommands\n"),
   (callStepsKt, some "class ShownSteps private constructor(", "        val UNREADABLE =\n" ++
     "            ShownSteps(CallSteps(line { text(UNREADABLE_CALL) }), emptyList(), described = false, leavesInRouter = false, mayStayInRouter = false)"),
   (callStepsKt, some "        internal fun of(call: StepCall, steps: CallSteps?): ShownSteps {",
     "            if (steps == null) return UNREADABLE\n            return ShownSteps(\n                steps,\n"),
   (reviewKt, some "private fun approvedWarnings(gap: Gap.Approved, field: FieldPath, batched: Boolean = false): List<Warning> = buildList {",
     "            if (!gap.steps.described) {\n                add(\n                    Warning(\n                        Danger.CAUTION,\n" ++
     "                        CODE_WHITELIST,\n" ++
     "                        \"Lensly cannot read this call. The signed list approves it: ${gap.meaning}\",\n" ++
     "                        field,\n                        ACK_WHITELIST,\n                    ),\n                )\n            }"),
   (reviewKt, some "private fun approvedWarnings(gap: Gap.Approved, field: FieldPath, batched: Boolean = false): List<Warning> = buildList {",
     "            gap.steps.unreadCommands.forEach { command ->\n" ++
     "                val level = if (paysOther) Danger.DANGER else Danger.CAUTION\n" ++
     "                add(Warning(level, CODE_STEPS, UniversalRouterSteps.unreadCommandWarning(command), field, unreadCommandAck(command)))\n" ++
     "            }"),
   (reviewKt, none, s!"internal const val ACK_WHITELIST = \"{ackWhitelist}\""),
   (reviewKt, none, s!"private fun unreadCommandAck(command: String): String = \"{ackBefore}$command{ackAfter}\""),
   (reviewKt, none, "        private val warnings = ArrayList<Warning>()"),
   (reviewKt, none, "                    warnings += approvedWarnings(gap, FieldPath(\"evm.data.function\"))"),
   (reviewKt, none, "                            warnings += approvedWarnings(gap, FieldPath(\"$prefix.function\"), " ++
     "batched = !callerOfCalls.equals(sender, ignoreCase = true))"),
   (reviewKt, some "private fun assemble(title: String, summary: List<SummaryPart>, heading: String): Review {",
     "                warnings = warnings,\n"),
   (approvalKt, none, "fun Review.checkLabels(): List<String> = warnings.mapNotNull { it.acknowledge }.distinct()"),
   (approvalKt, none, "class Approval private constructor(val review: Review, val acknowledged: List<String>, val approvedDigest: ByteArray) {"),
   (approvalKt, some "fun of(review: Review, ticked: Set<String>, walletId: String, accountIndex: Int?, requestBytes: ByteArray): Approval? {",
     "            if (review.warnings.any { it.stopsSigning }) return null\n" ++
     "            val checks = review.checkLabels()\n" ++
     "            if (!ticked.containsAll(checks)) return null\n" ++
     "            return Approval(review, checks, approvedDigestOf(walletId, accountIndex, requestBytes))")]

/-- [kotlin] up to the end of its last line, so nothing can follow it there. -/
def wholeLines (kotlin : String) : String := if kotlin.endsWith "\n" then kotlin else kotlin ++ "\n"

/- Fails unless each piece above occurs once outside comments, inside the declaration it names (`pinCheck`). -/
#eval show IO Unit from do
  for (file, within, kotlin) in checkChain do
    match pinCheck file within (wholeLines kotlin) (← IO.FS.readFile file) with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/SwapRouterSteps.lean proves."

/-! ## What pays a swap, in StepCall.kt and RouterEffect.kt (#2426, #2441) -/

def Cond.kotlin : Cond → String
  | .isWeth => "effect.tokenIn == WETH_MAINNET"
  | .ethPresent => "mayHoldEth()"

def LineCond.kotlin : LineCond → String
  | .wrapped => "wrapped"
  | .allIn => "allIn"
  | .exactIn => "exactIn"

def clauseText : String :=
  s!"            if ({" && ".intercalate (clauseConds.map LineCond.kotlin)}) " ++
  "text(\", paid with ${if (allIn) \"its\" else \"the router's\"} ${c.network.nativeSymbol} when it holds enough,\")\n"

def swapBranchHead : String := "        is RouterEffect.SwapRouter02Swap -> {"
def swapLineHead : String := "        internal fun line(c: StepCall, wrapped: Boolean): Step.Line = line {"

/-- `StepCall.apply` decides `wrapped` once and passes it to the line, which names the native coin exactly then. -/
def payerPieces : List (String × Option String × String) :=
  [(stepCallKt, some swapBranchHead, s!"            val wrapped = {" && ".intercalate (wrappedConds.map Cond.kotlin)}\n"),
   (stepCallKt, some swapBranchHead, "\n            effect.line(this, wrapped)\n        }"),
   (stepCallKt, none, "    private fun mayHoldEth(): Boolean = when (val report = router.report(NATIVE_COIN)) {\n" ++
     "        is RouterReport.Read -> report.present\n" ++
     "        is RouterReport.Refused -> false\n    }"),
   (stepCallKt, none, "    private fun wrapEthInstead(token: String, strands: Boolean) {\n" ++
     "        router.append(RouterOp.WRAP_ETH, token, flag = strands)\n    }"),
   (effects, some "    class SwapRouter02Swap(", "        val route: Route = path.route(exactIn)\n" ++
     "        val tokenIn: String get() = route.tokens.first()\n        val tokenOut: String get() = route.tokens.last()\n\n" ++
     "        /** Whether the swap spends all [tokenIn] the router holds: an exact input of zero, CONTRACT_BALANCE in SwapRouter02. */\n" ++
     "        val allIn: Boolean get() = exactIn && amount.peekWord().signum() == 0\n"),
   (effects, some swapLineHead, "            text(\"up to \")\n" ++
     "            if (allIn) {\n" ++
     "                shown(amount, ALL)\n" ++
     "                if (pool != null) shown(pool.tokenIn, Display.Symbol(c)) else text(c.symbolOf(tokenIn))\n" ++
     "                text(\" the router holds\")\n" ++
     "            } else {\n" ++
     "                shown(if (exactIn) amount else limit, amountIn)\n" ++
     "            }\n" ++ clauseText ++
     "            text(if (exactIn) \" for ≥ \" else \" for exactly \")\n" ++
     "            shown(if (exactIn) limit else amount, amountOut)\n" ++
     "            text(\" \")\n")]

/- Fails unless each piece above occurs once outside comments, inside the declaration it names (`pinCheck`), so a line that names another
coin, or is not given the decision, fails this file. -/
#eval show IO Unit from do
  for (file, within, kotlin) in payerPieces do
    match pinCheck file within (wholeLines kotlin) (← IO.FS.readFile file) with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/SwapRouterSteps.lean proves."

/-! ## What an unwrap leaves in the router, in StepCall.kt (#2456) -/

/-- v3-periphery contracts/base/PeripheryPayments.sol:14-27 and PeripheryPaymentsWithFee.sol:17-34 (v1.3.0): the WETH and ETH the
router holds after `unwrapWETH9`, or `unwrapWETH9WithFee` of `fee` bips, when it held `weth` and `eth`; none when the call reverts.
`toRouter` and `feeToRouter` say the recipient or the fee recipient is the router itself. Its `receive` takes ETH only from WETH9
(:14-16), so `safeTransferETH` to it reverts, whatever the amount. -/
def unwrapOutcome (weth eth minimum : Nat) (fee : Option Nat) (toRouter feeToRouter : Bool) : Option (Nat × Nat) :=
  let bips := fee.getD 0
  if fee.isSome && (bips == 0 || bips > 100) then none
  else if weth < minimum then none
  else if weth == 0 then some (0, eth)
  else
    let feeAmount := weth * bips / 10000
    if feeAmount > 0 && feeToRouter then none
    else if toRouter then none
    else some (0, eth + weth - feeAmount - (weth - feeAmount))

/-- The ops `StepCall.apply` may append for a SwapRouter02 unwrap: take all the router's WETH (`TAKE_ALL`), or keep an unknown amount
of ETH in it (`KEEP_UNKNOWN`). -/
inductive UnwrapOp where
  | takeAllWeth
  | keepUnknownEth
  deriving DecidableEq

/-- The Kotlin call that appends each op. -/
def UnwrapOp.kotlin : UnwrapOp → String
  | .takeAllWeth => "emptyRouterOf(WETH_MAINNET)"
  | .keepUnknownEth => "router.append(RouterOp.KEEP_UNKNOWN, NATIVE_COIN)"

/-- The ops the SwapRouter02 unwrap branch appends, whoever the recipient is. -/
def unwrapOps : List UnwrapOp := [.takeAllWeth]

/-- A fee of at most 100 bips, the most `unwrapWETH9WithFee` takes, is at most the WETH it is taken from. -/
theorem unwrap_fee_le (weth b : Nat) (hb : b ≤ 100) : weth * b / 10000 ≤ weth := by
  apply Nat.div_le_of_le_mul
  have : weth * b ≤ weth * 10000 := Nat.mul_le_mul_left _ (by omega)
  omega

/-- Every unwrap that succeeds leaves no WETH in the router and the ETH it held. -/
theorem an_unwrap_that_succeeds_empties_the_weth (weth eth minimum : Nat) (fee : Option Nat) (toRouter feeToRouter : Bool) (w e : Nat)
    (h : unwrapOutcome weth eth minimum fee toRouter feeToRouter = some (w, e)) : w = 0 ∧ e = eth := by
  unfold unwrapOutcome at h
  simp only at h
  split at h
  · simp at h
  rename_i hguard
  have hb : fee.getD 0 ≤ 100 := by
    cases fee with
    | none => simp
    | some b => simp only [Option.getD_some]; simp at hguard; omega
  have hf := unwrap_fee_le weth (fee.getD 0) hb
  split at h
  · simp at h
  split at h
  · simp at h; omega
  split at h
  · simp at h
  split at h
  · simp at h
  simp at h; omega

/-- Every unwrap that succeeds, to any recipient with any fee, leaves no WETH in the router and the ETH it held, and the branch's ops say
exactly that: they take all the WETH and keep no ETH (#2456). -/
theorem an_unwrap_leaves_what_its_ops_say (weth eth minimum : Nat) (fee : Option Nat) (toRouter feeToRouter : Bool) (w e : Nat)
    (h : unwrapOutcome weth eth minimum fee toRouter feeToRouter = some (w, e)) :
    (w = 0 ↔ UnwrapOp.takeAllWeth ∈ unwrapOps) ∧ (e = eth ↔ UnwrapOp.keepUnknownEth ∉ unwrapOps) := by
  obtain ⟨hw, he⟩ := an_unwrap_that_succeeds_empties_the_weth weth eth minimum fee toRouter feeToRouter w e h
  simp [hw, he, unwrapOps]

/-- The unwrap to the router itself is not vacuous: it succeeds when the router holds no WETH, and reverts when it holds any. -/
theorem an_unwrap_to_the_router_succeeds_only_without_weth :
    unwrapOutcome 0 5 0 none true false = some (0, 5) ∧ unwrapOutcome 1 5 0 none true false = none ∧
      unwrapOutcome 10000 5 0 (some 1) false true = none ∧ unwrapOutcome 10000 5 0 (some 1) false false = some (0, 5) := by
  decide

/-- The unwrap branch of `StepCall.apply`, rendered from `unwrapOps`. -/
def unwrapBranch : String := "\n".intercalate (["        is RouterEffect.SwapRouter02Unwrap -> {"] ++
  unwrapOps.map (fun op => "            " ++ op.kotlin) ++ ["            effect.line(this)", "        }"])

/- Fails unless the branch above occurs once outside comments (`pinCheck`), so an op that depends on the recipient, or one more op,
fails this file. -/
#eval show IO Unit from do
  match pinCheck stepCallKt none (wholeLines unwrapBranch) (← IO.FS.readFile stepCallKt) with
  | .ok () => pure ()
  | .error e => throw <| IO.userError s!"{e}\nwhich lean/SwapRouterSteps.lean proves."

/-! ## A swap the router always reverts on, and only it, is refused (#2469, #2478) -/

/-- A state of the chain the factory allows where every pool it allows holds code: the pool of `a` and `b` exists unless the lower is
the zero address. -/
def factoryPools : Nat → Nat → Nat → Bool := fun a b _ => min a b != 0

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
    simp only [specPoolCallsRevert, Bool.or_eq_true, Bool.not_eq_true', beq_iff_eq]
    cases hp : pools tokenIn tokenOut fee
    · exact Or.inl (Or.inr rfl)
    · have hm := hf tokenIn tokenOut fee hp
      rw [noPool_cons] at hz
      simp only [Bool.or_eq_true, beq_iff_eq] at hz
      rcases hz with (h | h) | h
      · omega
      · exact Or.inl (Or.inl h)
      · right
        cases rest with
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
    simp only [specPoolCallsRevert, ih tokenOut hr, Bool.or_false, Bool.or_eq_false_iff, beq_eq_false_iff_ne, Bool.not_eq_false']
    simp only [factoryPools, bne_iff_ne, ne_eq]
    omega

/-- A path names the zero address or swaps a token for itself exactly when the router's calls to its pools revert in every state the
factory allows. -/
theorem the_path_is_refused_where_its_pools_cannot_exist :
    ∀ tokenIn hops, hops ≠ [] → (noPool (v3RouteTokens tokenIn hops) = true ↔
      ∀ pools, specFactoryRule pools → specPoolCallsRevert pools tokenIn hops = true) := by
  intro tokenIn hops hne
  constructor
  · intro hz pools hf
    exact the_poolless_hop_reverts pools hf tokenIn hops hne hz
  · intro hall
    cases hz : noPool (v3RouteTokens tokenIn hops)
    · have := hall factoryPools factoryPools_rule
      rw [the_pooled_hops_pass tokenIn hops hz] at this
      exact absurd this (by decide)
    · rfl

/-- A swap through a path is refused exactly when the router reverts on it in every state the factory allows, whatever it holds,
whatever its input pool asks and whatever its last pool pays out. -/
theorem the_path_swap_is_refused_where_the_router_always_reverts :
    ∀ exactIn tokenIn hops amount limit, hops ≠ [] →
      (swapRefused exactIn (v3RouteTokens tokenIn hops) amount limit = true ↔
        ∀ pools balance ask out, specFactoryRule pools → out < specPoolPayLimit →
          specSwapReverts exactIn pools tokenIn hops amount limit balance ask out = true) := by
  intro exactIn tokenIn hops amount limit hne
  by_cases hz : noPool (v3RouteTokens tokenIn hops) = true
  · constructor
    · intro _ pools balance ask out hf _
      have hp := the_poolless_hop_reverts pools hf tokenIn hops hne hz
      simp [specSwapReverts, hp]
    · intro _
      simp only [noPool, Bool.or_eq_true] at hz
      rcases hz with hz | hz <;>
        simp only [swapRefused, v3Guards, List.any_cons, V3Guard.applies, hz, Bool.or_true, Bool.true_or]
  · have hz' : noPool (v3RouteTokens tokenIn hops) = false := by simpa using hz
    have hp := the_pooled_hops_pass tokenIn hops hz'
    simp only [noPool, Bool.or_eq_false_iff] at hz'
    obtain ⟨hz0, hzs⟩ := hz'
    have hv : swapRefused exactIn (v3RouteTokens tokenIn hops) amount limit =
        (!decide (amount < 2 ^ 255) || (!exactIn && (amount == 0 || limit == 0)) || (exactIn && decide (limit ≥ 2 ^ 255))) := by
      simp only [swapRefused, v3Guards, List.any_cons, List.any_nil, V3Guard.applies, int256Bits, hz0, hzs]
      rw [Bool.eq_iff_iff]
      cases exactIn <;> simp <;> omega
    rw [hv]
    constructor
    · intro hr pools balance ask out _ ho
      unfold specPoolPayLimit at ho
      cases exactIn
      · simp only [specSwapReverts, specSwapped, specCallbackReverts, specTooLittleReceived]
        simp at hr ⊢
        omega
      · simp only [specSwapReverts, specSwapped, specCallbackReverts, specTooLittleReceived]
        by_cases ha : amount = 0
        · simp [ha] at hr ⊢; omega
        · simp [ha] at hr ⊢; omega
    · intro hall
      have := hall factoryPools 1 1 (2 ^ 255 - 1) factoryPools_rule (by unfold specPoolPayLimit; omega)
      simp only [specSwapReverts, specSwapped, hp, specCallbackReverts, specTooLittleReceived] at this
      cases exactIn
      · simp at this ⊢; omega
      · by_cases ha : amount = 0
        · simp [ha] at this ⊢; omega
        · simp [ha] at this ⊢; omega

/-- A swap through one pool reads the same values as the path of `specSingleRoute`: its route's tokens are the path's, in either order,
which neither guard on the route minds. -/
theorem the_single_route_is_refused_as_its_path :
    ∀ exactIn (p : Nat → Nat) amount limit, swapRefused exactIn (singleTokens.map p) amount limit =
      swapRefused exactIn (v3RouteTokens (specSingleRoute exactIn p).1 (specSingleRoute exactIn p).2) amount limit := by
  intro exactIn p amount limit
  have hg : singleTokens = [specSingleAt "tokenIn", specSingleAt "tokenOut"] := by decide
  rw [hg]
  cases exactIn
  · simp only [specSingleRoute, Bool.false_eq_true, ↓reduceIte, swapRefused, v3Guards, List.any_cons, List.any_nil, V3Guard.applies,
      v3RouteTokens, List.map_cons, List.map_nil, List.contains_cons, List.contains_nil, Bool.or_false, sameTokenHop]
    rw [Bool.beq_comm (a := p (specSingleAt "tokenIn"))]
    cases (0 == p (specSingleAt "tokenIn")) <;> cases (0 == p (specSingleAt "tokenOut")) <;> simp
  · simp only [specSingleRoute, ↓reduceIte, v3RouteTokens, List.map_cons, List.map_nil]

/-- A SwapRouter02 swap is refused exactly when the router always reverts on it: for every swap through a path of one pool or more
(`exactInput`, `exactOutput`), of every amount with every limit, and for every swap through one pool (`exactInputSingle`,
`exactOutputSingle`, whatever its struct holds), the describer refuses it, with its reason, if and only if the router reverts in every
state of the chain the factory allows, for every balance of its first token the router may hold, every payment its input pool may
ask and every output its last pool may pay out (`specPoolPayLimit`). That is a route that names the zero address (#2469) or a hop
from a token to itself (#2478), whose pool cannot exist; an amount of 2^255 or more, which the router cannot cast to int256; an exact
output of 0, which the pool refuses, or whose maximum input is 0, below any payment a pool asks (#2478); and an exact input whose
minimum output is 2^255 or more, which no pool pays out (#2482). An exact input of 0 swaps the router's balance, so it is read. The
values the guards read are the struct's `tokenIn` and `tokenOut`, and its amount and limit, by the router's names for each kind of
swap. -/
theorem the_swap_is_refused_where_the_router_always_reverts :
    (∀ exactIn tokenIn hops amount limit, hops ≠ [] →
      (swapRefused exactIn (v3RouteTokens tokenIn hops) amount limit = true ↔
        ∀ pools balance ask out, specFactoryRule pools → out < specPoolPayLimit →
          specSwapReverts exactIn pools tokenIn hops amount limit balance ask out = true)) ∧
    (∀ exactIn (p : Nat → Nat), swapRefused exactIn (singleTokens.map p) (p singleAmount) (p singleLimit) = true ↔
      ∀ pools balance ask out, specFactoryRule pools → out < specPoolPayLimit →
        specSwapReverts exactIn pools (specSingleRoute exactIn p).1 (specSingleRoute exactIn p).2
          (p (specSingleAmountAt exactIn).1) (p (specSingleAmountAt exactIn).2) balance ask out = true) ∧
    singleTokens = [specSingleAt "tokenIn", specSingleAt "tokenOut"] ∧
    (∀ exactIn, singleAmount = (specSingleAmountAt exactIn).1 ∧ singleLimit = (specSingleAmountAt exactIn).2 ∧
      multiAmount = (specPathAmountAt exactIn).1 ∧ multiLimit = (specPathAmountAt exactIn).2) := by
  have hi : ∀ exactIn, singleAmount = (specSingleAmountAt exactIn).1 ∧ singleLimit = (specSingleAmountAt exactIn).2 ∧
      multiAmount = (specPathAmountAt exactIn).1 ∧ multiLimit = (specPathAmountAt exactIn).2 := by
    intro exactIn; cases exactIn <;> decide
  refine ⟨the_path_swap_is_refused_where_the_router_always_reverts, ?_, by decide, hi⟩
  intro exactIn p
  obtain ⟨h1, h2, -, -⟩ := hi exactIn
  rw [← h1, ← h2, the_single_route_is_refused_as_its_path]
  exact the_path_swap_is_refused_where_the_router_always_reverts _ _ _ _ _ (by
    cases exactIn <;> simp [specSingleRoute])

def swapRoutesKt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/SwapRoutes.kt"

/-- What the guards read besides `singlePool` and `multiHop` themselves: `NATIVE_COIN` is the zero address, and `v3Route`'s route holds
each token of the path, in order, of a path with one pool or more (`v3RouteTokens`). -/
def zeroGuardPieces : List (String × Option String × String) :=
  [(stepCallKt, none, s!"internal const val NATIVE_COIN = \"0x{String.ofList (List.replicate 40 '0')}\"\n"),
   (swapRoutesKt, none, "private const val V3_ONE_POOL_BYTES = ADDRESS_BYTES_LENGTH + V3_POOL_BYTES\n"),
   (swapRoutesKt, some "internal fun v3Route(path: ByteArray): Route? {",
    "    if (path.size < V3_ONE_POOL_BYTES || (path.size - ADDRESS_BYTES_LENGTH) % V3_POOL_BYTES != 0) return null\n" ++
    "    val tokens = arrayListOf(path.addressAt(0))\n"),
   (swapRoutesKt, some "internal fun v3Route(path: ByteArray): Route? {", "        tokens += path.addressAt(at + FEE_BYTES)\n")]

/- Fails unless each piece above occurs once outside comments, inside the declaration it names (`pinCheck`). -/
#eval show IO Unit from do
  for (file, within, kotlin) in zeroGuardPieces do
    match pinCheck file within kotlin (← IO.FS.readFile file) with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/SwapRouterSteps.lean proves."

/-! ## The native coin sent with a router call is kept once, in StepCall.kt (#2536) -/

/-- The router log of one call as `StepCall.keepSent` leaves it: whether `keepSent` has run (`sentKept`), and the amount of each KEEP
op the call appended, in order. -/
structure KeepState where
  kept : Bool
  ops : List Nat

/-- A call's log before any `keepSent`: `sentKept = false` and no op. -/
def freshKeep : KeepState := ⟨false, []⟩

/-- `StepCall.keepSent` on the sent coin `sent`: it does nothing once it has run; otherwise it runs, and appends one KEEP of `sent` when
`sent > 0`. -/
def keepSent (sent : Nat) (s : KeepState) : KeepState :=
  if s.kept then s else ⟨true, if 0 < sent then s.ops ++ [sent] else s.ops⟩

/-- `n` calls to `keepSent sent` on the log `s`, one after another. -/
def keepSentN (sent : Nat) : Nat → KeepState → KeepState
  | 0, s => s
  | n + 1, s => keepSent sent (keepSentN sent n s)

theorem keepSent_of_kept (sent : Nat) (s : KeepState) (h : s.kept = true) : keepSent sent s = s := by
  simp [keepSent, h]

theorem keepSent_kept (sent : Nat) (s : KeepState) : (keepSent sent s).kept = true := by
  unfold keepSent
  split <;> simp_all

theorem keepSentN_kept (sent n : Nat) (s : KeepState) : (keepSentN sent (n + 1) s).kept = true := by
  rw [keepSentN]
  exact keepSent_kept sent _

theorem keepSent_zero_ops (s : KeepState) : (keepSent 0 s).ops = s.ops := by
  unfold keepSent
  split <;> simp

/-- After `n + 1` calls, the router log holds one KEEP of the sent coin when it is positive, and no op when it is 0. -/
theorem the_sent_coin_is_kept_once (sent n : Nat) :
    (keepSentN sent (n + 1) freshKeep).ops = if 0 < sent then [sent] else [] := by
  induction n with
  | zero => simp [keepSentN, keepSent, freshKeep]
  | succ n ih =>
    rw [keepSentN, keepSent_of_kept sent _ (keepSentN_kept sent n freshKeep)]
    exact ih

/-- With no sent coin, any number of calls leaves the router log with no op. -/
theorem nothing_is_kept_when_nothing_is_sent (n : Nat) : (keepSentN 0 n freshKeep).ops = [] := by
  induction n with
  | zero => rfl
  | succ n ih =>
    rw [keepSentN, keepSent_zero_ops]
    exact ih

/-- The statements of `StepCall.kt` and `SwapRouterSteps.kt` that the model above transcribes: `keepSent` with its KDoc, the `sentKept`
declaration with its initial value, `inner` (the call a router call makes inside a multicall, which sends no coin), and the two
statements of `describe` that stop an unapproved call and keep the sent coin. -/
def keepSentKt : String := wholeLines ("\n".intercalate [
  "    /**",
  "     * The native coin sent with the call is in the router until a step spends or takes it out. A router step calls this first; a call",
  "     * inside another sends none. It appends one KEEP the first time and nothing after, so the sent coin is counted once.",
  "     */",
  "    fun keepSent() {",
  "        if (sentKept) return",
  "        sentKept = true",
  "        if (sent.signum() > 0) router.append(RouterOp.KEEP, NATIVE_COIN, amount = sent)",
  "    }"])

def sentKeptKt : String := wholeLines "    private var sentKept = false"

def innerKt : String := wholeLines ("\n".intercalate [
  "    /**",
  "     * The call [call] that the same contract makes, read from a bytes value of this one ([StepValue.call]), sharing what the steps so far",
  "     * left in the router. Its arguments are the values decoded from that bytes value, and it sends no native coin.",
  "     */",
  "    fun inner(call: StepLedger.InnerCall): StepCall =",
  "        StepCall(registry, network, contract, from, BigInteger.ZERO, caller, router, ledger, call.arguments)"])

def describeKeepKt : String := wholeLines ("\n".intercalate [
  "        if (call.chainId != MAINNET || call.contract != ROUTER) return null",
  "        call.keepSent()"])

def keepPieces : List (String × Option String × String) :=
  [(stepCallKt, none, keepSentKt), (stepCallKt, none, sentKeptKt), (stepCallKt, none, innerKt),
   (kt, some describeHead, describeKeepKt)]

/- Fails unless each piece above occurs once outside comments, inside the declaration it names (`pinCheck`), so a change to any of them
must change the model above, and then the theorems must still go through. -/
#eval show IO Unit from do
  for (file, within, kotlin) in keepPieces do
    match pinCheck file within kotlin (← IO.FS.readFile file) with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/SwapRouterSteps.lean proves."
