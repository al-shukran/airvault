package app.lensly.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * The outline glyphs of the Lensly look approved on 2026-12-11 (design/approved/2026-12-11-lensly/home): a 24 dp view box, a 1.6 stroke and round
 * caps and joins, so they tint like any icon. The top bar, the row arrow, the address copy button and the empty Address Book draw them under
 * LenslyClearTheme only.
 */
object ClearAirGlyphs {
    private fun outline(name: String, path: String, mirror: Boolean = false): ImageVector =
        ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f, autoMirror = mirror)
            .addPath(
                pathData = addPathNodes(path),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.6f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
            .build()

    /** The arrow of the top bar's Back button. */
    val Back: ImageVector by lazy { outline("ClearBack", "M19.5 12H5M11 6l-6 6 6 6", mirror = true) }

    /** The padlock of the top bar's lock action. */
    val Lock: ImageVector by lazy {
        outline("ClearLock", "M7.6 10.5h8.8a2.6 2.6 0 0 1 2.6 2.6v4.8a2.6 2.6 0 0 1-2.6 2.6H7.6a2.6 2.6 0 0 1-2.6-2.6v-4.8a2.6 2.6 0 0 1 2.6-2.6zM8.2 10.5V8a3.8 3.8 0 0 1 7.6 0v2.5")
    }

    /** The arrow that marks a row that opens another screen. */
    val Arrow: ImageVector by lazy { outline("ClearArrow", "M5 12h14M13 6l6 6-6 6", mirror = true) }

    /** Two overlapping sheets, for the copy action of an address. */
    val Copy: ImageVector by lazy {
        outline("ClearCopy", "M10 8h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2h-8a2 2 0 0 1-2-2v-8a2 2 0 0 1 2-2zM16 8V6a2 2 0 0 0-2-2H6a2 2 0 0 0-2 2v8a2 2 0 0 0 2 2h2")
    }

    /** A tick, for the "No warnings" line of a review. */
    val Tick: ImageVector by lazy { outline("ClearTick", "M5 12.5l4.5 4.5L19 7.5") }

    /** A person, for an empty list of saved addresses. */
    val Person: ImageVector by lazy { outline("ClearPerson", "M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM4.5 20c.8-3.8 3.8-5.5 7.5-5.5s6.7 1.7 7.5 5.5") }
}
