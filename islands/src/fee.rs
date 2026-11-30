//! The Bitcoin fee warnings of `BtcFeeThresholds.warnings` (chains/bitcoin/signer/.../BtcFeeThresholds.kt).
//!
//! For a review whose fee is `fee` sat, whose outputs that are not the owner's change send `paid` sat in all, whose estimated size is
//! `vsize` vbytes, and whose limits are `rate` sat/vB and `share` per cent:
//! - the fee rate warns when `vsize > 0` and `fee > rate * vsize`;
//! - the fee share warns when `paid > 0` and `fee * 100 > share * paid`.
//! A value on the limit does not warn. Every product is taken in i128, where none of them can overflow, so the answer is the
//! mathematical one. The Kotlin Long products wrap (issue #1807); this island does not.
//!
//! The fee rate and the fee share that a review shows are the same two products rounded up to a tenth ([`fee_rate_tenths`] and
//! [`fee_share_tenths`]), so the value shown is never below the real one (#658, property 2). Inside the money domain every product fits
//! in u64, and the value is exact. Outside it the value is `i64::MAX`, above every limit, so no warning is shown with a low number.
#![forbid(unsafe_code)]

/// Bit 0 of the result: the fee rate is above the limit.
pub const HIGH_FEE_RATE: u32 = 1 << 0;

/// Bit 1 of the result: the fee share is above the limit.
pub const HIGH_FEE_SHARE: u32 = 1 << 1;

/// The largest fee or amount paid the signer can produce, in satoshis: 21,000,000 BTC (`MAX_MONEY` in `BtcSigner`, enforced by `plusMoney`).
pub const MAX_MONEY: i64 = 2_100_000_000_000_000;

/// The largest size of a transaction, in vbytes: its weight is at most the block limit of 4,000,000 weight units, and a vbyte is four
/// weight units.
pub const MAX_VSIZE: i64 = 1_000_000;

/// The warnings of a review, as the bits [`HIGH_FEE_RATE`] and [`HIGH_FEE_SHARE`].
pub fn warnings(rate: i32, share: i32, fee: i64, paid: i64, vsize: i64) -> u32 {
    let fee = i128::from(fee);
    let mut mask = 0;
    if vsize > 0 && fee > i128::from(rate) * i128::from(vsize) {
        mask |= HIGH_FEE_RATE;
    }
    if paid > 0 && fee * 100 > i128::from(share) * i128::from(paid) {
        mask |= HIGH_FEE_SHARE;
    }
    mask
}

/// The fee rate of a review in tenths of a satoshi per vbyte, rounded up: `⌈10 · fee / vsize⌉`. Inside the money domain it is exact. Outside
/// the domain it is `i64::MAX`, above every limit.
pub fn fee_rate_tenths(fee: i64, vsize: i64) -> i64 {
    if in_rate_domain(fee, vsize) {
        ceil_div(10 * (fee as u64), vsize as u64) as i64
    } else {
        i64::MAX
    }
}

/// The fee share of a review in tenths of a per cent, rounded up: `⌈1000 · fee / paid⌉`, which is ten times the share `100 · fee / paid`.
/// Inside the money domain it is exact. Outside the domain it is `i64::MAX`, above every limit.
pub fn fee_share_tenths(fee: i64, paid: i64) -> i64 {
    if in_share_domain(fee, paid) {
        ceil_div(1000 * (fee as u64), paid as u64) as i64
    } else {
        i64::MAX
    }
}

/// Whether a fee rate is shown exactly: a fee from 0 to `MAX_MONEY` over a size from 1 to `MAX_VSIZE`.
fn in_rate_domain(fee: i64, vsize: i64) -> bool {
    (0..=MAX_MONEY).contains(&fee) && (1..=MAX_VSIZE).contains(&vsize)
}

/// Whether a fee share is shown exactly: a fee from 0 to `MAX_MONEY` over an amount paid from 1 to `MAX_MONEY`.
fn in_share_domain(fee: i64, paid: i64) -> bool {
    (0..=MAX_MONEY).contains(&fee) && (1..=MAX_MONEY).contains(&paid)
}

