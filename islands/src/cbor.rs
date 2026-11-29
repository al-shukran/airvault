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
enum Kind {
    Array,
    Map,
    Tag,
}

/// An open container. `left` counts the items still to finish: the elements of an array, the pairs of a map, or the one item of a tag.
#[derive(Clone, Copy)]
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

/// Checks that `bytes` is one canonical CBOR item that fills all of them, and returns [`OK`] or the reason it is refused.
///
/// `max_depth` is the deepest item allowed, counted from the top item at depth 0, and `max_items` the most heads allowed. With
/// `strict_key_order`, map keys must be strictly increasing by the bytewise order of their encodings.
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

/// Opens a container frame. `open` is at most `max_depth`, so the frame fits the stack.
fn push(stack: &mut [Frame], open: &mut usize, frame: Frame) {
    stack[*open] = frame;
    *open += 1;
}

/// Whether `bytes` is well-formed UTF-8 (RFC 3629): no sequence cut short, no overlong form, no surrogate, and nothing above
/// U+10FFFF. It reads one sequence per step from its lead byte, which is simple enough for Kani to unwind. The unit tests compare
/// it with `core::str::from_utf8`.
fn is_utf8(bytes: &[u8]) -> bool {
    let mut i = 0;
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

    /// (c) Bounded: among maps of two keys and two values that are all single-byte unsigned integers (5 bytes), every accepted
    /// map has its first key below its second, so no accepted map has an out-of-order or duplicate key.
    #[kani::proof]
    #[kani::unwind(10)]
    fn accepted_two_pair_maps_have_increasing_keys() {
        let buf: [u8; 5] = kani::any();
        kani::assume(buf[0] == 0xa2);
        for i in 1..5 {
            kani::assume(buf[i] < 24);
        }
        if check(&buf, MAX_DEPTH, 256, true) == OK {
            assert!(buf[1] < buf[3]);
        }
    }

    /// A buffer of up to 16 bytes with its length: the input of the head step lemmas. A head reads at most nine of them.
    fn bounded_input() -> ([u8; 16], usize) {
        let buf: [u8; 16] = kani::any();
        let len: usize = kani::any();
        kani::assume(len <= 16);
        (buf, len)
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

    /// Step lemma, clause (a), for every buffer of up to 16 bytes: an accepted head is the shortest encoding of its value.
    #[kani::proof]
    #[kani::unwind(12)]
    fn head_step_is_its_shortest_encoding() {
        let (buf, len) = bounded_input();
        let bytes = &buf[..len];
        assert!(head_is_shortest_form(bytes, &decode_head(bytes)));
    }

    /// Step lemma, clause (b): an accepted head advances the reader by exactly its encoded length.
    #[kani::proof]
    #[kani::unwind(12)]
    fn head_step_advances_by_its_encoded_length() {
        let (buf, len) = bounded_input();
        assert!(head_advance_is_its_length(&decode_head(&buf[..len])));
    }

    /// Step lemma, clause (c): an accepted head lies inside its buffer.
    #[kani::proof]
    #[kani::unwind(12)]
    fn head_step_stays_in_its_buffer() {
        let (buf, len) = bounded_input();
        let bytes = &buf[..len];
        assert!(head_stays_in_buffer(bytes, &decode_head(bytes)));
    }

    /// Step lemma, clause (d): a refused head is refused with a code that a head can produce.
    #[kani::proof]
    #[kani::unwind(12)]
    fn head_step_refuses_with_a_listed_code() {
        let (buf, len) = bounded_input();
        assert!(head_refusal_is_listed(&decode_head(&buf[..len])));
    }

    /// The stub the walk proof uses for `decode_head`: any result that the head step lemmas allow, kept to the bounds that `check`
    /// relies on. The four `head_step_*` harnesses prove that `decode_head` meets the full contract, which implies these bounds, so
    /// the stub over-approximates `decode_head`.
    fn decode_head_model(bytes: &[u8]) -> Result<Head, u32> {
        if kani::any() {
            let head = Head { major: kani::any(), arg: kani::any(), len: kani::any() };
            kani::assume(head.major < 8);
            kani::assume(head.len >= 1 && head.len <= 9 && head.len <= bytes.len());
            Ok(head)
        } else {
            let code: u32 = kani::any();
            kani::assume(matches!(code, NOT_SHORTEST | INDEFINITE | UNSUPPORTED_TYPE | UINT_TOO_LARGE | TRUNCATED));
            Err(code)
        }
    }

    /// POST-2 for every input of up to four bytes, at the production limits and in both key modes: `check` never panics. Its heads
    /// come from `decode_head_model`, so the walk does not unfold them.
    #[kani::proof]
    #[kani::stub(decode_head, decode_head_model)]
    #[kani::unwind(7)]
    fn check_never_panics_on_up_to_four_bytes() {
        let buf: [u8; 4] = kani::any();
        let len: usize = kani::any();
        kani::assume(len <= 4);
        let strict: bool = kani::any();
        assert!(check(&buf[..len], MAX_DEPTH, 256, strict) <= BAD_ARGUMENT);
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
    /// The input space is enumerated, so this covers every input of those lengths; the Kani harnesses cover the head level for
    /// every length.
    #[test]
    fn check_on_every_input_of_up_to_three_bytes() {
        for len in 0..=3usize {
            for value in 0..(1u32 << (8 * len)) {
                let buf = value.to_le_bytes();
                let strict_code = check(&buf[..len], MAX_DEPTH, 256, true);
                let lenient_code = check(&buf[..len], MAX_DEPTH, 256, false);
                assert!(strict_code <= BAD_ARGUMENT && lenient_code <= BAD_ARGUMENT);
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
