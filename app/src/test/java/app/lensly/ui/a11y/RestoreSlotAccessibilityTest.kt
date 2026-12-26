package app.lensly.ui.a11y

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.wallet.RestoreEntryScreen
import app.lensly.ui.wallet.RestoreState
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A filled restore slot speaks its position label, never the word. Its accessibility node also keeps one fixed width whatever the
 * word's letter count, so the node's bounds do not narrow the word to its BIP39 length candidates.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-port-mdpi")
class RestoreSlotAccessibilityTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun everyFilledSlotHasTheSameAccessibilityWidthWhateverItsWordLength() {
        // One BIP39 word of each length, 3 to 8 letters.
        val words = listOf("art", "acid", "about", "absent", "abandon", "abstract")
        compose.setContent {
            LenslyClearTheme {
                RestoreEntryScreen(
                    state = RestoreState(words = words, activeIndex = words.size),
                    onKey = {},
                    onBackspace = {},
                    onPickSuggestion = {},
                    onEditWord = {},
                    onSubmit = {},
                )
            }
        }

        val slotWidths = mutableListOf<Float>()
        val hiddenWidths = mutableListOf<Float>()
        for (index in words.indices) {
            val label = "Word ${index + 1} of 24"
            // Merged: the slot button itself. Unmerged: the row that holds the number and the word, cleared to the position label.
            val slot = compose.onNodeWithContentDescription(label).fetchSemanticsNode()
            val hidden = compose.onNodeWithContentDescription(label, useUnmergedTree = true).fetchSemanticsNode()
            assertEquals(listOf(label), slot.config.getOrNull(SemanticsProperties.ContentDescription))
            assertTrue(slot.config.getOrNull(SemanticsProperties.Text).orEmpty().isEmpty(), "$label speaks no word text")
            assertTrue(hidden.config.getOrNull(SemanticsProperties.Text).orEmpty().isEmpty(), "$label hidden row holds no word text")
            slotWidths += slot.boundsInRoot.width
            hiddenWidths += hidden.boundsInRoot.width
        }

        // A row is split into equal weight slots, so the two columns may round to widths one pixel apart. Compare the widths
        // of slots in the same column: the words there differ in length (3, 5 and 7 letters on the left, 4, 6 and 8 on the right).
        for (column in 0..1) {
            val slotsInColumn = slotWidths.filterIndexed { index, _ -> index % 2 == column }
            val hiddenInColumn = hiddenWidths.filterIndexed { index, _ -> index % 2 == column }
            assertEquals(1, slotsInColumn.distinct().size, "slot widths in column $column differ by word length: $slotsInColumn")
            assertEquals(1, hiddenInColumn.distinct().size, "hidden slot row widths in column $column differ by word length: $hiddenInColumn")
            assertTrue(hiddenInColumn.first() > 0f, "the hidden slot row in column $column has no width")
        }
    }
}
