package app.lumio.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lensly.ui.components.touchOutset
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.ui.kit.ClearAirEyebrow
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.ClearAirIcon
import app.lumio.ui.kit.ClearAirPrimaryButton
import app.lumio.ui.kit.PRIMARY_CAPSULE_HEIGHT
import app.lumio.ui.kit.ClearAirTextAction
import app.lumio.ui.kit.Gap
import app.lumio.ui.kit.RowStack
import app.lumio.ui.kit.uppercaseKeepingMints
import app.lumio.ui.kit.designedHeight
import app.lumio.watchlist.WatchedAsset
import app.lumio.watchlist.WatchlistSort

/** The space above Send and Receive, under the top bar, and the band they sit in. */
private val ACTIONS_TOP = 10.dp
private val ACTIONS_BAND = 6.dp

/** The height of Send and Receive's band: the space above it, the capsule that is its tallest part, and the band under the capsule. */
private val ACTIONS_HEIGHT = ACTIONS_TOP + PRIMARY_CAPSULE_HEIGHT + ACTIONS_BAND * 2

/** The width of the Send capsule, which hugs "Send" and grows with a larger font, and the gap between it and Receive. */
private val SEND_WIDTH = 129.dp
private val ACTIONS_GAP = 18.dp

/** The 6 dp a text action keeps on each side of its words, which centres Send and Receive as the mock does. */
private val TEXT_ACTION_SIDE = 6.dp

/** The watchlist header: its space above and below, the height of its line, and the gap its label keeps from its first action and its two actions keep from each other. */
private val HEADER_TOP = 18.dp
private val HEADER_BOTTOM = 4.dp
private val HEADER_LINE = 21.dp
private val HEADER_GAP = 14.dp

/** The gap between a stacked header's label and its actions. */
private val HEADER_STACK_GAP = 4.dp
private val HEADER_HEIGHT = HEADER_TOP + HEADER_LINE + HEADER_BOTTOM

/** The glyph of a header action. */
private val HEADER_GLYPH = 14.dp

/** The footnote's space above and below. */
private val FOOTNOTE_TOP = 14.dp
private val FOOTNOTE_BOTTOM = 32.dp

/** The empty state: the space above its mark, the mark, its glyph, the spark on it, and the spaces down to the actions. */
private val EMPTY_TOP = 56.dp
private val EMPTY_MARK = 76.dp
private val EMPTY_GLYPH = 30.dp
private val EMPTY_SPARK = 10.dp
private val EMPTY_SPARK_RING = 18.dp
private val EMPTY_TITLE_TOP = 18.dp
private val EMPTY_BODY_TOP = 8.dp
private val EMPTY_ACTIONS_TOP = 19.dp
private val EMPTY_ACTION = 45.dp

/**
 * How far each empty-state action's press area reaches past its drawn [EMPTY_ACTION], away from the other one, to be 48 dp high. The press area is
 * required to be 48 dp, not clamped to its block: at 1.75 and 2.75 px per dp the block is a pixel short of its design (#4256).
 */
private val EMPTY_ACTION_OUTSET = ClearAirSpacing.touchTarget - EMPTY_ACTION

/** The empty state's plus sits this far below its label's centre, as the mock sets it. */
private val EMPTY_PLUS_DROP = 1.dp

/**
 * The mock's browser sets the header's ink a little off Compose's, measured on its PNGs at 1, 1.75 and 2 px per dp: the actions' words 1 dp higher, the label
 * 0.45 dp lower. An offset is rounded to whole pixels, so 0.45 dp moves the label one pixel at density 2 and none at 1.
 */
private val HEADER_ACTION_LIFT = 1.dp
private val HEADER_LABEL_DROP = 0.45.dp

/** A header action's words: Archivo 114 SemiBold at 13 sp. */
private val headerActionStyle
    get() = ClearAirType.rowTitle.copy(fontSize = 13.sp, lineHeight = 18.sp)

