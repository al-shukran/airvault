package app.lumio.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.lensly.ui.components.lumioPress
import app.lensly.ui.theme.ClearAirMotion
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.ClearAirIcon
import app.lumio.ui.kit.designedHeight
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/** A row's least height, its logo disc, and the gap after the disc, where the divider starts. */
private val ROW_HEIGHT = 62.dp
private val DISC = 36.dp

/** The slot of a row's tick chart, and the column of its price and change, which every row shares so the numbers line up. */
private val CHART_WIDTH = 56.dp
private val CHART_HEIGHT = 22.dp
private val VALUE_WIDTH = 88.dp

/** The gap a stacked value keeps under its ticker: its price, then its change, start-aligned, as the mock sets them. */
private val STACKED_VALUE_GAP = 2.dp

/** The mock's browser sets the change about 0.3 dp higher than Compose does, measured on its PNGs: one pixel at 1.75 and 2 px a dp and none at 1. */
private val CHANGE_LIFT = 0.3.dp

/** The tag of a row's chart, so a test can read where it sits. */
internal const val CHART_TAG = "watchlist-chart"

/** The add row's dashed ring: its stroke, its dash and gap, and its plus. */
private val ADD_STROKE = 1.5.dp
private val ADD_DASH = 3.dp
private val ADD_GAP = 1.5.dp
private val ADD_PLUS = 18.dp

/** Every line keeps its whole line height, top and bottom, so a wrapped name grows the row by 20 dp a line, as the mock's does. */
private val untrimmed = LineHeightStyle(alignment = LineHeightStyle.Alignment.Center, trim = LineHeightStyle.Trim.None)

internal fun TextStyle.whole() = copy(lineHeightStyle = untrimmed)

/** The name, Archivo 114 SemiBold 15 on 20; the ticker, Archivo 92 at 12.5 on 17; the price, JetBrains Mono Medium 14 on 20; the change, Mono 12 on 17, both tracked -0.02 em. */
private val nameStyle get() = ClearAirType.rowTitle.whole()
private val tickerStyle get() = ClearAirType.body.copy(fontSize = 12.5.sp, lineHeight = 17.sp).whole()
private val priceStyle get() = ClearAirType.rowValue.whole()
private val changeStyle get() = ClearAirType.time.copy(fontWeight = FontWeight.Normal, letterSpacing = (-0.02).em).whole()

/** Which way a 24 h change went, at the two places it is shown to: it picks the colour and the arrow. */
enum class ChangeTone { RISE, FALL, FLAT }

/** The tone of [percent]: a change that rounds to 0.00% is flat. */
internal fun changeTone(percent: Double): ChangeTone {
    val hundredths = (percent * 100).roundToLong()
    return when {
        hundredths > 0 -> ChangeTone.RISE
        hundredths < 0 -> ChangeTone.FALL
        else -> ChangeTone.FLAT
    }
}

/** A 24 h change as Lumio writes it: an arrow for the direction, then the size to two places, such as "▲ 1.82%". A flat change has no arrow: "0.00%". */
internal fun changeText(percent: Double): String {
    val size = "${String.format(Locale.US, "%.2f", abs(percent))}%"
    return when (changeTone(percent)) {
        ChangeTone.RISE -> "▲ $size"
        ChangeTone.FALL -> "▼ $size"
        ChangeTone.FLAT -> size
    }
}

/** The break opportunities of a name: a space, a no-break space, and the zero-width break a hyphen gets. */
private val BREAK_OPPORTUNITY = Regex("[ \u00A0\u200B]+")

private val HYPHEN_BETWEEN_LETTERS = Regex("(?<=\\p{L})-(?=\\p{L})")

/** [this] with a break opportunity after each hyphen between letters, as the mock's browser breaks "Short-Term" after "Short-": Android's line breaker does not. */
internal fun String.breakableAfterHyphens(): String = replace(HYPHEN_BETWEEN_LETTERS, "-\u200B")

/** The second line of a row: the [ticker], or null when it is the same as the [name], as BNB's is, so the row keeps its one-line height. */
internal fun tickerLine(name: String, ticker: String): String? = ticker.takeIf { it.isNotBlank() && it != name }

/** The colour of a change's text in [tone]: gain green, the kit's red, or grey. */
@Composable
internal fun changeColor(tone: ChangeTone): Color {
    val palette = LocalClearAirPalette.current
    return when (tone) {
        ChangeTone.RISE -> palette.gain
        ChangeTone.FALL -> palette.rose
        ChangeTone.FLAT -> palette.ink2
    }
}

/** The colour of a chart in [tone]: the change's colour, and the glyph grey when flat. */
@Composable
private fun chartColor(tone: ChangeTone): Color = if (tone == ChangeTone.FLAT) LocalClearAirPalette.current.ink3 else changeColor(tone)

