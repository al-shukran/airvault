package app.lensly.ui.qr

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.lensly.ui.components.BannerTone
import app.lensly.ui.components.InlineBanner
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.theme.lenslyClearPalette
import kotlin.math.abs
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The boxes of the signing screens (#3513) keep as much room above their text as below it: the part chip of a signature code, and the
 * refusal note, whose message is set in the body size. The test measures the layout bounds of the text against the box that holds it, and
 * fails for any difference over [TOLERANCE_DP].
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SigningCentreTest {

    @get:Rule
    val compose = createComposeRule()

    private var density = 1f

    private fun show(content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.setContent {
            density = LocalDensity.current.density
            LenslyClearTheme { Box(Modifier.width(340.dp).testTag(BOX)) { content() } }
        }
        compose.waitForIdle()
    }

    private fun bounds(tag: String): Rect = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun assertTextCentred(text: String, what: String) {
        val box = bounds(BOX)
        val line = compose.onNode(hasText(text), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val above = (line.top - box.top) / density
        val below = (box.bottom - line.bottom) / density
        assertTrue(abs(above - below) <= TOLERANCE_DP, "$what: $above dp above the text, $below dp below")
    }

    @Test
    fun thePartChipLabelIsCentredInItsOutline() {
        show { PartChip(text = "Part 1 of 12", palette = lenslyClearPalette()) }
        assertTextCentred("Part 1 of 12", "part chip")
    }

    @Test
    fun theRefusalNoteMessageHasEqualRoom() {
        show { InlineBanner(message = REASON, tone = BannerTone.Error, large = true) }
        assertTextCentred(REASON, "refusal note")
    }

    private companion object {
        const val BOX = "box"
        const val TOLERANCE_DP = 1f
        const val REASON = "This request uses something this Lensly does not know. It may come from a newer Lumio. Nothing was signed."
    }
}
