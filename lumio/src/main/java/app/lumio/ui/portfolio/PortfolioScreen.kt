package app.lumio.ui.portfolio

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import app.lumio.DebugDemoData
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lensly.ui.components.lumioPress
import app.lensly.ui.theme.ClearAirMotion
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.data.config.Fiat
import app.lumio.data.net.NetworkId
import app.lumio.home.Masking
import app.lumio.portfolio.AllocationSlice
import app.lumio.portfolio.BalanceSort
import app.lumio.portfolio.ChainFamily
import app.lumio.portfolio.PortfolioFilter
import app.lumio.portfolio.PortfolioFormat
import app.lumio.portfolio.PortfolioHolding
import app.lumio.portfolio.PortfolioRow
import app.lumio.portfolio.PortfolioView
import app.lumio.portfolio.SentencePicker
import app.lumio.portfolio.sentence
import app.lumio.transactions.TxFeedItem
import app.lumio.ui.home.AssetDisc
import app.lumio.ui.home.AssetIcon
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.home.ChainDots
import app.lumio.ui.home.chainDotsSize
import app.lumio.ui.home.letterOf
import app.lumio.ui.kit.ChoiceGroup
import app.lumio.ui.kit.ChoiceRow
import app.lumio.ui.kit.ClearAirAmount
import app.lumio.ui.kit.ClearAirIncomplete
import app.lumio.ui.kit.INCOMPLETE
import app.lumio.ui.kit.IncompleteStyle
import app.lumio.ui.kit.ClearAirChangeLine
import app.lumio.ui.kit.ClearAirChoiceSheet
import app.lumio.ui.kit.ClearAirEyebrow
import app.lumio.ui.kit.ClearAirFilterSentence
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.ClearAirGlyphDisc
import app.lumio.ui.kit.ClearAirIcon
import app.lumio.ui.kit.ClearAirPrimaryButton
import app.lumio.ui.kit.ClearAirRow
import app.lumio.ui.kit.ClearAirSheet
import app.lumio.ui.kit.ClearAirTestnetHatch
import app.lumio.ui.kit.ClearAirTextAction
import app.lumio.ui.kit.CssCentre
import app.lumio.ui.kit.Designed
import app.lumio.ui.kit.Gap
import app.lumio.ui.kit.HiddenSmallLine
import app.lumio.ui.kit.LocalFiat
import app.lumio.ui.kit.LocalValueStacked
import app.lumio.ui.kit.ROW_DESCRIPTION
import app.lumio.ui.kit.RowStack
import app.lumio.ui.kit.TESTNET_HATCH_HEIGHT
import app.lumio.ui.kit.ValueLayout
import app.lumio.ui.kit.ValueRow
import app.lumio.ui.kit.designedHeight
import app.lumio.ui.kit.inLineBox
import app.lumio.ui.kit.valueWidthPx
import app.lumio.ui.kit.valuesStack
import app.lumio.ui.transactions.ActivityRowItem
import app.lumio.ui.transactions.ActivityRowsColumn
import java.time.ZoneId
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * The Portfolio tab: the total of the side, what it is made of, and the balances that the filter sentence describes. Each underlined phrase opens its
 * radio sheet through [onPick] ([PortfolioSheet] draws it over the whole root). [holdings] is null until the side is read, so the tab shows its frame and
 * no number. A row that adds up several networks shows their logos ([chainIconsOf]) after its description, and a token on one network names it
 * ([networkName]). While a picker sheet is open over it ([sheetOpen]), the allocation legend is left off, as the sheet frames draw it.
 */
