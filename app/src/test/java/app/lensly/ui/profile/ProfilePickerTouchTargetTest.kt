package app.lensly.ui.profile

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import app.lensly.app.ProfileColour
import app.lensly.app.ProfileIcon
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lensly.ui.theme.LumenTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Every selectable colour swatch and icon tile in the profile pickers is at least 48 dp square, the Android touch target. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
class ProfilePickerTouchTargetTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun everyColourSwatchIsAtLeast48DpSquare() {
        compose.setContent { LumenTheme { ProfileColourRow(selected = null, onPick = {}) } }

        ProfileColour.entries.forEach { colour ->
            compose.onNodeWithContentDescription(colour.spokenName)
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }
    }

    @Test
    fun everyIconTileIsAtLeast48DpSquare() {
        compose.setContent { LumenTheme { ProfileIconRow(selected = null, onPick = {}) } }

        ProfileIcon.entries.forEach { icon ->
            compose.onNodeWithContentDescription(icon.spokenName)
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }
    }
}
