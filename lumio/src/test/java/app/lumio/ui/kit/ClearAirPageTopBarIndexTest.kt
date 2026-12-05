package app.lumio.ui.kit

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import app.lensly.ui.theme.ClearAirTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** A page top bar with an index, such as the account page's "PulsarNova #5", shows the index after the title (#1427, frame p1-06). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ClearAirPageTopBarIndexTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theTopBarShowsTheNameAndThenTheIndex() {
        compose.setContent { ClearAirTheme { ClearAirPageTopBar(title = "PulsarNova", backLabel = "Accounts", onBack = {}, onLock = {}, index = "#5") } }

        compose.onNodeWithText("PulsarNova").assertIsDisplayed()
        compose.onNodeWithText("#5").assertIsDisplayed()
    }

    @Test
    fun aTopBarWithoutAnIndexShowsNoIndex() {
        compose.setContent { ClearAirTheme { ClearAirPageTopBar(title = "Account 6", backLabel = "Accounts", onBack = {}, onLock = {}) } }

        compose.onNodeWithText("Account 6").assertIsDisplayed()
        compose.onAllNodesWithText("#5").assertCountEquals(0)
    }
}