/// `⌈n / d⌉` for `d ≥ 1`, from the quotient and the remainder. Inside the money domain `n` is at most 2.1 · 10^18, so this fits in u64.
/// `islands/lean/Ceilings.lean` proves it is the ceiling and never wraps, for every `n` and every `d ≥ 1`, and fails when this body
/// changes (FS-658).
fn ceil_div(n: u64, d: u64) -> u64 {
    let (quotient, remainder) = (n / d, n % d);
    quotient + u64::from(remainder != 0)
}

#[cfg(kani)]
mod proofs {
    use super::*;

    /// The two rules, written out in i128 from their statement above, without `warnings`.
    fn spec(rate: i32, share: i32, fee: i64, paid: i64, vsize: i64) -> (bool, bool) {
        let (rate, share, fee, paid, vsize) = (rate as i128, share as i128, fee as i128, paid as i128, vsize as i128);
        (vsize > 0 && fee > rate * vsize, paid > 0 && fee * 100 > share * paid)
    }

    fn inputs() -> (i32, i32, i64, i64, i64) {
        (kani::any(), kani::any(), kani::any(), kani::any(), kani::any())
    }

    /// (a) The bits are the spec for every limit and every amount. No input is assumed away.
    #[kani::proof]
    fn mask_equals_spec_for_all_inputs() {
        let (rate, share, fee, paid, vsize) = inputs();
        let mask = warnings(rate, share, fee, paid, vsize);
        let (rate_warns, share_warns) = spec(rate, share, fee, paid, vsize);
        assert_eq!((mask & HIGH_FEE_RATE) != 0, rate_warns);
        assert_eq!((mask & HIGH_FEE_SHARE) != 0, share_warns);
    }

    /// (b) Only the two defined bits can be set.
    #[kani::proof]
    fn only_defined_bits_are_set() {
        let (rate, share, fee, paid, vsize) = inputs();
        assert_eq!(warnings(rate, share, fee, paid, vsize) & !(HIGH_FEE_RATE | HIGH_FEE_SHARE), 0);
    }

    /// (c) No input panics or overflows. Kani checks both by default in every harness; this one has no other claim.
    #[kani::proof]
    fn never_panics_or_overflows() {
        let (rate, share, fee, paid, vsize) = inputs();
        let _ = warnings(rate, share, fee, paid, vsize);
    }

    /// INV-2: a value exactly on a limit never warns. A fee equal to `rate * vsize` gives no rate warning, and `100 * fee` equal
    /// to `share * paid` gives no share warning.
    #[kani::proof]
    fn on_limit_never_warns() {
        let (rate, share, fee, paid, vsize) = inputs();
        let mask = warnings(rate, share, fee, paid, vsize);
        if i128::from(fee) == i128::from(rate) * i128::from(vsize) {
            assert_eq!(mask & HIGH_FEE_RATE, 0);
        }
        if i128::from(fee) * 100 == i128::from(share) * i128::from(paid) {
            assert_eq!(mask & HIGH_FEE_SHARE, 0);
        }
    }

    /// INV-3: a higher fee never loses a warning. The only premise is the order of the two fees.
    #[kani::proof]
    fn monotone_in_fee() {
        let (rate, share, _, paid, vsize) = inputs();
        let (low, high): (i64, i64) = (kani::any(), kani::any());
        kani::assume(low <= high);
        let low_mask = warnings(rate, share, low, paid, vsize);
        let high_mask = warnings(rate, share, high, paid, vsize);
        assert_eq!(low_mask & !high_mask, 0);
    }

    /// The key-link lemma for the rate (INV-5), in the shape of the INV-4 lemma: a shown rate `t` at most `10 · rate` leaves the gap
    /// `(10 · rate − t) · vsize` not negative, so `t · vsize ≤ 10 · rate · vsize` (the identity `10 · rate · vsize = t · vsize + gap` is
    /// arithmetic). One product. The rate is in its parsed range (1 to 10,000 sat/vB) and the size in the money domain.
    #[kani::proof]
    fn shown_rate_gap_times_size_is_nonnegative() {
        let (rate, shown, vsize): (i64, i64, i64) = (kani::any(), kani::any(), kani::any());
        kani::assume((1..=10_000).contains(&rate) && (0..=10 * rate).contains(&shown));
        kani::assume((1..=MAX_VSIZE).contains(&vsize));
        assert!((10 * i128::from(rate) - i128::from(shown)) * i128::from(vsize) >= 0);
    }

