package app.lumio.ui.pair

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import app.lensly.ui.screenshot.SCREEN_DENSITY
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.ui.screenshot.LUMIO_DARK_QUALIFIERS
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Camera Denied words of Pair break after "read" at the goldens' density, as the approved frame p2-35 breaks them. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PairCameraDeniedWrapTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun wordsBreakAfterReadAsTheFrameDoes() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(SCREEN_DENSITY)) {
                LumenTheme {
                    ClearAirTheme {
                        PairWithLensly(
                            chrome = PairChrome.Onboarding,
                            progress = null,
                            status = "",
                            complete = false,
                            denied = true,
                            onOpenSettings = {},
                        ) { }
                    }
                }
            }
        }
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(PAIR_CAMERA_DENIED_TEXT, useUnmergedTree = true)
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val layout = layouts.single()
        assertEquals(2, layout.lineCount)
        assertEquals("Lumio needs the camera to read", PAIR_CAMERA_DENIED_TEXT.substring(0, layout.getLineEnd(0)).trim())
    }
}
