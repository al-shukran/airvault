//! The router ledger of the registry's step coverage (FS-660, property 3). A router call leaves amounts in the router, and a later step
//! takes some out. The ledger replays those effects in describe order, so that each amount is counted once: what a step takes out, what
//! the router still holds and what became unknown add up to what was put in, for every token. Kotlin decides which ops a call emits (the
//! describers stay in Kotlin); this module decides what each op does to the amounts. `report` gives the bits the steps read.
//!
//! An amount is an unsigned 320-bit integer, which holds the sum of any real call's amounts (each a 256-bit uint256). A sum that does not
//! fit in 320 bits sets [OVERFLOW] instead of wrapping, so the proof of the accounting needs no bound on the length of a log: a log whose
//! sums would not fit is refused. The ledger holds at most [SLOTS] distinct tokens at once. An op that would give a token with no entry
//! an entry while every slot is taken sets [OVERFLOW] and stores nothing. An op that gives such a token no entry needs no slot and does
//! not set it: a KEEP of zero, a spend, a portion or TAKE_ALL, or a WRAP_ETH that leaves the wrapped token without an entry. A log that sets
//! [OVERFLOW] or [MALFORMED] is refused, and the accounting is proved for every other log.
//!
//! A swap the pool may fill in part (a Uniswap v3 exact input: the pool stops at the router's price limit) takes at most its amount out
//! of the router, and what the pool does not take stays there. Its ops ([SPEND_UP_TO], [TAKE_UP_TO_ALL]) leave the
//! token's entry as an amount that is surely held plus a part that may stay ([Held::AtLeast]). A token that passes through the router
//! between two pools of one swap ([MAY_KEEP]) is the same: the second pool takes at most what the first paid out, so what the router held
//! before is still held, and a part of the rest may stay. The report sets [LEFTOVER] when the router surely keeps something, and otherwise
//! [MAY_STAY] when something may stay, so a part that stays only if the pool fills short is never a sure leftover.
#![forbid(unsafe_code)]

/// The number of distinct tokens the ledger holds at once.
pub const SLOTS: usize = 8;

/// The op that puts `amount` of `token` in the router, which a step pays to the router with a known amount.
pub const KEEP: u32 = 1;
/// The op that puts an amount of `token` in the router that is not known, and that is positive in every run, such as the output of a swap
/// that reverts below a positive minimum: Kotlin appends it only where every run keeps a positive amount, and [MAY_KEEP] where the amount
/// may be zero (FS-660 Assumptions, #2571).
pub const KEEP_UNKNOWN: u32 = 2;
/// The op that takes all of `token` out of the router.
pub const TAKE_ALL: u32 = 3;
/// The op that takes `amount` of `token` out of the router, and no more than the router holds. Of an amount that is not known a positive
/// amount may take all, so only a part may stay, and zero takes nothing (#2571).
pub const SPEND: u32 = 4;
/// The op that takes some unknown part of `token` out of the router, which may be all of it, so only a part may stay (#2571).
pub const SPEND_UNKNOWN: u32 = 5;
/// The op that wraps the native coin the router holds into `token`, which is never the native coin, in place of `token`. The wrap may take
/// all the native coin, so only a part of it may stay (#2571). `flag` says the router holds `token` from an earlier step, which the wrap
/// leaves there; that amount, or an amount of `token` that was surely held, becomes an amount that is not known, and a part that may stay
/// stays as it was.
pub const WRAP_ETH: u32 = 6;
/// The op that takes at most `amount` of `token` out of the router: a swap the pool may fill in part, so what the pool does not take may
/// stay in the router. A swap paid in WETH spends the router's ETH this way, as the router wraps what the pool asks for, which may be less
/// than `amount`, whenever it holds that much. With `flag`, an entry known to hold less than `amount` is left as it is: when the pool takes
/// the whole amount pay() cannot wrap, so all of it stays, and a part fill may take it. That is a deliberate over-warning (#2434).
pub const SPEND_UP_TO: u32 = 7;
/// The op that takes all of `token` out of the router but a part that may stay: a swap of all the router holds, which the pool may fill
/// in part.
pub const TAKE_UP_TO_ALL: u32 = 8;
/// The op that leaves a part of `token` that may stay, and takes nothing the router held before: a token that passes through the router
/// between two pools of one swap, of which the second pool takes at most what the first paid out.
pub const MAY_KEEP: u32 = 9;
/// The op that pays a portion of all the router holds of `token`: `amount` parts in [PORTION_WHOLE] of it, rounded down, as the Universal
/// Router's PAY_PORTION and PAY_PORTION_FULL_PRECISION pay `balance * portion / whole` (a portion of `b` bips is `b * 10^14` parts). A known
/// amount `k` then holds exactly `k - k * amount / PORTION_WHOLE`, and a known amount with a part that may stay holds at least that. An
/// amount that is not known stays so below the whole, which leaves some of any positive amount, and the whole leaves none of it. A
/// portion above [PORTION_WHOLE] reverts in the router, so the op is malformed.
pub const PAY_PORTION: u32 = 10;

/// The whole of a [PAY_PORTION]: 10^18 parts are all the router holds.
pub const PORTION_WHOLE: u64 = 1_000_000_000_000_000_000;

/// The query token has an entry.
pub const PRESENT: u32 = 1;
/// The query token is held as a known amount that is at least the query amount.
pub const KNOWN_AT_LEAST: u32 = 2;
/// Some entry is surely held after the ops: the router keeps something. Every entry is, but an [Held::AtLeast] of zero, which only may stay.
pub const LEFTOVER: u32 = 4;
/// A token needed a slot when none was free, or a sum did not fit in 320 bits. The call is refused.
pub const OVERFLOW: u32 = 8;
/// The ops or the amounts are not well formed. The call is refused, and the report also has [LEFTOVER].
pub const MALFORMED: u32 = 16;
/// No entry is surely held after the ops, but some entry may stay: part of a swap's input that the pool may not take. Never set with
/// [LEFTOVER].
pub const MAY_STAY: u32 = 32;

/// An unsigned integer of 320 bits: five 64-bit limbs, the least significant first.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Amount(pub [u64; 5]);

impl Amount {
    pub const ZERO: Amount = Amount([0; 5]);

    /// The amount of a 32-byte big-endian uint256.
    pub fn from_be32(bytes: &[u8; 32]) -> Amount {
        let word = |index: usize| {
            let mut limb = [0u8; 8];
            limb.copy_from_slice(&bytes[8 * index..8 * index + 8]);
            u64::from_be_bytes(limb)
        };
        Amount([word(3), word(2), word(1), word(0), 0])
    }

    /// The sum, or None when it does not fit in 320 bits.
    pub fn checked_add(self, other: Amount) -> Option<Amount> {
        let mut limbs = [0u64; 5];
        let mut carry = false;
        for (index, limb) in limbs.iter_mut().enumerate() {
            let (sum, first) = self.0[index].overflowing_add(other.0[index]);
            let (sum, second) = sum.overflowing_add(u64::from(carry));
            *limb = sum;
            carry = first || second;
        }
        (!carry).then_some(Amount(limbs))
    }

    /// The difference. The caller ensures that `self` is at least `other`.
    pub fn minus(self, other: Amount) -> Amount {
        let mut limbs = [0u64; 5];
        let mut borrow = false;
        for (index, limb) in limbs.iter_mut().enumerate() {
            let (difference, first) = self.0[index].overflowing_sub(other.0[index]);
            let (difference, second) = difference.overflowing_sub(u64::from(borrow));
            *limb = difference;
            borrow = first || second;
        }
        Amount(limbs)
    }

    /// Whether `self` is at least `other`.
    pub fn at_least(self, other: Amount) -> bool {
        self.0.iter().rev().cmp(other.0.iter().rev()).is_ge()
    }

    pub fn is_zero(self) -> bool {
        self.0 == [0; 5]
    }
}

/// One op of a router log: its code, the token it names, its flag (used by [WRAP_ETH] and [SPEND_UP_TO] only) and its amount (zero when it
/// has none).
#[derive(Clone, Copy, Debug)]
pub struct Op {
    pub kind: u32,
    pub token: u32,
    pub flag: bool,
    pub amount: Amount,
}

/// What the ledger knows of a token: a known amount, an amount that is not known, or a known amount plus a part that may stay.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum Held {
    /// An amount that is not known, and that every run leaves positive: a rule that may take all of it gives an [Held::AtLeast] of zero
    /// instead (#2571).
    Unknown,
    Known(Amount),
    /// At least this known amount, and more may stay: the part of a swap's input the pool may not take. Of zero, nothing is surely held.
    AtLeast(Amount),
}

impl Held {
    /// Whether the router surely keeps something of the token: every entry but an [Held::AtLeast] of zero, which only may stay.
    fn surely_held(self) -> bool {
        !matches!(self, Held::AtLeast(known) if known.is_zero())
    }
}

/// The entry of one token in the ledger.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
struct Entry {
    token: u32,
    held: Held,
}

/// The ledger: an entry for each token it holds, at most [SLOTS] of them, and the overflow flag.
#[derive(Clone, Copy)]
struct Table {
    entries: [Option<Entry>; SLOTS],
    overflow: bool,
}

impl Table {
    fn empty() -> Table {
        Table { entries: [None; SLOTS], overflow: false }
    }

    /// What the ledger holds for `token`, or None when the token has no entry.
    fn held(&self, token: u32) -> Option<Held> {
        self.entries.iter().flatten().find(|entry| entry.token == token).map(|entry| entry.held)
    }

    /// Gives `token` the held amount `held`, in its entry or in a free slot. Without a free slot the overflow flag is set and nothing is
    /// stored.
    fn set(&mut self, token: u32, held: Held) {
        if let Some(entry) = self.entries.iter_mut().flatten().find(|entry| entry.token == token) {
            entry.held = held;
        } else if let Some(slot) = self.entries.iter_mut().find(|slot| slot.is_none()) {
            *slot = Some(Entry { token, held });
        } else {
            self.overflow = true;
        }
    }

    /// Removes the entry of `token`, if it has one.
    fn remove(&mut self, token: u32) {
        for slot in self.entries.iter_mut() {
            if matches!(slot, Some(entry) if entry.token == token) {
                *slot = None;
            }
        }
    }

    /// Whether every slot is taken: a token that needs one then overflows the ledger.
    fn is_full(&self) -> bool {
        self.entries.iter().all(Option::is_some)
    }

    /// Gives `token` the entry `held`, or removes its entry when `held` is None. The caller has checked for a free slot.
    fn write(&mut self, token: u32, held: Option<Held>) {
        match held {
            Some(held) => self.set(token, held),
            None => self.remove(token),
        }
    }

    /// Applies one op with the rules of [change] and [wrap]. Returns false, and changes nothing, when the op has a code the ledger does not
    /// know or when it wraps the native coin, which is malformed. An op that overflows the ledger is not applied: the flag is set instead.
    fn apply(&mut self, native: u32, op: &Op) -> bool {
        let full = self.is_full();
        if op.kind == WRAP_ETH {
            if op.token == native {
                return false;
            }
            let (native_after, wrapped_after, overflow) = wrap(self.held(native), self.held(op.token), op.flag, full);
            if overflow {
                self.overflow = true;
            } else {
                self.write(native, native_after);
                self.write(op.token, wrapped_after);
            }
            return true;
        }
        match change(self.held(op.token), op, full) {
            Some((after, overflow)) => {
                if overflow {
                    self.overflow = true;
                } else {
                    self.write(op.token, after);
                }
                true
            }
            None => false,
        }
    }

    fn any_present(&self) -> bool {
        self.entries.iter().any(Option::is_some)
    }

    /// Whether some entry is surely held ([Held::surely_held]).
    fn any_surely_held(&self) -> bool {
        self.entries.iter().flatten().any(|entry| entry.held.surely_held())
    }

    /// The report bits for the query, see the constants above.
    fn report(&self, query_token: u32, query_amount: Amount) -> u32 {
        let mut bits = 0;
        match self.held(query_token) {
            None => {}
            Some(Held::Unknown) => bits |= PRESENT,
            Some(Held::Known(known) | Held::AtLeast(known)) => {
                bits |= PRESENT;
                if known.at_least(query_amount) {
                    bits |= KNOWN_AT_LEAST;
                }
            }
        }
        if self.any_surely_held() {
            bits |= LEFTOVER;
        } else if self.any_present() {
            bits |= MAY_STAY;
        }
        if self.overflow {
            bits |= OVERFLOW;
        }
        bits
    }
}

/// The rule of one op on the entry of the token it names, for every op but WRAP_ETH, as the KDoc of its op constant above states: the entry after the op, and whether the op
/// overflows the ledger. Only an op that gives a token with no entry an entry needs a free slot (a KEEP of a non-zero amount,
/// KEEP_UNKNOWN and MAY_KEEP), and `full` says there is none; an op that leaves such a token without an entry needs none. A sum must fit in
/// 320 bits. None for a code the rule does not cover.
fn change(entry: Option<Held>, op: &Op, full: bool) -> Option<(Option<Held>, bool)> {
    let amount = op.amount;
    Some(match (op.kind, entry) {
        (KEEP, _) if amount.is_zero() => (entry, false),
        (KEEP, None) => (Some(Held::Known(amount)), full),
        (KEEP, Some(Held::Known(known))) => match known.checked_add(amount) {
            Some(sum) => (Some(Held::Known(sum)), false),
            None => (entry, true),
        },
        (KEEP, Some(Held::AtLeast(known))) => match known.checked_add(amount) {
            Some(sum) => (Some(Held::AtLeast(sum)), false),
            None => (entry, true),
        },
        (KEEP, Some(Held::Unknown)) => (entry, false),
        (KEEP_UNKNOWN, _) => (Some(Held::Unknown), entry.is_none() && full),
        (TAKE_ALL, _) => (None, false),
        (SPEND, Some(Held::Known(known))) => (spent(known, amount), false),
        // What may stay still may after a spend, and a swap the pool may fill in part leaves a part that may stay.
        // A swap paid with the router's ETH, of more than the router is known to hold: on a full fill it all stays (deliberate over-warning).
        (SPEND_UP_TO, Some(Held::Known(known) | Held::AtLeast(known))) if op.flag && !known.at_least(amount) => (entry, false),
        (SPEND | SPEND_UP_TO, Some(Held::AtLeast(known))) | (SPEND_UP_TO, Some(Held::Known(known))) => {
            (Some(Held::AtLeast(rest(known, amount))), false)
        }
        // A spend of zero takes nothing, so an amount that is not known stays surely held; any other spend may take all of it, and a spend
        // of an unknown part may take all of any amount: only a part may stay (#2571).
        (SPEND | SPEND_UP_TO, Some(Held::Unknown)) if amount.is_zero() => (entry, false),
        (SPEND | SPEND_UP_TO, Some(Held::Unknown)) | (SPEND_UNKNOWN, Some(_)) => (Some(Held::AtLeast(Amount::ZERO)), false),
        (SPEND | SPEND_UP_TO | SPEND_UNKNOWN, None) => (entry, false),
        (TAKE_UP_TO_ALL, Some(_)) => (Some(Held::AtLeast(Amount::ZERO)), false),
        (TAKE_UP_TO_ALL, None) => (None, false),
        (MAY_KEEP, None) => (Some(Held::AtLeast(Amount::ZERO)), full),
        (MAY_KEEP, Some(Held::Known(known))) => (Some(Held::AtLeast(known)), false),
        (MAY_KEEP, Some(Held::AtLeast(_) | Held::Unknown)) => (entry, false),
        (PAY_PORTION, _) => match portion(amount) {
            Some(part) => (paid_portion(entry, part), false),
            None => return None,
        },
        _ => return None,
    })
}

