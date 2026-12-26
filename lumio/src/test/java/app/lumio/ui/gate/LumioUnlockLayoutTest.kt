package app.lumio.ui.gate

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import app.lensly.ui.gate.DEVICE_CHECK_NOTICE
import app.lensly.ui.navigation.UnlockUi
import app.lensly.ui.theme.ClearAirTheme
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * On a short 360 dp phone at the largest text, Lumio's unlock page shows the declined check's notice and the last try's warning whole above
 * a whole keyboard (#4338).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h592dp-port-420dpi")
class LumioUnlockLayoutTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theNoticeAndTheWarningEndAboveAWholeKeyboard() {
        compose.setContent {
            ClearAirTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                    LumioUnlockScreen(
                        UnlockUi(
                            length = 0, busy = false, refused = false, triesLeft = 1, biometricOff = false, waitMs = null,
                            onClose = {}, onKey = {}, onBackspace = {}, onSubmit = {}, declined = true,
                        ),
                    )
                }
            }
        }

        val firstKey = compose.onNodeWithContentDescription("1").fetchSemanticsNode()
        val done = compose.onNodeWithContentDescription("Done").fetchSemanticsNode()
        assertEquals(firstKey.size.height, done.size.height, "the Done key is squeezed")
        assertWholeAbove(DEVICE_CHECK_NOTICE, firstKey.positionInRoot.y)
        assertWholeAbove(lumioEraseWarning(1), firstKey.positionInRoot.y)
    }

    /** All lines of [text] show, and none of them reaches below [limit], where the keyboard starts. */
    private fun assertWholeAbove(text: String, limit: Float) {
        val node = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val full = layouts.single().multiParagraph.height
        assertTrue(node.boundsInRoot.height >= full, "\"$text\" shows ${node.boundsInRoot.height} px of $full px")
        assertTrue(node.positionInRoot.y + full <= limit, "\"$text\" ends at ${node.positionInRoot.y + full} px, under the keyboard at $limit px")
    }
}
