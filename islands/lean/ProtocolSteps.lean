/-!
# FS-660: the steps of a Lido withdrawal request, one per amount

`ProtocolSteps` (`chains/evm/signer/src/main/kotlin/app/lensly/core/registry/ProtocolSteps.kt`) reads the calls the candidate entries
approve on the lending, staking and wrapped native coin contracts. One of them, Lido's `requestWithdrawals`, becomes a batch of steps. This
file proves what that batch holds:

- `lidoRequests_length` and `lidoRequests_by_index` (#2564): a `requestWithdrawals` of one amount or more is a batch of one step per
  amount, in order, and step `i` is the line of amount `i` (with the owner's warning on step 0 only).

The last command fails unless `ProtocolSteps.kt` holds the whole entry of `requestWithdrawals` in `LIDO_WITHDRAWALS`, and `Step.kt` holds
`Step.Batch.each`, exactly once outside comments (`pinCheck`, #2328). What a line says is copied, not modelled.

Trusted base, not proved here: the Kotlin semantics of `if` and of `mapIndexed`, which `Step.Batch.each` calls (pinned) and which passes
each item with its index, in order; and `StepCall.items`, which gives the items of a decoded array in ABI order (FS-656).

Check, from `islands/`: `lean lean/ProtocolSteps.lean`. Core Lean 4 only.
-/

set_option warningAsError true

/-! ## A Lido withdrawal request's steps: one step per amount, in order (#2564) -/

/-- `Step.Batch.each(values, describe)`, pinned in Step.kt: `Batch(values.mapIndexed(describe))`, whose item `i` is `describe` of index
`i` and item `i` of `values` (Kotlin's `mapIndexed`, trusted). -/
def each {V S : Type} (values : List V) (describe : Nat → V → S) : List S := values.mapIdx describe

/-- The steps of `requestWithdrawals` in `LIDO_WITHDRAWALS` (`0xd6681042`, pinned whole, `requestText`): `none` for no amounts (its
line "Request no Lido withdrawals"), and otherwise `Step.Batch.each(amounts) { index, amount -> line { … } }`, with `lineOf index amount`
that line, which says the owner's warning only when `index == 0`. `amounts` is `c.items(0)`, the items of the call's first argument. -/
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

/-! ## The Kotlin the model transcribes -/

def kt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/ProtocolSteps.kt"
def stepKt : String := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/Step.kt"

/-- `Step.Batch.each`, which `each` models (#2564). -/
def eachText : String :=
  "            fun each(values: List<StepValue>, describe: (Int, StepValue) -> Step): Batch = Batch(values.mapIndexed(describe))\n"

/-- The entry of `requestWithdrawals`, its lambda included, which `lidoRequests` models. -/
def requestText : String := "\n".intercalate [
  "        \"0xd6681042\" to Known(\"requestWithdrawals(uint256[],address)\") { c ->",
  "            val owner = c.arg(1)",
  "            val amounts = c.items(0)",
  "            // The queue makes its caller the owner of the requests when the owner is the zero address (WithdrawalQueue.sol :130).",
  "            val callerOwns = owner.peekAddress() == NO_ADDRESS",
  "            val ownerAddress = if (callerOwns) c.caller else owner.peekAddress()",
  "            // One step per request. The owner of every request is the same account, so its warning is said once, by the first request.",
  "            val warnings = if (ownerAddress == c.from) emptyList() else listOf(",
  "                \"The withdrawal belongs to ${shortAddress(ownerAddress)}, which claims the ETH, not you\",",
  "            )",
  "            if (amounts.isEmpty()) {",
  "                line {",
  "                    text(\"Request no Lido withdrawals\")",
  "                    owner.unshownAsDefault(Default.WITHDRAWAL_OWNER_NO_REQUEST, c)",
  "                }",
  "            } else {",
  "                if (callerOwns) owner.unshownAsDefault(Default.WITHDRAWAL_OWNER_CALLER, c)",
  "                Step.Batch.each(amounts) { index, amount ->",
  "                    line {",
  "                        text(\"Request a withdrawal of \")",
  "                        shown(amount, Display.Amount(c, LIDO_CONTRACT))",
  "                        text(\" as ETH for \")",
  "                        if (callerOwns) text(c.who(ownerAddress)) else shown(owner, Display.Who(c))",
  "                        if (index == 0) warnings.forEach { warning(it) }",
  "                    }",
  "                }",
  "            }",
  "        },"]

/- Fails unless each piece above occurs exactly once outside comments, inside the declaration it names (`pinCheck`): a change to it must
change the model here, and then the theorems must still go through. -/
#eval show IO Unit from do
  for (file, within, kotlin) in [(kt, some "    private val LIDO_WITHDRAWALS: Map<String, Known> = mapOf(", requestText), (stepKt, none, eachText)] do
    match pinCheck file within kotlin (← IO.FS.readFile file) with
    | .ok () => pure ()
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/ProtocolSteps.lean proves."
