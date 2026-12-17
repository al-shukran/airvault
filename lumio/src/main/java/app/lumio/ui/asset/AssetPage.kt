package app.lumio.ui.asset

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.text
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lensly.ui.components.lumioPress
import app.lensly.ui.components.pressOutset
import app.lensly.ui.theme.ClearAirMotion
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.data.price.ChartFrame
import app.lumio.data.price.PriceSeries
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.home.ChainDots
import app.lumio.ui.home.chainDotsSize
import app.lumio.ui.kit.ChoiceGroup
import app.lumio.ui.kit.ChoiceRow
import app.lumio.ui.kit.ClearAirChangeLineStyle
import app.lumio.ui.kit.ClearAirChoiceSheet
import app.lumio.ui.kit.ClearAirDisc
import app.lumio.ui.kit.ClearAirEyebrow
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.ClearAirIcon
import app.lumio.ui.kit.ClearAirIconButton
import app.lumio.ui.kit.ClearAirPrimaryButton
import app.lumio.ui.kit.ClearAirSheet
import app.lumio.ui.kit.ClearAirTextAction
import app.lumio.ui.kit.CssCentre
import app.lumio.ui.kit.FONT_ROUNDING
import app.lumio.ui.kit.FrameColumn
import app.lumio.ui.kit.cssLine
import app.lumio.ui.kit.frameHeight
import app.lumio.ui.kit.hiddenFromAccessibilityWhen
import app.lumio.ui.kit.inLineBox
import app.lumio.ui.kit.spacedLikeCss
import app.lumio.ui.kit.splitAmount
import app.lumio.ui.kit.keepNumbersWithWords
import app.lumio.ui.kit.lineWidth
import app.lumio.ui.kit.ClearAirIncomplete
import app.lumio.ui.kit.INCOMPLETE
import app.lumio.ui.kit.IncompleteStyle

/**
 * A coin's holdings across the wallet: the amount, the accounts and chains it sits on, the logo of each chain in the order the holdings list gives them,
 * and its value in dollars when a price is read. [incomplete] when the amount includes a Bitcoin total that may be less than the coins held.
 */
internal data class CoinHeld(
    val amount: String,
    val summary: String,
    val value: String?,
    val chainIcons: List<AssetIconSpec> = emptyList(),
    val incomplete: Boolean = false,
)

/** A price's change over the chart's window: its text, and whether it rose. */
internal data class PriceChange(val text: String, val rising: Boolean)

/** An account that the Send and Receive pickers offer: its [title], [detail] and [address], what it holds in [trailing], and what each action opens. A null [onSend] is an account that cannot send the coin. */
internal class CoinAccount(
    val title: String,
    val detail: String,
    val address: String,
    val trailing: String?,
    val onSend: (() -> Unit)?,
    val onReceive: () -> Unit,
    /** A line under [trailing], such as [INCOMPLETE] under a balance that may be less than the coins held. */
    val trailingNote: String? = null,
)

/** The picker that the Send or the Receive action opened. */
private enum class CoinPicker { SEND, RECEIVE }

/**
 * The Asset page (C4): one coin across the wallet, pushed from Home, Search and the watchlist. The top bar holds the back arrow, the coin's [name],
 * the watchlist star and the lock, and stays put while the rest scrolls. Under it come the price and its change, the tick chart, the range row, Send
 * and Receive, the holdings row that opens Holdings Breakdown, and the coin's activity. Send and Receive open a picker of the [accounts] that can hold
 * the coin. [held] is null for a coin nobody holds: the page then makes Receive the capsule, as the Account page does for a zero balance. A missing
 * [priceText] reads as a dash, because no price is read yet. With [priceOnly], which is a coin opened with no wallet paired, the page keeps the price, the
 * chart and the range row, and leaves out Send and Receive, the holdings and the activity.
 */
