package app.lensly.ui.components

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.theme.LumenTheme
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A slider speaks the value on screen, not its index (#4124). */
@RunWith(RobolectricTestRunner::class)
class SliderSpokenValueTest {

    @get:Rule
    val compose = createComposeRule()

    private val waits = listOf("5 s", "10 s", "30 s", "1 min")

    private fun slider() = compose.onNode(hasContentDescription("Longest Wait") and SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))

    private fun spoken() = slider().fetchSemanticsNode().config[SemanticsProperties.StateDescription]

    @Test
    fun aSliderSpeaksTheValueItShowsAndFollowsAStep() {
        compose.setContent {
            LumenTheme {
                SliderSetting(title = "Longest Wait", options = waits, selected = "10 s", label = { it }, onSelect = {})
            }
        }

        assertEquals("10 s", spoken())
        slider().performSemanticsAction(SemanticsActions.SetProgress) { setProgress -> setProgress(2f) }
        assertEquals("30 s", spoken())
    }

    @Test
    fun theClearLookSliderSpeaksTheValueItShowsAndFollowsAStep() {
        compose.setContent {
            LenslyClearTheme {
                SliderSetting(title = "Longest Wait", options = waits, selected = "10 s", label = { it }, onSelect = {})
            }
        }

        assertEquals("10 s", spoken())
        slider().performSemanticsAction(SemanticsActions.SetProgress) { setProgress -> setProgress(2f) }
        assertEquals("30 s", spoken())
    }
}
