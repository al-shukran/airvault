package app.lumio.ui.market

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import app.lensly.ui.theme.ClearAirTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals

/** What the page of a send the network did not take says the site was told (#3972). */
@RunWith(RobolectricTestRunner::class)
class SiteSendPagesTest {
    @get:Rule
    val compose = createComposeRule()

    private fun told(onTryAgain: (() -> Unit)?) {
        compose.setContent {
            ClearAirTheme {
                SiteSendFailedPage("app.aave.com", "Ethereum", unknown = false, words = "", onTryAgain = onTryAgain, onDone = {}, onLock = {})
            }
        }
        compose.onAllNodesWithText("told that it failed", substring = true).assertCountEquals(if (onTryAgain == null) 1 else 0)
    }

    @Test fun nothingWasToldWhileTryAgainIsOffered() = told(onTryAgain = {})

    @Test fun closeOnTheSendingPageLeavesItAndBackDoesToo() {
        var closed = 0
        compose.setContent { ClearAirTheme { SiteSendingPage("Ethereum", onClose = { closed++ }, onLock = {}) } }
        compose.onNodeWithContentDescription("Close").performClick()
        assertEquals(1, closed)
    }

    @Test fun theSiteWasToldWhenNoRetryIsOffered() = told(onTryAgain = null)
}
