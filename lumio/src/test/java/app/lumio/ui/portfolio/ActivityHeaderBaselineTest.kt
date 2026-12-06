package app.lumio.ui.portfolio

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirTheme
import kotlin.math.abs
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The All link of the Portfolio's Activity heading sits on the same baseline as the ACTIVITY eyebrow beside it (#1804). The link sat about 5 dp above it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ActivityHeaderBaselineTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theAllLinkSharesTheActivityEyebrowsBaselineWithinHalfADp() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(DENSITY)) {
                ClearAirTheme {
                    // The test root is narrower than the 360 dp of the qualifier, so the header is given its own width, as on a phone.
                    Box(Modifier.requiredWidth(360.dp)) { ActivityHeader(onOpenActivity = {}) }
                }
            }
        }

        val eyebrow = baselineOf("ACTIVITY")
        val all = baselineOf("All")
        assertTrue(abs(eyebrow - all) <= HALF_DP_PX, "the All link's baseline is ${all - eyebrow} px from the ACTIVITY eyebrow's, more than half a dp at density $DENSITY")
    }

    /** The first baseline of the text [text], in px from the top of the screen. */
    private fun baselineOf(text: String): Float {
        val node = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
        val laid = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(laid)
        return node.boundsInRoot.top + laid.single().firstBaseline
    }

    private companion object {
        const val DENSITY = 2.625f
        const val HALF_DP_PX = 0.5f * DENSITY
    }
}
