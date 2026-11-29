//! The registry's step coverage decision (FS-660). A whitelisted contract call is described by Kotlin steps that read its decoded values
//! through a ledger: each decoded value is either read by the steps or exempt with a stated reason. `check` answers, for one call,
//! whether its steps may be shown. It sees only the ledger's ids and the number of step lines and warnings, never the text of a step.
//! Kotlin passes the ids through `jni` and shows the call as unreadable whenever the answer is not 0.
#![forbid(unsafe_code)]

/// The describer found no steps for the call: no describer matched, or a describer threw.
pub const NOT_DESCRIBED: u32 = 1;

/// The steps have neither a line nor a warning, so the call would show nothing.
pub const NO_LINES: u32 = 2;

/// A decoded value is neither read by the steps nor exempt. Steps that are warnings with no line show no value, so they are not checked.
pub const UNREAD: u32 = 4;

/// A read or exempt id is not one of the decoded values.
pub const UNKNOWN_ID: u32 = 8;

/// 0 when the steps of the call may be shown. Otherwise the bits of the reasons they may not: [NOT_DESCRIBED], [NO_LINES], [UNREAD] and
/// [UNKNOWN_ID]. `decoded` holds the id of every decoded value, `consumed` the ids the steps read, and `exempt` the ids the steps leave
/// unshown with a reason. `line_count` is the number of step lines, `warning_count` the number of their warnings, and `described` says
/// whether a describer produced the steps. Steps that are warnings with no line show no value, so [UNREAD] is not set for them.
pub fn check(decoded: &[u32], consumed: &[u32], exempt: &[u32], line_count: u32, warning_count: u32, described: bool) -> u32 {
    let mut reasons = 0;
    if !described {
        reasons |= NOT_DESCRIBED;
    }
    if line_count == 0 && warning_count == 0 {
        reasons |= NO_LINES;
    }
    let warnings_only = line_count == 0 && warning_count >= 1;
    if !warnings_only && !all_in_either(decoded, consumed, exempt) {
        reasons |= UNREAD;
    }
    if !(all_in(consumed, decoded) && all_in(exempt, decoded)) {
        reasons |= UNKNOWN_ID;
    }
    reasons
}

/// Whether `id` is one of `list`.
fn contains(list: &[u32], id: u32) -> bool {
    let mut i = 0;
    while i < list.len() {
        if list[i] == id {
            return true;
        }
        i += 1;
    }
    false
}

/// Whether every id of `ids` is one of `list`.
fn all_in(ids: &[u32], list: &[u32]) -> bool {
    let mut i = 0;
    while i < ids.len() {
        if !contains(list, ids[i]) {
            return false;
        }
        i += 1;
    }
    true
}

