package app.lumio.ui.kit

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The scrim of a sheet is labelled Close, and a tap on it closes the sheet. */
@RunWith(RobolectricTestRunner::class)
class ClearAirSheetScrimTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theScrimIsLabelledCloseAndATapClosesTheSheet() {
        var closed = 0
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    ClearAirSheet(visible = true, onClose = { closed++ }) { Text("Sheet body") }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Close").performClick()
        assertEquals(1, closed)
    }
}
