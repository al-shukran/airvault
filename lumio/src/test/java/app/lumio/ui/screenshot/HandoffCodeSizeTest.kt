package app.lumio.ui.screenshot

import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.ui.transactions.CODE_DESCRIPTION
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The handoff code is drawn as large as it was on master: its card is 196 dp and the code 164 dp inside it. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HandoffCodeSizeTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theHandoffCodeIsAtLeastAsLargeAsMastersOneHundredSixtyFourDp() {
        compose.setContent { LumenTheme { ClearAirTheme { HandoffSample() } } }

        val code = compose.onNodeWithContentDescription(CODE_DESCRIPTION).getBoundsInRoot()
        val width = code.right - code.left
        assertTrue("the code is $width wide, master draws 164 dp", width >= 164.dp)
    }
}
