package app.lumio.ui.kit

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import app.lensly.ui.theme.ClearAirTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The tab labels stay whole at a large font scale (#1778, D4 A). Each label stops growing at its 130% size, so each one fits its tab, and a
 * long-press shows the full label.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ClearAirTabBarFontScaleTest {
    @get:Rule
    val compose = createComposeRule()

    private fun setTabBar(fontScale: Float) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = fontScale)) {
                ClearAirTheme { ClearAirTabBar(selected = LumioTab.HOME, onSelect = {}) }
            }
        }
    }

    private fun labelLayout(label: String): TextLayoutResult {
        val node = compose.onNodeWithText(label, useUnmergedTree = true).fetchSemanticsNode()
        return mutableListOf<TextLayoutResult>()
            .also { node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(it) }
            .single()
    }

    private fun tabNodes() = compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))

    @Test
    fun everyTabLabelFitsItsTabAtFontScaleTwo() {
        setTabBar(fontScale = 2f)
        LumioTab.entries.forEach { tab ->
            val slot = tabNodes()[tab.ordinal].fetchSemanticsNode().size.width
            val natural = labelLayout(tab.label).multiParagraph.maxIntrinsicWidth
            assertTrue(tab.label + " fits its tab: " + natural + " px of text in a " + slot + " px tab", natural <= slot)
        }
    }

    @Test
    fun aLongPressShowsTheFullLabel() {
        setTabBar(fontScale = 2f)
        tabNodes()[LumioTab.ACCOUNTS.ordinal].performTouchInput { longClick() }
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText("Accounts").fetchSemanticsNodes().size == 2
        }
    }
}
