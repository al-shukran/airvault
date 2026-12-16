package app.lensly.ui.settings

import app.lensly.ui.theme.lenslyClearPalette
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.fillMaxSize
import app.lensly.ui.theme.fullLine
import app.lensly.ui.theme.LocalLenslyClearPalette
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.components.KitIcons
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lensly.ui.camera.EntryGesture
import app.lensly.ui.camera.EntryGesturePad
import app.lensly.ui.components.LenslyScreen
import app.lensly.ui.components.PillChip
import app.lensly.ui.components.ScreenHeadline
import app.lensly.ui.components.SettingsSection
import app.lensly.ui.components.pressFeedback
import app.lensly.ui.components.rememberKeyHaptics
import app.lensly.ui.components.tapHaptic
import app.lensly.ui.theme.LenslySpacing
import app.lensly.ui.wallet.StepHeader

/** A change of the gesture has two steps: the App Password, then the practice. */
private const val CHANGE_STEP_COUNT = 2

/**
 * The Hidden Entry Gesture: one card for each of the four gestures, each with its demo, icon, title and description. The
 * current one is selected and cannot be chosen again. Choosing another starts the change, which asks for the App Password and
 * then has the owner practise the new gesture.
 */
@Composable
fun EntryGestureScreen(
    current: EntryGesture,
    onChoose: (EntryGesture) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val clear = LocalLenslyClearPalette.current != null
    LenslyScreen(title = "Hidden Entry Gesture", modifier = modifier, onBack = onBack) {
        Text(
            text = "The gesture opens the hidden area from the camera. To change it, enter your Application Password, then perform " +
                "the new gesture once. It is saved only after it works.",
            style = if (clear) MaterialTheme.typography.bodyMedium.fullLine() else MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = if (clear) LenslySpacing.sm else LenslySpacing.md),
        )
        SettingsSection("Choose One") {
            Column(verticalArrangement = Arrangement.spacedBy(if (clear) 0.dp else LenslySpacing.sm)) {
                for (gesture in EntryGesture.entries) {
                    GestureOption(
                        gesture = gesture,
                        current = gesture == current,
                        onChoose = { onChoose(gesture) },
                    )
                }
            }
        }
        Spacer(Modifier.height(LenslySpacing.xl))
    }
}

/**
 * One gesture as a selectable card: its demo, then its icon, title and description. The current gesture is selected, with a
 * mark, and is not offered again. Choosing any other calls [onChoose].
 */
@Composable
private fun GestureOption(gesture: EntryGesture, current: Boolean, onChoose: () -> Unit) {
    if (LocalLenslyClearPalette.current != null) {
        ClearGestureOption(gesture, current, onChoose)
        return
    }
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.large
    val haptics = rememberKeyHaptics()
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .pressFeedback(interaction, enabled = true)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, if (current) colors.primary else colors.outline, shape)
            .tapHaptic(haptics, enabled = !current)
            .selectable(
                selected = current,
                enabled = !current,
                interactionSource = interaction,
                indication = null,
                role = Role.RadioButton,
                onClick = onChoose,
            )
            .padding(LenslySpacing.md),
        verticalArrangement = Arrangement.spacedBy(LenslySpacing.sm),
    ) {
        GestureDemo(gesture = gesture, modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = gesture.icon(),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(24.dp),
            )
            Spacer(Modifier.width(LenslySpacing.sm))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = gesture.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = gesture.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
            }
            if (current) {
                Spacer(Modifier.width(LenslySpacing.sm))
                PillChip(text = "Current")
            }
        }
    }
}

/**
 * One gesture under LenslyClearTheme: the current one has a 2 dp ink edge with 16 dp corners, 8 dp outside the page's gutter so its content stays on
 * the gutter, and each of the others sits under a hairline. The demo, its caption, then the icon, title, description and, on the current one, the
 * "Current" tag.
 */