    /// The key-link lemma for the share (INV-6), in the same shape: a shown share `t` at most `10 · share` leaves `(10 · share − t) · paid`
    /// not negative. One product. The share is in its parsed range (1 to 100 per cent) and the amount paid in the money domain.
    #[kani::proof]
    fn shown_share_gap_times_amount_is_nonnegative() {
        let (share, shown, paid): (i64, i64, i64) = (kani::any(), kani::any(), kani::any());
        kani::assume((1..=100).contains(&share) && (0..=10 * share).contains(&shown));
        kani::assume((1..=MAX_MONEY).contains(&paid));
        assert!((10 * i128::from(share) - i128::from(shown)) * i128::from(paid) >= 0);
    }

    /// Outside the money domain both shown values are `i64::MAX`, above every limit, so a warning is never shown with a low number.
    #[kani::proof]
    fn tenths_fail_closed_outside_the_money_domain() {
        let (fee, vsize, paid): (i64, i64, i64) = (kani::any(), kani::any(), kani::any());
        if !in_rate_domain(fee, vsize) {
            assert_eq!(fee_rate_tenths(fee, vsize), i64::MAX);
        }
        if !in_share_domain(fee, paid) {
            assert_eq!(fee_share_tenths(fee, paid), i64::MAX);
        }
    }

    /// INV-4, the rate limit. The product that the rate rule compares is monotone in the limit: for `v > 0` and `r1 <= r2`,
    /// `(r2 - r1) * v >= 0`, so `r1 * v <= r2 * v`. It has one product, so the solver never relates two multipliers.
    #[kani::proof]
    fn rate_limit_product_monotone() {
        let (r1, r2): (i32, i32) = (kani::any(), kani::any());
        let v: i64 = kani::any();
        kani::assume(r1 <= r2);
        kani::assume(v > 0);
        assert!((i128::from(r2) - i128::from(r1)) * i128::from(v) >= 0);
    }

    /// INV-4, the share limit: the same lemma for `s1 <= s2` and `paid > 0`, giving `s1 * paid <= s2 * paid`.
    #[kani::proof]
    fn share_limit_product_monotone() {
        let (s1, s2): (i32, i32) = (kani::any(), kani::any());
        let paid: i64 = kani::any();
        kani::assume(s1 <= s2);
        kani::assume(paid > 0);
        assert!((i128::from(s2) - i128::from(s1)) * i128::from(paid) >= 0);
    }

    /// Whether `q` is `⌈n / d⌉`: `n ≤ q · d < n + d`, in u128, where neither side can wrap. For `d ≥ 1` exactly one `q` satisfies it.
    fn is_ceiling(q: u64, n: u64, d: u64) -> bool {
        let (product, n, d) = (u128::from(q) * u128::from(d), u128::from(n), u128::from(d));
        n <= product && product < n + d
    }

    /// `ceil_div` replaced by its specification: it checks `d ≥ 1` at the call and returns some `q` that [`is_ceiling`]. Only the
    /// ceiling satisfies that, and `islands/lean/Ceilings.lean` proves that `ceil_div` returns it without wrapping, for every `n` and
    /// every `d ≥ 1`, so what holds for the stub holds for `ceil_div` (FS-658). Kani cannot check `ceil_div` itself: its 64-bit
    /// divider does not finish in CBMC.
    fn ceil_div_spec(n: u64, d: u64) -> u64 {
        assert!(d >= 1);
        let q: u64 = kani::any();
        kani::assume(is_ceiling(q, n, d));
        q
    }

    /// POST-5, for every input of the money domain: the rate shown is not negative and is `⌈10 · f / v⌉`.
    #[kani::proof]
    #[kani::stub(ceil_div, ceil_div_spec)]
    fn shown_rate_is_the_exact_ceiling() {
        let (fee, vsize): (i64, i64) = (kani::any(), kani::any());
        kani::assume(in_rate_domain(fee, vsize));
        let shown = fee_rate_tenths(fee, vsize);
        assert!(shown >= 0);
        assert!(is_ceiling(shown as u64, 10 * fee as u64, vsize as u64));
    }

