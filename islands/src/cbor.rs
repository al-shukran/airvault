//! The canonical CBOR check of the request payloads that Lensly decodes (RFC 8949 section 4.2.1, the core deterministic encoding).
//!
//! `check` accepts exactly the CBOR that Lensly's Kotlin reader (core/signer-api, `Cbor.kt`) reads, and refuses the rest with the
//! first rule an input breaks. Three rules are the canonical ones this island adds to that reader:
//! - every head (initial byte and argument) is the shortest form of its argument (NOT_SHORTEST);
//! - with `strict_key_order`, the keys of every map are strictly increasing by bytewise comparison of their encodings, which also
//!   refuses a duplicate key (KEY_ORDER).
//! The rest is what the reader already refuses: indefinite lengths, negative integers, floats and simple values other than false and
//! true, integers of 2^63 or more, truncated or trailing bytes, text that is not UTF-8, nesting deeper than `max_depth`, and more than
//! `max_items` items (one item per head, as the reader charges its budget).
#![forbid(unsafe_code)]

/// The input is accepted. Every other value is the reason it is refused.
pub const OK: u32 = 0;
/// An argument is not in the shortest form of its size (an argument below 24 written with one extra byte, for example).
pub const NOT_SHORTEST: u32 = 1;
/// With `strict_key_order`, a map key is not strictly greater than the key before it, which includes a duplicate key.
pub const KEY_ORDER: u32 = 2;
/// A negative integer, a float, or a simple value other than false and true.
pub const UNSUPPORTED_TYPE: u32 = 3;
/// An indefinite length (additional information 31).
pub const INDEFINITE: u32 = 4;
/// An argument of 2^63 or more.
pub const UINT_TOO_LARGE: u32 = 5;
/// The input ends inside an item, or a declared length runs past the input.
pub const TRUNCATED: u32 = 6;
/// Bytes follow the one item that the input holds.
pub const TRAILING: u32 = 7;
/// An item is nested deeper than `max_depth`.
pub const DEPTH: u32 = 8;
/// The input holds more than `max_items` items.
pub const ITEMS: u32 = 9;
/// A text string is not valid UTF-8.
pub const BAD_UTF8: u32 = 10;
/// `max_depth` is above [`MAX_DEPTH`], which the fixed stack of `check` cannot hold.
pub const BAD_ARGUMENT: u32 = 11;

/// The deepest nesting `check` accepts as a limit. Its stack has one frame per open container, so it has `MAX_DEPTH + 1` frames.
pub const MAX_DEPTH: u32 = 8;

/// 2^63. An argument at or above it is refused, because the Kotlin reader holds integers in a signed 64-bit value.
const TWO_POW_63: u64 = 1 << 63;

/// One head: the major type (0 to 7), the argument (for major 7, the simple value 20 or 21), and the length of the head in bytes.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Head {
    pub major: u8,
    pub arg: u64,
    pub len: usize,
}

/// The head that starts `bytes`, or the refusal code of the head. The argument must be in its shortest form, and below 2^63.
/// Major 7 is refused unless it is the simple value false (20) or true (21), since no other major 7 item is admitted.
pub fn decode_head(bytes: &[u8]) -> Result<Head, u32> {
    let (&first, rest) = bytes.split_first().ok_or(TRUNCATED)?;
    let major = first >> 5;
    let info = first & 0x1f;
    if major == 7 {
        return match info {
            20 | 21 => Ok(Head { major, arg: u64::from(info), len: 1 }),
            _ => Err(UNSUPPORTED_TYPE),
        };
    }
    let (n, min): (usize, u64) = match info {
        0..=23 => return Ok(Head { major, arg: u64::from(info), len: 1 }),
        24 => (1, 24),
        25 => (2, 1 << 8),
        26 => (4, 1 << 16),
        27 => (8, 1 << 32),
        31 => return Err(INDEFINITE),
        _ => return Err(UNSUPPORTED_TYPE),
    };
    let digits = rest.get(..n).ok_or(TRUNCATED)?;
    let arg = digits.iter().fold(0u64, |acc, &b| (acc << 8) | u64::from(b));
    if arg < min {
        return Err(NOT_SHORTEST);
    }
    if arg >= TWO_POW_63 {
        return Err(UINT_TOO_LARGE);
    }
    Ok(Head { major, arg, len: n + 1 })
}

/// The shortest head of `major` (low three bits) and `arg`, with the number of bytes it uses. For major 7, `arg` is 20 or 21.
#[cfg(any(test, kani))]
pub fn encode_head(major: u8, arg: u64) -> ([u8; 9], usize) {
    let (info, n): (u8, usize) = match arg {
        0..=23 => (arg as u8, 0),
        24..=0xFF => (24, 1),
        0x100..=0xFFFF => (25, 2),
        0x1_0000..=0xFFFF_FFFF => (26, 4),
        _ => (27, 8),
    };
    let mut out = [0u8; 9];
    out[0] = ((major & 7) << 5) | info;
    out[1..1 + n].copy_from_slice(&arg.to_be_bytes()[8 - n..]);
    (out, n + 1)
}

/// The kind of an open container, and what `check` keeps of it while its items are read.
#[derive(Clone, Copy, PartialEq, Eq)]
#[cfg_attr(kani, derive(kani::Arbitrary))]
enum Kind {
    Array,
    Map,
    Tag,
}

/// An open container. `left` counts the items still to finish: the elements of an array, the pairs of a map, or the one item of a tag.
#[derive(Clone, Copy, PartialEq, Eq)]
#[cfg_attr(kani, derive(kani::Arbitrary))]
struct Frame {
    kind: Kind,
    /// Where the container's head starts, which is also where the container starts in the input.
    start: usize,
    left: usize,
    /// A map only: the next item to finish is a key, not a value.
    key_next: bool,
    /// A map only: the span, in the input, of the last key that finished.
    last_key: Option<(usize, usize)>,
}

const NO_FRAME: Frame = Frame { kind: Kind::Tag, start: 0, left: 0, key_next: false, last_key: None };

/// What the walk of `check` keeps between two heads: the open containers, the cursor, the heads read so far, and the limits.
#[derive(Clone, Copy)]
#[cfg_attr(kani, derive(kani::Arbitrary))]
struct State {
    /// The open containers, outermost first. Only the first `open` frames are in use.
    stack: [Frame; MAX_DEPTH as usize + 1],
    open: usize,
    /// Where the next head starts.
    pos: usize,
    /// The heads read so far.
    items: usize,
    max_depth: usize,
    max_items: usize,
    strict_key_order: bool,
}

impl State {
    /// The state before the first head. `max_depth` is at most [`MAX_DEPTH`].
    fn start(max_depth: usize, max_items: usize, strict_key_order: bool) -> State {
        State { stack: [NO_FRAME; MAX_DEPTH as usize + 1], open: 0, pos: 0, items: 0, max_depth, max_items, strict_key_order }
    }
}

