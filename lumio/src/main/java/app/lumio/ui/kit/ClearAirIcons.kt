package app.lumio.ui.kit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.PathParser

/**
 * The Clear Air glyphs. Each is drawn on a 24 unit grid with a 1.6 unit round stroke and no fill, as the proposal's icon set is. The path data is the
 * proposal's own, so a glyph reads the same as its mockup.
 */
enum class ClearAirGlyph(private val data: List<String>) {
    HOME(listOf("M4 10.8l8-6.3 8 6.3v8a1.7 1.7 0 0 1-1.7 1.7H5.7A1.7 1.7 0 0 1 4 18.8z", "M10 20.5v-5.2h4v5.2")),
    ACCOUNTS(listOf("M12 3.6l8.2 4.6-8.2 4.6-8.2-4.6z", "M3.8 12.4l8.2 4.6 8.2-4.6M3.8 16.4l8.2 4.6 8.2-4.6")),
    PORTFOLIO(listOf("M20 12a8 8 0 1 1-8-8v8z", "M15 4.6A8 8 0 0 1 19.4 9H15z")),
    EXPLORE(listOf(circle(12f, 12f, 8.5f), "M15.2 8.8l-1.8 4.6-4.6 1.8 1.8-4.6z")),
    SETTINGS(listOf("M4 7.5h9M18 7.5h2M4 16.5h2M11 16.5h9", circle(15.5f, 7.5f, 2.4f), circle(8.5f, 16.5f, 2.4f))),
    SEARCH(listOf(circle(11f, 11f, 6.5f), "M16 16l4.5 4.5")),
    GLOBE(listOf(circle(12f, 12f, 8.5f), "M3.5 12h17M12 3.5c2.6 2.5 2.6 14.5 0 17M12 3.5c-2.6 2.5-2.6 14.5 0 17")),
    LOCK(listOf("M7.6 10.5h8.8a2.6 2.6 0 0 1 2.6 2.6v4.8a2.6 2.6 0 0 1-2.6 2.6H7.6a2.6 2.6 0 0 1-2.6-2.6v-4.8a2.6 2.6 0 0 1 2.6-2.6z", "M8.2 10.5V8a3.8 3.8 0 0 1 7.6 0v2.5")),
    BACK(listOf("M19.5 12H5M11 6l-6 6 6 6")),
    DOWN(listOf("M6 9.5l6 6 6-6")),
    CHEVRON(listOf("M9 5.5l6.5 6.5L9 18.5")),
    COPY(listOf("M9 9h10v10H9z", "M15 9V6.5A1.5 1.5 0 0 0 13.5 5h-8A1.5 1.5 0 0 0 4 6.5v8A1.5 1.5 0 0 0 5.5 16H8")),
    CLOSE(listOf("M6 6l12 12M18 6L6 18")),
    CHECK(listOf("M5 12.5l4.5 4.5L19 7.5")),
    INFO(listOf(circle(12f, 12f, 8.5f), "M12 11v5.5M12 7.8v.1")),
    ALERT(listOf("M12 4l8.5 15H3.5z", "M12 10v4M12 16.8v.1")),
    STAR(listOf("M12 3.6l2.6 5.4 5.9.7-4.4 4 1.2 5.9L12 16.7l-5.3 2.9 1.2-5.9-4.4-4 5.9-.7z")),
    SCAN(listOf("M4 9V6.5A2.5 2.5 0 0 1 6.5 4H9M15 4h2.5A2.5 2.5 0 0 1 20 6.5V9M20 15v2.5a2.5 2.5 0 0 1-2.5 2.5H15M9 20H6.5A2.5 2.5 0 0 1 4 17.5V15M7.5 12h9")),
    PLUS(listOf("M12 5v14M5 12h14")),
    SORT(listOf("M12 5v14M7 14l5 5 5-5")),
    DRAG(listOf("M5 9h14M5 15h14")),
    SUN(listOf(circle(12f, 12f, 3.6f), "M12 3v2M12 19v2M3 12h2M19 12h2M5.6 5.6l1.4 1.4M17 17l1.4 1.4M5.6 18.4L7 17M17 7l1.4-1.4")),
    SEND(listOf("M7 17L17 7M9 7h8v8")),
    KEY(listOf(circle(8f, 15.5f, 3.5f), "M10.5 13L19 4.5M16 7.5l2.5 2.5M13.5 10l1.8 1.8")),
    SHIELD(listOf("M12 3.5l7.5 3v5.3c0 4.4-3.1 7.8-7.5 9.2-4.4-1.4-7.5-4.8-7.5-9.2V6.5z")),
    FINGERPRINT(
        listOf(
            "M7.4 18.6c-.8-1.9-1.2-3.9-1.2-6.1a5.8 5.8 0 0 1 9.7-4.3M17.6 10.3c.1.7.2 1.4.2 2.2 0 1.6-.2 3.2-.6 4.6",
            "M9.7 20.1c-.7-1.7-1-3.5-1-5.4v-2.2a3.3 3.3 0 0 1 6.6 0v1.9M12 12.5v2.2c0 2 .4 3.9 1.1 5.6",
        ),
    ),
    HAND(
        listOf(
            "M9 12V6.5a1.5 1.5 0 0 1 3 0V11M12 10.5V9a1.5 1.5 0 0 1 3 0v2M15 10.5a1.5 1.5 0 0 1 3 0V14c0 3.6-2.6 6.5-6.2 6.5-2.3 0-3.8-1-5-2.8l-2.2-3.3a1.5 1.5 0 0 1 2.5-1.6L9 15",
        ),
    ),
    CLOCK(listOf(circle(12f, 12f, 8.5f), "M12 7.5V12l3 2")),
    BOOK(
        listOf(
            "M6.5 4h11A1.5 1.5 0 0 1 19 5.5V17.5H6.5A1.5 1.5 0 0 0 5 19V5.5A1.5 1.5 0 0 1 6.5 4z",
            "M5 19a1.5 1.5 0 0 0 1.5 1.5H19V17.5",
        ),
    ),
    NODE(
        listOf(
            "M6 5h12a2 2 0 0 1 2 2v2a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2z",
            "M6 13h12a2 2 0 0 1 2 2v2a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2v-2a2 2 0 0 1 2-2z",
            "M7.5 8h.5M7.5 16h.5",
        ),
    ),
    TREND(listOf("M4 18l5-6 4 3 7-9M15 6h5v5")),
    SWAP(listOf("M5 8h13l-3-3M19 16H6l3 3")),
    BANK(listOf("M4 10l8-6 8 6M6 10v8M10 10v8M14 10v8M18 10v8M4 20h16")),
    GRID(listOf(tile(4f, 4f), tile(13.5f, 4f), tile(4f, 13.5f), tile(13.5f, 13.5f))),
    NETWORK(listOf(circle(12f, 5.5f, 2.5f), circle(5.5f, 17.5f, 2.5f), circle(18.5f, 17.5f, 2.5f), "M10.8 7.7l-4 7.6M13.2 7.7l4 7.6M8 17.5h8")),
    NOTEBOOK(listOf("M7 4h10a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2z", "M9 4v16")),
    SPROUT(listOf("M12 20V9M12 9c0-3-2-5-6-5 0 3 2 5 6 5zm0 3c0-3 2-5 6-5 0 3-2 5-6 5zM7 20h10")),
    RESTAKE(listOf("M19 8a8 8 0 0 0-14-1M5 3v4h4M5 16a8 8 0 0 0 14 1M19 21v-4h-4M12 9l3 3-3 3-3-3z")),
    BRIDGE(listOf("M3 17h18M4 17v-4c4 0 6-5 8-5s4 5 8 5v4M8 17v-6M16 17v-6M12 17V8")),
    PICTURE(listOf("M4 5h16v14H4zM4 16l5-5 4 4 3-3 4 4M15.5 9h.01")),
    NAME_TAG(listOf("M3 12V4h8l10 10-8 7zM7.5 8h.01")),
    BALLOT(listOf("M4 4h16v16H4zM8 12l3 3 5-6")),
    BUILDINGS(listOf("M4 20V8l7-4v16M11 10h9v10M4 20h16M7 11h1M7 15h1M15 14h1")),
    PHONE(listOf("M9.1 3h5.8a2.6 2.6 0 0 1 2.6 2.6v12.8a2.6 2.6 0 0 1-2.6 2.6H9.1a2.6 2.6 0 0 1-2.6-2.6V5.6A2.6 2.6 0 0 1 9.1 3z", "M10.5 18h3")),
    DOC(listOf("M7 3.5h7l4.5 4.5v12.5H7zM14 3.5V8h4.5M9.5 12.5h6M9.5 16h6")),
    REFRESH(listOf("M19.5 12a7.5 7.5 0 1 1-2.3-5.4M19.5 4.5V9H15")),
    TRASH(listOf("M4.5 7h15M9.5 7V4.8h5V7M6.5 7l1 13h9l1-13M10 11v5.5M14 11v5.5")),
    RECEIVE(listOf("M17 7L7 17M15 17H7V9")),
    SHARE(listOf("M12 3.5v11M7.5 8L12 3.5 16.5 8M5 13v4.6A2.4 2.4 0 0 0 7.4 20h9.2a2.4 2.4 0 0 0 2.4-2.4V13")),
    PASTE(listOf("M7.9 5h8.2a2.4 2.4 0 0 1 2.4 2.4v10.7a2.4 2.4 0 0 1-2.4 2.4H7.9a2.4 2.4 0 0 1-2.4-2.4V7.4A2.4 2.4 0 0 1 7.9 5z", "M9 5V3.8h6V5M9 11h6M9 14.5h4")),
    EYE(listOf("M2.5 12S6 5.5 12 5.5 21.5 12 21.5 12 18 18.5 12 18.5 2.5 12 2.5 12z", circle(12f, 12f, 3f))),
    CAMERA_OFF(
        listOf(
            "M9.2 5h5.6l1.6 2.5h2.1a2 2 0 0 1 2 2v7.3M17.6 19.5H5.5a2 2 0 0 1-2-2v-8a2 2 0 0 1 2-2h1.3M10 10.3a3.4 3.4 0 0 0 4.7 4.7M4 4l16 16",
        ),
    ),
    EYE_OFF(
        listOf(
            "M4.5 9.6a11 11 0 0 1 4.2-2.5M14 6.6a11 11 0 0 1 5.5 3M7.6 12.9a6.5 6.5 0 0 1 2.7-1.7M16.4 12.9a6.5 6.5 0 0 0-1.4-1M10.4 16.2a2.4 2.4 0 0 1 3.2 0M4 4l16 16",
        ),
    ),
    ;

