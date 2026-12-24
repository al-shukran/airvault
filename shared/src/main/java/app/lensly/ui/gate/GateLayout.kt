package app.lensly.ui.gate

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.LenslyClearTheme

/**
 * The page gutter is 20 dp and the keyboard sits in 16 dp, so the content of a gate page takes this much more than the keyboard's own inset.
 */
private val GATE_INSET = 4.dp

/** The font scale from which a gate page puts its fixed parts first and lets the rest scroll. */
internal const val LARGE_TEXT_SCALE = 1.5f

/** The gap above the field of a gate page, at least. */
private val FIELD_GAP_MIN = 16.dp

/** The gap under the status line of a gate page, at least. */
private val KEYBOARD_GAP_MIN = 12.dp

/**
 * The page of a password screen: the Lensly look, always dark (2026-12-11), on the page colour. The gate's pages are drawn outside the vault's theme, so each wraps
 * itself in it.
 */
@Composable
internal fun GatePage(content: @Composable () -> Unit) {
    LenslyClearTheme(forceDark = true) {
        Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { content() }
    }
}

/**
 * The part of a password screen above its keyboard: [header] at the top, then [field] (the password field and its status line), with the free
 * space split equally above and under the field. The header scrolls when it is taller than the space left, so at a large font size the field and
 * the status line stay on screen. The gaps are 16 dp above the field and 12 dp under it at least, but the gap above the field gives way before the
 * field block reaches under the keyboard. [inset] is the padding at each side, 4 dp
 * on a gate page, whose gutter is 16 dp; a page that sets its own 20 dp gutter passes 0.
 */
@Composable
fun GateBody(
    modifier: Modifier = Modifier,
    inset: Dp = GATE_INSET,
    header: @Composable ColumnScope.() -> Unit,
    field: @Composable ColumnScope.() -> Unit,
) {
    Layout(
        content = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), content = header)
            Column(modifier = Modifier.fillMaxWidth(), content = field)
        },
        modifier = modifier.fillMaxSize().padding(horizontal = inset),
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val fieldPlaceable = measurables[1].measure(Constraints(minWidth = width, maxWidth = width, maxHeight = height))
        val minGaps = (FIELD_GAP_MIN + KEYBOARD_GAP_MIN).roundToPx()
        val headerMax = (height - fieldPlaceable.height - minGaps).coerceAtLeast(0)
        val headerPlaceable = measurables[0].measure(Constraints(minWidth = width, maxWidth = width, maxHeight = headerMax))
        val free = height - headerPlaceable.height - fieldPlaceable.height
        val gapMin = minOf(FIELD_GAP_MIN.roundToPx(), free.coerceAtLeast(0))
        val fieldTop = headerPlaceable.height + maxOf(gapMin, free / 2)
        layout(width, height) {
            headerPlaceable.placeRelative(0, 0)
            fieldPlaceable.placeRelative(0, fieldTop)
        }
    }
}
