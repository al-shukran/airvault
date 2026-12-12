package app.lensly.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lensly.ui.components.AddressText
import app.lensly.ui.components.ClearAirGlyphs
import app.lensly.ui.components.KitIcons
import app.lensly.ui.components.LenslySheet
import app.lensly.ui.components.lumioPress
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.theme.fullLine
import app.lensly.ui.theme.lenslyClearPalette

// The parts the Wallets, wallet, Apps and account list screens share in the Lensly look approved on 2026-12-11
// (design/approved/2026-12-11-lensly/home/spec.md): hairline rows on the page, the eyebrow heading, the tag, the text action and the sheet
// rows. Each is drawn under LenslyClearTheme, which the screens of this area put themselves in.

/** The Clear Air text roles with the whole line box of the approved frames. */
internal object ClearText {
    val titleXL = ClearAirType.titleXL.fullLine()
    val titleL = ClearAirType.titleL.fullLine()
    val rowTitle = ClearAirType.rowTitle.fullLine()
    val small = ClearAirType.small.fullLine()
    val caption = ClearAirType.caption.fullLine()
    val label = ClearAirType.label.fullLine()
    val eyebrow = ClearAirType.eyebrow.fullLine()
    val address = ClearAirType.address.fullLine()
}

/** The font scale from which the area's rows put their actions and addresses under their names (the large text threshold of the approved design). */
private const val LARGE_TEXT_SCALE = 1.5f

/** True at large text, where these screens switch to their stacked layouts. */
@Composable
internal fun isLargeText(): Boolean = LocalDensity.current.fontScale >= LARGE_TEXT_SCALE

/** How far a pressed row shrinks. */
private const val ROW_PRESS_SCALE = 0.98f

/** How far a pressed text action shrinks. */
private const val ACTION_PRESS_SCALE = 0.97f

/** The inset of the hairline above a row that has a 36 dp lead: the gutter, the lead and the gap. */
internal val LEAD_ROW_HAIRLINE_INSET = 68.dp

/** The height of a row with a lead, and of a menu row of a sheet. */
private val LEAD_ROW_HEIGHT = 62.dp
private val MENU_ROW_HEIGHT = 56.dp

/**
 * A screen of this area: the page colour, the safe insets, [topBar], the [content] in the space left and [footer] pinned under it. The content
 * does not scroll by itself and has no gutter: each part sets its own.
 */
@Composable
internal fun ClearScreen(
    modifier: Modifier = Modifier,
    topBar: @Composable () -> Unit,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        topBar()
        Column(modifier = Modifier.weight(1f).fillMaxWidth(), content = content)
        if (footer != null) Column(modifier = Modifier.fillMaxWidth(), content = footer)
    }
}

/**
 * One row: no card, on the page, [minHeight] high with the 20 dp gutter and 8 dp above and below, its parts 12 dp apart. A hairline runs along its
 * top edge from [hairlineInset] to the gutter, unless it is the [first] row. With [onClick] the whole row is a button that presses to 0.98, and
 * [onLongClick] adds a long press.
 */
@Composable
internal fun ClearRow(
    modifier: Modifier = Modifier,
    first: Boolean = false,
    hairlineInset: Dp = ClearAirSpacing.gutter,
    minHeight: Dp = LEAD_ROW_HEIGHT,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val hairline = lenslyClearPalette().hairline
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.lumioPress(scale = ROW_PRESS_SCALE, onClick = onClick, onLongClick = onLongClick) else Modifier)
            .hairlineAbove(hairline, !first, hairlineInset)
            .heightIn(min = minHeight)
            .padding(horizontal = ClearAirSpacing.gutter, vertical = ClearAirSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(ClearAirSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** A 1 dp hairline along the top edge, [inset] in from the left and from the right, when [show] is true. */
internal fun Modifier.hairlineAbove(colour: Color, show: Boolean, inset: Dp = ClearAirSpacing.gutter, rightInset: Dp = ClearAirSpacing.gutter): Modifier =
    if (!show) this else drawBehind {
        val start = inset.toPx()
        drawRect(colour, topLeft = Offset(start, 0f), size = Size(size.width - start - rightInset.toPx(), 1.dp.toPx()))
    }

/** The arrow that ends a row that opens something. */
@Composable
internal fun ClearChevron() {
    Icon(imageVector = ClearAirGlyphs.Arrow, contentDescription = null, tint = lenslyClearPalette().ink3, modifier = Modifier.size(18.dp))
}

/**
 * A section's heading: its title in the eyebrow style, with an optional [action] at the end of the same row. The row is at least 48 dp high with
 * 20 dp above the title and 4 dp below it, and the action wraps under the title at large text.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ClearSection(title: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    FlowRow(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = ClearAirSpacing.gutter, bottom = ClearAirSpacing.xxs),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(ClearAirSpacing.xs),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title.uppercase(),
            modifier = Modifier.semantics { heading() },
            style = ClearText.eyebrow,
            color = lenslyClearPalette().ink2,
        )
        action?.invoke()
    }
}

/** A tag: its text in the caption role with a 1 dp hairline edge and 6 dp corners. */
@Composable
internal fun ClearTag(text: String, modifier: Modifier = Modifier) {
    val palette = lenslyClearPalette()
    Text(
        text = text,
        style = ClearText.caption,
        color = palette.ink2,
        modifier = modifier
            .border(1.dp, palette.hairline, RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp),
    )
}

/**
 * A text action: [text] in the row title role and the ink colour, in a box at least 48 dp high that presses to 0.97. [inset] is the room left of
 * the text inside the touch target, and a disabled action is drawn at 40%.
 */
@Composable
internal fun ClearTextAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    inset: Dp = 0.dp,
    color: Color = lenslyClearPalette().ink,
) {
    Box(
        modifier = modifier
            .heightIn(min = ClearAirSpacing.touchTarget)
            .lumioPress(scale = ACTION_PRESS_SCALE, enabled = enabled, onClick = onClick)
            .padding(horizontal = inset),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(text = text, style = ClearText.rowTitle, color = if (enabled) color else color.copy(alpha = DISABLED_ALPHA), maxLines = 1)
    }
}

private const val DISABLED_ALPHA = 0.4f

/** A checkbox of an account row: 20 dp, 6 dp corners, the primary colour with a tick when [checked], and a 2 dp edge when not. */
@Composable
internal fun RowCheckbox(checked: Boolean) {
    val palette = lenslyClearPalette()
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier = Modifier
            .size(20.dp)
            .clip(shape)
            .then(if (checked) Modifier.background(palette.primary) else Modifier.border(2.dp, palette.ink2, shape)),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) Icon(imageVector = KitIcons.Check, contentDescription = null, tint = palette.onPrimary, modifier = Modifier.size(16.dp))
    }
}