@Composable
fun PortfolioScreen(
    holdings: List<PortfolioHolding>?,
    filter: PortfolioFilter,
    onPick: (SentencePicker) -> Unit,
    walletName: String,
    showBalance: Boolean,
    hidesSmall: (Double?) -> Boolean = { false },
    testnet: Boolean,
    recent: List<TxFeedItem>,
    names: Map<String, String>,
    addressLike: Set<String> = emptySet(),
    zone: ZoneId,
    nowMs: Long = System.currentTimeMillis(),
    onOpenActivity: () -> Unit,
    onOpenRow: (TxFeedItem) -> Unit,
    otherSide: OtherSide? = null,
    onReceive: (() -> Unit)? = null,
    iconOf: (PortfolioRow) -> AssetIconSpec = { AssetIconSpec.Letter(letterOf(it.coin)) },
    chainIconsOf: (PortfolioRow) -> List<AssetIconSpec> = { emptyList() },
    badgeOf: (PortfolioRow) -> AssetIconSpec? = { null },
    networkName: (NetworkId) -> String = { it.name },
    sheetOpen: Boolean = false,
) {
    var showSmall by rememberSaveable { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = ClearAirSpacing.xxl)) {
        if (holdings != null && PortfolioView.isEmpty(holdings)) {
            EmptyBalances(walletName = walletName, testnet = testnet, showBalance = showBalance, otherSide = otherSide, onReceive = onReceive)
        } else {
            // Small balances are left out of the list only: the total above still counts every asset.
            val rows = holdings?.let { PortfolioView.rows(it, filter) }.orEmpty()
            val listed = if (showSmall) rows else rows.filterNot { hidesSmall(it.usd) }
            // The blocks and rows are stacked by their designed heights, so a half pixel of each does not add up down the page at a fractional density.
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val widthPx = with(LocalDensity.current) { maxWidth.roundToPx() }
                val measurer = rememberTextMeasurer()
                // The list's values stack under their names together, when one name would break (#1795, D3 C).
                val valuePxs = listed.map { measurer.valueWidthPx(valueLinesOf(it, showBalance, zone, nowMs)) }
                val valueRows = listed.mapIndexed { index, row ->
                    ValueRow(title = row.title, description = describe(row, showBalance, networkName), valuePx = valuePxs[index], chevron = false)
                }
                val stacked = valuesStack(valueRows, widthPx)
                RowStack(modifier = Modifier.fillMaxWidth()) {
                    // The hero is centred over its numerals, with its eyebrow over it.
                    Gap(EYEBROW_TOP)
                    Block(EYEBROW_LINE) {
                        ClearAirEyebrow(text = "$walletName · Total Balance", modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter), top = 0.dp, bottom = 0.dp)
                    }
                    if (holdings != null) {
                        val total = PortfolioView.total(holdings)
                        Gap(HERO_TOP)
                        Block(HERO_LINE) {
                            ClearAirAmount(
                                // Funds with no price have no total, so the hero says so and the rows below show the coins.
                                text = total.usd?.let { LocalFiat.current.amount(it) } ?: "—",
                                hidden = !showBalance,
                                style = ClearAirType.hero.inLineBox(),
                                modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter),
                            )
                        }
                        if (total.changePct != null && total.changeUsd != null) {
                            Block(CHANGE_LINE) {
                                ClearAirChangeLine(
                                    changePct = total.changePct,
                                    changeUsd = total.changeUsd,
                                    shown = showBalance,
                                    modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter),
                                )
                            }
                        }
                        // One mark for the total, its change and the allocation, counted from every holding, so a hidden row leaves it on screen (#3791).
                        if (total.incomplete) {
                            Block(CHANGE_LINE) { ClearAirIncomplete(Modifier.padding(horizontal = ClearAirSpacing.gutter)) }
                        }
                        AllocationLine(slices = PortfolioView.allocation(holdings), legend = !sheetOpen)
                        Gap(SENTENCE_TOP)
                        ClearAirFilterSentence(parts = filter.sentence(), onPick = onPick)
                        Gap(LIST_TOP)
                        listed.forEachIndexed { index, row ->
                            val chains = if (row.merged) chainIconsOf(row) else emptyList()
                            ClearAirRow(
                                title = row.title,
                                description = describe(row, showBalance, networkName),
                                descriptionSuffix = if (chains.isEmpty()) null else chainDotsInline(chains),
                                leading = { BadgedDisc(icon = iconOf(row), badge = badgeOf(row)) },
                                trailing = { RowValue(row = row, shown = showBalance, zone = zone, nowMs = nowMs) },
                                divider = index > 0,
                                lineBox = true,
                                titleLift = TITLE_LIFT,
                                descriptionLift = DETAIL_LIFT,
                                valueLayout = ValueLayout(widthPx, valuePxs[index], stacked),
                            )
                        }
                    }
                }
            }
            if (holdings == null) return@Column
            if (listed.isEmpty() && rows.isNotEmpty()) HiddenSmallLine(count = rows.size, onShow = { showSmall = true })
        }
        ActivityHeader(onOpenActivity = onOpenActivity)
        ActivityRowsColumn(recent, names, zone, showBalance, addressLike = addressLike) { stacked ->
            for (item in recent) {
                ActivityRowItem(item = item, names = names, zone = zone, shown = showBalance, onClick = { onOpenRow(item) }, stacked = stacked, addressLike = addressLike)
            }
        }
    }
}

