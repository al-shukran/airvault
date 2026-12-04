//! The field coverage of a review (spec 3.2, FS-656). A review accounts for each field the parser read when a row shows the field, or the
//! review excludes it with a stated reason. Kotlin numbers the fields of one review, so this island works on numbers: `decoded` holds
//! the number of every field the parser read, `shown` the number of every field a row shows, and `excluded` the number of every field
//! the review excludes. Kotlin blocks the review when the count is not zero.
#![forbid(unsafe_code)]

/// The number of distinct ids in `decoded` that are in neither `shown` nor `excluded`. Zero means every decoded field is accounted for.
/// An id counts once however often it repeats in `decoded`, and the lists need no order: each id is found by a plain search. The count
/// saturates at the largest `u32`, which no review reaches, so it stays positive for any field left unaccounted for. Its loop has a loop
/// invariant under Kani, which also says that `i` rises on every step, so the lists may have any length and the loop ends.
pub fn uncovered(decoded: &[u32], shown: &[u32], excluded: &[u32]) -> u32 {
    let mut count: u32 = 0;
    let mut i = 0;
    #[cfg_attr(kani, kani::loop_invariant(i <= decoded.len() && prev(i) < i && count_is_right(i, count)))]
    while i < decoded.len() {
        if counted(decoded, i, shown, excluded) {
            count = count.saturating_add(1);
        }
        i += 1;
    }
    count
}

/// Whether id `i` of `decoded` counts as uncovered: no entry of `decoded` before it is the same id, and neither `shown` nor `excluded`
/// holds it. `i` is below the length of `decoded`.
fn counted(decoded: &[u32], i: usize, shown: &[u32], excluded: &[u32]) -> bool {
    let id = decoded[i];
    position(decoded, id) >= i && position(shown, id) == shown.len() && position(excluded, id) == excluded.len()
}

/// The index of the first entry of `list` that is `id`, or the length of `list` when no entry is. Its loop has a loop invariant under Kani,
/// as the one of [uncovered] has.
fn position(list: &[u32], id: u32) -> usize {
    let mut i = 0;
    #[cfg_attr(kani, kani::loop_invariant(i <= list.len() && prev(i) < i && not_id_at_probe(list, id, i)))]
    while i < list.len() && list[i] != id {
        i += 1;
    }
    i
}

/// A probe index into the list that [position] searches (proofs only). A proof stores any index in it; the loop invariant of [position]
/// then holds at that index, so it holds at every index. It replaces a quantifier, which Kani 0.68 cannot instrument in a loop invariant.
#[cfg(kani)]
static LIST_PROBE: core::sync::atomic::AtomicUsize = core::sync::atomic::AtomicUsize::new(0);

/// A probe index into the decoded ids that [uncovered] walks (proofs only), used as [LIST_PROBE] is.
#[cfg(kani)]
static DECODED_PROBE: core::sync::atomic::AtomicUsize = core::sync::atomic::AtomicUsize::new(0);

/// The specification of the count (proofs only): entry `i` is the number of counted ids before index `i` of `decoded`, so it has one entry
/// more than `decoded`. The empty list stands for zero at every index. A thread-local may hold a list without `unsafe`, which a plain
/// static may not, and Kani has one thread. The attribute, not `thread_local!`: Kani does not finish on the macro's accessor here.
#[cfg(kani)]
#[thread_local]
static COUNTED_BEFORE: core::cell::Cell<&'static [u32]> = core::cell::Cell::new(&[]);

/// The number of counted ids before index `i`, by the specification.
#[cfg(kani)]
fn counted_before(i: usize) -> u32 {
    let before = COUNTED_BEFORE.get();
    if before.is_empty() {
        0
    } else {
        before[i]
    }
}

/// The loop invariant of [position] at the probe index: the probe is not below `i`, or the entry there is not `id`.
#[cfg(kani)]
fn not_id_at_probe(list: &[u32], id: u32, i: usize) -> bool {
    let probe = LIST_PROBE.load(core::sync::atomic::Ordering::Relaxed);
    probe >= i || list[probe] != id
}

/// The loop invariant of [uncovered]: the count is the number of counted ids before `i`, it is at most `i`, and it has not dropped below
/// what it was right after the probe index.
#[cfg(kani)]
fn count_is_right(i: usize, count: u32) -> bool {
    let probe = DECODED_PROBE.load(core::sync::atomic::Ordering::Relaxed);
    count == counted_before(i) && count as usize <= i && (probe >= i || counted_before(probe + 1) <= count)
}

