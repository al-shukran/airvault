package app.lumio.ui.shell

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.network.NetworkMode
import app.lumio.ui.kit.LumioTab
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** While the profile panel or the search sheet is open over a root tab, the tab is hidden from accessibility, and not once they close. */
@RunWith(RobolectricTestRunner::class)
class LumioRootHidesPageTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theRootIsHiddenWhileTheProfilePanelIsOpen() {
        setRoot()
        compose.onNodeWithContentDescription("Open the profile panel").performClick()
        compose.waitForIdle()
        assertTrue(hiddenNodes() > 0)

        compose.onNodeWithContentDescription("Close").performClick()
        compose.waitForIdle()
        assertEquals(0, hiddenNodes())
    }

    @Test
    fun theRootIsHiddenWhileTheSearchSheetIsOpen() {
        setRoot()
        compose.onNodeWithContentDescription("Search").performClick()
        compose.waitForIdle()
        assertTrue(hiddenNodes() > 0)

        compose.onNodeWithContentDescription("Close").performClick()
        compose.waitForIdle()
        assertEquals(0, hiddenNodes())
    }

    private fun setRoot() = compose.setContent {
        LumenTheme {
            ClearAirTheme {
                LumioRootScreen(
                    tab = LumioTab.HOME,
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
                    search = { Text("Search body") },
                ) { Text("Page body") }
            }
        }
    }

    private fun hiddenNodes(): Int = countHidden(compose.onRoot(useUnmergedTree = true).fetchSemanticsNode())

    private fun countHidden(node: SemanticsNode): Int =
        (if (node.config.contains(SemanticsProperties.HideFromAccessibility)) 1 else 0) + node.children.sumOf { countHidden(it) }
}
