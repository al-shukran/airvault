package app.lumio.ui.kit

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The primary capsule's label at font scale 2.0 on a 360 dp phone: the whole label shows, wrapped onto as many lines as it needs, and the
 * capsule grows to hold it (#4119). A label that holds a host is never cut.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ClearAirPrimaryButtonLargeTextTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun wholeLabelShowsInsideTheCapsuleAtFontScaleTwo() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                Box(Modifier.width(360.dp)) {
                    ClearAirTheme { ClearAirPrimaryButton(text = LABEL, onClick = {}, modifier = Modifier.testTag(TAG)) }
                }
            }
        }
        val capsule = compose.onNodeWithTag(TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val label = compose.onNodeWithText(LABEL, substring = true, useUnmergedTree = true).fetchSemanticsNode()
        val layout = mutableListOf<TextLayoutResult>()
            .also { label.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(it) }
            .single()
        val last = layout.lineCount - 1
        assertTrue("the label is cut: its last line ends at character ${layout.getLineEnd(last)} of ${LABEL.length}", layout.getLineEnd(last) == LABEL.length)
        assertTrue("the label is cut with an ellipsis", (0..last).none { layout.isLineEllipsized(it) })
        assertTrue("the label overflows its height", !layout.didOverflowHeight)
        val text = label.boundsInRoot
        assertTrue("the label ${text} is not inside its capsule ${capsule}", text.top >= capsule.top && text.bottom <= capsule.bottom)
    }

    private companion object {
        const val TAG = "primary-label-capsule"
        const val LABEL = "Next: Scan Lensly's reply, then check every detail on this screen"
    }
}
