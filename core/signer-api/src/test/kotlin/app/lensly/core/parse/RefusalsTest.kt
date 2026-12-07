package app.lensly.core.parse

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull

/** A clock that moves 2 s at each read, so a budget that reads it runs past its time at its first charge. */
private fun movingClock(): () -> Long {
    var t = 0L
    return { t += 2_000_000_000L; t }
}

/** The names of the request readers that have a time budget: CBOR (every chain's request), RLP (an EVM transaction) and ABI (a call). */
private val BUDGETED_READERS = listOf("CBOR", "RLP", "ABI")

class RefusalsTest {
    /** A decode that ran past its time budget may have read valid data, so it is shown with the time sentence, not the fallback (#2021). */
    @Test
    fun aDecodeThatRunsOutOfTimeIsShownWithTheTimeSentence() {
        for (name in BUDGETED_READERS) {
            val budget = DecodeBudget(name, maxItems = 10, nanoTime = movingClock())

            val text = assertNotNull(budget.charge(), name)

            assertEquals(DECODE_TIME_UP, shownRefusal(text, emptySet()), name)
        }
    }

    /** Every other refusal keeps its own reason: a count above an item limit, a fixed reader sentence and no text are not the time sentence. */
    @Test
    fun noOtherRefusalIsShownWithTheTimeSentence() {
        for (name in BUDGETED_READERS) {
            val budget = DecodeBudget(name, maxItems = 1, nanoTime = { 0L })
            budget.charge()

            val text = assertNotNull(budget.charge(), name)

            assertNotEquals(DECODE_TIME_UP, shownRefusal(text, emptySet()), text)
            assertEquals(READER_FALLBACK, shownRefusal(text, emptySet()), text)
        }
        assertEquals("truncated CBOR", shownRefusal("truncated CBOR", CBOR_READER_TEXTS))
        assertEquals(READER_FALLBACK, shownRefusal("truncated CBOR", emptySet()))
        assertEquals(READER_FALLBACK, shownRefusal(null, CBOR_READER_TEXTS))
    }
}
