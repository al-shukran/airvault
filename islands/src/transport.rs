//! The acceptance rules of the pairing messages (FS-661): whether a sign request is accepted on Lensly, and whether a signature
//! answering a request is accepted on Lumio. Kotlin computes each fact with the crypto and the storage it has, and passes the facts
//! here. The account and address facts of a Solana or Algorand sign request are the exception: `accept_key_request` decides them from
//! the wallet's stored keys. A message is accepted only when every fact holds. Each fact that does not hold sets its own bit of the
//! result, and no other bit. The result is [ACCEPT] (0) or the set of reasons.
#![forbid(unsafe_code)]

/// The result of an accepted message: no reason is set.
pub const ACCEPT: u32 = 0;

/// Bit 0 of [`accept_request`]: the request names another wallet than this one.
pub const DIFFERENT_WALLET: u32 = 1 << 0;

/// Bit 1 of [`accept_request`]: the derivation path names no account of this wallet.
pub const UNKNOWN_ACCOUNT: u32 = 1 << 1;

/// Bit 2 of [`accept_request`]: the address the request names is not the address of its account.
pub const ADDRESS_MISMATCH: u32 = 1 << 2;

/// Bit 0 of [`accept_response`]: the signature answers another request.
pub const OTHER_REQUEST: u32 = 1 << 0;

/// Bit 1 of [`accept_response`]: the signature does not verify over the bytes it signs.
pub const BAD_SIGNATURE: u32 = 1 << 1;

/// Bit 2 of [`accept_response`]: the signer is not the paired account.
pub const NOT_PAIRED_ACCOUNT: u32 = 1 << 2;

/// Accepts a sign request on Lensly when its wallet, its account and its address are this vault's, else the reasons.
pub fn accept_request(wallet_matches: bool, account_known: bool, address_matches: bool) -> u32 {
    let mut reasons = ACCEPT;
    if !wallet_matches {
        reasons |= DIFFERENT_WALLET;
    }
    if !account_known {
        reasons |= UNKNOWN_ACCOUNT;
    }
    if !address_matches {
        reasons |= ADDRESS_MISMATCH;
    }
    reasons
}

/// Accepts a signature that answers a request on Lumio when it answers this request, verifies, and is by the paired account, else
/// the reasons.
pub fn accept_response(
    answers_this_request: bool,
    signature_verifies: bool,
    signer_is_paired_account: bool,
) -> u32 {
    let mut reasons = ACCEPT;
    if !answers_this_request {
        reasons |= OTHER_REQUEST;
    }
    if !signature_verifies {
        reasons |= BAD_SIGNATURE;
    }
    if !signer_is_paired_account {
        reasons |= NOT_PAIRED_ACCOUNT;
    }
    reasons
}

/// The length of one stored Solana or Algorand public key, in bytes.
pub const KEY_BYTES: usize = 32;

/// Accepts a Solana or Algorand sign request on Lensly, deciding its account and address facts from the wallet's stored keys.
/// `account` is the account number N that the request's path names, or -1 when the path is not of the chain's form. `keys` holds
/// the wallet's stored public keys, KEY_BYTES each, in account order. `named` is the public key of the address the request names,
/// or None when it names none. The account is known when the wallet has a key N. The address matches when the request names none,
/// when the account is unknown, or when `named` equals key N. A `keys` whose length is not a multiple of KEY_BYTES is malformed:
/// it knows no account and matches no address. The wallet fact is passed as it is, so its reason is always reported.
pub fn accept_key_request(wallet_matches: bool, account: i64, keys: &[u8], named: Option<&[u8]>) -> u32 {
    if keys.len() % KEY_BYTES != 0 {
        return accept_request(wallet_matches, false, false);
    }
    let key = key_of(account, keys);
    let address_matches = match (named, key) {
        (Some(named), Some(key)) => named == key,
        _ => true,
    };
    accept_request(wallet_matches, key.is_some(), address_matches)
}

