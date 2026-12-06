package app.lumio.ui.kit

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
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
 * Home's top bar shows the whole wallet name, wrapped at word breaks, at every text size: the bar grows rather than cutting the name (#1743, D1). The
 * switcher's ▾ stays on the name's last line.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ClearAirRootTopBarWrapTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(fontScale: Float) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                ClearAirTheme {
                    ClearAirRootTopBar(title = NAME, switcher = true, onPanel = {}, onSearch = {}, onLock = {})
                }
            }
        }
    }

    private fun assertWholeNameWraps(fontScale: Float, minLines: Int) {
        show(fontScale)
        val name = compose.onNodeWithText(NAME, useUnmergedTree = true).fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        name.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val layout = layouts.single()
        val lines = layout.lineCount
        assertFalse("\"$NAME\" is cut at font scale $fontScale", (0 until lines).any { layout.isLineEllipsized(it) })
        assertTrue("\"$NAME\" wraps to $minLines lines at font scale $fontScale, not to $lines", lines >= minLines)
        val chevron = compose.onNodeWithTag(CHEVRON_TAG, useUnmergedTree = true).fetchSemanticsNode()
        val lastLineTop = name.boundsInRoot.top + layout.getLineTop(lines - 1)
        val lastLineBottom = name.boundsInRoot.top + layout.getLineBottom(lines - 1)
        assertTrue("the ▾ is not on the last line of \"$NAME\" at font scale $fontScale", chevron.boundsInRoot.center.y in lastLineTop..lastLineBottom)
    }

    @Test
    @Config(qualifiers = "w411dp-h914dp-port-420dpi")
    fun theWholeWalletNameWrapsAt411AtNormalText() = assertWholeNameWraps(fontScale = 1f, minLines = 2)

    @Test
    @Config(qualifiers = "w360dp-h800dp-port-420dpi")
    fun theWholeWalletNameWrapsAt360AtLargeText() = assertWholeNameWraps(fontScale = 1.3f, minLines = 3)

    @Test
    @Config(qualifiers = "w360dp-h800dp-port-420dpi")
    fun theWholeWalletNameWrapsAt360AtLargestText() = assertWholeNameWraps(fontScale = 2f, minLines = 4)

    private companion object {
        const val NAME = "Family Savings and Travel Wallet"

        /** The tag of the switcher's ▾ in the top bar, as the production code sets it. */
        const val CHEVRON_TAG = "clearair-top-bar-switcher-chevron"
    }
}
