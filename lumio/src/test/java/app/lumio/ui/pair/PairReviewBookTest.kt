package app.lumio.ui.pair

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.airvault.core.model.AddressGroups
import app.lensly.app.ADDRESS_LIKE_NAME_REASON
import app.lensly.app.AddressBookEntry
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.pair.ADDRESS_BOOK_ALICE
import app.lumio.pair.ADDRESS_BOOK_COLD
import app.lumio.pair.ADDRESS_BOOK_FAUCET
import app.lumio.pair.PairBookDiff
import app.lumio.pair.PairFixtures
import app.lumio.ui.screenshot.LUMIO_DARK_QUALIFIERS
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The pairing review lists the Address Book entries that saving changes, each with its name, network and full address in groups of 4, in the order
 * Changed, New, Removed, then the count of the rest (issue #1900). An update with a New or Changed entry waits for the box (#3654).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
class PairReviewBookTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theReviewListsChangesWithFullAddressesAndUpdateWaitsForTheBox() {
        val kept = AddressBookEntry("5f0c2a1e-0004", "0x52908400098527886E0F7030069857D2E4169EE7", "Payroll", null)
        val redirected = ADDRESS_BOOK_ALICE.copy(name = "Exchange deposit", address = ATTACKER)
        val storedDeposit = ADDRESS_BOOK_ALICE.copy(name = "Exchange deposit")
        val added = AddressBookEntry("5f0c2a1e-0005", "0x8617E340B3D01FA5F11F306F4090FD50E238070D", "Landlord", null)
        val stored = listOf(storedDeposit, ADDRESS_BOOK_COLD, ADDRESS_BOOK_FAUCET, kept)
        val scanned = listOf(redirected, added, kept)
        val pairing = PairFixtures.payloadOf(listOf(PairFixtures.ethereumAccount(0, "Demo 0"))).copy(addressBook = scanned)
        var ticked by mutableStateOf(false)

        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    PairReviewScreen(
                        pairing = pairing,
                        alreadyPaired = true,
                        error = null,
                        onSave = {},
                        onCancel = {},
                        onLock = {},
                        book = PairBookDiff.diff(stored, scanned),
                        ticked = ticked,
                        onTick = { ticked = it },
                    )
                }
            }
        }

        // The changed entry: its kept name, its network, its new address in full, and the address it had.
        compose.onNodeWithText("Exchange deposit").assertExists()
        compose.onNodeWithText(AddressGroups.group(ATTACKER)).assertExists()
        compose.onNodeWithText("Was").assertExists()
        compose.onNodeWithText(AddressGroups.group(storedDeposit.address)).assertExists()
        // The new address is the entry's own, above "Was"; the old one is under "Was", inside the Changed section.
        val changedEntry = listOf(AddressGroups.group(ATTACKER), "Was", AddressGroups.group(storedDeposit.address), "NEW · 1").map { text ->
            compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot.top
        }
        assertTrue("new address, then Was, then the old address, then NEW: $changedEntry", changedEntry.zipWithNext().all { (a, b) -> a < b })
        compose.onNodeWithText("Landlord").assertExists()
        compose.onNodeWithText(AddressGroups.group(added.address)).assertExists()
        compose.onNodeWithText("Cold storage").assertExists()
        compose.onNodeWithText(AddressGroups.group(ADDRESS_BOOK_COLD.address)).assertExists()
        compose.onNodeWithText("Testnet faucet").assertExists()
        compose.onNodeWithText(AddressGroups.group(ADDRESS_BOOK_FAUCET.address)).assertExists()
        compose.onAllNodesWithText("Payroll").assertCountEquals(0)
        // The network of each listed entry is its caption.
        compose.onAllNodesWithText("Ethereum").assertCountEquals(2)
        compose.onAllNodesWithText("Bitcoin").assertCountEquals(1)
        compose.onAllNodesWithText("Bitcoin Testnet4").assertCountEquals(1)

        val order = listOf("CHANGED · 1", "NEW · 1", "REMOVED · 2", "1 unchanged").map { text ->
            compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot.top
        }
        assertTrue("sections in the order Changed, New, Removed, unchanged: $order", order.zipWithNext().all { (a, b) -> a < b })

        compose.onNodeWithText("Update").assertIsNotEnabled()
        compose.onAllNodes(isToggleable()).assertCountEquals(1)
        compose.onNodeWithText(REPAIR_TICK).performScrollTo().performClick()
        compose.onNodeWithText("Update").assertIsEnabled()
    }

    /** A rename of a kept address names the old name. */
    @Test
    fun aRenamedEntryShowsItsOldName() {
        val renamed = ADDRESS_BOOK_ALICE.copy(name = "Exchange deposit")
        val pairing = PairFixtures.payloadOf(listOf(PairFixtures.ethereumAccount(0, "Demo 0"))).copy(addressBook = listOf(renamed))

        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    PairReviewScreen(
                        pairing = pairing,
                        alreadyPaired = true,
                        error = null,
                        onSave = {},
                        onCancel = {},
                        onLock = {},
                        book = PairBookDiff.diff(listOf(ADDRESS_BOOK_ALICE), listOf(renamed)),
                    )
                }
            }
        }

        compose.onNodeWithText("CHANGED · 1").assertExists()
        compose.onNodeWithText("Was named Alice").assertExists()
        compose.onAllNodesWithText("unchanged", substring = true).assertCountEquals(0)
    }

    /** A name with a direction character shows without it, and a name with nothing visible left shows its address in groups (issue #3230). */
    @Test
    fun aNameWithADirectionCharacterShowsPlainAndABlankNameShowsItsAddressInGroups() {
        val bidi = AddressBookEntry("5f0c2a1e-0006", ATTACKER, "Bob\u202E", null)
        val blank = AddressBookEntry("5f0c2a1e-0007", "0x8617E340B3D01FA5F11F306F4090FD50E238070D", " \u202E ", null)
        val scanned = listOf(bidi, blank)
        val pairing = PairFixtures.payloadOf(listOf(PairFixtures.ethereumAccount(0, "Demo 0"))).copy(addressBook = scanned)

        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    PairReviewScreen(
                        pairing = pairing,
                        alreadyPaired = true,
                        error = null,
                        onSave = {},
                        onCancel = {},
                        onLock = {},
                        book = PairBookDiff.diff(emptyList(), scanned),
                    )
                }
            }
        }

        // The name shows without its direction character; the blank name's title is its address in groups, as well as the address line under it.
        compose.onNodeWithText("NEW · 2").assertExists()
        compose.onNodeWithText("Bob").assertExists()
        compose.onAllNodesWithText(AddressGroups.group(blank.address)).assertCountEquals(2)
    }

    /** An old name shows as plain text, and an old name with nothing visible left says so (issue #3234). */
    @Test
    fun theWasNamedLineShowsAPlainOldNameOrSaysItHadNoName() {
        val bidiOld = ADDRESS_BOOK_ALICE.copy(name = "Alice\u202E")
        val blankOld = ADDRESS_BOOK_COLD.copy(name = " \u202E ")
        val stored = listOf(bidiOld, blankOld)
        val scanned = listOf(ADDRESS_BOOK_ALICE.copy(name = "Carol"), ADDRESS_BOOK_COLD.copy(name = "Dana"))
        val pairing = PairFixtures.payloadOf(listOf(PairFixtures.ethereumAccount(0, "Demo 0"))).copy(addressBook = scanned)

        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    PairReviewScreen(
                        pairing = pairing,
                        alreadyPaired = true,
                        error = null,
                        onSave = {},
                        onCancel = {},
                        onLock = {},
                        book = PairBookDiff.diff(stored, scanned),
                    )
                }
            }
        }

        compose.onNodeWithText("Was named Alice").assertExists()
        compose.onNodeWithText("Had no name before.").assertExists()
    }

    /** An entry whose name reads as an address shows its address in place of the name, and a note says why; a plain or blank name has no note (#3264). */
    @Test
    fun anAddressLikeNameSaysWhyItIsNotUsed() {
        val addressLike = AddressBookEntry("5f0c2a1e-0008", ATTACKER, "0x71C7 656E \u2026 976F", null)
        val plain = AddressBookEntry("5f0c2a1e-0009", "0x8617E340B3D01FA5F11F306F4090FD50E238070D", "Landlord", null)
        val blank = AddressBookEntry("5f0c2a1e-0010", "0x52908400098527886E0F7030069857D2E4169EE7", " \u202E ", null)
        val scanned = listOf(addressLike, plain, blank)
        val pairing = PairFixtures.payloadOf(listOf(PairFixtures.ethereumAccount(0, "Demo 0"))).copy(addressBook = scanned)

        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    PairReviewScreen(
                        pairing = pairing,
                        alreadyPaired = true,
                        error = null,
                        onSave = {},
                        onCancel = {},
                        onLock = {},
                        book = PairBookDiff.diff(emptyList(), scanned),
                    )
                }
            }
        }

        compose.onAllNodesWithText("0x71C7", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText(AddressGroups.group(ATTACKER)).assertCountEquals(2)
        compose.onAllNodesWithText(ADDRESS_LIKE_NAME_REASON).assertCountEquals(1)
        val order = listOf(AddressGroups.group(ATTACKER), ADDRESS_LIKE_NAME_REASON, "Landlord").map { text ->
            compose.onAllNodesWithText(text).fetchSemanticsNodes().maxOf { it.boundsInRoot.top }
        }
        assertTrue("the note sits under the address-like entry, above the next one: $order", order.zipWithNext().all { (a, b) -> a < b })
    }

    /**
     * A Changed entry whose old name reads as an address does not print that name as "Was named ...": a note says it is not shown. A Removed entry
     * whose name reads as an address gets the same note as a New one (#3264).
     */
    @Test
    fun anAddressLikeOldOrRemovedNameIsNotShown() {
        val renamed = ADDRESS_BOOK_ALICE.copy(name = "Landlord")
        val removed = AddressBookEntry("5f0c2a1e-0011", "0x52908400098527886E0F7030069857D2E4169EE7", "0x9A3F 12BC \u2026 44E1", null)
        val stored = listOf(ADDRESS_BOOK_ALICE.copy(name = "0x71C7 656E \u2026 976F"), removed)
        val scanned = listOf(renamed)
        val pairing = PairFixtures.payloadOf(listOf(PairFixtures.ethereumAccount(0, "Demo 0"))).copy(addressBook = scanned)

        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    PairReviewScreen(
                        pairing = pairing,
                        alreadyPaired = true,
                        error = null,
                        onSave = {},
                        onCancel = {},
                        onLock = {},
                        book = PairBookDiff.diff(stored, scanned),
                    )
                }
            }
        }

        compose.onNodeWithText("CHANGED · 1").assertExists()
        compose.onNodeWithText("REMOVED · 1").assertExists()
        compose.onAllNodesWithText("0x71C7", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("0x9A3F", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("Was named", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("Its old name looks like part of an address, so it is not shown.").assertCountEquals(1)
        compose.onAllNodesWithText(ADDRESS_LIKE_NAME_REASON).assertCountEquals(1)
    }

    private companion object {
        const val ATTACKER = "0xfB6916095ca1df60bB79Ce92cE3Ea74c37c5d359"
    }
}