/// Key N of `keys`, or None when N is negative or the wallet has no key N.
fn key_of(account: i64, keys: &[u8]) -> Option<&[u8]> {
    let n = usize::try_from(account).ok()?;
    let start = n.checked_mul(KEY_BYTES)?;
    keys.get(start..start.checked_add(KEY_BYTES)?)
}

#[cfg(test)]
mod tests {
    use super::*;

    /// The key of account `n` in these tests: KEY_BYTES copies of the byte `n`.
    fn key(n: u8) -> [u8; KEY_BYTES] {
        [n; KEY_BYTES]
    }

    /// The three stored keys of these tests, flat, in account order.
    fn stored() -> Vec<u8> {
        [key(0), key(1), key(2)].concat()
    }

    #[test]
    fn a_stored_account_with_no_named_address_is_accepted() {
        assert_eq!(accept_key_request(true, 1, &stored(), None), ACCEPT);
    }

    #[test]
    fn an_account_past_the_stored_keys_is_unknown() {
        assert_eq!(accept_key_request(true, 3, &stored(), None), UNKNOWN_ACCOUNT);
    }

    #[test]
    fn a_negative_account_is_unknown() {
        assert_eq!(accept_key_request(true, -1, &stored(), None), UNKNOWN_ACCOUNT);
    }

    #[test]
    fn the_largest_account_is_unknown_without_overflow() {
        assert_eq!(accept_key_request(true, i64::MAX, &stored(), None), UNKNOWN_ACCOUNT);
    }

    #[test]
    fn the_stored_key_of_the_account_is_accepted() {
        assert_eq!(accept_key_request(true, 1, &stored(), Some(&key(1)[..])), ACCEPT);
    }

    #[test]
    fn a_named_address_that_differs_in_its_last_byte_is_a_mismatch() {
        let mut other = key(1);
        other[KEY_BYTES - 1] ^= 1;
        assert_eq!(accept_key_request(true, 1, &stored(), Some(&other[..])), ADDRESS_MISMATCH);
    }

    #[test]
    fn a_named_address_of_31_or_33_bytes_is_a_mismatch() {
        let short = key(1)[..KEY_BYTES - 1].to_vec();
        let mut long = key(1).to_vec();
        long.push(1);
        assert_eq!(accept_key_request(true, 1, &stored(), Some(&short[..])), ADDRESS_MISMATCH);
        assert_eq!(accept_key_request(true, 1, &stored(), Some(&long[..])), ADDRESS_MISMATCH);
    }

    #[test]
    fn a_named_address_of_an_unknown_account_gives_the_account_reason_only() {
        assert_eq!(accept_key_request(true, 3, &stored(), Some(&key(1)[..])), UNKNOWN_ACCOUNT);
    }

    #[test]
    fn no_stored_keys_leave_the_account_unknown_only() {
        assert_eq!(accept_key_request(true, 0, &[], None), UNKNOWN_ACCOUNT);
    }

    #[test]
    fn keys_of_31_or_33_bytes_refuse_the_account_and_the_address() {
        let short = vec![1u8; KEY_BYTES - 1];
        let long = vec![1u8; KEY_BYTES + 1];
        assert_eq!(accept_key_request(true, 0, &short, None), UNKNOWN_ACCOUNT | ADDRESS_MISMATCH);
        assert_eq!(accept_key_request(true, 0, &long, None), UNKNOWN_ACCOUNT | ADDRESS_MISMATCH);
    }

    #[test]
    fn another_wallet_gives_its_reason_and_no_other() {
        assert_eq!(accept_key_request(false, 1, &stored(), None), DIFFERENT_WALLET);
    }
}

#[cfg(kani)]
mod proofs {
    use super::*;

    const REQUEST_BITS: u32 = DIFFERENT_WALLET | UNKNOWN_ACCOUNT | ADDRESS_MISMATCH;
    const RESPONSE_BITS: u32 = OTHER_REQUEST | BAD_SIGNATURE | NOT_PAIRED_ACCOUNT;

