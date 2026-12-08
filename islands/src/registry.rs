//! The key-scope construction rules that `ChainRegistry` enforces (spec 2.2 rules 1 to 5 and 7 to 9), which make up FS-657 property 1: an
//! app requests only the paths of its own chain. Kotlin builds the registry and its refusal messages. This island decides which rule a
//! set of apps breaks first, and where, in the order `ChainRegistry` checks them.
//!
//! The inputs are flat `u64` slices that Kotlin builds (`appWords` and `setWords` in core/model ChainRegistry.kt):
//! - An app is `[n, coin x n, mask x n, ok x n, s, curve x s, count x s, prefix x P]`. `coin` is the slip44 value of one of its networks,
//!   `mask` holds the curves its namespace allows, with bit `c` set for curve code `c` (0 for a namespace with no entry), and `ok` is 1
//!   when its namespace allows its coin type (`COIN_TYPES_BY_NAMESPACE`, spec 2.2 rule 9) and 0 otherwise. `curve` is
//!   the code of a key scope, `count` its number of prefixes, and `P` the sum of the counts. A prefix is `[L, level x L]`. A level holds
//!   its index in bits 0 to 31, bit 32 when it is hardened, and bit 33 when it is a wildcard, whose index is 0. The prefixes are listed
//!   scope by scope, in order.
//! - A set of apps is `[k, len x k, app x k, m, (i, j) x m]`: the word count of each app, the apps, and the `m` pairs of apps that link
//!   their keys with `sharesKeysWith`, each with i < j.
//!
//! A refusal gives the first rule broken, in the order `ChainRegistry` checks them, and where. Rule 9 comes first: an app whose words
//! hold an `ok` word other than 1 is refused by rule 9 at the first such network, `at[1]`, whatever its other words hold; an `ok` word
//! past the end of the words is not read. For rules 1 to 4 and 7, `at[0]` is the global index of the prefix (over the app's prefixes in
//! order). For rule 8, `at[0]` is the scope (NONE for an unknown namespace) and `at[1]` the network. For rule 5, `at` holds the two
//! apps and the global indexes of the two overlapping prefixes. Any other input that does not parse is refused as MALFORMED, so ACCEPT
//! always means a well-formed input. An input beyond a size limit (`MAX_APPS`,
//! `MAX_NETWORKS`, `MAX_SCOPES`, `MAX_PREFIXES` or `MAX_LEVELS`) is refused with its `CAPACITY_*` verdict, 10 to 14, so every decision
//! reads its fixed arrays only in range. The proofs in `mod proofs` cover the shipped registry's size, and the registry's differential
//! test covers larger registries (FS-657).
#![forbid(unsafe_code)]

/// The verdict for a set the rules accept.
pub const ACCEPT: u64 = 0;
/// The verdict for an input that does not parse. It is not 9, which is spec 2.2 rule 9.
pub const MALFORMED: u64 = 15;
/// A location that does not apply.
pub const NONE: u64 = u64::MAX;

/// The code of the ED25519_SLIP10 curve, which takes hardened paths only (spec 2.2 rule 4). Kotlin's `Curve.islandCode()` gives it.
pub const ED25519_SLIP10: u64 = 1;

/// Spec 2.2 rule 7: the purpose levels BIP-44, BIP-49, BIP-84 and BIP-86.
const PURPOSES: [u64; 4] = [44, 49, 84, 86];

/// Bit 32 of a level: the level is hardened.
const HARDENED: u64 = 1 << 32;
/// Bit 33 of a level: the level is a wildcard.
const WILDCARD: u64 = 1 << 33;
/// Bits 0 to 31 of a level: the index.
const INDEX: u64 = u32::MAX as u64;

/// What a check decides. `rule` is ACCEPT, MALFORMED or the spec 2.2 rule broken first, and `at` locates the refusal (see the module
/// documentation).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Verdict {
    pub rule: u64,
    pub at: [u64; 4],
}

const ACCEPTED: Verdict = Verdict { rule: ACCEPT, at: [NONE; 4] };

fn refused(rule: u64, at: [u64; 4]) -> Verdict {
    Verdict { rule, at }
}

fn hardened(level: u64) -> bool {
    level & HARDENED != 0
}

fn wildcard(level: u64) -> bool {
    level & WILDCARD != 0
}

/// A fixed level that is hardened. Its index is compared separately.
fn fixed_hardened(level: u64) -> bool {
    !wildcard(level) && hardened(level)
}

/// A level has no bit above the wildcard flag, and a wildcard has no index.
fn well_formed_level(level: u64) -> bool {
    level & !(INDEX | HARDENED | WILDCARD) == 0 && !(wildcard(level) && level & INDEX != 0)
}

/// Whether `value` is one of `list`.
fn listed(list: &[u64], value: u64) -> bool {
    let mut i = 0;
    while i < list.len() {
        if list[i] == value {
            return true;
        }
        i += 1;
    }
    false
}

/// The prefix block at `pos`: its levels, and the position after it. None when the block does not fit or a level is not well formed.
fn prefix_at(words: &[u64], pos: usize) -> Option<(&[u64], usize)> {
    let count = usize::try_from(*words.get(pos)?).ok()?;
    let start = pos.checked_add(1)?;
    let end = start.checked_add(count)?;
    let levels = words.get(start..end)?;
    let mut i = 0;
    while i < levels.len() {
        if !well_formed_level(levels[i]) {
            return None;
        }
        i += 1;
    }
    Some((levels, end))
}

/// The first of rules 1, 2, 3, 4 and 7 that a prefix breaks, or ACCEPT. `coins` are the app's coin types and `curve` the curve of the key
/// scope the prefix belongs to. The order is the order of `ChainRegistry.checkKeyScope`.
fn prefix_rule(coins: &[u64], curve: u64, levels: &[u64]) -> u64 {
    let mut any_hardened = false;
    let mut all_hardened = true;
    let mut i = 0;
    while i < levels.len() {
        if hardened(levels[i]) {
            any_hardened = true;
        } else {
            all_hardened = false;
        }
        i += 1;
    }
    if !any_hardened {
        return 1;
    }
    if !(levels.len() >= 2 && fixed_hardened(levels[1]) && listed(coins, levels[1] & INDEX)) {
        return 2;
    }
    let mut depth = 0;
    while depth < levels.len() && depth < 2 {
        if wildcard(levels[depth]) {
            return 3;
        }
        depth += 1;
    }
    if curve == ED25519_SLIP10 && !all_hardened {
        return 4;
    }
    if !(!levels.is_empty() && fixed_hardened(levels[0]) && listed(&PURPOSES, levels[0] & INDEX)) {
        return 7;
    }
    ACCEPT
}

