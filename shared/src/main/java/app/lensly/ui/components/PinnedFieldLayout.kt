package app.lensly.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The body of a password step: [top] (the step line, the headline and the words) above a [field] block (the password field and its status line).
 * The field block keeps its own height and sits centred in the room [top] leaves, or right above the keyboard when [pinned]. When [top] is taller
 * than that room it scrolls, and the field block stays where it is, so the keyboard below and the field never move off the screen. [top] keeps
 * at least [minTopHeight], so its words (a warning among them) can still be scrolled to when the field block alone would fill the room; the field
 * block then scrolls in what is left, from its top, or from its bottom with [fieldFromBottom], so the lines under the field show first.
 */
@Composable
fun PinnedFieldLayout(
    top: @Composable ColumnScope.() -> Unit,
    field: @Composable ColumnScope.() -> Unit,
    modifier: Modifier = Modifier,
    // At large text the approved frames pin the field block right above the keyboard instead of centring it.
    pinned: Boolean = LocalDensity.current.fontScale >= PINNED_FROM_FONT_SCALE,
    minTopHeight: Dp = MIN_TOP_HEIGHT,
    fieldFromBottom: Boolean = false,
) {
    Layout(
        content = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), content = top)
            Column(modifier = Modifier.verticalScroll(rememberScrollState(), reverseScrolling = fieldFromBottom), content = field)
        },
        modifier = modifier,
    ) { measurables, constraints ->
        val fieldMax = (constraints.maxHeight - minTopHeight.roundToPx()).coerceAtLeast(0)
        val fieldPlaceable = measurables[1].measure(Constraints(constraints.maxWidth, constraints.maxWidth, 0, fieldMax))
        val topMax = (constraints.maxHeight - fieldPlaceable.height).coerceAtLeast(0)
        val topPlaceable = measurables[0].measure(Constraints(constraints.maxWidth, constraints.maxWidth, 0, topMax))
        val height = constraints.maxHeight
        val free = (height - topPlaceable.height - fieldPlaceable.height).coerceAtLeast(0)
        layout(constraints.maxWidth, height) {
            topPlaceable.placeRelative(0, 0)
            fieldPlaceable.placeRelative(0, topPlaceable.height + if (pinned) free else free / 2)
        }
    }
}

/**
 * Whether the usable height, the window without the system bars and cutouts, is up to 640 dp. A password screen then closes up the space around
 * its field, so the notice and the tries left still show whole at large text.
 */
@Composable
fun isShortWindow(): Boolean {
    val density = LocalDensity.current
    val bars = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val usable = LocalWindowInfo.current.containerSize.height - bars.getTop(density) - bars.getBottom(density)
    return with(density) { usable.toDp() } <= SHORT_WINDOW_HEIGHT
}

private val SHORT_WINDOW_HEIGHT = 640.dp
private const val PINNED_FROM_FONT_SCALE = 1.5f

/** The least height of the top block of [PinnedFieldLayout] by default: one touch target, so it can be scrolled. */
private val MIN_TOP_HEIGHT = 48.dp
