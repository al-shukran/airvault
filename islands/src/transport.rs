//! The acceptance rules of the pairing messages (FS-661): whether a sign request is accepted on Lensly, and whether a signature
//! answering a request is accepted on Lumio. Kotlin computes each fact with the crypto and the storage it has, and passes the facts
//! here. A message is accepted only when every fact holds. Each fact that does not hold sets its own bit of the result, and no other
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
}