/// Whether a namespace's mask allows the curve code (spec 2.2 rule 8).
fn allows(mask: u64, curve: u64) -> bool {
    curve < 64 && (mask >> curve) & 1 == 1
}

/// Whether two prefixes overlap: some path starts with both, which holds when each pair of levels agrees on hardening, and on index
/// when both are fixed (spec 2.2 rule 5).
fn overlaps(a: &[u64], b: &[u64]) -> bool {
    let n = if a.len() < b.len() { a.len() } else { b.len() };
    let mut depth = 0;
    while depth < n {
        let (x, y) = (a[depth], b[depth]);
        if hardened(x) != hardened(y) {
            return false;
        }
        if !wildcard(x) && !wildcard(y) && (x & INDEX) != (y & INDEX) {
            return false;
        }
        depth += 1;
    }
    true
}

/// The most networks an app has. The shipped apps have three; the limit leaves room for more.
pub const MAX_NETWORKS: usize = 8;
/// The most key scopes an app has. The shipped apps have one.
pub const MAX_SCOPES: usize = 4;
/// The most prefixes a key scope has. Bitcoin has eight.
pub const MAX_PREFIXES: usize = 16;
/// The most levels a prefix has. The shipped prefixes have five.
pub const MAX_LEVELS: usize = 8;
/// The most apps in a set. Lensly and Lumio ship four.
pub const MAX_APPS: usize = 16;
/// The verdict for a set with more apps than MAX_APPS.
pub const CAPACITY_APPS: u64 = 10;
/// The verdict for an app with more networks than MAX_NETWORKS.
pub const CAPACITY_NETWORKS: u64 = 11;
/// The verdict for an app with more key scopes than MAX_SCOPES.
pub const CAPACITY_SCOPES: u64 = 12;
/// The verdict for a key scope with more prefixes than MAX_PREFIXES.
pub const CAPACITY_PREFIXES: u64 = 13;
/// The verdict for a prefix with more levels than MAX_LEVELS.
pub const CAPACITY_LEVELS: u64 = 14;

/// An app's encoding, read once. `parse` checks the layout and locates every prefix, so the decisions read the prefixes from fixed
/// arrays and walk nothing again.
#[derive(Clone, Copy)]
struct App<'a> {
    words: &'a [u64],
    networks: usize,
    scopes: usize,
    curves: [u64; MAX_SCOPES],
    counts: [usize; MAX_SCOPES],
    /// The levels of each prefix, by scope and then by prefix.
    levels: [[&'a [u64]; MAX_PREFIXES]; MAX_SCOPES],
}

impl<'a> App<'a> {
    /// An app with no words, to fill the fixed arrays of a set before its apps are read.
    fn empty() -> Self {
        App {
            words: &[],
            networks: 0,
            scopes: 0,
            curves: [0; MAX_SCOPES],
            counts: [0; MAX_SCOPES],
            levels: [[&[]; MAX_PREFIXES]; MAX_SCOPES],
        }
    }

    /// Reads an app. The error is MALFORMED for a layout that does not hold, and CAPACITY for one beyond the limits above.
    fn parse(words: &'a [u64]) -> Result<Self, u64> {
        let networks = usize::try_from(*words.first().ok_or(MALFORMED)?).map_err(|_| MALFORMED)?;
        if networks > MAX_NETWORKS {
            return Err(CAPACITY_NETWORKS);
        }
        let scopes_at = 3 * networks + 1;
        let scopes = usize::try_from(*words.get(scopes_at).ok_or(MALFORMED)?).map_err(|_| MALFORMED)?;
        if scopes > MAX_SCOPES {
            return Err(CAPACITY_SCOPES);
        }
        let curves_at = scopes_at + 1;
        let counts_at = curves_at + scopes;
        let prefixes_at = counts_at + scopes;
        if prefixes_at > words.len() {
            return Err(MALFORMED);
        }
        let mut app = App {
            words,
            networks,
            scopes,
            curves: [0; MAX_SCOPES],
            counts: [0; MAX_SCOPES],
            levels: [[&[]; MAX_PREFIXES]; MAX_SCOPES],
        };
        let mut pos = prefixes_at;
        let mut scope = 0;
        while scope < scopes {
            app.curves[scope] = words[curves_at + scope];
            let count = usize::try_from(words[counts_at + scope]).map_err(|_| MALFORMED)?;
            if count > MAX_PREFIXES {
                return Err(CAPACITY_PREFIXES);
            }
            app.counts[scope] = count;
            let mut prefix = 0;
            while prefix < count {
                let (levels, next) = prefix_at(words, pos).ok_or(MALFORMED)?;
                if levels.len() > MAX_LEVELS {
                    return Err(CAPACITY_LEVELS);
                }
                app.levels[scope][prefix] = levels;
                pos = next;
                prefix += 1;
            }
            scope += 1;
        }
        if pos != words.len() {
            return Err(MALFORMED);
        }
        Ok(app)
    }

    /// The slip44 values of the networks, in order.
    fn coins(&self) -> &'a [u64] {
        &self.words[1..1 + self.networks]
    }

    /// The curve masks of the networks, in order.
    fn masks(&self) -> &'a [u64] {
        &self.words[1 + self.networks..1 + 2 * self.networks]
    }

    /// The global index of the first prefix of `scope`: the prefixes of the scopes before it come first.
    fn first_prefix(&self, scope: usize) -> usize {
        let mut first = 0;
        let mut t = 0;
        while t < scope {
            first += self.counts[t];
            t += 1;
        }
        first
    }
}

