package app.lumio.ui.send

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The Bitcoin fee stops: Slow is half the suggested rate rounded down and never below one sat/vB, so it exceeds half the suggestion only where that floor applies.
 */
class FeeRateSheetTest {

    @Test
    fun slowRoundsHalfTheSuggestedRateDown() {
        assertEquals(1.0, stopRate(3.0, FeeStop.Slow), 0.0)
        assertEquals(3.0, stopRate(7.0, FeeStop.Slow), 0.0)
        assertEquals(5.0, stopRate(10.0, FeeStop.Slow), 0.0)
    }

    @Test
    fun slowIsNeverBelowOneSatPerVb() {
        assertEquals(1.0, stopRate(1.0, FeeStop.Slow), 0.0)
    }

    @Test
    fun normalAndFastStayAsTheSuggestedRateAndItsDouble() {
        assertEquals(3.0, stopRate(3.0, FeeStop.Normal), 0.0)
        assertEquals(6.0, stopRate(3.0, FeeStop.Fast), 0.0)
    }

    @Test
    fun noStopExceedsTheFieldLimitOfOneThousandSatPerVb() {
        // #3133: a suggestion above 500 sat/vB doubled would pass the 1,000 sat/vB the field accepts.
        assertEquals(1000.0, stopRate(600.0, FeeStop.Fast), 0.0)
        assertEquals(1000.0, stopRate(1000.0, FeeStop.Fast), 0.0)
        assertEquals(1000.0, stopRate(1000.0, FeeStop.Normal), 0.0)
    }
}
