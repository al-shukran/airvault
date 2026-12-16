/-!
# FS-660 property 2: the wording displays `Display.Choice` and `Display.Empty` (#2565)

`Display.Choice` (`chains/evm/signer/.../registry/Display.kt`) shows a word by the text its map `texts` holds for it, and fails (a
describer error, which shows the call as unreadable) for a word the map does not hold. Its `init` requires each value of the map to have
its own text. `Display.Empty` shows its fixed words for the one bytes value it is made for, and fails for any other.

Proved:

- `choice_injective`: for every map whose texts are distinct, which is what the `init` of `Choice` requires, two words that show the
  same text are one word.
- `every_choice_names_each_value_with_its_own_text`: every map the shipped code builds a `Choice` from has distinct texts, so that
  `require` never fails, for every call whose message sender is an address and whatever text the Kotlin expressions it cannot read
  (`.other`) give. A map of one pair has one text; the three of two pairs are `COLLATERAL` ("Use", "Stop using"), `WHOLE_SETTLE`
  (" the router holds", " the router owes") and the payer of a v3 swap (" from " and `callerName`, " from the router"), where
  `callerName` is "you", "Multicall3" or a full address, never "the router" (`callerName_ne_router`).
- The list `sites` is every `Choice` the shipped code makes: the last command of this file pins each site's line, and counts the name
  `Choice` as code in every Kotlin and Java file of `chains/evm/signer/src/main`, which must be the sites and the class itself, so a new
  `Choice` anywhere in that source set fails the check until it is added here and proved.
- `empty_injective`: `Display.Empty` shows its words for one value only, so its domain is that one value and two values that show its
  words are that value.

Trusted, not modelled: Kotlin runs `init` on every construction; `Map.get` gives the text of the pair whose key equals the word, and
`mapOf` keeps one pair per key, the last, so its texts are texts of the pairs it is given; `texts.values.toSet().size == texts.size` holds
exactly when no two values of the map are equal; each site passes a fresh `mapOf` that no other code holds. `Display` is `internal` to
the module `chains/evm/signer`, and no Java in another module names it. `Keys.toChecksumAddress` sets the letter case of an address
(`IsChecksum`, FS-660 Trusted Base), and the message sender of a call is a lowercase address (`CallSteps.describe` lowercases it). No
code writes to the bytes of `Display.Empty.EMPTY_LIST` after it is made. `contentEquals` is equality of the bytes.

Check, from `islands/`: `lean lean/ChoiceText.lean`. Core Lean 4 only (`scripts/ci/run-step.sh` pins the release); no Mathlib.
-/

set_option warningAsError true

abbrev Text := List Char

/-! ## A choice's text names its word -/