    /// (a) A request is accepted exactly when all three facts hold, and each false fact sets exactly its own bit.
    #[kani::proof]
    fn request_is_accepted_iff_every_fact_holds() {
        let (wallet, account, address): (bool, bool, bool) =
            (kani::any(), kani::any(), kani::any());
        let reasons = accept_request(wallet, account, address);
        assert_eq!((reasons & DIFFERENT_WALLET) != 0, !wallet);
        assert_eq!((reasons & UNKNOWN_ACCOUNT) != 0, !account);
        assert_eq!((reasons & ADDRESS_MISMATCH) != 0, !address);
        assert_eq!(reasons == ACCEPT, wallet && account && address);
    }

    /// (b) A request sets only the defined reason bits.
    #[kani::proof]
    fn request_sets_only_defined_bits() {
        let (wallet, account, address): (bool, bool, bool) =
            (kani::any(), kani::any(), kani::any());
        assert_eq!(accept_request(wallet, account, address) & !REQUEST_BITS, 0);
    }

    /// (c) A response is accepted exactly when all three facts hold, and each false fact sets exactly its own bit.
    #[kani::proof]
    fn response_is_accepted_iff_every_fact_holds() {
        let (answers, verifies, paired): (bool, bool, bool) =
            (kani::any(), kani::any(), kani::any());
        let reasons = accept_response(answers, verifies, paired);
        assert_eq!((reasons & OTHER_REQUEST) != 0, !answers);
        assert_eq!((reasons & BAD_SIGNATURE) != 0, !verifies);
        assert_eq!((reasons & NOT_PAIRED_ACCOUNT) != 0, !paired);
        assert_eq!(reasons == ACCEPT, answers && verifies && paired);
    }

    /// (d) A response sets only the defined reason bits.
    #[kani::proof]
    fn response_sets_only_defined_bits() {
        let (answers, verifies, paired): (bool, bool, bool) =
            (kani::any(), kani::any(), kani::any());
        assert_eq!(
            accept_response(answers, verifies, paired) & !RESPONSE_BITS,
            0
        );
    }

    /// The most keys a harness stores, and the widest name it passes: one byte past a key.
    const KEYS: usize = 3;
    const NAMED: usize = KEY_BYTES + 1;

    /// (e) A Solana or Algorand request is `accept_request` of its facts: the account is known exactly when key N is stored,
    /// and the address matches exactly when the request names none, the account is unknown, or the name is key N, byte for byte.
    /// A malformed key list knows no account and matches no address. The wallet fact passes through unchanged.
    #[kani::proof]
    #[kani::unwind(34)]
    fn key_request_is_the_request_rule_of_its_facts() {
        let wallet: bool = kani::any();
        let account: i64 = kani::any();
        let store: [u8; KEYS * KEY_BYTES] = kani::any();
        let len: usize = kani::any();
        kani::assume(len <= store.len());
        let keys = &store[..len];
        let name: [u8; NAMED] = kani::any();
        let name_len: usize = kani::any();
        kani::assume(name_len <= NAMED);
        let names: bool = kani::any();
        let named = if names { Some(&name[..name_len]) } else { None };

        let reasons = accept_key_request(wallet, account, keys, named);

        let well_formed = len % KEY_BYTES == 0;
        let known = well_formed && account >= 0 && (account as u64) < (len / KEY_BYTES) as u64;
        let matches = well_formed
            && (!names || !known || {
                let start = account as usize * KEY_BYTES;
                name_len == KEY_BYTES && (0..KEY_BYTES).all(|i| name[i] == keys[start + i])
            });
        assert_eq!(reasons, accept_request(wallet, known, matches));
        assert_eq!((reasons & DIFFERENT_WALLET) != 0, !wallet);
        assert_eq!(reasons & !REQUEST_BITS, 0);
    }
}