/// The result of one step of the walk: the state before the next head, or the code that `check` returns.
enum Step {
    Continue(State),
    Done(u32),
}

/// Checks that `bytes` is one canonical CBOR item that fills all of them, and returns [`OK`] or the reason it is refused.
///
/// `max_depth` is the deepest item allowed, counted from the top item at depth 0, and `max_items` the most heads allowed. With
/// `strict_key_order`, map keys must be strictly increasing by the bytewise order of their encodings.
///
/// It is a loop of [`step`], with no logic of its own, so that each step can be proved for every input (FS-659).
pub fn check(bytes: &[u8], max_depth: u32, max_items: u32, strict_key_order: bool) -> u32 {
    if max_depth > MAX_DEPTH {
        return BAD_ARGUMENT;
    }
    let mut state = State::start(max_depth as usize, max_items as usize, strict_key_order);
    loop {
        match step(bytes, &state, is_utf8, bytes_ge) {
            Step::Continue(next) => state = next,
            Step::Done(code) => return code,
        }
    }
}

/// One step of the walk: reads the head at the cursor, with the content of a byte or text string, and finishes every item that
/// this completes. `utf8` decides whether a text string is UTF-8 and `ge` whether a map key is at or above the key before it;
/// `check` passes [`is_utf8`] and [`bytes_ge`], and the proofs pass any functions, so they hold whatever those two answer.
fn step<'a>(bytes: &'a [u8], state: &State, utf8: impl Fn(&'a [u8]) -> bool, ge: impl Fn(&'a [u8], &'a [u8]) -> bool) -> Step {
    let mut s = *state;
    // The next item starts at `pos` and sits at depth `open`, the number of containers around it.
    s.items += 1;
    if s.items > s.max_items {
        return Step::Done(ITEMS);
    }
    if s.open > s.max_depth {
        return Step::Done(DEPTH);
    }
    let start = s.pos;
    let head = match decode_head(&bytes[s.pos..]) {
        Ok(head) => head,
        Err(code) => return Step::Done(code),
    };
    s.pos += head.len;
    let rest = bytes.len() - s.pos;
    // The span of the item if it is complete now; None when a container opened and its first item comes next.
    let mut finished = match head.major {
        0 => Some((start, s.pos)),
        1 => return Step::Done(UNSUPPORTED_TYPE),
        2 | 3 => {
            if head.arg > rest as u64 {
                return Step::Done(TRUNCATED);
            }
            let end = s.pos + head.arg as usize;
            if head.major == 3 && !utf8(&bytes[s.pos..end]) {
                return Step::Done(BAD_UTF8);
            }
            s.pos = end;
            Some((start, s.pos))
        }
        4 | 5 => {
            // Every element takes at least one byte, and every pair at least two, so a larger count cannot fit.
            let room = if head.major == 4 { rest } else { rest / 2 };
            if head.arg > room as u64 {
                return Step::Done(TRUNCATED);
            }
            if head.arg == 0 {
                Some((start, s.pos))
            } else {
                let kind = if head.major == 4 { Kind::Array } else { Kind::Map };
                push(&mut s.stack, &mut s.open, Frame { kind, start, left: head.arg as usize, key_next: true, last_key: None });
                None
            }
        }
        6 => {
            push(&mut s.stack, &mut s.open, Frame { kind: Kind::Tag, start, left: 1, key_next: false, last_key: None });
            None
        }
        // Major 7 is false (20) or true (21) only, which `decode_head` admits and which have no content.
        _ => Some((start, s.pos)),
    };
    // Each finished item is an element of the open container, a key or a value of a map, or the item of a tag.
    while let Some((item_start, end)) = finished {
        let Some(top) = s.open.checked_sub(1) else {
            return Step::Done(if end == bytes.len() { OK } else { TRAILING });
        };
        let frame = &mut s.stack[top];
        finished = None;
        if frame.kind == Kind::Map && frame.key_next {
            if s.strict_key_order {
                if let Some((ks, ke)) = frame.last_key {
                    if ge(&bytes[ks..ke], &bytes[item_start..end]) {
                        return Step::Done(KEY_ORDER);
                    }
                }
            }
            frame.last_key = Some((item_start, end));
            frame.key_next = false;
        } else {
            frame.left -= 1;
            frame.key_next = true;
            if frame.left == 0 {
                finished = Some((frame.start, end));
                s.open -= 1;
            }
        }
    }
    Step::Continue(s)
}

/// Opens a container frame. `open` is at most `max_depth`, so the frame fits the stack.
fn push(stack: &mut [Frame], open: &mut usize, frame: Frame) {
    stack[*open] = frame;
    *open += 1;
}

/// `a >= b` in the bytewise lexicographic order of RFC 8949 section 4.2.1: the first byte at which they differ decides, and when one
/// is a prefix of the other, the shorter is the lesser.
fn bytes_ge(a: &[u8], b: &[u8]) -> bool {
    let i = common_prefix(a, b);
    if i < a.len() && i < b.len() {
        a[i] > b[i]
    } else {
        a.len() >= b.len()
    }
}

/// A probe index for the loop invariant of `common_prefix` (proofs only). A proof stores any index in it; the invariant then holds
/// at that index, so it holds at every index. It replaces a quantifier, which Kani 0.68 cannot instrument in a loop invariant.
#[cfg(kani)]
static PREFIX_PROBE: core::sync::atomic::AtomicUsize = core::sync::atomic::AtomicUsize::new(0);

/// The loop invariant of `common_prefix` at the probe index: the probe is not below `i`, or `a` and `b` agree there.
#[cfg(kani)]
fn agree_at_probe(a: &[u8], b: &[u8], i: usize) -> bool {
    let j = PREFIX_PROBE.load(core::sync::atomic::Ordering::Relaxed);
    j >= i || a[j] == b[j]
}

/// The length of the longest common prefix of `a` and `b`: the first index at which they differ, or the length of the shorter.
/// It is a loop with a loop invariant under Kani, so `a` and `b` may have any length.
fn common_prefix(a: &[u8], b: &[u8]) -> usize {
    let n = a.len().min(b.len());
    let mut i = 0;
    #[cfg_attr(kani, kani::loop_invariant(i <= n && agree_at_probe(a, b, i)))]
    while i < n && a[i] == b[i] {
        i += 1;
    }
    i
}

