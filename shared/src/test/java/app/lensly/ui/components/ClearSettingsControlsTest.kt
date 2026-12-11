package app.lensly.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lensly.ui.theme.LenslyClearTheme
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The settings controls under the Lensly Clear look (#3517): the label of a chip has as much room above its line as below it, and a choice row
 * opens the kit's dialog with one radio row for each option and a Cancel button, whose click closes it without a change.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ClearSettingsControlsTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theLabelOfAChipIsCentredInItsBox() {
        compose.setContent { LenslyClearTheme { Box(Modifier.width(200.dp)) { Box(Modifier.testTag("chip")) { ClearHintChip(text = "Current") } } } }
        compose.waitForIdle()
        val box = compose.onNodeWithTag("chip").fetchSemanticsNode().boundsInRoot
        val line = compose.onNode(hasText("Current"), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val above = line.top - box.top
        val below = box.bottom - line.bottom
        assertTrue(abs(above - below) <= 1f, "chip label: $above px above, $below px below")
    }

    @Test
    fun aChoiceRowOpensTheKitDialogAndASelectionAppliesAndCloses() {
        var picked: Int? = null
        compose.setContent {
            LenslyClearTheme {
                ChoiceDialogRow(
                    label = "Bulk Cap",
                    value = "50",
                    options = listOf(10, 50, 100),
                    selected = 50,
                    optionLabel = { it.toString() },
                    onSelect = { picked = it },
                    dialogTitle = "Bulk cap",
                )
            }
        }
        compose.onNodeWithText("Bulk Cap · 50").performClick()
        compose.onNodeWithText("Bulk cap").assertIsDisplayed()
        compose.onNodeWithText("Cancel").assertIsDisplayed()
        compose.onNodeWithText("100").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Cancel").assertDoesNotExist()
        assertEquals(null, picked)
        compose.onNodeWithText("Bulk Cap · 50").performClick()
        compose.onNodeWithText("100").performClick()
        compose.waitForIdle()
        assertEquals(100, picked)
    }

}
