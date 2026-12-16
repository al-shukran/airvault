package app.lensly.ui.sign

import android.view.MotionEvent
import android.view.ViewTreeObserver
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.isOutOfBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.lensly.ui.components.rememberKeyHaptics
import app.lensly.ui.theme.LenslyPillShape
import app.lensly.ui.theme.LocalLenslyClearPalette
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** The test tag of the hold-to-sign control. */
const val HOLD_TO_SIGN_TAG = "hold-to-sign"

/** The label of the control that signs one request. */
const val HOLD_TO_SIGN = "Hold to Sign"

/** The label of the control when it signs a send and its cancel together (#2806). */
const val HOLD_TO_SIGN_BOTH = "Hold to Sign Both"

/** The test tag of the bar that fills while the control is held. */
internal const val HOLD_TO_SIGN_FILL_TAG = "hold-to-sign-fill"

/** How long the control must be held before it signs. */
const val HOLD_TO_SIGN_MILLIS = 1_200

/** How fast the bar runs back when the hold is let go early. */
private const val RELEASE_MILLIS = 150

/** The keys that hold the control down, as a hardware keyboard or a D-pad sends them. */
private val HOLD_KEYS = setOf(Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.DirectionCenter)

/** The window flags that say another window covers this one, as a tapjacking overlay does. */
private const val OBSCURED_WINDOW_FLAGS = MotionEvent.FLAG_WINDOW_IS_OBSCURED or MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED

/**
 * The control that signs. The owner presses and holds it, and a bar fills from left to right over [HOLD_TO_SIGN_MILLIS].
 * A press that lets go before the bar is full signs nothing, and the bar runs back. When the bar is full, [onSign] runs once
 * while the finger is still down, with a Confirm haptic. A tick plays when a press starts. A press that reaches the window
 * through a covering window starts no hold, and a covering window that appears mid-press cancels the hold. While [enabled] is
 * false the control takes no press at all, and it reads as disabled. [label] names what one hold signs.
 *
 * On both routes below, a hold starts only while Lensly's window has focus, and the window losing focus (to a dialog, the
 * notification shade, or another app's window that takes focus, such as an opened bubble or a floating window) ends the hold at
 * once and leaves no bar behind, also when focus comes back before the next frame. Focus coming back does not resume it: a fresh
 * hold is needed (#3089).
 *
 * TalkBack and switch access reach the control through its long-press action, which [enabled] alone exposes; it has no click
 * action, so a double tap does nothing. The long-press action runs the same full fill over [HOLD_TO_SIGN_MILLIS] before [onSign].
 * The control becoming disabled during that fill cancels it, and a touch press that starts takes the bar over and cancels it too.
 * The long-press action carries no touch, so it has no covering-window flags to read. Lensly's window hides other apps' overlay
 * windows (MainActivity), and another app's activity over Lensly pauses it: a paused Lensly refuses the long-press action, and a
 * pause during the fill cancels it, as a covering window cancels a touch hold. A window that covers Lensly without pausing it or
 * taking its focus (another app's picture-in-picture window, a bubble or a floating window can do that) is not seen by the
 * long-press action (#3089).
 *
 * A hardware keyboard or a D-pad reaches the control by focus. Enter, the NumPad Enter, Space or the D-pad centre key held down
 * fills the bar as a touch hold does: the first key down starts it, a repeat of a held key starts none, and letting go before the
 * bar is full cancels it. Focus moving to another control, a window focus loss or
 * a pause ends a key hold too. The click action stays empty (#4103).
 *
 * Under LenslyClearTheme it takes the 2026-12-11 Lensly look: a capsule at least 52 dp high in the primary colour (the raised fill with
 * secondary text while disabled), and the bar fills in amber with the label dark over it. Its timing is unchanged, and it has no press scale.
 */