/// The parts of a [PAY_PORTION], or None when `amount` is above [PORTION_WHOLE], which the router reverts on.
fn portion(amount: Amount) -> Option<u64> {
    let [low, a, b, c, d] = amount.0;
    (a | b | c | d == 0 && low <= PORTION_WHOLE).then_some(low)
}

/// [PAY_PORTION] of `part` parts on an entry: a known amount loses what the router pays of it, and nothing is left when that is all of it;
/// a known amount with a part that may stay loses what the router pays of that amount, which is at least what surely stays, as more held
/// leaves no less; an unknown amount stays unknown below the whole, and the whole pays all of it; a token with no entry keeps none.
fn paid_portion(entry: Option<Held>, part: u64) -> Option<Held> {
    match entry {
        Some(Held::Known(known)) => spent(known, portion_of(known, part)),
        Some(Held::AtLeast(known)) => Some(Held::AtLeast(known.minus(portion_of(known, part)))),
        Some(Held::Unknown) if part == PORTION_WHOLE => None,
        _ => entry,
    }
}

/// What a portion of `part` parts in [PORTION_WHOLE] pays of `known`: `known * part / PORTION_WHOLE` rounded down, exact at every width.
/// The caller has checked that `part` is at most [PORTION_WHOLE], so it pays at most `known`. The product takes six limbs, and its top limb
/// is below [PORTION_WHOLE]; the division then runs from the top with a remainder below [PORTION_WHOLE], so each quotient fits in a limb
/// and no u128 step wraps. islands/lean/RouterPortion.lean proves this for every `known` and every such `part` (FS-660).
fn portion_of(known: Amount, part: u64) -> Amount {
    let mut product = [0u64; 5];
    let mut carry = 0u128;
    for index in 0..5 {
        let wide = u128::from(known.0[index]) * u128::from(part) + carry;
        product[index] = wide as u64;
        carry = wide >> 64;
    }
    let mut paid = [0u64; 5];
    let mut remainder = carry;
    for index in (0..5).rev() {
        let wide = (remainder << 64) + u128::from(product[index]);
        paid[index] = (wide / u128::from(PORTION_WHOLE)) as u64;
        remainder = wide % u128::from(PORTION_WHOLE);
    }
    Amount(paid)
}

/// What is left of a known amount once `amount` is spent from it: nothing when `amount` is at least `known`, otherwise the rest.
fn spent(known: Amount, amount: Amount) -> Option<Held> {
    if amount.at_least(known) {
        None
    } else {
        Some(Held::Known(known.minus(amount)))
    }
}

/// What is surely left of a known amount once at most `amount` is spent from it: nothing when `amount` is at least `known`, otherwise the
/// rest.
fn rest(known: Amount, amount: Amount) -> Amount {
    if amount.at_least(known) { Amount::ZERO } else { known.minus(amount) }
}

/// WRAP_ETH on the entries of the native coin and of the wrapped token: their entries after the wrap, and whether it overflows. Nothing
/// changes when the router holds no native coin. Otherwise the wrap may take all the native coin, which then only may stay (#2571), and
/// the wrapped token becomes unknown when `flag` says the router holds it from an earlier step, whatever its entry, or when it is surely
/// held; unflagged, a part that may stay, or no entry, stays as it was. A wrapped token with no entry needs a free slot only when the wrap gives it one (the router holds
/// native coin and `flag` is set), and `full` says there is none; otherwise it needs none.
fn wrap(native: Option<Held>, wrapped: Option<Held>, flag: bool, full: bool) -> (Option<Held>, Option<Held>, bool) {
    if native.is_none() {
        return (native, wrapped, false);
    }
    let wrapped_after = if flag || wrapped.is_some_and(Held::surely_held) { Some(Held::Unknown) } else { wrapped };
    (Some(Held::AtLeast(Amount::ZERO)), wrapped_after, flag && wrapped.is_none() && full)
}

/// The ledger after `ops` in order, or None when an op is malformed: [replay_step] over the ops in order, from the empty ledger.
fn replay(native: u32, ops: &[Op]) -> Option<Table> {
    ops.iter().fold(Some(Table::empty()), |outcome, op| replay_step(native, outcome, op))
}

/// One step of [replay]: the ledger after `op`, or None when `apply` refuses it. None stays None: a refused log stays refused.
fn replay_step(native: u32, outcome: Option<Table>, op: &Op) -> Option<Table> {
    let mut table = outcome?;
    table.apply(native, op).then_some(table)
}

/// The report bits of the log `ops` (the native coin is `native`) for the query `query_token` with `query_amount`. A malformed log gives
/// [MALFORMED] with [LEFTOVER], and never [MAY_STAY].
pub fn report(native: u32, ops: &[Op], query_token: u32, query_amount: Amount) -> u32 {
    report_of(replay(native, ops), query_token, query_amount)
}

/// The report bits of the outcome of a replay for the query: the ledger's report, or [MALFORMED] with [LEFTOVER] when the log was refused.
fn report_of(outcome: Option<Table>, query_token: u32, query_amount: Amount) -> u32 {
    match outcome {
        Some(table) => table.report(query_token, query_amount),
        None => MALFORMED | LEFTOVER,
    }
}

/// [report] for the flat arrays the JNI export passes. Op `i` is `kinds[i]`, `tokens[i]` and `flags[i] != 0`, with the 32-byte big-endian
/// amount at `amounts[32 * i..]`, and the query amount is 32 bytes. Arrays of unequal length, an amount that is not 32 bytes and a query
/// amount that is not 32 bytes are malformed, as is an op code the ledger does not know.
pub fn report_flat(
    native: u32,
    kinds: &[u32],
    tokens: &[u32],
    flags: &[u32],
    amounts: &[u8],
    query_token: u32,
    query_amount: &[u8],
) -> u32 {
    let count = kinds.len();
    let Ok(query_amount) = <&[u8; 32]>::try_from(query_amount) else {
        return MALFORMED | LEFTOVER;
    };
    if tokens.len() != count || flags.len() != count || count.checked_mul(32) != Some(amounts.len()) {
        return MALFORMED | LEFTOVER;
    }
    let ops: Vec<Op> = (0..count).map(|index| op_at(kinds, tokens, flags, amounts, index)).collect();
    report(native, &ops, query_token, Amount::from_be32(query_amount))
}

/// Op `index` of the flat arrays: `kinds[index]`, `tokens[index]`, `flags[index] != 0` and the amount at `index`. The caller has checked that
/// every array holds it.
fn op_at(kinds: &[u32], tokens: &[u32], flags: &[u32], amounts: &[u8], index: usize) -> Op {
    Op { kind: kinds[index], token: tokens[index], flag: flags[index] != 0, amount: amount_at(amounts, index) }
}

/// The 32-byte big-endian amount at `32 * index` of `amounts`. The caller has checked that `amounts` holds it.
fn amount_at(amounts: &[u8], index: usize) -> Amount {
    let start = 32 * index;
    let mut bytes = [0u8; 32];
    bytes.copy_from_slice(&amounts[start..start + 32]);
    Amount::from_be32(&bytes)
}

/// Whether the exact sum of `values` is `total`. A sum that does not fit in 320 bits is not `total`.
pub fn sums_to(values: &[Amount], total: Amount) -> bool {
    values.iter().fold(Some(Amount::ZERO), |sum, value| add_to_sum(sum, *value)) == Some(total)
}

/// One step of [sums_to]: the running sum plus `value`, or None once a sum has not fit in 320 bits. None stays None: no amount is negative,
/// so an exact sum that does not fit never fits again.
fn add_to_sum(sum: Option<Amount>, value: Amount) -> Option<Amount> {
    sum?.checked_add(value)
}

/// [sums_to] for the flat arrays the JNI export passes: `values` is the 32-byte big-endian amounts one after another, and `total` is one
/// 32-byte amount. Malformed arrays are not equal, so the batch is refused.
pub fn sums_to_flat(values: &[u8], total: &[u8]) -> bool {
    let Ok(total) = <&[u8; 32]>::try_from(total) else {
        return false;
    };
    if values.len() % 32 != 0 {
        return false;
    }
    let amounts: Vec<Amount> = (0..values.len() / 32).map(|index| amount_at(values, index)).collect();
    sums_to(&amounts, Amount::from_be32(total))
}

#[cfg(test)]
mod tests {
    use super::*;

    const NATIVE: u32 = 10;
    const TOKEN: u32 = 20;

    fn amount(value: u64) -> Amount {
        Amount([value, 0, 0, 0, 0])
    }

    fn op(kind: u32, token: u32, value: u64) -> Op {
        Op { kind, token, flag: false, amount: amount(value) }
    }

    #[test]
    fn keep_adds_to_a_known_amount_and_creates_an_entry() {
        let ops = [op(KEEP, TOKEN, 5), op(KEEP, TOKEN, 7)];
        assert_eq!(report(NATIVE, &ops, TOKEN, amount(12)), PRESENT | KNOWN_AT_LEAST | LEFTOVER);
        assert_eq!(report(NATIVE, &ops, TOKEN, amount(13)), PRESENT | LEFTOVER);
    }

    #[test]
    fn keep_of_zero_creates_no_entry() {
        assert_eq!(report(NATIVE, &[op(KEEP, TOKEN, 0)], TOKEN, amount(0)), 0);
    }

    #[test]
    fn keep_into_an_unknown_entry_stays_unknown() {
        let ops = [op(KEEP_UNKNOWN, TOKEN, 0), op(KEEP, TOKEN, 5)];
        assert_eq!(report(NATIVE, &ops, TOKEN, amount(1)), PRESENT | LEFTOVER);
    }

    #[test]
    fn keep_unknown_forgets_the_known_amount() {
        let ops = [op(KEEP, TOKEN, 5), op(KEEP_UNKNOWN, TOKEN, 0)];
        assert_eq!(report(NATIVE, &ops, TOKEN, amount(1)), PRESENT | LEFTOVER);
    }

    #[test]
    fn take_all_removes_the_entry_and_its_amount() {
        let ops = [op(KEEP, TOKEN, 5), op(TAKE_ALL, TOKEN, 0)];
        assert_eq!(report(NATIVE, &ops, TOKEN, amount(0)), 0);
    }

    #[test]
    fn spend_takes_no_more_than_is_held() {
        let partial = [op(KEEP, TOKEN, 5), op(SPEND, TOKEN, 3)];
        assert_eq!(report(NATIVE, &partial, TOKEN, amount(2)), PRESENT | KNOWN_AT_LEAST | LEFTOVER);
        assert_eq!(report(NATIVE, &partial, TOKEN, amount(3)), PRESENT | LEFTOVER);
        assert_eq!(report(NATIVE, &[op(KEEP, TOKEN, 5), op(SPEND, TOKEN, 5)], TOKEN, amount(0)), 0);
        assert_eq!(report(NATIVE, &[op(KEEP, TOKEN, 5), op(SPEND, TOKEN, 9)], TOKEN, amount(0)), 0);
    }

    #[test]
    fn a_spend_that_may_take_all_leaves_only_a_part_that_may_stay() {
        // An exact output paid with the ETH the call sent may spend all of it (#2571): a part may stay, and nothing surely does.
        let known = [op(KEEP, NATIVE, 5), op(SPEND_UNKNOWN, NATIVE, 0)];
        assert_eq!(report(NATIVE, &known, NATIVE, amount(1)), PRESENT | MAY_STAY);
        // So may a spend of an unknown part of a part that may stay, and of an amount that is not known.
        let part = [op(KEEP, TOKEN, 5), op(SPEND_UP_TO, TOKEN, 3), op(SPEND_UNKNOWN, TOKEN, 0)];
        assert_eq!(report(NATIVE, &part, TOKEN, amount(1)), PRESENT | MAY_STAY);
        assert_eq!(report(NATIVE, &[op(KEEP_UNKNOWN, TOKEN, 0), op(SPEND_UNKNOWN, TOKEN, 0)], TOKEN, amount(1)), PRESENT | MAY_STAY);
        // A spend of an amount, or of up to an amount, may take all of an amount that is not known, and a spend of zero takes nothing.
        for kind in [SPEND, SPEND_UP_TO] {
            assert_eq!(report(NATIVE, &[op(KEEP_UNKNOWN, TOKEN, 0), op(kind, TOKEN, 3)], TOKEN, amount(1)), PRESENT | MAY_STAY);
            assert_eq!(report(NATIVE, &[op(KEEP_UNKNOWN, TOKEN, 0), op(kind, TOKEN, 0)], TOKEN, amount(1)), PRESENT | LEFTOVER);
        }
        // A later keep, or a sure leftover of another token, is still a sure leftover; a spend of nothing held leaves nothing.
        assert_eq!(report(NATIVE, &[known[0], known[1], op(KEEP, NATIVE, 2)], NATIVE, amount(2)), PRESENT | KNOWN_AT_LEAST | LEFTOVER);
        assert_eq!(report(NATIVE, &[known[0], known[1], op(KEEP_UNKNOWN, TOKEN, 0)], NATIVE, amount(1)), PRESENT | LEFTOVER);
        assert_eq!(report(NATIVE, &[op(SPEND_UNKNOWN, TOKEN, 0)], TOKEN, amount(0)), 0);
    }

    #[test]
    fn a_swap_the_pool_may_fill_in_part_leaves_a_part_that_may_stay() {
        // A wrap then a swap of all of it: nothing is surely left, but the part the pool does not take may stay.
        assert_eq!(report(NATIVE, &[op(KEEP, TOKEN, 5), op(SPEND_UP_TO, TOKEN, 5)], TOKEN, amount(0)), PRESENT | KNOWN_AT_LEAST | MAY_STAY);
        // A swap of less surely leaves the rest.
        assert_eq!(report(NATIVE, &[op(KEEP, TOKEN, 5), op(SPEND_UP_TO, TOKEN, 3)], TOKEN, amount(2)), PRESENT | KNOWN_AT_LEAST | LEFTOVER);
        // Two swaps that between them take all of it, a swap of the whole balance, and a later spend of the rest only may leave a part.
        let split = [op(KEEP, TOKEN, 5), op(SPEND_UP_TO, TOKEN, 2), op(SPEND, TOKEN, 3)];
        assert_eq!(report(NATIVE, &split, TOKEN, amount(1)), PRESENT | MAY_STAY);
        assert_eq!(report(NATIVE, &[op(KEEP_UNKNOWN, TOKEN, 0), op(TAKE_UP_TO_ALL, TOKEN, 0)], TOKEN, amount(1)), PRESENT | MAY_STAY);
        // A take of all of it takes the part that may stay too; a swap of a fixed amount of an unknown amount may take all of it (#2571).
        assert_eq!(report(NATIVE, &[op(KEEP, TOKEN, 5), op(SPEND_UP_TO, TOKEN, 5), op(TAKE_ALL, TOKEN, 0)], TOKEN, amount(0)), 0);
        assert_eq!(report(NATIVE, &[op(KEEP_UNKNOWN, TOKEN, 0), op(SPEND_UP_TO, TOKEN, 5)], TOKEN, amount(1)), PRESENT | MAY_STAY);
        // The router holds none of the token: nothing may stay.
        assert_eq!(report(NATIVE, &[op(SPEND_UP_TO, TOKEN, 5), op(TAKE_UP_TO_ALL, TOKEN, 0)], TOKEN, amount(0)), 0);
        // A sure leftover elsewhere is still a LEFTOVER, never with MAY_STAY.
        let both = [op(KEEP, TOKEN, 5), op(SPEND_UP_TO, TOKEN, 5), op(KEEP, NATIVE, 1)];
        assert_eq!(report(NATIVE, &both, TOKEN, amount(0)), PRESENT | KNOWN_AT_LEAST | LEFTOVER);
    }

