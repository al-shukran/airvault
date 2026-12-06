package app.lumio.ui.screenshot

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lumio.ui.kit.ClearAirRootTopBar
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Home's top bar with the longest wallet name Lumio allows, at the sizes of the approved large-text design: 411 dp at 100%, and 360 dp at 130% and 200%,
 * day and night. The name wraps at word breaks and the bar grows, so the whole name shows and the ▾ stays on its last line (#1743, D1).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeTopBarLongNameScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    @Config(qualifiers = "w411dp-h914dp-port-notnight-420dpi")
    fun longName411At100Light() = bar("home_top_bar_long_name_411_1_0_light", width = 411, fontScale = 1f)

    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-420dpi")
    fun longName411At100Dark() = bar("home_top_bar_long_name_411_1_0_dark", width = 411, fontScale = 1f)

    @Test
    @Config(qualifiers = "w360dp-h800dp-port-notnight-420dpi")
    fun longName360At130Light() = bar("home_top_bar_long_name_360_1_3_light", width = 360, fontScale = 1.3f)

    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-420dpi")
    fun longName360At130Dark() = bar("home_top_bar_long_name_360_1_3_dark", width = 360, fontScale = 1.3f)

    @Test
    @Config(qualifiers = "w360dp-h800dp-port-notnight-420dpi")
    fun longName360At200Light() = bar("home_top_bar_long_name_360_2_0_light", width = 360, fontScale = 2f)

    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-420dpi")
    fun longName360At200Dark() = bar("home_top_bar_long_name_360_2_0_dark", width = 360, fontScale = 2f)

    private fun bar(name: String, width: Int, fontScale: Float) =
        compose.clearAirSnapshot(name, frame = DpSize(width.dp, FRAME_HEIGHT.dp), fontScale = fontScale) {
            Column(modifier = Modifier.fillMaxSize()) {
                ClearAirRootTopBar(title = WALLET_NAME, switcher = true, onPanel = {}, onSearch = {}, onLock = {})
            }
        }

    private companion object {
        const val WALLET_NAME = "Family Savings and Travel Wallet"
        const val FRAME_HEIGHT = 240
    }
}
