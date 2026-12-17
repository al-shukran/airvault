package app.lensly.ui.sign

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.lensly.ui.theme.LumenTheme
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A review section's title is a heading, so TalkBack heading navigation reaches it (#4135), in both looks of the section. */
@RunWith(RobolectricTestRunner::class)
class ReviewSectionHeadingTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun aReviewSectionTitleIsAHeading() {
        compose.setContent { LumenTheme { ReviewSection(title = "Recipient") {} } }
        assertRecipientIsAHeading()
    }

    @Test
    fun aReviewSectionTitleIsAHeadingInTheClearLook() {
        compose.setContent { ClearReviewTheme { ReviewSection(title = "Recipient") {} } }
        assertRecipientIsAHeading()
    }

    private fun assertRecipientIsAHeading() {
        val node = compose.onNodeWithText("Recipient").fetchSemanticsNode()
        assertTrue(node.config.contains(SemanticsProperties.Heading), "The section title is not a heading")
    }
}
