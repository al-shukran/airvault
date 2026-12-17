package app.lensly.ui.components

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import app.lensly.ui.theme.LocalReducedMotion
import app.lensly.ui.theme.LumenMotion

/**
 * The press and the tap of every tappable Lensly and Lumio surface (section 3.4). The surface shrinks to [scale] and the ripple starts on the frame of
 * the touch-down, and both let go on the release, or when a scroll takes the touch. A long press calls [onLongClick] when it is set. Compose's
 * clickable waits about 40 ms inside a scrollable before it shows a press, so this modifier reads the touch itself and feeds the press to the ripple at
 * once. [shape] clips the ripple to the surface. [releaseSpring] brings the surface back to full size after a release. It is the only press feedback
 * of a tappable surface, and it gives the button role. The surface takes keyboard focus when enabled, and Enter, Space and the D-pad centre key
 * run [onClick] as a tap does.
 * While it holds keyboard focus it draws a focus ring (see [focusRing]); a touch draws none.
 */
fun Modifier.lumioPress(
    scale: Float,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    shape: Shape? = null,
    releaseSpring: AnimationSpec<Float> = LumenMotion.spatialFast,
): Modifier = composed {
    val interaction = remember { MutableInteractionSource() }
    // Focus has its own source, so a focused surface draws no press and no ripple.
    val focus = remember { MutableInteractionSource() }
    val press = remember { Animatable(1f) }
    val reduced = LocalReducedMotion.current
    val currentOnClick by rememberUpdatedState(onClick)
    val currentOnLongClick by rememberUpdatedState(onLongClick)
    val hasLongClick = onLongClick != null
    // A key up counts only after a key down here, so focus moved under a held key activates nothing.
    var keyDown by remember { mutableStateOf(false) }
    this
        .graphicsLayer {
            scaleX = press.value
            scaleY = press.value
        }
        .then(if (shape != null) Modifier.clip(shape) else Modifier)
        .indication(interaction, LocalIndication.current)
        .onFocusChanged { if (!it.isFocused) keyDown = false }
        .focusable(enabled = enabled, interactionSource = focus)
        .focusRing(focus, shape ?: RectangleShape, MaterialTheme.colorScheme.onSurface)
        .onKeyEvent { event ->
            if (!enabled || event.key !in ACTIVATE_KEYS) return@onKeyEvent false
            if (event.type == KeyEventType.KeyDown) {
                if (event.nativeKeyEvent.repeatCount == 0) keyDown = true
                false
            } else if (event.type == KeyEventType.KeyUp && keyDown) {
                keyDown = false
                currentOnClick()
                true
            } else {
                false
            }
        }
        .pointerInput(enabled, scale, reduced, hasLongClick, releaseSpring) {
            if (enabled) {
                detectTapGestures(
                    onPress = { position ->
                        val pressed = PressInteraction.Press(position)
                        if (!reduced) press.snapTo(scale)
                        interaction.emit(pressed)
                        val released = tryAwaitRelease()
                        interaction.emit(if (released) PressInteraction.Release(pressed) else PressInteraction.Cancel(pressed))
                        if (reduced) press.snapTo(1f) else press.animateTo(1f, releaseSpring)
                    },
                    onLongPress = if (hasLongClick) {
                        { _ -> currentOnLongClick?.invoke() }
                    } else {
                        null
                    },
                    onTap = { currentOnClick() },
                )
            }
        }
        .semantics(mergeDescendants = true) {
            role = Role.Button
            if (enabled) {
                this.onClick(label = null, action = { currentOnClick(); true })
                if (hasLongClick) this.onLongClick(label = null, action = { currentOnLongClick?.invoke(); true })
            } else {
                disabled()
            }
        }
}

internal val ACTIVATE_KEYS = setOf(Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.DirectionCenter)
