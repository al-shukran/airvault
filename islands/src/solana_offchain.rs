//! The signer rule of a Solana off-chain message on Lensly (FS-656, I15): the message is signed only when the signing account is its
//! first signer and appears nowhere else in the list. The review shows this account as "Signer" and the rest of the list as "Other
//! Signer" rows, so a list that names this account later, or names it again, would look the same as one that does not. Kotlin passes
//! this account's public key and the message's signers, 32 bytes each, back to back; the island decides. The result is [ACCEPT] (0) or
//! the set of reasons, each fact that does not hold setting its own bit.
#![forbid(unsafe_code)]

/// The result of an accepted message: no reason is set.
pub const ACCEPT: u32 = 0;

/// Bit 0: the first signer is not this account. A list that is empty or malformed has no first signer.
pub const NOT_FIRST: u32 = 1 << 0;

/// Bit 1: this account is named after the first position.
pub const NAMED_LATER: u32 = 1 << 1;

/// Bit 2: no signer is this account. A list that is empty or malformed names no signer.
pub const NOT_NAMED: u32 = 1 << 2;

/// The length of a Solana public key, in bytes.
pub const KEY_BYTES: usize = 32;

/// The reasons an off-chain message with these `signers` is refused for `account`, or [ACCEPT]. `account` is this account's public
/// key; `signers` the message's signer keys, KEY_BYTES each, in the order the message gives them. An `account` that is not KEY_BYTES
/// long, or `signers` whose length is not a multiple of KEY_BYTES, is malformed: it names no signer and has no first signer.
pub fn offchain_signers(account: &[u8], signers: &[u8]) -> u32 {
    if account.len() != KEY_BYTES || signers.len() % KEY_BYTES != 0 {
        return NOT_FIRST | NOT_NAMED;
    }
    let count = signers.len() / KEY_BYTES;
    let first = count >= 1 && signers[..KEY_BYTES] == *account;
    let mut later = false;
    for n in 1..count {
        later |= signers[n * KEY_BYTES..(n + 1) * KEY_BYTES] == *account;
    }
    let mut reasons = ACCEPT;
    if !first {
        reasons |= NOT_FIRST;
    }
    if later {
        reasons |= NAMED_LATER;
    }
    if !first && !later {
        reasons |= NOT_NAMED;
    }
    reasons
}

#[cfg(test)]
mod tests {
    use super::*;

    /// The key `n` of these tests: KEY_BYTES copies of the byte `n`.
    fn key(n: u8) -> [u8; KEY_BYTES] {
        [n; KEY_BYTES]
    }

    #[test]
    fn this_account_first_and_once_is_accepted() {
        assert_eq!(offchain_signers(&key(1), &key(1)), ACCEPT);
        assert_eq!(offchain_signers(&key(1), &[key(1), key(2)].concat()), ACCEPT);
    }

    #[test]
    fn this_account_after_another_is_not_first() {
        assert_eq!(offchain_signers(&key(1), &[key(2), key(1)].concat()), NOT_FIRST | NAMED_LATER);
    }

    #[test]
    fn this_account_first_and_again_is_named_later() {
        assert_eq!(offchain_signers(&key(1), &[key(1), key(2), key(1)].concat()), NAMED_LATER);
    }

    #[test]
    fn a_list_without_this_account_names_it_nowhere() {
        assert_eq!(offchain_signers(&key(1), &key(2)), NOT_FIRST | NOT_NAMED);
    }

    #[test]
    fn a_key_that_differs_in_its_last_byte_is_another_account() {
        let mut other = key(1);
        other[KEY_BYTES - 1] ^= 1;
        assert_eq!(offchain_signers(&key(1), &other), NOT_FIRST | NOT_NAMED);
    }

    #[test]
    fn empty_or_malformed_input_names_no_signer() {
        assert_eq!(offchain_signers(&key(1), &[]), NOT_FIRST | NOT_NAMED);
        assert_eq!(offchain_signers(&key(1), &key(1)[..KEY_BYTES - 1]), NOT_FIRST | NOT_NAMED);
        assert_eq!(offchain_signers(&key(1)[..KEY_BYTES - 1], &key(1)), NOT_FIRST | NOT_NAMED);
    }
}

#[cfg(kani)]
mod proofs {
    use super::*;

    const ALL_BITS: u32 = NOT_FIRST | NAMED_LATER | NOT_NAMED;

    /// The most signers the harness passes: a first, a middle and a last position.
    const SIGNERS: usize = 3;

    /// (a) For every account key and every list of up to three signer keys: each bit is set exactly for its own cause, the message
    /// is accepted exactly when the first key is this account byte for byte and no later key is, and no other bit is set.
    #[kani::proof]
    #[kani::unwind(34)]
    fn a_well_formed_list_follows_the_first_signer_rule() {
        let account: [u8; KEY_BYTES] = kani::any();
        let keys: [[u8; KEY_BYTES]; SIGNERS] = kani::any();
        let count: usize = kani::any();
        kani::assume(count <= SIGNERS);
        let flat: [u8; SIGNERS * KEY_BYTES] = kani::any();
        for n in 0..SIGNERS {
            for i in 0..KEY_BYTES {
                kani::assume(flat[n * KEY_BYTES + i] == keys[n][i]);
            }
        }

        let reasons = offchain_signers(&account, &flat[..count * KEY_BYTES]);

        let first = count >= 1 && keys[0] == account;
        let later = (1..count).any(|n| keys[n] == account);
        let named = (0..count).any(|n| keys[n] == account);
        assert_eq!((reasons & NOT_FIRST) != 0, !first);
        assert_eq!((reasons & NAMED_LATER) != 0, later);
        assert_eq!((reasons & NOT_NAMED) != 0, !named);
        assert_eq!(reasons == ACCEPT, first && !later);
        assert_eq!(reasons & !ALL_BITS, 0);
    }

    /// (b) An account that is not KEY_BYTES long, or a list whose length is not a multiple of KEY_BYTES, whatever its bytes, names
    /// no signer and has no first signer, so it is refused. Lengths up to one byte past a key and past three keys.
    #[kani::proof]
    #[kani::unwind(34)]
    fn malformed_input_is_refused() {
        let account: [u8; KEY_BYTES + 1] = kani::any();
        let account_len: usize = kani::any();
        kani::assume(account_len <= account.len());
        let signers: [u8; SIGNERS * KEY_BYTES + 1] = kani::any();
        let len: usize = kani::any();
        kani::assume(len <= signers.len());
        kani::assume(account_len != KEY_BYTES || len % KEY_BYTES != 0);
        assert_eq!(offchain_signers(&account[..account_len], &signers[..len]), NOT_FIRST | NOT_NAMED);
    }
}
