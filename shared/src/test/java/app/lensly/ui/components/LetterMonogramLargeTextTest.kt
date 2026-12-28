package app.lensly.ui.components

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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The letter of a network with no logo, in its 20 dp circle at font scale 2.0 (the network rows of Update Catalog): the whole letter
 * shows inside the circle. The letter keeps its size at any text setting, as the logos beside it do.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LetterMonogramLargeTextTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theLetterShowsWholeInsideItsCircleAtFontScaleTwo() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                LetterMonogram(letter = LETTER, size = 20.dp, modifier = Modifier.testTag(TAG))
            }
        }
        val circle = compose.onNodeWithTag(TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val letter = compose.onNodeWithText(LETTER, useUnmergedTree = true).fetchSemanticsNode()
        val layout = mutableListOf<TextLayoutResult>()
            .also { letter.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(it) }
            .single()
        assertFalse("the letter overflows its height, so it is cut", layout.didOverflowHeight)
        val text = letter.boundsInRoot
        assertTrue("the letter ${text} is not inside its circle ${circle}", text.top >= circle.top && text.bottom <= circle.bottom && text.left >= circle.left && text.right <= circle.right)
    }

    private companion object {
        const val TAG = "letter-monogram"
        const val LETTER = "L"
    }
}
