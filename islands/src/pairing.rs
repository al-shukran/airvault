//! The pairing codec's decisions on runs of accounts and on ids (FS-661 P1). `PairingCodec.kt` writes the accounts of a wallet in runs of
//! consecutive indexes, and reads each run back within the bounds below. The loops over accounts and entries stay in Kotlin. Each function
//! here decides one rule on fixed-width fields and returns the answer. A malformed input is refused, never repaired.
#![forbid(unsafe_code)]

/// The largest account index the codec writes: the 31 bits below the hardened bit (`PairingCodec.kt` `INDEX_MASK`).
pub const INDEX_MASK: u64 = 0x7FFF_FFFF;

/// The most accounts one run may hold (`PairingCodec.kt` `MAX_ACCOUNTS`).
pub const MAX_RUN: u64 = 512;

/// The length of a UUID in its text form: 32 hex digits and four dashes.
const UUID_LENGTH: usize = 36;

/// The positions of the four dashes of a UUID in its text form.
const UUID_DASHES: [usize; 4] = [8, 13, 18, 23];

/// Whether `next` continues the run that starts at `head`, as `PairingCodec.kt` `continues` decides it. Fields 0 to 7 are the chain id, the
/// curve code, the kind code, the purpose, the coin type, the suffix id, the key length and the chain-code presence (0 or 1). Field 8 is the
/// account index. The run continues when fields 0 to 7 are equal and the index of `next` is the index of `head` plus `run_len`, the number of
/// accounts in the run so far. A sum that overflows does not continue.
pub fn continues_run(head: &[u64; 9], run_len: u64, next: &[u64; 9]) -> bool {
    head[..8] == next[..8] && head[8].checked_add(run_len) == Some(next[8])
}

/// Whether a run of `count` accounts from index `first` fits the codec's range, as `PairingCodec.kt` `decodeRun` checks it: the count is
/// from 1 to `MAX_RUN`, and the first and the last index, `first + count - 1`, are at most `INDEX_MASK`.
pub fn run_fits(first: u64, count: u64) -> bool {
    (1..=MAX_RUN).contains(&count) && first <= INDEX_MASK && first + count - 1 <= INDEX_MASK
}

/// Whether `text` is a lower-case UUID in its 36-character form: a dash at positions 8, 13, 18 and 23, and a lower-case hex digit everywhere
/// else. These are the ids that `UUID.fromString(text).toString() == text` accepts, and `PairingCodec.kt` packs them as their 16 bytes. Any
/// other id stays text.
pub fn is_canonical_uuid(text: &[u8]) -> bool {
    text.len() == UUID_LENGTH
        && text.iter().enumerate().all(|(position, &byte)| {
            if UUID_DASHES.contains(&position) {
                byte == b'-'
            } else {
                matches!(byte, b'0'..=b'9' | b'a'..=b'f')
            }
        })
}

#[cfg(kani)]
mod proofs {
    use super::*;

    /// The longest id in the proofs. A canonical UUID is 36 bytes, so ids of up to 40 bytes cover the length check on both sides of it.
    const LONGEST: usize = 40;

    /// The rule of `continues_run`, transcribed separately: fields 0 to 7 are equal one by one, and the index of `next` is the index of `head`
    /// plus the run length. The sum is taken in 128 bits, so it cannot overflow.
    fn continues_rule(head: &[u64; 9], run_len: u64, next: &[u64; 9]) -> bool {
        let mut equal_so_far = true;
        for field in 0..8 {
            equal_so_far = equal_so_far && head[field] == next[field];
        }
        equal_so_far && u128::from(head[8]) + u128::from(run_len) == u128::from(next[8])
    }

    /// (a) `continues_run` is the rule for every head, next and run length. A run that continues has its next index at the head's index
    /// plus the run length. The unwind bound covers the 64-byte `memcmp` that Kani models for the slice comparison of fields 0 to 7.
    #[kani::proof]
    #[kani::unwind(70)]
    fn continues_run_is_the_rule() {
        let head: [u64; 9] = kani::any();
        let next: [u64; 9] = kani::any();
        let run_len: u64 = kani::any();
        let continues = continues_run(&head, run_len, &next);
        assert_eq!(continues, continues_rule(&head, run_len, &next));
        if continues {
            assert_eq!(u128::from(next[8]), u128::from(head[8]) + u128::from(run_len));
        }
    }

    /// (b) `run_fits` is the rule on the codec's domain: every first index up to `INDEX_MASK` and every count up to `MAX_RUN`. The count is
    /// at least 1, and the last index is at most `INDEX_MASK`. The last index is taken in signed 128-bit arithmetic, since the count may be 0.
    #[kani::proof]
    fn run_fits_is_exact_on_the_decoder_domain() {
        let first: u64 = kani::any();
        let count: u64 = kani::any();
        kani::assume(first <= INDEX_MASK);
        kani::assume(count <= MAX_RUN);
        let last = i128::from(first) + i128::from(count) - 1;
        let rule = count >= 1 && last <= i128::from(INDEX_MASK);
        assert_eq!(run_fits(first, count), rule);
    }

    /// The rule of `is_canonical_uuid`, transcribed separately: the length is 36, and each position is checked in turn.
    fn uuid_rule(text: &[u8]) -> bool {
        if text.len() != UUID_LENGTH {
            return false;
        }
        for position in 0..UUID_LENGTH {
            let byte = text[position];
            let ok = if position == 8 || position == 13 || position == 18 || position == 23 {
                byte == b'-'
            } else {
                byte.is_ascii_digit() || (b'a'..=b'f').contains(&byte)
            };
            if !ok {
                return false;
            }
        }
        true
    }

    /// (c) `is_canonical_uuid` is the rule for every id of up to `LONGEST` bytes: 36 bytes, a dash at each of the four positions, and a
    /// lower-case hex digit everywhere else. An upper-case digit is refused.
    #[kani::proof]
    #[kani::unwind(41)]
    fn canonical_uuid_is_the_rule() {
        let bytes: [u8; LONGEST] = kani::any();
        let len: usize = kani::any();
        kani::assume(len <= LONGEST);
        let text = &bytes[..len];
        assert_eq!(is_canonical_uuid(text), uuid_rule(text));
    }

    /// (d) `run_fits` returns for every input. Its sum is reached only with a count from 1 and a first index up to `INDEX_MASK`, so it cannot
    /// overflow. `continues_run` and `is_canonical_uuid` need no panic proof of their own: (a) and (c) call them on every input, and a panic
    /// in either would fail those harnesses.
    #[kani::proof]
    fn never_panics() {
        let _ = run_fits(kani::any(), kani::any());
    }
}