@Composable
internal fun AssetPage(
    name: String,
    symbol: String,
    icon: @Composable (Dp) -> Unit,
    priceText: String?,
    change: PriceChange?,
    series: PriceSeries?,
    range: ChartFrame,
    onRange: (ChartFrame) -> Unit,
    watched: Boolean,
    onWatch: () -> Unit,
    priceOnly: Boolean = false,
    held: CoinHeld?,
    onHoldings: () -> Unit,
    accounts: List<CoinAccount>,
    onBack: () -> Unit,
    onLock: () -> Unit,
    onAllActivity: () -> Unit,
    activity: @Composable () -> Unit,
    /** An overlay the route draws over this page, such as the receive sheet, is open. */
    overlayOpen: Boolean = false,
) {
    val palette = LocalClearAirPalette.current
    val senders = accounts.filter { it.onSend != null }
    // The frame's text action has 6 dp at each side.
    val textActionModifier = Modifier.padding(horizontal = TEXT_ACTION_PAD).offset(y = -TEXT_ACTION_LIFT)
    var picker by remember { mutableStateOf<CoinPicker?>(null) }
    // The picker sheets are composed on the first open, not on the page's first frame. A tap composes them hidden, then the picker opens a frame
    // later, so the sheet still slides in.
    var sheetsComposed by rememberSaveable { mutableStateOf(false) }
    var opening by remember { mutableStateOf<CoinPicker?>(null) }
    fun open(which: CoinPicker) {
        sheetsComposed = true
        opening = which
    }
    LaunchedEffect(opening) {
        opening?.let {
            picker = it
            opening = null
        }
    }
    Column(modifier = Modifier.fillMaxSize().hiddenFromAccessibilityWhen(overlayOpen || picker != null)) {
        AssetTopBar(name = name, watched = watched, onWatch = onWatch, onBack = onBack, onLock = onLock)
        // A lazy list, so the activity is composed when it scrolls in, not on the page's first frame. The sections above it are one frame column, so
        // each sits where the frame puts it at any density.
        LazyColumn(modifier = Modifier.weight(1f), contentPadding = PaddingValues(bottom = ClearAirSpacing.md)) {
            item {
                FrameColumn(modifier = Modifier.fillMaxWidth()) {
                    Spacer(Modifier.frameHeight(HEAD_TOP))
                    ClearAirDisc(size = HEAD_DISC, modifier = Modifier.frameHeight(HEAD_DISC)) { icon(HEAD_LOGO) }
                    Spacer(Modifier.frameHeight(EYEBROW_GAP))
                    ClearAirEyebrow(text = "$name · $symbol", top = 0.dp, bottom = 0.dp, modifier = Modifier.frameHeight(EYEBROW_LINE).cssLine(EYEBROW_LINE))
                    Spacer(Modifier.frameHeight(PRICE_GAP))
                    Price(text = priceText ?: "—", modifier = Modifier.frameHeight(PRICE_BLOCK))
                    change?.let { value -> ChangeLine(change = value, modifier = Modifier.frameHeight(CHANGE_LINE)) }
                    Spacer(Modifier.frameHeight(CHART_GAP))
                    TickChart(
                        series = series ?: PriceSeries(emptyList()),
                        modifier = Modifier.frameHeight(CHART_HEIGHT).padding(horizontal = ClearAirSpacing.gutter).testTag(CHART_TAG),
                    )
                    RangeRow(selected = range, onSelect = onRange, modifier = Modifier.frameHeight(RANGE_ROW))
                    if (!priceOnly) {
                        // A flow row, so at a large font size Receive drops under Send in place of being cut off at the page's edge.
                        FlowRow(
                            modifier = Modifier
                                .frameHeight(ACTIONS_ROW)
                                .fillMaxWidth()
                                .padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = ACTIONS_TOP + ACTIONS_PAD, bottom = ACTIONS_PAD),
                            horizontalArrangement = Arrangement.spacedBy(ACTIONS_GAP, Alignment.CenterHorizontally),
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (held == null || senders.isEmpty()) {
                                ClearAirPrimaryButton(text = "Receive", onClick = { open(CoinPicker.RECEIVE) }, icon = ClearAirGlyph.RECEIVE, fullWidth = false, labelStyle = CAPSULE_STYLE)
                                if (senders.isNotEmpty()) {
                                    ClearAirTextAction(text = "Send $symbol", onClick = { open(CoinPicker.SEND) }, icon = ClearAirGlyph.SEND, modifier = textActionModifier, style = TEXT_ACTION_STYLE)
                                }
                            } else {
                                ClearAirPrimaryButton(text = "Send $symbol", onClick = { open(CoinPicker.SEND) }, icon = ClearAirGlyph.SEND, fullWidth = false, labelStyle = CAPSULE_STYLE)
                                ClearAirTextAction(text = "Receive", onClick = { open(CoinPicker.RECEIVE) }, icon = ClearAirGlyph.RECEIVE, modifier = textActionModifier, style = TEXT_ACTION_STYLE)
                            }
                        }
                        held?.let { coin ->
                            Spacer(Modifier.frameHeight(SECTION_TOP))
                            ClearAirEyebrow(
                                text = "Your $symbol",
                                top = 0.dp,
                                bottom = 0.dp,
                                modifier = Modifier.frameHeight(EYEBROW_LINE).fillMaxWidth().padding(horizontal = ClearAirSpacing.gutter).cssLine(EYEBROW_LINE),
                            )
                            Spacer(Modifier.frameHeight(ClearAirSpacing.xxs))
                            HeldRow(coin = coin, icon = icon, onClick = onHoldings, modifier = Modifier.frameHeight(ROW_HEIGHT))
                        }
                        Row(
                            modifier = Modifier
                                .frameHeight(ACTIVITY_TOP + ALL_LINE + ACTIVITY_BOTTOM)
                                .fillMaxWidth()
                                .padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = ACTIVITY_TOP, bottom = ACTIVITY_BOTTOM),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            ClearAirEyebrow(text = "Activity", top = 0.dp, bottom = 0.dp, modifier = Modifier.cssLine(EYEBROW_LINE))
                            val measurer = rememberTextMeasurer()
                            val allWidth = measurer.measure("All", ALL_STYLE).size.width
                            ClearAirTextAction(
                                text = "All",
                                onClick = onAllActivity,
                                modifier = Modifier.layout { measurable, _ ->
                                    // The 48 dp target is measured, but the line is the frame's: its width is the text's and its height the line's, so the
                                    // press reaches past both and the eyebrow row, and the right edge of "All", stay where the frame sets them.
                                    val placeable = measurable.measure(Constraints())
                                    val line = ALL_STYLE.lineHeight.roundToPx()
                                    layout(allWidth, line) { placeable.place((allWidth - placeable.width) / 2, (line - placeable.height) / 2) }
                                },
                                style = ALL_STYLE,
                            )
                        }
                    }
                }
            }
            if (priceOnly) return@LazyColumn
            item { activity() }
        }
    }
    if (sheetsComposed) {
        ClearAirSheet(visible = picker == CoinPicker.SEND, onClose = { picker = null }) {
            ClearAirChoiceSheet(
                title = "Send $symbol from",
                groups = listOf(
                    ChoiceGroup(
                        null,
                        senders.map { account ->
                            ChoiceRow(
                                title = account.title,
                                detail = account.detail,
                                address = account.address,
                                trailing = account.trailing,
                                trailingNote = account.trailingNote,
                                onPick = { picker = null; account.onSend?.invoke() },
                            )
                        },
                    ),
                ),
            )
        }
        ClearAirSheet(visible = picker == CoinPicker.RECEIVE, onClose = { picker = null }) {
            ClearAirChoiceSheet(
                title = "Receive $symbol to",
                groups = listOf(
                    ChoiceGroup(
                        null,
                        accounts.map { account ->
                            ChoiceRow(
                                title = account.title,
                                detail = account.detail,
                                address = account.address,
                                trailing = account.trailing,
                                trailingNote = account.trailingNote,
                                onPick = { picker = null; account.onReceive() },
                            )
                        },
                    ),
                ),
            )
        }
    }
}

