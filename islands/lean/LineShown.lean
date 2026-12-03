/-!
# FS-660 property 2: a line counts a value as shown only when its text is in the line (#2535)

`Step.Line.Builder` (`chains/evm/signer/.../registry/Step.kt`) is the only way to make a line: `Line`'s constructor is private, and only
`toLine` and `noted` call it. `line_inv` proves, for every sequence of calls on a new builder and every display, that each value the line
holds in `shown` was written into the line's text or into one of its warnings: its own text, or the text of the value whose display also
shows it (`alsoShown`). `noted_inv` proves `noted` keeps that. A display that throws ends the line, which removes outcomes only.

`StepValue.unshownAsDefault` (`StepLedger.kt`) leaves a value unshown as a `Default` only when that Default's `holds` is true for it, and
`holds_iff` proves that each `holds` is exactly the no-effect condition FS-660 lists for its Default (`spec`): a word of 0; a recipient
that pays the signer (`StepCall.paysSigner`, which `TokenText.lean` proves is "the account `paid` gives is the signer"); the account that
calls the market; the zero address; an empty list; a permit with no details; a call with no withdrawal amounts; empty hook data.

Trusted, not modelled: `BigInteger(hex, 16)` of hex digits is never negative, so `signum() == 0` means the word is 0; `StringBuilder.append`
and `ArrayList` add to the end; `CharSequence.contains` is "occurs as a substring"; Kotlin's `String.equals` compares characters.

Check, from `islands/`: `lean lean/LineShown.lean`. Core Lean 4 only (`scripts/ci/run-step.sh` pins the release); no Mathlib.
-/

set_option warningAsError true

abbrev Text := List Char

/-- A `Display.Identifying`, as `Builder` uses it: its text of a value and the values it also shows. -/
structure Display (V : Type) where
  text : V → Text
  alsoShown : List V

/-- `Step.Line.Builder`'s state. -/
structure Builder (V : Type) where
  text : Text := []
  warnings : List Text := []
  shown : List V := []

inductive Op (V : Type) where
  | words (w : Text)
  | shown (v : V) (d : Display V)
  | warning (w : Text)
  | warningShowing (vs : List V) (d : Display V) (write : Text → Text)
  | other

variable {V : Type}

/-- One call on the builder; none where Kotlin throws. -/
def Builder.step (b : Builder V) : Op V → Option (Builder V)
  | .words w => some { b with text := b.text ++ w }
  | .shown v d => some { b with text := b.text ++ d.text v, shown := b.shown ++ v :: d.alsoShown }
  | .warning w => some { b with warnings := b.warnings ++ [w] }
  | .warningShowing vs d write =>
    match vs with
    | [] => none
    | v :: _ =>
      if vs.all (fun u => d.text u == d.text v) && decide (d.text v <:+: write (d.text v)) then
        some { b with warnings := b.warnings ++ [write (d.text v)], shown := b.shown ++ vs ++ d.alsoShown }
      else none
  | .other => some b

/-- The calls of `line { … }` on a builder, in order. -/
def run : Builder V → List (Op V) → Option (Builder V)
  | b, [] => some b
  | b, o :: os => (b.step o).bind (run · os)

/-- A value is shown in a builder: some display wrote, into its text or one of its warnings, the text of the value or of a value it also shows. -/
def ShownIn (b : Builder V) (v : V) : Prop :=
  ∃ (d : Display V) (u : V), (v = u ∨ v ∈ d.alsoShown) ∧ (d.text u <:+: b.text ∨ ∃ w ∈ b.warnings, d.text u <:+: w)

def Inv' (b : Builder V) : Prop := ∀ v ∈ b.shown, ShownIn b v

