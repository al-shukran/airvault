package app.lumio.ui.kit

import androidx.compose.foundation.layout.Column
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.VerbatimTtsAnnotation
import androidx.compose.ui.unit.dp
import app.lensly.ui.components.groupAddress
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.ui.send.AddressGrid
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A screen reader says a full address as one text whose groups are each verbatim (#4113): the address grids, and the Send Review address that
 * a signer compares, do not read it as separate pieces.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h740dp-xhdpi")
class AddressGridSpokenTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theCellsGridSaysEveryGroupVerbatimInOneText() {
        compose.setContent { ClearAirTheme { ClearAirAddressGrid(address = ADDRESS, cells = AddressCells(gap = 6.dp, pitch = 30.dp)) } }
        val groups = canonicalGroups()

        val spoken = spokenText(groups.chunked(5).joinToString("\n") { it.joinToString(" ") })

        assertEquals(groups, verbatimOf(spoken))
    }

    @Test
    fun thePlainGridSaysEveryGroupVerbatimInOneText() {
        compose.setContent { ClearAirTheme { ClearAirAddressGrid(address = ADDRESS) } }
        val groups = canonicalGroups()

        val spoken = spokenText(groups.joinToString(" "))

        assertEquals(groups, verbatimOf(spoken))
    }

    @Test
    fun theSendAddressIsOneNodeThatSaysTheWholeAddress() {
        compose.setContent { ClearAirTheme { AddressGrid(address = ADDRESS) } }
        val groups = groupAddress(ADDRESS).split(' ')

        val spoken = spokenText(groups.joinToString(" "))

        assertEquals(groups, verbatimOf(spoken))
    }

    @Test
    fun noGridLetsAScreenReaderReachAGroupOnItsOwn() {
        compose.setContent {
            ClearAirTheme {
                Column {
                    ClearAirAddressGrid(address = ADDRESS, cells = AddressCells(gap = 6.dp, pitch = 30.dp))
                    AddressGrid(address = ADDRESS)
                }
            }
        }
        // The first group is also drawn bare, without its 0x, as a cell of its own: that text is a piece too.
        val groups = canonicalGroups()
        val pieces = (groups + groups.map { it.removePrefix("0x") } + groupAddress(ADDRESS).split(' ') + "0x").toSet()

        assertEquals(emptyList(), readablePieces(compose.onRoot(useUnmergedTree = true).fetchSemanticsNode(), pieces))
    }

    /** The texts among [pieces] on nodes a screen reader can reach: not hidden, and not below a node that clears its children's semantics. */
    private fun readablePieces(node: SemanticsNode, pieces: Set<String>): List<String> {
        val hidden = node.config.contains(SemanticsProperties.HideFromAccessibility)
        val own = if (hidden) emptyList() else node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }.filter { it in pieces }
        val below = if (node.config.isClearingSemantics) emptyList() else node.children.flatMap { readablePieces(it, pieces) }
        return own + below
    }

    private fun canonicalGroups(): List<String> = groupAddress(canonicalAddress(ADDRESS)).split(' ')

    /** The one node whose text is [plain]: exactly one, so the address is not read in pieces by another node too. */
    private fun spokenText(plain: String): AnnotatedString {
        val found = allNodes(compose.onRoot(useUnmergedTree = true).fetchSemanticsNode())
            .flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().filter { it.text == plain } }
        assertEquals(1, found.size, "the nodes that say \"$plain\" as one text")
        return found.single()
    }

    private fun verbatimOf(spoken: AnnotatedString): List<String> =
        spoken.getTtsAnnotations(0, spoken.length).map { (it.item as VerbatimTtsAnnotation).verbatim }

    private fun allNodes(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::allNodes)

    private companion object {
        const val ADDRESS = "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed"
    }
}
