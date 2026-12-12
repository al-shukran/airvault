package app.lensly.ui.sign

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import app.lensly.ui.components.BannerTone
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lensly.ui.theme.LumenTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A warning that joins the review's risk banner after its first frame, such as the Address Book row that shows once the read has failed, sits
 * in a polite live region with its text, so a screen reader announces it (#3600). Both looks of the banner are checked.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
class RiskBannerLiveRegionTest {
    @get:Rule
    val compose = createComposeRule()

    private val first = RiskItem("This contract is not on the list Lensly knows.", BannerTone.Warning)
    private val late = RiskItem(ADDRESS_BOOK_UNREAD, BannerTone.Warning)

    @Test
    fun aWarningAddedToTheClearBannerIsInALiveRegion() = assertLateWarningIsAnnounced(clear = true, before = listOf(first))

    @Test
    fun theFirstWarningOfTheClearBannerIsInALiveRegion() = assertLateWarningIsAnnounced(clear = true, before = emptyList())

    @Test
    fun aWarningAddedToTheEarlierBannerIsInALiveRegion() = assertLateWarningIsAnnounced(clear = false, before = listOf(first))

    @Test
    fun theFirstWarningOfTheEarlierBannerIsInALiveRegion() = assertLateWarningIsAnnounced(clear = false, before = emptyList())

    private fun assertLateWarningIsAnnounced(clear: Boolean, before: List<RiskItem>) {
        var items by mutableStateOf(before)
        compose.setContent { Look(clear) { RiskBanner(items = items) } }
        compose.waitForIdle()
        compose.runOnIdle { items = before + late }
        compose.onNode(politeRegionHolding(ADDRESS_BOOK_UNREAD), useUnmergedTree = true).assertExists()
    }

    private fun politeRegionHolding(text: String) =
        SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite) and hasAnyDescendant(hasText(text))

    @Composable
    private fun Look(clear: Boolean, content: @Composable () -> Unit) = if (clear) ClearReviewTheme(content) else LumenTheme(content = content)
}
