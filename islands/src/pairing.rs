//! The pairing codec's decisions on runs of accounts and on ids (FS-661 P1). `PairingCodec.kt` writes the accounts of a wallet in runs of
//! consecutive indexes, and reads each run back within the bounds below. The loops over accounts and entries stay in Kotlin. Each function
//! here decides one rule on fixed-width fields and returns the answer. A malformed input is refused, never repaired.
//!
//! It also holds the room of Lumio's wallet record for the account names of a pairing. Lumio keeps every custom name of a Bitcoin, Solana or
//! Algorand account exactly as Lensly sent it, in the wallet's META record, or refuses the code: it never replaces a name. The record has a
//! fixed size, so `names_fit` decides whether the names of one pairing fit it, and its proofs show that every pairing Lensly can make does.
//! Kotlin passes the UTF-8 length of each stored text and decides nothing; the record layout is `PairRecords.encodeMeta` (Lumio).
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


/// The plaintext a META record holds (WalletFolder.META_CAPACITY). The vault refuses a longer record.
pub const META_CAPACITY: u64 = 8192;

/// The longest name, wallet name or Auto-Name base a pairing carries, in UTF-8 bytes (PairingCodec.MAX_NAME_BYTES).
pub const MAX_NAME_BYTES: u32 = 96;

/// The fixed part of a META record: the version (1), the fingerprint (4), the creation time (8), the length of the wallet name (1), the
/// length of the Auto-Name base (1), the number of Ethereum accounts (1), and the number of names of each of the three chains (3).
pub const FIXED_BYTES: u64 = 19;

/// The bytes of a META record whose wallet name takes `wallet_name` bytes, whose stored Auto-Name base takes `base` bytes (0 when the base
/// is the wallet name, which is then not stored), and that holds `names` account names of `text` bytes in all, each after its length byte.
/// A sum that does not fit in 64 bits saturates, so it is never below the true size.
pub fn record_bytes(wallet_name: u32, base: u32, names: u64, text: u64) -> u64 {
    FIXED_BYTES
        .saturating_add(u64::from(wallet_name))
        .saturating_add(u64::from(base))
        .saturating_add(names)
        .saturating_add(text)
}

