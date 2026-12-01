//! The room of Lumio's wallet record for the account names of a pairing (FS-661 P1). Lumio keeps every custom name of a Bitcoin, Solana or
//! Algorand account exactly as Lensly sent it, in the wallet's META record, or refuses the code: it never replaces a name. The record has a
//! fixed size, so this island decides whether the names of one pairing fit it, and its proofs show that every pairing Lensly can make does.
//! Kotlin passes the UTF-8 length of each stored text and decides nothing; the record layout is `PairRecords.encodeMeta` (Lumio).
#![forbid(unsafe_code)]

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
    /// the version and two counts (9 bytes), then for each of at most 100 accounts at least 9 bytes (its key and the length of its address,
    /// counting the address as empty), and for a named one at least 4 more and its name in modified UTF-8, which is never shorter than its
    /// UTF-8. So `bitcoin` accounts, `named` of them with `text` bytes of custom names, satisfy the inequality assumed below.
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