/** A row's chain dots in its description's text, [CHAIN_DOTS_GAP] after its last word, lifted by [CHAIN_DOTS_LIFT] from the line's centre. */
@Composable
private fun chainDotsInline(chains: List<AssetIconSpec>): InlineTextContent {
    val dots = chainDotsSize(chains.size)
    val placeholder = with(LocalDensity.current) { Placeholder((CHAIN_DOTS_GAP + dots.width).toSp(), dots.height.toSp(), PlaceholderVerticalAlign.Center) }
    return InlineTextContent(placeholder) { Box(Modifier.padding(start = CHAIN_DOTS_GAP).offset(y = CHAIN_DOTS_LIFT)) { ChainDots(chains) } }
}

/**
 * A row's disc with, when [badge] is given, the logo of the network its token is on: an 18 dp disc of the page's colour that hangs 4 dp past the disc's
 * bottom right, with the logo at 13 dp in it.
 */
@Composable
private fun BadgedDisc(icon: AssetIconSpec, badge: AssetIconSpec?) {
    Box(modifier = Modifier.size(DISC)) {
        AssetDisc(icon)
        if (badge != null) {
            Box(
                modifier = Modifier
                    .offset(BADGE_OFFSET, BADGE_OFFSET)
                    .size(BADGE)
                    .clip(CircleShape)
                    .background(LocalClearAirPalette.current.background),
                contentAlignment = Alignment.Center,
            ) { AssetIcon(spec = badge, size = BADGE_LOGO) }
        }
    }
}

/**
 * The sheet that [picker] names, over the whole root: the chains, the grouping or the sort. A choice applies through [onFilter] and closes the sheet, as
 * [onClose] does. Each chain row leads with its logo ([familyIcon]), and All Chains with the compass.
 */
@Composable
fun PortfolioSheet(
    picker: SentencePicker?,
    onClose: () -> Unit,
    holdings: List<PortfolioHolding>?,
    filter: PortfolioFilter,
    onFilter: (PortfolioFilter) -> Unit,
    accounts: Map<ChainFamily, Int>,
    showBalance: Boolean,
    familyIcon: (ChainFamily) -> AssetIconSpec,
) {
    val pick: (PortfolioFilter) -> Unit = { onClose(); onFilter(it) }
    ClearAirSheet(visible = picker == SentencePicker.CHAIN, onClose = onClose) {
        ClearAirChoiceSheet(
            title = "Chains",
            groups = listOf(ChoiceGroup(null, chainRows(holdings.orEmpty(), filter, accounts, showBalance, LocalFiat.current, familyIcon, pick))),
            titleTop = SHEET_TITLE_TOP,
            titleBottom = SHEET_TITLE_BOTTOM,
            bottom = CHAIN_SHEET_BOTTOM,
        )
    }
    ClearAirSheet(visible = picker == SentencePicker.GROUPING, onClose = onClose) {
        ClearAirChoiceSheet(
            title = "Grouping",
            groups = listOf(ChoiceGroup(null, groupingRows(filter, pick))),
            titleTop = SHEET_TITLE_TOP,
            titleBottom = SHEET_TITLE_BOTTOM,
            bottom = GROUPING_SHEET_BOTTOM,
        )
    }
    ClearAirSheet(visible = picker == SentencePicker.SORT, onClose = onClose) {
        ClearAirChoiceSheet(title = "Sort Balances", groups = sortGroups(filter, pick), titleTop = SHEET_TITLE_TOP,
            titleBottom = SHEET_TITLE_BOTTOM, bottom = SHEET_BOTTOM)
    }
}

/** The sheet a debug demo opens with the Portfolio, from its flags, or none. */
fun demoPicker(): SentencePicker? = when {
    DebugDemoData.flag("filter:chain") -> SentencePicker.CHAIN
    DebugDemoData.flag("filter:group") -> SentencePicker.GROUPING
    DebugDemoData.flag("filter:sort") -> SentencePicker.SORT
    else -> null
}

/**
 * The empty side: nothing is held yet, so there is no total to show. It draws the dashed slab, names the side, says why [walletName] is empty, and offers
 * the one action that fills the screen. [otherSide] shows under the words when the other side holds funds, and [onReceive] adds the Receive capsule.
 */
