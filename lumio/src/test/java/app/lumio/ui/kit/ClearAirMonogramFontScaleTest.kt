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
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A monogram keeps its two letters whole at a large font scale (#1779). Its text is sized in the disc's own pixels, not the system font scale, so at 200%
 * the letters still fit in the 36 dp disc on one line.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ClearAirMonogramFontScaleTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theMonogramKeepsBothLettersAtFontScaleTwo() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                ClearAirTheme { ClearAirMonogram(text = "BT") }
            }
        }

        val node = compose.onNodeWithText("BT").fetchSemanticsNode()
        val layout = mutableListOf<TextLayoutResult>().also { node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(it) }.single()
        assertEquals("the monogram is one line", 1, layout.lineCount)
        assertEquals("both letters are on the line, none cut or broken off at font scale 2", 2, layout.getLineEnd(0, visibleEnd = false))
    }
}
