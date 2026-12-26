package app.lumio.ui.pair

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.pair.PairFixtures
import app.lumio.ui.screenshot.LUMIO_DARK_QUALIFIERS
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** While a save runs, the review's Save button is disabled, so a second tap does not start another save (#3666, #3680). */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
class PairReviewBusyTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun saveWalletIsDisabledWhileASaveRunsAndEnabledOtherwise() {
        val pairing = PairFixtures.payloadOf(listOf(PairFixtures.ethereumAccount(0, "Demo 0")))
        var busy by mutableStateOf(true)

        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    PairReviewScreen(
                        pairing = pairing,
                        alreadyPaired = false,
                        error = null,
                        onSave = {},
                        onCancel = {},
                        onLock = {},
                        busy = busy,
                    )
                }
            }
        }

        compose.onNodeWithText("Save Wallet").assertIsNotEnabled()
        compose.runOnUiThread { busy = false }
        compose.waitForIdle()
        compose.onNodeWithText("Save Wallet").assertIsEnabled()
    }
}