@Composable
private fun EmptyBalances(walletName: String, testnet: Boolean, showBalance: Boolean, otherSide: OtherSide?, onReceive: (() -> Unit)?) {
    val palette = LocalClearAirPalette.current
    val side = if (testnet) "Testnet" else "Mainnet"
    // Stacked by designed heights as the balances are, so the card and the capsule sit where the frame has them at a fractional density.
    RowStack(modifier = Modifier.fillMaxWidth().padding(horizontal = ClearAirSpacing.gutter)) {
        Gap(SLAB_TOP)
        Block(SLAB_HEIGHT) { EmptySlab() }
        Gap(EMPTY_TITLE_TOP)
        Text(
            text = "Nothing on $side Yet",
            modifier = Modifier.fillMaxWidth().designedLines(ClearAirType.titleXL.lineHeight),
            style = ClearAirType.titleXL.inLineBox(),
            color = palette.ink,
            textAlign = TextAlign.Center,
        )
        Gap(EMPTY_BODY_TOP)
        Text(
            text = "$walletName has no ${side.lowercase()} balances so far. That's normal for a new wallet. Anything you receive shows up here within seconds.",
            modifier = Modifier.fillMaxWidth().designedLines(ClearAirType.body.lineHeight),
            style = ClearAirType.body.inLineBox(),
            color = palette.ink2,
            textAlign = TextAlign.Center,
        )
        otherSide?.let {
            Gap(CARD_TOP)
            Block(CARD_BORDER * 2 + (if (it.testnet) TESTNET_HATCH_HEIGHT else 0.dp) + CARD_ROW) { OtherSideCard(other = it, shown = showBalance) }
        }
        onReceive?.let { receive ->
            Gap(ClearAirSpacing.lg)
            Block(BUTTON_HEIGHT) {
                ClearAirPrimaryButton(
                    text = "Receive on $side",
                    onClick = receive,
                    icon = ClearAirGlyph.RECEIVE,
                    fullWidth = false,
                    labelStyle = ClearAirType.button,
                )
            }
            Gap(ClearAirSpacing.xl)
        }
    }
}

/**
 * The other side's balance: its coin's logo, its amount and side, its network, and the tap that switches to that side. A testnet side wears the testnet
 * hatch. A hidden balance ([shown] off) masks the amount and leaves the side and the network.
 */
@Composable
private fun OtherSideCard(other: OtherSide, shown: Boolean) {
    val palette = LocalClearAirPalette.current
    val side = if (other.testnet) "Testnet" else "Mainnet"
    val shape = RoundedCornerShape(CARD_CORNER)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(CARD_BORDER, palette.hairline, shape)
            .lumioPress(scale = ClearAirMotion.PRESS_SCALE, releaseSpring = ClearAirMotion.press, onClick = other.onSwitch)
            .padding(CARD_BORDER),
    ) {
        if (other.testnet) ClearAirTestnetHatch(text = "TESTNET")
        Row(modifier = Modifier.heightIn(min = CARD_ROW).padding(horizontal = CARD_SIDE), verticalAlignment = CssCentre) {
            AssetDisc(other.icon)
            Spacer(Modifier.width(ClearAirSpacing.sm))
            Column(modifier = Modifier.weight(1f)) {
                Text(text = "${Masking.amount(other.amount, hidden = !shown)} on $side", style = ClearAirType.rowTitle.inLineBox(), color = palette.ink)
                if (other.incomplete) ClearAirIncomplete()
                Text(text = "${other.network} · tap to switch sides", style = ROW_DESCRIPTION.inLineBox(), color = palette.ink2)
            }
            Spacer(Modifier.width(ClearAirSpacing.sm))
            ClearAirIcon(glyph = ClearAirGlyph.CHEVRON, color = palette.ink3, size = CHEVRON)
        }
    }
}

/** The vault's slab drawn dashed, with the spark above it: the mock's empty-side illustration, drawn on its own 128 × 112 grid. */
@Composable
private fun EmptySlab() {
    val palette = LocalClearAirPalette.current
    Canvas(modifier = Modifier.size(SLAB_WIDTH, SLAB_HEIGHT)) {
        val unit = size.width / SLAB_GRID
        val dashed = Stroke(width = SLAB_STROKE.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(DASH.toPx(), GAP.toPx())))
        drawPath(polyline(unit, 64f, 34f, 106f, 58f, 64f, 82f, 22f, 58f, closed = true), palette.ink2, style = dashed)
        drawPath(polyline(unit, 22f, 58f, 22f, 78f, 64f, 102f, 106f, 78f, 106f, 58f), palette.ink2, style = dashed)
        drawPath(polyline(unit, 64f, 82f, 64f, 102f), palette.ink2, style = dashed)
        drawPath(polyline(unit, 64f, 8f, 70f, 17f, 64f, 26f, 58f, 17f, closed = true), palette.spark)
    }
}