/// Whether every id of `ids` is one of `first` or one of `second`.
fn all_in_either(ids: &[u32], first: &[u32], second: &[u32]) -> bool {
    let mut i = 0;
    while i < ids.len() {
        if !contains(first, ids[i]) && !contains(second, ids[i]) {
            return false;
        }
        i += 1;
    }
    true
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn steps_that_read_every_value_may_be_shown() {
        assert_eq!(check(&[0, 1, 2], &[2, 0, 1], &[], 1, 0, true), 0);
    }

    #[test]
    fn a_value_exempt_with_a_reason_counts_as_accounted_for() {
        assert_eq!(check(&[0, 1], &[0], &[1], 2, 0, true), 0);
    }

    #[test]
    fn an_unread_value_is_refused() {
        assert_eq!(check(&[0, 1], &[0], &[], 1, 0, true), UNREAD);
    }

    #[test]
    fn a_read_id_that_was_not_decoded_is_refused() {
        assert_eq!(check(&[0], &[0, 7], &[], 1, 0, true), UNKNOWN_ID);
    }

    #[test]
    fn an_exempt_id_that_was_not_decoded_is_refused() {
        assert_eq!(check(&[0], &[0], &[3], 1, 0, true), UNKNOWN_ID);
    }

    #[test]
    fn steps_without_lines_or_warnings_are_refused() {
        assert_eq!(check(&[], &[], &[], 0, 0, true), NO_LINES);
    }

    #[test]
    fn steps_with_a_warning_and_no_line_may_be_shown() {
        assert_eq!(check(&[0], &[0], &[], 0, 1, true), 0);
    }

    #[test]
    fn warnings_without_lines_are_kept_even_when_a_value_is_unread() {
        assert_eq!(check(&[0, 1], &[0], &[], 0, 1, true), 0);
    }

    #[test]
    fn an_unread_value_next_to_a_line_is_refused_even_with_a_warning() {
        assert_eq!(check(&[0, 1], &[0], &[], 1, 1, true), UNREAD);
    }

    #[test]
    fn a_call_no_describer_matched_is_refused_even_with_no_values() {
        assert_eq!(check(&[], &[], &[], 0, 0, false), NOT_DESCRIBED | NO_LINES);
    }

    #[test]
    fn a_call_that_was_not_described_is_refused_even_when_every_value_is_read() {
        assert_eq!(check(&[0], &[0], &[], 1, 0, false), NOT_DESCRIBED);
    }
}

#[cfg(kani)]
mod proofs {
    use super::*;

    /// The longest list an input takes in these proofs. Every loop unwinds 6 times, which covers it with one to spare.
    const BOUND: usize = 4;

    /// An id: one of 16 values. The check reads ids only through equality, and at most 12 ids are in play (three lists of at most four),
    /// which 12 distinct values already tell apart. So 16 values realize every pattern of equal ids the check can meet, and a proof over
    /// them holds for every 32-bit id (the argument is in FS-660, not a machine proof).
    fn any_id() -> u32 {
        u32::from(kani::any::<u8>() & 0x0f)
    }

    /// A list of at most `BOUND` symbolic ids, with the first `len` of them in use.
    fn any_ids() -> ([u32; BOUND], usize) {
        let mut ids = [0u32; BOUND];
        let mut i = 0;
        while i < BOUND {
            ids[i] = any_id();
            i += 1;
        }
        let len: usize = kani::any();
        kani::assume(len <= BOUND);
        (ids, len)
    }

    /// Whether `id` is one of `list`, by a loop of its own. The proofs state the rule with it, apart from the loops of the check.
    fn among(id: u32, list: &[u32]) -> bool {
        let mut found = false;
        let mut i = 0;
        while i < list.len() {
            found |= list[i] == id;
            i += 1;
        }
        found
    }

    /// The rule, transcribed: every decoded id is read or exempt.
    fn every_decoded_is_read_or_exempt(decoded: &[u32], consumed: &[u32], exempt: &[u32]) -> bool {
        let mut ok = true;
        let mut i = 0;
        while i < decoded.len() {
            ok &= among(decoded[i], consumed) || among(decoded[i], exempt);
            i += 1;
        }
        ok
    }

    /// The rule, transcribed: every read or exempt id is decoded.
    fn every_read_or_exempt_is_decoded(decoded: &[u32], consumed: &[u32], exempt: &[u32]) -> bool {
        let mut ok = true;
        let mut i = 0;
        while i < consumed.len() {
            ok &= among(consumed[i], decoded);
            i += 1;
        }
        let mut j = 0;
        while j < exempt.len() {
            ok &= among(exempt[j], decoded);
            j += 1;
        }
        ok
    }

