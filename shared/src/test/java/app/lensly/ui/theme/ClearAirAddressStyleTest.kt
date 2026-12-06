package app.lensly.ui.theme

import androidx.compose.ui.unit.sp
import kotlin.test.assertEquals
import org.junit.Test

/** The address style is mono 13.5/20, the same in both apps (the address rule in CLAUDE.md, #1809). */
class ClearAirAddressStyleTest {
    @Test
    fun theSharedAddressStyleIsMonoThirteenAndAHalfOverTwenty() {
        assertEquals(13.5.sp, ClearAirType.address.fontSize)
        assertEquals(20.sp, ClearAirType.address.lineHeight)
    }
}
