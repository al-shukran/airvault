package app.lensly.ui.wallet

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import app.lensly.ui.theme.LumenTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The name screen words its headline and line for one account or for several renamed at once (#3501). */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h914dp-port-mdpi")
class WalletNameBatchTextTest {

    @get:Rule
    val compose = createComposeRule()

    // ScreenHeadline shows its text in capitals, so the headline is matched as "NAME THEM" and "NAME IT".
    @Test
    fun severalAccountsRenamedAtOnceShowThePluralHeadlineAndLine() {
        showNameScreen(batch = true)

        compose.onNodeWithText("NAME THEM").assertIsDisplayed()
        compose.onNodeWithText("You can change them later.").assertIsDisplayed()
        compose.onAllNodesWithText("NAME IT").assertCountEquals(0)
        compose.onAllNodesWithText("You can change it later.").assertCountEquals(0)
    }

    @Test
    fun aSingleAccountKeepsTheSingularHeadlineAndLine() {
        showNameScreen(batch = false)

        compose.onNodeWithText("NAME IT").assertIsDisplayed()
        compose.onNodeWithText("You can change it later.").assertIsDisplayed()
        compose.onAllNodesWithText("NAME THEM").assertCountEquals(0)
        compose.onAllNodesWithText("You can change them later.").assertCountEquals(0)
    }

    private fun showNameScreen(batch: Boolean) {
        compose.setContent {
            LumenTheme {
                WalletNameScreen(
                    name = "",
                    onKey = {},
                    onBackspace = {},
                    onDone = {},
                    title = "Account Names",
                    batch = batch,
                )
            }
        }
    }
}
