package app.lumio.ui.home

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The watchlist header keeps 14 dp between its label and its first action, or stacks the actions under the label (#1777). */
class WatchlistHeaderTest {
    @Test
    fun aLabelWithLessThanFourteenDpBesideItStacks() {
        // The 1.3 frame of 12 rows: "WATCHLIST · 12" is 119 dp and Market Cap starts about 3 dp after it.
        assertTrue(watchlistHeaderStacks(labelWidth = 119.dp, space = 122.dp))
    }

    @Test
    fun aGapJustUnderFourteenDpStacks() {
        assertTrue(watchlistHeaderStacks(labelWidth = 100.dp, space = 113.9.dp))
    }

    @Test
    fun fourteenDpBesideTheLabelStaysOnOneLine() {
        assertFalse(watchlistHeaderStacks(labelWidth = 100.dp, space = 114.dp))
    }
}
