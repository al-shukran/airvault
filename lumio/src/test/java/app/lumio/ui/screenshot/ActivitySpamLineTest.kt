package app.lumio.ui.screenshot

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.lumio.ui.transactions.SPAM_ROW_TAG
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import org.junit.Assert.assertTrue
import kotlin.math.abs
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The spam line of the activity grows with the system font, so its words are never cut off on a phone's 360 dp width. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ActivitySpamLineTest {
    @get:Rule
    val compose = createComposeRule()

    private fun textLayout(node: SemanticsNodeInteraction): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        return results.single()
    }

    @Test
    fun theSpamRowIsThirtySixDpAtNormalFont() {
        var density = 0f
        compose.setContent {
            val outer = LocalDensity.current
            density = outer.density
            CompositionLocalProvider(LocalDensity provides Density(outer.density, fontScale = 1f)) {
                LumenTheme {
                    ClearAirTheme {
                        Box(modifier = Modifier.size(width = 360.dp, height = 740.dp)) { ActivitySample() }
                    }
                }
            }
        }

        val row = compose.onNodeWithTag(SPAM_ROW_TAG, useUnmergedTree = true).fetchSemanticsNode().size
        val expected = 36f * density
        assertTrue("the spam row is ${row.height}px at fontScale 1, 36 dp is ${expected}px", abs(row.height - expected) <= 1f)
    }

    @Test
    fun theSpamLineIsNotClippedAtTheLargestFontScale() {
        compose.setContent {
            val outer = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(outer.density, fontScale = 2f)) {
                LumenTheme {
                    ClearAirTheme {
                        Box(modifier = Modifier.size(width = 360.dp, height = 740.dp)) { ActivitySample() }
                    }
                }
            }
        }

        val text = compose.onNodeWithText("spam transactions", substring = true, useUnmergedTree = true)
        val layout = textLayout(text)
        val box = text.fetchSemanticsNode().size
        val natural = layout.multiParagraph.height
        assertTrue("the spam text needs ${natural}px of height and its box is ${box.height}px at 2x font", natural <= box.height)
    }
}
