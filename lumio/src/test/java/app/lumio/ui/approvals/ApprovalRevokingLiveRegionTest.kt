package app.lumio.ui.approvals

import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.approvals.ApprovalsFixture
import app.lumio.approvals.ApprovalsPage
import app.lumio.approvals.ApprovalCheck
import app.lumio.approvals.CONFIRMING
import app.lumio.approvals.NOT_CHECKED
import app.lumio.approvals.NOT_STARTED_BODY
import app.lumio.approvals.NOT_STARTED_TITLE
import app.lumio.approvals.REVOKING
import app.lumio.approvals.RevokeMark
import app.lumio.ui.home.AssetIconSpec
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** While a revoke runs, the Revoking and Confirming lines of its row are polite live regions (WCAG 4.1.3, #4266). */
@RunWith(RobolectricTestRunner::class)
class ApprovalRevokingLiveRegionTest {

    @get:Rule
    val compose = createComposeRule()

    private val isPolite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)

    @Test
    fun revokingAndConfirmingLinesArePoliteLiveRegions() {
        compose.setContent { Screen(ApprovalsFixture.page(ApprovalsFixture.done(ApprovalsFixture.LIST), ApprovalsFixture.REVOKING)) }
        compose.onNode(hasText(REVOKING) and isPolite, useUnmergedTree = true).assertExists()
        compose.onNode(hasText(CONFIRMING) and isPolite, useUnmergedTree = true).assertExists()
    }

    @Test
    fun aFailedRevokeLineIsAPoliteLiveRegion() {
        val marks = ApprovalsFixture.REVOKING.associateWith { RevokeMark.FAILED }
        compose.setContent { Screen(ApprovalsFixture.page(ApprovalsFixture.done(ApprovalsFixture.LIST), marks = marks)) }
        compose.onNode(hasText("Revoke failed") and isPolite, useUnmergedTree = true).assertExists()
    }

    /** A network that ends as Not checked is announced, as the count that rises is (#4267). */
    @Test
    fun anIncompleteNetworkRowIsAPoliteLiveRegion() {
        val checks = ApprovalsFixture.SCANNING + (ApprovalsFixture.ARBITRUM.chainId to ApprovalCheck.Incomplete)
        compose.setContent { Screen(ApprovalsFixture.page(checks)) }
        compose.onAllNodes(hasText(NOT_CHECKED) and isPolite, useUnmergedTree = true).assertCountEquals(1)
        // The announcement names the network, not the status alone.
        compose.onAllNodes(hasText("Arbitrum One") and hasText(NOT_CHECKED) and isPolite).assertCountEquals(1)
    }

    /** The note that says a network's approvals are not shown is announced with its title and body (#4267). */
    @Test
    fun theNotCheckedNoteIsAPoliteLiveRegion() {
        compose.setContent { Screen(ApprovalsFixture.page(ApprovalsFixture.FAILED)) }
        compose.onNode(hasText("Arbitrum One Was Not Checked") and hasText("Lumio could not check all of Arbitrum One", substring = true) and isPolite).assertExists()
    }

    /** A check that did not start says so as a live region too (#4267). */
    @Test
    fun theNotStartedNoteIsAPoliteLiveRegion() {
        compose.setContent { Screen(ApprovalsPage.NotStarted) }
        compose.onNode(hasText(NOT_STARTED_TITLE) and hasText(NOT_STARTED_BODY) and isPolite).assertExists()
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
                onRevoke = {},
                onCheckAgain = {},
                onRetry = {},
                onBack = {},
                onLock = {},
                onOpen = {},
            )
        }
    }
}