/** A row of a sheet: [icon] 22 dp and [label] 14 dp apart in a row at least 56 dp high. [destructive] draws both in the refusal colour. */
@Composable
internal fun SheetOption(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    destructive: Boolean = false,
    divider: Boolean = true,
) {
    val palette = lenslyClearPalette()
    val tint = if (destructive) palette.rose else palette.ink
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .lumioPress(scale = ROW_PRESS_SCALE, onClick = onClick)
            .hairlineAbove(palette.hairline, divider, inset = 56.dp)
            .heightIn(min = MENU_ROW_HEIGHT)
            .padding(horizontal = ClearAirSpacing.gutter, vertical = ClearAirSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        Text(text = label, style = ClearText.rowTitle, color = tint, modifier = Modifier.weight(1f, fill = false))
    }
}

/** A bottom sheet of the kit, drawn in [LenslyClearTheme] whatever theme surrounds it. Its [content] ends with the 12 dp the approved sheets keep under their last row. */
@Composable
internal fun ClearSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) = LenslyClearTheme {
    LenslySheet(onDismiss = onDismiss, content = content)
}

/**
 * The head of a sheet: [lead] and the [name] 12 dp apart, with a hairline under them. An account also shows its full [address] in groups of
 * four, with its copy button, under the name.
 */
@Composable
internal fun SheetHeader(name: String, address: String? = null, lead: @Composable () -> Unit) {
    val palette = lenslyClearPalette()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .drawBehind { drawRect(palette.hairline, topLeft = Offset(0f, size.height - 1.dp.toPx()), size = Size(size.width, 1.dp.toPx())) }
            .padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = ClearAirSpacing.xxs, bottom = if (address == null) 12.dp else 8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(ClearAirSpacing.sm), verticalAlignment = Alignment.CenterVertically) {
            lead()
            Text(text = name, style = ClearText.rowTitle, color = palette.ink, modifier = Modifier.weight(1f))
        }
        if (address != null) {
            AddressText(
                address = address,
                modifier = Modifier.padding(start = if (isLargeText()) 0.dp else 48.dp),
                style = ClearText.address,
                color = palette.ink,
                icon = false,
                stacked = isLargeText(),
            )
        }
    }
}

/** The outline icons of this area's sheets and top bars, drawn at the approved 1.6 stroke from the design frames. */
internal object HomeIcons {
    private fun outline(name: String, path: String, stroke: Float = 1.6f): ImageVector =
        ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(
                pathData = addPathNodes(path),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = stroke,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
            .build()

    /** The options button of a top bar: three dots. */
    val More: ImageVector by lazy { outline("HomeMore", "M12 5.5v.01M12 12v.01M12 18.5v.01", stroke = 2.6f) }
    val Pencil: ImageVector by lazy { outline("HomePencil", "M4 20h4l10.5-10.5a2.8 2.8 0 0 0-4-4L4 16zM13.5 6.5l4 4") }
    val History: ImageVector by lazy { outline("HomeHistory", "M4 12a8 8 0 1 0 2.5-5.8M6 3v4h4M12 8v4.5l3 2") }
    val Trash: ImageVector by lazy { outline("HomeTrash", "M5 7h14M10 4h4M7 7l1 13h8l1-13M10 11v5M14 11v5") }
    val Plus: ImageVector by lazy { outline("HomePlus", "M12 5v14M5 12h14") }
    val Tick: ImageVector by lazy { outline("HomeTick", "M5 12.5l4.5 4.5L19 7.5") }
    val Qr: ImageVector by lazy { outline("HomeQr", "M5 4h5v5H5zM14 4h5v5h-5zM5 15h5v5H5zM14 15h2v2h-2zM18 19h1v1h-1zM18 14h1v1") }
    val Scan: ImageVector by lazy {
        outline("HomeScan", "M4 8V6a2 2 0 0 1 2-2h2M16 4h2a2 2 0 0 1 2 2v2M20 16v2a2 2 0 0 1-2 2h-2M8 20H6a2 2 0 0 1-2-2v-2M8 12h8")
    }
    val Export: ImageVector by lazy { outline("HomeExport", "M12 15V4M8 8l4-4 4 4M5 13v6h14v-6") }
}
