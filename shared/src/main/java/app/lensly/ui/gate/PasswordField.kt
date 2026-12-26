package app.lensly.ui.gate

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lensly.ui.components.DotProgress
import app.lensly.ui.theme.ClearAirPalette
import app.lensly.ui.theme.LenslySpacing
import app.lensly.ui.theme.LocalLenslyClearPalette
import app.lensly.ui.theme.labelCase

/**
 * Password display: one dot-matrix dot per entered character, on a hairline rule that marks the field. It takes only the
 * character count, so the plaintext never reaches the UI layer. There is deliberately no reveal toggle.
 *
 * When the field is empty it shows a short muted dash. Once the row is full it stays full, and the
 * accessibility description still reports the exact character count. With [onClick] set, a tap calls it, which is how a
 * screen brings its keyboard back.
 *
 * Under LenslyClearTheme it is the password field of the 2026-12-11 Lensly look: a box at least 56 dp high with a 2 dp ink edge and 16 dp
 * corners in place of the rule, and 10 dp dots 6 dp apart, both growing with the font scale.
 */
@Composable
fun PasswordField(
    length: Int,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    // In a short window the Lensly box is 48 dp, not 56 (see PasswordStep).
    compact: Boolean = false,
) {
    val description = if (length == 0) "Password empty" else "$length characters entered"
    val clear = LocalLenslyClearPalette.current
    if (clear != null) {
        ClearPasswordField(length, description, modifier, onClick, clear, if (compact) CLEAR_FIELD_HEIGHT_COMPACT else CLEAR_FIELD_HEIGHT)
        return
    }
    val colors = MaterialTheme.colorScheme
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(FIELD_HEIGHT)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .semantics { contentDescription = description },
    ) {
        val line = RULE_THICKNESS.toPx()
        val dot = DOT_DIAMETER.toPx()
        val pitch = DOT_PITCH.toPx()
        // The dots are centred in the space above the rule.
        val centerY = (size.height - line) / 2f

        drawLine(
            color = colors.outline,
            start = Offset(0f, size.height - line / 2f),
            end = Offset(size.width, size.height - line / 2f),
            strokeWidth = line,
        )

        if (length == 0) {
            val dashWidth = DASH_WIDTH.toPx()
            val dashHeight = DASH_HEIGHT.toPx()
            drawRect(
                color = colors.onSurfaceVariant,
                topLeft = Offset(0f, centerY - dashHeight / 2f),
                size = Size(dashWidth, dashHeight),
            )
            return@Canvas
        }

        // Dots fill from the left. Extra characters past the last slot are not drawn.
        val maxVisible = ((size.width + (pitch - dot)) / pitch).toInt().coerceAtLeast(1)
        val shown = minOf(length, maxVisible)
        val radius = dot / 2f
        for (i in 0 until shown) {
            val x = radius + i * pitch
            drawCircle(color = colors.onSurface, radius = radius, center = Offset(x, centerY))
        }
    }
}

@Composable
private fun ClearPasswordField(length: Int, description: String, modifier: Modifier, onClick: (() -> Unit)?, palette: ClearAirPalette, minHeight: Dp) {
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val shape = RoundedCornerShape(CLEAR_FIELD_CORNER)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = minHeight)
            .clip(shape)
            .border(CLEAR_FIELD_EDGE, palette.ink, shape)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .semantics { contentDescription = description }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Canvas(modifier = Modifier.fillMaxWidth().height(CLEAR_DOT_DIAMETER * scale)) {
            if (length == 0) {
                val dashHeight = DASH_HEIGHT.toPx()
                drawRect(
                    color = palette.ink2,
                    topLeft = Offset(0f, (size.height - dashHeight) / 2f),
                    size = Size(CLEAR_DASH_WIDTH.toPx(), dashHeight),
                )
                return@Canvas
            }
            val dot = (CLEAR_DOT_DIAMETER * scale).toPx()
            val pitch = dot + (CLEAR_DOT_GAP * scale).toPx()
            // Dots fill from the left. Extra characters past the last slot are not drawn.
            val maxVisible = ((size.width + pitch - dot) / pitch).toInt().coerceAtLeast(1)
            for (i in 0 until minOf(length, maxVisible)) {
                drawCircle(color = palette.ink, radius = dot / 2f, center = Offset(dot / 2f + i * pitch, size.height / 2f))
            }
        }
    }
}