/// Whether a META record holds the wallet name, the base and the account names: `names` holds the UTF-8 length of each name's stored text,
/// with 0 for an account that shows its Auto-Name. A length above [`MAX_NAME_BYTES`] is refused, as the record refuses it.
pub fn names_fit(wallet_name: u32, base: u32, names: &[u32]) -> bool {
    if wallet_name > MAX_NAME_BYTES || base > MAX_NAME_BYTES {
        return false;
    }
    let mut text: u64 = 0;
    for &length in names {
        if length > MAX_NAME_BYTES {
            return false;
        }
        text += u64::from(length);
    }
    record_bytes(wallet_name, base, names.len() as u64, text) <= META_CAPACITY
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_record_holds_names_up_to_its_capacity_and_not_one_byte_more() {
        // 19 + 96 + 96 = 211 fixed bytes leave 7981: 82 names of 96 bytes take 82 * 97 = 7954, and a name of 26 bytes fills the other 27.
        let mut names = vec![MAX_NAME_BYTES; 82];
        names.push(26);
        assert_eq!(record_bytes(96, 96, names.len() as u64, 82 * 96 + 26), META_CAPACITY);
        assert!(names_fit(96, 96, &names));
        names.pop();
        names.push(27);
        assert!(!names_fit(96, 96, &names));
    }

    #[test]
    fn a_length_beyond_a_name_is_refused() {
        assert!(names_fit(MAX_NAME_BYTES, MAX_NAME_BYTES, &[MAX_NAME_BYTES]));
        assert!(!names_fit(MAX_NAME_BYTES + 1, 0, &[]));
        assert!(!names_fit(1, MAX_NAME_BYTES + 1, &[]));
        assert!(!names_fit(1, 0, &[MAX_NAME_BYTES + 1]));
        assert!(!names_fit(1, 0, &[u32::MAX]));
    }

    #[test]
    fn no_names_fit() {
        assert!(names_fit(1, 0, &[]));
        assert_eq!(record_bytes(1, 0, 0, 0), FIXED_BYTES + 1);
    }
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

    /// The most names in the exact proof. The loop adds one name per step, so a longer list is the same step repeated (see FS-661).
    const NAMES: usize = 4;

    /// (a) `names_fit` is the record's size rule: true exactly when the wallet name, the base and every name are within a name's length,
    /// and the fixed part, the wallet name, the base and each name with its length byte take at most the record's capacity. The size is
    /// computed here in u128, so the rule holds without the saturation of `record_bytes`.
    #[kani::proof]
    #[kani::unwind(5)]
    fn names_fit_is_the_record_size_rule() {
        let wallet_name: u32 = kani::any();
        let base: u32 = kani::any();
        let lengths: [u32; NAMES] = kani::any();
        let count: usize = kani::any();
        kani::assume(count <= NAMES);
        let names = &lengths[..count];
        let mut within = wallet_name <= MAX_NAME_BYTES && base <= MAX_NAME_BYTES;
        let mut size = u128::from(FIXED_BYTES) + u128::from(wallet_name) + u128::from(base);
        for (position, &length) in lengths.iter().enumerate() {
            if position < count {
                within &= length <= MAX_NAME_BYTES;
                size += 1 + u128::from(length);
            }
        }
        assert_eq!(names_fit(wallet_name, base, names), within && size <= u128::from(META_CAPACITY));
    }

    /// (b) Every pairing that Lensly can make fits the record, so Lumio keeps all its names and refuses none of its codes.
    ///
    /// What Lensly can make (Lensly's code, FS-661 P1): the wallet name and the base are at most [`MAX_NAME_BYTES`]. Lensly names a Solana
    /// or Algorand account only by its Auto-Name (PairingKeys.kt: no profile), which Lumio stores with no text, whole or cut to the
    /// pairing's room, and it keeps at most 100 accounts of each. A Bitcoin account's custom name is its profile name, cut to
    /// [`MAX_NAME_BYTES`], and Lensly keeps the profiles in its Bitcoin record, which holds at most 8192 bytes (WalletFolder.BITCOIN_CAPACITY):
    /// the version and two counts (9 bytes), then for each of at most 100 accounts at least 9 bytes (72 in its layout since #3103: its network,
    /// Script Type and index, its 65-byte account key and a profile byte), and for a named one at least 4 more and its name in modified UTF-8,
    /// which is never shorter than its UTF-8. So `bitcoin` accounts, `named` of them with `text` bytes of custom names, satisfy the
    /// inequality assumed below.
    #[kani::proof]
    fn every_name_lensly_can_send_fits() {
        let wallet_name: u32 = kani::any();
        let base: u32 = kani::any();
        kani::assume(wallet_name <= MAX_NAME_BYTES && base <= MAX_NAME_BYTES);
        let bitcoin: u64 = kani::any();
        let named: u64 = kani::any();
        let text: u64 = kani::any();
        let solana: u64 = kani::any();
        let algorand: u64 = kani::any();
        kani::assume(bitcoin <= 100 && named <= bitcoin && solana <= 100 && algorand <= 100);
        kani::assume(text <= u64::from(MAX_NAME_BYTES) * named);
        kani::assume(9 + 9 * bitcoin + 4 * named + text <= 8192);
        assert!(record_bytes(wallet_name, base, bitcoin + solana + algorand, text) <= META_CAPACITY);
    }

    /// (c) (b) rests on the limit of Lensly's Bitcoin record: without it, 100 Bitcoin names of 96 bytes beside 200 Auto-Names would not
    /// fit. So FS-661 names that limit in its trust base.
    #[kani::proof]
    fn without_the_lensly_limit_the_names_would_not_fit() {
        assert!(record_bytes(MAX_NAME_BYTES, MAX_NAME_BYTES, 300, 100 * u64::from(MAX_NAME_BYTES)) > META_CAPACITY);
    }
}
