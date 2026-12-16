package app.lumio.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.ui.firstrun.FirstRunPage
import app.lumio.ui.firstrun.FirstRunStep
import app.lumio.ui.gate.LumioUnavailableScreen
import app.lumio.ui.market.SiteSendingPage
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Page and section titles are headings, so TalkBack heading navigation reaches them (#4135). */
@RunWith(RobolectricTestRunner::class)
class PageTitleHeadingTest {

    @get:Rule
    val compose = createComposeRule()

    private fun assertHeading(text: String) {
        val node = compose.onNodeWithText(text).fetchSemanticsNode()
        assertTrue(node.config.contains(SemanticsProperties.Heading), "\"$text\" is not a heading")
    }

    @Test
    fun aFirstRunTitleIsAHeading() {
        compose.setContent {
            ClearAirTheme { FirstRunPage(step = FirstRunStep.values().first(), eyebrow = "Start", title = "Set Up Lumio", footer = {}) }
        }
        assertHeading("Set Up Lumio")
    }

    @Test
    fun anUnavailableTitleIsAHeading() {
        compose.setContent { ClearAirTheme { LumioUnavailableScreen(detail = null, onClose = {}) } }
        assertHeading("Not Available")
    }

    @Test
    fun aSitePageHeadingIsAHeading() {
        compose.setContent { ClearAirTheme { SiteSendingPage(network = "Ethereum", onClose = {}, onLock = {}) } }
        assertHeading("Sending to Ethereum")
    }

}
