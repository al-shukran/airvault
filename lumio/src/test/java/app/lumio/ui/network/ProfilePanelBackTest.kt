package app.lumio.ui.network

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.network.NetworkMode
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** System Back closes the open profile panel, and does not reach the page behind it. The panel's scrim is labelled Close. */
@RunWith(RobolectricTestRunner::class)
class ProfilePanelBackTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun systemBackDismissesTheOpenPanel() {
        var dismissed = 0
        var behind = 0
        var visible by mutableStateOf(true)
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    BackHandler { behind++ }
                    ProfilePanel(
                        visible = visible,
                        mode = NetworkMode.MAINNET,
                        testNetworks = 0,
                        networkSentence = "",
                        wallets = emptyList(),
                        activeWalletId = null,
                        onMode = {},
                        onScan = {},
                        onTestNetworks = {},
                        onWallet = {},
                        onPair = {},
                        onDismiss = {
                            dismissed++
                            visible = false
                        },
                    )
                }
            }
        }
        compose.onNodeWithText("Scan to Pay").assertIsDisplayed()
        compose.onNodeWithContentDescription("Close").assertIsDisplayed()

        back()

        assertEquals(1, dismissed)
        assertEquals(0, behind)
    }

    @Test
    fun aSecondBackDuringTheExitDoesNotReachThePageBehind() {
        var dismissed = 0
        var behind = 0
        var visible by mutableStateOf(true)
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    BackHandler { behind++ }
                    ProfilePanel(
                        visible = visible,
                        mode = NetworkMode.MAINNET,
                        testNetworks = 0,
                        networkSentence = "",
                        wallets = emptyList(),
                        activeWalletId = null,
                        onMode = {},
                        onScan = {},
                        onTestNetworks = {},
                        onWallet = {},
                        onPair = {},
                        onDismiss = {
                            dismissed++
                            visible = false
                        },
                    )
                }
            }
        }
        compose.onNodeWithText("Scan to Pay").assertIsDisplayed()
        compose.mainClock.autoAdvance = false

        back()
        // Part way through the exit: the panel is closing, and its animation has not ended.
        compose.mainClock.advanceTimeBy(50)
        back()
        compose.mainClock.advanceTimeBy(50)
        assertEquals(1, dismissed)
        assertEquals(0, behind)

        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        back()
        assertEquals(1, behind)
    }

    private fun back() = compose.runOnUiThread {
        compose.activity.onBackPressedDispatcher.onBackPressed()
        Snapshot.sendApplyNotifications()
    }
}
