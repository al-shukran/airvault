package app.lensly.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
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
import app.lensly.ui.theme.LenslyClearTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A capsule label at font scale 2.0 on a 360 dp phone: the whole label shows, wrapped onto as many lines as it needs, and sits inside the
 * capsule, which grows to hold it (#4119). Both looks are checked: the plain capsule and the Lensly clear one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PillButtonLargeTextTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun plainLabelShowsInsideItsCapsuleAtFontScaleTwo() {
        compose.setContent {
            ScaledPhone { PillButton(LABEL, onClick = {}, modifier = Modifier.testTag(TAG)) }
        }
        assertLabelFits()
    }

    @Test
    fun clearLabelShowsInsideItsCapsuleAtFontScaleTwo() {
        compose.setContent {
            ScaledPhone { LenslyClearTheme { PillButton(LABEL, onClick = {}, accent = true, modifier = Modifier.testTag(TAG)) } }
        }
        assertLabelFits()
    }

    /** Lays [content] out in a 360 dp wide column at font scale 2.0. */
    @Composable
    private fun ScaledPhone(content: @Composable () -> Unit) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
            Box(Modifier.width(360.dp)) { content() }
        }
    }

    private fun assertLabelFits() {
        val capsule = compose.onNodeWithTag(TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val label = compose.onNodeWithText(LABEL, substring = true, ignoreCase = true, useUnmergedTree = true).fetchSemanticsNode()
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
        const val TAG = "pill-label-capsule"
        const val LABEL = "Open Settings and allow camera access in the phone settings"
    }
}
