package app.lensly.ui.settings

import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import app.lensly.app.AddressBookEntry
import app.lensly.ui.components.groupAddress
import app.lensly.ui.theme.LenslyClearTheme
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A tap on the full address inside an Address Book row reaches the row, so the row opens its entry (#4123). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h740dp-xhdpi")
class AddressBookRowTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun aTapOnTheAddressInsideAnEntryOpensTheEntry() {
        var opened: AddressBookEntry? = null
        compose.setContent {
            LenslyClearTheme {
                AddressBookScreen(entries = listOf(ENTRY), onOpen = { opened = it }, onAdd = {}, onScan = {}, onBack = {})
            }
        }

        compose.onNodeWithText(groupAddress(ADDRESS), useUnmergedTree = true).performTouchInput { click() }

        assertEquals(ENTRY, opened)
    }

    private companion object {
        const val ADDRESS = "0x52908400098527886E0F7030069857D2E4169EE7"
        val ENTRY = AddressBookEntry("entry-1", ADDRESS, "Carol", "Cold storage")
    }
}