    /// (a) POST-1: the answer is 0 exactly when the steps are described, have a line or a warning, name no other id, and read or exempt
    /// every decoded value unless they are warnings with no line.
    #[kani::proof]
    #[kani::unwind(6)]
    fn zero_exactly_when_every_condition_holds() {
        let (decoded, n) = any_ids();
        let (consumed, c) = any_ids();
        let (exempt, e) = any_ids();
        let (lines, warnings, described): (u32, u32, bool) = (kani::any(), kani::any(), kani::any());
        let (decoded, consumed, exempt) = (&decoded[..n], &consumed[..c], &exempt[..e]);
        let warnings_only = lines == 0 && warnings >= 1;
        let ok = described
            && (lines >= 1 || warnings >= 1)
            && (warnings_only || every_decoded_is_read_or_exempt(decoded, consumed, exempt))
            && every_read_or_exempt_is_decoded(decoded, consumed, exempt);
        assert_eq!(check(decoded, consumed, exempt, lines, warnings, described) == 0, ok);
    }

    /// (b1) POST-2: UNREAD is set exactly when a decoded value is neither read nor exempt, and the steps are not warnings with no line.
    #[kani::proof]
    #[kani::unwind(6)]
    fn unread_is_set_exactly_when_a_decoded_value_is_unaccounted() {
        let (decoded, n) = any_ids();
        let (consumed, c) = any_ids();
        let (exempt, e) = any_ids();
        let (lines, warnings, described): (u32, u32, bool) = (kani::any(), kani::any(), kani::any());
        let (decoded, consumed, exempt) = (&decoded[..n], &consumed[..c], &exempt[..e]);
        let reasons = check(decoded, consumed, exempt, lines, warnings, described);
        let warnings_only = lines == 0 && warnings >= 1;
        assert_eq!(reasons & UNREAD != 0, !warnings_only && !every_decoded_is_read_or_exempt(decoded, consumed, exempt));
    }

    /// (b2) POST-2: each of the other reason bits is set for its own cause, and no bit outside the four is ever set.
    #[kani::proof]
    #[kani::unwind(6)]
    fn the_other_reason_bits_are_set_for_their_own_causes() {
        let (decoded, n) = any_ids();
        let (consumed, c) = any_ids();
        let (exempt, e) = any_ids();
        let (lines, warnings, described): (u32, u32, bool) = (kani::any(), kani::any(), kani::any());
        let (decoded, consumed, exempt) = (&decoded[..n], &consumed[..c], &exempt[..e]);
        let reasons = check(decoded, consumed, exempt, lines, warnings, described);
        assert_eq!(reasons & NOT_DESCRIBED != 0, !described);
        assert_eq!(reasons & NO_LINES != 0, lines == 0 && warnings == 0);
        assert_eq!(reasons & UNKNOWN_ID != 0, !every_read_or_exempt_is_decoded(decoded, consumed, exempt));
        assert_eq!(reasons & !(NOT_DESCRIBED | NO_LINES | UNREAD | UNKNOWN_ID), 0);
    }

    /// (c) POST-3: steps that no describer produced are never shown, whatever the ids say.
    #[kani::proof]
    #[kani::unwind(6)]
    fn steps_that_no_describer_produced_are_never_ok() {
        let (decoded, n) = any_ids();
        let (consumed, c) = any_ids();
        let (exempt, e) = any_ids();
        let (lines, warnings): (u32, u32) = (kani::any(), kani::any());
        let reasons = check(&decoded[..n], &consumed[..c], &exempt[..e], lines, warnings, false);
        assert!(reasons & NOT_DESCRIBED != 0);
    }

    /// (d) POST-4: no input panics, and the answer is only ever one of the defined reason bits.
    #[kani::proof]
    #[kani::unwind(6)]
    fn never_panics() {
        let (decoded, n) = any_ids();
        let (consumed, c) = any_ids();
        let (exempt, e) = any_ids();
        let (lines, warnings, described): (u32, u32, bool) = (kani::any(), kani::any(), kani::any());
        let reasons = check(&decoded[..n], &consumed[..c], &exempt[..e], lines, warnings, described);
        assert!(reasons <= NOT_DESCRIBED | NO_LINES | UNREAD | UNKNOWN_ID);
    }
}
