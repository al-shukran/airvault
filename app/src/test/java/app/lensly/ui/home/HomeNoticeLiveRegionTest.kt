package app.lensly.ui.home

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The "Wallet Paired" confirmation on Home is a polite live region, so a screen reader announces it when the owner returns from pairing
 * (#4118). The node that holds the notice's text is the live region.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
class HomeNoticeLiveRegionTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theWalletPairedNoticeIsAPoliteLiveRegion() {
        compose.setContent {
            WalletHomeScreen(
                wallets = null,
                recent = null,
                readiness = null,
                nowMs = 0L,
                onOpen = {},
                onEdit = {},
                onPair = {},
                onCreate = {},
                onRestore = {},
                onScan = {},
                onActivity = {},
                onWallets = {},
                onSettings = {},
                onLock = {},
                onStartPairing = {},
                onNetworks = {},
                onTokens = {},
                onCatalog = {},
                onLockout = {},
                onBackup = {},
                notice = "Wallet Paired",
            )
        }
        compose.waitUntil(WAIT_MS) { compose.onAllNodesWithText("Wallet Paired", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        val node = compose.onNodeWithText("Wallet Paired", useUnmergedTree = true).fetchSemanticsNode()
        assertEquals(LiveRegionMode.Polite, node.config.getOrNull(SemanticsProperties.LiveRegion))
    }

    private companion object {
        const val WAIT_MS = 5_000L
    }
}
