/-!
# FS-660 property 2, the V4 swap: the effect the V4 describer chooses for each action

`V4SwapSteps` (`chains/evm/signer/src/main/kotlin/app/lensly/core/registry/V4SwapSteps.kt`) reads each action of a V4_SWAP command
(Universal Router command 0x10) as the v4-periphery its router deployment pins runs it (`Periphery`). For each action byte it chooses the
ABI layout it decodes the action's params with, and the effect or line it builds, with the value that fills each field. This file proves
that choice equal to V4Router's own, for every action byte and every pinned v4-periphery:

- `every_action_chooses_the_v4_routers_effect`: for every periphery and every byte from 0 to 255, the describer reads the action exactly when the router runs
  it and Lensly reads it (`spec`), decodes the params with the ABI types the router decodes, builds the effect or line `spec` names, and
  fills each field with the value the router uses for it. The router runs nine actions: SWAP_EXACT_IN_SINGLE (0x06), SWAP_EXACT_IN
  (0x07), SWAP_EXACT_OUT_SINGLE (0x08), SWAP_EXACT_OUT (0x09), SETTLE (0x0b), SETTLE_ALL (0x0c), TAKE (0x0e), TAKE_ALL (0x0f) and
  TAKE_PORTION (0x10). Every other byte reverts in `_handleAction` (UnsupportedAction), and the describer reads none of them. From
  3231810e the swap structs hold minHopPriceX36: the describer decodes that layout, takes the field out, reads the rest at the router's
  positions and leaves the field unshown only as its no-minimum default (a price of 0 or an empty list, which `Default.NO_HOP_PRICE`
  checks; any other price makes the command unread, shown as raw input with its reason). Each swap effect also carries whether the router
  reverts unless the pool fills the swap (`fillsAt`: only an exact output at 545a5d2a; the pool stops at the router's widest price limit,
  so every other swap can fill in part), and an exact output's line says "at least" the amount, or "at least all" of the debt, only
  then, and otherwise the amount, or "all" of the debt, with "(the pool may deliver more or less)" (`V4Swap.line`, pinned). It never says
  "exactly", as a pool with a hook may deliver more than asked, which every commit allows.
- `the_output_word_is_true_of_what_the_router_takes`: what an exact output's line says of its amount is true of every delivery the router
  takes, at every periphery, with no assumption on what the pool or its hook delivers (#2427, #2442).
  `up_to_and_at_least_would_be_false_where_the_router_checks_nothing`: at 4d85e047 and 3231810e, for every amount `asked` with `0 < asked`
  and `asked + 1 < 2 ^ 127`, the router takes a delivery that makes "up to" false, and one that makes "at least" false, the second even from
  a pool with no hook. An amount of 0 is left out, as v4-core's swap reverts on a zero amount (`SwapAmountCannotBeZero`,
  `src/PoolManager.sol:192` at b619b6718e), and from 2 ^ 127 - 1 on no int128 delivery is above the amount, so "up to" is not refuted there.
  `more_or_less_is_said_exactly_where_both_are_taken`: "may deliver more or less" is said exactly where, for every amount with the same
  bounds, the router takes both a larger delivery (from a pool with a hook) and a smaller one (from a pool with no hook).
  `at_least_is_said_exactly_where_the_router_ensures_it`, for every amount, says "at least" exactly where the router takes no smaller
  delivery, and `exactly_is_never_said_and_would_be_false`: "exactly" is never said, since for every amount with `asked + 1 < 2 ^ 127`
  the router takes a delivery other than the amount.
- `the_describer_pairs_each_action_with_the_routers_params`: for every periphery and every V4_SWAP input, `describe` decodes it with the
  router's layout `(bytes actions, bytes[] params)`, reads `actions` and `params` from the router's positions, and reads exactly the
  router's run: action byte i with params i, for each i in order, when the router runs at most `maxActions` (16) actions. When the router
  reverts because the two lists differ in length, or because one action byte is not one of the nine it runs (UnsupportedAction), or runs
  more actions, or the input does not decode, the describer reads nothing (null, shown as raw input): `action` finds no arm in `ACTIONS`
  for such a byte, and one null action makes `describe` null (#2449). The pairing holds for lists of any length (`pairUp_pairs_by_index`,
  by induction), not by enumeration, and the nine bytes are the same on both sides for every number (`reads_exactly_what_the_router_runs`).
  The pairs it covers are those `describe` hands to `action`: `Outer.run` takes each params value as decoded, and a params value that does
  not decode fails closed through the pinned guard `param.arguments(...) ?: return null` in `action` (`actionBlock`), which makes `describe`
  null, shown as raw input, outside this theorem.
  `the_describer_reads_no_action_the_router_does_not_run`: every action the describer reads is one the router runs; the `example`s after it
  show 0x00 and 0x0a, alone or after a swap, read as nothing, and 0x06 and 0x10 read, with stand-in params that the model takes as decoded.
