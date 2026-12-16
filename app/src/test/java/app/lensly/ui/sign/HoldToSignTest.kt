package app.lensly.ui.sign

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.requestFocus
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lensly.ui.theme.LenslyClearTheme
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

    /** The width of the bar that fills while the control is held, in pixels. */
    private fun fillWidth() = compose.onNodeWithTag(HOLD_TO_SIGN_FILL_TAG, useUnmergedTree = true).fetchSemanticsNode().size.width

    /**
     * Gives Lensly's window focus or takes it away through the view root, the way the platform reports another window taking
     * focus (a dialog, the notification shade, another app's opened bubble or floating window). Robolectric cannot draw that
     * window, so the focus change is sent on its own.
     */
    private fun windowFocus(focused: Boolean) {
        sendWindowFocus(focused)
        // The next frame draws what the change did, as on a device.
        compose.mainClock.advanceTimeByFrame()
    }

    /** Sends a focus change through the view root, as [windowFocus] does, and lets the window take it in without a new frame. */
    private fun sendWindowFocus(focused: Boolean) {
        val decor = compose.activity.window.decorView
        compose.runOnUiThread {
            val root = decor.parent
            root.javaClass.getMethod("windowFocusChanged", Boolean::class.javaPrimitiveType).invoke(root, focused)
        }
        compose.waitForIdle()
        assertEquals(focused, compose.runOnUiThread { decor.hasWindowFocus() }, "the window reports the focus change")
    }

    /** Set by a test: Lensly's window loses focus right after the next frame, before the code that frame resumed goes on. */
    private var loseFocusAfterNextFrame = false

    /**
     * Shows the control after a frame watcher that runs on every frame before the control's own code does. Once
     * [loseFocusAfterNextFrame] is set, the watcher takes the window focus away after the next frame has run and before the hold
     * that frame resumed goes on, as the view root does when another window takes focus between that frame and the sign call.
     */
    private fun showControlWithFocusWatcher() {
        signed = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            LaunchedEffect(Unit) {
                while (true) {
                    withFrameNanos {}
                    if (loseFocusAfterNextFrame) {
                        loseFocusAfterNextFrame = false
                        // The view root's own handling of the focus change, run now instead of from its queued message.
                        val root = compose.activity.window.decorView.parent
                        root.javaClass.getMethod("windowFocusChanged", Boolean::class.javaPrimitiveType).invoke(root, false)
                        root.javaClass.getDeclaredMethod("handleWindowFocusChanged").apply { isAccessible = true }.invoke(root)
                    }
                }
            }
            LumenTheme {
                HoldToSignButton(enabled = true, onSign = { signed++ })
            }
        }
        compose.waitForIdle()
    }

    /** Advances the clock a frame at a time until a hold signs, and returns the number of frames it took. */
    private fun framesUntilSigned(): Int {
        val before = signed
        var frames = 0
        while (signed == before && frames < 1_000) {
            compose.mainClock.advanceTimeByFrame()
            frames++
        }
        assertEquals(before + 1, signed, "a hold with focus kept signs, so the test is not vacuous")
        return frames
    }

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
    fun losingWindowFocusDuringATouchHoldResetsTheFillAndSignsNothing() {
        showControl(enabled = true)

        press()
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS - 300L)
        assertTrue(fillWidth() > 0, "the bar fills while the finger is down")
        windowFocus(false)
        // The reset bar is laid out on the frame after the one that saw the focus change.
        compose.mainClock.advanceTimeByFrame()
        assertEquals(0, fillWidth(), "losing focus leaves no bar behind")
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS * 2L)
        assertEquals(0, signed, "losing focus ends the touch hold")

        // Focus comes back while the same finger is still down: the hold does not resume.
        windowFocus(true)
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS * 2L)
        assertEquals(0, signed, "focus coming back does not resume the ended hold")
        assertEquals(0, fillWidth(), "focus coming back starts no bar for the finger already down")
        release()
        compose.mainClock.advanceTimeBy(1_000L)

        press()
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS + 100L)
        assertEquals(1, signed, "a fresh hold with focus signs after the full time, so the test is not vacuous")
    }

    @Test
    fun aPressWithoutWindowFocusStartsNoHold() {
        showControl(enabled = true)

        windowFocus(false)
        press()
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS * 2L)
        assertEquals(0, fillWidth(), "a press without focus fills no bar")
        assertEquals(0, signed, "a press without focus signs nothing")
        release()
        compose.mainClock.advanceTimeBy(1_000L)

        windowFocus(true)
        press()
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS + 100L)
        assertEquals(1, signed, "the same press with focus signs, so the test is not vacuous")
    }

    @Test
    fun theLongPressActionRefusesWithoutWindowFocus() {
        showControl(enabled = true)
        val longPress = checkNotNull(actions()[SemanticsActions.OnLongClick].action)

        windowFocus(false)
        assertFalse(compose.runOnUiThread { longPress() }, "a window without focus refuses the long-press action")
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS * 2L)
        assertEquals(0, fillWidth(), "a refused long press fills no bar")
        assertEquals(0, signed, "a refused long press signs nothing")

        windowFocus(true)
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS * 2L)
        assertEquals(0, signed, "the refused long press does not start once focus comes back")

        assistiveLongPress()
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS + 100L)
        assertEquals(1, signed, "with focus, a fresh long press signs after the full time, so the test is not vacuous")
    }

    @Test
    fun losingWindowFocusDuringTheLongPressHoldResetsTheFillAndSignsNothing() {
        showControl(enabled = true)

        assistiveLongPress()
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS - 300L)
        assertTrue(fillWidth() > 0, "the bar fills during the long-press hold")
        // Another app's window takes focus and gives it back before the fill would be full.
        windowFocus(false)
        // The reset bar is laid out on the frame after the one that saw the focus change.
        compose.mainClock.advanceTimeByFrame()
        assertEquals(0, fillWidth(), "losing focus leaves no bar behind")
        windowFocus(true)
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS * 2L)

        assertEquals(0, signed, "losing focus during the fill ends the long-press hold; a fresh one is needed")
    }

    @Test
    fun withFocusKeptTheLongPressActionSignsAfterTheFullTime() {
        showControl(enabled = true)

        // Focus that is lost and comes back before the long press leaves the control usable.
        windowFocus(false)
        windowFocus(true)
        assistiveLongPress()
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS - 300L)
        assertEquals(0, signed, "the long-press action does not sign before the full hold time")
        compose.mainClock.advanceTimeBy(400L)
        assertEquals(1, signed, "with focus kept, the long-press action signs once the fill is full")
    }

    @Test
    fun focusLostRightAfterTheFrameThatFillsATouchHoldSignsNothing() {
        showControlWithFocusWatcher()

        press()
        val frames = framesUntilSigned()
        release()
        compose.mainClock.advanceTimeBy(1_000L)

        // The same hold again, with focus lost right after the frame that fills the bar and before the sign call.
        press()
        repeat(frames - 1) { compose.mainClock.advanceTimeByFrame() }
        assertEquals(1, signed, "the second hold has not signed one frame before the bar is full")
        loseFocusAfterNextFrame = true
        compose.mainClock.advanceTimeByFrame()
        assertFalse(compose.runOnUiThread { compose.activity.window.decorView.hasWindowFocus() }, "the watcher took focus away")
        // Focus comes back before the next frame, so the frame never shows the loss.
        sendWindowFocus(true)
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS * 2L)

        assertEquals(1, signed, "a touch hold whose window lost focus after its last frame signs nothing")
        assertEquals(0, fillWidth(), "the ended hold leaves no bar behind while the finger is still down")
    }

    @Test
    fun focusLostRightAfterTheFrameThatFillsTheLongPressHoldSignsNothing() {
        showControlWithFocusWatcher()

        assistiveLongPress()
        val frames = framesUntilSigned()
        compose.mainClock.advanceTimeBy(1_000L)

        // The same long press again, with focus lost right after the frame that fills the bar and before the sign call.
        assistiveLongPress()
        repeat(frames - 1) { compose.mainClock.advanceTimeByFrame() }
        assertEquals(1, signed, "the second long press has not signed one frame before the bar is full")
        loseFocusAfterNextFrame = true
        compose.mainClock.advanceTimeByFrame()
        assertFalse(compose.runOnUiThread { compose.activity.window.decorView.hasWindowFocus() }, "the watcher took focus away")
        // Focus comes back before the next frame, so the frame never shows the loss.
        sendWindowFocus(true)
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS * 2L)

        assertEquals(1, signed, "a long-press hold whose window lost focus after its last frame signs nothing")
        assertEquals(0, fillWidth(), "the ended hold leaves no bar behind")
    }

    @Test
    fun aFocusLossThatEndsBeforeTheNextFrameStillEndsATouchHold() {
        showControl(enabled = true)

        press()
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS - 300L)
        // Another window takes focus and gives it back before Lensly draws its next frame.
        sendWindowFocus(false)
        sendWindowFocus(true)
        compose.mainClock.advanceTimeByFrame()
        assertEquals(0, fillWidth(), "the focus loss emptied the bar")
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS * 2L)
        assertEquals(0, signed, "the focus loss ended the hold; the finger still down does not resume it")
        release()
        compose.mainClock.advanceTimeBy(1_000L)

        press()
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS + 100L)
        assertEquals(1, signed, "a fresh hold signs, so the test is not vacuous")
    }

    @Test
    fun aFocusLossThatEndsBeforeTheNextFrameStillEndsTheLongPressHold() {
        showControl(enabled = true)

        assistiveLongPress()
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS - 300L)
        // Another window takes focus and gives it back before Lensly draws its next frame.
        sendWindowFocus(false)
        sendWindowFocus(true)
        compose.mainClock.advanceTimeByFrame()
        assertEquals(0, fillWidth(), "the focus loss emptied the bar")
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS * 2L)
        assertEquals(0, signed, "the focus loss ended the long-press hold")

        assistiveLongPress()
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS + 100L)
        assertEquals(1, signed, "a fresh long press signs, so the test is not vacuous")
    }

    @Test
    fun theControlIsOneNodeNamedByItsLabel() {
        showControl(enabled = true)
        compose.onNodeWithTag(HOLD_TO_SIGN_TAG).assertTextEquals(HOLD_TO_SIGN)
    }

    @Test
    fun theBothLabelNamesTheControlThatSignsASendAndItsCancel() {
        signed = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            LumenTheme { HoldToSignButton(enabled = true, onSign = { signed++ }, label = HOLD_TO_SIGN_BOTH) }
        }
        compose.waitForIdle()
        compose.onNodeWithTag(HOLD_TO_SIGN_TAG).assertTextEquals(HOLD_TO_SIGN_BOTH)
    }

    @Test
    fun theClearLookNamesTheControlOnceByItsLabel() {
        signed = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            LenslyClearTheme { HoldToSignButton(enabled = true, onSign = { signed++ }) }
        }
        compose.waitForIdle()
        // The clear look draws the label a second time over the fill; that copy must not add a second name.
        compose.onNodeWithTag(HOLD_TO_SIGN_TAG).assertTextEquals(HOLD_TO_SIGN)
    }

    @Test
    fun aHardwareKeyTapSignsNothingAndAFullKeyHoldSignsOnce() {
        showControl(enabled = true)
        compose.onNodeWithTag(HOLD_TO_SIGN_TAG).requestFocus()

        compose.onNodeWithTag(HOLD_TO_SIGN_TAG).performKeyInput { keyDown(Key.Enter) }
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS - 300L)
        compose.onNodeWithTag(HOLD_TO_SIGN_TAG).performKeyInput { keyUp(Key.Enter) }
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS * 2L)
        assertEquals(0, signed, "a key let go before the fill is full signs nothing")

        compose.onNodeWithTag(HOLD_TO_SIGN_TAG).performKeyInput { keyDown(Key.Enter) }
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS + 100L)
        assertEquals(1, signed, "a key held for the full time signs")
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS * 2L)
        compose.onNodeWithTag(HOLD_TO_SIGN_TAG).performKeyInput { keyUp(Key.Enter) }
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS * 2L)
        assertEquals(1, signed, "one key hold signs once")
    }

    @Test
    fun aRepeatOfAKeyStillHeldAfterTheSigningStartsNoSecondHold() {
        showControl(enabled = true)
        compose.onNodeWithTag(HOLD_TO_SIGN_TAG).requestFocus()
        compose.onNodeWithTag(HOLD_TO_SIGN_TAG).performKeyInput { keyDown(Key.Enter) }
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS + 100L)
        assertEquals(1, signed)
        // The input clock moves with the key still down, so the key repeats.
        compose.onNodeWithTag(HOLD_TO_SIGN_TAG).performKeyInput { advanceEventTime(HOLD_TO_SIGN_MILLIS.toLong()) }
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS * 2L)
        assertEquals(1, signed, "a repeat starts no hold")
    }

    @Test
    fun eachOtherHoldKeySignsOnceAfterTheFullTime() {
        showControl(enabled = true)
        compose.onNodeWithTag(HOLD_TO_SIGN_TAG).requestFocus()
        listOf(Key.NumPadEnter, Key.Spacebar, Key.DirectionCenter).forEachIndexed { index, key ->
            compose.onNodeWithTag(HOLD_TO_SIGN_TAG).performKeyInput { keyDown(key) }
            compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS + 100L)
            compose.onNodeWithTag(HOLD_TO_SIGN_TAG).performKeyInput { keyUp(key) }
            compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS * 2L)
            assertEquals(index + 1, signed, "each hold key signs once after the full time, in turn")
        }
    }

    @Test
    fun losingWindowFocusDuringAKeyHoldSignsNothing() {
        showControl(enabled = true)
        compose.onNodeWithTag(HOLD_TO_SIGN_TAG).requestFocus()
        compose.onNodeWithTag(HOLD_TO_SIGN_TAG).performKeyInput { keyDown(Key.Enter) }
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS - 300L)
        windowFocus(focused = false)
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS * 2L)
        assertEquals(0, signed, "a key hold ends when Lensly's window loses focus")
    }

    @Test
    fun aPauseDuringAKeyHoldCancelsItAndSignsNothingEvenWhenResumed() {
        val owner = TestLifecycleOwner()
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                LumenTheme { HoldToSignButton(enabled = true, onSign = { signed++ }) }
            }
        }
        compose.waitForIdle()
        compose.runOnUiThread {
            owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
            owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        compose.onNodeWithTag(HOLD_TO_SIGN_TAG).requestFocus()
        compose.onNodeWithTag(HOLD_TO_SIGN_TAG).performKeyInput { keyDown(Key.Enter) }
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS - 300L)
        assertTrue(fillWidth() > 0, "the key hold fills before the pause, so the pause is not vacuous")
        // Another activity covers Lensly and takes the key up: Lensly pauses and resumes in one step, before the fill is full.
        compose.runOnUiThread {
            owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS * 2L)
        assertEquals(0, signed, "a pause ends the key hold, so resuming does not sign it")
    }

    @Test
    fun movingFocusDuringAKeyHoldSignsNothing() {
        signed = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            LumenTheme {
                Column {
                    HoldToSignButton(enabled = true, onSign = { signed++ })
                    Box(Modifier.size(48.dp).testTag(OTHER_TAG).focusable())
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag(HOLD_TO_SIGN_TAG).requestFocus()
        compose.onNodeWithTag(HOLD_TO_SIGN_TAG).performKeyInput { keyDown(Key.DirectionCenter) }
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS - 300L)
        // Focus moves, as with Tab or an arrow key, so the key up goes to the other control.
        compose.onNodeWithTag(OTHER_TAG).requestFocus()
        compose.onNodeWithTag(OTHER_TAG).performKeyInput { keyUp(Key.DirectionCenter) }
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS * 2L)
        assertEquals(0, signed, "a key let go after focus left signs nothing")
        assertEquals(0, fillWidth(), "no bar is left behind")
    }

    @Test
    fun releasingAnotherHoldKeyKeepsTheKeyHold() {
        showControl(enabled = true)
        compose.onNodeWithTag(HOLD_TO_SIGN_TAG).requestFocus()
        compose.onNodeWithTag(HOLD_TO_SIGN_TAG).performKeyInput { keyDown(Key.Enter) }
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS - 600L)
        compose.onNodeWithTag(HOLD_TO_SIGN_TAG).performKeyInput {
            keyDown(Key.Spacebar)
            keyUp(Key.Spacebar)
        }
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS.toLong())
        assertEquals(1, signed, "Enter is still held, so its hold runs on")
    }

    @Test
    fun releasingAKeyWhoseHoldATouchTookOverLeavesTheTouchHold() {
        showControl(enabled = true)
        compose.onNodeWithTag(HOLD_TO_SIGN_TAG).requestFocus()
        compose.onNodeWithTag(HOLD_TO_SIGN_TAG).performKeyInput { keyDown(Key.Enter) }
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS - 600L)
        press()
        compose.mainClock.advanceTimeBy(100L)
        compose.onNodeWithTag(HOLD_TO_SIGN_TAG).performKeyInput { keyUp(Key.Enter) }
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS.toLong())
        release()
        assertEquals(1, signed, "the finger is still down, so the touch hold runs on")
    }

    @Test
    fun anotherKeyStartsNoHoldWhileTheFirstIsStillDown() {
        showControl(enabled = true)
        compose.onNodeWithTag(HOLD_TO_SIGN_TAG).requestFocus()
        compose.onNodeWithTag(HOLD_TO_SIGN_TAG).performKeyInput { keyDown(Key.Enter) }
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS + 100L)
        compose.onNodeWithTag(HOLD_TO_SIGN_TAG).performKeyInput { keyDown(Key.Spacebar) }
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS * 2L)
        assertEquals(1, signed, "one press that has not been let go signs once")
    }

    @Test
    fun aPauseDuringATouchHoldSignsNothing() {
        val owner = TestLifecycleOwner()
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                LumenTheme { HoldToSignButton(enabled = true, onSign = { signed++ }) }
            }
        }
        compose.waitForIdle()
        compose.runOnUiThread { owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME) }
        press()
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS - 300L)
        assertTrue(fillWidth() > 0, "the touch hold fills before the pause, so the pause is not vacuous")
        compose.runOnUiThread { owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE) }
        compose.mainClock.advanceTimeBy(HOLD_TO_SIGN_MILLIS * 2L)
        release()
        assertEquals(0, signed, "a paused Lensly signs nothing")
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

private const val OTHER_TAG = "other"

/** A lifecycle owner the test moves itself, so a pause reaches the control while its composition stays up. */
private class TestLifecycleOwner : LifecycleOwner {
    val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry
}