    #[test]
    fn a_swap_paid_from_eth_the_router_holds_may_take_it_all_however_large_the_swap() {
        // The router wraps its ETH when it holds what the pool asks for, and the pool may ask for less than the swap's amount (#2434).
        for spent in [5, 9] {
            let ops = [op(KEEP, NATIVE, 5), op(SPEND_UP_TO, NATIVE, spent)];
            assert_eq!(report(NATIVE, &ops, NATIVE, amount(0)), PRESENT | KNOWN_AT_LEAST | MAY_STAY);
            assert_eq!(report(NATIVE, &ops, NATIVE, amount(1)), PRESENT | MAY_STAY);
        }
        let twice = [op(KEEP, NATIVE, 5), op(SPEND_UP_TO, NATIVE, 3), op(SPEND_UP_TO, NATIVE, 4)];
        assert_eq!(report(NATIVE, &twice, NATIVE, amount(1)), PRESENT | MAY_STAY);
        assert_eq!(report(NATIVE, &[op(SPEND_UP_TO, NATIVE, 5)], NATIVE, amount(0)), 0);
        // Flagged, a swap of more than the router is known to hold leaves the ETH shown, which all stays when the pool takes the whole
        // amount: the deliberate over-warning. A swap of no more than it holds follows the same rule as unflagged.
        let flagged = |spent: u64| Op { flag: true, ..op(SPEND_UP_TO, NATIVE, spent) };
        assert_eq!(report(NATIVE, &[op(KEEP, NATIVE, 5), flagged(9)], NATIVE, amount(5)), PRESENT | KNOWN_AT_LEAST | LEFTOVER);
        assert_eq!(report(NATIVE, &[op(KEEP, NATIVE, 5), flagged(5)], NATIVE, amount(0)), PRESENT | KNOWN_AT_LEAST | MAY_STAY);
        assert_eq!(report(NATIVE, &[op(KEEP, NATIVE, 5), flagged(3), flagged(4)], NATIVE, amount(2)), PRESENT | KNOWN_AT_LEAST | LEFTOVER);
        assert_eq!(report(NATIVE, &[flagged(5)], NATIVE, amount(0)), 0);
    }

    #[test]
    fn a_part_that_may_stay_keeps_its_rules_under_the_other_ops() {
        let may = [op(KEEP, TOKEN, 5), op(SPEND_UP_TO, TOKEN, 5)];
        let then = |next: Op| report(NATIVE, &[may[0], may[1], next], TOKEN, amount(1));
        assert_eq!(then(op(KEEP, TOKEN, 1)), PRESENT | KNOWN_AT_LEAST | LEFTOVER);
        assert_eq!(then(op(KEEP_UNKNOWN, TOKEN, 0)), PRESENT | LEFTOVER);
        assert_eq!(then(op(SPEND_UNKNOWN, TOKEN, 0)), PRESENT | MAY_STAY);
        assert_eq!(report(NATIVE, &[op(KEEP, TOKEN, 5), op(SPEND_UP_TO, TOKEN, 3), op(SPEND_UNKNOWN, TOKEN, 0)], TOKEN, amount(1)), PRESENT | MAY_STAY);
    }

    #[test]
    fn a_token_that_passes_between_two_pools_may_stay_and_what_was_held_before_is_still_held() {
        let after = |ops: &[Op], query: u64| report(NATIVE, ops, TOKEN, amount(query));
        let pass = op(MAY_KEEP, TOKEN, 0);
        // Alone, a part may stay; with an amount kept before, known or not, that amount is a sure leftover in either order.
        assert_eq!(after(&[pass], 1), PRESENT | MAY_STAY);
        assert_eq!(after(&[op(KEEP, TOKEN, 5), pass], 5), PRESENT | KNOWN_AT_LEAST | LEFTOVER);
        assert_eq!(after(&[op(KEEP_UNKNOWN, TOKEN, 0), pass], 1), PRESENT | LEFTOVER);
        assert_eq!(after(&[pass, op(KEEP, TOKEN, 5)], 5), PRESENT | KNOWN_AT_LEAST | LEFTOVER);
        assert_eq!(after(&[pass, pass], 1), PRESENT | MAY_STAY);
        // A spend of all that was kept leaves only the part that may stay, and a take of all leaves nothing.
        assert_eq!(after(&[op(KEEP, TOKEN, 5), pass, op(SPEND, TOKEN, 5)], 1), PRESENT | MAY_STAY);
        assert_eq!(after(&[op(KEEP, TOKEN, 5), pass, op(TAKE_ALL, TOKEN, 0)], 0), 0);
    }

    #[test]
    fn wrap_may_take_all_the_native_coin_and_leaves_the_token_unknown_only_when_it_is_surely_held_or_flagged() {
        // The wrap may take all the ETH, so a part of it may stay (#2571).
        let kept = [op(KEEP, NATIVE, 5), op(WRAP_ETH, TOKEN, 0)];
        assert_eq!(report(NATIVE, &kept, NATIVE, amount(1)), PRESENT | MAY_STAY);
        assert_eq!(report(NATIVE, &kept, TOKEN, amount(0)), MAY_STAY);
        let flagged = [op(KEEP, NATIVE, 5), Op { flag: true, ..op(WRAP_ETH, TOKEN, 0) }];
        assert_eq!(report(NATIVE, &flagged, TOKEN, amount(0)), PRESENT | LEFTOVER);
        // A token surely held becomes unknown and stays a sure leftover; a part that may stay stays as it was.
        assert_eq!(report(NATIVE, &[op(KEEP, TOKEN, 3), kept[0], kept[1]], TOKEN, amount(1)), PRESENT | LEFTOVER);
        let part = [op(KEEP, TOKEN, 3), op(SPEND_UP_TO, TOKEN, 3), kept[0], kept[1]];
        assert_eq!(report(NATIVE, &part, TOKEN, amount(0)), PRESENT | KNOWN_AT_LEAST | MAY_STAY);
        // Flagged, that part becomes unknown too: the named WRAP_ETH over-warning (FS-660 property 3, #2411, #2414).
        let flagged_part = [part[0], part[1], kept[0], flagged[1]];
        assert_eq!(report(NATIVE, &flagged_part, TOKEN, amount(0)), PRESENT | LEFTOVER);
        assert_eq!(report(NATIVE, &[op(WRAP_ETH, TOKEN, 0)], TOKEN, amount(0)), 0);
    }

    #[test]
    fn a_portion_pays_its_share_rounded_down_and_leaves_the_rest() {
        let half = PORTION_WHOLE / 2;
        let portion = |part: u64| Op { kind: PAY_PORTION, token: TOKEN, flag: false, amount: amount(part) };
        // Half of 100 pays 50, and a transfer of the other 50 leaves nothing (#2459).
        assert_eq!(report(NATIVE, &[op(KEEP, TOKEN, 100), portion(half), op(SPEND, TOKEN, 50)], TOKEN, amount(0)), 0);
        // Half of 101 pays 50, rounded down, so 51 surely stays, and a transfer of 50 leaves 1.
        let odd = [op(KEEP, TOKEN, 101), portion(half)];
        assert_eq!(report(NATIVE, &odd, TOKEN, amount(51)), PRESENT | KNOWN_AT_LEAST | LEFTOVER);
        assert_eq!(report(NATIVE, &odd, TOKEN, amount(52)), PRESENT | LEFTOVER);
        assert_eq!(report(NATIVE, &[odd[0], odd[1], op(SPEND, TOKEN, 50)], TOKEN, amount(1)), PRESENT | KNOWN_AT_LEAST | LEFTOVER);
        // The whole pays all of it, and none pays nothing.
        assert_eq!(report(NATIVE, &[op(KEEP, TOKEN, 7), portion(PORTION_WHOLE)], TOKEN, amount(0)), 0);
        assert_eq!(report(NATIVE, &[op(KEEP, TOKEN, 7), portion(0)], TOKEN, amount(7)), PRESENT | KNOWN_AT_LEAST | LEFTOVER);
        // A known amount with a part that may stay: 10 surely stays of 15 after a spend of up to 5, and half of it pays 5.
        let may = [op(KEEP, TOKEN, 15), op(SPEND_UP_TO, TOKEN, 5), portion(half)];
        assert_eq!(report(NATIVE, &may, TOKEN, amount(5)), PRESENT | KNOWN_AT_LEAST | LEFTOVER);
        assert_eq!(report(NATIVE, &may, TOKEN, amount(6)), PRESENT | LEFTOVER);
        // An unknown amount stays unknown below the whole, the whole pays all of it (#2571), and a token the router does not hold gets no
        // entry.
        assert_eq!(report(NATIVE, &[op(KEEP_UNKNOWN, TOKEN, 0), portion(half)], TOKEN, amount(0)), PRESENT | LEFTOVER);
        assert_eq!(report(NATIVE, &[op(KEEP_UNKNOWN, TOKEN, 0), portion(PORTION_WHOLE)], TOKEN, amount(0)), 0);
        assert_eq!(report(NATIVE, &[portion(half)], TOKEN, amount(0)), 0);
        // More than the whole reverts in the router, so the log is malformed, in any limb.
        assert_eq!(report(NATIVE, &[op(KEEP, TOKEN, 7), portion(PORTION_WHOLE + 1)], TOKEN, amount(0)), MALFORMED | LEFTOVER);
        let high = Op { amount: Amount([0, 1, 0, 0, 0]), ..portion(0) };
        assert_eq!(report(NATIVE, &[op(KEEP, TOKEN, 7), high], TOKEN, amount(0)), MALFORMED | LEFTOVER);
    }

    #[test]
    fn portion_of_is_exact_at_every_width() {
        let max = Amount([u64::MAX; 5]);
        assert_eq!(portion_of(max, PORTION_WHOLE), max);
        assert_eq!(portion_of(max, 0), Amount::ZERO);
        assert_eq!(portion_of(amount(101), PORTION_WHOLE / 2), amount(50));
        // Values from exact integer arithmetic (Python): known * part // 10**18.
        assert_eq!(
            portion_of(max, PORTION_WHOLE - 1),
            Amount([0x6a7e751880c3c95e, 0xa50197736d71e0de, 0xa019ba33b78c0619, 0x8da22e2dbc545f18, 0xffffffffffffffed])
        );
        assert_eq!(portion_of(max, 1), Amount([0x95818ae77f3c36a0, 0x5afe688c928e1f21, 0x5fe645cc4873f9e6, 0x725dd1d243aba0e7, 0x12]));
        assert_eq!(
            portion_of(max, 123_456_789_123_456_789),
            Amount([0xee284218b86d2bed, 0x844b8e4e831413b1, 0x4adbb1a25de555b1, 0xfc6fd7bf5e73cab4, 0x1f9add37c1215e5f])
        );
        assert_eq!(portion_of(Amount([u64::MAX, u64::MAX, u64::MAX, u64::MAX, 0]), PORTION_WHOLE / 2), Amount([u64::MAX, u64::MAX, u64::MAX, u64::MAX >> 1, 0]));
        assert_eq!(
            portion_of(Amount([12345, 0, 0, 0x100, 0]), 333_333_333_333_333_333),
            Amount([0x089366928402189f, 0x360f64941c1fb2e0, 0x5555555555554f2f, 0x55, 0])
        );
    }

    #[test]
    fn a_ninth_distinct_token_sets_overflow_and_is_not_stored() {
        let mut ops: Vec<Op> = (1..=8).map(|token| op(KEEP, token, 1)).collect();
        assert_eq!(report(NATIVE, &ops, 1, amount(1)), PRESENT | KNOWN_AT_LEAST | LEFTOVER);
        ops.push(op(KEEP, 9, 1));
        assert_eq!(report(NATIVE, &ops, 9, amount(0)), LEFTOVER | OVERFLOW);
    }

    #[test]
    fn a_ninth_token_that_needs_no_slot_does_not_overflow() {
        let full: Vec<Op> = (1..=8).map(|token| op(KEEP, token, 1)).collect();
        let without_a_slot = [
            op(KEEP, 9, 0),
            op(SPEND, 9, 1),
            op(SPEND_UNKNOWN, 9, 0),
            op(TAKE_ALL, 9, 0),
            op(SPEND_UP_TO, 9, 1),
            op(TAKE_UP_TO_ALL, 9, 0),
            op(PAY_PORTION, 9, 1),
        ];
        for ninth in without_a_slot {
            let ops: Vec<Op> = full.iter().copied().chain([ninth]).collect();
            assert_eq!(report(NATIVE, &ops, 9, amount(0)), LEFTOVER);
        }
        let passed: Vec<Op> = full.iter().copied().chain([op(MAY_KEEP, 9, 0)]).collect();
        assert_eq!(report(NATIVE, &passed, 9, amount(0)), LEFTOVER | OVERFLOW);
        let mut wrapped: Vec<Op> = (1..=7).map(|token| op(KEEP, token, 1)).collect();
        wrapped.extend([op(KEEP, NATIVE, 5), op(WRAP_ETH, 9, 0)]);
        assert_eq!(report(NATIVE, &wrapped, 9, amount(0)), LEFTOVER);
        let flagged: Vec<Op> = wrapped[..8].iter().copied().chain([Op { flag: true, ..op(WRAP_ETH, 9, 0) }]).collect();
        assert_eq!(report(NATIVE, &flagged, 9, amount(0)), LEFTOVER | OVERFLOW);
    }

    #[test]
    fn a_sum_above_320_bits_sets_overflow() {
        let max = Amount([u64::MAX; 5]);
        let ops = [Op { kind: KEEP, token: TOKEN, flag: false, amount: max }, Op { kind: KEEP, token: TOKEN, flag: false, amount: amount(1) }];
        assert_eq!(report(NATIVE, &ops, TOKEN, amount(0)), PRESENT | KNOWN_AT_LEAST | LEFTOVER | OVERFLOW);
    }

    #[test]
    fn a_wrap_of_the_native_coin_and_an_unknown_op_code_are_malformed() {
        assert_eq!(report(NATIVE, &[op(WRAP_ETH, NATIVE, 0)], TOKEN, amount(0)), MALFORMED | LEFTOVER);
        assert_eq!(report(NATIVE, &[op(99, TOKEN, 0)], TOKEN, amount(0)), MALFORMED | LEFTOVER);
    }

    #[test]
    fn report_flat_refuses_arrays_of_unequal_length_and_amounts_that_are_not_32_bytes() {
        let mut five = [0u8; 32];
        five[31] = 5;
        assert_eq!(report_flat(NATIVE, &[KEEP], &[], &[0], &five, TOKEN, &five), MALFORMED | LEFTOVER);
        assert_eq!(report_flat(NATIVE, &[KEEP], &[TOKEN], &[0], &five[1..], TOKEN, &five), MALFORMED | LEFTOVER);
        assert_eq!(report_flat(NATIVE, &[KEEP], &[TOKEN], &[0], &five, TOKEN, &five[1..]), MALFORMED | LEFTOVER);
        assert_eq!(
            report_flat(NATIVE, &[KEEP], &[TOKEN], &[0], &five, TOKEN, &five),
            PRESENT | KNOWN_AT_LEAST | LEFTOVER
        );
    }

    #[test]
    fn from_be32_reads_the_first_byte_as_the_most_significant() {
        let mut top = [0u8; 32];
        top[0] = 0x80;
        assert_eq!(Amount::from_be32(&top), Amount([0, 0, 0, 0x8000_0000_0000_0000, 0]));
        let mut low = [0u8; 32];
        low[31] = 1;
        assert_eq!(Amount::from_be32(&low), amount(1));
    }

