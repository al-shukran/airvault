package app.lumio.ui.market

import androidx.compose.ui.test.assertCountEquals
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.market.provider.ProviderFailure
import app.lumio.market.sign.SiteBroadcast
import app.lumio.market.sign.SiteSend
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the page of a send the network did not take says the site was told (#3972). */
@RunWith(RobolectricTestRunner::class)
class SiteSendPagesTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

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

    @Test fun systemBackOnTheSendingPageCallsClose() {
        var closed = 0
        compose.setContent { ClearAirTheme { SiteSendingPage("Ethereum", onClose = { closed++ }, onLock = {}) } }
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals(1, closed)
    }

    /** A send of the overlay whose bytes never reach the network, and the site's answer to it. */
    private fun openSend(): Pair<SiteSend, kotlinx.coroutines.Deferred<Result<*>>> {
        val scope = CoroutineScope(Dispatchers.Unconfined + Job())
        val sends = SiteSend(scope)
        val answer = scope.async { runCatching { sends.send("app.aave.com", SiteBroadcast("Ethereum") { CompletableDeferred<String>().await() }) } }
        assertTrue(sends.sending != null)
        return sends to answer
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun closeOnTheSendingOverlayAnswersTheSiteNotConfirmed() {
        val (sends, answer) = openSend()
        compose.setContent { ClearAirTheme { SiteSendOverlay(sends, onLock = {}) } }
        compose.onNodeWithContentDescription("Close").performClick()
        compose.waitForIdle()
        assertNull(sends.sending)
        assertTrue(answer.isCompleted)
        val failure = answer.getCompleted().exceptionOrNull() as ProviderFailure
        assertEquals("Lumio could not confirm that the transaction was sent. It may have reached Ethereum.", failure.message)
    }

    @Test fun systemBackOnTheSendingOverlayAnswersTheSiteNotConfirmed() {
        val (sends, answer) = openSend()
        compose.setContent { ClearAirTheme { SiteSendOverlay(sends, onLock = {}) } }
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertNull(sends.sending)
        assertTrue(answer.isCompleted)
    }

    @Test fun theSiteWasToldWhenNoRetryIsOffered() = told(onTryAgain = null)
}
