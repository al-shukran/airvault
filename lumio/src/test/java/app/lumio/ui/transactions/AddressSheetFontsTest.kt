package app.lumio.ui.transactions

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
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
import org.robolectric.annotation.Config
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
    private val spoken = "0x4b1e 2c90 f7a3 66d8 08be\n9a4c 13f5 e2d8 7b6a a07c"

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
        compose.onNodeWithText(spoken, ignoreCase = true, useUnmergedTree = true).assertExists()
        assertEquals(ClearAirType.address.fontFamily, compose.onNodeWithText("2c90", ignoreCase = true, useUnmergedTree = true).fontFamily())
        assertEquals(ClearAirType.addressBold.fontFamily, compose.onNodeWithText("4b1e", ignoreCase = true, useUnmergedTree = true).fontFamily())
    }

    @Test
    fun theKnownAddressLabelsAreInTheBodyFace() {
        sheet(entry = AddressBookEntry(id = "entry-1", address = address, name = "Lena Park", label = "Monad test buddy", notes = "Splits test MON", group = "Friends"))
        assertEquals(ClearAirType.body.fontFamily, compose.onNodeWithText("Group", ignoreCase = true, useUnmergedTree = true).fontFamily())
        assertEquals(ClearAirType.body.fontFamily, compose.onNodeWithText("Label", ignoreCase = true, useUnmergedTree = true).fontFamily())
    }

    @Test
    fun theKnownEntryValuesAreInTheArchivoHeadingFace() {
        sheet(entry = AddressBookEntry(id = "entry-1", address = address, name = "Lena Park", label = "Monad test buddy", notes = "Splits test MON", group = "Friends"))
        for (value in listOf("Friends", "Monad test buddy", "Splits test MON")) {
            assertEquals(ClearAirType.rowTitle.fontFamily, compose.onNodeWithText(value, ignoreCase = true, useUnmergedTree = true).fontFamily(), value)
        }
    }

    @Test
    fun theAddressGridIsSetInTheFramesSizeAndGroupsAndEnds() {
        sheet(entry = null)
        val groups = listOf("4b1e", "2c90", "f7a3", "66d8", "08be", "9a4c", "13f5", "e2d8", "7b6a", "a07c")
        val bold = groups.filter { compose.onNodeWithText(it, ignoreCase = true, useUnmergedTree = true).textStyle().fontWeight == FontWeight.Bold }
        assertEquals(listOf("4b1e", "a07c"), bold)
        for (group in groups) assertEquals(16.sp, compose.onNodeWithText(group, ignoreCase = true, useUnmergedTree = true).textStyle().fontSize, group)
    }

    /** The frame's grid: the first group 30.2 dp after the 0x, a group every 49.4 dp, five to a line, and the second line 27 dp under the first. */
    @Test
    fun theAddressGroupsSitInTheFramesColumnsAndLines() {
        sheet(entry = null)
        fun left(text: String) = compose.onNodeWithText(text, ignoreCase = true, useUnmergedTree = true).getBoundsInRoot().left
        fun top(text: String) = compose.onNodeWithText(text, ignoreCase = true, useUnmergedTree = true).getBoundsInRoot().top
        assertEquals(30.2f, (left("4b1e") - left("0x")).value, 1f)
        assertEquals(49.4f * 4, (left("08be") - left("4b1e")).value, 1f)
        assertEquals(left("4b1e").value, left("9a4c").value, 1f)
        assertEquals(27f, (top("9a4c") - top("4b1e")).value, 1f)
    }

    /**
     * The dark frame of an unknown address (p2-13) sets its question mark in the muted ink. The light theme keeps its tokens (the next test).
     */
    @Test
    @Config(qualifiers = "night")
    fun theDarkUnknownSheetSetsItsQuestionMarkAsTheFrameDoes() {
        sheet(entry = null)
        assertEquals(Color(0xFFABA3AE), compose.onNodeWithText("?", useUnmergedTree = true).textStyle().color)
    }

    @Test
    @Config(qualifiers = "notnight")
    fun theLightUnknownSheetKeepsItsQuestionMarkToken() {
        sheet(entry = null)
        assertEquals(Color(0xFF2B2530), compose.onNodeWithText("?", useUnmergedTree = true).textStyle().color)
    }

    /** Copy Address is the shared button type, 15.5 sp, on every frame that draws it (coordinator ruling 2026-12-07). */
    @Test
    @Config(qualifiers = "night")
    fun copyAddressIsTheButtonTypeOnTheDarkUnknownSheet() {
        sheet(entry = null)
        assertEquals(15.5.sp, compose.onNodeWithText("Copy Address", useUnmergedTree = true).textStyle().fontSize)
    }

    @Test
    @Config(qualifiers = "notnight")
    fun copyAddressIsTheButtonTypeOnTheLightUnknownSheet() {
        sheet(entry = null)
        assertEquals(15.5.sp, compose.onNodeWithText("Copy Address", useUnmergedTree = true).textStyle().fontSize)
    }

    @Test
    @Config(qualifiers = "night")
    fun copyAddressIsTheButtonTypeOnTheDarkKnownSheet() {
        sheet(entry = AddressBookEntry(id = "entry-1", address = address, name = "Lena Park", label = "Monad test buddy", notes = "Splits test MON", group = "Friends"))
        assertEquals(15.5.sp, compose.onNodeWithText("Copy Address", useUnmergedTree = true).textStyle().fontSize)
    }

    @Test
    @Config(qualifiers = "notnight")
    fun copyAddressIsTheButtonTypeOnTheLightKnownSheet() {
        sheet(entry = AddressBookEntry(id = "entry-1", address = address, name = "Lena Park", label = "Monad test buddy", notes = "Splits test MON", group = "Friends"))
        assertEquals(15.5.sp, compose.onNodeWithText("Copy Address", useUnmergedTree = true).textStyle().fontSize)
    }

    /** The frame's key and value rows are 40 dp apart. */
    @Test
    fun theKeyValueRowsAreFortyDpApart() {
        sheet(entry = AddressBookEntry(id = "entry-1", address = address, name = "Lena Park", label = "Monad test buddy", notes = "Splits test MON", group = "Friends"))
        fun top(text: String) = compose.onNodeWithText(text, ignoreCase = true, useUnmergedTree = true).getBoundsInRoot().top
        assertEquals(40f, (top("Label") - top("Group")).value, 1f)
        assertEquals(40f, (top("Notes") - top("Label")).value, 1f)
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