/// Whether `bytes` is well-formed UTF-8 (RFC 3629): no sequence cut short, no overlong form, no surrogate, and nothing above
/// U+10FFFF. It reads one sequence per step from its lead byte. Its loop has a loop invariant under Kani, so the text may have any
/// length. The unit tests compare it with `core::str::from_utf8`.
fn is_utf8(bytes: &[u8]) -> bool {
    let mut i = 0;
    #[cfg_attr(kani, kani::loop_invariant(i <= bytes.len()))]
    while i < bytes.len() {
        let (width, lo, hi) = match bytes[i] {
            0x00..=0x7f => (1, 0x00, 0x7f),
            0xc2..=0xdf => (2, 0x80, 0xbf),
            0xe0 => (3, 0xa0, 0xbf),
            0xe1..=0xec | 0xee..=0xef => (3, 0x80, 0xbf),
            0xed => (3, 0x80, 0x9f),
            0xf0 => (4, 0x90, 0xbf),
            0xf1..=0xf3 => (4, 0x80, 0xbf),
            0xf4 => (4, 0x80, 0x8f),
            _ => return false,
        };
        if i + width > bytes.len() {
            return false;
        }
        if width > 1 && !(lo..=hi).contains(&bytes[i + 1]) {
            return false;
        }
        if width > 2 && !(0x80..=0xbf).contains(&bytes[i + 2]) {
            return false;
        }
        if width > 3 && !(0x80..=0xbf).contains(&bytes[i + 3]) {
            return false;
        }
        i += width;
    }
    true
}

#[cfg(kani)]
mod proofs {
    use super::*;
    use core::cell::Cell;

    fn head_input() -> ([u8; 9], usize) {
        let buf: [u8; 9] = kani::any();
        let len: usize = kani::any();
        kani::assume(len <= 9); // the longest head is 9 bytes: every buffer of 0 to 9 bytes
        (buf, len)
    }

    /// (a) No head panics, for every buffer of 0 to 9 bytes.
    #[kani::proof]
    #[kani::unwind(12)]
    fn head_never_panics() {
        let (buf, len) = head_input();
        let _ = decode_head(&buf[..len]);
    }

    /// (a) An accepted head is the shortest encoding of its own major and argument: the bytes it consumed are exactly those.
    #[kani::proof]
    #[kani::unwind(12)]
    fn accepted_head_is_its_shortest_encoding() {
        let (buf, len) = head_input();
        if let Ok(head) = decode_head(&buf[..len]) {
            let (out, n) = encode_head(head.major, head.arg);
            assert_eq!(n, head.len);
            assert_eq!(&out[..n], &buf[..head.len]);
        }
    }

    /// (a) Each (major, argument) the head admits has exactly one accepted encoding, and it decodes back to that value.
    #[kani::proof]
    #[kani::unwind(12)]
    fn each_admitted_value_has_one_encoding() {
        let major: u8 = kani::any();
        kani::assume(major < 7);
        let arg: u64 = kani::any();
        kani::assume(arg < TWO_POW_63);
        let (out, n) = encode_head(major, arg);
        assert_eq!(decode_head(&out[..n]), Ok(Head { major, arg, len: n }));
    }

    /// (a) A head whose argument is below the minimum of its size, which is every non-shortest head, is refused as NOT_SHORTEST.
    #[kani::proof]
    #[kani::unwind(12)]
    fn non_shortest_head_is_refused() {
        let major: u8 = kani::any();
        kani::assume(major < 7);
        let shape: u8 = kani::any();
        kani::assume(shape < 4); // an argument of 1, 2, 4 or 8 bytes
        let n = 1usize << shape;
        let min: u64 = match shape {
            0 => 24,
            1 => 1 << 8,
            2 => 1 << 16,
            _ => 1 << 32,
        };
        let arg: u64 = kani::any();
        kani::assume(arg < min);
        let mut buf = [0u8; 9];
        buf[0] = (major << 5) | (24 + shape);
        buf[1..1 + n].copy_from_slice(&arg.to_be_bytes()[8 - n..]);
        assert_eq!(decode_head(&buf[..1 + n]), Err(NOT_SHORTEST));
    }

    /// (a) Indefinite lengths and the reserved additional information 28 to 31 are refused for every major.
    #[kani::proof]
    #[kani::unwind(12)]
    fn indefinite_and_reserved_heads_are_refused() {
        let first: u8 = kani::any();
        kani::assume((first & 0x1f) >= 28);
        let refused = decode_head(&[first]);
        assert!(refused == Err(INDEFINITE) || refused == Err(UNSUPPORTED_TYPE));
    }

