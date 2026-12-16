package app.lumio.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lensly.ui.components.lumioPress
import app.lensly.ui.theme.ClearAirMotion
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette

/** The height of a row, from the proposal. A row whose text wraps grows with it. */
private val ROW_HEIGHT = 62.dp

/** The height of a [compact] row, which the settings pages use. */
private val COMPACT_HEIGHT = 56.dp

/** The side of a leading disc: a logo, a monogram or a glyph. A divider starts after it, where the row's text does. */
private val DISC = 36.dp

/** The description's size: one step under [ClearAirType.body], as a row's second line is drawn. */
internal val ROW_DESCRIPTION = ClearAirType.body.copy(fontSize = 12.5.sp, lineHeight = 17.sp)

/** A [lineBox] row's description sits 1 dp lower than its line box puts it, as the approved Explore frame has it, in whole pixels rounded down so a fractional density does not add its rounding to the row's. */
private val LINE_BOX_DESCRIPTION_NUDGE = 1.dp

/** The [ClearAirRow] description's suffix, after a word joiner that keeps it on its last word's line. */
private const val SUFFIX = "suffix"
private const val WORD_JOINER = '\u2060'

/** The tag of a row's chevron, for the layout tests. */
internal const val ROW_CHEVRON_TAG = "clearair-row-chevron"

/** The index after a title, such as the "#5" of an account, in the mono face. */
private val INDEX = ClearAirType.address.copy(fontSize = 11.5.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium)

/**
 * A row of a list: an optional [leading] logo, monogram or glyph disc, a [title], a [description] under it when given, an optional [trailing] value, and a
 * chevron when the row opens something ([onClick]). The row is 62 dp at least and grows with its text, which wraps and is never cut. A [titleSpoken] is what a screen reader says for the [title] in its place. A [titleShown] is what is drawn for the [title], with break opportunities of its own, while the [title] is what is read and found. A [descriptionSuffix]
 * is drawn in the description's text right after its last word, such as a row of chain logos, so it follows that word when the description wraps. A [descriptionSpoken] is what a screen reader says for the [description] in its place, such as an address said in full. A [descriptionAddress] is an address drawn after the [description] and a " · ", in the mono face, as the send frames have "Air 1 · 0x1020…122D"; the description keeps its own face. An [onLongClick] is what a held press does on a row that opens something. An [alignTop] row keeps its leading mark and its chevron on the first line, for a row of many lines. A [descriptionLine] takes the place of the [description] when its parts are
 * separate elements, such as a status glyph, its word and a note. A [tag] and an [index] follow the title. A [divider] is a hairline on the
 * row's top edge, which starts at the text when the row has a [leading] mark and at the gutter when it has none, so a list sets it on every row but the
 * first. A [lineBox] row sets its title and description in the line box of the mock's browser, centred as its flex row centres them, as the approved
 * Explore frame has them. An [address] is the row's last line, in the address style: under the header band, from the text's left edge to the gutter, when the
 * row has a description, and in the description's place when it has none. The row is full-bleed with the page gutter on each side, and it scales to 0.98 while pressed. A [destructive] row has its title in rose. A [titleLift] or [descriptionLift] moves that line up by that distance, for a mock that sets its ink higher in its line
 * than Compose does. A [chevronDrop] moves the chevron down by its distance. A [dividerDrop] moves the divider down, and a [dividerFromEdge] divider is one 1 dp rule drawn down from the row's edge, not a stroke centred on it, so it fills one pixel row at a whole-pixel edge. A [valueLayout] row keeps its numbers on their words, and draws its [trailing] value under its description when its group stacks. A [descriptionRun] is the widest unbreakable part of a [descriptionLine], for the group to measure.
 */
