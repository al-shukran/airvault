//! The key-scope check of `ScopedKeyAccess` (core/signer-api/src/main/kotlin/app/airvault/core/signer/ScopedKeyAccess.kt): whether
//! some scope on a curve covers a derivation path. A prefix covers a path when the path is at least as deep as the prefix and every
//! level of the prefix agrees with the step of the path at its depth. A path deeper than its prefix is covered on purpose.
//!
//! The values are flat integer slices, which Kotlin builds and jni.rs copies across:
//! - A path is a slice of steps. A step is a `u32` in BIP-32 form: the index in bits 0 to 30, and bit 31 set when it is hardened.
//! - The scopes are a flat slice of `u64`, with one entry for each prefix: its curve (a `u32`), its number of levels `n` (at most
//!   [`MAX_LEVELS`]), and then its `n` levels.
//! - A level is a `u64`. A fixed level holds its BIP-32 form in bits 0 to 31. A wildcard level sets bit 32, and its bits 0 to 31
//!   hold only the hardened bit.
//!
//! The decision fails closed. It refuses an empty path, a path longer than [`MAX_LEVELS`], and a malformed scope list: a truncated
//! entry, an entry of more than [`MAX_LEVELS`] levels, a curve above 32 bits, or a level with a bit that its form does not use. For a
//! path of 1 to [`MAX_LEVELS`] steps and a well-formed scope list, it answers the rule above. The proofs are in the `proofs` module
//! and hold for a scope list of any length (spec FS-657).
#![forbid(unsafe_code)]

/// The most steps a path has, and so the most levels a prefix can have and still cover one. It is the depth limit of a key path
/// (`MAX_PATH_STEPS` in core/signer-api/src/main/kotlin/app/lensly/core/ur/KeyPath.kt).
pub const MAX_LEVELS: usize = 16;

/// Bit 31 of a step, and of a fixed level: the step is hardened. The bits below it are the index.
pub const HARDENED: u32 = 1 << 31;

/// Bit 32 of a level: the level is a wildcard. It matches any index with the hardening of the level.
pub const WILDCARD: u64 = 1 << 32;

/// Whether some prefix on `curve` covers `path`, over the flat `scopes` described in the module documentation.
///
/// Its loop has a loop invariant under Kani, so `scopes` may have any length. Every turn ends the walk or moves `at` past an entry, which
/// takes at least two values, so the loop ends.
pub fn allows(curve: u32, path: &[u32], scopes: &[u64]) -> bool {
    if path.is_empty() || path.len() > MAX_LEVELS {
        return false;
    }
    let mut at = 0;
    let mut covered = false;
    let mut malformed = false;
    #[cfg_attr(kani, kani::loop_invariant(at <= scopes.len() && proofs::walked(at, covered, malformed)))]
    #[cfg_attr(kani, kani::loop_modifies(&at, &covered, &malformed, &proofs::START))]
    while !malformed && at < scopes.len() {
        let (length, covers) = entry(curve, path, &scopes[at..]);
        malformed = length == 0;
        covered |= covers;
        at += length;
    }
    covered && !malformed
}

/// What [`entry`] answers for a malformed entry: it takes no values and covers nothing. A well-formed entry takes at least two values.
const MALFORMED: (usize, bool) = (0, false);

/// Reads the first entry of `scopes`: the number of values it takes, and whether its prefix is on `curve` and covers `path`. The answer is
/// [`MALFORMED`] when the entry is malformed. It is a plain pair, not an `Option`, because an `Option` in the loop of [`allows`] makes its
/// proof run out of memory.
///
/// The loops here and in [`covers`] are indexed `while` loops rather than iterator chains. The proofs in this file run under Kani, which
/// unrolls them, and iterator adapters make that proof about ten times slower.
fn entry(curve: u32, path: &[u32], scopes: &[u64]) -> (usize, bool) {
    let [entry_curve, levels, tail @ ..] = scopes else {
        return MALFORMED;
    };
    if *entry_curve > u64::from(u32::MAX) || *levels > MAX_LEVELS as u64 {
        return MALFORMED;
    }
    let count = *levels as usize;
    if tail.len() < count {
        return MALFORMED;
    }
    let prefix = &tail[..count];
    let mut level = 0;
    while level < count {
        if !well_formed(prefix[level]) {
            return MALFORMED;
        }
        level += 1;
    }
    (2 + count, *entry_curve == u64::from(curve) && covers(prefix, path))
}

/// Whether the levels of one prefix cover `path`: the prefix is no deeper than the path, and each level agrees with its step.
fn covers(levels: &[u64], path: &[u32]) -> bool {
    if levels.len() > path.len() {
        return false;
    }
    let mut depth = 0;
    while depth < levels.len() {
        if !agrees(levels[depth], path[depth]) {
            return false;
        }
        depth += 1;
    }
    true
}