    #[test]
    fn amount_arithmetic_is_exact_and_refuses_a_sum_above_320_bits() {
        assert_eq!(amount(5).minus(amount(2)), amount(3));
        assert_eq!(Amount([u64::MAX; 5]).checked_add(amount(1)), None);
        assert_eq!(amount(2).checked_add(amount(3)), Some(amount(5)));
        assert!(amount(3).at_least(amount(3)));
        assert!(!amount(2).at_least(amount(3)));
    }

    #[test]
    fn sums_to_is_exact_and_refuses_malformed_arrays() {
        assert!(sums_to(&[amount(2), amount(3)], amount(5)));
        assert!(!sums_to(&[amount(2), amount(3)], amount(6)));
        assert!(!sums_to(&[Amount([u64::MAX; 5]), amount(1)], Amount([u64::MAX; 5])));
        let zero = [0u8; 32];
        assert!(sums_to_flat(&[], &zero));
        assert!(!sums_to_flat(&[0u8; 33], &zero));
        assert!(!sums_to_flat(&zero, &zero[1..]));
    }

    /// `replay` as a loop that returns at the first op `apply` refuses, as it was before it became a fold (#2545).
    fn replay_by_loop(native: u32, ops: &[Op]) -> Option<Table> {
        let mut table = Table::empty();
        for op in ops {
            if !table.apply(native, op) {
                return None;
            }
        }
        Some(table)
    }

    #[test]
    fn replay_gives_what_the_loop_it_replaced_gave_on_random_logs() {
        // xorshift64: a fixed seed, so a failure repeats.
        let mut state: u64 = 0x2545_0000_9e37_79b9;
        let mut next = || {
            state ^= state << 13;
            state ^= state >> 7;
            state ^= state << 17;
            state
        };
        let (mut refused, mut overflowed) = (0, 0);
        for _ in 0..50_000 {
            let native = (next() % 12) as u32;
            let count = (next() % 24) as usize;
            let ops: Vec<Op> = (0..count)
                .map(|_| {
                    // Codes 0 and 11 are unknown (one op in 50); tokens 0 to 11 overflow the eight slots; amounts are small, a whole or
                    // more, any uint256, or at the top of 320 bits.
                    let kind = if next() % 50 == 0 { (next() % 2 * 11) as u32 } else { (1 + next() % 10) as u32 };
                    let token = (next() % 12) as u32;
                    let flag = next() % 2 == 0;
                    let mut amount = match next() % 4 {
                        0 => Amount([next() % 8, 0, 0, 0, 0]),
                        1 => Amount([PORTION_WHOLE - 1 + next() % 3, 0, 0, 0, 0]),
                        2 => Amount([next(), next(), next(), next(), 0]),
                        _ => Amount([u64::MAX, u64::MAX, u64::MAX, u64::MAX, next() % 2 * u64::MAX]),
                    };
                    // Most portions are at most the whole, so that most logs are not refused.
                    if kind == PAY_PORTION && next() % 10 != 0 {
                        amount = Amount([amount.0[0] % (PORTION_WHOLE + 1), 0, 0, 0, 0]);
                    }
                    Op { kind, token, flag, amount }
                })
                .collect();
            let (folded, looped) = (replay(native, &ops), replay_by_loop(native, &ops));
            assert_eq!(folded.map(|table| (table.entries, table.overflow)), looped.map(|table| (table.entries, table.overflow)), "{ops:?}");
            refused += usize::from(looped.is_none());
            overflowed += usize::from(looped.is_some_and(|table| table.overflow));
        }
        // The logs reach both refusals and overflows, so the comparison covers both.
        assert!(refused > 1_000 && overflowed > 100, "refused {refused}, overflowed {overflowed}");
    }
}

/// Every harness unwinds 50 times. Kani compares arrays of `u64` byte by byte (a `memcmp` of 40 bytes for an [`Amount`]), so the bound must
/// be above 40. The per-op proofs run over one entry and the fullness of the ledger, which are all an op reads of it. The accounting
/// (INV-C) is proved by induction over the log: the base is the replay of no ops, and the step is one op on a ledger in any state.
#[cfg(kani)]
mod proofs {
    use super::*;
    use core::sync::atomic::{AtomicBool, AtomicU32, AtomicU64, AtomicUsize, Ordering};

    impl kani::Arbitrary for Op {
        fn any() -> Op {
            Op { kind: kani::any(), token: kani::any(), flag: kani::any(), amount: any_amount() }
        }
    }

    fn any_amount() -> Amount {
        Amount(kani::any())
    }

    /// An amount a call can name: a uint256, so its top limb is zero.
    fn any_uint256() -> Amount {
        let limbs: [u64; 5] = kani::any();
        kani::assume(limbs[4] == 0);
        Amount(limbs)
    }

    /// An entry in any state: absent, unknown, a known amount of any width, or such an amount with a part that may stay.
    fn any_entry() -> Option<Held> {
        match kani::any::<u8>() % 4 {
            0 => None,
            1 => Some(Held::Unknown),
            2 => Some(Held::Known(any_amount())),
            _ => Some(Held::AtLeast(any_amount())),
        }
    }

    /// The amount an entry shows: its known amount (the surely held part of an `AtLeast`), or zero when it is unknown or absent.
    fn shown(entry: Option<Held>) -> Amount {
        match entry {
            Some(Held::Known(amount) | Held::AtLeast(amount)) => amount,
            _ => Amount::ZERO,
        }
    }

    /// The smaller of two amounts.
    fn least(a: Amount, b: Amount) -> Amount {
        if b.at_least(a) { a } else { b }
    }

    /// The amounts a single-token op moves for its token, by the rule of its op constant's KDoc: (deposited, removed, dropped). A spend of a swap the pool may fill
    /// in part removes at most its amount: what the pool does not take is the part that may stay, which the entry records, not an amount.
    fn moves(entry: Option<Held>, op: &Op) -> (Amount, Amount, Amount) {
        let zero = Amount::ZERO;
        let a = op.amount;
        match (op.kind, entry) {
            (KEEP, _) if a.is_zero() => (zero, zero, zero),
            (KEEP, Some(Held::Unknown)) => (a, zero, a),
            (KEEP, _) => (a, zero, zero),
            (KEEP_UNKNOWN, _) => (zero, zero, shown(entry)),
            (TAKE_ALL | TAKE_UP_TO_ALL, _) => (zero, shown(entry), zero),
            (SPEND_UP_TO, Some(Held::Known(k) | Held::AtLeast(k))) if op.flag && !k.at_least(a) => (zero, zero, zero),
            (SPEND | SPEND_UP_TO, Some(Held::Known(k) | Held::AtLeast(k))) => (zero, least(a, k), zero),
            (SPEND_UNKNOWN, Some(Held::Known(k) | Held::AtLeast(k))) => (zero, zero, k),
            (PAY_PORTION, Some(Held::Known(_) | Held::AtLeast(_))) => (zero, portion_paid(), zero),
            _ => (zero, zero, zero),
        }
    }

    /// The entry after one op on its token, and whether the op overflows: the rule of its op constant's KDoc, transcribed separately from `change`.
    fn expected(entry: Option<Held>, op: &Op, full: bool) -> (Option<Held>, bool) {
        let a = op.amount;
        // What a spend of at most `a` surely leaves of `k`, the part that may stay included.
        let up_to = |k: Amount| Some(Held::AtLeast(if a.at_least(k) { Amount::ZERO } else { k.minus(a) }));
        match (op.kind, entry) {
            (KEEP, _) if a.is_zero() => (entry, false),
            (KEEP, None) => (Some(Held::Known(a)), full),
            (KEEP, Some(Held::Known(k))) => match k.checked_add(a) {
                Some(sum) => (Some(Held::Known(sum)), false),
                None => (entry, true),
            },
            (KEEP, Some(Held::AtLeast(k))) => match k.checked_add(a) {
                Some(sum) => (Some(Held::AtLeast(sum)), false),
                None => (entry, true),
            },
            (KEEP, Some(Held::Unknown)) => (entry, false),
            (KEEP_UNKNOWN, _) => (Some(Held::Unknown), entry.is_none() && full),
            (TAKE_ALL, _) => (None, false),
            (SPEND, Some(Held::Known(k))) => (if a.at_least(k) { None } else { Some(Held::Known(k.minus(a))) }, false),
            (SPEND_UP_TO, Some(Held::Known(k) | Held::AtLeast(k))) if op.flag && !k.at_least(a) => (entry, false),
            (SPEND | SPEND_UP_TO, Some(Held::AtLeast(k))) => (up_to(k), false),
            (SPEND_UP_TO, Some(Held::Known(k))) => (up_to(k), false),
            (TAKE_UP_TO_ALL, Some(_)) => (Some(Held::AtLeast(Amount::ZERO)), false),
            (MAY_KEEP, None | Some(Held::Known(_))) => (Some(Held::AtLeast(shown(entry))), entry.is_none() && full),
            // A spend of zero takes nothing; any other spend may take all of the token, which leaves only a part that may stay (#2571).
            (SPEND | SPEND_UP_TO, Some(Held::Unknown)) if a.is_zero() => (entry, false),
            (SPEND | SPEND_UP_TO, Some(Held::Unknown)) => (Some(Held::AtLeast(Amount::ZERO)), false),
            (SPEND_UNKNOWN, Some(_)) => (Some(Held::AtLeast(Amount::ZERO)), false),
            // `portion_paid` is what the router pays of `k`, `k * parts / 10^18` rounded down (islands/lean/RouterPortion.lean).
            (PAY_PORTION, Some(Held::Known(k))) => {
                let paid = portion_paid();
                (if paid.at_least(k) { None } else { Some(Held::Known(k.minus(paid))) }, false)
            }
            (PAY_PORTION, Some(Held::AtLeast(k))) => (Some(Held::AtLeast(k.minus(portion_paid()))), false),
            (PAY_PORTION, Some(Held::Unknown)) if a == Amount([PORTION_WHOLE, 0, 0, 0, 0]) => (None, false),
            _ => (entry, false),
        }
    }

    /// What the stand-in for `portion_of` saw and gave: the number of calls, the known amount and the parts it was asked about, and the
    /// amount it answered.
    static PORTION_CALLS: AtomicUsize = AtomicUsize::new(0);
    static PORTION_KNOWN: [AtomicU64; 5] = [const { AtomicU64::new(0) }; 5];
    static PORTION_PART: AtomicU64 = AtomicU64::new(0);
    static PORTION_PAID: [AtomicU64; 5] = [const { AtomicU64::new(0) }; 5];

    /// The amount the last call of the stand-in for `portion_of` answered.
    fn portion_paid() -> Amount {
        load_amount(&PORTION_PAID)
    }

    /// Stands in for `portion_of`, which islands/lean/RouterPortion.lean proves is `known * part / PORTION_WHOLE` rounded down for every
    /// `known` and every `part` up to PORTION_WHOLE, and so at most `known` (FS-660). It checks that precondition and answers any amount up
    /// to `known`, the same one when it is asked again about the same amount and parts, as the function does. Kani cannot run the function
    /// itself: its product and its division at 320 bits do not finish. What holds for every answer it allows holds for the function.
    fn portion_of_as_proved(known: Amount, part: u64) -> Amount {
        assert!(part <= PORTION_WHOLE);
        let again = PORTION_CALLS.load(Ordering::Relaxed) > 0
            && load_amount(&PORTION_KNOWN) == known
            && PORTION_PART.load(Ordering::Relaxed) == part;
        let paid = if again { portion_paid() } else { any_amount() };
        kani::assume(known.at_least(paid));
        PORTION_CALLS.fetch_add(1, Ordering::Relaxed);
        store_amount(&PORTION_KNOWN, known);
        PORTION_PART.store(part, Ordering::Relaxed);
        store_amount(&PORTION_PAID, paid);
        paid
    }

    /// PAY_PORTION follows its rule on every entry state, for every amount, flagged or not, with the ledger full or not (FS-660 POST-5,
    /// #2459). A portion above the whole is malformed. Otherwise the op never overflows and balances for its token: a known amount loses
    /// exactly what the router pays of it, and its entry goes only when that is all of it, so a part that is left stays a sure leftover; a
    /// known amount with a part that may stay loses what the router pays of that amount; an unknown amount is left as it is below the
    /// whole, and the whole pays all of it, so its entry goes; a token with no entry is left as it is. What the router pays is asked once, of the entry's known amount and the op's parts.
    #[kani::proof]
    #[kani::stub(portion_of, portion_of_as_proved)]
    #[kani::unwind(50)]
    fn a_portion_takes_out_what_the_router_pays() {
        let entry = any_entry();
        let op = Op { kind: PAY_PORTION, token: 0, flag: kani::any(), amount: any_uint256() };
        let full: bool = kani::any();
        if !Amount([PORTION_WHOLE, 0, 0, 0, 0]).at_least(op.amount) {
            assert!(change(entry, &op, full).is_none());
            return;
        }
        check_single(entry, &op, full);
        match entry {
            Some(Held::Known(k) | Held::AtLeast(k)) => {
                assert_eq!(PORTION_CALLS.load(Ordering::Relaxed), 1);
                assert_eq!(load_amount(&PORTION_KNOWN), k);
                assert_eq!(PORTION_PART.load(Ordering::Relaxed), op.amount.0[0]);
            }
            _ => assert_eq!(PORTION_CALLS.load(Ordering::Relaxed), 0),
        }
    }

    /// Checks one single-token op on one entry, with the ledger full or not: the overflow flag; when there is no overflow, the entry after
    /// the op; and that the amounts balance, so what the entry showed plus what the op deposited is what it now shows plus what the op
    /// removed and dropped.
    fn check_single(entry: Option<Held>, op: &Op, full: bool) {
        let (after, overflow) = change(entry, op, full).unwrap();
        let (expected_after, expected_overflow) = expected(entry, op, full);
        assert_eq!(overflow, expected_overflow);
        if !overflow {
            assert_eq!(after, expected_after);
            let (deposited, removed, dropped) = moves(entry, op);
            let left = shown(entry).checked_add(deposited).unwrap();
            let right = shown(after).checked_add(removed).unwrap().checked_add(dropped).unwrap();
            assert_eq!(left, right);
        }
    }

    /// Checks WRAP_ETH on the entries of the native coin and of another token, with the ledger full or not.
    fn check_wrap(native: Option<Held>, wrapped: Option<Held>, flag: bool, full: bool) {
        let (native_after, wrapped_after, overflow) = wrap(native, wrapped, flag, full);
        let wraps = native.is_some() && (flag || wrapped.is_some_and(Held::surely_held));
        assert_eq!(overflow, wraps && wrapped.is_none() && full);
        if !overflow {
            assert_eq!(native_after, if native.is_some() { Some(Held::AtLeast(Amount::ZERO)) } else { native });
            assert_eq!(wrapped_after, if wraps { Some(Held::Unknown) } else { wrapped });
            // Each entry balances with the amounts WRAP_ETH's KDoc says the wrap drops: what it showed is what it shows now plus what was dropped.
            let (native_dropped, wrapped_dropped) = wrap_drops(native, wrapped, flag);
            assert_eq!(shown(native), shown(native_after).checked_add(native_dropped).unwrap());
            assert_eq!(shown(wrapped), shown(wrapped_after).checked_add(wrapped_dropped).unwrap());
        }
    }

    /// KEEP follows its rule on every entry state, with the ledger full or not: a known amount grows by the deposit, an unknown one drops
    /// it, and an entry with no free slot to go in overflows.
    #[kani::proof]
    #[kani::unwind(50)]
    fn keep_follows_its_rule() {
        let op = Op { kind: KEEP, token: 0, flag: false, amount: any_uint256() };
        check_single(any_entry(), &op, kani::any());
    }

