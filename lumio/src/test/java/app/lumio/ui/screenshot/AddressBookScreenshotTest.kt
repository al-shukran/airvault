package app.lumio.ui.screenshot

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lensly.app.AddressBookEntry
import app.lumio.ui.settings.AddressBookScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Address Book of the approved frame p2-48: two Exchanges and three Friends. Each row's detail is its label or its network, then its short address. */
private val FRAME_BOOK = listOf(
    AddressBookEntry("5f0c2a1e-0101", "0x9f3c0123456789abcdef0123456789abcdef41d0", "Exchange Deposit", "ETH and USDC deposits", group = "Exchanges"),
    AddressBookEntry("5f0c2a1e-0102", "bc1qy5z39a9ayqxlqu6tstn8y32klnuzj7v0vs8m4t", "Kraken BTC", null, group = "Exchanges"),
    AddressBookEntry("5f0c2a1e-0103", "0x4b1efedcba9876543210fedcba9876543210a07c", "Lena Park", "Monad test buddy", group = "Friends"),
    AddressBookEntry("5f0c2a1e-0104", "9wQf111111111111111111111111111111111111Lk3T", "Omar Haddad", null, group = "Friends"),
    AddressBookEntry("5f0c2a1e-0105", "5QXVBLXKHFG6B6GYMD6OQX2RZP3MZTRD5AJ4VCYA43FZWQI5NKSROZZK7A", "Mika Sato", null, group = "Friends"),
)

private val FRAME_SIZE = DpSize(360.dp, 740.dp)

/**
 * The goldens of the read-only Address Book: the approved frame's book in light and dark, and the book of a wallet that has none. They use the same
 * theme, size and recording as [LumioScreenshotTest], and they are recorded with `:lumio:recordRoborazziDebug`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AddressBookScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun addressBook() = compose.lumioSnapshot("address_book", frame = FRAME_SIZE) {
        AddressBookScreen(entries = FRAME_BOOK, offline = null, onEdit = {}, onBack = {}, onLock = {})
    }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun addressBookLight() = compose.lumioSnapshot("address_book_light", frame = FRAME_SIZE) {
        AddressBookScreen(entries = FRAME_BOOK, offline = null, onEdit = {}, onBack = {}, onLock = {})
    }

    @Test
    fun addressBookEmpty() = compose.lumioSnapshot("address_book_empty") {
        AddressBookScreen(entries = emptyList(), offline = null, onEdit = {}, onBack = {}, onLock = {})
    }
}
