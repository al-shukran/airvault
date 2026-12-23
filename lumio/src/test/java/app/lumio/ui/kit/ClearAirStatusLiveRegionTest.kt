package app.lumio.ui.kit

import android.view.View
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.lensly.ui.theme.ClearAirTheme
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The status and note texts of the Lumio kit are a polite live region, so a change in them is announced (WCAG 4.1.3, #4117). */
@RunWith(RobolectricTestRunner::class)
class ClearAirStatusLiveRegionTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun alertNoteIsPoliteLiveRegion() {
        compose.setContent { ClearAirTheme { ClearAirAlertNote(text = ALERT) } }
        compose.onNode(hasText(ALERT) and isPolite).assertExists()
    }

    @Test
    fun noteIsPoliteLiveRegion() {
        compose.setContent { ClearAirTheme { ClearAirNote(text = NOTE) } }
        compose.onNode(hasText(NOTE) and isPolite).assertExists()
    }

    @Test
    fun statusMarkIsPoliteLiveRegion() {
        compose.setContent { ClearAirTheme { ClearAirStatusMark(glyph = "!", text = STATUS, tone = ClearAirTone.Failed) } }
        compose.onNode(hasText("! $STATUS") and isPolite).assertExists()
    }

    /** #4228: the "!" mark is decorative, so the status is spoken in its words alone; the drawn line keeps the mark. */
    @Test
    fun theWarningMarkIsNotSpoken() {
        compose.setContent { ClearAirTheme { ClearAirStatusMark(glyph = "!", text = STATUS, tone = ClearAirTone.Failed) } }
        compose.onNode(isPolite).assertExists()
        assertEquals(STATUS, compose.onNode(isPolite).fetchSemanticsNode().config[SemanticsProperties.Text].first().text)
    }

    /** #4228 (validation): what a screen reader gets through the platform node is the words once, with no "!". */
    @Test
    fun theScreenReaderHearsTheWordsOnceWithoutTheMark() {
        lateinit var view: View
        compose.setContent { view = LocalView.current; ClearAirTheme { ClearAirStatusMark(glyph = "!", text = STATUS, tone = ClearAirTone.Failed) } }
        val id = compose.onNode(isPolite).fetchSemanticsNode().id
        val info = compose.runOnIdle { view.accessibilityNodeProvider.createAccessibilityNodeInfo(id) }
        assertEquals(STATUS, info?.text?.toString())
    }

    private companion object {
        const val ALERT = "Anyone can create a token with any name."
        const val NOTE = "No tokens added yet."
        const val STATUS = "Not sent"
        val isPolite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
    }
}
