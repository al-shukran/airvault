package app.lumio.ui.transactions

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import app.lensly.app.addressKeyOf
import app.lensly.app.withAddressLikeReason
import app.lensly.ui.components.lumioPress
import app.lensly.ui.theme.ClearAirMotion
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.data.config.Fiat
import app.lumio.data.tx.TxStatus
import app.lumio.home.Masking
import app.lumio.transactions.ActivityLine
import app.lumio.transactions.ActivityText
import app.lumio.transactions.TxFeedItem
import app.lumio.ui.kit.AddressRow
import app.lumio.ui.kit.CLEAR_AIR_TAG_INSET
import app.lumio.ui.kit.CLEAR_AIR_TAG_STYLE
import app.lumio.ui.kit.ClearAirTag
import app.lumio.ui.kit.CssCentre
import app.lumio.ui.kit.FONT_ROUNDING
import app.lumio.ui.kit.LocalFiat
import app.lumio.ui.kit.inLineBox
import java.time.ZoneId

/** The side of the disc that a direction mark sits in, and the mark's own side. The disc is the mock's sunk 36 dp circle. */
private val DISC = 36.dp
private val MARK = 18.dp

/**
 * The spark that leads a pending row's line, as the design system's inline spark: a 7 dp square turned to a diamond, 1 dp after the line's start and
 * 6 dp before its first word, its square ending 1 dp above the first line's baseline. It sits in the text, so a second line starts under it.
 */
private val SPARK = 7.dp
private val SPARK_BEFORE = 1.dp
private val SPARK_AFTER = 6.dp
private val SPARK_RAISE = 1.dp

/** The value in dollars under an amount: the mono face at 12 sp, regular and a little tight, as the mock sets it. */
private val USD_STYLE = ClearAirType.time.copy(fontWeight = FontWeight.Normal, letterSpacing = (-0.02).em).inLineBox()

/** The height of an activity row with a one-line detail. A two-line detail takes the row a little taller. */
private val ROW_MIN_HEIGHT = 64.dp

/** The height of a [frame] row, which is the mock's 62 dp. */
private val FRAME_ROW_MIN_HEIGHT = 62.dp

/**
 * One row of the activity: its direction mark in a sunk disc, what it is and to or from whom, and the amount with its value in dollars on the right.
 * Money in is vault blue and money out is ink, never red. A pending row leads its line with the spark, and says "Confirming" in that line. [names] names
 * the parties by their address key, and [shown] hides the amounts. A [frame] row is set at the approved Asset frame's measures: a 62 dp row, an ink mark on
 * the disc, the detail in the caption face and the value in dollars in the mono face, each in the frame's line box. A row given [nowMs] ends its detail
 * with the transaction's age at that time, such as "2 h", instead of its clock time. A row a day or older says its clock time under a day section
 * ([dayHeaders]) and its day otherwise. A [divider] row draws the hairline above it, from where its text starts to the gutter, inside its height.
 */
