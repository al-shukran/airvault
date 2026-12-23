package app.lensly.ui.sign

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityRecord
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import app.lensly.app.AddressBookEntry
import app.lensly.app.AddressNotes
import app.lensly.app.lookalikeWarningText
import app.lensly.ui.components.BannerTone
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lensly.ui.theme.LumenTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * A warning that joins a review after its first frame is announced: once it shows, a content change event is sent from a node that is a
 * polite live region and holds the warning's text. Two warnings arrive late, both with the Address Book read: the banner row that says the
 * read failed (#3600), and the lookalike warning under an address (#3621). Both looks are checked. The green "No warnings" line is not a
 * live region, so a banner that empties is not announced.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
class LateWarningLiveRegionTest {
    @get:Rule
    val compose = createComposeRule()

    private val first = RiskItem("This contract is not on the list Lensly knows.", BannerTone.Warning)
    private val late = RiskItem(ADDRESS_BOOK_UNREAD, BannerTone.Warning)
    private val saved = AddressBookEntry(id = "1", address = "0x1593d398aaaaaaaaaaaaaaaaaaaaaaaaaaaa5343", name = "Savings", label = null)

    @Test
    fun aWarningAddedToTheClearBannerIsAnnounced() = assertBannerAnnounces(clear = true, before = listOf(first))

    @Test
    fun theFirstWarningOfTheClearBannerIsAnnounced() = assertBannerAnnounces(clear = true, before = emptyList())

    @Test
    fun aWarningAddedToTheEarlierBannerIsAnnounced() = assertBannerAnnounces(clear = false, before = listOf(first))

    @Test
    fun theFirstWarningOfTheEarlierBannerIsAnnounced() = assertBannerAnnounces(clear = false, before = emptyList())

    @Test
    fun aLateLookalikeIsAnnouncedInTheClearLook() = assertLookalikeAnnounced(clear = true)

    @Test
    fun aLateLookalikeIsAnnouncedInTheEarlierLook() = assertLookalikeAnnounced(clear = false)

    @Test
    fun theClearNoWarningsLineIsNotALiveRegion() = assertNoLiveRegionWhenClean(clear = true)

    @Test
    fun theEarlierNoWarningsLineIsNotALiveRegion() = assertNoLiveRegionWhenClean(clear = false)

    private fun assertNoLiveRegionWhenClean(clear: Boolean) {
        compose.setContent { Look(clear) { RiskBanner(items = emptyList()) } }
        compose.onNodeWithText("No warnings").assertExists()
        assertTrue(liveRegions().isEmpty())
    }

    private fun assertBannerAnnounces(clear: Boolean, before: List<RiskItem>) {
        var items by mutableStateOf(before)
        assertAnnounced(clear, ADDRESS_BOOK_UNREAD, change = { items = before + late }) { RiskBanner(items = items) }
    }

    private fun assertLookalikeAnnounced(clear: Boolean) {
        var notes by mutableStateOf<AddressNotes?>(null)
        assertAnnounced(clear, lookalikeWarningText(saved), change = { notes = AddressNotes(internal = null, entry = null, lookalike = saved) }) {
            AddressNoteLines(notes = notes)
        }
    }

    private fun assertAnnounced(clear: Boolean, text: String, change: () -> Unit, body: @Composable () -> Unit) {
        val manager = ApplicationProvider.getApplicationContext<Context>().getSystemService(AccessibilityManager::class.java)
        shadowOf(manager).apply {
            setEnabled(true)
            setTouchExplorationEnabled(true)
            setEnabledAccessibilityServiceList(listOf(AccessibilityServiceInfo()))
        }
        compose.setContent { Look(clear, body) }
        settle()
        assertTrue("the warning is not shown before the change", liveRegions().none { text in texts(it) })
        val sentBefore = shadowOf(manager).sentAccessibilityEvents.size
        compose.runOnIdle(change)
        settle()
        val regions = liveRegions().filter { text in texts(it) }.map { it.id }.toSet()
        assertTrue("no polite live region holds the warning", regions.isNotEmpty())
        val announced = shadowOf(manager).sentAccessibilityEvents.drop(sentBefore)
            .any { it.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED && virtualIdOf(it) in regions }
        assertTrue("no content change event came from the live region that holds the warning", announced)
    }

    private fun settle() = repeat(3) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(500)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun liveRegions(): List<SemanticsNode> {
        val all = mutableListOf<SemanticsNode>()
        fun walk(node: SemanticsNode) {
            all += node
            node.children.forEach(::walk)
        }
        compose.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().forEach(::walk)
        return all.filter { it.config.getOrNull(SemanticsProperties.LiveRegion) != null }
    }

    private fun texts(node: SemanticsNode): String =
        ((node.config.getOrNull(SemanticsProperties.Text)?.map { it.text } ?: emptyList()) + node.children.map(::texts)).joinToString("\n")

    /** The virtual view an event came from: the high half of its source node id, which [AccessibilityRecord] keeps hidden. */
    private fun virtualIdOf(event: AccessibilityEvent): Int =
        ((AccessibilityRecord::class.java.getDeclaredMethod("getSourceNodeId").invoke(event) as Long) ushr 32).toInt()

    @Composable
    private fun Look(clear: Boolean, content: @Composable () -> Unit) = if (clear) ClearReviewTheme(content) else LumenTheme(content = content)
}
