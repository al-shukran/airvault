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
//! and state the bounds they use (spec FS-657).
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
/// The loops are indexed `while` loops rather than iterator chains. The proofs in this file run under Kani, which unrolls every loop,
/// and iterator adapters make that proof about ten times slower.
pub fn allows(curve: u32, path: &[u32], scopes: &[u64]) -> bool {
    if path.is_empty() || path.len() > MAX_LEVELS {
        return false;
    }
    let mut covered = false;
    let mut rest = scopes;
    while !rest.is_empty() {
        let [entry_curve, levels, tail @ ..] = rest else {
            return false;
        };
        if *entry_curve > u64::from(u32::MAX) || *levels > MAX_LEVELS as u64 {
            return false;
        }
        let count = *levels as usize;
        if tail.len() < count {
            return false;
        }
        let (prefix, next) = tail.split_at(count);
        let mut level = 0;
        while level < count {
            if !well_formed(prefix[level]) {
                return false;
            }
            level += 1;
        }
        covered |= *entry_curve == u64::from(curve) && covers(prefix, path);
        rest = next;
    }
    covered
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
    use super::*;

    /// The bounds of the structured inputs, as the harnesses state them: at most `ENTRIES` prefixes, each of at most `LEVELS` levels,
    /// and paths of at most `PATH` steps. Every harness here unwinds its loops 8 times, which covers these bounds with one to spare.
    const ENTRIES: usize = 2;
    const LEVELS: usize = 5;
    const PATH: usize = 6;

    /// The longest flat list that `ENTRIES` prefixes of `LEVELS` levels make.
    const FLAT: usize = ENTRIES * (2 + LEVELS);

    /// A step as the rule reads it: an index below 2^31 and its hardening.
    #[derive(Clone, Copy)]
    struct Step {
        index: u32,
        hardened: bool,
    }

    impl Step {
        /// The step in BIP-32 form, as the island reads it.
        fn bits(self) -> u32 {
            self.index | if self.hardened { HARDENED } else { 0 }
        }
    }

    /// A level as the rule reads it: a fixed index with its hardening, or a wildcard with its hardening.
    #[derive(Clone, Copy)]
    enum Level {
        Fixed { index: u32, hardened: bool },
        Wildcard { hardened: bool },
    }

    /// One prefix: its curve, and its first `count` levels.
    #[derive(Clone, Copy)]
    struct Prefix {
        curve: u32,
        levels: [Level; LEVELS],
        count: usize,
    }

    /// A path of one to `PATH` steps, with the first `len` steps in use.
    #[derive(Clone, Copy)]
    struct Path {
        steps: [Step; PATH],
        len: usize,
    }

    fn any_step() -> Step {
        Step { index: kani::any::<u32>() & !HARDENED, hardened: kani::any() }
    }

    fn any_level() -> Level {
        let hardened: bool = kani::any();
        if kani::any() {
            Level::Wildcard { hardened }
        } else {
            Level::Fixed { index: kani::any::<u32>() & !HARDENED, hardened }
        }
    }

    fn any_prefix() -> Prefix {
        let mut levels = [Level::Wildcard { hardened: false }; LEVELS];
        let mut i = 0;
        while i < LEVELS {
            levels[i] = any_level();
            i += 1;
        }
        let count: usize = kani::any();
        kani::assume(count <= LEVELS);
        Prefix { curve: kani::any(), levels, count }
    }

    /// Up to `ENTRIES` prefixes on any curves, and how many of them are in use.
    fn any_prefixes() -> ([Prefix; ENTRIES], usize) {
        let empty = Prefix { curve: 0, levels: [Level::Wildcard { hardened: false }; LEVELS], count: 0 };
        let mut prefixes = [empty; ENTRIES];
        let mut i = 0;
        while i < ENTRIES {
            prefixes[i] = any_prefix();
            i += 1;
        }
        let entries: usize = kani::any();
        kani::assume(entries <= ENTRIES);
        (prefixes, entries)
    }

    fn any_path() -> Path {
        let mut steps = [Step { index: 0, hardened: false }; PATH];
        let mut i = 0;
        while i < PATH {
            steps[i] = any_step();
            i += 1;
        }
        let len: usize = kani::any();
        kani::assume(len >= 1 && len <= PATH);
        Path { steps, len }
    }

    fn encode_level(level: Level) -> u64 {
        match level {
            Level::Fixed { index, hardened } => u64::from(index | if hardened { HARDENED } else { 0 }),
            Level::Wildcard { hardened } => WILDCARD | if hardened { u64::from(HARDENED) } else { 0 },
        }
    }

    /// The flat list of the prefixes, as the Kotlin encoder writes it, and its length.
    fn encode(prefixes: &[Prefix]) -> ([u64; FLAT], usize) {
        let mut flat = [0u64; FLAT];
        let mut len = 0;
        let mut p = 0;
        while p < prefixes.len() {
            let prefix = prefixes[p];
            flat[len] = u64::from(prefix.curve);
            flat[len + 1] = prefix.count as u64;
            len += 2;
            let mut l = 0;
            while l < prefix.count {
                flat[len] = encode_level(prefix.levels[l]);
                len += 1;
                l += 1;
            }
            p += 1;
        }
        (flat, len)
    }

    /// The steps of the path in BIP-32 form, and their number.
    fn encode_path(path: &Path) -> ([u32; PATH], usize) {
        let mut bits = [0u32; PATH];
        let mut i = 0;
        while i < path.len {
            bits[i] = path.steps[i].bits();
            i += 1;
        }
        (bits, path.len)
    }

    /// The rule of ScopedKeyAccess.kt for a path of at least one step: some prefix on the curve is no deeper than the path, and each
    /// of its levels agrees with the step at its depth. A fixed level agrees on index and hardening; a wildcard on hardening alone.
    fn rule(curve: u32, path: &Path, prefixes: &[Prefix]) -> bool {
        let mut p = 0;
        while p < prefixes.len() {
            let prefix = prefixes[p];
            if prefix.curve == curve && prefix.count <= path.len {
                let mut matches = true;
                let mut l = 0;
                while l < prefix.count {
                    let step = path.steps[l];
                    let agrees = match prefix.levels[l] {
                        Level::Fixed { index, hardened } => index == step.index && hardened == step.hardened,
                        Level::Wildcard { hardened } => hardened == step.hardened,
                    };
                    matches = matches && agrees;
                    l += 1;
                }
                if matches {
                    return true;
                }
            }
            p += 1;
        }
        false
    }

    /// (a) The decision equals the rule for every path of one to six steps and every list of up to two prefixes of up to five levels,
    /// on any curves, with every index below 2^31. No other input is assumed away.
    #[kani::proof]
    #[kani::unwind(8)]
    fn allows_equals_the_rule_for_every_well_formed_input() {
        let curve: u32 = kani::any();
        let path = any_path();
        let (prefixes, entries) = any_prefixes();
        let (flat, flat_len) = encode(&prefixes[..entries]);
        let (steps, len) = encode_path(&path);
        assert_eq!(allows(curve, &steps[..len], &flat[..flat_len]), rule(curve, &path, &prefixes[..entries]));
    }

    /// (b) No prefix on another curve allows a path, whatever the path and the levels are.
    #[kani::proof]
    #[kani::unwind(8)]
    fn a_curve_no_prefix_declares_is_refused() {
        let curve: u32 = kani::any();
        let path = any_path();
        let (prefixes, entries) = any_prefixes();
        let mut p = 0;
        while p < entries {
            kani::assume(prefixes[p].curve != curve);
            p += 1;
        }
        let (flat, flat_len) = encode(&prefixes[..entries]);
        let (steps, len) = encode_path(&path);
        assert!(!allows(curve, &steps[..len], &flat[..flat_len]));
    }

    /// (c) A fixed level whose index or hardening differs from the step at its depth does not cover the path. The prefix is on the
    /// path's curve and no deeper than the path, so that level is the only reason the prefix can be refused.
    #[kani::proof]
    #[kani::unwind(8)]
    fn a_fixed_level_that_differs_from_its_step_refuses_the_path() {
        let curve: u32 = kani::any();
        let mut prefix = any_prefix();
        prefix.curve = curve;
        let depth: usize = kani::any();
        kani::assume(depth < prefix.count);
        let index: u32 = kani::any::<u32>() & !HARDENED;
        let hardened: bool = kani::any();
        prefix.levels[depth] = Level::Fixed { index, hardened };
        let path = any_path();
        kani::assume(prefix.count <= path.len);
        let step = path.steps[depth];
        kani::assume(step.index != index || step.hardened != hardened);
        let (flat, flat_len) = encode(&[prefix]);
        let (steps, len) = encode_path(&path);
        assert!(!allows(curve, &steps[..len], &flat[..flat_len]));
    }

    /// (d1) An empty path, or a path longer than 16 steps, is refused whatever the scopes are. Paths of up to 18 steps are tried.
    #[kani::proof]
    #[kani::unwind(8)]
    fn an_empty_or_overlong_path_is_refused() {
        let curve: u32 = kani::any();
        let steps: [u32; MAX_LEVELS + 2] = kani::any();
        let len: usize = kani::any();
        kani::assume(len == 0 || (MAX_LEVELS < len && len <= MAX_LEVELS + 2));
        let (prefixes, entries) = any_prefixes();
        let (flat, flat_len) = encode(&prefixes[..entries]);
        assert!(!allows(curve, &steps[..len], &flat[..flat_len]));
    }

    /// (d2) A malformed scope list is refused whatever the path is. The list is a well-formed one of one or two prefixes, damaged in
    /// one of five ways: truncated, a count of 17, a curve above 32 bits, a stray bit above the wildcard flag, or index bits on a
    /// wildcard.
    #[kani::proof]
    #[kani::unwind(8)]
    fn a_malformed_scope_list_is_refused() {
        let curve: u32 = kani::any();
        let path = any_path();
        let (prefixes, entries) = any_prefixes();
        kani::assume(entries >= 1);
        let (mut flat, mut flat_len) = encode(&prefixes[..entries]);
        let damage: u8 = kani::any();
        kani::assume(damage < 5);
        match damage {
            0 => flat_len -= 1,
            1 => flat[1] = MAX_LEVELS as u64 + 1,
            2 => flat[0] |= 1 << 32,
            3 => flat[flat_len - 1] |= 1 << 40,
            _ => flat[flat_len - 1] = WILDCARD | 1,
        }
        let (steps, len) = encode_path(&path);
        assert!(!allows(curve, &steps[..len], &flat[..flat_len]));
    }

    /// (e) No input panics, indexes out of bounds or overflows: any list of up to 8 values, with any values, and any path of up to 18
    /// values. Kani checks these properties on every run by default; this harness makes no other claim.
    #[kani::proof]
    #[kani::unwind(8)]
    fn no_input_panics() {
        let curve: u32 = kani::any();
        let flat: [u64; 8] = kani::any();
        let flat_len: usize = kani::any();
        kani::assume(flat_len <= 8);
        let steps: [u32; 18] = kani::any();
        let len: usize = kani::any();
        kani::assume(len <= 18);
        let _ = allows(curve, &steps[..len], &flat[..flat_len]);
    }
}
