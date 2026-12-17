package app.lumio.ui.market

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.market.provider.SiteOrigin
import app.lumio.market.provider.SiteRequest
import app.lumio.ui.home.AssetIconSpec
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val HOST = "app.some-long-marketplace.example"

/** The Back buttons that name a site's host, at 200% font on w360dp (#4248): no line break falls inside a word of the host. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h600dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BackToHostLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private fun show(content: @Composable () -> Unit) = compose.setContent {
        CompositionLocalProvider(LocalDensity provides Density(2f, 2f)) { LumenTheme { ClearAirTheme { content() } } }
    }

    private fun backLayout(): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("Back to", substring = true, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        return results.single()
    }

    /** A line break between two letters or digits splits a word. The host breaks only after a dot, a hyphen or a break opportunity. */
    private fun assertNoBreakInsideAWord(layout: TextLayoutResult) {
        val text = layout.layoutInput.text.text
        for (line in 1 until layout.lineCount) {
            val at = layout.getLineStart(line)
            assertTrue("line $line breaks inside a word", !(text[at - 1].isLetterOrDigit() && text[at].isLetterOrDigit()))
        }
    }

    @Test
    fun theRefusedSheetBackKeepsTheHostWhole() {
        show { RefusedSheet(true, HOST, "This request can't be read.", null, onBack = {}) }

        assertNoBreakInsideAWord(backLayout())
    }

    @Test
    fun theUnknownNetworkBackKeepsTheHostWhole() {
        val origin = SiteOrigin.of("https://$HOST")!!
        show { NetworkSheet(visible = true, request = SiteRequest.UnknownNetwork(origin, 31337L), iconOf = { AssetIconSpec.Letter("U") }, onSwitch = {}, onDecline = {}) }

        assertNoBreakInsideAWord(backLayout())
    }

    @Test
    fun theFailedSendBackKeepsTheHostWhole() {
        show { SiteSendFailedPage(HOST, "Ethereum", unknown = false, words = "", onTryAgain = null, onDone = {}, onLock = {}) }

        assertNoBreakInsideAWord(backLayout())
    }
}
