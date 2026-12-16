package app.lensly.ui.components

import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Lays the control out [horizontal] and [vertical] smaller on each side than it is measured, so the page does not move. [top] and
 * [bottom] set one vertical side alone, for a control whose neighbour takes the other side.
 */
fun Modifier.touchOutset(horizontal: Dp = 0.dp, vertical: Dp = 0.dp, top: Dp = vertical, bottom: Dp = vertical): Modifier = layout { measurable, constraints ->
    val x = horizontal.roundToPx()
    val above = top.roundToPx()
    val extra = above + bottom.roundToPx()
    val inner = Constraints(
        minWidth = constraints.minWidth + 2 * x,
        maxWidth = if (constraints.hasBoundedWidth) constraints.maxWidth + 2 * x else Constraints.Infinity,
        minHeight = constraints.minHeight + extra,
        maxHeight = if (constraints.hasBoundedHeight) constraints.maxHeight + extra else Constraints.Infinity,
    )
    val placeable = measurable.measure(inner)
    layout(placeable.width - 2 * x, placeable.height - extra) { placeable.place(-x, -above) }
}

/** [press] (the clickable) gets bounds larger than the drawn control by [horizontal] and [vertical] on each side. */
fun Modifier.pressOutset(press: Modifier, horizontal: Dp = 0.dp, vertical: Dp = 0.dp): Modifier =
    touchOutset(horizontal, vertical).then(press).padding(horizontal = horizontal, vertical = vertical)

/**
 * The pill track of a segmented control, drawn [outset] inside the top and bottom of this node and not clipped, so its segments can be
 * 48 dp tall. Its fill is [fill], with a 1 dp [border] when given.
 */
fun Modifier.segmentTrack(fill: Color, outset: Dp, border: Color? = null): Modifier = touchOutset(vertical = outset).drawBehind {
    val inset = outset.toPx()
    val height = size.height - 2 * inset
    val corner = CornerRadius(height / 2f)
    drawRoundRect(color = fill, topLeft = Offset(0f, inset), size = Size(size.width, height), cornerRadius = corner)
    if (border != null) {
        drawRoundRect(color = border, topLeft = Offset(0f, inset), size = Size(size.width, height), cornerRadius = corner, style = Stroke(1.dp.toPx()))
    }
}