theorem shownIn_grow (b b' : Builder V) (ht : b.text <:+: b'.text) (hw : ∀ w ∈ b.warnings, w ∈ b'.warnings) (v : V)
    (hv : ShownIn b v) : ShownIn b' v := by
  obtain ⟨d, u, hu, hin | ⟨w, hw', hin⟩⟩ := hv
  · exact ⟨d, u, hu, Or.inl (hin.trans ht)⟩
  · exact ⟨d, u, hu, Or.inr ⟨w, hw w hw', hin⟩⟩

theorem step_inv (b b' : Builder V) (o : Op V) (h : Inv' b) (hs : b.step o = some b') : Inv' b' := by
  cases o with
  | words w =>
    cases hs
    intro v hv
    apply shownIn_grow b _ ?_ ?_ v (h v hv)
    · exact ⟨[], _, rfl⟩
    · exact fun _ m => m
  | shown x d =>
    cases hs
    intro v hv
    rcases List.mem_append.1 hv with hv | hv
    · apply shownIn_grow b _ ?_ ?_ v (h v hv)
      · exact ⟨[], _, rfl⟩
      · exact fun _ m => m
    · exact ⟨d, x, by simpa [eq_comm] using hv, Or.inl ⟨b.text, [], by simp⟩⟩
  | warning w =>
    cases hs
    intro v hv
    apply shownIn_grow b _ ?_ ?_ v (h v hv)
    · exact List.infix_refl _
    · intro w m; simp [m]
  | warningShowing vs d write =>
    match vs, hs with
    | x :: xs, hs =>
      simp only [Builder.step] at hs
      split at hs
      · rename_i hc
        cases hs
        simp only [Bool.and_eq_true, List.all_eq_true, beq_iff_eq, decide_eq_true_eq] at hc
        intro v hv
        rcases List.mem_append.1 hv with hv | hv
        · rcases List.mem_append.1 hv with hv | hv
          · apply shownIn_grow b _ ?_ ?_ v (h v hv)
            · exact List.infix_refl _
            · intro w m; simp [m]
          · exact ⟨d, v, Or.inl rfl, Or.inr ⟨write (d.text x), by simp, by rw [hc.1 v hv]; exact hc.2⟩⟩
        · exact ⟨d, x, Or.inr hv, Or.inr ⟨_, by simp, hc.2⟩⟩
      · cases hs
  | other =>
    cases hs
    exact h

/-- Every value a line built by any calls holds as shown has its text, or the text of the value whose display also shows it, in the line. -/
theorem run_inv : ∀ (b b' : Builder V) (os : List (Op V)), Inv' b → run b os = some b' → Inv' b'
  | b, b', [], h, hs => by cases hs; exact h
  | b, b', o :: os, h, hs => by
    simp only [run] at hs
    cases hb : b.step o with
    | none => rw [hb] at hs; cases hs
    | some c => rw [hb] at hs; exact run_inv c b' os (step_inv b c o h hb) hs

/-- `line { … }`: a new builder has shown nothing, so every line has the property. -/
theorem line_inv (os : List (Op V)) (b : Builder V) (h : run {} os = some b) : Inv' b :=
  run_inv {} b os (fun _ hv => absurd hv (List.not_mem_nil)) h

/-- `noted(note)`: the line's text with the note after it, and the same values. -/
def Builder.noted (b : Builder V) (note : Text) : Builder V := { b with text := b.text ++ note }

theorem noted_inv (b : Builder V) (note : Text) (h : Inv' b) : Inv' (b.noted note) := by
  intro v hv
  apply shownIn_grow b _ ?_ ?_ v (h v hv)
  · exact ⟨[], _, rfl⟩
  · exact fun _ m => m

/-! ## Values left unshown as a `Default` -/

/-- The entries of `enum class Default`. -/
inductive Default where
  | priceLimitZero | minimumZero | recipientSigner | payerRouter | noHook | noHopPrice | permitNoDetails | aaveReferralZero
  | compoundAccountCaller | lidoReferralNone | withdrawalOwnerNoRequest | withdrawalOwnerCaller | noHookData
  deriving DecidableEq

/-- What a `holds` reads of the value and the call. `word` is `peekWord()`, which is never negative; `address` is `peekAddress()`;
`id < 0` for an array or tuple; `itemsEmpty` is `items().isEmpty()`; `firstItemsEmpty` is `items().first().items().isEmpty()`, none
where `first()` throws; `paysSigner` is `call.paysSigner(peekAddress())`; `caller` is `call.caller`; `firstArgEmpty` is
`call.items(0).isEmpty()`; `bytesEmpty` is `peekBytes().isEmpty()`, none where `peekBytes` throws. -/
structure Reads where
  word : Nat
  address : Text
  id : Int
  itemsEmpty : Bool
  firstItemsEmpty : Option Bool
  paysSigner : Bool
  caller : Text
  firstArgEmpty : Bool
  bytesEmpty : Option Bool

/-- Every `Default`, once each. -/
def Default.all : List Default :=
  [.priceLimitZero, .minimumZero, .recipientSigner, .payerRouter, .noHook, .noHopPrice, .permitNoDetails, .aaveReferralZero,
   .compoundAccountCaller, .lidoReferralNone, .withdrawalOwnerNoRequest, .withdrawalOwnerCaller, .noHookData]

theorem Default.mem_all (d : Default) : d ∈ Default.all := by
  cases d <;> simp [Default.all]

theorem Default.all_nodup : Default.all.Nodup := by decide

/-- `ProtocolSteps.NO_ADDRESS`. -/
def noAddress : Text := "0x0000000000000000000000000000000000000000".toList

/-- `BigInteger.signum()` of a number that is never negative. -/
def signum (n : Nat) : Int := if n = 0 then 0 else 1

/-- `holds(call, value)` of each entry; none where it throws. -/
def Default.holds : Default → Reads → Option Bool
  | .priceLimitZero, r => some (signum r.word == 0)
  | .minimumZero, r => some (signum r.word == 0)
  | .recipientSigner, r => some r.paysSigner
  | .payerRouter, r => some (signum r.word == 0)
  | .noHook, r => some (signum r.word == 0)
  | .noHopPrice, r => some (if r.id < 0 then r.itemsEmpty else signum r.word == 0)
  | .permitNoDetails, r => r.firstItemsEmpty
  | .aaveReferralZero, r => some (signum r.word == 0)
  | .compoundAccountCaller, r => some (r.address == r.caller)
  | .lidoReferralNone, r => some (r.address == noAddress)
  | .withdrawalOwnerNoRequest, r => some r.firstArgEmpty
  | .withdrawalOwnerCaller, r => some (r.address == noAddress)
  | .noHookData, r => r.bytesEmpty

/-- The no-effect value of each `Default`, as FS-660 lists it. -/
def Default.spec : Default → Reads → Prop
  | .priceLimitZero, r => r.word = 0
  | .minimumZero, r => r.word = 0
  | .recipientSigner, r => r.paysSigner = true
  | .payerRouter, r => r.word = 0
  | .noHook, r => r.word = 0
  | .noHopPrice, r => if r.id < 0 then r.itemsEmpty = true else r.word = 0
  | .permitNoDetails, r => r.firstItemsEmpty = some true
  | .aaveReferralZero, r => r.word = 0
  | .compoundAccountCaller, r => r.address = r.caller
  | .lidoReferralNone, r => r.address = noAddress
  | .withdrawalOwnerNoRequest, r => r.firstArgEmpty = true
  | .withdrawalOwnerCaller, r => r.address = noAddress
  | .noHookData, r => r.bytesEmpty = some true

theorem signum_eq_zero (n : Nat) : signum n = 0 ↔ n = 0 := by
  unfold signum; split <;> simp_all

/-- Each `holds` is true exactly when the value holds its no-effect value. -/
theorem holds_iff (d : Default) (r : Reads) : d.holds r = some true ↔ d.spec r := by
  cases d <;> simp [Default.holds, Default.spec, signum_eq_zero]

/-- `unshownAsDefault(default, call)`: the Default the value is left as, or none where the `require` throws. `leaveAs` gives every item of
an array or tuple that Default, which `holds` checked for the whole of it. -/
def unshownAsDefault (d : Default) (r : Reads) : Option Default := if d.holds r = some true then some d else none

/-- A value is left unshown as a `Default` only when it holds that Default's no-effect value. -/
theorem unshown_only_when_holds (d d' : Default) (r : Reads) (h : unshownAsDefault d r = some d') : d' = d ∧ d.spec r := by
  unfold unshownAsDefault at h
  split at h
  · rename_i hh
    exact ⟨(Option.some.inj h).symm, (holds_iff d r).1 hh⟩
  · exact absurd h (by simp)

/-! ## The Kotlin the definitions above transcribe -/

def stepKt := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/Step.kt"
def stepLedgerKt := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepLedger.kt"
def protocolStepsKt := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/ProtocolSteps.kt"
def stepCallKt := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepCall.kt"

/-- Each file, the first line of the declaration that holds the piece when the piece is not whole declarations, and the piece: the lines
of the file that a definition above transcribes. Each piece ends at the end of a line. -/
def transcribed : List (String × Option String × String) := [
  (stepKt, none, r#"    class Line private constructor(
"#),
  (stepKt, none, r#"        fun noted(note: String): Line = Line(text + note, warnings, addresses, unreadCommands, shown)
"#),
  (stepKt, none, r#"            private val text = StringBuilder()
            private val warnings = ArrayList<String>()
            private val addresses = ArrayList<String>()
            private val unreadCommands = ArrayList<String>()
            private val shown = ArrayList<StepValue>()
"#),
  (stepKt, none, r#"            fun text(words: String) {
                text.append(words)
            }
"#),
  (stepKt, none, r#"            fun shown(value: StepValue, display: Display.Identifying) {
                text.append(display.text(value))
                shown += value
                shown += display.alsoShown
            }
"#),
  (stepKt, none, r#"            fun warning(warning: String) {
                warnings += warning
            }
"#),
  (stepKt, none, r#"            fun warningShowing(values: List<StepValue>, display: Display.Identifying, write: (String) -> String) {
                val text = display.text(values.first())
                require(values.all { display.text(it) == text }) { "one warning shows values of one text" }
                val warning = write(text)
                require(text in warning) { "the warning holds the text it shows" }
                warnings += warning
                shown += values
                shown += display.alsoShown
            }
"#),
  (stepKt, none, r#"            fun addressRow(address: String) {
                addresses += address
            }
"#),
  (stepKt, none, r#"            fun unreadCommand(command: String) {
                unreadCommands += command
            }
"#),
  (stepKt, none, r#"            internal fun toLine(): Line = Line(text.toString(), warnings.toList(), addresses.toList(), unreadCommands.toList(), shown.toList())
"#),
  (stepKt, none, r#"internal fun line(write: Step.Line.Builder.() -> Unit): Step.Line = Step.Line.Builder().apply(write).toLine()
"#),
  (stepLedgerKt, none, r#"        fun peekWord(): BigInteger = BigInteger(peekHex(), 16)
"#),
  (stepLedgerKt, none, r#"        fun peekAddress(): String = "0x" + peekHex().takeLast(ADDRESS_HEX)
"#),
  (stepLedgerKt, none, r#"        fun unshownAsDefault(default: Default, call: StepCall) {
            require(default.holds(call, this)) { "${default.name} does not hold for this value" }
            leaveAs(default)
        }
"#),
  (stepLedgerKt, none, r#"        private fun leaveAs(default: Default) {
            if (id == NOT_A_VALUE) items.forEach { it.leaveAs(default) } else this.default = default
        }
"#),
  (stepLedgerKt, none, r#"    abstract fun holds(call: StepCall, value: StepValue): Boolean
"#),
  (stepLedgerKt, some "internal enum class Default(val text: String) {", r#"    PRICE_LIMIT_ZERO("Price limit not shown. It is 0, no limit.") {
        override fun holds(call: StepCall, value: StepValue): Boolean = value.peekWord().signum() == 0
    },
"#),
  (stepLedgerKt, some "internal enum class Default(val text: String) {", r#"    MINIMUM_ZERO("Minimum not shown. It is 0, no minimum.") {
        override fun holds(call: StepCall, value: StepValue): Boolean = value.peekWord().signum() == 0
    },
"#),
  (stepLedgerKt, some "internal enum class Default(val text: String) {", r#"    RECIPIENT_SIGNER("Recipient not shown. It is the signing account.") {
        override fun holds(call: StepCall, value: StepValue): Boolean = call.paysSigner(value.peekAddress())
    },
"#),
  (stepLedgerKt, some "internal enum class Default(val text: String) {", r#"    PAYER_ROUTER("Payer not shown. It is the router, which pays from the tokens it holds.") {
        override fun holds(call: StepCall, value: StepValue): Boolean = value.peekWord().signum() == 0
    },
"#),
  (stepLedgerKt, some "internal enum class Default(val text: String) {", r#"    NO_HOOK("Hook not shown. The pool has no hook.") {
        override fun holds(call: StepCall, value: StepValue): Boolean = value.peekWord().signum() == 0
    },
"#),
  (stepLedgerKt, some "internal enum class Default(val text: String) {", r#"    NO_HOP_PRICE("Minimum price per pool not shown. None is set.") {
        override fun holds(call: StepCall, value: StepValue): Boolean =
            if (value.id < 0) value.items().isEmpty() else value.peekWord().signum() == 0
    },
"#),
  (stepLedgerKt, some "internal enum class Default(val text: String) {", r#"    PERMIT_NO_DETAILS("Permit spender not shown. The permit holds no details, so it approves nothing.") {
        override fun holds(call: StepCall, value: StepValue): Boolean = value.items().first().items().isEmpty()
    },
"#),
  (stepLedgerKt, some "internal enum class Default(val text: String) {", r#"    AAVE_REFERRAL_ZERO("Referral code not shown. It is 0, no referral, and it does not change the action.") {
        override fun holds(call: StepCall, value: StepValue): Boolean = value.peekWord().signum() == 0
    },
"#),
  (stepLedgerKt, some "internal enum class Default(val text: String) {", r#"    COMPOUND_ACCOUNT_CALLER("Account not shown. It is the account that calls the market.") {
        override fun holds(call: StepCall, value: StepValue): Boolean = value.peekAddress() == call.caller
    },
"#),
  (stepLedgerKt, some "internal enum class Default(val text: String) {", r#"    LIDO_REFERRAL_NONE("Referral not shown. It is the zero address, no referral, and it does not change the stETH you get.") {
        override fun holds(call: StepCall, value: StepValue): Boolean = value.peekAddress() == ProtocolSteps.NO_ADDRESS
    },
"#),
  (stepLedgerKt, some "internal enum class Default(val text: String) {", r#"    WITHDRAWAL_OWNER_NO_REQUEST("Withdrawal owner not shown. No withdrawal is requested.") {
        override fun holds(call: StepCall, value: StepValue): Boolean = call.items(0).isEmpty()
    },
"#),
  (stepLedgerKt, some "internal enum class Default(val text: String) {", r#"    WITHDRAWAL_OWNER_CALLER("Withdrawal owner not shown. It is the zero address, so the queue makes the account that calls it the owner.") {
        override fun holds(call: StepCall, value: StepValue): Boolean = value.peekAddress() == ProtocolSteps.NO_ADDRESS
    },
"#),
  (stepLedgerKt, some "internal enum class Default(val text: String) {", r#"    NO_HOOK_DATA("Hook data not shown. It is empty, and the pool has no hook.") {
        override fun holds(call: StepCall, value: StepValue): Boolean = value.peekBytes().isEmpty()
    },
"#),
  (stepLedgerKt, none, r#"        fun peekBytes(): ByteArray = checkNotNull(hexBytesOrNull((value as AbiValue.Dynamic).hex)) { "not bytes" }
"#),
  (protocolStepsKt, none, r#"    internal const val NO_ADDRESS = "0x0000000000000000000000000000000000000000"
"#),
  (stepCallKt, none, r#"    fun items(index: Int): List<StepValue> = values[index].items()
"#)]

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

/- Fails the check unless each piece transcribed above occurs exactly once as code in its file, inside the declaration it
transcribes (`pinCheck`, #2328): a change to any of it must change its transcription here, and then the proofs must still go
through. -/
#eval show IO Unit from do
  for (file, within, text) in transcribed do
    match pinCheck file within text (← IO.FS.readFile file) with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/LineShown.lean proves."

/- Fails the check when `StepLedger.kt` overrides `holds` more or fewer times than `Default` has entries (`Default.all`, which
`Default.mem_all` and `Default.all_nodup` prove lists each once): every `Default` entry overrides `holds` once, so an entry added in
Kotlin must be added to `Default` here, with its `holds`, its `spec` and its pin, before the check passes. -/
#eval show IO Unit from do
  let entries := ((← IO.FS.readFile stepLedgerKt).splitOn "override fun holds(").length - 1
  unless entries = Default.all.length do
    throw <| IO.userError s!"StepLedger.kt overrides holds {entries} times, and lean/LineShown.lean models {Default.all.length} Defaults"