/// A set of apps. `parse` reads every app once, and checks the layout of the set.
struct Set<'a> {
    words: &'a [u64],
    apps: usize,
    views: [App<'a>; MAX_APPS],
    pairs_at: usize,
    pairs: usize,
}

impl<'a> Set<'a> {
    fn parse(words: &'a [u64]) -> Result<Self, u64> {
        let apps = usize::try_from(*words.first().ok_or(MALFORMED)?).map_err(|_| MALFORMED)?;
        if apps > MAX_APPS {
            return Err(CAPACITY_APPS);
        }
        let mut next = 1 + apps;
        if next > words.len() {
            return Err(MALFORMED);
        }
        let mut views = [App::empty(); MAX_APPS];
        let mut i = 0;
        while i < apps {
            let len = usize::try_from(words[1 + i]).map_err(|_| MALFORMED)?;
            let end = next.checked_add(len).ok_or(MALFORMED)?;
            views[i] = App::parse(words.get(next..end).ok_or(MALFORMED)?)?;
            next = end;
            i += 1;
        }
        let pairs = usize::try_from(*words.get(next).ok_or(MALFORMED)?).map_err(|_| MALFORMED)?;
        let pairs_end = pairs.checked_mul(2).and_then(|p| p.checked_add(next + 1)).ok_or(MALFORMED)?;
        if pairs_end != words.len() {
            return Err(MALFORMED);
        }
        let mut p = 0;
        while p < pairs {
            let (x, y) = (words[next + 1 + 2 * p], words[next + 2 + 2 * p]);
            if !(x < y && y < apps as u64) {
                return Err(MALFORMED);
            }
            p += 1;
        }
        Ok(Set { words, apps, views, pairs_at: next, pairs })
    }

    /// Whether apps `i` and `j` link their keys with `sharesKeysWith` (`i` < `j`).
    fn linked(&self, i: usize, j: usize) -> bool {
        let mut p = 0;
        while p < self.pairs {
            let at = self.pairs_at + 1 + 2 * p;
            if self.words[at] == i as u64 && self.words[at + 1] == j as u64 {
                return true;
            }
            p += 1;
        }
        false
    }
}

/// The rules of spec 2.2 that `ChainRegistry` checks for one app, in the order of `ChainRegistry.checkManifest`: rule 9 on each network
/// first, then rules 1 to 4 and 7 on each prefix, scope by scope, then rule 8 on each network and each key scope. `words` is the app's
/// encoding.
pub fn check_manifest(words: &[u64]) -> Verdict {
    if let Some(network) = first_unset_flag(words) {
        return refused(9, [NONE, network as u64, NONE, NONE]);
    }
    check_key_rules(words)
}

/// Spec 2.2 rule 9 on an app's words: the first network whose `ok` word is not 1, or None when every `ok` word the words hold is 1. The
/// `ok` words of an app of `n` networks start at word 1 + 2n; those past the end of the words are not read.
///
/// Its loop has a loop invariant under Kani, so `words` may have any length.
fn first_unset_flag(words: &[u64]) -> Option<usize> {
    let networks = *words.first()?;
    let start = usize::try_from(networks.checked_mul(2)?.checked_add(1)?).ok()?;
    let after = words.get(start..)?;
    let count = if (after.len() as u64) < networks { after.len() } else { networks as usize };
    let flags = &after[..count];
    let mut network = 0;
    #[cfg_attr(kani, kani::loop_invariant(network <= flags.len() && proofs::set_below(flags, network)))]
    #[cfg_attr(kani, kani::loop_modifies(&network))]
    while network < flags.len() && flags[network] == 1 {
        network += 1;
    }
    if network < flags.len() {
        Some(network)
    } else {
        None
    }
}

/// Spec 2.2 rules 1 to 4, 7 and 8 for one app whose `ok` words are all 1: rules 1 to 4 and 7 on each prefix, scope by scope, then rule 8
/// on each network and each key scope.
fn check_key_rules(words: &[u64]) -> Verdict {
    let app = match App::parse(words) {
        Ok(app) => app,
        Err(rule) => return refused(rule, [NONE; 4]),
    };
    let coins = app.coins();
    let mut global = 0;
    let mut scope = 0;
    while scope < app.scopes {
        let mut prefix = 0;
        while prefix < app.counts[scope] {
            let rule = prefix_rule(coins, app.curves[scope], app.levels[scope][prefix]);
            if rule != ACCEPT {
                return refused(rule, [global as u64, NONE, NONE, NONE]);
            }
            global += 1;
            prefix += 1;
        }
        scope += 1;
    }
    let masks = app.masks();
    let mut network = 0;
    while network < app.networks {
        let mask = masks[network];
        if mask == 0 {
            return refused(8, [NONE, network as u64, NONE, NONE]);
        }
        let mut s = 0;
        while s < app.scopes {
            if !allows(mask, app.curves[s]) {
                return refused(8, [s as u64, network as u64, NONE, NONE]);
            }
            s += 1;
        }
        network += 1;
    }
    ACCEPTED
}

/// The first overlap of a prefix of app `a` (set index `i`) with a prefix of app `b` (set index `j`) on one curve, in the order of
/// `ChainRegistry.checkSharedKeys`: each pair of scopes on one curve, then each pair of their prefixes.
fn overlap(a: &App, b: &App, i: usize, j: usize) -> Verdict {
    let mut scope_a = 0;
    while scope_a < a.scopes {
        let mut scope_b = 0;
        while scope_b < b.scopes {
            if a.curves[scope_a] == b.curves[scope_b] {
                let (first_a, first_b) = (a.first_prefix(scope_a), b.first_prefix(scope_b));
                let mut pa = 0;
                while pa < a.counts[scope_a] {
                    let mut pb = 0;
                    while pb < b.counts[scope_b] {
                        if overlaps(a.levels[scope_a][pa], b.levels[scope_b][pb]) {
                            return refused(5, [i as u64, j as u64, (first_a + pa) as u64, (first_b + pb) as u64]);
                        }
                        pb += 1;
                    }
                    pa += 1;
                }
            }
            scope_b += 1;
        }
        scope_a += 1;
    }
    ACCEPTED
}

