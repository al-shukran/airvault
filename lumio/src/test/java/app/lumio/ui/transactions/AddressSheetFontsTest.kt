package app.lumio.ui.transactions

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import app.lensly.app.AddressBookEntry
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.ClearAirType
import androidx.compose.ui.unit.sp
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * The address sheet follows the address-font ruling: the address is in the address face, spelled in full, and its labels are in the body face.
 * Each test reads the face the text is laid out in.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AddressSheetFontsTest {
    @get:Rule
    val compose = createComposeRule()

    private val address = "0x4b1e2c90f7a366d808be9a4c13f5e2d87b6aa07c"
    private val grouped = "0x4b1e 2c90 f7a3 66d8 08be\n9a4c 13f5 e2d8 7b6a a07c"

    private fun sheet(entry: AddressBookEntry?) {
        compose.setContent {
            ClearAirTheme {
                AddressInfoSheet(address = address, entry = entry, walletName = null, seenIn = null, onEdit = {}, onAdd = {}, onClose = {})
            }
        }
    }

    @Test
    fun theAddressIsInTheAddressFaceAndSpelledInFull() {
        sheet(entry = null)
        val run = compose.onNodeWithText(grouped, useUnmergedTree = true)
        assertEquals(ClearAirType.address.fontFamily, run.fontFamily())
    }

    @Test
    fun theKnownAddressLabelsAreInTheBodyFace() {
        sheet(entry = AddressBookEntry(id = "entry-1", address = address, name = "Lena Park", label = "Monad test buddy", notes = "Splits test MON", group = "Friends"))
        assertEquals(ClearAirType.body.fontFamily, compose.onNodeWithText("Group", useUnmergedTree = true).fontFamily())
        assertEquals(ClearAirType.body.fontFamily, compose.onNodeWithText("Label", useUnmergedTree = true).fontFamily())
    }

    @Test
    fun theKnownEntryValuesAreInTheArchivoHeadingFace() {
        sheet(entry = AddressBookEntry(id = "entry-1", address = address, name = "Lena Park", label = "Monad test buddy", notes = "Splits test MON", group = "Friends"))
        for (value in listOf("Friends", "Monad test buddy", "Splits test MON")) {
            assertEquals(ClearAirType.rowTitle.fontFamily, compose.onNodeWithText(value, useUnmergedTree = true).fontFamily(), value)
        }
    }

    @Test
    fun theAddressGridIsSetInTheFramesSizeAndGroupsAndEnds() {
        sheet(entry = null)
        val node = compose.onNodeWithText(grouped, useUnmergedTree = true)
        assertEquals(16.sp, node.textStyle().fontSize)
        val text = node.fetchSemanticsNode().config[SemanticsProperties.Text].single()
        assertEquals(listOf("4b1e", "a07c"), text.spanStyles.filter { it.item.fontWeight == FontWeight.Bold }.map { text.text.substring(it.start, it.end) })
    }
}

/** The style [this] text is laid out in. */
internal fun SemanticsNodeInteraction.textStyle(): TextStyle {
    val layouts = mutableListOf<TextLayoutResult>()
    fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
    return layouts.single().layoutInput.style
}

/** The font family [this] text is laid out in. */
internal fun SemanticsNodeInteraction.fontFamily(): FontFamily? = textStyle().fontFamily
