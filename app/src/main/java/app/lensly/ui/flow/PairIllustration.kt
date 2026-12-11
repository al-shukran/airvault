package app.lensly.ui.flow

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.LocalLenslyClearPalette

/** The drawing's size in dp: the 232 by 108 view box of the approved 2026-12-11 frame, drawn at one dp to a unit. */
private const val DRAWING_WIDTH = 232
private const val DRAWING_HEIGHT = 108

/**
 * Phone scans phone: Lensly's phone on the left shows the pairing code, and the online wallet's phone on the right reads it with
 * its camera, its scan corners in the spark. A dashed beam runs from the code to the camera. It is drawn with Canvas, so it needs no image,
 * at the size and the place of the approved frame, centred in [modifier]'s width.
 */
@Composable
internal fun PairIllustration(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val spark = LocalLenslyClearPalette.current?.spark ?: colors.primary
    Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Canvas(
            modifier = Modifier
                .size(width = DRAWING_WIDTH.dp, height = DRAWING_HEIGHT.dp)
                .semantics { contentDescription = "Your phone shows a code, and the online wallet's camera scans it." },
        ) {
            val unit = 1.dp.toPx()
            fun at(x: Float, y: Float) = Offset(x * unit, y * unit)
            val outline = Stroke(width = 1.5f * unit)
            val phone = Size(46f * unit, 96f * unit)
            val corner = CornerRadius(9f * unit)

            // Lensly's phone, with the code on its screen.
            drawRoundRect(colors.outline, at(34f, 6f), phone, corner, style = outline)
            val ring = Path().apply {
                fillType = PathFillType.EvenOdd
                addRect(Rect(at(45f, 42f), at(56f, 53f)))
                addRect(Rect(at(48f, 45f), at(53f, 50f)))
            }
            drawPath(ring, colors.onSurface)
            CODE_MODULES.forEach { (left, top, right, bottom) ->
                drawRect(colors.onSurface, topLeft = at(left, top), size = Size((right - left) * unit, (bottom - top) * unit))
            }

            // The online wallet's phone, with its scan corners and a scan line across them.
            drawRoundRect(colors.outline, at(152f, 6f), phone, corner, style = outline)
            val corners = Path()
            SCAN_CORNERS.forEach { points ->
                corners.moveTo(points[0].x * unit, points[0].y * unit)
                corners.lineTo(points[1].x * unit, points[1].y * unit)
                corners.lineTo(points[2].x * unit, points[2].y * unit)
            }
            drawPath(corners, spark, style = Stroke(width = 2f * unit, cap = StrokeCap.Butt, join = StrokeJoin.Miter))
            drawLine(spark.copy(alpha = SCAN_LINE_ALPHA), at(162f, 54f), at(188f, 54f), strokeWidth = unit)

            // The beam from the code to the camera.
            drawLine(
                color = colors.outline,
                start = at(86f, 54f),
                end = at(146f, 54f),
                strokeWidth = 1.5f * unit,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f * unit, 4f * unit)),
            )
        }
    }
}

/** The modules of the code on Lensly's phone besides its finder ring, as left, top, right and bottom in view-box units. */
private val CODE_MODULES = listOf(
    listOf(60f, 42f, 68f, 47f),
    listOf(45f, 57f, 50f, 68f),
    listOf(53f, 57f, 61f, 62f),
    listOf(64f, 52f, 68f, 62f),
    listOf(56f, 64f, 68f, 68f),
)

/** The four scan corners of the online wallet's phone, each as the three points of its elbow in view-box units. */
private val SCAN_CORNERS = listOf(
    listOf(Offset(162f, 48f), Offset(162f, 42f), Offset(168f, 42f)),
    listOf(Offset(182f, 42f), Offset(188f, 42f), Offset(188f, 48f)),
    listOf(Offset(188f, 60f), Offset(188f, 66f), Offset(182f, 66f)),
    listOf(Offset(168f, 66f), Offset(162f, 66f), Offset(162f, 60f)),
)

/** The scan line's opacity, as the frame draws it. */
private const val SCAN_LINE_ALPHA = 0.6f
