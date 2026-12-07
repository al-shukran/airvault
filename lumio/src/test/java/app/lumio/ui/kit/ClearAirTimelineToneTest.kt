package app.lumio.ui.kit

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import app.lensly.ui.theme.ClearAirPalette
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LocalClearAirPalette
import app.lensly.ui.theme.LumenTheme
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A step's mark takes its colour from its outcome: green for an outcome the user wanted, red for the opposite, and the ink colours when neutral. */
@RunWith(RobolectricTestRunner::class)
class ClearAirTimelineToneTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun aWantedDoneMarkIsGain() {
        val palette = palette()
        assertEquals(palette.gain, palette.timelineMarkColor(ClearAirStepState.Done, ClearAirStepTone.Wanted))
    }

    @Test
    fun anUnwantedDoneMarkIsRose() {
        val palette = palette()
        assertEquals(palette.rose, palette.timelineMarkColor(ClearAirStepState.Done, ClearAirStepTone.Unwanted))
    }

    @Test
    fun aWantedOffRingAndCrossAreGain() {
        val palette = palette()
        assertEquals(palette.gain, palette.timelineMarkColor(ClearAirStepState.Off, ClearAirStepTone.Wanted))
    }

    @Test
    fun anUnwantedOffRingAndCrossAreRose() {
        val palette = palette()
        assertEquals(palette.rose, palette.timelineMarkColor(ClearAirStepState.Off, ClearAirStepTone.Unwanted))
    }

    @Test
    fun aNeutralMarkKeepsItsInkColours() {
        val palette = palette()
        assertEquals(palette.ink, palette.timelineMarkColor(ClearAirStepState.Done, ClearAirStepTone.Neutral))
        assertEquals(palette.ink3, palette.timelineMarkColor(ClearAirStepState.Off, ClearAirStepTone.Neutral))
    }

    @Test
    fun aStepIsNeutralUnlessItsCallerSaysOtherwise() {
        assertEquals(ClearAirStepTone.Neutral, ClearAirTimelineStep("Confirming", "Confirmed", ClearAirStepState.Done).tone)
    }

    private fun palette(): ClearAirPalette {
        var palette: ClearAirPalette? = null
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    palette = LocalClearAirPalette.current
                }
            }
        }
        return checkNotNull(palette)
    }
}
