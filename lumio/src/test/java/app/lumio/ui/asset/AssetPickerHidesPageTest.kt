package app.lumio.ui.asset

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.data.price.ChartFrame
import kotlin.test.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** #4239: while the Receive picker of an Asset page is open, the page is hidden from accessibility, and not once the picker closes. */
@RunWith(RobolectricTestRunner::class)
class AssetPickerHidesPageTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theAssetPageIsHiddenWhileTheReceivePickerIsOpen() {
        setPage()
        compose.waitForIdle()
        assertFalse(pageHidden("Receive"))

        compose.onNodeWithText("Receive").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { pageHidden("Receive") }

        compose.onNodeWithContentDescription("Close").performClick()
        compose.waitForIdle()
        assertFalse(pageHidden("Receive"))
    }

    private fun setPage() = compose.setContent {
        LumenTheme {
            ClearAirTheme {
                AssetPage(
                    name = "Bitcoin",
                    symbol = "BTC",
                    icon = { },
                    priceText = null,
                    change = null,
                    series = null,
                    range = ChartFrame.H1,
                    onRange = {},
                    watched = false,
                    onWatch = {},
                    held = null,
                    onHoldings = {},
                    accounts = listOf(CoinAccount(title = "Main account", detail = "0 BTC", address = "bc1qmain", trailing = null, onSend = null, onReceive = {})),
                    onBack = {},
                    onLock = {},
                    onAllActivity = {},
                    activity = {},
                )
            }
        }
    }

    /** Whether a node with this text, or one of its parents, is hidden from accessibility. */
    private fun pageHidden(text: String): Boolean =
        compose.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().any { hiddenFromAccessibility(it) }

    private fun hiddenFromAccessibility(node: SemanticsNode): Boolean {
        var current: SemanticsNode? = node
        while (current != null) {
            if (current.config.contains(SemanticsProperties.HideFromAccessibility)) return true
            current = current.parent
        }
        return false
    }
}