    /// Any input: a slice of any length with any bytes (Kani's unbounded slice).
    fn any_bytes() -> &'static [u8] {
        kani::arbitrary::any_slice_ref_unbounded::<u8>()
    }

    /// Any input that `check` can receive: any bytes, of any length up to `i32::MAX`. The JNI export copies the input from a Java
    /// `byte[]`, whose length is a `jsize` (an `i32`), so no longer input exists. Kani needs a bound: its pointer model keeps the top
    /// bits of an address for the object, so a far larger slice would make `&bytes[pos..]` fail a pointer check that no real slice fails.
    fn any_input() -> &'static [u8] {
        let bytes = any_bytes();
        kani::assume(bytes.len() <= i32::MAX as usize);
        bytes
    }

    /// Clause (a) of the head step lemma: an accepted head is in range and its bytes are its shortest encoding.
    fn head_is_shortest_form(bytes: &[u8], result: &Result<Head, u32>) -> bool {
        match result {
            Ok(head) => {
                head.major < 8
                    && head.arg < TWO_POW_63
                    && head.len <= 9
                    && head.len <= bytes.len()
                    && encode_head(head.major, head.arg).0[..head.len] == bytes[..head.len]
            }
            Err(_) => true,
        }
    }

    /// Clause (b): an accepted head advances the reader by exactly its encoded length.
    fn head_advance_is_its_length(result: &Result<Head, u32>) -> bool {
        match result {
            Ok(head) => encode_head(head.major, head.arg).1 == head.len,
            Err(_) => true,
        }
    }

    /// Clause (c): an accepted head lies inside its buffer, so the step never reads past it.
    fn head_stays_in_buffer(bytes: &[u8], result: &Result<Head, u32>) -> bool {
        match result {
            Ok(head) => head.len <= bytes.len(),
            Err(_) => true,
        }
    }

    /// Clause (d): a refused head is refused with one of the codes that a head can produce.
    fn head_refusal_is_listed(result: &Result<Head, u32>) -> bool {
        match result {
            Ok(_) => true,
            Err(code) => matches!(*code, NOT_SHORTEST | INDEFINITE | UNSUPPORTED_TYPE | UINT_TOO_LARGE | TRUNCATED),
        }
    }

    /// Step lemma, clause (a), for every input of any length: an accepted head is the shortest encoding of its value.
    #[kani::proof]
    #[kani::unwind(12)]
    fn head_step_is_its_shortest_encoding() {
        let bytes = any_bytes();
        assert!(head_is_shortest_form(bytes, &decode_head(bytes)));
    }

    /// Step lemma, clause (b): an accepted head advances the reader by exactly its encoded length.
    #[kani::proof]
    #[kani::unwind(12)]
    fn head_step_advances_by_its_encoded_length() {
        assert!(head_advance_is_its_length(&decode_head(any_bytes())));
    }

    /// Step lemma, clause (c): an accepted head lies inside its buffer.
    #[kani::proof]
    #[kani::unwind(12)]
    fn head_step_stays_in_its_buffer() {
        let bytes = any_bytes();
        assert!(head_stays_in_buffer(bytes, &decode_head(bytes)));
    }

    /// Step lemma, clause (d): a refused head is refused with a code that a head can produce.
    #[kani::proof]
    #[kani::unwind(12)]
    fn head_step_refuses_with_a_listed_code() {
        assert!(head_refusal_is_listed(&decode_head(any_bytes())));
    }

    /// Step lemma, clause (e), for every input of any length: each refusal of a head names the rule that the head breaks.
    #[kani::proof]
    #[kani::unwind(12)]
    fn head_refusal_names_its_condition() {
        let bytes = any_bytes();
        let Err(code) = decode_head(bytes) else { return };
        if bytes.is_empty() {
            assert!(code == TRUNCATED);
            return;
        }
        let (major, info) = (bytes[0] >> 5, bytes[0] & 0x1f);
        let (n, min): (usize, u64) = match info {
            24 => (1, 24),
            25 => (2, 1 << 8),
            26 => (4, 1 << 16),
            27 => (8, 1 << 32),
            _ => (0, 0),
        };
        match code {
            UNSUPPORTED_TYPE => {
                assert!((major == 7 && info != 20 && info != 21) || (major != 7 && (28..=30).contains(&info)));
            }
            INDEFINITE => {
                assert!(major != 7 && info == 31);
            }
            TRUNCATED => {
                assert!(major != 7 && n > 0 && bytes.len() < 1 + n);
            }
            NOT_SHORTEST | UINT_TOO_LARGE => {
                assert!(major != 7 && n > 0 && bytes.len() > n);
                let mut arg = 0u64;
                for &b in &bytes[1..=n] {
                    arg = (arg << 8) | u64::from(b);
                }
                assert!(if code == NOT_SHORTEST { arg < min } else { arg >= min && arg >= TWO_POW_63 });
            }
            _ => panic!("decode_head refused with a code that no head rule names"),
        }
    }

    /// Inv(bytes, s), the inductive invariant of the walk (FS-659): the limits are in range, the cursor is inside the input, and the
    /// open frames are a well-formed stack. Each frame has an item left, starts before the cursor and after the frame around it; a tag
    /// holds one item; a map's last key lies after the map's head and before the cursor, and a map waiting for a value has a key.
    fn inv(bytes: &[u8], s: &State) -> bool {
        if s.max_depth > MAX_DEPTH as usize
            || s.max_items > u32::MAX as usize
            || s.items > s.max_items
            || s.pos > bytes.len()
            || s.open > s.max_depth + 1
        {
            return false;
        }
        if s.open == 0 {
            // Only the state before the first head has no open frame: a step that closes the last frame ends the walk.
            return s.pos == 0 && s.items == 0;
        }
        if s.stack[0].start != 0 {
            return false;
        }
        let mut i = 0;
        while i < s.open {
            let f = s.stack[i];
            if f.left == 0 || f.start >= s.pos || (i > 0 && s.stack[i - 1].start >= f.start) {
                return false;
            }
            let well_formed = match f.kind {
                Kind::Tag => f.left == 1 && f.last_key.is_none(),
                Kind::Array => f.last_key.is_none(),
                Kind::Map => match f.last_key {
                    Some((ks, ke)) => f.start < ks && ks < ke && ke <= s.pos,
                    None => f.key_next,
                },
            };
            if !well_formed {
                return false;
            }
            i += 1;
        }
        true
    }

    /// Any state that meets the invariant on `bytes`.
    fn any_state(bytes: &[u8]) -> State {
        let s: State = kani::any();
        kani::assume(inv(bytes, &s));
        s
    }

    /// The items that the item of `head` holds: the elements of an array, the keys and values of a map, the item of a tag.
    fn children(head: &Head) -> u128 {
        match head.major {
            4 => u128::from(head.arg),
            5 => 2 * u128::from(head.arg),
            6 => 1,
            _ => 0,
        }
    }

    /// (i) The state before the first head meets the invariant.
    #[kani::proof]
    #[kani::unwind(11)]
    fn start_state_meets_the_invariant() {
        let bytes = any_input();
        let max_depth: u32 = kani::any();
        kani::assume(max_depth <= MAX_DEPTH);
        let max_items: u32 = kani::any();
        let s = State::start(max_depth as usize, max_items as usize, kani::any());
        assert!(inv(bytes, &s));
    }

    /// (ii) POST-2 and termination, for every input of any length and every state that meets the invariant: a step never panics,
    /// and a step that goes on keeps the invariant and moves the cursor forward. The text and key predicates answer anything.
    #[kani::proof]
    #[kani::unwind(11)]
    fn step_keeps_the_invariant_and_advances() {
        let bytes = any_input();
        let s = any_state(bytes);
        match step(bytes, &s, |_| kani::any(), |_, _| kani::any()) {
            Step::Continue(next) => {
                assert!(inv(bytes, &next) && next.pos > s.pos);
            }
            Step::Done(code) => {
                assert!(code < BAD_ARGUMENT);
            }
        }
    }

    /// The items a frame still has to finish: the elements of an array, the item of a tag, and for a map two per pair, less the key
    /// when its value comes next.
    fn rem(f: &Frame) -> u128 {
        match f.kind {
            Kind::Map => 2 * f.left as u128 - u128::from(!f.key_next),
            _ => f.left as u128,
        }
    }

    /// Whether a step's result accepts the head it read: it goes on, or it ends the walk with OK or TRAILING.
    fn accepts_its_head(r: &Step) -> bool {
        match r {
            Step::Continue(_) => true,
            Step::Done(code) => *code == OK || *code == TRAILING,
        }
    }

    /// (iii) P2: a step that accepts its head reads exactly the head at the cursor, which `decode_head` accepts (so it is its shortest
    /// encoding), with the content of a byte or text string, and nothing else. It accepts the input only when the cursor is then at
    /// the end of the input, and refuses it as TRAILING only when it is not.
    #[kani::proof]
    #[kani::unwind(11)]
    fn step_reads_one_shortest_head() {
        let bytes = any_input();
        let s = any_state(bytes);
        let r = step(bytes, &s, |_| kani::any(), |_, _| kani::any());
        if !accepts_its_head(&r) {
            return;
        }
        let head = decode_head(&bytes[s.pos..]);
        assert!(head.is_ok());
        let head = head.unwrap();
        assert!(head.major != 1);
        let content = if head.major == 2 || head.major == 3 { u128::from(head.arg) } else { 0 };
        let end = s.pos as u128 + head.len as u128 + content;
        assert!(end <= bytes.len() as u128);
        match r {
            Step::Continue(next) => {
                assert!(next.pos as u128 == end && next.items == s.items + 1);
            }
            Step::Done(OK) => {
                assert!(end == bytes.len() as u128);
            }
            Step::Done(_) => {
                assert!(end != bytes.len() as u128);
            }
        }
    }

    /// (iii) POST-3: a step that accepts its head moves the items left frame by frame. A head that holds items (a tag, or an array or
    /// a map with any) opens one frame, above the unchanged ones, with exactly those items left. Any other head completes an item: the
    /// frames it closes had one item left each, the frame it then reaches has one item fewer, and the frames under it are unchanged.
    /// The walk ends (OK or TRAILING) only when that item closes every open frame. So `need`, the items still to start, moves by
    /// `children(head) − 1` in each step and is 0 exactly when the walk ends.
    #[kani::proof]
    #[kani::unwind(11)]
    fn step_counts_the_items_left() {
        let bytes = any_input();
        let s = any_state(bytes);
        let r = step(bytes, &s, |_| kani::any(), |_, _| kani::any());
        if !accepts_its_head(&r) {
            return;
        }
        let head = decode_head(&bytes[s.pos..]).unwrap();
        let opens = children(&head) > 0;
        let closed_from = match r {
            Step::Continue(next) if opens => {
                assert!(next.open == s.open + 1 && rem(&next.stack[s.open]) == children(&head));
                for i in 0..s.open {
                    assert!(next.stack[i] == s.stack[i]);
                }
                return;
            }
            Step::Continue(next) => {
                assert!(next.open >= 1 && next.open <= s.open);
                let top = next.open - 1;
                for i in 0..top {
                    assert!(next.stack[i] == s.stack[i]);
                }
                let (after, before) = (next.stack[top], s.stack[top]);
                assert!(after.kind == before.kind && after.start == before.start && rem(&after) + 1 == rem(&before));
                next.open
            }
            Step::Done(_) => {
                assert!(!opens);
                0
            }
        };
        for i in closed_from..s.open {
            assert!(rem(&s.stack[i]) == 1);
        }
    }

    /// (iii) P3: in a step, the frames under the top are unchanged, a frame opened by the step starts at its head and has no key, and
    /// a key that finishes is recorded as the span from its head to the cursor. With `strict_key_order`, a key that follows another
    /// key of its map is recorded only after `ge` was asked about exactly the two keys and answered no; when it answers yes, the step
    /// refuses with KEY_ORDER. So, with `bytes_ge`, each key of a map is strictly above the key before it.
    #[kani::proof]
    #[kani::unwind(11)]
    fn step_records_only_increasing_map_keys() {
        let bytes = any_input();
        let s = any_state(bytes);
        let answer: bool = kani::any();
        let asked: Cell<Option<(&[u8], &[u8])>> = Cell::new(None);
        let r = step(bytes, &s, |_| kani::any(), |a, b| {
            asked.set(Some((a, b)));
            answer
        });
        let next = match r {
            Step::Continue(next) => next,
            Step::Done(KEY_ORDER) => {
                assert!(s.strict_key_order && asked.get().is_some() && answer);
                return;
            }
            Step::Done(_) => {
                // A key never ends the walk, since a map has a value after it.
                assert!(asked.get().is_none());
                return;
            }
        };
        assert!(next.open >= 1);
        let top = next.open - 1;
        for i in 0..top {
            assert!(i < s.open && next.stack[i] == s.stack[i]);
        }
        let f = next.stack[top];
        if top >= s.open {
            assert!(top == s.open && f.start == s.pos && f.last_key.is_none() && asked.get().is_none());
            return;
        }
        let before = s.stack[top];
        assert!(f.kind == before.kind && f.start == before.start);
        if f.last_key == before.last_key {
            assert!(asked.get().is_none());
            return;
        }
        assert!(f.kind == Kind::Map && before.key_next && !f.key_next);
        let (ks, ke) = f.last_key.unwrap();
        // The key is the item that the step finished last: the head it read, or the outermost frame it closed.
        let key_start = if next.open < s.open { s.stack[next.open].start } else { s.pos };
        assert!(ks == key_start && ke == next.pos);
        match (s.strict_key_order, before.last_key) {
            (true, Some((ps, pe))) => {
                let (a, b) = asked.get().unwrap();
                assert!(core::ptr::eq(a, &bytes[ps..pe]) && core::ptr::eq(b, &bytes[ks..ke]) && !answer);
            }
            _ => {
                assert!(asked.get().is_none());
            }
        }
    }

    /// (iv) P4: a step refuses only for the rule that its code names, and accepts a text string only after `utf8` was asked about
    /// exactly its content and answered yes. The codes of a head are those of `decode_head`, which `head_refusal_names_its_condition`
    /// ties to their rules; BAD_ARGUMENT comes only from `check`.
    #[kani::proof]
    #[kani::unwind(11)]
    fn step_refuses_only_for_the_named_condition() {
        let bytes = any_input();
        let s = any_state(bytes);
        let (utf8_answer, ge_answer): (bool, bool) = (kani::any(), kani::any());
        let text: Cell<Option<&[u8]>> = Cell::new(None);
        let compared = Cell::new(false);
        let r = step(
            bytes,
            &s,
            |t| {
                text.set(Some(t));
                utf8_answer
            },
            |_, _| {
                compared.set(true);
                ge_answer
            },
        );
        let code = match r {
            Step::Done(ITEMS) => {
                assert!(s.items >= s.max_items);
                return;
            }
            Step::Done(DEPTH) => {
                assert!(s.items < s.max_items && s.open > s.max_depth);
                return;
            }
            Step::Done(code) => code,
            Step::Continue(_) => OK,
        };
        assert!(s.items < s.max_items && s.open <= s.max_depth);
        let head = decode_head(&bytes[s.pos..]);
        let head = match head {
            Err(refusal) => {
                assert!(code == refusal);
                return;
            }
            Ok(head) => head,
        };
        let rest = (bytes.len() - s.pos - head.len) as u64;
        // The content of a byte or text string, when it fits.
        let content = (head.arg <= rest).then(|| &bytes[s.pos + head.len..s.pos + head.len + head.arg as usize]);
        match code {
            UNSUPPORTED_TYPE => {
                assert!(head.major == 1);
            }
            TRUNCATED => assert!(match head.major {
                2..=4 => head.arg > rest,
                5 => head.arg > rest / 2,
                _ => false,
            }),
            BAD_UTF8 => {
                assert!(head.major == 3 && !utf8_answer);
                assert!(core::ptr::eq(text.get().unwrap(), content.unwrap()));
            }
            KEY_ORDER => {
                assert!(s.strict_key_order && compared.get() && ge_answer);
            }
            OK | TRAILING => {
                if head.major == 3 {
                    assert!(utf8_answer && core::ptr::eq(text.get().unwrap(), content.unwrap()));
                }
            }
            _ => panic!("a step refused with a code that names no rule it checks"),
        }
    }

    /// The key comparison, for keys of any length: `common_prefix` returns the first index at which `a` and `b` differ, or the length
    /// of the shorter. Every index below it holds equal bytes: the proof stores any index in the probe of the loop invariant and
    /// asserts it there. `bytes_ge` decides by that index, which is the bytewise lexicographic order.
    #[kani::proof]
    fn common_prefix_is_the_first_difference() {
        let a = any_bytes();
        let b = any_bytes();
        let j: usize = kani::any();
        PREFIX_PROBE.store(j, core::sync::atomic::Ordering::Relaxed);
        let i = common_prefix(a, b);
        let n = a.len().min(b.len());
        assert!(i <= n);
        assert!(i == n || a[i] != b[i]);
        if j < i {
            assert!(a[j] == b[j]);
        }
    }

    /// `bytes_ge` never panics on keys of any length.
    #[kani::proof]
    fn bytes_ge_never_panics_on_any_length() {
        let _ = bytes_ge(any_bytes(), any_bytes());
    }

    /// `is_utf8` never panics on a text string of any length.
    #[kani::proof]
    fn is_utf8_never_panics_on_any_length() {
        let _ = is_utf8(any_bytes());
    }

    /// The text predicate of the equivalence proof: any fixed function will do, since both walks call it on the same strings. This
    /// one (ASCII) is cheap for Kani and answers both ways.
    fn utf8_unrolled(bytes: &[u8]) -> bool {
        bytes.iter().all(|&b| b < 0x80)
    }

    /// The key predicate of the equivalence proof: the order of `[u8]`, which the reference walk uses.
    fn slice_ge(a: &[u8], b: &[u8]) -> bool {
        a >= b
    }

    /// The step walk returns what the walk before it returned (`reference::check`), for every input of up to three bytes, every
    /// `max_depth` and `max_items`, and both key modes. The text and key predicates are stubbed by fixed functions, since the loop
    /// invariants of `is_utf8` and `common_prefix` make each of their calls answer independently under Kani.
    #[kani::proof]
    #[kani::stub(is_utf8, utf8_unrolled)]
    #[kani::stub(bytes_ge, slice_ge)]
    #[kani::unwind(6)]
    fn step_walk_matches_the_reference_check_on_up_to_three_bytes() {
        let buf: [u8; 3] = kani::any();
        let len: usize = kani::any();
        kani::assume(len <= 3);
        let (max_depth, max_items, strict): (u32, u32, bool) = (kani::any(), kani::any(), kani::any());
        let bytes = &buf[..len];
        assert!(check(bytes, max_depth, max_items, strict) == reference::check(bytes, max_depth, max_items, strict));
    }
}

