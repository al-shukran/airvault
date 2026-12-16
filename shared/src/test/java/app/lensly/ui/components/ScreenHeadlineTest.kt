package app.lensly.ui.components

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.lensly.ui.theme.LumenTheme
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A screen's headline is a heading, so TalkBack heading navigation reaches it (#4135). */
@RunWith(RobolectricTestRunner::class)
class ScreenHeadlineTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun aScreenHeadlineIsAHeading() {
        compose.setContent { LumenTheme { ScreenHeadline(text = "Settings") } }

        val node = compose.onNodeWithText("Settings", ignoreCase = true).fetchSemanticsNode()
        assertTrue(node.config.contains(SemanticsProperties.Heading), "The headline is not a heading")
    }
}
