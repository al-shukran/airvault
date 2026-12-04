//! The Solana fees that SolanaRequestReview shows (chains/solana/signer): the base fee, the priority fee and the most a transaction can
//! cost. A base fee is the signatures the network charges, times the lamports each one costs. A priority fee is the compute units,
//! times the micro-lamports each one costs, rounded up to a whole lamport. Each fee is capped at the largest `u64`, as the review has
//! always capped it. The max fee is the base fee plus the priority fee, saturating at the same cap. Every product and sum is taken in
//! u128, where none of them can overflow, so the cap is the only rounding that is not the ceiling.
#![forbid(unsafe_code)]

/// One lamport is this many micro-lamports.
const MICRO_LAMPORTS_PER_LAMPORT: u128 = 1_000_000;

/// The base fee in lamports: `signatures · lamports_per_signature`, capped at `u64::MAX`.
pub fn base_fee(signatures: u64, lamports_per_signature: u64) -> u64 {
    cap(u128::from(signatures) * u128::from(lamports_per_signature))
}

/// The priority fee in lamports: `units · micro_lamports_per_unit` micro-lamports, rounded up to a whole lamport and capped at `u64::MAX`.
pub fn priority_fee(units: u64, micro_lamports_per_unit: u64) -> u64 {
    cap(lamports_rounded_up(micro(units, micro_lamports_per_unit)))
}

/// The most the transaction can cost in fees: the base fee plus the priority fee, saturating at `u64::MAX`.
pub fn max_fee(signatures: u64, lamports_per_signature: u64, units: u64, micro_lamports_per_unit: u64) -> u64 {
    base_fee(signatures, lamports_per_signature).saturating_add(priority_fee(units, micro_lamports_per_unit))
}

/// The product of the units and the price, in micro-lamports. Both are `u64`, so the product fits in a u128.
fn micro(units: u64, micro_lamports_per_unit: u64) -> u128 {
    u128::from(units) * u128::from(micro_lamports_per_unit)
}

/// `⌈micro_lamports / 1 000 000⌉`, the whole lamports the micro-lamports round up to, from the quotient and the remainder.
/// `islands/lean/Ceilings.lean` proves it is the ceiling and never wraps, for every u128, and fails when this body changes (FS-658).
fn lamports_rounded_up(micro_lamports: u128) -> u128 {
    let (quotient, remainder) = (micro_lamports / MICRO_LAMPORTS_PER_LAMPORT, micro_lamports % MICRO_LAMPORTS_PER_LAMPORT);
    quotient + u128::from(remainder != 0)
}

/// `value`, capped at `u64::MAX`.
fn cap(value: u128) -> u64 {
    u64::try_from(value).unwrap_or(u64::MAX)
}

#[cfg(kani)]
mod proofs {
    use super::*;
    use std::sync::atomic::{AtomicU64, Ordering};

    /// `u64::MAX` as a u128, the cap of every fee.
    const CAP: u128 = u64::MAX as u128;

    fn inputs() -> (u64, u64, u64, u64) {
        (kani::any(), kani::any(), kani::any(), kani::any())
    }

    /// SOL-POST-1: the base fee is the exact product of the signatures and the lamports, capped at `u64::MAX`.
    #[kani::proof]
    fn base_fee_is_the_capped_product() {
        let (signatures, lamports): (u64, u64) = (kani::any(), kani::any());
        let exact = u128::from(signatures) * u128::from(lamports);
        let spec = if exact > CAP { CAP } else { exact };
        assert_eq!(u128::from(base_fee(signatures, lamports)), spec);
    }

    /// SOL-POST-3, the step that joins the parts: the sum of two capped fees, capped again, is the capped exact sum, for any `x` and `y`:
    /// `min(min(x, cap) + min(y, cap), cap) = min(x + y, cap)`. With SOL-POST-1 and SOL-POST-2 it gives the max fee exactly, capped.
    #[kani::proof]
    fn capped_parts_add_to_the_capped_sum() {
        let (x, y): (u128, u128) = (kani::any(), kani::any());
        assert_eq!((x.min(CAP) + y.min(CAP)).min(CAP), x.saturating_add(y).min(CAP));
    }

    /// SOL-INV-1: no input panics or overflows in any of the three fees (Kani checks both by default).
    #[kani::proof]
    fn fees_never_panic_or_overflow() {
        let (signatures, lamports, units, micro_price) = inputs();
        let _ = base_fee(signatures, lamports);
        let _ = priority_fee(units, micro_price);
        let _ = max_fee(signatures, lamports, units, micro_price);
    }