/// The rule of spec 2.2 that `ChainRegistry` checks across apps (rule 5), in the order of `ChainRegistry.checkSharedKeys`: each pair of
/// apps that does not link its keys, in order. `words` is the set's encoding.
pub fn check_shared(words: &[u64]) -> Verdict {
    let set = match Set::parse(words) {
        Ok(set) => set,
        Err(rule) => return refused(rule, [NONE; 4]),
    };
    let mut i = 0;
    while i < set.apps {
        let mut j = i + 1;
        while j < set.apps {
            if !set.linked(i, j) {
                let verdict = overlap(&set.views[i], &set.views[j], i, j);
                if verdict.rule != ACCEPT {
                    return verdict;
                }
            }
            j += 1;
        }
        i += 1;
    }
    ACCEPTED
}

#[cfg(test)]
mod tests {
    use super::*;

    const SECP: u64 = 0;
    const EVM_MASK: u64 = 1 << SECP;

    /// A level word: a fixed index, hardened or not.
    fn fixed(index: u64, hardened: bool) -> u64 {
        index | if hardened { HARDENED } else { 0 }
    }

    /// A wildcard level word, hardened or not.
    fn wild(hardened: bool) -> u64 {
        WILDCARD | if hardened { HARDENED } else { 0 }
    }

    /// An app: its networks as (coin, mask) pairs, each with the `ok` word 1, and its scopes as (curve, prefixes) pairs, where a prefix
    /// is its level words.
    fn app(networks: &[(u64, u64)], scopes: &[(u64, Vec<Vec<u64>>)]) -> Vec<u64> {
        let flagged: Vec<(u64, u64, u64)> = networks.iter().map(|n| (n.0, n.1, 1)).collect();
        app_with_flags(&flagged, scopes)
    }

    /// An app: its networks as (coin, mask, ok) triples, and its scopes as (curve, prefixes) pairs.
    fn app_with_flags(networks: &[(u64, u64, u64)], scopes: &[(u64, Vec<Vec<u64>>)]) -> Vec<u64> {
        let mut words = vec![networks.len() as u64];
        words.extend(networks.iter().map(|n| n.0));
        words.extend(networks.iter().map(|n| n.1));
        words.extend(networks.iter().map(|n| n.2));
        words.push(scopes.len() as u64);
        words.extend(scopes.iter().map(|s| s.0));
        words.extend(scopes.iter().map(|s| s.1.len() as u64));
        for scope in scopes {
            for prefix in &scope.1 {
                words.push(prefix.len() as u64);
                words.extend(prefix.iter().copied());
            }
        }
        words
    }

    /// m/44'/60'/*'/0/0 and m/44'/60'/0'/0/*, the two prefixes of the EVM app.
    fn evm_scope() -> (u64, Vec<Vec<u64>>) {
        (
            SECP,
            vec![
                vec![fixed(44, true), fixed(60, true), wild(true), fixed(0, false), fixed(0, false)],
                vec![fixed(44, true), fixed(60, true), fixed(0, true), fixed(0, false), wild(false)],
            ],
        )
    }

    #[test]
    fn accepts_a_well_formed_app() {
        assert_eq!(check_manifest(&app(&[(60, EVM_MASK)], &[evm_scope()])).rule, ACCEPT);
    }

    #[test]
    fn refuses_a_prefix_with_no_hardened_level_by_rule_one() {
        let bad = (SECP, vec![vec![fixed(44, false), fixed(60, false)]]);
        let verdict = check_manifest(&app(&[(60, EVM_MASK)], &[bad]));
        assert_eq!(verdict, refused(1, [0, NONE, NONE, NONE]));
    }

    #[test]
    fn reports_the_first_broken_rule_in_order() {
        // Rule 2 (the coin type 61 is not an own coin type) comes before rule 7 (purpose 45 is not listed).
        let bad = (SECP, vec![vec![fixed(45, true), fixed(61, true), wild(true)]]);
        assert_eq!(check_manifest(&app(&[(60, EVM_MASK)], &[bad])).rule, 2);
    }

    #[test]
    fn refuses_a_namespace_with_no_curve_and_a_curve_its_namespace_forbids() {
        assert_eq!(check_manifest(&app(&[(60, 0)], &[evm_scope()])), refused(8, [NONE, 0, NONE, NONE]));
        let slip10 = (1, vec![vec![fixed(44, true), fixed(60, true), fixed(0, true)]]);
        assert_eq!(check_manifest(&app(&[(60, EVM_MASK)], &[slip10])), refused(8, [0, 0, NONE, NONE]));
    }

    #[test]
    fn refuses_a_coin_type_its_namespace_forbids() {
        // A Solana network on Bitcoin's coin type 0, with an ED25519_SLIP10 scope on m/44'/0'/*': Kotlin writes its ok word 0. Rule 9
        // refuses it before rule 8, which the SECP mask would break too, and it names the first network whose ok word is not 1.
        let slip10 = (ED25519_SLIP10, vec![vec![fixed(44, true), fixed(0, true), wild(true)]]);
        let solana_on_zero = app_with_flags(&[(0, 1 << ED25519_SLIP10, 0)], &[slip10]);
        assert_eq!(check_manifest(&solana_on_zero), refused(9, [NONE, 0, NONE, NONE]));
        let second = app_with_flags(&[(60, EVM_MASK, 1), (501, EVM_MASK, 0), (283, EVM_MASK, 0)], &[evm_scope()]);
        assert_eq!(check_manifest(&second), refused(9, [NONE, 1, NONE, NONE]));
        // With every ok word 1 the verdict is the one of the other rules: rule 8 here, and acceptance for a well-formed app.
        assert_eq!(check_manifest(&app_with_flags(&[(60, 0, 1)], &[evm_scope()])), refused(8, [NONE, 0, NONE, NONE]));
        assert_eq!(check_manifest(&app_with_flags(&[(60, EVM_MASK, 1)], &[evm_scope()])).rule, ACCEPT);
        // An ok word other than 0 or 1 is refused too, and so is a truncated app whose ok word is 0.
        assert_eq!(check_manifest(&app_with_flags(&[(60, EVM_MASK, 2)], &[evm_scope()])).rule, 9);
        assert_eq!(check_manifest(&[1, 60, EVM_MASK, 0]).rule, 9);
        assert_eq!(check_manifest(&[1, 60, EVM_MASK, 1]).rule, MALFORMED);
    }