    /// SPEND takes out exactly the smaller of the amount and what is held, removes the entry exactly when the amount is at least what is
    /// held, and leaves the rest held, so no amount is taken twice.
    #[kani::proof]
    #[kani::unwind(50)]
    fn spend_takes_at_most_what_is_held() {
        let op = Op { kind: SPEND, token: 0, flag: false, amount: any_uint256() };
        check_single(any_entry(), &op, kani::any());
    }

    /// SPEND_UP_TO and TAKE_UP_TO_ALL, the ops of a swap the pool may fill in part, follow their rules on every entry state, with the ledger full or not, and balance for their entry.
    // The op is never PAY_PORTION, but its kind is symbolic, so CBMC encodes `portion_of` unless it is stubbed (#2459).
    #[kani::proof]
    #[kani::stub(portion_of, portion_of_as_proved)]
    #[kani::unwind(50)]
    fn a_swap_the_pool_may_fill_in_part_follows_its_rule() {
        let kind = if kani::any() { SPEND_UP_TO } else { TAKE_UP_TO_ALL };
        check_single(any_entry(), &Op { kind, token: 0, flag: kani::any(), amount: any_uint256() }, kani::any());
    }

    /// What SPEND_UP_TO shows as held is what is sure but in one case (FS-660 POST-5, #2434): for every amount `known` held, with or without
    /// a part that may stay, every swap amount, flagged or not, and every `asked` the pool may ask for (at most the amount, and at most what
    /// the router holds, or pay() takes none of it), the entry after shows no more than stays, and for the most the pool may ask for,
    /// exactly what stays. The one case is the deliberate over-warning: flagged, with less held than the amount, the entry is left as it is,
    /// which is what stays when the pool asks for the whole amount (pay() cannot wrap it), though a part fill may take it.
    #[kani::proof]
    #[kani::unwind(50)]
    fn a_spend_up_to_shows_what_surely_stays() {
        let known = any_amount();
        let amount = any_uint256();
        let asked = any_amount();
        kani::assume(amount.at_least(asked) && known.at_least(asked));
        let entry = if kani::any() { Held::Known(known) } else { Held::AtLeast(known) };
        let flag: bool = kani::any();
        let (after, _) = change(Some(entry), &Op { kind: SPEND_UP_TO, token: 0, flag, amount }, kani::any()).unwrap();
        assert!(after.is_some());
        if flag && !known.at_least(amount) {
            assert_eq!(after, Some(entry));
        } else {
            assert!(known.minus(asked).at_least(shown(after)));
            if asked == least(amount, known) {
                assert_eq!(shown(after), known.minus(asked));
            }
        }
    }

    /// The part of a swap that may stay is never a sure leftover (FS-660 POST-5, #2368): on every entry state, with the ledger full or not,
    /// an op of a swap the pool may fill in part never overflows, never makes its token surely held when it was not, and never takes out a
    /// token the router holds: its entry stays, so what the pool does not take is reported as LEFTOVER (a part that was surely held before)
    /// or as MAY_STAY.
    // The op is never PAY_PORTION, but its kind is symbolic, so CBMC encodes `portion_of` unless it is stubbed (#2459).
    #[kani::proof]
    #[kani::stub(portion_of, portion_of_as_proved)]
    #[kani::unwind(50)]
    fn a_part_that_may_stay_is_never_a_sure_leftover() {
        let kind = if kani::any() { SPEND_UP_TO } else { TAKE_UP_TO_ALL };
        let entry = any_entry();
        let (after, overflow) = change(entry, &Op { kind, token: 0, flag: kani::any(), amount: any_uint256() }, kani::any()).unwrap();
        assert!(!overflow);
        assert_eq!(after.is_some(), entry.is_some());
        if after.is_some_and(Held::surely_held) {
            assert!(entry.is_some_and(Held::surely_held));
        }
    }

    /// A token that passes through the router between two pools of one swap (FS-660 POST-5, #2414): on every entry state the ledger can hold,
    /// with the ledger full or not, MAY_KEEP follows its rule and balances, overflows exactly when the token has no entry and no slot is
    /// free, and otherwise leaves an entry that shows the amount it showed before and is surely held exactly when it was. So it never
    /// erases an amount the router surely holds, and the part that may stay is never a sure leftover.
    /// `no_op_leaves_a_known_amount_of_zero` proves that the ledger holds no known amount of zero.
    #[kani::proof]
    #[kani::unwind(50)]
    fn a_token_between_two_pools_never_changes_what_is_surely_held() {
        let entry = any_entry();
        kani::assume(!known_zero(entry));
        let full: bool = kani::any();
        let op = Op { kind: MAY_KEEP, token: 0, flag: kani::any(), amount: any_uint256() };
        check_single(entry, &op, full);
        let (after, overflow) = change(entry, &op, full).unwrap();
        assert_eq!(overflow, entry.is_none() && full);
        if !overflow {
            assert!(after.is_some());
            assert_eq!(shown(after), shown(entry));
            assert_eq!(after.is_some_and(Held::surely_held), entry.is_some_and(Held::surely_held));
        }
    }

    /// Whether an entry is a known amount of zero, which the ledger never holds.
    fn known_zero(entry: Option<Held>) -> bool {
        matches!(entry, Some(Held::Known(known)) if known.is_zero())
    }

    /// No op gives a token a known amount of zero: an entry that is not one is not one after any op, WRAP_ETH included. The ledger starts
    /// empty (`replay_of_no_ops_holds_nothing`) and `apply` writes only these entries, so no log of any length leaves one.
    #[kani::proof]
    #[kani::stub(portion_of, portion_of_as_proved)]
    #[kani::unwind(50)]
    fn no_op_leaves_a_known_amount_of_zero() {
        let entry = any_entry();
        let other = any_entry();
        kani::assume(!known_zero(entry) && !known_zero(other));
        if let Some((after, _)) = change(entry, &Op { amount: any_uint256(), ..kani::any() }, kani::any()) {
            assert!(!known_zero(after));
        }
        let (native, wrapped, _) = wrap(entry, other, kani::any(), kani::any());
        assert!(!known_zero(native) && !known_zero(wrapped));
    }

    /// Whether the router may hold `balance` of a token whose entry is `entry` (FS-660 POST-5, #2571): nothing with no entry, exactly a
    /// known amount, at least the known amount of an entry with a part that may stay, and a positive amount when the amount is not known.
    /// So a surely held entry (`Held::surely_held`) other than a known amount of zero, which the ledger never holds, allows only a positive
    /// balance.
    fn fits(entry: Option<Held>, balance: Amount) -> bool {
        match entry {
            None => balance.is_zero(),
            Some(Held::Known(known)) => balance == known,
            Some(Held::AtLeast(known)) => balance.at_least(known),
            Some(Held::Unknown) => !balance.is_zero(),
        }
    }

    /// Whether a run of the single-token op `op` may turn the router's balance of its token from `before` into `after`, by the KDoc of
    /// its op constant: KEEP adds its amount; KEEP_UNKNOWN adds a positive amount, a swap's output; TAKE_ALL takes all; SPEND takes its
    /// amount and no more than is held; SPEND_UNKNOWN and TAKE_UP_TO_ALL take any part, all included; SPEND_UP_TO takes any part up to its
    /// amount, as the pool may take less; MAY_KEEP takes nothing and may add; PAY_PORTION takes `paid` (`portion_run`).
    fn may_run(op: &Op, before: Amount, after: Amount, paid: Amount) -> bool {
        let a = op.amount;
        match op.kind {
            KEEP => before.checked_add(a) == Some(after),
            KEEP_UNKNOWN => after.at_least(before) && after != before,
            TAKE_ALL => after.is_zero(),
            SPEND => after == if a.at_least(before) { Amount::ZERO } else { before.minus(a) },
            SPEND_UNKNOWN | TAKE_UP_TO_ALL => before.at_least(after),
            SPEND_UP_TO => before.at_least(after) && after.checked_add(a).is_some_and(|sum| sum.at_least(before)),
            MAY_KEEP => after.at_least(before),
            PAY_PORTION => before.at_least(paid) && after == before.minus(paid),
            _ => false,
        }
    }

    /// What a PAY_PORTION of `part` parts pays of a balance `before`: any amount that islands/lean/RouterPortion.lean proves of
    /// `before * part / PORTION_WHOLE` rounded down, for `part` at most the whole. It is at most `before`
    /// (`portion_of_pays_at_most_the_known_amount`), all of it for the whole (`the_whole_portion_pays_all`), less than a positive `before`
    /// below the whole (`a_portion_below_the_whole_leaves_some`), and, against what the stand-in for `portion_of` answered for the entry's
    /// known amount, the same for the same balance and no smaller a rest for a larger one (`a_portion_leaves_no_less_of_more`).
    fn portion_run(before: Amount, part: u64) -> Amount {
        let paid = any_amount();
        kani::assume(before.at_least(paid));
        kani::assume(part != PORTION_WHOLE || paid == before);
        kani::assume(part == PORTION_WHOLE || before.is_zero() || paid != before);
        if PORTION_CALLS.load(Ordering::Relaxed) > 0 {
            let (known, known_paid) = (load_amount(&PORTION_KNOWN), portion_paid());
            kani::assume(before != known || paid == known_paid);
            kani::assume(!before.at_least(known) || before.minus(paid).at_least(known.minus(known_paid)));
        }
        paid
    }

    /// No rule shows a sure leftover that a run may empty, and none hides one that every run keeps (FS-660 POST-5 and POST-6, #2571): for every entry state but a known amount of
    /// zero (`no_op_leaves_a_known_amount_of_zero`), every balance of the token the entry allows (`fits`), every well-formed op of the
    /// nine single-token kinds, the ledger full or not, and every balance a run of the op may leave (`may_run`), the entry the rule gives
    /// allows that balance, but for the one deliberate over-warning, the flagged SPEND_UP_TO of more than is known to be held (#2434). So
    /// an entry the rule leaves surely held is positive in every run: a rule that may take all of the token, a spend of an amount that is
    /// not known included, leaves at most a part that may stay. The ledger starts empty, which allows only balances of zero
    /// (`replay_of_no_ops_holds_nothing`), and the frame lemmas keep every other token's entry, so after a log of any length every balance
    /// a run may leave fits its entry, and LEFTOVER (`leftover_is_exactly_a_surely_held_entry`) is set only when every run leaves
    /// something in the router.
    #[kani::proof]
    #[kani::stub(portion_of, portion_of_as_proved)]
    #[kani::unwind(50)]
    fn no_rule_shows_a_sure_leftover_that_a_run_may_empty() {
        let entry = any_entry();
        kani::assume(!known_zero(entry));
        let op = any_single_token_op();
        let before = any_amount();
        kani::assume(fits(entry, before));
        let (rule, overflow) = change(entry, &op, kani::any()).unwrap();
        if overflow {
            return;
        }
        let paid = portion_run(before, op.amount.0[0]);
        let after = any_amount();
        kani::assume(may_run(&op, before, after, paid));
        let over_warns =
            op.kind == SPEND_UP_TO && op.flag && matches!(entry, Some(Held::Known(known) | Held::AtLeast(known)) if !known.at_least(op.amount));
        if !over_warns {
            assert!(fits(rule, after));
            assert!(!rule.is_some_and(Held::surely_held) || !after.is_zero());
        }
        // No missed leftover: an entry the rule leaves not surely held, or without an entry, has a run that empties the router of the token.
        if !rule.is_some_and(Held::surely_held) {
            let (start, spent) = emptying_run(entry, &op);
            assert!(fits(entry, start) && may_run(&op, start, Amount::ZERO, spent));
        }
    }

    /// A run of the single-token op `op` from a balance its entry `entry` allows that may empty the router of the token, as
    /// (balance before, what a PAY_PORTION pays): the least balance the entry allows, the op's amount for a spend of an amount that is not
    /// known, and the whole of a portion, which `portion_of` answered for a known amount, and which is all of an amount that is not known
    /// (`the_whole_portion_pays_all`). `no_rule_shows_a_sure_leftover_that_a_run_may_empty` checks it is a run and leaves zero whenever the
    /// rule leaves the entry not surely held, so no rule hides a leftover that every run keeps.
    fn emptying_run(entry: Option<Held>, op: &Op) -> (Amount, Amount) {
        match entry {
            Some(Held::Known(known) | Held::AtLeast(known)) => (known, if op.kind == PAY_PORTION { portion_paid() } else { Amount::ZERO }),
            Some(Held::Unknown) if matches!(op.kind, SPEND | SPEND_UP_TO) => (op.amount, Amount::ZERO),
            Some(Held::Unknown) => (Amount([1, 0, 0, 0, 0]), Amount([1, 0, 0, 0, 0])),
            None => (Amount::ZERO, Amount::ZERO),
        }
    }

    /// No wrap shows a sure leftover that a run may empty (FS-660 POST-5 and POST-6, #2571): for every entry state of the native coin and
    /// of the wrapped token but a known amount of zero, every balance of each that its entry allows, `flag` either way and the ledger full
    /// or not, the entries WRAP_ETH gives allow the balances every run of the wrap leaves. A run, by the KDoc of WRAP_ETH: with no native
    /// entry nothing changes; otherwise the router wraps any part of its native coin, all of it included, in place of the token, which
    /// keeps its balance, or with `flag` holds a positive amount of it from an earlier step.
    #[kani::proof]
    #[kani::unwind(50)]
    fn no_wrap_shows_a_sure_leftover_that_a_run_may_empty() {
        let (native, wrapped) = (any_entry(), any_entry());
        kani::assume(!known_zero(native) && !known_zero(wrapped));
        let flag: bool = kani::any();
        let (native_before, wrapped_before) = (any_amount(), any_amount());
        kani::assume(fits(native, native_before) && fits(wrapped, wrapped_before));
        let (native_rule, wrapped_rule, overflow) = wrap(native, wrapped, flag, kani::any());
        if overflow {
            return;
        }
        let (native_after, wrapped_after) = (any_amount(), any_amount());
        if native.is_none() {
            kani::assume(native_after == native_before && wrapped_after == wrapped_before);
        } else {
            kani::assume(native_before.at_least(native_after));
            kani::assume(if flag { !wrapped_after.is_zero() } else { wrapped_after == wrapped_before });
        }
        assert!(fits(native_rule, native_after));
        assert!(fits(wrapped_rule, wrapped_after));
    }

    /// TAKE_ALL, KEEP_UNKNOWN, SPEND_UNKNOWN and WRAP_ETH follow their rules on every entry state, with the ledger full or not.
    #[kani::proof]
    #[kani::unwind(50)]
    fn take_all_unknown_and_wrap_follow_their_rules() {
        let full: bool = kani::any();
        match kani::any::<u8>() % 4 {
            0 => check_single(any_entry(), &Op { kind: TAKE_ALL, token: 0, flag: false, amount: Amount::ZERO }, full),
            1 => check_single(any_entry(), &Op { kind: KEEP_UNKNOWN, token: 0, flag: false, amount: Amount::ZERO }, full),
            2 => check_single(any_entry(), &Op { kind: SPEND_UNKNOWN, token: 0, flag: false, amount: any_uint256() }, full),
            _ => check_wrap(any_entry(), any_entry(), kani::any(), full),
        }
    }

    /// The amount arithmetic the rules use is exact: a sum is the exact sum when it fits in 320 bits and is refused otherwise, the
    /// comparison is the borrow of the exact difference, and the difference of a larger amount adds back to it.
    #[kani::proof]
    #[kani::unwind(50)]
    fn amount_arithmetic_is_exact() {
        let a = any_amount();
        let b = any_amount();
        let exact = wide_add(widen(a), b);
        match a.checked_add(b) {
            Some(sum) => {
                assert_eq!(exact[5], 0);
                assert_eq!(sum.0, [exact[0], exact[1], exact[2], exact[3], exact[4]]);
            }
            None => assert!(exact[5] != 0),
        }
        let ge = !borrows(a, b);
        assert_eq!(a.at_least(b), ge);
        if ge {
            assert_eq!(a.minus(b).checked_add(b), Some(a));
        }
    }