@Composable
fun ActivityRowItem(
    item: TxFeedItem,
    names: Map<String, String>,
    zone: ZoneId,
    shown: Boolean,
    onClick: () -> Unit,
    frame: Boolean = false,
    nowMs: Long? = null,
    dayHeaders: Boolean = false,
    divider: Boolean = false,
    stacked: Boolean = false,
    addressLike: Set<String> = emptySet(),
) {
    val palette = LocalClearAirPalette.current
    val tx = item.tx
    val line = rememberActivityLine(item, names, zone, nowMs, dayHeaders, addressLike)
    val titleStyle = if (frame) ClearAirType.rowTitle.inLineBox() else ClearAirType.rowTitle
    val detailStyle = if (frame) ClearAirType.caption.inLineBox() else ClearAirType.body
    AddressRow(
        minHeight = if (frame) FRAME_ROW_MIN_HEIGHT else ROW_MIN_HEIGHT,
        addressInset = DISC + ClearAirSpacing.sm,
        footerAddress = line.address,
        footerWord = line.addressWord,
        footerWordStyle = if (frame) ClearAirType.caption else ClearAirType.body,
        footerSpokenFull = true,
        modifier = if (divider) Modifier.drawBehind { drawRect(palette.hairline, topLeft = Offset((ClearAirSpacing.gutter + DISC + ClearAirSpacing.sm).toPx(), 0f), size = Size(size.width - (ClearAirSpacing.gutter * 2 + DISC + ClearAirSpacing.sm).toPx(), 1.dp.toPx())) } else Modifier,
        press = Modifier.lumioPress(scale = ClearAirMotion.PRESS_SCALE, releaseSpring = ClearAirMotion.press, onClick = onClick),
    ) {
        Box(
            modifier = Modifier.size(DISC).clip(CircleShape).background(palette.raised),
            contentAlignment = Alignment.Center,
        ) {
            TxGlyphIcon(
                glyph = if (line.notSent) TxGlyph.FAILED else glyphOf(tx.direction),
                color = if (line.incoming && !frame) palette.vaultBlue else palette.ink,
                size = MARK,
            )
        }
        Spacer(Modifier.width(ClearAirSpacing.sm))
        Column(modifier = Modifier.weight(1f).then(if (frame) Modifier.align(CssCentre).offset(y = FONT_ROUNDING) else Modifier)) {
            Text(text = line.title, style = titleStyle, color = palette.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            DetailLine(
                text = line.detail,
                style = detailStyle,
                color = palette.ink2,
                spark = tx.status == TxStatus.PENDING,
            )
            if (stacked) {
                // The amount moves under the detail, start-aligned, when the list's values stack (D3 C, #2802).
                Spacer(Modifier.height(STACKED_GAP))
                RowValue(line = line, shown = shown, frame = frame, align = TextAlign.Start, unverified = item.unverified)
            }
        }
        if (!stacked) {
            Spacer(Modifier.width(ClearAirSpacing.sm))
            Column(modifier = if (frame) Modifier.align(CssCentre).offset(y = FONT_ROUNDING) else Modifier, horizontalAlignment = Alignment.End) {
                RowValue(line = line, shown = shown, frame = frame, align = TextAlign.End, unverified = item.unverified)
            }
        }
    }
}

/** The text of [item]'s row, its party named from [names] by the counterparty's address key. */
@Composable
private fun rememberActivityLine(item: TxFeedItem, names: Map<String, String>, zone: ZoneId, nowMs: Long?, dayHeaders: Boolean, addressLike: Set<String>): ActivityLine {
    val key = item.tx.counterparty?.let(::addressKeyOf)
    val party = key?.let { names[it] }
    val dropped = key != null && key in addressLike
    return remember(item, party, dropped, zone, nowMs, dayHeaders) { activityLineOf(item, party, dropped, zone, nowMs, dayHeaders) }
}

/**
 * The text of [item]'s row with its [party] name. When the party's name looks like part of an address and is not used ([addressLike]), the detail says
 * why on a line above it (#3386).
 */
internal fun activityLineOf(item: TxFeedItem, party: String?, addressLike: Boolean, zone: ZoneId, nowMs: Long?, dayHeaders: Boolean): ActivityLine {
    val line = ActivityText.line(item.tx, chain = item.chain, usd = item.usd, party = party, zone = zone, nowMs = nowMs, dayHeaders = dayHeaders, attempts = item.attempts)
    return if (addressLike) line.copy(detail = withAddressLikeReason(line.detail, true)) else line
}

/**
 * A row's amount and, under it, its value in dollars or "Fee only", then the UNVERIFIED tag of an [unverified] token (#3659). Money in is vault blue, a
 * Not Sent amount ink2, and the rest ink.
 */
@Composable
private fun RowValue(line: ActivityLine, shown: Boolean, frame: Boolean, align: TextAlign, unverified: Boolean) {
    val palette = LocalClearAirPalette.current
    Text(
        text = Masking.amount(line.amount, hidden = !shown),
        style = if (frame) ClearAirType.rowValue.inLineBox() else ClearAirType.rowValue,
        color = when {
            line.incoming -> palette.vaultBlue
            line.notSent -> palette.ink2
            else -> palette.ink
        },
        textAlign = align,
    )
    secondLineOf(line, shown, LocalFiat.current)?.let { text ->
        Text(text = text, style = if (frame) USD_STYLE else ClearAirType.body, color = palette.ink2, textAlign = align)
    }
    if (unverified) {
        Spacer(Modifier.height(UNVERIFIED_GAP))
        ClearAirTag(text = UNVERIFIED)
    }
}

/** The word of the tag under the amount of a token that the registry does not list and the owner did not add, and the gap above it. */
internal const val UNVERIFIED = "UNVERIFIED"
private val UNVERIFIED_GAP = 2.dp

/** The line under a row's amount: "Fee only", or its value in dollars when a price is known, or none. */
private fun secondLineOf(line: ActivityLine, shown: Boolean, fiat: Fiat): String? = when {
    line.feeOnly -> "Fee only"
    else -> line.usd?.let { Masking.amount(fiat.amount(it), hidden = !shown) }
}

/**
 * Whether the amounts of a list of activity [items], [widthPx] wide, stack under their details: they do when one row's title, beside its amount, would be cut, or a word of its
 * detail would not fit. Then every row of the list stacks, so the list moves together (approved large-text D3 C, applied to activity rows by #2802).
 */
@Composable
fun activityStacks(
    items: List<TxFeedItem>,
    names: Map<String, String>,
    zone: ZoneId,
    shown: Boolean,
    widthPx: Int,
    frame: Boolean = false,
    nowMs: Long? = null,
    dayHeaders: Boolean = false,
    addressLike: Set<String> = emptySet(),
): Boolean {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val fiat = LocalFiat.current
    val insetPx = with(density) { (ClearAirSpacing.gutter * 2 + DISC + ClearAirSpacing.sm * 2).roundToPx() }
    val titleStyle = if (frame) ClearAirType.rowTitle.inLineBox() else ClearAirType.rowTitle
    val detailStyle = if (frame) ClearAirType.caption.inLineBox() else ClearAirType.body
    val secondStyle = if (frame) USD_STYLE else ClearAirType.body
    val tagInsetPx = with(density) { CLEAR_AIR_TAG_INSET.roundToPx() }
    return remember(items, names, addressLike, zone, shown, frame, nowMs, dayHeaders, widthPx, fiat) {
        items.any { item ->
            val key = item.tx.counterparty?.let(::addressKeyOf)
            val line = activityLineOf(item, key?.let { names[it] }, key != null && key in addressLike, zone, nowMs, dayHeaders)
            val valuePx = maxOf(
                measurer.measure(Masking.amount(line.amount, hidden = !shown), if (frame) ClearAirType.rowValue.inLineBox() else ClearAirType.rowValue, softWrap = false).size.width,
                secondLineOf(line, shown, fiat)?.let { measurer.measure(it, secondStyle, softWrap = false).size.width } ?: 0,
                if (item.unverified) measurer.measure(UNVERIFIED, CLEAR_AIR_TAG_STYLE, softWrap = false).size.width + tagInsetPx else 0,
            )
            val besidePx = widthPx - insetPx - valuePx
            val widestWord = line.detail.split(' ').filter { it.isNotEmpty() }.maxOfOrNull { measurer.measure(it, detailStyle, softWrap = false).size.width } ?: 0
            measurer.measure(line.title, titleStyle, softWrap = false).size.width > besidePx || widestWord > besidePx
        }
    }
}

/**
 * The rows of a list of activity [items], laid out by [content] in a column as wide as the list, told whether their amounts stack ([activityStacks]).
 */
@Composable
fun ActivityRowsColumn(
    items: List<TxFeedItem>,
    names: Map<String, String>,
    zone: ZoneId,
    shown: Boolean,
    frame: Boolean = false,
    nowMs: Long? = null,
    dayHeaders: Boolean = false,
    addressLike: Set<String> = emptySet(),
    content: @Composable (stacked: Boolean) -> Unit,
) {
    BoxWithConstraints {
        val stacked = activityStacks(items, names, zone, shown, constraints.maxWidth, frame, nowMs, dayHeaders, addressLike)
        Column { content(stacked) }
    }
}

/** The gap between a row's detail and its stacked amount. */
private val STACKED_GAP = 2.dp

/** A row's line under its title, led by the inline spark when [spark] is set: the first line starts after the spark, and the lines after it under it. */
@Composable
private fun DetailLine(text: String, style: TextStyle, color: Color, spark: Boolean) {
    if (!spark) {
        Text(text = text, style = style, color = color)
        return
    }
    val sparkColor = LocalClearAirPalette.current.spark
    val indent = with(LocalDensity.current) { (SPARK_BEFORE + SPARK + SPARK_AFTER).toSp() }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        text = text,
        style = style.copy(textIndent = TextIndent(firstLine = indent)),
        color = color,
        onTextLayout = { layout = it },
        modifier = Modifier.drawBehind {
            val baseline = layout?.firstBaseline ?: return@drawBehind
            val side = SPARK.toPx()
            val centre = Offset(SPARK_BEFORE.toPx() + side / 2, baseline - SPARK_RAISE.toPx() - side / 2)
            rotate(degrees = 45f, pivot = centre) { drawRect(sparkColor, topLeft = centre - Offset(side / 2, side / 2), size = Size(side, side)) }
        },
    )
}