@Composable
fun ClearAirRow(
    title: String,
    modifier: Modifier = Modifier,
    description: String? = null,
    descriptionSpoken: String? = null,
    descriptionAddress: String? = null,
    descriptionLine: (@Composable RowScope.() -> Unit)? = null,
    descriptionSuffix: InlineTextContent? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    destructive: Boolean = false,
    tag: String? = null,
    index: String? = null,
    divider: Boolean = false,
    compact: Boolean = false,
    chevron: Boolean = onClick != null,
    lineBox: Boolean = false,
    address: String? = null,
    titleLift: Dp = 0.dp,
    descriptionLift: Dp = 0.dp,
    indexLift: Dp = 0.dp,
    chevronDrop: Dp = 0.dp,
    dividerDrop: Dp = 0.dp,
    dividerFromEdge: Boolean = false,
    valueLayout: ValueLayout? = null,
    descriptionRun: AnnotatedString? = null,
    onLongClick: (() -> Unit)? = null,
    alignTop: Boolean = false,
    titleSpoken: String? = null,
    titleShown: String? = null,
    selected: Boolean? = null,
    checked: Boolean? = null,
    expanded: Boolean? = null,
) {
    val palette = LocalClearAirPalette.current
    val titleStyle = if (lineBox) ClearAirType.rowTitle.inLineBox() else ClearAirType.rowTitle
    val descriptionStyle = if (lineBox) ROW_DESCRIPTION.inLineBox() else ROW_DESCRIPTION
    val inset = if (leading != null) ClearAirSpacing.gutter + DISC + ClearAirSpacing.sm else ClearAirSpacing.gutter
    val footer = address != null && (description != null || descriptionLine != null)
    val minHeight = if (compact) COMPACT_HEIGHT else ROW_HEIGHT
    val shownTitle = titleShown ?: if (valueLayout != null) keepNumbersWithWords(title) else title
    val wholeTitle = if (titleShown != null) Modifier.saysWhole(title) else Modifier
    val shownDescription = if (valueLayout != null) description?.let(::keepNumbersWithWords) else description
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val insetPx = with(density) { (inset + ClearAirSpacing.gutter).roundToPx() }
    val chevronPx = if (chevron) with(density) { (ClearAirSpacing.sm + 16.dp).roundToPx() } else 0
    val smPx = with(density) { ClearAirSpacing.sm.roundToPx() }
    val gapPx = with(density) { ClearAirSpacing.xxs.roundToPx() }
    val stacked = valueLayout?.stacked == true && trailing != null
    // The text column: the full row less the inset and the chevron, and beside the value (its spacer and its width) when the values do not stack.
    val fullPx = (valueLayout?.widthPx ?: 0) - insetPx - chevronPx
    val besidePx = fullPx - (if (trailing != null) smPx + (valueLayout?.valuePx ?: 0) else 0)
    // The index follows the title's last word on the same line when the title and its index do not fit on one line.
    val titleWraps = index != null && valueLayout != null && measurer.lineWidth(shownTitle, titleStyle) + gapPx + measurer.lineWidth(index, INDEX) > (if (stacked) fullPx else besidePx)
    val inlineIndex = if (index != null && titleWraps) {
        buildAnnotatedString {
            append(shownTitle)
            append(' ')
            append(WORD_JOINER)
            withStyle(INDEX.toSpanStyle()) { append(index) }
        }
    } else {
        null
    }
    val divided = Modifier.drawBehind {
        if (divider) {
            val y = dividerDrop.toPx()
            if (dividerFromEdge) {
                drawRect(
                    color = palette.hairline,
                    topLeft = Offset(inset.toPx(), y),
                    size = Size(size.width - inset.toPx() - ClearAirSpacing.gutter.toPx(), 1.dp.toPx()),
                )
            } else {
                drawLine(
                    color = palette.hairline,
                    start = Offset(inset.toPx(), y),
                    end = Offset(size.width - ClearAirSpacing.gutter.toPx(), y),
                    strokeWidth = 1.dp.toPx(),
                )
            }
        }
    }
    val pressed = if (onClick != null) {
        // The state comes before the press: Compose keeps the first Role set on a node, so the press Button role would win if it came first.
        rowState(selected = selected, checked = checked, expanded = expanded)
            .then(Modifier.lumioPress(scale = ClearAirMotion.PRESS_SCALE, releaseSpring = ClearAirMotion.press, onClick = onClick, onLongClick = onLongClick))
    } else {
        Modifier
    }
    val content: @Composable RowScope.() -> Unit = {
        if (leading != null) {
            if (alignTop) Box(Modifier.align(Alignment.Top)) { leading() } else leading()
            Spacer(Modifier.width(ClearAirSpacing.sm))
        }
        Column(modifier = Modifier.weight(1f).then(if (lineBox) Modifier.align(CssCentre) else Modifier)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (inlineIndex != null) {
                    Text(
                        text = inlineIndex,
                        style = titleStyle,
                        color = if (destructive) palette.rose else palette.ink,
                        modifier = Modifier.weight(1f, fill = false).spokenMint(title).spokenAs(titleSpoken).offset(y = -titleLift),
                    )
                } else {
                    Text(
                        text = shownTitle,
                        style = titleStyle,
                        color = if (destructive) palette.rose else palette.ink,
                        modifier = Modifier.weight(1f, fill = false).then(wholeTitle).spokenMint(title).spokenAs(titleSpoken).offset(y = -titleLift),
                    )
                    if (index != null) {
                        Text(text = index, style = INDEX, color = palette.ink2, maxLines = 1, modifier = Modifier.padding(start = ClearAirSpacing.xxs).offset(y = -indexLift))
                    }
                }
                if (tag != null) {
                    ClearAirTag(text = tag, modifier = Modifier.padding(start = 6.dp))
                }
            }
            val descriptionModifier = (if (lineBox) Modifier.offset { IntOffset(0, LINE_BOX_DESCRIPTION_NUDGE.toPx().toInt()) } else Modifier).offset(y = -descriptionLift)
            if (descriptionLine != null) {
                Row(modifier = descriptionModifier, verticalAlignment = Alignment.CenterVertically, content = descriptionLine)
            } else if (descriptionAddress != null) {
                Text(text = addressRun(description, descriptionAddress), style = descriptionStyle, color = palette.ink2, modifier = descriptionModifier.spokenAs(descriptionSpoken))
            } else if (description != null) {
                if (descriptionSuffix == null) {
                    Text(text = shownDescription ?: description, style = descriptionStyle, color = palette.ink2, modifier = descriptionModifier.spokenMint(description).spokenAs(descriptionSpoken))
                } else {
                    // The word joiner keeps the suffix on its last word's line; the description is spoken without the suffix's placeholder.
                    Text(
                        text = buildAnnotatedString {
                            append(shownDescription ?: description)
                            append(WORD_JOINER)
                            appendInlineContent(SUFFIX)
                        },
                        inlineContent = mapOf(SUFFIX to descriptionSuffix),
                        style = descriptionStyle,
                        color = palette.ink2,
                        modifier = descriptionModifier.spokenMint(description).semantics { text = AnnotatedString(description) },
                    )
                }
            } else if (address != null) {
                AddressLine(address = address, modifier = Modifier.padding(top = ADDRESS_GAP))
            }
            if (stacked && trailing != null) {
                Box(modifier = Modifier.padding(top = STACKED_VALUE_GAP)) {
                    CompositionLocalProvider(LocalValueStacked provides true) { trailing() }
                }
            }
        }
        if (trailing != null && !stacked) {
            Spacer(Modifier.width(ClearAirSpacing.sm))
            CompositionLocalProvider(LocalValueStacked provides false) { trailing() }
        }
        if (chevron) {
            Spacer(Modifier.width(ClearAirSpacing.sm))
            val mirrored = LocalLayoutDirection.current == LayoutDirection.Rtl
            ClearAirIcon(
                glyph = ClearAirGlyph.CHEVRON,
                color = palette.ink3,
                size = 16.dp,
                modifier = (if (alignTop) Modifier.align(Alignment.Top).padding(top = 2.dp) else Modifier)
                    .offset(y = chevronDrop).testTag(ROW_CHEVRON_TAG).graphicsLayer { scaleX = if (mirrored) -1f else 1f },
            )
        }
    }
    AddressRow(
        minHeight = minHeight,
        addressInset = inset - ClearAirSpacing.gutter,
        footerAddress = address.takeIf { footer },
        modifier = modifier.designedHeight(minHeight).then(divided),
        press = pressed,
        content = content,
    )
}

