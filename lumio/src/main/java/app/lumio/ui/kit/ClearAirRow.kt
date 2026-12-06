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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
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
 * chevron when the row opens something ([onClick]). The row is 62 dp at least and grows with its text, which wraps and is never cut. A [descriptionSuffix]
 * is drawn in the description's text right after its last word, such as a row of chain logos, so it follows that word when the description wraps. A [descriptionSpoken] is what a screen reader says for the [description] in its place, such as an address said in full. A [descriptionAddress] is an address drawn after the [description] and a " · ", in the mono face, as the send frames have "Air 1 · 0x1020…122D"; the description keeps its own face. A [descriptionLine] takes the place of the [description] when its parts are
 * separate elements, such as a status glyph, its word and a note. A [tag] and an [index] follow the title. A [divider] is a hairline on the
 * row's top edge, which starts at the text when the row has a [leading] mark and at the gutter when it has none, so a list sets it on every row but the
 * first. A [lineBox] row sets its title and description in the line box of the mock's browser, centred as its flex row centres them, as the approved
 * Explore frame has them. An [address] is the row's last line, in the address style: under the header band, from the text's left edge to the gutter, when the
 * row has a description, and in the description's place when it has none. The row is full-bleed with the page gutter on each side, and it scales to 0.98 while pressed. A [destructive] row has its title in rose. A [titleLift] or [descriptionLift] moves that line up by that distance, for a mock that sets its ink higher in its line
 * than Compose does. A [chevronDrop] moves the chevron down by its distance. A [dividerDrop] moves the divider down, and a [dividerFromEdge] divider is one 1 dp rule drawn down from the row's edge, not a stroke centred on it, so it fills one pixel row at a whole-pixel edge.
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
) {
    val palette = LocalClearAirPalette.current
    val titleStyle = if (lineBox) ClearAirType.rowTitle.inLineBox() else ClearAirType.rowTitle
    val descriptionStyle = if (lineBox) ROW_DESCRIPTION.inLineBox() else ROW_DESCRIPTION
    val inset = if (leading != null) ClearAirSpacing.gutter + DISC + ClearAirSpacing.sm else ClearAirSpacing.gutter
    val footer = address != null && (description != null || descriptionLine != null)
    val minHeight = if (compact) COMPACT_HEIGHT else ROW_HEIGHT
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
        Modifier.lumioPress(scale = ClearAirMotion.PRESS_SCALE, releaseSpring = ClearAirMotion.press, onClick = onClick)
    } else {
        Modifier
    }
    val content: @Composable RowScope.() -> Unit = {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(ClearAirSpacing.sm))
        }
        Column(modifier = Modifier.weight(1f).then(if (lineBox) Modifier.align(CssCentre) else Modifier)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    style = titleStyle,
                    color = if (destructive) palette.rose else palette.ink,
                    modifier = Modifier.weight(1f, fill = false).spokenMint(title).offset(y = -titleLift),
                )
                if (index != null) {
                    Text(text = index, style = INDEX, color = palette.ink2, maxLines = 1, modifier = Modifier.padding(start = ClearAirSpacing.xxs).offset(y = -indexLift))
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
                    Text(text = description, style = descriptionStyle, color = palette.ink2, modifier = descriptionModifier.spokenMint(description).spokenAs(descriptionSpoken))
                } else {
                    // The word joiner keeps the suffix on its last word's line; the description is spoken without the suffix's placeholder.
                    Text(
                        text = buildAnnotatedString {
                            append(description)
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
        }
        if (trailing != null) {
            Spacer(Modifier.width(ClearAirSpacing.sm))
            trailing()
        }
        if (chevron) {
            Spacer(Modifier.width(ClearAirSpacing.sm))
            val mirrored = LocalLayoutDirection.current == LayoutDirection.Rtl
            ClearAirIcon(
                glyph = ClearAirGlyph.CHEVRON,
                color = palette.ink3,
                size = 16.dp,
                modifier = Modifier.offset(y = chevronDrop).testTag(ROW_CHEVRON_TAG).graphicsLayer { scaleX = if (mirrored) -1f else 1f },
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

