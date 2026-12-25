package app.lumio.ui.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.ui.explore.LearnArticles
import app.lumio.ui.screenshot.LUMIO_DARK_QUALIFIERS
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The About page's layout against the approved frame p2-52. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
class AboutSettingsLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private fun showAbout(onAirGap: () -> Unit = {}) {
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    AboutSettingsPage(version = "0.1.0", onLicences = {}, onAirGap = onAirGap, offline = null, onLock = {}, onBack = {})
                }
            }
        }
    }

    @Test
    fun theAirGapRowSitsWhereTheFrameDrawsItAndOpensTheArticle() {
        var opened = 0
        showAbout { opened++ }
        compose.onNodeWithText(LearnArticles.find("air-gap")!!.readTime).assertIsDisplayed()
        compose.onNodeWithText("How the Air Gap Works").performClick()
        assertEquals(1, opened)
    }

    @Test
    fun theDataSourcesFollowTheFrameContent() {
        showAbout()
        val airGap = compose.onNodeWithText("How the Air Gap Works").fetchSemanticsNode().positionInRoot
        val sources = compose.onNodeWithText("Data Sources", ignoreCase = true).fetchSemanticsNode().positionInRoot
        assertTrue(sources.y > airGap.y, "Data Sources sits after the frame's last element")
    }

    @Test
    fun theDataSourcesListNamesHyperliquidAndLighter() {
        showAbout()
        compose.onNodeWithText("Trading Apps", useUnmergedTree = true).fetchSemanticsNode()
        compose.onNodeWithText("Hyperliquid and Lighter", useUnmergedTree = true).fetchSemanticsNode()
    }
}
