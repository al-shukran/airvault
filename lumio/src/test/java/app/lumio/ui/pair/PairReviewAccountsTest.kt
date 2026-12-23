package app.lumio.ui.pair

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.airvault.core.model.AddressGroups
import app.lensly.core.solana.SolanaAccount
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.pair.PairAccountDiff
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairedWallet
import app.lumio.ui.screenshot.LUMIO_DARK_QUALIFIERS
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Update page of a pairing for an already-paired wallet lists the accounts it adds and removes, each with its full address in groups of 4 (issue
 * #1901). An update that adds an account waits for the box; one that only removes accounts does not (#3654).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
class PairReviewAccountsTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theUpdatePageListsAddedAndRemovedAccountsAndUpdateWaitsForTheBox() {
        val solanaKey = SolanaAccount.publicKey(PairFixtures.seed, 0)
        val stored = PairedWallet(
            id = "stored",
            name = "Demo",
            fingerprint = PairFixtures.fingerprint(PairFixtures.seed).toLong() and 0xFFFFFFFFL,
            createdAtMs = 1L,
            bitcoin = emptyList(),
            evmAccounts = PairFixtures.evmAccounts(1),
            solana = listOf(solanaKey),
        )
        val pairing = PairFixtures.payloadOf(listOf(PairFixtures.ethereumAccount(0, "Demo 0"), PairFixtures.ethereumAccount(1, "Trading")))
        val diff = PairAccountDiff.diff(stored, pairing)
        assertEquals(false, diff.conflict)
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
                        added = diff.added,
                        removed = diff.removed,
                        ticked = ticked,
                        onTick = { ticked = it },
                    )
                }
            }
        }

        compose.onNodeWithText("ADDED · 1").assertExists()
        compose.onNodeWithText("Trading").assertExists()
        compose.onNodeWithText("Ethereum App · m/44'/60'/1'/0/0").assertExists()
        compose.onNodeWithText(AddressGroups.group(PairFixtures.address(PairFixtures.seed, 1))).assertExists()
        compose.onNodeWithText("REMOVED · 1").assertExists()
        compose.onNodeWithText("Solana App · m/44'/501'/0'").assertExists()
        compose.onNodeWithText(AddressGroups.group(SolanaAccount.addressOf(solanaKey))).assertExists()
        compose.onNodeWithText("This wallet is already paired. Saving makes its names, labels, groups and accounts match Lensly.").assertExists()
        compose.onAllNodesWithText("Update").assertCountEquals(1)
        compose.onNodeWithText(REPAIR_CHECK).assertExists()
        compose.onNodeWithText(REPAIR_HINT).assertExists()
        compose.onNodeWithText("Update").assertIsNotEnabled()
        compose.onAllNodes(isToggleable()).assertCountEquals(1)
        compose.onNodeWithText(REPAIR_TICK).performScrollTo().performClick()
        compose.onNodeWithText("Update").assertIsEnabled()
        compose.onAllNodesWithText(REPAIR_HINT).assertCountEquals(0)
    }

    @Test
    fun anUpdateThatOnlyRemovesAnAccountNeedsNoTick() {
        val stored = PairedWallet(
            id = "stored",
            name = "Demo",
            fingerprint = PairFixtures.fingerprint(PairFixtures.seed).toLong() and 0xFFFFFFFFL,
            createdAtMs = 1L,
            bitcoin = emptyList(),
            evmAccounts = PairFixtures.evmAccounts(2),
        )
        val pairing = PairFixtures.payloadOf(listOf(PairFixtures.ethereumAccount(0, "Demo 0")))
        val diff = PairAccountDiff.diff(stored, pairing)
        assertEquals(1, diff.removed.size)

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
                        added = diff.added,
                        removed = diff.removed,
                    )
                }
            }
        }

        compose.onNodeWithText("Update").assertIsEnabled()
        compose.onAllNodes(isToggleable()).assertCountEquals(0)
    }
}
