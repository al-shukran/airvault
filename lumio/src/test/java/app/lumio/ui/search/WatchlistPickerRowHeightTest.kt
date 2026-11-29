package app.lumio.ui.search

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

/** The designed height of a picker row, as the frames of Add to Watchlist draw it: one line 62 dp, two 73 dp, three 93 dp, and a rank adds 1 dp. */
class WatchlistPickerRowHeightTest {
    @Test
    fun theFramedRowsAreTheirDesignedHeights() {
        assertEquals(62.dp, pickerRowHeight(lines = 1, ranked = true))
        assertEquals(62.dp, pickerRowHeight(lines = 1, ranked = false))
        assertEquals(74.dp, pickerRowHeight(lines = 2, ranked = true))
        assertEquals(73.dp, pickerRowHeight(lines = 2, ranked = false))
        assertEquals(94.dp, pickerRowHeight(lines = 3, ranked = true))
    }

    @Test
    fun eachLineAfterTheThirdAddsTwentyDp() {
        assertEquals(113.dp, pickerRowHeight(lines = 4, ranked = false))
        assertEquals(114.dp, pickerRowHeight(lines = 4, ranked = true))
        assertEquals(133.dp, pickerRowHeight(lines = 5, ranked = false))
    }
}