/** The price as the frame sets it: the sign, then the whole figures, then the dimmed fraction, each its own Text with the frame's box. */
@Composable
private fun Price(text: String, modifier: Modifier = Modifier) {
    val palette = LocalClearAirPalette.current
    val parts = splitAmount(text)
    val figures = ClearAirType.hero.copy(lineHeight = FIGURES_LINE).inLineBox()
    Box(modifier = modifier.fillMaxWidth().height(PRICE_BLOCK), contentAlignment = Alignment.TopCenter) {
        Row {
            if (parts.prefix.isNotEmpty()) {
                Text(text = parts.prefix, style = SIGN_STYLE, color = palette.ink, modifier = Modifier.offset(y = SIGN_TOP))
                Spacer(Modifier.width(SIGN_GAP))
            }
            Text(text = parts.whole, style = figures, color = palette.ink, modifier = Modifier.offset(y = FIGURES_TOP).spacedLikeCss(FIGURES_SPACING))
            Text(text = parts.fraction + parts.suffix, style = figures, color = palette.ink2, modifier = Modifier.offset(y = FIGURES_TOP).spacedLikeCss(FIGURES_SPACING))
        }
    }
}

/**
 * The change line. Its rise or fall arrow is drawn at the frame's size and place: the font's own glyph is another size on each device, so the text keeps
 * the arrow, for the words and the width, and is not painted there.
 */