/// The walk of `check` before it was split into steps, kept unchanged as the reference that the step walk is compared with.
#[cfg(any(test, kani))]
mod reference {
    use super::*;
pub fn check(bytes: &[u8], max_depth: u32, max_items: u32, strict_key_order: bool) -> u32 {
    if max_depth > MAX_DEPTH {
        return BAD_ARGUMENT;
    }
    let max_depth = max_depth as usize;
    let max_items = max_items as usize;
    let mut stack = [NO_FRAME; MAX_DEPTH as usize + 1];
    let mut open = 0usize;
    let mut pos = 0usize;
    let mut items = 0usize;
    loop {
        // The next item starts at `pos` and sits at depth `open`, the number of containers around it.
        items += 1;
        if items > max_items {
            return ITEMS;
        }
        if open > max_depth {
            return DEPTH;
        }
        let start = pos;
        let head = match decode_head(&bytes[pos..]) {
            Ok(head) => head,
            Err(code) => return code,
        };
        pos += head.len;
        let rest = bytes.len() - pos;
        // The span of the item if it is complete now; None when a container opened and its first item comes next.
        let mut finished = match head.major {
            0 => Some((start, pos)),
            1 => return UNSUPPORTED_TYPE,
            2 | 3 => {
                if head.arg > rest as u64 {
                    return TRUNCATED;
                }
                let end = pos + head.arg as usize;
                if head.major == 3 && !is_utf8(&bytes[pos..end]) {
                    return BAD_UTF8;
                }
                pos = end;
                Some((start, pos))
            }
            4 | 5 => {
                // Every element takes at least one byte, and every pair at least two, so a larger count cannot fit.
                let room = if head.major == 4 { rest } else { rest / 2 };
                if head.arg > room as u64 {
                    return TRUNCATED;
                }
                if head.arg == 0 {
                    Some((start, pos))
                } else {
                    let kind = if head.major == 4 { Kind::Array } else { Kind::Map };
                    push(&mut stack, &mut open, Frame { kind, start, left: head.arg as usize, key_next: true, last_key: None });
                    None
                }
            }
            6 => {
                push(&mut stack, &mut open, Frame { kind: Kind::Tag, start, left: 1, key_next: false, last_key: None });
                None
            }
            // Major 7 is false (20) or true (21) only, which `decode_head` admits and which have no content.
            _ => Some((start, pos)),
        };
        // Each finished item is an element of the open container, a key or a value of a map, or the item of a tag.
        while let Some((s, e)) = finished {
            let Some(top) = open.checked_sub(1) else {
                return if e == bytes.len() { OK } else { TRAILING };
            };
            let frame = &mut stack[top];
            finished = None;
            if frame.kind == Kind::Map && frame.key_next {
                if strict_key_order {
                    if let Some((ks, ke)) = frame.last_key {
                        if bytes[ks..ke] >= bytes[s..e] {
                            return KEY_ORDER;
                        }
                    }
                }
                frame.last_key = Some((s, e));
                frame.key_next = false;
            } else {
                frame.left -= 1;
                frame.key_next = true;
                if frame.left == 0 {
                    finished = Some((frame.start, e));
                    open -= 1;
                }
            }
        }
    }
}
}

