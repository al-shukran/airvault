/-!
# FS-660 property 2, the protocol calls: the effect the protocol describer chooses for each approved call

`ProtocolSteps` (`chains/evm/signer/src/main/kotlin/app/lensly/core/registry/ProtocolSteps.kt`) reads the calls the candidate entries
approve on the Aave V3 pools and WETH gateway, the Compound V3 markets, the Lido stETH, wstETH and withdrawal queue contracts and the
wrapped native coins. For each network, contract and selector it chooses the signature it reads the call with, the line it builds, and
which value fills each part of that line: each amount and its token, each account a line names or a step pays, each value left unshown
by an `Exemption` or a `Default`. This file proves that choice equal to the contract's own, for every network, contract and selector:

- `every_call_chooses_the_contracts_effect`: for any chain id, any contract address and any selector, the describer reads the call
  exactly when a candidate entry approves it and the contract runs it (`spec`), with the contract's signature, builds the line `spec`
  names, and fills each part with the value the contract uses in that role. That includes what an amount of 2^256 - 1 means: a
  Compound V3 supply of it repays the whole debt of the base token and a withdrawal takes the whole base balance, and for collateral
  the market reverts, which the describer shows as refused (`refusedMaximum`, pinned below).
- `the_describer_reads_only_the_rate_mode_the_pool_runs`: the Aave rate mode the describer names (`VARIABLE_RATE`, the only wording of
  `RATE`) is the one mode the pool runs; `refusedRate`, pinned below, shows a borrow or repayment at any other mode as refused.
- `a_repayment_of_the_maximum_is_refused_where_the_pool_always_reverts`: an Aave `repay` or `repayWithPermit` is refused
  (`refusedRepayAll`, rendered from `repayAllConds` and pinned below) exactly when the pool reverts on it whatever else holds: an
  amount of 2^256 - 1 on behalf of an account other than the message sender (ValidationLogic.sol :180-183).