/**
 * One watchlist row as Home shows it: the [asset], its full [name] and [ticker], its [icon], its price and 24 h change, and the [ticks] of its day's
 * prices, oldest first. A null [priceUsd] or [change24hPct] is shown as absent, never as zero, and fewer than two [ticks] draw no chart.
 */
data class WatchlistRow(
    val asset: WatchedAsset,
    val name: String,
    val ticker: String,
    val icon: AssetIconSpec,
    val priceUsd: String?,
    val change24hPct: Double?,
    val ticks: List<Double> = emptyList(),
)

/**
 * The Home tab's body: Send and Receive, then the app's watchlist with its sort control and its add action, and a dashed row that adds an asset at the
 * end. [rows] are already in the order the list shows them, and null until the watchlist is read, when only Send and Receive show. A test network shows no prices, because test coins have no value. [footnote] says where the
 * prices are from and when. [warning] is drawn right under Send and Receive. An empty watchlist says so, with the add and [onRestore], which brings back the top coins. [logo] draws a row's disc.
 */
@Composable
fun HomeScreen(
    rows: List<WatchlistRow>?,
    sort: WatchlistSort,
    testnet: Boolean,
    footnote: String?,
    onSend: () -> Unit,
    onReceive: () -> Unit,
    onSort: () -> Unit,
    onAdd: () -> Unit,
    onRestore: () -> Unit,
    onOpen: (WatchedAsset) -> Unit,
    notice: String? = null,
    warning: (@Composable () -> Unit)? = null,
    logo: @Composable (WatchlistRow) -> Unit = { AssetDisc(it.icon) },
) {
    val palette = LocalClearAirPalette.current
    // The width tells each block how many lines its text takes, so the stack has its designed height before it lays it out.
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val width = maxWidth
        RowStack(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().designedHeight(ACTIONS_HEIGHT, exact = true).padding(top = ACTIONS_TOP).padding(vertical = ACTIONS_BAND),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(ACTIONS_GAP, Alignment.CenterHorizontally),
            ) {
                ClearAirPrimaryButton(text = "Send", onClick = onSend, modifier = Modifier.widthIn(min = SEND_WIDTH), icon = ClearAirGlyph.SEND, fullWidth = false, labelStyle = ClearAirType.button)
                ClearAirTextAction(text = "Receive", onClick = onReceive, icon = ClearAirGlyph.RECEIVE, modifier = Modifier.padding(horizontal = TEXT_ACTION_SIDE))
            }
            warning?.invoke()
            notice?.let { Text(text = it, modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter), style = ClearAirType.body, color = palette.rose) }
            if (rows == null) return@RowStack
            if (rows.isEmpty()) {
                EmptyWatchlist(width = width, onAdd = onAdd, onRestore = onRestore)
                return@RowStack
            }
            WatchlistHeader(label = "Watchlist · ${rows.size}", sort = sort, width = width, onSort = onSort, onAdd = onAdd)
            val valueWidth = valueColumnWidth(rows.map { it.priceUsd }, rows.map { it.change24hPct })
            val stacked = watchlistStacksValues(names = rows.map { it.name }, tickers = rows.mapNotNull { tickerLine(it.name, it.ticker) }, width = width, prices = !testnet, valueWidth = valueWidth)
            rows.forEachIndexed { index, row ->
                WatchlistAssetRow(
                    name = row.name,
                    ticker = row.ticker,
                    price = row.priceUsd,
                    change = row.change24hPct,
                    ticks = row.ticks,
                    logo = { logo(row) },
                    onClick = { onOpen(row.asset) },
                    divider = index > 0,
                    prices = !testnet,
                    valueWidth = valueWidth,
                    width = width,
                    stacked = stacked,
                )
            }
            AddToWatchlistRow(onClick = onAdd)
            footnote?.let {
                DesignedText(text = it, style = ClearAirType.small.whole(), color = palette.ink2, top = FOOTNOTE_TOP, width = width)
                Gap(FOOTNOTE_BOTTOM)
            }
        }
    }
}