#[cfg(test)]
mod tests {
    use super::*;

    fn bytes(hex: &str) -> Vec<u8> {
        (0..hex.len()).step_by(2).map(|i| u8::from_str_radix(&hex[i..i + 2], 16).unwrap()).collect()
    }

    fn strict(hex: &str) -> u32 {
        check(&bytes(hex), MAX_DEPTH, 256, true)
    }

    fn lenient(hex: &str) -> u32 {
        check(&bytes(hex), MAX_DEPTH, 256, false)
    }

    /// Keystone's sol-sign-request, the first of its two test vectors (ur-registry-sol, SolSignRequest.test.ts).
    const KEYSTONE_SOL_REQUEST: &str = "a501d825509b1deb4d3b7d4bad9bdd2b0d7b3dcb6d02589601000103c8d842a2f17fd7aab608ce2ea535a6e958dffa20caf669b347b911c4171965530f957620b228bae2b94c82ddd4c093983a67365555b737ec7ddc1117e61c72e0000000000000000000000000000000000000000000000000000000000000000010295cc2f1f39f3604718496ea00676d6a72ec66ad09d926e3ece34f565f18d201020200010c0200000000e1f5050000000003d90130a20188182cf51901f5f500f500f5021a123456780568736f6c666c6172650601";

    /// Keystone's sol-sign-request, the second of its two test vectors: the same request with signType 2.
    const KEYSTONE_SOL_REQUEST_SIGN_TYPE_2: &str = "a501d825509b1deb4d3b7d4bad9bdd2b0d7b3dcb6d02589601000103c8d842a2f17fd7aab608ce2ea535a6e958dffa20caf669b347b911c4171965530f957620b228bae2b94c82ddd4c093983a67365555b737ec7ddc1117e61c72e0000000000000000000000000000000000000000000000000000000000000000010295cc2f1f39f3604718496ea00676d6a72ec66ad09d926e3ece34f565f18d201020200010c0200000000e1f5050000000003d90130a20188182cf51901f5f500f500f5021a123456780568736f6c666c6172650602";

