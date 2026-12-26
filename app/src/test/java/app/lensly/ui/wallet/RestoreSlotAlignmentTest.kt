package app.lensly.ui.wallet

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import app.lensly.ui.theme.LenslyClearTheme
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The approved frame of the restore screen puts the number and word of a filled slot at the start of the slot, so the numbers line up in
 * columns whatever the length of each word.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-port-mdpi")
class RestoreSlotAlignmentTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theNumberAndWordOfAFilledSlotStartAtTheSlotInset() {
        val words = listOf("art", "abandon", "zoo", "umbrella")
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
        for (number in 1..words.size) {
            val label = "Word $number of 24"
            // Merged: the slot that is pressed. Unmerged: the row holding the number and the word.
            val slot = compose.onNodeWithContentDescription(label).fetchSemanticsNode().boundsInRoot
            val row = compose.onNodeWithContentDescription(label, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertEquals(12f, row.left - slot.left, "$label is not at the start of its slot")
        }
    }
}
