package app.lumio.ui.kit

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import app.lensly.ui.theme.ClearAirTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The offline band shows its whole sentence, time included, at font scale 2.0: the band grows by whole lines rather than cutting the sentence
 * (#2978).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ClearAirStatusBandFontScaleTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theWholeOfflineSentenceShowsAtFontScaleTwo() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                ClearAirTheme { ClearAirStatusBand(text = SENTENCE) }
            }
        }
        val node = compose.onNodeWithText(SENTENCE, useUnmergedTree = true).fetchSemanticsNode()
        val layout = mutableListOf<TextLayoutResult>()
            .also { node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(it) }
            .single()
        val last = layout.lineCount - 1
        assertTrue("the sentence wraps to two or more lines at font scale 2.0, not to ${layout.lineCount}", last >= 1)
        assertFalse("the sentence is cut at font scale 2.0", (0..last).any { layout.isLineEllipsized(it) })
        assertTrue(
            "the last line ends at character ${layout.getLineEnd(last)} of ${SENTENCE.length}, not at the end of the sentence",
            layout.getLineEnd(last) == SENTENCE.length,
        )
        assertFalse("the sentence overflows the band at font scale 2.0", layout.didOverflowHeight)
    }

    private companion object {
        const val SENTENCE = "Offline · showing balances from 14:32"
    }
}