    /// Keystone's eth-sign-request with an origin (the repo's keystone/eth-sign-request-origin.txt), decoded from its UR.
    const KEYSTONE_ETH_REQUEST_ORIGIN: &str = "a601d825509b1deb4d3b7d4bad9bdd2b0d7b3dcb6d02584bf849808609184e72a00082271094000000000000000000000000000000000000000080a47f74657374320000000000000000000000000000000000000000000000000000006000578080800301040105d90130a2018a182cf501f501f500f401f4021a1234567807686d6574616d61736b";

    /// Keystone's eth-sign-request without an origin (the repo's keystone/eth-sign-request-no-origin.txt).
    const KEYSTONE_ETH_REQUEST_NO_ORIGIN: &str = "a501d825509b1deb4d3b7d4bad9bdd2b0d7b3dcb6d02584bf849808609184e72a00082271094000000000000000000000000000000000000000080a47f74657374320000000000000000000000000000000000000000000000000000006000578080800301040105d90130a2018a182cf501f501f500f401f4021a12345678";

    #[test]
    fn keystone_requests_are_accepted_in_both_key_modes() {
        for hex in [KEYSTONE_SOL_REQUEST, KEYSTONE_SOL_REQUEST_SIGN_TYPE_2, KEYSTONE_ETH_REQUEST_ORIGIN, KEYSTONE_ETH_REQUEST_NO_ORIGIN] {
            assert_eq!(strict(hex), OK, "{hex}");
            assert_eq!(lenient(hex), OK, "{hex}");
        }
    }

    /// #1806: the decoder accepted the argument 5 written as 0x18 0x05 (two bytes for a value below 24).
    #[test]
    fn non_shortest_arguments_are_refused_in_every_size() {
        assert_eq!(decode_head(&[0x18, 0x05]), Err(NOT_SHORTEST));
        assert_eq!(strict("1805"), NOT_SHORTEST);
        assert_eq!(strict("190005"), NOT_SHORTEST);
        assert_eq!(strict("1a00000005"), NOT_SHORTEST);
        assert_eq!(strict("1b0000000000000005"), NOT_SHORTEST);
        assert_eq!(lenient("1805"), NOT_SHORTEST, "shortest form is required in both modes");
        assert_eq!(strict("1817"), NOT_SHORTEST, "23 has the direct form only");
        assert_eq!(strict("1818"), OK, "24 is the shortest one-byte argument");
    }

    #[test]
    fn non_shortest_lengths_and_nested_arguments_are_refused() {
        assert_eq!(strict("9800"), NOT_SHORTEST, "an array of 0 with a one-byte count");
        assert_eq!(strict("5800"), NOT_SHORTEST, "a byte string of 0 with a one-byte length");
        assert_eq!(strict("d80100"), NOT_SHORTEST, "tag 1 with a one-byte tag number");
        assert_eq!(strict("811805"), NOT_SHORTEST, "an element with a non-shortest argument");
    }

    /// #1806: a map whose keys are out of order, or repeated, is accepted by the Kotlin reader; the canonical check refuses it.
    #[test]
    fn map_keys_must_strictly_increase_by_encoded_bytes() {
        assert_eq!(strict("a202000100"), KEY_ORDER, "{{2: 0, 1: 0}}");
        assert_eq!(lenient("a202000100"), OK, "the reader alone accepts the order");
        assert_eq!(strict("a201000100"), KEY_ORDER, "{{1: 0, 1: 0}}: a duplicate key");
        assert_eq!(strict("a101a202000100"), KEY_ORDER, "the same disorder inside a nested map");
        assert_eq!(strict("a201000200"), OK, "{{1: 0, 2: 0}}");
    }

    /// RFC 8949 section 4.2.1 orders keys by their encodings. A text key of one byte ("b") sorts before one of two ("aa").
    #[test]
    fn map_keys_compare_by_their_encodings() {
        assert_eq!(strict("a261620162616102"), OK, "{{\"b\": 1, \"aa\": 2}}");
        assert_eq!(strict("a262616101616202"), KEY_ORDER, "{{\"aa\": 1, \"b\": 2}}");
        assert_eq!(strict("a20100181800"), OK, "{{1: 0, 24: 0}}: the encoding 01 sorts before 18 18");
        assert_eq!(strict("a21818000100"), KEY_ORDER, "{{24: 0, 1: 0}}: the encoding 18 18 sorts after 01");
    }

    /// `is_utf8` agrees with `core::str::from_utf8` on every sequence of up to three bytes, and on every lead byte followed by
    /// three boundary values of the table.
    #[test]
    fn utf8_check_agrees_with_the_standard_library() {
        let std_ok = |s: &[u8]| core::str::from_utf8(s).is_ok();
        for a in 0..=255u8 {
            assert_eq!(is_utf8(&[a]), std_ok(&[a]), "{a:#x}");
            for b in 0..=255u8 {
                assert_eq!(is_utf8(&[a, b]), std_ok(&[a, b]), "{a:#x} {b:#x}");
                for c in 0..=255u8 {
                    assert_eq!(is_utf8(&[a, b, c]), std_ok(&[a, b, c]), "{a:#x} {b:#x} {c:#x}");
                }
            }
        }
        const EDGE: [u8; 13] = [0x00, 0x7f, 0x80, 0x8f, 0x90, 0x9f, 0xa0, 0xbf, 0xc0, 0xc2, 0xf4, 0xf5, 0xff];
        for a in 0..=255u8 {
            for b in EDGE {
                for c in EDGE {
                    for d in EDGE {
                        let s = [a, b, c, d];
                        assert_eq!(is_utf8(&s), std_ok(&s), "{s:?}");
                    }
                }
            }
        }
    }