/** The gap between a stacked value and the description above it. */
private val STACKED_VALUE_GAP = 2.dp

/** Whether the value of the row being drawn sits under its description, so a trailing value aligns to the start. */
internal val LocalValueStacked = compositionLocalOf { false }

/** A space that a line may break at: one that no word joiner follows. */
private val BREAKABLE_SPACE = Regex(" (?!$WORD_JOINER)")

/**
 * One row of a value group, as the group's stacking decision needs it: its [title] and [index], its [description] and the widest unbreakable [descriptionRun] of it,
 * and the width in pixels of its value, or null when it has no trailing value. A [chevron] row leaves room for its chevron.
 */
class ValueRow(
    val title: String,
    val index: String? = null,
    val description: String? = null,
    val descriptionRun: AnnotatedString? = null,
    val valuePx: Int? = null,
    val chevron: Boolean = true,
)

/** Where one row of a value group lays out: the group's [widthPx], the row's [valuePx] and whether the group's values [stacked] under their descriptions. */
class ValueLayout(val widthPx: Int, val valuePx: Int?, val stacked: Boolean)

/**
 * Whether the values of a group of [rows] stack under their descriptions, in a group [widthPx] wide. They do when one row's text column, beside its value, is narrower
 * than the widest unbreakable run of any row's title (its last word with its index included), description or description run. Then every row of the group stacks, so
 * the group moves together (owner ruling 2026-12-06, #1746). The rows of a group have a leading mark and a chevron, which the widths allow for.
 */
