package app.lumio.ui.shell

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.network.NetworkMode
import app.lumio.ui.kit.LumioTab
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** The Settings tab's top bar has no search icon, as frame p1-26 draws it; the other tabs keep theirs (#1431). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsTopBarSearchTest {
    @get:Rule
    val compose = createComposeRule()

    private fun showTab(tab: LumioTab) {
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    LumioRootScreen(
                        tab = tab,
                        mode = NetworkMode.MAINNET,
                        onMode = {},
                        panelWallets = emptyList(),
                        activeWalletId = null,
                        onWallet = {},
                        testNetworks = 0,
                        networkSentence = "",
                        offline = null,
                        onTab = {},
                        onScan = {},
                        onTestNetworks = {},
                        onPair = {},
                        onLock = {},
                        search = {},
                        content = {},
                    )
                }
            }
        }
    }

    @Test
    fun theSettingsTabHasNoSearchAction() {
        showTab(LumioTab.SETTINGS)

        compose.onNodeWithContentDescription("Lock").assertIsDisplayed()
        compose.onAllNodesWithContentDescription("Search").assertCountEquals(0)
    }

    @Test
    fun anotherTabKeepsItsSearchAction() {
        showTab(LumioTab.ACCOUNTS)

        compose.onNodeWithContentDescription("Search").assertIsDisplayed()
    }
}