@Composable
internal fun HoldToSignButton(
    enabled: Boolean,
    onSign: () -> Unit,
    modifier: Modifier = Modifier,
    label: String = HOLD_TO_SIGN,
) {
    val colors = MaterialTheme.colorScheme
    val clear = LocalLenslyClearPalette.current
    val tick = rememberKeyHaptics()
    val haptics = LocalHapticFeedback.current
    val fill = remember { Animatable(0f) }
    val currentOnSign by rememberUpdatedState(onSign)
    val currentEnabled by rememberUpdatedState(enabled)
    val scope = rememberCoroutineScope()
    // The hold started by the long-press action, which has no finger to lift, and the hold started by a finger.
    var assistiveHold by remember { mutableStateOf<Job?>(null) }
    var touchHold by remember { mutableStateOf<Job?>(null) }
    // The hold started by a hardware key, which ends on the key up.
    var keyHold by remember { mutableStateOf<Job?>(null) }
    // The key that started it, until that key is let go. No other key starts a hold or ends this one.
    var heldKey by remember { mutableStateOf<Key?>(null) }
    // A hold that is cut off by the control becoming disabled leaves no bar behind.
    LaunchedEffect(enabled) {
        if (!enabled) {
            assistiveHold?.cancel()
            keyHold?.cancel()
            fill.snapTo(0f)
        }
    }
    // Lensly's window loses focus when another window takes it. Without focus no hold starts. Each loss ends a running hold at
    // once, from the view root's own focus callback, so a loss that focus comes back from before the next frame ends it too.
    val windowInfo = LocalWindowInfo.current
    val view = LocalView.current
    DisposableEffect(view) {
        val onFocusChange = ViewTreeObserver.OnWindowFocusChangeListener { focused ->
            if (!focused) {
                assistiveHold?.cancel()
                touchHold?.cancel()
                keyHold?.cancel()
                scope.launch { fill.snapTo(0f) }
            }
        }
        view.viewTreeObserver.addOnWindowFocusChangeListener(onFocusChange)
        onDispose { view.viewTreeObserver.takeIf { it.isAlive }?.removeOnWindowFocusChangeListener(onFocusChange) }
    }
    // Another app's activity over Lensly pauses it. A pause ends a running hold and leaves no bar behind. A key up
    // may go to that activity, so a key hold cannot wait for it.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE && (assistiveHold?.isActive == true || touchHold?.isActive == true || keyHold?.isActive == true)) {
                assistiveHold?.cancel()
                touchHold?.cancel()
                keyHold?.cancel()
                scope.launch { fill.snapTo(0f) }
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    Box(
        modifier = modifier
            .testTag(HOLD_TO_SIGN_TAG)
            // The fill takes the control's height, so under LenslyClearTheme the control is as high as its label, and 52 dp at least.
            .then(if (clear != null) Modifier.heightIn(min = 52.dp).height(IntrinsicSize.Min) else Modifier.height(56.dp))
            .clip(LenslyPillShape)
            .background(
                when {
                    clear == null -> if (enabled) MaterialTheme.colorScheme.onSurface else colors.surfaceVariant
                    enabled -> clear.primary
                    else -> clear.raised
                },
            )
            // The label is the one text under this node, so merging the children names the control with it, once.
            .semantics(mergeDescendants = true) {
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
            .onKeyEvent { event ->
                if (event.key !in HOLD_KEYS) return@onKeyEvent false
                when (event.type) {
                    KeyEventType.KeyDown -> {
                        // Only the first key down starts a hold: a held key repeats, and a repeat starts none.
                        if (event.nativeKeyEvent.repeatCount == 0 && (heldKey == null || heldKey == event.key) && keyHold?.isActive != true &&
                            currentEnabled && windowInfo.isWindowFocused
                        ) {
                            heldKey = event.key
                            tick.tap()
                            keyHold = scope.launch {
                                fill.animateTo(1f, tween(HOLD_TO_SIGN_MILLIS, easing = LinearEasing))
                                if (!currentEnabled || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@launch
                                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                                currentOnSign()
                            }
                        }
                        true
                    }
                    KeyEventType.KeyUp -> {
                        // Letting go ends a hold that is not full, and runs the bar back, as lifting a finger does. A hold that a touch or a
                        // long press took over is already cancelled, and its bar is theirs.
                        if (event.key == heldKey) {
                            val hold = keyHold
                            heldKey = null
                            keyHold = null
                            if (hold?.isCancelled == false) {
                                hold.cancel()
                                scope.launch { fill.animateTo(0f, tween(RELEASE_MILLIS)) }
                            }
                        }
                        true
                    }
                    else -> false
                }
            }
            // Focus that moves away, by Tab or an arrow key, takes the key up with it, so it ends a key hold.
            .onFocusChanged {
                if (!it.isFocused && keyHold != null) {
                    keyHold?.cancel()
                    keyHold = null
                    heldKey = null
                    scope.launch { fill.snapTo(0f) }
                }
            }
            .focusable(enabled = enabled)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                // The pointer waits are their own restricted scopes, so the animation runs outside them, as a child job.
                coroutineScope {
                    while (true) {
                        awaitPointerEventScope { awaitUnobscuredDown() }
                        // A window without focus takes no press. Only a new press starts a hold, so a finger already down when
                        // focus comes back, or when a hold ended on a focus loss, starts none.
                        if (!windowInfo.isWindowFocused) continue
                        tick.tap()
                        val hold = launch {
                            fill.animateTo(1f, tween(HOLD_TO_SIGN_MILLIS, easing = LinearEasing))
                            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                            currentOnSign()
                        }
                        touchHold = hold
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
                .background(clear?.spark ?: MaterialTheme.colorScheme.primary),
        )
        if (clear == null) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                color = if (enabled) MaterialTheme.colorScheme.background else colors.onSurfaceVariant,
            )
        } else {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (enabled) clear.onPrimary else clear.ink2,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
            )
            // The same label in dark ink, drawn only over the filled part of the bar, so it reads on the amber.
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .clearAndSetSemantics {}
                    .drawWithContent { clipRect(right = size.width * fill.value) { this@drawWithContent.drawContent() } },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    color = HOLD_FILL_LABEL,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                )
            }
        }
    }
}

/** The label over the amber fill: the dark ink of the light theme in both themes. */
private val HOLD_FILL_LABEL = Color(0xFF2B2530)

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