#[cfg(kani)]
mod proofs {
    //! The proofs hold for lists of any length and any ids, in three layers, each over the one below it replaced by its proved
    //! postcondition: lemma A for [position], lemma B for [counted], and the harnesses for [uncovered].
    use super::*;
    use core::sync::atomic::{AtomicUsize, Ordering::Relaxed};

    /// Any list of ids the JNI export can pass: any length up to `i32::MAX` (a Java array is no longer), and any 32-bit ids.
    fn any_ids() -> &'static [u32] {
        let ids = kani::arbitrary::any_slice_ref_unbounded::<u32>();
        kani::assume(ids.len() <= i32::MAX as usize);
        ids
    }

    /// Whether the entry of `list` at `index` is `id`. False past the end.
    fn holds_at(list: &[u32], index: usize, id: u32) -> bool {
        index < list.len() && list[index] == id
    }

    /// The postcondition of [position] at `probe`: the answer is at most the length; below the length, the entry at the answer is `id`;
    /// and when the probe is below the answer, the entry at the probe is not `id`. The probe is any index, so no entry before the answer
    /// is `id`.
    fn position_post(list: &[u32], id: u32, found: usize, probe: usize) -> bool {
        found <= list.len() && (found == list.len() || list[found] == id) && (probe >= found || list[probe] != id)
    }

    /// Lemma A: for a list of any length, any id and any probe, [position] returns, without a panic, the index of the first entry that is
    /// the id, or the length when none is.
    #[kani::proof]
    fn the_search_ends_at_the_first_entry_that_is_the_id() {
        let list = any_ids();
        let id: u32 = kani::any();
        let probe: usize = kani::any();
        LIST_PROBE.store(probe, Relaxed);
        let found = position(list, id);
        assert!(position_post(list, id, found, probe));
    }

    /// The number of calls [position_as_proved] has answered, and its answers, in order.
    static CALLS: AtomicUsize = AtomicUsize::new(0);
    static ANSWERS: [AtomicUsize; 3] = [const { AtomicUsize::new(usize::MAX) }; 3];

    /// [position] as lemma A proves it: any answer that meets its postcondition at the probe. It keeps each answer.
    fn position_as_proved(list: &[u32], id: u32) -> usize {
        let found: usize = kani::any();
        kani::assume(position_post(list, id, found, LIST_PROBE.load(Relaxed)));
        ANSWERS[CALLS.fetch_add(1, Relaxed)].store(found, Relaxed);
        found
    }

    /// Lemma B: for lists of any length and any index of `decoded`, [counted] is true exactly when no earlier entry of `decoded` is the id
    /// there and neither `shown` nor `excluded` holds it. When it is true, the entry at the probe, which is any index, is not the id in
    /// any of the three; when it is false, an answer of [position] is an index where the id is.
    #[kani::proof]
    #[kani::stub(position, position_as_proved)]
    fn an_id_counts_exactly_when_it_is_first_and_in_neither_list() {
        let (decoded, shown, excluded) = (any_ids(), any_ids(), any_ids());
        let i: usize = kani::any();
        kani::assume(i < decoded.len());
        let probe: usize = kani::any();
        LIST_PROBE.store(probe, Relaxed);
        let id = decoded[i];
        if counted(decoded, i, shown, excluded) {
            assert!(probe >= i || decoded[probe] != id);
            assert!(!holds_at(shown, probe, id));
            assert!(!holds_at(excluded, probe, id));
        } else {
            let (earlier, in_shown, in_excluded) =
                (ANSWERS[0].load(Relaxed), ANSWERS[1].load(Relaxed), ANSWERS[2].load(Relaxed));
            assert!(
                (earlier < i && decoded[earlier] == id) || holds_at(shown, in_shown, id) || holds_at(excluded, in_excluded, id)
            );
        }
    }

    /// The address and length of the decoded (0), shown (1) and excluded (2) ids, so a stand-in can check that it is called with them.
    static NAMED: [AtomicUsize; 6] = [const { AtomicUsize::new(0) }; 6];

    fn name(index: usize, list: &[u32]) {
        NAMED[2 * index].store(list.as_ptr() as usize, Relaxed);
        NAMED[2 * index + 1].store(list.len(), Relaxed);
    }

    /// Whether `list` is the very list named `index`: the same address and the same length.
    fn is_named(index: usize, list: &[u32]) -> bool {
        NAMED[2 * index].load(Relaxed) == list.as_ptr() as usize && NAMED[2 * index + 1].load(Relaxed) == list.len()
    }

    /// Any three lists, named, with any probe into the decoded ids.
    fn any_review() -> (&'static [u32], &'static [u32], &'static [u32]) {
        let (decoded, shown, excluded) = (any_ids(), any_ids(), any_ids());
        name(0, decoded);
        name(1, shown);
        name(2, excluded);
        DECODED_PROBE.store(kani::any(), Relaxed);
        (decoded, shown, excluded)
    }

    /// Makes [COUNTED_BEFORE] any list that starts at 0 and has one entry more than `decoded`. [counted_by_the_specification] makes each
    /// entry the one before it, plus one when the id between them counts.
    fn any_specification(decoded: &[u32]) {
        let before = kani::arbitrary::any_slice_ref_unbounded::<u32>();
        kani::assume(before.len() == decoded.len() + 1 && before[0] == 0);
        COUNTED_BEFORE.set(before);
    }

    /// [counted] as any function of the index, the one whose counts [COUNTED_BEFORE] holds: the entry after `i` is the entry at `i`, plus
    /// one exactly when the answer is true. It checks that [uncovered] calls it with its own three lists and an index of the decoded ids.
    fn counted_by_the_specification(decoded: &[u32], i: usize, shown: &[u32], excluded: &[u32]) -> bool {
        assert!(is_named(0, decoded) && is_named(1, shown) && is_named(2, excluded));
        assert!(i < decoded.len());
        let counts: bool = kani::any();
        kani::assume(counted_before(i + 1) as u64 == counted_before(i) as u64 + counts as u64);
        counts
    }

    /// (a) For lists of any length, the count is the number of ids that [counted] counts, and at most the number of decoded ids. No input
    /// panics or overflows (Kani checks both by default).
    #[kani::proof]
    #[kani::stub(counted, counted_by_the_specification)]
    fn the_count_is_the_number_of_ids_that_count() {
        let (decoded, shown, excluded) = any_review();
        any_specification(decoded);
        let count = uncovered(decoded, shown, excluded);
        assert_eq!(count, counted_before(decoded.len()));
        assert!(count as usize <= decoded.len());
    }

    /// (b) For lists of any length, a decoded id that is in neither other list, at any index, makes the count positive. By lemma A the id has
    /// a first entry, at or before that index. That entry counts: otherwise lemma B gives an index where an earlier decoded entry, a shown
    /// id or an excluded id is that id, and there is none.
    #[kani::proof]
    #[kani::stub(counted, counted_by_the_specification)]
    fn a_decoded_id_in_neither_list_makes_the_count_positive() {
        let (decoded, shown, excluded) = any_review();
        any_specification(decoded);
        let (index, first, at): (usize, usize, usize) = (kani::any(), kani::any(), kani::any());
        kani::assume(index < decoded.len());
        let id = decoded[index];
        kani::assume(position_post(decoded, id, first, index) && position_post(decoded, id, first, at));
        kani::assume(!holds_at(shown, at, id) && !holds_at(excluded, at, id));
        let counts = counted_by_the_specification(decoded, first, shown, excluded);
        kani::assume(counts || (at < first && decoded[at] == id) || holds_at(shown, at, id) || holds_at(excluded, at, id));
        DECODED_PROBE.store(first, Relaxed);
        assert!(uncovered(decoded, shown, excluded) > 0);
    }

    /// [counted] as lemma B proves it, for (c). When it is true, the id is at no index of `shown` or `excluded`. But every decoded id is in
    /// one of them, so there is such an index.
    fn counted_with_every_id_covered(decoded: &[u32], i: usize, shown: &[u32], excluded: &[u32]) -> bool {
        assert!(is_named(0, decoded) && is_named(1, shown) && is_named(2, excluded));
        assert!(i < decoded.len());
        let counts: bool = kani::any();
        let (id, at): (u32, usize) = (decoded[i], kani::any());
        kani::assume(holds_at(shown, at, id) || holds_at(excluded, at, id));
        kani::assume(!counts || (!holds_at(shown, at, id) && !holds_at(excluded, at, id)));
        counts
    }

    /// (c) For lists of any length, the count is zero when every decoded id is shown or excluded.
    #[kani::proof]
    #[kani::stub(counted, counted_with_every_id_covered)]
    fn the_count_is_zero_when_every_decoded_id_is_in_a_list() {
        let (decoded, shown, excluded) = any_review();
        COUNTED_BEFORE.set(&[]);
        assert_eq!(uncovered(decoded, shown, excluded), 0);
    }
}