/** A path through [xy], given as x and y pairs on the mock's grid and scaled by [unit] to the canvas, closed when [closed] is set. */
private fun polyline(unit: Float, vararg xy: Float, closed: Boolean = false): Path = Path().apply {
    moveTo(xy[0] * unit, xy[1] * unit)
    for (i in 2 until xy.size step 2) lineTo(xy[i] * unit, xy[i + 1] * unit)
    if (closed) close()
}

/**
 * The other side of the Portfolio, when it holds funds: its [amount], such as "12.5 MON", its [network], such as "Monad Testnet", whether it is [testnet],
 * its coin's logo ([icon]), and [onSwitch], which moves the page to that side. [incomplete] when [amount] is a Bitcoin total that may be less than the
 * coins held. An empty Portfolio shows it under its words.
 */
data class OtherSide(
    val amount: String,
    val network: String,
    val testnet: Boolean,
    val icon: AssetIconSpec,
    val onSwitch: () -> Unit,
    val incomplete: Boolean = false,
)

/**
 * The allocation line: the three largest coins and the rest, each a rounded segment in ink at its own strength with a gap between them, and under it a
 * legend that gives each coin a square of its segment's strength and its share. The legend is centred and wraps rather than cuts a long ticker, and is
 * drawn only when [legend] is set; without it the space over the legend stays. It is a part of the Portfolio's [RowStack].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AllocationLine(slices: List<AllocationSlice>, legend: Boolean) {
    val palette = LocalClearAirPalette.current
    if (slices.isEmpty()) return
    fun strength(index: Int) = palette.ink.copy(alpha = STRENGTHS[index.coerceAtMost(STRENGTHS.lastIndex)])
    Gap(BAR_TOP)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .designedHeight(ALLOCATION_HEIGHT, exact = true)
            .padding(horizontal = ClearAirSpacing.gutter)
            .height(ALLOCATION_HEIGHT),
        horizontalArrangement = Arrangement.spacedBy(SEGMENT_GAP),
    ) {
        slices.forEachIndexed { index, slice ->
            Box(
                modifier = Modifier
                    .weight(slice.share.toFloat().coerceAtLeast(MIN_SEGMENT))
                    .fillMaxSize()
                    .clip(RoundedCornerShape(SEGMENT_CORNER))
                    .background(strength(index)),
            )
        }
    }
    // Behind a sheet the frames leave the legend's line out and keep the space over it.
    Gap(LEGEND_TOP)
    if (legend) {
        Block(LEGEND_LINE) {
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(horizontal = ClearAirSpacing.gutter),
                horizontalArrangement = Arrangement.spacedBy(LEGEND_GAP, Alignment.CenterHorizontally),
            ) {
                slices.forEachIndexed { index, slice ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(modifier = Modifier.size(LEGEND_SWATCH).clip(RoundedCornerShape(LEGEND_SWATCH_CORNER)).background(strength(index)))
                        Spacer(Modifier.width(LEGEND_SWATCH_GAP))
                        Text(text = "${slice.label} ${Math.round(slice.share * PERCENT)}%", style = LEGEND, color = palette.ink2)
                    }
                }
            }
        }
    }
}

/**
 * [content] centred in a block of the frame's [height] in a [RowStack]. The content keeps its own pixels and may hang the part of a pixel that its rounding
 * adds past the block, so none of it is cut.
 */
@Composable
private fun Block(height: Dp, content: @Composable BoxScope.() -> Unit) = Designed(height) {
    Box(Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true), contentAlignment = Alignment.TopCenter, content = content)
}

/**
 * Gives a text of whole lines of [line] the height of its lines in dp, rounded once, in place of each line's whole pixels: a 22 dp line is 38.5 px at 1.75 px
 * a dp, which a text draws as 39, so three lines would end 1.5 px under their design. A text that is not whole lines of [line] keeps its own height.
 */
