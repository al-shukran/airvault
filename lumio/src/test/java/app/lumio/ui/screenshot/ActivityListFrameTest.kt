package app.lumio.ui.screenshot

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The activity list keeps the approved frame's vertical measures: 62 dp rows, and a 36 dp day heading between two rows. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ActivityListFrameTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun aDayHeadingBetweenTwoRowsIsThirtySixDp() {
        compose.setContent {
            val outer = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(outer.density, fontScale = 1f)) {
                LumenTheme { ClearAirTheme { Box(modifier = Modifier.size(width = 360.dp, height = 740.dp)) { ActivitySample() } } }
            }
        }
        val call = compose.onNodeWithText("Contract Call", useUnmergedTree = true).getBoundsInRoot().top
        val received = compose.onAllNodesWithText("Received", useUnmergedTree = true)[0].getBoundsInRoot().top
        // The frame's Opt-In row, which the app titles Sent: the second Sent of the list.
        val next = compose.onAllNodesWithText("Sent", useUnmergedTree = true)[1].getBoundsInRoot().top
        assertEquals("one row: 62 dp", 62f, (call - received).value, 0.6f)
        assertEquals("half a row, the 36 dp heading and half a row: 98 dp", 98f, (next - call).value, 0.6f)
    }
}
