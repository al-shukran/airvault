//! The sign-time approval check (FS-656 P3). A request is signed only when its digest is the digest the owner approved. Kotlin takes the
//! SHA-256 of the approved contract (the wallet, the account and the request's encoding) when the approval is made, and again for the wallet,
//! account and request about to be signed, and passes both digests here. The island decides by comparing them byte for byte, so a digest of
//! another length is never equal.
#![forbid(unsafe_code)]

/// The result of [`verdict`] when the two digests are equal byte for byte: no reason is set.
pub const APPROVED: u32 = 0;

/// Bit 0 of [`verdict`]: the request is not the one the owner approved, so its digest differs from the approved digest.
pub const NOT_APPROVED_REQUEST: u32 = 1 << 0;

/// Approves a request when `requested`, the digest of the request being signed, is the digest `approved` that the owner approved: the same
/// length and the same byte at every position. Otherwise the reason. Every byte is read, with no early exit, so the time depends on the
/// lengths only.
pub fn verdict(approved: &[u8], requested: &[u8]) -> u32 {
    // Zero exactly when the lengths are equal, since two different lengths always differ in some bit.
    let mut difference = approved.len() ^ requested.len();
    // The zip stops at the shorter digest, which is why the lengths are compared above.
    for (a, r) in approved.iter().zip(requested) {
        difference |= usize::from(a ^ r);
    }
    if difference == 0 {
        APPROVED
    } else {
        NOT_APPROVED_REQUEST
    }
}

#[cfg(kani)]
mod proofs {
    use super::*;

    /// The longest digest in the proofs. A SHA-256 digest is 32 bytes, the only length Kotlin passes. Each digest is a symbolic array of
    /// this many bytes and a symbolic length up to it, so the proofs cover every digest of up to this length.
    const LONGEST: usize = 32;

    /// A digest of up to `LONGEST` symbolic bytes: the array, and the length of the digest, which is `bytes[..len]`.
    fn digest() -> ([u8; LONGEST], usize) {
        let bytes: [u8; LONGEST] = kani::any();
        let len: usize = kani::any();
        kani::assume(len <= LONGEST);
        (bytes, len)
    }

    /// (a) The verdict is APPROVED exactly when the digests are equal byte for byte: the same length and the same bytes. So an approved
    /// request has a digest equal to the approved one, and an equal digest is always approved.
    #[kani::proof]
    #[kani::unwind(33)]
    fn approved_exactly_when_the_digests_are_equal() {
        let (a, an) = digest();
        let (r, rn) = digest();
        let equal = a[..an] == r[..rn];
        assert_eq!(verdict(&a[..an], &r[..rn]) == APPROVED, equal);
    }

    /// (b) A single byte that differs, in either digest, is refused, whatever the other bytes are.
    #[kani::proof]
    #[kani::unwind(33)]
    fn a_single_differing_byte_is_refused() {
        let (a, n) = digest();
        let i: usize = kani::any();
        kani::assume(i < n);
        let x: u8 = kani::any();
        kani::assume(x != a[i]);
        let mut changed = a;
        changed[i] = x;
        assert_eq!(verdict(&a[..n], &changed[..n]), NOT_APPROVED_REQUEST);
        assert_eq!(verdict(&changed[..n], &a[..n]), NOT_APPROVED_REQUEST);
    }

    /// (c) Digests of different lengths are refused, whatever their bytes. This is the length part of the one condition the check has.
    #[kani::proof]
    #[kani::unwind(33)]
    fn digests_of_different_lengths_are_refused() {
        let (a, an) = digest();
        let (r, rn) = digest();
        kani::assume(an != rn);
        assert_eq!(verdict(&a[..an], &r[..rn]), NOT_APPROVED_REQUEST);
    }

    /// (d) No input panics or overflows (Kani checks both by default), and the verdict is one of the two defined results.
    #[kani::proof]
    #[kani::unwind(33)]
    fn never_panics_and_returns_a_defined_verdict() {
        let (a, an) = digest();
        let (r, rn) = digest();
        let result = verdict(&a[..an], &r[..rn]);
        assert!(result == APPROVED || result == NOT_APPROVED_REQUEST);
    }
}