    #[test]
    fn refuses_an_overlap_between_two_apps_unless_they_link() {
        let first = app(&[(60, EVM_MASK)], &[evm_scope()]);
        let second = app(&[(60, EVM_MASK)], &[evm_scope()]);
        let mut words = vec![2, first.len() as u64, second.len() as u64];
        words.extend(first.iter().copied());
        words.extend(second.iter().copied());
        words.push(0);
        assert_eq!(check_shared(&words), refused(5, [0, 1, 0, 0]));
        let mut linked = words[..words.len() - 1].to_vec();
        linked.extend([1, 0, 1]);
        assert_eq!(check_shared(&linked).rule, ACCEPT);
    }

    #[test]
    fn refuses_a_malformed_input() {
        let mut trailing = app(&[(60, EVM_MASK)], &[evm_scope()]);
        trailing.push(0);
        assert_eq!(check_manifest(&trailing).rule, MALFORMED);
        assert_eq!(check_manifest(&[]).rule, MALFORMED);
        assert_eq!(check_shared(&[]).rule, MALFORMED);
    }
}

#[cfg(kani)]
mod proofs {
    use super::*;
    use core::sync::atomic::{AtomicU64, AtomicUsize, Ordering::Relaxed};

    /// The most networks an app has in the bounded proofs. The shipped Ethereum-family app has three networks (Ethereum, Monad testnet
    /// and Ethereum Sepolia), and Solana has three.
    const NETWORKS: usize = 3;
    /// The most key scopes an app has. Each shipped app has one.
    const SCOPES: usize = 2;
    /// The most prefixes a key scope has. Bitcoin has eight: four purposes on two coin types.
    const PREFIXES: usize = 8;
    /// The most levels a prefix has. The longest shipped prefixes have five.
    const LEVELS: usize = 6;
    /// The most steps of a path that the overlap proof builds.
    const STEPS: usize = LEVELS;
    /// Spec 2.2 rule 7, stated again here so that the spec does not read the island's constant.
    const SPEC_PURPOSES: [u64; 4] = [44, 49, 84, 86];

    /// A level as the spec states it: a fixed index, or a wildcard, each with its hardening.
    #[derive(Clone, Copy)]
    enum Level {
        Fixed { index: u32, hardened: bool },
        Wildcard { hardened: bool },
    }

    impl Level {
        fn hardened(self) -> bool {
            match self {
                Level::Fixed { hardened, .. } | Level::Wildcard { hardened } => hardened,
            }
        }

        /// The word of the level in the encoding that the module documents.
        fn word(self) -> u64 {
            match self {
                Level::Fixed { index, hardened } => u64::from(index) | if hardened { HARDENED } else { 0 },
                Level::Wildcard { hardened } => WILDCARD | if hardened { HARDENED } else { 0 },
            }
        }
    }

    /// One step of a path: an index and its hardening.
    #[derive(Clone, Copy)]
    struct Step {
        index: u32,
        hardened: bool,
    }

    #[derive(Clone, Copy)]
    struct Prefix {
        levels: [Level; LEVELS],
        count: usize,
    }

    #[derive(Clone, Copy)]
    struct Scope {
        curve: u64,
        prefixes: [Prefix; PREFIXES],
        count: usize,
    }

    #[derive(Clone, Copy)]
    struct App {
        networks: usize,
        coins: [u64; NETWORKS],
        masks: [u64; NETWORKS],
        scope_count: usize,
        scopes: [Scope; SCOPES],
    }

    fn any_level() -> Level {
        let hardened: bool = kani::any();
        if kani::any() {
            Level::Wildcard { hardened }
        } else {
            Level::Fixed { index: kani::any(), hardened }
        }
    }

    fn any_prefix(levels_max: usize) -> Prefix {
        let mut levels = [Level::Wildcard { hardened: false }; LEVELS];
        let mut i = 0;
        while i < levels_max {
            levels[i] = any_level();
            i += 1;
        }
        let count: usize = kani::any();
        kani::assume(count <= levels_max);
        Prefix { levels, count }
    }

    fn any_scope(prefixes_max: usize, levels_max: usize) -> Scope {
        let mut prefixes = [Prefix { levels: [Level::Wildcard { hardened: false }; LEVELS], count: 0 }; PREFIXES];
        let mut i = 0;
        while i < prefixes_max {
            prefixes[i] = any_prefix(levels_max);
            i += 1;
        }
        let count: usize = kani::any();
        kani::assume(count <= prefixes_max);
        Scope { curve: kani::any(), prefixes, count }
    }

    /// An app with at most `networks_max` networks, `scopes_max` scopes and `prefixes_max` prefixes per scope, and `levels_max` levels
    /// per prefix. Coin types and masks are any values, and a coin type is a 32-bit index as Kotlin encodes it.
    fn any_app(networks_max: usize, scopes_max: usize, prefixes_max: usize, levels_max: usize) -> App {
        let networks: usize = kani::any();
        kani::assume(networks <= networks_max);
        let mut coins = [0u64; NETWORKS];
        let mut masks = [0u64; NETWORKS];
        let mut i = 0;
        while i < networks {
            coins[i] = u64::from(kani::any::<u32>());
            masks[i] = kani::any();
            i += 1;
        }
        let scope_count: usize = kani::any();
        kani::assume(scope_count <= scopes_max);
        let mut scopes = [Scope { curve: 0, prefixes: [Prefix { levels: [Level::Wildcard { hardened: false }; LEVELS], count: 0 }; PREFIXES], count: 0 }; SCOPES];
        let mut s = 0;
        while s < scope_count {
            scopes[s] = any_scope(prefixes_max, levels_max);
            s += 1;
        }
        App { networks, coins, masks, scope_count, scopes }
    }