/// A fixed level agrees with the step of the same BIP-32 form. A wildcard agrees with any step of its hardening.
fn agrees(level: u64, step: u32) -> bool {
    let bits = level as u32;
    if (level & WILDCARD) == 0 {
        bits == step
    } else {
        (bits ^ step) & HARDENED == 0
    }
}

/// A level is well formed when no bit above the wildcard flag is set, and a wildcard has no index bits.
fn well_formed(level: u64) -> bool {
    (level >> 33) == 0 && ((level & WILDCARD) == 0 || (level as u32) & !HARDENED == 0)
}

#[cfg(test)]
mod tests {
    use super::*;

    const CURVE: u32 = 2;

    fn fixed(index: u32, hardened: bool) -> u64 {
        u64::from(step(index, hardened))
    }

    fn wildcard(hardened: bool) -> u64 {
        WILDCARD | if hardened { u64::from(HARDENED) } else { 0 }
    }

    fn step(index: u32, hardened: bool) -> u32 {
        index | if hardened { HARDENED } else { 0 }
    }

    /// One prefix in the flat form: its curve, its number of levels, and the levels.
    fn entry(curve: u32, levels: &[u64]) -> Vec<u64> {
        let mut flat = vec![u64::from(curve), levels.len() as u64];
        flat.extend_from_slice(levels);
        flat
    }

    /// m/44'/60'/*'/0/0 as a prefix.
    fn account_prefix() -> Vec<u64> {
        entry(
            CURVE,
            &[fixed(44, true), fixed(60, true), wildcard(true), fixed(0, false), fixed(0, false)],
        )
    }

    fn account_path(account: u32) -> Vec<u32> {
        vec![step(44, true), step(60, true), step(account, true), step(0, false), step(0, false)]
    }

    #[test]
    fn covers_a_path_at_the_depth_of_its_prefix_and_deeper() {
        let scopes = account_prefix();
        assert!(allows(CURVE, &account_path(7), &scopes));
        let mut deeper = account_path(7);
        deeper.push(step(1, false));
        assert!(allows(CURVE, &deeper, &scopes));
    }

    #[test]
    fn refuses_a_path_one_level_short_of_its_prefix() {
        let mut short = account_path(7);
        short.pop();
        assert!(!allows(CURVE, &short, &account_prefix()));
    }

    #[test]
    fn refuses_a_fixed_level_that_differs_in_index_or_hardening() {
        let scopes = account_prefix();
        let mut other_index = account_path(7);
        other_index[0] = step(45, true);
        assert!(!allows(CURVE, &other_index, &scopes));
        let mut other_hardening = account_path(7);
        other_hardening[3] = step(0, true);
        assert!(!allows(CURVE, &other_hardening, &scopes));
    }

    #[test]
    fn a_wildcard_matches_any_index_at_its_hardening() {
        let scopes = account_prefix();
        assert!(allows(CURVE, &account_path(0x7FFF_FFFF), &scopes));
        let mut unhardened = account_path(7);
        unhardened[2] = step(7, false);
        assert!(!allows(CURVE, &unhardened, &scopes));
    }

    #[test]
    fn refuses_a_curve_no_entry_declares() {
        assert!(!allows(CURVE + 1, &account_path(7), &account_prefix()));
    }

    #[test]
    fn a_zero_level_prefix_covers_every_nonempty_path_on_its_curve() {
        let scopes = entry(CURVE, &[]);
        assert!(allows(CURVE, &[step(1, false)], &scopes));
        assert!(!allows(CURVE + 1, &[step(1, false)], &scopes));
    }

    #[test]
    fn refuses_an_empty_path_even_under_a_zero_level_prefix() {
        assert!(!allows(CURVE, &[], &entry(CURVE, &[])));
    }

    #[test]
    fn sixteen_steps_are_decided_and_seventeen_are_refused() {
        let mut sixteen = vec![step(44, true); MAX_LEVELS];
        let prefix = entry(CURVE, &[fixed(44, true); MAX_LEVELS]);
        assert!(allows(CURVE, &sixteen, &prefix));
        sixteen.push(step(44, true));
        assert!(!allows(CURVE, &sixteen, &prefix));
    }

    #[test]
    fn a_malformed_entry_refuses_the_whole_list_even_after_a_covering_entry() {
        let mut scopes = account_prefix();
        scopes.extend_from_slice(&[u64::from(CURVE), 3, fixed(44, true)]);
        assert!(!allows(CURVE, &account_path(7), &scopes));
    }

