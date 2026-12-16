package app.lumio.ui.wallets

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import app.lensly.ui.theme.ClearAirTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The line that says balances are being checked is a polite live region, so it is announced (WCAG 4.1.3, #4117). */
@RunWith(RobolectricTestRunner::class)
class WalletLoadingLiveRegionTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun checkingLineIsPoliteLiveRegion() {
        compose.setContent { ClearAirTheme { WalletLoadingContent() } }
        val isPolite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        compose.onNode(hasText("Checking…") and isPolite).assertExists()
    }
}