/**
 * The line under a password field. Its height is the same whatever it shows, so the keyboard below never moves.
 *
 * With [working] set, a progress row shows, and [text] sits beside it. Otherwise [text] is shown in [tone], or the line
 * is empty when [text] is null. Its text is announced as it changes, unless [announced] is false.
 */
@Composable
fun GateStatusLine(
    text: String?,
    modifier: Modifier = Modifier,
    working: Boolean = false,
    announced: Boolean = true,
    tone: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            // A line that wraps at large text grows the row instead of losing its last words (#3524).
            .heightIn(min = if (LocalLenslyClearPalette.current != null) CLEAR_STATUS_HEIGHT else STATUS_HEIGHT),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (working) {
            // Under the Lensly look the dots are amber, as the approved gate pages draw them.
            DotProgress(
                description = text ?: "Working",
                color = LocalLenslyClearPalette.current?.spark ?: MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.width(LenslySpacing.sm))
        }
        if (text != null) {
            Text(
                text = labelCase(text),
                modifier = if (announced) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
                style = MaterialTheme.typography.labelMedium,
                color = tone,
            )
        }
    }
}

/**
 * The lines under the password field of an App Password check that is not running: [DEVICE_CHECK_NOTICE] when the last device check was
 * [cancelled], and [warning], the tries left before the erase. Both show together: the notice never takes the warning's place. After a try made
 * during a Failure Delay, [waitMs] is the wait still to run, shown in the notice's place. It changes each second, so it is not a live region:
 * [RefusalAnnouncement] speaks it once (#4339).
 */
@Composable
fun CheckNotices(cancelled: Boolean, warning: String?, waitMs: Long? = null) {
    Column {
        if (cancelled) GateStatusLine(text = DEVICE_CHECK_NOTICE)
        if (waitMs != null) GateStatusLine(text = waitNotice(waitMs), announced = false)
        if (warning != null) GateStatusLine(text = warning)
    }
}

/** What a screen reader says once for each refused App Password try. It names no factor, as the gate's screens never do. */
const val REFUSED_ANNOUNCEMENT = "That password did not work. Try again."

/**
 * Announces a refused try to a screen reader and draws nothing, so the screen looks as it did. The node stays composed, and its
 * description is set only while [refused] is true, so each refusal is a new change for the screen reader to announce. It takes no
 * room in the layout but is one pixel large, over the content above it: a node with empty bounds is left out of the accessibility tree.
 *
 * A try made during a Failure Delay was not judged, so it is no refusal: the wait is announced instead, as [waitMs] first gives it, and not again
 * as it counts down (#4339).
 */
@Composable
fun RefusalAnnouncement(refused: Boolean, waitMs: Long? = null) {
    val wait = remember(waitMs == null) { waitMs?.let(::waitNotice) }
    Spacer(
        Modifier.layout { measurable, _ ->
            val pixel = measurable.measure(Constraints.fixed(1, 1))
            layout(0, 0) { pixel.place(0, -1) }
        }.semantics {
            liveRegion = LiveRegionMode.Polite
            (if (refused) REFUSED_ANNOUNCEMENT else wait)?.let { contentDescription = it }
        },
    )
}

private val FIELD_HEIGHT = 40.dp
private val RULE_THICKNESS = 1.dp
private val DOT_DIAMETER = 12.dp
private val DOT_PITCH = 18.dp
private val DASH_WIDTH = 16.dp
private val DASH_HEIGHT = 2.dp
private val STATUS_HEIGHT = 24.dp
private val CLEAR_STATUS_HEIGHT = 18.dp
private val CLEAR_FIELD_HEIGHT = 56.dp
private val CLEAR_FIELD_HEIGHT_COMPACT = 48.dp
private val CLEAR_FIELD_EDGE = 2.dp
private val CLEAR_FIELD_CORNER = 16.dp
private val CLEAR_DOT_DIAMETER = 10.dp
private val CLEAR_DOT_GAP = 6.dp
private val CLEAR_DASH_WIDTH = 14.dp