    /// `lamports_rounded_up` replaced by its specification: some `q` with `x ≤ q · 10⁶ < x + 10⁶`, which only `⌈x / 10⁶⌉` satisfies.
    /// The products are checked, so a `q` whose product wraps is never chosen; the real ceiling's product is below `x + 10⁶`, which fits
    /// in u128 for every `x` the stub admits. `islands/lean/Ceilings.lean` proves that `lamports_rounded_up` returns the ceiling without
    /// wrapping, for every u128, so what holds for the stub holds for the function (FS-658).
    fn lamports_rounded_up_spec(micro_lamports: u128) -> u128 {
        assert!(micro_lamports <= u128::MAX - MICRO_LAMPORTS_PER_LAMPORT);
        let q: u128 = kani::any();
        let product = q.checked_mul(MICRO_LAMPORTS_PER_LAMPORT);
        kani::assume(product.is_some_and(|p| micro_lamports <= p && p < micro_lamports + MICRO_LAMPORTS_PER_LAMPORT));
        q
    }

    /// SOL-POST-2, for every `units` and every price: the priority fee is `⌈units · price / 10⁶⌉`, capped at `u64::MAX`. Above the cap
    /// it is the cap; at or below it, it is the ceiling.
    #[kani::proof]
    #[kani::stub(lamports_rounded_up, lamports_rounded_up_spec)]
    fn priority_fee_is_the_capped_exact_ceiling() {
        let (units, price): (u64, u64) = (kani::any(), kani::any());
        let exact = u128::from(units) * u128::from(price);
        let shown = u128::from(priority_fee(units, price));
        if exact > CAP * MICRO_LAMPORTS_PER_LAMPORT {
            assert_eq!(shown, CAP);
        } else {
            assert!(exact <= shown * MICRO_LAMPORTS_PER_LAMPORT && shown * MICRO_LAMPORTS_PER_LAMPORT < exact + MICRO_LAMPORTS_PER_LAMPORT);
        }
    }

    /// The fee the stand-in for `base_fee` last returned, and the one for `priority_fee`: `max_fee_is_the_capped_sum` reads them back.
    static BASE_RETURNED: AtomicU64 = AtomicU64::new(0);
    static PRIORITY_RETURNED: AtomicU64 = AtomicU64::new(0);

    /// `base_fee` answers any value and records it. `base_fee_is_the_capped_product` proves the real function.
    fn base_fee_any(_signatures: u64, _lamports_per_signature: u64) -> u64 {
        let fee: u64 = kani::any();
        BASE_RETURNED.store(fee, Ordering::SeqCst);
        fee
    }

    /// `priority_fee` answers any value and records it. `priority_fee_is_the_capped_exact_ceiling` proves the real function.
    fn priority_fee_any(_units: u64, _micro_lamports_per_unit: u64) -> u64 {
        let fee: u64 = kani::any();
        PRIORITY_RETURNED.store(fee, Ordering::SeqCst);
        fee
    }

    /// SOL-POST-4: the max fee is the capped sum of its two parts, `min(base + priority, u64::MAX)`. The parts are stood in for by the
    /// recording stand-ins above, so no multiplication is in this proof: it is the sum and the cap that `max_fee` itself adds.
    #[kani::proof]
    #[kani::stub(base_fee, base_fee_any)]
    #[kani::stub(priority_fee, priority_fee_any)]
    fn max_fee_is_the_capped_sum() {
        let (signatures, lamports, units, micro_price): (u64, u64, u64, u64) = inputs();
        let shown = u128::from(max_fee(signatures, lamports, units, micro_price));
        let base = u128::from(BASE_RETURNED.load(Ordering::SeqCst));
        let priority = u128::from(PRIORITY_RETURNED.load(Ordering::SeqCst));
        assert_eq!(shown, (base + priority).min(CAP));
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A differential check of the priority fee against the exact ceiling in u128, capped at `u64::MAX`, over seeded samples of every
    /// magnitude and the edge values. Supporting evidence: SOL-POST-2 is proved by `priority_fee_is_the_capped_exact_ceiling` with
    /// `islands/lean/Ceilings.lean` (FS-658).
    #[test]
    fn priority_fee_equals_the_exact_capped_ceiling_over_seeded_samples() {
        let mut state: u64 = 0x9E37_79B9_7F4A_7C15;
        let mut next = move || {
            state ^= state << 13;
            state ^= state >> 7;
            state ^= state << 17;
            state
        };
        let check = |units: u64, price: u64| {
            let exact = u128::from(units) * u128::from(price);
            let expected = exact.div_ceil(MICRO_LAMPORTS_PER_LAMPORT).min(u128::from(u64::MAX));
            assert_eq!(u128::from(priority_fee(units, price)), expected, "units {units}, micro-lamports {price}");
        };
        for _ in 0..200_000 {
            let units = next() >> (next() % 64);
            let price = next() >> (next() % 64);
            check(units, price);
        }
        for units in [0, 1, 999_999, 1_000_000, 1_000_001, u64::MAX] {
            for price in [0, 1, 999_999, 1_000_000, 1_000_001, u64::MAX] {
                check(units, price);
            }
        }
    }
}