@Composable
private fun ChangeLine(change: PriceChange, modifier: Modifier = Modifier) {
    val palette = LocalClearAirPalette.current
    val color = if (change.rising) palette.vaultBlue else palette.rose
    val arrow = change.text.firstOrNull()?.takeIf { it == RISE || it == FALL }
    val text = remember(change.text) {
        buildAnnotatedString {
            if (arrow != null) withStyle(SpanStyle(color = Color.Transparent)) { append(arrow) }
            append(change.text.drop(if (arrow != null) 1 else 0))
        }
    }
    // The arrow grows with the font, as the transparent glyph it stands in for does, so it stays beside the words at a large font size.
    val scale = LocalDensity.current.fontScale
    Box(modifier = modifier.padding(horizontal = ClearAirSpacing.gutter)) {
        Text(text = text, style = CHANGE_STYLE, color = color, modifier = Modifier.testTag(CHANGE_TAG))
        if (arrow != null) {
            Canvas(modifier = Modifier.offset(x = ARROW_LEFT * scale, y = ARROW_TOP * scale).size(ARROW_WIDTH * scale, ARROW_HEIGHT * scale).testTag(ARROW_TAG)) {
                val path = Path().apply {
                    if (arrow == FALL) {
                        moveTo(0f, 0f); lineTo(size.width, 0f); lineTo(size.width / 2, size.height)
                    } else {
                        moveTo(0f, size.height); lineTo(size.width, size.height); lineTo(size.width / 2, 0f)
                    }
                    close()
                }
                drawPath(path = path, color = color)
            }
        }
    }
}

/** The top bar of the Asset page: back, the coin's name, the watchlist star and the lock. The star is filled while the coin is watched. */
@Composable
private fun AssetTopBar(name: String, watched: Boolean, onWatch: () -> Unit, onBack: () -> Unit, onLock: () -> Unit) {
    val palette = LocalClearAirPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = TOP_BAR_HEIGHT).padding(horizontal = TOP_BAR_SIDE),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ClearAirIconButton(glyph = ClearAirGlyph.BACK, label = "Back", onClick = onBack)
        // The name wraps at word breaks and the bar grows from its 52 dp minimum (D1 A), so the icons stay centred on it.
        Text(
            text = name,
            modifier = Modifier.weight(1f).padding(start = TITLE_START),
            style = ClearAirType.topBar,
            color = palette.ink,
        )
        ClearAirIconButton(
            glyph = ClearAirGlyph.STAR,
            label = if (watched) "Remove $name from the watchlist" else "Add $name to the watchlist",
            onClick = onWatch,
            filled = watched,
            role = Role.Checkbox,
        )
        ClearAirIconButton(glyph = ClearAirGlyph.LOCK, label = "Lock", onClick = onLock)
    }
}

/**
 * The coin's holdings row, which opens Holdings Breakdown, as the approved frame sets it: a 36 dp disc, the amount in the mono face over the summary, its
 * chains' logos after the summary's last word, the value in dollars when a price is read, and a chevron. The row is 62 dp at least and grows with its text.
 * The amount stays with its unit, and the summary wraps at word breaks. When the amount and the summary cannot share the row with the value, the value moves
 * under them, start-aligned and 2 dp below: the large-text group rule (D3 C), applied to this row in place.
 */
