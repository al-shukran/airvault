package app.lumio.ui.wallets

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import app.airvault.core.model.AccountId
import app.airvault.core.model.AddressGroups
import app.airvault.core.model.ChainId
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.ClearAirType
import app.lumio.data.Clock
import app.lumio.data.net.Networks
import app.lumio.network.NetworkMode
import app.lumio.ui.kit.ADDRESS_LINE_TAG
import app.lumio.ui.kit.canonicalAddress
import app.lumio.wallets.WalletAccount
import app.lumio.wallets.WalletReads
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** The wallet page (C2): the change under its total, the page notice, and the note under a chain that did not answer, with its Retry. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WalletScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val ethereum: ChainId = Networks.evm(1L)

    /** The short form of [EVM_LOWER] in its checksum case: its first six and last four characters around an ellipsis. */
    private val SHORT_ADDRESS = canonicalAddress(EVM_LOWER).let { it.take(6) + "…" + it.takeLast(4) }

    private fun render(
        changePct: Double? = null,
        changeUsd: Double? = null,
        notice: String? = null,
        reads: WalletReads = WalletReads(),
        onRetry: (String) -> Unit = {},
        refreshing: Boolean = false,
        updatedAtMs: Long? = null,
        clock: Clock = Clock { NOW_MS },
        address: String = "0x" + "%040x".format(1),
    ) {
        compose.setContent {
            ClearAirTheme {
                WalletScreen(
                    mode = NetworkMode.MAINNET,
                    accounts = listOf(
                        WalletAccount(
                            walletId = "wallet-demo",
                            id = AccountId.of(ethereum, address),
                            index = 0,
                            networkName = "Ethereum",
                            coin = null,
                            balance = null,
                        ),
                    ),
                    tokenCounts = emptyMap(),
                    totalUsd = 1_000.0,
                    changePct = changePct,
                    changeUsd = changeUsd,
                    usdOf = { null },
                    showTotal = true,
                    showBalances = true,
                    refreshing = refreshing,
                    updatedAtMs = updatedAtMs,
                    notice = notice,
                    reads = reads,
                    onRetry = onRetry,
                    onAccount = {},
                    onRefresh = {},
                    clock = clock,
                )
            }
        }
    }

    @Test
    fun theChangeOfTheTotalShowsUnderIt() {
        render(changePct = -1.15, changeUsd = -1_728.13)

        compose.onNodeWithText("▼ 1.15% · −\$1,728.13 Today").assertIsDisplayed()
    }

    @Test
    fun thePageNoticeShowsForARead() {
        render(notice = "Some balances could not be refreshed.")

        compose.onNodeWithText("Some balances could not be refreshed.").assertIsDisplayed()
    }

    @Test
    fun aChainThatDidNotAnswerNamesItselfUnderItsIslandWithARetry() {
        render(reads = WalletReads(unreachable = setOf(ethereum)))

        // This chain keeps no balance, so the note says only that it could not be reached.
        compose.onNodeWithText("Couldn't reach Ethereum.").assertIsDisplayed()
        compose.onNodeWithText("Retry").assertIsDisplayed()
    }

    @Test
    fun retryReadsThatChainFamilyAgain() {
        var retried: String? = null
        render(reads = WalletReads(unreachable = setOf(ethereum)), onRetry = { retried = it })

        compose.onNodeWithText("Retry").performClick()

        assertEquals(Networks.EIP155, retried)
    }

    @Test
    fun retryIsHiddenWhileARefreshRunsAndTheNoteStays() {
        render(reads = WalletReads(unreachable = setOf(ethereum)), refreshing = true)

        // A Retry tapped during a refresh would do nothing, so the link is not shown until the refresh ends.
        compose.onNodeWithText("Couldn't reach Ethereum.").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("Retry").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun aReadThatRunsSaysCheckingInPlaceOfTheAge() {
        render(refreshing = true, updatedAtMs = NOW_MS - 3 * MINUTE_MS)

        assertTrue(compose.onAllNodesWithText("Checking…").fetchSemanticsNodes().isNotEmpty())
        assertTrue(compose.onAllNodesWithText("Updated 3 min ago").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun aNoticeShowsBesideTheUpdatedLineAndNeverReplacesIt() {
        render(notice = REFRESH_NOTICE, updatedAtMs = NOW_MS - 3 * MINUTE_MS)

        compose.onNodeWithText(REFRESH_NOTICE).assertIsDisplayed()
        compose.onNodeWithText("Updated 3 min ago").assertIsDisplayed()
    }

    @Test
    fun anAccountRowWritesItsAddressInTheShortFormInTheDescriptionFont() {
        render(address = EVM_LOWER)

        // The short address and the summary sit on one line: the address run is in the address font, and the summary in the sans description style.
        val layout = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(SHORT_ADDRESS, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layout)
        val drawn = layout.first().layoutInput
        assertEquals(ClearAirType.body.fontFamily, drawn.style.fontFamily)
        assertTrue(drawn.text.spanStyles.any { it.item.fontFamily == ClearAirType.address.fontFamily && it.start == 0 && it.end == SHORT_ADDRESS.length })
        assertTrue(compose.onAllNodesWithTag(ADDRESS_LINE_TAG, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun anAccountRowSpeaksTheWholeAddressGroupByGroup() {
        render(address = EVM_LOWER)

        // The short form is drawn, but the address is spoken in full, in its checksum case, group by group.
        compose.onNodeWithContentDescription(AddressGroups.group(canonicalAddress(EVM_LOWER)).split(" ").joinToString(", "), useUnmergedTree = true).assertExists()
    }

    private companion object {
        const val NOW_MS = 1_700_000_000_000L
        const val EVM_LOWER = "0xf278cf59f5d0e2a6d0c3c2f4a9d2a3d9f25c1cdb"
        const val MINUTE_MS = 60_000L
        const val REFRESH_NOTICE = "Some balances could not be refreshed. The last known balances are shown."
    }
}
