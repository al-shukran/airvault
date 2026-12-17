package app.lensly.ui.profile

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.lensly.app.StyleEdits
import app.lensly.app.TextEdit
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The batch style editor's Label field speaks what Keep and Clear mean: an untouched Label says each account keeps its label, and a
 * cleared one says it is removed from every account (#4238).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
class StyleAccountsSpeechTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun aKeptLabelSpeaksThatEachAccountKeepsItsLabel() {
        showStyleAccounts(label = TextEdit.Keep)

        compose.onNode(hasClickAction() and hasContentDescription("Label") and hasStateDescription("Keep each account's label")).assertExists()
    }

    @Test
    fun aClearedLabelSpeaksThatItIsRemovedFromEveryAccount() {
        showStyleAccounts(label = TextEdit.Clear)

        compose.onNode(hasClickAction() and hasContentDescription("Label") and hasStateDescription("Cleared from every account")).assertExists()
    }

    private fun showStyleAccounts(label: TextEdit) {
        compose.setContent {
            StyleAccountsScreen(
                count = 4,
                edits = StyleEdits(label = label),
                onFocus = {},
                onKey = {},
                onBackspace = {},
                onPickColour = {},
                onPickIcon = {},
                onClear = {},
                onResetStyle = {},
                onSave = {},
            )
        }
    }
}
