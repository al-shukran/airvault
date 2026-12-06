package app.lumio.ui.firstrun

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Each check tick on the Important Notice starts 2 dp below the top of its line of text, as the approved frame p1-20 draws it. */
@RunWith(RobolectricTestRunner::class)
class NoticeTickTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theTickStarts2DpBelowTheTopOfItsText() {
        compose.setContent { LumenTheme { ClearAirTheme { NoticeScreen(agreed = true, onAgreedChange = {}, onContinue = {}) } } }
        val tick = compose.onAllNodesWithTag(NoticeTickTag, useUnmergedTree = true)[0].getUnclippedBoundsInRoot()
        val text = compose.onNodeWithText("Your keys never leave your phone").getUnclippedBoundsInRoot()
        val offset = (tick.top - text.top).value
        assertEquals(2f, offset, 0.01f, "The tick starts $offset dp below the top of its text, not 2 dp")
    }
}
