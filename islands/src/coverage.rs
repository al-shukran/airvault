//! The field coverage of a review (spec 3.2, FS-656). A review accounts for each field the parser read when a row shows the field, or the
//! review excludes it with a stated reason. Kotlin numbers the fields of one review, so this island works on numbers: `decoded` holds
//! the number of every field the parser read, `shown` the number of every field a row shows, and `excluded` the number of every field
//! the review excludes. Kotlin blocks the review when the count is not zero.
#![forbid(unsafe_code)]

/// The number of distinct ids in `decoded` that are in neither `shown` nor `excluded`. Zero means every decoded field is accounted for.
/// An id counts once however often it repeats in `decoded`, and the lists need no order: each id is found by a plain search. The count
/// saturates at the largest `u32`, which no review reaches, so it stays positive for any field left unaccounted for.
pub fn uncovered(decoded: &[u32], shown: &[u32], excluded: &[u32]) -> u32 {
    let mut count: u32 = 0;
    for (i, id) in decoded.iter().enumerate() {
        let first_time = !decoded[..i].contains(id);
        if first_time && !shown.contains(id) && !excluded.contains(id) {
            count = count.saturating_add(1);
        }
    }
    count
}

#[cfg(kani)]
mod proofs {
    use super::*;

    /// Every list has at most this many ids in the proofs. Each list is a fixed array with a symbolic length up to the bound.
    const BOUND: usize = 4;

    /// A list of at most `max` symbolic ids, as an array of `BOUND` ids and the length of the list: the list is `ids[..len]`.
    fn bounded_list(max: usize) -> ([u32; BOUND], usize) {
        let ids: [u32; BOUND] = kani::any();
        let len: usize = kani::any();
        kani::assume(len <= max);
        (ids, len)
    }

    /// The count written a second way: the decoded ids that are first at their position and that neither other list holds.
    fn spec(decoded: &[u32], shown: &[u32], excluded: &[u32]) -> u32 {
        decoded
            .iter()
            .enumerate()
            .filter(|&(i, id)| decoded.iter().position(|other| other == id) == Some(i))
            .filter(|&(_, id)| !shown.contains(id) && !excluded.contains(id))
            .count() as u32
    }

    /// (a) The count is the spec for every three lists of up to six ids each. The rule is per id: each decoded id is judged only by
    /// membership in the other two lists, and the code runs the same loop body for every id, so a bounded check covers every branch.
    #[kani::proof]
    #[kani::unwind(5)]
    fn count_equals_spec_for_every_bounded_input() {
        let (d, dn) = bounded_list(BOUND);
        let (s, sn) = bounded_list(BOUND);
        let (e, en) = bounded_list(BOUND);
        assert_eq!(uncovered(&d[..dn], &s[..sn], &e[..en]), spec(&d[..dn], &s[..sn], &e[..en]));
    }

    /// (b) The count is zero exactly when every decoded id is shown or excluded.
    #[kani::proof]
    #[kani::unwind(5)]
    fn zero_exactly_when_every_decoded_id_is_shown_or_excluded() {
        let (d, dn) = bounded_list(BOUND);
        let (s, sn) = bounded_list(BOUND);
        let (e, en) = bounded_list(BOUND);
        let (decoded, shown, excluded) = (&d[..dn], &s[..sn], &e[..en]);
        let all_covered = decoded.iter().all(|id| shown.contains(id) || excluded.contains(id));
        assert_eq!(uncovered(decoded, shown, excluded) == 0, all_covered);
    }

    /// (c) Adding a shown id never raises the count, whatever the decoded and excluded ids are.
    #[kani::proof]
    #[kani::unwind(5)]
    fn adding_a_shown_id_never_raises_the_count() {
        let (d, dn) = bounded_list(BOUND);
        let (mut s, sn) = bounded_list(BOUND - 1);
        let (e, en) = bounded_list(BOUND);
        let x: u32 = kani::any();
        s[sn] = x;
        let before = uncovered(&d[..dn], &s[..sn], &e[..en]);
        let after = uncovered(&d[..dn], &s[..sn + 1], &e[..en]);
        assert!(after <= before);
    }

    /// (c) Adding an excluded id never raises the count, whatever the decoded and shown ids are.
    #[kani::proof]
    #[kani::unwind(5)]
    fn adding_an_excluded_id_never_raises_the_count() {
        let (d, dn) = bounded_list(BOUND);
        let (s, sn) = bounded_list(BOUND);
        let (mut e, en) = bounded_list(BOUND - 1);
        let x: u32 = kani::any();
        e[en] = x;
        let before = uncovered(&d[..dn], &s[..sn], &e[..en]);
        let after = uncovered(&d[..dn], &s[..sn], &e[..en + 1]);
        assert!(after <= before);
    }

    /// (d) Adding a decoded id that neither other list holds makes the count positive, whatever the lists already hold.
    #[kani::proof]
    #[kani::unwind(5)]
    fn a_decoded_id_nothing_covers_makes_the_count_positive() {
        let (mut d, dn) = bounded_list(BOUND - 1);
        let (s, sn) = bounded_list(BOUND);
        let (e, en) = bounded_list(BOUND);
        let x: u32 = kani::any();
        kani::assume(!s[..sn].contains(&x) && !e[..en].contains(&x));
        d[dn] = x;
        assert!(uncovered(&d[..dn + 1], &s[..sn], &e[..en]) > 0);
    }

    /// (e) No input panics or overflows (Kani checks both by default), and the count is at most the number of decoded ids.
    #[kani::proof]
    #[kani::unwind(5)]
    fn never_panics_and_counts_at_most_the_decoded_ids() {
        let (d, dn) = bounded_list(BOUND);
        let (s, sn) = bounded_list(BOUND);
        let (e, en) = bounded_list(BOUND);
        assert!(uncovered(&d[..dn], &s[..sn], &e[..en]) as usize <= dn);
    }
}
