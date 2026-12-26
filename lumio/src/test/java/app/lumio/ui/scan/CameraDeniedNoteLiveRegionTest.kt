package app.lumio.ui.scan

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The camera-refused note on a Lumio scan screen is announced politely, as the unreadable-code notice is (WCAG 4.1.3, #2918). */
@RunWith(RobolectricTestRunner::class)
class CameraDeniedNoteLiveRegionTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun deniedNoteIsPoliteLiveRegion() {
        compose.setContent { LumenTheme { ClearAirTheme { CameraDeniedNote(onOpenSettings = null) } } }

        compose.onNode(isPolite).assert(hasAnyDescendant(hasText(CAMERA_DENIED_TEXT)))
    }

    private companion object {
        val isPolite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
    }
}