@Composable
private fun HeldRow(coin: CoinHeld, icon: @Composable (Dp) -> Unit, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val palette = LocalClearAirPalette.current
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val fit = heldFit(coin, measurer, density, constraints.maxWidth)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = ROW_HEIGHT)
                .lumioPress(scale = ClearAirMotion.PRESS_SCALE, releaseSpring = ClearAirMotion.press, onClick = onClick)
                .padding(horizontal = ClearAirSpacing.gutter, vertical = ClearAirSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ClearAirDisc { icon(ROW_LOGO) }
            Spacer(Modifier.width(ClearAirSpacing.sm))
            Column(modifier = Modifier.weight(1f).align(CssCentre).offset(y = FONT_ROUNDING)) {
                Text(
                    text = keepNumbersWithWords(coin.amount),
                    style = HELD_TITLE,
                    color = palette.ink,
                    modifier = Modifier.semantics { text = AnnotatedString(coin.amount) },
                )
                if (fit.summaryOneLine) {
                    // On one line the summary and its logos sit as the frame draws them, the logos at the summary's top.
                    Row(verticalAlignment = Alignment.Top) {
                        Text(text = coin.summary, style = HELD_CAPTION, color = palette.ink2, modifier = Modifier.weight(1f, fill = false))
                        if (coin.chainIcons.isNotEmpty()) {
                            Spacer(Modifier.width(CHAINS_GAP))
                            ChainDots(coin.chainIcons)
                        }
                    }
                } else {
                    // When the summary wraps, its logos follow its last word, inline.
                    Text(
                        text = summaryText(coin),
                        inlineContent = if (coin.chainIcons.isEmpty()) emptyMap() else mapOf(CHAINS_ID to chainsInline(coin.chainIcons)),
                        style = HELD_CAPTION,
                        color = palette.ink2,
                        modifier = Modifier.semantics { text = AnnotatedString(coin.summary) },
                    )
                }
                if (fit.stacked) {
                    coin.value?.let { value -> Text(text = value, style = HELD_VALUE, color = palette.ink, modifier = Modifier.padding(top = HELD_STACK_GAP)) }
                }
                // With no value, the mark goes under the summary; stacked, under the value it moved here with.
                if (coin.incomplete && (fit.stacked || coin.value == null)) ClearAirIncomplete()
            }
            if (!fit.stacked) {
                coin.value?.let { value ->
                    Spacer(Modifier.width(ClearAirSpacing.sm))
                    Column(horizontalAlignment = Alignment.End) {
                        Text(text = value, style = HELD_VALUE, color = palette.ink)
                        if (coin.incomplete) ClearAirIncomplete(textAlign = TextAlign.End)
                    }
                }
            }
            Spacer(Modifier.width(ClearAirSpacing.sm))
            val mirrored = LocalLayoutDirection.current == LayoutDirection.Rtl
            ClearAirIcon(glyph = ClearAirGlyph.CHEVRON, color = palette.ink3, size = CHEVRON, modifier = Modifier.graphicsLayer { scaleX = if (mirrored) -1f else 1f })
        }
    }
}

/** How a holding's row lays out at its width: whether its value moves under its amount and summary, and whether the summary and its logos fit on one line. */
private class HeldFit(val stacked: Boolean, val summaryOneLine: Boolean)

/**
 * The layout of a holding's row in a [rowWidthPx] row (the group rule of D3 C, for this row). The value moves under the amount and summary when they cannot share the
 * row beside the value: when the widest unbreakable run of either, measured in the face the row draws it in, is wider than the text column left beside the value.
 */
private fun heldFit(coin: CoinHeld, measurer: TextMeasurer, density: Density, rowWidthPx: Int): HeldFit = with(density) {
    // The row's fixed parts: both gutters, the disc, the gap after it, the gap before the chevron and the chevron.
    val fullPx = rowWidthPx - (ClearAirSpacing.gutter * 2 + HELD_DISC + ClearAirSpacing.sm * 2 + CHEVRON).roundToPx()
    val gapPx = ClearAirSpacing.sm.roundToPx()
    val value = coin.value
    val markPx = if (coin.incomplete) measurer.lineWidth(INCOMPLETE, IncompleteStyle) else 0
    val valuePx = if (value == null) 0 else gapPx + maxOf(measurer.lineWidth(value, HELD_VALUE), markPx)
    val run = maxOf(measurer.widestRun(keepNumbersWithWords(coin.amount), HELD_TITLE), measurer.widestRun(keepNumbersWithWords(coin.summary), HELD_CAPTION))
    val stacked = value != null && fullPx - valuePx < run
    val textPx = if (stacked) fullPx else fullPx - valuePx
    val dotsPx = if (coin.chainIcons.isEmpty()) 0 else (CHAINS_GAP + chainDotsSize(coin.chainIcons.size).width).roundToPx()
    HeldFit(stacked = stacked, summaryOneLine = measurer.lineWidth(coin.summary, HELD_CAPTION) + dotsPx <= textPx)
}