@Composable
fun valuesStack(rows: List<ValueRow>, widthPx: Int): Boolean {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val insetPx = with(density) { (ClearAirSpacing.gutter + DISC + ClearAirSpacing.sm + ClearAirSpacing.gutter).roundToPx() }
    val chevronPx = with(density) { (ClearAirSpacing.sm + 16.dp).roundToPx() }
    val smPx = with(density) { ClearAirSpacing.sm.roundToPx() }
    val gapPx = with(density) { ClearAirSpacing.xxs.roundToPx() }
    return rows.any { row ->
        val chevronSpace = if (row.chevron) chevronPx else 0
        val besidePx = widthPx - insetPx - chevronSpace - (row.valuePx?.let { smPx + it } ?: 0)
        besidePx < measurer.widestRun(row, gapPx)
    }
}

/** The widest run in pixels that a row's text cannot break inside: a word of its title, its last word with its index, a word of its description, or its description run. */
private fun TextMeasurer.widestRun(row: ValueRow, gapPx: Int): Int {
    val title = keepNumbersWithWords(row.title)
    val titleRun = title.split(BREAKABLE_SPACE).filter { it.isNotEmpty() }.maxOfOrNull { lineWidth(it, ClearAirType.rowTitle) } ?: 0
    val indexRun = row.index?.let { lineWidth(title.split(BREAKABLE_SPACE).last(), ClearAirType.rowTitle) + gapPx + lineWidth(it, INDEX) } ?: 0
    val descriptionRun = row.description?.let(::keepNumbersWithWords)?.split(BREAKABLE_SPACE)?.filter { it.isNotEmpty() }?.maxOfOrNull { lineWidth(it, ROW_DESCRIPTION) } ?: 0
    val run = row.descriptionRun?.let { lineWidth(it, ROW_DESCRIPTION) } ?: 0
    return maxOf(titleRun, indexRun, descriptionRun, run)
}

/** The width of [text] set on one line, in pixels. */
internal fun TextMeasurer.lineWidth(text: String, style: TextStyle): Int = measure(text, style, softWrap = false).size.width

/** The width of [text] set on one line, in pixels. */
internal fun TextMeasurer.lineWidth(text: AnnotatedString, style: TextStyle): Int = measure(text, style, softWrap = false).size.width

/** The width of a trailing value's [lines], each a text and its style, as the value draws them one under another: the widest. */
internal fun TextMeasurer.valueWidthPx(lines: List<Pair<String, TextStyle>>): Int = lines.maxOfOrNull { (text, style) -> lineWidth(text, style) } ?: 0

