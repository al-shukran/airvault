package app.lumio.ui.kit

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import app.lensly.ui.screenshot.SCREEN_DENSITY
import app.lensly.ui.theme.ClearAirTheme
import kotlin.math.abs
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A phone 360 dp wide and 1400 dp tall at 1.75 px a dp (280 dpi), as the screenshots draw it. */
private const val AT_1_75 = "w360dp-h1400dp-280dpi"

/** The ACTIVE tag's hairline border box is 18 dp tall, as in the approved frames p2-02 and p2-45 (#3050). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ClearAirTagGeometryTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    @Config(qualifiers = AT_1_75)
    fun theActiveTagBorderBoxIsEighteenDpTallAtTheScreenshotDensity() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(SCREEN_DENSITY)) {
                ClearAirTheme {
                    Box(Modifier.testTag("tag")) {
                        ClearAirTag(text = "ACTIVE")
                    }
                }
            }
        }
        compose.waitForIdle()
        val heightDp = compose.onNodeWithTag("tag").fetchSemanticsNode().boundsInRoot.height / SCREEN_DENSITY
        assertTrue(abs(heightDp - 18f) <= 0.5f, "the ACTIVE tag border box is $heightDp dp tall, not 18 dp")
    }
}
