/-!
# FS-660 properties 2 and 3: the step the Compound V3 bulker describer chooses for each action

`BulkerSteps` (`chains/evm/signer/src/main/kotlin/app/lensly/core/registry/BulkerSteps.kt`) reads each action of an
`invoke(bytes32[],bytes[])` call on the approved Compound V3 bulker. For each action word it chooses the ABI layout it decodes the
action's data with, and the line it builds: which way the funds move, and which decoded value fills each part of the line. This
file proves that choice equal to the bulker's own, for every action:

- `every_action_chooses_the_bulkers_effect`: for every action name, the describer reads the action exactly when the bulker runs it
  and Lensly reads it (`spec`), with the ABI types the bulker decodes, the effect `spec` names, and each part of the line filled by
  the value the bulker uses for it, and with what an amount of 2^256 - 1 means: the borrow balance or the whole balance of the
  base token, and for collateral a revert of the whole call, which the describer shows as refused.
- `the_action_word_is_read_as_the_bulker_reads_it`: for every 32-byte action word and every action Lensly reads, the describer
  reads the word as that action's name exactly when the word is the bulker's constant for it.
- `every_action_lensly_cannot_read_has_its_check` and `every_unread_action_is_named_for_its_check`: every action Lensly cannot read, whatever
  its word and data, shows a line that names the action for its own check, in every bulker call that is not shown as a refusal (#2425).
- `no_approval_without_the_check_of_every_unread_action`: no approval of the review exists until the owner ticked the check of each of
  those actions, or, when the call is shown as a refusal or the island refuses its steps, the check that Lensly cannot read the call
  (#2460).
- `every_action_shows_its_own_word`: the verb each line shows is keyed by the word of the action it describes.
- `the_invoke_arguments_are_the_bulkers`: the signature, and the arguments the describer reads the action words and their data from.
- `bulkerBatch_length` and `bulkerBatch_pairs_by_index` (#2564): the batch `describe` builds has one step per action, in order, and step
  `i` is the step of action word `i` with data item `i`; `bulkerBatch_none_when_counts_differ`: unequal counts give no batch.
- `bulker_describe_is_the_first_unread_action_or_the_batch` (#2572): the step `describe` returns for a call of one action or more is,
  when some action's step is `Step.Unread` (an action Comet refuses), the first such step, with its own reason, every action before
  it being read; and otherwise the batch above. So one unread action makes the whole call that one unread step, and the readable
  actions' lines are not shown. `stepOfActions_is_firstUnreadOr`: the approval theorems read the same model of the same pinned line.
- `the_selector_is_the_bulkers`: the selector `invoke` is called with is the first four bytes of the Keccak-256 hash of its signature,
  checked by the kernel; the Kotlin constant `INVOKE_SELECTOR` is pinned to the same value, and so is the guard of `describe` that
  compares the call's selector with it (#2448).

`spec` is a model of the bulker, written from its source at the commit FS-660 pins: compound-finance/comet
f766f51583c23acc33b2a7824654ef2029a96804, `contracts/bulkers/BaseBulker.sol` (`invoke`, the action constants, `supplyTo`,
`supplyNativeTokenTo`, `withdrawTo`, `withdrawNativeTokenTo`) and `contracts/bulkers/MainnetBulker.sol` (`handleAction`, which runs
the stETH actions and leaves the four Lensly reads unchanged). It is TRUSTED as that model (FS-660 Trusted Base): each entry cites
the lines it models. Solidity's `uint` is `uint256`.

`model` is the describer, transcribed. The `#eval`s at the end of this file render the Kotlin of every transcribed piece from `model`
(the guard of `describe`, the action `when`, each layout, each verb, each line helper, the action-word reader, and the way a check goes
to the approval) and fail unless the Kotlin source contains each piece exactly once outside comments, inside the declaration it
transcribes (`pinCheck`, #2328), so a change on either side fails the check. Every index into the decoded values in the pinned Kotlin is
rendered from `model`; the text around it is copied.

Trusted base, not proved here: the Kotlin semantics of `when` on a `String?`, of `?.let` and of positional calls;
`StepValue.arguments`, which gives the decoded values of a layout in ABI order, and `peekHex`, which gives the 64 hex digits of a
`bytes32` word (FS-656); Kotlin's `mapIndexed`, which `Step.Batch.each` calls (pinned) and which passes each item with its index, in
order; `firstOrNull`; `String(bytes, US_ASCII)`, which reads bytes
0x20 to 0x7e as the characters with those codes. What Comet does with an amount of 2^256 - 1 is modelled from
compound-finance/comet f766f515 `contracts/CometWithExtendedAssetList.sol` (`supplyInternal` :737-749, `withdrawInternal` :959-971);
`ProtocolSteps.refusedMaximum` and `WHOLE_DEBT`, which the lines call, are pinned by `lean/ProtocolSteps.lean`. For the approval:
that the describers `CallSteps.describe` tries before this one return null for a call to the bulker; `buildList`, `+=` on a list,
`filterIsInstance`, `flatMap`, `isNotEmpty`, `distinct` and `containsAll`; and that the review's `warnings`, which are only added to, are
the ones its approval reads.

Check, from `islands/`: `lean lean/BulkerSteps.lean`. Core Lean 4 only (`scripts/ci/run-step.sh` pins the release).
-/

set_option warningAsError true

/-! ## ABI layouts and paths into them -/

/-- An ABI type, with the name the contract gives each part of a tuple. -/
inductive Abi where
  | leaf (type : String)
  | tuple (parts : List (String × Abi))
  | array (item : Abi)

/-- The canonical ABI type of a layout (`bytes32[]`). -/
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

/-- The contract's name of the value at `path` inside a value of type `a`, as a suffix (`.to`, `[]`). -/
def Abi.nameAt : Abi → List Seg → Option String
  | _, [] => some ""
  | .tuple ps, .at n :: rest => match ps[n]? with
    | some (name, a) => (a.nameAt rest).map (fun s => "." ++ name ++ s)
    | none => none
  | .array a, .each :: rest => (a.nameAt rest).map (fun s => "[]" ++ s)
  | _, _ => none

/-- The contract's name of the value at `path` in an argument list (`to`). -/
def nameIn (params : List (String × Abi)) : List Seg → Option String
  | .at n :: rest => match params[n]? with
    | some (name, a) => (a.nameAt rest).map (fun s => name ++ s)
    | none => none
  | _ => none

def address : Abi := .leaf "address"
def uint256 : Abi := .leaf "uint256"
def bytes32 : Abi := .leaf "bytes32"
def bytes : Abi := .leaf "bytes"

/-! ## What a choice is -/

/-- Where a part's value comes from: the action's own word, a decoded value of its data at a path, or, for what an amount of
2^256 - 1 means, the meaning the line shows. -/
inductive Src where
  | action
  | value (path : List Seg)
  | means (meaning : String)

/-- The choice made for one action: the ABI type of each argument its data is decoded with, the effect, and each part of the line
with the name of the value that fills it. -/
structure Choice where
  layout : List String
  kind : String
  uses : List (String × String)
deriving DecidableEq

/-- The bulker's side: the layout it decodes, with its names, the effect, and the bulker's name for each part's value. -/
structure Spec where
  params : List (String × Abi)
  kind : String
  uses : List (String × String)

def Spec.choice (s : Spec) : Choice := ⟨s.params.map (·.2.type), s.kind, s.uses⟩

/-- The describer's side: the layout it decodes (its labels and types), the effect, and where each part's value comes from. -/
structure Model where
  layout : List (String × String)
  kind : String
  uses : List (String × Src)

/-- The name of a source, read through the bulker's names for the layout. -/
def Src.name (params : List (String × Abi)) : Src → String
  | .action => "action"
  | .value p => (nameIn params p).getD "?"
  | .means m => m

def Model.choice (m : Model) (params : List (String × Abi)) : Choice :=
  ⟨m.layout.map (·.2), m.kind, m.uses.map fun (r, s) => (r, s.name params)⟩

/-- The two sides agree: both read the action, with the same choice, or neither does. -/
def agree : Option Model → Option Spec → Bool
  | none, none => true
  | some m, some s => m.choice s.params == s.choice
  | _, _ => false

/-- Two tables keyed by action name that list the same names in the same order, and agree name by name, agree on every name: a
name in neither is read by neither. -/
theorem agree_of_tables : ∀ (ms : List (String × Model)) (ss : List (String × Spec)),
    ms.map (·.1) = ss.map (·.1) → (ms.zip ss).all (fun (m, s) => agree (some m.2) (some s.2)) = true →
    ∀ n, agree (ms.lookup n) (ss.lookup n) = true
  | [], [], _, _, _ => rfl
  | [], _ :: _, hk, _, _ => by simp at hk
  | _ :: _, [], hk, _, _ => by simp at hk
  | (k, m) :: ms, (k', s) :: ss, hk, hv, n => by
    simp only [List.map_cons, List.cons.injEq] at hk
    obtain ⟨rfl, hk⟩ := hk
    simp only [List.zip_cons_cons, List.all_cons, Bool.and_eq_true] at hv
    simp only [List.lookup_cons]
    cases n == k
    · exact agree_of_tables ms ss hk hv.2 n
    · exact hv.1

/-! ## The bulker: BaseBulker.sol `invoke` -/

/-- `invoke(bytes32[] calldata actions, bytes[] calldata data)` (BaseBulker.sol :124). It reverts unless the two have the same
length (:125), and runs action `actions[i]` with `data[i]` (:128-153). -/
def specInvoke : List (String × Abi) := [("actions", .array bytes32), ("data", .array bytes)]
def specInvokeName : String := "invoke"

/-- The bulker, action by action, for the actions Lensly reads. Each layout is the `abi.decode` of the cited line, with the names
it binds, and each part is filled by the value the cited call passes in that role: `market` is the Comet the call goes to,
`account` the account the action credits or pays, `reaches` the account the step warns of when it is not the signer, `token` the
asset that moves, `amount` its amount, and `at max` what an amount of 2^256 - 1 means. -/
def specTable : List (String × Spec) :=
  -- ACTION_SUPPLY_ASSET (:39), :130-132: supplyTo(comet, to, asset, amount), which calls (:174-176)
  -- CometInterface(comet).supplyFrom(msg.sender, to, asset, amount): the sender's `asset` is supplied to `to`'s account. Comet's
  -- supplyInternal reads 2^256 - 1 of the base token as borrowBalanceOf(dst), `to` here (:741-745), and reverts on it for
  -- collateral (safe128, :747), and with it the whole invoke.
  [("ACTION_SUPPLY_ASSET", ⟨[("comet", address), ("to", address), ("asset", address), ("amount", uint256)], "supply asset",
      [("action", "action"), ("market", "comet"), ("account", "to"), ("reaches", "to"), ("token", "asset"),
       ("amount", "amount"), ("at max", "the borrow balance of to for the base token, and a revert for collateral")]⟩),
  -- ACTION_SUPPLY_NATIVE_TOKEN (:42), :133-136: supplyNativeTokenTo(comet, to, amount), which wraps that much of the value sent
  -- and supplies it to `to`'s account (:183-193). On a market whose base token is the wrapped native token, 2^256 - 1 is
  -- borrowBalanceOf(msg.sender) (:185-188).
   ("ACTION_SUPPLY_NATIVE_TOKEN", ⟨[("comet", address), ("to", address), ("amount", uint256)], "supply native",
      [("action", "action"), ("market", "comet"), ("account", "to"), ("reaches", "to"), ("amount", "amount"),
       ("at max", "the borrow balance of msg.sender on a market of the wrapped native token")]⟩),
  -- ACTION_WITHDRAW_ASSET (:48), :140-142: withdrawTo(comet, to, asset, amount), which calls (:207-209)
  -- CometInterface(comet).withdrawFrom(msg.sender, to, asset, amount): the sender's `asset` is paid to `to`. Comet's
  -- withdrawInternal reads 2^256 - 1 of the base token as balanceOf(src), msg.sender here (:963-966), and reverts on it for
  -- collateral (safe128, :969), and with it the whole invoke.
   ("ACTION_WITHDRAW_ASSET", ⟨[("comet", address), ("to", address), ("asset", address), ("amount", uint256)], "withdraw asset",
      [("action", "action"), ("market", "comet"), ("account", "to"), ("reaches", "to"), ("token", "asset"),
       ("amount", "amount"), ("at max", "the balance of msg.sender for the base token, and a revert for collateral")]⟩),
  -- ACTION_WITHDRAW_NATIVE_TOKEN (:51), :143-145: withdrawNativeTokenTo(comet, to, amount), which withdraws the sender's wrapped
  -- native token, unwraps it and sends it to `to` (:216-226). On a market whose base token is the wrapped native token, 2^256 - 1
  -- is balanceOf(msg.sender) (:218-221).
   ("ACTION_WITHDRAW_NATIVE_TOKEN", ⟨[("comet", address), ("to", address), ("amount", uint256)], "withdraw native",
      [("action", "action"), ("market", "comet"), ("account", "to"), ("reaches", "to"), ("amount", "amount"),
       ("at max", "the balance of msg.sender on a market of the wrapped native token")]⟩)]
  -- The bulker also runs ACTION_TRANSFER_ASSET (:137-139) and ACTION_CLAIM_REWARD (:146-148), and on mainnet ACTION_SUPPLY_STETH
  -- and ACTION_WITHDRAW_STETH (MainnetBulker.sol `handleAction`), which Lensly does not read; any other word reverts.

def spec (name : String) : Option Spec := specTable.lookup name

/-- The bulker's constant for an action (`bytes32 public constant ACTION_X = "ACTION_X"`, :39-54): the name's ASCII codes, left
aligned and padded with zero bytes to 32. -/
def codes (s : String) : List Nat := s.toList.map Char.toNat
def specWord (name : String) : List Nat := codes name ++ List.replicate (32 - (codes name).length) 0

/-! ## The describer: BulkerSteps.kt -/

/-- `invoke`'s signature, and the arguments `describe` reads the action words (`names`) and their data from. -/
def invokeSignature : String := "invoke(bytes32[],bytes[])"
def namesArg : Nat := 0
def dataArg : Nat := 1

/-- The selector `invoke` is called with, as the shipped Kotlin writes it (`INVOKE_SELECTOR`, pinned below). -/
def invokeSelector : Nat := 0x555029a6

/-- The layouts, as the `WhitelistParam` lists write them: each label and type. -/
def marketToAssetAmount : List (String × String) := [("comet", "address"), ("to", "address"), ("asset", "address"), ("amount", "uint256")]
def marketToAmount : List (String × String) := [("comet", "address"), ("to", "address"), ("amount", "uint256")]

def layouts : List (String × List (String × String)) :=
  [("MARKET_AND_TO_AND_ASSET_AND_AMOUNT", marketToAssetAmount), ("MARKET_AND_TO_AND_AMOUNT", marketToAmount)]

/-- A line helper: its name, the layout its arm decodes with, its verb (the constant, the action word it is keyed by, and its text),
the action its `call.steps` names, the index in `v` of each value it shows, and what it shows an amount of 2^256 - 1 as (`atMax`,
one of the meanings below, which the rendering turns into the Kotlin branch). `token` is none for a native-coin helper, which shows
its amount as the native coin. -/
structure Line where
  fn : String
  layout : String
  verb : String
  word : String
  text : String
  reachesText : String
  market : Nat
  account : Nat
  reaches : Nat
  token : Option Nat
  amount : Nat
  atMax : String

/-- What a line shows an amount of 2^256 - 1 as. The asset lines first refuse it for collateral (`refusedMaximum`); for the base
token the supply shows the whole debt of the account it supplies to (`WHOLE_DEBT`) and the withdrawal "all". The native lines read
only a market of the wrapped native token (`return null` otherwise) and show the sender's borrow balance (`BORROW_BALANCE`) or "all". -/
def repaysDebtOrRefused : String := "the borrow balance of to for the base token, and a revert for collateral"
def allOrRefused : String := "the balance of msg.sender for the base token, and a revert for collateral"
def senderDebt : String := "the borrow balance of msg.sender on a market of the wrapped native token"
def senderAll : String := "the balance of msg.sender on a market of the wrapped native token"

def supplyAsset : Line :=
  ⟨"supplyAsset", "MARKET_AND_TO_AND_ASSET_AND_AMOUNT", "SUPPLY_ASSET", "ACTION_SUPPLY_ASSET", "Supply ", "supplies to", 0, 1, 1,
    some 2, 3, repaysDebtOrRefused⟩
def supplyNative : Line :=
  ⟨"supplyNative", "MARKET_AND_TO_AND_AMOUNT", "SUPPLY_NATIVE", "ACTION_SUPPLY_NATIVE_TOKEN", "Supply ", "supplies to", 0, 1, 1,
    none, 2, senderDebt⟩
def withdrawAsset : Line :=
  ⟨"withdrawAsset", "MARKET_AND_TO_AND_ASSET_AND_AMOUNT", "WITHDRAW_ASSET", "ACTION_WITHDRAW_ASSET", "Withdraw ", "withdraws to", 0,
    1, 1, some 2, 3, allOrRefused⟩
def withdrawNative : Line :=
  ⟨"withdrawNative", "MARKET_AND_TO_AND_AMOUNT", "WITHDRAW_NATIVE", "ACTION_WITHDRAW_NATIVE_TOKEN", "Withdraw ", "withdraws to", 0,
    1, 1, none, 2, senderAll⟩

/-- Which way a line moves the funds, read from its verb's text. -/
def direction (text : String) : String :=
  if text == "Supply " then "supply" else if text == "Withdraw " then "withdraw" else text

def Line.model (l : Line) : Model :=
  ⟨(layouts.lookup l.layout).getD [], direction l.text ++ (if l.token.isSome then " asset" else " native"),
    [("action", .action), ("market", .value [.at l.market]), ("account", .value [.at l.account]),
     ("reaches", .value [.at l.reaches])] ++
    (match l.token with | some t => [("token", .value [.at t])] | none => []) ++ [("amount", .value [.at l.amount]),
    ("at max", .means l.atMax)]⟩

/-- The arms of `actionFor`, in order: the action name and the helper it calls. -/
def arms : List (String × Line) :=
  [("ACTION_SUPPLY_ASSET", supplyAsset), ("ACTION_SUPPLY_NATIVE_TOKEN", supplyNative), ("ACTION_WITHDRAW_ASSET", withdrawAsset),
   ("ACTION_WITHDRAW_NATIVE_TOKEN", withdrawNative)]

/-- The describer, action by action: none for an action it shows as unknown. -/
def modelTable : List (String × Model) := arms.map fun (n, l) => (n, l.model)

def model (name : String) : Option Model := modelTable.lookup name

/-- `actionName`: the name in an action word, as the ASCII codes of its bytes, or none when the word is not a name. -/
def asciiFrom : Nat := 0x20
def asciiTo : Nat := 0x7e
def wordBytes : Nat := 32

def actionName (bytes : List Nat) : Option (List Nat) :=
  let name := bytes.takeWhile (· != 0)
  if name.isEmpty || name.any (fun b => !(asciiFrom ≤ b && b ≤ asciiTo)) then none
  else if (bytes.drop name.length).any (· != 0) then none
  else some name

/-- A statement of the line of an action Lensly cannot read: words that depend on whether the action is one Lensly does not read at all
(`unknown`), the action's word, its data as raw bytes (`Display.Hex`), a warning that names the action, or the action's own check
(`unreadCommand`, #2425). -/
inductive Stmt where
  | text (unknown known : String)
  | word
  | raw
  | warning (before after : String)
  | check
deriving DecidableEq

/-- The steps a describer makes (`Step`), as far as the review's checks read them: a line with the unread actions it names, an action that
could not be read, or a batch of steps. -/
inductive Step where
  | line (unread : List String)
  | unread
  | batch (items : List Step)

/-- The line of an action Lensly cannot read. -/
def rawLine : List Stmt :=
  [.text "Unknown bulker action " "Bulker action ", .word, .text ": raw input " " could not be read: raw input ", .raw,
   .warning "Lensly cannot read bulker action " ". Its raw input is under Details.", .check]

/-- The phrase the check of an unread action names, for the action labelled `label` (`unreadCommand("bulker action $label in this call")`). -/
def checkPhrase (label : String) : String := "bulker action " ++ label ++ " in this call"

/-- The unread actions the line names, for the action labelled `label`. -/
def checks (label : String) : List String := rawLine.flatMap fun | .check => [checkPhrase label] | _ => []

/-- `actionLabel`: the name in an action word, or 0x and its hex (`hex` is `peekHex`) when it is not a name. -/
def actionLabel (hex : List Nat → String) (word : List Nat) : String :=
  match actionName word with
  | some name => String.ofList (name.map Char.ofNat)
  | none => "0x" ++ hex word

/-- The name `actionFor` is asked about, and whether it knows the action. -/
def actionFor (word : List Nat) : Option Model := (actionName word).bind fun name => model (String.ofList (name.map Char.ofNat))

/-- `actionStep`: the step of one action. `described` is what its data reads as, none when it does not decode or the line helper refuses
it. -/
def actionStep (hex : List Nat → String) (word : List Nat) (described : Option Step) : Step :=
  match (actionFor word).bind fun _ => described with
  | some step => step
  | none => .line (checks (actionLabel hex word))

/-- Whether Lensly reads an action: the bulker runs its name, Lensly reads that name, and the data reads. -/
def isRead (word : List Nat) (described : Option Step) : Bool :=
  ((actionName word).bind fun name => spec (String.ofList (name.map Char.ofNat))).isSome && described.isSome

/-- The end of `describe`: the first action Comet refuses, or the batch of every action's step. -/
def stepOfActions (steps : List Step) : Step := (steps.find? fun | .unread => true | _ => false).getD (.batch steps)

/-! ### From the action's check to the owner's tick: CallSteps.kt, EvmReview.kt and Approval.kt (#2460)

The chain `lean/SwapRouterSteps.lean` models for a router call, copied here (a Lean file cannot import another) and pinned again at the end
of this file, with one more piece: whether the review holds the call as described, which a call shown as a refusal is not. -/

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

/-- `CallSteps.lines` is not empty: some leaf of the step is a line. -/
def hasLine (s : Step) : Bool := (leavesOf s).any fun | .line _ => true | _ => false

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
call is `UNREADABLE`, whose one line names no unread call. -/
def shownUnread (accepted : Bool) (s : Step) : List String := if accepted then unreadCommands s else []

/-- `ShownSteps.described`: the island accepted the steps and they have a line. `UNREADABLE` is not described. -/
def shownDescribed (accepted : Bool) (s : Step) : Bool := accepted && hasLine s

/-- `approvedWarnings`: the checks of the call's unread commands, with the whitelist's check when the call is not described. The other
warnings, which are not modelled, come between (`others`). -/
def approvedWarnings (described : Bool) (others : List Warning) (unread : List String) : List Warning :=
  (if described then [] else [⟨false, some ackWhitelist⟩]) ++ others ++ unread.map fun c => ⟨false, some (unreadAck c)⟩

/-- `checkLabels`, and `Approval.of`: no approval while a warning stops signing or a check is not ticked. -/
def checkLabels (warnings : List Warning) : List String := (warnings.filterMap (·.acknowledge)).eraseDups
def approved (warnings : List Warning) (ticked : List String) : Bool :=
  !warnings.any (·.stops) && (checkLabels warnings).all (ticked.contains ·)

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

/-- The choice the describer makes for every action name is the bulker's. -/
theorem every_action_chooses_the_bulkers_effect : ∀ name, agree (model name) (spec name) = true :=
  agree_of_tables modelTable specTable (by decide) (by decide)

/-- A name `actionName` reads is the word's bytes up to the first zero, and every later byte is zero. -/
theorem actionName_some {w c : List Nat} (h : actionName w = some c) :
    w = c ++ List.replicate (w.length - c.length) 0 := by
  unfold actionName at h
  dsimp only at h
  obtain ⟨t, ht⟩ := List.takeWhile_prefix (p := (· != 0)) (l := w)
  have hd : w.drop (w.takeWhile (· != 0)).length = t := by
    calc w.drop (w.takeWhile (· != 0)).length
        = (w.takeWhile (· != 0) ++ t).drop (w.takeWhile (· != 0)).length := by rw [ht]
      _ = t := List.drop_left
  have hl : w.length = (w.takeWhile (· != 0)).length + t.length := by
    calc w.length = (w.takeWhile (· != 0) ++ t).length := by rw [ht]
      _ = _ := List.length_append
  split at h
  · cases h
  split at h
  · cases h
  rename_i hz
  injection h with h
  subst h
  rw [hd] at hz
  have hr : t = List.replicate t.length 0 := by
    rw [List.eq_replicate_iff]
    refine ⟨rfl, fun b hb => ?_⟩
    simp only [List.any_eq_true, bne_iff_ne, ne_eq, not_exists, not_and, Decidable.not_not] at hz
    exact hz b hb
  rw [hl, Nat.add_sub_cancel_left, ← hr, ht]

theorem every_constant_is_read_as_its_name :
    (specTable.all fun (n, _) => actionName (specWord n) == some (codes n)) = true := by decide

/-- For every 32-byte word and every action Lensly reads, the describer reads the word as the action's name exactly when the word
is the bulker's constant for that action. -/
theorem the_action_word_is_read_as_the_bulker_reads_it :
    ∀ w : List Nat, w.length = wordBytes → ∀ n ∈ specTable.map (·.1), (actionName w = some (codes n) ↔ w = specWord n) := by
  intro w hw n hn
  constructor
  · intro h
    rw [actionName_some h, hw]
    rfl
  · intro h
    subst h
    obtain ⟨⟨n', s⟩, hm, rfl⟩ := List.mem_map.mp hn
    have := List.all_eq_true.mp every_constant_is_read_as_its_name (n', s) hm
    simpa using this

theorem every_action_shows_its_own_word : (arms.all fun (n, l) => l.word == n) = true := by decide

theorem the_invoke_arguments_are_the_bulkers :
    invokeSignature = specInvokeName ++ "(" ++ ",".intercalate (specInvoke.map (·.2.type)) ++ ")" ∧
      nameIn specInvoke [.at namesArg] = some "actions" ∧ nameIn specInvoke [.at dataArg] = some "data" := by
  decide

/-! ## An action Lensly cannot read has its own check (#2425) -/

theorem agree_isSome {m : Option Model} {s : Option Spec} (h : agree m s = true) : m.isSome = s.isSome := by
  cases m <;> cases s <;> simp_all [agree]

/-- Every action Lensly cannot read (a word that is no name, a name it does not read, or data it cannot read) shows a line that names the
action for its own check, and every other action shows the step its data reads as. -/
theorem every_action_lensly_cannot_read_has_its_check (hex : List Nat → String) (word : List Nat) (described : Option Step) :
    if isRead word described then some (actionStep hex word described) = described
    else actionStep hex word described = .line [checkPhrase (actionLabel hex word)] := by
  have hs : (actionFor word).isSome = ((actionName word).bind fun name => spec (String.ofList (name.map Char.ofNat))).isSome := by
    unfold actionFor
    cases actionName word with
    | none => rfl
    | some name => exact agree_isSome (every_action_chooses_the_bulkers_effect _)
  cases ha : actionFor word <;> rw [ha] at hs <;> cases described <;>
    simp only [isRead, actionStep, ha, ← hs] <;> simp [checks, rawLine]

theorem mem_leaves {t : Step} : ∀ {items : List Step} {s : Step}, s ∈ items → t ∈ leavesOf s → t ∈ leavesOf (.batch items)
  | _ :: _, _, .head _, h => by simp only [leavesOf, leavesOf.go, List.mem_append]; exact .inl h
  | _ :: _, _, .tail _ hm, h => by
    have := mem_leaves hm h
    simp only [leavesOf] at this
    simp only [leavesOf, leavesOf.go, List.mem_append]; exact .inr this

/-- A bulker call (any number of actions, any words, whatever each action's data reads as) either is shown as the refusal of an action
Comet reverts on, which is no line, so the review asks for the check that Lensly cannot read the call, or names every action Lensly cannot
read for its own check. `no_approval_without_the_check_of_every_unread_action` carries each such check to the approval. -/
theorem every_unread_action_is_named_for_its_check (hex : List Nat → String) (actions : List (List Nat × Option Step)) :
    stepOfActions (actions.map fun (word, described) => actionStep hex word described) = .unread ∨
      ∀ a ∈ actions, isRead a.1 a.2 = false →
        checkPhrase (actionLabel hex a.1) ∈ unreadCommands (stepOfActions (actions.map fun (word, described) => actionStep hex word described)) := by
  cases hf : (actions.map fun (word, described) => actionStep hex word described).find? fun | .unread => true | _ => false with
  | some s =>
    have := List.find?_some hf
    left
    unfold stepOfActions
    rw [hf]
    cases s <;> simp at this ⊢
  | none =>
    right
    intro a ha hr
    have hstep := every_action_lensly_cannot_read_has_its_check hex a.1 a.2
    simp only [hr] at hstep
    simp only [stepOfActions, hf, Option.getD_none, unreadCommands, List.mem_flatMap]
    refine ⟨.line [checkPhrase (actionLabel hex a.1)], mem_leaves (List.mem_map.2 ⟨a, ha, rfl⟩) ?_, by simp⟩
    show _ ∈ leavesOf (actionStep hex a.1 a.2)
    rw [show actionStep hex a.1 a.2 = _ from hstep]
    simp [leavesOf]

theorem ticked_of_approved {warnings : List Warning} {ticked : List String} {w : Warning} {a : String}
    (h : approved warnings ticked = true) (hw : w ∈ warnings) (ha : w.acknowledge = some a) : a ∈ ticked := by
  simp only [approved, checkLabels, Bool.and_eq_true, List.all_eq_true] at h
  have := h.2 a (List.mem_eraseDups.2 (List.mem_filterMap.2 ⟨w, hw, ha⟩))
  simpa using this

/-- A bulker call (any number of actions, any words, whatever each action's data reads as) is approved for signing only when the owner
ticked the check of every action in it that Lensly cannot read, or, when the call is shown as the refusal of an action Comet reverts on or
the island refuses its steps, the check that Lensly cannot read the whole call (#2460). `before`, `others` and `after` are the review's
other warnings. -/
theorem no_approval_without_the_check_of_every_unread_action (hex : List Nat → String) (actions : List (List Nat × Option Step))
    (accepted : Bool) (before others after : List Warning) (ticked : List String)
    (h : approved (before ++
      approvedWarnings (shownDescribed accepted (stepOfActions (actions.map fun (word, described) => actionStep hex word described))) others
        (shownUnread accepted (stepOfActions (actions.map fun (word, described) => actionStep hex word described))) ++ after) ticked = true) :
    (accepted = true → stepOfActions (actions.map fun (word, described) => actionStep hex word described) ≠ .unread →
      ∀ a ∈ actions, isRead a.1 a.2 = false → unreadAck (checkPhrase (actionLabel hex a.1)) ∈ ticked) ∧
    (accepted = false ∨ stepOfActions (actions.map fun (word, described) => actionStep hex word described) = .unread →
      ackWhitelist ∈ ticked) := by
  constructor
  · rintro rfl hne a ha hr
    have hu : checkPhrase (actionLabel hex a.1) ∈ unreadCommands (stepOfActions (actions.map fun (word, described) => actionStep hex word described)) := by
      rcases every_unread_action_is_named_for_its_check hex actions with hs | hs
      · exact absurd hs hne
      · exact hs a ha hr
    refine ticked_of_approved h (w := ⟨false, some (unreadAck (checkPhrase (actionLabel hex a.1)))⟩) ?_ rfl
    simp only [approvedWarnings, shownUnread, ite_true, List.mem_append, List.mem_map]
    exact .inl (.inr (.inr ⟨_, hu, rfl⟩))
  · intro hc
    have hd : shownDescribed accepted (stepOfActions (actions.map fun (word, described) => actionStep hex word described)) = false := by
      rcases hc with hc | hc
      · simp [shownDescribed, hc]
      · simp [shownDescribed, hc, hasLine, leavesOf]
    refine ticked_of_approved h (w := ⟨false, some ackWhitelist⟩) ?_ rfl
    simp [approvedWarnings, hd]

/-- The selector `invoke` is called with is the first four bytes of the Keccak-256 hash of its signature. -/
theorem the_selector_is_the_bulkers : selectorOf invokeSignature = invokeSelector := by decide +kernel

/-! ## The batch of a bulker call: one step per action, paired with its word (#2564) -/

/-- `Step.Batch.each(values, describe)`, pinned in Step.kt: `Batch(values.mapIndexed(describe))`, whose item `i` is `describe` of index
`i` and item `i` of `values` (Kotlin's `mapIndexed`, trusted). -/
def each {V S : Type} (values : List V) (describe : Nat → V → S) : List S := values.mapIdx describe

/-- The batch `describe` builds (`val steps`), from `names = call.items(namesArg)` and `data = call.items(dataArg)` on, pinned whole
(`describeText`): `none` when the counts differ (its `Step.Unread`, where the bulker reverts) or there is no action (its line), and
otherwise `Step.Batch.each(data) { index, item -> actionStep(call, names[index], item) }`, with `actionStep` the step of one action.
`describe` returns `stepOfActions` of it: the first action Comet refuses, or the batch. -/
def bulkerBatch {N V S : Type} [Inhabited N] (actionStep : N → V → S) (names : List N) (data : List V) : Option (List S) :=
  if names.length ≠ data.length then none
  else if names.isEmpty then none
  else some (each data fun index item => actionStep names[index]! item)

/-- Equal counts of one action or more give a batch. -/
theorem bulkerBatch_isSome {N V S : Type} [Inhabited N] (actionStep : N → V → S) {names : List N} {data : List V}
    (h : names.length = data.length) (hne : names ≠ []) : (bulkerBatch actionStep names data).isSome := by
  cases names with
  | nil => exact absurd rfl hne
  | cons _ _ => simp [bulkerBatch, h]

/-- Unequal counts give no batch: the bulker reverts, and `describe` returns `Step.Unread`. -/
theorem bulkerBatch_none_when_counts_differ {N V S : Type} [Inhabited N] (actionStep : N → V → S) {names : List N} {data : List V}
    (h : names.length ≠ data.length) : bulkerBatch actionStep names data = none := by
  simp [bulkerBatch, h]

/-- The batch has one step per action: as many as the call has action words, and as many as it has data items. -/
theorem bulkerBatch_length {N V S : Type} [Inhabited N] (actionStep : N → V → S) {names : List N} {data : List V} {steps : List S}
    (h : bulkerBatch actionStep names data = some steps) : steps.length = names.length ∧ steps.length = data.length := by
  unfold bulkerBatch at h
  split at h
  · cases h
  · split at h
    · cases h
    · cases h
      constructor <;> simp [each] <;> omega

/-- Step `i` of the batch is the step of action word `i` with data item `i`, at every index the call has an action for. -/
theorem bulkerBatch_pairs_by_index {N V S : Type} [Inhabited N] (actionStep : N → V → S) {names : List N} {data : List V}
    {steps : List S} (h : bulkerBatch actionStep names data = some steps) {i : Nat} (hn : i < names.length) (hd : i < data.length) :
    steps[i]? = some (actionStep names[i] data[i]) := by
  unfold bulkerBatch at h
  split at h
  · cases h
  · split at h
    · cases h
    · cases h
      simp [each, List.getElem?_eq_getElem hd, List.getElem?_eq_getElem hn]

/-! ## The step `describe` returns: the first unread action, or the batch (#2572) -/

/-- `steps.firstOrNull { it is Step.Unread } ?: whole` (Kotlin's `firstOrNull`, trusted): the first of `steps` that `isUnread` holds for
(`is Step.Unread`), and `whole` when there is none. -/
def firstUnreadOr {S : Type} (isUnread : S → Bool) (steps : List S) (whole : S) : S := (steps.find? isUnread).getD whole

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

/-- `describe` from `names` and `data` on (pinned whole, `describeText`): `none` where `bulkerBatch` is (the count check and the line of
no action), and otherwise `steps.items.firstOrNull { it is Step.Unread } ?: steps` (`returnText`), with `batch` the `Step.Batch` that
`Step.Batch.each` makes of its items. -/
def bulkerDescribe {N V S : Type} [Inhabited N] (actionStep : N → V → S) (isUnread : S → Bool) (batch : List S → S) (names : List N)
    (data : List V) : Option S :=
  (bulkerBatch actionStep names data).map fun steps => firstUnreadOr isUnread steps (batch steps)

/-- The step a bulker call of one action or more returns (any actions, any data, whatever each action's step is): when an action's step
is unread (`Step.Unread`, an action Comet refuses), the whole call is the first such step, with its own reason and nothing else, every
action before it being read; otherwise it is the batch of one step per action, step `i` the step of action word `i` with data item `i`. -/
theorem bulker_describe_is_the_first_unread_action_or_the_batch {N V S : Type} [Inhabited N] (actionStep : N → V → S)
    (isUnread : S → Bool) (batch : List S → S) {names : List N} {data : List V} {r : S}
    (h : bulkerDescribe actionStep isUnread batch names data = some r) :
    ∃ steps : List S, steps.length = names.length ∧ steps.length = data.length ∧
      (∀ i, ∀ hn : i < names.length, ∀ hd : i < data.length, steps[i]? = some (actionStep names[i] data[i])) ∧
      ((∃ i, ∃ hi : i < steps.length, isUnread steps[i] = true ∧ (∀ j, ∀ hj : j < i, isUnread (steps[j]'(by omega)) = false) ∧
          r = steps[i]) ∨
        ((∀ s ∈ steps, isUnread s = false) ∧ r = batch steps)) := by
  unfold bulkerDescribe at h
  cases hb : bulkerBatch actionStep names data with
  | none => simp [hb] at h
  | some steps =>
    simp only [hb, Option.map_some, Option.some.injEq] at h
    have ⟨hn, hd⟩ := bulkerBatch_length actionStep hb
    refine ⟨steps, hn, hd, fun i hi hj => bulkerBatch_pairs_by_index actionStep hb hi hj, ?_⟩
    rcases firstUnreadOr_cases isUnread (batch steps) steps with ⟨i, hi, hu, hp, he⟩ | ⟨hu, he⟩
    · exact .inl ⟨i, hi, hu, hp, h.symm.trans he⟩
    · exact .inr ⟨hu, h.symm.trans he⟩

/-- The end of `describe` that the approval theorems above read (`stepOfActions`) is this `firstUnreadOr`, with the batch of the steps as
`whole`: one model of the one pinned line. -/
theorem stepOfActions_is_firstUnreadOr (steps : List Step) :
    stepOfActions steps = firstUnreadOr (fun | .unread => true | _ => false) steps (.batch steps) := rfl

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

def hex2 (n : Nat) : String :=
  let digit (k : Nat) : Char := "0123456789abcdef".toList.getD k '0'
  String.ofList ['0', 'x', digit (n / 16), digit (n % 16)]

def hexDigits (width n : Nat) : String :=
  String.ofList ((List.range width).reverse.map fun k => "0123456789abcdef".toList.getD (n / 16 ^ k % 16) '0')

def hex8 (n : Nat) : String := "0x" ++ hexDigits 8 n

def ix (i : Nat) : String := s!"v[{i}]"

def layoutText (name : String) (l : List (String × String)) : String :=
  s!"    private val {name} = listOf(\n" ++ String.join (l.map fun (n, t) => s!"        WhitelistParam(\"{n}\", \"{t}\"),\n") ++ "    )"

def actionForText : String :=
  "    private fun actionFor(name: String?): Action? = when (name) {\n" ++
  String.join (arms.map fun (n, l) => s!"        \"{n}\" -> Action({l.layout}, ::{l.fn})\n") ++
  "        else -> null\n    }"

def verbText (l : Line) : String := s!"    private val {l.verb} = verb(\"{l.word}\", \"{l.text}\")"

def verbFunText : String :=
  "    private fun verb(name: String, text: String) =\n" ++
  "        Display.Choice(mapOf(BigInteger(1, name.toByteArray(Charsets.US_ASCII).copyOf(WORD_BYTES)) to text))"

def actionNameText : String :=
  "    private fun actionName(word: String): String? {\n" ++
  "        val bytes = hexBytesOrNull(word) ?: return null\n" ++
  "        val name = bytes.takeWhile { it != 0.toByte() }.toByteArray()\n" ++
  "        if (name.isEmpty() || name.any { (it.toInt() and 0xff) !in ASCII_FROM..ASCII_TO }) return null\n" ++
  "        if (bytes.drop(name.size).any { it != 0.toByte() }) return null\n" ++
  "        return String(name, Charsets.US_ASCII)\n    }"

/-- A statement of the raw line. The check is the only one with a comment above it. -/
def Stmt.kotlin : Stmt → String
  | .text unknown known => s!"text(if (action == null) \"{unknown}\" else \"{known}\")"
  | .word => "shown(name, Display.BulkerAction)"
  | .raw => "shown(item, Display.Hex)"
  | .warning before after => s!"warning(\"{before}$" ++ "{actionLabel(name.peekHex())}" ++ s!"{after}\")"
  | .check => "unreadCommand(\"bulker action ${actionLabel(name.peekHex())} in this call\")"

/-- The whole of `actionStep`. -/
def actionStepText : String :=
  "    private fun actionStep(call: StepCall, name: StepValue, item: StepValue): Step {\n" ++
  "        val action = actionFor(actionName(name.peekHex()))\n" ++
  "        val step = action?.let { call.ledger.nested { item.arguments(it.layout)?.let { values -> it.describe(call, name, values) } } }\n" ++
  "        if (step != null) return step\n" ++
  "        return line {\n" ++
  String.join (rawLine.map fun st =>
    (if st == .check then "            // The owner ticks its check before signing, as for a router command Lensly does not read (#2079).\n" else "") ++
    s!"            {st.kotlin}\n") ++
  "        }\n    }\n"

def actionLabelText : String :=
  "    internal fun actionLabel(word: String): String = actionName(word) ?: \"0x$word\"\n"

def marketText : String :=
  "    private fun Step.Line.Builder.market(call: StepCall, comet: StepValue) {\n" ++
  "        text(\"Compound V3 (\")\n" ++
  "        shown(comet, Display.CompoundMarketSymbol(call))\n" ++
  "        text(\")\")\n    }"

/-- How a line shows its amount: of its token, or of the native coin when it has none. -/
def amountShown (l : Line) : String :=
  match l.token with
  | some t => s!"Display.Amount(call, {ix t})"
  | none => "Display.Native(call)"

def lineHead (l : Line) : String :=
  s!"    private fun {l.fn}(call: StepCall, name: StepValue, v: List<StepValue>): Step? \{\n" ++
  s!"        val market = ProtocolSteps.compoundMarket(MAINNET, {ix l.market}.peekAddress()) ?: return null\n"

def stepsHead (l : Line) : String :=
  s!"        return call.steps(\"{l.reachesText}\" to {ix l.reaches}.peekAddress()) \{\n" ++
  s!"            shown(name, {l.verb})\n"

/-- The refusal an asset line starts with when 2^256 - 1 of collateral reverts the call; "?" for a meaning no Kotlin renders. -/
def refusal (l : Line) : String :=
  if l.atMax == repaysDebtOrRefused || l.atMax == allOrRefused then
    s!"        ProtocolSteps.refusedMaximum(market, {ix (l.token.getD 99)}, {ix l.amount})?.let \{ return it }\n"
  else "?"

def supplyAssetText : String :=
  let l := supplyAsset
  lineHead l ++
  s!"        val collateral = if ({ix (l.token.getD 99)}.peekAddress() == market.base) \"\" else \" as collateral\"\n" ++
  refusal l ++
  stepsHead l ++
  (if l.atMax == repaysDebtOrRefused then
    s!"            if ({ix l.amount}.peekWord() == ContractCall.MAX_UINT256) \{\n" ++
    "                text(\"enough \")\n" ++
    s!"                shown({ix (l.token.getD 99)}, Display.Symbol(call))\n" ++
    "                text(\" to repay \")\n" ++
    s!"                shown({ix l.amount}, ProtocolSteps.WHOLE_DEBT)\n" ++
    "            } else {\n" ++
    s!"                shown({ix l.amount}, {amountShown l})\n" ++
    "            }\n"
  else "?") ++
  "            text(\"$collateral to \")\n" ++
  s!"            market(call, {ix l.market})\n" ++
  "            text(\" for \")\n" ++
  s!"            shown({ix l.account}, Display.Who(call))\n" ++
  "        }\n    }"

def supplyNativeText : String :=
  let l := supplyNative
  lineHead l ++
  "        if (market.base != WETH_MAINNET) return null\n" ++
  (if l.atMax == senderDebt then "" else "?") ++
  "        // The maximum amount makes the bulker supply the sender's borrow balance and refund the rest of the value. The balance is not read.\n" ++
  s!"        val whole = {ix l.amount}.peekWord() == ContractCall.MAX_UINT256\n" ++
  stepsHead l ++
  "            if (whole) {\n" ++
  "                text(\"${call.callerOwn} \")\n" ++
  s!"                shown({ix l.amount}, BORROW_BALANCE)\n" ++
  "                text(\" on \")\n" ++
  "            } else {\n" ++
  s!"                shown({ix l.amount}, {amountShown l})\n" ++
  "                text(\" to \")\n" ++
  "            }\n" ++
  s!"            market(call, {ix l.market})\n" ++
  "            text(\" for \")\n" ++
  s!"            shown({ix l.account}, Display.Who(call))\n" ++
  "            if (whole) text(\", up to the value sent, and get the rest back (the exact amount is not read)\")\n" ++
  "        }\n    }"

def withdrawNativeText : String :=
  let l := withdrawNative
  lineHead l ++
  "        if (market.base != WETH_MAINNET) return null\n" ++
  (if l.atMax == senderAll then "" else "?") ++
  stepsHead l ++
  s!"            shown({ix l.amount}, if ({ix l.amount}.peekWord() == ContractCall.MAX_UINT256) " ++
    "all(\"all ${call.network.nativeSymbol}\") else " ++ s!"{amountShown l})\n" ++
  "            text(\" from \")\n" ++
  s!"            market(call, {ix l.market})\n" ++
  "            text(\" to \")\n" ++
  s!"            shown({ix l.account}, Display.Who(call))\n" ++
  "        }\n    }"

def withdrawAssetText : String :=
  let l := withdrawAsset
  lineHead l ++
  s!"        val collateral = if ({ix (l.token.getD 99)}.peekAddress() == market.base) \"\" else \" collateral\"\n" ++
  refusal l ++
  stepsHead l ++
  s!"            if ({ix l.amount}.peekWord() == ContractCall.MAX_UINT256) \{\n" ++
  s!"                shown({ix l.amount}, all(\"all \"))\n" ++
  s!"                shown({ix (l.token.getD 99)}, Display.Symbol(call))\n" ++
  "            } else {\n" ++
  s!"                shown({ix l.amount}, {amountShown l})\n" ++
  "            }\n" ++
  "            text(\"$collateral from \")\n" ++
  s!"            market(call, {ix l.market})\n" ++
  "            text(\" to \")\n" ++
  s!"            shown({ix l.account}, Display.Who(call))\n" ++
  "        }\n    }"

/-- The approved bulker on Ethereum (chain 1), which runs the source `spec` models (FS-660 Trusted Base). -/
def specDeployment : Nat × String := (1, "0xa397a8c2086c554b531c02e29f3291c9704b00c7")
def deployment : Nat × String := (1, "0xa397a8c2086c554b531c02e29f3291c9704b00c7")

theorem the_deployment_is_the_approved_one : deployment = specDeployment := rfl

def kt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/BulkerSteps.kt"

def describeHead : String := "    fun describe(call: StepCall, selector: String, signature: String): Step? {"

/-- The guard of `describe`: it reads only a call to the approved bulker on mainnet with the selector and the signature of `invoke`, so the
selector the proofs above cover is the one it checks (#2448). -/
def guardText : String :=
  "        if (call.chainId != MAINNET || call.contract != BULKER || selector != INVOKE_SELECTOR || signature != INVOKE_SIGNATURE) return null\n"

/-- The step `describe` returns, which `bulkerDescribe` models as `firstUnreadOr` (#2572): the first action whose step is
`Step.Unread`, or the batch of every action's step. -/
def returnText : String := "        return steps.items.firstOrNull { it is Step.Unread } ?: steps\n"

/-- The whole `describe`: the guard, the decoded `names` and `data`, the count check, the line of no action, and the batch `bulkerBatch`
models, whose step `index` is the action of `names[index]` with data `index` (#2564). -/
def describeText : String :=
  describeHead ++ "\n" ++ guardText ++ s!"        val names = call.items({namesArg})\n        val data = call.items({dataArg})\n" ++
  "        if (names.size != data.size) {\n" ++
  "            return Step.Unread(listOf(\"The bulker call has ${names.size} actions and ${data.size} data items, so the bulker would revert\"))\n" ++
  "        }\n" ++
  "        if (names.isEmpty()) return line { text(\"No actions: the bulker does nothing\") }\n" ++
  "        // One step per action: the names and data have the same count, so each data item pairs with the name at its index.\n" ++
  "        val steps = Step.Batch.each(data) { index, item -> actionStep(call, names[index], item) }\n" ++
  "        // An action Comet refuses reverts the whole call, so the call is shown as that refusal.\n" ++
  returnText ++ "    }\n"

/-- Each piece, the declaration it must lie in (`none`: the piece's own first line), and the Kotlin rendered from the model that the
file must contain. -/
def transcribed : List (Option String × String) :=
  [(none, s!"    private const val BULKER = \"{deployment.2}\""),
   (none, s!"    private const val INVOKE_SIGNATURE = \"{invokeSignature}\""),
   (none, s!"    private const val INVOKE_SELECTOR = \"{hex8 invokeSelector}\""),
   (none, s!"    private const val MAINNET = {deployment.1}L"),
   (none, s!"    private const val ASCII_FROM = {hex2 asciiFrom}"), (none, s!"    private const val ASCII_TO = {hex2 asciiTo}"),
   (none, s!"    private const val WORD_BYTES = {wordBytes}"),
   (none, "    private class Action(val layout: List<WhitelistParam>, val describe: (StepCall, StepValue, List<StepValue>) -> Step?)"),
   (none, describeText),
   (none, actionStepText), (none, actionLabelText),
   (none, actionForText), (none, verbFunText), (none, actionNameText), (none, marketText),
   (none, supplyAssetText), (none, supplyNativeText), (none, withdrawNativeText), (none, withdrawAssetText)] ++
  layouts.map (fun (n, l) => (none, layoutText n l)) ++ arms.map (fun (_, l) => (none, verbText l))

/- Fails the check unless each Kotlin piece rendered from the model above occurs exactly once outside comments, inside the
declaration it transcribes (`pinCheck`): a change to any of it must change the model here, and then the theorems must still go
through. -/
#eval show IO Unit from do
  let source ← IO.FS.readFile kt
  for (within, kotlin) in transcribed do
    match pinCheck kt within kotlin source with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/BulkerSteps.lean proves."

/-! ## The check of an unread action, from its line to the approval: Step.kt, CallSteps.kt, EvmReview.kt and Approval.kt (#2460) -/

def stepKt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/Step.kt"
def callStepsKt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/CallSteps.kt"
def reviewKt : String := "../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/EvmReview.kt"
def approvalKt : String := "../core/model/src/main/kotlin/app/airvault/core/model/Approval.kt"

def shownStepsHead : String := "class ShownSteps private constructor("
def approvedWarningsHead : String :=
  "private fun approvedWarnings(gap: Gap.Approved, field: FieldPath, batched: Boolean = false): List<Warning> = buildList {"

/-- Each file, the declaration each piece must lie in (`none`: the piece's own first line), and the Kotlin that `Step.line`,
`stepOfActions` reaching the review, `leavesOf`, `unreadCommands`, `hasLine`, `shownUnread`, `shownDescribed`, `approvedWarnings`,
`checkLabels` and `approved` model. -/
def checkChain : List (String × Option String × String) :=
  [(stepKt, none, "            fun unreadCommand(command: String) {\n                unreadCommands += command\n            }"),
   (stepKt, some "        class Builder internal constructor() {",
     "            internal fun toLine(): Line = Line(text.toString(), warnings.toList(), addresses.toList(), unreadCommands.toList(), shown.toList())"),
   (stepKt, none, "internal fun line(write: Step.Line.Builder.() -> Unit): Step.Line = Step.Line.Builder().apply(write).toLine()"),
   (stepKt, none, "            fun each(values: List<StepValue>, describe: (Int, StepValue) -> Step): Batch = Batch(values.mapIndexed(describe))"),
   (callStepsKt, some "        fun describe(",
     "                    ?: BulkerSteps.describe(call, selector.lowercase(), signature)?.let(::CallSteps)\n"),
   (callStepsKt, some "        fun describe(", "            return ShownSteps.of(call, steps)\n"),
   (callStepsKt, none, "    private val leaves: List<Step> = leavesOf(step)"),
   (callStepsKt, none, "        private fun leavesOf(step: Step): List<Step> = " ++
     "if (step is Step.Batch) step.items.flatMap(::leavesOf) else listOf(step)"),
   (callStepsKt, none, "    val lines: List<String> = leaves.filterIsInstance<Step.Line>().map { it.text }"),
   (callStepsKt, none, "    val unreadCommands: List<String> = leaves.filterIsInstance<Step.Line>().flatMap { it.unreadCommands }"),
   (callStepsKt, some shownStepsHead, "    val lines: List<String> = steps.lines\n"),
   (callStepsKt, some shownStepsHead, "    val unreadCommands: List<String> = steps.unreadCommands\n"),
   (callStepsKt, some shownStepsHead, "    val described: Boolean = described\n"),
   (callStepsKt, some shownStepsHead, "        val UNREADABLE =\n" ++
     "            ShownSteps(CallSteps(line { text(UNREADABLE_CALL) }), emptyList(), described = false, leavesInRouter = false, mayStayInRouter = false)"),
   (callStepsKt, some "        internal fun of(call: StepCall, steps: CallSteps?): ShownSteps {",
     "            if (steps == null) return UNREADABLE\n            return ShownSteps(\n                steps,\n" ++
     "                call.ledger.unshownRows(),\n                described = steps.lines.isNotEmpty(),\n"),
   (reviewKt, some approvedWarningsHead,
     "            if (!gap.steps.described) {\n                add(\n                    Warning(\n                        Danger.CAUTION,\n" ++
     "                        CODE_WHITELIST,\n" ++
     "                        \"Lensly cannot read this call. The signed list approves it: ${gap.meaning}\",\n" ++
     "                        field,\n                        ACK_WHITELIST,\n                    ),\n                )\n            }"),
   (reviewKt, some approvedWarningsHead,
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
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/BulkerSteps.lean proves."
