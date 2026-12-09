package app.lensly.ui.sign

import android.view.MotionEvent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.isOutOfBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.lensly.ui.components.rememberKeyHaptics
import app.lensly.ui.theme.LenslyPillShape
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** The test tag of the hold-to-sign control. */
const val HOLD_TO_SIGN_TAG = "hold-to-sign"

/** The test tag of the bar that fills while the control is held. */
internal const val HOLD_TO_SIGN_FILL_TAG = "hold-to-sign-fill"

/** How long the control must be held before it signs. */
const val HOLD_TO_SIGN_MILLIS = 1_200

/** How fast the bar runs back when the hold is let go early. */
private const val RELEASE_MILLIS = 150

/** The window flags that say another window covers this one, as a tapjacking overlay does. */
private const val OBSCURED_WINDOW_FLAGS = MotionEvent.FLAG_WINDOW_IS_OBSCURED or MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED

/**
 * The control that signs. The owner presses and holds it, and a bar fills from left to right over [HOLD_TO_SIGN_MILLIS].
 * A press that lets go before the bar is full signs nothing, and the bar runs back. When the bar is full, [onSign] runs once
 * while the finger is still down, with a Confirm haptic. A tick plays when a press starts. A press that reaches the window
 * through a covering window starts no hold, and a covering window that appears mid-press cancels the hold. While [enabled] is
 * false the control takes no press at all, and it reads as disabled.
 *
 * On both routes below, a hold starts only while Lensly's window has focus, and the window losing focus (to a dialog, the
 * notification shade, or another app's window that takes focus, such as an opened bubble or a floating window) ends the hold and
 * leaves no bar behind. Focus coming back does not resume it: a fresh hold is needed (#3089).
 *
 * TalkBack and switch access reach the control through its long-press action, which [enabled] alone exposes; it has no click
 * action, so a double tap does nothing. The long-press action runs the same full fill over [HOLD_TO_SIGN_MILLIS] before [onSign].
 * The control becoming disabled during that fill cancels it, and a touch press that starts takes the bar over and cancels it too.
 * The long-press action carries no touch, so it has no covering-window flags to read. Lensly's window hides other apps' overlay
 * windows (MainActivity), and another app's activity over Lensly pauses it: a paused Lensly refuses the long-press action, and a
 * pause during the fill cancels it, as a covering window cancels a touch hold. A window that covers Lensly without pausing it or
 * taking its focus (another app's picture-in-picture window, a bubble or a floating window can do that) is not seen by the
 * long-press action (#3089).
 */