    /// POST-6, for every input of the money domain: the share shown is not negative and is `⌈1000 · f / p⌉`.
    #[kani::proof]
    #[kani::stub(ceil_div, ceil_div_spec)]
    fn shown_share_is_the_exact_ceiling() {
        let (fee, paid): (i64, i64) = (kani::any(), kani::any());
        kani::assume(in_share_domain(fee, paid));
        let shown = fee_share_tenths(fee, paid);
        assert!(shown >= 0);
        assert!(is_ceiling(shown as u64, 1000 * fee as u64, paid as u64));
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A differential check of the shown values against exact u128 ceilings, over seeded samples of the money domain and the edge values.
    /// Supporting evidence: the ceilings are proved by `shown_rate_is_the_exact_ceiling` and `shown_share_is_the_exact_ceiling` with
    /// `islands/lean/Ceilings.lean` (FS-658).
    #[test]
    fn shown_tenths_equal_exact_ceilings_over_seeded_samples() {
        let mut state: u64 = 0x2545_F491_4F6C_DD1D;
        let mut next = move || {
            state ^= state << 13;
            state ^= state >> 7;
            state ^= state << 17;
            state
        };
        for _ in 0..200_000 {
            let fee = (next() % (MAX_MONEY as u64 + 1)) as i64;
            let vsize = (next() % MAX_VSIZE as u64) as i64 + 1;
            let paid = (next() % MAX_MONEY as u64) as i64 + 1;
            assert_eq!(fee_rate_tenths(fee, vsize) as u128, (10 * fee as u128).div_ceil(vsize as u128));
            assert_eq!(fee_share_tenths(fee, paid) as u128, (1000 * fee as u128).div_ceil(paid as u128));
        }
        for fee in [0, 1, MAX_MONEY - 1, MAX_MONEY] {
            for size in [1, 2, MAX_VSIZE - 1, MAX_VSIZE] {
                assert_eq!(fee_rate_tenths(fee, size) as u128, (10 * fee as u128).div_ceil(size as u128));
            }
            for amount in [1, 2, MAX_MONEY - 1, MAX_MONEY] {
                assert_eq!(fee_share_tenths(fee, amount) as u128, (1000 * fee as u128).div_ceil(amount as u128));
            }
        }
        assert_eq!(fee_rate_tenths(1, 0), i64::MAX);
        assert_eq!(fee_rate_tenths(MAX_MONEY + 1, 1), i64::MAX);
        assert_eq!(fee_share_tenths(-1, 5), i64::MAX);
        assert_eq!(fee_share_tenths(5, 0), i64::MAX);
    }

    /// INV-5 and INV-6 over seeded samples at the limits: a fee that warns shows above its limit, `10 · rate` or `10 · share`. Supporting
    /// evidence: they follow from the lower bounds of POST-5 and POST-6 and the gap lemmas, which are proved (FS-658).
    #[test]
    fn warned_fees_show_above_their_limits_over_seeded_samples() {
        let mut state: u64 = 0x5851_F42D_4C95_7F2D;
        let mut next = move || {
            state ^= state << 13;
            state ^= state >> 7;
            state ^= state << 17;
            state
        };
        for _ in 0..200_000 {
            // The rate: a fee at, or next to, its limit `rate · vsize`.
            let rate = (next() % 10_000) as i64 + 1;
            let vsize = (next() % MAX_VSIZE as u64) as i64 + 1;
            let fee = (rate * vsize + (next() % 3) as i64 - 1).max(0);
            if warnings(rate as i32, 1, fee, 1, vsize) & HIGH_FEE_RATE != 0 {
                assert!(fee_rate_tenths(fee, vsize) > 10 * rate);
            }
            // The share: a fee at, or next to, its limit `share · paid / 100`.
            let share = (next() % 100) as i64 + 1;
            let paid = (next() % MAX_MONEY as u64) as i64 + 1;
            let fee = ((share * paid) / 100 + (next() % 3) as i64 - 1).max(0);
            if warnings(1, share as i32, fee, paid, 1) & HIGH_FEE_SHARE != 0 {
                assert!(fee_share_tenths(fee, paid) > 10 * share);
            }
        }
    }
}
