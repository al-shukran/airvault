package app.lensly.ui.wallet

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The dice entry status is a polite live region that stays the same node while its text changes, so a screen reader is told when the
 * minimum is reached and Done is enabled (#4118).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
class DiceEntryStatusLiveRegionTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theStatusStaysOnePoliteLiveRegionAsItsTextChanges() {
        val minimum = EntropyTargets.minimumFor(EntropyMode.Dice)
        val full = EntropyTargets.fullStrengthFor(EntropyMode.Dice)
        var entered by mutableStateOf("")
        compose.setContent {
            DiceEntryScreen(
                mode = EntropyMode.Dice,
                entered = entered,
                minimumCount = minimum,
                fullStrengthCount = full,
                onSymbol = {},
                onBackspace = {},
                onDone = {},
            )
        }

        val below = politeNodeId("At least")
        entered = "1".repeat(minimum)
        val reached = politeNodeId("Minimum reached")
        entered = "1".repeat(full)
        val strong = politeNodeId("You may continue")

        assertEquals(below, reached, "the minimum is reached on the same live region")
        assertEquals(reached, strong, "full strength is reached on the same live region")
    }

    private fun politeNodeId(text: String): Int {
        val node = compose.onNodeWithText(text, substring = true, ignoreCase = true, useUnmergedTree = true).fetchSemanticsNode()
        assertEquals(LiveRegionMode.Polite, node.config.getOrNull(SemanticsProperties.LiveRegion))
        return node.id
    }
}
