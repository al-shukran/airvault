package app.lumio.ui.market

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.ui.kit.saysWhole
import app.lumio.ui.kit.breakableHost
import app.lumio.market.MarketApp
import app.lumio.market.positions.DetailLine
import app.lumio.market.positions.PositionFigures
import app.lumio.market.positions.PositionState
import app.lumio.portfolio.PortfolioFormat
import app.lumio.ui.kit.ClearAirEyebrow
import app.lumio.ui.kit.ClearAirPrimaryButton
import app.lumio.ui.kit.ClearAirStatusMark
import app.lumio.ui.kit.ClearAirTone
import app.lumio.ui.kit.LocalFiat
import app.lumio.ui.kit.ROW_DESCRIPTION
import app.lumio.ui.wallets.updatedAgo
import java.time.ZoneId

/**
 * The body of Position Details: [app], then, while a read starts and names [addressReaders] whose servers receive the addresses, the disclosure of
 * that send, then for each account that holds something in it the account, the network and each figure, and where and when they were read. Earlier
 * figures say their time, with Retry unless [offline]; "Reading again…" stands there while [reading]. A state with no figures says what it is, never
 * an amount. A null [state] is one not yet asked for, and shows the app alone. At a large font the note of the footer ends this body.
 */
@Composable
fun PositionDetailScreen(
    app: MarketApp,
    state: PositionState?,
    hidden: Boolean,
    offline: Boolean,
    reading: Boolean,
    nowMs: Long,
    onRetry: () -> Unit,
    zone: ZoneId = ZoneId.systemDefault(),
    addressReaders: List<String> = emptyList(),
    onAddressDisclosureShown: () -> Unit = {},
) {
    AppHead(app, detail = app.domain)
    val disclosure = PositionFigures.addressDisclosure(addressReaders)
    if (disclosure.isNotEmpty()) {
        SideEffect { onAddressDisclosureShown() }
        Note(disclosure)
    }
    when (state) {
        is PositionState.Has -> {
            val fiat = LocalFiat.current
            val asOf = PortfolioFormat.asOf(state.atMs, nowMs, zone)
            val accounts = PositionFigures.detail(state.positions, hidden, fiat)
            accounts.forEachIndexed { index, account ->
                KeyValue("Account", account.account.name, ClearAirType.rowTitle)
                KeyValue("Network", networkOf(app), ClearAirType.rowTitle)
                if (index == 0) {
                    if (state.readAgainFailed) {
                        Warning("${app.name} could not be read again. These figures are $asOf.")
                        if (!reading && !offline) Padded { Retry(onRetry) }
                    }
                    if (reading) Padded { ReadingAgain() }
                }
                account.blocks.forEach { block ->
                    block.head?.let { ClearAirEyebrow(it, Modifier.padding(horizontal = ClearAirSpacing.gutter).semantics { heading() }) }
                    block.lines.forEach { line -> Figure(line, earlier = reading || state.readAgainFailed) }
                }
            }
            val age = if (state.readAgainFailed) asOf.replaceFirstChar { it.uppercase() } else updatedAgo(nowMs - state.atMs)
            // The server readers received every Ethereum account's address to read these figures, so the note says so too.
            val sent = if (app.name in ADDRESS_SOURCES) " · Ethereum account addresses sent to ${app.name}" else ""
            Note("Read from ${sourceOf(app)}$sent · $age")
        }
        PositionState.Loading -> Note("Reading positions…")
        PositionState.Failed -> {
            Warning("Positions could not be read.")
            Padded { if (reading) ReadingAgain() else if (!offline) Retry(onRetry) }
        }
        PositionState.None -> Note(PositionFigures.nothingFound(app.name))
        PositionState.NotRead -> Note("Positions not read")
        is PositionState.NetworkOff -> Note(switchedOff(state.networks))
        null -> Unit
    }
    if (noteAtEnd()) FooterNote(app, atEnd = true)
}

/** The footer of Position Details: where changes and signing happen, and "Open {app}". At a large font the note is at the end of the body instead. */
@Composable
fun PositionDetailFooter(app: MarketApp, onOpen: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = FOOT_SIDE, top = 8.dp, end = FOOT_SIDE, bottom = 12.dp)) {
        if (!noteAtEnd()) FooterNote(app)
        ClearAirPrimaryButton(text = "Open ${app.name}", onClick = onOpen)
    }
}

/** An app's logo, name and [detail], as the head of Position Details and of the options sheet. */
@Composable
internal fun AppHead(app: MarketApp, detail: String) {
    val palette = LocalClearAirPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = ClearAirSpacing.gutter, vertical = ClearAirSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MarketLogoDisc(name = app.name, logo = app.logo)
        Spacer(Modifier.width(ClearAirSpacing.sm))
        Column(Modifier.weight(1f)) {
            Text(app.name, style = ClearAirType.titleL, color = palette.ink, modifier = Modifier.semantics { heading() })
            Text(detail, style = ROW_DESCRIPTION, color = palette.ink2)
        }
    }
}

