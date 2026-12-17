package app.lumio.ui.approvals

import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.approvals.ApprovalsFixture
import app.lumio.approvals.ApprovalsPage
import app.lumio.approvals.CONFIRMING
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
