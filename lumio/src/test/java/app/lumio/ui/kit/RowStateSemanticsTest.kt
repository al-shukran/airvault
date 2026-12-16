package app.lumio.ui.kit

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The state that a Lumio row or choice exposes to a screen reader: Selected, Checked or Expanded. */
@RunWith(RobolectricTestRunner::class)
class RowStateSemanticsTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theSelectedChoiceRowExposesSelectedAndTheOthersDoNot() {
        setContent {
            ClearAirChoiceSheet(
                title = "Sort",
                groups = listOf(ChoiceGroup(label = null, rows = listOf(
                    ChoiceRow(title = "Largest First", onPick = {}, selected = false),
                    ChoiceRow(title = "A to Z", onPick = {}, selected = true),
                ))),
            )
        }
        compose.onNodeWithText("A to Z").assertIsSelected()
        compose.onNodeWithText("Largest First").assertIsNotSelected()
    }

    @Test
    fun aSelectedRowExposesSelectedWithTheRadioRole() {
        setContent { ClearAirRow(title = "Savings", selected = true, onClick = {}) }
        compose.onNodeWithText("Savings").assertIsSelected().assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
    }

    @Test
    fun aCheckedRowExposesCheckedWithTheCheckboxRole() {
        setContent { ClearAirRow(title = "Ethereum", checked = true, onClick = {}) }
        compose.onNodeWithText("Ethereum").assertIsOn().assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
    }

    @Test
    fun aToggleRowExposesItsExpandedState() {
        var expanded by mutableStateOf(false)
        setContent { ClearAirRow(title = "Advanced", expanded = expanded, onClick = { expanded = !expanded }) }
        compose.onNodeWithText("Advanced").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
        compose.runOnUiThread { expanded = true }
        compose.onNodeWithText("Advanced").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
    }

    private fun setContent(content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.setContent {
            LumenTheme {
                ClearAirTheme { content() }
            }
        }
    }
}