    /// Spec 2.2 rule 1 to 4 and 7 for one prefix, in the order that the spec checks them: the first broken rule, or None. The text is the
    /// spec's, not the island's: each rule is stated as the condition that the spec gives it.
    fn spec_prefix_rule(coins: &[u64], curve: u64, levels: &[Level]) -> Option<u64> {
        // Rule 1: at least one component is hardened.
        let mut some_hardened = false;
        let mut i = 0;
        while i < levels.len() {
            some_hardened |= levels[i].hardened();
            i += 1;
        }
        if !some_hardened {
            return Some(1);
        }
        // Rule 2: the coin-type level is hardened and equals one of the app's slip44 values.
        let coin_ok = match levels.get(1) {
            Some(Level::Fixed { index, hardened: true }) => {
                let mut found = false;
                let mut c = 0;
                while c < coins.len() {
                    found |= coins[c] == u64::from(*index);
                    c += 1;
                }
                found
            }
            _ => false,
        };
        if !coin_ok {
            return Some(2);
        }
        // Rule 3: a wildcard is allowed only at the account level and below, so not at levels 0 or 1.
        let mut depth = 0;
        while depth < levels.len() && depth < 2 {
            if matches!(levels[depth], Level::Wildcard { .. }) {
                return Some(3);
            }
            depth += 1;
        }
        // Rule 4: ED25519_SLIP10 paths are hardened at every level.
        let mut all_hardened = true;
        i = 0;
        while i < levels.len() {
            all_hardened &= levels[i].hardened();
            i += 1;
        }
        if curve == ED25519_SLIP10 && !all_hardened {
            return Some(4);
        }
        // Rule 7: the purpose level is hardened and is one of 44, 49, 84 or 86.
        let purpose_ok = match levels.first() {
            Some(Level::Fixed { index, hardened: true }) => SPEC_PURPOSES.contains(&u64::from(*index)),
            _ => false,
        };
        if !purpose_ok {
            return Some(7);
        }
        None
    }

    /// Spec 2.2 rule 8: a namespace allows a curve when its entry lists the curve. A curve outside the 64 bits of a mask is never listed.
    fn spec_allows(mask: u64, curve: u64) -> bool {
        (0..64).contains(&curve) && (mask >> curve) & 1 == 1
    }



    /// Whether the levels of a prefix cover a path: the path is at least as long, and each level agrees with its step.
    fn covers(levels: &[Level], path: &[Step]) -> bool {
        if path.len() < levels.len() {
            return false;
        }
        let mut depth = 0;
        while depth < levels.len() {
            let step = path[depth];
            let agrees = match levels[depth] {
                Level::Fixed { index, hardened } => index == step.index && hardened == step.hardened,
                Level::Wildcard { hardened } => hardened == step.hardened,
            };
            if !agrees {
                return false;
            }
            depth += 1;
        }
        true
    }

    /// Spec 2.2 rule 5, stated over the levels of two prefixes: some path starts with both, so the levels agree pairwise where they
    /// overlap, on hardening, and on index when both are fixed.
    fn spec_overlap(a: &[Level], b: &[Level]) -> bool {
        let n = if a.len() < b.len() { a.len() } else { b.len() };
        let mut depth = 0;
        while depth < n {
            let agrees = match (a[depth], b[depth]) {
                (Level::Fixed { index: x, hardened: hx }, Level::Fixed { index: y, hardened: hy }) => hx == hy && x == y,
                (Level::Wildcard { hardened: hx }, Level::Wildcard { hardened: hy }) => hx == hy,
                (Level::Fixed { hardened: hx, .. }, Level::Wildcard { hardened: hy })
                | (Level::Wildcard { hardened: hx }, Level::Fixed { hardened: hy, .. }) => hx == hy,
            };
            if !agrees {
                return false;
            }
            depth += 1;
        }
        true
    }

    /// The levels of prefix `count` of a prefix-count encoding, as words, and their number.
    fn encode_levels(prefix: &Prefix) -> ([u64; LEVELS], usize) {
        let mut words = [0u64; LEVELS];
        let mut i = 0;
        while i < prefix.count {
            words[i] = prefix.levels[i].word();
            i += 1;
        }
        (words, prefix.count)
    }



    /// (c) for rules 1 to 4 and 7 on one prefix at full width: `prefix_rule` gives the first broken rule of the spec, in the spec's order.
    #[kani::proof]
    #[kani::unwind(8)]
    fn prefix_rules_equal_the_spec_for_every_bounded_prefix() {
        let app = any_app(NETWORKS, 0, 0, LEVELS);
        let prefix = any_prefix(LEVELS);
        let curve: u64 = kani::any();
        let coins = &app.coins[..app.networks];
        let (words, len) = encode_levels(&prefix);
        let island = prefix_rule(coins, curve, &words[..len]);
        let spec = spec_prefix_rule(coins, curve, &prefix.levels[..prefix.count]).unwrap_or(ACCEPT);
        assert_eq!(island, spec);
    }

    /// (b) for a prefix that the rules accept: every path it covers takes one of the app's coin types at level 1, and that level is
    /// hardened. Rule 2 makes the prefix two levels long at least, so the path has the level.
    #[kani::proof]
    #[kani::unwind(8)]
    fn an_accepted_prefix_takes_only_its_own_coin_type() {
        let app = any_app(NETWORKS, 0, 0, LEVELS);
        let prefix = any_prefix(LEVELS);
        let curve: u64 = kani::any();
        let coins = &app.coins[..app.networks];
        let (words, len) = encode_levels(&prefix);
        if prefix_rule(coins, curve, &words[..len]) == ACCEPT {
            let path_len: usize = kani::any();
            kani::assume(prefix.count <= path_len && path_len <= STEPS);
            let mut path = [Step { index: 0, hardened: false }; STEPS];
            let mut i = 0;
            while i < STEPS {
                path[i] = Step { index: kani::any(), hardened: kani::any() };
                i += 1;
            }
            kani::assume(covers(&prefix.levels[..prefix.count], &path[..path_len]));
            let coin = path[1];
            assert!(coin.hardened);
            assert!(coins.iter().any(|&c| c == u64::from(coin.index)));
        }
    }

    /// (c) for rule 8 on one network and one key scope: `allows` is the spec's rule for every mask and every curve code.
    #[kani::proof]
    fn allows_equals_the_spec_for_every_mask_and_curve() {
        let mask: u64 = kani::any();
        let curve: u64 = kani::any();
        assert_eq!(allows(mask, curve), spec_allows(mask, curve));
    }

