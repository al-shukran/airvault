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
    let every_decoded_is_read_or_exempt = first_unlisted(decoded, consumed, exempt) == decoded.len();
    let every_read_id_is_decoded = first_unlisted(consumed, decoded, &[]) == consumed.len();
    let every_exempt_id_is_decoded = first_unlisted(exempt, decoded, &[]) == exempt.len();
    let mut reasons = 0;
    if !described {
        reasons |= NOT_DESCRIBED;
    }
    if line_count == 0 && warning_count == 0 {
        reasons |= NO_LINES;
    }
    let warnings_only = line_count == 0 && warning_count >= 1;
    if !warnings_only && !every_decoded_is_read_or_exempt {
        reasons |= UNREAD;
    }
    if !(every_read_id_is_decoded && every_exempt_id_is_decoded) {
        reasons |= UNKNOWN_ID;
    }
    reasons
}

/// A probe index into the list that [position] searches (proofs only). A proof stores any index in it; the loop invariant of [position]
/// then holds at that index, so it holds at every index. It replaces a quantifier, which Kani 0.68 cannot instrument in a loop invariant.
#[cfg(kani)]
static LIST_PROBE: core::sync::atomic::AtomicUsize = core::sync::atomic::AtomicUsize::new(0);

/// A probe index into the ids that [first_unlisted] walks (proofs only), used as [LIST_PROBE] is.
#[cfg(kani)]
static IDS_PROBE: core::sync::atomic::AtomicUsize = core::sync::atomic::AtomicUsize::new(0);

/// The loop invariant of [position] at the probe index: the probe is not below `i`, or the entry there is not `id`.
#[cfg(kani)]
fn not_id_at_probe(list: &[u32], id: u32, i: usize) -> bool {
    let probe = LIST_PROBE.load(core::sync::atomic::Ordering::Relaxed);
    probe >= i || list[probe] != id
}

/// The loop invariant of [first_unlisted] at the probe index: the probe is not below `i`, or the id there is listed.
#[cfg(kani)]
fn listed_at_probe(ids: &[u32], first: &[u32], second: &[u32], i: usize) -> bool {
    let probe = IDS_PROBE.load(core::sync::atomic::Ordering::Relaxed);
    probe >= i || listed(ids, probe, first, second)
}

/// The index of the first entry of `list` that is `id`, or the length of `list` when no entry is. Its loop has a loop invariant under Kani,
/// which also says that `i` rises on every step, so `list` may have any length and the loop ends.
fn position(list: &[u32], id: u32) -> usize {
    let mut i = 0;
    #[cfg_attr(kani, kani::loop_invariant(i <= list.len() && prev(i) < i && not_id_at_probe(list, id, i)))]
    while i < list.len() && list[i] != id {
        i += 1;
    }
    i
}

/// Whether id `i` of `ids` is one of `first` or one of `second`. `i` is below the length of `ids`.
fn listed(ids: &[u32], i: usize, first: &[u32], second: &[u32]) -> bool {
    position(first, ids[i]) < first.len() || position(second, ids[i]) < second.len()
}

