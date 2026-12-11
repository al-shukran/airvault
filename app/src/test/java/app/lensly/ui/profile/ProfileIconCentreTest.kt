package app.lensly.ui.profile

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.lensly.app.ProfileIcon
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import kotlin.math.abs
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Every profile icon is drawn centred in its 24 dp viewport, so it sits centred in its disc. The test draws each glyph at
 * 240 dp, finds the pixels it paints and fails for any icon whose drawn box is off the centre by more than [TOLERANCE_UNITS].
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProfileIconCentreTest {

    @get:Rule
    val compose = createComposeRule()

    private var shown by mutableStateOf(ProfileIcon.entries.first())

    @Test
    fun everyProfileIconIsDrawnCentred() {
        compose.setContent {
            Icon(
                imageVector = shown.glyph(),
                contentDescription = null,
                modifier = Modifier.size(GLYPH_DP.dp).testTag(TAG),
                tint = Color.Black,
            )
        }

        val offCentre = mutableListOf<String>()
        ProfileIcon.entries.forEach { icon ->
            compose.runOnIdle { shown = icon }
            compose.waitForIdle()
            val map = compose.onNodeWithTag(TAG).captureToImage().toPixelMap()
            val background = map[0, 0]
            val drawn = mutableListOf<Pair<Int, Int>>()
            for (y in 0 until map.height) {
                for (x in 0 until map.width) {
                    if (map[x, y] != background) drawn += x to y
                }
            }
            assertTrue(drawn.isNotEmpty(), "${icon.name} draws nothing")
            val left = drawn.minOf { it.first }
            val right = drawn.maxOf { it.first } + 1
            val top = drawn.minOf { it.second }
            val bottom = drawn.maxOf { it.second } + 1
            val unitX = GLYPH_UNITS / map.width
            val unitY = GLYPH_UNITS / map.height
            val dx = ((left + right) / 2f - map.width / 2f) * unitX
            val dy = ((top + bottom) / 2f - map.height / 2f) * unitY
            if (abs(dx) > TOLERANCE_UNITS || abs(dy) > TOLERANCE_UNITS) {
                offCentre += "${icon.name} (dx=$dx, dy=$dy)"
            }
        }

        assertTrue(offCentre.isEmpty(), "Off-centre by more than $TOLERANCE_UNITS of 24: ${offCentre.joinToString()}")
    }

    private companion object {
        const val TAG = "profileIconGlyph"
        const val GLYPH_DP = 240
        const val GLYPH_UNITS = 24f
        const val TOLERANCE_UNITS = 1f
    }
}