@Composable
private fun ClearGestureOption(gesture: EntryGesture, current: Boolean, onChoose: () -> Unit) {
    val palette = lenslyClearPalette()
    val shape = RoundedCornerShape(16.dp)
    val haptics = rememberKeyHaptics()
    val interaction = remember { MutableInteractionSource() }
    val block = Modifier
        .fillMaxWidth()
        .pressFeedback(interaction, enabled = true)
        .then(
            if (current) {
                // Wider than the gutter by 8 dp on each side, so the edge is outside the text.
                Modifier.layout { measurable, constraints ->
                    val extra = 8.dp.roundToPx() * 2
                    val placeable = measurable.measure(constraints.copy(minWidth = constraints.maxWidth + extra, maxWidth = constraints.maxWidth + extra))
                    layout(constraints.maxWidth, placeable.height) { placeable.place(-extra / 2, 0) }
                }.clip(shape).border(2.dp, palette.ink, shape).padding(horizontal = 6.dp, vertical = 14.dp)
            } else {
                Modifier.drawBehind { drawRect(palette.hairline, size = androidx.compose.ui.geometry.Size(size.width, 1.dp.toPx())) }
                    .padding(top = 16.dp, bottom = 16.dp)
            },
        )
        .tapHaptic(haptics, enabled = !current)
        .selectable(
            selected = current,
            enabled = !current,
            interactionSource = interaction,
            indication = null,
            role = Role.RadioButton,
            onClick = onChoose,
        )
    Column(modifier = block) {
        GestureDemo(gesture = gesture, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(imageVector = gesture.icon(), contentDescription = null, tint = palette.ink, modifier = Modifier.size(24.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(text = gesture.title, style = ClearAirType.rowTitle.fullLine(), color = palette.ink)
                Text(text = gesture.description, style = ClearAirType.small.fullLine(), color = palette.ink2)
            }
            if (current) {
                Text(
                    text = "Current",
                    style = ClearAirType.label.fullLine(),
                    color = palette.ink,
                    modifier = Modifier.border(1.dp, palette.hairline, RoundedCornerShape(percent = 50)).padding(horizontal = 10.dp, vertical = 2.dp),
                )
            }
        }
    }
}

/** The icon that stands for the gesture: a tap on the viewfinder, a swipe, a zoom, or a camera switch. */
private fun EntryGesture.icon(): ImageVector = when (this) {
    EntryGesture.DOUBLE_TAP_HOLD -> Icons.Filled.Place
    EntryGesture.THUMBNAIL_HOLD_SWIPE -> Icons.AutoMirrored.Filled.ArrowForward
    EntryGesture.PINCH_TRIPLE_TAP -> Icons.Filled.Add
    EntryGesture.SWITCH_THEN_SHUTTER_HOLD -> Icons.Filled.Refresh
}

/**
 * The practice step of a change: the owner performs [gesture] on a surface laid out like the camera. [onPerformed] runs once,
 * when the gesture works there. Nothing is saved until then.
 */
@Composable
fun EntryGesturePracticeStep(
    gesture: EntryGesture,
    onPerformed: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LenslyScreen(title = "Hidden Entry Gesture", modifier = modifier, onBack = onBack, scrollable = false) {
        val clear = LocalLenslyClearPalette.current != null
        StepHeader(step = 2, count = CHANGE_STEP_COUNT)
        Spacer(Modifier.height(if (clear) 20.dp else LenslySpacing.lg))
        ScreenHeadline(text = "Practice")
        Spacer(Modifier.height(if (clear) LenslySpacing.xs else LenslySpacing.sm))
        val practice = "Do this once: ${gesture.description} The gesture is saved only after it works."
        Text(
            text = practice,
            style = if (clear) MaterialTheme.typography.bodyMedium.fullLine() else MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics {
                contentDescription = "$practice With a screen reader, use the action Camera options on the viewfinder."
            },
        )
        // The camera bar of the pad carries its own 12 dp under LenslyClearTheme.
        Spacer(Modifier.height(if (clear) 0.dp else LenslySpacing.md))
        EntryGesturePad(gesture = gesture, onPerformed = onPerformed, modifier = Modifier.weight(1f))
    }
}
