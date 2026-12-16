package app.lumio.ui.market

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.text.TextLayoutResult
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.market.MarketApps
import app.lumio.ui.kit.breakableHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The marketplace's address field on the Explore page: what Enter opens, what shows under the field, and a domain that is never shortened. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h1400dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MarketFieldTest {

    @get:Rule
    val compose = createComposeRule()

    private val opened = mutableListOf<String>()

    private fun show() {
        compose.setContent {
            ClearAirTheme {
                ExploreMarketScreen(
                    apps = MarketApps.ALL, recent = emptyList(), onClear = {}, onNetwork = {}, onArticle = {}, onCategory = { _, _ -> }, onMore = {},
                    onOpen = { opened += it }, readerApps = emptySet(),
                )
            }
        }
    }

    private fun field() = compose.onNodeWithTag(MARKET_FIELD_TAG)

    private fun enter(text: String) {
        field().performTextReplacement(text)
        field().performImeAction()
        compose.waitForIdle()
    }

    private fun layoutOf(node: SemanticsNodeInteraction): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        return results.single()
    }

    private fun assertWhole(layout: TextLayoutResult, text: String) {
        assertEquals(text.breakableHost(), layout.layoutInput.text.text)
        assertBreaksOnlyAfterHostMarks(layout)
        assertFalse("cut", layout.didOverflowHeight)
        repeat(layout.lineCount) { assertFalse("ellipsis", layout.isLineEllipsized(it)) }
        assertEquals(text.breakableHost().length, layout.getLineEnd(layout.lineCount - 1, visibleEnd = true))
    }

    @Test
    fun aLongDomainIsNeverShortened() {
        val domain = "app.governance-and-rewards-portal-for-long-term-holders.example-of-a-very-long-domain-name.finance"
        show()

        field().performTextInput(domain)

        assertWhole(layoutOf(field()), domain)
        assertWhole(layoutOf(compose.onNodeWithText("Open $domain", useUnmergedTree = true)), "Open $domain")
    }

    @Test
    fun aTypedHostWithBreakOpportunitiesOpensAsTyped() {
        show()

        field().performTextInput("very-long.beefy.finance")
        field().performTextInput("x")
        field().performImeAction()
        compose.waitForIdle()

        assertEquals(listOf("https://very-long.beefy.financex"), opened)
    }

    @Test
    fun enterOpensOnlyASingleMatch() {
        show()

        listOf("swap", "u", "moonswap", "http://beefy.finance", "javascript:alert(1)", "beefy .finance", "").forEach(::enter)
        assertEquals(emptyList<String>(), opened)

        enter("uni")
        enter("app.aave.com")
        enter("https://Beefy.Finance/vault?x=1")

        assertEquals(listOf("https://app.uniswap.org", "https://app.aave.com", "https://beefy.finance"), opened)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun aHardwareEnterOpensAndAPastedLineBreakDoesNot() {
        show()

        field().performTextInput("beefy.finance\n")
        compose.waitForIdle()
        assertEquals(emptyList<String>(), opened)

        field().requestFocus()
        field().performKeyInput { pressKey(Key.Enter) }
        compose.waitForIdle()
        assertEquals(listOf("https://beefy.finance"), opened)
    }

    @Test
    fun aResultTakesThePagesPlaceAndOpensOnATap() {
        show()
        // The chip filters the list, not the results.
        compose.onNodeWithText("Solana").performClick()

        field().performTextInput("uni")

        compose.onNodeWithText("APPS").fetchSemanticsNode()
        compose.onNodeWithText("app.uniswap.org").fetchSemanticsNode()
        compose.onAllNodesWithText("Trade Perps").assertCountEquals(0)
        compose.onAllNodesWithText("Solana").assertCountEquals(0)
        compose.onNodeWithText("Uniswap").performClick()
        assertEquals(listOf("https://app.uniswap.org"), opened)
    }

    @Test
    fun anUnlistedHostSaysItIsNotInTheList() {
        show()

        field().performTextInput("beefy.finance")

        compose.onNodeWithText("WEB ADDRESS").fetchSemanticsNode()
        compose.onNodeWithText("Not in Lumio's list", useUnmergedTree = true).fetchSemanticsNode()
        compose.onNodeWithText("Lumio opens secure (https) addresses only, and never sends what you type to a search engine.").fetchSemanticsNode()
        // The host and the words are one node, so a screen reader reads them together.
        compose.onNodeWithText("Open beefy.finance").performClick()
        compose.onNodeWithText("Not in Lumio's list").performClick()
        assertEquals(listOf("https://beefy.finance", "https://beefy.finance"), opened)
    }

    @Test
    fun noMatchAndNotSecureSayWhyAndClearSearchEmptiesTheField() {
        show()

        field().performTextInput("moonswap")
        compose.onNodeWithText("No App Named “moonswap”").fetchSemanticsNode()
        compose.onNodeWithText("To open a site, type its full web address, such as app.symbiotic.fi.").fetchSemanticsNode()

        field().performTextReplacement("http://beefy.finance")
        compose.onNodeWithText("Not a Secure Address").fetchSemanticsNode()
        compose.onNodeWithText("Lumio opens secure (https) addresses only, so it does not open http://beefy.finance.").fetchSemanticsNode()

        compose.onNodeWithText("Clear Search").performClick()
        compose.onNodeWithText("Trade Perps").fetchSemanticsNode()

        field().performTextInput("uni")
        compose.onNodeWithContentDescription("Clear Text").performClick()
        compose.onNodeWithText("Search or type a web address").fetchSemanticsNode()
        compose.onNodeWithText("Trade Perps").fetchSemanticsNode()
    }
}