/**
 * [text] with its numbers kept on their words, so a line break never leaves a number alone: a count joins the word after it ("4 accounts"), and a number that ends the
 * text joins the word before it ("Account 1", "Algorand 0"). The space stays, with a word joiner after it, since a line may break after a plain space.
 */
internal fun keepNumbersWithWords(text: String): String = text
    .replace(Regex("""(\d+) (?=\S)"""), "$1 $WORD_JOINER")
    .replace(Regex("""(\S) (\d+)$"""), "$1 $WORD_JOINER$2")

/** [description] and then [address] after a " · ": the address in the address face, and the rest in the description's face. */
private fun addressRun(description: String?, address: String): AnnotatedString = buildAnnotatedString {
    if (!description.isNullOrEmpty()) append("$description · ")
    withStyle(SpanStyle(fontFamily = ClearAirType.address.fontFamily)) { append(unbreakable(address)) }
}

/** [address] with no line break inside it: a word joiner on each side of its ellipsis, so the address moves whole to a line of its own. */
private fun unbreakable(address: String): String = address.replace("…", "$WORD_JOINER…$WORD_JOINER")

/** Says [spoken] for this node instead of its text; a null [spoken] leaves the node as it is. */
private fun Modifier.spokenAs(spoken: String?): Modifier =
    if (spoken == null) this else semantics { this[SemanticsProperties.ContentDescription] = listOf(spoken) }

/** A logo, monogram or glyph on the raised disc that leads a row, 36 dp unless a page head sets its own [size]. */
@Composable
fun ClearAirDisc(modifier: Modifier = Modifier, size: Dp = DISC, content: @Composable () -> Unit) {
    Box(
        modifier = modifier.size(size).clip(CircleShape).background(LocalClearAirPalette.current.raised),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** A [glyph] in ink on a leading disc: a settings row's mark, drawn at 19 dp, or a list row's at 21. */
@Composable
fun ClearAirGlyphDisc(glyph: ClearAirGlyph, modifier: Modifier = Modifier, color: Color = LocalClearAirPalette.current.ink, size: Dp = 21.dp) {
    ClearAirDisc(modifier) { ClearAirIcon(glyph = glyph, color = color, size = size) }
}

/** The value at the end of a row: [value] in the mono face over an optional [note] in the secondary colour, both right-aligned. */
@Composable
fun ClearAirRowValue(value: String, note: String? = null, noteColor: Color = LocalClearAirPalette.current.ink2) {
    Column(horizontalAlignment = Alignment.End) {
        Text(text = value, style = ClearAirType.rowValue, color = LocalClearAirPalette.current.ink, textAlign = TextAlign.End)
        if (note != null) {
            Text(text = note, style = ClearAirType.time.copy(fontWeight = FontWeight.Normal), color = noteColor, textAlign = TextAlign.End)
        }
    }
}

/**
 * The state a row that [onClick] opens exposes: [selected] for a choice (RadioButton), [checked] for a box (Checkbox), [expanded] for a toggle.
 * A null state adds nothing.
 */
private fun rowState(selected: Boolean?, checked: Boolean?, expanded: Boolean?): Modifier {
    if (selected == null && checked == null && expanded == null) return Modifier
    return Modifier.semantics {
        if (selected != null) {
            this[SemanticsProperties.Role] = Role.RadioButton
            this[SemanticsProperties.Selected] = selected
        }
        if (checked != null) {
            this[SemanticsProperties.Role] = Role.Checkbox
            this[SemanticsProperties.ToggleableState] = ToggleableState(checked)
        }
        if (expanded != null) this[SemanticsProperties.StateDescription] = if (expanded) "Expanded" else "Collapsed"
    }
}

/** The state of a toggle that opens and closes its content: a screen reader says Expanded or Collapsed. */
internal fun Modifier.expandedState(expanded: Boolean): Modifier = semantics {
    this[SemanticsProperties.StateDescription] = if (expanded) "Expanded" else "Collapsed"
}
