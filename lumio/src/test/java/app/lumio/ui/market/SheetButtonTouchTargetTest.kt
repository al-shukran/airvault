package app.lumio.ui.market

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The buttons of a browser sheet are at least 48 dp high and wide, filled or outline. The label is set at a small font scale so that
 * the 46 dp minimum of the filled button, not its label, decides its height.
 */
@RunWith(RobolectricTestRunner::class)
class SheetButtonTouchTargetTest {

    @get:Rule
    val compose = createComposeRule()

    private val clickTarget = SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)

    @Test
    fun filledSheetButtonIsAtLeast48Dp() {
        compose.setContent {
            val base = LocalDensity.current
            ClearAirTheme {
                CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 0.5f)) {
                    SheetButton(text = "Open Site", filled = true, onClick = {})
                }
            }
        }
        compose.onNode(clickTarget).assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun outlineSheetButtonIsAtLeast48Dp() {
        compose.setContent {
            val base = LocalDensity.current
            ClearAirTheme {
                CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 0.5f)) {
                    SheetButton(text = "Stay on Site", filled = false, onClick = {})
                }
            }
        }
        compose.onNode(clickTarget).assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
    }
}
