package app.lensly.ui.sign

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import app.lensly.ui.screenshot.EvmReviewScreen
import app.lensly.ui.screenshot.urWrapLeftInRouterSample
import app.lensly.ui.theme.LumenTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The must-tick warning on a router call that can leave ETH or tokens in the router says "can leave", because it also shows when the amount
 * left is not known (#2571). The warning and its check show whole on a 360 dp screen, at the normal and at a large font size.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h800dp-port-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LeftoverWarningTextTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theWarningAndItsCheckShowWholeAtTheNormalFontSize() = assertShownWhole(fontScale = 1f)

    @Test
    fun theWarningAndItsCheckShowWholeAtALargeFontSize() = assertShownWhole(fontScale = 1.3f)

    private fun assertShownWhole(fontScale: Float) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                LumenTheme { EvmReviewScreen(review = urWrapLeftInRouterSample()) }
            }
        }
        compose.waitForIdle()
        listOf(WARNING, CHECK).forEach { sentence ->
            val nodes = compose.onAllNodesWithText(sentence, useUnmergedTree = true).fetchSemanticsNodes()
            assertEquals(1, nodes.size, "the review shows \"$sentence\" once")
            val results = mutableListOf<TextLayoutResult>()
            nodes.single().config[SemanticsActions.GetTextLayoutResult].action!!(results)
            val layout = results.single()
            assertEquals(sentence, layout.layoutInput.text.text)
            assertFalse(layout.hasVisualOverflow, "\"$sentence\" is clipped")
            assertEquals(sentence.length, layout.getLineEnd(layout.lineCount - 1), "\"$sentence\" is cut")
            (0 until layout.lineCount).forEach { line ->
                assertFalse(layout.isLineEllipsized(line), "line ${line + 1} of \"$sentence\" ends in an ellipsis")
                assertTrue(layout.getLineRight(line) <= layout.size.width, "line ${line + 1} of \"$sentence\" runs past its box")
            }
        }
    }

    private companion object {
        const val WARNING = "This can leave ETH or tokens in the router, where anyone can take them"
        const val CHECK = "I understand this call can leave ETH or tokens in the router, where anyone can take them."
    }
}
