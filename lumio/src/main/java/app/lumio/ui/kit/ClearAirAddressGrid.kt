package app.lumio.ui.kit

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import app.lensly.ui.components.groupAddress
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette

/**
 * The cell look of an address grid, as the address sheet and the handoff frames set it: the `0x` dimmed in a cell of its own, the first and last groups
 * in ink and bold, and the groups between them in ink2 and medium. Each group is a cell [gap] after the one before it, and the lines are [pitch] apart,
 * top to top; a second line starts under the first group. [centred] centres the block in its width.
 */
class AddressCells(val gap: Dp, val pitch: Dp, val centred: Boolean = false)

/**
 * An address in groups of four, as [groupAddress] writes it: the `0x` stays with the first group, and every second group is dimmed, so the address
 * reads aloud in pairs. Text wraps only at the spaces, so a group is never split. [groupsPerLine] breaks the address after that many groups, for a frame
 * that sets a line of groups, such as the Receive code's five. [style] sets the size and line height. [cells] sets each group in a cell of its own, in
 * place of the pairs, [groupsPerLine] to a line (five when not given). [lastGroupInk] draws the last group in ink, as the Receive frame sets it, where the
 * pairs would dim it. An EVM address is shown in its EIP-55 case, as [canonicalAddress] gives it. A screen reader reads the whole address as one text, in
 * its groups, either way. A [dimmed] address without [cells] has every group in ink2, as an entry that leaves a list is drawn.
 */
@Composable
fun ClearAirAddressGrid(
    address: String,
    modifier: Modifier = Modifier,
    groupsPerLine: Int? = null,
    style: TextStyle = ClearAirType.address.copy(fontSize = 14.5.sp, lineHeight = 22.sp),
    cells: AddressCells? = null,
    lastGroupInk: Boolean = false,
    dimmed: Boolean = false,
) {
    val palette = LocalClearAirPalette.current
    val groups = groupAddress(canonicalAddress(address)).split(' ')
    val grouped = buildAnnotatedString {
        groups.forEachIndexed { index, group ->
            if (index > 0) append(if (groupsPerLine != null && index % groupsPerLine == 0) '\n' else ' ')
            val ink2 = dimmed || (index % 2 == 1 && !(lastGroupInk && index == groups.lastIndex))
            withStyle(SpanStyle(color = if (ink2) palette.ink2 else palette.ink)) { append(group) }
        }
    }
    if (cells == null) {
        Text(text = grouped, modifier = modifier, style = style, color = palette.ink)
        return
    }
    val perLine = groupsPerLine ?: CELLS_PER_LINE
    val edge = SpanStyle(color = palette.ink, fontFamily = ClearAirType.addressBold.fontFamily, fontWeight = FontWeight.Bold)
    val middle = SpanStyle(color = palette.ink2, fontWeight = FontWeight.Medium)
    val prefix = groups.first().takeIf { it.startsWith("0x") }?.let { "0x" }
    val bare = listOf(groups.first().removePrefix(prefix.orEmpty())) + groups.drop(1)
    val spoken = groups.chunked(perLine).joinToString("\n") { it.joinToString(" ") }
    Layout(
        modifier = modifier.semantics { text = AnnotatedString(spoken) },
        content = {
            val silent = Modifier.semantics { hideFromAccessibility() }
            prefix?.let { Text(text = it, style = style.merge(SpanStyle(color = palette.ink3, fontWeight = FontWeight.Medium)), maxLines = 1, softWrap = false, modifier = silent) }
            bare.forEachIndexed { index, group ->
                Text(text = group, style = style.merge(if (index == 0 || index == bare.lastIndex) edge else middle), maxLines = 1, softWrap = false, modifier = silent)
            }
        },
    ) { measurables, constraints ->
        val placeables = measurables.map { it.measure(Constraints()) }
        val lead = if (prefix != null) placeables.first() else null
        val cellsOnly = if (lead != null) placeables.drop(1) else placeables
        val gap = cells.gap.toPx()
        // Cells are placed by the mono face's own advance, as the frame sets them: a measured width is rounded to whole pixels per letter.
        val advance = style.fontSize.toPx() * MONO_ADVANCE
        val pitch = cells.pitch.roundToPx()
        val start = prefix?.let { advance * it.length + gap } ?: 0f
        val step = advance * (bare.maxOfOrNull { it.length } ?: 0) + gap
        val lines = (cellsOnly.size + perLine - 1) / perLine
        val blockWidth = (start + step * minOf(perLine, cellsOnly.size) - gap).toInt()
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else blockWidth
        val left = if (cells.centred) (width - blockWidth) / 2f else 0f
        val lineHeight = cellsOnly.maxOfOrNull { it.height } ?: 0
        layout(width, (lines - 1).coerceAtLeast(0) * pitch + lineHeight) {
            lead?.place(left.toInt(), 0)
            cellsOnly.forEachIndexed { index, cell ->
                cell.place((left + start + step * (index % perLine)).toInt(), pitch * (index / perLine))
            }
        }
    }
}

/** The advance of a letter of JetBrains Mono, the address face: 600 of its 1000 units to the em. */
private const val MONO_ADVANCE = 0.6f

/** The groups a line of [AddressCells] holds when the caller does not say. */
private const val CELLS_PER_LINE = 5
