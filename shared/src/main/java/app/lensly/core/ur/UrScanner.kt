package app.lensly.core.ur

import app.lensly.core.parse.DecodeClock
import app.lensly.core.parse.ParserLimits
import com.sparrowwallet.hummingbird.ResultType
import com.sparrowwallet.hummingbird.UR
import com.sparrowwallet.hummingbird.URDecoder

private val SEQUENCE_COMPONENT = Regex("""(\d+)-(\d+)""")

/**
 * The most wall-clock time one scan may spend in the decoder before it fails (issue #3727). The decoder reduces each mixed
 * frame against the frames it already holds, so its cost per frame grows with the frames taken, and a crafted animation
 * could hold the decoder for minutes. A scan past this budget without a complete UR is refused.
 */
private const val MAX_SCAN_DECODE_NANOS = 10_000_000_000L

/**
 * The path of a UR part split as the decoder splits it, which drops trailing empty segments, so both read the same frame.
 * A single part reads "ur:<type>/<body>" and a multi-part frame reads "ur:<type>/<sequence>/<body>", with "<index>-<count>"
 * as its sequence.
 */
private fun urComponents(part: String): List<String> = part.substring("ur:".length).split('/').dropLastWhile { it.isEmpty() }

/**
 * The reason a scanned UR part is refused before the decoder sees it, or null when it is within the limits or is not a
 * UR part at all. The decoder builds one index for each part that a UR declares, so a part that declares ten million
 * would exhaust memory before any check fails. Text that is not a UR part is left to the decoder.
 *
 * The index of a frame may be above its count: in BC-UR those frames are fountain parts that mix several fragments, and
 * a scan that starts late or misses frames needs them. Index 0 is refused, as frames count from 1 and the decoder would
 * file it as fragment -1, which no real fragment matches.
 */
internal fun urPartRefusal(part: String): String? {
    if (!part.startsWith("ur:", ignoreCase = true)) return null
    if (part.length > ParserLimits.MAX_UR_PART_CHARS) {
        return "A code is longer than ${ParserLimits.MAX_UR_PART_CHARS} characters."
    }
    // Any other shape is refused, so a trailing slash cannot hide a declared count from this check.
    val components = urComponents(part)
    if (components.size == 2) return null
    if (components.size != 3) return "The code is not a valid UR part."
    val sequence = SEQUENCE_COMPONENT.matchEntire(components[1])?.groupValues ?: return null
    val count = sequence[2].toIntOrNull()
    if (count == null || count > ParserLimits.MAX_UR_PARTS) {
        return "The request has more than ${ParserLimits.MAX_UR_PARTS} parts."
    }
    val index = sequence[1].toIntOrNull()
    if (index == null || index < 1 || count < 1) return "The code is not a valid UR part."
    return null
}

/** The sequence index of a multi-part frame, or null for a single part and for text that is not a frame. */
private fun urSequenceIndex(part: String): Int? {
    if (!part.startsWith("ur:", ignoreCase = true)) return null
    val components = urComponents(part)
    if (components.size != 3) return null
    return SEQUENCE_COMPONENT.matchEntire(components[1])?.groupValues?.get(1)?.toIntOrNull()
}

/**
 * The most distinct frames a scan of a UR that declares [declared] parts takes before it fails. The decoder keeps every
 * fountain part it cannot reduce yet, so frames that never complete the UR would hold memory for as long as they come.
 * Each frame is at most [ParserLimits.MAX_UR_PART_CHARS] characters, so this bounds what the decoder holds. A decoder
 * fed a real fountain stream from a random point, with frames missed, needed at most about three times the declared count
 * (1,024 parts), or 36 frames for 5 parts; the bound leaves room above both.
 */
internal fun maxScanParts(declared: Int): Int = 4 * declared + 64

/**
 * Collects scanned QR payloads, either one single-part UR or the frames of an animated one, until a UR is complete.
 * Input may be upper- or lowercase, since the decoder ignores case.
 */
class UrScanner(private val nanoTime: () -> Long = DecodeClock.nanoTime) {
    private val decoder = URDecoder()

    /** The sequence indexes of the frames taken, each once, so a looping animation does not use up [maxScanParts]. */
    private val indexes = HashSet<Int>()

    /** The time spent in the decoder so far, in nanoseconds. */
    private var decodeNanos = 0L

    /** True once the decoder spent more than [MAX_SCAN_DECODE_NANOS] on this scan without completing the UR. */
    private val timedOut: Boolean
        get() = decoder.result == null && decodeNanos > MAX_SCAN_DECODE_NANOS

    /**
     * True once the scan took [maxScanParts] distinct frames, or spent [MAX_SCAN_DECODE_NANOS] in the decoder, without
     * completing the UR. No frame is taken after that.
     */
    private val exhausted: Boolean
        get() = timedOut || (decoder.result == null && decoder.expectedPartCount > 0 && indexes.size >= maxScanParts(decoder.expectedPartCount))

    /**
     * Feeds one scanned payload. Returns false for anything that is not a valid frame of the current UR, for any frame
     * that breaks the limits of [urPartRefusal], and once the scan has [failed]. A single-part code is refused while an
     * animated one is partly read, so it cannot replace the request being read; the scan goes on.
     */
    fun receive(part: String): Boolean {
        if (urPartRefusal(part) != null || exhausted) return false
        val index = urSequenceIndex(part)
        if (index == null && decoder.expectedPartCount > 0) return false
        val started = nanoTime()
        val accepted = decoder.receivePart(part)
        decodeNanos += nanoTime() - started
        // The frame that takes the scan past its time budget is reported even when the decoder refused it, so the caller
        // reads the refusal in the same call (see [failed]).
        if (!accepted) return timedOut
        if (index != null) indexes += index
        return true
    }

    /** How many distinct parts of the UR have been received so far. */
    val receivedParts: Int
        get() = decoder.receivedPartIndexes.size

    /** How many parts the UR declares, or 0 until a multi-part frame has been read. */
    val expectedParts: Int
        get() = decoder.expectedPartCount

    /** Fraction of the UR received, from 0.0 to 1.0. */
    val progress: Double
        get() = if (result() != null) 1.0 else decoder.estimatedPercentComplete

    /**
     * True once the decoder has failed the UR, for example because the checksum of the joined message does not match, once
     * the scan took [maxScanParts] distinct frames without completing it, or once it spent [MAX_SCAN_DECODE_NANOS] in the
     * decoder without completing it. No part is taken after that.
     */
    val failed: Boolean
        get() = decoder.result?.type == ResultType.FAILURE || exhausted

    /** The complete UR, or null until every fragment has arrived or if decoding failed. */
    fun result(): UR? {
        val result = decoder.result ?: return null
        return if (result.type == ResultType.SUCCESS) result.ur else null
    }
}
