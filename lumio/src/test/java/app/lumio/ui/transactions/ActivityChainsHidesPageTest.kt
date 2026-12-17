package app.lumio.ui.transactions

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.center
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.text.TextLayoutResult
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.portfolio.ChainFamily
import app.lumio.transactions.ActivityFilter
import app.lumio.ui.shell.LumioPageScreen
import java.time.ZoneId
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** #4239: while the Chains sheet of the Activity page is open, the page is hidden from accessibility, and not once the sheet closes. */
@RunWith(RobolectricTestRunner::class)
class ActivityChainsHidesPageTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theActivityPageIsHiddenWhileTheChainsSheetIsOpen() {
        setPage()
        compose.waitForIdle()
        assertFalse(pageHidden("Activity"))
        assertFalse(pageHidden("No activity yet. Your first receive will appear here."))

        tapChainsPhrase()
        compose.waitUntil(timeoutMillis = 10_000) { pageHidden("Activity") }
        assertTrue(pageHidden("No activity yet. Your first receive will appear here."))

        // The sheet's scrim has no height under this short list, so the system back closes it, as a sheet does.
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertFalse(pageHidden("Activity"))
        assertFalse(pageHidden("No activity yet. Your first receive will appear here."))
    }

    /** Taps the phrase "all chains" in the filter sentence, a link that opens the Chains sheet. */
    private fun tapChainsPhrase() {
        val sentence = hasText("Showing all chains", substring = true)
        val node = compose.onNode(sentence).fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val text = node.config[SemanticsProperties.Text].first().text
        val phrase = layouts.single().getBoundingBox(text.indexOf("all chains") + 4)
        compose.onNode(sentence).performTouchInput { click(phrase.center) }
    }

    private fun setPage() = compose.setContent {
        LumenTheme {
            ClearAirTheme {
                LumioPageScreen(title = "Activity", backLabel = null, offline = null, onBack = {}, onLock = {}) {
                    ActivityList(
                        items = emptyList(),
                        filter = ActivityFilter(),
                        onFilter = {},
                        families = listOf(ChainFamily.EVM, ChainFamily.BTC),
                        names = emptyMap(),
                        spamHidden = 0,
                        showingSpam = true,
                        onShowSpam = {},
                        showBalance = true,
                        zone = ZoneId.of("UTC"),
                        nowMs = 1_000_000L,
                        onOpen = {},
                    )
                }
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