private fun Modifier.designedLines(line: TextUnit): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val linePx = ceil(line.toPx()).toInt()
    val lines = placeable.height / linePx
    val height = if (lines > 0 && placeable.height % linePx == 0) (lines * line.toPx()).roundToInt() else placeable.height
    layout(placeable.width, height) { placeable.place(0, 0) }
}

/**
 * The value at the end of a row: its amount in dollars, and under it its change in the secondary colour. A value made from a last-known price shows in
 * the secondary colour, and the time of that price, such as "as of 14:05", is a line of its own under the change, so the value is no wider than its
 * amount and the row's description keeps its line. Under its name, when the group's values stack, the value starts at the name's edge (#1795, D3 C).
 */
@Composable
private fun RowValue(row: PortfolioRow, shown: Boolean, zone: ZoneId, nowMs: Long) {
    val palette = LocalClearAirPalette.current
    val staleAsOfMs = row.staleAsOfMs
    val stacked = LocalValueStacked.current
    val align = if (stacked) TextAlign.Start else TextAlign.End
    Column(horizontalAlignment = if (stacked) Alignment.Start else Alignment.End) {
        Text(
            text = amountOf(row, shown),
            style = ClearAirType.rowValue.inLineBox(),
            color = if (staleAsOfMs == null) palette.ink else palette.ink2,
            textAlign = align,
            modifier = Modifier.offset(y = -VALUE_LIFT),
        )
        notesOf(row, zone, nowMs).forEach { note ->
            Text(text = note, style = ROW_CHANGE, color = palette.ink2, textAlign = align, modifier = Modifier.offset(y = -VALUE_LIFT))
        }
    }
}

/** The amount of a row's value: its dollars, a dash without a price, and hidden when the balances are. */
@Composable
private fun amountOf(row: PortfolioRow, shown: Boolean): String = Masking.amount(row.usd?.let { LocalFiat.current.amount(it) } ?: "—", hidden = !shown)

/**
 * The lines under a row's amount: its change over 24 hours, "Incomplete" when its Bitcoin total may be less than the coins held, as the wallet's account row says,
 * and, for a last-known price, the time of that price.
 */
private fun notesOf(row: PortfolioRow, zone: ZoneId, nowMs: Long): List<String> = listOfNotNull(
    row.change24h?.let(PortfolioFormat::change),
    INCOMPLETE.takeIf { row.incomplete },
    row.staleAsOfMs?.let { PortfolioFormat.asOf(it, nowMs, zone) },
)

/** The lines a row's value draws, each with its style, for a group to measure. */
@Composable
private fun valueLinesOf(row: PortfolioRow, shown: Boolean, zone: ZoneId, nowMs: Long): List<Pair<String, TextStyle>> =
    listOf(amountOf(row, shown) to ClearAirType.rowValue.inLineBox()) + notesOf(row, zone, nowMs).map { it to ROW_CHANGE }

/**
 * The line under a row's title: its amount of coins with the coin, then how many networks it adds up, that it is bridged, how many accounts hold it on
 * its one network, or, for a token on one network, that network's name ([networkName]). A count is bound to its word, so a wrap falls at the "·".
 */
private fun describe(row: PortfolioRow, shown: Boolean, networkName: (NetworkId) -> String): String {
    val coins = Masking.amount(PortfolioFormat.coins(row.amount), hidden = !shown)
    val where = when {
        row.merged -> "${row.networks.size}${NBSP}chains"
        row.bridged -> "Bridged"
        row.holdings > 1 -> "${row.holdings}${NBSP}accounts"
        row.contract != null -> networkName(row.networks.first())
        else -> null
    }
    return listOfNotNull("$coins ${row.coin}", where).joinToString("$NBSP· ")
}

