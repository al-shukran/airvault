package app.lumio.ui.kit

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import app.lensly.ui.theme.ClearAirTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Each eye of a password field names the field it reveals, so two eyes on one screen are told apart (WCAG 2.4.6, #4110). */
@RunWith(RobolectricTestRunner::class)
class ClearAirEyeToggleLabelTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun hiddenEyeNamesItsField() {
        compose.setContent { ClearAirTheme { ClearAirEyeToggle(shown = false, field = "Confirm", onToggle = {}) } }
        compose.onNodeWithContentDescription("Show password for Confirm").assertExists()
    }

    @Test
    fun shownEyeNamesItsField() {
        compose.setContent { ClearAirTheme { ClearAirEyeToggle(shown = true, field = "Confirm", onToggle = {}) } }
        compose.onNodeWithContentDescription("Hide password for Confirm").assertExists()
    }
}
