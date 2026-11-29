//! The Bitcoin fee warnings of `BtcFeeThresholds.warnings` (chains/bitcoin/signer/.../BtcFeeThresholds.kt).
//!
//! For a review whose fee is `fee` sat, whose outputs that are not the owner's change send `paid` sat in all, whose estimated
//! size is `vsize` vbytes, and whose limits are `rate` sat/vB and `share` per cent:
//! - the fee rate warns when `vsize > 0` and `fee > rate * vsize`;
//! - the fee share warns when `paid > 0` and `fee * 100 > share * paid`.
//! A value on the limit does not warn. Every product is taken in i128, where none of them can overflow, so the answer is the
//! mathematical one. The Kotlin Long products wrap (issue #1807); this island does not.
#![forbid(unsafe_code)]

/// Bit 0 of the result: the fee rate is above the limit.
pub const HIGH_FEE_RATE: u32 = 1 << 0;

/// Bit 1 of the result: the fee share is above the limit.
pub const HIGH_FEE_SHARE: u32 = 1 << 1;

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
}
