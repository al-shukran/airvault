package app.lumio.ui.market

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.market.ConnectedSite
import app.lumio.market.MarketApps
import app.lumio.market.MarketChainFamily
import app.lumio.market.positions.PositionState
import app.lumio.market.sign.approval.ApprovalFixture
import app.lumio.market.provider.SiteOrigin
import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The marketplace's pages at 200% font on a short phone (#3889): nothing hides behind a button that the approved frames show. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h600dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LargeFontLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private fun show(content: @Composable () -> Unit) = compose.setContent {
        CompositionLocalProvider(LocalDensity provides Density(2f, 2f)) { LumenTheme { ClearAirTheme { content() } } }
    }

    private fun bounds(text: String, unmerged: Boolean = false) = compose.onNodeWithText(text, useUnmergedTree = unmerged).getUnclippedBoundsInRoot()

    private fun layout(text: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        return results.single()
    }

    @Test
    fun theWholeCodeShowsAboveTheButtons() {
        show { SiteShowPage(parts = listOf("ur:bytes/1-1/aeadaolazmjendeoti"), expires = true, onNext = {}, onCancel = {}, onBack = {}, onLock = {}) }

        val words = bounds("This code moves. Hold steady until Lensly shows the details.")
        val button = bounds("Next: Scan Lensly's Reply")
        assertTrue("the code ends at ${words.top}, the button starts at ${button.top}", words.top <= button.top)
    }

    @Test
    fun theScanTitleShowsAboveTheNote() {
        show { SiteScanPage(reading = null, notice = null, onText = {}, onBack = {}, onLock = {}) }

        val title = bounds("Point at Lensly's Reply")
        val note = bounds("Lensly showed something you didn't expect? Reject it there.")
        assertTrue("the title ends at ${title.bottom}, the note starts at ${note.top}", title.bottom <= note.top)
    }

    @Test
    fun thePositionNoteStartsItsLine() {
        val aave = MarketApps.ALL.first { it.name == "Aave" }
        show { PositionDetailScreen(aave, PositionState.None, hidden = false, offline = false, reading = false, nowMs = 0, onRetry = {}) }

        assertEquals(TextAlign.Start, layout("Changes happen on app.aave.com. Signing happens on Lensly.").layoutInput.style.textAlign)
    }

    @Test
    fun theQuestionMarkStaysWithTheHost() {
        val site = ConnectedSite(SiteOrigin.of("https://app.aave.com")!!, MarketChainFamily.ETHEREUM, "Aave", "Ethereum", "Demo 0")
        show { ConnectedSitesPage(listOf(site), offline = null, onBack = {}, onLock = {}, onDisconnect = {}) }

        compose.onNodeWithText("app.aave.com").performSemanticsAction(SemanticsActions.OnClick)

        val title = layout("Disconnect app.aave.com?")
        val last = title.lineCount - 1
        assertTrue("the last line holds the mark alone", title.getLineEnd(last) - title.getLineStart(last) > 1)
    }

    @Test
    fun aShortValueKeepsItsNamesLine() {
        val draft = ApprovalFixture.draft(BigInteger.valueOf(100_000_000))
        show { ApprovalSheet(draft, ApprovalFixture.facts(draft.approval), {}, {}) }

        val name = bounds("Account", unmerged = true)
        val value = bounds("Demo 0", unmerged = true)
        assertTrue("$name and $value are on two lines", name.top < value.bottom && value.top < name.bottom)
        val warning = bounds("Unlimited. This spender can move all your USDC, now and later.", unmerged = true)
        assertTrue("the warning is not before the rows", warning.bottom <= name.top)
    }
}