@Composable
private fun noteAtEnd(): Boolean = LocalDensity.current.fontScale >= STACK_FONT_SCALE

/** Centred over the button, or [atEnd] of the body: at the start of the line, after a gap. */
@Composable
private fun FooterNote(app: MarketApp, atEnd: Boolean = false) {
    val note = "Changes happen on ${app.domain}. Signing happens on Lensly."
    Text(
        text = note.breakableHost(),
        style = ROW_DESCRIPTION,
        color = LocalClearAirPalette.current.ink2,
        textAlign = if (atEnd) TextAlign.Start else TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = ClearAirSpacing.gutter, top = if (atEnd) 12.dp else 0.dp, end = ClearAirSpacing.gutter, bottom = 9.dp)
            .saysWhole(note),
    )
}

/** A figure with its label, and its value in dollars under it. */
@Composable
private fun Figure(line: DetailLine, earlier: Boolean) {
    // A trade's size and an amount of tokens stand out, as their dollar value sits under them.
    val style = if (line.under != null) ClearAirType.rowTitle else ClearAirType.rowValue
    KeyValue(line.label, line.value, style, under = line.under, earlier = earlier)
}

/**
 * One line of Position Details: [label], and [value] at the end of the line, or under the label when the two do not fit, so a figure is never cut.
 * [under] is a second figure below the value. A screen reader reads the line as one.
 */
@Composable
private fun KeyValue(label: String, value: String, style: TextStyle, under: String? = null, earlier: Boolean = false) {
    val palette = LocalClearAirPalette.current
    Column(Modifier.fillMaxWidth().padding(horizontal = ClearAirSpacing.gutter).semantics(mergeDescendants = true) {}) {
        Layout(
            contents = listOf<@Composable () -> Unit>(
                { Text(label, style = ROW_DESCRIPTION, color = palette.ink2) },
                {
                    Column(horizontalAlignment = Alignment.End) {
                        Text(value, style = style, color = if (earlier) palette.ink2 else palette.ink, textAlign = TextAlign.End)
                        under?.let { Text(it, style = ClearAirType.rowValue, color = palette.ink2, textAlign = TextAlign.End) }
                    }
                },
            ),
            modifier = Modifier.padding(vertical = LINE_PADDING),
        ) { (labels, values), constraints ->
            val key = labels.single().measure(constraints.copy(minWidth = 0, minHeight = 0))
            val beside = constraints.maxWidth - key.width - COLUMN_GAP.roundToPx()
            val fits = values.single().maxIntrinsicWidth(Constraints.Infinity) <= beside
            val figure = values.single().measure(Constraints(maxWidth = if (fits) beside else constraints.maxWidth))
            // Beside each other, the two share their first baseline.
            val drop = if (fits) figure[FirstBaseline] - key[FirstBaseline] else 0
            val keyY = drop.coerceAtLeast(0)
            val figureY = if (fits) (-drop).coerceAtLeast(0) else key.height + ROW_GAP.roundToPx()
            layout(constraints.maxWidth, maxOf(keyY + key.height, figureY + figure.height)) {
                key.placeRelative(0, keyY)
                figure.placeRelative(constraints.maxWidth - figure.width, figureY)
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(palette.hairline))
    }
}

@Composable
private fun Note(text: String) {
    Text(
        text = text,
        style = ROW_DESCRIPTION,
        color = LocalClearAirPalette.current.ink2,
        modifier = Modifier.fillMaxWidth().padding(start = ClearAirSpacing.gutter, top = ClearAirSpacing.sm, end = ClearAirSpacing.gutter),
    )
}

@Composable
private fun Warning(text: String) {
    ClearAirStatusMark(
        glyph = "!",
        text = text,
        tone = ClearAirTone.Pending,
        modifier = Modifier.padding(start = ClearAirSpacing.gutter, top = ClearAirSpacing.sm, end = ClearAirSpacing.gutter, bottom = ClearAirSpacing.xxs),
    )
}

@Composable
private fun Padded(content: @Composable () -> Unit) {
    Box(Modifier.padding(horizontal = ClearAirSpacing.gutter)) { content() }
}

/** The network Position Details names. A GMX trade can sit on any of the three networks that its reader reads. */
private fun networkOf(app: MarketApp): String = if (app.name == "GMX") "Arbitrum, Avalanche or MegaETH" else app.network

/** Where the figures are read from: a company's own server, or the networks. */
private fun sourceOf(app: MarketApp): String = when (app.name) {
    "Hyperliquid", "Lighter" -> app.name
    "GMX" -> "Arbitrum, Avalanche and MegaETH"
    else -> app.network
}

/** The apps whose own server receives every Ethereum account's address to read the figures. */
private val ADDRESS_SOURCES = setOf("Hyperliquid", "Lighter")

private val FOOT_SIDE = 18.dp
private val LINE_PADDING = 11.dp
private val COLUMN_GAP = 14.dp
private val ROW_GAP = 2.dp