    /// (c) for rule 5 on two prefixes at full width: `overlaps` holds exactly when some path covers both. When it holds, the witness
    /// path takes each level from the prefix that fixes it, and it covers both. When some path covers both, the prefixes overlap.
    #[kani::proof]
    #[kani::unwind(8)]
    fn two_prefixes_overlap_exactly_when_some_path_covers_both() {
        let a = any_prefix(LEVELS);
        let b = any_prefix(LEVELS);
        let (a_words, a_len) = encode_levels(&a);
        let (b_words, b_len) = encode_levels(&b);
        let overlap = overlaps(&a_words[..a_len], &b_words[..b_len]);
        assert_eq!(overlap, spec_overlap(&a.levels[..a.count], &b.levels[..b.count]));
        let wlen = if a.count > b.count { a.count } else { b.count };
        let mut witness = [Step { index: 0, hardened: false }; STEPS];
        let mut d = 0;
        while d < wlen {
            let (level_a, level_b) = (a.levels[d], b.levels[d]);
            witness[d] = if d < a.count {
                match level_a {
                    Level::Fixed { index, hardened } => Step { index, hardened },
                    Level::Wildcard { hardened } => Step { index: match level_b {
                        Level::Fixed { index, .. } if d < b.count => index,
                        _ => 0,
                    }, hardened },
                }
            } else {
                match level_b {
                    Level::Fixed { index, hardened } => Step { index, hardened },
                    Level::Wildcard { hardened } => Step { index: 0, hardened },
                }
            };
            d += 1;
        }
        if overlap {
            assert!(covers(&a.levels[..a.count], &witness[..wlen]));
            assert!(covers(&b.levels[..b.count], &witness[..wlen]));
        }
        let path_len: usize = kani::any();
        kani::assume(wlen <= path_len && path_len <= STEPS);
        let mut path = [Step { index: 0, hardened: false }; STEPS];
        let mut i = 0;
        while i < STEPS {
            path[i] = Step { index: kani::any(), hardened: kani::any() };
            i += 1;
        }
        if covers(&a.levels[..a.count], &path[..path_len]) && covers(&b.levels[..b.count], &path[..path_len]) {
            assert!(overlap);
        }
    }






    /// (d) `check_manifest` panics on no input and indexes nothing out of bounds: any words, up to 6 of them, give a verdict whose rule
    /// the island numbers, 0 to 15. Every loop runs over a count that the words give and that the length bounds.
    #[kani::proof]
    #[kani::unwind(8)]
    fn check_manifest_never_panics_on_any_words() {
        let words: [u64; 6] = kani::any();
        let len: usize = kani::any();
        kani::assume(len <= 6);
        let verdict = check_manifest(&words[..len]);
        assert!(verdict.rule <= MALFORMED);
    }

    /// Two networks of the rule 9 proofs. The loop invariant of `first_unset_flag` says that the `ok` word of each is 1 once the walk has
    /// passed it. A harness gives them any values, so what the harness proves of them holds for every network. With a loop invariant Kani
    /// gives every static any first value, so a harness sets each static it uses.
    static PROBES: [AtomicUsize; 2] = [const { AtomicUsize::new(0) }; 2];

    /// The loop invariant of `first_unset_flag` over its `ok` words `flags`, at network `network`: the `ok` word of each probe network
    /// is 1 if the walk has passed it.
    pub fn set_below(flags: &[u64], network: usize) -> bool {
        let (a, b) = (PROBES[0].load(Relaxed), PROBES[1].load(Relaxed));
        (a >= network || a >= flags.len() || flags[a] == 1) && (b >= network || b >= flags.len() || flags[b] == 1)
    }

    /// Whether `check_key_rules` was called, the words it received, and the verdict it answered.
    static CALLED: AtomicUsize = AtomicUsize::new(0);
    static PASSED: [AtomicUsize; 2] = [const { AtomicUsize::new(0) }; 2];
    static ANSWERED: [AtomicU64; 5] = [const { AtomicU64::new(0) }; 5];

    /// Stands in for `check_key_rules` (rules 1 to 4, 7 and 8): it records the words it receives and answers any verdict, which it
    /// records too.
    fn key_rules_spy(words: &[u64]) -> Verdict {
        CALLED.store(1, Relaxed);
        PASSED[0].store(words.as_ptr() as usize, Relaxed);
        PASSED[1].store(words.len(), Relaxed);
        let verdict = Verdict { rule: kani::any(), at: kani::any() };
        ANSWERED[0].store(verdict.rule, Relaxed);
        let mut i = 0;
        while i < 4 {
            ANSWERED[1 + i].store(verdict.at[i], Relaxed);
            i += 1;
        }
        verdict
    }