    /// Every input of up to three bytes, at the production limits and in both key modes: `check` returns a code and does not panic.
    /// Strict acceptance implies lenient acceptance, and an accepted item of up to two bytes followed by any byte is trailing.
    /// The step walk returns what the reference walk returns. The input space is enumerated, so this covers every input of those
    /// lengths; the Kani harnesses cover every length.
    #[test]
    fn check_on_every_input_of_up_to_three_bytes() {
        for len in 0..=3usize {
            for value in 0..(1u32 << (8 * len)) {
                let buf = value.to_le_bytes();
                let strict_code = check(&buf[..len], MAX_DEPTH, 256, true);
                let lenient_code = check(&buf[..len], MAX_DEPTH, 256, false);
                assert!(strict_code <= BAD_ARGUMENT && lenient_code <= BAD_ARGUMENT);
                assert_eq!(strict_code, reference::check(&buf[..len], MAX_DEPTH, 256, true), "{buf:?}");
                assert_eq!(lenient_code, reference::check(&buf[..len], MAX_DEPTH, 256, false), "{buf:?}");
                if strict_code == OK {
                    assert_eq!(lenient_code, OK, "{buf:?}");
                    if len < 3 {
                        for extra in 0..=255u8 {
                            let mut longer = buf[..len].to_vec();
                            longer.push(extra);
                            assert_eq!(check(&longer, MAX_DEPTH, 256, true), TRAILING, "{longer:?}");
                        }
                    }
                }
            }
        }
    }

    /// The step walk returns what the reference walk returns on longer inputs: every Keystone vector with each byte replaced by a
    /// few values and cut at every length, and pseudo-random inputs built from heads, at several limits and in both key modes.
    #[test]
    fn step_walk_matches_the_reference_check_on_longer_inputs() {
        let same = |input: &[u8]| {
            for (max_depth, max_items) in [(MAX_DEPTH, 256), (2, 256), (MAX_DEPTH, 5), (9, 256)] {
                for strict_key_order in [true, false] {
                    let code = check(input, max_depth, max_items, strict_key_order);
                    assert_eq!(code, reference::check(input, max_depth, max_items, strict_key_order), "{input:?}");
                }
            }
        };
        for hex in [KEYSTONE_SOL_REQUEST, KEYSTONE_SOL_REQUEST_SIGN_TYPE_2, KEYSTONE_ETH_REQUEST_ORIGIN, KEYSTONE_ETH_REQUEST_NO_ORIGIN] {
            let vector = bytes(hex);
            for cut in 0..=vector.len() {
                same(&vector[..cut]);
            }
            for i in 0..vector.len() {
                for value in [0x00, 0x01, 0x17, 0x18, 0x19, 0x40, 0x5f, 0x61, 0x7f, 0x80, 0xa1, 0xc0, 0xd8, 0xf5, 0xf6, 0xff] {
                    let mut changed = vector.clone();
                    changed[i] = value;
                    same(&changed);
                }
            }
        }
        // xorshift64: a fixed seed, so every run checks the same inputs.
        let mut seed = 0x9e37_79b9_7f4a_7c15u64;
        let mut next = move || {
            seed ^= seed << 13;
            seed ^= seed >> 7;
            seed ^= seed << 17;
            seed
        };
        const FIRST_BYTES: [u8; 16] = [0x00, 0x05, 0x18, 0x41, 0x43, 0x61, 0x62, 0x80, 0x82, 0xa1, 0xa2, 0xa3, 0xc1, 0xd8, 0xf4, 0xf5];
        for _ in 0..200_000 {
            let len = (next() % 24) as usize;
            let input: Vec<u8> = (0..len)
                .map(|_| {
                    let r = next();
                    if r % 4 == 0 { r as u8 >> 3 } else { FIRST_BYTES[(r >> 8) as usize % FIRST_BYTES.len()] }
                })
                .collect();
            same(&input);
        }
    }

    #[test]
    fn shortest_heads_are_encoded_as_the_decoder_reads_them() {
        assert_eq!(encode_head(4, 1000), ([0x99, 0x03, 0xe8, 0, 0, 0, 0, 0, 0], 3));
        assert_eq!(encode_head(7, 20), ([0xf4, 0, 0, 0, 0, 0, 0, 0, 0], 1));
        assert_eq!(decode_head(&[0x99, 0x03, 0xe8]), Ok(Head { major: 4, arg: 1000, len: 3 }));
    }

    #[test]
    fn unsupported_and_malformed_items_are_refused() {
        assert_eq!(strict("20"), UNSUPPORTED_TYPE, "a negative integer");
        assert_eq!(strict("f90000"), UNSUPPORTED_TYPE, "a half-precision float");
        assert_eq!(strict("f6"), UNSUPPORTED_TYPE, "null");
        assert_eq!(strict("f5"), OK, "true");
        assert_eq!(strict("f4"), OK, "false");
        assert_eq!(strict("9f00ff"), INDEFINITE, "an indefinite-length array");
        assert_eq!(strict("7f61617fff"), INDEFINITE, "an indefinite-length text string");
        assert_eq!(strict("1c"), UNSUPPORTED_TYPE, "reserved additional information 28");
        assert_eq!(strict("1b8000000000000000"), UINT_TOO_LARGE, "an integer of 2^63");
        assert_eq!(strict("61ff"), BAD_UTF8);
        assert_eq!(strict("0000"), TRAILING);
        assert_eq!(strict("19"), TRUNCATED, "a head cut short");
        assert_eq!(strict("5805"), NOT_SHORTEST, "a length of 5 written with a one-byte argument");
        assert_eq!(strict("5818aa"), TRUNCATED, "a byte string longer than the input");
        assert_eq!(strict("9affffffff00"), TRUNCATED, "an array count past the input");
        assert_eq!(strict(""), TRUNCATED);
    }

    #[test]
    fn depth_and_item_limits_are_exact() {
        assert_eq!(strict(&format!("{}00", "81".repeat(8))), OK, "eight arrays put the leaf at depth 8");
        assert_eq!(strict(&format!("{}00", "81".repeat(9))), DEPTH, "nine arrays put the leaf at depth 9");
        assert_eq!(check(&[0xf5], 9, 256, true), BAD_ARGUMENT);

        let mut array = vec![0x98, 0xff];
        array.extend(std::iter::repeat(0).take(255));
        assert_eq!(check(&array, MAX_DEPTH, 256, true), OK, "256 heads with the limit of 256");
        assert_eq!(check(&array, MAX_DEPTH, 255, true), ITEMS, "256 heads with the limit of 255");
    }

    #[test]
    fn tags_and_their_items_are_checked() {
        assert_eq!(strict("d82500"), OK, "tag 37 on 0");
        assert_eq!(strict("d8250100"), TRAILING, "tag 37 on 1, and a byte more after it");
        assert_eq!(strict("d825"), TRUNCATED, "a tag without its item");
    }
}