/** The chain choices: all chains, then each family that holds something, largest first. */
private fun chainRows(
    holdings: List<PortfolioHolding>,
    filter: PortfolioFilter,
    accounts: Map<ChainFamily, Int>,
    shown: Boolean,
    fiat: Fiat,
    familyIcon: (ChainFamily) -> AssetIconSpec,
    pick: (PortfolioFilter) -> Unit,
): List<ChoiceRow> {
    val all = PortfolioView.total(holdings)
    val total = all.usd
    val families = holdings.groupBy { it.family }
        .map { (family, items) -> Triple(family, items.mapNotNull { it.usd }.takeIf { it.isNotEmpty() }?.sum(), items) }
        .sortedByDescending { it.second ?: 0.0 }
    val allChains = ChoiceRow(
        title = "All Chains",
        detail = "Grouped by asset",
        trailing = total?.let { Masking.amount(fiat.amount(it), hidden = !shown) },
        trailingNote = INCOMPLETE.takeIf { all.incomplete && total != null },
        selected = filter.chain == null,
        onPick = { pick(filter.copy(chain = null)) },
        leading = { ClearAirGlyphDisc(glyph = ClearAirGlyph.EXPLORE, size = COMPASS) },
    )
    val each = families.map { (family, usd, items) ->
        val count = accounts[family] ?: 0
        ChoiceRow(
            title = family.label,
            detail = if (family == ChainFamily.EVM) "Ethereum and its L2s" else "$count ${if (count == 1) "account" else "accounts"}",
            trailing = usd?.let { Masking.amount(fiat.amount(it), hidden = !shown) },
            trailingNote = INCOMPLETE.takeIf { usd != null && items.any { it.incomplete } },
            selected = filter.chain == family,
            onPick = { pick(filter.copy(chain = family)) },
            leading = { AssetDisc(familyIcon(family)) },
        )
    }
    return listOf(allChains) + each
}

/** The grouping choices. Grouping needs all chains, so it is disabled for one chain, and the disabled row says why. */
private fun groupingRows(filter: PortfolioFilter, pick: (PortfolioFilter) -> Unit): List<ChoiceRow> {
    val allChains = filter.chain == null
    return listOf(
        ChoiceRow(
            title = "Grouped by Asset",
            detail = if (allChains) null else "Grouping needs all chains",
            selected = filter.isGrouped,
            enabled = allChains,
            onPick = { pick(filter.copy(grouped = true)) },
        ),
        ChoiceRow(
            title = "Not Grouped",
            detail = "Each chain's balance on its own row",
            selected = !filter.isGrouped,
            onPick = { pick(filter.copy(grouped = false)) },
        ),
    )
}

/** The sort choices: the field first, then its order. Picking a field sets the order it starts in. */
private fun sortGroups(filter: PortfolioFilter, pick: (PortfolioFilter) -> Unit): List<ChoiceGroup> {
    val byBalance = filter.sort == BalanceSort.BALANCE
    val orderRows = if (byBalance) {
        listOf(
            ChoiceRow(title = "Largest First", selected = !filter.ascending, onPick = { pick(filter.copy(ascending = false)) }),
            ChoiceRow(title = "Smallest First", selected = filter.ascending, onPick = { pick(filter.copy(ascending = true)) }),
        )
    } else {
        listOf(
            ChoiceRow(title = "A to Z", selected = filter.ascending, onPick = { pick(filter.copy(ascending = true)) }),
            ChoiceRow(title = "Z to A", selected = !filter.ascending, onPick = { pick(filter.copy(ascending = false)) }),
        )
    }
    return listOf(
        ChoiceGroup(
            label = "Sort By",
            rows = listOf(
                ChoiceRow(
                    title = "Balance",
                    detail = "Value in USD",
                    selected = byBalance,
                    onPick = { pick(filter.copy(sort = BalanceSort.BALANCE, ascending = false)) },
                ),
                ChoiceRow(
                    title = "Name",
                    detail = "Alphabetical",
                    selected = !byBalance,
                    onPick = { pick(filter.copy(sort = BalanceSort.NAME, ascending = true)) },
                ),
            ),
        ),
        ChoiceGroup(label = "Order", rows = orderRows),
    )
}

/** The gap under the top bar to the eyebrow's line box, and from the eyebrow to the hero's, as the mock sets them. */
private val EYEBROW_TOP = 9.dp
private val HERO_TOP = 12.dp
private val BAR_TOP = 14.dp
private val LEGEND_TOP = 8.dp
private val SENTENCE_TOP = 10.dp
private val LIST_TOP = 18.dp

/** The heights of the eyebrow, the hero, its change line and the legend: the frame's text boxes, which the blocks are stacked by. */
private val EYEBROW_LINE = 12.dp
private val HERO_LINE = 66.dp
private val CHANGE_LINE = 17.dp
private val LEGEND_LINE = 15.dp

/** The allocation bar: 6 dp segments with 3 dp corners and 3 dp between them. */
private val ALLOCATION_HEIGHT = 6.dp
private val SEGMENT_GAP = 3.dp
private val SEGMENT_CORNER = 3.dp
private val MIN_SEGMENT = 0.01f
private const val PERCENT = 100
private val STRENGTHS = listOf(1f, 0.6f, 0.38f, 0.2f)

