package app.lumio.ui.kit

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.lensly.ui.theme.ClearAirTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** Each Lumio page title is a heading, so TalkBack heading navigation reaches it (WCAG 1.3.1, #2916). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ClearAirTopBarHeadingTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theRootTopBarTitleIsAHeading() {
        compose.setContent { ClearAirTheme { ClearAirRootTopBar(title = "Home", switcher = true, onPanel = {}, onSearch = {}, onLock = {}) } }

        compose.onNodeWithText("Home").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
    }

    @Test
    fun thePageTopBarTitleIsAHeading() {
        compose.setContent { ClearAirTheme { ClearAirPageTopBar(title = "PulsarNova", backLabel = "Accounts", onBack = {}, onLock = {}) } }

        compose.onNodeWithText("PulsarNova").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
    }
}