@Composable
internal fun HoldToSignButton(
    enabled: Boolean,
    onSign: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val tick = rememberKeyHaptics()
    val haptics = LocalHapticFeedback.current
    val fill = remember { Animatable(0f) }
    val currentOnSign by rememberUpdatedState(onSign)
    val currentEnabled by rememberUpdatedState(enabled)
    val scope = rememberCoroutineScope()
    // The hold started by the long-press action, which has no finger to lift.
    var assistiveHold by remember { mutableStateOf<Job?>(null) }
    // Lensly's window loses focus when another window takes it. Without focus no hold starts.
    val windowInfo = LocalWindowInfo.current
    val windowFocused = windowInfo.isWindowFocused
    // A hold that is cut off by the control becoming disabled, or by the window losing focus, leaves no bar behind.
    LaunchedEffect(enabled, windowFocused) {
        if (!enabled || !windowFocused) {
            assistiveHold?.cancel()
            fill.snapTo(0f)
        }
    }
    // Another app's activity over Lensly pauses it. A pause ends a long-press hold and leaves no bar behind.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE && assistiveHold?.isActive == true) {
                assistiveHold?.cancel()
                scope.launch { fill.snapTo(0f) }
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    Box(
        modifier = modifier
            .testTag(HOLD_TO_SIGN_TAG)
            .height(56.dp)
            .clip(LenslyPillShape)
            .background(if (enabled) MaterialTheme.colorScheme.onSurface else colors.surfaceVariant)
            .semantics {
                role = Role.Button
                if (enabled) {
                    onLongClick {
                        // A paused Lensly, as under another app's activity, or a window without focus takes no long press.
                        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) || !windowInfo.isWindowFocused) {
                            return@onLongClick false
                        }
                        assistiveHold?.cancel()
                        tick.tap()
                        assistiveHold = scope.launch {
                            fill.animateTo(1f, tween(HOLD_TO_SIGN_MILLIS, easing = LinearEasing))
                            if (!currentEnabled || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@launch
                            if (!windowInfo.isWindowFocused) return@launch
                            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                            currentOnSign()
                            fill.animateTo(0f, tween(RELEASE_MILLIS))
                        }
                        true
                    }
                } else {
                    disabled()
                }
            }
            // A focus change restarts the press handling, so a finger already down when focus comes back starts no hold.
            .pointerInput(enabled, windowFocused) {
                if (!enabled || !windowFocused) return@pointerInput
                // The pointer waits are their own restricted scopes, so the animation runs outside them, as a child job.
                coroutineScope {
                    while (true) {
                        awaitPointerEventScope { awaitUnobscuredDown() }
                        tick.tap()
                        val hold = launch {
                            fill.animateTo(1f, tween(HOLD_TO_SIGN_MILLIS, easing = LinearEasing))
                            // The restart above runs on the next frame; focus lost in the last frame of the fill still signs nothing.
                            if (!windowInfo.isWindowFocused) return@launch
                            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                            currentOnSign()
                        }
                        awaitPointerEventScope { waitForUpUnlessObscured() }
                        hold.cancel()
                        fill.animateTo(0f, tween(RELEASE_MILLIS))
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        // The bar that runs while the control is held. It sits under the label.
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .testTag(HOLD_TO_SIGN_FILL_TAG)
                .fillMaxHeight()
                .fillMaxWidth(fill.value)
                .background(MaterialTheme.colorScheme.primary),
        )
        Text(
            text = "Hold to Sign",
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
            color = if (enabled) MaterialTheme.colorScheme.background else colors.onSurfaceVariant,
        )
    }
}

/** True when the press reached the window through another window that covers it. */
internal fun PointerEvent.isObscured(): Boolean = ((motionEvent?.flags ?: 0) and OBSCURED_WINDOW_FLAGS) != 0

/**
 * Makes the controls after this modifier in the chain ignore touches that reach the window through a covering window. The touch is
 * consumed before they see it, so a tapjacking overlay cannot tick an acknowledgement.
 */
internal fun Modifier.ignoreObscuredTouches(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.isObscured()) event.changes.forEach { it.consume() }
        }
    }
}

/** Waits for a press that starts in an unobscured window. A press through a covering window is skipped, so it starts no hold. */
private suspend fun AwaitPointerEventScope.awaitUnobscuredDown() {
    while (true) {
        val event = awaitPointerEvent()
        if (event.type == PointerEventType.Press && !event.isObscured()) return
    }
}

/**
 * Waits for the press to end, with the rules of Foundation's waitForUpOrCancellation: every pointer up ends it, and so does a
 * press that another gesture takes or that leaves the control. An obscured event ends it too, so a covering window that
 * appears mid-press cancels the hold.
 */
private suspend fun AwaitPointerEventScope.waitForUpUnlessObscured() {
    while (true) {
        val event = awaitPointerEvent()
        if (event.isObscured()) return
        if (event.changes.all { it.changedToUp() }) return
        if (event.changes.any { it.isConsumed || it.isOutOfBounds(size, extendedTouchPadding) }) return
        // A parent, such as a scroll, can take the press on the Final pass.
        if (awaitPointerEvent(PointerEventPass.Final).changes.any { it.isConsumed }) return
    }
}