    /// Whether `a - b` borrows out of the top limb, by 128-bit borrows of its own: exactly when `a` is below `b`. It is a model of the
    /// comparison that shares no code or limb order with `at_least`.
    fn borrows(a: Amount, b: Amount) -> bool {
        let mut borrow: u128 = 0;
        for index in 0..5 {
            borrow = u128::from(u128::from(a.0[index]) < u128::from(b.0[index]) + borrow);
        }
        borrow != 0
    }

    /// An amount in six limbs, so that sums of a few amounts are exact.
    fn widen(a: Amount) -> [u64; 6] {
        [a.0[0], a.0[1], a.0[2], a.0[3], a.0[4], 0]
    }

    /// The sum of a six-limb value and an amount, by 128-bit carries of its own. It is exact for the sums of up to three amounts this module
    /// forms, whose sixth limb stays below 3.
    fn wide_add(a: [u64; 6], b: Amount) -> [u64; 6] {
        let b = widen(b);
        let mut out = [0u64; 6];
        let mut carry: u128 = 0;
        for index in 0..6 {
            let total = u128::from(a[index]) + u128::from(b[index]) + carry;
            out[index] = total as u64;
            carry = total >> 64;
        }
        out
    }

    /// A ledger in any state: each slot empty or holding any token, even a token another slot holds, and the overflow flag either way.
    fn any_ledger() -> Table {
        let mut table = Table { entries: [None; SLOTS], overflow: kani::any() };
        for slot in table.entries.iter_mut() {
            if kani::any() {
                *slot = Some(Entry { token: kani::any(), held: any_held() });
            }
        }
        table
    }

    /// What WRAP_ETH drops, by its KDoc: (from the native coin, from the wrapped token). It deposits and removes nothing. The native coin's
    /// known amount is dropped, and the wrapped token's when the router holds native coin and the token is flagged or surely held.
    fn wrap_drops(native: Option<Held>, wrapped: Option<Held>, flag: bool) -> (Amount, Amount) {
        let wraps = native.is_some() && (flag || wrapped.is_some_and(Held::surely_held));
        (shown(native), if wraps { shown(wrapped) } else { Amount::ZERO })
    }

    /// The amounts one op moves for `token` in the ledger `pre`, by the rule of its op constant's KDoc: (deposited, removed, dropped). An op other than WRAP_ETH
    /// moves amounts only for its own token, by `moves`. WRAP_ETH drops amounts by `wrap_drops`.
    fn moves_for(pre: &Table, native: u32, op: &Op, token: u32) -> (Amount, Amount, Amount) {
        let zero = Amount::ZERO;
        if op.kind != WRAP_ETH {
            return if token == op.token { moves(pre.held(token), op) } else { (zero, zero, zero) };
        }
        let (native_dropped, wrapped_dropped) = wrap_drops(pre.held(native), pre.held(op.token), op.flag);
        if token == native {
            (zero, zero, native_dropped)
        } else if token == op.token {
            (zero, zero, wrapped_dropped)
        } else {
            (zero, zero, zero)
        }
    }

    /// The induction step of POST-6 (INV-C), on `apply` itself: for a ledger in any state, any op of the ten kinds (a WRAP_ETH never of
    /// the native coin, a PAY_PORTION never above the whole, which is malformed), any native coin and any token, an op that leaves no
    /// overflow keeps that token balanced. What the ledger showed for the token, plus what the op deposited for it, is what the ledger shows
    /// now, plus what the op removed and dropped for it, in exact arithmetic. The op is never malformed, and the overflow flag only rises.
    /// The amounts the op moves are read after it runs, as a PAY_PORTION removes what the stand-in for `portion_of` answered.
    #[kani::proof]
    #[kani::stub(portion_of, portion_of_as_proved)]
    #[kani::unwind(50)]
    fn apply_keeps_every_token_balanced() {
        let native: u32 = kani::any();
        let kind: u32 = kani::any();
        kani::assume((KEEP..=PAY_PORTION).contains(&kind));
        let op = Op { kind, token: kani::any(), flag: kani::any(), amount: any_uint256() };
        kani::assume(kind != WRAP_ETH || op.token != native);
        kani::assume(kind != PAY_PORTION || Amount([PORTION_WHOLE, 0, 0, 0, 0]).at_least(op.amount));
        let token: u32 = kani::any();
        let pre = any_ledger();
        let mut post = pre;
        assert!(post.apply(native, &op));
        let (deposited, removed, dropped) = moves_for(&pre, native, &op, token);
        assert!(!pre.overflow || post.overflow);
        if !post.overflow {
            let before = wide_add(widen(shown(pre.held(token))), deposited);
            let after = wide_add(wide_add(widen(shown(post.held(token))), removed), dropped);
            for index in 0..6 {
                assert_eq!(before[index], after[index]);
            }
        }
    }

    /// What the stand-in for `replay_step` saw and gave, for `replay_steps_through_every_op_in_order`: the number of calls, the native coin
    /// and the address of the first op the proof passes to `replay`, whether every call was passed that native coin, the op at the address of
    /// its own index and the outcome the call before it gave, and the tag of the last outcome given (0 for a refusal, `n + 1` for the
    /// ledger `tagged(n)`; the first call is owed the empty ledger, `tagged(0)`).
    static STEP_CALLS: AtomicUsize = AtomicUsize::new(0);
    static STEP_NATIVE: AtomicU32 = AtomicU32::new(0);
    static STEP_OPS: AtomicUsize = AtomicUsize::new(0);
    static STEP_IN_ORDER: AtomicBool = AtomicBool::new(true);
    static STEP_LAST: AtomicU32 = AtomicU32::new(1);

    /// A ledger that marks step `n`: empty for 0, and otherwise one unknown entry of token `n`.
    fn tagged(n: u32) -> Table {
        let mut table = Table::empty();
        if n > 0 {
            table.entries[0] = Some(Entry { token: n, held: Held::Unknown });
        }
        table
    }

    /// The outcome of tag `tag`: a refusal for 0, and the ledger `tagged(tag - 1)` otherwise.
    fn untag(tag: u32) -> Option<Table> {
        tag.checked_sub(1).map(tagged)
    }

    /// Whether `outcome` is the outcome of tag `tag`.
    fn is_tag(outcome: Option<Table>, tag: u32) -> bool {
        match (outcome, untag(tag)) {
            (None, None) => true,
            (Some(table), Some(want)) => table.entries == want.entries && table.overflow == want.overflow,
            _ => false,
        }
    }

    /// Stands in for `replay_step`, as any step: checks what it is passed against the order of the ops, and gives a refusal or a ledger
    /// that no earlier call gave.
    fn recording_step(native: u32, outcome: Option<Table>, op: &Op) -> Option<Table> {
        let calls = STEP_CALLS.load(Ordering::Relaxed);
        let in_order = native == STEP_NATIVE.load(Ordering::Relaxed)
            && op as *const Op as usize == STEP_OPS.load(Ordering::Relaxed) + calls * core::mem::size_of::<Op>()
            && is_tag(outcome, STEP_LAST.load(Ordering::Relaxed));
        if !in_order {
            STEP_IN_ORDER.store(false, Ordering::Relaxed);
        }
        let tag = if kani::any() { 0 } else { calls as u32 + 2 };
        STEP_CALLS.store(calls + 1, Ordering::Relaxed);
        STEP_LAST.store(tag, Ordering::Relaxed);
        untag(tag)
    }

    /// Checks `replay` on `ops` with the recording stand-in for `replay_step`.
    fn check_replay(ops: &[Op]) {
        let native: u32 = kani::any();
        STEP_NATIVE.store(native, Ordering::Relaxed);
        STEP_OPS.store(ops.as_ptr() as usize, Ordering::Relaxed);
        let outcome = replay(native, ops);
        assert_eq!(STEP_CALLS.load(Ordering::Relaxed), ops.len());
        assert!(STEP_IN_ORDER.load(Ordering::Relaxed));
        assert!(is_tag(outcome, STEP_LAST.load(Ordering::Relaxed)));
    }

    /// `replay` is `replay_step` over every op of the log in order, from the empty ledger (FS-660 POST-6): on logs of up to four ops, the
    /// step is called once per op, op i at call i with the native coin, the first call is passed the empty ledger and every later call the
    /// outcome the call before it gave, and `replay` gives the last outcome. The stand-in is any step, so this holds whatever each step
    /// gives. `replay` is `Iterator::fold` over the ops (the trusted base), which runs this way for a log of any length, and
    /// `replay_step_applies_or_refuses` proves the step.
    #[kani::proof]
    #[kani::stub(replay_step, recording_step)]
    #[kani::unwind(50)]
    fn replay_steps_through_every_op_in_order() {
        let ops = [Op { kind: 0, token: 0, flag: false, amount: Amount::ZERO }; 4];
        // Each length is a call of its own, so the fold runs a fixed number of times.
        match kani::any::<u8>() % 5 {
            0 => check_replay(&ops[..0]),
            1 => check_replay(&ops[..1]),
            2 => check_replay(&ops[..2]),
            3 => check_replay(&ops[..3]),
            _ => check_replay(&ops[..4]),
        }
    }

    /// What the stand-in for `Table::apply` saw and gave, for `replay_step_applies_or_refuses`: the number of calls, the native coin and
    /// the address of the op it was passed, and its answer.
    static APPLY_CALLS: AtomicUsize = AtomicUsize::new(0);
    static APPLY_NATIVE: AtomicU32 = AtomicU32::new(0);
    static APPLY_OP: AtomicUsize = AtomicUsize::new(0);
    static APPLY_ACCEPTED: AtomicBool = AtomicBool::new(false);

    /// Stands in for `Table::apply`, as any apply: records what it was passed, accepts or refuses the op, and marks the ledger it writes by
    /// flipping its overflow flag.
    fn marking_apply(table: &mut Table, native: u32, op: &Op) -> bool {
        APPLY_CALLS.fetch_add(1, Ordering::Relaxed);
        APPLY_NATIVE.store(native, Ordering::Relaxed);
        APPLY_OP.store(op as *const Op as usize, Ordering::Relaxed);
        let accepted: bool = kani::any();
        APPLY_ACCEPTED.store(accepted, Ordering::Relaxed);
        table.overflow = !table.overflow;
        accepted
    }

    /// The step of `replay` (FS-660 POST-6): a refused log stays refused with no call of `apply`; on a ledger in any state, the step calls
    /// `apply` once with its native coin and op, and gives the ledger `apply` wrote when it accepts the op, and a refusal when it refuses.
    #[kani::proof]
    #[kani::stub(Table::apply, marking_apply)]
    #[kani::unwind(50)]
    fn replay_step_applies_or_refuses() {
        let native: u32 = kani::any();
        let op: Op = kani::any();
        assert!(replay_step(native, None, &op).is_none());
        assert_eq!(APPLY_CALLS.load(Ordering::Relaxed), 0);
        let pre = any_ledger();
        let outcome = replay_step(native, Some(pre), &op);
        assert_eq!(APPLY_CALLS.load(Ordering::Relaxed), 1);
        assert_eq!(APPLY_NATIVE.load(Ordering::Relaxed), native);
        assert_eq!(APPLY_OP.load(Ordering::Relaxed), &op as *const Op as usize);
        if APPLY_ACCEPTED.load(Ordering::Relaxed) {
            let post = outcome.unwrap();
            assert_eq!(post.entries, pre.entries);
            assert_eq!(post.overflow, !pre.overflow);
        } else {
            assert!(outcome.is_none());
        }
    }

    /// The base of POST-6: the replay of no ops is a ledger that holds nothing for any token and has no overflow, so every token balances
    /// with all its sums zero.
    #[kani::proof]
    #[kani::unwind(50)]
    fn replay_of_no_ops_holds_nothing() {
        let table = replay(kani::any(), &[]).unwrap();
        assert!(table.held(kani::any()).is_none());
        assert!(!table.overflow);
    }

    /// Whether an outcome surely leaves something in the router: a refusal, or a ledger with a surely held entry. LEFTOVER is this.
    fn surely_leaves(outcome: Option<Table>) -> bool {
        outcome.map_or(true, |table| table.entries.iter().any(|slot| slot.is_some_and(|entry| entry.held.surely_held())))
    }

    /// Whether an outcome only may leave something in the router: a ledger with an entry and none surely held. MAY_STAY is this.
    fn only_may_leave(outcome: Option<Table>) -> bool {
        outcome.is_some_and(|table| table.entries.iter().any(Option::is_some)) && !surely_leaves(outcome)
    }

    /// LEFTOVER is set exactly when some entry is surely held after the ops, and a refused log reports it too; MAY_STAY exactly when some
    /// entry is present and none is surely held, so never with LEFTOVER (FS-660 POST-6). On `report_of`: the outcome here is a ledger in any
    /// state or a refusal. `report_sets_leftover_exactly_for_a_surely_held_entry` proves the same on `report` itself.
    #[kani::proof]
    #[kani::unwind(50)]
    fn leftover_is_exactly_a_surely_held_entry() {
        let outcome = if kani::any() { Some(any_ledger()) } else { None };
        let bits = report_of(outcome, kani::any(), any_amount());
        assert_eq!(bits & LEFTOVER != 0, surely_leaves(outcome));
        assert_eq!(bits & MAY_STAY != 0, only_may_leave(outcome));
    }

    /// What a ledger holds for `token`: the entry of the first slot that holds it, found by a search of its own, so that the proof shares no
    /// code with `held`.
    fn first_held(table: &Table, token: u32) -> Option<Held> {
        let mut found = None;
        for index in (0..SLOTS).rev() {
            if let Some(entry) = table.entries[index] {
                if entry.token == token {
                    found = Some(entry.held);
                }
            }
        }
        found
    }

    /// The other four bits of a report, on `report_of` (FS-660 POST-6): for an outcome that is a ledger in any state (a token in more than
    /// one slot or not, the overflow flag set or not) or a refusal, any query token and any query amount, PRESENT is set exactly when the
    /// ledger has an entry for the query token; KNOWN_AT_LEAST exactly when that entry shows a known amount (a known amount, or the surely
    /// held part of a known amount with a part that may stay) at least the query amount; OVERFLOW exactly when the ledger's overflow flag
    /// is set; MALFORMED exactly when the log was refused; and no bit but the six defined ones is ever set. The comparison is `borrows`,
    /// the model `amount_arithmetic_is_exact` checks `at_least` against.
    #[kani::proof]
    #[kani::unwind(50)]
    fn report_of_sets_each_bit_by_its_rule() {
        let outcome = if kani::any() { Some(any_ledger()) } else { None };
        let query_token: u32 = kani::any();
        let query_amount = any_amount();
        let bits = report_of(outcome, query_token, query_amount);
        let entry = outcome.and_then(|table| first_held(&table, query_token));
        let known_at_least = match entry {
            Some(Held::Known(known) | Held::AtLeast(known)) => !borrows(known, query_amount),
            _ => false,
        };
        assert_eq!(bits & PRESENT != 0, entry.is_some());
        assert_eq!(bits & KNOWN_AT_LEAST != 0, known_at_least);
        assert_eq!(bits & OVERFLOW != 0, outcome.is_some_and(|table| table.overflow));
        assert_eq!(bits & MALFORMED != 0, outcome.is_none());
        assert_eq!(bits & !(PRESENT | KNOWN_AT_LEAST | LEFTOVER | OVERFLOW | MALFORMED | MAY_STAY), 0);
    }

