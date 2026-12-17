package app.lumio.ui.settings

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isEditable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.evm.EvmSettings
import app.lumio.pair.ADDRESS_BOOK_COLD
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The search fields of the Address Book and of the networks page are named by their placeholders (WCAG 4.1.2, #4264). */
@RunWith(RobolectricTestRunner::class)
class SearchFieldNamesTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theAddressBookSearchIsNamedByItsPlaceholder() {
        compose.setContent {
            ClearAirTheme { AddressBookScreen(entries = listOf(ADDRESS_BOOK_COLD), offline = null, onEdit = {}, onBack = {}, onLock = {}) }
        }
        compose.onNode(isEditable()).assert(hasContentDescription("Search names and addresses"))
    }

    @Test
    fun theNetworksSearchIsNamedByItsPlaceholder() {
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    EvmSettingsSection(
                        settings = EvmSettings(addressCount = 1, enabled = emptySet()),
                        chains = emptyList(),
                        logos = emptyMap(),
                        busy = false,
                        notice = null,
                        onAddressCount = {},
                        onEnabled = { _, _ -> },
                        onNetwork = {},
                        onAddNetwork = {},
                        onBitcoin = {},
                    )
                }
            }
        }
        compose.onNode(isEditable()).assert(hasContentDescription("Search networks"))
    }
}
