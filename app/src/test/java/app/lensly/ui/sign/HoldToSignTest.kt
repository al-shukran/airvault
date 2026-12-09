package app.lensly.ui.sign

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lensly.ui.theme.LumenTheme
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The hold-to-sign control. A press must be held for the whole fill before it signs. Synthetic touches and the test clock
 * drive it, so the hold time is exact.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
class HoldToSignTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var signed = 0

    private val enabled = mutableStateOf(true)

    private fun showControl(enabled: Boolean) {
        signed = 0
        this.enabled.value = enabled
        compose.mainClock.autoAdvance = false
        compose.setContent {
            LumenTheme {
                HoldToSignButton(enabled = this.enabled.value, onSign = { signed++ })
            }
        }
        compose.waitForIdle()
    }

    /** Shows the control in a navigation destination, as Lensly does, so it reads the back stack entry's lifecycle. */
    private fun showControlInNavigationDestination() {
        signed = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            LumenTheme {
                NavHost(rememberNavController(), startDestination = "review") {
                    composable("review") { HoldToSignButton(enabled = true, onSign = { signed++ }) }
                }
            }
        }
        // The destination is resumed once its enter transition ends.
        compose.mainClock.advanceTimeBy(1_000L)
        compose.waitForIdle()
    }

    private fun actions() = compose.onNodeWithTag(HOLD_TO_SIGN_TAG).fetchSemanticsNode().config

    /** The long-press action TalkBack and switch access send for "double tap and hold". */
    private fun assistiveLongPress() {
        compose.onNodeWithTag(HOLD_TO_SIGN_TAG).performSemanticsAction(SemanticsActions.OnLongClick)
        compose.waitForIdle()
    }

    private fun press() {
        compose.onNodeWithTag(HOLD_TO_SIGN_TAG).performTouchInput { down(center) }
    }

    private fun release() {
        compose.onNodeWithTag(HOLD_TO_SIGN_TAG).performTouchInput { up() }
    }

    /**
     * Sends a [action] event at the control's centre with [flags] set, the way a covering window marks the touches that pass
     * through it. Compose's own touch injection sets no window flags, so the event goes to the decor view directly.
     */
    private fun dispatchToWindow(action: Int, flags: Int) {
        val center = compose.onNodeWithTag(HOLD_TO_SIGN_TAG).fetchSemanticsNode().boundsInWindow.center
        val now = SystemClock.uptimeMillis()
        val pointer = MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_FINGER
        }
        val coords = MotionEvent.PointerCoords().apply {
            x = center.x
            y = center.y
            pressure = 1f
            size = 1f
        }
        val event = MotionEvent.obtain(
            now, now, action, 1, arrayOf(pointer), arrayOf(coords),
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, flags,
        )
        compose.activity.window.decorView.dispatchTouchEvent(event)
        event.recycle()
        // The pointer coroutine takes the event on the next idle, before the clock moves on.
        compose.waitForIdle()
    }

    @Test
    fun aPressLetGoBeforeTheFillIsFullSignsNothing() {
        showControl(enabled = true)

        press()
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS - 300L)
        release()
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS * 2L)

        assertEquals(0, signed)
    }

    @Test
    fun aFullHoldSignsOnceWhileTheFingerIsStillDown() {
        showControl(enabled = true)

        press()
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS + 100L)
        assertEquals(1, signed, "the hold signs when the fill is full, before the finger lifts")

        release()
        compose.mainClock.advanceTimeBy(1_000L)
        assertEquals(1, signed, "lifting the finger afterwards signs nothing more")
    }

    @Test
    fun aPressThroughAnObscuredWindowDoesNotStartTheHold() {
        showControl(enabled = true)

        dispatchToWindow(MotionEvent.ACTION_DOWN, MotionEvent.FLAG_WINDOW_IS_OBSCURED)
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS * 2L)

        assertEquals(0, signed)
    }

    @Test
    fun aPressThroughAPartlyObscuredWindowDoesNotStartTheHold() {
        showControl(enabled = true)

        dispatchToWindow(MotionEvent.ACTION_DOWN, MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED)
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS * 2L)

        assertEquals(0, signed)
    }

    @Test
    fun aPressThroughAnUnobscuredWindowStillSigns() {
        showControl(enabled = true)

        dispatchToWindow(MotionEvent.ACTION_DOWN, flags = 0)
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS + 100L)

        assertEquals(1, signed, "the same raw path signs when nothing covers the window, so the obscured tests are not vacuous")
    }

    @Test
    fun aCoverThatAppearsMidPressCancelsTheHold() {
        showControl(enabled = true)

        // The press and the move both go through the decor view, which only routes a move to the press it delivered itself.
        dispatchToWindow(MotionEvent.ACTION_DOWN, flags = 0)
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS - 300L)
        dispatchToWindow(MotionEvent.ACTION_MOVE, MotionEvent.FLAG_WINDOW_IS_OBSCURED)
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS * 2L)

        assertEquals(0, signed, "an obscured move ends the hold, so the press signs nothing even once the fill would be full")
    }

    @Test
    fun aMoveThatIsNotObscuredLeavesTheHoldRunning() {
        showControl(enabled = true)

        dispatchToWindow(MotionEvent.ACTION_DOWN, flags = 0)
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS - 300L)
        dispatchToWindow(MotionEvent.ACTION_MOVE, flags = 0)
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS * 2L)

        assertEquals(1, signed, "a move with no cover leaves the hold running, so the mid-press test is not vacuous")
    }

    @Test
    fun theLongPressActionSignsOnceOnlyAfterTheFullHold() {
        showControl(enabled = true)
        assertTrue(SemanticsActions.OnLongClick in actions(), "an enabled control has a long-press action")
        assertFalse(SemanticsActions.OnClick in actions(), "a double tap (the click action) does nothing")

        assistiveLongPress()
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS - 300L)
        assertEquals(0, signed, "the long-press action does not sign before the full hold time")

        compose.mainClock.advanceTimeBy(400L)
        assertEquals(1, signed, "the long-press action signs once the fill is full")

        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS * 2L)
        assertEquals(1, signed, "one long press signs once")
    }

    @Test
    fun theLongPressActionSignsNothingWhileAnotherActivityCoversLensly() {
        showControl(enabled = true)
        // The test finds no node in a paused activity, so the action is read first and then run as TalkBack runs it.
        val longPress = checkNotNull(actions()[SemanticsActions.OnLongClick].action)
        // Another app's activity over Lensly pauses it, and the action carries no touch to read covering-window flags from.
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)

        assertFalse(compose.runOnUiThread { longPress() }, "a paused Lensly refuses the long-press action")
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS * 2L)
        assertEquals(0, signed, "a refused long press starts no fill")

        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS * 2L)
        assertEquals(0, signed, "the refused long press does not start once Lensly resumes")
    }

    @Test
    fun anActivityThatCoversLenslyDuringTheLongPressHoldCancelsIt() {
        showControl(enabled = true)

        assistiveLongPress()
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS - 300L)
        // Another app's activity opens over Lensly and closes again before the fill would be full.
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS * 2L)

        assertEquals(0, signed, "a pause during the fill ends the long-press hold, as a covering window ends a touch hold")
    }

    @Test
    fun inANavigationDestinationAPauseCancelsTheLongPressHoldAndRefusesAnother() {
        showControlInNavigationDestination()
        val longPress = checkNotNull(actions()[SemanticsActions.OnLongClick].action)

        assertTrue(compose.runOnUiThread { longPress() }, "a resumed destination takes the long press")
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS - 300L)
        // Another app's activity over Lensly pauses it, and the back stack entry the control reads pauses with it.
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)

        assertFalse(compose.runOnUiThread { longPress() }, "a paused Lensly refuses the long-press action in a destination too")
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS * 2L)
        assertEquals(0, signed, "the pause ended the running fill, and the refused long press started none")
    }

    @Test
    fun aDisabledControlHasNoAction() {
        showControl(enabled = false)

        assertFalse(SemanticsActions.OnLongClick in actions())
        assertFalse(SemanticsActions.OnClick in actions())
    }

    @Test
    fun disablingTheControlDuringTheLongPressHoldSignsNothing() {
        showControl(enabled = true)

        assistiveLongPress()
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS - 300L)
        enabled.value = false
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS * 2L)
        assertEquals(0, signed, "the check the hold path passes (enabled) also stops the long-press hold")

        enabled.value = true
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS * 2L)
        assertEquals(0, signed, "enabling the control again does not resume the cancelled hold")
    }

    @Test
    fun aTouchPressDuringTheLongPressHoldTakesItOver() {
        showControl(enabled = true)

        assistiveLongPress()
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS - 300L)
        press()
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS - 300L)
        release()
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS * 2L)

        assertEquals(0, signed, "a touch press cancels the long-press hold, and a short press signs nothing")
    }

    @Test
    fun aDisabledControlTakesNoHoldAndSignsNothing() {
        showControl(enabled = false)
        compose.onNodeWithTag(HOLD_TO_SIGN_TAG).assertIsNotEnabled()

        press()
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS + 100L)
        release()

        assertEquals(0, signed)
    }
}
