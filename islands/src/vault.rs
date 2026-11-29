//! The vault's fail-closed wipe decision (FS-655). Each function takes the facts and counts of the saved failure state and answers
//! whether the vault is erased, or whether the attempt goes on. No function reads a clock, a boot count or any other input from
//! outside the vault, so none of them can be moved by a changed clock or a reboot.
//! Kotlin reads the facts and the counts (`Vault`, `FailureStore`) and acts on the answers (`FailureDelay`); `jni` passes them across.
#![forbid(unsafe_code)]

/// The answer that lets the attempt go on: the password is checked, or the try is refused.
pub const PROCEED: u32 = 0;

/// The answer that erases the vault.
pub const ERASE: u32 = 1;

/// The count that no copy of the failure state verifies, so the state is unverified (`FailureStore.TAMPER_FAILURES`).
pub const TAMPER_FAILURES: u32 = 64;

/// The most wrong tries that are counted. Every count the vault saves is at most this (`FailureStore`).
pub const MAX_FAILURES: u32 = 1_000_000;

/// The lowest and highest erase count the owner may choose (`FailureDelay.MIN_WIPE_AFTER` and `MAX_WIPE_AFTER`).
pub const MIN_WIPE_AFTER: u32 = 3;
pub const MAX_WIPE_AFTER: u32 = 20;

/// Before the password is checked: ERASE when the header does not verify, when the key file does not verify, or when the count is the
/// tamper count. PROCEED only when every fact verifies and the count is below the tamper count.
pub fn before_password(header_verified: bool, key_file_verified: bool, failures: u32) -> u32 {
    if header_verified && key_file_verified && failures < TAMPER_FAILURES {
        PROCEED
    } else {
        ERASE
    }
}

/// The count after one more wrong try: one more, and never above `MAX_FAILURES`.
pub fn next_failures(previous: u32) -> u32 {
    previous.saturating_add(1).min(MAX_FAILURES)
}

/// After a wrong try that brings the count to `failures`: ERASE when the count has reached the owner's erase count `wipe_after`, and
/// ERASE whenever `wipe_after` is outside 3 to 20, which no setting can produce. PROCEED otherwise.
pub fn after_wrong_try(failures: u32, wipe_after: u32) -> u32 {
    if (MIN_WIPE_AFTER..=MAX_WIPE_AFTER).contains(&wipe_after) && failures < wipe_after {
        PROCEED
    } else {
        ERASE
    }
}

#[cfg(kani)]
mod proofs {
    use super::*;

    /// (a) `before_password` is the rule of FS-655 for every input: ERASE exactly when a fact is missing or the count is the tamper count.
    #[kani::proof]
    fn before_password_equals_spec_for_all_inputs() {
        let (header, key, failures): (bool, bool, u32) = (kani::any(), kani::any(), kani::any());
        let erases = !header || !key || failures >= TAMPER_FAILURES;
        assert_eq!(before_password(header, key, failures), if erases { ERASE } else { PROCEED });
    }

    /// (b) P1 and P2: an unverified fact, or the tamper count, gives ERASE whatever the other facts are.
    #[kani::proof]
    fn unverified_state_erases_before_password() {
        let (header, key, failures): (bool, bool, u32) = (kani::any(), kani::any(), kani::any());
        if !header || !key || failures >= TAMPER_FAILURES {
            assert_eq!(before_password(header, key, failures), ERASE);
        }
    }

    /// (c) P4: with a valid erase count, the vault is erased exactly when the count has reached it. No clock or boot count is an input.
    #[kani::proof]
    fn erases_exactly_at_the_erase_count() {
        let (failures, wipe_after): (u32, u32) = (kani::any(), kani::any());
        kani::assume(MIN_WIPE_AFTER <= wipe_after && wipe_after <= MAX_WIPE_AFTER);
        assert_eq!(after_wrong_try(failures, wipe_after) == ERASE, failures >= wipe_after);
    }

    /// (c) An erase count outside 3 to 20 erases for every count, so no value outside the range leaves the vault open.
    #[kani::proof]
    fn erase_count_outside_the_range_erases() {
        let (failures, wipe_after): (u32, u32) = (kani::any(), kani::any());
        kani::assume(wipe_after < MIN_WIPE_AFTER || wipe_after > MAX_WIPE_AFTER);
        assert_eq!(after_wrong_try(failures, wipe_after), ERASE);
    }

    /// (c) P4 in sequence: from no failures, each wrong try counted by `next_failures` erases on the try whose count is the erase
    /// count, and on no earlier one.
    #[kani::proof]
    #[kani::unwind(21)]
    fn nth_wrong_try_erases_and_no_earlier_one_does() {
        let wipe_after: u32 = kani::any();
        kani::assume(MIN_WIPE_AFTER <= wipe_after && wipe_after <= MAX_WIPE_AFTER);
        let mut failures = 0;
        let mut tries = 0;
        while tries < wipe_after {
            failures = next_failures(failures);
            tries += 1;
            assert_eq!(after_wrong_try(failures, wipe_after) == ERASE, tries == wipe_after);
        }
    }

    /// (d) `next_failures` is the separately written spec for every input: one more, capped at `MAX_FAILURES`, in 64 bits.
    #[kani::proof]
    fn next_failures_equals_spec_for_all_inputs() {
        let previous: u32 = kani::any();
        let spec = (u64::from(previous) + 1).min(u64::from(MAX_FAILURES));
        assert_eq!(u64::from(next_failures(previous)), spec);
    }

    /// (d) P4: for every count the vault can save, the count only grows and never exceeds the cap.
    #[kani::proof]
    fn count_only_grows_and_stays_within_the_cap() {
        let previous: u32 = kani::any();
        kani::assume(previous <= MAX_FAILURES);
        let next = next_failures(previous);
        assert!(next >= previous);
        assert!(next <= MAX_FAILURES);
        if previous < MAX_FAILURES {
            assert!(next > previous);
        }
    }

    /// (e) No input panics or overflows (Kani checks both by default), and every answer is PROCEED or ERASE.
    #[kani::proof]
    fn never_panics_or_overflows() {
        let (header, key, failures, wipe_after, previous): (bool, bool, u32, u32, u32) =
            (kani::any(), kani::any(), kani::any(), kani::any(), kani::any());
        assert!(before_password(header, key, failures) <= ERASE);
        assert!(after_wrong_try(failures, wipe_after) <= ERASE);
        let _ = next_failures(previous);
    }
}
