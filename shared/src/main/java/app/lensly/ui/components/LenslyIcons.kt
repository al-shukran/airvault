package app.lensly.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * Glyphs the core icon set lacks: the QR marks for pairing and scanning, and a wallet. The project ships no extended icon set,
 * so these are outlines at 24 dp, drawn the way the camera glyphs are. They are white, and the call site tints them.
 */
object LenslyIcons {
    /** Four QR squares, for pairing. */
    val QrCode: ImageVector by lazy {
        outline(
            "QrCode",
            "M4 4h6v6H4z",
            "M14 4h6v6h-6z",
            "M4 14h6v6H4z",
            "M14 14h2v2h-2z",
            "M18 14h2v2h-2z",
            "M14 18h2v2h-2z",
            "M18 18h2v2h-2z",
        )
    }

    /** A viewfinder with a scan line, for the scan button. */
    val QrScan: ImageVector by lazy {
        outline(
            "QrScan",
            "M4 8V6a2 2 0 0 1 2-2h2",
            "M16 4h2a2 2 0 0 1 2 2v2",
            "M20 16v2a2 2 0 0 1-2 2h-2",
            "M8 20H6a2 2 0 0 1-2-2v-2",
            "M7 12h10",
            strokeWidth = 2f,
        )
    }

    /** A wallet with its clasp, for the list of wallets. */
    val Wallets: ImageVector by lazy {
        outline(
            "Wallets",
            "M4 8a2 2 0 0 1 2-2h12a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2z",
            "M16 12.5h2",
        )
    }

    /** A shield, for the backup of a wallet's seed phrase. */
    val Shield: ImageVector by lazy {
        outline("Shield", "M12 3l7 3v5c0 4.5-3 8-7 10-4-2-7-5.5-7-10V6z")
    }

    /** A clock turned back by an arrow, for the history of a wallet's reviews. */
    val History: ImageVector by lazy {
        outline(
            "History",
            "M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8",
            "M3 3v5h5",
            "M12 7v5l4 2",
        )
    }

    /** Two overlapping sheets, for the copy action of an address. */
    val Copy: ImageVector by lazy {
        outline(
            "Copy",
            "M9 9h9a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2h-9a2 2 0 0 1-2-2v-9a2 2 0 0 1 2-2z",
            "M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1",
        )
    }

    // The outline glyphs of the Lensly look approved on 2026-12-11, drawn at the approved 1.6 stroke from the design frames (design/approved/2026-12-11-lensly).

    /** The lock of the Home top bar. */
    val ClearLock: ImageVector by lazy {
        outline(
            "ClearLock",
            "M7.6 10.5h8.8a2.6 2.6 0 0 1 2.6 2.6v4.8a2.6 2.6 0 0 1-2.6 2.6H7.6a2.6 2.6 0 0 1-2.6-2.6v-4.8a2.6 2.6 0 0 1 2.6-2.6z",
            "M8.2 10.5V8a3.8 3.8 0 0 1 7.6 0v2.5",
            strokeWidth = CLEAR_STROKE,
        )
    }

    /** The arrow that ends a link or a row that opens something. */
    val ClearArrow: ImageVector by lazy { outline("ClearArrow", "M5 12h14", "M13 6l6 6-6 6", strokeWidth = CLEAR_STROKE, mirror = true) }

    /** The viewfinder of Scan to Sign. */
    val ClearScan: ImageVector by lazy {
        outline(
            "ClearScan",
            "M4 8V6a2 2 0 0 1 2-2h2",
            "M16 4h2a2 2 0 0 1 2 2v2",
            "M20 16v2a2 2 0 0 1-2 2h-2",
            "M8 20H6a2 2 0 0 1-2-2v-2",
            "M8 12h8",
            strokeWidth = CLEAR_STROKE,
        )
    }

    /** The shield of the backup note. */
    val ClearShield: ImageVector by lazy { outline("ClearShield", "M12 3l7 3v5c0 4.5-3 8.5-7 10-4-1.5-7-5.5-7-10V6z", strokeWidth = CLEAR_STROKE) }

    /** A signed outcome. */
    val ClearCheck: ImageVector by lazy { outline("ClearCheck", "M5 12.5l4.5 4.5L19 7.5", strokeWidth = CLEAR_STROKE) }

    /** A refused outcome. */
    val ClearWarning: ImageVector by lazy { outline("ClearWarning", "M12 4l9 16H3z", "M12 10v4", "M12 17.2v.1", strokeWidth = CLEAR_STROKE) }

    /** A cancelled outcome. */
    val ClearCross: ImageVector by lazy { outline("ClearCross", "M7 7l10 10", "M17 7L7 17", strokeWidth = CLEAR_STROKE) }

    /** The dock's Pair mark. */
    val ClearPair: ImageVector by lazy {
        outline(
            "ClearPair",
            "M5 4h5v5H5z",
            "M14 4h5v5h-5z",
            "M5 15h5v5H5z",
            "M14 15h2v2h-2z",
            "M18 19h1v1h-1z",
            "M18 14h1v1",
            strokeWidth = CLEAR_STROKE,
        )
    }

    /** The dock's Activity mark. */
    val ClearActivity: ImageVector by lazy {
        outline("ClearActivity", "M4 12a8 8 0 1 0 2.5-5.8", "M6 3v4h4", "M12 8v4.5l3 2", strokeWidth = CLEAR_STROKE)
    }

    /** The dock's Wallets mark. */
    val ClearWallets: ImageVector by lazy {
        outline("ClearWallets", "M5 6h13a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V7a1 1 0 0 1 1-1z", "M15 13h2", strokeWidth = CLEAR_STROKE)
    }

    /** The dock's Settings mark. */
    val ClearSettings: ImageVector by lazy {
        outline(
            "ClearSettings",
            "M12 9a3 3 0 1 0 0 6 3 3 0 0 0 0-6z",
            "M12 3l1 2.5 2.6-.8 1 2.7 2.7 1-.8 2.6 2.5 1-2.5 1 .8 2.6-2.7 1-1 2.7-2.6-.8-1 2.5-1-2.5-2.6.8-1-2.7-2.7-1 .8-2.6L3 12l2.5-1-.8-2.6 2.7-1 1-2.7 2.6.8z",
            strokeWidth = CLEAR_STROKE,
        )
    }

    private const val CLEAR_STROKE = 1.6f

    /** An outline glyph: each path is stroked with rounded ends and joins at a 24 dp viewport. */
    private fun outline(name: String, vararg paths: String, strokeWidth: Float = 1.5f, mirror: Boolean = false): ImageVector {
        val builder = ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
            autoMirror = mirror,
        )
        paths.forEach { data ->
            builder.addPath(
                pathData = addPathNodes(data),
                stroke = SolidColor(Color.White),
                strokeLineWidth = strokeWidth,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
        return builder.build()
    }
}
