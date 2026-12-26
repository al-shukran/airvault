package app.lensly.ui.wallet

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.lensly.core.wallet.Mnemonic
import app.lensly.ui.flow.RevealPart
import app.lensly.ui.flow.RevealStep
import app.lensly.ui.flow.RevealedSecret
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Show Secret countdown is a polite live region from the low time, 10 seconds, and not above it, so a screen reader hears the time run
 * out without a change every second (#4116). The words are the public BIP39 all-zero vector, not a real seed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
class ShowSecretCountdownLiveRegionTest {
    @get:Rule
    val compose = createComposeRule()

    private val secret = RevealedSecret.ofMnemonic(Mnemonic.of(List(23) { "abandon" } + "art"), null)

    @Test
    fun theCountdownAtTheLowTimeIsAPoliteLiveRegion() = assertCountdownIsLive(secondsLeft = 10, live = true)

    @Test
    fun theCountdownAboveTheLowTimeIsNotALiveRegion() = assertCountdownIsLive(secondsLeft = 11, live = false)

    private fun assertCountdownIsLive(secondsLeft: Int, live: Boolean) {
        compose.setContent {
            ShowSecretScreen(
                step = RevealStep.Revealed(secret = secret, part = RevealPart.WORDS, index = 0, secondsLeft = secondsLeft),
                passwordLength = 0,
                onKey = {},
                onBackspace = {},
                onSubmit = {},
                onShow = {},
                onMove = {},
                onSelect = {},
                onDone = {},
            )
        }
        val node = compose.onNodeWithText("Hides in $secondsLeft s", useUnmergedTree = true).fetchSemanticsNode()
        assertEquals(live, node.config.getOrNull(SemanticsProperties.LiveRegion) != null)
    }
}