/** The widest run of [text] that a line cannot break inside, in pixels: a word, or a number with the unit it stays with. */
private fun TextMeasurer.widestRun(text: String, style: TextStyle): Int =
    text.split(Regex(" (?!" + WORD_JOINER + ")")).filter { it.isNotEmpty() }.maxOfOrNull { lineWidth(it, style) } ?: 0

/** The summary with its numbers kept on their words, and the chains' logos after its last word: the word joiner keeps the logos on that word's line. */
private fun summaryText(coin: CoinHeld): AnnotatedString = buildAnnotatedString {
    append(keepNumbersWithWords(coin.summary))
    if (coin.chainIcons.isNotEmpty()) {
        append(WORD_JOINER)
        appendInlineContent(CHAINS_ID)
    }
}

/** The chains' logos as inline content: a placeholder as wide as the gap and the dots, top-aligned on the summary's line, where the row drew them. */
@Composable
private fun chainsInline(icons: List<AssetIconSpec>): InlineTextContent {
    val dots = chainDotsSize(icons.size)
    val placeholder = with(LocalDensity.current) { Placeholder((CHAINS_GAP + dots.width).toSp(), dots.height.toSp(), PlaceholderVerticalAlign.Top) }
    return InlineTextContent(placeholder) {
        Box(modifier = Modifier.padding(start = CHAINS_GAP)) { ChainDots(icons) }
    }
}

/**
 * The chart time frames as mono text, spread across the page with 18 dp at each side. The chosen one is bold with the spark's diamond under it, and
 * tapping one chooses it.
 */
@Composable
private fun RangeRow(selected: ChartFrame, onSelect: (ChartFrame) -> Unit, modifier: Modifier = Modifier) {
    val palette = LocalClearAirPalette.current
    Row(
        modifier = modifier.fillMaxWidth().padding(start = RANGE_SIDE, end = RANGE_SIDE, top = RANGE_TOP, bottom = RANGE_BOTTOM),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        ChartFrame.entries.forEach { range ->
            val chosen = range == selected
            Box(
                modifier = Modifier.pressOutset(
                    Modifier.clickable(role = Role.Tab, onClick = { onSelect(range) }).semantics { this.selected = chosen },
                    horizontal = 12.dp,
                    vertical = 8.dp,
                ),
            ) {
                Text(
                    text = range.label,
                    modifier = Modifier.padding(horizontal = RANGE_ITEM_X, vertical = RANGE_ITEM_Y),
                    style = if (chosen) RANGE_CHOSEN_STYLE else RANGE_STYLE.copy(fontWeight = FontWeight.Medium),
                    color = if (chosen) palette.ink else palette.ink2,
                )
                // Every range keeps the diamond's place, so the row does not move when the choice does.
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .size(RANGE_SPARK)
                        .rotate(45f)
                        .background(if (chosen) palette.spark else Color.Transparent),
                )
            }
        }
    }
}

// The page's measures, from the approved frame, in dp. Each is the frame's own CSS value; the top bar is the frame's 52 dp row.
private val TOP_BAR_HEIGHT = 52.dp
private val TOP_BAR_SIDE = 8.dp
private val TITLE_START = 6.dp
private val HEAD_TOP = 4.dp
private val HEAD_DISC = 48.dp
private val HEAD_LOGO = 28.dp
private val ROW_LOGO = 21.dp
private val EYEBROW_GAP = 10.dp
private val PRICE_GAP = 2.dp

/** The price's block: its 56 dp line, and the 4 dp before the change line, plus the 10.8 dp that the figures' 66 dp box stands above it. */
private val PRICE_BLOCK = 70.8.dp
private val FIGURES_TOP = 5.84.dp
private val FIGURES_LINE = 66.sp

/** The figures' letter spacing, -0.06 em of 50 sp. A browser sets it after the last figure too, which Compose does not. */
private val FIGURES_SPACING = (-3).dp