/-- `texts[word]` of a `Map<BigInteger, String>`: the text of the pair with that key, or none (Kotlin's `null`). -/
def textOf : List (Nat × Text) → Nat → Option Text
  | [], _ => none
  | (k, v) :: m, a => if a = k then some v else textOf m a

theorem textOf_mem : ∀ (m : List (Nat × Text)) (a : Nat) (t : Text), textOf m a = some t → t ∈ m.map (·.2)
  | [], _, _, h => by simp [textOf] at h
  | (k, v) :: m, a, t, h => by
    unfold textOf at h
    split at h
    · injection h with h; subst h; simp
    · exact List.mem_cons_of_mem _ (textOf_mem m a t h)

/-- `Display.Choice`: when the texts of the map are distinct (its `init`), two words that show one text are one word. -/
theorem choice_injective : ∀ (m : List (Nat × Text)), (m.map (·.2)).Nodup → ∀ a b t, textOf m a = some t → textOf m b = some t → a = b
  | [], _, _, _, _, ha, _ => by simp [textOf] at ha
  | (k, v) :: m, hn, a, b, t, ha, hb => by
    rw [List.map_cons, List.nodup_cons] at hn
    unfold textOf at ha hb
    by_cases h1 : a = k <;> by_cases h2 : b = k
    · exact h1.trans h2.symm
    · rw [ite_eq_left h1] at ha; rw [ite_eq_right h2] at hb
      injection ha with ha; subst ha
      exact absurd (textOf_mem m b _ hb) hn.1
    · rw [ite_eq_right h1] at ha; rw [ite_eq_left h2] at hb
      injection hb with hb; subst hb
      exact absurd (textOf_mem m a _ ha) hn.1
    · rw [ite_eq_right h1] at ha; rw [ite_eq_right h2] at hb
      exact choice_injective m hn.2 a b t ha hb

/-! ## The full address, as `AddressText.lean` has it -/

def chunks : Text → List Text
  | [] => []
  | a :: b :: c :: d :: rest => [a, b, c, d] :: chunks rest
  | [a] => [[a]]
  | [a, b] => [[a, b]]
  | [a, b, c] => [[a, b, c]]

def joinSpace : List Text → Text
  | [] => []
  | [g] => g
  | g :: h :: rest => g ++ ' ' :: joinSpace (h :: rest)

def prefixOf (s : Text) : Text := if s.take 2 = ['0', 'x'] then ['0', 'x'] else []

def groupsOf (s : Text) : List Text := chunks (s.drop (prefixOf s).length)

/-- `AddressGroups.group`. -/
def group (s : Text) : Text := prefixOf s ++ joinSpace (groupsOf s)

theorem joinSpace_filter (gs : List Text) : (joinSpace gs).filter (· != ' ') = (gs.flatten).filter (· != ' ') := by
  induction gs with
  | nil => rfl
  | cons g rest ih =>
    cases rest with
    | nil => simp [joinSpace]
    | cons h t => simp [joinSpace, ih]

theorem chunks_flatten : ∀ s : Text, (chunks s).flatten = s
  | [] => rfl
  | [_] => rfl
  | [_, _] => rfl
  | [_, _, _] => rfl
  | _ :: _ :: _ :: _ :: rest => by simp [chunks, chunks_flatten rest]

theorem take_prefixOf (s : Text) : s.take (prefixOf s).length = prefixOf s := by
  unfold prefixOf
  split
  next h => simpa using h
  next => simp

theorem group_lossless (s : Text) : (group s).filter (· != ' ') = s.filter (· != ' ') := by
  have h1 : (groupsOf s).flatten = s.drop (prefixOf s).length := chunks_flatten _
  have h4 : prefixOf s ++ s.drop (prefixOf s).length = s := by
    have h := List.take_append_drop (prefixOf s).length s
    rwa [take_prefixOf] at h
  unfold group
  rw [List.filter_append, joinSpace_filter, h1, ← List.filter_append, h4]

def hexChars : Text := "0123456789abcdef".toList

def IsAddress (a : Text) : Prop := ∃ h : Text, a = '0' :: 'x' :: h ∧ h.length = 40 ∧ ∀ c ∈ h, c ∈ hexChars

theorem address_chars (a : Text) (h : IsAddress a) (c : Char) (hc : c ∈ a) : c ∈ 'x' :: hexChars := by
  obtain ⟨t, rfl, _, ht⟩ := h
  rcases List.mem_cons.1 hc with rfl | hc
  · decide
  rcases List.mem_cons.1 hc with rfl | hc
  · decide
  · exact List.mem_cons_of_mem _ (ht c hc)

/-- What the checksum of web3j is trusted for (`Keys.toChecksumAddress`, FS-660 Trusted Base): it sets the letter case of an address. -/
def IsChecksum (checksum : Text → Text) : Prop := ∀ a, IsAddress a → (checksum a).map Char.toLower = a

def addressChar (c : Char) : Bool := ('x' :: hexChars).contains c.toLower

section Names

variable (checksum : Text → Text) (hck : IsChecksum checksum) (isMulticall : Text → Bool)

/-- `fullAddress(address)` of `StepCall.kt`. -/
def fullAddress (a : Text) : Text := group (checksum a)

include hck in
theorem fullAddress_no_char (a : Text) (h : IsAddress a) (c : Char) (hc : addressChar c = false) (hs : c ≠ ' ') :
    c ∉ fullAddress checksum a := fun m => by
  have h1 : c ∈ (group (checksum a)).filter (· != ' ') := List.mem_filter.2 ⟨m, by simpa using hs⟩
  rw [group_lossless] at h1
  have h2 : c.toLower ∈ a := by rw [← hck a h]; exact List.mem_map_of_mem (List.mem_filter.1 h1).1
  have h3 : addressChar c = true := by simpa [addressChar] using address_chars a h _ h2
  rw [hc] at h3
  exact absurd h3 (by decide)

/-- `callerName` of `StepCall.kt`, for a call whose signer is `from` and whose message sender is `caller`. `isMulticall` is
`equals(MULTICALL3_ADDRESS, ignoreCase = true)`, of which nothing is assumed. -/
def callerName (from_ caller : Text) : Text :=
  if caller = from_ then "you".toList
  else if isMulticall caller then "Multicall3".toList else fullAddress checksum caller

include hck in
/-- The message sender's name is never "the router". -/
theorem callerName_ne_router (from_ caller : Text) (hc : IsAddress caller) :
    callerName checksum isMulticall from_ caller ≠ "the router".toList := by
  unfold callerName
  split
  · decide
  split
  · decide
  · exact fun e => fullAddress_no_char checksum hck caller hc 't' (by decide) (by decide) (e ▸ (by decide))

end Names

/-! ## Every map a `Choice` is made from -/

/-- The text of one pair of a site's map, as its Kotlin writes it: a string literal, the payer's " from ${c.callerName}", or any other
Kotlin expression, of which nothing is known. -/
inductive Txt where
  | lit (s : String)
  | fromCaller
  | other (kotlin : String)
deriving DecidableEq

def Txt.kotlin : Txt → String
  | .lit s => "\"" ++ s ++ "\""
  | .fromCaller => "\" from ${c.callerName}\""
  | .other k => k

/-- The text a pair shows, for the message sender's name `cn` and the texts `other` gives the expressions it cannot read. -/
def Txt.eval (cn : Text) (other : String → Text) : Txt → Text
  | .lit s => s.toList
  | .fromCaller => " from ".toList ++ cn
  | .other k => other k

/-- A line of the shipped Kotlin that makes a `Choice`: its file, the text before `Display.Choice(mapOf(`, each pair (its key, a
Kotlin expression, and its text), and the text after `))`. -/
structure Site where
  file : String
  before : String
  pairs : List (String × Txt)
  after : String
deriving DecidableEq

def Site.kotlin (s : Site) : String :=
  s.before ++ "Display.Choice(mapOf(" ++ ", ".intercalate (s.pairs.map fun (k, t) => k ++ " to " ++ t.kotlin) ++ "))" ++ s.after ++ "\n"

def registryKt (name : String) : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/" ++ name ++ ".kt"

def collateral : Site :=
  ⟨registryKt "ProtocolSteps", "    private val COLLATERAL = ", [("BigInteger.ONE", .lit "Use"), ("BigInteger.ZERO", .lit "Stop using")], ""⟩

def wholeSettle : Site :=
  ⟨registryKt "RouterEffect", "private val WHOLE_SETTLE = ",
    [("CONTRACT_BALANCE", .lit " the router holds"), ("BigInteger.ZERO", .lit " the router owes")], ""⟩

def payer : Site :=
  ⟨registryKt "RouterEffect", "                shown(payer, ", [("BigInteger.ONE", .fromCaller), ("BigInteger.ZERO", .lit " from the router")], ")"⟩

/-- Every `Choice` the shipped code makes. -/
def sites : List Site := [
  ⟨registryKt "V4SwapSteps", "                shown(command, ", [("command.peekWord()", .lit "No actions")], ")"⟩,
  ⟨registryKt "ProtocolSteps", "    private val RATE = ", [("VARIABLE_RATE", .lit "a variable rate")], ""⟩,
  ⟨registryKt "ProtocolSteps", "    private val ALL = ", [("ContractCall.MAX_UINT256", .lit "all")], ""⟩,
  ⟨registryKt "ProtocolSteps", "    private val ALL_ETH_OWED = ", [("ContractCall.MAX_UINT256", .lit "all ETH owed")], ""⟩,
  ⟨registryKt "ProtocolSteps", "    internal val WHOLE_DEBT = ", [("ContractCall.MAX_UINT256", .lit "the whole debt")], ""⟩,
  collateral,
  ⟨registryKt "ProtocolSteps", "    private val EMODE_OFF = ", [("BigInteger.ZERO", .lit "Turn off")], ""⟩,
  ⟨registryKt "UniversalRouterSteps", "        ", [("type.peekWord()", .other "COMMAND_VERBS.getValue(type.peekWord().toInt())")], ""⟩,
  ⟨registryKt "UniversalRouterSteps", "            shown(part, if (removes) ", [("part.peekWord()", .lit "Remove the approval of ")],
    ") else commandVerb(part))"⟩,
  ⟨registryKt "UniversalRouterSteps", "    private fun numbered(type: StepValue): Display.Identifying = ",
    [("type.peekWord()", .other "hexOf(type.peekWord().toInt())")], ""⟩,
  ⟨registryKt "BulkerSteps", "        ", [("BigInteger(1, name.toByteArray(Charsets.US_ASCII).copyOf(WORD_BYTES))", .other "text")], ""⟩,
  ⟨registryKt "BulkerSteps", "    private val BORROW_BALANCE = ", [("ContractCall.MAX_UINT256", .lit "borrow balance")], ""⟩,
  ⟨registryKt "BulkerSteps", "    private fun all(text: String) = ", [("ContractCall.MAX_UINT256", .other "text")], ""⟩,
  payer,
  ⟨registryKt "RouterEffect", "    shown(parts.action, ", [("parts.action.peekWord()", .other "words")], ")"⟩,
  ⟨registryKt "RouterEffect", "    shown(parts.command, ", [("parts.command.peekWord()", .other "UNISWAP_V4")], ")"⟩,
  ⟨registryKt "RouterEffect", "private val OWED_TO_ROUTER = ", [("BigInteger.ZERO", .lit " owed to the router")], ""⟩,
  ⟨registryKt "RouterEffect", "private val ROUTER_OWES = ", [("BigInteger.ZERO", .lit " the router owes")], ""⟩,
  wholeSettle,
  ⟨registryKt "RouterEffect", "private val NO_LIMIT = ", [("ContractCall.MAX_UINT256", .lit " (no limit)")], ""⟩,
  ⟨registryKt "RouterEffect", "private val ALL = ", [("BigInteger.ZERO", .lit "all ")], ""⟩,
  ⟨registryKt "RouterEffect", "private val ALL_BALANCE = ", [("CONTRACT_BALANCE", .lit "all ")], ""⟩,
  ⟨registryKt "RouterEffect", "private val ALREADY_PAID = ", [("BigInteger.ZERO", .lit " already sent to the Uniswap v2 pool")], ""⟩,
  ⟨registryKt "RouterEffect", "private val PAID_BY = ", [("BigInteger.ONE", .lit "paid by ")], ""⟩,
  ⟨registryKt "RouterEffect", "    if (selector != null) shown(selector, ", [("selector.peekWord()", .other "verb")], ") else text(verb)"⟩,
  ⟨registryKt "CowSteps", "    private val PRE_SIGN = ", [("BigInteger.ONE", .lit "Pre-sign")], ""⟩]

/-- Every site has one pair, or is one of the three maps of two pairs. -/
theorem sites_shapes : ∀ s ∈ sites, s.pairs.length ≤ 1 ∨ s = collateral ∨ s = wholeSettle ∨ s = payer := by decide

theorem nodup_of_length_le_one {α : Type} : ∀ l : List α, l.length ≤ 1 → l.Nodup
  | [], _ => List.nodup_nil
  | [_], _ => by simp
  | _ :: _ :: _, h => by simp at h

/-- The `init` of every `Choice` the shipped code makes passes: each map names each value with its own text, for every call whose message
sender is an address, and whatever texts the expressions Lensly cannot read give. -/
theorem every_choice_names_each_value_with_its_own_text (checksum : Text → Text) (hck : IsChecksum checksum) (isMulticall : Text → Bool)
    (from_ caller : Text) (hc : IsAddress caller) (other : String → Text) :
    ∀ s ∈ sites, (s.pairs.map fun p => p.2.eval (callerName checksum isMulticall from_ caller) other).Nodup := by
  intro s hs
  rcases sites_shapes s hs with h | rfl | rfl | rfl
  · exact nodup_of_length_le_one _ (by rw [List.length_map]; exact h)
  · simp only [collateral, List.map, Txt.eval]; decide
  · simp only [wholeSettle, List.map, Txt.eval]; decide
  · simp only [payer, List.map, Txt.eval, List.nodup_cons, List.mem_cons, List.not_mem_nil, or_false, List.nodup_nil,
      and_true, not_false_eq_true]
    intro e
    exact callerName_ne_router checksum hck isMulticall from_ caller hc (List.append_cancel_left (e.trans (by decide)))

/-! ## `Display.Empty` -/

/-- What `Display.Empty(words, nothing)` shows for the bytes `v`: its words when `v` is `nothing`, and none where `require` throws. -/
def emptyText (words : Text) (nothing v : List Nat) : Option Text := if v = nothing then some words else none

/-- `Display.Empty`: it shows text for one value only, `nothing`, so two values that show its text are that value. -/
theorem empty_injective (words : Text) (nothing a b : List Nat) (t : Text) (ha : emptyText words nothing a = some t)
    (hb : emptyText words nothing b = some t) : a = b := by
  unfold emptyText at ha hb
  split at ha <;> split at hb
  · rename_i h1 h2; exact h1.trans h2.symm
  all_goals cases ha <;> cases hb

/-! ## The Kotlin the definitions above transcribe -/

def displayKt : String := registryKt "Display"
def stepCallKt : String := registryKt "StepCall"

/-- Each file, and the lines of it that a definition above transcribes: the two classes, the message sender's name, and each site. -/
def transcribed : List (String × String) := [
  (displayKt, r#"    class Choice(private val texts: Map<BigInteger, String>) : Identifying {
        init {
            require(texts.isNotEmpty()) { "a choice names at least one value" }
            require(texts.values.none { it.isBlank() }) { "a choice names each value with text" }
            require(texts.values.toSet().size == texts.size) { "a choice names each value with its own text" }
        }

        override fun text(value: StepValue): String = requireNotNull(texts[value.peekWord()]) { "no wording for this value" }
    }
"#),
  (displayKt, r#"    class Empty(private val words: String, private val nothing: ByteArray = ByteArray(0)) : Identifying {
        override fun text(value: StepValue): String {
            require(value.peekBytes().contentEquals(nothing)) { "not empty" }
            return words
        }
"#),
  (stepCallKt, r#"    val callerName: String get() = when {
        caller == from -> "you"
        caller.equals(MULTICALL3_ADDRESS, ignoreCase = true) -> "Multicall3"
        else -> fullAddress(caller)
    }
"#),
  (stepCallKt, "internal fun fullAddress(address: String): String = AddressGroups.group(Keys.toChecksumAddress(address))\n"),
  ("../core/model/src/main/kotlin/app/airvault/core/model/AddressGroups.kt", "    private const val GROUP = 4\n"),
  ("../core/model/src/main/kotlin/app/airvault/core/model/AddressGroups.kt", r#"    fun group(address: String): String {
        val prefix = if (address.startsWith("0x")) "0x" else ""
        return prefix + address.removePrefix(prefix).chunked(GROUP).joinToString(" ")
    }
"#)] ++ sites.map fun s => (s.file, s.kotlin)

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

/-- The declaration that holds each pinned piece that does not start one: the piece's first line, and the declaration's first line. -/
def pinWithin : List (String × String) := []

/- Fails the check unless each piece transcribed above occurs exactly once outside comments in its file, inside the declaration
it transcribes (`pinCheck`, #2328): a change to any of it must change its transcription here, and then its proof must still go
through, and a stray copy in a comment or in another declaration does not satisfy it. -/
#eval show IO Unit from do
  for (file, text) in transcribed do
    let within := pinWithin.lookup (text.splitOn "\n" |>.headD "")
    match pinCheck file within text (← IO.FS.readFile file) with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/ChoiceText.lean proves."

/-- The positions at which the name `name` occurs as code in `t`: as a whole word, outside comments, strings and templates. -/
def nameAt (t : PinText) (name : String) : Nat := Id.run do
  let pat := name.toList.toArray
  let ident (k : Nat) : Bool := (t.chars.getD k ' ').isAlphanum || t.chars.getD k ' ' == '_'
  let mut count := 0
  if pat.size > t.chars.size then return 0
  for i in [0:t.chars.size - pat.size + 1] do
    if (List.range pat.size).all (fun k => t.chars[i + k]! == pat[k]! && t.code[i + k]!) && (i == 0 || !ident (i - 1))
        && !ident (i + pat.size) then
      count := count + 1
  return count

/- Fails unless the name `Choice` occurs as code exactly once per site and once for the class itself in all the Kotlin and Java of
`chains/evm/signer/src/main`, where `Display` is visible: every `Choice` the shipped code makes is a site above. -/
#eval show IO Unit from do
  let files ← System.FilePath.walkDir "../chains/evm/signer/src/main"
  let mut count := 0
  for f in files do
    if f.extension == some "kt" || f.extension == some "java" then
      count := count + nameAt (pinScan (← IO.FS.readFile f)) "Choice"
  unless count == sites.length + 1 do
    throw <| IO.userError s!"chains/evm/signer/src/main names Choice {count} times, not {sites.length + 1} (the class and each site of lean/ChoiceText.lean)"
