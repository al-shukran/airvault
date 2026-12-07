package app.lensly.core.parse

/** The refusal of a request that the Parser Sandbox could not parse in time, or that did not answer, or answered wrongly. */
const val CANNOT_BE_READ = "This code could not be read safely."

/**
 * The reason shown for a request that a reader or decoder of scanned bytes refused with a text that is not on its chain's closed list of fixed
 * sentences (#2021). A reader builds some of its texts at run time from what it read, so such a text is never shown. A decode that ran past its
 * time budget is shown as [DECODE_TIME_UP] instead, so this sentence is shown only where the data breaks a reader's format or is in a form Lensly
 * does not support, and it is true there.
 */
const val READER_FALLBACK = "This request holds data that is not valid, or that is in a form Lensly does not read."

/**
 * The reason shown for a request whose CBOR, RLP or ABI decode ran past its time budget ([DecodeBudget], wall clock), whatever the cause: the
 * data may be valid (#2021).
 */
const val DECODE_TIME_UP = "Reading this request took longer than Lensly allows."

/**
 * The fixed texts of the CBOR and keypath readers ([app.lensly.core.ur.Cbor] and its keypath reader), which every chain's request reader passes
 * on. Each chain's closed list holds them, so they are shown unchanged (round 4, rule 3).
 */
val CBOR_READER_TEXTS: Set<String> = setOf(
    "trailing bytes after CBOR item",
    "truncated CBOR",
    "unsupported CBOR length encoding",
    "negative integers are not accepted",
    "unsupported CBOR simple value or float",
    "unsupported CBOR type or simple value",
    "derivationPath must be a tag 304 keypath",
    "keypath components are missing",
    "keypath has an invalid component count",
    "path index out of range",
    "path step is missing its hardened flag",
    "keypath depth does not match its components",
    "source fingerprint exceeds 32 bits",
    "payload is not a CBOR map",
    "duplicate map key",
    "CBOR integer exceeds 2^63",
    "CBOR nested deeper than ${ParserLimits.MAX_CBOR_DEPTH}",
    "CBOR integer is not in its shortest form",
    "CBOR map keys are not in strictly increasing order",
    "CBOR text is not valid UTF-8",
)

/**
 * The texts [DecodeBudget] gives when a decode of a request's CBOR, RLP or ABI runs past its time budget, made by [DecodeBudget]'s own code so they
 * cannot drift from it.
 */
private val DECODE_TIME_UP_TEXTS: Set<String> = setOf("CBOR", "RLP", "ABI").map(DecodeBudget::timeUpReason).toSet()

/**
 * The reason shown for a reader's refusal text [readerText]: [DECODE_TIME_UP] when it is exactly a time-up text of [DecodeBudget], the text itself
 * when it is on [closedList], or else [READER_FALLBACK]. A text that is not on the list may hold a value the scan chose, so it never reaches the
 * screen or the history. This is the one place where a reader's text is looked at before it is shown; scripts/ci/check-refusal-echo.sh holds
 * every other refusal to it.
 */
fun shownRefusal(readerText: String?, closedList: Set<String>): String = when {
    readerText != null && readerText in DECODE_TIME_UP_TEXTS -> DECODE_TIME_UP
    else -> readerText?.takeIf { it in closedList } ?: READER_FALLBACK
}