/**
 * One asset of a watchlist, as every list of prices draws it: the [logo] disc, the full [name] over its [ticker], the day's tick chart of [ticks] in a
 * 56 dp slot, and the [price] over its 24 h [change] in an 88 dp column on the right. The chart and the numbers are centred on the row. The name is never
 * shortened: a long one wraps and the row grows around it. The ticker line is left out when it is the same as the name. A null [price] or [change] is
 * absent, never zero, and fewer than two [ticks] leave the slot empty. With [prices] false, as on a test network, the chart and the column are left out.
 * A [divider] is the hairline on the row's top edge, from the text to the gutter. A list passes the [valueWidth] of [valueColumnWidth], so a price
 * wider than the column widens it on every row, and no price is ever cut. A list passes its [width] too, so the row knows its name's lines and its designed
 * height before it is laid out. A [stacked] row puts its price over its change under its ticker, start-aligned, and keeps only its chart at the end.
 */
@Composable
fun WatchlistAssetRow(
    name: String,
    ticker: String,
    price: String?,
    change: Double?,
    ticks: List<Double>,
    logo: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    divider: Boolean = false,
    prices: Boolean = true,
    valueWidth: Dp = VALUE_WIDTH,
    width: Dp? = null,
    stacked: Boolean = false,
) {
    // The name's column is the row less its gutters, its disc and the space after it, and the chart and the value column with their spaces, in whole pixels as
    // the row lays them out. A stacked row has no value column beside its name, only its chart at the end.
    val nameWidth = width?.let {
        with(LocalDensity.current) {
            val values = when {
                !prices -> 0
                stacked -> ClearAirSpacing.sm.roundToPx() + CHART_WIDTH.roundToPx()
                else -> 2 * ClearAirSpacing.sm.roundToPx() + CHART_WIDTH.roundToPx() + valueWidth.roundToPx()
            }
            it.roundToPx() - 2 * ClearAirSpacing.gutter.roundToPx() - DISC.roundToPx() - ClearAirSpacing.sm.roundToPx() - values
        }
    }
    val stackValues = stacked && prices
    WatchRow(
        onClick = onClick, divider = divider, modifier = modifier, leading = logo, title = name, detail = tickerLine(name, ticker), nameWidth = nameWidth,
        stacked = stackValues,
        values = { ValueLines(price = price, change = change, end = false) },
    ) {
        if (prices) PriceColumns(price = price, change = change, ticks = ticks, valueWidth = valueWidth, stacked = stackValues)
    }
}

/** The value column of a list: 88 dp, or wider when one of its [prices] or [changes] is, so the column lines up on every row. */
@Composable
fun valueColumnWidth(prices: List<String?>, changes: List<Double?>): Dp {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val widest = prices.filterNotNull().map { measurer.measure(it, priceStyle, maxLines = 1).size.width } +
        changes.filterNotNull().map { measurer.measure(changeText(it), changeStyle, maxLines = 1).size.width }
    return with(density) { maxOf(VALUE_WIDTH, (widest.maxOrNull() ?: 0).toDp()) }
}

/**
 * Whether a watchlist stacks its values under the names: one name, or one ticker, would break inside a word in the name column that [WatchlistAssetRow] gives it at
 * [width], with the [valueWidth] column beside it when [prices] show. A list passes every name and every ticker it shows.
 */
@Composable
fun watchlistStacksValues(names: List<String>, tickers: List<String>, width: Dp, prices: Boolean, valueWidth: Dp): Boolean {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val column = width - ClearAirSpacing.gutter * 2 - DISC - ClearAirSpacing.sm - if (prices) ClearAirSpacing.sm * 2 + CHART_WIDTH + valueWidth else 0.dp
    return remember(names, tickers, column, density) {
        with(density) {
            names.any { widestRun(it.breakableAfterHyphens(), nameStyle, measurer).toDp() > column } ||
                tickers.any { widestRun(it, tickerStyle, measurer).toDp() > column }
        }
    }
}

/** The width in px of the widest run of [text] that has no break opportunity: the least a text column can be without breaking a word. */
private fun widestRun(text: String, style: TextStyle, measurer: TextMeasurer): Int =
    text.split(BREAK_OPPORTUNITY).maxOfOrNull { measurer.measure(it, style).size.width } ?: 0

/** The row that ends a watchlist: a dashed disc with a plus, "Add to Watchlist" and what can be added. It opens the add. */
@Composable
fun AddToWatchlistRow(onClick: () -> Unit, modifier: Modifier = Modifier, divider: Boolean = true) {
    WatchRow(onClick = onClick, divider = divider, modifier = modifier, leading = { DashedDisc() }, title = "Add to Watchlist", detail = "Any coin, token or fund")
}

