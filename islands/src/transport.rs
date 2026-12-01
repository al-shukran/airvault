//! The acceptance rules of the pairing messages (FS-661): whether a sign request is accepted on Lensly, and whether a signature
//! answering a request is accepted on Lumio. Kotlin computes each fact with the crypto and the storage it has, and passes the facts
//! here. The account and address facts of a sign request are the exception: `accept_key_request` (Solana, Algorand),
//! `accept_address_request` (EVM) and `accept_path_request` (Bitcoin) decide them, and `accept_path_request` also decides the wallet
//! fact. A message is accepted only when every fact holds. Each fact that does not hold sets its own bit of the result, and no other
//! bit. The result is [ACCEPT] (0) or the set of reasons.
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

/// The length of an Ethereum address, in bytes.
pub const ADDRESS_BYTES: usize = 20;

/// Accepts an Ethereum sign request on Lensly, deciding its account and address facts. `account` is the number N that the request's
/// path names in one of the wallet's two key forms, m/44'/60'/N'/0/0 or m/44'/60'/0'/0/N, or -1 when it names neither; a Single Key
/// passes 0. `account_count` is the number of accounts the wallet holds; a Single Key passes 1. `address` is the address Lensly derives
/// for key N, or None when it derives none. `named` is the address the request names, or None when it names none. The account is known
/// when 0 <= N < `account_count`. The address matches when the request names none, when the account is unknown, or when `named` is
/// ADDRESS_BYTES long and equals `address` byte for byte; a known account with no derived address matches no named address. The wallet
/// fact is passed as it is, so its reason is always reported.
pub fn accept_address_request(
    wallet_matches: bool,
    account: i64,
    account_count: i64,
    address: Option<&[u8]>,
    named: Option<&[u8]>,
) -> u32 {
    let account_known = 0 <= account && account < account_count;
    let address_matches = match named {
        None => true,
        Some(named) => !account_known || (named.len() == ADDRESS_BYTES && address == Some(named)),
    };
    accept_request(wallet_matches, account_known, address_matches)
}

/// The child numbers of a stored Bitcoin account path, m/purpose'/coin'/account', in `accept_path_request`.
pub const ACCOUNT_WORDS: usize = 3;

/// The child numbers of a claim's path that `accept_path_request` reads: an address path is m/purpose'/coin'/account'/branch/index.
pub const CLAIM_STEPS: usize = 5;

/// The words of one claim in `accept_path_request`: the master fingerprint, the path's length, and its first CLAIM_STEPS child numbers,
/// 0 past the path's end.
pub const CLAIM_WORDS: usize = 2 + CLAIM_STEPS;

/// The bit of a hardened child number.
const HARDENED: u32 = 1 << 31;

/// Accepts a Bitcoin sign request (a PSBT) on Lensly, deciding all three facts from the key paths its inputs name. `fingerprint` is
/// the wallet's master fingerprint. `accounts` holds the path of each stored Bitcoin account, ACCOUNT_WORDS child numbers each, in
/// order. `claims` holds every (master fingerprint, key path) that an input's ECDSA or taproot derivation names, CLAIM_WORDS words each.
/// A claim is the wallet's when its fingerprint is `fingerprint`; it names an account when it is the wallet's and its path has at least
/// ACCOUNT_WORDS steps that start with the account's path. The wallet matches when some claim is the wallet's. The account is known
/// when exactly one stored account is named by some claim. The address matches when the account is unknown, or when every claim of
/// the wallet is an address path of that account: its path, then branch 0 or 1, then an unhardened index, and nothing more. An
/// `accounts` or `claims` whose length is not a multiple of its words is malformed, and every reason is set.
pub fn accept_path_request(fingerprint: u32, accounts: &[u32], claims: &[u32]) -> u32 {
    if accounts.len() % ACCOUNT_WORDS != 0 || claims.len() % CLAIM_WORDS != 0 {
        return accept_request(false, false, false);
    }
    let wallet_matches = claims.chunks_exact(CLAIM_WORDS).any(|claim| claim[0] == fingerprint);
    let mut named = None;
    let mut named_count = 0usize;
    for account in accounts.chunks_exact(ACCOUNT_WORDS) {
        if claims.chunks_exact(CLAIM_WORDS).any(|claim| names_account(claim, fingerprint, account)) {
            named = Some(account);
            named_count += 1;
        }
    }
    let account = if named_count == 1 { named } else { None };
    let address_matches = match account {
        None => true,
        Some(account) => claims
            .chunks_exact(CLAIM_WORDS)
            .filter(|claim| claim[0] == fingerprint)
            .all(|claim| is_address_of(claim, account)),
    };
    accept_request(wallet_matches, account.is_some(), address_matches)
}

