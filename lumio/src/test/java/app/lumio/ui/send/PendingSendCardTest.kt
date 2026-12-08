package app.lumio.ui.send

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Pending Send card of the sent screen: shown while the send is not confirmed, and its Cancel This Send row calls back. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h1000dp-port-420dpi")
class PendingSendCardTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun showSent(arrived: Boolean, onCancel: () -> Unit) {
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    SendOnItsWayPage(
                        headline = "Your ETH Is on Its Way",
                        summary = "4.85 ETH to 0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2",
                        network = "Ethereum",
                        timing = "Waiting for the network to confirm the transaction.",
                        recipient = "0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2",
                        signedAtMs = 0L,
                        sentAtMs = 0L,
                        arrived = arrived,
                        explorerLabel = "View on Explorer",
                        onExplorer = {},
                        onDone = {},
                        onCancel = onCancel,
                        backLabel = "Back",
                        onBack = {},
                        onLock = {},
                    )
                }
            }
        }
    }

    @Test
    fun aPendingSendShowsItsCardWithTheCancelRow() {
        showSent(arrived = false) {}
        compose.onNodeWithText("Pending Send").assertExists()
        compose.onNodeWithText("Every attempt, and what you can still change").assertExists()
        compose.onNodeWithText("Cancel This Send").assertExists()
        compose.onNodeWithText("Wrong address or amount? Lumio can try to stop it before it confirms.").assertExists()
    }

    @Test
    fun aConfirmedSendShowsNoPendingSendCard() {
        showSent(arrived = true) {}
        compose.onAllNodesWithText("Pending Send").assertCountEquals(0)
        compose.onAllNodesWithText("Cancel This Send").assertCountEquals(0)
    }

    @Test
    fun theCancelRowCallsItsCallbackOnce() {
        var cancels = 0
        showSent(arrived = false) { cancels++ }
        compose.onNodeWithText("Cancel This Send").performClick()
        assertEquals(1, cancels)
    }
}
