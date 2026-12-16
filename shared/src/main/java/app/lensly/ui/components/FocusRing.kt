package app.lensly.ui.components

import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Set on a control while its focus ring is drawn, so a test can see the ring. */
internal val FocusRingShownKey = SemanticsPropertyKey<Boolean>("FocusRingShown")

private val RING_WIDTH = 2.dp
private val RING_GAP = 1.dp

/**
 * A keyboard or D-pad focus ring for a control whose press is drawn by its own clickable (indication null). While [interaction] reports focus,
 * a 2 dp stroke of [shape] is drawn inside the bounds, its centre [inset] + 1 dp in from each edge. [outsetX] moves the left and right sides
 * outward by that amount, for a row that fills its width. A touch does not move focus, so a tap shows no ring.
 */
@Composable
fun Modifier.focusRing(
    interaction: InteractionSource,
    shape: Shape,
    color: Color,
    inset: Dp = 0.dp,
    outsetX: Dp = 0.dp,
): Modifier {
    val focused by interaction.collectIsFocusedAsState()
    if (!focused) return this
    return this
        .drawWithContent {
            drawContent()
            val y = (inset + RING_GAP).toPx()
            val x = y - outsetX.toPx()
            val outline = shape.createOutline(Size(size.width - 2 * x, size.height - 2 * y), layoutDirection, this)
            withTransform({ translate(left = x, top = y) }) {
                drawPath(outline.toPath(), color, style = Stroke(RING_WIDTH.toPx()))
            }
        }
        .semantics { this[FocusRingShownKey] = true }
}

private fun Outline.toPath(): Path = when (this) {
    is Outline.Rectangle -> Path().apply { addRect(rect) }
    is Outline.Rounded -> Path().apply { addRoundRect(roundRect) }
    is Outline.Generic -> path
}
