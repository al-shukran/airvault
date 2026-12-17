package app.lumio.ui.market

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.market.BrowserVisit
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.kit.breakableHost
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val LONG_HOST = "app.governance-and-rewards-portal-for-long-term-holders.example-of-a-very-long-domain-name.finance"

/** The browser's bar, strip and Leave sheet: a host is never cut, and TalkBack hears "not in Lumio's list" with it. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h640dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BrowserBarTest {
    @get:Rule
    val compose = createComposeRule()

    private val opened = mutableListOf<String>()

    private fun show(visit: BrowserVisit, fontScale: Float) = compose.setContent {
        CompositionLocalProvider(LocalDensity provides Density(2f, fontScale)) {
            ClearAirTheme {
                BrowserScreen(visit, "Ethereum", AssetIconSpec.Bitcoin, onClose = {}, onLock = {}, onOpenLink = { opened += it }) { Box(it) }
            }
        }
    }

    @Test
    fun aLongHostWrapsInFullAtTwiceTheFontSize() {
        show(BrowserVisit("https://$LONG_HOST/") { false }, fontScale = 2f)
        val found = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(LONG_HOST, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(found)
        val layout = found.single()
        assertBreaksOnlyAfterHostMarks(layout)
        assertFalse(layout.hasVisualOverflow)
        assertEquals(LONG_HOST.breakableHost(), layout.layoutInput.text.text)
        assertEquals(LONG_HOST.breakableHost().length, layout.getLineEnd(layout.lineCount - 1, visibleEnd = true))
    }

    @Test
    fun anUnlistedSiteHasTheStripAndSaysSoWithItsHost() {
        show(BrowserVisit("https://beefy.finance/") { false }, fontScale = 1f)
        compose.onNodeWithText("beefy.finance").assertContentDescriptionEquals("beefy.finance, not in Lumio's list")
        compose.onNode(hasText("Not in Lumio's List") and hasText("Lumio does not know this site.")).assertIsDisplayed()
        compose.onNodeWithText("Ethereum · Not Connected", substring = true).assertIsDisplayed()
    }

    /** #4239: while the Leave sheet is open the page is hidden from accessibility, and it is reachable again once the sheet closes. */
    @Test
    fun theLeaveSheetHidesThePageWhileItIsOpen() {
        val visit = BrowserVisit("https://jup.ag/") { it == "jup.ag" }
        show(visit, fontScale = 1f)
        assertEquals(0, hiddenNodes())
        compose.runOnIdle { visit.link("https://x.com/a") }
        compose.onNodeWithText("Leave jup.ag?").assertIsDisplayed()
        assertTrue(hiddenNodes() > 0)
        compose.onNodeWithText("Stay on jup.ag").performClick()
        compose.onNodeWithText("Leave jup.ag?").assertDoesNotExist()
        assertEquals(0, hiddenNodes())
    }

    private fun hiddenNodes(): Int = countHidden(compose.onRoot(useUnmergedTree = true).fetchSemanticsNode())

    private fun countHidden(node: SemanticsNode): Int =
        (if (node.config.contains(SemanticsProperties.HideFromAccessibility)) 1 else 0) + node.children.sumOf { countHidden(it) }

    @Test
    fun aListedSiteHasNoStripAndItsHeldLinkAsksFirst() {
        val visit = BrowserVisit("https://jup.ag/") { it == "jup.ag" }
        show(visit, fontScale = 1f)
        compose.onNodeWithText("Not in Lumio's List").assertDoesNotExist()
        compose.runOnIdle { visit.link("https://x.com/a") }
        compose.onNodeWithText("Leave jup.ag?").assertIsDisplayed()
        compose.onNodeWithText("This link goes to x.com, another site that is not in Lumio's list.").assertIsDisplayed()
        compose.onNodeWithText("x.com is not connected. It has to ask before it can see your account.").assertIsDisplayed()
        compose.onNodeWithText("Stay on jup.ag").performClick()
        compose.onNodeWithText("Leave jup.ag?").assertDoesNotExist()
        assertEquals(emptyList<String>(), opened)
        compose.runOnIdle { visit.link("https://x.com/a") }
        compose.onNodeWithText("Open x.com").performClick()
        compose.runOnIdle { assertEquals(listOf("https://x.com/a"), opened) }
    }
}
