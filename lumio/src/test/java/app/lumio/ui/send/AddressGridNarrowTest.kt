package app.lumio.ui.send

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.lensly.ui.components.groupAddress
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.ui.kit.ClearAirAddressGrid
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * An address grid at a narrow width with a large font (#2291): one group is wider than the space beside the 0x, so the grid sets the address
 * smaller. Every group stays on one line and inside its box, and the groups are still in order.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h740dp-xhdpi")
class AddressGridNarrowTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val address = "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed"

    @Test
    fun aGroupNeverSplitsWhenOneGroupIsWiderThanTheLine() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, 2f)) {
                ClearAirTheme {
                    Box(modifier = Modifier.width(NARROW_WIDTH)) { AddressGrid(address = address) }
                }
            }
        }

        // The 0x of a later line is transparent, so only the groups are counted.
        val groups = address.removePrefix("0x").chunked(4)
        val nodes = textNodes(compose.onRoot(useUnmergedTree = true).fetchSemanticsNode()).filter { it.first in groups }
        assertEquals(groups.size, nodes.size, "every group of the address is on the screen: found ${nodes.map { it.first }} of ${groups}")
        nodes.forEach { (group, node) ->
            val layout = layoutOf(node)
            assertEquals(1, layout.lineCount, "the group \"$group\" is split over ${layout.lineCount} lines: ${(0 until layout.lineCount).map { layout.layoutInput.text.text.substring(layout.getLineStart(it), layout.getLineEnd(it)) }} width ${node.size.width} maxW ${layout.layoutInput.constraints.maxWidth} fs ${layout.layoutInput.style.fontSize}")
            val widest = (0 until layout.lineCount).maxOf { layout.getLineRight(it) - layout.getLineLeft(it) }
            assertTrue(widest <= node.size.width + 0.5f, "the group \"$group\" is clipped: ${widest}px in a ${node.size.width}px box")
        }
    }

    private fun layoutOf(node: SemanticsNode): TextLayoutResult {
        val out = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(out)
        return out.single()
    }

    /** Every text in the tree under [node], with its node. */
    private fun textNodes(node: SemanticsNode): List<Pair<String, SemanticsNode>> =
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text to node } + node.children.flatMap(::textNodes)

    /** The same at the same width, for the grid the address sheet and Receive use: each line holds whole groups only. */
    @Test
    fun theClearAirGridBreaksOnlyBetweenGroups() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, 2f)) {
                ClearAirTheme {
                    Box(modifier = Modifier.width(NARROW_WIDTH)) { ClearAirAddressGrid(address = address) }
                }
            }
        }

        val groups = groupAddress(address).split(' ')
        val node = compose.onRoot(useUnmergedTree = true).fetchSemanticsNode()
        val text = textNodes(node).single { it.first.startsWith("0x") }.second
        val layout = layoutOf(text)
        val lines = (0 until layout.lineCount).map { layout.layoutInput.text.text.substring(layout.getLineStart(it), layout.getLineEnd(it)).trim() }
        lines.forEach { line ->
            line.split(' ').filter { it.isNotEmpty() }.forEach { part ->
                assertTrue(part in groups, "a group is split: the line \"$line\" has \"$part\", not a whole group of ${groups}")
            }
        }
    }

    private companion object {
        /** Narrower than the 0x and one group at this font scale, so a group has no room of its own. */
        val NARROW_WIDTH = 100.dp
    }
}