/// The index of the first id of `ids` that is in neither `first` nor `second`, or the length of `ids` when every id is in one of them.
/// Its loop has a loop invariant under Kani, which also says that `i` rises on every step, so the lists may have any length and the loop
/// ends.
fn first_unlisted(ids: &[u32], first: &[u32], second: &[u32]) -> usize {
    let mut i = 0;
    #[cfg_attr(kani, kani::loop_invariant(i <= ids.len() && prev(i) < i && listed_at_probe(ids, first, second, i)))]
    while i < ids.len() && listed(ids, i, first, second) {
        i += 1;
    }
    i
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
    //! The proofs hold for lists of any length and any ids, in four layers, each over the one below it replaced by its proved
    //! postcondition (FS-660 gives the argument that composes them): lemma A for `position`, lemma B for `listed`, lemma C for
    //! `first_unlisted`, and the POST harnesses for `check`.
    use super::*;
    use core::sync::atomic::{AtomicBool, AtomicUsize, Ordering::Relaxed};

    /// Any list of ids the JNI export can pass: any length up to `i32::MAX` (a Java array is no longer), and any 32-bit ids.
    fn any_ids() -> &'static [u32] {
        let ids = kani::arbitrary::any_slice_ref_unbounded::<u32>();
        kani::assume(ids.len() <= i32::MAX as usize);
        ids
    }

    /// The address and length of up to three lists a harness names, so a stub can check that it was called with those very lists.
    static NAMED: [AtomicUsize; 6] = [const { AtomicUsize::new(0) }; 6];

    fn name(index: usize, list: &[u32]) {
        NAMED[2 * index].store(list.as_ptr() as usize, Relaxed);
        NAMED[2 * index + 1].store(list.len(), Relaxed);
    }

    /// Whether `list` is the very list named `index`: the same address and the same length.
    fn is_named(index: usize, list: &[u32]) -> bool {
        NAMED[2 * index].load(Relaxed) == list.as_ptr() as usize && NAMED[2 * index + 1].load(Relaxed) == list.len()
    }

    /// The number of calls a stub has answered, and the answers it gave, in order.
    static CALLS: AtomicUsize = AtomicUsize::new(0);
    static ANSWERS: [AtomicUsize; 3] = [const { AtomicUsize::new(usize::MAX) }; 3];

    /// Counts a call and keeps its answer. A harness that expects fewer calls than a stub answers fails on the count.
    fn keep(answer: usize) {
        let call = CALLS.fetch_add(1, Relaxed);
        if call < 3 {
            ANSWERS[call].store(answer, Relaxed);
        }
    }

    fn answer(call: usize) -> usize {
        ANSWERS[call].load(Relaxed)
    }

    /// The postcondition of [position], at the probe index: the answer is at most the length; below the length, the entry at the answer
    /// is `id`; and when the probe is below the answer, the entry at the probe is not `id`. The probe is any index, so no entry before
    /// the answer is `id`.
    fn position_post(list: &[u32], id: u32, found: usize) -> bool {
        let probe = LIST_PROBE.load(Relaxed);
        found <= list.len() && (found == list.len() || list[found] == id) && (probe >= found || list[probe] != id)
    }

    /// Lemma A: for a list of any length, any id and any probe, [position] returns, without a panic, the index of the first entry that is
    /// the id, or the length when none is.
    #[kani::proof]
    fn position_is_the_first_entry_that_is_the_id() {
        let list = any_ids();
        let id: u32 = kani::any();
        LIST_PROBE.store(kani::any(), Relaxed);
        let found = position(list, id);
        assert!(position_post(list, id, found));
    }

    /// [position] as lemma A proves it: any answer that meets its postcondition at the probe.
    fn position_as_proved(list: &[u32], id: u32) -> usize {
        let found: usize = kani::any();
        kani::assume(position_post(list, id, found));
        keep(found);
        found
    }

    /// Lemma B: for lists of any length and any index of `ids`, [listed] is true exactly when id `i` is an entry of `first` or of
    /// `second`. When it is true, an answer of [position] is an index where the id is; when it is false, the entry at the probe, which is
    /// any index, is not the id in either list.
    #[kani::proof]
    #[kani::stub(position, position_as_proved)]
    fn listed_is_true_exactly_when_the_id_is_in_either_list() {
        let (ids, first, second) = (any_ids(), any_ids(), any_ids());
        let i: usize = kani::any();
        kani::assume(i < ids.len());
        let probe: usize = kani::any();
        LIST_PROBE.store(probe, Relaxed);
        let id = ids[i];
        if listed(ids, i, first, second) {
            let (in_first, in_second) = (answer(0), answer(1));
            assert!((in_first < first.len() && first[in_first] == id) || (in_second < second.len() && second[in_second] == id));
        } else {
            assert!(probe >= first.len() || first[probe] != id);
            assert!(probe >= second.len() || second[probe] != id);
        }
    }

    /// What [listed] answers at the probe index of the ids. Its answer at every other index is any answer.
    static LISTED_AT_PROBE: AtomicBool = AtomicBool::new(false);

    /// [listed] as a pure function of its arguments, which lemma B proves: called only with the lists [first_unlisted] was given and an
    /// index of its ids, and the same answer at the probe on every call. Any other index may get any answer on each call.
    fn listed_as_proved(ids: &[u32], i: usize, first: &[u32], second: &[u32]) -> bool {
        assert!(is_named(0, ids) && is_named(1, first) && is_named(2, second));
        assert!(i < ids.len());
        if i == IDS_PROBE.load(Relaxed) {
            LISTED_AT_PROBE.load(Relaxed)
        } else {
            kani::any()
        }
    }

    /// Lemma C: for lists of any length, [first_unlisted] returns, without a panic, the index of the first id that [listed] says is in
    /// neither list, or the length of the ids when every id is listed. The probe is any index: below the answer [listed] is true there,
    /// and at the answer, when it is below the length, false.
    #[kani::proof]
    #[kani::stub(listed, listed_as_proved)]
    fn first_unlisted_is_the_first_id_in_neither_list() {
        let (ids, first, second) = (any_ids(), any_ids(), any_ids());
        name(0, ids);
        name(1, first);
        name(2, second);
        let probe: usize = kani::any();
        IDS_PROBE.store(probe, Relaxed);
        let listed_at_probe: bool = kani::any();
        LISTED_AT_PROBE.store(listed_at_probe, Relaxed);
        let found = first_unlisted(ids, first, second);
        assert!(found <= ids.len());
        assert!(probe >= found || listed_at_probe);
        assert!(probe != found || found == ids.len() || !listed_at_probe);
    }

    /// [first_unlisted] as lemma C proves it: any index up to the length of the ids. It checks that [check] calls it three times, in
    /// order, on the decoded ids with the read and exempt ids, on the read ids with the decoded ids, and on the exempt ids with the
    /// decoded ids. The lists it names are the decoded (0), read (1) and exempt (2) ids.
    fn first_unlisted_as_proved(ids: &[u32], first: &[u32], second: &[u32]) -> usize {
        match CALLS.load(Relaxed) {
            0 => assert!(is_named(0, ids) && is_named(1, first) && is_named(2, second)),
            1 => assert!(is_named(1, ids) && is_named(0, first) && second.is_empty()),
            2 => assert!(is_named(2, ids) && is_named(0, first) && second.is_empty()),
            _ => panic!("check calls first_unlisted three times"),
        }
        let found: usize = kani::any();
        kani::assume(found <= ids.len());
        keep(found);
        found
    }

    /// The answer of [check] on any input, with [first_unlisted] as lemma C proves it, and the three facts the answer rests on, by lemmas
    /// B and C: every decoded id is read or exempt, every read id is decoded, and every exempt id is decoded.
    fn check_any(lines: u32, warnings: u32, described: bool) -> (u32, bool, bool, bool) {
        let (decoded, consumed, exempt) = (any_ids(), any_ids(), any_ids());
        name(0, decoded);
        name(1, consumed);
        name(2, exempt);
        let reasons = check(decoded, consumed, exempt, lines, warnings, described);
        assert_eq!(CALLS.load(Relaxed), 3);
        (reasons, answer(0) == decoded.len(), answer(1) == consumed.len(), answer(2) == exempt.len())
    }

    /// (a) POST-1: the answer is 0 exactly when the steps are described, have a line or a warning, name no other id, and read or exempt
    /// every decoded value unless they are warnings with no line.
    #[kani::proof]
    #[kani::stub(first_unlisted, first_unlisted_as_proved)]
    fn zero_exactly_when_every_condition_holds() {
        let (lines, warnings, described): (u32, u32, bool) = (kani::any(), kani::any(), kani::any());
        let (reasons, every_decoded_is_read_or_exempt, every_read_is_decoded, every_exempt_is_decoded) =
            check_any(lines, warnings, described);
        let warnings_only = lines == 0 && warnings >= 1;
        let ok = described
            && (lines >= 1 || warnings >= 1)
            && (warnings_only || every_decoded_is_read_or_exempt)
            && every_read_is_decoded
            && every_exempt_is_decoded;
        assert_eq!(reasons == 0, ok);
    }

    /// (b1) POST-2: UNREAD is set exactly when a decoded value is neither read nor exempt, and the steps are not warnings with no line.
    #[kani::proof]
    #[kani::stub(first_unlisted, first_unlisted_as_proved)]
    fn unread_is_set_exactly_when_a_decoded_value_is_unaccounted() {
        let (lines, warnings, described): (u32, u32, bool) = (kani::any(), kani::any(), kani::any());
        let (reasons, every_decoded_is_read_or_exempt, _, _) = check_any(lines, warnings, described);
        let warnings_only = lines == 0 && warnings >= 1;
        assert_eq!(reasons & UNREAD != 0, !warnings_only && !every_decoded_is_read_or_exempt);
    }

    /// (b2) POST-2: each of the other reason bits is set for its own cause, and no bit outside the four is ever set.
    #[kani::proof]
    #[kani::stub(first_unlisted, first_unlisted_as_proved)]
    fn the_other_reason_bits_are_set_for_their_own_causes() {
        let (lines, warnings, described): (u32, u32, bool) = (kani::any(), kani::any(), kani::any());
        let (reasons, _, every_read_is_decoded, every_exempt_is_decoded) = check_any(lines, warnings, described);
        assert_eq!(reasons & NOT_DESCRIBED != 0, !described);
        assert_eq!(reasons & NO_LINES != 0, lines == 0 && warnings == 0);
        assert_eq!(reasons & UNKNOWN_ID != 0, !(every_read_is_decoded && every_exempt_is_decoded));
        assert_eq!(reasons & !(NOT_DESCRIBED | NO_LINES | UNREAD | UNKNOWN_ID), 0);
    }

    /// (c) POST-3: steps that no describer produced are never shown, whatever the ids say.
    #[kani::proof]
    #[kani::stub(first_unlisted, first_unlisted_as_proved)]
    fn steps_that_no_describer_produced_are_never_ok() {
        let (lines, warnings): (u32, u32) = (kani::any(), kani::any());
        let (reasons, _, _, _) = check_any(lines, warnings, false);
        assert!(reasons & NOT_DESCRIBED != 0);
    }

    /// (d) POST-4: no input panics, and the answer is only ever one of the defined reason bits. Lemmas A and C show that the loops of
    /// [position] and [first_unlisted] end without a panic, and lemma B that [listed] does.
    #[kani::proof]
    #[kani::stub(first_unlisted, first_unlisted_as_proved)]
    fn never_panics() {
        let (lines, warnings, described): (u32, u32, bool) = (kani::any(), kani::any(), kani::any());
        let (reasons, _, _, _) = check_any(lines, warnings, described);
        assert!(reasons <= NOT_DESCRIBED | NO_LINES | UNREAD | UNKNOWN_ID);
    }
}
