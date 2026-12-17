package app.lumio.ui.kit

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.ui.market.Cover
import app.lumio.ui.shell.LumioPageScreen
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** While a sheet is open over a page, the page is hidden from accessibility, and it is reachable again once the sheet closes. */
@RunWith(RobolectricTestRunner::class)
class ClearAirSheetHidesPageTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun thePageIsHiddenWhileASheetIsOpenOverIt() {
        var sheetOpen by mutableStateOf(true)
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    LumioPageScreen(
                        title = "Page",
                        backLabel = null,
                        offline = null,
                        onBack = {},
                        onLock = {},
                        sheet = { ClearAirSheet(visible = sheetOpen, onClose = { sheetOpen = false }) { Text("Sheet body") } },
                    ) { Text("Page body") }
                }
            }
        }
        compose.waitForIdle()
        assertTrue(hiddenNodes() > 0)

        sheetOpen = false
        compose.waitForIdle()
        assertEquals(0, hiddenNodes())
    }

    /** #4239: a page covered by an overlay that a route draws outside the page's sheet slot is hidden while the overlay is open. */
    @Test
    fun thePageIsHiddenWhileAnOverlayOutsideItsSlotIsOpen() {
        var overlayOpen by mutableStateOf(true)
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    LumioPageScreen(title = "Page", backLabel = null, offline = null, onBack = {}, onLock = {}, overlayOpen = overlayOpen) { Text("Page body") }
                }
            }
        }
        compose.waitForIdle()
        assertTrue(hiddenNodes() > 0)

        overlayOpen = false
        compose.waitForIdle()
        assertEquals(0, hiddenNodes())
    }

    /** #4239 (validation): a sheet a page draws inside its content hides the page's top bar, and it stays reachable itself. */
    @Test
    fun aSheetInsideTheContentHidesTheTopBarButNotItself() {
        var sheetOpen by mutableStateOf(true)
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    LumioPageScreen(title = "Page title", backLabel = null, offline = null, onBack = {}, onLock = {}) {
                        Text("Page body")
                        ClearAirSheet(visible = sheetOpen, onClose = { sheetOpen = false }) { Text("Sheet body") }
                    }
                }
            }
        }
        compose.waitForIdle()
        assertTrue(hiddenAbove("Page title"))
        assertFalse(hiddenAbove("Sheet body"))

        sheetOpen = false
        compose.waitForIdle()
        assertFalse(hiddenAbove("Page title"))
    }

    /** #4239 (validation): a full-screen cover in the sheet slot, as the browser's sign and send pages are, hides the page under it. */
    @Test
    fun aCoverInTheSheetSlotHidesThePage() {
        var covered by mutableStateOf(true)
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    LumioPageScreen(
                        title = "Page title", backLabel = null, offline = null, onBack = {}, onLock = {},
                        sheet = { if (covered) Cover { Text("Cover body") } },
                    ) { Text("Page body") }
                }
            }
        }
        compose.waitForIdle()
        assertTrue(hiddenAbove("Page body"))
        assertFalse(hiddenAbove("Cover body"))

        covered = false
        compose.waitForIdle()
        assertFalse(hiddenAbove("Page body"))
    }

    private fun hiddenAbove(text: String): Boolean {
        var node: SemanticsNode? = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
        while (node != null) {
            if (node.config.contains(SemanticsProperties.HideFromAccessibility)) return true
            node = node.parent
        }
        return false
    }

    private fun hiddenNodes(): Int = countHidden(compose.onRoot(useUnmergedTree = true).fetchSemanticsNode())

    private fun countHidden(node: SemanticsNode): Int =
        (if (node.config.contains(SemanticsProperties.HideFromAccessibility)) 1 else 0) + node.children.sumOf { countHidden(it) }
}
