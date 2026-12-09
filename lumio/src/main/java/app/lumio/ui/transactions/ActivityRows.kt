package app.lumio.ui.transactions

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import app.lensly.app.addressKeyOf
import app.lensly.ui.components.lumioPress
import app.lensly.ui.theme.ClearAirMotion
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.data.tx.TxStatus
import app.lumio.home.Masking
import app.lumio.transactions.ActivityText
import app.lumio.transactions.TxFeedItem
import app.lumio.ui.kit.AddressRow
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
fun ActivityRowItem(item: TxFeedItem, names: Map<String, String>, zone: ZoneId, shown: Boolean, onClick: () -> Unit, frame: Boolean = false, nowMs: Long? = null, dayHeaders: Boolean = false, divider: Boolean = false) {
    val palette = LocalClearAirPalette.current
    val tx = item.tx
    val party = tx.counterparty?.let { names[addressKeyOf(it)] }
    val line = remember(item, party, zone, nowMs, dayHeaders) { ActivityText.line(tx, chain = item.chain, usd = item.usd, party = party, zone = zone, nowMs = nowMs, dayHeaders = dayHeaders, attempts = item.attempts) }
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
                glyph = glyphOf(tx.direction),
                color = if (line.incoming && !frame) palette.vaultBlue else palette.ink,
                size = MARK,
            )
        }
        Spacer(Modifier.width(ClearAirSpacing.sm))
        Column(modifier = Modifier.weight(1f).then(if (frame) Modifier.align(CssCentre).offset(y = FONT_ROUNDING) else Modifier)) {
            Text(text = line.title, style = if (frame) ClearAirType.rowTitle.inLineBox() else ClearAirType.rowTitle, color = palette.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            DetailLine(
                text = line.detail,
                style = if (frame) ClearAirType.caption.inLineBox() else ClearAirType.body,
                color = palette.ink2,
                spark = tx.status == TxStatus.PENDING,
            )
        }
        Spacer(Modifier.width(ClearAirSpacing.sm))
        Column(modifier = if (frame) Modifier.align(CssCentre).offset(y = FONT_ROUNDING) else Modifier, horizontalAlignment = Alignment.End) {
            Text(
                text = Masking.amount(line.amount, hidden = !shown),
                style = if (frame) ClearAirType.rowValue.inLineBox() else ClearAirType.rowValue,
                color = if (line.incoming) palette.vaultBlue else palette.ink,
                textAlign = TextAlign.End,
            )
            if (line.feeOnly) {
                Text(text = "Fee only", style = if (frame) USD_STYLE else ClearAirType.body, color = palette.ink2, textAlign = TextAlign.End)
            } else {
                line.usd?.let {
                    Text(text = Masking.amount(LocalFiat.current.amount(it), hidden = !shown), style = if (frame) USD_STYLE else ClearAirType.body, color = palette.ink2, textAlign = TextAlign.End)
                }
            }
        }
    }
}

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
