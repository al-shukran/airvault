package app.lumio.ui.approvals

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.lensly.app.ADDRESS_LIKE_NAME_REASON
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.approvals.ApprovalKey
import app.lumio.approvals.ApprovalsFixture
import app.lumio.approvals.ApprovalsPage
import app.lumio.approvals.ApprovalsPages
import app.lumio.approvals.key
import app.lumio.tokens.TokenCatalog
import app.lumio.ui.home.AssetIconSpec
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What the Token Approvals screen shows and does in each state (#2762 T5). */
@RunWith(RobolectricTestRunner::class)
class TokenApprovalsScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private var revoked: ApprovalKey? = null
    private var retried: Long? = null
    private var checkedAgain = 0
    private var opened: app.lumio.approvals.UncheckedReason? = null

    private fun show(page: ApprovalsPage) {
        compose.setContent { Screen(page) }
    }

    @Composable
    private fun Screen(page: ApprovalsPage) = LumenTheme {
        ClearAirTheme {
            TokenApprovalsScreen(
                page = page,
                iconOf = { AssetIconSpec.Letter(it.symbol.take(1)) },
                networkIconOf = { AssetIconSpec.Letter("N") },
                backLabel = "Settings",
                offline = null,
                onRevoke = { revoked = it.key },
                onCheckAgain = { checkedAgain++ },
                onRetry = { retried = it },
                onBack = {},
                onLock = {},
                onOpen = { opened = it },
            )
        }
    }

    /** #3724: the row of a token only the owner added is marked as a custom token that is not verified, as a send's review marks it. */
    @Test
    fun theRowOfAnAddedTokenIsMarked() {
        show(
            ApprovalsPages.pageOf(
                ApprovalsFixture.NETWORKS, ApprovalsFixture.ACCOUNTS, ApprovalsFixture.ONE, ApprovalsFixture::tokenOf, { _, spender -> ApprovalsFixture.NAMES[spender] },
                customToken = { _, _ -> true },
            ),
        )
        compose.onNodeWithText(TokenCatalog.customTokenValue("cbETH"), useUnmergedTree = true).assertExists()
    }

    @Test
    fun checkingShowsEachNetworkAndNoClearPage() {
        show(ApprovalsFixture.page(ApprovalsFixture.SCANNING))
        compose.onNodeWithText("Checking 5 Networks").assertExists()
        compose.onNodeWithText("2 of 5").assertExists()
        compose.onAllNodesWithTag(APPROVALS_SEGMENT_TAG).assertCountEquals(5)
        compose.onAllNodesWithText("Waiting").assertCountEquals(2)
        compose.onAllNodesWithText("No Open Approvals").assertCountEquals(0)
    }

    @Test
    fun incompleteShowsTheNotFullyCheckedNoteAndItsRetry() {
        show(ApprovalsFixture.page(ApprovalsFixture.FAILED))
        compose.onNodeWithText("Arbitrum One Was Not Checked").assertExists()
        compose.onAllNodesWithText("No Open Approvals").assertCountEquals(0)
        compose.onNodeWithText("Try Arbitrum One Again").performClick()
        assertEquals(ApprovalsFixture.ARBITRUM.chainId, retried)
    }

    @Test
    fun incompleteWithNoRowStillShowsTheNote() {
        show(ApprovalsFixture.page(ApprovalsFixture.done(emptyList()) + (ApprovalsFixture.ARBITRUM.chainId to app.lumio.approvals.ApprovalCheck.Incomplete)))
        compose.onNodeWithText("Arbitrum One Was Not Checked").assertExists()
        compose.onAllNodesWithText("No Open Approvals").assertCountEquals(0)
    }

    @Test
    fun aCheckThatDidNotStartSaysSoUnderTheTitleAndChecksAgain() {
        // Lane b of the #3182 review: a failed setup read left a blank screen with no title and no way to retry.
        show(ApprovalsPage.NotStarted)
        compose.onNodeWithText("Token Approvals").assertExists()
        compose.onNodeWithText("Approvals Were Not Checked").assertExists()
        compose.onNodeWithText("Lumio could not start the check, so no approval is shown.").assertExists()
        compose.onAllNodesWithText("No Open Approvals").assertCountEquals(0)
        compose.onNodeWithText("Check Again").performClick()
        assertEquals(1, checkedAgain)
    }

    /** Frames no-network and no-address: the note says why nothing was checked, and its action opens the page that fixes it. */
    @Test
    fun nothingToCheckSaysWhyAndOpensThePageThatFixesIt() {
        show(ApprovalsPage.Unchecked(app.lumio.approvals.UncheckedReason.NO_NETWORK))
        compose.onNodeWithText("Approvals Were Not Checked").assertExists()
        compose.onNodeWithText(app.lumio.approvals.UncheckedReason.NO_NETWORK.body).assertExists()
        compose.onNodeWithText("Open Networks").performClick()
        assertEquals(app.lumio.approvals.UncheckedReason.NO_NETWORK, opened)
    }

    @Test
    fun clearShowsNoOpenApprovalsAndChecksAgain() {
        show(ApprovalsFixture.page(ApprovalsFixture.done(emptyList())))
        compose.onNodeWithText("No Open Approvals").assertExists()
        compose.onNodeWithText("Checked 12:41").assertExists()
        compose.onNodeWithText("Check Again").performClick()
        assertEquals(1, checkedAgain)
    }

    @Test
    fun listShowsTheRevokingRowAndARowTapStartsItsRevoke() {
        show(ApprovalsFixture.page(ApprovalsFixture.done(ApprovalsFixture.LIST), ApprovalsFixture.REVOKING))
        compose.onNodeWithText("Revoking").assertExists()
        compose.onNodeWithText("Confirming").assertExists()
        compose.onNodeWithText("Base · Aave v3 Pool").performScrollTo().performClick()
        assertEquals(ApprovalsFixture.LIST[2].key(), revoked)
    }

    /**
     * Decision 2026-12-10: a row whose revoke is confirming ignores taps. A second revoke of the same approval would be signed and sent at the next
     * nonce, and cost a second fee for nothing (lane a of the #3332 review).
     */
    @Test
    fun aRowBeingRevokedIgnoresTaps() {
        show(ApprovalsFixture.page(ApprovalsFixture.done(ApprovalsFixture.LIST), ApprovalsFixture.REVOKING))
        compose.onNodeWithText("Revoking").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(null, revoked)
    }

    /** #4134: a row whose revoke is confirming has no click action, so it is not announced as a button that does nothing. */
    @Test
    fun aRowBeingRevokedHasNoClickAction() {
        show(ApprovalsFixture.page(ApprovalsFixture.done(ApprovalsFixture.LIST), ApprovalsFixture.REVOKING))
        compose.onNode(hasClickAction() and hasAnyDescendant(hasText("Revoking")), useUnmergedTree = true).assertDoesNotExist()
    }

    /** #4229: a row whose revoke is confirming is one node in the merged tree, with its title and Revoking, so a screen reader reads it once. */
    @Test
    fun aRowBeingRevokedIsOneNodeWithItsTitleAndRevoking() {
        show(ApprovalsFixture.page(ApprovalsFixture.done(ApprovalsFixture.LIST), ApprovalsFixture.REVOKING))
        compose.onNode(hasText("USDT") and hasText("Revoking") and SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick)).assertExists()
    }

    /** #3386: the header of an account whose Display Name looks like part of an address says why under its Auto-Name, and so does a spender's row. */
    @Test
    fun anAccountAndASpenderWhoseNamesLookLikeAnAddressSayWhy() {
        val account = ApprovalsFixture.PULSAR.copy(name = "Air 1 5", addressLikeName = true)
        val row = ApprovalsFixture.row(ApprovalsFixture.BASE, "cbETH", account, ApprovalsFixture.AAVE_BASE)
        show(
            app.lumio.approvals.ApprovalsPages.pageOf(
                listOf(ApprovalsFixture.BASE), listOf(account), ApprovalsFixture.done(listOf(row), listOf(ApprovalsFixture.BASE)), ApprovalsFixture::tokenOf,
                { _, _ -> null }, addressLikeSpender = { it == ApprovalsFixture.AAVE_BASE },
            ),
        )
        compose.onNodeWithText("Air 1 5").assertExists()
        compose.onNodeWithText(ADDRESS_LIKE_NAME_REASON).assertExists()
        compose.onNodeWithText("$ADDRESS_LIKE_NAME_REASON\nBase · Unknown Spender").assertExists()
    }

    @Test
    fun aPlainAccountNameHasNoReason() {
        show(ApprovalsFixture.page(ApprovalsFixture.done(ApprovalsFixture.LIST)))
        compose.onAllNodesWithText(ADDRESS_LIKE_NAME_REASON, substring = true).assertCountEquals(0)
    }
}