/** The legend: a 7 dp square with 2 dp corners, 5 dp before its share, and 12 dp between the coins, in JetBrains Mono Medium 11.5 sp. */
private val LEGEND_SWATCH = 7.dp
private val LEGEND_SWATCH_CORNER = 2.dp
private val LEGEND_SWATCH_GAP = 5.dp
private val LEGEND_GAP = 12.dp
private val LEGEND = ClearAirType.rowValue.copy(fontSize = 11.5.sp, lineHeight = 15.sp, letterSpacing = 0.sp).inLineBox()

/** A row's change: JetBrains Mono Regular 12 sp, a little tight, in the secondary colour. */
private val ROW_CHANGE = IncompleteStyle

/** The empty side: the slab under the top bar, the title and the words under it, and the card of the other side. */
private val SLAB_TOP = 56.dp
private val EMPTY_TITLE_TOP = 29.dp
private val EMPTY_BODY_TOP = 12.dp
private val CARD_TOP = 19.dp
private val CARD_CORNER = 18.dp

/**
 * Inside the card's 1 dp border, as the frame's box sets it: the testnet band, then a 62 dp row with 14 dp at its sides. The card and the Receive capsule's
 * 52 dp are the heights the empty side's blocks are stacked by.
 */
private val CARD_BORDER = 1.dp
private val CARD_ROW = 62.dp
private val CARD_SIDE = 14.dp
private val BUTTON_HEIGHT = 52.dp
private val CHEVRON = 16.dp

/**
 * The Portfolio's sheets: 11 dp over the title, 6 dp from it to the first row, and under the last row down to the screen's bottom edge 65 dp in the chain
 * sheet's frame, 67 dp in the grouping sheet's, and 66 dp in the sort sheet, which has no frame of its own.
 */
private val SHEET_TITLE_TOP = 11.dp
private val SHEET_TITLE_BOTTOM = 6.dp
private val SHEET_BOTTOM = 66.dp
private val CHAIN_SHEET_BOTTOM = 65.dp
private val GROUPING_SHEET_BOTTOM = 67.dp

/** A row's disc and the badge on it: the disc is 36 dp, the badge 18 dp with a 13 dp logo, 22 dp from the disc's top left. */
private val DISC = 36.dp
private val BADGE = 18.dp
private val BADGE_LOGO = 13.dp
private val BADGE_OFFSET = 22.dp

/**
 * The chain dots sit 2 dp higher than the line centres them, as the frame has them, 2 dp after the description: the 6 dp they are set off by, less the
 * 4 dp their first logo is pulled back by.
 */
private val CHAIN_DOTS_LIFT = (-2).dp
private val CHAIN_DOTS_GAP = 2.dp

private const val NBSP = '\u00A0'

/**
 * The mock's browser sets a row's name, the line under it, and its value and change a little higher in their lines than Compose does, measured on its PNGs at
 * 1 and 2 px per dp. An offset is rounded to whole pixels: the name and the value move 1 dp, one pixel at density 1 and two at 2, and the line under the name
 * moves 1.4 dp, one pixel at density 1 and three at 2.
 */
private val TITLE_LIFT = 1.dp
private val DETAIL_LIFT = 1.4.dp
private val VALUE_LIFT = 1.dp

/** The compass of the All Chains row, drawn at 19 dp as a list row's glyph. */
private val COMPASS = 19.dp

private val SLAB_WIDTH = 128.dp
private val SLAB_HEIGHT = 112.dp
private const val SLAB_GRID = 128f
private val SLAB_STROKE = 2.dp
private val DASH = 6.dp
private val GAP = 5.dp

/** The Activity heading of the Portfolio: its eyebrow, with the All link that opens the whole activity beside it. */
@Composable
internal fun ActivityHeader(onOpenActivity: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = ClearAirSpacing.xl),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ClearAirEyebrow(text = "Activity", modifier = Modifier.weight(1f))
        ClearAirTextAction(text = "All", onClick = onOpenActivity, modifier = Modifier.offset(y = ALL_LINK_DROP))
    }
}

/**
 * The All link sat about 5 dp above the ACTIVITY eyebrow's baseline (measured at density 2.625 with the header 360 dp wide, 14 px), so it is set down by
 * this much to share that baseline (#1804).
 */
private val ALL_LINK_DROP = 5.3.dp
