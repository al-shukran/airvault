package app.lumio.ui.kit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette

/**
 * One choice of a [ClearAirChoiceSheet]: its [title], the line under it, the value at its end, whether it is the current choice, whether it can be
 * picked, and an optional [leading] disc, such as a chain's logo. [onPick] applies it, and the caller closes the sheet.
 */
class ChoiceRow(
    val title: String,
    val onPick: () -> Unit,
    val detail: String? = null,
    val address: String? = null,
    val trailing: String? = null,
    val selected: Boolean = false,
    val enabled: Boolean = true,
    val leading: (@Composable () -> Unit)? = null,
    /** With [ClearAirChoiceSheet.textDividers], the divider under this row runs the full width, as the approved frame's first row does. */
    val fullDividerBelow: Boolean = false,
    /** A line under [trailing], such as [INCOMPLETE] under a total that may be less than the coins held. */
    val trailingNote: String? = null,
)

/** The choices under one [label], or with no label. */
class ChoiceGroup(val label: String?, val rows: List<ChoiceRow>)

/**
 * The content of a short radio sheet: a [title], then its groups of radio rows. A disabled row keeps its reason as it is, and only its title turns
 * secondary and its radio dashed. It is the content of a [ClearAirSheet], which the caller opens and closes. A sheet that its frame sets tighter around its
 * title or roomier under its rows gives [titleTop], [titleBottom] and [bottom]. [textDividers] draws each divider as the approved J2 sheet does: one 1 dp rule
 * drawn down from the row's top edge, from the text column, or from the gutter under a [ChoiceRow.fullDividerBelow] row.
 */
@Composable
fun ClearAirChoiceSheet(
    title: String,
    groups: List<ChoiceGroup>,
    titleTop: Dp = ClearAirSpacing.sm,
    titleBottom: Dp = ClearAirSpacing.sm,
    bottom: Dp = ClearAirSpacing.lg,
    textDividers: Boolean = false,
) {
    val palette = LocalClearAirPalette.current
    // Stacked by designed heights, so the rows' half pixels do not add up and lift a sheet that is anchored at the bottom at a fractional density.
    RowStack(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 560.dp)
            .verticalScroll(rememberScrollState())
            .padding(bottom = bottom),
    ) {
        Gap(titleTop)
        Text(
            text = title,
            modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter),
            style = ClearAirType.titleL,
            color = palette.ink,
        )
        Gap(titleBottom)
        for (group in groups) {
            group.label?.let { ClearAirEyebrow(text = it, modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter, vertical = ClearAirSpacing.xs)) }
            group.rows.forEachIndexed { index, row ->
                ChoiceRowItem(row, divider = index > 0, textDividers = textDividers, fullDivider = group.rows.getOrNull(index - 1)?.fullDividerBelow == true)
            }
        }
    }
}

@Composable
private fun ChoiceRowItem(row: ChoiceRow, divider: Boolean, textDividers: Boolean, fullDivider: Boolean) {
    val palette = LocalClearAirPalette.current
    val titleColor = if (row.enabled) palette.ink else palette.ink2
    AddressRow(
        minHeight = ROW_HEIGHT,
        addressInset = 0.dp,
        footerAddress = row.address.takeIf { row.detail != null },
        modifier = Modifier.designedHeight(ROW_HEIGHT).drawBehind {
            if (divider) {
                val inset = ClearAirSpacing.gutter.toPx()
                if (textDividers) {
                    val start = if (fullDivider) inset else TEXT_DIVIDER_START.toPx()
                    drawRect(palette.hairline, topLeft = Offset(start, 0f), size = Size(size.width - start - inset, 1.dp.toPx()))
                } else {
                    drawLine(palette.hairline, Offset(inset, 0f), Offset(size.width - inset, 0f), strokeWidth = 1.dp.toPx())
                }
            }
        },
        press = Modifier.selectable(selected = row.selected, enabled = row.enabled, role = Role.RadioButton, onClick = row.onPick),
    ) {
        row.leading?.let { leading ->
            leading()
            Spacer(Modifier.width(ClearAirSpacing.sm))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(text = row.title, style = ClearAirType.rowTitle.inLineBox(), color = titleColor)
            if (row.detail != null) {
                Text(text = row.detail, style = ROW_DESCRIPTION.inLineBox(), color = palette.ink2)
            } else if (row.address != null) {
                AddressLine(address = row.address, modifier = Modifier.padding(top = ADDRESS_GAP))
            }
        }
        row.trailing?.let {
            Spacer(Modifier.width(ClearAirSpacing.sm))
            Column(horizontalAlignment = Alignment.End) {
                Text(text = it, style = ClearAirType.rowValue.inLineBox(), color = palette.ink, textAlign = TextAlign.End)
                row.trailingNote?.let { note -> Text(text = note, style = IncompleteStyle, color = palette.ink2, textAlign = TextAlign.End) }
            }
        }
        Spacer(Modifier.width(ClearAirSpacing.sm))
        ClearAirRadio(selected = row.selected, enabled = row.enabled)
    }
}

/**
 * A radio control: a ring with a filled dot when [selected]. A disabled radio is dashed, so the control reads as unavailable without a second colour.
 */
@Composable
fun ClearAirRadio(selected: Boolean, enabled: Boolean = true, modifier: Modifier = Modifier) {
    val palette = LocalClearAirPalette.current
    Canvas(modifier.size(RADIO_SIZE)) {
        val stroke = RING_WIDTH.toPx()
        val radius = size.minDimension / 2 - stroke / 2
        val dash = if (enabled) null else PathEffect.dashPathEffect(floatArrayOf(DASH_ON, DASH_OFF))
        drawCircle(color = if (selected) palette.ink else palette.ink3, radius = radius, style = Stroke(width = stroke, pathEffect = dash))
        if (selected) drawCircle(color = palette.ink, radius = DOT_RADIUS.toPx())
    }
}

/** A choice row is 62 dp at least, as the mock's rows. */
private val ROW_HEIGHT = 62.dp

/** Where the approved J2 sheet starts a divider: the text column, 68 dp in (its `.row::before` left edge). */
private val TEXT_DIVIDER_START = 68.dp

/** The radio as the mock draws it: 22 dp with a 2 dp ring, and a dot of radius 5 dp. */
private val RADIO_SIZE = 22.dp
private val RING_WIDTH = 2.dp
private val DOT_RADIUS = 5.dp
private const val DASH_ON = 4f
private const val DASH_OFF = 3f