- `lidoRequests_length` and `lidoRequests_by_index` (#2564): a Lido `requestWithdrawals` of one amount or more is a batch of one step per
  amount, in order, and step `i` is the line of amount `i` (with the owner's warning on step 0 only).

`spec` models each contract at a pinned commit, and it is TRUSTED as that model (FS-660 Trusted Base): Aave V3 aave-dao/aave-v3-origin
8305565ae342f1773c42cd2e4593f175fe5968a0 (`src/contracts/protocol/pool/Pool.sol`, `src/contracts/protocol/libraries/logic/
SupplyLogic.sol`, `BorrowLogic.sol`, `ValidationLogic.sol`, `src/contracts/helpers/WrappedTokenGatewayV3.sol`); Compound V3
compound-finance/comet f766f51583c23acc33b2a7824654ef2029a96804 (`contracts/CometWithExtendedAssetList.sol`); Lido lidofinance/core
2bd532298d85cdf520169fdc0c5fb0cc9baf03c3 (`contracts/0.4.24/Lido.sol`, `contracts/0.6.12/WstETH.sol`, `contracts/0.8.9/
WithdrawalQueue.sol`); WETH9 gnosis/canonical-weth 0dd1ea3e295eef916d0c6223ec63141137d22d67 (`contracts/WETH9.sol`, the code of WETH on
Ethereum, WBNB and WAVAX); WETH98 ethereum-optimism/optimism 2a63d9f7bb185e940870c683386f327df34b2ab5
(`packages/contracts-bedrock/src/universal/WETH98.sol`, WETH on OP Mainnet and Base); aeWETH OffchainLabs/token-bridge-contracts
0746a71321cdb2d6df6b15158c7ecbb9ece84b12 (`contracts/tokenbridge/libraries/aeWETH.sol`, WETH on Arbitrum One). Each entry cites the lines
it models, and its names are the Solidity parameter names, not the comments'. Which calls Lensly reads is the candidate entries of
`tools/registry-data/approved-contracts/candidate-whitelist.json`: the last command checks that `spec` lists exactly the entries that file
holds for these contracts, with their signatures. The selector of each signature is the first four bytes of its Keccak-256 hash, which
`WhitelistEntry` checks for every approved entry (`selectorOf`, web3j `Hash.sha3`).

`model` is the describer, transcribed. The last command renders the Kotlin of every transcribed declaration from `model` (the address
tables, each map of `Known` calls with each lambda, `BY_CONTRACT`, `describe` and the line helpers) and fails unless the Kotlin source
holds each declaration exactly once outside comments, whole (`pinCheck`, #2328). Every value a lambda reads (`c.arg(i)`, `c.items(i)`,
`c.sent`, `c.caller`, `c.from`, a binding, an address constant) and every verb the line starts with is rendered from `model`: the command
checks that changing any one part of the model changes the rendered Kotlin, and that no index in it is written outside the model.

Trusted base, not proved here: the Kotlin semantics of `mapOf`, `+` on maps (the right side wins), `buildMap` and `put` (a later put
wins), `if`, `forEach`, and `mapIndexed`, which `Step.Batch.each` calls (pinned) and which passes each item with its index, in order;
`StepCall.arg`, `items`, `exempt`, `sent`, `caller` and `from`, which give the decoded value at an index, the
items of an array, the native amount sent and the message sender and signer of the call (FS-656); `describe` receives the lowercase
contract and selector of an approved entry, whose parameters are decoded with its signature's types (`CallSteps.describe`,
`WhitelistEntry`); `ContractCall.MAX_UINT256` is 2^256 - 1 (`maxUint256`), and `peekAddress` and `caller` are lowercase addresses, so
`!=` between them is inequality of accounts. The base token of each Compound market (`CompoundMarket.base`) was read on its network with `baseToken()`, and the
stETH address of wstETH and of the queue was set when they were deployed (Lido's deployed-contracts list); both are TRUSTED data.
Wording is copied, not modelled.

Check, from `islands/`: `lean lean/ProtocolSteps.lean`. Core Lean 4 only.
-/

set_option warningAsError true

/-! ## ABI types and paths into them -/

/-- An ABI type: a word or bytes type, or an array of a type. -/
inductive Abi where
  | leaf (type : String)
  | array (item : Abi)

def Abi.type : Abi → String
  | .leaf t => t
  | .array a => a.type ++ "[]"

/-- One step into the decoded arguments: argument `n`, or each item of an array. -/
inductive Seg where
  | at (n : Nat)
  | each

/-- The contract's name of the value at `path` inside a value of type `a`, as a suffix (`[]`). -/
def Abi.nameAt : Abi → List Seg → Option String
  | _, [] => some ""
  | .array a, .each :: rest => (a.nameAt rest).map ("[]" ++ ·)
  | _, _ => none

/-- The contract's name of the value at `path` in an argument list (`_amounts[]`). -/
def nameIn (params : List (String × Abi)) : List Seg → Option String
  | .at n :: rest => match params[n]? with
    | some (name, a) => (a.nameAt rest).map (name ++ ·)
    | none => none
  | _ => none

def address : Abi := .leaf "address"
def boolean : Abi := .leaf "bool"
def bytes32 : Abi := .leaf "bytes32"
def uint8 : Abi := .leaf "uint8"
def uint16 : Abi := .leaf "uint16"
def uint256 : Abi := .leaf "uint256"

/-! ## What a choice is -/

/-- Where the value of one role comes from, as the Kotlin lambda reads it. -/
inductive Src where
  /-- `c.arg(i)`: decoded argument `i`. -/
  | arg (i : Nat)
  /-- `c.items(i)`: the items of decoded array argument `i`. -/
  | items (i : Nat)
  /-- `i` passed to `c.exempt(i, …)`: decoded argument `i`. -/
  | idx (i : Nat)
  /-- A constant named `name` that holds the index `i` of a decoded argument. -/
  | konstIdx (name : String) (i : Nat)
  /-- A constant named `name` that holds the index range `lo..hi` of decoded arguments. -/
  | range (name : String) (lo hi : Nat)
  /-- A `val` of the lambda, bound in the entry's `binds` to one of the above. -/
  | bound (name : String)
  /-- The lambda parameter `param` that runs over the items of the bound list `list`. -/
  | item (list param : String)
  /-- `c.sent`: the native amount the call sends. -/
  | sent
  /-- `c.caller`: the account the contract sees as its message sender. -/
  | caller
  /-- `c.from`: the signing account. -/
  | signer
  /-- The native coin, as `Display.Native` and `nativeOrAll` name it. -/
  | native
  /-- The contract's own token, as `Display.Wrapped` names it. -/
  | wrapped
  /-- An address constant named `name`, holding `addr`. -/
  | konst (name addr : String)
  /-- What an amount of 2^256 - 1 means: `"all"` (`amountOrAll`, `nativeOrAll`) or `"the amount"`. -/
  | means (meaning : String)
  /-- The bound `val` `name`, or `fallback` when it holds the zero address. -/
  | orZero (name : String) (fallback : Src)

/-- The path into the decoded arguments a source reads, through the lambda's bindings. -/
def Src.path (binds : List (String × Src)) : Src → Option (List Seg)
  | .arg i | .idx i | .konstIdx _ i => some [.at i]
  | .items i => some [.at i, .each]
  | .bound n | .item n _ => match binds.lookup n with
    | some (.arg i) => some [.at i]
    | some (.items i) => some [.at i, .each]
    | _ => none
  | _ => none

/-- The contract's name of a source, read through the contract's parameter names. -/
def Src.name (params : List (String × Abi)) (binds : List (String × Src)) : Src → String
  | .range _ lo hi => ",".intercalate ((List.range (hi + 1 - lo)).map fun j => (nameIn params [.at (lo + j)]).getD "?")
  | .sent => "msg.value"
  | .caller => "msg.sender"
  | .signer => "signer"
  | .native => "native coin"
  | .wrapped => "this contract"
  | .konst _ a => a
  | .means m => m
  | .orZero n fb =>
    let own := (((Src.bound n).path binds).bind (nameIn params)).getD "?"
    own ++ ", or " ++ fb.name params binds ++ " when " ++ own ++ " is the zero address"
  | s => ((s.path binds).bind (nameIn params)).getD "?"

/-- The choice made for one call: the signature it is read with, the line built (its first words), and the contract's name of the
value that fills each role. -/
structure Choice where
  signature : String
  kind : String
  uses : List (String × String)
deriving DecidableEq

/-- The contract's side: its function's name and parameters, the line, and the contract's value for each role. -/
structure Spec where
  name : String
  params : List (String × Abi)
  kind : String
  uses : List (String × String)

def Spec.signature (s : Spec) : String := s.name ++ "(" ++ ",".intercalate (s.params.map (·.2.type)) ++ ")"

def Spec.choice (s : Spec) : Choice := ⟨s.signature, s.kind, s.uses⟩

/-- The describer's side: one `Known` entry, its signature, the first words of its line, the `val`s its lambda binds and where each
role's value comes from. -/
structure Known where
  signature : String
  kind : String
  binds : List (String × Src)
  uses : List (String × Src)

def Known.choice (k : Known) (params : List (String × Abi)) : Choice :=
  ⟨k.signature, k.kind, k.uses.map fun (r, s) => (r, s.name params k.binds)⟩

/-- The two sides agree: both read the call with the same choice, or neither reads it. -/
def agree : Option Known → Option Spec → Bool
  | none, none => true
  | some k, some s => k.choice s.params == s.choice
  | _, _ => false

/-! ## The contracts -/

/-- The meaning of an amount of 2^256 - 1 in a Compound V3 supply: the borrow balance of the account it supplies to, for the base token
(`supplyInternal`, :742-744), and a revert for collateral (`safe128(amount)`, :747). -/
def cometSupplyAll : String := "the borrow balance of the account it supplies to for the base token, and a revert for collateral"

/-- The meaning of an amount of 2^256 - 1 in a Compound V3 withdrawal: the whole balance of the account it withdraws from, for the base
token (`withdrawInternal`, :963-966), and a revert for collateral (`safe128(amount)`, :969). -/
def cometWithdrawAll : String := "the whole balance for the base token, and a revert for collateral"

/-- The meaning of an owner in Lido's queue (`requestWithdrawals`, :130): `_owner`, or the caller when it is the zero address. -/
def queueOwner : String := "_owner, or msg.sender when _owner is the zero address"

/-- The stETH token: the Lido proxy, which wstETH's `stETH` (WstETH.sol :29, :34-40) and the queue's `STETH` (WithdrawalQueue.sol :60,
:80, `WSTETH.stETH()`) hold since deployment. -/
def specStEth : String := "0xae7ab96520de3a18e5e111b5eaab095312d7fe84"

/-- wstETH's own token, which `unwrap` burns (WstETH.sol :72). -/
def specWstEth : String := "0x7f39c581f595b53c5cb19bd0b3f8da6c935e2ca0"

/-! ### Aave V3 Pool (aave-v3-origin 8305565a `src/contracts/protocol/pool/Pool.sol`) -/

/-- `supply` (Pool.sol :118-138): `SupplyLogic.executeSupply` takes `amount` of `asset` from the caller (SupplyLogic.sol :62) and mints
the aTokens to `onBehalfOf`; `referralCode` is passed on. An amount of 2^256 - 1 has no meaning of its own. -/
def aaveSupply : Spec := ⟨"supply", [("asset", address), ("amount", uint256), ("onBehalfOf", address), ("referralCode", uint16)],
  "Supply",
  [("pays: supplies to", "onBehalfOf"), ("amount", "amount"), ("amount token", "asset"), ("at max", "the amount"),
   ("on behalf of", "onBehalfOf"), ("referral", "referralCode")]⟩

/-- `withdraw` (Pool.sol :179-200): `SupplyLogic.executeWithdraw` burns the caller's aTokens and sends `amount` of `asset` to `to`; an
amount of 2^256 - 1 is the whole balance (SupplyLogic.sol :124-127). -/
def aaveWithdraw : Spec := ⟨"withdraw", [("asset", address), ("amount", uint256), ("to", address)], "Withdraw",
  [("pays: withdraws to", "to"), ("amount", "amount"), ("amount token", "asset"), ("at max", "all"), ("to", "to")]⟩

/-- `borrow` (Pool.sol :203-228): `BorrowLogic.executeBorrow` adds the debt to `onBehalfOf` at `interestRateMode` and sends the funds
to the caller, `params.user = _msgSender()` (BorrowLogic.sol :92). -/
def aaveBorrow : Spec := ⟨"borrow",
  [("asset", address), ("amount", uint256), ("interestRateMode", uint256), ("referralCode", uint16), ("onBehalfOf", address)],
  "Borrow",
  [("pays: sends the borrowed funds to", "msg.sender"), ("amount", "amount"), ("amount token", "asset"), ("at max", "the amount"),
   ("rate", "interestRateMode"), ("on behalf of", "onBehalfOf"), ("referral", "referralCode")]⟩

/-- What an amount of 2^256 - 1 means in `repay` and `repayWithPermit`: the whole debt when `onBehalfOf` is the caller, and a revert for
any other account (`specRepayReverts`). -/
def poolRepayAll : String := "the whole debt when onBehalfOf is msg.sender, and a revert for any other onBehalfOf"

/-- `type(uint256).max`. -/
def specUint256Max : Nat := 2 ^ 256 - 1

/-- Whether `repay` or `repayWithPermit` reverts: `executeRepay` (BorrowLogic.sol :126-148) calls `validateRepay` (ValidationLogic.sol
:167-190) with `params.user`, which both functions set to `_msgSender()` (Pool.sol :245, :283), and `validateRepay` requires
`amountSent != type(uint256).max || user == onBehalfOf` (:180-183). `other` is whether any other check of the call fails: a zero amount,
the rate mode, an inactive or paused reserve, no debt, the token transfer; each reads the pool's state or other arguments. -/
def specRepayReverts (amountSent : Nat) (user onBehalfOf : String) (other : Bool) : Bool :=
  !(amountSent != specUint256Max || user == onBehalfOf) || other

/-- `repay` (Pool.sol :231-255): `BorrowLogic.executeRepay` takes `amount` of `asset` from the caller and burns the debt of
`onBehalfOf`; an amount above the debt, 2^256 - 1 included, repays the whole debt (BorrowLogic.sol :158-160), and 2^256 - 1 is accepted
only for the caller's own debt (ValidationLogic.sol :180-183, `specRepayReverts`). -/
def aaveRepay : Spec := ⟨"repay",
  [("asset", address), ("amount", uint256), ("interestRateMode", uint256), ("onBehalfOf", address)], "Repay",
  [("pays: repays the debt of", "onBehalfOf"), ("amount", "amount"), ("amount token", "asset"), ("at max", poolRepayAll),
   ("rate", "interestRateMode"), ("on behalf of", "onBehalfOf")]⟩

/-- The interest rate mode the pool runs: `borrow`, `repay`, `repayWithPermit` and `repayWithATokens` convert `interestRateMode` to
`DataTypes.InterestRateMode` (Pool.sol :221, :248, :286, :320; NONE, __DEPRECATED, VARIABLE: a larger number reverts), and
`validateBorrow` (ValidationLogic.sol :138-141) and `validateRepay` (:175-178) require VARIABLE, so every other mode reverts. -/
def poolRateMode : Nat := 2

/-- `setUserUseReserveAsCollateral` (Pool.sol :330): turns the use of the caller's supplied `asset` as collateral on or off. -/
def aaveCollateral : Spec := ⟨"setUserUseReserveAsCollateral", [("asset", address), ("useAsCollateral", boolean)], "as collateral",
  [("use as collateral", "useAsCollateral"), ("token", "asset")]⟩

/-- `setUserEMode` (Pool.sol :754): sets the caller's efficiency mode category; category 0 turns it off. -/
def aaveEMode : Spec := ⟨"setUserEMode", [("categoryId", uint8)], "Set efficiency mode", [("category", "categoryId")]⟩

/-- The deadline and the signature of a permit (Pool.sol :141-176, :258-301), which the pool passes to the token's `permit`. -/
def permitParams : List (String × Abi) :=
  [("deadline", uint256), ("permitV", uint8), ("permitR", bytes32), ("permitS", bytes32)]

def permitUses : List (String × String) :=
  [("permit deadline exempt", "deadline"), ("permit signature exempt", "permitV,permitR,permitS")]

/-- `supplyWithPermit` (Pool.sol :141-176): `supply`, after the token's `permit` with the caller as owner. -/
def aaveSupplyWithPermit : Spec := ⟨"supplyWithPermit",
  [("asset", address), ("amount", uint256), ("onBehalfOf", address), ("referralCode", uint16)] ++ permitParams, "Supply",
  permitUses ++ aaveSupply.uses⟩

/-- `repayWithPermit` (Pool.sol :258-301): `repay`, after the token's `permit` with the caller as owner. -/
def aaveRepayWithPermit : Spec := ⟨"repayWithPermit",
  [("asset", address), ("amount", uint256), ("interestRateMode", uint256), ("onBehalfOf", address)] ++ permitParams, "Repay",
  permitUses ++ aaveRepay.uses⟩

/-- `repayWithATokens` (Pool.sol :304-327): repays the caller's own debt with the caller's aTokens of `asset`; 2^256 - 1 is the whole
aToken balance, at most the debt (BorrowLogic.sol :151-160). -/
def aaveRepayWithATokens : Spec := ⟨"repayWithATokens",
  [("asset", address), ("amount", uint256), ("interestRateMode", uint256)], "Repay",
  [("amount", "amount"), ("amount token", "asset"), ("at max", "up to all"), ("rate", "interestRateMode"), ("paid from supplied", "asset")]⟩

/-! ### Aave V3 WrappedTokenGatewayV3 (aave-v3-origin 8305565a `src/contracts/helpers/WrappedTokenGatewayV3.sol`)

The first parameter of each function has no name and is not used. -/

/-- `depositETH` (:45-48): wraps `msg.value` and supplies it on behalf of `onBehalfOf`. -/
def gatewayDeposit : Spec := ⟨"depositETH", [("unnamed", address), ("onBehalfOf", address), ("referralCode", uint16)], "Supply",
  [("gateway exempt", "unnamed"), ("pays: supplies to", "onBehalfOf"), ("amount", "msg.value"), ("on behalf of", "onBehalfOf"),
   ("referral", "referralCode")]⟩

/-- `withdrawETH` (:55-70): withdraws `amount` of the caller's aWETH, the whole balance for 2^256 - 1, and sends it as ETH to `to`. -/
def gatewayWithdraw : Spec := ⟨"withdrawETH", [("unnamed", address), ("amount", uint256), ("to", address)], "Withdraw",
  [("gateway exempt", "unnamed"), ("pays: withdraws to", "to"), ("amount", "amount"), ("amount token", "native coin"),
   ("at max", "all"), ("to", "to")]⟩

/-- `repayETH` (:77-96): repays the variable debt of `onBehalfOf`, at most `amount` (2^256 - 1 is the whole debt), from `msg.value`,
and refunds the rest. -/
def gatewayRepay : Spec := ⟨"repayETH", [("unnamed", address), ("amount", uint256), ("onBehalfOf", address)], "Repay",
  [("gateway exempt", "unnamed"), ("pays: repays the debt of", "onBehalfOf"), ("amount", "amount"), ("amount token", "native coin"),
   ("at max", "all"), ("on behalf of", "onBehalfOf"), ("sending", "msg.value")]⟩

/-- `borrowETH` (:103-113): borrows `amount` of WETH at the variable rate on behalf of the caller and sends it as ETH to the caller. -/
def gatewayBorrow : Spec := ⟨"borrowETH", [("unnamed", address), ("amount", uint256), ("referralCode", uint16)], "Borrow",
  [("gateway exempt", "unnamed"), ("pays: sends the borrowed ETH to", "msg.sender"), ("amount", "amount"),
   ("amount token", "native coin"), ("at max", "the amount"), ("referral", "referralCode")]⟩

/-! ### Compound V3 Comet (comet f766f515 `contracts/CometWithExtendedAssetList.sol`)

`supplyInternal` (:737-749) and `withdrawInternal` (:959-971): an asset other than `baseToken` is collateral. -/

/-- `supply` (:708-710): supplies from the caller to the caller. -/
def cometSupply : Spec := ⟨"supply", [("asset", address), ("amount", uint256)], "Supply",
  [("amount", "amount"), ("amount token", "asset"), ("at max", cometSupplyAll), ("collateral unless base", "asset")]⟩

/-- `withdraw` (:930-932): withdraws from the caller to the caller. -/
def cometWithdraw : Spec := ⟨"withdraw", [("asset", address), ("amount", uint256)], "Withdraw",
  [("amount", "amount"), ("amount token", "asset"), ("at max", cometWithdrawAll), ("collateral unless base", "asset")]⟩

/-- `withdrawTo` (:940-942): withdraws from the caller to `to`. -/
def cometWithdrawTo : Spec := ⟨"withdrawTo", [("to", address), ("asset", address), ("amount", uint256)], "Withdraw",
  [("pays: withdraws to", "to"), ("amount", "amount"), ("amount token", "asset"), ("at max", cometWithdrawAll),
   ("collateral unless base", "asset"), ("to", "to")]⟩

/-- `supplyTo` (:718-720): supplies from the caller to `dst`. -/
def cometSupplyTo : Spec := ⟨"supplyTo", [("dst", address), ("asset", address), ("amount", uint256)], "Supply",
  [("pays: supplies to", "dst"), ("amount", "amount"), ("amount token", "asset"), ("at max", cometSupplyAll),
   ("collateral unless base", "asset"), ("for", "dst"), ("for unshown when it is", "msg.sender")]⟩

/-- `withdrawFrom` (:951-953): withdraws from `src`, which must allow the caller, to `to`. -/
def cometWithdrawFrom : Spec := ⟨"withdrawFrom", [("src", address), ("to", address), ("asset", address), ("amount", uint256)],
  "Withdraw",
  [("pays: withdraws from", "src"), ("pays: withdraws to", "to"), ("amount", "amount"), ("amount token", "asset"),
   ("at max", cometWithdrawAll), ("collateral unless base", "asset"), ("of", "src"), ("of unshown when it is", "msg.sender"),
   ("to", "to")]⟩

/-! ### Lido (lidofinance/core 2bd53229) -/

/-- Lido `submit` (contracts/0.4.24/Lido.sol :508-510, `_submit` :1253-1258): stakes `msg.value` for stETH; `_referral` changes nothing
the caller gets. -/
def lidoSubmit : Spec := ⟨"submit", [("_referral", address)], "Stake", [("amount", "msg.value"), ("referral", "_referral")]⟩

/-- wstETH `wrap` (contracts/0.6.12/WstETH.sol :53-59): takes `_stETHAmount` of stETH from the caller. -/
def wstEthWrap : Spec := ⟨"wrap", [("_stETHAmount", uint256)], "Wrap",
  [("amount", "_stETHAmount"), ("amount token", specStEth), ("at max", "the amount")]⟩

/-- wstETH `unwrap` (:69-75): burns `_wstETHAmount` of the caller's wstETH. -/
def wstEthUnwrap : Spec := ⟨"unwrap", [("_wstETHAmount", uint256)], "Unwrap",
  [("amount", "_wstETHAmount"), ("amount token", specWstEth), ("at max", "the amount")]⟩

/-- Queue `requestWithdrawals` (contracts/0.8.9/WithdrawalQueue.sol :125-136): one request per amount, each taking that amount of stETH
from the caller (:373-374), all owned by the owner. -/
def queueRequest : Spec := ⟨"requestWithdrawals", [("_amounts", .array uint256), ("_owner", address)], "Request a withdrawal of",
  [("owner warned unless it is", "signer"), ("owner", queueOwner), ("amount", "_amounts[]"), ("amount token", specStEth),
   ("at max", "the amount")]⟩

/-- Queue `claimWithdrawals` (:266-275): claims each request with its hint and sends the ETH to the caller. -/
def queueClaim : Spec := ⟨"claimWithdrawals", [("_requestIds", .array uint256), ("_hints", .array uint256)], "Claim",
  [("hint exempt", "_hints[]"), ("pays: sends the claimed ETH to", "msg.sender"), ("request id", "_requestIds[]")]⟩

/-! ### The wrapped native coins -/

/-- `deposit`: wraps `msg.value` for the caller (WETH9.sol :34-37, WETH98.sol :93-96, aeWETH.sol :50-52). -/
def wethDeposit : Spec := ⟨"deposit", [], "Wrap", [("amount", "msg.value")]⟩

/-- `withdraw`: burns the amount of the contract's own token from the caller and sends it as the native coin (WETH9.sol :38-43
`wad`, WETH98.sol :100-105 `wad`, aeWETH.sol :54-56 `amount`). -/
def wethWithdraw (param : String) : Spec := ⟨"withdraw", [(param, uint256)], "Unwrap",
  [("amount", param), ("amount token", "this contract"), ("at max", "the amount")]⟩

/-! ### The calls Lensly reads: the candidate entries, by network and contract, then by selector -/

def aavePoolCalls : List (String × Spec) :=
  [("0x617ba037", aaveSupply), ("0x69328dec", aaveWithdraw), ("0xa415bcad", aaveBorrow), ("0x573ade81", aaveRepay),
   ("0x5a3b74b9", aaveCollateral), ("0x28530a47", aaveEMode)]

def aavePermitCalls : List (String × Spec) :=
  [("0x02c205f0", aaveSupplyWithPermit), ("0xee3e210b", aaveRepayWithPermit), ("0x2dad97d4", aaveRepayWithATokens)]

def gatewayCalls : List (String × Spec) :=
  [("0x474cf53d", gatewayDeposit), ("0x80500d20", gatewayWithdraw), ("0xbcc3c255", gatewayRepay), ("0xe74f7b85", gatewayBorrow)]

def cometCalls : List (String × Spec) := [("0xf2b9fdb8", cometSupply), ("0xf3fef3a3", cometWithdraw)]

def wethCalls (param : String) : List (String × Spec) := [("0xd0e30db0", wethDeposit), ("0x2e1a7d4d", wethWithdraw param)]

/-- Every contract a candidate entry names, by network and address, and the calls the entries approve on it. -/
def specCalls : List ((Nat × String) × List (String × Spec)) :=
  [((1, "0x87870bca3f3fd6335c3f4ce8392d69350b4fa4e2"), aavePoolCalls ++ aavePermitCalls),
   ((10, "0x794a61358d6845594f94dc1db02a252b5b4814ad"), aavePoolCalls),
   ((56, "0x6807dc923806fe8fd134338eabca509979a7e0cb"), aavePoolCalls),
   ((137, "0x794a61358d6845594f94dc1db02a252b5b4814ad"), aavePoolCalls),
   ((8453, "0xa238dd80c259a72e81d7e4664a9801593f98d1c5"), aavePoolCalls),
   ((42161, "0x794a61358d6845594f94dc1db02a252b5b4814ad"), aavePoolCalls),
   ((43114, "0x794a61358d6845594f94dc1db02a252b5b4814ad"), aavePoolCalls),
   ((1, "0xd01607c3c5ecaba394d8be377a08590149325722"), gatewayCalls),
   ((1, "0xc3d688b66703497daa19211eedff47f25384cdc3"),
     cometCalls ++ [("0xc3b35a7e", cometWithdrawTo), ("0x4232cd63", cometSupplyTo), ("0x26441318", cometWithdrawFrom)]),
   ((1, "0xa17581a9e3356d9a858b789d68b4d866e593ae94"), cometCalls ++ [("0xc3b35a7e", cometWithdrawTo)]),
   ((10, "0x2e44e174f7d53f0212823acc11c01a11d58c5bcb"), cometCalls),
   ((137, "0xf25212e676d1f7f89cd72ffee66158f541246445"), cometCalls),
   ((8453, "0xb125e6687d4313864e53df431d5425969c15eb2f"), cometCalls),
   ((42161, "0x9c4ec768c28520b50860ea7a15bd7213a9ff58bf"), cometCalls),
   ((1, "0xc02aaa39b223fe8d0a0e5c4f27ead9083c756cc2"), wethCalls "wad"),
   ((10, "0x4200000000000000000000000000000000000006"), wethCalls "wad"),
   ((56, "0xbb4cdb9cbd36b01bd1cbaebf2de08d9173bc095c"), wethCalls "wad"),
   ((8453, "0x4200000000000000000000000000000000000006"), wethCalls "wad"),
   ((42161, "0x82af49447d8a07e3bd95bd0d56f35241523fbab1"), wethCalls "amount"),
   ((43114, "0xb31f66aa3c1e785363f0875a1b74e27b85fd66c7"), wethCalls "wad"),
   ((1, specStEth), [("0xa1903eab", lidoSubmit)]),
   ((1, specWstEth), [("0xea598cb0", wstEthWrap), ("0xde0e9a3e", wstEthUnwrap)]),
   ((1, "0x889edc2edab5f40e902b864ad4d7ade8e412f9b1"), [("0xd6681042", queueRequest), ("0xe3afe0a3", queueClaim)])]

/-- The contract's call at network and address `k` with `selector`, when a candidate entry approves it. -/
def spec (k : Nat × String) (selector : String) : Option Spec := (specCalls.lookup k).bind (·.lookup selector)

/-! ## The describer: ProtocolSteps.kt -/

def aavePoolMainnet : String := "0x87870bca3f3fd6335c3f4ce8392d69350b4fa4e2"
def aaveWethGateway : String := "0xd01607c3c5ecaba394d8be377a08590149325722"
def lidoContract : String := "0xae7ab96520de3a18e5e111b5eaab095312d7fe84"
def lidoWsteth : String := "0x7f39c581f595b53c5cb19bd0b3f8da6c935e2ca0"
def lidoQueue : String := "0x889edc2edab5f40e902b864ad4d7ade8e412f9b1"
/-- `NO_ADDRESS`: the zero address, which the Lido describer reads as no referral and as the caller's own withdrawal. -/
def noAddress : String := "0x0000000000000000000000000000000000000000"

/-- `VARIABLE_RATE`: the one rate mode `RATE` names; `refusedRate` shows a call at any other mode as refused. -/
def variableRate : Nat := 2

/-- The market where `compoundAccounts(market)` is read: `COMPOUND_ACCOUNTS_MARKET`. -/
def compoundAccountsMarket : Nat × String := (1, "0xc3d688b66703497daa19211eedff47f25384cdc3")

/-- `PERMIT_DEADLINE` and `PERMIT_SIGNATURE`: the index of a permit's deadline, and the range of its v, r and s. -/
def permitDeadline : Nat := 4
def permitSignature : Nat × Nat := (5, 7)

def aavePools : List (Nat × String) :=
  [(1, "0x87870bca3f3fd6335c3f4ce8392d69350b4fa4e2"), (10, "0x794a61358d6845594f94dc1db02a252b5b4814ad"),
   (56, "0x6807dc923806fe8fd134338eabca509979a7e0cb"), (137, "0x794a61358d6845594f94dc1db02a252b5b4814ad"),
   (8453, "0xa238dd80c259a72e81d7e4664a9801593f98d1c5"), (42161, "0x794a61358d6845594f94dc1db02a252b5b4814ad"),
   (43114, "0x794a61358d6845594f94dc1db02a252b5b4814ad")]

/-- `COMPOUND_MARKETS`: each market by network and address, with its symbol and base token. -/
def compoundMarkets : List ((Nat × String) × String × String) :=
  [((1, "0xc3d688b66703497daa19211eedff47f25384cdc3"), "cUSDCv3", "0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48"),
   ((1, "0xa17581a9e3356d9a858b789d68b4d866e593ae94"), "cWETHv3", "0xc02aaa39b223fe8d0a0e5c4f27ead9083c756cc2"),
   ((10, "0x2e44e174f7d53f0212823acc11c01a11d58c5bcb"), "cUSDCv3", "0x0b2c639c533813f4aa9d7837caf62653d097ff85"),
   ((137, "0xf25212e676d1f7f89cd72ffee66158f541246445"), "cUSDCv3", "0x2791bca1f2de4661ed88a30c99a7a9449aa84174"),
   ((8453, "0xb125e6687d4313864e53df431d5425969c15eb2f"), "cUSDCv3", "0x833589fcd6edb6e08f4c7c32d4f71b54bda02913"),
   ((42161, "0x9c4ec768c28520b50860ea7a15bd7213a9ff58bf"), "cUSDCv3", "0xaf88d065e77c8cc2239327c5edb3a432268e5831")]

def wrappedNative : List (Nat × String) :=
  [(1, "0xc02aaa39b223fe8d0a0e5c4f27ead9083c756cc2"), (10, "0x4200000000000000000000000000000000000006"),
   (56, "0xbb4cdb9cbd36b01bd1cbaebf2de08d9173bc095c"), (8453, "0x4200000000000000000000000000000000000006"),
   (42161, "0x82af49447d8a07e3bd95bd0d56f35241523fbab1"), (43114, "0xb31f66aa3c1e785363f0875a1b74e27b85fd66c7")]

def permitExemptions : List (String × Src) :=
  [("permit deadline exempt", .konstIdx "PERMIT_DEADLINE" permitDeadline),
   ("permit signature exempt", .range "PERMIT_SIGNATURE" permitSignature.1 permitSignature.2)]

def supplyUses : List (String × Src) :=
  [("pays: supplies to", .arg 2), ("amount", .arg 1), ("amount token", .arg 0), ("at max", .means "the amount"),
   ("on behalf of", .arg 2), ("referral", .arg 3)]

/-- What `amountOrAll` and `refusedRepayAll` make of 2^256 - 1 in an Aave `repay` or `repayWithPermit`: all of the debt when it is the
message sender's own, and a refusal for any other account. -/
def allOrRefusedOnBehalf : String := "the whole debt when onBehalfOf is msg.sender, and a revert for any other onBehalfOf"

def repayUses : List (String × Src) :=
  [("pays: repays the debt of", .arg 3), ("amount", .arg 1), ("amount token", .arg 0), ("at max", .means allOrRefusedOnBehalf),
   ("rate", .arg 2), ("on behalf of", .arg 3)]

/-- `AAVE`: the pool's calls. -/
def aave : List (String × Known) :=
  [("0x617ba037", ⟨"supply(address,uint256,address,uint16)", "Supply", [], supplyUses⟩),
   ("0x69328dec", ⟨"withdraw(address,uint256,address)", "Withdraw", [],
     [("pays: withdraws to", .arg 2), ("amount", .arg 1), ("amount token", .arg 0), ("at max", .means "all"), ("to", .arg 2)]⟩),
   ("0xa415bcad", ⟨"borrow(address,uint256,uint256,uint16,address)", "Borrow", [],
     [("pays: sends the borrowed funds to", .caller), ("amount", .arg 1), ("amount token", .arg 0), ("at max", .means "the amount"),
      ("rate", .arg 2), ("on behalf of", .arg 4), ("referral", .arg 3)]⟩),
   ("0x573ade81", ⟨"repay(address,uint256,uint256,address)", "Repay", [], repayUses⟩),
   ("0x5a3b74b9", ⟨"setUserUseReserveAsCollateral(address,bool)", "as collateral", [],
     [("use as collateral", .arg 1), ("token", .arg 0)]⟩),
   ("0x28530a47", ⟨"setUserEMode(uint8)", "Set efficiency mode", [("category", .arg 0)], [("category", .bound "category")]⟩)]

/-- `AAVE_PERMIT`: the pool's permit variants, and its repayment with aTokens. -/
def aavePermit : List (String × Known) :=
  [("0x02c205f0", ⟨"supplyWithPermit(address,uint256,address,uint16,uint256,uint8,bytes32,bytes32)", "Supply", [],
     permitExemptions ++ supplyUses⟩),
   ("0xee3e210b", ⟨"repayWithPermit(address,uint256,uint256,address,uint256,uint8,bytes32,bytes32)", "Repay", [],
     permitExemptions ++ repayUses⟩),
   ("0x2dad97d4", ⟨"repayWithATokens(address,uint256,uint256)", "Repay", [],
     [("amount", .arg 1), ("amount token", .arg 0), ("at max", .means "up to all"), ("rate", .arg 2), ("paid from supplied", .arg 0)]⟩)]

/-- `AAVE_GATEWAY`: the WETH gateway's calls. -/
def aaveGateway : List (String × Known) :=
  [("0x474cf53d", ⟨"depositETH(address,address,uint16)", "Supply", [],
     [("gateway exempt", .idx 0), ("pays: supplies to", .arg 1), ("amount", .sent), ("on behalf of", .arg 1), ("referral", .arg 2)]⟩),
   ("0x80500d20", ⟨"withdrawETH(address,uint256,address)", "Withdraw", [],
     [("gateway exempt", .idx 0), ("pays: withdraws to", .arg 2), ("amount", .arg 1), ("amount token", .native), ("at max", .means "all"),
      ("to", .arg 2)]⟩),
   ("0xbcc3c255", ⟨"repayETH(address,uint256,address)", "Repay", [("amount", .arg 1)],
     [("gateway exempt", .idx 0), ("pays: repays the debt of", .arg 2), ("amount", .bound "amount"), ("amount token", .native),
      ("at max", .means "all"), ("on behalf of", .arg 2), ("sending", .sent)]⟩),
   ("0xe74f7b85", ⟨"borrowETH(address,uint256,uint16)", "Borrow", [],
     [("gateway exempt", .idx 0), ("pays: sends the borrowed ETH to", .caller), ("amount", .arg 1), ("amount token", .native),
      ("at max", .means "the amount"), ("referral", .arg 2)]⟩)]

/-- What `amountOrRepayAll` and `refusedMaximum` make of 2^256 - 1 in a Compound supply, and `amountOrAll` and `refusedMaximum` in a
Compound withdrawal: the base token's debt or balance, and a refusal for any other token. -/
def repaysAllOrRefused : String := "the borrow balance of the account it supplies to for the base token, and a revert for collateral"
def allOrRefused : String := "the whole balance for the base token, and a revert for collateral"

/-- `compound(market)`: every market's supply and withdrawal. -/
def compound : List (String × Known) :=
  [("0xf2b9fdb8", ⟨"supply(address,uint256)", "Supply", [("asset", .arg 0)],
     [("amount", .arg 1), ("amount token", .bound "asset"), ("at max", .means repaysAllOrRefused),
      ("collateral unless base", .bound "asset")]⟩),
   ("0xf3fef3a3", ⟨"withdraw(address,uint256)", "Withdraw", [("asset", .arg 0)],
     [("amount", .arg 1), ("amount token", .bound "asset"), ("at max", .means allOrRefused), ("collateral unless base", .bound "asset")]⟩)]

/-- `compoundWithdrawTo(market)`: the withdrawal to another account, on Ethereum. -/
def compoundWithdrawTo : List (String × Known) :=
  [("0xc3b35a7e", ⟨"withdrawTo(address,address,uint256)", "Withdraw", [("to", .arg 0), ("asset", .arg 1)],
     [("pays: withdraws to", .bound "to"), ("amount", .arg 2), ("amount token", .bound "asset"), ("at max", .means allOrRefused),
      ("collateral unless base", .bound "asset"), ("to", .bound "to")]⟩)]

/-- `compoundAccounts(market)`: the supply to and the withdrawal from another account, on Ethereum. -/
def compoundAccounts : List (String × Known) :=
  [("0x4232cd63", ⟨"supplyTo(address,address,uint256)", "Supply", [("dst", .arg 0), ("asset", .arg 1)],
     [("pays: supplies to", .bound "dst"), ("amount", .arg 2), ("amount token", .bound "asset"), ("at max", .means repaysAllOrRefused),
      ("collateral unless base", .bound "asset"), ("for", .bound "dst"), ("for unshown when it is", .caller)]⟩),
   ("0x26441318", ⟨"withdrawFrom(address,address,address,uint256)", "Withdraw", [("src", .arg 0), ("to", .arg 1), ("asset", .arg 2)],
     [("pays: withdraws from", .bound "src"), ("pays: withdraws to", .bound "to"), ("amount", .arg 3), ("amount token", .bound "asset"),
      ("at max", .means allOrRefused), ("collateral unless base", .bound "asset"), ("of", .bound "src"), ("of unshown when it is", .caller),
      ("to", .bound "to")]⟩)]

/-- `LIDO`: staking. -/
def lido : List (String × Known) :=
  [("0xa1903eab", ⟨"submit(address)", "Stake", [("referral", .arg 0)], [("amount", .sent), ("referral", .bound "referral")]⟩)]

/-- `WSTETH`: the wrap of stETH and the unwrap of wstETH. -/
def wsteth : List (String × Known) :=
  [("0xea598cb0", ⟨"wrap(uint256)", "Wrap", [],
     [("amount", .arg 0), ("amount token", .konst "LIDO_CONTRACT" lidoContract), ("at max", .means "the amount")]⟩),
   ("0xde0e9a3e", ⟨"unwrap(uint256)", "Unwrap", [],
     [("amount", .arg 0), ("amount token", .konst "LIDO_WSTETH" lidoWsteth), ("at max", .means "the amount")]⟩)]

/-- `LIDO_WITHDRAWALS`: the queue's request and claim. -/
def lidoWithdrawals : List (String × Known) :=
  [("0xd6681042", ⟨"requestWithdrawals(uint256[],address)", "Request a withdrawal of", [("owner", .arg 1), ("amounts", .items 0)],
     [("owner warned unless it is", .signer), ("owner", .orZero "owner" .caller), ("amount", .item "amounts" "amount"),
      ("amount token", .konst "LIDO_CONTRACT" lidoContract), ("at max", .means "the amount")]⟩),
   ("0xe3afe0a3", ⟨"claimWithdrawals(uint256[],uint256[])", "Claim", [("ids", .items 0)],
     [("hint exempt", .items 1), ("pays: sends the claimed ETH to", .caller), ("request id", .item "ids" "id")]⟩)]

/-- `WRAPPED`: the wrap and unwrap of the native coin. -/
def wrapped : List (String × Known) :=
  [("0xd0e30db0", ⟨"deposit()", "Wrap", [], [("amount", .sent)]⟩),
   ("0x2e1a7d4d", ⟨"withdraw(uint256)", "Unwrap", [],
     [("amount", .arg 0), ("amount token", .wrapped), ("at max", .means "the amount")]⟩)]

/-- Kotlin's `a + b` on maps: the entries of both, `b`'s where both have a key (a lookup reads `b` first). -/
def plus (a b : List (String × Known)) : List (String × Known) := b ++ a

/-- A map of `Known` calls: the Kotlin that names it, the head of its declaration, and its calls. -/
structure Table where
  name : String
  head : String
  calls : List (String × Known)

def tAave : Table := ⟨"AAVE", "    private val AAVE: Map<String, Known> = mapOf(", aave⟩
def tAavePermit : Table := ⟨"AAVE_PERMIT", "    private val AAVE_PERMIT: Map<String, Known> = mapOf(", aavePermit⟩
def tAaveGateway : Table := ⟨"AAVE_GATEWAY", "    private val AAVE_GATEWAY: Map<String, Known> = mapOf(", aaveGateway⟩
def tCompound : Table := ⟨"compound(market)", "    private fun compound(market: CompoundMarket): Map<String, Known> = mapOf(", compound⟩
def tCompoundWithdrawTo : Table :=
  ⟨"compoundWithdrawTo(market)", "    private fun compoundWithdrawTo(market: CompoundMarket): Map<String, Known> = mapOf(",
   compoundWithdrawTo⟩
def tCompoundAccounts : Table :=
  ⟨"compoundAccounts(market)", "    private fun compoundAccounts(market: CompoundMarket): Map<String, Known> = mapOf(", compoundAccounts⟩
def tLido : Table := ⟨"LIDO", "    private val LIDO: Map<String, Known> = mapOf(", lido⟩
def tWsteth : Table := ⟨"WSTETH", "    private val WSTETH: Map<String, Known> = mapOf(", wsteth⟩
def tLidoWithdrawals : Table := ⟨"LIDO_WITHDRAWALS", "    private val LIDO_WITHDRAWALS: Map<String, Known> = mapOf(", lidoWithdrawals⟩
def tWrapped : Table := ⟨"WRAPPED", "    private val WRAPPED: Map<String, Known> = mapOf(", wrapped⟩

def tables : List Table :=
  [tAave, tAavePermit, tAaveGateway, tCompound, tCompoundWithdrawTo, tCompoundAccounts, tLido, tWsteth, tLidoWithdrawals, tWrapped]

/-- Kotlin's `a + b + …` of maps, and its Kotlin. -/
def joinTables : List Table → List (String × Known)
  | [] => []
  | t :: ts => ts.foldl (fun acc u => plus acc u.calls) t.calls

/-- One statement of `BY_CONTRACT`'s `buildMap`. -/
inductive Put where
  /-- `<list>.forEach { put(it, <table>) }` over the keys `keys`. -/
  | each (list : String) (keys : List (Nat × String)) (t : Table)
  /-- `put(<chain>L to <const>, <tables joined by +>)`, the constant holding `addr`. -/
  | one (chain : Nat) (const addr : String) (ts : List Table)
  /-- The Compound markets: each `all`, plus `mainnet` on chain 1, plus `extra` on the market `only`, named by the constant `onlyName`. -/
  | markets (list : String) (keys : List (Nat × String)) (all : Table) (mainnet : List Table) (onlyName : String) (only : Nat × String)
      (extra : Table)

def Put.entries : Put → List ((Nat × String) × List (String × Known))
  | .each _ ks t => ks.map fun k => (k, t.calls)
  | .one c _ a ts => [((c, a), joinTables ts)]
  | .markets _ ks all main _ only extra =>
    ks.map fun k => (k, plus (plus all.calls (if k.1 == 1 then joinTables main else [])) (if k == only then extra.calls else []))

/-- `BY_CONTRACT`, statement by statement. -/
def byContract : List Put :=
  [.each "AAVE_POOLS" aavePools tAave,
   .one 1 "AAVE_POOL_MAINNET" aavePoolMainnet [tAave, tAavePermit],
   .one 1 "AAVE_WETH_GATEWAY" aaveWethGateway [tAaveGateway],
   .markets "COMPOUND_MARKETS" (compoundMarkets.map (·.1)) tCompound [tCompoundWithdrawTo] "COMPOUND_ACCOUNTS_MARKET" compoundAccountsMarket
     tCompoundAccounts,
   .each "WRAPPED_NATIVE" wrappedNative tWrapped,
   .one 1 "LIDO_CONTRACT" lidoContract [tLido],
   .one 1 "LIDO_WSTETH" lidoWsteth [tWsteth],
   .one 1 "LIDO_QUEUE" lidoQueue [tLidoWithdrawals]]

/-- `BY_CONTRACT` as `buildMap` puts it, statement by statement: a later put of a key replaces an earlier one. -/
def puts : List ((Nat × String) × List (String × Known)) := byContract.flatMap Put.entries

/-- The describer's `Known` call at network and address `k` with `selector`: the last put for `k`, then its entry for `selector`. -/
def model (k : Nat × String) (selector : String) : Option Known := (puts.reverse.lookup k).bind (·.lookup selector)

/-- A condition of `refusedRepayAll`, which the Kotlin joins with `&&`. -/
inductive RepayCond where
  /-- The amount is 2^256 - 1 (`ContractCall.MAX_UINT256`). -/
  | atMax
  /-- The account repaid for is not the one `s` names. -/
  | notFor (s : Src)

/-- `ContractCall.MAX_UINT256`. -/
def maxUint256 : Nat := 2 ^ 256 - 1

/-- The account a source names in a call whose message sender is `sender` and whose signer is `signer`. -/
def Src.account (sender signer : String) : Src → String
  | .caller => sender
  | .signer => signer
  | _ => "?"

def RepayCond.holds (amount : Nat) (onBehalfOf sender signer : String) : RepayCond → Bool
  | .atMax => amount == maxUint256
  | .notFor s => onBehalfOf != s.account sender signer

/-- `refusedRepayAll`'s conditions, in the order the Kotlin writes them. -/
def repayAllConds : List RepayCond := [.atMax, .notFor .caller]

/-- Whether `refusedRepayAll` refuses a repayment of `amount` on behalf of `onBehalfOf`. -/
def repayAllRefused (amount : Nat) (onBehalfOf sender signer : String) : Bool :=
  repayAllConds.all (·.holds amount onBehalfOf sender signer)

/-! ## The theorems -/

/-- Every (network and address, selector) either side reads. -/
def specPairs : List ((Nat × String) × String) := specCalls.flatMap fun (k, cs) => cs.map fun (s, _) => (k, s)
def modelPairs : List ((Nat × String) × String) := puts.flatMap fun (k, ms) => ms.map fun (s, _) => (k, s)

theorem mem_of_lookup {α β : Type} [BEq α] [LawfulBEq α] :
    ∀ {l : List (α × β)} {a : α} {b : β}, l.lookup a = some b → (a, b) ∈ l
  | [], _, _, h => by simp at h
  | (k, v) :: l, a, b, h => by
    rw [List.lookup_cons] at h
    split at h
    · rename_i hk
      have := eq_of_beq hk
      subst this
      cases h
      exact List.mem_cons_self
    · exact List.mem_cons_of_mem _ (mem_of_lookup h)

/-- A call outside the pairs `model` lists is read by no `Known` entry. -/
theorem model_off_table (k : Nat × String) (s : String) (h : (k, s) ∉ modelPairs) : model k s = none := by
  cases hm : model k s with
  | none => rfl
  | some m =>
    exfalso
    apply h
    simp only [model, Option.bind_eq_some_iff] at hm
    obtain ⟨ms, hms, hs⟩ := hm
    have h1 := List.mem_reverse.mp (mem_of_lookup hms)
    have h2 := mem_of_lookup hs
    exact List.mem_flatMap.mpr ⟨(k, ms), h1, List.mem_map.mpr ⟨(s, m), h2, rfl⟩⟩

/-- A call outside the pairs `spec` lists is approved by no candidate entry. -/
theorem spec_off_table (k : Nat × String) (s : String) (h : (k, s) ∉ specPairs) : spec k s = none := by
  cases hm : spec k s with
  | none => rfl
  | some c =>
    exfalso
    apply h
    simp only [spec, Option.bind_eq_some_iff] at hm
    obtain ⟨cs, hcs, hs⟩ := hm
    exact List.mem_flatMap.mpr ⟨(k, cs), mem_of_lookup hcs, List.mem_map.mpr ⟨(s, c), mem_of_lookup hs, rfl⟩⟩

set_option maxRecDepth 8192 in
theorem every_listed_call_chooses_the_contracts_effect :
    ∀ p ∈ specPairs ++ modelPairs, agree (model p.1 p.2) (spec p.1 p.2) = true := by
  decide

/-- For any network, contract address and selector, the describer reads the call exactly when a candidate entry approves it, and then
with the contract's signature, line and value for each role. -/
theorem every_call_chooses_the_contracts_effect : ∀ k s, agree (model k s) (spec k s) = true := by
  intro k s
  by_cases h : (k, s) ∈ specPairs ++ modelPairs
  · exact every_listed_call_chooses_the_contracts_effect (k, s) h
  · rw [model_off_table k s (fun hm => h (List.mem_append_right _ hm)),
      spec_off_table k s (fun hs => h (List.mem_append_left _ hs))]
    rfl

/-- The Aave rate mode the describer names, the only one `RATE` holds and `refusedRate` lets through, is the one the pool runs. -/
theorem the_describer_reads_only_the_rate_mode_the_pool_runs : variableRate = poolRateMode := rfl

/-- An Aave `repay` or `repayWithPermit` is refused exactly where the pool reverts on it whatever else holds: for every amount, account
repaid for, message sender and signer, `refusedRepayAll` refuses it if and only if `validateRepay` reverts for every outcome of the
pool's other checks. Both selectors render `refusedRepayAll` on the amount and the account their `spec` names
(`every_call_chooses_the_contracts_effect`, `allOrRefusedOnBehalf`). -/
theorem a_repayment_of_the_maximum_is_refused_where_the_pool_always_reverts :
    ∀ amount onBehalfOf sender signer,
      repayAllRefused amount onBehalfOf sender signer = true ↔ ∀ other, specRepayReverts amount sender onBehalfOf other = true := by
  intro amount onBehalfOf sender signer
  have hm : maxUint256 = specUint256Max := rfl
  constructor
  · intro h other
    simp only [repayAllRefused, repayAllConds, List.all_cons, List.all_nil, RepayCond.holds, Src.account, Bool.and_true,
      Bool.and_eq_true, beq_iff_eq, bne_iff_ne, ne_eq] at h
    simp [specRepayReverts, h.1, hm, Ne.symm h.2]
  · intro h
    have := h false
    simp only [specRepayReverts, Bool.or_false, Bool.not_eq_true', Bool.or_eq_false_iff, bne_eq_false_iff_eq, beq_eq_false_iff_ne,
      ne_eq] at this
    simp [repayAllRefused, repayAllConds, RepayCond.holds, Src.account, this.1, hm, Ne.symm this.2]

/-! ## A Lido withdrawal request's steps: one step per amount, in order (#2564) -/

/-- `Step.Batch.each(values, describe)`, pinned in Step.kt: `Batch(values.mapIndexed(describe))`, whose item `i` is `describe` of index
`i` and item `i` of `values` (Kotlin's `mapIndexed`, trusted). -/
def each {V S : Type} (values : List V) (describe : Nat → V → S) : List S := values.mapIdx describe

/-- The steps of `requestWithdrawals` in `LIDO_WITHDRAWALS` (`0xd6681042`, rendered by `body` and pinned with the whole
map `LIDO_WITHDRAWALS`): `none` for no amounts (its line "Request no Lido withdrawals"), and otherwise
`Step.Batch.each(amounts) { index, amount -> line { … } }`, with `lineOf index amount` that line, which says the owner's warning only
when `index == 0`. `amounts` is `c.items(0)` (`bd`, from the model's `("amounts", .items 0)`), the queue's `_amounts` by
`every_call_chooses_the_contracts_effect`. -/
def lidoRequests {V S : Type} (lineOf : Nat → V → S) (amounts : List V) : Option (List S) :=
  if amounts.isEmpty then none else some (each amounts lineOf)

/-- A request of one amount or more is a batch, and a request of none is its line. -/
theorem lidoRequests_isSome {V S : Type} (lineOf : Nat → V → S) (amounts : List V) :
    (lidoRequests lineOf amounts).isSome = !amounts.isEmpty := by
  cases amounts <;> simp [lidoRequests]

/-- The batch has one step per amount the call requests. -/
theorem lidoRequests_length {V S : Type} (lineOf : Nat → V → S) {amounts : List V} {steps : List S}
    (h : lidoRequests lineOf amounts = some steps) : steps.length = amounts.length := by
  unfold lidoRequests at h
  split at h
  · cases h
  · cases h; simp [each]

/-- Step `i` of the batch is the line of amount `i`, at every index the call has an amount for. -/
theorem lidoRequests_by_index {V S : Type} (lineOf : Nat → V → S) {amounts : List V} {steps : List S}
    (h : lidoRequests lineOf amounts = some steps) {i : Nat} (hi : i < amounts.length) :
    steps[i]? = some (lineOf i amounts[i]) := by
  unfold lidoRequests at h
  split at h
  · cases h
  · cases h; simp [each, List.getElem?_eq_getElem hi]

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

def lines (ls : List String) : String := "\n".intercalate ls

/-- A source as the Kotlin lambda writes it. -/
def Src.kt : Src → String
  | .arg i => "c.arg(" ++ toString i ++ ")"
  | .items i => "c.items(" ++ toString i ++ ")"
  | .idx i => toString i
  | .konstIdx n _ | .range n _ _ | .konst n _ => n
  | .bound n | .item _ n | .orZero n _ => n
  | .sent => "c.sent"
  | .caller => "c.caller"
  | .signer => "c.from"
  | _ => "?"

/-- The Kotlin of role `role` of `k`, and the declaration of its `val` `n`. -/
def r (k : Known) (role : String) : String := match k.uses.lookup role with
  | some s => s.kt
  | none => "?"

/-- The Kotlin of the fallback of role `role` of `k`, read when its value is the zero address. -/
def fb (k : Known) (role : String) : String := match k.uses.lookup role with
  | some (.orZero _ s) => s.kt
  | _ => "?"

def bd (k : Known) (n : String) : String := "val " ++ n ++ " = " ++ match k.binds.lookup n with
  | some s => s.kt
  | none => "?"

/-- The amount of `k` with its token, as the line shows it: `amountOrAll` or `nativeOrAll` where 2^256 - 1 means all, and otherwise the
amount through the display its token names. -/
def amt (k : Known) : String :=
  let a := r k "amount"
  match k.uses.lookup "amount token", k.uses.lookup "at max" with
  | some .native, some (.means "all") => "nativeOrAll(c, " ++ a ++ ")"
  | some .native, some (.means "the amount") => "shown(" ++ a ++ ", Display.Native(c))"
  | some .wrapped, some (.means "the amount") => "shown(" ++ a ++ ", Display.Wrapped(c))"
  | some t, some (.means m) =>
    if m == "all" || m == "up to all" || m == allOrRefused || m == allOrRefusedOnBehalf then "amountOrAll(c, " ++ a ++ ", " ++ t.kt ++ ")"
    else if m == repaysAllOrRefused then "amountOrRepayAll(c, " ++ a ++ ", " ++ t.kt ++ ")"
    else if m == "the amount" then "shown(" ++ a ++ ", Display.Amount(c, " ++ t.kt ++ "))"
    else "?"
  | _, _ => "?"

/-- The refusal a Compound line starts with when 2^256 - 1 of collateral makes the market revert: `refusedMaximum(…) ?: `. -/
def refused (k : Known) : String :=
  match k.uses.lookup "at max" with
  | some (.means m) =>
    if m == allOrRefused || m == repaysAllOrRefused then
      "refusedMaximum(market, " ++ r k "amount token" ++ ", " ++ r k "amount" ++ ") ?: "
    else ""
  | _ => ""

/-- The refusal an Aave repayment starts with when 2^256 - 1 on behalf of another account makes the pool revert:
`refusedRepayAll(…) ?: `. -/
def refusedOnBehalf (k : Known) : String :=
  match k.uses.lookup "at max" with
  | some (.means m) =>
    if m == allOrRefusedOnBehalf then "refusedRepayAll(c, " ++ r k "amount" ++ ", " ++ r k "on behalf of" ++ ") ?: " else ""
  | _ => ""

/-- The `up to` before a maximum amount whose model says "up to all" (`repayWithATokens`, #2436): the Kotlin writes it only when the
amount is 2^256 - 1, so a stated amount keeps its wording. -/
def upTo (k : Known) : List String :=
  match k.uses.lookup "at max" with
  | some (.means "up to all") =>
    ["                if (" ++ r k "amount" ++ ".peekWord() == ContractCall.MAX_UINT256) text(\"up to \")"]
  | _ => []

/-- The repayment amount of `repayETH`, written out: all the ETH owed at 2^256 - 1, and otherwise up to the amount. -/
def repayEthAmount (k : Known) : List String :=
  let a := r k "amount"
  match k.uses.lookup "amount token", k.uses.lookup "at max" with
  | some .native, some (.means "all") =>
    ["                if (" ++ a ++ ".peekWord() == ContractCall.MAX_UINT256) {",
     "                    shown(" ++ a ++ ", ALL_ETH_OWED)",
     "                } else {",
     "                    text(\"up to \")",
     "                    shown(" ++ a ++ ", Display.Native(c))",
     "                }"]
  | _, _ => ["?"]

def permitLines (k : Known) : List String :=
  ["            c.exempt(" ++ r k "permit deadline exempt" ++ ", PERMIT_DEADLINE_EXEMPTION)",
   "            c.exempt(" ++ r k "permit signature exempt" ++ ", PERMIT_SIGNATURE_EXEMPTION)"]

def gatewayLine (k : Known) : String := "            c.exempt(" ++ r k "gateway exempt" ++ ", GATEWAY_EXEMPTION)"

def supplyLines (k : Known) (permit : Bool) : List String :=
  (if permit then permitLines k else []) ++
  ["            c.steps(SUPPLIES_TO to " ++ r k "pays: supplies to" ++ ".peekAddress()) {",
   "                text(\"" ++ k.kind ++ " \")",
   "                " ++ amt k,
   "                text(\" to $AAVE_V3 on behalf of \")",
   "                shown(" ++ r k "on behalf of" ++ ", Display.Who(c))",
   "                referral(c, " ++ r k "referral" ++ ")"] ++
  (if permit then ["                text(\", approved by a signed permit\")"] else []) ++
  ["            }"]

def repayLines (k : Known) (permit : Bool) : List String :=
  (if permit then permitLines k else []) ++
  ["            refusedRate(" ++ r k "rate" ++ ") ?: " ++ refusedOnBehalf k ++ "c.steps(REPAYS_DEBT_OF to " ++ r k "pays: repays the debt of" ++
     ".peekAddress()) {",
   "                text(\"" ++ k.kind ++ " \")",
   "                " ++ amt k,
   "                text(\" to $AAVE_V3 at \")",
   "                shown(" ++ r k "rate" ++ ", RATE)",
   "                text(\" on behalf of \")",
   "                shown(" ++ r k "on behalf of" ++ ", Display.Who(c))"] ++
  (if permit then ["                text(\", approved by a signed permit\")"] else []) ++
  ["            }"]

/-- The text of a Compound line after its amount: " as collateral" or " collateral" when the asset is not the base token. -/
def collateralText (k : Known) (words prep : String) : String :=
  "                text(\"${collateral(market, " ++ r k "collateral unless base" ++ ", \"" ++ words ++
  "\")} " ++ prep ++ " Compound V3 (${market.symbol})"

/-- The body of the lambda of the `Known` call with `selector`, rendered from its model `k`. -/
def body (selector : String) (k : Known) : List String :=
  match selector with
  | "0x617ba037" => supplyLines k false
  | "0x69328dec" =>
    ["            c.steps(WITHDRAWS_TO to " ++ r k "pays: withdraws to" ++ ".peekAddress()) {",
     "                text(\"" ++ k.kind ++ " \")",
     "                " ++ amt k,
     "                text(\" from $AAVE_V3 to \")",
     "                shown(" ++ r k "to" ++ ", Display.Who(c))",
     "            }"]
  | "0xa415bcad" =>
    ["            refusedRate(" ++ r k "rate" ++ ") ?: c.steps(\"sends the borrowed funds to\" to " ++ r k "pays: sends the borrowed funds to" ++
       ") {",
     "                text(\"" ++ k.kind ++ " \")",
     "                " ++ amt k,
     "                text(\" from $AAVE_V3 at \")",
     "                shown(" ++ r k "rate" ++ ", RATE)",
     "                text(\" on behalf of \")",
     "                shown(" ++ r k "on behalf of" ++ ", Display.Who(c))",
     "                referral(c, " ++ r k "referral" ++ ")",
     "            }"]
  | "0x573ade81" => repayLines k false
  | "0x5a3b74b9" =>
    ["            line {",
     "                shown(" ++ r k "use as collateral" ++ ", COLLATERAL)",
     "                text(\" \")",
     "                shown(" ++ r k "token" ++ ", Display.Symbol(c))",
     "                text(\" " ++ k.kind ++ " on $AAVE_V3\")",
     "            }"]
  | "0x28530a47" =>
    ["            " ++ bd k "category",
     "            line {",
     "                if (" ++ r k "category" ++ ".peekWord().signum() == 0) {",
     "                    shown(" ++ r k "category" ++ ", EMODE_OFF)",
     "                    text(\" efficiency mode on $AAVE_V3\")",
     "                } else {",
     "                    text(\"" ++ k.kind ++ " on $AAVE_V3 to category \")",
     "                    shown(" ++ r k "category" ++ ", Display.Raw)",
     "                }",
     "                warning(emodeWarning(c))",
     "            }"]
  | "0x02c205f0" => supplyLines k true
  | "0xee3e210b" => repayLines k true
  | "0x2dad97d4" =>
    ["            refusedRate(" ++ r k "rate" ++ ") ?: line {",
     "                text(\"" ++ k.kind ++ " \")"] ++
    upTo k ++
    ["                " ++ amt k,
     "                text(\" to $AAVE_V3 at \")",
     "                shown(" ++ r k "rate" ++ ", RATE)",
     "                text(\", paid from ${c.callerOwn} supplied \")",
     "                shown(" ++ r k "paid from supplied" ++ ", Display.Symbol(c))",
     "            }"]
  | "0x474cf53d" =>
    [gatewayLine k,
     "            c.steps(SUPPLIES_TO to " ++ r k "pays: supplies to" ++ ".peekAddress()) {",
     "                text(\"" ++ k.kind ++ " ${c.nativeAmount(" ++ r k "amount" ++ ")} to $AAVE_V3 as WETH on behalf of \")",
     "                shown(" ++ r k "on behalf of" ++ ", Display.Who(c))",
     "                referral(c, " ++ r k "referral" ++ ")",
     "            }"]
  | "0x80500d20" =>
    [gatewayLine k,
     "            c.steps(WITHDRAWS_TO to " ++ r k "pays: withdraws to" ++ ".peekAddress()) {",
     "                text(\"" ++ k.kind ++ " \")",
     "                " ++ amt k,
     "                text(\" from $AAVE_V3 to \")",
     "                shown(" ++ r k "to" ++ ", Display.Who(c))",
     "            }"]
  | "0xbcc3c255" =>
    [gatewayLine k,
     "            " ++ bd k "amount",
     "            c.steps(REPAYS_DEBT_OF to " ++ r k "pays: repays the debt of" ++ ".peekAddress()) {",
     "                text(\"" ++ k.kind ++ " \")"] ++
    repayEthAmount k ++
    ["                text(\" to $AAVE_V3 at a variable rate on behalf of \")",
     "                shown(" ++ r k "on behalf of" ++ ", Display.Who(c))",
     "                text(\", sending ${c.nativeAmount(" ++ r k "sending" ++ ")} (any excess is refunded)\")",
     "            }"]
  | "0xe74f7b85" =>
    [gatewayLine k,
     "            c.steps(\"sends the borrowed ETH to\" to " ++ r k "pays: sends the borrowed ETH to" ++ ") {",
     "                text(\"" ++ k.kind ++ " \")",
     "                " ++ amt k,
     "                text(\" from $AAVE_V3 at a variable rate, sent to ${c.callerName}\")",
     "                referral(c, " ++ r k "referral" ++ ")",
     "            }"]
  | "0xf2b9fdb8" =>
    ["            " ++ bd k "asset",
     "            " ++ refused k ++ "line {",
     "                text(\"" ++ k.kind ++ " \")",
     "                " ++ amt k,
     collateralText k " as collateral" "to" ++ "\")",
     "            }"]
  | "0xf3fef3a3" =>
    ["            " ++ bd k "asset",
     "            " ++ refused k ++ "line {",
     "                text(\"" ++ k.kind ++ " \")",
     "                " ++ amt k,
     collateralText k " collateral" "from" ++ "\")",
     "            }"]
  | "0xc3b35a7e" =>
    ["            " ++ bd k "to",
     "            " ++ bd k "asset",
     "            " ++ refused k ++ "c.steps(WITHDRAWS_TO to " ++ r k "pays: withdraws to" ++ ".peekAddress()) {",
     "                text(\"" ++ k.kind ++ " \")",
     "                " ++ amt k,
     collateralText k " collateral" "from" ++ " to \")",
     "                shown(" ++ r k "to" ++ ", Display.Who(c))",
     "            }"]
  | "0x4232cd63" =>
    ["            " ++ bd k "dst",
     "            " ++ bd k "asset",
     "            " ++ refused k ++ "c.steps(SUPPLIES_TO to " ++ r k "pays: supplies to" ++ ".peekAddress()) {",
     "                text(\"" ++ k.kind ++ " \")",
     "                " ++ amt k,
     collateralText k " as collateral" "to" ++ "\")",
     "                if (" ++ r k "for" ++ ".peekAddress() == " ++ r k "for unshown when it is" ++ ") {",
     "                    " ++ r k "for" ++ ".unshownAsDefault(Default.COMPOUND_ACCOUNT_CALLER, c)",
     "                } else {",
     "                    text(\" for \")",
     "                    shown(" ++ r k "for" ++ ", Display.Who(c))",
     "                }",
     "            }"]
  | "0x26441318" =>
    ["            " ++ bd k "src",
     "            " ++ bd k "to",
     "            " ++ bd k "asset",
     "            " ++ refused k ++ "c.steps(\"withdraws from\" to " ++ r k "pays: withdraws from" ++ ".peekAddress(), WITHDRAWS_TO to " ++
       r k "pays: withdraws to" ++ ".peekAddress()) {",
     "                text(\"" ++ k.kind ++ " \")",
     "                " ++ amt k,
     collateralText k " collateral" "from" ++ "\")",
     "                if (" ++ r k "of" ++ ".peekAddress() == " ++ r k "of unshown when it is" ++ ") {",
     "                    " ++ r k "of" ++ ".unshownAsDefault(Default.COMPOUND_ACCOUNT_CALLER, c)",
     "                } else {",
     "                    text(\" of \")",
     "                    shown(" ++ r k "of" ++ ", Display.Who(c))",
     "                }",
     "                text(\" to \")",
     "                shown(" ++ r k "to" ++ ", Display.Who(c))",
     "            }"]
  | "0xa1903eab" =>
    ["            " ++ bd k "referral",
     "            line {",
     "                text(\"" ++ k.kind ++ " ${c.nativeAmount(" ++ r k "amount" ++ ")} with Lido for stETH\")",
     "                if (" ++ r k "referral" ++ ".peekAddress() == NO_ADDRESS) {",
     "                    " ++ r k "referral" ++ ".unshownAsDefault(Default.LIDO_REFERRAL_NONE, c)",
     "                } else {",
     "                    text(\" (referral \")",
     "                    shown(" ++ r k "referral" ++ ", Display.FullAddress)",
     "                    text(\")\")",
     "                }",
     "            }"]
  | "0xea598cb0" =>
    ["            line {",
     "                text(\"" ++ k.kind ++ " \")",
     "                " ++ amt k,
     "                text(\" into wstETH\")",
     "            }"]
  | "0xde0e9a3e" =>
    ["            line {",
     "                text(\"" ++ k.kind ++ " \")",
     "                " ++ amt k,
     "                text(\" into stETH\")",
     "            }"]
  | "0xd6681042" =>
    ["            " ++ bd k "owner",
     "            " ++ bd k "amounts",
     "            // The queue makes its caller the owner of the requests when the owner is the zero address (WithdrawalQueue.sol :130).",
     "            val callerOwns = " ++ r k "owner" ++ ".peekAddress() == NO_ADDRESS",
     "            val ownerAddress = if (callerOwns) " ++ fb k "owner" ++ " else " ++ r k "owner" ++ ".peekAddress()",
     "            // One step per request. The owner of every request is the same account, so its warning is said once, by the first request.",
     "            val warnings = if (ownerAddress == " ++ r k "owner warned unless it is" ++ ") emptyList() else listOf(",
     "                \"The withdrawal belongs to ${shortAddress(ownerAddress)}, which claims the ETH, not you\",",
     "            )",
     "            if (amounts.isEmpty()) {",
     "                line {",
     "                    text(\"Request no Lido withdrawals\")",
     "                    " ++ r k "owner" ++ ".unshownAsDefault(Default.WITHDRAWAL_OWNER_NO_REQUEST, c)",
     "                }",
     "            } else {",
     "                if (callerOwns) " ++ r k "owner" ++ ".unshownAsDefault(Default.WITHDRAWAL_OWNER_CALLER, c)",
     "                Step.Batch.each(amounts) { index, " ++ r k "amount" ++ " ->",
     "                    line {",
     "                        text(\"" ++ k.kind ++ " \")",
     "                        " ++ amt k,
     "                        text(\" as ETH for \")",
     "                        if (callerOwns) text(c.who(ownerAddress)) else shown(" ++ r k "owner" ++ ", Display.Who(c))",
     "                        if (index == 0) warnings.forEach { warning(it) }",
     "                    }",
     "                }",
     "            }"]
  | "0xe3afe0a3" =>
    ["            " ++ r k "hint exempt" ++ ".forEach { it.exempt(Exemption(HINT_NAME, HINT_REASON)) }",
     "            " ++ bd k "ids",
     "            c.steps(\"sends the claimed ETH to\" to " ++ r k "pays: sends the claimed ETH to" ++ ") {",
     "                if (ids.isEmpty()) {",
     "                    text(\"" ++ k.kind ++ " no Lido withdrawals\")",
     "                } else {",
     "                    text(\"" ++ k.kind ++ " the ETH of Lido withdrawal ${if (ids.size == 1) \"request\" else \"requests\"} \")",
     "                    ids.forEachIndexed { index, " ++ r k "request id" ++ " ->",
     "                        if (index > 0) text(\", \")",
     "                        text(\"#\")",
     "                        shown(" ++ r k "request id" ++ ", Display.Raw)",
     "                    }",
     "                    text(\" to ${c.callerName}\")",
     "                }",
     "            }"]
  | "0xd0e30db0" => ["            line { text(\"" ++ k.kind ++ " ${c.nativeAmount(" ++ r k "amount" ++ ")} → ${c.wrappedSymbol}\") }"]
  | "0x2e1a7d4d" =>
    ["            line {",
     "                text(\"" ++ k.kind ++ " \")",
     "                " ++ amt k,
     "                text(\" → ${c.network.nativeSymbol}\")",
     "            }"]
  | _ => ["?"]

/-- One `Known` entry of a map, its lambda included. -/
def entryText (selector : String) (k : Known) : String :=
  lines (["        \"" ++ selector ++ "\" to Known(\"" ++ k.signature ++ "\") { c ->"] ++ body selector k ++ ["        },"])

def Table.text (t : Table) : String := lines ([t.head] ++ t.calls.map (fun (s, k) => entryText s k) ++ ["    )"])

def tablesKt (ts : List Table) : String := " + ".intercalate (ts.map (·.name))

def Put.kt : Put → List String
  | .each l _ t => ["        " ++ l ++ ".forEach { put(it, " ++ t.name ++ ") }"]
  | .one c n _ ts => ["        put(" ++ toString c ++ "L to " ++ n ++ ", " ++ tablesKt ts ++ ")"]
  | .markets l _ all main onlyName _ extra =>
    ["        " ++ l ++ ".forEach { (key, market) ->",
     "            val mainnet = if (key.first == 1L) " ++ tablesKt main ++ " else emptyMap()",
     "            put(key, " ++ all.name ++ " + mainnet + if (key == " ++ onlyName ++ ") " ++ extra.name ++ " else emptyMap())",
     "        }"]

def byContractText : String :=
  lines (["    private val BY_CONTRACT: Map<Pair<Long, String>, Map<String, Known>> = buildMap {"] ++
    byContract.flatMap Put.kt ++ ["    }"])

def pairList (name : String) (ks : List (Nat × String)) : String :=
  lines (["    private val " ++ name ++ ": List<Pair<Long, String>> = listOf("] ++
    ks.map (fun (c, a) => "        " ++ toString c ++ "L to \"" ++ a ++ "\",") ++ ["    )"])

def marketsText : String :=
  lines (["    private val COMPOUND_MARKETS: Map<Pair<Long, String>, CompoundMarket> = mapOf("] ++
    compoundMarkets.map (fun ((c, a), sym, base) =>
      "        (" ++ toString c ++ "L to \"" ++ a ++ "\") to CompoundMarket(\"" ++ sym ++ "\", \"" ++ base ++ "\"),") ++ ["    )"])

def konstText (name value : String) : String := "    private const val " ++ name ++ " = \"" ++ value ++ "\""

def internalKonstText (name value : String) : String := "    internal const val " ++ name ++ " = \"" ++ value ++ "\""

/-- A `Display.Choice` the Kotlin declares privately: each key, a Kotlin expression, mapped to its word. -/
def choiceText (name : String) (entries : List (String × String)) : String :=
  "    private val " ++ name ++ " = Display.Choice(mapOf(" ++
    ", ".intercalate (entries.map fun (key, word) => key ++ " to \"" ++ word ++ "\"") ++ "))"

/-- `ALL`: the word an amount of 2^256 - 1 reads as in a withdrawal, the `at max` of `aaveWithdraw` (its Spec, which `agree` checks). -/
def allWord : String := (aaveWithdraw.uses.lookup "at max").getD "?"

def describeText : String := lines [
  "    fun describe(call: StepCall, selector: String, signature: String): CallSteps? {",
  "        val known = BY_CONTRACT[call.chainId to call.contract]?.get(selector) ?: return null",
  "        if (known.signature != signature) return null",
  "        return CallSteps(known.describe(call))",
  "    }"]

def amountOrAllText : String := lines [
  "    private fun Step.Line.Builder.amountOrAll(c: StepCall, amount: StepValue, token: StepValue) {",
  "        if (amount.peekWord() == ContractCall.MAX_UINT256) {",
  "            shown(amount, ALL)",
  "            text(\" \")",
  "            shown(token, Display.Symbol(c))",
  "        } else {",
  "            shown(amount, Display.Amount(c, token))",
  "        }",
  "    }"]

def nativeOrAllText : String := lines [
  "    private fun Step.Line.Builder.nativeOrAll(c: StepCall, amount: StepValue) {",
  "        if (amount.peekWord() == ContractCall.MAX_UINT256) {",
  "            shown(amount, ALL)",
  "            text(\" ${c.network.nativeSymbol}\")",
  "        } else {",
  "            shown(amount, Display.Native(c))",
  "        }",
  "    }"]

def referralText : String := lines [
  "    private fun Step.Line.Builder.referral(call: StepCall, code: StepValue) {",
  "        if (code.peekWord().signum() == 0) {",
  "            code.unshownAsDefault(Default.AAVE_REFERRAL_ZERO, call)",
  "        } else {",
  "            text(\" (referral code \")",
  "            shown(code, Display.Raw)",
  "            text(\")\")",
  "        }",
  "    }"]

def refusedRateText : String := lines [
  "    private fun refusedRate(mode: StepValue): Step? = if (mode.peekWord() == VARIABLE_RATE) {",
  "        null",
  "    } else {",
  "        val asked = mode.peekWord()",
  "        Step.Unread(listOf(\"Aave V3 refuses this call: it asks for interest rate mode $asked, and the pool allows only the variable rate\"))",
  "    }"]

def RepayCond.kotlin : RepayCond → String
  | .atMax => "amount.peekWord() == ContractCall.MAX_UINT256"
  | .notFor s => "onBehalfOf.peekAddress() != " ++ s.kt

/-- `refusedRepayAll`, its conditions rendered from `repayAllConds`. -/
def refusedRepayAllText : String := lines [
  "    private fun refusedRepayAll(c: StepCall, amount: StepValue, onBehalfOf: StepValue): Step? =",
  "        if (" ++ " && ".intercalate (repayAllConds.map RepayCond.kotlin) ++ ") {",
  "            Step.Unread(listOf(repayAllRefusal(c)))",
  "        } else {",
  "            null",
  "        }"]

def repayAllRefusalText : String := lines [
  "    private fun repayAllRefusal(c: StepCall) =",
  "        \"Aave V3 refuses this call: it asks to repay the maximum of another account's debt, which the pool allows only for ${c.callerOwn} own debt\""]

def rateKonstText : String := lines [
  "    private val VARIABLE_RATE: BigInteger = BigInteger.valueOf(" ++ toString variableRate ++ ")",
  "    private val RATE = Display.Choice(mapOf(VARIABLE_RATE to \"a variable rate\"))"]

/-- The supply amount `repaysAllOrRefused` names: 2^256 - 1 reads as the whole debt (`WHOLE_DEBT`), and `refusedMaximum` has already
refused it for collateral. -/
def amountOrRepayAllText : String := lines [
  "    private fun Step.Line.Builder.amountOrRepayAll(c: StepCall, amount: StepValue, token: StepValue) {",
  "        if (amount.peekWord() == ContractCall.MAX_UINT256) {",
  "            text(\"enough \")",
  "            shown(token, Display.Symbol(c))",
  "            text(\" to repay \")",
  "            shown(amount, WHOLE_DEBT)",
  "        } else {",
  "            shown(amount, Display.Amount(c, token))",
  "        }",
  "    }"]

def wholeDebtText : String := "    internal val WHOLE_DEBT = Display.Choice(mapOf(ContractCall.MAX_UINT256 to \"the whole debt\"))"

/-- The refusal of 2^256 - 1 of any token but the market's base token, which every Compound line starts with. -/
def refusedMaximumText : String := lines [
  "    internal fun refusedMaximum(market: CompoundMarket, asset: StepValue, amount: StepValue): Step? =",
  "        if (amount.peekWord() == ContractCall.MAX_UINT256 && asset.peekAddress() != market.base) {",
  "            Step.Unread(listOf(COLLATERAL_MAXIMUM_REFUSED))",
  "        } else {",
  "            null",
  "        }"]

def collateralFunText : String := lines [
  "    private fun collateral(market: CompoundMarket, asset: StepValue, words: String): String =",
  "        if (asset.peekAddress() == market.base) \"\" else words"]

def kt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/ProtocolSteps.kt"
def candidates : String := "../tools/registry-data/approved-contracts/candidate-whitelist.json"
def stepKt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/Step.kt"

/-- `Step.Batch.each`, which `each` models (#2564). -/
def eachText : String :=
  "            fun each(values: List<StepValue>, describe: (Int, StepValue) -> Step): Batch = Batch(values.mapIndexed(describe))\n"

/-- Each Kotlin declaration rendered from the model, which `ProtocolSteps.kt` must hold exactly once outside comments, whole. -/
def transcribed : List String :=
  [konstText "AAVE_POOL_MAINNET" aavePoolMainnet, konstText "AAVE_WETH_GATEWAY" aaveWethGateway,
   "    private const val PERMIT_DEADLINE = " ++ toString permitDeadline,
   "    private val PERMIT_SIGNATURE = " ++ toString permitSignature.1 ++ ".." ++ toString permitSignature.2,
   pairList "AAVE_POOLS" aavePools, marketsText, pairList "WRAPPED_NATIVE" wrappedNative, rateKonstText,
   choiceText "ALL" [("ContractCall.MAX_UINT256", allWord)],
   choiceText "ALL_ETH_OWED" [("ContractCall.MAX_UINT256", "all ETH owed")],
   choiceText "COLLATERAL" [("BigInteger.ONE", "Use"), ("BigInteger.ZERO", "Stop using")],
   choiceText "EMODE_OFF" [("BigInteger.ZERO", "Turn off")],
   "    private val COMPOUND_ACCOUNTS_MARKET: Pair<Long, String> = " ++ toString compoundAccountsMarket.1 ++ "L to \"" ++
     compoundAccountsMarket.2 ++ "\"",
   konstText "LIDO_CONTRACT" lidoContract, konstText "LIDO_WSTETH" lidoWsteth, konstText "LIDO_QUEUE" lidoQueue,
   internalKonstText "NO_ADDRESS" noAddress] ++
  tables.map Table.text ++
  [byContractText, describeText, amountOrAllText, nativeOrAllText, referralText, refusedRateText, collateralFunText,
   amountOrRepayAllText, wholeDebtText, refusedMaximumText, refusedRepayAllText, repayAllRefusalText]

/-! ## Self-checks of the rendering -/

def PERTURBED : Src := .konst "PERTURBED" ""

def Known.withUse (k : Known) (role : String) (s : Src) : Known :=
  { k with uses := k.uses.map fun (r', s') => (r', if r' == role then s else s') }

def Known.withBind (k : Known) (n : String) (s : Src) : Known :=
  { k with binds := k.binds.map fun (n', s') => (n', if n' == n then s else s') }

/-- The model with every index moved up by 1000. -/
def Src.bump : Src → Src
  | .arg i => .arg (i + 1000)
  | .items i => .items (i + 1000)
  | .idx i => .idx (i + 1000)
  | s => s

def Known.bump (k : Known) : Known :=
  { k with binds := k.binds.map fun (n, s) => (n, s.bump), uses := k.uses.map fun (n, s) => (n, s.bump) }

/-- Every place in `text` where `pat` occurs, followed by what comes after it. -/
def after (text pat : String) : List String := (text.splitOn pat).drop 1

/-- The calls of every table, with the problems of their rendering: a role, a binding or the first words that the rendered Kotlin does
not show, an index written in the Kotlin rather than taken from the model, or a part rendered as "?". -/
def renderingProblems : List String := tables.flatMap fun t => t.calls.flatMap fun (s, k) =>
  let text := lines (body s k)
  let roles := k.uses.filterMap fun (role, _) =>
    if lines (body s (k.withUse role PERTURBED)) == text then some s!"{s}: role {role} is not rendered" else none
  let binds := k.binds.filterMap fun (n, _) =>
    if lines (body s (k.withBind n PERTURBED)) == text then some s!"{s}: binding {n} is not rendered" else none
  let kind := if lines (body s { k with kind := "PERTURBED" }) == text then [s!"{s}: the first words are not rendered"] else []
  let bumped := lines (body s k.bump)
  let literal := (["c.arg(", "c.items(", "c.exempt("].flatMap fun p => after bumped p).filterMap fun rest =>
    if rest.startsWith "100" || rest.startsWith "PERMIT_" then none else some s!"{s}: an index is written in the Kotlin: {rest.take 12}"
  -- Kotlin's elvis ` ?: ` is code; any other `?` is a part the model does not hold.
  let unknown := if ((text.replace " ?: " " ").splitOn "?").length > 1 then [s!"{s}: a part is not in the model"] else []
  roles ++ binds ++ kind ++ literal ++ unknown

/-- The candidate entries of `candidate-whitelist.json` whose contract `spec` names: each (network, contract, selector, signature), read
from its four lines `"chainId": …`, `"contract": "…"`, `"selector": "…"` and `"signature": "…"`. -/
def entriesOf (json : String) : List (((Nat × String) × String) × String) :=
  let ls := (json.splitOn "\n").map fun l => String.ofList (l.toList.dropWhile (· == ' '))
  let value (l p : String) : Option String := if l.startsWith p then some (String.ofList ((l.toList.drop p.length).takeWhile (· != '"'))) else none
  (List.range ls.length).filterMap fun i =>
    match ls[i]?, ls[i + 1]?, ls[i + 2]?, ls[i + 3]? with
    | some l0, some l1, some l2, some l3 =>
      match value l0 "\"chainId\": ", value l1 "\"contract\": \"", value l2 "\"selector\": \"",
          value l3 "\"signature\": \"" with
      | some c, some a, some s, some sig =>
        let k := ((String.ofList (c.toList.takeWhile Char.isDigit)).toNat!, a)
        if (specCalls.lookup k).isSome then some ((k, s), sig) else none
      | _, _, _, _ => none
    | _, _, _, _ => none

/- Fails unless the rendering shows every part of the model and takes every index from it, `spec` lists exactly the candidate entries
of its contracts with their signatures, and `ProtocolSteps.kt` holds each declaration rendered from the model exactly once outside
comments, whole (`pinCheck`). A change to the Kotlin must change the model here, and then the theorems must still go through. -/
#eval show IO Unit from do
  unless renderingProblems.isEmpty do
    throw <| IO.userError ("\n".intercalate renderingProblems)
  let listed := entriesOf (← IO.FS.readFile candidates)
  let specd := specPairs.map fun (k, s) => ((k, s), ((spec k s).map Spec.signature).getD "?")
  for e in listed do
    unless specd.contains e do
      throw <| IO.userError s!"{candidates} approves {e.2} as {e.1.2} on {e.1.1.2} (chain {e.1.1.1}), which lean/ProtocolSteps.lean does not list"
  for e in specd do
    unless listed.contains e do
      throw <| IO.userError s!"lean/ProtocolSteps.lean lists {e.2} as {e.1.2} on {e.1.1.2} (chain {e.1.1.1}), which {candidates} does not approve"
  unless listed.length == specd.length do
    throw <| IO.userError s!"{candidates} lists {listed.length} entries of these contracts, and lean/ProtocolSteps.lean {specd.length}"
  let source ← IO.FS.readFile kt
  for kotlin in transcribed do
    match pinCheck kt none kotlin source with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/ProtocolSteps.lean proves."
  match pinCheck stepKt none eachText (← IO.FS.readFile stepKt) with
  | .ok () => pure ()
  | .error e => throw <| IO.userError s!"{e}\nwhich lean/ProtocolSteps.lean proves."
