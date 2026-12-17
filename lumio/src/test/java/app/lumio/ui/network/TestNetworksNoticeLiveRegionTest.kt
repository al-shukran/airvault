package app.lumio.ui.network

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.ui.home.AssetIconSpec
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The notice of the Test Networks page is a polite live region (WCAG 4.1.3, #4266). */
@RunWith(RobolectricTestRunner::class)
class TestNetworksNoticeLiveRegionTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theNoticeIsAPoliteLiveRegion() {
        compose.setContent {
            ClearAirTheme {
                TestNetworksScreen(
                    chains = emptyList(),
                    enabled = emptySet(),
                    notice = NOTICE,
                    onEnabled = { _, _ -> },
                    onAddCustom = {},
                    iconOf = { AssetIconSpec.Letter("E") },
                )
            }
        }
        compose.onNode(hasText(NOTICE) and isPolite, useUnmergedTree = true).assertExists()
    }

    private companion object {
        const val NOTICE = "Couldn't save the networks. Try again."
        val isPolite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
    }
}
