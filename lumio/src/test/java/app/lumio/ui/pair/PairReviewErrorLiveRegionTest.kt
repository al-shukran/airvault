package app.lumio.ui.pair

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.pair.PairFixtures
import app.lumio.ui.screenshot.LUMIO_DARK_QUALIFIERS
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A save error of the pairing review is a polite live region (WCAG 4.1.3, #4266). */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
class PairReviewErrorLiveRegionTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun aSaveErrorIsAPoliteLiveRegion() {
        val pairing = PairFixtures.payloadOf(listOf(PairFixtures.ethereumAccount(0, "Demo 0")))
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    PairReviewScreen(pairing = pairing, alreadyPaired = false, error = ERROR, onSave = {}, onCancel = {}, onLock = {})
                }
            }
        }
        compose.onNode(hasText(ERROR) and isPolite, useUnmergedTree = true).assertExists()
    }

    private companion object {
        const val ERROR = "Couldn't save the wallet. Try again."
        val isPolite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
    }
}