/**
 * The watchlist header: its [label] with the sort and add actions beside it, on one line. When the label does not keep [HEADER_GAP] from the actions, the actions move
 * to a second line, aligned to the end and [HEADER_STACK_GAP] under the label, so the label is never broken.
 */
@Composable
private fun WatchlistHeader(label: String, sort: WatchlistSort, width: Dp, onSort: () -> Unit, onAdd: () -> Unit) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val stacked = remember(label, sort.label, width, density) {
        with(density) {
            val labelWidth = measurer.measure(uppercaseKeepingMints(label), ClearAirType.eyebrow).size.width.toDp()
            val actions = headerActionWidth(sort.label, measurer) + HEADER_GAP + headerActionWidth("Add", measurer)
            watchlistHeaderStacks(labelWidth, width - ClearAirSpacing.gutter * 2 - actions)
        }
    }
    val actionLine = with(density) { headerActionStyle.lineHeight.toDp() }
    if (stacked) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .designedHeight(with(density) { HEADER_TOP + ClearAirType.eyebrow.lineHeight.toDp() + HEADER_STACK_GAP + actionLine + HEADER_BOTTOM })
                .padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = HEADER_TOP, bottom = HEADER_BOTTOM),
        ) {
            ClearAirEyebrow(text = label, top = 0.dp, bottom = 0.dp, modifier = Modifier.offset(y = HEADER_LABEL_DROP))
            Spacer(Modifier.height(HEADER_STACK_GAP))
            Row(
                modifier = Modifier.fillMaxWidth().height(actionLine),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HeaderAction(text = sort.label, glyph = ClearAirGlyph.SORT, glyphFirst = false, onClick = onSort)
                Spacer(Modifier.width(HEADER_GAP))
                HeaderAction(text = "Add", glyph = ClearAirGlyph.PLUS, glyphFirst = true, onClick = onAdd)
            }
        }
    } else {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .designedHeight(HEADER_HEIGHT)
                .padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = HEADER_TOP, bottom = HEADER_BOTTOM)
                .height(HEADER_LINE),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ClearAirEyebrow(text = label, top = 0.dp, bottom = 0.dp, modifier = Modifier.weight(1f).offset(y = HEADER_LABEL_DROP))
            HeaderAction(text = sort.label, glyph = ClearAirGlyph.SORT, glyphFirst = false, onClick = onSort)
            Spacer(Modifier.width(HEADER_GAP))
            HeaderAction(text = "Add", glyph = ClearAirGlyph.PLUS, glyphFirst = true, onClick = onAdd)
        }
    }
}

/** Whether the watchlist header stacks its actions under its label: the label must keep [HEADER_GAP] to its first action, [space] being the width the label and the actions share. */
internal fun watchlistHeaderStacks(labelWidth: Dp, space: Dp): Boolean = labelWidth + HEADER_GAP > space

/** A header action's width at the header's text size: its words, the glyph and the 6 dp between them, or the touch target when that is wider. */
private fun Density.headerActionWidth(text: String, measurer: TextMeasurer): Dp =
    maxOf(ClearAirSpacing.touchTarget, HEADER_GLYPH + 6.dp + measurer.measure(text, headerActionStyle).size.width.toDp())

/**
 * A text action of the watchlist header: the words in ink with a 14 dp glyph, before them or after. Its line is 21 dp, as the header's is, and its touch
 * target reaches 48 dp over the space around it.
 */
@Composable
private fun HeaderAction(text: String, glyph: ClearAirGlyph, glyphFirst: Boolean, onClick: () -> Unit) {
    ClearAirTextAction(
        text = text,
        onClick = onClick,
        modifier = Modifier.requiredHeight(ClearAirSpacing.touchTarget),
        style = headerActionStyle,
        icon = glyph.takeIf { glyphFirst },
        iconSize = HEADER_GLYPH,
        trailingIcon = glyph.takeUnless { glyphFirst },
        labelLift = HEADER_ACTION_LIFT,
    )
}