    /// Any words the JNI export can pass: any length up to `i32::MAX` (a Java array is no longer), and any values.
    fn any_words() -> &'static [u64] {
        let words = kani::arbitrary::any_slice_ref_unbounded::<u64>();
        kani::assume(words.len() <= i32::MAX as usize);
        words
    }

    /// The index of the `ok` word of network `network` in `words`, as the module documentation lays it out: word 1 + 2n + network for an
    /// app of n networks, when the app has that network and the words hold that word.
    fn ok_word(words: &[u64], network: usize) -> Option<usize> {
        let n = *words.first()?;
        if network as u64 >= n {
            return None;
        }
        let at = n.checked_mul(2)?.checked_add(1)?.checked_add(network as u64)?;
        if at < words.len() as u64 {
            Some(at as usize)
        } else {
            None
        }
    }

    /// Rule 9 comes first, for words of any length: when the words hold an `ok` word other than 1 (here the one of network `flagged`),
    /// `check_manifest` refuses by rule 9 without checking any other rule, at a network no later than `flagged` whose `ok` word is not
    /// 1, and every network before it (the probe, any network) has an `ok` word of 1. So the refusal names the first network whose
    /// namespace does not allow its coin type.
    #[kani::proof]
    #[kani::stub(check_key_rules, key_rules_spy)]
    fn check_manifest_refuses_a_coin_flag_of_zero_first() {
        let words = any_words();
        let probe: usize = kani::any();
        let flagged: usize = kani::any();
        PROBES[0].store(flagged, Relaxed);
        PROBES[1].store(probe, Relaxed);
        CALLED.store(0, Relaxed);
        let Some(at) = ok_word(words, flagged) else { return };
        kani::assume(words[at] != 1);
        let verdict = check_manifest(words);
        assert!(CALLED.load(Relaxed) == 0);
        assert!(verdict.rule == 9 && verdict.at[0] == NONE && verdict.at[2] == NONE && verdict.at[3] == NONE);
        assert!(verdict.at[1] <= flagged as u64);
        let first = verdict.at[1] as usize;
        let first_at = ok_word(words, first);
        assert!(matches!(first_at, Some(i) if words[i] != 1));
        if probe < first {
            assert!(matches!(ok_word(words, probe), Some(i) if words[i] == 1));
        }
    }

    /// Rule 9 changes no other verdict, for words of any length: `check_manifest` answers exactly what rules 1 to 4, 7 and 8
    /// (`check_key_rules`) answer for the same words, unless it refuses by rule 9 at a network whose `ok` word is in the words and is
    /// not 1. So when every `ok` word is 1, the verdict is the one of the rules before rule 9 was added.
    #[kani::proof]
    #[kani::stub(check_key_rules, key_rules_spy)]
    fn rule_nine_changes_nothing_when_every_flag_is_set() {
        let words = any_words();
        PROBES[0].store(kani::any(), Relaxed);
        PROBES[1].store(kani::any(), Relaxed);
        CALLED.store(0, Relaxed);
        let verdict = check_manifest(words);
        if CALLED.load(Relaxed) == 1 {
            assert!(PASSED[0].load(Relaxed) == words.as_ptr() as usize && PASSED[1].load(Relaxed) == words.len());
            assert!(verdict.rule == ANSWERED[0].load(Relaxed));
            let mut i = 0;
            while i < 4 {
                assert!(verdict.at[i] == ANSWERED[1 + i].load(Relaxed));
                i += 1;
            }
        } else {
            assert!(verdict.rule == 9);
            let at = ok_word(words, verdict.at[1] as usize);
            assert!(matches!(at, Some(i) if words[i] != 1));
        }
    }

}

#[cfg(test)]
mod shape_tests {
    use super::*;

    /// A small xorshift generator, so that the cases are the same on every run.
    struct Rng(u64);

    impl Rng {
        fn next(&mut self) -> u64 {
            self.0 ^= self.0 << 13;
            self.0 ^= self.0 >> 7;
            self.0 ^= self.0 << 17;
            self.0
        }

        fn below(&mut self, n: u64) -> u64 {
            self.next() % n
        }
    }

    /// A random app in the layout of the module documentation, within the bounds of the shipped registry plus one.
    fn random_app(rng: &mut Rng) -> Vec<u64> {
        let networks = rng.below(4);
        let mut words = vec![networks];
        for _ in 0..networks {
            words.push(rng.below(1 << 32));
        }
        for _ in 0..networks {
            words.push(rng.below(8));
        }
        for _ in 0..networks {
            words.push(rng.below(2));
        }
        let scopes = rng.below(3);
        words.push(scopes);
        for _ in 0..scopes {
            words.push(rng.below(3));
        }
        let counts: Vec<u64> = (0..scopes).map(|_| rng.below(9)).collect();
        words.extend(counts.iter().copied());
        for &count in &counts {
            for _ in 0..count {
                let levels = rng.below(7);
                words.push(levels);
                for _ in 0..levels {
                    let hardened = rng.below(2) == 1;
                    let mut word = if rng.below(4) == 0 { WILDCARD } else { rng.below(12) };
                    if hardened {
                        word |= HARDENED;
                    }
                    words.push(word);
                }
            }
        }
        words
    }

    #[test]
    fn random_well_formed_apps_always_parse_and_walk_exactly() {
        let mut rng = Rng(0x9E37_79B9_7F4A_7C15);
        for case in 0..20_000 {
            let words = random_app(&mut rng);
            assert!(App::parse(&words).is_ok(), "case {case} does not parse: {words:?}");
            assert_ne!(check_manifest(&words).rule, MALFORMED, "case {case} is malformed: {words:?}");
        }
    }
}


#[cfg(test)]
mod capacity_tests {
    use super::*;

    /// A set of `apps` apps, each with no networks and no key scopes, and no links.
    fn empty_set(apps: usize) -> Vec<u64> {
        let mut words = vec![apps as u64];
        words.extend(std::iter::repeat(2u64).take(apps));
        for _ in 0..apps {
            words.extend([0u64, 0u64]);
        }
        words.push(0);
        words
    }

    #[test]
    fn a_set_holds_the_most_apps_and_refuses_one_more() {
        assert_eq!(check_shared(&empty_set(MAX_APPS)).rule, ACCEPT);
        assert_eq!(check_shared(&empty_set(MAX_APPS + 1)).rule, CAPACITY_APPS);
    }

    #[test]
    fn an_app_refuses_each_limit_with_its_own_verdict() {
        assert_eq!(check_manifest(&[(MAX_NETWORKS + 1) as u64]).rule, CAPACITY_NETWORKS);
        assert_eq!(check_manifest(&[0, (MAX_SCOPES + 1) as u64]).rule, CAPACITY_SCOPES);
        assert_eq!(check_manifest(&[0, 1, 0, (MAX_PREFIXES + 1) as u64]).rule, CAPACITY_PREFIXES);
        let mut levels = vec![0u64, 1, 0, 1, (MAX_LEVELS + 1) as u64];
        levels.extend(std::iter::repeat(1u64).take(MAX_LEVELS + 1));
        assert_eq!(check_manifest(&levels).rule, CAPACITY_LEVELS);
    }
}

#[cfg(test)]
mod stack_tests {
    use super::*;

    #[test]
    fn a_set_of_the_largest_size_fits_a_small_stack_frame() {
        let bytes = std::mem::size_of::<Set<'static>>();
        println!("size_of::<Set>() = {bytes} bytes");
        assert!(bytes < 64 * 1024, "a set takes {bytes} bytes on the stack");
    }
}
