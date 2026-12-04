/-!
# FS-660 property 2: the names of tokens and accounts and the words of a Uniswap v3 path (#2535)

`Display.Symbol` (`chains/evm/signer/.../registry/Display.kt`) shows a token as `StepCall.symbolOf` names it: the network's native symbol
for the zero address, the registered symbol when `Registry.uniqueSymbol` finds that it names the token alone (exactly one registered token
of the chain has it, and the native coin does not, ignoring case), and otherwise the full address. `Display.V3Path` shows a Uniswap v3 path
as `via` (`SwapRoutes.kt`) writes its route: each pool's two token names and its fee.

Proved, for every registry Kotlin can make, every network it holds and every two addresses: equal names are equal tokens
(`entries_symbolOf_injective`), and two paths that show one text, both read as exact input or both as exact output, are the same bytes
(`entries_v3PathText_injective`). A `Registry` is made of `TokenEntry` and `NetworkEntry` values, and their `init` refuses a symbol that
holds a space (#2547), so every registry has `Registry.Plain` (`Entries.plain`). Of the raw model, for any symbols: two tokens share a name
only when they are one token, or when the name is a symbol that holds a space (`symbolOf_same`).

Proved of the account displays, for every call whose signer and message sender are addresses and every two addresses, whatever
`MULTICALL3_ADDRESS` is:
- `Display.Who` names two accounts alike only when they are one (`who_injective`);
- `Display.RecipientName` and `Display.Destination` name two recipients alike exactly when `paid` gives one account for both
  (`recipientName_same`, `destination_same`);
- `paysSigner` is true exactly when `paid` gives the signer, which is when there is no destination text (`paysSigner_iff`).

The checked `example`s show why `init` must refuse a space: a registry without that check could name two tokens, or two paths, alike.

Trusted, not modelled: `Keys.toChecksumAddress` sets the letter case of an address (`IsChecksum`, FS-660 Trusted Base); `lowercase()`
leaves a lowercase address as it is and `equals(ignoreCase = true)` holds of a text and itself (`Casing`, nothing else is assumed of either);
`associateBy` over entries that `init` refuses when two share a key, `groupingBy().eachCount()`, `zipWithNext`, `joinToString` and
`reversed` of the Kotlin standard library are the list functions below; Kotlin runs a class's `init` on every construction, the
kotlinx.serialization decoder and `copy` included. A token address is `0x` and 40 lowercase hex digits (`IsAddress`):
of `peekAddress`, as the decoder writes a word by `toHex`, and proved of `addressAt` (`addressText_isAddress`).

Check, from `islands/`: `lean lean/TokenText.lean`. Core Lean 4 only (`scripts/ci/run-step.sh` pins the release); no Mathlib.
-/

set_option warningAsError true

/-! ## Text -/

abbrev Text := List Char

/-- The digits of a lowercase hex text. -/
def hexChars : Text := "0123456789abcdef".toList

/-- A lowercase address: `0x` and 40 lowercase hex digits. -/
def IsAddress (a : Text) : Prop := ∃ h : Text, a = '0' :: 'x' :: h ∧ h.length = 40 ∧ ∀ c ∈ h, c ∈ hexChars

theorem address_length (a : Text) (h : IsAddress a) : a.length = 42 := by
  obtain ⟨t, rfl, hl, _⟩ := h
  simp [hl]

/-- Every character of an address is `x` or a lowercase hex digit. -/
theorem address_chars (a : Text) (h : IsAddress a) (c : Char) (hc : c ∈ a) : c ∈ 'x' :: hexChars := by
  obtain ⟨t, rfl, _, ht⟩ := h
  rcases List.mem_cons.1 hc with rfl | hc
  · decide
  rcases List.mem_cons.1 hc with rfl | hc
  · decide
  · exact List.mem_cons_of_mem _ (ht c hc)

/-! ## The full address (`AddressText.lean` proves the grouping; the definitions are copied here) -/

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

theorem chunks_ne_nil : ∀ s : Text, s ≠ [] → chunks s ≠ []
  | [], h => absurd rfl h
  | [_], _ => by simp [chunks]
  | [_, _], _ => by simp [chunks]
  | [_, _, _], _ => by simp [chunks]
  | _ :: _ :: _ :: _ :: _, _ => by simp [chunks]

/-- A text of more than four characters is written in more than one group, so with a space. -/
theorem space_mem_joinSpace_chunks : ∀ s : Text, 4 < s.length → ' ' ∈ joinSpace (chunks s)
  | a :: b :: c :: d :: e :: rest, _ => by
    have hne : chunks (e :: rest) ≠ [] := chunks_ne_nil _ (by simp)
    cases hc : chunks (e :: rest) with
    | nil => exact absurd hc hne
    | cons g gs => simp [chunks, hc, joinSpace]
  | [], h => by simp at h
  | [_], h => by simp at h
  | [_, _], h => by simp at h
  | [_, _, _], h => by simp at h
  | [_, _, _, _], h => by simp at h

theorem space_mem_group (s : Text) (h : 6 < s.length) : ' ' ∈ group s := by
  unfold group groupsOf
  apply List.mem_append_right
  apply space_mem_joinSpace_chunks
  have hp : (prefixOf s).length ≤ 2 := by unfold prefixOf; split <;> simp
  rw [List.length_drop]
  omega

/-- Groups that end in a character other than a space, joined, end in one. -/
theorem joinSpace_last : ∀ gs : List Text, gs ≠ [] → (∀ g ∈ gs, g ≠ [] ∧ ' ' ∉ g) → ∀ p, joinSpace gs ≠ p ++ [' ']
  | [], h, _, _ => absurd rfl h
  | [g], _, hg, p => fun e => by
    have : ' ' ∈ g := by
      have e' : g = p ++ [' '] := e
      rw [e']; simp
    exact (hg g (by simp)).2 this
  | g :: h :: rest, _, hg, p => fun e => by
    have ih := joinSpace_last (h :: rest) (by simp) (fun x hx => hg x (List.mem_cons_of_mem _ hx))
    have hne : joinSpace (h :: rest) ≠ [] := by
      have hh := (hg h (by simp)).1
      cases rest with
      | nil => exact hh
      | cons k t => simp [joinSpace]
    have e1 : g ++ ' ' :: joinSpace (h :: rest) = p ++ [' '] := e
    have e2 := congrArg List.getLast? e1
    have e3 : (joinSpace (h :: rest)).getLast? = some ' ' := by
      rw [List.getLast?_append, List.getLast?_append] at e2
      simp only [List.getLast?_singleton, Option.some_or] at e2
      cases hj : joinSpace (h :: rest) with
      | nil => exact absurd hj hne
      | cons c cs =>
        rw [hj, List.getLast?_cons_cons] at e2
        cases hl : (c :: cs).getLast? with
        | none => simp at hl
        | some v => rw [hl] at e2; simpa using e2
    obtain ⟨q, hq⟩ := List.getLast?_eq_some_iff.1 e3
    exact ih q hq

theorem chunks_pieces : ∀ s : Text, ' ' ∉ s → ∀ g ∈ chunks s, g ≠ [] ∧ ' ' ∉ g
  | [], _, _, hg => by simp [chunks] at hg
  | [a], h, g, hg => by simp [chunks] at hg; subst hg; exact ⟨by simp, h⟩
  | [a, b], h, g, hg => by simp [chunks] at hg; subst hg; exact ⟨by simp, h⟩
  | [a, b, c], h, g, hg => by simp [chunks] at hg; subst hg; exact ⟨by simp, h⟩
  | a :: b :: c :: d :: rest, h, g, hg => by
    simp only [chunks, List.mem_cons] at hg
    simp only [List.mem_cons, not_or] at h
    rcases hg with rfl | hg
    · exact ⟨by simp, by simp [h.1, h.2.1, h.2.2.1, h.2.2.2.1]⟩
    · exact chunks_pieces rest h.2.2.2.2 g hg

theorem group_no_trailing_space (s : Text) (h : 2 < s.length) (hs : ' ' ∉ s) (p : Text) : group s ≠ p ++ [' '] := by
  intro e
  have hne : groupsOf s ≠ [] := by
    unfold groupsOf
    apply chunks_ne_nil
    have hp : (prefixOf s).length ≤ 2 := by unfold prefixOf; split <;> simp
    intro hn
    have := congrArg List.length hn
    rw [List.length_drop] at this
    simp at this
    omega
  have hp := chunks_pieces (s.drop (prefixOf s).length) (fun m => hs (List.mem_of_mem_drop m))
  have hl : (group s).getLast? = some ' ' := by rw [e]; simp
  unfold group at hl
  rw [List.getLast?_append] at hl
  cases hj : (joinSpace (groupsOf s)).getLast? with
  | none =>
    rw [List.getLast?_eq_none_iff] at hj
    cases hg : groupsOf s with
    | nil => exact hne hg
    | cons g gs =>
      rw [hg] at hj
      have hgne := (hp g (by unfold groupsOf at hg; rw [hg]; simp)).1
      cases gs with
      | nil => exact hgne hj
      | cons k t => simp [joinSpace] at hj
  | some v =>
    rw [hj] at hl
    simp at hl
    subst hl
    obtain ⟨q, hq⟩ := List.getLast?_eq_some_iff.1 hj
    exact joinSpace_last _ hne hp q hq

/-! ## Names -/

/-- What the checksum of web3j is trusted for (`Keys.toChecksumAddress`, FS-660 Trusted Base): it sets the letter case of an address. -/
def IsChecksum (checksum : Text → Text) : Prop := ∀ a, IsAddress a → (checksum a).map Char.toLower = a

section Names

variable (checksum : Text → Text) (hck : IsChecksum checksum)

/-- `fullAddress` of `StepCall.kt`. -/
def fullAddress (a : Text) : Text := group (checksum a)

/-- A character of the checksum of an address lowers to one of an address. -/
def addressChar (c : Char) : Bool := ('x' :: hexChars).contains c.toLower

include hck in
theorem checksum_char (a : Text) (h : IsAddress a) (c : Char) (hc : c ∈ checksum a) : addressChar c = true := by
  have : c.toLower ∈ a := by rw [← hck a h]; exact List.mem_map_of_mem hc
  have := address_chars a h _ this
  simpa [addressChar] using this

include hck in
theorem checksum_no_char (a : Text) (h : IsAddress a) (c : Char) (hc : addressChar c = false) : c ∉ checksum a := fun m => by
  have := checksum_char checksum hck a h c m
  rw [hc] at this
  exact absurd this (by decide)

include hck in
theorem checksum_length (a : Text) (h : IsAddress a) : (checksum a).length = 42 := by
  have := congrArg List.length (hck a h)
  rw [List.length_map, address_length a h] at this
  exact this

include hck in
/-- Two addresses never have the same full text. -/
theorem fullAddress_injective (a b : Text) (ha : IsAddress a) (hb : IsAddress b) (h : fullAddress checksum a = fullAddress checksum b) :
    a = b := by
  have key (x : Text) (hx : IsAddress x) : (fullAddress checksum x).filter (· != ' ') = checksum x := by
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
theorem space_mem_fullAddress (a : Text) (h : IsAddress a) : ' ' ∈ fullAddress checksum a :=
  space_mem_group _ (by rw [checksum_length checksum hck a h]; decide)

include hck in
theorem fullAddress_no_char (a : Text) (h : IsAddress a) (c : Char) (hc : addressChar c = false) (hs : c ≠ ' ') :
    c ∉ fullAddress checksum a := fun m => by
  have h1 : c ∈ (group (checksum a)).filter (· != ' ') := List.mem_filter.2 ⟨m, by simpa using hs⟩
  rw [group_lossless] at h1
  exact checksum_no_char checksum hck a h c hc (List.mem_filter.1 h1).1

/-! ## The registry -/

structure Token where
  chain : Nat
  contract : Text
  symbol : Text

structure Network where
  chain : Nat
  nativeSymbol : Text

/-- The string functions of Kotlin that the registry uses, as the proof needs them: `lowercase()` leaves a lowercase address as it is,
and `equals(ignoreCase = true)` accepts a text and itself. -/
structure Casing where
  lower : Text → Text
  same : Text → Text → Bool
  lower_address : ∀ a, IsAddress a → lower a = a
  same_refl : ∀ s, same s s = true

structure Registry where
  networks : List Network
  tokens : List Token

/-- `networksById[chain]`. -/
def Registry.network (r : Registry) (chain : Nat) : Option Network := r.networks.find? (fun n => n.chain == chain)

/-- `token(chain, contract)`. -/
def Registry.token (r : Registry) (k : Casing) (chain : Nat) (contract : Text) : Option Token :=
  r.tokens.find? (fun t => t.chain == chain && t.contract == k.lower contract)

/-- `symbolCounts[chain to symbol.lowercase()]`. -/
def Registry.symbolCount (r : Registry) (k : Casing) (chain : Nat) (symbol : Text) : Nat :=
  (r.tokens.filter (fun t => t.chain == chain && k.lower t.symbol == k.lower symbol)).length

/-- `uniqueSymbol(chain, contract)`. -/
def Registry.uniqueSymbol (r : Registry) (k : Casing) (chain : Nat) (contract : Text) : Option Text :=
  match r.token k chain contract with
  | none => none
  | some t =>
    let native := (r.network chain).map (·.nativeSymbol)
    if r.symbolCount k chain t.symbol == 1 && !(native.any (k.same t.symbol)) then some t.symbol else none

/-- The zero address, `NATIVE_COIN`. -/
def nativeCoin : Text := "0x0000000000000000000000000000000000000000".toList

/-- `symbolOf(token)` of a call on the network `n`. -/
def symbolOf (r : Registry) (k : Casing) (n : Network) (token : Text) : Text :=
  if token = nativeCoin then n.nativeSymbol else (r.uniqueSymbol k n.chain token).getD (fullAddress checksum token)

theorem two_members {α : Type} [DecidableEq α] : ∀ (l : List α) (a b : α), a ∈ l → b ∈ l → a ≠ b → 2 ≤ l.length
  | [], _, _, ha, _, _ => by simp at ha
  | [x], a, b, ha, hb, hne => by simp at ha hb; exact absurd (ha.trans hb.symm) hne
  | _ :: _ :: _, _, _, _, _, _ => by simp

deriving instance DecidableEq for Token

theorem uniqueSymbol_some (r : Registry) (k : Casing) (chain : Nat) (a s : Text) (h : r.uniqueSymbol k chain a = some s) :
    ∃ t ∈ r.tokens, t.chain = chain ∧ t.contract = k.lower a ∧ t.symbol = s ∧ r.symbolCount k chain s = 1 ∧
      ∀ n, r.network chain = some n → k.same s n.nativeSymbol = false := by
  unfold Registry.uniqueSymbol at h
  split at h
  · exact absurd h (by simp)
  · rename_i t ht
    have hp := List.find?_some ht
    simp only [Bool.and_eq_true, beq_iff_eq] at hp
    simp only at h
    split at h
    · rename_i hc
      simp only [Bool.and_eq_true, beq_iff_eq, Bool.not_eq_true'] at hc
      have hs := Option.some.inj h
      subst hs
      refine ⟨t, List.mem_of_find?_eq_some ht, hp.1, hp.2, rfl, hc.1, fun n hn => ?_⟩
      have := hc.2
      rw [hn] at this
      simpa using this
    · exact absurd h (by simp)

/-- The registered symbol that names a token alone is the symbol of no other token of the chain. -/
theorem uniqueSymbol_injective (r : Registry) (k : Casing) (chain : Nat) (a b s : Text) (ha : IsAddress a) (hb : IsAddress b)
    (h1 : r.uniqueSymbol k chain a = some s) (h2 : r.uniqueSymbol k chain b = some s) : a = b := by
  obtain ⟨t, ht, htc, hta, hts, hcount, _⟩ := uniqueSymbol_some r k chain a s h1
  obtain ⟨u, hu, huc, hua, hus, _, _⟩ := uniqueSymbol_some r k chain b s h2
  rw [k.lower_address a ha] at hta
  rw [k.lower_address b hb] at hua
  by_cases hne : t = u
  · rw [← hta, ← hua, hne]
  · exfalso
    have hm (x : Token) (hx : x ∈ r.tokens) (hxc : x.chain = chain) (hxs : x.symbol = s) :
        x ∈ r.tokens.filter (fun t => t.chain == chain && k.lower t.symbol == k.lower s) :=
      List.mem_filter.2 ⟨hx, by simp [hxc, hxs]⟩
    have := two_members _ t u (hm t ht htc hts) (hm u hu huc hus) hne
    unfold Registry.symbolCount at hcount
    omega

/-- Every symbol the registry holds, of a token or of a network's native coin, has no space. -/
def Registry.Plain (r : Registry) : Prop := (∀ t ∈ r.tokens, ' ' ∉ t.symbol) ∧ ∀ n ∈ r.networks, ' ' ∉ n.nativeSymbol

/-- The network of a call is the registry's network for its chain (`CallSteps.describe`). -/
def Registry.Holds (r : Registry) (n : Network) : Prop := r.network n.chain = some n

theorem native_mem (r : Registry) (n : Network) (h : r.Holds n) : n ∈ r.networks := List.mem_of_find?_eq_some h

include hck in
/-- Two tokens share a name only when they are one token, or when the name is a symbol that holds a space. No assumption on the symbols. -/
theorem symbolOf_same (r : Registry) (k : Casing) (n : Network) (hn : r.Holds n) (a b : Text) (ha : IsAddress a) (hb : IsAddress b)
    (h : symbolOf checksum r k n a = symbolOf checksum r k n b) :
    a = b ∨ (' ' ∈ symbolOf checksum r k n a ∧
      ((∃ t ∈ r.tokens, t.symbol = symbolOf checksum r k n a) ∨ n.nativeSymbol = symbolOf checksum r k n a)) := by
  have hfull (x : Text) (hx : IsAddress x) := space_mem_fullAddress checksum hck x hx
  have named (x s : Text) (hx : r.uniqueSymbol k n.chain x = some s) :
      (∃ t ∈ r.tokens, t.symbol = s) ∧ s ≠ n.nativeSymbol := by
    obtain ⟨t, ht, _, _, hts, _, hnat⟩ := uniqueSymbol_some r k n.chain x s hx
    refine ⟨⟨t, ht, hts⟩, fun e => ?_⟩
    have := hnat n hn
    rw [e, k.same_refl] at this
    exact absurd this (by decide)
  by_cases h1 : a = nativeCoin <;> by_cases h2 : b = nativeCoin
  · exact Or.inl (h1.trans h2.symm)
  · simp only [symbolOf, h1, h2, ite_true, ite_false] at h ⊢
    cases hu : r.uniqueSymbol k n.chain b with
    | some s =>
      rw [hu] at h
      exact absurd h.symm (named b s hu).2
    | none =>
      rw [hu] at h
      simp only [Option.getD_none] at h
      exact Or.inr ⟨h ▸ hfull b hb, Or.inr trivial⟩
  · simp only [symbolOf, h1, h2, ite_true, ite_false] at h ⊢
    cases hu : r.uniqueSymbol k n.chain a with
    | some s =>
      rw [hu] at h
      exact absurd h (named a s hu).2
    | none =>
      rw [hu] at h
      simp only [Option.getD_none] at h ⊢
      exact Or.inr ⟨hfull a ha, Or.inr h.symm⟩
  · simp only [symbolOf, h1, h2, ite_false] at h ⊢
    cases hu : r.uniqueSymbol k n.chain a with
    | some s =>
      cases hv : r.uniqueSymbol k n.chain b with
      | some t =>
        rw [hu, hv] at h
        simp only [Option.getD_some] at h
        subst h
        exact Or.inl (uniqueSymbol_injective r k n.chain a b s ha hb hu hv)
      | none =>
        rw [hu, hv] at h
        simp only [Option.getD_some, Option.getD_none] at h ⊢
        exact Or.inr ⟨h ▸ hfull b hb, Or.inl (named a s hu).1⟩
    | none =>
      cases hv : r.uniqueSymbol k n.chain b with
      | some t =>
        rw [hu, hv] at h
        simp only [Option.getD_some, Option.getD_none] at h ⊢
        exact Or.inr ⟨hfull a ha, Or.inl (h ▸ (named b t hv).1)⟩
      | none =>
        rw [hu, hv] at h
        simp only [Option.getD_none] at h
        exact Or.inl (fullAddress_injective checksum hck a b ha hb h)

include hck in
/-- Two tokens of a registry whose symbols hold no space never share a name. -/
theorem symbolOf_injective (r : Registry) (k : Casing) (n : Network) (hn : r.Holds n) (hp : r.Plain) (a b : Text) (ha : IsAddress a)
    (hb : IsAddress b) (h : symbolOf checksum r k n a = symbolOf checksum r k n b) : a = b := by
  rcases symbolOf_same checksum hck r k n hn a b ha hb h with e | ⟨hs, ⟨t, ht, e⟩ | e⟩
  · exact e
  · exact absurd (e ▸ hs) (hp.1 t ht)
  · exact absurd (e ▸ hs) (hp.2 n (native_mem r n hn))

end Names

/-! ## The fee of a pool (`Amounts.lean` proves `trimmedText`; the definitions are copied here) -/

/-- The character of a decimal digit `d < 10`. -/
def digitChar (d : Nat) : Char := Char.ofNat (48 + d)

/-- The digit a reader reads from a character. -/
def digitVal (c : Char) : Nat := c.toNat - 48

theorem digitVal_digitChar : ∀ d, d < 10 → digitVal (digitChar d) = d := by decide

theorem digitChar_ne_dot : ∀ d, d < 10 → digitChar d ≠ '.' := by decide

theorem digitChar_ne_minus : ∀ d, d < 10 → digitChar d ≠ '-' := by decide

/-- `BigInteger.toString()` of `n ≥ 0`: its decimal digits, most significant first, with no leading zero. -/
def dec (n : Nat) : List Char :=
  if n < 10 then [digitChar n] else dec (n / 10) ++ [digitChar (n % 10)]
termination_by n
decreasing_by omega

/-- A reader's value of a run of decimal digits. -/
def val (l : List Char) : Nat := l.foldl (fun acc c => acc * 10 + digitVal c) 0

theorem foldl_val_append (a : Nat) (l : List Char) (c : Char) :
    (l ++ [c]).foldl (fun acc c => acc * 10 + digitVal c) a = l.foldl (fun acc c => acc * 10 + digitVal c) a * 10 + digitVal c := by
  simp [List.foldl_append]

theorem val_dec (n : Nat) : val (dec n) = n := by
  induction n using dec.induct with
  | case1 n h =>
    unfold dec val
    simp [h, digitVal_digitChar n h]
  | case2 n h ih =>
    unfold val at *
    rw [dec, ite_eq_right h, foldl_val_append, ih, digitVal_digitChar _ (Nat.mod_lt _ (by decide))]
    omega

theorem dec_no_dot (n : Nat) : '.' ∉ dec n := by
  induction n using dec.induct with
  | case1 n h =>
    rw [dec, ite_eq_left h]
    simpa [eq_comm] using digitChar_ne_dot n h
  | case2 n h ih =>
    rw [dec, ite_eq_right h]
    simp only [List.mem_append, List.mem_singleton, not_or]
    exact ⟨ih, fun e => digitChar_ne_dot _ (Nat.mod_lt _ (by decide)) e.symm⟩

theorem dec_no_minus (n : Nat) : '-' ∉ dec n := by
  induction n using dec.induct with
  | case1 n h =>
    rw [dec, ite_eq_left h]
    simpa [eq_comm] using digitChar_ne_minus n h
  | case2 n h ih =>
    rw [dec, ite_eq_right h]
    simp only [List.mem_append, List.mem_singleton, not_or]
    exact ⟨ih, fun e => digitChar_ne_minus _ (Nat.mod_lt _ (by decide)) e.symm⟩

/-- A number below `10^d`, for `d ≥ 1`, has at most `d` digits. -/
theorem dec_length_le (n : Nat) : ∀ d, 1 ≤ d → n < 10 ^ d → (dec n).length ≤ d := by
  induction n using dec.induct with
  | case1 n h =>
    intro d hd _
    rw [dec, ite_eq_left h]
    simpa using hd
  | case2 n h ih =>
    intro d _ hn
    rw [dec, ite_eq_right h]
    match d with
    | 0 => simp at hn; omega
    | 1 => simp at hn; omega
    | e + 2 =>
      have hq : n / 10 < 10 ^ (e + 1) := by
        rw [Nat.div_lt_iff_lt_mul (by decide)]
        simpa [Nat.pow_succ] using hn
      have := ih (e + 1) (by omega) hq
      simp
      omega

/-! ## Zeros in front -/

/-- `padStart(d, '0')`: zeros in front up to length `d`. A text already that long is unchanged. -/
def pad (d : Nat) (l : List Char) : List Char := List.replicate (d - l.length) '0' ++ l

theorem foldl_val_zeros (k : Nat) : (List.replicate k '0').foldl (fun acc c => acc * 10 + digitVal c) 0 = 0 := by
  induction k with
  | zero => rfl
  | succ k ih =>
    rw [List.replicate_succ', List.foldl_append, ih]
    decide

theorem val_pad (d : Nat) (l : List Char) : val (pad d l) = val l := by
  unfold val pad
  rw [List.foldl_append, foldl_val_zeros]

theorem pad_length (d : Nat) (l : List Char) (h : l.length ≤ d) : (pad d l).length = d := by
  simp [pad]
  omega

theorem pad_no_dot (d : Nat) (l : List Char) (h : '.' ∉ l) : '.' ∉ pad d l := by
  simp only [pad, List.mem_append, not_or]
  exact ⟨fun hm => by simp [List.mem_replicate] at hm, h⟩

theorem pad_no_minus (d : Nat) (l : List Char) (h : '-' ∉ l) : '-' ∉ pad d l := by
  simp only [pad, List.mem_append, not_or]
  exact ⟨fun hm => by simp [List.mem_replicate] at hm, h⟩

/-- The text without its trailing zeros: `trimEnd('0')` of `trimmedText` in `Review.kt`. -/
def trimZeros (l : List Char) : List Char := (l.reverse.dropWhile (fun c => c == '0')).reverse

/-- `v ≥ 0` base units at `d` places with no trailing zeros: `trimmedText` for a number that is not negative. With no non-zero
place there is no point. -/
def trimmedUnsigned (d v : Nat) : List Char :=
  if v % 10 ^ d = 0 then dec (v / 10 ^ d) else dec (v / 10 ^ d) ++ ['.'] ++ trimZeros (pad d (dec (v % 10 ^ d)))

/-- The zeros that `trimEnd('0')` removes come last: the text is its trimmed text followed by zeros. -/
theorem trimZeros_decomp (l : List Char) : ∃ k, l = trimZeros l ++ List.replicate k '0' := by
  have hsplit := List.takeWhile_append_dropWhile (p := fun c : Char => c == '0') (l := l.reverse)
  have hl : l = (l.reverse.dropWhile fun c => c == '0').reverse ++ (l.reverse.takeWhile fun c => c == '0').reverse := by
    rw [← List.reverse_append, hsplit, List.reverse_reverse]
  have hz : ∀ c ∈ (l.reverse.takeWhile fun c => c == '0').reverse, c = '0' := by
    intro c hc
    rw [List.mem_reverse] at hc
    have hall := List.all_takeWhile (p := fun c : Char => c == '0') (l := l.reverse)
    exact beq_iff_eq.mp (List.all_eq_true.mp hall c hc)
  have hrep := List.eq_replicate_of_mem hz
  rw [List.length_reverse] at hrep
  refine ⟨(l.reverse.takeWhile fun c => c == '0').length, ?_⟩
  rw [hrep] at hl
  exact hl

theorem trimZeros_no_minus (l : List Char) (h : '-' ∉ l) : '-' ∉ trimZeros l := by
  intro hm
  apply h
  obtain ⟨k, hk⟩ := trimZeros_decomp l
  rw [hk]
  exact List.mem_append_left _ hm

theorem val_append_replicate (A : List Char) (k : Nat) : val (A ++ List.replicate k '0') = val A * 10 ^ k := by
  induction k with
  | zero => simp [val]
  | succ k ih =>
    have h0 : digitVal '0' = 0 := rfl
    rw [List.replicate_succ', ← List.append_assoc]
    unfold val at ih ⊢
    rw [foldl_val_append, ih, h0, Nat.add_zero, Nat.pow_succ, Nat.mul_assoc]

/-- The text before the first `.`, and the text after it, or nothing when the text has no `.`. -/
def splitDot : List Char → Option (List Char × List Char)
  | [] => none
  | c :: cs => if c = '.' then some ([], cs) else (splitDot cs).map (fun p => (c :: p.1, p.2))

theorem splitDot_append (a b : List Char) (h : '.' ∉ a) : splitDot (a ++ '.' :: b) = some (a, b) := by
  induction a with
  | nil => simp [splitDot]
  | cons c cs ih =>
    have hc : c ≠ '.' := fun e => h (by simp [e])
    have hcs : '.' ∉ cs := fun m => h (List.mem_cons_of_mem _ m)
    simp [splitDot, hc, ih hcs]

/-- Text with no point has nothing to split at. -/
theorem splitDot_none (l : List Char) (h : '.' ∉ l) : splitDot l = none := by
  induction l with
  | nil => rfl
  | cons c cs ih =>
    have hc : c ≠ '.' := fun e => h (by simp [e])
    simp [splitDot, hc, ih (fun m => h (List.mem_cons_of_mem _ m))]

/-- The number of base units a reader reads at `d` places: whole units, then each place after the point worth a tenth of the one
before it. The places after the point may be fewer than `d` (a missing place is a zero), never more. -/
def readUnsigned (d : Nat) (s : List Char) : Option Nat :=
  match splitDot s with
  | none => some (val s * 10 ^ d)
  | some (whole, part) => if part.length ≤ d then some (val whole * 10 ^ d + val part * 10 ^ (d - part.length)) else none

theorem readUnsigned_trimmedUnsigned (d v : Nat) : readUnsigned d (trimmedUnsigned d v) = some v := by
  unfold trimmedUnsigned readUnsigned
  by_cases hr : v % 10 ^ d = 0
  · have hv : v = v / 10 ^ d * 10 ^ d := by
      have h := Nat.div_add_mod v (10 ^ d)
      rw [hr, Nat.add_zero, Nat.mul_comm] at h
      exact h.symm
    rw [ite_eq_left hr, splitDot_none _ (dec_no_dot _), val_dec]
    exact congrArg some hv.symm
  · have hpos : 1 ≤ d := Nat.pos_of_ne_zero fun h => hr (by rw [h, Nat.pow_zero, Nat.mod_one])
    have hlt : v % 10 ^ d < 10 ^ d := Nat.mod_lt _ (Nat.pow_pos (by decide : 0 < 10))
    have hlen := pad_length d _ (dec_length_le _ d hpos hlt)
    obtain ⟨k, hk⟩ := trimZeros_decomp (pad d (dec (v % 10 ^ d)))
    have hval : val (trimZeros (pad d (dec (v % 10 ^ d)))) * 10 ^ k = v % 10 ^ d := by
      have h := congrArg val hk
      rw [val_pad, val_dec, val_append_replicate] at h
      exact h.symm
    have hklen : (trimZeros (pad d (dec (v % 10 ^ d)))).length + k = d := by
      have h := congrArg List.length hk
      rw [hlen, List.length_append, List.length_replicate] at h
      omega
    have hq : (trimZeros (pad d (dec (v % 10 ^ d)))).length ≤ d := by omega
    have hkd : d - (trimZeros (pad d (dec (v % 10 ^ d)))).length = k := by omega
    have hv : v / 10 ^ d * 10 ^ d + v % 10 ^ d = v := by
      rw [Nat.mul_comm]
      exact Nat.div_add_mod v (10 ^ d)
    rw [ite_eq_right hr, List.append_assoc, List.singleton_append, splitDot_append _ _ (dec_no_dot _)]
    simp only [hq, ite_true, val_dec, hkd, hval, hv]


/-- `feeText(fee)` of `SwapRoutes.kt`: `Amounts.format(fee, 4)` and a percent sign. A fee is three bytes, so it is not negative. -/
def feeText (f : Nat) : Text := trimmedUnsigned 4 f ++ ['%']

theorem feeText_injective (f g : Nat) (h : feeText f = feeText g) : f = g := by
  have h1 := List.append_cancel_right h
  have h2 := readUnsigned_trimmedUnsigned 4 f
  rw [h1, readUnsigned_trimmedUnsigned 4 g] at h2
  exact (Option.some.inj h2).symm

theorem digitChar_ne_paren : ∀ d, d < 10 → digitChar d ≠ ')' := by decide

theorem dec_no_paren (n : Nat) : ')' ∉ dec n := by
  induction n using dec.induct with
  | case1 n h =>
    rw [dec, ite_eq_left h]
    simpa [eq_comm] using digitChar_ne_paren n h
  | case2 n h ih =>
    rw [dec, ite_eq_right h]
    simp only [List.mem_append, List.mem_singleton, not_or]
    exact ⟨ih, fun e => digitChar_ne_paren _ (Nat.mod_lt _ (by decide)) e.symm⟩

theorem feeText_no_paren (f : Nat) : ')' ∉ feeText f := by
  have hpad : ')' ∉ pad 4 (dec (f % 10 ^ 4)) := by
    simp only [pad, List.mem_append, not_or]
    exact ⟨fun hm => by simp [List.mem_replicate] at hm, dec_no_paren _⟩
  have htrim : ')' ∉ trimZeros (pad 4 (dec (f % 10 ^ 4))) := fun hm => by
    obtain ⟨k, hk⟩ := trimZeros_decomp (pad 4 (dec (f % 10 ^ 4)))
    exact hpad (hk ▸ List.mem_append_left _ hm)
  unfold feeText trimmedUnsigned
  split
  · simpa using dec_no_paren _
  · simp only [List.mem_append, List.mem_singleton, not_or]
    exact ⟨⟨⟨dec_no_paren _, by decide⟩, htrim⟩, by decide⟩

/-! ## A route in words -/

/-- A name that a space and `mark` can follow in only one place: each space in it is followed by a character other than `mark`. -/
def EndsBefore (mark : Char) (name : Text) : Prop := ∀ p q, name = p ++ ' ' :: q → ∃ d q', q = d :: q' ∧ d ≠ mark

theorem endsBefore_unique (mark : Char) (x y r s : Text) (hx : EndsBefore mark x) (hy : EndsBefore mark y)
    (h : x ++ ' ' :: mark :: r = y ++ ' ' :: mark :: s) : x = y ∧ r = s := by
  have half (x y r s t : Text) (hy : EndsBefore mark y) (e1 : y = x ++ t) (e2 : ' ' :: mark :: r = t ++ ' ' :: mark :: s) : t = [] := by
    cases t with
    | nil => rfl
    | cons c t =>
      exfalso
      simp only [List.cons_append, List.cons.injEq] at e2
      obtain ⟨d, q, hq, hd⟩ := hy x t (by rw [e1, e2.1])
      rw [hq] at e2
      simp only [List.cons_append, List.cons.injEq] at e2
      exact hd e2.2.1.symm
  rcases List.append_eq_append_iff.1 h with ⟨t, e1, e2⟩ | ⟨t, e1, e2⟩
  · have ht := half x y r s t hy e1 e2
    subst ht
    simp only [List.append_nil] at e1
    simp only [List.nil_append, List.cons.injEq, true_and] at e2
    exact ⟨e1.symm, e2⟩
  · have ht := half y x s r t hx e1 e2
    subst ht
    simp only [List.append_nil] at e1
    simp only [List.nil_append, List.cons.injEq, true_and] at e2
    exact ⟨e1, e2.symm⟩

theorem plain_endsBefore (mark : Char) (x : Text) (h : ' ' ∉ x) : EndsBefore mark x := fun p q e => by
  exact absurd (by rw [e]; simp) h

section Routes

variable (checksum : Text → Text) (hck : IsChecksum checksum)

include hck in
theorem fullAddress_endsBefore (mark : Char) (hm : addressChar mark = false) (hs : mark ≠ ' ') (a : Text) (ha : IsAddress a) :
    EndsBefore mark (fullAddress checksum a) := fun p q e => by
  cases q with
  | nil =>
    exfalso
    exact group_no_trailing_space (checksum a) (by rw [checksum_length checksum hck a ha]; decide)
      (checksum_no_char checksum hck a ha ' ' (by decide)) p e
  | cons d q =>
    refine ⟨d, q, rfl, fun hd => ?_⟩
    apply fullAddress_no_char checksum hck a ha mark hm hs
    rw [e, hd]
    simp

include hck in
theorem symbolOf_endsBefore (mark : Char) (hm : addressChar mark = false) (hs : mark ≠ ' ') (r : Registry) (k : Casing) (n : Network)
    (hn : r.Holds n) (hp : r.Plain) (a : Text) (ha : IsAddress a) : EndsBefore mark (symbolOf checksum r k n a) := by
  unfold symbolOf
  split
  · exact plain_endsBefore mark _ (hp.2 n (native_mem r n hn))
  · cases hu : r.uniqueSymbol k n.chain a with
    | none => exact fullAddress_endsBefore checksum hck mark hm hs a ha
    | some s =>
      obtain ⟨t, ht, _, _, hts, _, _⟩ := uniqueSymbol_some r k n.chain a s hu
      exact plain_endsBefore mark s (hts ▸ hp.1 t ht)

/-- One pool of `via`: `<token> → <token> (<fee>)`. -/
def hopText (name : Text → Text) (a b : Text) (f : Nat) : Text :=
  name a ++ [' ', '→', ' '] ++ name b ++ [' ', '('] ++ feeText f ++ [')']

/-- `joinToString(", ")`. -/
def joinHops : List Text → Text
  | [] => []
  | [g] => g
  | g :: h :: rest => g ++ ',' :: ' ' :: joinHops (h :: rest)

/-- `via` of `SwapRoutes.kt` after its fixed first words: each pool of the route, `tokens.zipWithNext()` with its fee. -/
def hopTexts (name : Text → Text) (tokens : List Text) (fees : List Nat) : List Text :=
  List.zipWith (fun hop f => hopText name hop.1 hop.2 f) (tokens.zip tokens.tail) fees

def viaText (name : Text → Text) (protocol : Text) (tokens : List Text) (fees : List Nat) : Text :=
  "via ".toList ++ protocol ++ [':', ' '] ++ joinHops (hopTexts name tokens fees)

theorem noChar_unique (mark : Char) (x y r s : Text) (hx : mark ∉ x) (hy : mark ∉ y) (h : x ++ mark :: r = y ++ mark :: s) :
    x = y ∧ r = s := by
  rcases List.append_eq_append_iff.1 h with ⟨t, e1, e2⟩ | ⟨t, e1, e2⟩
  · cases t with
    | nil => simp at e1 e2; exact ⟨e1.symm, e2⟩
    | cons c t =>
      simp only [List.cons_append, List.cons.injEq] at e2
      exact absurd (by rw [e1, e2.1]; simp) hy
  · cases t with
    | nil => simp at e1 e2; exact ⟨e1, e2.symm⟩
    | cons c t =>
      simp only [List.cons_append, List.cons.injEq] at e2
      exact absurd (by rw [e1, e2.1]; simp) hx

/-- A pool's text, with whatever follows it, names the pool's two tokens and its fee, and what follows. -/
theorem hopText_unique (name : Text → Text) (D : Text → Prop) (hinj : ∀ a b, D a → D b → name a = name b → a = b)
    (he : ∀ mark, (mark = '→' ∨ mark = '(') → ∀ a, D a → EndsBefore mark (name a)) (a b c d : Text) (f g : Nat) (r s : Text)
    (ha : D a) (hb : D b) (hc : D c) (hd : D d) (h : hopText name a b f ++ r = hopText name c d g ++ s) :
    a = c ∧ b = d ∧ f = g ∧ r = s := by
  have h0 : name a ++ ' ' :: '→' :: ' ' :: (name b ++ ' ' :: '(' :: (feeText f ++ ')' :: r)) =
      name c ++ ' ' :: '→' :: ' ' :: (name d ++ ' ' :: '(' :: (feeText g ++ ')' :: s)) := by
    simpa [hopText, List.append_assoc] using h
  obtain ⟨e1, h1⟩ := endsBefore_unique '→' _ _ _ _ (he _ (Or.inl rfl) a ha) (he _ (Or.inl rfl) c hc) h0
  obtain ⟨e2, h2⟩ := endsBefore_unique '(' _ _ _ _ (he _ (Or.inr rfl) b hb) (he _ (Or.inr rfl) d hd) (List.cons.inj h1).2
  obtain ⟨e3, h3⟩ := noChar_unique ')' _ _ _ _ (feeText_no_paren f) (feeText_no_paren g) h2
  exact ⟨hinj a c ha hc e1, hinj b d hb hd e2, feeText_injective f g e3, h3⟩

theorem hopText_ne_nil (name : Text → Text) (a b : Text) (f : Nat) : hopText name a b f ≠ [] := by
  simp [hopText]

theorem joinHops_cons (g : Text) (l : List Text) : joinHops (g :: l) = g ++ (if l = [] then [] else ',' :: ' ' :: joinHops l) := by
  cases l with
  | nil => simp [joinHops]
  | cons h t => simp [joinHops]

theorem hopTexts_cons (name : Text → Text) (a b : Text) (ts : List Text) (f : Nat) (fs : List Nat) :
    hopTexts name (a :: b :: ts) (f :: fs) = hopText name a b f :: hopTexts name (b :: ts) fs := rfl

theorem hopTexts_eq_nil (name : Text → Text) (a : Text) (ts : List Text) (fs : List Nat) (hl : (a :: ts).length = fs.length + 1) :
    hopTexts name (a :: ts) fs = [] ↔ fs = [] := by
  cases fs with
  | nil => simp [hopTexts]
  | cons f fs =>
    cases ts with
    | nil => simp at hl
    | cons b ts => simp [hopTexts_cons]

/-- The words of a route of one pool or more name every token and every fee of it, in order. -/
theorem joinHops_injective (name : Text → Text) (D : Text → Prop) (hinj : ∀ a b, D a → D b → name a = name b → a = b)
    (he : ∀ mark, (mark = '→' ∨ mark = '(') → ∀ a, D a → EndsBefore mark (name a)) :
    ∀ (fs gs : List Nat) (ts us : List Text), fs ≠ [] → gs ≠ [] → ts.length = fs.length + 1 → us.length = gs.length + 1 →
      (∀ t ∈ ts, D t) → (∀ u ∈ us, D u) → joinHops (hopTexts name ts fs) = joinHops (hopTexts name us gs) → ts = us ∧ fs = gs
  | [], _, _, _, h, _, _, _, _, _, _ => absurd rfl h
  | _ :: _, [], _, _, _, h, _, _, _, _, _ => absurd rfl h
  | f :: fs, g :: gs, ts, us, _, _, hl, hm, ht, hu, h => by
    match ts, us, hl, hm, ht, hu, h with
    | a :: b :: ts, c :: d :: us, hl, hm, ht, hu, h =>
      rw [hopTexts_cons, hopTexts_cons, joinHops_cons, joinHops_cons] at h
      have hl' : (b :: ts).length = fs.length + 1 := by simpa using hl
      have hm' : (d :: us).length = gs.length + 1 := by simpa using hm
      obtain ⟨e1, e2, e3, e4⟩ := hopText_unique name D hinj he a b c d f g _ _ (ht a (by simp)) (ht b (by simp)) (hu c (by simp))
        (hu d (by simp)) h
      subst e1; subst e2; subst e3
      simp only [hopTexts_eq_nil name b ts fs hl', hopTexts_eq_nil name b us gs hm'] at e4
      by_cases h1 : fs = []
      · by_cases h2 : gs = []
        · subst h1; subst h2
          have e5 : ts = [] := List.length_eq_zero_iff.1 (by simpa using hl')
          have e6 : us = [] := List.length_eq_zero_iff.1 (by simpa using hm')
          exact ⟨by rw [e5, e6], rfl⟩
        · rw [ite_eq_left h1, ite_eq_right h2] at e4
          exact absurd e4 (by simp)
      · by_cases h2 : gs = []
        · rw [ite_eq_right h1, ite_eq_left h2] at e4
          exact absurd e4 (by simp)
        · rw [ite_eq_right h1, ite_eq_right h2] at e4
          simp only [List.cons.injEq, true_and] at e4
          obtain ⟨e5, e6⟩ := joinHops_injective name D hinj he fs gs (b :: ts) (b :: us) h1 h2 hl' hm'
            (fun t m => ht t (List.mem_cons_of_mem _ m)) (fun u m => hu u (List.mem_cons_of_mem _ m)) e4
          exact ⟨by rw [e5], by rw [e6]⟩
    | [], _, hl, _, _, _, _ => simp at hl
    | [_], _, hl, _, _, _, _ => simp at hl
    | _, [], _, hm, _, _, _ => simp at hm
    | _, [_], _, hm, _, _, _ => simp at hm

/-! ## The bytes of a v3 path (`Hex.lean` proves `hexText`; the definitions are copied here) -/

/-- `HEX` of `Review.kt`: the digit of each value from 0 to 15. -/
def hexTable : List Char := ['0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'a', 'b', 'c', 'd', 'e', 'f']

/-- `HEX[n]` for `n < 16`. -/
def hexDigit (n : Nat) : Char := hexTable.getD n '0'

/-- The value a reader reads from one hex digit, `0`-`9`, `a`-`f` or `A`-`F`; none for any other character. -/
def hexVal (c : Char) : Option Nat :=
  if 48 ≤ c.toNat ∧ c.toNat ≤ 57 then some (c.toNat - 48)
  else if 97 ≤ c.toNat ∧ c.toNat ≤ 102 then some (c.toNat - 87)
  else if 65 ≤ c.toNat ∧ c.toNat ≤ 70 then some (c.toNat - 55)
  else none

theorem hexVal_hexDigit : ∀ n, n < 16 → hexVal (hexDigit n) = some n := by decide

/-- The two digits `hexText` writes for a byte `b < 256`: the high digit, then the low one. -/
def byteHex (b : Nat) : List Char := [hexDigit (b / 16 % 16), hexDigit (b % 16)]

/-- `hexText(bytes)`: the two digits of each byte, the first byte first. -/
def hexText : List Nat → List Char
  | [] => []
  | b :: bs => byteHex b ++ hexText bs

/-- The bytes a reader reads from hex text: two digits a byte, the high digit first. None when a character is not a digit or the count is odd. -/
def readHex : List Char → Option (List Nat)
  | [] => some []
  | [_] => none
  | h :: l :: rest => do
    let hi ← hexVal h
    let lo ← hexVal l
    let bs ← readHex rest
    return (hi * 16 + lo) :: bs

theorem readHex_pair (hi lo : Nat) (hhi : hi < 16) (hlo : lo < 16) (rest : List Char) :
    readHex (hexDigit hi :: hexDigit lo :: rest) = (readHex rest).map (fun bs => (hi * 16 + lo) :: bs) := by
  rw [readHex, hexVal_hexDigit hi hhi, hexVal_hexDigit lo hlo]
  cases readHex rest <;> rfl

/-- What the review shows is what is signed: reading the hex text of any bytes gives back those bytes. -/
theorem read_hexText (bs : List Nat) (h : ∀ b ∈ bs, b < 256) : readHex (hexText bs) = some bs := by
  induction bs with
  | nil => rfl
  | cons b rest ih =>
    have hb : b < 256 := h b (by simp)
    have hrest : readHex (hexText rest) = some rest := ih fun c hc => h c (by simp [hc])
    have hsum : b / 16 % 16 * 16 + b % 16 = b := by omega
    show readHex (hexDigit (b / 16 % 16) :: hexDigit (b % 16) :: hexText rest) = some (b :: rest)
    rw [readHex_pair (b / 16 % 16) (b % 16) (by omega) (by omega) (hexText rest), hrest, hsum]
    rfl

/-- Two different lists of bytes never show the same hex text. -/
theorem hexText_injective (bs cs : List Nat) (hb : ∀ b ∈ bs, b < 256) (hc : ∀ c ∈ cs, c < 256)
    (h : hexText bs = hexText cs) : bs = cs := by
  have h1 := read_hexText bs hb
  have h2 := read_hexText cs hc
  rw [h] at h1
  exact Option.some.inj (h1.symm.trans h2)


/-- `addressAt(at)` of `StepCall.kt`, on the 20 bytes there. -/
def addressText (bs : List Nat) : Text := '0' :: 'x' :: hexText bs

theorem hexText_length : ∀ bs : List Nat, (hexText bs).length = 2 * bs.length
  | [] => rfl
  | b :: bs => by simp only [hexText, byteHex, List.length_append, List.length_cons, List.length_nil, hexText_length bs]; omega

theorem hexDigit_mem : ∀ n, n < 16 → hexDigit n ∈ hexChars := by decide

theorem hexText_chars : ∀ (bs : List Nat) (c : Char), c ∈ hexText bs → c ∈ hexChars
  | [], _, h => by simp [hexText] at h
  | b :: bs, c, h => by
    simp only [hexText, byteHex, List.mem_append, List.mem_cons, List.not_mem_nil, or_false] at h
    rcases h with (rfl | rfl) | h
    · exact hexDigit_mem _ (Nat.mod_lt _ (by decide))
    · exact hexDigit_mem _ (Nat.mod_lt _ (by decide))
    · exact hexText_chars bs c h

theorem addressText_isAddress (bs : List Nat) (h : bs.length = 20) : IsAddress (addressText bs) :=
  ⟨hexText bs, rfl, by rw [hexText_length, h], hexText_chars bs⟩

/-- The fee of three bytes, as `v3Route` reads it: `(b0 shl 16) or (b1 shl 8) or b2`. -/
def feeOf (bs : List Nat) : Nat := ((bs.getD 0 0) <<< 16) ||| ((bs.getD 1 0) <<< 8) ||| bs.getD 2 0

/-- The loop of `v3Route`: for each pool, 3 bytes of fee and the next token's 20 bytes. `fuel` bounds its turns. -/
def v3Pools : Nat → List Nat → List (Nat × Text)
  | 0, _ => []
  | fuel + 1, bs => if bs = [] then [] else (feeOf (bs.take 3), addressText ((bs.drop 3).take 20)) :: v3Pools fuel (bs.drop 23)

/-- `v3Route(path)`: none unless the path is one pool or more in whole pools. -/
def v3Route (path : List Nat) : Option (List Text × List Nat) :=
  if path.length < 43 ∨ (path.length - 20) % 23 ≠ 0 then none
  else
    let pools := v3Pools path.length (path.drop 20)
    some (addressText (path.take 20) :: pools.map (·.2), pools.map (·.1))

/-- What a Uniswap v3 path shows (`Display.V3Path`): its pools in trade order. Where Kotlin throws, nothing. -/
def v3PathText (name : Text → Text) (exactIn : Bool) (path : List Nat) : Option Text :=
  (v3Route path).map fun route =>
    if exactIn then viaText name "Uniswap v3".toList route.1 route.2
    else viaText name "Uniswap v3".toList route.1.reverse route.2.reverse

theorem feeOf_injective (a b c d e f : Nat) (hb : b < 256) (hc : c < 256) (he : e < 256) (hf : f < 256)
    (h : feeOf [a, b, c] = feeOf [d, e, f]) : a = d ∧ b = e ∧ c = f := by
  have key (x y z : Nat) (hy : y < 256) (hz : z < 256) : feeOf [x, y, z] = x * 65536 + y * 256 + z := by
    show x <<< 16 ||| y <<< 8 ||| z = _
    have h1 : y <<< 8 < 2 ^ 16 := by rw [Nat.shiftLeft_eq]; omega
    have h2 : x <<< 16 ||| y <<< 8 = x <<< 16 + y <<< 8 := (Nat.shiftLeft_add_eq_or_of_lt h1 x).symm
    have h3 : x <<< 16 + y <<< 8 = (x * 256 + y) <<< 8 := by simp only [Nat.shiftLeft_eq]; omega
    rw [h2, h3, ← Nat.shiftLeft_add_eq_or_of_lt (by omega : z < 2 ^ 8), Nat.shiftLeft_eq]
    omega
  rw [key a b c hb hc, key d e f he hf] at h
  omega

def Bytes (bs : List Nat) : Prop := ∀ b ∈ bs, b < 256

theorem addressText_injective (bs cs : List Nat) (hb : Bytes bs) (hc : Bytes cs) (h : addressText bs = addressText cs) : bs = cs :=
  hexText_injective bs cs hb hc (List.cons.inj (List.cons.inj h).2).2

theorem feeOf_take (bs cs : List Nat) (hbs : Bytes bs) (hcs : Bytes cs) (hb : 3 ≤ bs.length) (hc : 3 ≤ cs.length)
    (h : feeOf (bs.take 3) = feeOf (cs.take 3)) : bs.take 3 = cs.take 3 := by
  match bs, cs, hb, hc, h with
  | a :: b :: c :: bs, d :: e :: f :: cs, _, _, h =>
    have t1 : (a :: b :: c :: bs).take 3 = [a, b, c] := by simp
    have t2 : (d :: e :: f :: cs).take 3 = [d, e, f] := by simp
    rw [t1, t2] at h ⊢
    obtain ⟨h1, h2, h3⟩ := feeOf_injective a b c d e f (hbs b (by simp)) (hbs c (by simp)) (hcs e (by simp)) (hcs f (by simp)) h
    rw [h1, h2, h3]
  | [], _, h, _, _ => simp at h
  | [_], _, h, _, _ => simp at h
  | [_, _], _, h, _, _ => simp at h
  | _, [], _, h, _ => simp at h
  | _, [_], _, h, _ => simp at h
  | _, [_, _], _, h, _ => simp at h

theorem v3Pools_length : ∀ (fuel m : Nat) (bs : List Nat), bs.length = 23 * m → m ≤ fuel → (v3Pools fuel bs).length = m
  | 0, m, bs, _, hf => by simp [v3Pools]; omega
  | fuel + 1, m, bs, hl, hf => by
    unfold v3Pools
    split
    · rename_i hn; subst hn; simp at hl ⊢; omega
    · rename_i hn
      have h0 : 0 < bs.length := List.length_pos_iff.2 hn
      have ih := v3Pools_length fuel (m - 1) (bs.drop 23) (by rw [List.length_drop]; omega) (by omega)
      rw [List.length_cons, ih]
      omega

theorem v3Pools_injective : ∀ (fuel fuel' m : Nat) (bs cs : List Nat), Bytes bs → Bytes cs → bs.length = 23 * m → cs.length = 23 * m →
    m ≤ fuel → m ≤ fuel' → v3Pools fuel bs = v3Pools fuel' cs → bs = cs
  | _, _, 0, bs, cs, _, _, hb, hc, _, _, _ => by
    rw [List.length_eq_zero_iff.1 (by omega : bs.length = 0), List.length_eq_zero_iff.1 (by omega : cs.length = 0)]
  | 0, _, m + 1, _, _, _, _, _, _, h, _, _ => by omega
  | _ + 1, 0, m + 1, _, _, _, _, _, _, _, h, _ => by omega
  | fuel + 1, fuel' + 1, m + 1, bs, cs, hbs, hcs, hb, hc, hf, hg, h => by
    have nb : bs ≠ [] := fun e => by rw [e] at hb; simp at hb
    have nc : cs ≠ [] := fun e => by rw [e] at hc; simp at hc
    rw [v3Pools, v3Pools, ite_eq_right nb, ite_eq_right nc] at h
    obtain ⟨h1, h2⟩ := List.cons.inj h
    obtain ⟨h3, h4⟩ := Prod.mk.inj h1
    have e1 := feeOf_take bs cs hbs hcs (by omega) (by omega) h3
    have e2 := addressText_injective _ _ (fun b hm => hbs b (List.mem_of_mem_drop (List.mem_of_mem_take hm)))
      (fun b hm => hcs b (List.mem_of_mem_drop (List.mem_of_mem_take hm))) h4
    have e3 := v3Pools_injective fuel fuel' m (bs.drop 23) (cs.drop 23) (fun b hm => hbs b (List.mem_of_mem_drop hm))
      (fun b hm => hcs b (List.mem_of_mem_drop hm)) (by rw [List.length_drop]; omega) (by rw [List.length_drop]; omega) (by omega)
      (by omega) h2
    have split (l : List Nat) : l = l.take 3 ++ ((l.drop 3).take 20 ++ l.drop 23) := by
      have h5 : l.drop 23 = (l.drop 3).drop 20 := by rw [List.drop_drop]
      rw [h5, List.take_append_drop, List.take_append_drop]
    rw [split bs, split cs, e1, e2, e3]

theorem v3Route_injective (bs cs : List Nat) (hbs : Bytes bs) (hcs : Bytes cs) (r : List Text × List Nat) (h1 : v3Route bs = some r)
    (h2 : v3Route cs = some r) : bs = cs := by
  unfold v3Route at h1 h2
  split at h1
  · exact absurd h1 (by simp)
  split at h2
  · exact absurd h2 (by simp)
  rename_i hb hc
  have hb1 : ¬ bs.length < 43 := fun h => hb (Or.inl h)
  have hb2 : (bs.length - 20) % 23 = 0 := Decidable.byContradiction fun h => hb (Or.inr h)
  have hc1 : ¬ cs.length < 43 := fun h => hc (Or.inl h)
  have hc2 : (cs.length - 20) % 23 = 0 := Decidable.byContradiction fun h => hc (Or.inr h)
  rw [← h2] at h1
  simp only [Option.some.injEq, Prod.mk.injEq, List.cons.injEq] at h1
  obtain ⟨⟨e1, e2⟩, e3⟩ := h1
  have e4 := addressText_injective _ _ (fun b hm => hbs b (List.mem_of_mem_take hm)) (fun b hm => hcs b (List.mem_of_mem_take hm)) e1
  have lb : (bs.drop 20).length = 23 * ((bs.length - 20) / 23) := by rw [List.length_drop]; omega
  have lc : (cs.drop 20).length = 23 * ((cs.length - 20) / 23) := by rw [List.length_drop]; omega
  have pb := v3Pools_length bs.length _ _ lb (by omega)
  have pc := v3Pools_length cs.length _ _ lc (by omega)
  have hm : (bs.length - 20) / 23 = (cs.length - 20) / 23 := by
    have := congrArg List.length e3
    rw [List.length_map, List.length_map, pb, pc] at this
    exact this
  have pools : v3Pools bs.length (bs.drop 20) = v3Pools cs.length (cs.drop 20) := by
    have zipped (l : List (Nat × Text)) : l = (l.map (·.1)).zip (l.map (·.2)) := by
      induction l with
      | nil => rfl
      | cons p l ih => simp [← ih]
    rw [zipped (v3Pools bs.length _), zipped (v3Pools cs.length _), e2, e3]
  have e5 := v3Pools_injective _ _ _ _ _ (fun b hm => hbs b (List.mem_of_mem_drop hm)) (fun b hm => hcs b (List.mem_of_mem_drop hm)) lb
    (by rw [lc, hm]) (by omega) (by omega) pools
  rw [← List.take_append_drop 20 bs, ← List.take_append_drop 20 cs, e4, e5]

theorem v3Pools_addresses : ∀ (fuel m : Nat) (bs : List Nat), bs.length = 23 * m → ∀ p ∈ v3Pools fuel bs, IsAddress p.2
  | 0, _, _, _, p, hp => by simp [v3Pools] at hp
  | fuel + 1, m, bs, hl, p, hp => by
    unfold v3Pools at hp
    split at hp
    · simp at hp
    · rename_i hn
      have h0 : 0 < bs.length := List.length_pos_iff.2 hn
      rcases List.mem_cons.1 hp with rfl | hp
      · exact addressText_isAddress _ (by rw [List.length_take, List.length_drop]; omega)
      · exact v3Pools_addresses fuel (m - 1) (bs.drop 23) (by rw [List.length_drop]; omega) p hp

/-- A route that `v3Route` reads has one pool or more, one fee to each pool, and an address for each token. -/
theorem v3Route_shape (path : List Nat) (r : List Text × List Nat) (h : v3Route path = some r) :
    r.2 ≠ [] ∧ r.1.length = r.2.length + 1 ∧ ∀ t ∈ r.1, IsAddress t := by
  unfold v3Route at h
  split at h
  · exact absurd h (by simp)
  rename_i hb
  have hb1 : ¬ path.length < 43 := fun h => hb (Or.inl h)
  have hb2 : (path.length - 20) % 23 = 0 := Decidable.byContradiction fun h => hb (Or.inr h)
  have lb : (path.drop 20).length = 23 * ((path.length - 20) / 23) := by rw [List.length_drop]; omega
  have pb := v3Pools_length path.length _ _ lb (by omega)
  rw [← Option.some.inj h]
  refine ⟨fun e => ?_, by simp, fun t ht => ?_⟩
  · have := congrArg List.length e
    rw [List.length_map, pb] at this
    simp at this
    omega
  · rcases List.mem_cons.1 ht with rfl | ht
    · exact addressText_isAddress _ (by rw [List.length_take]; omega)
    · obtain ⟨p, hp, rfl⟩ := List.mem_map.1 ht
      exact v3Pools_addresses _ _ _ lb p hp

include hck in
/-- Two paths never show the same text, read the same way round, in a registry whose symbols hold no space. -/
theorem v3PathText_injective (r : Registry) (k : Casing) (n : Network) (hn : r.Holds n) (hp : r.Plain) (exactIn : Bool)
    (bs cs : List Nat) (hbs : Bytes bs) (hcs : Bytes cs) (s : Text) (h1 : v3PathText (symbolOf checksum r k n) exactIn bs = some s)
    (h2 : v3PathText (symbolOf checksum r k n) exactIn cs = some s) : bs = cs := by
  unfold v3PathText at h1 h2
  cases hb : v3Route bs with
  | none => rw [hb] at h1; simp at h1
  | some x =>
    cases hc : v3Route cs with
    | none => rw [hc] at h2; simp at h2
    | some y =>
      rw [hb] at h1
      rw [hc] at h2
      simp only [Option.map_some, Option.some.injEq] at h1 h2
      obtain ⟨nx, lx, ax⟩ := v3Route_shape bs x hb
      obtain ⟨ny, ly, ay⟩ := v3Route_shape cs y hc
      have hinj := symbolOf_injective checksum hck r k n hn hp
      have he : ∀ mark, (mark = '→' ∨ mark = '(') → ∀ a, IsAddress a → EndsBefore mark (symbolOf checksum r k n a) := by
        intro mark hm a ha
        rcases hm with rfl | rfl
        · exact symbolOf_endsBefore checksum hck _ (by decide) (by decide) r k n hn hp a ha
        · exact symbolOf_endsBefore checksum hck _ (by decide) (by decide) r k n hn hp a ha
      have hxy : x = y := by
        rw [← h2] at h1
        cases exactIn with
        | true =>
          obtain ⟨e1, e2⟩ := joinHops_injective _ IsAddress hinj he x.2 y.2 x.1 y.1 nx ny lx ly ax ay (List.append_cancel_left h1)
          exact Prod.ext e1 e2
        | false =>
          obtain ⟨e1, e2⟩ := joinHops_injective _ IsAddress hinj he x.2.reverse y.2.reverse x.1.reverse y.1.reverse (by simpa using nx)
            (by simpa using ny) (by simpa using lx) (by simpa using ly) (fun t m => ax t (List.mem_reverse.1 m))
            (fun t m => ay t (List.mem_reverse.1 m)) (List.append_cancel_left h1)
          exact Prod.ext (List.reverse_inj.1 e1) (List.reverse_inj.1 e2)
      subst hxy
      exact v3Route_injective bs cs hbs hcs x hb hc

/-- The entries a `Registry` is made of. A `TokenEntry` or `NetworkEntry` exists only once its `init` has passed, and `init` refuses a
symbol that holds a space (#2547): `require(' ' !in symbol)` and `require(' ' !in nativeSymbol)`. -/
structure Entries where
  networks : List Network
  tokens : List Token
  networks_plain : ∀ n ∈ networks, ' ' ∉ n.nativeSymbol
  tokens_plain : ∀ t ∈ tokens, ' ' ∉ t.symbol

/-- `Registry(networks, tokens, …)`. -/
def Entries.registry (e : Entries) : Registry := ⟨e.networks, e.tokens⟩

/-- Every registry Kotlin can make has no symbol that holds a space. -/
theorem Entries.plain (e : Entries) : e.registry.Plain := ⟨e.tokens_plain, e.networks_plain⟩

include hck in
/-- In every registry Kotlin can make, equal token names are equal tokens. -/
theorem entries_symbolOf_injective (e : Entries) (k : Casing) (n : Network) (hn : e.registry.Holds n) (a b : Text) (ha : IsAddress a)
    (hb : IsAddress b) (h : symbolOf checksum e.registry k n a = symbolOf checksum e.registry k n b) : a = b :=
  symbolOf_injective checksum hck e.registry k n hn e.plain a b ha hb h

include hck in
/-- In every registry Kotlin can make, two paths that show one text, read the same way round, are the same bytes. -/
theorem entries_v3PathText_injective (e : Entries) (k : Casing) (n : Network) (hn : e.registry.Holds n) (exactIn : Bool)
    (bs cs : List Nat) (hbs : Bytes bs) (hcs : Bytes cs) (s : Text)
    (h1 : v3PathText (symbolOf checksum e.registry k n) exactIn bs = some s)
    (h2 : v3PathText (symbolOf checksum e.registry k n) exactIn cs = some s) : bs = cs :=
  v3PathText_injective checksum hck e.registry k n hn e.plain exactIn bs cs hbs hcs s h1 h2

end Routes

/-! ## Why the symbols must hold no space

Without the check in `init`, a registry could name one token by the full address of another, and one path by the words of another. Each `example`
is a checked statement (`decide` fails when it is false). Its checksum is the identity, which `IsChecksum` allows. -/

theorem id_isChecksum : IsChecksum id := fun a h => by
  have all : ∀ d ∈ 'x' :: hexChars, d.toLower = d := by decide
  have := List.map_congr_left (f := Char.toLower) (g := id) (l := a) fun c hc => all c (address_chars a h c hc)
  rw [id_eq, this, List.map_id]

def exampleAddress (c : Char) : Text := '0' :: 'x' :: List.replicate 40 c

def exampleCasing : Casing := ⟨id, fun s t => s == t, fun _ _ => rfl, fun s => by simp⟩

def exampleNetwork : Network := ⟨1, "ETH".toList⟩

/- The registered token `0xaaaa…` has the full address of the token `0xbbbb…` as its symbol: one text for two tokens. -/
example :
    let r : Registry := ⟨[exampleNetwork], [⟨1, exampleAddress 'a', fullAddress id (exampleAddress 'b')⟩]⟩
    symbolOf id r exampleCasing exampleNetwork (exampleAddress 'a') = symbolOf id r exampleCasing exampleNetwork (exampleAddress 'b') ∧
      exampleAddress 'a' ≠ exampleAddress 'b' := by decide +kernel

/- A token whose symbol is the words of a pool: a path of one pool and a path of two read the same. -/
example :
    let r : Registry := ⟨[exampleNetwork], [⟨1, exampleAddress 'a', "A".toList⟩, ⟨1, exampleAddress 'b', "B".toList⟩,
      ⟨1, exampleAddress 'c', "C".toList⟩, ⟨1, exampleAddress 'd', "B (0.05%), B → C".toList⟩]⟩
    let path (tokens : List Char) (fees : List Nat) :=
      viaText (symbolOf id r exampleCasing exampleNetwork) "Uniswap v3".toList (tokens.map exampleAddress) fees
    path ['a', 'd'] [500] = path ['a', 'b', 'c'] [500, 500] := by decide +kernel

/- What an ordinary path shows. -/
example :
    let r : Registry := ⟨[exampleNetwork], [⟨1, exampleAddress 'a', "USDC".toList⟩]⟩
    viaText (symbolOf id r exampleCasing exampleNetwork) "Uniswap v3".toList [exampleAddress 'a', exampleAddress 'b'] [3000] =
      "via Uniswap v3: USDC → 0xbbbb bbbb bbbb bbbb bbbb bbbb bbbb bbbb bbbb bbbb (0.3%)".toList := by decide +kernel

/-! ## The name of an account -/

/-- `MSG_SENDER`, the router flag for the message sender. -/
def msgSender : Text := "0x0000000000000000000000000000000000000001".toList

/-- `ADDRESS_THIS`, the router flag for the router. -/
def addressThis : Text := "0x0000000000000000000000000000000000000002".toList

/-- What the account names read of a `StepCall`: the signer, the message sender and the contract. -/
structure Call where
  from_ : Text
  caller : Text
  contract : Text

/-- The signer and the message sender are addresses. -/
def Call.Addresses (c : Call) : Prop := IsAddress c.from_ ∧ IsAddress c.caller

/-- `paid(recipient)`. -/
def Call.paid (c : Call) (recipient : Text) : Text :=
  if recipient = msgSender then c.caller else if recipient = c.contract then addressThis else recipient

/-- `paysSigner(recipient)`. -/
def Call.paysSigner (c : Call) (recipient : Text) : Bool := c.paid recipient == c.from_

section Accounts

variable (checksum : Text → Text) (hck : IsChecksum checksum) (isMulticall : Text → Bool)

/-- `callerName`. `isMulticall` is `equals(MULTICALL3_ADDRESS, ignoreCase = true)`, of which nothing is assumed. -/
def Call.callerName (c : Call) : Text :=
  if c.caller = c.from_ then "you".toList
  else if isMulticall c.caller then "Multicall3".toList else fullAddress checksum c.caller

/-- `who(address)`. -/
def Call.who (c : Call) (address : Text) : Text :=
  if address = c.from_ then "you".toList
  else if address = c.caller then c.callerName checksum isMulticall else fullAddress checksum address

/-- `recipientName(recipient)`. -/
def Call.recipientName (c : Call) (recipient : Text) : Text :=
  if c.paid recipient = addressThis then "the router".toList else c.who checksum isMulticall (c.paid recipient)

/-- `destination(recipient)`: none is Kotlin's `null`. -/
def Call.destination (c : Call) (recipient : Text) : Option Text :=
  if c.paid recipient = c.from_ then none
  else if c.paid recipient = addressThis then some "kept in the router".toList
  else some ("sent to ".toList ++ c.recipientName checksum isMulticall (c.paid recipient))

include hck in
theorem fullAddress_ne (a s : Text) (ha : IsAddress a) (c : Char) (hc : addressChar c = false) (hs : c ≠ ' ') (hm : c ∈ s) :
    fullAddress checksum a ≠ s := fun e => fullAddress_no_char checksum hck a ha c hc hs (e ▸ hm)

/-- The three ways `who` names an account. -/
theorem who_cases (c : Call) (a : Text) :
    (a = c.from_ ∧ c.who checksum isMulticall a = "you".toList) ∨
    (a = c.caller ∧ c.who checksum isMulticall a = "Multicall3".toList) ∨
    c.who checksum isMulticall a = fullAddress checksum a := by
  unfold Call.who
  by_cases h1 : a = c.from_
  · exact Or.inl ⟨h1, by rw [ite_eq_left h1]⟩
  · rw [ite_eq_right h1]
    by_cases h2 : a = c.caller
    · rw [ite_eq_left h2]
      unfold Call.callerName
      rw [ite_eq_right (fun e => h1 (h2.trans e))]
      cases hm : isMulticall c.caller with
      | true => exact Or.inr (Or.inl ⟨h2, by simp⟩)
      | false => exact Or.inr (Or.inr (by simp [h2]))
    · exact Or.inr (Or.inr (by rw [ite_eq_right h2]))

include hck in
/-- `who` names two accounts alike only when they are one. -/
theorem who_injective (c : Call) (a b : Text) (ha : IsAddress a) (hb : IsAddress b)
    (h : c.who checksum isMulticall a = c.who checksum isMulticall b) : a = b := by
  have ny (x : Text) (hx : IsAddress x) : fullAddress checksum x ≠ "you".toList :=
    fullAddress_ne checksum hck x _ hx 'o' (by decide) (by decide) (by decide)
  have nm (x : Text) (hx : IsAddress x) : fullAddress checksum x ≠ "Multicall3".toList :=
    fullAddress_ne checksum hck x _ hx 'M' (by decide) (by decide) (by decide)
  have ym : "you".toList ≠ "Multicall3".toList := by decide
  rcases who_cases checksum isMulticall c a with ⟨h1, e1⟩ | ⟨h1, e1⟩ | e1 <;>
    rcases who_cases checksum isMulticall c b with ⟨h2, e2⟩ | ⟨h2, e2⟩ | e2 <;> rw [e1, e2] at h
  · exact h1.trans h2.symm
  · exact absurd h ym
  · exact absurd h.symm (ny b hb)
  · exact absurd h.symm ym
  · exact h1.trans h2.symm
  · exact absurd h.symm (nm b hb)
  · exact absurd h (ny a ha)
  · exact absurd h (nm a ha)
  · exact fullAddress_injective checksum hck a b ha hb h

include hck in
theorem who_ne_router (c : Call) (a : Text) (ha : IsAddress a) : c.who checksum isMulticall a ≠ "the router".toList := by
  rcases who_cases checksum isMulticall c a with ⟨_, e⟩ | ⟨_, e⟩ | e <;> rw [e]
  · decide
  · decide
  · exact fullAddress_ne checksum hck a _ ha 'o' (by decide) (by decide) (by decide)

theorem paid_isAddress (c : Call) (hc : c.Addresses) (r : Text) (hr : IsAddress r) : IsAddress (c.paid r) := by
  unfold Call.paid
  split
  · exact hc.2
  split
  · exact ⟨_, rfl, rfl, by decide⟩
  · exact hr

/-- `recipientName`, of the account it pays. -/
def Call.paidName (c : Call) (address : Text) : Text :=
  if address = addressThis then "the router".toList else c.who checksum isMulticall address

include hck in
theorem paidName_injective (c : Call) (a b : Text) (ha : IsAddress a) (hb : IsAddress b)
    (h : c.paidName checksum isMulticall a = c.paidName checksum isMulticall b) : a = b := by
  unfold Call.paidName at h
  split at h <;> split at h
  · rename_i h1 h2; exact h1.trans h2.symm
  · exact absurd h.symm (who_ne_router checksum hck isMulticall c b hb)
  · exact absurd h (who_ne_router checksum hck isMulticall c a ha)
  · exact who_injective checksum hck isMulticall c a b ha hb h

include hck in
/-- Two recipients share a name exactly when a step pays the same account for both. -/
theorem recipientName_same (c : Call) (hc : c.Addresses) (r s : Text) (hr : IsAddress r) (hs : IsAddress s) :
    c.recipientName checksum isMulticall r = c.recipientName checksum isMulticall s ↔ c.paid r = c.paid s := by
  constructor
  · exact paidName_injective checksum hck isMulticall c _ _ (paid_isAddress c hc r hr) (paid_isAddress c hc s hs)
  · intro h
    unfold Call.recipientName
    rw [h]

/-- The account a destination pays pays itself, unless it is the contract, which is then the message sender too. -/
theorem paid_paid (c : Call) (r : Text) :
    c.paid (c.paid r) = c.paid r ∨ (c.paid r = c.contract ∧ c.paid (c.paid r) = addressThis) := by
  by_cases h1 : c.paid r = msgSender
  · left
    by_cases h3 : r = msgSender
    · rw [h1]
      exact h3 ▸ h1
    · unfold Call.paid at h1
      rw [ite_eq_right h3] at h1
      split at h1
      · exact absurd h1 (by decide)
      · exact absurd h1 h3
  · by_cases h2 : c.paid r = c.contract
    · exact Or.inr ⟨h2, by rw [Call.paid, ite_eq_right h1, ite_eq_left h2]⟩
    · exact Or.inl (by rw [Call.paid, ite_eq_right h1, ite_eq_right h2])

include hck in
/-- Two recipients have one destination text exactly when a step pays the same account for both. -/
theorem destination_same (c : Call) (hc : c.Addresses) (r s : Text) (hr : IsAddress r) (hs : IsAddress s) :
    c.destination checksum isMulticall r = c.destination checksum isMulticall s ↔ c.paid r = c.paid s := by
  constructor
  · intro h
    have kept (x : Text) : "kept in the router".toList ≠ "sent to ".toList ++ x := fun e => absurd (List.cons.inj e).1 (by decide)
    have none_ (x : Text) (hx : c.paid x ≠ c.from_) : c.destination checksum isMulticall x ≠ none := by
      rw [Call.destination, ite_eq_right hx]
      split <;> simp
    by_cases h1 : c.paid r = c.from_
    · by_cases h2 : c.paid s = c.from_
      · exact h1.trans h2.symm
      · exact absurd (by rw [← h, Call.destination, ite_eq_left h1]) (none_ s h2)
    · by_cases h2 : c.paid s = c.from_
      · exact absurd (by rw [h, Call.destination, ite_eq_left h2]) (none_ r h1)
      · rw [Call.destination, Call.destination, ite_eq_right h1, ite_eq_right h2] at h
        by_cases nr : c.paid r = addressThis
        · by_cases ns : c.paid s = addressThis
          · exact nr.trans ns.symm
          · rw [ite_eq_left nr, ite_eq_right ns] at h
            exact absurd (Option.some.inj h) (kept _)
        · by_cases ns : c.paid s = addressThis
          · rw [ite_eq_right nr, ite_eq_left ns] at h
            exact absurd (Option.some.inj h).symm (kept _)
          · rw [ite_eq_right nr, ite_eq_right ns] at h
            have hpr := paid_isAddress c hc r hr
            have hps := paid_isAddress c hc s hs
            have e := (recipientName_same checksum hck isMulticall c hc _ _ hpr hps).1 (List.append_cancel_left (Option.some.inj h))
            rcases paid_paid c r with e1 | ⟨k1, e1⟩ <;> rcases paid_paid c s with e2 | ⟨k2, e2⟩
            · rw [← e1, e, e2]
            · exact absurd (by rw [← e1, e, e2]) nr
            · exact absurd (by rw [← e2, ← e, e1]) ns
            · exact k1.trans k2.symm
  · intro h
    unfold Call.destination
    rw [h]

/-- A step says it pays the signer, and so shows no destination, exactly when the account it pays is the signer. -/
theorem paysSigner_iff (c : Call) (r : Text) :
    (c.paysSigner r = true ↔ c.paid r = c.from_) ∧ (c.paysSigner r = true ↔ c.destination checksum isMulticall r = none) := by
  have h1 : c.paysSigner r = true ↔ c.paid r = c.from_ := by simp [Call.paysSigner]
  refine ⟨h1, h1.trans ⟨fun h => ?_, fun h => ?_⟩⟩
  · rw [Call.destination, ite_eq_left h]
  · by_cases h2 : c.paid r = c.from_
    · exact h2
    · rw [Call.destination, ite_eq_right h2] at h
      split at h <;> exact absurd h (by simp)

end Accounts

/-! ## The Kotlin the definitions above transcribe -/

def registryKt := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/Registry.kt"
def stepCallKt := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepCall.kt"
def callStepsKt := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/CallSteps.kt"
def tokenEntryKt := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/TokenEntry.kt"
def networkEntryKt := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/NetworkEntry.kt"
def displayKt := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/Display.kt"
def stepLedgerKt := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/StepLedger.kt"
def swapRoutesKt := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/SwapRoutes.kt"
def amountsKt := "../chains/evm/signer/src/main/kotlin/app/lensly/core/registry/Amounts.kt"
def reviewKt := "../core/model/src/main/kotlin/app/airvault/core/model/Review.kt"
def addressGroupsKt := "../core/model/src/main/kotlin/app/airvault/core/model/AddressGroups.kt"
def hexKt := "../core/signer-api/src/main/kotlin/app/lensly/core/wallet/Hex.kt"
def abiDecoderKt := "../abi/src/main/kotlin/app/airvault/abi/AbiDecoder.kt"

/-- Each file, the first line of the declaration that holds the piece when the piece is not whole declarations, and the piece: the lines
of the file that a definition above transcribes. Each piece ends at the end of a line. -/
def transcribed : List (String × Option String × String) := [
  (registryKt, some "class Registry constructor(", r#"    networks: List<NetworkEntry>,
    tokens: List<TokenEntry>,
"#),
  (tokenEntryKt, some "data class TokenEntry(", r#"        require(' ' !in symbol) { "symbol must hold no space: $symbol" }
"#),
  (networkEntryKt, some "data class NetworkEntry(", r#"        require(' ' !in nativeSymbol) { "nativeSymbol must hold no space: $nativeSymbol" }
"#),
  (registryKt, none, r#"    private val networkList: List<NetworkEntry> = networks.sortedBy { it.chainId }
    private val tokenList: List<TokenEntry> =
        tokens.sortedWith(compareBy<TokenEntry>({ it.chainId }, { it.contract }))
"#),
  (registryKt, none, r#"    private val networksById: Map<Long, NetworkEntry> = networkList.associateBy { it.chainId }
    private val tokensByKey: Map<Pair<Long, String>, TokenEntry> =
        tokenList.associateBy { it.chainId to it.contract }
"#),
  (registryKt, none, r#"    private val symbolCounts: Map<Pair<Long, String>, Int> = tokenList.groupingBy { it.chainId to it.symbol.lowercase() }.eachCount()
"#),
  (registryKt, some "    init {", r#"        require(networksById.size == networkList.size) { "duplicate chainId in registry" }
        require(tokensByKey.size == tokenList.size) { "duplicate token in registry" }
"#),
  (registryKt, none, r#"    fun network(chainId: Long): NetworkEntry? = networksById[chainId]
"#),
  (registryKt, none, r#"    fun token(chainId: Long, contract: String): TokenEntry? =
        tokensByKey[chainId to contract.lowercase()]
"#),
  (registryKt, none, r#"    internal fun uniqueSymbol(chainId: Long, contract: String): String? {
        val symbol = token(chainId, contract)?.symbol ?: return null
        val native = networksById[chainId]?.nativeSymbol
        return symbol.takeIf { symbolCounts[chainId to it.lowercase()] == 1 && !it.equals(native, ignoreCase = true) }
    }
"#),
  (stepCallKt, none, r#"import app.airvault.core.model.AddressGroups
"#),
  (stepCallKt, none, r#"import app.lensly.core.wallet.toHex
"#),
  (stepCallKt, none, r#"import org.web3j.crypto.Keys
"#),
  (stepCallKt, none, r#"internal const val NATIVE_COIN = "0x0000000000000000000000000000000000000000"
"#),
  (stepCallKt, none, r#"private const val ADDRESS_BYTES = 20
"#),
  (stepCallKt, none, r#"internal fun fullAddress(address: String): String = AddressGroups.group(Keys.toChecksumAddress(address))
"#),
  (stepCallKt, none, r#"internal fun ByteArray.addressAt(at: Int): String = "0x" + copyOfRange(at, at + ADDRESS_BYTES).toHex()
"#),
  (stepCallKt, some "internal class StepCall private constructor(", r#"    val registry: Registry,
    val network: NetworkEntry,
"#),
  (stepCallKt, none, r#"    constructor(
        registry: Registry,
        network: NetworkEntry,
        contract: String,
        from: String,
        sent: BigInteger,
        params: List<DecodedParam>,
        caller: String = from,
        ledger: StepLedger = StepLedger(),
    ) : this(registry, network, contract, from, sent, caller, RouterHeld(), ledger, ledger.register(params, topLevel = true))
"#),
  (stepCallKt, none, r#"    val chainId: Long get() = network.chainId
"#),
  (stepCallKt, none, r#"    fun symbolOf(token: String): String = if (token == NATIVE_COIN) {
        network.nativeSymbol
    } else {
        registry.uniqueSymbol(chainId, token) ?: fullAddress(token)
    }
"#),
  (stepCallKt, none, r#"    fun inner(call: StepLedger.InnerCall): StepCall =
        StepCall(registry, network, contract, from, BigInteger.ZERO, caller, router, ledger, call.arguments)
"#),
  (callStepsKt, some "        fun describe(", r#"            val network = registry.network(chainId) ?: return ShownSteps.UNREADABLE
"#),
  (callStepsKt, some "        fun describe(", r#"                StepCall(registry, network, contract.lowercase(), from.lowercase(), value, params, caller.lowercase())
"#),
  (displayKt, none, r#"    class Symbol(private val call: StepCall) : Identifying {
        override fun text(value: StepValue): String = call.symbolOf(value.peekAddress())
    }
"#),
  (displayKt, none, r#"    class V3Path(private val call: StepCall, private val exactIn: Boolean) : Identifying {
        override fun text(value: StepValue): String {
            val route = requireNotNull(v3Route(value.peekBytes())) { "not a v3 path" }
            return via(call, "Uniswap v3", if (exactIn) route else route.reversed())
        }
    }
"#),
  (stepLedgerKt, none, r#"        fun peekAddress(): String = "0x" + peekHex().takeLast(ADDRESS_HEX)
"#),
  (stepLedgerKt, none, r#"        fun peekBytes(): ByteArray = checkNotNull(hexBytesOrNull((value as AbiValue.Dynamic).hex)) { "not bytes" }
"#),
  (stepLedgerKt, none, r#"            const val ADDRESS_HEX = 40
"#),
  (swapRoutesKt, none, r#"internal class Route(val tokens: List<String>, val fees: List<Int>) {
    fun reversed(): Route = Route(tokens.reversed(), fees.reversed())
}
"#),
  (swapRoutesKt, none, r#"private const val ADDRESS_BYTES_LENGTH = 20
private const val FEE_BYTES = 3
private const val V3_POOL_BYTES = FEE_BYTES + ADDRESS_BYTES_LENGTH
private const val V3_ONE_POOL_BYTES = ADDRESS_BYTES_LENGTH + V3_POOL_BYTES
"#),
  (swapRoutesKt, none, r#"internal fun via(call: StepCall, protocol: String, route: Route): String {
    val hops = route.tokens.zipWithNext()
    return "via $protocol: " + hops.indices.joinToString(", ") { index ->
        "${call.symbolOf(hops[index].first)} → ${call.symbolOf(hops[index].second)} (${feeText(route.fees[index])})"
    }
}
"#),
  (swapRoutesKt, none, r#"internal fun feeText(fee: Int): String = Amounts.format(BigInteger.valueOf(fee.toLong()), 4) + "%"
"#),
  (swapRoutesKt, none, r#"internal fun v3Route(path: ByteArray): Route? {
    if (path.size < V3_ONE_POOL_BYTES || (path.size - ADDRESS_BYTES_LENGTH) % V3_POOL_BYTES != 0) return null
    val tokens = arrayListOf(path.addressAt(0))
    val fees = ArrayList<Int>()
    var at = ADDRESS_BYTES_LENGTH
    while (at < path.size) {
        fees += ((path[at].toInt() and 0xff) shl 16) or ((path[at + 1].toInt() and 0xff) shl 8) or (path[at + 2].toInt() and 0xff)
        tokens += path.addressAt(at + FEE_BYTES)
        at += V3_POOL_BYTES
    }
    return Route(tokens, fees)
}
"#),
  (amountsKt, none, r#"import app.airvault.core.model.trimmedText
"#),
  (amountsKt, none, r#"object Amounts {
    /**
     * Formats [wei] as a decimal with [decimals] fractional digits, dropping trailing fractional zeros.
     * Examples: (0, 18) -> "0", (1, 18) -> "0.000000000000000001", (1_500_000, 6) -> "1.5".
     */
    fun format(wei: BigInteger, decimals: Int): String {
        require(wei.signum() >= 0) { "amount must not be negative" }
        require(decimals >= 0) { "decimals must not be negative" }
        return trimmedText(wei, decimals)
    }
}
"#),
  (reviewKt, none, r#"fun trimmedText(units: BigInteger, decimals: Int): String {
    require(decimals >= 0) { "decimals is negative" }
    val sign = if (units.signum() < 0) "-" else ""
    val (whole, fraction) = units.abs().divideAndRemainder(BigInteger.TEN.pow(decimals))
    if (fraction.signum() == 0) return "$sign$whole"
    val digits = fraction.toString().padStart(decimals, '0').trimEnd('0')
    return "$sign$whole.$digits"
}
"#),
  (reviewKt, none, r#"private const val HEX = "0123456789abcdef"
"#),
  (reviewKt, none, r#"fun hexText(bytes: ByteArray): String {
    val text = CharArray(2 * bytes.size)
    for ((index, byte) in bytes.withIndex()) {
        val b = byte.toInt()
        text[2 * index] = HEX[(b shr 4) and 15]
        text[2 * index + 1] = HEX[b and 15]
    }
    return String(text)
}
"#),
  (addressGroupsKt, none, r#"    private const val GROUP = 4
"#),
  (addressGroupsKt, none, r#"    fun group(address: String): String {
        val prefix = if (address.startsWith("0x")) "0x" else ""
        return prefix + address.removePrefix(prefix).chunked(GROUP).joinToString(" ")
    }
"#),
  (hexKt, none, r#"import app.airvault.core.model.hexText
"#),
  (hexKt, none, r#"fun ByteArray.toHex(): String = hexText(this)
"#),
  (abiDecoderKt, none, r#"fun hexBytesOrNull(hex: String): ByteArray? {
    if (hex.length % 2 != 0 || !hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
    return ByteArray(hex.length / 2) { hex.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
}
"#),
  (stepCallKt, none, r#"internal const val MSG_SENDER = "0x0000000000000000000000000000000000000001"
"#),
  (stepCallKt, none, r#"internal const val ADDRESS_THIS = "0x0000000000000000000000000000000000000002"
"#),
  (stepCallKt, none, r#"    fun who(address: String): String = when (address) {
        from -> "you"
        caller -> callerName
        else -> fullAddress(address)
    }
"#),
  (stepCallKt, none, r#"    val callerName: String get() = when {
        caller == from -> "you"
        caller.equals(MULTICALL3_ADDRESS, ignoreCase = true) -> "Multicall3"
        else -> fullAddress(caller)
    }
"#),
  (stepCallKt, none, r#"    private fun paid(recipient: String): String = when (recipient) {
        MSG_SENDER -> caller
        contract -> ADDRESS_THIS
        else -> recipient
    }
"#),
  (stepCallKt, none, r#"    fun paysSigner(recipient: String): Boolean = paid(recipient) == from
"#),
  (stepCallKt, none, r#"    fun recipientName(recipient: String): String = paid(recipient).let { if (it == ADDRESS_THIS) "the router" else who(it) }
"#),
  (stepCallKt, none, r#"    fun destination(recipient: String): String? = when (val address = paid(recipient)) {
        from -> null
        ADDRESS_THIS -> "kept in the router"
        else -> "sent to ${recipientName(address)}"
"#),
  (displayKt, none, r#"    class Who(private val call: StepCall) : Identifying {
        override fun text(value: StepValue): String = call.who(value.peekAddress())
    }
"#),
  (displayKt, none, r#"    class Destination(private val call: StepCall) : Identifying {
        override fun text(value: StepValue): String = requireNotNull(call.destination(value.peekAddress())) { "the signer is not a destination" }
    }
"#),
  (displayKt, none, r#"    class RecipientName(private val call: StepCall) : Identifying {
        override fun text(value: StepValue): String = call.recipientName(value.peekAddress())
    }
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
    | .error e => throw <| IO.userError s!"{e}\nwhich lean/TokenText.lean proves."
