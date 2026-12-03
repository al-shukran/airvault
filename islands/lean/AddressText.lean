/-!
# FS-660: the full address of `fullAddress` (#2452)

`fullAddress` (`chains/evm/signer/.../registry/StepCall.kt`) shows an address in full as `AddressGroups.group`
(`core/model/.../AddressGroups.kt`) writes its EIP-55 checksum: groups of four characters separated by spaces, after a `0x` prefix
that is not counted in the groups, as `0x1a2B 3c4D …`. The checksum is computed by `Keys.toChecksumAddress` (web3j). That is trusted
and not modelled here: it fixes the letter case of the text.

This file transcribes `group` over lists of characters and proves, for every text, that every character of it is shown once and in
order, with only spaces added (`group_lossless`), and that every group has one to four characters and every group but the last has four
(`groupsOf_groups`). Checked `example`s show a real 42-character checksummed address in ten groups, and a short text whose last group is
short. The last command of this file reads the Kotlin files and fails unless each transcribed piece occurs exactly once outside comments,
inside the declaration it transcribes (`pinCheck`, #2328).

FS-660 property 2 (#2565): `Display.FullAddress` shows an address as `fullAddress` writes it, and two addresses never show the same
text (`fullAddress_injective`); `Display.Spender` names a Permit2 spender as `spenderName` does, "the Universal Router" for the router's
own address and any other in full, and two spenders never share a name (`spenderName_injective`). An address here is `peekAddress`:
`0x` and 40 lowercase hex digits (`IsAddress`), as the decoder writes a word with `toHex`. Trusted for these two: what `IsChecksum`
states of `Keys.toChecksumAddress`, that it sets the letter case of an address (FS-660 Trusted Base).

Check, from `islands/`: `lean lean/AddressText.lean`. Core Lean 4 only (`scripts/ci/run-step.sh` pins the release); no Mathlib.
-/

set_option warningAsError true

/-! ## The grouping -/

/-- `chunked(GROUP)` of Kotlin over the characters of a text, with `GROUP` of 4: the groups of four from the front, and the last one
shorter when the length is not a multiple of four. -/
def chunks : List Char → List (List Char)
  | [] => []
  | a :: b :: c :: d :: rest => [a, b, c, d] :: chunks rest
  | [a] => [[a]]
  | [a, b] => [[a, b]]
  | [a, b, c] => [[a, b, c]]

/-- `joinToString(" ")` of Kotlin: a space between each two consecutive groups. -/
def joinSpace : List (List Char) → List Char
  | [] => []
  | [g] => g
  | g :: h :: rest => g ++ ' ' :: joinSpace (h :: rest)

/-- The `0x` prefix that `group` keeps in front: `0x` when the text starts with it, and nothing otherwise. -/
def prefixOf (s : List Char) : List Char :=
  if s.take 2 = ['0', 'x'] then ['0', 'x'] else []

/-- `chunked(GROUP)` of Kotlin over the text after its prefix: the groups that `group` writes. -/
def groupsOf (s : List Char) : List (List Char) :=
  chunks (s.drop (prefixOf s).length)

/-- `AddressGroups.group` of Kotlin: the prefix, then the groups joined by spaces. -/
def group (s : List Char) : List Char :=
  prefixOf s ++ joinSpace (groupsOf s)

/-! ## Every character is shown, in order -/

/-- Joining the groups with spaces and taking the spaces out gives back the characters of the groups, in order. -/
theorem joinSpace_filter (gs : List (List Char)) :
    (joinSpace gs).filter (· != ' ') = (gs.flatten).filter (· != ' ') := by
  induction gs with
  | nil => rfl
  | cons g rest ih =>
    cases rest with
    | nil => simp [joinSpace]
    | cons h t => simp [joinSpace, ih]

/-- Joining the groups of `chunks` gives back the text. -/
theorem chunks_flatten : ∀ s : List Char, (chunks s).flatten = s
  | [] => rfl
  | [_] => rfl
  | [_, _] => rfl
  | [_, _, _] => rfl
  | _ :: _ :: _ :: _ :: rest => by simp [chunks, chunks_flatten rest]

/-- The prefix `group` keeps is the first characters of the text. -/
theorem take_prefixOf (s : List Char) : s.take (prefixOf s).length = prefixOf s := by
  unfold prefixOf
  split
  next h => simpa using h
  next => simp

/-- Removing the spaces from `group s` leaves the characters of `s`, in order: `group` adds only spaces and drops no character. -/
theorem group_lossless (s : List Char) : (group s).filter (· != ' ') = s.filter (· != ' ') := by
  have h1 : (groupsOf s).flatten = s.drop (prefixOf s).length := chunks_flatten _
  have h4 : prefixOf s ++ s.drop (prefixOf s).length = s := by
    have h := List.take_append_drop (prefixOf s).length s
    rwa [take_prefixOf] at h
  unfold group
  rw [List.filter_append, joinSpace_filter, h1, ← List.filter_append, h4]

/-! ## Every group is full but the last -/

/-- Every group has one to four characters, and every group but the last has four: `chunks` cuts a text into full groups and one
short group at its end. -/
theorem chunks_groups : ∀ s : List Char,
    (∀ g ∈ chunks s, 0 < g.length ∧ g.length ≤ 4) ∧ ∀ g ∈ (chunks s).dropLast, g.length = 4
  | [] => by simp [chunks]
  | [_] => by simp [chunks]
  | [_, _] => by simp [chunks]
  | [_, _, _] => by simp [chunks]
  | _ :: _ :: _ :: _ :: rest => by
    obtain ⟨h1, h2⟩ := chunks_groups rest
    simp only [chunks]
    refine ⟨?_, ?_⟩
    · intro g hg
      rcases List.mem_cons.1 hg with rfl | hg
      · simp
      · exact h1 g hg
    · cases hT : chunks rest with
      | nil => simp
      | cons t ts =>
        rw [hT] at h2
        rw [List.dropLast_cons_cons]
        intro g hg
        rcases List.mem_cons.1 hg with rfl | hg
        · simp
        · exact h2 g hg

/-- The groups `group` writes after its prefix: every group has one to four characters, and every group but the last has four. -/
theorem groupsOf_groups (s : List Char) :
    (∀ g ∈ groupsOf s, 0 < g.length ∧ g.length ≤ 4) ∧ ∀ g ∈ (groupsOf s).dropLast, g.length = 4 :=
  chunks_groups (s.drop (prefixOf s).length)

/-! ## Two addresses never show one text (FS-660 property 2, #2565)

`Display.FullAddress` shows an address as `fullAddress` writes it, and `Display.Spender` shows the spender of a Universal Router Permit2
approval as `spenderName` names it: "the Universal Router" for the router's own address, and any other spender in full. The address a
display reads is `peekAddress`: `0x` and the last 40 of the 64 lowercase hex digits the decoder writes for a word with `toHex` (`IsAddress`,
FS-656). -/

/-- The digits of a lowercase hex text. -/
def hexChars : List Char := "0123456789abcdef".toList

/-- A lowercase address: `0x` and 40 lowercase hex digits. -/
def IsAddress (a : List Char) : Prop := ∃ h : List Char, a = '0' :: 'x' :: h ∧ h.length = 40 ∧ ∀ c ∈ h, c ∈ hexChars

/-- Every character of an address is `x` or a lowercase hex digit. -/
theorem address_chars (a : List Char) (h : IsAddress a) (c : Char) (hc : c ∈ a) : c ∈ 'x' :: hexChars := by
  obtain ⟨t, rfl, _, ht⟩ := h
  rcases List.mem_cons.1 hc with rfl | hc
  · decide
  rcases List.mem_cons.1 hc with rfl | hc
  · decide
  · exact List.mem_cons_of_mem _ (ht c hc)

/-- What the checksum of web3j is trusted for (`Keys.toChecksumAddress`, FS-660 Trusted Base): it sets the letter case of an address. -/
def IsChecksum (checksum : List Char → List Char) : Prop := ∀ a, IsAddress a → (checksum a).map Char.toLower = a

/-- A character that lowers to `x` or a lowercase hex digit: the only characters of the checksum of an address. -/
def addressChar (c : Char) : Bool := ('x' :: hexChars).contains c.toLower

section Names

variable (checksum : List Char → List Char) (hck : IsChecksum checksum)

/-- `fullAddress(address)` of `StepCall.kt`: the checksum, grouped. -/
def fullAddress (a : List Char) : List Char := group (checksum a)

include hck in
theorem checksum_no_char (a : List Char) (h : IsAddress a) (c : Char) (hc : addressChar c = false) : c ∉ checksum a := fun m => by
  have h1 : c.toLower ∈ a := by rw [← hck a h]; exact List.mem_map_of_mem m
  have h2 : addressChar c = true := by simpa [addressChar] using address_chars a h _ h1
  rw [hc] at h2
  exact absurd h2 (by decide)

include hck in
/-- `Display.FullAddress`: two addresses never have the same full text. -/
theorem fullAddress_injective (a b : List Char) (ha : IsAddress a) (hb : IsAddress b)
    (h : fullAddress checksum a = fullAddress checksum b) : a = b := by
  have key (x : List Char) (hx : IsAddress x) : (fullAddress checksum x).filter (· != ' ') = checksum x := by
    unfold fullAddress
    rw [group_lossless]
    apply List.filter_eq_self.2
    intro c hc
    have hne : c ≠ ' ' := fun e => checksum_no_char checksum hck x hx ' ' (by decide) (e ▸ hc)
    simpa using hne
  have h2 := key a ha
  rw [h, key b hb] at h2
  rw [← hck a ha, ← hck b hb, h2]

include hck in
/-- A character that is not a space and lowers to no address character is never in a full address. -/
theorem fullAddress_no_char (a : List Char) (h : IsAddress a) (c : Char) (hc : addressChar c = false) (hs : c ≠ ' ') :
    c ∉ fullAddress checksum a := fun m => by
  have h1 : c ∈ (group (checksum a)).filter (· != ' ') := List.mem_filter.2 ⟨m, by simpa using hs⟩
  rw [group_lossless] at h1
  exact checksum_no_char checksum hck a h c hc (List.mem_filter.1 h1).1

/-- The name `spenderName` gives the router's own address. -/
def routerName : String := "the Universal Router"

/-- `spenderName(call, spender)` of `UniversalRouterSteps.kt`, for a call to the contract `contract`. -/
def spenderName (contract spender : List Char) : List Char :=
  if spender = contract then routerName.toList else fullAddress checksum spender

include hck in
/-- `Display.Spender`: two spenders never have the same name, whatever address the call's contract is. -/
theorem spenderName_injective (contract a b : List Char) (ha : IsAddress a) (hb : IsAddress b)
    (h : spenderName checksum contract a = spenderName checksum contract b) : a = b := by
  have hr (x : List Char) (hx : IsAddress x) : fullAddress checksum x ≠ routerName.toList := fun e =>
    fullAddress_no_char checksum hck x hx 'h' (by decide) (by decide) (e ▸ (by decide))
  unfold spenderName at h
  by_cases h1 : a = contract <;> by_cases h2 : b = contract
  · exact h1.trans h2.symm
  · rw [ite_eq_left h1, ite_eq_right h2] at h; exact absurd h.symm (hr b hb)
  · rw [ite_eq_right h1, ite_eq_left h2] at h; exact absurd h (hr a ha)
  · rw [ite_eq_right h1, ite_eq_right h2] at h; exact fullAddress_injective checksum hck a b ha hb h

end Names

/-! ## Checked examples

Each `example` is a checked statement (`decide` fails when it is false), not a printed value. -/

/- The EIP-55 test vector `0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed`: 42 characters, ten groups of four. -/
example : group ("0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed".toList) =
    "0x5aAe b605 3F3E 94C9 b9A0 9f33 6694 35E7 Ef1B eAed".toList := by decide

/- A short text whose last group has two characters. -/
example : group ("0x1a2B3c".toList) = "0x1a2B 3c".toList := by decide

/-! ## The Kotlin the definitions above transcribe -/

/-- Each file, and the lines of it that a definition above transcribes. -/
def transcribed : List (String × String) := [
  ("../core/model/src/main/kotlin/app/airvault/core/model/AddressGroups.kt", "    private const val GROUP = 4
"),
  ("../core/model/src/main/kotlin/app/airvault/core/model/AddressGroups.kt", "    fun group(address: String): String {
        val prefix = if (address.startsWith(\"0x\")) \"0x\" else \"\"
        return prefix + address.removePrefix(prefix).chunked(GROUP).joinToString(\" \")
    }
"),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepCall.kt", "internal fun fullAddress(address: String): String = AddressGroups.group(Keys.toChecksumAddress(address))
"),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepLedger.kt", "        fun peekAddress(): String = \"0x\" + peekHex().takeLast(ADDRESS_HEX)
"),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepLedger.kt", "            const val ADDRESS_HEX = 40
"),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/Display.kt", "    object FullAddress : Identifying {
        override fun text(value: StepValue): String = fullAddress(value.peekAddress())
    }
"),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/Display.kt", "    class Spender(private val call: StepCall) : Identifying {
        override fun text(value: StepValue): String = UniversalRouterSteps.spenderName(call, value.peekAddress())
    }
"),
  ("../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/UniversalRouterSteps.kt", "    internal fun spenderName(call: StepCall, spender: String): String =
        if (spender == call.contract) \"" ++ routerName ++ "\" else fullAddress(spender)
")]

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
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/AddressText.lean proves."