    /// What the stand-in for `replay` saw and gave, for `report_sets_leftover_exactly_for_a_surely_held_entry`: the number of calls, the
    /// native coin and the log it was passed (address and length), whether its outcome surely leaves something (a surely held entry or a
    /// refusal), whether it only may, and the report of its outcome for the query the proof stores in `REPLAY_QUERY_TOKEN` and
    /// `REPLAY_QUERY_AMOUNT`.
    static REPLAY_CALLS: AtomicUsize = AtomicUsize::new(0);
    static REPLAY_NATIVE: AtomicU32 = AtomicU32::new(0);
    static REPLAY_OPS: AtomicUsize = AtomicUsize::new(0);
    static REPLAY_LEN: AtomicUsize = AtomicUsize::new(0);
    static REPLAY_LEFTOVER: AtomicBool = AtomicBool::new(false);
    static REPLAY_MAY_STAY: AtomicBool = AtomicBool::new(false);
    static REPLAY_QUERY_TOKEN: AtomicU32 = AtomicU32::new(0);
    static REPLAY_QUERY_AMOUNT: [AtomicU64; 5] = [const { AtomicU64::new(0) }; 5];
    static REPLAY_BITS: AtomicU32 = AtomicU32::new(0);

    /// Stands in for `replay`: any outcome a replay can have, a ledger in any state or a refusal, recorded with the arguments it was passed.
    fn any_replay(native: u32, ops: &[Op]) -> Option<Table> {
        let outcome = if kani::any() { Some(any_ledger()) } else { None };
        REPLAY_CALLS.fetch_add(1, Ordering::Relaxed);
        REPLAY_NATIVE.store(native, Ordering::Relaxed);
        REPLAY_OPS.store(ops.as_ptr() as usize, Ordering::Relaxed);
        REPLAY_LEN.store(ops.len(), Ordering::Relaxed);
        REPLAY_LEFTOVER.store(surely_leaves(outcome), Ordering::Relaxed);
        REPLAY_MAY_STAY.store(only_may_leave(outcome), Ordering::Relaxed);
        let query_token = REPLAY_QUERY_TOKEN.load(Ordering::Relaxed);
        REPLAY_BITS.store(report_of(outcome, query_token, load_amount(&REPLAY_QUERY_AMOUNT)), Ordering::Relaxed);
        outcome
    }

    /// LEFTOVER and MAY_STAY for the shipped `report`, for every log of any length (FS-660 POST-6): `report` replays the log it is given,
    /// once, with the native coin it is given, sets LEFTOVER exactly when the outcome has a surely held entry or is a refusal, and MAY_STAY
    /// exactly when it has an entry and none is surely held. Every bit is the bit `report_of` gives for that outcome and the query, so
    /// `report_of_sets_each_bit_by_its_rule` holds for `report` too. `replay` is replaced by any outcome it can have, so the proof holds
    /// whatever the replay gives.
    #[kani::proof]
    #[kani::stub(replay, any_replay)]
    #[kani::unwind(50)]
    fn report_sets_leftover_exactly_for_a_surely_held_entry() {
        let ops: &[Op] = any_jni_list();
        let native: u32 = kani::any();
        let query_token: u32 = kani::any();
        let query_amount = any_amount();
        REPLAY_QUERY_TOKEN.store(query_token, Ordering::Relaxed);
        store_amount(&REPLAY_QUERY_AMOUNT, query_amount);
        let bits = report(native, ops, query_token, query_amount);
        assert_eq!(bits, REPLAY_BITS.load(Ordering::Relaxed));
        assert_eq!(REPLAY_CALLS.load(Ordering::Relaxed), 1);
        assert_eq!(REPLAY_NATIVE.load(Ordering::Relaxed), native);
        assert_eq!(REPLAY_OPS.load(Ordering::Relaxed), ops.as_ptr() as usize);
        assert_eq!(REPLAY_LEN.load(Ordering::Relaxed), ops.len());
        assert_eq!(bits & LEFTOVER != 0, REPLAY_LEFTOVER.load(Ordering::Relaxed));
        assert_eq!(bits & MAY_STAY != 0, REPLAY_MAY_STAY.load(Ordering::Relaxed));
    }

    /// A ninth distinct token that needs a free slot (here a KEEP_UNKNOWN on a full ledger) sets OVERFLOW and is not stored, and a sum
    /// above 320 bits is refused the same way. A report has only the six defined bits, and a log with an unknown op code, a WRAP_ETH that
    /// names the native coin, or a PAY_PORTION above the whole, is malformed. `apply` refuses such a WRAP_ETH on a ledger in any state
    /// and changes nothing.
    #[kani::proof]
    #[kani::stub(portion_of, portion_of_as_proved)]
    #[kani::unwind(50)]
    fn overflow_and_malformed_fail_closed() {
        let native: u32 = kani::any();
        let token: u32 = kani::any();
        kani::assume(token >= SLOTS as u32);
        let mut full = Table::empty();
        for index in 0..SLOTS {
            full.entries[index] = Some(Entry { token: index as u32, held: Held::Unknown });
        }
        let mut ninth = full;
        assert!(ninth.apply(native, &Op { kind: KEEP_UNKNOWN, token, flag: false, amount: Amount::ZERO }));
        assert!(ninth.overflow);
        assert!(ninth.held(token).is_none());

        let known = any_amount();
        let amount = any_uint256();
        if known.checked_add(amount).is_none() {
            let (after, overflow) = change(Some(Held::Known(known)), &Op { kind: KEEP, token, flag: false, amount }, false).unwrap();
            assert!(overflow);
            assert_eq!(after, Some(Held::Known(known)));
        }

        let kind: u32 = kani::any();
        let ops = [
            Op { kind, token, flag: kani::any(), amount: any_uint256() },
            Op { kind: KEEP, token, flag: false, amount: any_uint256() },
        ];
        let bits = report(native, &ops, token, any_uint256());
        assert_eq!(bits & !(PRESENT | KNOWN_AT_LEAST | LEFTOVER | OVERFLOW | MALFORMED | MAY_STAY), 0);
        if !(KEEP..=PAY_PORTION).contains(&kind)
            || (kind == WRAP_ETH && token == native)
            || (kind == PAY_PORTION && !Amount([PORTION_WHOLE, 0, 0, 0, 0]).at_least(ops[0].amount))
        {
            assert_eq!(bits, MALFORMED | LEFTOVER);
        }

        let pre = any_ledger();
        let mut post = pre;
        assert!(!post.apply(native, &Op { kind: WRAP_ETH, token: native, flag: kani::any(), amount: any_uint256() }));
        assert_eq!(post.entries, pre.entries);
        assert_eq!(post.overflow, pre.overflow);
    }

    /// sums_to is exactly the rule, fold included, on lists of up to four amounts: the exact sum is the total, and a sum above 320 bits is
    /// not. `add_to_sum_is_exact` is the step that extends it to lists of any length (FS-660, the batch sum).
    #[kani::proof]
    #[kani::unwind(50)]
    fn sums_to_is_exact() {
        let values = [any_amount(), any_amount(), any_amount(), any_amount()];
        let total = any_amount();
        // Each length is a call of its own, so every loop over the values runs a fixed number of times.
        match kani::any::<u8>() % 5 {
            0 => check_sums(&values[..0], total),
            1 => check_sums(&values[..1], total),
            2 => check_sums(&values[..2], total),
            3 => check_sums(&values[..3], total),
            _ => check_sums(&values[..4], total),
        }
    }

    /// `sums_to` of `values` is `total` exactly when their exact sum, in six limbs, is `total` with no sixth limb.
    fn check_sums(values: &[Amount], total: Amount) {
        let mut exact = [0u64; 6];
        for value in values {
            let mut carry: u128 = 0;
            for index in 0..5 {
                let sum = u128::from(exact[index]) + u128::from(value.0[index]) + carry;
                exact[index] = sum as u64;
                carry = sum >> 64;
            }
            exact[5] = exact[5].wrapping_add(carry as u64);
        }
        let want = exact == [total.0[0], total.0[1], total.0[2], total.0[3], total.0[4], 0];
        assert_eq!(sums_to(values, total), want);
    }

    /// The step of the induction that proves `sums_to` for any number of amounts (FS-660, the batch sum): a refused sum stays refused, and a
    /// running sum plus any amount is their exact sum when it fits in 320 bits, and refused otherwise.
    #[kani::proof]
    #[kani::unwind(50)]
    fn add_to_sum_is_exact() {
        let value = any_amount();
        assert_eq!(add_to_sum(None, value), None);
        let sum = any_amount();
        let exact = wide_add(widen(sum), value);
        match add_to_sum(Some(sum), value) {
            Some(next) => {
                assert_eq!(exact[5], 0);
                assert_eq!(next.0, [exact[0], exact[1], exact[2], exact[3], exact[4]]);
            }
            None => assert!(exact[5] != 0),
        }
    }

