package app.lumio.data.tx

import kotlin.test.assertEquals
import org.junit.Test

class TxTimeTest {
    /** The largest whole seconds whose milliseconds fit in a Long are multiplied; any other value is the observed time. */
    @Test
    fun aTimeThatFitsIsMultipliedAndOneThatDoesNotFitIsTheObservedTime() {
        val observed = 42L
        assertEquals(Long.MAX_VALUE / 1_000L * 1_000L, millisOf(Long.MAX_VALUE / 1_000L, observed))
        assertEquals(observed, millisOf(Long.MAX_VALUE / 1_000L + 1, observed))
        assertEquals(observed, millisOf(Long.MAX_VALUE, observed))
        assertEquals(observed, millisOf(Long.MIN_VALUE, observed))
        assertEquals(-1_000L, millisOf(-1L, observed))
    }
}