/// True when `claim` is the wallet's and its path starts with `account`'s path.
fn names_account(claim: &[u32], fingerprint: u32, account: &[u32]) -> bool {
    claim[0] == fingerprint && claim[1] as usize >= ACCOUNT_WORDS && starts_with(claim, account)
}

/// True when `claim`'s path is an address path of `account`: the account's path, branch 0 or 1, and an unhardened index.
fn is_address_of(claim: &[u32], account: &[u32]) -> bool {
    claim[1] as usize == CLAIM_STEPS && starts_with(claim, account) && claim[5] <= 1 && claim[6] & HARDENED == 0
}

/// True when the first ACCOUNT_WORDS child numbers of `claim`'s path are `account`'s path.
fn starts_with(claim: &[u32], account: &[u32]) -> bool {
    claim[2] == account[0] && claim[3] == account[1] && claim[4] == account[2]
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

    /// The address of account `n` in these tests: ADDRESS_BYTES copies of the byte `n`.
    fn address(n: u8) -> [u8; ADDRESS_BYTES] {
        [n; ADDRESS_BYTES]
    }

    /// The bit of a hardened child number, as the Bitcoin paths of these tests write it.
    const H: u32 = 1 << 31;

    /// The paths of stored Bitcoin accounts 84 and 86, m/84'/0'/0' and m/86'/0'/0', in `accept_path_request`'s words.
    const ACCOUNT_84: [u32; ACCOUNT_WORDS] = [84 | H, H, H];
    const ACCOUNT_86: [u32; ACCOUNT_WORDS] = [86 | H, H, H];

    /// The words of a claim by `fingerprint` on `path`: the fingerprint, the path's length, and its child numbers, 0 past its end.
    fn claim(fingerprint: u32, path: &[u32]) -> [u32; CLAIM_WORDS] {
        let mut words = [0; CLAIM_WORDS];
        words[0] = fingerprint;
        words[1] = path.len() as u32;
        words[2..2 + path.len()].copy_from_slice(path);
        words
    }

    #[test]
    fn an_evm_account_named_with_its_own_address_is_accepted() {
        assert_eq!(accept_address_request(true, 1, 3, Some(&address(1)[..]), Some(&address(1)[..])), ACCEPT);
    }

    #[test]
    fn an_evm_account_past_the_count_is_unknown() {
        assert_eq!(accept_address_request(true, 3, 3, None, None), UNKNOWN_ACCOUNT);
    }

    #[test]
    fn a_negative_evm_account_is_unknown() {
        assert_eq!(accept_address_request(true, -1, 3, None, None), UNKNOWN_ACCOUNT);
    }

    #[test]
    fn the_largest_evm_account_is_unknown_without_overflow() {
        let named = address(1);
        assert_eq!(
            accept_address_request(true, i64::MAX, i64::MAX, Some(&named[..]), Some(&named[..])),
            UNKNOWN_ACCOUNT
        );
    }

    #[test]
    fn an_evm_account_with_no_derived_address_mismatches_a_name() {
        assert_eq!(accept_address_request(true, 0, 1, None, Some(&address(1)[..])), ADDRESS_MISMATCH);
    }

    #[test]
    fn an_evm_derived_address_that_differs_in_its_last_byte_is_a_mismatch() {
        let mut derived = address(1);
        derived[ADDRESS_BYTES - 1] ^= 1;
        assert_eq!(accept_address_request(true, 0, 1, Some(&derived[..]), Some(&address(1)[..])), ADDRESS_MISMATCH);
    }

    #[test]
    fn an_evm_name_of_19_bytes_is_a_mismatch_even_when_it_equals_the_derived_address() {
        let short = [1u8; ADDRESS_BYTES - 1];
        assert_eq!(accept_address_request(true, 0, 1, Some(&short[..]), Some(&short[..])), ADDRESS_MISMATCH);
    }

    #[test]
    fn a_known_evm_account_with_another_wallet_gives_its_reason_only() {
        assert_eq!(accept_address_request(false, 0, 1, Some(&address(1)[..]), None), DIFFERENT_WALLET);
    }

    #[test]
    fn a_bitcoin_request_naming_one_account_with_its_address_paths_is_accepted() {
        let claims = [claim(7, &[84 | H, H, H, 0, 3]), claim(7, &[84 | H, H, H, 1, 0]), claim(8, &[86 | H, H, H, 9, 9])].concat();
        assert_eq!(accept_path_request(7, &[ACCOUNT_84, ACCOUNT_86].concat(), &claims), ACCEPT);
    }

    #[test]
    fn claims_naming_two_stored_accounts_leave_the_account_unknown() {
        let claims = [claim(7, &[84 | H, H, H, 0, 3]), claim(7, &[86 | H, H, H, 0, 3])].concat();
        assert_eq!(accept_path_request(7, &[ACCOUNT_84, ACCOUNT_86].concat(), &claims), UNKNOWN_ACCOUNT);
    }

    #[test]
    fn a_claim_of_an_account_not_stored_leaves_the_account_unknown() {
        let claims = claim(7, &[49 | H, H, H, 0, 0]);
        assert_eq!(accept_path_request(7, &[ACCOUNT_84, ACCOUNT_86].concat(), &claims), UNKNOWN_ACCOUNT);
    }

    #[test]
    fn a_claim_of_another_wallet_only_gives_the_wallet_and_account_reasons() {
        let claims = claim(8, &[84 | H, H, H, 0, 3]);
        assert_eq!(
            accept_path_request(7, &[ACCOUNT_84, ACCOUNT_86].concat(), &claims),
            DIFFERENT_WALLET | UNKNOWN_ACCOUNT
        );
    }

    /// The claims of a Bitcoin request that names account 84 and no other: two address paths of the wallet, and another wallet's claim.
    fn account_84_claims() -> Vec<u32> {
        [claim(7, &[84 | H, H, H, 0, 3]), claim(7, &[84 | H, H, H, 1, 0]), claim(8, &[86 | H, H, H, 9, 9])].concat()
    }

    #[test]
    fn a_second_wallet_claim_on_branch_two_is_a_mismatch() {
        let claims = [account_84_claims(), claim(7, &[84 | H, H, H, 2, 0]).to_vec()].concat();
        assert_eq!(accept_path_request(7, &ACCOUNT_84, &claims), ADDRESS_MISMATCH);
    }

    #[test]
    fn a_second_wallet_claim_with_a_hardened_index_is_a_mismatch() {
        let claims = [account_84_claims(), claim(7, &[84 | H, H, H, 0, H]).to_vec()].concat();
        assert_eq!(accept_path_request(7, &ACCOUNT_84, &claims), ADDRESS_MISMATCH);
    }

    #[test]
    fn a_second_wallet_claim_of_four_steps_is_a_mismatch() {
        let claims = [account_84_claims(), claim(7, &[84 | H, H, H, 0]).to_vec()].concat();
        assert_eq!(accept_path_request(7, &ACCOUNT_84, &claims), ADDRESS_MISMATCH);
    }

    #[test]
    fn a_second_wallet_claim_of_three_steps_is_a_mismatch() {
        let claims = [account_84_claims(), claim(7, &[84 | H, H, H]).to_vec()].concat();
        assert_eq!(accept_path_request(7, &ACCOUNT_84, &claims), ADDRESS_MISMATCH);
    }

    #[test]
    fn a_second_wallet_claim_outside_the_account_is_a_mismatch() {
        let claims = [account_84_claims(), claim(7, &[49 | H, H, H, 0, 0]).to_vec()].concat();
        assert_eq!(accept_path_request(7, &ACCOUNT_84, &claims), ADDRESS_MISMATCH);
    }

    #[test]
    fn accounts_of_two_words_refuse_every_reason() {
        let claims = account_84_claims();
        assert_eq!(
            accept_path_request(7, &[84 | H, H], &claims),
            DIFFERENT_WALLET | UNKNOWN_ACCOUNT | ADDRESS_MISMATCH
        );
    }

    #[test]
    fn claims_of_six_words_refuse_every_reason() {
        let words = claim(7, &[84 | H, H, H, 0, 3]);
        assert_eq!(
            accept_path_request(7, &ACCOUNT_84, &words[..6]),
            DIFFERENT_WALLET | UNKNOWN_ACCOUNT | ADDRESS_MISMATCH
        );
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

    /// The widest address a harness passes: one byte past an Ethereum address.
    const ADDRESS: usize = ADDRESS_BYTES + 1;

    /// (f) An Ethereum request is `accept_request` of its facts: the account is known exactly when 0 <= N < the account count, and
    /// the address matches exactly when the request names none, the account is unknown, or the named address is ADDRESS_BYTES long
    /// and equals the derived one byte for byte. The wallet fact passes through unchanged.
    #[kani::proof]
    #[kani::unwind(22)]
    fn address_request_is_the_request_rule_of_its_facts() {
        let wallet: bool = kani::any();
        let account: i64 = kani::any();
        let count: i64 = kani::any();
        let derived: [u8; ADDRESS] = kani::any();
        let derived_len: usize = kani::any();
        kani::assume(derived_len <= ADDRESS);
        let derives: bool = kani::any();
        let address = if derives { Some(&derived[..derived_len]) } else { None };
        let name: [u8; ADDRESS] = kani::any();
        let name_len: usize = kani::any();
        kani::assume(name_len <= ADDRESS);
        let names: bool = kani::any();
        let named = if names { Some(&name[..name_len]) } else { None };

        let reasons = accept_address_request(wallet, account, count, address, named);

        let known = account >= 0 && account < count;
        let matches = !names
            || !known
            || (derives
                && name_len == ADDRESS_BYTES
                && derived_len == ADDRESS_BYTES
                && (0..ADDRESS_BYTES).all(|i| name[i] == derived[i]));
        assert_eq!(reasons, accept_request(wallet, known, matches));
        assert_eq!((reasons & DIFFERENT_WALLET) != 0, !wallet);
        assert_eq!(reasons & !REQUEST_BITS, 0);
    }

    /// The most stored accounts and claims a harness passes.
    const PATH_ACCOUNTS: usize = 2;
    const PATH_CLAIMS: usize = 3;

    /// (g) A Bitcoin request is `accept_request` of its facts, restated claim by claim: the wallet matches exactly when some claim has
    /// the wallet's fingerprint; the account is known exactly when one stored account, and no other, is the first three steps of a
    /// wallet claim of at least three steps; the address matches exactly when the account is unknown or every wallet claim is that
    /// account's path, branch 0 or 1 and an unhardened index, five steps in all. A malformed list sets every reason.
    #[kani::proof]
    #[kani::unwind(8)]
    fn path_request_is_the_request_rule_of_its_facts() {
        let fingerprint: u32 = kani::any();
        let stored: [u32; PATH_ACCOUNTS * ACCOUNT_WORDS] = kani::any();
        let accounts_len: usize = kani::any();
        kani::assume(accounts_len <= stored.len());
        let named: [u32; PATH_CLAIMS * CLAIM_WORDS] = kani::any();
        let claims_len: usize = kani::any();
        kani::assume(claims_len <= named.len());

        let reasons = accept_path_request(fingerprint, &stored[..accounts_len], &named[..claims_len]);

        let well_formed = accounts_len % ACCOUNT_WORDS == 0 && claims_len % CLAIM_WORDS == 0;
        let accounts = accounts_len / ACCOUNT_WORDS;
        let claims = claims_len / CLAIM_WORDS;
        let word = |c: usize, k: usize| named[c * CLAIM_WORDS + k];
        let is_wallets = |c: usize| word(c, 0) == fingerprint;
        let starts_with = |c: usize, a: usize| (0..ACCOUNT_WORDS).all(|k| word(c, 2 + k) == stored[a * ACCOUNT_WORDS + k]);
        let mut named_count = 0;
        let mut chosen = 0;
        for a in 0..accounts {
            if (0..claims).any(|c| is_wallets(c) && word(c, 1) >= 3 && starts_with(c, a)) {
                named_count += 1;
                chosen = a;
            }
        }
        let wallet = well_formed && (0..claims).any(is_wallets);
        let known = well_formed && named_count == 1;
        let matches = well_formed
            && (!known
                || (0..claims).all(|c| {
                    !is_wallets(c)
                        || (word(c, 1) == 5 && starts_with(c, chosen) && word(c, 5) <= 1 && word(c, 6) < 1 << 31)
                }));
        assert_eq!(reasons, accept_request(wallet, known, matches));
        assert_eq!(reasons & !REQUEST_BITS, 0);
    }
}