- `v4_describe_is_the_first_unread_action_or_the_batch` (#2572): the step `describe` returns for a command of one action or more, when no
  action is null, holds one step per action, step `i` the step of action `i` with params `i`; when one of them is `Step.Unread` (a
  minimum hop price Lensly does not show, or a hop price count the router reverts on), the whole command is the first such step, with
  its own reason, every action before it being read; otherwise it is the batch of those steps, in order. So one unread action makes the
  whole command that one unread step, and the readable actions' lines are not shown. `v4Steps_none_iff`: `describe` is null exactly when
  some action is.
- `a_settle_of_the_whole_debt_spends_no_more_than_the_router_can_pay` (#2457, #2458) and `a_settle_of_the_whole_debt_pays_no_more_than_recorded`
  (#2555): `StepCall` keeps the router's debt in each currency of a V4_SWAP command (`V4Debt`: what the exact inputs and takes of an
  amount owe, less the least the router takes of each exact output, its stated amount at 545a5d2a and `leastDelivery` elsewhere, or an
  unknown part once an action moves an amount not stated), and a settle of the whole debt the router pays spends up to it (`SPEND_UP_TO`).
  Once an amount is not stated, a SETTLE_ALL still spends up to its maximum, above which it reverts (`a_settle_all_pays_no_more_than_its_maximum`,
  #2571), and a SETTLE of 0, which has none, an unknown part.
  For every periphery, every list of actions and every maximum, whenever some run of the actions lets the settle go through, some run
  lets it go through paying at least that amount, so the ledger never reads as one that only may stay a part that every run leaves in the
  router; and every such run pays at most that amount, so what the ledger shows as surely held is. Each pool may take any part of an
  exact input and deliver any amount `accepts` takes, independently of the others, as Lensly knows neither the pools' state nor their
  hooks. The last `#eval` pins to the Kotlin the ops `StepCall.apply` appends in the V4Swap,
  V4Settle, V4SettleAll, V4Take and V4TakePortion branches, in `v4TakeAll` and in `payDebt`, and the debt state of `v4Debt`, `V4Debt` and
  `paidOut`; the V4Settle, V4SettleAll and V4Take branches are pinned whole, from each head through `effect.line(this)`, so every line that
  picks their currency, amount, recipient or maximum is pinned too, and the `transcribed` list pins the `payerIsUser` getter of `V4Settle`
  whole. The island proves what each op does to the amounts (POST-5 and POST-6).

`spec` is a model of V4Router at Uniswap/v4-periphery 4d85e047e321d0c02134fec9044879c0cd00ea7d (Universal Router V2), 3231810e39b8c4d569b9d66907fa4ef8cd2cec22
(2.1.1) and 545a5d2a87228167edde48f3b9eda122d1e3c4d6 (2.1.2): the action ids
(`src/libraries/Actions.sol`), the swap structs (`src/interfaces/IV4Router.sol`), a path hop (`src/libraries/PathKey.sol`), what each
action does with its fields (`src/V4Router.sol`: `_handleAction` and the four swap functions), and `_settle`
(`src/base/DeltaResolver.sol`), which pays a native coin from the router whoever is named as payer. The pool key is Uniswap/v4-core
b619b6718e `src/types/PoolKey.sol`. It is TRUSTED as that model (FS-660 Trusted Base): each entry cites the lines it models, and its
names are the Solidity types' names, not the comments'.

`model` is the describer, transcribed. The last command of this file renders the Kotlin of each transcribed block from `model` (the
`ACTIONS` map, the dispatch in `action`, each helper that builds a line or an effect, and each `RouterEffect` class header) and fails
unless the Kotlin source holds each block exactly once outside comments, whole (`pinCheck`, #2328): with them the `Periphery` enum, the
layout constants and the amounts of `V4Swap.line`. A change on either side fails it.

Trusted base, not proved here: the Kotlin semantics of `when`, `map`, `mapIndexed`, `firstOrNull`, `?:`, named and positional
constructor calls and destructuring;
`StepValue.arguments`, `items`, `eachByte` and `peekWord`, which give the decoded values of a layout, a tuple, an array and a byte list
in ABI order (FS-656); and that `CallSteps.describe` shows a call whose describer throws (`peekBytes` or `items` on a value of another
type, `parts[i]` past the end) as unreadable. Guards that only make the describer return null fail closed: they are rendered and pinned, but they are not part
of the choice. Wording is copied, not modelled.

`routerPairs` models the router's outer decode and loop, which are the same at the three commits (`decodeActionsRouterParams` is the same
text, and `_executeActionsWithoutUnlock` is one line lower from 3231810e on), and `routerRuns` adds the revert of `_handleAction` on an
action it does not run, which `spec` gives for each periphery: `decodeActionsRouterParams` (`src/libraries/CalldataDecoder.sol`,
its strict head: `actions` first, `params` second) and `_unlockCallback` and `_executeActionsWithoutUnlock`
(`src/base/BaseActionsRouter.sol`), reached from Universal Router b122a8d2a5 `contracts/base/Dispatcher.sol` (V4_SWAP calls
`_executeActions(inputs)`). `outer` is `describe`'s decode, guards and pairing, transcribed and pinned the same way, and `reads` is
`action`'s lookup in `ACTIONS` (`?: return null`, pinned), whose keys are `arms`. Both sides decode with
a decoder the theorem takes as an argument: it holds for any pair of decoders that give the same values wherever Lensly's decodes, which is
the trusted base: `StepValue.arguments` accepts only the canonical encoding, and the router's strict decode reads it the same (FS-656). The
router masks lengths to 32 bits, which changes nothing for an input that fits in a transaction.

Check, from `islands/`: `lean lean/V4SwapSteps.lean`. Core Lean 4 only.
-/

set_option warningAsError true

/-! ## ABI layouts and paths into them -/

/-- An ABI type, with the name the contract gives each part of a tuple. -/
inductive Abi where
  | leaf (type : String)
  | tuple (parts : List (String × Abi))
  | array (item : Abi)

/-- The canonical ABI type of a layout (`(address,uint128)[]`). -/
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

/-- The contract's name of the value at `path` inside a value of type `a`, as a suffix (`.poolKey`, `[].fee`). -/
def Abi.nameAt : Abi → List Seg → Option String
  | _, [] => some ""
  | .tuple ps, .at n :: rest => match ps[n]? with
    | some (name, a) => (a.nameAt rest).map (fun s => "." ++ name ++ s)
    | none => none
  | .array a, .each :: rest => (a.nameAt rest).map (fun s => "[]" ++ s)
  | _, _ => none

/-- The contract's name of the value at `path` in an argument list (`params.path[].fee`). -/
def nameIn (params : List (String × Abi)) : List Seg → Option String
  | .at n :: rest => match params[n]? with
    | some (name, a) => (a.nameAt rest).map (fun s => name ++ s)
    | none => none
  | _ => none

def address : Abi := .leaf "address"
def boolean : Abi := .leaf "bool"
def bytes : Abi := .leaf "bytes"
def int24 : Abi := .leaf "int24"
def uint24 : Abi := .leaf "uint24"
def uint128 : Abi := .leaf "uint128"
def uint256 : Abi := .leaf "uint256"

/-! ## What a choice is -/

/-- Where a field's value comes from: the router command's byte, the action's byte, a fixed flag, or a decoded value at a path. -/
inductive Src where
  | command
  | action
  | flag (b : Bool)
  | value (path : List Seg)

/-- The choice made for one action: the ABI type of each argument its params are decoded with, the effect or line built, and each
field with the name of the value that fills it. -/
structure Choice where
  layout : List String
  kind : String
  uses : List (String × String)
deriving DecidableEq

/-- The router's side: the layout it decodes with its names, the effect or line, and the router's name for each field's value. -/
structure Spec where
  params : List (String × Abi)
  kind : String
  uses : List (String × String)

def Spec.choice (s : Spec) : Choice := ⟨s.params.map (·.2.type), s.kind, s.uses⟩

/-- The describer's side: the layout it decodes (its labels and types), the effect or line, and where each field's value comes from. -/
structure Model where
  layout : List (String × String)
  kind : String
  uses : List (String × Src)

/-- The name of a source, read through the router's names for the layout. -/
def Src.name (params : List (String × Abi)) : Src → String
  | .command => "command"
  | .action => "action"
  | .flag b => if b then "true" else "false"
  | .value p => (nameIn params p).getD "?"

def Model.choice (m : Model) (params : List (String × Abi)) : Choice :=
  ⟨m.layout.map (·.2), m.kind, m.uses.map fun (r, s) => (r, s.name params)⟩

/-- The two sides agree: both read the action with the same choice, or neither does. -/
def agree : Option Model → Option Spec → Bool
  | none, none => true
  | some m, some s => m.choice s.params == s.choice
  | _, _ => false

/-! ## The router: V4Router.sol `_handleAction`, at each pinned v4-periphery -/

/-- The v4-periphery commits modelled, by the Universal Router source that pins each as lib/v4-periphery:
4d85e047e321d0c02134fec9044879c0cd00ea7d (V2, b122a8d2a5), 3231810e39b8c4d569b9d66907fa4ef8cd2cec22 (2.1.1, 999d561c) and
545a5d2a87228167edde48f3b9eda122d1e3c4d6 (2.1.2, 802fe4c1). -/
inductive Periphery where
  | at4d85e047
  | at3231810e
  | at545a5d2a
deriving DecidableEq

/-- Whether the swap structs hold minHopPriceX36: IV4Router.sol at 3231810e (:33, :41, :52, :60) and at 545a5d2a (:36, :44, :55, :63)
add it, and 4d85e047 (:18-49) has none. -/
def hopPricesAt : Periphery → Bool
  | .at4d85e047 => false
  | .at3231810e => true
  | .at545a5d2a => true

/-- Whether an exact output reverts unless each pool delivers the whole amount asked of it. At 545a5d2a V4Router.sol
`_swapExactOutputSingle` (:147) and `_swapExactOutput` (:183-185) revert with V4ExactOutputUnfilled. At 4d85e047 (:116-153) and
3231810e (:134-186) the router swaps with the widest price limit (`_swap`, :164 and :197) and takes the input the pool asked for without
checking what it delivered, so a pool that runs out of liquidity before that limit fills an exact output in part. -/
def outputFillsAt : Periphery → Bool
  | .at4d85e047 => false
  | .at3231810e => false
  | .at545a5d2a => true

/-- Whether a swap reverts unless the pool fills its stated amount (or the whole credit or debt for a zero amount). The router swaps with
the widest price limit, and the pool stops there: v4-core `src/libraries/Pool.sol` `swap` loops while `amountSpecifiedRemaining` is not
0 and the price is not the limit (:341 at b619b6718e, which 4d85e047 pins as lib/v4-core; :344 at 59d3ecf5, which 3231810e and 545a5d2a
pin). An exact input checks only its minimum output (V4Router.sol at 4d85e047 :89 and :112, at 3231810e :92 and :130, at 545a5d2a :93
and :132), so it fills in part at every commit; an exact output fills whole only where `outputFillsAt` holds. -/
def fillsAt (d : Periphery) (exactIn : Bool) : Bool := !exactIn && outputFillsAt d

/-- `PoolKey` (v4-core b619b6718e `src/types/PoolKey.sol` :11-22): the two currencies, the fee, the tick spacing and the hooks. -/
def poolKeyAbi : Abi :=
  .tuple [("currency0", address), ("currency1", address), ("fee", uint24), ("tickSpacing", int24), ("hooks", address)]

/-- `ExactInputSingleParams` and `ExactOutputSingleParams` (IV4Router.sol at 4d85e047 :18-24 and :35-41, at 3231810e :28-35 and
:47-54, at 545a5d2a :31-38 and :50-57): the pool key, the direction, two amounts, minHopPriceX36 where the struct has it, and the hook
data. A single-pool swap decodes this one struct (`SINGLE` or `SINGLE_HOP_PRICE` in the Kotlin). -/
def singleStruct (d : Periphery) (amount limit : String) : Abi :=
  .tuple ([("poolKey", poolKeyAbi), ("zeroForOne", boolean), (amount, uint128), (limit, uint128)] ++
    (if hopPricesAt d then [("minHopPriceX36", uint256)] else []) ++ [("hookData", bytes)])

/-- `PathKey` (PathKey.sol :8-14, the same at the three commits): the intermediate currency, the fee, the tick spacing, the hooks and the
hook data of one pool. -/
def pathKeyAbi : Abi :=
  .tuple [("intermediateCurrency", address), ("fee", uint24), ("tickSpacing", int24), ("hooks", address), ("hookData", bytes)]

/-- `ExactInputParams` and `ExactOutputParams` (IV4Router.sol at 4d85e047 :27-32 and :44-49, at 3231810e :38-44 and :57-63, at
545a5d2a :41-47 and :60-66): a currency, the path, minHopPriceX36 where the struct has it, and two amounts. A path swap decodes this one
struct (`PATH` or `PATH_HOP_PRICES` in the Kotlin). -/
def pathStruct (d : Periphery) (currency amount limit : String) : Abi :=
  .tuple ([(currency, address), ("path", .array pathKeyAbi)] ++
    (if hopPricesAt d then [("minHopPriceX36", .array uint256)] else []) ++ [(amount, uint128), (limit, uint128)])

/-- What every swap adds to its uses: minHopPriceX36 left unshown as its no-minimum default where the struct has it (V4Router.sol at
3231810e checks a single price only when it is not 0, :93 and :145, and a path's prices only when the list is not empty, :111-112 and
:166-167; the same lines one or two below at 545a5d2a), and whether the router reverts unless the pool fills the swap (`fillsAt`). -/
def swapSpecExtras (d : Periphery) (exactIn : Bool) : List (String × String) :=
  (if hopPricesAt d then [("hop price default", "params.minHopPriceX36")] else []) ++
    [("fills", if fillsAt d exactIn then "true" else "false")]

/-- The router's uses of a single-pool swap, by the names its struct gives them. -/
def singleSpecUses (d : Periphery) (amount limit exact : String) : List (String × String) :=
  [("parts.command", "command"), ("parts.action", "action"),
   ("pools.currency0", "params.poolKey.currency0"), ("pools.currency1", "params.poolKey.currency1"),
   ("pools.fee", "params.poolKey.fee"), ("pools.hook", "params.poolKey.hooks"), ("pools.zeroForOne", "params.zeroForOne"),
   ("amount", "params." ++ amount), ("limit", "params." ++ limit), ("exactIn", exact),
   ("tick spacing exempt", "params.poolKey.tickSpacing"), ("hook data unshown", "params.hookData")] ++ swapSpecExtras d (exact == "true")

/-- The router's uses of a path swap: its first currency, the currency of each hop, and its two amounts. -/
def pathSpecUses (d : Periphery) (currency amount limit exact : String) : List (String × String) :=
  [("parts.command", "command"), ("parts.action", "action"),
   ("pools.currency", "params." ++ currency), ("pools.hops[].currency", "params.path[].intermediateCurrency"),
   ("pools.hops[].fee", "params.path[].fee"), ("pools.hops[].hook", "params.path[].hooks"),
   ("pools.exactIn", exact),
   ("amount", "params." ++ amount), ("limit", "params." ++ limit), ("exactIn", exact),
   ("tick spacing exempt", "params.path[].tickSpacing"), ("hook data unshown", "params.path[].hookData")] ++ swapSpecExtras d (exact == "true")

/-- The router, action by action (V4Router.sol `_handleAction`, at 4d85e047 :31-79, and the same branches at 3231810e and 545a5d2a
:34-82). Each entry names the struct or arguments it decodes, the effect or line it builds, and the value each field takes. An action byte
outside the nine it runs has no entry. The action ids are Actions.sol at 4d85e047 (cited below), and the same ids at 3231810e and
545a5d2a (:28-31, :39-40, :43-45); the ids 545a5d2a adds (0x19 to 0x1b, :62-65) reach `revert UnsupportedAction` in `_handleAction`. -/
def spec (d : Periphery) (t : Nat) : Option Spec :=
  match t with
  -- SWAP_EXACT_IN_SINGLE (Actions.sol :18): `_swapExactInputSingle` (V4Router.sol :81-90) on ExactInputSingleParams.
  | 0x06 => some ⟨[("params", singleStruct d "amountIn" "amountOutMinimum")], "V4Swap",
      singleSpecUses d "amountIn" "amountOutMinimum" "true"⟩
  -- SWAP_EXACT_IN (:19): `_swapExactInput` (:92-114) on ExactInputParams, whose path starts at currencyIn.
  | 0x07 => some ⟨[("params", pathStruct d "currencyIn" "amountIn" "amountOutMinimum")], "V4Swap",
      pathSpecUses d "currencyIn" "amountIn" "amountOutMinimum" "true"⟩
  -- SWAP_EXACT_OUT_SINGLE (:20): `_swapExactOutputSingle` (:116-126) on ExactOutputSingleParams.
  | 0x08 => some ⟨[("params", singleStruct d "amountOut" "amountInMaximum")], "V4Swap",
      singleSpecUses d "amountOut" "amountInMaximum" "false"⟩
  -- SWAP_EXACT_OUT (:21): `_swapExactOutput` (:128-153) on ExactOutputParams, whose path ends at currencyOut.
  | 0x09 => some ⟨[("params", pathStruct d "currencyOut" "amountOut" "amountInMaximum")], "V4Swap",
      pathSpecUses d "currencyOut" "amountOut" "amountInMaximum" "false"⟩
  -- SETTLE (:29, V4Router.sol :64-67): `_settle(currency, _mapPayer(payerIsUser), _mapSettleAmount(amount, currency))`. DeltaResolver
  -- `_settle` (:38-48) pays a native coin with `settle{value}`, so the payer is not used for it.
  | 0x0b => some ⟨[("currency", address), ("amount", uint256), ("payerIsUser", boolean)], "V4Settle",
      [("parts.command", "command"), ("parts.action", "action"), ("currency", "currency"), ("amount", "amount"),
       ("payer", "payerIsUser"), ("payer exempt", "payerIsUser")]⟩
  -- SETTLE_ALL (:30, V4Router.sol :52-57): the whole debt, which must not exceed maxAmount, is paid to the pool manager.
  | 0x0c => some ⟨[("currency", address), ("maxAmount", uint256)], "V4SettleAll",
      [("parts.command", "command"), ("parts.action", "action"), ("currency", "currency"), ("maximum", "maxAmount")]⟩
  -- TAKE (:33, V4Router.sol :68-71): `_take(currency, _mapRecipient(recipient), _mapTakeAmount(amount, currency))`.
  | 0x0e => some ⟨[("currency", address), ("recipient", address), ("amount", uint256)], "V4Take",
      [("parts.command", "command"), ("parts.action", "action"), ("currency", "currency"), ("recipient", "recipient"),
       ("amount", "amount")]⟩
  -- TAKE_ALL (:34, V4Router.sol :58-63): the whole credit, which must be at least minAmount, is taken.
  | 0x0f => some ⟨[("currency", address), ("minAmount", uint256)], "takeAll",
      [("parts.command", "command"), ("parts.action", "action"), ("currency", "currency"), ("minimum", "minAmount")]⟩
  -- TAKE_PORTION (:35, V4Router.sol :72-75): `_take(currency, _mapRecipient(recipient), _getFullCredit(currency).calculatePortion(bips))`.
  | 0x10 => some ⟨[("currency", address), ("recipient", address), ("bips", uint256)], "V4TakePortion",
      [("parts.command", "command"), ("parts.action", "action"), ("currency", "currency"), ("recipient", "recipient"),
       ("bips", "bips")]⟩
  | _ => none

/-! ## The describer: V4SwapSteps.kt -/

/-- The describer's `Periphery` entries: whether its swap structs hold minHopPriceX36 (`hopPrices`), which picks the layout the swap
params decode with and takes that field out of the struct, and whether an exact output's line says "at least" (`outputFills`) or that the
pool may deliver more or less. -/
def modelHopPrices : Periphery → Bool
  | .at4d85e047 => false
  | .at3231810e => true
  | .at545a5d2a => true

def modelOutputFills : Periphery → Bool
  | .at4d85e047 => false
  | .at3231810e => false
  | .at545a5d2a => true

/-- The bindings a pool key is destructured into, in its ABI order: the fifth is the hooks. -/
def poolKeyBinds : List String := ["currency0", "currency1", "fee", "tickSpacing", "hook"]

/-- The position of a pool key field, by the name its Kotlin binding gives it. -/
def poolKeyIdx (n : String) : Nat := poolKeyBinds.idxOf n

/-- Argument 0 of the action's params: the swap struct, or the settle and take arguments are read by `arg`. -/
def structArg : Nat := 0

/-- The positions in a swap struct (`s[i]` in the Kotlin): the pool key, the direction and the hook data of a single-pool swap. -/
def poolKeyPos : Nat := 0
def zeroForOnePos : Nat := 1
def hookDataPos : Nat := 4

/-- The positions of a swap's two amounts, which a single-pool swap and a path swap share. -/
def amountPos : Nat := 2
def limitPos : Nat := 3

/-- The positions of a path swap's first currency and of its path. -/
def currencyPos : Nat := 0
def pathPos : Nat := 1

/-- The positions of a PathKey's fields (`it[i]` and `hop[i]` in the Kotlin). -/
def pkCurrencyPos : Nat := 0
def pkFeePos : Nat := 1
def pkTickSpacingPos : Nat := 2
def pkHooksPos : Nat := 3
def pkHookDataPos : Nat := 4

/-- The position of minHopPriceX36 in a swap struct that holds it (`SINGLE_HOP_PRICE_AT`, `PATH_HOP_PRICES_AT`). The describer takes it
out (`s.removeAt`) and reads the rest at the positions above. -/
def singleHopAt : Nat := 4
def pathHopAt : Nat := 2

/-- The decoded position of `s[k]` once the describer has taken minHopPriceX36 out at `hopAt`, for a periphery whose structs hold it. -/
def shifted (d : Periphery) (hopAt k : Nat) : Nat := if modelHopPrices d && decide (hopAt ≤ k) then k + 1 else k

/-- A value inside the swap struct: the struct at argument 0, then `s[k]` and the parts at the positions `rest`. -/
def v0 (d : Periphery) (hopAt : Nat) : List Nat → Src
  | [] => .value [.at structArg]
  | k :: rest => .value (.at structArg :: .at (shifted d hopAt k) :: rest.map Seg.at)

/-- Argument `k` of the action's params (`v[k]` in the Kotlin). -/
def arg (k : Nat) : Src := .value [.at k]

/-- Field `k` of each PathKey of the struct's path (`hop[k]` in the Kotlin, for each hop). -/
def hop (d : Periphery) (k : Nat) : Src := .value [.at structArg, .at (shifted d pathHopAt pathPos), .each, .at k]

/-- What every swap adds: minHopPriceX36, which the describer takes out at `hopAt`, left unshown as its default, and the effect's
`fills`, which the describer sets to `!exactIn && periphery.outputFills`. -/
def swapExtras (d : Periphery) (hopAt : Nat) (exactIn : Bool) : List (String × Src) :=
  (if modelHopPrices d then [("hop price default", .value [.at structArg, .at hopAt])] else []) ++
    [("fills", .flag (!exactIn && modelOutputFills d))]

/-- The uses of `singlePool`: the pool key, the direction and the two amounts, the exemption of the tick spacing, and the hook data, left
unshown by `unshownHookData`. -/
def singleUses (d : Periphery) (exactIn : Bool) : List (String × Src) :=
  [("parts.command", .command), ("parts.action", .action),
   ("pools.currency0", v0 d singleHopAt [poolKeyPos, poolKeyIdx "currency0"]),
   ("pools.currency1", v0 d singleHopAt [poolKeyPos, poolKeyIdx "currency1"]),
   ("pools.fee", v0 d singleHopAt [poolKeyPos, poolKeyIdx "fee"]), ("pools.hook", v0 d singleHopAt [poolKeyPos, poolKeyIdx "hook"]),
   ("pools.zeroForOne", v0 d singleHopAt [zeroForOnePos]), ("amount", v0 d singleHopAt [amountPos]),
   ("limit", v0 d singleHopAt [limitPos]),
   ("exactIn", .flag exactIn),
   ("tick spacing exempt", v0 d singleHopAt [poolKeyPos, poolKeyIdx "tickSpacing"]),
   ("hook data unshown", v0 d singleHopAt [hookDataPos])] ++ swapExtras d singleHopAt exactIn

/-- The uses of `path`: its first currency, the currency, fee and hook of each hop, its direction and its two amounts, the exemption
of each hop's tick spacing, and each hop's hook data, left unshown by `unshownHookData`. -/
def pathUses (d : Periphery) (exactIn : Bool) : List (String × Src) :=
  [("parts.command", .command), ("parts.action", .action),
   ("pools.currency", v0 d pathHopAt [currencyPos]),
   ("pools.hops[].currency", hop d pkCurrencyPos), ("pools.hops[].fee", hop d pkFeePos), ("pools.hops[].hook", hop d pkHooksPos),
   ("pools.exactIn", .flag exactIn),
   ("amount", v0 d pathHopAt [amountPos]), ("limit", v0 d pathHopAt [limitPos]), ("exactIn", .flag exactIn),
   ("tick spacing exempt", hop d pkTickSpacingPos), ("hook data unshown", hop d pkHookDataPos)] ++ swapExtras d pathHopAt exactIn

/-- The uses of `settle`: its currency, amount and payer flag, and the exemption of the payer flag of a native coin. -/
def settleUses : List (String × Src) :=
  [("parts.command", .command), ("parts.action", .action), ("currency", arg 0), ("amount", arg 1), ("payer", arg 2),
   ("payer exempt", arg 2)]

/-- The uses of `settleAll`: its currency and its maximum. -/
def settleAllUses : List (String × Src) :=
  [("parts.command", .command), ("parts.action", .action), ("currency", arg 0), ("maximum", arg 1)]

/-- The uses of `take`: its currency, recipient and amount. -/
def takeUses : List (String × Src) :=
  [("parts.command", .command), ("parts.action", .action), ("currency", arg 0), ("recipient", arg 1), ("amount", arg 2)]

/-- The uses of `takeAll`: its currency and its minimum. -/
def takeAllUses : List (String × Src) :=
  [("parts.command", .command), ("parts.action", .action), ("currency", arg 0), ("minimum", arg 1)]

/-- The uses of `takePortion`: its currency, recipient and bips. -/
def takePortionUses : List (String × Src) :=
  [("parts.command", .command), ("parts.action", .action), ("currency", arg 0), ("recipient", arg 1), ("bips", arg 2)]

/-- The ABI type `SINGLE` names, the one struct `abi.decode(params, (ExactInputSingleParams))` reads at 4d85e047. -/
def singleType : String := "((address,address,uint24,int24,address),bool,uint128,uint128,bytes)"

/-- The ABI type `PATH` names, the one struct `abi.decode(params, (ExactInputParams))` reads at 4d85e047. -/
def pathType : String := "(address,(address,uint24,int24,address,bytes)[],uint128,uint128)"

/-- The ABI type `SINGLE_HOP_PRICE` names: the single-pool struct from 3231810e on. -/
def singleHopType : String := "((address,address,uint24,int24,address),bool,uint128,uint128,uint256,bytes)"

/-- The ABI type `PATH_HOP_PRICES` names: the path struct from 3231810e on. -/
def pathHopType : String := "(address,(address,uint24,int24,address,bytes)[],uint256[],uint128,uint128)"

/-- How an action's params layout is written in the Kotlin: two named constants of ABI types, one for each struct shape, or `params(...)`
with its parts written out, the same for every periphery (`hopLayout = layout`). -/
inductive Lay where
  | konst (name type hopName hopType : String)
  | fields (parts : List (String × String))

/-- The labels and ABI types of a layout, for periphery `d`: `if (periphery.hopPrices) known.hopLayout else known.layout`. -/
def Lay.types (d : Periphery) : Lay → List (String × String)
  | .konst _ t _ ht => [("params", if modelHopPrices d then ht else t)]
  | .fields ps => ps

/-- The layout as the ACTIONS arm writes it. -/
def Lay.kotlin : Lay → String
  | .konst n _ hn _ => s!"params(\"params\" to {n}), params(\"params\" to {hn})"
  | .fields ps => "params(" ++ ", ".intercalate (ps.map fun (n, t) => s!"\"{n}\" to \"{t}\"") ++ ")"

/-- One ACTIONS arm: the layout its params decode with, the name the lambda gives the periphery (`_` when unused), the helper call it
makes, and what the helper decodes and builds for each periphery. -/
structure Arm where
  lay : Lay
  binder : String
  helper : String
  kind : String
  uses : Periphery → List (String × Src)

def Arm.built (a : Arm) (d : Periphery) : Model := ⟨a.lay.types d, a.kind, a.uses d⟩

/-- The describer's ACTIONS map, arm by arm. -/
def arms : List (Nat × Arm) :=
  [(0x06, ⟨.konst "SINGLE" singleType "SINGLE_HOP_PRICE" singleHopType, "d", "singlePool(c, p, v, d, exactIn = true)", "V4Swap",
      (singleUses · true)⟩),
   (0x07, ⟨.konst "PATH" pathType "PATH_HOP_PRICES" pathHopType, "d", "path(c, p, v, d, exactIn = true)", "V4Swap",
      (pathUses · true)⟩),
   (0x08, ⟨.konst "SINGLE" singleType "SINGLE_HOP_PRICE" singleHopType, "d", "singlePool(c, p, v, d, exactIn = false)", "V4Swap",
      (singleUses · false)⟩),
   (0x09, ⟨.konst "PATH" pathType "PATH_HOP_PRICES" pathHopType, "d", "path(c, p, v, d, exactIn = false)", "V4Swap",
      (pathUses · false)⟩),
   (0x0b, ⟨.fields [("currency", "address"), ("amount", "uint256"), ("payerIsUser", "bool")], "_", "settle(c, p, v)", "V4Settle",
      fun _ => settleUses⟩),
   (0x0c, ⟨.fields [("currency", "address"), ("maxAmount", "uint256")], "_", "settleAll(c, p, v)", "V4SettleAll",
      fun _ => settleAllUses⟩),
   (0x0e, ⟨.fields [("currency", "address"), ("recipient", "address"), ("amount", "uint256")], "_", "take(c, p, v)", "V4Take",
      fun _ => takeUses⟩),
   (0x0f, ⟨.fields [("currency", "address"), ("minAmount", "uint256")], "_", "takeAll(c, p, v)", "takeAll", fun _ => takeAllUses⟩),
   (0x10, ⟨.fields [("currency", "address"), ("recipient", "address"), ("bips", "uint256")], "_", "takePortion(c, p, v)",
      "V4TakePortion", fun _ => takePortionUses⟩)]

/-- The describer, action by action, for periphery `d`: none for an action byte it does not read. -/
def model (d : Periphery) (t : Nat) : Option Model := (arms.lookup t).map (·.built d)

/-! ## The theorem -/

set_option maxRecDepth 8192 in
/-- The choice the describer makes for action byte `t` on periphery `d` is that periphery's router's, for every byte and every periphery. -/
theorem every_action_chooses_the_v4_routers_effect : ∀ d t, t < 256 → agree (model d t) (spec d t) = true := by
  intro d
  cases d <;> decide

/-! ## The outer decode and the pairing: which action runs on which params -/

/-- A decoded value of the V4_SWAP input: a bytes value (its bytes, each from 0 to 255), or an array (its items). -/
inductive Val where
  | bytes (bs : List Nat)
  | array (items : List Val)
deriving Inhabited

/-- A decoder: the values the ABI arguments of a layout (its list of ABI types) decode to, in order, or none when the input is not their
encoding. `StepValue.arguments` and the router's `abi.decode` are each one; the theorem holds for any. -/
abbrev Decoder := List String → Option (List Val)

/-- The router's layout of the V4_SWAP input: CalldataDecoder.sol `decodeActionsRouterParams` (:25-69, "equivalent to: abi.decode(params,
(bytes, bytes[]))", checked here against its assembly) requires word 0 to be the offset 0x40 of `actions` (:38) and word 1 the offset of
`params` just after the padded bytes of `actions` (:43-45), so `actions` is argument 0, a bytes value, and `params` argument 1, an array of
bytes. Universal Router b122a8d2a5 `Dispatcher.sol` (:248-250) passes the command's input to `_executeActions` unchanged, which passes it to
`poolManager.unlock` (BaseActionsRouter.sol :24-26); the pool manager hands the same bytes back to `unlockCallback` (v4-core b619b6718e
`PoolManager.sol` :104-110, SafeCallback.sol :24-26), which decodes them in `_unlockCallback` (BaseActionsRouter.sol :31-36). -/
def routerInput : List (String × Abi) := [("actions", bytes), ("params", .array bytes)]

/-- The position of an argument of the router's input, by its name. -/
def routerAt (n : String) : Nat := (routerInput.map (·.1)).idxOf n

/-- The pairs the router hands to `_handleAction` on its decoded input (BaseActionsRouter.sol `_executeActionsWithoutUnlock`, :38-47): it
reverts with InputLengthMismatch unless `actions` and `params` have the same length (:39-40), and otherwise hands, for each index from 0
up, the action `uint8(actions[actionIndex])` the params `params[actionIndex]` (:42-46). Each pair is the action byte and the params it is
handed; none is a revert. -/
def routerPairs (vs : List Val) : Option (List (Nat × Val)) :=
  match vs[routerAt "actions"]?, vs[routerAt "params"]? with
  | some (.bytes actions), some (.array params) =>
    if actions.length ≠ params.length then none
    else some ((List.range actions.length).map fun actionIndex => (actions[actionIndex]!, params[actionIndex]!))
  | _, _ => none

/-- What the router runs at periphery `d`: the pairs it hands to `_handleAction`, or none when one of them names an action `_handleAction`
does not run (`spec d` has no entry), which reverts with UnsupportedAction (V4Router.sol at 4d85e047 :78, at 3231810e and 545a5d2a :81)
and with it the whole command. -/
def routerRuns (d : Periphery) (vs : List Val) : Option (List (Nat × Val)) :=
  (routerPairs vs).filter (·.all fun (a, _) => (spec d a).isSome)

/-- The router at periphery `d`: decode the input with its layout, then run the actions. -/
def router (d : Periphery) (rdec : Decoder) : Option (List (Nat × Val)) := (rdec (routerInput.map (·.2.type))).bind (routerRuns d)

/-- MAX_ACTIONS in the Kotlin: the most actions Lensly reads in one command. A longer list is shown as raw input. -/
def maxActions : Nat := 16

/-- A guard of `describe` that returns null before any action is read. -/
inductive Refusal where
  | tooMany
  | countDiffers

/-- Whether the guard refuses `actions` of `count` bytes with `size` params. -/
def Refusal.holds (count size : Nat) : Refusal → Bool
  | .tooMany => count > maxActions
  | .countDiffers => count != size

/-- The guard as the Kotlin writes it. -/
def Refusal.kotlin : Refusal → String
  | .tooMany => "count > MAX_ACTIONS"
  | .countDiffers => "count != params.size"

/-- The describer's outer decode (V4SwapSteps.kt `describe`): the layout `INPUT` it decodes the input with, the positions it reads
`actions` (`values[actionsAt]`) and `params` (`values[paramsAt].items()`) from, its guards, and the action it pairs with params `index`
(`parts[index + shift]`). -/
structure Outer where
  input : List (String × String)
  actionsAt : Nat
  paramsAt : Nat
  refusals : List Refusal
  shift : Nat

def outer : Outer := ⟨[("actions", "bytes"), ("params", "bytes[]")], 0, 1, [.tooMany, .countDiffers], 0⟩

/-- `params.mapIndexed { index, param -> … parts[index + shift] … ?: return null }` from `index = i`: each params with the action byte at
its index, or none when an index has no action byte (`parts[…]` throws, and `CallSteps.describe` shows the call as unreadable). -/
def pairUp (actions : List Nat) (shift : Nat) : Nat → List Val → Option (List (Nat × Val))
  | _, [] => some []
  | i, p :: ps => match actions[i + shift]?, pairUp actions shift (i + 1) ps with
    | some a, some rest => some ((a, p) :: rest)
    | _, _ => none

/-- `describe`'s decode, guards and pairing on its decoded values: the pairs of action byte and params it hands to `action`, in the
batch's order, or none when it returns null first. An empty list is the "No actions" line. A value of another type than the layout's
makes `peekBytes` or `items` throw, read as none. -/
def Outer.pairs (o : Outer) (vs : List Val) : Option (List (Nat × Val)) :=
  match vs[o.actionsAt]?, vs[o.paramsAt]? with
  | some (.bytes actions), some (.array params) =>
    if o.refusals.any (·.holds actions.length params.length) then none
    else if actions.length = 0 then some []
    else pairUp actions o.shift 0 params
  | _, _ => none

/-- Whether `action` reads action byte `a` at all: `ACTIONS[parts.action.peekWord().toInt()] ?: return null` (`actionBlock`, pinned)
finds an arm only for a byte the ACTIONS map holds, which is `arms`, rendered and pinned whole (`actionsBlock`). -/
def reads (a : Nat) : Bool := (arms.lookup a).isSome

/-- `describe` on its decoded values: the pairs it reads, or none when it returns null. `params.mapIndexed { … ?: return null }` returns
null when `action` does for any one pair, so a byte the ACTIONS map lacks makes the whole command unread, wherever it stands. -/
def Outer.run (o : Outer) (vs : List Val) : Option (List (Nat × Val)) :=
  (o.pairs vs).filter (·.all fun (a, _) => reads a)

/-- The describer: decode the input with `INPUT`, then pair. -/
def Outer.describe (o : Outer) (dec : Decoder) : Option (List (Nat × Val)) := (dec (o.input.map (·.2))).bind o.run

/-- `pairUp` with no shift, on params that all have an action byte, pairs params j with the action byte at `i + j`. -/
theorem pairUp_pairs_by_index (actions : List Nat) :
    ∀ (ps : List Val) (i : Nat), i + ps.length ≤ actions.length →
      pairUp actions 0 i ps = some ((List.range ps.length).map fun j => (actions[i + j]!, ps[j]!)) := by
  intro ps
  induction ps with
  | nil => intro i _; rfl
  | cons p ps ih =>
    intro i h
    have hi : i < actions.length := by simp at h; omega
    have hrest := ih (i + 1) (by simp at h; omega)
    rw [pairUp, Nat.add_zero, List.getElem?_eq_getElem hi, hrest, List.length_cons, List.range_succ_eq_map]
    simp only [List.map_cons, List.map_map, Option.some.injEq, List.cons.injEq, Prod.mk.injEq]
    refine ⟨⟨?_, rfl⟩, ?_⟩
    · rw [Nat.add_zero, getElem!_pos actions i hi]
    · apply List.map_congr_left
      intro j _
      simp only [Function.comp, List.getElem!_cons_succ, Prod.mk.injEq, and_true]
      congr 1
      omega

/-- The describer pairs a decoded input as the router does, for every decoded input: the router's pairs when it hands at most
`maxActions` actions to `_handleAction`, and nothing when it reverts first or hands more. -/
theorem outer_pairs_are_the_routers (vs : List Val) :
    outer.pairs vs = (routerPairs vs).filter (·.length ≤ maxActions) := by
  have ha : routerAt "actions" = outer.actionsAt := by decide
  have hp : routerAt "params" = outer.paramsAt := by decide
  unfold Outer.pairs routerPairs
  rw [ha, hp]
  cases vs[outer.actionsAt]? with
  | none => rfl
  | some a =>
    cases a with
    | array _ => cases vs[outer.paramsAt]? <;> rfl
    | bytes actions =>
      cases vs[outer.paramsAt]? with
      | none => rfl
      | some q =>
        cases q with
        | bytes _ => rfl
        | array params =>
          simp only [outer, List.any_cons, List.any_nil, Refusal.holds, Bool.or_false]
          by_cases hn : actions.length = params.length
          · have hpair := pairUp_pairs_by_index actions params 0 (by omega)
            simp only [Nat.zero_add] at hpair
            by_cases hm : actions.length ≤ maxActions
            · have hr : (decide (actions.length > maxActions) || actions.length != params.length) = false := by
                simp [hn]; omega
              rw [hr, hn, hpair]
              simp only [Bool.false_eq_true, ite_false, ne_eq, not_true_eq_false, Option.filter_some, List.length_map,
                List.length_range]
              rw [← hn]
              simp only [hm, decide_true, ite_true]
              split
              · rename_i h0
                rw [h0]
                rfl
              · rfl
            · have hlt : maxActions < params.length := by omega
              have hle : ¬ params.length ≤ maxActions := by omega
              simp only [hn, hlt, decide_true, Bool.true_or, ite_true, ne_eq, not_true_eq_false, ite_false]
              rw [Option.filter_some_neg (by simp only [List.length_map, List.length_range]; exact decide_eq_false hle)]
          · simp [hn]

/-- The describer reads an action byte exactly when the router runs it, for every periphery and every number, not only the bytes: off the
nine both have no entry. -/
theorem reads_exactly_what_the_router_runs (d : Periphery) (a : Nat) : reads a = (spec d a).isSome := by
  by_cases h : a < 256
  · have hag := every_action_chooses_the_v4_routers_effect d a h
    unfold reads
    have hm : (model d a).isSome = (arms.lookup a).isSome := by simp [model]
    rw [← hm]
    revert hag
    cases model d a <;> cases spec d a <;> simp [agree]
  · have hr : arms.lookup a = none := by
      simp only [arms, List.lookup]
      repeat' split
      all_goals first | rfl | (simp only [beq_iff_eq] at *; omega)
    have hs : spec d a = none := by
      unfold spec
      split <;> first | omega | rfl
    simp [reads, hr, hs]

/-- Two filters of an option, in either order. -/
theorem Option.filter_comm {α : Type} (o : Option α) (p q : α → Bool) : (o.filter p).filter q = (o.filter q).filter p := by
  cases o with
  | none => rfl
  | some x => cases hp : p x <;> cases hq : q x <;> simp [Option.filter, hp, hq]

/-- The describer reads a decoded input as the router runs it at every periphery, for every decoded input: the router's pairs when it
runs at most `maxActions` actions, and nothing when it reverts (on unequal lengths, or on an action `_handleAction` does not run) or runs
more. -/
theorem outer_run_is_the_routers (d : Periphery) (vs : List Val) :
    outer.run vs = (routerRuns d vs).filter (·.length ≤ maxActions) := by
  unfold Outer.run routerRuns
  rw [outer_pairs_are_the_routers, Option.filter_comm]
  simp only [reads_exactly_what_the_router_runs d]

/-- For every V4_SWAP input and any two decoders that read alike where Lensly's reads at all (Lensly's decoder, `StepValue.arguments`,
reads only the canonical encoding, which the router's strict decode reads the same; FS-656), the describer reads exactly the router's
actions, each paired with the router's params for it, in the router's order, up to `maxActions` of them, at every periphery; when the
router reverts on unequal lengths or on an action it does not run, or Lensly cannot decode the input, it reads nothing. -/
theorem the_describer_pairs_each_action_with_the_routers_params (d : Periphery) (dec rdec : Decoder)
    (same : ∀ l vs, dec l = some vs → rdec l = some vs) :
    outer.describe dec = (dec (outer.input.map (·.2))).bind fun _ => (router d rdec).filter (·.length ≤ maxActions) := by
  have hl : outer.input.map (·.2) = routerInput.map (·.2.type) := by decide
  unfold Outer.describe router
  cases hd : dec (outer.input.map (·.2)) with
  | none => rfl
  | some vs =>
    rw [← hl, same _ _ hd]
    exact outer_run_is_the_routers d vs

/-- Every action the describer reads is one of the nine the router runs, at every periphery: an input with any other action byte, at any
position, is read as nothing (null, shown as raw input), as the router reverts on it. -/
theorem the_describer_reads_no_action_the_router_does_not_run (d : Periphery) (vs : List Val) (ps : List (Nat × Val))
    (h : outer.run vs = some ps) : ∀ p ∈ ps, (spec d p.1).isSome := by
  intro p hp
  unfold Outer.run at h
  cases hpairs : outer.pairs vs with
  | none => simp [hpairs] at h
  | some qs =>
    rw [hpairs] at h
    cases hall : qs.all (fun (a, _) => reads a) with
    | false => simp [Option.filter, hall] at h
    | true =>
      simp only [Option.filter, hall, ite_true, Option.some.injEq] at h
      subst h
      have := List.all_eq_true.1 hall p hp
      rw [← reads_exactly_what_the_router_runs d]
      exact this

/-- One action byte 0x00, which no Actions.sol of the three names, or 0x0a, a byte between the ones the router runs: the describer reads
nothing, as V4SwapStepsTest pins 0x00 as raw input. SWAP_EXACT_IN_SINGLE (0x06) and TAKE_PORTION (0x10) alone are read. -/
example : outer.run [.bytes [0x00], .array [.bytes []]] = none := rfl
example : outer.run [.bytes [0x0a], .array [.bytes []]] = none := rfl
example : outer.run [.bytes [0x06, 0x00], .array [.bytes [], .bytes []]] = none := rfl
example : outer.run [.bytes [0x06], .array [.bytes [1]]] = some [(0x06, .bytes [1])] := rfl
example : outer.run [.bytes [0x06, 0x10], .array [.bytes [], .bytes [2]]] = some [(0x06, .bytes []), (0x10, .bytes [2])] := rfl

/-! ## The word an exact output's line says of what the router delivers (#2427, #2442) -/

/-- What a line says the pools deliver, next to the amount asked of them. -/
inductive Word where
  | exactly
  | atLeast
  | upTo
  | moreOrLess
deriving DecidableEq

/-- The words before the amount, or before "all" of the debt. -/
def Word.before : Word → String
  | .exactly => "exactly "
  | .atLeast => "at least "
  | .upTo => "up to "
  | .moreOrLess => ""

/-- The words after the amount, or after "all" of the debt. -/
def Word.after : Word → String
  | .moreOrLess => " (the pool may deliver more or less)"
  | _ => ""

/-- What the word says of a swap that asks for `asked` and delivers `delivered`: "may deliver more or less" sets no ceiling and no floor. -/
def Word.holds (asked : Nat) (delivered : Int) : Word → Prop
  | .exactly => delivered = asked
  | .atLeast => asked ≤ delivered
  | .upTo => delivered ≤ asked
  | .moreOrLess => True

/-- The word `V4Swap.line` says of an exact output, given `fills`. -/
def outputWord (fills : Bool) : Word := if fills then .atLeast else .moreOrLess

/-- Whether the router takes a delivery of `delivered` for an exact output of `asked`. A delivery is an amount of a BalanceDelta, an int128,
negative when a hook makes the router owe the output token. At 545a5d2a the router takes only one of at least the amount asked (V4Router.sol
:146-147 and :179-185: `if (amountOutActual < amountOut) revert V4ExactOutputUnfilled`; :143-145: a pool "can deliver less than requested
if it runs out of liquidity before the price limit" and "over-delivery (possible only via hook pools) is allowed"). At 4d85e047 (:122-125
and :145-151) and 3231810e (:140-150 and :173-184) it reads only the input of the delta `_swap` returns, so it takes any delivery. -/
def accepts (d : Periphery) (asked : Nat) (delivered : Int) : Prop :=
  -2 ^ 127 ≤ delivered ∧ delivered < 2 ^ 127 ∧ (outputFillsAt d = true → asked ≤ delivered)

/-- What a pool delivers: with no hook, between nothing and the amount asked, as v4-core `Pool.sol` `swap` caps each step at the amount that
remains and stops at the price limit; with a hook, no assumption. -/
def poolDelivers (hook : Bool) (asked : Nat) (delivered : Int) : Prop := hook = false → 0 ≤ delivered ∧ delivered ≤ asked

/-- An exact output's line says "at least" exactly at the peripheries where the router takes no smaller delivery. -/
theorem at_least_is_said_exactly_where_the_router_ensures_it (d : Periphery) :
    outputWord (fillsAt d false) = .atLeast ↔ ∀ asked delivered, accepts d asked delivered → Word.holds asked delivered .atLeast := by
  cases d <;> simp [outputWord, fillsAt, outputFillsAt, accepts, Word.holds] <;> first | exact ⟨1, 0, by omega⟩ | omega

/-- No line says "exactly" of an exact output: at every periphery the router takes a delivery that is not the amount asked. -/
theorem exactly_is_never_said_and_would_be_false (d : Periphery) :
    outputWord (fillsAt d false) ≠ .exactly ∧ ∀ asked : Nat, asked + 1 < 2 ^ 127 →
      ∃ delivered, accepts d asked delivered ∧ ¬ Word.holds asked delivered .exactly := by
  refine ⟨by cases d <;> decide, fun asked h => ⟨asked + 1, ⟨by omega, by omega, fun _ => by omega⟩, ?_⟩⟩
  simp [Word.holds]
  omega

/-- What the line says of an exact output is true of every delivery the router takes, at every periphery and for every amount, with no
assumption on what the pool or its hook delivers. -/
theorem the_output_word_is_true_of_what_the_router_takes (d : Periphery) (asked : Nat) (delivered : Int) (h : accepts d asked delivered) :
    (outputWord (fillsAt d false)).holds asked delivered := by
  cases d <;> simp_all [outputWord, fillsAt, outputFillsAt, accepts, Word.holds]

/-- At 4d85e047 and 3231810e, for every amount, both other words would be false: the router takes a delivery above the amount from a pool
with a hook, so "up to" is false, and one below it even from a pool with no hook, so "at least" is false, and so is a word that says more or
less of hook pools only. -/
theorem up_to_and_at_least_would_be_false_where_the_router_checks_nothing (d : Periphery) (unchecked : outputFillsAt d = false) (asked : Nat)
    (pos : 0 < asked) (small : asked + 1 < 2 ^ 127) :
    (∃ delivered, poolDelivers true asked delivered ∧ accepts d asked delivered ∧ ¬ Word.holds asked delivered .upTo) ∧
      ∃ delivered, poolDelivers false asked delivered ∧ accepts d asked delivered ∧ ¬ Word.holds asked delivered .atLeast := by
  refine ⟨⟨asked + 1, by simp [poolDelivers], ⟨by omega, by omega, by simp [unchecked]⟩, ?_⟩,
    ⟨asked - 1, fun _ => by omega, ⟨by omega, by omega, by simp [unchecked]⟩, ?_⟩⟩ <;> simp only [Word.holds] <;> omega

/-- The line says the pool may deliver more or less exactly where it may: where the router takes, for every amount, a larger delivery, and a
smaller one even from a pool with no hook. -/
theorem more_or_less_is_said_exactly_where_both_are_taken (d : Periphery) :
    outputWord (fillsAt d false) = .moreOrLess ↔ ∀ asked : Nat, 0 < asked → asked + 1 < 2 ^ 127 →
      (∃ delivered, poolDelivers true asked delivered ∧ accepts d asked delivered ∧ asked < delivered) ∧
        ∃ delivered, poolDelivers false asked delivered ∧ accepts d asked delivered ∧ delivered < asked := by
  constructor
  · intro said asked pos small
    have unchecked : outputFillsAt d = false := by cases d <;> simp_all [outputWord, fillsAt, outputFillsAt]
    have ⟨⟨m, hm, am, nm⟩, ⟨l, hl, al, nl⟩⟩ :=
      up_to_and_at_least_would_be_false_where_the_router_checks_nothing d unchecked asked pos small
    exact ⟨⟨m, hm, am, Int.not_le.1 nm⟩, ⟨l, hl, al, Int.not_le.1 nl⟩⟩
  · intro both
    have ⟨_, ⟨l, _, al, less⟩⟩ := both 1 (by omega) (by omega)
    cases d with
    | at545a5d2a => have := al.2.2 rfl; omega
    | _ => rfl

/-! ## What a settle of the whole debt spends from the router (#2418, #2457, #2458) -/

/-- An action of one V4_SWAP command on one currency, as `StepCall` keeps the router's debt in it (`V4Debt`) since the last settle of the
whole debt. The pool manager keeps the router's delta in the currency (v4-core `PoolManager.sol` `_accountDelta`): a credit adds to it, a
debt takes from it, and a settle of the whole debt leaves none.
- `owe x`: an exact input of `x`, not zero, paid in the currency (`V4Router.sol` `_swapExactInput`, `_swapExactInputSingle`). The router
  swaps with the widest price limit, so the pool takes at most `x` (#2407). Also an exact output paid in the currency, of amountInMaximum
  `x`: the router reverts when the pool asks more (`_swapExactOutput`, `_swapExactOutputSingle`: `V4TooMuchRequested`), so the pool takes
  at most `x` (#2571).
- `take y`: a TAKE of `y`, not zero (`DeltaResolver.sol` `_take`; `PoolManager.sol` `take`: `_accountDelta(currency, -amount)`).
- `credit y`: an exact output of `y`, not zero, whose last pool pays the currency out: the router takes the delivery `accepts` takes.
- `pay y`: a SETTLE of a stated amount `y`, not zero and not CONTRACT_BALANCE (`DeltaResolver.sol` `_settle`: the pool manager counts
  what it is paid, `PoolManager.sol` `settle`), which adds exactly `y` (#2571).
- `unstated`: every other action on the currency: a pool that pays it out of an exact input or between two pools, an exact output of
  OPEN_DELTA, a SETTLE of all the router holds, and a TAKE_PORTION. The model sets no bound on what it moves.
A TAKE of OPEN_DELTA and a TAKE_ALL take the whole credit and revert on a debt (`DeltaResolver.sol` `_getFullCredit`), so, as a settle of
the whole debt, they leave no delta, and the actions after them start from none (#2571). An exact input of OPEN_DELTA reads the whole
credit the same way and the pool takes at most it, so it leaves a credit of at least none: the actions after it start from none too, and
that credit, which a pool that fills in full leaves at none, only lowers what a later settle pays
(`a_credit_left_before_the_actions_only_lowers_what_a_settle_pays`, #2571). -/
inductive DebtAct where
  | owe (x : Nat)
  | take (y : Nat)
  | credit (y : Nat)
  | pay (y : Nat)
  | unstated

/-- What one action may move the router's delta by, at periphery `d`. Lensly knows neither the pools' state nor their hooks, so each pool
may take any part of an exact input and deliver any amount the router takes, whatever the other pools do. -/
def DebtAct.moves (d : Periphery) : DebtAct → Int → Prop
  | .owe x, δ => -(x : Int) ≤ δ ∧ δ ≤ 0
  | .take y, δ => δ = -(y : Int)
  | .credit y, δ => accepts d y δ
  | .pay y, δ => δ = (y : Int)
  | .unstated, _ => True

/-- The deltas the actions may leave: one move of each, added up. -/
def reach (d : Periphery) : List DebtAct → Int → Prop
  | [], δ => δ = 0
  | a :: as, δ => ∃ m r, a.moves d m ∧ reach d as r ∧ δ = m + r

/-- A delivery is an amount of a BalanceDelta, an int128: the least the router may take for an exact output it does not check is
`-2 ^ deliveryBits`, which a hook may deliver (`accepts`). `StepCall.kt` holds it as `V4_LEAST_DELIVERY`, rendered from this number and
pinned (#2555). -/
def deliveryBits : Nat := 127

def leastDelivery : Int := -2 ^ deliveryBits

/-- What `V4Debt` keeps of the actions at periphery `d`: `owed`, the sum of the exact inputs' amounts and the takes, and `credit`, the sum
of the least the router takes of each exact output, or none once an action moves an amount not stated. The least is the stated amount
where the router reverts on less (`outputFillsAt`, `RouterEffect.V4Swap.fills`), and `leastDelivery` elsewhere (#2555). Neither depends
on the order of the actions. -/
def track (d : Periphery) : List DebtAct → Nat × Option Int
  | [] => (0, some 0)
  | a :: as =>
    match a, track d as with
    | .owe x, (owed, credit) => (owed + x, credit)
    | .take y, (owed, credit) => (owed + y, credit)
    | .credit y, (owed, credit) => (owed, credit.map (· + if outputFillsAt d then (y : Int) else leastDelivery))
    | .pay y, (owed, credit) => (owed, credit.map (· + (y : Int)))
    | .unstated, (owed, _) => (owed, none)

/-- A settle of the whole debt (SETTLE_ALL, whose maximum `m` it reverts above, or a SETTLE of 0, with none) goes through on a delta `δ`
only when the router owes (`DeltaResolver.sol` `_getFullDebt` reverts on a credit) and no more than `m`, and it pays `-δ`. -/
def settles (m : Option Nat) (δ : Int) : Prop := δ ≤ 0 ∧ ∀ k, m = some k → -δ ≤ k

/-- The amount `payDebt` spends up to when every credit is stated: what is owed less the credit, at least 0, and no more than `m`. -/
def recorded (m : Option Nat) (owed : Nat) (credit : Int) : Nat := match m with
  | some k => min k ((owed : Int) - credit).toNat
  | none => ((owed : Int) - credit).toNat

/-- The least and the greatest move of an action whose amount is stated. -/
def DebtAct.lo (d : Periphery) : DebtAct → Int
  | .owe x => -(x : Int)
  | .take y => -(y : Int)
  | .credit y => if outputFillsAt d then (y : Int) else leastDelivery
  | .pay y => (y : Int)
  | .unstated => 0

def DebtAct.hi : DebtAct → Int
  | .owe _ => 0
  | .take y => -(y : Int)
  | .credit _ => 2 ^ 127 - 1
  | .pay y => (y : Int)
  | .unstated => 0

def sumLo (d : Periphery) : List DebtAct → Int
  | [] => 0
  | a :: as => a.lo d + sumLo d as

def sumHi : List DebtAct → Int
  | [] => 0
  | a :: as => a.hi + sumHi as

def DebtAct.stated : DebtAct → Bool
  | .unstated => false
  | _ => true

theorem DebtAct.moves_iff (d : Periphery) (a : DebtAct) (h : a.stated = true) (δ : Int) : a.moves d δ ↔ a.lo d ≤ δ ∧ δ ≤ a.hi := by
  cases a with
  | owe x => simp only [DebtAct.moves, DebtAct.lo, DebtAct.hi]
  | take y => simp only [DebtAct.moves, DebtAct.lo, DebtAct.hi]; omega
  | credit y => cases d <;> simp [DebtAct.moves, DebtAct.lo, DebtAct.hi, accepts, outputFillsAt, leastDelivery, deliveryBits] <;> omega
  | pay y => simp only [DebtAct.moves, DebtAct.lo, DebtAct.hi]; omega
  | unstated => simp [DebtAct.stated] at h

/-- When `V4Debt` keeps a stated credit, every action since the last settle stated its amount. -/
theorem track_stated (d : Periphery) (acts : List DebtAct) (owed : Nat) (c : Int) (ht : track d acts = (owed, some c)) :
    ∀ a ∈ acts, a.stated = true := by
  induction acts generalizing owed c with
  | nil => simp
  | cons a as ih =>
    rcases hs : track d as with ⟨o, cr⟩
    cases a <;> cases cr <;> simp_all [track, DebtAct.stated]

theorem sumLo_le_sumHi (d : Periphery) (acts : List DebtAct) (h : ∀ a ∈ acts, a.lo d ≤ a.hi) : sumLo d acts ≤ sumHi acts := by
  induction acts with
  | nil => simp [sumLo, sumHi]
  | cons a as ih =>
    have := h a (by simp)
    have := ih (fun b hb => h b (by simp [hb]))
    simp only [sumLo, sumHi]
    omega

/-- The deltas actions of stated amounts may leave are every integer from the sum of their least moves to the sum of their greatest. -/
theorem reach_iff (d : Periphery) (acts : List DebtAct) (hs : ∀ a ∈ acts, a.stated = true) (δ : Int) :
    reach d acts δ ↔ (∀ a ∈ acts, a.lo d ≤ a.hi) ∧ sumLo d acts ≤ δ ∧ δ ≤ sumHi acts := by
  induction acts generalizing δ with
  | nil => simp [reach, sumLo, sumHi]; omega
  | cons a as ih =>
    have ha := a.moves_iff d (hs a (by simp))
    have ih' := fun r => ih (fun b hb => hs b (by simp [hb])) r
    simp only [reach, sumLo, sumHi, List.forall_mem_cons]
    constructor
    · rintro ⟨m, r, hm, hr, rfl⟩
      have ⟨l1, l2⟩ := (ha m).1 hm
      have ⟨n, r1, r2⟩ := (ih' r).1 hr
      exact ⟨⟨by omega, n⟩, by omega, by omega⟩
    · rintro ⟨⟨lh, n⟩, l, u⟩
      have := sumLo_le_sumHi d as n
      by_cases c : a.lo d ≥ δ - sumHi as
      · exact ⟨a.lo d, δ - a.lo d, (ha _).2 ⟨by omega, by omega⟩, (ih' _).2 ⟨n, by omega, by omega⟩, by omega⟩
      · exact ⟨δ - sumHi as, sumHi as, (ha _).2 ⟨by omega, by omega⟩, (ih' _).2 ⟨n, by omega, by omega⟩, by omega⟩

/-- The least delta the actions may leave is exactly the credit `V4Debt` keeps less what is owed: each credit is the least the router takes
of its exact output (#2555). -/
theorem sumLo_eq_credit_less_owed (d : Periphery) (acts : List DebtAct) (owed : Nat) (c : Int) (ht : track d acts = (owed, some c)) :
    sumLo d acts = c - owed := by
  induction acts generalizing owed c with
  | nil => simp_all [track, sumLo]; omega
  | cons a as ih =>
    rcases hs : track d as with ⟨o, cr⟩
    cases cr with
    | none => cases a <;> simp_all [track]
    | some c' =>
      have := ih o c' hs
      cases a with
      | owe x => simp_all [track, sumLo, DebtAct.lo]; omega
      | take y => simp_all [track, sumLo, DebtAct.lo]; omega
      | pay y => simp_all [track, sumLo, DebtAct.lo]; omega
      | credit y =>
        simp only [track, hs, Option.map_some, Prod.mk.injEq, Option.some.injEq] at ht
        obtain ⟨rfl, rfl⟩ := ht
        simp only [sumLo, DebtAct.lo, this]
        omega
      | unstated => simp_all [track]

/-- No false leftover (#2555): when every credit since the last settle of the whole debt is stated, every run of the actions that lets
the settle go through pays no more than `recorded`, the amount `payDebt` spends up to (`SPEND_UP_TO`). The island reads that op as "the
router pays at most this much", so what it then shows as surely held is surely held. For any periphery, any actions and any maximum; at
4d85e047 and 3231810e this needs each unchecked exact output counted at `leastDelivery`, as a pool may deliver less than it states. -/
theorem a_settle_of_the_whole_debt_pays_no_more_than_recorded (d : Periphery) (acts : List DebtAct) (m : Option Nat) (owed : Nat) (c : Int)
    (ht : track d acts = (owed, some c)) (δ : Int) (hr : reach d acts δ) (hs : settles m δ) : -δ ≤ (recorded m owed c : Int) := by
  have ⟨_, l, _⟩ := (reach_iff d acts (track_stated d acts owed c ht) δ).1 hr
  have lo := sumLo_eq_credit_less_owed d acts owed c ht
  cases m <;> simp_all [recorded, settles] <;> omega

/-- No missed leftover (#2457, #2458): when every credit since the last settle of the whole debt is stated, the amount a settle of the
whole debt spends up to (`recorded`, `SPEND_UP_TO`) is never more than the router can pay. Whenever some run of the actions lets the settle
go through, some run lets it go through paying at least that amount. So the ledger, which counts what may stay from that amount on, never
reads a part as one that only may stay when every run leaves it in the router. For any periphery, any actions and any maximum. -/
theorem a_settle_of_the_whole_debt_spends_no_more_than_the_router_can_pay (d : Periphery) (acts : List DebtAct) (m : Option Nat)
    (owed : Nat) (c : Int) (ht : track d acts = (owed, some c)) (runs : ∃ δ, reach d acts δ ∧ settles m δ) :
    ∃ δ, reach d acts δ ∧ settles m δ ∧ (recorded m owed c : Int) ≤ -δ := by
  obtain ⟨δ', hr, hs⟩ := runs
  have hst := track_stated d acts owed c ht
  have ⟨n, l, u⟩ := (reach_iff d acts hst δ').1 hr
  have lo := sumLo_eq_credit_less_owed d acts owed c ht
  by_cases big : (recorded m owed c : Int) ≤ -δ'
  · exact ⟨δ', hr, hs, big⟩
  · refine ⟨-(recorded m owed c : Int), (reach_iff d acts hst _).2 ⟨n, ?_, ?_⟩, ⟨?_, ?_⟩, by omega⟩
    all_goals cases m <;> simp_all [recorded, settles] <;> omega

/-- No false leftover once an amount is not stated (#2571): a SETTLE_ALL of maximum `k` goes through only when it pays no more than `k`,
so when `V4Debt` keeps no stated credit, `payDebt` spends up to `k` (`SPEND_UP_TO`) and what the ledger then shows as surely held is. -/
theorem a_settle_all_pays_no_more_than_its_maximum (k : Nat) (δ : Int) (hs : settles (some k) δ) : -δ ≤ (k : Int) := hs.2 k rfl

/-- No false leftover after an exact input of the whole credit (#2571): a credit `r` of at least none left before the actions only lowers
what a settle of the whole debt pays, so it pays no more than `recorded`, as with none. -/
theorem a_credit_left_before_the_actions_only_lowers_what_a_settle_pays (d : Periphery) (acts : List DebtAct) (m : Option Nat)
    (owed : Nat) (c : Int) (ht : track d acts = (owed, some c)) (r δ : Int) (hr0 : 0 ≤ r) (hr : reach d acts δ)
    (hs : settles m (r + δ)) : -(r + δ) ≤ (recorded m owed c : Int) := by
  have ⟨_, l, _⟩ := (reach_iff d acts (track_stated d acts owed c ht) δ).1 hr
  have lo := sumLo_eq_credit_less_owed d acts owed c ht
  cases m <;> simp_all [recorded, settles] <;> omega

/-- No missed leftover from a TAKE of the whole credit (#2571): when every action since the last settle of the whole debt is stated, the
delta a TAKE of OPEN_DELTA takes is at least the stated credit less what is owed, so `StepCall` keeps that much, when positive, in the
router (`keepOutputInRouter`). -/
theorem a_take_of_the_whole_credit_takes_at_least_the_credit_less_owed (d : Periphery) (acts : List DebtAct) (owed : Nat) (c : Int)
    (ht : track d acts = (owed, some c)) (δ : Int) (hr : reach d acts δ) : c - owed ≤ δ := by
  have ⟨_, l, _⟩ := (reach_iff d acts (track_stated d acts owed c ht) δ).1 hr
  have lo := sumLo_eq_credit_less_owed d acts owed c ht
  omega

/-- ...and a TAKE_PORTION of `bips`, which reverts on a debt, takes at least that portion, rounded down, of the credit less what is owed:
`(c - owed).max(0) * bips / BPS_DENOMINATOR` (BipsLibrary.sol `calculatePortion`). -/
theorem a_take_portion_takes_at_least_its_portion_of_the_credit_less_owed (d : Periphery) (acts : List DebtAct) (owed : Nat) (c : Int)
    (ht : track d acts = (owed, some c)) (δ : Int) (hr : reach d acts δ) (pos : 0 ≤ δ) (bips : Nat) :
    (c - owed).toNat * bips / 10000 ≤ δ.toNat * bips / 10000 := by
  have := a_take_of_the_whole_credit_takes_at_least_the_credit_less_owed d acts owed c ht δ hr
  exact Nat.div_le_div_right (Nat.mul_le_mul_right bips (by omega))

/-- #2458: an exact output of 5 ETH, an exact input of 6 ETH and a SETTLE_ALL of at most 6 owe 1 ETH at 545a5d2a, which the settle spends
up to. At 4d85e047 and 3231810e the exact output may deliver nothing, so the settle spends up to its maximum, 6 (#2555). #2457: an exact
input of 100 USDC paid by the router, settled with 0, spends up to 100. -/
example : track .at545a5d2a [.credit 5, .owe 6] = (6, some 5) ∧ recorded (some 6) 6 5 = 1 := by decide
example : ∀ d, outputFillsAt d = false → recorded (some 6) (track d [.credit 5, .owe 6]).1 ((track d [.credit 5, .owe 6]).2.getD 0) = 6 := by
  intro d h; cases d <;> simp_all [track, recorded, outputFillsAt, leastDelivery, deliveryBits]
example : recorded none (track .at4d85e047 [.owe 100]).1 0 = 100 := by decide

/-- #2571: an exact output from ETH of amountInMaximum 4 and a SETTLE_ALL of at most 10 spend up to 4 at every periphery, so of 10 ETH sent
6 surely stay; a SETTLE of 0 after an exact output of amountInMaximum 10 spends up to 10. -/
example : ∀ d, recorded (some 10) (track d [.owe 4]).1 ((track d [.owe 4]).2.getD 0) = 4 := by intro d; cases d <;> decide
example : ∀ d, recorded none (track d [.owe 10]).1 ((track d [.owe 10]).2.getD 0) = 10 := by intro d; cases d <;> decide
/-- #2571 (review): an exact output from ETH of amountInMaximum 10, a SETTLE of 4 and a SETTLE_ALL of at most 100 spend up to 6, so of 20 ETH
sent 10 surely stay. -/
example : ∀ d, recorded (some 100) (track d [.owe 10, .pay 4]).1 ((track d [.owe 10, .pay 4]).2.getD 0) = 6 := by
  intro d; cases d <;> decide

/-! ## The step `describe` returns: the first unread action, or the batch (#2572)

`describe`, after its guards and for one action or more (pinned whole, `describeBlock`), makes the step of each action in order,
`val steps = params.mapIndexed { index, param -> action(V4Parts(command, parts[index]), param, call, periphery) ?: return null }`, and
returns `steps.firstOrNull { it is Step.Unread } ?: Step.Batch.each(params) { index, _ -> steps[index] }` (`returnText`). Here `action`
is any function of the index and the params value: the step of action byte `index` (paired as `pairUp_pairs_by_index` proves) with
that params value, or none for null. -/

/-- `Step.Batch.each(values, describe)`, pinned in Step.kt: `Batch(values.mapIndexed(describe))`, whose item `i` is `describe` of index
`i` and item `i` of `values` (Kotlin's `mapIndexed`, trusted). -/
def each {V S : Type} (values : List V) (describe : Nat → V → S) : List S := values.mapIdx describe

/-- Every value of the list, or none when one is none: `mapIndexed { … ?: return null }` returns null at the first null. -/
def allSome {S : Type} : List (Option S) → Option (List S)
  | [] => some []
  | o :: os => o.bind fun s => (allSome os).map (s :: ·)

/-- `val steps = params.mapIndexed { index, param -> action(…) ?: return null }`: the step of each params value with its index, or none
(`describe` returns null) when `action` gives none for any. -/
def v4Steps {P S : Type} (action : Nat → P → Option S) (params : List P) : Option (List S) := allSome (params.mapIdx action)

/-- `steps.firstOrNull { it is Step.Unread } ?: whole` (Kotlin's `firstOrNull`, trusted): the first of `steps` that `isUnread` holds for
(`is Step.Unread`), and `whole` when there is none. -/
def firstUnreadOr {S : Type} (isUnread : S → Bool) (steps : List S) (whole : S) : S := (steps.find? isUnread).getD whole

/-- `describe` from `val steps` on: none when an action is null, and otherwise `returnText`, with `batch` the `Step.Batch` that
`Step.Batch.each` makes of its items. -/
def v4Describe {P S : Type} [Inhabited S] (action : Nat → P → Option S) (isUnread : S → Bool) (batch : List S → S) (params : List P) :
    Option S :=
  (v4Steps action params).map fun steps => firstUnreadOr isUnread steps (batch (each params fun index _ => steps[index]!))

theorem allSome_some {S : Type} : ∀ {os : List (Option S)} {xs : List S}, allSome os = some xs →
    ∃ hl : xs.length = os.length, ∀ i, ∀ hi : i < os.length, os[i] = some (xs[i]'(by omega))
  | [], xs, h => by
    simp only [allSome, Option.some.injEq] at h
    subst h
    exact ⟨rfl, fun _ hi => absurd hi (Nat.not_lt_zero _)⟩
  | o :: os, xs, h => by
    cases o with
    | none => simp [allSome] at h
    | some s =>
      cases hr : allSome os with
      | none => simp [allSome, hr] at h
      | some rest =>
        simp only [allSome, hr, Option.bind_some, Option.map_some, Option.some.injEq] at h
        subst h
        have ⟨hl, hx⟩ := allSome_some hr
        refine ⟨by simp [hl], fun i hi => ?_⟩
        cases i with
        | zero => rfl
        | succ k => simpa using hx k (by simp at hi; omega)

theorem allSome_none {S : Type} : ∀ {os : List (Option S)}, allSome os = none ↔ ∃ i, ∃ hi : i < os.length, os[i] = none
  | [] => by simp [allSome]
  | o :: os => by
    cases o with
    | none => exact ⟨fun _ => ⟨0, by simp, rfl⟩, fun _ => rfl⟩
    | some s =>
      have ih := @allSome_none S os
      constructor
      · intro h
        cases hr : allSome os with
        | none =>
          have ⟨i, hi, he⟩ := ih.1 hr
          exact ⟨i + 1, by simp; omega, by simpa using he⟩
        | some _ => simp [allSome, hr] at h
      · rintro ⟨i, hi, he⟩
        cases i with
        | zero => simp at he
        | succ k =>
          have hr : allSome os = none := ih.2 ⟨k, by simp at hi; omega, by simpa using he⟩
          simp [allSome, hr]

/-- `describe` returns null exactly when `action` is null for some action, wherever it stands. -/
theorem v4Steps_none_iff {P S : Type} (action : Nat → P → Option S) (params : List P) :
    v4Steps action params = none ↔ ∃ i, ∃ hi : i < params.length, action i params[i] = none := by
  unfold v4Steps
  rw [allSome_none]
  constructor
  · rintro ⟨i, hi, he⟩
    exact ⟨i, by simpa using hi, by simpa using he⟩
  · rintro ⟨i, hi, he⟩
    exact ⟨i, by simpa using hi, by simpa using he⟩

/-- The batch `Step.Batch.each(params) { index, _ -> steps[index] }` holds `steps` itself, when there is one step per params value. -/
theorem each_index_is_the_steps {P S : Type} [Inhabited S] (params : List P) (steps : List S) (hl : steps.length = params.length) :
    each params (fun index _ => steps[index]!) = steps := by
  apply List.ext_getElem
  · simp [each, hl]
  · intro i h1 h2
    simp [each, List.getElem?_eq_getElem h2]

/-- `firstUnreadOr` is the first unread step, every step before it being read, or, when no step is unread, `whole`. -/
theorem firstUnreadOr_cases {S : Type} (isUnread : S → Bool) (whole : S) : ∀ steps : List S,
    (∃ i, ∃ hi : i < steps.length, isUnread steps[i] = true ∧ (∀ j, ∀ hj : j < i, isUnread (steps[j]'(by omega)) = false) ∧
      firstUnreadOr isUnread steps whole = steps[i]) ∨
    ((∀ s ∈ steps, isUnread s = false) ∧ firstUnreadOr isUnread steps whole = whole)
  | [] => .inr ⟨by simp, rfl⟩
  | s :: rest => by
    cases hs : isUnread s with
    | true => exact .inl ⟨0, by simp, hs, fun _ hj => absurd hj (Nat.not_lt_zero _), by simp [firstUnreadOr, hs]⟩
    | false =>
      have hf : firstUnreadOr isUnread (s :: rest) whole = firstUnreadOr isUnread rest whole := by
        simp [firstUnreadOr, hs]
      rcases firstUnreadOr_cases isUnread whole rest with ⟨i, hi, hu, hb, he⟩ | ⟨hn, he⟩
      · refine .inl ⟨i + 1, by simp; omega, by simpa using hu, fun j hj => ?_, by rw [hf, he]; simp⟩
        cases j with
        | zero => simpa using hs
        | succ k => simpa using hb k (by omega)
      · exact .inr ⟨by simp [hs]; exact hn, by rw [hf, he]⟩

/-- The step a V4_SWAP command of one action or more returns, when no action is null (any actions, any params, whatever each action's
step is): there is one step per action, step `i` the step of action `i` with params `i`; when one of them is unread (`Step.Unread`), the
whole command is the first such step, with its own reason and nothing else, every action before it being read; otherwise it is the
batch of those steps, one per action, in order. -/
theorem v4_describe_is_the_first_unread_action_or_the_batch {P S : Type} [Inhabited S] (action : Nat → P → Option S)
    (isUnread : S → Bool) (batch : List S → S) {params : List P} {r : S} (h : v4Describe action isUnread batch params = some r) :
    ∃ steps : List S, ∃ hl : steps.length = params.length,
      (∀ i, ∀ hi : i < params.length, action i params[i] = some (steps[i]'(by omega))) ∧
      ((∃ i, ∃ hi : i < steps.length, isUnread steps[i] = true ∧ (∀ j, ∀ hj : j < i, isUnread (steps[j]'(by omega)) = false) ∧
          r = steps[i]) ∨
        ((∀ s ∈ steps, isUnread s = false) ∧ r = batch steps)) := by
  unfold v4Describe at h
  cases hs : v4Steps action params with
  | none => simp [hs] at h
  | some steps =>
    simp only [hs, Option.map_some, Option.some.injEq] at h
    have ⟨hl, hx⟩ := allSome_some hs
    have hl' : steps.length = params.length := by simpa using hl
    refine ⟨steps, hl', fun i hi => ?_, ?_⟩
    · have hm := hx i (by simpa using hi)
      rw [List.getElem_mapIdx] at hm
      exact hm
    · rw [each_index_is_the_steps params steps hl'] at h
      rcases firstUnreadOr_cases isUnread (batch steps) steps with ⟨i, hi, hu, hp, he⟩ | ⟨hu, he⟩
      · exact .inl ⟨i, hi, hu, hp, h.symm.trans he⟩
      · exact .inr ⟨hu, h.symm.trans he⟩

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

/-- Argument 2 of the params: the bips of TAKE_PORTION. -/
def bipsArg : Nat := 2

def hex2 (n : Nat) : String :=
  let digit (k : Nat) : Char := "0123456789abcdef".toList.getD k '0'
  String.ofList ['0', 'x', digit (n / 16), digit (n % 16)]

/-- One ACTIONS arm, as the map writes it. -/
def armText (t : Nat) (a : Arm) : String :=
  s!"        {hex2 t} to Action({a.lay.kotlin}) \{ c, p, v, {a.binder} -> {a.helper} },"

/-- A `RouterEffect` class header on one line, as the V4 effects are written. -/
structure Effect where
  name : String
  fields : List (String × String)

def effectHeader (e : Effect) : String :=
  s!"    class {e.name}(" ++ ", ".intercalate (e.fields.map fun (n, t) => s!"val {n}: {t}") ++ ") : RouterEffect {"

def v4Swap : Effect :=
  ⟨"V4Swap", [("parts", "V4Parts"), ("pools", "V4Pools"), ("amount", "StepValue"), ("limit", "StepValue"), ("exactIn", "Boolean"),
    ("fills", "Boolean")]⟩
def v4Settle : Effect :=
  ⟨"V4Settle", [("parts", "V4Parts"), ("currency", "StepValue"), ("amount", "StepValue"), ("payer", "StepValue")]⟩
def v4SettleAll : Effect :=
  ⟨"V4SettleAll", [("parts", "V4Parts"), ("currency", "StepValue"), ("maximum", "StepValue")]⟩
def v4Take : Effect :=
  ⟨"V4Take", [("parts", "V4Parts"), ("currency", "StepValue"), ("recipient", "StepValue"), ("amount", "StepValue")]⟩
def v4TakePortion : Effect :=
  ⟨"V4TakePortion", [("parts", "V4Parts"), ("currency", "StepValue"), ("recipient", "StepValue"), ("bips", "StepValue")]⟩

def onePoolHeader : String :=
  "    class OnePool(val currency0: StepValue, val currency1: StepValue, val fee: StepValue, hook: StepValue, val zeroForOne: StepValue) : V4Pools {"
def pathHeader : String := "    class Path(val currency: StepValue, val hops: List<V4Hop>, exactIn: Boolean) : V4Pools {"
def v4HopHeader : String := "internal class V4Hop(val currency: StepValue, val fee: StepValue, val hook: StepValue)"
def v4PartsHeader : String := "internal class V4Parts(val command: StepValue, val action: StepValue)"

def kt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/V4SwapSteps.kt"
def stepKt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/Step.kt"

/-- `Step.Batch.each`, whole, which `each` models (#2572). -/
def eachLine : String :=
  "            fun each(values: List<StepValue>, describe: (Int, StepValue) -> Step): Batch = Batch(values.mapIndexed(describe))\n"
def effects : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/RouterEffect.kt"
def ledger : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepLedger.kt"

/-- The Kotlin name of each periphery, and the `Periphery` enum, whole, with each entry's flags rendered from the model. -/
def Periphery.kotlin : Periphery → String
  | .at4d85e047 => "AT_4D85E047"
  | .at3231810e => "AT_3231810E"
  | .at545a5d2a => "AT_545A5D2A"

def peripheryBlock : String := "\n".intercalate (["    internal enum class Periphery(val hopPrices: Boolean, val outputFills: Boolean) {"] ++
  [Periphery.at4d85e047, .at3231810e, .at545a5d2a].map (fun d =>
    s!"        {d.kotlin}(hopPrices = {modelHopPrices d}, outputFills = {modelOutputFills d}),") ++ ["    }"])

/-- The layout constants, each a whole line. -/
def constLines : List String :=
  [s!"    private const val SINGLE = \"{singleType}\"\n", s!"    private const val PATH = \"{pathType}\"\n",
   s!"    private const val SINGLE_HOP_PRICE = \"{singleHopType}\"\n", s!"    private const val PATH_HOP_PRICES = \"{pathHopType}\"\n",
   s!"    private const val SINGLE_HOP_PRICE_AT = {singleHopAt}\n", s!"    private const val PATH_HOP_PRICES_AT = {pathHopAt}\n"]

/-- The Action class: the layout of a periphery without minimum prices is the default for the other. -/
def actionClassBlock : String := "\n".intercalate [
  "    private class Action(",
  "        val layout: List<WhitelistParam>,",
  "        val hopLayout: List<WhitelistParam> = layout,",
  "        val describe: (StepCall, V4Parts, List<StepValue>, Periphery) -> Step?,",
  "    )"]

/-- The statement that writes the words after an exact output's amount: for each `fills`, those of its `outputWord`, or nothing. -/
def afterLine : String := match (outputWord true).after, (outputWord false).after with
  | "", "" => ""
  | "", b => s!"if (!fills) text(\"{b}\")"
  | a, b => s!"text(if (fills) \"{a}\" else \"{b}\")"

/-- The amounts of `V4Swap.line`: an exact output says `outputWord` of `fills` around the amount, or around "all" of the debt. -/
def amountBranches : String := "\n".intercalate [
  "            if (exactIn) {",
  "                if (amount.peekWord().signum() == 0) {",
  "                    text(if (fills) \"all \" else \"up to all \")",
  "                    shown(pools.tokenIn, Display.Symbol(c))",
  "                    shown(amount, OWED_TO_ROUTER)",
  "                } else {",
  "                    text(if (fills) \"exactly \" else \"up to \")",
  "                    shown(amount, amountIn)",
  "                }",
  "                text(\" for ≥ \")",
  "                shown(limit, amountOut)",
  "            } else {",
  "                text(\"up to \")",
  "                shown(limit, amountIn)",
  s!"                text(if (fills) \" for {(outputWord true).before}\" else \" for {(outputWord false).before}\")",
  "                if (amount.peekWord().signum() == 0) {",
  "                    text(\"all \")",
  "                    shown(pools.tokenOut, Display.Symbol(c))",
  "                    shown(amount, ROUTER_OWES)",
  "                } else {",
  "                    shown(amount, amountOut)",
  "                }",
  s!"                {afterLine}",
  "            }"]

/-- `Default.NO_HOP_PRICE` holds only for a price of 0 or an empty list, so no other minimum price is left unshown. The whole entry is
pinned, from its name to its closing line, so the body cannot pass as another entry's. -/
def noHopPriceHolds : String := "\n".intercalate [
  "    NO_HOP_PRICE(\"Minimum price per pool not shown. None is set.\") {",
  "        override fun holds(call: StepCall, value: StepValue): Boolean =",
  "            if (value.id < 0) value.items().isEmpty() else value.peekWord().signum() == 0",
  "    },\n"]

/-- `Default.NO_HOOK_DATA` holds only for empty data, so hook data that holds anything keeps its caution row; `unshownHookData` uses it
only for a pool with no hook. The whole entry is pinned, as `noHopPriceHolds` is (#2305). -/
def noHookDataHolds : String := "\n".intercalate [
  "    NO_HOOK_DATA(\"Hook data not shown. It is empty, and the pool has no hook.\") {",
  "        override fun holds(call: StepCall, value: StepValue): Boolean = value.peekBytes().isEmpty()",
  "    },\n"]

/- Fails unless the NO_HOP_PRICE and NO_HOOK_DATA entries lie inside `Default` itself, where each name is an entry of that enum (#2428). -/
#eval show IO Unit from do
  for entry in [noHopPriceHolds, noHookDataHolds] do
    match pinCheck ledger (some "internal enum class Default(val text: String) {") entry (← IO.FS.readFile ledger) with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/V4SwapSteps.lean proves."

/-- The ACTIONS map: its head, its nine arms and its closing line. -/
def actionsBlock : String :=
  "\n".intercalate (["    private val ACTIONS: Map<Int, Action> = mapOf("] ++ arms.map (fun (t, a) => armText t a) ++ ["    )"])

def actionBlock : String := "\n".intercalate [
  "    private fun action(parts: V4Parts, param: StepValue, call: StepCall, periphery: Periphery): Step? {",
  "        val known = ACTIONS[parts.action.peekWord().toInt()] ?: return null",
  "        val values = param.arguments(if (periphery.hopPrices) known.hopLayout else known.layout) ?: return null",
  "        return known.describe(call, parts, values, periphery)",
  "    }"]

def singlePoolBlock : String := "\n".intercalate [
  "    private fun singlePool(c: StepCall, parts: V4Parts, v: List<StepValue>, periphery: Periphery, exactIn: Boolean): Step? {",
  s!"        val s = v[{structArg}].items().toMutableList()",
  "        val price = if (periphery.hopPrices) s.removeAt(SINGLE_HOP_PRICE_AT) else null",
  s!"        val ({", ".intercalate poolKeyBinds}) = s[{poolKeyPos}].items()",
  "        if (currency0.peekAddress() >= currency1.peekAddress() || fee.peekWord() > MAX_LP_FEE) return null",
  "        if (price != null) {",
  "            if (price.peekWord().signum() != 0) return Step.Unread(listOf(HOP_PRICE_UNREAD))",
  "            price.unshownAsDefault(Default.NO_HOP_PRICE, c)",
  "        }",
  "        tickSpacing.exempt(tickSpacingExemption())",
  s!"        unshownHookData(c, hook, s[{hookDataPos}])",
  s!"        return c.apply(RouterEffect.V4Swap(parts, V4Pools.OnePool(currency0, currency1, fee, hook, zeroForOne = s[{zeroForOnePos}]), s[{amountPos}], s[{limitPos}], exactIn, fills = !exactIn && periphery.outputFills))",
  "    }"]

def pathBlock : String := "\n".intercalate [
  "    private fun path(c: StepCall, parts: V4Parts, v: List<StepValue>, periphery: Periphery, exactIn: Boolean): Step? {",
  s!"        val s = v[{structArg}].items().toMutableList()",
  "        val prices = if (periphery.hopPrices) s.removeAt(PATH_HOP_PRICES_AT) else null",
  s!"        val hops = s[{pathPos}].items().map \{ it.items() }",
  s!"        if (hops.isEmpty() || hops.size > MAX_HOPS || hops.any \{ it[{pkFeePos}].peekWord() > MAX_LP_FEE }) return null",
  "        if (prices != null) {",
  "            val count = prices.items().size",
  "            if (count != 0 && count != hops.size) return Step.Unread(listOf(HOP_PRICE_COUNT_REVERTS))",
  "            if (count != 0) return Step.Unread(listOf(HOP_PRICE_UNREAD))",
  "            prices.unshownAsDefault(Default.NO_HOP_PRICE, c)",
  "        }",
  "        hops.forEach { hop ->",
  s!"            hop[{pkTickSpacingPos}].exempt(tickSpacingExemption())",
  s!"            unshownHookData(c, hook = hop[{pkHooksPos}], data = hop[{pkHookDataPos}])",
  "        }",
  s!"        val pools = V4Pools.Path(s[{currencyPos}], hops.map \{ V4Hop(currency = it[{pkCurrencyPos}], fee = it[{pkFeePos}], hook = it[{pkHooksPos}]) }, exactIn)",
  s!"        return c.apply(RouterEffect.V4Swap(parts, pools, s[{amountPos}], s[{limitPos}], exactIn, fills = !exactIn && periphery.outputFills))",
  "    }"]

/-- `unshownHookData`: hook data is left unshown as `Default.NO_HOOK_DATA`, with no caution row, only when the pool's hook is the zero
address and the data is empty, and every other hook data keeps its caution row (#2305). -/
def unshownHookDataBlock : String := "\n".intercalate [
  "    private fun unshownHookData(c: StepCall, hook: StepValue, data: StepValue) {",
  "        if (hook.peekWord().signum() == 0 && data.peekBytes().isEmpty()) data.unshownAsDefault(Default.NO_HOOK_DATA, c) else data.exempt(hookDataExemption())",
  "    }"]

def settleBlock : String := "\n".intercalate [
  "    private fun settle(c: StepCall, parts: V4Parts, v: List<StepValue>): Step {",
  "        val (currency, amount, payer) = v",
  "        // A native coin comes from the router whoever is named as payer, so the payer flag is not shown for it.",
  "        if (currency.peekAddress() == NATIVE_COIN) payer.exempt(NATIVE_PAYER_EXEMPTION)",
  "        return c.apply(RouterEffect.V4Settle(parts, currency, amount, payer))",
  "    }"]

def settleAllLine : String :=
  "    private fun settleAll(c: StepCall, parts: V4Parts, v: List<StepValue>): Step = c.apply(RouterEffect.V4SettleAll(parts, v[0], v[1]))"

def takeLine : String :=
  "    private fun take(c: StepCall, parts: V4Parts, v: List<StepValue>): Step = c.apply(RouterEffect.V4Take(parts, v[0], v[1], v[2]))"

def takeAllBlock : String := "\n".intercalate [
  "    private fun takeAll(c: StepCall, parts: V4Parts, v: List<StepValue>): Step = line {",
  "        val (currency, minimum) = v",
  "        c.v4TakeAll(parts, currency)",
  "        v4Verb(parts, \"Take \")",
  "        text(\"all \")",
  "        shown(currency, Display.Symbol(c))",
  "        text(\" owed to the router from \")",
  "        uniswapV4(parts)",
  "        text(\" to ${senderName(c)}\")",
  "        least(c, minimum, Display.Amount(c, currency))",
  "        payees(c, V4_TAKES to c.payee(MSG_SENDER))",
  "    }"]

def takePortionBlock : String := "\n".intercalate [
  "    private fun takePortion(c: StepCall, parts: V4Parts, v: List<StepValue>): Step? {",
  s!"        if (v[{bipsArg}].peekWord() > BPS_DENOMINATOR) return null",
  "        return c.apply(RouterEffect.V4TakePortion(parts, v[0], v[1], v[2]))",
  "    }"]

def maxActionsLine : String := s!"    private const val MAX_ACTIONS = {maxActions}"

def inputLine : String := s!"    private val INPUT = {(Lay.fields outer.input).kotlin}"

/-- `parts[index]`, or `parts[index + k]` for a model that pairs params `index` with a later action. -/
def partAt (shift : Nat) : String := if shift = 0 then "parts[index]" else s!"parts[index + {shift}]"

/-- The step `describe` returns, which `v4Describe` models as `firstUnreadOr` (#2572): the first action whose step is `Step.Unread`, or the
batch of every action's step. -/
def returnText : String :=
  "        return steps.firstOrNull { it is Step.Unread } ?: Step.Batch.each(params) { index, _ -> steps[index] }"

/-- `describe`, with its decode, guards and pairing rendered from `outer`. The empty branch is copied: it is the empty list of pairs. -/
def describeBlock : String := "\n".intercalate [
  "    fun describe(command: StepValue, input: StepValue, call: StepCall, periphery: Periphery): Step? {",
  "        val values = input.arguments(INPUT) ?: return null",
  s!"        val actions = values[{outer.actionsAt}]",
  s!"        val params = values[{outer.paramsAt}].items()",
  "        val count = actions.peekBytes().size",
  "        if (" ++ " || ".intercalate (outer.refusals.map Refusal.kotlin) ++ ") return null",
  "        if (count == 0) {",
  "            // No action names the pool manager, so the command part is shown by the first words of the line its branch writes.",
  "            return line {",
  "                shown(command, Display.Choice(mapOf(command.peekWord() to \"No actions\")))",
  "                shown(actions, NOTHING_TO_DO)",
  "            }",
  "        }",
  "        // Each action is a part of its own, which the step of that action shows, so the steps show every byte of `actions`.",
  "        val parts = actions.eachByte()",
  "        // Every action is read before the batch is made, so one action Lensly cannot read makes the whole command unreadable.",
  s!"        val steps = params.mapIndexed \{ index, param -> action(V4Parts(command, {partAt outer.shift}), param, call, periphery) ?: return null }",
  returnText,
  "    }"]

/-- The text `V4SettleAll.line` in RouterEffect.kt shows before the maximum of a SETTLE_ALL that states one. -/
def settleAllMaxText : String := "                text(\" (at most \")\n"

/-- The `payerIsUser` getter of `V4Settle` (RouterEffect.kt), whole: its native check makes a native settle come from the router. -/
def payerIsUserGetter : String :=
  "        val payerIsUser: Boolean get() = currency.peekAddress() != NATIVE_COIN && payer.peekBool()\n"

/-- Each file, and the Kotlin rendered from the model that it must contain exactly once outside comments, whole (`pinCheck`). -/
def transcribed : List (String × String) :=
  [(kt, maxActionsLine), (kt, inputLine), (kt, describeBlock), (kt, peripheryBlock), (kt, actionClassBlock)] ++ constLines.map (kt, ·) ++
  [(kt, actionsBlock), (kt, actionBlock), (kt, singlePoolBlock), (kt, pathBlock), (kt, unshownHookDataBlock), (kt, settleBlock), (kt, settleAllLine),
   (kt, takeLine), (kt, takeAllBlock), (kt, takePortionBlock),
   (effects, effectHeader v4Swap), (effects, effectHeader v4Settle), (effects, effectHeader v4SettleAll), (effects, effectHeader v4Take),
   (effects, effectHeader v4TakePortion), (effects, onePoolHeader), (effects, pathHeader), (effects, v4HopHeader),
   (effects, v4PartsHeader), (effects, amountBranches), (effects, settleAllMaxText), (effects, payerIsUserGetter),
   (ledger, noHopPriceHolds), (ledger, noHookDataHolds),
   (stepKt, eachLine)]

/- Fails the check unless each Kotlin block rendered from the model above occurs exactly once outside comments, whole, as `pinCheck`
requires. A change to any of it must change the model here, and then the theorem must still go through. -/
#eval show IO Unit from do
  for (file, kotlin) in transcribed do
    match pinCheck file none kotlin (← IO.FS.readFile file) with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/V4SwapSteps.lean proves."

/-! ## The ops the v4 actions append, in StepCall.kt (#2407, #2418, #2423, #2457, #2458) -/

def stepCallKt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepCall.kt"

/-- A v4 swap moves no coin (V4Router.sol `_swap` leaves a delta), so it appends no op: the router's coin leaves only by a settle (#2571).
Its input: an exact input of an amount is `DebtAct.owe` of it, an exact output `DebtAct.owe` of its amountInMaximum (#2571), and an exact
input of OPEN_DELTA starts the actions again from none, as it leaves a credit of at least none
(`a_credit_left_before_the_actions_only_lowers_what_a_settle_pays`). Each currency it pays out: the last of an exact output of an amount is `DebtAct.credit`, and every other
is `unstated`. The V4Swap branch is pinned whole (`v4SwapBranch`), so no line of it appends an op. -/
def v4SwapOps : String := "\n".intercalate [
  "            val amount = effect.amount.peekWord()",
  "            val input = v4Debt(effect.parts, effect.tokenIn)",
  "            if (effect.exactIn && amount.signum() == 0) {",
  "                input.owed = BigInteger.ZERO",
  "                input.credit = BigInteger.ZERO",
  "            } else {",
  "                input.owed += if (effect.exactIn) amount else effect.limit.peekWord()",
  "            }",
  "            val out = paidOut(effect.pools)",
  "            out.forEachIndexed { index, currency ->",
  "                val debt = v4Debt(effect.parts, currency.peekAddress())",
  "                debt.credit = if (index == out.lastIndex && !effect.exactIn && amount.signum() != 0) debt.credit?.plus(if (effect.fills) amount else V4_LEAST_DELIVERY) else null",
  "            }"]

/-- A SETTLE (DeltaResolver.sol `_settle`): of zero, the whole debt (`payDebt`), from the router unless the user pays, for every currency
(#2457); of an amount, exactly that from the router unless the user pays, `DebtAct.pay` (#2571); of all the router holds, which may pay
more than the debt by a part not stated, `unstated`. -/
def v4SettleOps : String := "\n".intercalate [
  "            val debt = v4Debt(effect.parts, currency)",
  "            if (amount.signum() == 0) {",
  "                payDebt(currency, debt, maximum = null, fromRouter = !effect.payerIsUser)",
  "            } else {",
  "                if (!effect.payerIsUser) spendOrEmpty(currency, amount)",
  "                debt.credit = if (amount == CONTRACT_BALANCE) null else debt.credit?.plus(amount)",
  "            }"]

/-- A SETTLE_ALL: the whole debt, at most its maximum (V4Router.sol: `V4TooMuchRequested` above it), from the router for the native coin. -/
def v4SettleAllOp : String :=
  "            payDebt(currency, v4Debt(effect.parts, currency), effect.maximum.peekWord(), fromRouter = currency == NATIVE_COIN)"

/-- A TAKE of an amount is `DebtAct.take`. A TAKE of OPEN_DELTA takes the whole credit and reverts on a debt (DeltaResolver.sol
`_getFullCredit`), so it leaves no delta: the actions after it start from none, as after a settle of the whole debt (#2571). -/
def v4TakeOp : String := "\n".intercalate [
  "            val least = if (amount.signum() != 0) amount else debt.credit?.let { (it - debt.owed).max(BigInteger.ZERO) } ?: BigInteger.ZERO",
  "            if (amount.signum() != 0) {",
  "                debt.owed += amount",
  "            } else {",
  "                debt.owed = BigInteger.ZERO",
  "                debt.credit = BigInteger.ZERO",
  "            }"]

/-- A TAKE_PORTION, of any bips, reads the whole credit and may leave part of it: `unstated`. What it keeps is at least its portion of the
stated credit less what is owed (`a_take_portion_takes_at_least_its_portion_of_the_credit_less_owed`, #2571). A TAKE_ALL takes the whole credit and leaves no
delta, as a TAKE of OPEN_DELTA (#2571). -/
def v4TakePortionOp : String := "\n".intercalate [
  "            val debt = v4Debt(effect.parts, effect.currency.peekAddress())",
  "            val bips = effect.bips.peekWord()",
  "            val least = debt.credit?.let { (it - debt.owed).max(BigInteger.ZERO) * bips / BPS_DENOMINATOR } ?: BigInteger.ZERO",
  "            debt.credit = null"]
def v4TakeAllOp : String := "\n".intercalate [
  "        val debt = v4Debt(parts, currency.peekAddress())",
  "        debt.owed = BigInteger.ZERO",
  "        debt.credit = BigInteger.ZERO"]

/-- `V4_LEAST_DELIVERY`, the credit of an exact output the router does not check: `leastDelivery`, rendered from `deliveryBits`. -/
def leastDeliveryOp : String :=
  s!"private val V4_LEAST_DELIVERY: BigInteger = BigInteger.ONE.shiftLeft({deliveryBits}).negate()"

/-- A settle of the whole debt: with every amount stated (`track` gives `some`), it spends up to `recorded`, which
`a_settle_of_the_whole_debt_pays_no_more_than_recorded` proves no less than any run pays, and
`a_settle_of_the_whole_debt_spends_no_more_than_the_router_can_pay` no more than some run pays; otherwise up to the maximum of a SETTLE_ALL
(`a_settle_all_pays_no_more_than_its_maximum`, #2571), or with none some unknown part.
It leaves no delta, so the debt starts again from none. -/
def payDebtOps : String := "\n".intercalate [
  "        val most = debt.credit?.let { (debt.owed - it).max(BigInteger.ZERO) }?.let { maximum?.min(it) ?: it } ?: maximum",
  "        if (fromRouter && most == null) spendUnknownFromRouter(currency)",
  "        if (fromRouter && most != null && most.signum() != 0) router.append(RouterOp.SPEND_UP_TO, currency, amount = most)",
  "        debt.owed = BigInteger.ZERO",
  "        debt.credit = BigInteger.ZERO"]

/-- Each V4_SWAP command, one unlock, starts with no debt in any currency: a debt is kept for the command whose part it is. -/
def v4DebtOfOp : String :=
  "        v4Debts[currency]?.takeIf { it.command === parts.command } ?: V4Debt(parts.command).also { v4Debts[currency] = it }"

/-- The state `track` starts from: nothing owed and a stated credit of none. -/
def v4DebtFields : String := "\n".intercalate [
  "        var owed: BigInteger = BigInteger.ZERO",
  "        var credit: BigInteger? = BigInteger.ZERO"]

/-- What a v4 swap pays out: each currency after its input. -/
def paidOutOps : String := "\n".intercalate [
  "        is V4Pools.OnePool -> listOf(pools.tokenOut)",
  "        is V4Pools.Path -> pools.tokens.drop(1)"]

/-- The V4Settle branch, whole, from its head through `effect.line(this)`: the lines that choose its currency and amount are pinned too. -/
def v4SettleBranch : String := "\n".intercalate [
  "is RouterEffect.V4Settle -> {",
  "            val currency = effect.currency.peekAddress()",
  "            val amount = effect.amount.peekWord()",
  "            val debt = v4Debt(effect.parts, currency)",
  "            if (amount.signum() == 0) {",
  "                payDebt(currency, debt, maximum = null, fromRouter = !effect.payerIsUser)",
  "            } else {",
  "                if (!effect.payerIsUser) spendOrEmpty(currency, amount)",
  "                debt.credit = if (amount == CONTRACT_BALANCE) null else debt.credit?.plus(amount)",
  "            }",
  "            effect.line(this)\n"]

/-- The V4SettleAll branch, whole, from its head through `effect.line(this)`: the line that chooses its currency is pinned too. -/
def v4SettleAllBranch : String := "\n".intercalate [
  "is RouterEffect.V4SettleAll -> {",
  "            val currency = effect.currency.peekAddress()",
  "            payDebt(currency, v4Debt(effect.parts, currency), effect.maximum.peekWord(), fromRouter = currency == NATIVE_COIN)",
  "            effect.line(this)\n"]

/-- The V4Take branch, whole, from its head through `effect.line(this)`: the lines that choose its amount and debt key are pinned too. What
it keeps in the router is at least its stated amount, or for a TAKE of OPEN_DELTA the stated credit less what is owed
(`a_take_of_the_whole_credit_takes_at_least_the_credit_less_owed`), which may be 0, as `_take` skips 0 (#2571). -/
def v4TakeBranch : String := "\n".intercalate [
  "is RouterEffect.V4Take -> {",
  "            val amount = effect.amount.peekWord()",
  "            val debt = v4Debt(effect.parts, effect.currency.peekAddress())",
  v4TakeOp,
  "            keepOutputInRouter(effect.currency.peekAddress(), effect.recipient.peekAddress(), least)",
  "            effect.line(this)\n"]

/-- The V4Swap branch, whole, from its head through its close (#2571): it appends no op. -/
def v4SwapBranch : String := "\n".intercalate [
  "is RouterEffect.V4Swap -> {",
  v4SwapOps,
  "            effect.line(this)",
  "        }\n"]

/-- The V4TakePortion branch, whole, from its head through `effect.line(this)`: a portion of 0 bips keeps nothing, and any other at least
its portion of the stated credit less what is owed, which may be 0 (#2571). -/
def v4TakePortionBranch : String := "\n".intercalate [
  "is RouterEffect.V4TakePortion -> {",
  v4TakePortionOp,
  "            if (bips.signum() != 0) keepOutputInRouter(effect.currency.peekAddress(), effect.recipient.peekAddress(), least)",
  "            effect.line(this)\n"]

/- Fails unless each snippet above occurs once outside comments, inside the declaration it names (`pinCheck`), so a change to any of
these ops fails this file. -/
#eval show IO Unit from do
  for (head, snippet) in [("is RouterEffect.V4Swap -> {", v4SwapOps), ("is RouterEffect.V4Settle -> {", v4SettleOps),
      ("is RouterEffect.V4SettleAll -> {", v4SettleAllOp), ("is RouterEffect.V4Take -> {", v4TakeOp),
      ("is RouterEffect.V4TakePortion -> {", v4TakePortionOp), ("fun v4TakeAll(parts: V4Parts, currency: StepValue) {", v4TakeAllOp),
      ("private fun payDebt(currency: String, debt: V4Debt, maximum: BigInteger?, fromRouter: Boolean) {", payDebtOps),
      ("private fun v4Debt(parts: V4Parts, currency: String): V4Debt =", v4DebtOfOp),
      ("private class V4Debt(val command: StepValue) {", v4DebtFields),
      ("private fun paidOut(pools: V4Pools): List<StepValue> = when (pools) {", paidOutOps),
      ("is RouterEffect.V4Settle -> {", v4SettleBranch), ("is RouterEffect.V4SettleAll -> {", v4SettleAllBranch),
      ("is RouterEffect.V4Take -> {", v4TakeBranch), ("is RouterEffect.V4Swap -> {", v4SwapBranch),
      ("is RouterEffect.V4TakePortion -> {", v4TakePortionBranch)] do
    match pinCheck stepCallKt (some head) snippet (← IO.FS.readFile stepCallKt) with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/V4SwapSteps.lean proves."
  match pinCheck stepCallKt none leastDeliveryOp (← IO.FS.readFile stepCallKt) with
  | .ok () => pure ()
  | .error e => throw <| IO.userError s!"{e}\nwhich lean/V4SwapSteps.lean proves."
