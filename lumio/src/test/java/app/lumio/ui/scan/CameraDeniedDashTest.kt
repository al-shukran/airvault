package app.lumio.ui.scan

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

/** The Camera Denied note draws the dashes of the approved Pair frame p2-35: a 1 dp stroke, 2.5 dp dashes and 2.5 dp gaps. */
class CameraDeniedDashTest {

    @Test
    fun dashesMatchTheApprovedFrame() {
        assertEquals(1.dp, DENIED_DASH_WIDTH)
        assertEquals(2.5.dp, DENIED_DASH_ON)
        assertEquals(2.5.dp, DENIED_DASH_OFF)
    }
}