/**
 * The frame of a watchlist row: at least 62 dp, the gutter on each side, the disc, the two lines, [values] under the ticker when [stacked], then [trailing]. It scales to 0.98 while pressed. Its
 * designed height is its name's lines at [nameWidth] px over the ticker's with 8 dp above and below, 93 dp for a three-line name as the mock's is, so a
 * row stack places the rows under a long name where the mock does at any density. With no [nameWidth] it is designed at 62 dp and grows with its name.
 */
@Composable
private fun WatchRow(
    onClick: () -> Unit,
    divider: Boolean,
    modifier: Modifier,
    leading: @Composable () -> Unit,
    title: String,
    detail: String?,
    nameWidth: Int? = null,
    stacked: Boolean = false,
    values: @Composable () -> Unit = {},
    trailing: @Composable () -> Unit = {},
) {
    val palette = LocalClearAirPalette.current
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val designed = remember(title, detail != null, nameWidth, stacked, density) {
        with(density) {
            val lines = nameWidth?.let { measurer.measure(title.breakableAfterHyphens(), nameStyle, constraints = Constraints(maxWidth = it)).lineCount } ?: 1
            val value = if (stacked) STACKED_VALUE_GAP + priceStyle.lineHeight.toDp() + changeStyle.lineHeight.toDp() else 0.dp
            maxOf(ROW_HEIGHT, nameStyle.lineHeight.toDp() * lines + (if (detail != null) tickerStyle.lineHeight.toDp() else 0.dp) + value + ClearAirSpacing.xs * 2)
        }
    }
    Row(
        modifier = modifier
            .designedHeight(designed)
            .fillMaxWidth()
            .drawBehind {
                if (divider) {
                    val inset = (ClearAirSpacing.gutter + DISC + ClearAirSpacing.sm).toPx()
                    drawLine(palette.hairline, Offset(inset, 0f), Offset(size.width - ClearAirSpacing.gutter.toPx(), 0f), strokeWidth = 1.dp.toPx())
                }
            }
            .defaultMinSize(minHeight = ROW_HEIGHT)
            .lumioPress(scale = ClearAirMotion.PRESS_SCALE, releaseSpring = ClearAirMotion.press, onClick = onClick)
            .padding(horizontal = ClearAirSpacing.gutter, vertical = ClearAirSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(DISC), contentAlignment = Alignment.Center) { leading() }
        Spacer(Modifier.width(ClearAirSpacing.sm))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title.breakableAfterHyphens(), style = nameStyle, color = palette.ink)
            detail?.let { Text(text = it, style = tickerStyle, color = palette.ink2) }
            if (stacked) {
                Spacer(Modifier.height(STACKED_VALUE_GAP))
                values()
            }
        }
        trailing()
    }
}

/** The chart slot of a row, and unless its value is [stacked] under the ticker, the value column of its price and change. The chart takes the change's colour, or the day's direction when there is no change. */
@Composable
private fun PriceColumns(price: String?, change: Double?, ticks: List<Double>, valueWidth: Dp, stacked: Boolean) {
    val tone = change?.let(::changeTone) ?: ticks.takeIf { it.size >= 2 }?.let { changeTone((it.last() - it.first()) / it.first() * 100) } ?: ChangeTone.FLAT
    Spacer(Modifier.width(ClearAirSpacing.sm))
    TickChart(values = ticks, color = chartColor(tone), modifier = Modifier.testTag(CHART_TAG).size(CHART_WIDTH, CHART_HEIGHT))
    if (!stacked) {
        Spacer(Modifier.width(ClearAirSpacing.sm))
        Column(modifier = Modifier.width(valueWidth), horizontalAlignment = Alignment.End) { ValueLines(price = price, change = change, end = true) }
    }
}

/** A row's price over its 24 h change, aligned to the end of their column or, when [end] is false, to its start. */
@Composable
private fun ValueLines(price: String?, change: Double?, end: Boolean) {
    val palette = LocalClearAirPalette.current
    val align = if (end) TextAlign.End else TextAlign.Start
    price?.let { Text(text = it, style = priceStyle, color = palette.ink, textAlign = align, maxLines = 1) }
    change?.let {
        Text(text = changeText(it), style = changeStyle, color = changeColor(changeTone(it)), textAlign = align, maxLines = 1, modifier = Modifier.offset(y = -CHANGE_LIFT))
    }
}

/** The add row's disc: a dashed glyph-grey ring around a plus in secondary ink. */
@Composable
private fun DashedDisc() {
    val palette = LocalClearAirPalette.current
    Canvas(Modifier.size(DISC)) {
        val stroke = ADD_STROKE.toPx()
        drawCircle(
            color = palette.ink3,
            radius = (size.minDimension - stroke) / 2,
            style = Stroke(width = stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(ADD_DASH.toPx(), ADD_GAP.toPx()))),
        )
    }
    ClearAirIcon(glyph = ClearAirGlyph.PLUS, color = palette.ink2, size = ADD_PLUS)
}