    #[test]
    fn a_count_above_the_limit_is_malformed() {
        let scopes = entry(CURVE, &[fixed(0, false); MAX_LEVELS + 1]);
        assert!(!allows(CURVE, &[step(0, false)], &scopes));
    }

    #[test]
    fn a_curve_above_32_bits_is_malformed() {
        let mut scopes = account_prefix();
        scopes[0] |= 1 << 32;
        assert!(!allows(CURVE, &account_path(7), &scopes));
    }

    #[test]
    fn a_wildcard_with_index_bits_or_a_stray_high_bit_is_malformed() {
        let index_bits = entry(CURVE, &[WILDCARD | 1]);
        assert!(!allows(CURVE, &[step(1, false)], &index_bits));
        let stray = entry(CURVE, &[u64::from(step(0, false)) | (1 << 40)]);
        assert!(!allows(CURVE, &[step(0, false)], &stray));
    }

    #[test]
    fn an_empty_scope_list_allows_nothing() {
        assert!(!allows(CURVE, &account_path(7), &[]));
    }
}

#[cfg(kani)]
mod proofs {
    //! The proofs hold for a scope list of any length that JNI can pass and any path, in two layers. The first is one entry: `entry`
    //! reads the first entry of any list by the rule. The second is the walk: `allows` applies `entry` to every entry of the list, with
    //! `entry` replaced by what the first layer proves. Kani checks the walk's induction through the loop invariant [`walked`]. With a
    //! loop invariant Kani gives every static any first value, so a harness sets each static it uses.
    use super::*;
    use core::sync::atomic::{AtomicUsize, Ordering::Relaxed};

    /// No position: no list that JNI can pass is this long.
    const NONE: usize = usize::MAX;

    /// Where the next entry starts: the start of the list, and then the end of the entry that [`entry_as_proved`] answered last.
    pub static START: AtomicUsize = AtomicUsize::new(0);

    /// Some entry that covers the path on the curve, or [`NONE`] when no entry does.
    static COVERING: AtomicUsize = AtomicUsize::new(NONE);

    /// Some malformed entry, or [`NONE`] when every entry is well formed.
    static BROKEN: AtomicUsize = AtomicUsize::new(NONE);

    /// The loop invariant of [`allows`] at position `at`: the walk stands where an entry starts or at the end; the covering entry is
    /// counted or still ahead, and nothing is counted when there is none; the malformed entry is still ahead or the walk has stopped, and
    /// it has not stopped when there is none.
    pub fn walked(at: usize, covered: bool, malformed: bool) -> bool {
        let (covering, broken) = (COVERING.load(Relaxed), BROKEN.load(Relaxed));
        at == START.load(Relaxed)
            && if covering == NONE { !covered } else { covered || malformed || covering >= at }
            && if broken == NONE { !malformed } else { malformed || broken >= at }
    }

