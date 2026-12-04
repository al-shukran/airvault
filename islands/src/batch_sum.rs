//! The batch sum of the registry's step coverage (FS-660): a Multicall3 batch is funded only when the values of its calls sum exactly to
//! the value sent (`FundedBatch` in Kotlin). An amount is an unsigned 320-bit integer, which holds the sum of any real batch's values (each
//! a 256-bit uint256). A sum that does not fit in 320 bits is not equal to any total, so the proof needs no bound on the number of values.
#![forbid(unsafe_code)]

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

    fn amount(value: u64) -> Amount {
        Amount([value, 0, 0, 0, 0])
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
        assert_eq!(Amount([u64::MAX; 5]).checked_add(amount(1)), None);
        assert_eq!(amount(2).checked_add(amount(3)), Some(amount(5)));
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
}

#[cfg(kani)]
mod proofs {
    use super::*;
    use core::sync::atomic::{AtomicU32, AtomicU64, AtomicUsize, Ordering};

    fn any_amount() -> Amount {
        Amount(kani::any())
    }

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

    /// The index the well-formed flat-parser proofs probe: the recording stand-in records the item at this index, and a proof that stores
    /// any index in it checks every index.
    static FLAT_PROBE: AtomicUsize = AtomicUsize::new(0);
    /// What the recording stand-in for `sums_to` was passed and gave: the number of calls, the length of the list, the item at the probe
    /// index, the total and the answer.
    static FLAT_CALLS: AtomicUsize = AtomicUsize::new(0);
    static FLAT_LEN: AtomicUsize = AtomicUsize::new(0);
    static FLAT_AMOUNT: [AtomicU64; 5] = [const { AtomicU64::new(0) }; 5];
    static FLAT_TOTAL: [AtomicU64; 5] = [const { AtomicU64::new(0) }; 5];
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

    /// Stands in for `sums_to` in the well-formed proof: records what it was passed, and gives any answer.
    fn recording_sums_to(values: &[Amount], total: Amount) -> bool {
        if let Some(value) = values.get(record_call(values.len())) {
            store_amount(&FLAT_AMOUNT, *value);
        }
        store_amount(&FLAT_TOTAL, total);
        let answer: bool = kani::any();
        FLAT_ANSWER.store(u32::from(answer), Ordering::Relaxed);
        answer
    }

    /// `amount` is the 32 bytes `bytes` read big-endian: a uint256 whose byte i, from the most significant, is `bytes[i]`.
    fn reads_be32(amount: Amount, bytes: &[u8]) -> bool {
        amount.0[4] == 0 && (0..32).all(|byte| be_byte(amount, byte) == bytes[byte])
    }

    /// The well-formed path of `sums_to_flat` (FS-660, the flat parser): for up to [FLAT_MAX] values of 32 bytes and a 32-byte total,
    /// `sums_to_flat` calls `sums_to` once, with a list of exactly `count` amounts whose amount i is the 32 bytes from `32 * i` read
    /// big-endian, and the total read big-endian, and returns its answer unchanged. The probe index is any index, so every amount is
    /// checked. Each count is a call of its own; count 0 is `sums_to_flat_passes_an_empty_list`, as CBMC 6.11 on x86_64 Linux reports a
    /// dealloc that cannot happen for a recording stand-in passed an empty list (it verifies on aarch64 macOS).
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
        assert!(reads_be32(load_amount(&FLAT_TOTAL), &total));
        assert_eq!(u32::from(equal), FLAT_ANSWER.load(Ordering::Relaxed));
        if index < count {
            assert!(reads_be32(load_amount(&FLAT_AMOUNT), &values[32 * index..32 * index + 32]));
        }
    }
}
