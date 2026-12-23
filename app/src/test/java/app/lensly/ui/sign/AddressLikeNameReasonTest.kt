package app.lensly.ui.sign

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onNodeWithText
import app.airvault.core.model.ChainId
import app.airvault.core.model.Coverage
import app.airvault.core.model.NetworkLabel
import app.airvault.core.model.Review
import app.airvault.core.model.SummaryPart
import app.lensly.app.ADDRESS_LIKE_NAME_REASON
import app.lensly.app.AddressBookEntry
import app.lensly.app.AddressNotes
import app.lensly.app.InternalAccount
import app.lensly.app.SigningAccount
import app.lensly.ui.home.changeLine
import app.lensly.ui.theme.LumenTheme
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Every Lensly screen that shows an address or an Auto-Name in place of a name that looks like part of an address says why (#3386): the signing
 * review's header and address notes, and the history's change line.
 */
@RunWith(RobolectricTestRunner::class)
class AddressLikeNameReasonTest {
    @get:Rule
    val compose = createComposeRule()

    private val address = "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed"

    @Test
    fun theReviewHeaderSaysWhyTheSignerOrWalletNameIsNotShown() {
        assertEquals(ADDRESS_LIKE_NAME_REASON, signerNameNote(SigningAccount(ADDRESS_LIKE, "Savings", address)))
        assertEquals(ADDRESS_LIKE_NAME_REASON, signerNameNote(SigningAccount("Daily", ADDRESS_LIKE, address)))
        assertNull(signerNameNote(SigningAccount("Daily", "Savings", address)))
    }

    // DeepSeek review of #3415, lane A: the signing review itself, not only its helper, carries the reason under the header.
    @Test
    fun theSigningReviewSaysWhyItsSignerNameIsNotShown() {
        val chain = ChainId("eip155:1")
        val review = Review(
            title = "Review",
            chain = chain,
            network = NetworkLabel("Ethereum", testnet = false, detail = null),
            summary = listOf(SummaryPart.Text("Sends 1 ETH.")),
            facts = emptyList(),
            sections = emptyList(),
            warnings = emptyList(),
            coverage = Coverage(decoded = emptySet(), excluded = emptyMap()),
        )
        compose.setContent {
            LumenTheme {
                ReviewScreen(
                    review = review,
                    signer = SigningAccount(ADDRESS_LIKE, "Savings", address),
                    addressNotes = emptyMap(),
                    addressChain = chain,
                    onApprove = {},
                    onReject = {},
                )
            }
        }

        compose.onNodeWithText(ADDRESS_LIKE_NAME_REASON).assertExists()
        compose.onAllNodesWithText(ADDRESS_LIKE, substring = true).assertCountEquals(0)
    }

    @Test
    fun anAddressBookEntryWhoseNameLooksLikeAnAddressSaysWhyUnderItsAddress() {
        val entry = AddressBookEntry("5f0c2a1e-0001", address, ADDRESS_LIKE, null)
        compose.setContent { LumenTheme { ReviewAddress(address = address, notes = AddressNotes(internal = null, entry = entry)) } }

        compose.onNodeWithText(ADDRESS_LIKE_NAME_REASON).assertExists()
        compose.onAllNodesWithText(ADDRESS_LIKE, substring = true).assertCountEquals(0)
    }

    @Test
    fun aPlainNameHasNoReason() {
        val entry = AddressBookEntry("5f0c2a1e-0001", address, "Alice", null)
        compose.setContent { LumenTheme { ReviewAddress(address = address, notes = AddressNotes(internal = null, entry = entry)) } }

        compose.onAllNodesWithText(ADDRESS_LIKE_NAME_REASON).assertCountEquals(0)
    }

    @Test
    fun theHistorysChangeLineSaysWhy() {
        val account = InternalAccount(displayName = ADDRESS_LIKE, autoName = "Savings 0", label = null)
        assertEquals("$ADDRESS_LIKE_NAME_REASON\nYour change · Savings 0", changeLine(account))
        assertEquals("Your change · Daily", changeLine(account.copy(displayName = "Daily")))
    }

    private companion object {
        const val ADDRESS_LIKE = "0x71C7656EC7ab88b098defB751B7401B5f6d8976F"
    }
}