/** The currency sign: Archivo Regular at 23 sp in a 25 dp box that starts 15 dp into the block, then 3 dp before the figures. */
private val SIGN_STYLE = ClearAirType.body.copy(fontSize = 23.sp, lineHeight = 25.sp, letterSpacing = 0.sp).inLineBox()
private val SIGN_TOP = 15.dp
private val SIGN_GAP = 3.dp
private val CHANGE_STYLE = ClearAirChangeLineStyle.copy(lineHeight = 17.sp).inLineBox()
private val CHANGE_LINE = 17.dp
private val EYEBROW_LINE = 14.dp
private val CHART_GAP = 12.dp
private val CHART_HEIGHT = 120.dp
private val RANGE_SIDE = 18.dp
private val RANGE_TOP = 4.dp
private val RANGE_BOTTOM = 2.dp
private val RANGE_ITEM_X = 5.dp
private val RANGE_ITEM_Y = 8.dp

/** The range row: its 17 dp line with 8 dp above and below, inside the row's own 4 dp above and 2 dp below. */
private val RANGE_ROW = RANGE_TOP + RANGE_ITEM_Y + 17.dp + RANGE_ITEM_Y + RANGE_BOTTOM

/** The side of the spark under the chosen range: a square, turned into a diamond. */
private val RANGE_SPARK = 5.dp
private val RANGE_STYLE = ClearAirType.address.copy(fontSize = 12.5.sp, lineHeight = 17.sp, letterSpacing = 0.sp).inLineBox()
private val RANGE_CHOSEN_STYLE = ClearAirType.addressBold.copy(fontSize = 12.5.sp, lineHeight = 17.sp, letterSpacing = 0.sp).inLineBox()
private val ACTIONS_TOP = 6.dp
private val ACTIONS_PAD = 6.dp
private val ACTIONS_GAP = 18.dp

/** Send and Receive: the 52 dp capsule, 12 dp under the range row and 6 dp above the next section. */
private val ACTIONS_ROW = ACTIONS_TOP + ACTIONS_PAD + 52.dp + ACTIONS_PAD
private val TEXT_ACTION_PAD = 6.dp

/** The frame sets the text action's label 1 dp above the capsule's centre line, where a centred action would put it on it. */
private val TEXT_ACTION_LIFT = 1.dp
private val SECTION_TOP = 18.dp

/** The activity header starts at a fraction of a dp above a whole 18 dp under the row (the frame's 574.34 for 575), which whole dp shows as one dp. */
private val ACTIVITY_TOP = 17.dp
private val ACTIVITY_BOTTOM = 5.dp
private val ALL_LINE = 21.dp
private val ALL_STYLE = ClearAirType.rowTitle.copy(fontSize = 13.sp, lineHeight = 21.sp).inLineBox()
private val CAPSULE_STYLE = ClearAirType.button.copy(lineHeight = 21.sp).inLineBox()
private val TEXT_ACTION_STYLE = ClearAirType.rowTitle.copy(lineHeight = 21.sp).inLineBox()
private val HELD_TITLE = ClearAirType.rowValue.copy(fontSize = 15.sp).inLineBox()
private val HELD_VALUE = ClearAirType.rowValue.inLineBox()
private val HELD_CAPTION = ClearAirType.caption.inLineBox()
private val ROW_HEIGHT = 62.dp
private val CHAINS_GAP = 2.dp

/** The gap between a stacked value and the amount and summary above it. */
private val HELD_STACK_GAP = 2.dp

/** The holding's disc, as ClearAirDisc draws it by default. */
private val HELD_DISC = 36.dp

/** The inline id of the chains' logos in the summary, and the word joiner that keeps them on the summary's last word. */
private const val CHAINS_ID = "chains"
private const val WORD_JOINER = '\u2060'

private val CHEVRON = 16.dp

private const val RISE = '\u25B2'
private const val FALL = '\u25BC'

/** The arrow's triangle in the frame: 8.8 dp wide and 9 dp high, 3.8 dp under the line's top and 0.3 dp before the text. */
private val ARROW_WIDTH = 8.8.dp
private val ARROW_HEIGHT = 9.dp
private val ARROW_LEFT = (-0.3).dp
private val ARROW_TOP = 3.8.dp

/** The test tag of the price chart. */
internal const val CHART_TAG = "asset-chart"
internal const val CHANGE_TAG = "asset-change"
/** The test tag of the change line's drawn arrow. */
internal const val ARROW_TAG = "asset-change-arrow"