    /// Any list a JNI export can pass: any length up to `i32::MAX` (a Java array is no longer), and any contents.
    fn any_jni_list<T: kani::Arbitrary>() -> &'static [T] {
        let list = kani::arbitrary::any_slice_ref_unbounded::<T>();
        kani::assume(list.len() <= i32::MAX as usize);
        list
    }

    /// Byte `index` of the 32-byte big-endian form of an amount below 2^256: byte 0 is the most significant.
    fn be_byte(amount: Amount, index: usize) -> u8 {
        let bit = 8 * (31 - index);
        (amount.0[bit / 64] >> (bit % 64)) as u8
    }

    /// `amount_at` reads the 32 bytes at `32 * index` as a big-endian uint256, for any byte list and any index whose bytes it holds.
    #[kani::proof]
    #[kani::unwind(50)]
    fn amount_at_reads_32_big_endian_bytes() {
        let amounts: &[u8] = any_jni_list();
        let index: usize = kani::any();
        kani::assume(index < amounts.len() / 32);
        let amount = amount_at(amounts, index);
        assert_eq!(amount.0[4], 0);
        for byte in 0..32 {
            assert_eq!(be_byte(amount, byte), amounts[32 * index + byte]);
        }
    }

    /// `op_at` reads op `index` from index `index` of each flat array, for arrays of any length that `report_flat` accepts.
    #[kani::proof]
    #[kani::unwind(50)]
    fn op_at_reads_one_index_of_each_array() {
        let kinds: &[u32] = any_jni_list();
        let tokens: &[u32] = any_jni_list();
        let flags: &[u32] = any_jni_list();
        let amounts: &[u8] = any_jni_list();
        let count = kinds.len();
        kani::assume(tokens.len() == count && flags.len() == count && count.checked_mul(32) == Some(amounts.len()));
        let index: usize = kani::any();
        kani::assume(index < count);
        let op = op_at(kinds, tokens, flags, amounts, index);
        assert_eq!(op.kind, kinds[index]);
        assert_eq!(op.token, tokens[index]);
        assert_eq!(op.flag, flags[index] != 0);
        assert_eq!(op.amount, amount_at(amounts, index));
    }

    /// Stands in for `report` in the malformed-shape proof, which never reaches it.
    fn any_report(_native: u32, _ops: &[Op], _query_token: u32, _query_amount: Amount) -> u32 {
        kani::any()
    }

    /// `report_flat` refuses every malformed shape, of any length: arrays of unequal length, amounts that are not 32 bytes per op, and a query
    /// amount that is not 32 bytes give MALFORMED with LEFTOVER.
    #[kani::proof]
    #[kani::stub(report, any_report)]
    #[kani::unwind(50)]
    fn report_flat_refuses_every_malformed_shape() {
        let kinds: &[u32] = any_jni_list();
        let tokens: &[u32] = any_jni_list();
        let flags: &[u32] = any_jni_list();
        let amounts: &[u8] = any_jni_list();
        let query: &[u8] = any_jni_list();
        let count = kinds.len();
        let well_formed = tokens.len() == count && flags.len() == count && count.checked_mul(32) == Some(amounts.len()) && query.len() == 32;
        kani::assume(!well_formed);
        assert_eq!(report_flat(kani::any(), kinds, tokens, flags, amounts, kani::any(), query), MALFORMED | LEFTOVER);
    }

    /// Stands in for `sums_to` in the malformed-shape proof, which never reaches it.
    fn any_sums_to(_values: &[Amount], _total: Amount) -> bool {
        kani::any()
    }

    /// `sums_to_flat` refuses every malformed shape, of any length: values that are not 32 bytes each, or a total that is not 32 bytes.
    #[kani::proof]
    #[kani::stub(sums_to, any_sums_to)]
    #[kani::unwind(50)]
    fn sums_to_flat_refuses_every_malformed_shape() {
        let values: &[u8] = any_jni_list();
        let total: &[u8] = any_jni_list();
        kani::assume(values.len() % 32 != 0 || total.len() != 32);
        assert!(!sums_to_flat(values, total));
    }

    /// The most items the well-formed flat-parser proofs pass. The list is built by a loop in the Rust core library, which Kani unwinds,
    /// so the count is bounded; the per-index lemmas above hold at any length.
    const FLAT_MAX: usize = 4;

    /// The index the well-formed flat-parser proofs probe: the recording stand-ins record the item at this index, and a proof that stores
    /// any index in it checks every index.
    static FLAT_PROBE: AtomicUsize = AtomicUsize::new(0);
    /// What the recording stand-in for `report` or `sums_to` was passed and gave: the number of calls, the length of the list, the item at
    /// the probe index, the native coin, the query token, the query amount (the total for `sums_to`) and the answer.
    static FLAT_CALLS: AtomicUsize = AtomicUsize::new(0);
    static FLAT_LEN: AtomicUsize = AtomicUsize::new(0);
    static FLAT_KIND: AtomicU32 = AtomicU32::new(0);
    static FLAT_TOKEN: AtomicU32 = AtomicU32::new(0);
    static FLAT_FLAG: AtomicBool = AtomicBool::new(false);
    static FLAT_AMOUNT: [AtomicU64; 5] = [const { AtomicU64::new(0) }; 5];
    static FLAT_NATIVE: AtomicU32 = AtomicU32::new(0);
    static FLAT_QUERY_TOKEN: AtomicU32 = AtomicU32::new(0);
    static FLAT_QUERY_AMOUNT: [AtomicU64; 5] = [const { AtomicU64::new(0) }; 5];
    static FLAT_ANSWER: AtomicU32 = AtomicU32::new(0);

    fn store_amount(cell: &[AtomicU64; 5], amount: Amount) {
        for (limb, value) in cell.iter().zip(amount.0.iter()) {
            limb.store(*value, Ordering::Relaxed);
        }
    }

    fn load_amount(cell: &[AtomicU64; 5]) -> Amount {
        let mut limbs = [0u64; 5];
        for (limb, value) in limbs.iter_mut().zip(cell) {
            *limb = value.load(Ordering::Relaxed);
        }
        Amount(limbs)
    }

    /// Records one call and its list's length; returns the probe index.
    fn record_call(len: usize) -> usize {
        FLAT_CALLS.fetch_add(1, Ordering::Relaxed);
        FLAT_LEN.store(len, Ordering::Relaxed);
        FLAT_PROBE.load(Ordering::Relaxed)
    }

    /// Stands in for `report` in the well-formed proof: records what it was passed, and gives any answer.
    fn recording_report(native: u32, ops: &[Op], query_token: u32, query_amount: Amount) -> u32 {
        if let Some(op) = ops.get(record_call(ops.len())) {
            FLAT_KIND.store(op.kind, Ordering::Relaxed);
            FLAT_TOKEN.store(op.token, Ordering::Relaxed);
            FLAT_FLAG.store(op.flag, Ordering::Relaxed);
            store_amount(&FLAT_AMOUNT, op.amount);
        }
        FLAT_NATIVE.store(native, Ordering::Relaxed);
        FLAT_QUERY_TOKEN.store(query_token, Ordering::Relaxed);
        store_amount(&FLAT_QUERY_AMOUNT, query_amount);
        let answer = kani::any();
        FLAT_ANSWER.store(answer, Ordering::Relaxed);
        answer
    }

    /// Stands in for `sums_to` in the well-formed proof: records what it was passed, and gives any answer.
    fn recording_sums_to(values: &[Amount], total: Amount) -> bool {
        if let Some(value) = values.get(record_call(values.len())) {
            store_amount(&FLAT_AMOUNT, *value);
        }
        store_amount(&FLAT_QUERY_AMOUNT, total);
        let answer: bool = kani::any();
        FLAT_ANSWER.store(u32::from(answer), Ordering::Relaxed);
        answer
    }

    /// `amount` is the 32 bytes `bytes` read big-endian: a uint256 whose byte i, from the most significant, is `bytes[i]`.
    fn reads_be32(amount: Amount, bytes: &[u8]) -> bool {
        amount.0[4] == 0 && (0..32).all(|byte| be_byte(amount, byte) == bytes[byte])
    }

    /// The well-formed path of `report_flat` (FS-660, the flat parsers): for equal-length arrays of up to [FLAT_MAX] ops and a 32-byte
    /// query amount, `report_flat` calls `report` once, with the native coin, a list of exactly `count` ops whose op i is `kinds[i]`,
    /// `tokens[i]`, `flags[i] != 0` and the 32 bytes from `32 * i` read big-endian, the query token and the query amount read big-endian,
    /// and returns its answer unchanged. The probe index is any index, so every op is checked. Each count is a call of
    /// its own, so every loop runs a fixed number of times. Counts 1 to [FLAT_MAX] are here, and count 0 is
    /// `report_flat_passes_an_empty_list`: with a recording stand-in and an empty list, CBMC 6.11 on x86_64 Linux drops the list with a
    /// capacity no Rust value has and reports a dealloc of it that cannot happen (it verifies on aarch64 macOS).
    #[kani::proof]
    #[kani::stub(report, recording_report)]
    #[kani::unwind(50)]
    fn report_flat_passes_every_op_in_order() {
        match kani::any::<u8>() % FLAT_MAX as u8 {
            0 => check_report_flat(1),
            1 => check_report_flat(2),
            2 => check_report_flat(3),
            _ => check_report_flat(4),
        }
    }

    /// `report_flat_passes_every_op_in_order` for empty arrays, on the real `report`: `report_flat` answers exactly what `report`
    /// answers for the empty log, the native coin, the query token and the query amount read big-endian.
    #[kani::proof]
    #[kani::unwind(50)]
    fn report_flat_passes_an_empty_list() {
        let native: u32 = kani::any();
        let query_token: u32 = kani::any();
        let query: [u8; 32] = kani::any();
        assert_eq!(report_flat(native, &[], &[], &[], &[], query_token, &query), report(native, &[], query_token, Amount::from_be32(&query)));
    }

    /// Checks `report_flat` on arrays of `count` ops, at any probe index; the item at the probe is checked when the index is below `count`.
    fn check_report_flat(count: usize) {
        let kinds: [u32; FLAT_MAX] = kani::any();
        let tokens: [u32; FLAT_MAX] = kani::any();
        let flags: [u32; FLAT_MAX] = kani::any();
        let amounts: [u8; 32 * FLAT_MAX] = kani::any();
        let query: [u8; 32] = kani::any();
        let index: usize = kani::any();
        FLAT_PROBE.store(index, Ordering::Relaxed);
        let native: u32 = kani::any();
        let query_token: u32 = kani::any();
        let bits = report_flat(native, &kinds[..count], &tokens[..count], &flags[..count], &amounts[..32 * count], query_token, &query);
        assert_eq!(FLAT_CALLS.load(Ordering::Relaxed), 1);
        assert_eq!(FLAT_LEN.load(Ordering::Relaxed), count);
        assert_eq!(FLAT_NATIVE.load(Ordering::Relaxed), native);
        assert_eq!(FLAT_QUERY_TOKEN.load(Ordering::Relaxed), query_token);
        assert!(reads_be32(load_amount(&FLAT_QUERY_AMOUNT), &query));
        assert_eq!(bits, FLAT_ANSWER.load(Ordering::Relaxed));
        if index < count {
            assert_eq!(FLAT_KIND.load(Ordering::Relaxed), kinds[index]);
            assert_eq!(FLAT_TOKEN.load(Ordering::Relaxed), tokens[index]);
            assert_eq!(FLAT_FLAG.load(Ordering::Relaxed), flags[index] != 0);
            assert!(reads_be32(load_amount(&FLAT_AMOUNT), &amounts[32 * index..32 * index + 32]));
        }
    }

    /// The well-formed path of `sums_to_flat` (FS-660, the flat parsers): for up to [FLAT_MAX] 32-byte values and a 32-byte total,
    /// `sums_to_flat` calls `sums_to` once, with a list of exactly `count` amounts whose amount i is the 32 bytes from `32 * i` read
    /// big-endian, and the total read big-endian, and returns its answer unchanged. The probe index is any index, so every amount is
    /// checked. Each count is a call of its own; count 0 is `sums_to_flat_passes_an_empty_list`, for the reason
    /// `report_flat_passes_every_op_in_order` gives.
    #[kani::proof]
    #[kani::stub(sums_to, recording_sums_to)]
    #[kani::unwind(50)]
    fn sums_to_flat_passes_every_amount_in_order() {
        match kani::any::<u8>() % FLAT_MAX as u8 {
            0 => check_sums_to_flat(1),
            1 => check_sums_to_flat(2),
            2 => check_sums_to_flat(3),
            _ => check_sums_to_flat(4),
        }
    }

    /// `sums_to_flat_passes_every_amount_in_order` for no values, on the real `sums_to`: `sums_to_flat` answers exactly what `sums_to`
    /// answers for the empty list and the total read big-endian.
    #[kani::proof]
    #[kani::unwind(50)]
    fn sums_to_flat_passes_an_empty_list() {
        let total: [u8; 32] = kani::any();
        assert_eq!(sums_to_flat(&[], &total), sums_to(&[], Amount::from_be32(&total)));
    }

    /// Checks `sums_to_flat` on `count` values, at any probe index; the item at the probe is checked when the index is below `count`.
    fn check_sums_to_flat(count: usize) {
        let values: [u8; 32 * FLAT_MAX] = kani::any();
        let total: [u8; 32] = kani::any();
        let index: usize = kani::any();
        FLAT_PROBE.store(index, Ordering::Relaxed);
        let equal = sums_to_flat(&values[..32 * count], &total);
        assert_eq!(FLAT_CALLS.load(Ordering::Relaxed), 1);
        assert_eq!(FLAT_LEN.load(Ordering::Relaxed), count);
        assert!(reads_be32(load_amount(&FLAT_QUERY_AMOUNT), &total));
        assert_eq!(u32::from(equal), FLAT_ANSWER.load(Ordering::Relaxed));
        if index < count {
            assert!(reads_be32(load_amount(&FLAT_AMOUNT), &values[32 * index..32 * index + 32]));
        }
    }

    fn any_held() -> Held {
        match kani::any::<u8>() % 3 {
            0 => Held::Unknown,
            1 => Held::Known(any_amount()),
            _ => Held::AtLeast(any_amount()),
        }
    }

    /// A ledger whose slots hold any entries for distinct tokens, and no overflow yet.
    fn any_table() -> Table {
        let mut table = Table::empty();
        for index in 0..SLOTS {
            if kani::any() {
                table.entries[index] = Some(Entry { token: kani::any(), held: any_held() });
            }
        }
        for first in 0..SLOTS {
            for second in first + 1..SLOTS {
                if let (Some(a), Some(b)) = (table.entries[first], table.entries[second]) {
                    kani::assume(a.token != b.token);
                }
            }
        }
        table
    }

    /// One op of a single token, of any of the nine kinds that name only their token, and well formed: a PAY_PORTION is never above the
    /// whole.
    fn any_single_token_op() -> Op {
        let kind: u32 = match kani::any::<u8>() % 9 {
            0 => KEEP,
            1 => KEEP_UNKNOWN,
            2 => TAKE_ALL,
            3 => SPEND,
            4 => SPEND_UNKNOWN,
            5 => SPEND_UP_TO,
            6 => TAKE_UP_TO_ALL,
            7 => MAY_KEEP,
            _ => PAY_PORTION,
        };
        let op = Op { kind, token: kani::any(), flag: kani::any(), amount: any_uint256() };
        kani::assume(kind != PAY_PORTION || Amount([PORTION_WHOLE, 0, 0, 0, 0]).at_least(op.amount));
        op
    }

    /// The frame of `apply` for one op of a single token (the induction step of FS-660 POST-6): the op changes at most the slot that holds
    /// its token, or the first free slot when the token has none. Every other slot is unchanged, and the overflow flag only rises.
    #[kani::proof]
    #[kani::stub(portion_of, portion_of_as_proved)]
    #[kani::unwind(50)]
    fn apply_changes_only_the_slot_of_its_token() {
        let op = any_single_token_op();
        let pre = any_table();
        let mut home = None;
        let mut free = None;
        for index in 0..SLOTS {
            match pre.entries[index] {
                Some(entry) if entry.token == op.token => home = home.or(Some(index)),
                Some(_) => {}
                None => free = free.or(Some(index)),
            }
        }
        let mut post = pre;
        assert!(post.apply(kani::any(), &op));
        for index in 0..SLOTS {
            let touched = Some(index) == home || (home.is_none() && Some(index) == free);
            if !touched {
                assert_eq!(post.entries[index], pre.entries[index]);
            }
        }
        assert!(!pre.overflow || post.overflow);
    }

    /// The frame of `apply` for WRAP_ETH (the induction step of FS-660 POST-6): the wrap changes at most the slot of the native coin, the slot
    /// of the wrapped token, or the first free slot when the wrapped token has none. Every other slot is unchanged.
    #[kani::proof]
    #[kani::unwind(50)]
    fn apply_wrap_changes_only_the_slots_of_its_two_tokens() {
        let native: u32 = kani::any();
        let op = Op { kind: WRAP_ETH, token: kani::any(), flag: kani::any(), amount: Amount::ZERO };
        kani::assume(op.token != native);
        let pre = any_table();
        let mut native_home = None;
        let mut token_home = None;
        let mut free = None;
        for index in 0..SLOTS {
            match pre.entries[index] {
                Some(entry) if entry.token == native => native_home = native_home.or(Some(index)),
                Some(entry) if entry.token == op.token => token_home = token_home.or(Some(index)),
                Some(_) => {}
                None => free = free.or(Some(index)),
            }
        }
        let mut post = pre;
        assert!(post.apply(native, &op));
        for index in 0..SLOTS {
            let touched = Some(index) == native_home
                || Some(index) == token_home
                || (token_home.is_none() && Some(index) == free);
            if !touched {
                assert_eq!(post.entries[index], pre.entries[index]);
            }
        }
        assert!(!pre.overflow || post.overflow);
    }

    /// Stands in for `change`, as any rule: any entry after the op and any overflow, or a refusal.
    fn any_change(_entry: Option<Held>, _op: &Op, _full: bool) -> Option<(Option<Held>, bool)> {
        if kani::any() { Some((any_entry(), kani::any())) } else { None }
    }

    /// Stands in for `wrap`, as any rule: any entries after the wrap for the native coin and the wrapped token, and any overflow.
    fn any_wrap(_native: Option<Held>, _wrapped: Option<Held>, _flag: bool, _full: bool) -> (Option<Held>, Option<Held>, bool) {
        (any_entry(), any_entry(), kani::any())
    }

    /// The frame of `apply` by token (FS-660 POST-5 and POST-6): for a ledger in any state (a token in more than one slot or not, the
    /// overflow flag set or not), any op, any native coin and any token t, what the ledger holds for t is unchanged unless the op names t,
    /// or t is the native coin and the op is a WRAP_ETH. An op `apply` refuses changes nothing, and the overflow flag only rises.
    /// `change` and `wrap` are replaced by any rule, so this holds whatever entries the rules give: it is a fact of how `apply` writes them.
    #[kani::proof]
    #[kani::stub(change, any_change)]
    #[kani::stub(wrap, any_wrap)]
    #[kani::unwind(50)]
    fn apply_keeps_what_every_other_token_holds() {
        let native: u32 = kani::any();
        let op: Op = kani::any();
        let token: u32 = kani::any();
        let pre = any_ledger();
        let mut post = pre;
        if !post.apply(native, &op) {
            assert_eq!(post.entries, pre.entries);
            assert_eq!(post.overflow, pre.overflow);
        }
        if token != op.token && (op.kind != WRAP_ETH || token != native) {
            assert_eq!(post.held(token), pre.held(token));
        }
        assert!(!pre.overflow || post.overflow);
    }

    /// `apply` keeps the tokens of a ledger distinct (FS-660 POST-5 and POST-6): for a ledger whose slots hold distinct tokens, any op and
    /// any native coin, no two slots hold the same token after the op. The ledger starts empty (`replay_of_no_ops_holds_nothing`), so no
    /// log of any length leaves a token in two slots, and the frame and link lemmas, which assume distinct tokens, hold at every op.
    /// `change` and `wrap` are replaced by any rule, as above.
    #[kani::proof]
    #[kani::stub(change, any_change)]
    #[kani::stub(wrap, any_wrap)]
    #[kani::unwind(50)]
    fn apply_keeps_the_tokens_distinct() {
        let mut table = any_table();
        table.apply(kani::any(), &kani::any());
        for first in 0..SLOTS {
            for second in first + 1..SLOTS {
                if let (Some(a), Some(b)) = (table.entries[first], table.entries[second]) {
                    assert!(a.token != b.token);
                }
            }
        }
    }

    /// The write of `apply` for one op of a single token (the link between the frame and the rule, FS-660 POST-6): with no overflow, the
    /// token's entry after the op is the entry the rule gives, and the overflow flag rises exactly when the rule overflows. The stand-in for
    /// `portion_of` answers the second ask about the same amount as the first, as the function does.
    #[kani::proof]
    #[kani::stub(portion_of, portion_of_as_proved)]
    #[kani::unwind(50)]
    fn apply_writes_the_rule_result_into_its_slot() {
        let op = any_single_token_op();
        let pre = any_table();
        let (after, overflow) = change(pre.held(op.token), &op, pre.is_full()).unwrap();
        let mut post = pre;
        assert!(post.apply(kani::any(), &op));
        assert_eq!(post.overflow, pre.overflow || overflow);
        if !overflow {
            assert_eq!(post.held(op.token), after);
        }
    }

    /// The write of `apply` for WRAP_ETH (the same link): with no overflow, the native coin's entry and the wrapped token's entry are the
    /// entries the wrap rule gives.
    #[kani::proof]
    #[kani::unwind(50)]
    fn apply_wrap_writes_the_rule_result_into_its_slots() {
        let native: u32 = kani::any();
        let op = Op { kind: WRAP_ETH, token: kani::any(), flag: kani::any(), amount: Amount::ZERO };
        kani::assume(op.token != native);
        let pre = any_table();
        let (native_after, wrapped_after, overflow) = wrap(pre.held(native), pre.held(op.token), op.flag, pre.is_full());
        let mut post = pre;
        assert!(post.apply(native, &op));
        assert_eq!(post.overflow, pre.overflow || overflow);
        if !overflow {
            assert_eq!(post.held(native), native_after);
            assert_eq!(post.held(op.token), wrapped_after);
        }
    }
}
