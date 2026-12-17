package app.lumio.ui.search

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.lensly.ui.theme.ClearAirTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The notice of the Add to Watchlist page is a polite live region (WCAG 4.1.3, #4266). */
@RunWith(RobolectricTestRunner::class)
class WatchlistNoticeLiveRegionTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theNoticeIsAPoliteLiveRegion() {
        compose.setContent {
            ClearAirTheme {
                WatchlistPicker(
                    query = "",
                    onQuery = {},
                    label = "Coins",
                    rows = emptyList(),
                    onToggle = {},
                    onBack = {},
                    onLock = {},
                    image = { null },
                    notice = NOTICE,
                )
            }
        }
        compose.onNode(hasText(NOTICE) and isPolite, useUnmergedTree = true).assertExists()
    }

    private companion object {
        const val NOTICE = "Couldn't add the coin. Try again."
        val isPolite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
    }
}