    /// Any scope list the JNI export can pass: any length up to `i32::MAX` (a Java array is no longer), and any values.
    fn any_scopes() -> &'static [u64] {
        let scopes = kani::arbitrary::any_slice_ref_unbounded::<u64>();
        kani::assume(scopes.len() <= i32::MAX as usize);
        scopes
    }

    /// A level as the rule reads it: a fixed index with its hardening, or a wildcard with its hardening.
    enum Level {
        Fixed { index: u64, hardened: bool },
        Wildcard { hardened: bool },
    }

    /// The level that a value stands for, if it stands for one: the form the module documentation gives, in arithmetic.
    fn level_of(value: u64) -> Option<Level> {
        const INDEXES: u64 = 1 << 31;
        match value {
            0..0x1_0000_0000 => Some(Level::Fixed { index: value % INDEXES, hardened: value >= INDEXES }),
            0x1_0000_0000 => Some(Level::Wildcard { hardened: false }),
            0x1_8000_0000 => Some(Level::Wildcard { hardened: true }),
            _ => None,
        }
    }

    /// The rule of ScopedKeyAccess.kt for one level and the step at its depth: a fixed level agrees on index and hardening, a wildcard on
    /// hardening alone.
    fn level_agrees(level: &Level, step: u32) -> bool {
        let (step_index, step_hardened) = (u64::from(step) % (1 << 31), step >= 1 << 31);
        match *level {
            Level::Fixed { index, hardened } => index == step_index && hardened == step_hardened,
            Level::Wildcard { hardened } => hardened == step_hardened,
        }
    }

    /// The first entry of a list of any length, for any curve and any path of 1 to 16 steps, is read by the rule. It is malformed
    /// exactly when it is cut short, its curve is above 32 bits, it has more than 16 levels, or a value stands for no level. Otherwise it takes two values and one for each level, and it covers the path exactly when it is on the curve, is no deeper than
    /// the path, and each of its levels agrees with the step at its depth. No entry panics.
    #[kani::proof]
    #[kani::unwind(17)]
    fn an_entry_is_read_by_the_rule() {
        let scopes = any_scopes();
        kani::assume(!scopes.is_empty());
        let curve: u32 = kani::any();
        let steps: [u32; MAX_LEVELS] = kani::any();
        let len: usize = kani::any();
        kani::assume(1 <= len && len <= MAX_LEVELS);

        let mut well_formed = scopes.len() >= 2 && scopes[0] < 1 << 32 && scopes[1] <= 16 && scopes[1] <= scopes.len() as u64 - 2;
        let count = if well_formed { scopes[1] as usize } else { 0 };
        let mut covers = scopes[0] == u64::from(curve) && count <= len;
        let mut depth = 0;
        while depth < count {
            match level_of(scopes[2 + depth]) {
                Some(level) => covers = covers && level_agrees(&level, steps[depth]),
                None => well_formed = false,
            }
            depth += 1;
        }
        let expected = if well_formed { (2 + count, covers) } else { (0, false) };
        assert!(entry(curve, &steps[..len], scopes) == expected);
    }

    /// The curve, path and list that a harness passes to [`allows`], so [`entry_as_proved`] can check that it gets those very ones.
    static PASSED: [AtomicUsize; 5] = [const { AtomicUsize::new(0) }; 5];

    fn pass(curve: u32, path: &[u32], scopes: &[u64]) {
        PASSED[0].store(curve as usize, Relaxed);
        PASSED[1].store(path.as_ptr() as usize, Relaxed);
        PASSED[2].store(path.len(), Relaxed);
        PASSED[3].store(scopes.as_ptr() as usize, Relaxed);
        PASSED[4].store(scopes.len(), Relaxed);
    }

    /// [`entry`] as the first layer proves it, for the entries the harness describes. An entry is malformed, or has the next entry after
    /// it and no start between the two. The entry at [`BROKEN`] is malformed and none is when that is [`NONE`]; the entry at
    /// [`COVERING`] covers the path and none does when that is [`NONE`].
    fn entry_as_proved(curve: u32, path: &[u32], scopes: &[u64]) -> (usize, bool) {
        assert!(curve as usize == PASSED[0].load(Relaxed));
        assert!(path.as_ptr() as usize == PASSED[1].load(Relaxed) && path.len() == PASSED[2].load(Relaxed));
        assert!(1 <= path.len() && path.len() <= MAX_LEVELS);
        let list_len = PASSED[4].load(Relaxed);
        assert!(!scopes.is_empty() && scopes.len() <= list_len);
        let at = list_len - scopes.len();
        assert!(scopes.as_ptr() as usize == PASSED[3].load(Relaxed) + at * size_of::<u64>());
        assert!(at == START.load(Relaxed));
        let (covering, broken) = (COVERING.load(Relaxed), BROKEN.load(Relaxed));
        if at == broken || (broken != NONE && at != covering && kani::any()) {
            return (0, false);
        }
        let next: usize = kani::any();
        kani::assume(at + 2 <= next && next <= at + 2 + MAX_LEVELS && next <= list_len);
        START.store(next, Relaxed);
        kani::assume(covering <= at || next <= covering);
        kani::assume(broken <= at || next <= broken);
        (next - at, at == covering || (covering != NONE && kani::any()))
    }

    /// The decision equals the rule, for a scope list of any length, any path and any curve: a path is allowed exactly when it has 1 to 16
    /// steps, every entry of the list is well formed, and some entry covers the path on the curve. What an entry is, and when it is
    /// well formed and covers the path, is what [`an_entry_is_read_by_the_rule`] proves. No input panics.
    #[kani::proof]
    #[kani::stub(entry, entry_as_proved)]
    fn allows_equals_the_rule_for_a_scope_list_of_any_length() {
        let curve: u32 = kani::any();
        let path = kani::arbitrary::any_slice_ref_unbounded::<u32>();
        let scopes = any_scopes();
        pass(curve, path, scopes);
        let (covering, broken): (usize, usize) = (kani::any(), kani::any());
        kani::assume(covering == NONE || covering < scopes.len());
        kani::assume(broken == NONE || (broken < scopes.len() && broken != covering));
        COVERING.store(covering, Relaxed);
        BROKEN.store(broken, Relaxed);
        START.store(0, Relaxed);

        let rule = 1 <= path.len() && path.len() <= 16 && broken == NONE && covering != NONE;
        assert!(allows(curve, path, scopes) == rule);
    }
}