/**
 * The empty watchlist: the star mark with its spark, the title, what a watchlist is for, and the two ways to fill it, centred. Each part is a block of
 * Home's row stack at its designed height, so the actions sit where the mock has them at any density.
 */
@Composable
private fun EmptyWatchlist(width: Dp, onAdd: () -> Unit, onRestore: () -> Unit) {
    val palette = LocalClearAirPalette.current
    Gap(EMPTY_TOP)
    Box(modifier = Modifier.fillMaxWidth().designedHeight(EMPTY_MARK, exact = true).wrapContentSize().size(EMPTY_MARK).background(palette.raised, CircleShape), contentAlignment = Alignment.Center) {
        ClearAirIcon(glyph = ClearAirGlyph.STAR, color = palette.ink, size = EMPTY_GLYPH)
        Box(modifier = Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 8.dp).size(EMPTY_SPARK), contentAlignment = Alignment.Center) {
            Box(modifier = Modifier.requiredSize(EMPTY_SPARK_RING).rotate(45f).background(palette.background))
            Box(modifier = Modifier.requiredSize(EMPTY_SPARK).rotate(45f).background(palette.spark))
        }
    }
    DesignedText(text = "Your Watchlist Is Empty", style = ClearAirType.titleXL.whole(), color = palette.ink, top = EMPTY_TITLE_TOP, width = width, textAlign = TextAlign.Center)
    DesignedText(
        text = "Add any coin, token or fund to follow its price here. Removing one never touches your accounts.",
        style = ClearAirType.body.whole(),
        color = palette.ink2,
        top = EMPTY_BODY_TOP,
        width = width,
        textAlign = TextAlign.Center,
    )
    Gap(EMPTY_ACTIONS_TOP)
    Box(modifier = Modifier.fillMaxWidth().designedHeight(EMPTY_ACTION, exact = true), contentAlignment = Alignment.Center) {
        ClearAirTextAction(
            text = "Add to Watchlist",
            onClick = onAdd,
            icon = ClearAirGlyph.PLUS,
            iconDrop = EMPTY_PLUS_DROP,
            modifier = Modifier.touchOutset(top = EMPTY_ACTION_OUTSET).requiredHeight(ClearAirSpacing.touchTarget),
            contentPadding = PaddingValues(top = EMPTY_ACTION_OUTSET),
        )
    }
    Box(modifier = Modifier.fillMaxWidth().designedHeight(EMPTY_ACTION, exact = true), contentAlignment = Alignment.Center) {
        ClearAirTextAction(
            text = "Restore Top Coins",
            onClick = onRestore,
            modifier = Modifier.touchOutset(bottom = EMPTY_ACTION_OUTSET).requiredHeight(ClearAirSpacing.touchTarget),
            contentPadding = PaddingValues(bottom = EMPTY_ACTION_OUTSET),
        )
    }
}

/**
 * A text of Home's row stack inside the gutters of a [width] wide stack, [top] under the block above: a block of its designed height, its lines of [style]
 * at the current font scale under that space, so the stack places what follows where the mock does at any density and font size. Its lines' own pixels
 * round up half a pixel each at 1.75 px a dp; those pixels reach into the space under the block, and the text is drawn whole.
 */
@Composable
private fun DesignedText(text: String, style: TextStyle, color: Color, top: Dp, width: Dp, textAlign: TextAlign? = null) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val height = remember(text, style, width, density) {
        with(density) {
            val lines = measurer.measure(text, style, constraints = Constraints(maxWidth = width.roundToPx() - 2 * ClearAirSpacing.gutter.roundToPx())).lineCount
            top + style.lineHeight.toDp() * lines
        }
    }
    Text(
        text = text,
        style = style,
        color = color,
        textAlign = textAlign,
        modifier = Modifier
            .fillMaxWidth()
            .designedHeight(height, exact = true)
            .wrapContentHeight(Alignment.Top, unbounded = true)
            .padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = top),
    )
}
