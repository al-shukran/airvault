package app.lensly.ui.gate

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lensly.ui.theme.ClearAirInkScheme
import app.lensly.ui.theme.CoverTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The gate pages are always dark (2026-12-11): each page sets the dark Lensly theme itself, so its text takes that theme's colours whatever
 * theme the caller is in. A colour read from the caller's theme would draw dark ink on the dark page under a light caller.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
class GatePageColoursTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun createPasswordTakesThePageColoursUnderALightCaller() {
        show(light = true) { create(CreatePasswordState(error = PolicyError.TooShort)) }
        assertCreateColours(error = "Needs $MIN_PASSWORD_LENGTH+ characters")
    }

    @Test
    fun createPasswordTakesThePageColoursUnderTheCoverTheme() {
        show(light = false) { create(CreatePasswordState(error = PolicyError.TooShort)) }
        assertCreateColours(error = "Needs $MIN_PASSWORD_LENGTH+ characters")
    }

    @Test
    fun createPasswordMismatchTakesThePageColoursUnderALightCaller() {
        show(light = true) { create(CreatePasswordState(step = CreateStep.Confirm, error = PolicyError.Mismatch)) }
        assertEquals(ClearAirInkScheme.onBackground, text("Confirm").colour())
        assertEquals(ClearAirInkScheme.onSurfaceVariant, text("STEP 2 OF 2").colour())
        assertEquals(ClearAirInkScheme.error, text("Does not match. Try again.").colour())
    }

    @Test
    fun unlockTakesThePageColoursUnderALightCaller() {
        show(light = true) {
            UnlockScreen(length = 0, busy = false, warning = eraseWarning(3), onKey = {}, onBackspace = {}, onSubmit = {})
        }
        assertEquals(ClearAirInkScheme.onBackground, text("Unlock").colour())
        assertEquals(ClearAirInkScheme.onSurfaceVariant, text("APPLICATION PASSWORD").colour())
        assertEquals(ClearAirInkScheme.onSurfaceVariant, text(eraseWarning(3)).colour())
    }

    @Test
    fun unavailableTakesThePageColoursUnderALightCaller() {
        show(light = true) { UnavailableScreen(onClose = {}) }
        assertEquals(ClearAirInkScheme.onBackground, text("Not Available").colour())
        assertEquals(ClearAirInkScheme.onSurface, text(UNAVAILABLE_MESSAGE).colour())
    }

    private fun assertCreateColours(error: String) {
        assertEquals(ClearAirInkScheme.onBackground, text("Set Password").colour())
        assertEquals(ClearAirInkScheme.onSurfaceVariant, text("STEP 1 OF 2").colour())
        assertEquals(ClearAirInkScheme.onSurfaceVariant, text(LOCK_WARNING).colour())
        assertEquals(ClearAirInkScheme.error, text(error).colour())
    }

    private fun show(light: Boolean, content: @Composable () -> Unit) {
        compose.setContent {
            if (light) MaterialTheme(colorScheme = lightColorScheme(), content = content) else CoverTheme(content)
        }
    }

    @Composable
    private fun create(state: CreatePasswordState) {
        CreatePasswordScreen(state = state, onKey = {}, onBackspace = {}, onSubmit = {})
    }

    private fun text(value: String): SemanticsNodeInteraction = compose.onNodeWithText(value, useUnmergedTree = true)

    private fun SemanticsNodeInteraction.colour(): Color {
        val layouts = mutableListOf<TextLayoutResult>()
        fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
        return layouts.single().layoutInput.style.color
    }

    private companion object {
        const val LOCK_WARNING = "Removing the screen lock makes the vault unreadable. The vault must then be restored from its backup."
    }
}