    /** The glyph's paths on the 24 unit grid, parsed once. */
    internal val paths: List<Path> by lazy { data.map { PathParser.createPathFromPathData(it).asComposePath() } }
}

/** A circle of [radius] at ([cx], [cy]), as two half arcs of path data. */
private fun circle(cx: Float, cy: Float, radius: Float): String =
    "M${cx - radius} ${cy}a$radius $radius 0 1 0 ${2 * radius} 0a$radius $radius 0 1 0 ${-2 * radius} 0"

/** A rounded square of side 6.5 with its top left corner at ([x], [y]), as path data. */
private fun tile(x: Float, y: Float): String =
    "M${x + 1.5f} ${y}h3.5a1.5 1.5 0 0 1 1.5 1.5v3.5a1.5 1.5 0 0 1-1.5 1.5h-3.5a1.5 1.5 0 0 1-1.5-1.5v-3.5a1.5 1.5 0 0 1 1.5-1.5z"

/** The stroke width of a glyph, in its 24 unit grid. The proposal draws every icon at 1.6. */
private const val GLYPH_STROKE = 1.6f

/** The side of a glyph's grid, in units. */
private const val GLYPH_GRID = 24f

/**
 * A glyph in [color], drawn to fill [size], which is 24 dp unless a mock draws it smaller. A [filled] glyph is solid, as the watched star is, and with [roundedFill] it also keeps the round stroke, as the Asset frame's star does; the others
 * are strokes of [stroke] grid units, which a mock sets heavier for a small mark.
 */
@Composable
fun ClearAirIcon(
    glyph: ClearAirGlyph,
    color: Color,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
    size: Dp = 24.dp,
    stroke: Float = GLYPH_STROKE,
    roundedFill: Boolean = false,
) {
    Canvas(modifier.size(size)) { drawGlyph(glyph, color, filled, stroke, roundedFill) }
}

private fun DrawScope.drawGlyph(glyph: ClearAirGlyph, color: Color, filled: Boolean, stroke: Float, roundedFill: Boolean) {
    val unit = size.width / GLYPH_GRID
    val line = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
    withTransform({ scale(unit, unit, pivot = Offset.Zero) }) {
        glyph.paths.forEach { path ->
            if (filled) drawPath(path = path, color = color, style = Fill)
            if (!filled || roundedFill) drawPath(path = path, color = color, style = line)
        }
    }
}
