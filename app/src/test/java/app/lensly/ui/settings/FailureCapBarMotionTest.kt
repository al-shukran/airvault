package app.lensly.ui.settings

import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import app.lensly.core.vault.FailureDelay
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lensly.ui.theme.LumenTheme
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The wait bars of the wrong password lockout (#4157): with reduced motion on, a longer wait sets each bar's height at once. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
class FailureCapBarMotionTest {

    @get:Rule
    val compose = createComposeRule()

    private var selected by mutableStateOf<FailureCapChoice?>(FailureCapChoice.TEN_SECONDS)

    @Test
    fun theBarsTakeTheirHeightAtOnceWhenReducedMotionIsOn() {
        val (changed, settled) = barHeightsAfterLongerWait(reduced = true)
        assertEquals(settled, changed, "the wait bars animated while reduced motion is on")
    }

    @Test
    fun theBarsGrowWithAnAnimationWithoutReducedMotion() {
        val (changed, settled) = barHeightsAfterLongerWait(reduced = false)
        assertNotEquals(settled, changed, "the wait bars did not animate")
    }

    /** The heights of the bars as the longest wait changes, and once they have settled. */
    private fun barHeightsAfterLongerWait(reduced: Boolean): Pair<List<Int>, List<Int>> {
        setAnimatorScale(if (reduced) 0f else 1f)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            LumenTheme {
                FailureCapScreen(
                    step = FailureCapStep.Choose,
                    saved = FailureCapChoice.TEN_SECONDS,
                    selected = selected,
                    savedErase = FailureDelay.DEFAULT_WIPE_AFTER,
                    selectedErase = null,
                    passwordLength = 0,
                    onSelect = { selected = it },
                    onSelectErase = {},
                    onContinue = {},
                    onKey = {},
                    onBackspace = {},
                    onSubmit = {},
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { selected = FailureCapChoice.ONE_MINUTE }
        compose.waitForIdle()
        // The first frame after the change lays out the new state.
        compose.mainClock.advanceTimeByFrame()
        val changed = barHeights()
        compose.mainClock.advanceTimeBy(2_000)
        return changed to barHeights()
    }

    private fun barHeights(): List<Int> =
        compose.onAllNodesWithTag(WAIT_BAR_TAG, useUnmergedTree = true).fetchSemanticsNodes().map { it.size.height }

    private fun setAnimatorScale(scale: Float) {
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, scale)
    }
}
